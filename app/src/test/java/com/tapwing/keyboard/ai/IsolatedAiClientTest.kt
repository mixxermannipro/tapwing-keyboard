// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IsolatedAiClientTest {

    private class FakeAiService(
        var pingImpl: () -> Boolean = { true },
        var warmModelImpl: (String?, String?, String?, Array<String>?) -> Boolean = { _, _, _, _ -> true },
        var transcribeWavImpl: (String?, String?, String?, String?, String?, Boolean, Array<String>?) -> String =
            { _, _, _, _, _, _, _ -> "hello world" },
        var transcribeAudioLlmImpl: (
            String?,
            String?,
            String?,
            String?,
            String?,
            Array<String>?,
            Array<String>?,
            String?,
            String?
        ) -> String = { _, _, _, _, _, _, _, _, _ -> "audio llm result" },
        var processTextImpl: (
            String?,
            String?,
            String?,
            String?,
            String?,
            String?,
            Boolean,
            Array<String>?,
            Boolean,
            String?,
            String?,
            String?
        ) -> String = { text, _, _, _, _, _, _, _, _, _, _, _ -> "processed:${text.orEmpty()}" },
        var unloadModelImpl: (String?) -> Unit = {},
        var unloadAllImpl: () -> Unit = {}
    ) : IAiInferenceService {
        var unloadedModels = mutableListOf<String?>()
        var unloadAllCalls = 0

        override fun ping(): Boolean = pingImpl()

        override fun warmModel(
            modelId: String?,
            modelPath: String?,
            languageCode: String?,
            hotwords: Array<String>?
        ): Boolean = warmModelImpl(modelId, modelPath, languageCode, hotwords)

        override fun transcribeWav(
            wavPath: String?,
            modelId: String?,
            modelPath: String?,
            languageCode: String?,
            initialPrompt: String?,
            translateToEnglish: Boolean,
            hotwords: Array<String>?
        ): String = transcribeWavImpl(
            wavPath,
            modelId,
            modelPath,
            languageCode,
            initialPrompt,
            translateToEnglish,
            hotwords
        )

        override fun transcribeAudioLlm(
            wavPath: String?,
            modelId: String?,
            modelPath: String?,
            voiceModeName: String?,
            languageCode: String?,
            multilingualLanguages: Array<String>?,
            customVocabulary: Array<String>?,
            dialectProfileName: String?,
            cursorContext: String?
        ): String = transcribeAudioLlmImpl(
            wavPath,
            modelId,
            modelPath,
            voiceModeName,
            languageCode,
            multilingualLanguages,
            customVocabulary,
            dialectProfileName,
            cursorContext
        )

        override fun processText(
            text: String?,
            actionName: String?,
            locale: String?,
            modelId: String?,
            modelPath: String?,
            customCleanupPrompt: String?,
            useSystemLanguageForCleanup: Boolean,
            customVocabulary: Array<String>?,
            autoBulletLists: Boolean,
            dialectProfileName: String?,
            voiceModeName: String?,
            fieldCategoryName: String?
        ): String = processTextImpl(
            text,
            actionName,
            locale,
            modelId,
            modelPath,
            customCleanupPrompt,
            useSystemLanguageForCleanup,
            customVocabulary,
            autoBulletLists,
            dialectProfileName,
            voiceModeName,
            fieldCategoryName
        )

        override fun unloadModel(modelPathOrId: String?) {
            unloadedModels += modelPathOrId
            unloadModelImpl(modelPathOrId)
        }

        override fun unloadAll() {
            unloadAllCalls++
            unloadAllImpl()
        }

        override fun asBinder(): IBinder? = null
    }

    private class FakeConnector(
        var bindBehavior: (IsolatedAiBinderCallbacks, Int) -> Boolean = { _, _ -> true }
    ) : IsolatedAiServiceConnector {
        val callbacksHistory = mutableListOf<IsolatedAiBinderCallbacks>()
        var bindCalls = 0
        var unbindCalls = 0

        override fun bind(callbacks: IsolatedAiBinderCallbacks): Boolean {
            bindCalls++
            callbacksHistory += callbacks
            return bindBehavior(callbacks, bindCalls)
        }

        override fun unbind() {
            unbindCalls++
        }

        val latestCallbacks: IsolatedAiBinderCallbacks
            get() = callbacksHistory.last()
    }

    @Test
    fun backoffPolicyCalculatesClampedExponentialDelays() {
        val policy = IsolatedAiBackoffPolicy(
            maxReconnectAttempts = 3,
            initialDelayMs = 100L,
            maxDelayMs = 350L,
            multiplier = 2.0
        )

        assertTrue(policy.canRetry(0))
        assertTrue(policy.canRetry(1))
        assertTrue(policy.canRetry(2))
        assertFalse(policy.canRetry(3))
        assertFalse(policy.canRetry(-1))

        assertEquals(100L, policy.delayForAttempt(-1))
        assertEquals(100L, policy.delayForAttempt(0))
        assertEquals(200L, policy.delayForAttempt(1))
        assertEquals(350L, policy.delayForAttempt(2))
        assertEquals(350L, policy.delayForAttempt(1000))
    }

    @Test
    fun clientDoesNotBindEagerlyOrOnUnloadWhenDisconnected() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val connector = FakeConnector()
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        assertEquals(IsolatedAiConnectionState.DISCONNECTED, client.connectionState.value)
        assertFalse(client.ping())
        client.unloadModel("whisper-small")
        client.unloadAll()
        assertEquals(0, connector.bindCalls)
    }

    @Test
    fun forwardsAllAidlMethodsWhenConnected() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fakeService = FakeAiService()
        val connector = FakeConnector { callbacks, _ ->
            callbacks.onConnected(fakeService)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        assertEquals(
            IsolatedAiOutcome.Success(true),
            client.warmModel("sherpa-de", "/models/sherpa", "de", setOf("Tapwing"))
        )
        assertTrue(client.ping())
        assertEquals(
            IsolatedAiOutcome.Success("hello world"),
            client.transcribeWav(
                wavPath = "/tmp/a.wav",
                modelId = "sherpa-de",
                modelPath = "/models/sherpa",
                languageCode = "de",
                initialPrompt = "prompt",
                translateToEnglish = false,
                hotwords = setOf("Tapwing")
            )
        )
        assertEquals(
            IsolatedAiOutcome.Success("audio llm result"),
            client.transcribeAudioLlm(
                wavPath = "/tmp/a.wav",
                modelId = "gemma-audio",
                modelPath = "/models/gemma",
                voiceModeName = "NATURAL_CLEANUP",
                languageCode = "de",
                multilingualLanguages = listOf("de", "en"),
                customVocabulary = setOf("Tapwing"),
                dialectProfileName = "STANDARD",
                cursorContext = "ctx"
            )
        )
        assertEquals(
            IsolatedAiOutcome.Success("processed:hi"),
            client.processText(
                text = "hi",
                actionName = "CLEANUP",
                locale = "de-DE",
                modelId = "llm-q4",
                modelPath = "/models/llm.gguf",
                dialectProfileName = "STANDARD",
                voiceModeName = "NATURAL_CLEANUP",
                fieldCategoryName = "GENERAL"
            )
        )

        client.unloadModel("llm-q4")
        client.unloadAll()
        assertEquals(listOf<String?>("llm-q4"), fakeService.unloadedModels)
        assertEquals(1, fakeService.unloadAllCalls)
        assertEquals(1, connector.bindCalls)
    }

    @Test
    fun deadObjectExceptionTriggersFallbackWithoutThrowingAndReconnects() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diagnostics = mutableListOf<String>()
        val deadService = FakeAiService(
            transcribeWavImpl = { _, _, _, _, _, _, _ -> throw DeadObjectException() }
        )
        val recoveredService = FakeAiService(
            transcribeWavImpl = { _, _, _, _, _, _, _ -> "recovered transcript" }
        )
        val connector = FakeConnector { callbacks, attempt ->
            callbacks.onConnected(if (attempt == 1) deadService else recoveredService)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            backoffPolicy = IsolatedAiBackoffPolicy(
                maxReconnectAttempts = 3,
                initialDelayMs = 100L,
                maxDelayMs = 500L
            ),
            ioDispatcher = dispatcher,
            onDiagnostic = { diagnostics += it }
        )

        // First call encounters DeadObjectException: must NOT throw, must fall back.
        val firstOutcome = client.transcribeWav("/tmp/1.wav", "m", "/m")
        assertTrue(firstOutcome is IsolatedAiOutcome.Fallback)
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (firstOutcome as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(IsolatedAiConnectionState.RECONNECTING, client.connectionState.value)
        assertEquals(1, connector.unbindCalls)
        assertTrue(diagnostics.contains("isolated_ai_dead_object"))

        // While reconnecting, callers fall back immediately without triggering duplicate binds.
        val whileReconnecting = client.processText(
            text = "draft",
            actionName = "CLEANUP",
            locale = "en",
            modelId = "llm",
            modelPath = "/llm",
            dialectProfileName = "STANDARD",
            voiceModeName = "NATURAL_CLEANUP",
            fieldCategoryName = "GENERAL"
        )
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (whileReconnecting as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(1, connector.bindCalls)

        // Advance past backoff delay so reconnect fires.
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, connector.bindCalls)
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)

        // Subsequent call succeeds on the newly bound :ai process.
        val secondOutcome = client.transcribeWav("/tmp/2.wav", "m", "/m")
        assertEquals(IsolatedAiOutcome.Success("recovered transcript"), secondOutcome)
    }

    @Test
    fun crashLoopHitsRetryLimitAndStopsInDegradedState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val diagnostics = mutableListOf<String>()
        val alwaysDyingService = FakeAiService(
            transcribeWavImpl = { _, _, _, _, _, _, _ -> throw DeadObjectException() }
        )
        val connector = FakeConnector { callbacks, _ ->
            callbacks.onConnected(alwaysDyingService)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            backoffPolicy = IsolatedAiBackoffPolicy(
                maxReconnectAttempts = 2,
                initialDelayMs = 100L,
                maxDelayMs = 400L
            ),
            ioDispatcher = dispatcher,
            onDiagnostic = { diagnostics += it }
        )

        // Attempt 1 (initial bind) -> dies -> schedules retry #1 (100 ms)
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (client.transcribeWav("/tmp/1.wav", "m", "/m") as IsolatedAiOutcome.Fallback).reason
        )
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, connector.bindCalls)

        // Attempt 2 -> dies -> schedules retry #2 (200 ms)
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (client.transcribeWav("/tmp/2.wav", "m", "/m") as IsolatedAiOutcome.Fallback).reason
        )
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(3, connector.bindCalls)

        // Attempt 3 -> dies -> retries exhausted -> DEGRADED (no further automatic retries)
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (client.transcribeWav("/tmp/3.wav", "m", "/m") as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(IsolatedAiConnectionState.DEGRADED, client.connectionState.value)
        assertTrue(diagnostics.contains("isolated_ai_reconnect_exhausted"))

        // Even after a long delay, no endless retry occurs.
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(3, connector.bindCalls)

        // Calls while degraded return SERVICE_UNAVAILABLE immediately.
        assertEquals(
            IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
            (client.transcribeWav("/tmp/4.wav", "m", "/m") as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(3, connector.bindCalls)
    }

    @Test
    fun staleBindingDiedDoesNotTearDownRecoveredConnectionOrDoubleCount() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val deadService = FakeAiService(
            transcribeWavImpl = { _, _, _, _, _, _, _ -> throw DeadObjectException() }
        )
        val healthyService = FakeAiService()
        val connector = FakeConnector { callbacks, attempt ->
            callbacks.onConnected(if (attempt == 1) deadService else healthyService)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            backoffPolicy = IsolatedAiBackoffPolicy(
                maxReconnectAttempts = 1,
                initialDelayMs = 50L,
                maxDelayMs = 200L
            ),
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        val first = client.transcribeWav("/tmp/1.wav", "m", "/m")
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (first as IsolatedAiOutcome.Fallback).reason
        )
        val staleCallbacks = connector.callbacksHistory[0]

        // Late onBindingDied for the same dead binding must NOT exhaust the retry budget.
        staleCallbacks.onBindingDied()
        assertEquals(IsolatedAiConnectionState.RECONNECTING, client.connectionState.value)

        advanceTimeBy(50L)
        runCurrent()
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)

        // Late callback arriving after reconnect must NOT drop the new healthy connection.
        staleCallbacks.onBindingDied()
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)
        assertEquals(IsolatedAiOutcome.Success("hello world"), client.transcribeWav("/tmp/2.wav", "m", "/m"))
    }

    @Test
    fun onBindingDiedTriggersReconnectAndSucceeds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service1 = FakeAiService()
        val service2 = FakeAiService(pingImpl = { true })
        val connector = FakeConnector { callbacks, attempt ->
            callbacks.onConnected(if (attempt == 1) service1 else service2)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            backoffPolicy = IsolatedAiBackoffPolicy(
                maxReconnectAttempts = 2,
                initialDelayMs = 100L,
                maxDelayMs = 200L
            ),
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        assertTrue(client.resetAndConnect() is IsolatedAiOutcome.Success)
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)

        connector.latestCallbacks.onBindingDied()
        assertEquals(IsolatedAiConnectionState.RECONNECTING, client.connectionState.value)
        assertFalse(client.ping())

        advanceTimeBy(100L)
        runCurrent()
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)
        assertTrue(client.ping())
    }

    @Test
    fun nullBindingMovesClientToDegradedAndResetRecovers() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val healthyService = FakeAiService()
        val connector = FakeConnector { callbacks, attempt ->
            if (attempt == 1) {
                callbacks.onNullBinding()
            } else {
                callbacks.onConnected(healthyService)
            }
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        val outcome = client.warmModel("m", "/m")
        assertTrue(outcome is IsolatedAiOutcome.Fallback)
        assertEquals(IsolatedAiConnectionState.DEGRADED, client.connectionState.value)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, connector.bindCalls)

        assertTrue(client.resetAndConnect() is IsolatedAiOutcome.Success)
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)
        assertEquals(2, connector.bindCalls)
    }

    @Test
    fun remoteAndInferenceErrorsMapToFallbackWithoutThrowing() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service = FakeAiService(
            transcribeWavImpl = { _, _, _, _, _, _, _ -> throw RemoteException("too large") },
            processTextImpl = { _, _, _, _, _, _, _, _, _, _, _, _ -> throw IllegalStateException("bad model") }
        )
        val connector = FakeConnector { callbacks, _ ->
            callbacks.onConnected(service)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        val remoteOutcome = client.transcribeWav("/tmp/a.wav", "m", "/m")
        assertEquals(
            IsolatedAiFallbackReason.REMOTE_ERROR,
            (remoteOutcome as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)

        val inferenceOutcome = client.processText(
            text = "hello",
            actionName = "CLEANUP",
            locale = "en",
            modelId = "llm",
            modelPath = "/llm",
            dialectProfileName = "STANDARD",
            voiceModeName = "NATURAL_CLEANUP",
            fieldCategoryName = "GENERAL"
        )
        assertEquals(
            IsolatedAiFallbackReason.INFERENCE_ERROR,
            (inferenceOutcome as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)
    }

    @Test
    fun bindRejectionFallsBackAndStopsAfterMaxRetries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val connector = FakeConnector { _, _ -> false }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            backoffPolicy = IsolatedAiBackoffPolicy(
                maxReconnectAttempts = 1,
                initialDelayMs = 100L,
                maxDelayMs = 200L
            ),
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        val first = client.warmModel("m", "/m")
        assertEquals(
            IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
            (first as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(IsolatedAiConnectionState.RECONNECTING, client.connectionState.value)

        advanceTimeBy(100L)
        runCurrent()
        assertEquals(2, connector.bindCalls)
        assertEquals(IsolatedAiConnectionState.DEGRADED, client.connectionState.value)
    }

    @Test
    fun disconnectUnloadsAndRemainsReusableWhileCloseDisablesClient() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val service = FakeAiService()
        val connector = FakeConnector { callbacks, _ ->
            callbacks.onConnected(service)
            true
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        assertTrue(client.resetAndConnect() is IsolatedAiOutcome.Success)
        client.disconnect()
        assertEquals(IsolatedAiConnectionState.DISCONNECTED, client.connectionState.value)
        assertEquals(1, service.unloadAllCalls)
        assertEquals(1, connector.unbindCalls)

        // Reusable after disconnect().
        assertTrue(client.resetAndConnect() is IsolatedAiOutcome.Success)
        assertEquals(2, connector.bindCalls)

        client.close()
        assertEquals(IsolatedAiConnectionState.DISCONNECTED, client.connectionState.value)
        assertEquals(2, connector.unbindCalls)

        val afterClose = client.transcribeWav("/tmp/a.wav", "m", "/m")
        assertEquals(
            IsolatedAiFallbackReason.SERVICE_UNAVAILABLE,
            (afterClose as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(2, connector.bindCalls)
    }
}
