// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import kotlin.math.pow

/**
 * Connection lifecycle states for [IsolatedAiClient].
 */
enum class IsolatedAiConnectionState {
    DISCONNECTED,
    BINDING,
    CONNECTED,
    RECONNECTING,
    DEGRADED
}

/**
 * Reason why an isolated `:ai` request fell back instead of returning a remote result.
 */
enum class IsolatedAiFallbackReason {
    PROCESS_DIED,
    SERVICE_UNAVAILABLE,
    REMOTE_ERROR,
    INFERENCE_ERROR
}

/**
 * Result wrapper for IPC calls to [IAiInferenceService].
 * Process death and remote failures always map to [Fallback] instead of throwing.
 */
sealed interface IsolatedAiOutcome<out T> {
    data class Success<T>(val value: T) : IsolatedAiOutcome<T>
    data class Fallback(
        val reason: IsolatedAiFallbackReason,
        val detail: String = ""
    ) : IsolatedAiOutcome<Nothing>
}

inline fun <T> IsolatedAiOutcome<T>.getOrElse(onFallback: (IsolatedAiOutcome.Fallback) -> T): T =
    when (this) {
        is IsolatedAiOutcome.Success -> value
        is IsolatedAiOutcome.Fallback -> onFallback(this)
    }

/**
 * Pure bounded exponential backoff policy for reconnecting after `:ai` process death.
 * Prevents endless retry loops when the remote process repeatedly fails or is OOM-killed.
 */
data class IsolatedAiBackoffPolicy(
    val maxReconnectAttempts: Int = 3,
    val initialDelayMs: Long = 250L,
    val maxDelayMs: Long = 2_000L,
    val multiplier: Double = 2.0
) {
    init {
        require(maxReconnectAttempts >= 0) { "maxReconnectAttempts must be >= 0" }
        require(initialDelayMs >= 0L) { "initialDelayMs must be >= 0" }
        require(maxDelayMs >= initialDelayMs) { "maxDelayMs must be >= initialDelayMs" }
        require(multiplier.isFinite() && multiplier >= 1.0) { "multiplier must be finite and >= 1.0" }
    }

    fun canRetry(failedAttempts: Int): Boolean =
        failedAttempts in 0 until maxReconnectAttempts

    fun delayForAttempt(attemptIndex: Int): Long {
        if (attemptIndex <= 0) return initialDelayMs
        val scaled = initialDelayMs.toDouble() * multiplier.pow(attemptIndex)
        if (!scaled.isFinite() || scaled >= maxDelayMs.toDouble()) return maxDelayMs
        return scaled.toLong().coerceIn(initialDelayMs, maxDelayMs)
    }
}

/**
 * Callbacks emitted by an [IsolatedAiServiceConnector] for a single bind generation.
 */
interface IsolatedAiBinderCallbacks {
    fun onConnected(service: IAiInferenceService)
    fun onDisconnected()
    fun onBindingDied()
    fun onNullBinding()
}

/**
 * Platform seam for binding to the non-exported `:ai` service.
 * Allows pure JVM tests to inject a fake binder without Android framework runtime dependencies.
 */
interface IsolatedAiServiceConnector {
    /**
     * Initiates binding to [IsolatedAiService]. Returns `true` if the bind request was accepted.
     */
    fun bind(callbacks: IsolatedAiBinderCallbacks): Boolean

    /**
     * Safely releases the current binding. Must be idempotent and never throw.
     */
    fun unbind()
}

/**
 * Fault-isolated IPC client for [IAiInferenceService] running in the `:ai` process.
 *
 * Guarantees:
 * - Never warms models eagerly on construction or bind; callers explicitly request [warmModel]
 *   or an inference call.
 * - If the `:ai` process dies (`onBindingDied` or [DeadObjectException]), the caller never
 *   receives an exception; calls return [IsolatedAiOutcome.Fallback] with
 *   [IsolatedAiFallbackReason.PROCESS_DIED] so the IME stays alive and falls back immediately.
 * - Reconnect attempts use bounded exponential backoff ([IsolatedAiBackoffPolicy]) and stop
 *   in [IsolatedAiConnectionState.DEGRADED] instead of retrying forever.
 * - Failure counters reset only after a successful remote call, preventing connect-then-crash
 *   loops from bypassing the retry bound.
 * - Never logs crashes, stack traces, audio, text, or vocabulary.
 */
class IsolatedAiClient(
    private val connector: IsolatedAiServiceConnector,
    private val scope: CoroutineScope,
    private val backoffPolicy: IsolatedAiBackoffPolicy = IsolatedAiBackoffPolicy(),
    private val bindTimeoutMs: Long = DEFAULT_BIND_TIMEOUT_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onDiagnostic: (String) -> Unit = { event -> Log.w(TAG, event) }
) : Closeable {

    init {
        require(bindTimeoutMs > 0L) { "bindTimeoutMs must be > 0" }
    }

    private val lock = Any()
    private val _connectionState = MutableStateFlow(IsolatedAiConnectionState.DISCONNECTED)
    val connectionState: StateFlow<IsolatedAiConnectionState> = _connectionState.asStateFlow()

    private var activeService: IAiInferenceService? = null
    private var activeGeneration: Long = 0L
    private var pendingBind: CompletableDeferred<IAiInferenceService?>? = null
    private var reconnectJob: Job? = null
    private var consecutiveFailures: Int = 0
    private var isBound: Boolean = false
    private var explicitlyClosed: Boolean = false

    /**
     * Checks binder liveness without throwing or forcing a model load.
     * Does not auto-bind when disconnected.
     */
    suspend fun ping(): Boolean {
        val snapshot = synchronized(lock) {
            val svc = activeService ?: return false
            activeGeneration to svc
        }
        return invokeRemote(snapshot.first, snapshot.second) { it.ping() }
            .getOrElse { false }
    }

    /**
     * Explicitly loads a catalog model in `:ai` (for example on microphone press).
     */
    suspend fun warmModel(
        modelId: String,
        modelPath: String,
        languageCode: String? = null,
        hotwords: Set<String> = emptySet()
    ): IsolatedAiOutcome<Boolean> {
        val hotwordArray = hotwords.toTypedArray()
        return executeCall { service ->
            service.warmModel(modelId, modelPath, languageCode, hotwordArray)
        }
    }

    /**
     * Transcribes a local WAV file with Sherpa-ONNX or Whisper in the `:ai` process.
     */
    suspend fun transcribeWav(
        wavPath: String,
        modelId: String,
        modelPath: String,
        languageCode: String? = null,
        initialPrompt: String? = null,
        translateToEnglish: Boolean = false,
        hotwords: Set<String> = emptySet()
    ): IsolatedAiOutcome<String> {
        val hotwordArray = hotwords.toTypedArray()
        return executeCall { service ->
            service.transcribeWav(
                wavPath,
                modelId,
                modelPath,
                languageCode,
                initialPrompt,
                translateToEnglish,
                hotwordArray
            )
        }
    }

    /**
     * Transcribes a local WAV file with an on-device Audio-LLM in the `:ai` process.
     * Privacy-gated inputs ([customVocabulary], [cursorContext]) must already be filtered by the caller.
     */
    suspend fun transcribeAudioLlm(
        wavPath: String,
        modelId: String,
        modelPath: String,
        voiceModeName: String,
        languageCode: String? = null,
        multilingualLanguages: List<String> = emptyList(),
        customVocabulary: Set<String> = emptySet(),
        dialectProfileName: String,
        cursorContext: String = ""
    ): IsolatedAiOutcome<String> {
        val multiLangArray = multilingualLanguages.toTypedArray()
        val vocabArray = customVocabulary.toTypedArray()
        return executeCall { service ->
            service.transcribeAudioLlm(
                wavPath,
                modelId,
                modelPath,
                voiceModeName,
                languageCode,
                multiLangArray,
                vocabArray,
                dialectProfileName,
                cursorContext
            )
        }
    }

    /**
     * Runs a local GGUF LLM writing or cleanup action in the `:ai` process.
     * Privacy-gated inputs ([customVocabulary]) must already be filtered by the caller.
     */
    suspend fun processText(
        text: String,
        actionName: String,
        locale: String,
        modelId: String,
        modelPath: String,
        customCleanupPrompt: String = "",
        useSystemLanguageForCleanup: Boolean = false,
        customVocabulary: Set<String> = emptySet(),
        autoBulletLists: Boolean = false,
        dialectProfileName: String,
        voiceModeName: String,
        fieldCategoryName: String
    ): IsolatedAiOutcome<String> {
        val vocabArray = customVocabulary.toTypedArray()
        return executeCall { service ->
            service.processText(
                text,
                actionName,
                locale,
                modelId,
                modelPath,
                customCleanupPrompt,
                useSystemLanguageForCleanup,
                vocabArray,
                autoBulletLists,
                dialectProfileName,
                voiceModeName,
                fieldCategoryName
            )
        }
    }

    /**
     * Requests non-blocking unload of a single model if currently connected.
     * Never binds or wakes the `:ai` process when disconnected.
     */
    fun unloadModel(modelPathOrId: String) {
        val snapshot = synchronized(lock) {
            val svc = activeService ?: return
            activeGeneration to svc
        }
        try {
            snapshot.second.unloadModel(modelPathOrId)
        } catch (_: DeadObjectException) {
            handleProcessDeath(snapshot.first, "isolated_ai_dead_on_unload_model")
        } catch (_: RemoteException) {
            emitDiagnostic("isolated_ai_remote_error_on_unload_model")
        } catch (_: Throwable) {
            emitDiagnostic("isolated_ai_error_on_unload_model")
        }
    }

    /**
     * Requests immediate non-blocking unload of all native engines if currently connected.
     * Never binds or wakes the `:ai` process when disconnected.
     */
    fun unloadAll() {
        val snapshot = synchronized(lock) {
            val svc = activeService ?: return
            activeGeneration to svc
        }
        try {
            snapshot.second.unloadAll()
        } catch (_: DeadObjectException) {
            handleProcessDeath(snapshot.first, "isolated_ai_dead_on_unload_all")
        } catch (_: RemoteException) {
            emitDiagnostic("isolated_ai_remote_error_on_unload_all")
        } catch (_: Throwable) {
            emitDiagnostic("isolated_ai_error_on_unload_all")
        }
    }

    /**
     * Explicitly resets backoff state and attempts to bind again (e.g. after entering [DEGRADED]).
     */
    suspend fun resetAndConnect(): IsolatedAiOutcome<Unit> {
        synchronized(lock) {
            if (explicitlyClosed) {
                return IsolatedAiOutcome.Fallback(
                    IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
                    "Client is closed"
                )
            }
            if (activeService != null && _connectionState.value == IsolatedAiConnectionState.CONNECTED) {
                return IsolatedAiOutcome.Success(Unit)
            }
            reconnectJob?.cancel()
            reconnectJob = null
            consecutiveFailures = 0
            if (_connectionState.value == IsolatedAiConnectionState.DEGRADED ||
                _connectionState.value == IsolatedAiConnectionState.RECONNECTING
            ) {
                _connectionState.value = IsolatedAiConnectionState.DISCONNECTED
            }
        }
        return when (val bound = ensureConnected()) {
            is IsolatedAiOutcome.Success -> IsolatedAiOutcome.Success(Unit)
            is IsolatedAiOutcome.Fallback -> bound
        }
    }

    /**
     * Requests best-effort unload, cancels pending reconnects, and unbinds the `:ai` service.
     * The client remains reusable for subsequent explicit requests.
     */
    fun disconnect() {
        var serviceToUnload: IAiInferenceService?
        var shouldUnbind: Boolean
        var jobToCancel: Job?
        var deferredToCancel: CompletableDeferred<IAiInferenceService?>?
        synchronized(lock) {
            serviceToUnload = activeService
            activeService = null
            activeGeneration++
            shouldUnbind = isBound
            isBound = false
            jobToCancel = reconnectJob
            reconnectJob = null
            deferredToCancel = pendingBind
            pendingBind = null
            consecutiveFailures = 0
            _connectionState.value = IsolatedAiConnectionState.DISCONNECTED
        }
        jobToCancel?.cancel()
        deferredToCancel?.complete(null)
        serviceToUnload?.let { service ->
            try {
                service.unloadAll()
            } catch (_: Throwable) {
                // Best-effort cleanup on disconnect; never throw into caller.
            }
        }
        if (shouldUnbind) {
            safeUnbind()
        }
    }

    override fun close() {
        synchronized(lock) {
            explicitlyClosed = true
        }
        disconnect()
    }

    private suspend fun <T> executeCall(
        block: (IAiInferenceService) -> T
    ): IsolatedAiOutcome<T> {
        val conn = ensureConnected()
        val (generation, service) = when (conn) {
            is IsolatedAiOutcome.Success -> conn.value
            is IsolatedAiOutcome.Fallback -> return conn
        }
        return invokeRemote(generation, service, block)
    }

    private suspend fun <T> invokeRemote(
        generation: Long,
        service: IAiInferenceService,
        block: (IAiInferenceService) -> T
    ): IsolatedAiOutcome<T> = withContext(ioDispatcher) {
        val result = runCatchingCancellable { block(service) }
        result.fold(
            onSuccess = { value ->
                synchronized(lock) {
                    if (generation == activeGeneration) {
                        consecutiveFailures = 0
                    }
                }
                IsolatedAiOutcome.Success(value)
            },
            onFailure = { error ->
                when (error) {
                    is DeadObjectException -> {
                        handleProcessDeath(generation, "isolated_ai_dead_object")
                        IsolatedAiOutcome.Fallback(
                            IsolatedAiFallbackReason.PROCESS_DIED,
                            "Isolated AI process terminated"
                        )
                    }

                    is RemoteException -> {
                        emitDiagnostic("isolated_ai_remote_exception")
                        IsolatedAiOutcome.Fallback(
                            IsolatedAiFallbackReason.REMOTE_ERROR,
                            error.message.orEmpty()
                        )
                    }

                    else -> {
                        emitDiagnostic("isolated_ai_inference_error")
                        IsolatedAiOutcome.Fallback(
                            IsolatedAiFallbackReason.INFERENCE_ERROR,
                            error.message.orEmpty()
                        )
                    }
                }
            }
        )
    }

    private suspend fun ensureConnected(): IsolatedAiOutcome<Pair<Long, IAiInferenceService>> {
        val deferredToAwait: CompletableDeferred<IAiInferenceService?>
        val expectedGeneration: Long
        var startedBind = false

        synchronized(lock) {
            if (explicitlyClosed) {
                return IsolatedAiOutcome.Fallback(
                    IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
                    "Client is closed"
                )
            }
            val current = activeService
            if (current != null && _connectionState.value == IsolatedAiConnectionState.CONNECTED) {
                return IsolatedAiOutcome.Success(activeGeneration to current)
            }
            when (_connectionState.value) {
                IsolatedAiConnectionState.RECONNECTING -> {
                    return IsolatedAiOutcome.Fallback(
                        IsolatedAiFallbackReason.PROCESS_DIED,
                        "Isolated AI process is reconnecting"
                    )
                }

                IsolatedAiConnectionState.DEGRADED -> {
                    return IsolatedAiOutcome.Fallback(
                        IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
                        "Isolated AI reconnect limit reached"
                    )
                }

                IsolatedAiConnectionState.BINDING -> {
                    val existing = pendingBind
                    if (existing != null) {
                        deferredToAwait = existing
                        expectedGeneration = activeGeneration
                    } else {
                        val started = prepareBindLocked(IsolatedAiConnectionState.BINDING)
                        deferredToAwait = started.second
                        expectedGeneration = started.first
                        startedBind = true
                    }
                }

                IsolatedAiConnectionState.DISCONNECTED,
                IsolatedAiConnectionState.CONNECTED -> {
                    val started = prepareBindLocked(IsolatedAiConnectionState.BINDING)
                    deferredToAwait = started.second
                    expectedGeneration = started.first
                    startedBind = true
                }
            }
        }

        if (startedBind) {
            val accepted = try {
                connector.bind(createCallbacks(expectedGeneration))
            } catch (_: Throwable) {
                false
            }
            if (!accepted) {
                handleBindFailure(expectedGeneration, "isolated_ai_bind_rejected")
                return IsolatedAiOutcome.Fallback(
                    IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
                    "Could not bind isolated AI service"
                )
            }
        }

        val boundService = withTimeoutOrNull(bindTimeoutMs) {
            deferredToAwait.await()
        }
        if (boundService == null) {
            val reason = synchronized(lock) {
                if (expectedGeneration == activeGeneration && pendingBind === deferredToAwait) {
                    IsolatedAiFallbackReason.SERVICE_UNAVAILABLE
                } else {
                    IsolatedAiFallbackReason.PROCESS_DIED
                }
            }
            if (startedBind) {
                handleBindFailure(expectedGeneration, "isolated_ai_bind_timeout")
            }
            return IsolatedAiOutcome.Fallback(reason, "Timed out binding isolated AI service")
        }

        return IsolatedAiOutcome.Success(expectedGeneration to boundService)
    }

    private fun prepareBindLocked(
        nextState: IsolatedAiConnectionState
    ): Pair<Long, CompletableDeferred<IAiInferenceService?>> {
        val gen = ++activeGeneration
        val deferred = CompletableDeferred<IAiInferenceService?>()
        pendingBind?.complete(null)
        pendingBind = deferred
        activeService = null
        isBound = true
        _connectionState.value = nextState
        return gen to deferred
    }

    private fun createCallbacks(generation: Long): IsolatedAiBinderCallbacks =
        object : IsolatedAiBinderCallbacks {
            override fun onConnected(service: IAiInferenceService) {
                var shouldUnbindLate = false
                var deferredToComplete: CompletableDeferred<IAiInferenceService?>? = null
                synchronized(lock) {
                    if (generation == activeGeneration) {
                        deferredToComplete = pendingBind
                        pendingBind = null
                        if (explicitlyClosed) {
                            shouldUnbindLate = isBound
                            isBound = false
                        } else {
                            activeService = service
                            _connectionState.value = IsolatedAiConnectionState.CONNECTED
                            reconnectJob?.cancel()
                            reconnectJob = null
                        }
                    }
                }
                deferredToComplete?.complete(if (shouldUnbindLate) null else service)
                if (shouldUnbindLate) {
                    safeUnbind()
                }
            }

            override fun onDisconnected() {
                handleProcessDeath(generation, "isolated_ai_service_disconnected")
            }

            override fun onBindingDied() {
                handleProcessDeath(generation, "isolated_ai_binding_died")
            }

            override fun onNullBinding() {
                val shouldUnbind: Boolean
                val deferredToFail: CompletableDeferred<IAiInferenceService?>?
                synchronized(lock) {
                    if (explicitlyClosed || generation != activeGeneration) return
                    activeGeneration++
                    activeService = null
                    shouldUnbind = isBound
                    isBound = false
                    deferredToFail = pendingBind
                    pendingBind = null
                    reconnectJob?.cancel()
                    reconnectJob = null
                    _connectionState.value = IsolatedAiConnectionState.DEGRADED
                }
                deferredToFail?.complete(null)
                if (shouldUnbind) safeUnbind()
                emitDiagnostic("isolated_ai_null_binding")
            }
        }

    private fun handleProcessDeath(generation: Long, diagnosticEvent: String) =
        failConnection(generation, diagnosticEvent)

    private fun handleBindFailure(generation: Long, diagnosticEvent: String) =
        failConnection(generation, diagnosticEvent)

    private fun failConnection(generation: Long, diagnosticEvent: String) {
        val shouldUnbind: Boolean
        val deferredToFail: CompletableDeferred<IAiInferenceService?>?
        val scheduledDelayMs: Long?

        synchronized(lock) {
            if (explicitlyClosed || generation != activeGeneration) return
            activeGeneration++
            activeService = null
            shouldUnbind = isBound
            isBound = false
            deferredToFail = pendingBind
            pendingBind = null
            scheduledDelayMs = scheduleReconnectLocked()
        }

        deferredToFail?.complete(null)
        if (shouldUnbind) {
            safeUnbind()
        }
        emitDiagnostic(diagnosticEvent)
        if (scheduledDelayMs == null) {
            emitDiagnostic("isolated_ai_reconnect_exhausted")
        }
    }

    /**
     * Must be called while holding [lock].
     * Returns the scheduled backoff delay in ms, or `null` if retry attempts are exhausted.
     */
    private fun scheduleReconnectLocked(): Long? {
        reconnectJob?.cancel()
        reconnectJob = null
        val attemptIndex = consecutiveFailures
        if (!backoffPolicy.canRetry(attemptIndex)) {
            _connectionState.value = IsolatedAiConnectionState.DEGRADED
            return null
        }
        consecutiveFailures = attemptIndex + 1
        val delayMs = backoffPolicy.delayForAttempt(attemptIndex)
        _connectionState.value = IsolatedAiConnectionState.RECONNECTING
        val scheduledGeneration = activeGeneration
        reconnectJob = scope.launch {
            delay(delayMs)
            attemptReconnect(scheduledGeneration)
        }
        return delayMs
    }

    private suspend fun attemptReconnect(scheduledGeneration: Long) {
        val (bindGeneration, deferred) = synchronized(lock) {
            if (explicitlyClosed ||
                scheduledGeneration != activeGeneration ||
                _connectionState.value != IsolatedAiConnectionState.RECONNECTING
            ) {
                return
            }
            prepareBindLocked(IsolatedAiConnectionState.RECONNECTING)
        }

        val accepted = try {
            connector.bind(createCallbacks(bindGeneration))
        } catch (_: Throwable) {
            false
        }
        if (!accepted) {
            handleBindFailure(bindGeneration, "isolated_ai_reconnect_bind_rejected")
            return
        }

        val bound = withTimeoutOrNull(bindTimeoutMs) {
            deferred.await()
        }
        if (bound == null) {
            handleBindFailure(bindGeneration, "isolated_ai_reconnect_bind_timeout")
        }
    }

    private fun safeUnbind() {
        try {
            connector.unbind()
        } catch (_: Throwable) {
            // Never propagate unbind failures into the IME process.
        }
    }

    private fun emitDiagnostic(event: String) {
        try {
            onDiagnostic(event)
        } catch (_: Throwable) {
            // Diagnostics must never crash the caller.
        }
    }

    companion object {
        private const val TAG = "TapwingAI"
        const val DEFAULT_BIND_TIMEOUT_MS = 2_000L

        fun create(
            context: Context,
            scope: CoroutineScope,
            backoffPolicy: IsolatedAiBackoffPolicy = IsolatedAiBackoffPolicy(),
            bindTimeoutMs: Long = DEFAULT_BIND_TIMEOUT_MS
        ): IsolatedAiClient = IsolatedAiClient(
            connector = AndroidIsolatedAiServiceConnector(context.applicationContext),
            scope = scope,
            backoffPolicy = backoffPolicy,
            bindTimeoutMs = bindTimeoutMs
        )
    }
}

/**
 * Android [IsolatedAiServiceConnector] binding to the non-exported `:ai` service.
 */
internal class AndroidIsolatedAiServiceConnector(
    private val appContext: Context
) : IsolatedAiServiceConnector {

    private val lock = Any()
    private var connection: ServiceConnection? = null
    private var linkedBinder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null

    override fun bind(callbacks: IsolatedAiBinderCallbacks): Boolean {
        val serviceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) {
                    callbacks.onNullBinding()
                    return
                }
                val recipient = IBinder.DeathRecipient {
                    callbacks.onBindingDied()
                }
                try {
                    service.linkToDeath(recipient, 0)
                    synchronized(lock) {
                        linkedBinder = service
                        deathRecipient = recipient
                    }
                } catch (_: RemoteException) {
                    callbacks.onBindingDied()
                    return
                }
                val iface = IAiInferenceService.Stub.asInterface(service)
                if (iface == null) {
                    callbacks.onNullBinding()
                } else {
                    callbacks.onConnected(iface)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                unlinkDeathRecipient()
                callbacks.onDisconnected()
            }

            override fun onBindingDied(name: ComponentName?) {
                unlinkDeathRecipient()
                callbacks.onBindingDied()
            }

            override fun onNullBinding(name: ComponentName?) {
                unlinkDeathRecipient()
                callbacks.onNullBinding()
            }
        }

        synchronized(lock) {
            connection = serviceConnection
        }
        val intent = Intent(appContext, IsolatedAiService::class.java)
        val bound = try {
            appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (_: Throwable) {
            false
        }
        if (!bound) {
            synchronized(lock) {
                if (connection === serviceConnection) {
                    connection = null
                }
            }
        }
        return bound
    }

    override fun unbind() {
        unlinkDeathRecipient()
        val connToUnbind = synchronized(lock) {
            val current = connection
            connection = null
            current
        } ?: return
        try {
            appContext.unbindService(connToUnbind)
        } catch (_: Throwable) {
            // Service may already have been torn down by the OS.
        }
    }

    private fun unlinkDeathRecipient() {
        val (binder, recipient) = synchronized(lock) {
            val b = linkedBinder
            val r = deathRecipient
            linkedBinder = null
            deathRecipient = null
            b to r
        }
        if (binder != null && recipient != null) {
            try {
                binder.unlinkToDeath(recipient, 0)
            } catch (_: Throwable) {
                // Already dead/unlinked.
            }
        }
    }
}
