// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.os.Build
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.RecognitionOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerRequest
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.util.Locale

/**
 * Availability states for the `play`-flavor ML Kit GenAI Speech Recognition engine.
 */
enum class MlKitSpeechAvailability {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE
}

/**
 * Execution mode preference for ML Kit GenAI Speech Recognition.
 * [ADVANCED] requests Gemini Nano on supported AICore devices; [BASIC] uses lightweight
 * on-device recognition (API 31+).
 */
enum class MlKitSpeechMode(val optionValue: Int) {
    ADVANCED(SpeechRecognizerOptions.Mode.MODE_ADVANCED),
    BASIC(SpeechRecognizerOptions.Mode.MODE_BASIC)
}

/**
 * Pure-Kotlin event model decoupled from ML Kit Android types so stream handling,
 * continuation stitching, error handling, and cancellation are unit-testable on the JVM.
 */
sealed interface MlKitSpeechEvent {
    data class WordTiming(val text: String, val timestampMs: Long)
    data class PartialText(val text: String) : MlKitSpeechEvent
    data class FinalText(val text: String, val wordTimings: List<WordTiming> = emptyList()) : MlKitSpeechEvent
    data class AudioLevel(val level: Int) : MlKitSpeechEvent
    data class Error(val errorCode: Int, val message: String, val retryable: Boolean) : MlKitSpeechEvent
    data object Completed : MlKitSpeechEvent
}

/**
 * Exception returned by [MlKitGenAiSpeechRunner] when the streaming engine reports an error
 * before any usable transcript text was captured.
 */
class MlKitSpeechException(val event: MlKitSpeechEvent.Error) : Exception(event.message)

/**
 * Adapter interface over a single ML Kit GenAI [SpeechRecognizer] session.
 * Implementations must avoid network calls or model warmup during construction.
 */
interface MlKitSpeechStreamAdapter : Closeable {
    suspend fun checkAvailability(): MlKitSpeechAvailability
    suspend fun warmup()
    fun recognitionEvents(includeWordTiming: Boolean): Flow<MlKitSpeechEvent>
    suspend fun stopRecognition()
}

/**
 * `play`-flavor continuous Kotlin Flow streaming runner backed by
 * `com.google.mlkit:genai-speech-recognition`.
 *
 * Battery & privacy contract:
 * - Never warms up or downloads models from construction or `TapwingInputMethodService`.
 *   [warmup] runs strictly inside [streamRecognition] on explicit microphone press.
 * - Never auto-downloads models; returns failure immediately when status is not [MlKitSpeechAvailability.AVAILABLE].
 * - Closes the underlying [SpeechRecognizer] and [AudioSource] cleanly in `finally` on completion,
 *   error, or coroutine cancellation (and exposes [close] for `ACTION_SCREEN_OFF`).
 * - Performs no direct network calls or telemetry.
 */
class MlKitGenAiSpeechRunner(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val adapterFactory: (Locale, MlKitSpeechMode) -> MlKitSpeechStreamAdapter = ::defaultAdapterFactory
) : Closeable {

    private val sessionMutex = Mutex()

    @Volatile
    private var activeAdapter: MlKitSpeechStreamAdapter? = null

    @Volatile
    private var activeJob: Job? = null

    /**
     * Checks whether the requested on-device recognition mode is currently available without
     * warming up or triggering any download.
     */
    suspend fun checkAvailability(
        locale: Locale,
        mode: MlKitSpeechMode = MlKitSpeechMode.ADVANCED
    ): MlKitSpeechAvailability = withContext(ioDispatcher) {
        runCatchingCancellable {
            val adapter = adapterFactory(locale, mode)
            try {
                withTimeoutOrNull(CHECK_TIMEOUT_MS) {
                    adapter.checkAvailability()
                } ?: MlKitSpeechAvailability.UNAVAILABLE
            } finally {
                try {
                    adapter.close()
                } catch (_: Throwable) {
                }
            }
        }.getOrDefault(MlKitSpeechAvailability.UNAVAILABLE)
    }

    /**
     * Runs a continuous recognition session using Kotlin [Flow] streaming.
     * Should only be invoked in response to an explicit microphone press.
     */
    suspend fun streamRecognition(
        locale: Locale,
        mode: MlKitSpeechMode = MlKitSpeechMode.ADVANCED,
        includeWordTiming: Boolean = false,
        onPartialText: (String) -> Unit = {},
        onFinalSegment: (String, List<MlKitSpeechEvent.WordTiming>) -> Unit = { _, _ -> },
        onAudioLevel: (Int) -> Unit = {},
        onError: (MlKitSpeechEvent.Error) -> Unit = {},
        onCompleted: (String) -> Unit = {}
    ): Result<String> = withContext(ioDispatcher) {
        sessionMutex.withLock {
            val callerJob = currentCoroutineContext()[Job]
            val adapter = runCatchingCancellable { adapterFactory(locale, mode) }
                .getOrElse { return@withLock Result.failure(it) }
            activeAdapter = adapter
            activeJob = callerJob

            var committed = ""
            var currentPartial = ""
            var streamError: MlKitSpeechEvent.Error? = null
            var sawCompleted = false
            var stopAttempted = false

            try {
                val availability = withTimeoutOrNull(CHECK_TIMEOUT_MS) {
                    adapter.checkAvailability()
                } ?: MlKitSpeechAvailability.UNAVAILABLE
                if (availability != MlKitSpeechAvailability.AVAILABLE) {
                    return@withLock Result.failure(
                        IllegalStateException("ML Kit GenAI Speech unavailable ($availability)")
                    )
                }

                // Warm up strictly on active mic press, never during IME creation.
                withTimeoutOrNull(WARMUP_TIMEOUT_MS) {
                    adapter.warmup()
                }

                adapter.recognitionEvents(includeWordTiming)
                    .transformWhile { event ->
                        emit(event)
                        event !is MlKitSpeechEvent.Error && event !is MlKitSpeechEvent.Completed
                    }
                    .collect { event ->
                        when (event) {
                            is MlKitSpeechEvent.PartialText -> {
                                val text = event.text.trim()
                                if (text.isNotEmpty()) {
                                    currentPartial = text
                                    onPartialText(joinSegments(committed, text))
                                }
                            }
                            is MlKitSpeechEvent.FinalText -> {
                                val text = event.text.trim()
                                currentPartial = ""
                                if (text.isNotEmpty()) {
                                    committed = joinSegments(committed, text)
                                    onFinalSegment(committed, event.wordTimings)
                                }
                            }
                            is MlKitSpeechEvent.AudioLevel -> {
                                onAudioLevel(event.level)
                            }
                            is MlKitSpeechEvent.Error -> {
                                streamError = event
                                onError(event)
                            }
                            MlKitSpeechEvent.Completed -> {
                                sawCompleted = true
                            }
                        }
                    }

                val finalText = if (currentPartial.isNotEmpty()) {
                    committed = joinSegments(committed, currentPartial)
                    currentPartial = ""
                    committed
                } else {
                    committed
                }.trim()

                val error = streamError
                when {
                    error != null && finalText.isEmpty() ->
                        Result.failure(MlKitSpeechException(error))
                    sawCompleted || finalText.isNotEmpty() -> {
                        onCompleted(finalText)
                        Result.success(finalText)
                    }
                    else -> {
                        onCompleted("")
                        Result.success("")
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) {
                    throw t
                }
                Result.failure(t)
            } finally {
                withContext(NonCancellable) {
                    if (!stopAttempted) {
                        stopAttempted = true
                        withTimeoutOrNull(STOP_TIMEOUT_MS) {
                            runCatchingCancellable { adapter.stopRecognition() }
                        }
                    }
                    runCatching { adapter.close() }
                }
                if (activeAdapter === adapter) {
                    activeAdapter = null
                }
                if (activeJob === callerJob) {
                    activeJob = null
                }
            }
        }
    }

    /**
     * Requests graceful termination of an active stream so any buffered final text can flush.
     */
    suspend fun stop() {
        val adapter = activeAdapter ?: return
        withTimeoutOrNull(STOP_TIMEOUT_MS) {
            runCatchingCancellable { adapter.stopRecognition() }
        }
    }

    /**
     * Immediately cancels any active recognition stream and releases its adapter references.
     */
    fun cancel() {
        val job = activeJob
        val adapter = activeAdapter
        activeJob = null
        activeAdapter = null
        job?.cancel()
        try {
            adapter?.close()
        } catch (_: Throwable) {
        }
    }

    override fun close() {
        cancel()
    }

    private class AndroidMlKitSpeechStreamAdapter(
        locale: Locale,
        mode: MlKitSpeechMode
    ) : MlKitSpeechStreamAdapter {
        private val recognizer: SpeechRecognizer = SpeechRecognition.getClient(
            SpeechRecognizerOptions.Builder().apply {
                this.locale = locale
                this.preferredMode = mode.optionValue
            }.build()
        )

        override suspend fun checkAvailability(): MlKitSpeechAvailability =
            mapFeatureStatus(recognizer.checkStatus())

        override suspend fun warmup() {
            recognizer.warmup()
        }

        override fun recognitionEvents(includeWordTiming: Boolean): Flow<MlKitSpeechEvent> = flow {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                emit(
                    MlKitSpeechEvent.Error(
                        errorCode = GenAiException.ErrorCode.NOT_AVAILABLE,
                        message = "ML Kit GenAI Speech Recognition requires Android 12 (API 31+).",
                        retryable = false
                    )
                )
                return@flow
            }
            val source = AudioSource.fromMic()
            try {
                val request = SpeechRecognizerRequest.Builder().apply {
                    this.audioSource = source
                    this.recognitionOptions = RecognitionOptions.Builder().apply {
                        this.enableWordTiming = includeWordTiming
                    }.build()
                }.build()
                emitAll(recognizer.startRecognition(request).mapNotNull(::mapResponse))
            } finally {
                try {
                    source.close()
                } catch (_: Throwable) {
                }
            }
        }

        override suspend fun stopRecognition() {
            recognizer.stopRecognition()
        }

        override fun close() {
            try {
                recognizer.close()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        internal const val CHECK_TIMEOUT_MS = 2_500L
        internal const val WARMUP_TIMEOUT_MS = 3_000L
        internal const val STOP_TIMEOUT_MS = 1_500L

        internal fun defaultAdapterFactory(locale: Locale, mode: MlKitSpeechMode): MlKitSpeechStreamAdapter =
            AndroidMlKitSpeechStreamAdapter(locale, mode)

        fun resolveLocale(localeTag: String): Locale =
            Locale.forLanguageTag(KeyboardLocales.specFor(localeTag).bcp47Tag)

        fun selectPreferredMode(preferBasic: Boolean): MlKitSpeechMode =
            if (preferBasic) MlKitSpeechMode.BASIC else MlKitSpeechMode.ADVANCED

        internal fun mapFeatureStatus(status: Int): MlKitSpeechAvailability = when (status) {
            FeatureStatus.AVAILABLE -> MlKitSpeechAvailability.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> MlKitSpeechAvailability.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> MlKitSpeechAvailability.DOWNLOADING
            else -> MlKitSpeechAvailability.UNAVAILABLE
        }

        internal fun mapResponse(response: SpeechRecognizerResponse): MlKitSpeechEvent? = when (response) {
            is SpeechRecognizerResponse.PartialTextResponse ->
                MlKitSpeechEvent.PartialText(response.text)
            is SpeechRecognizerResponse.FinalTextResponse ->
                MlKitSpeechEvent.FinalText(
                    text = response.text,
                    wordTimings = response.wordTimings.map {
                        MlKitSpeechEvent.WordTiming(it.text, it.timestampMs)
                    }
                )
            is SpeechRecognizerResponse.AudioLevelResponse ->
                MlKitSpeechEvent.AudioLevel(response.audioLevel)
            is SpeechRecognizerResponse.ErrorResponse ->
                mapError(response.e)
            is SpeechRecognizerResponse.CompletedResponse ->
                MlKitSpeechEvent.Completed
        }

        internal fun mapError(error: GenAiException): MlKitSpeechEvent.Error {
            val code = error.errorCode
            val message = error.message?.takeIf { it.isNotBlank() }
                ?: "Speech recognition error ($code)"
            return MlKitSpeechEvent.Error(
                errorCode = code,
                message = message,
                retryable = isRetryableErrorCode(code)
            )
        }

        internal fun isRetryableErrorCode(code: Int): Boolean = when (code) {
            GenAiException.ErrorCode.BUSY,
            GenAiException.ErrorCode.AUDIO_BUFFER_OVERFLOW,
            GenAiException.ErrorCode.CANCELLED -> true
            else -> false
        }

        internal fun joinSegments(accumulated: String, next: String): String =
            SystemSpeechSessionRunner.joinContinuationSegment(accumulated, next)
    }
}
