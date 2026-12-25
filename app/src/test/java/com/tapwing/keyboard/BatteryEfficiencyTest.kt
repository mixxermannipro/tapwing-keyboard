// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.os.DeadObjectException
import android.os.IBinder
import com.tapwing.keyboard.ai.IAiInferenceService
import com.tapwing.keyboard.ai.IsolatedAiBackoffPolicy
import com.tapwing.keyboard.ai.IsolatedAiBinderCallbacks
import com.tapwing.keyboard.ai.IsolatedAiClient
import com.tapwing.keyboard.ai.IsolatedAiConnectionState
import com.tapwing.keyboard.ai.IsolatedAiFallbackReason
import com.tapwing.keyboard.ai.IsolatedAiOutcome
import com.tapwing.keyboard.ai.IsolatedAiServiceConnector
import com.tapwing.keyboard.ime.PowerEfficiencyPolicy
import com.tapwing.keyboard.ime.teardownEnginesForScreenOff
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BatteryEfficiencyTest {

    @Test
    fun diskRefreshThrottlesWithinCooldownWindow() {
        assertTrue(PowerEfficiencyPolicy.shouldRefreshDiskState(lastRefreshElapsedMs = -1L, nowElapsedMs = 0L))
        assertFalse(
            PowerEfficiencyPolicy.shouldRefreshDiskState(
                lastRefreshElapsedMs = 10_000L,
                nowElapsedMs = 25_000L,
                cooldownMs = 30_000L
            )
        )
        assertTrue(
            PowerEfficiencyPolicy.shouldRefreshDiskState(
                lastRefreshElapsedMs = 10_000L,
                nowElapsedMs = 40_000L,
                cooldownMs = 30_000L
            )
        )
    }

    @Test
    fun decorativeVoiceAnimationsDisableWhenIdlePausedOrPowerSave() {
        assertTrue(
            PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(
                isListening = true,
                isPaused = false,
                isPowerSaveMode = false
            )
        )
        assertFalse(
            PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(
                isListening = false,
                isPaused = false,
                isPowerSaveMode = false
            )
        )
        assertFalse(
            PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(
                isListening = true,
                isPaused = true,
                isPowerSaveMode = false
            )
        )
        assertFalse(
            PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(
                isListening = true,
                isPaused = false,
                isPowerSaveMode = true
            )
        )
    }

    @Test
    fun idleUnloadTimeoutShortensInPowerSaveMode() {
        assertEquals(PowerEfficiencyPolicy.NORMAL_IDLE_UNLOAD_MS, PowerEfficiencyPolicy.idleUnloadTimeoutMs(false))
        assertEquals(PowerEfficiencyPolicy.POWER_SAVE_IDLE_UNLOAD_MS, PowerEfficiencyPolicy.idleUnloadTimeoutMs(true))
        assertTrue(PowerEfficiencyPolicy.idleUnloadTimeoutMs(true) < PowerEfficiencyPolicy.idleUnloadTimeoutMs(false))
    }

    @Test
    fun imeServiceDoesNotEagerlyWarmModelsOnKeyboardOpenAndStopsClockOnFinish() {
        val imeFile = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt",
            "src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt"
        )
        assertTrue("Missing TapwingInputMethodService.kt", imeFile != null)
        val source = imeFile!!.readText()

        assertFalse(
            "TapwingInputMethodService must not eagerly warm heavy native speech models on every keyboard open",
            "warmInstalledLocalModel(" in source
        )
        assertFalse(
            "TapwingInputMethodService must not eagerly probe on-device SpeechRecognizer on every keyboard open",
            "prepareOfflineSpeech(" in source
        )
        assertTrue(
            "onFinishInputView must transition lifecycle to ON_STOP to pause Compose frame clock",
            "Lifecycle.Event.ON_STOP" in source
        )
        assertTrue(
            "TapwingInputMethodService must unload native models on ACTION_SCREEN_OFF",
            "Intent.ACTION_SCREEN_OFF" in source
        )
        assertTrue(
            "TapwingInputMethodService must wire IsolatedAiClient into VoiceCaptureTranscriber and WritingToolsEngine",
            "VoiceCaptureTranscriber.attachIsolatedAiClient(isolatedAiClient)" in source &&
                "isolatedAiClient = isolatedAiClient" in source
        )
        assertTrue(
            "TapwingInputMethodService must tear down isolated and local engines on ACTION_SCREEN_OFF",
            "teardownEnginesForScreenOff(" in source
        )
        assertTrue(
            "TapwingInputMethodService must detach and close IsolatedAiClient in onDestroy",
            "VoiceCaptureTranscriber.detachIsolatedAiClient(isolatedAiClient)" in source &&
                "isolatedAiClient.close()" in source
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun screenOffTeardownUnloadsAndDisconnectsIsolatedAiAndLocalEngines() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var unloadAllCalls = 0
        var bindCalls = 0
        var unbindCalls = 0
        var failWithDeadObject = false

        val fakeService = object : IAiInferenceService {
            override fun ping(): Boolean = true
            override fun warmModel(modelId: String?, modelPath: String?, languageCode: String?, hotwords: Array<String>?) = true
            override fun transcribeWav(
                wavPath: String?,
                modelId: String?,
                modelPath: String?,
                languageCode: String?,
                initialPrompt: String?,
                translateToEnglish: Boolean,
                hotwords: Array<String>?
            ): String {
                if (failWithDeadObject) throw DeadObjectException()
                return "ok"
            }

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
            ): String = "ok"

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
            ): String = "ok"

            override fun unloadModel(modelPathOrId: String?) {}
            override fun unloadAll() {
                unloadAllCalls++
            }

            override fun asBinder(): IBinder? = null
        }
        val connector = object : IsolatedAiServiceConnector {
            override fun bind(callbacks: IsolatedAiBinderCallbacks): Boolean {
                bindCalls++
                callbacks.onConnected(fakeService)
                return true
            }

            override fun unbind() {
                unbindCalls++
            }
        }
        val client = IsolatedAiClient(
            connector = connector,
            scope = backgroundScope,
            backoffPolicy = IsolatedAiBackoffPolicy(
                maxReconnectAttempts = 3,
                initialDelayMs = 200L,
                maxDelayMs = 1_000L
            ),
            ioDispatcher = dispatcher,
            onDiagnostic = {}
        )

        val events = mutableListOf<String>()
        // Screen-off while already disconnected must never bind or wake :ai.
        teardownEnginesForScreenOff(
            isolatedAiClient = client,
            cancelVoice = { events += "cancel_voice" },
            clearSensitiveClipboard = { events += "clear_clipboard" },
            clearKeyCache = { events += "clear_keys" },
            unloadLocalEngines = { events += "unload_local" }
        )
        assertEquals(0, bindCalls)
        assertEquals(0, unloadAllCalls)
        assertEquals(IsolatedAiConnectionState.DISCONNECTED, client.connectionState.value)
        assertEquals(listOf("cancel_voice", "clear_clipboard", "clear_keys", "unload_local"), events)

        // Screen-off while connected transitions CONNECTED -> DISCONNECTED, unloads and unbinds.
        assertTrue(client.resetAndConnect() is IsolatedAiOutcome.Success)
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)
        events.clear()
        teardownEnginesForScreenOff(
            isolatedAiClient = client,
            cancelVoice = { events += "cancel_voice" },
            clearSensitiveClipboard = { events += "clear_clipboard" },
            clearKeyCache = { events += "clear_keys" },
            unloadLocalEngines = { events += "unload_local" }
        )
        assertEquals(IsolatedAiConnectionState.DISCONNECTED, client.connectionState.value)
        assertEquals(1, unloadAllCalls)
        assertEquals(1, unbindCalls)
        assertEquals(listOf("cancel_voice", "clear_clipboard", "clear_keys", "unload_local"), events)

        // Client stays reusable after screen turns back on.
        assertTrue(client.resetAndConnect() is IsolatedAiOutcome.Success)
        assertEquals(IsolatedAiConnectionState.CONNECTED, client.connectionState.value)
        assertEquals(2, bindCalls)

        // Screen-off while RECONNECTING cancels the pending reconnect so :ai does not respawn.
        failWithDeadObject = true
        val diedOutcome = client.transcribeWav("/tmp/a.wav", "m", "/m")
        assertEquals(
            IsolatedAiFallbackReason.PROCESS_DIED,
            (diedOutcome as IsolatedAiOutcome.Fallback).reason
        )
        assertEquals(IsolatedAiConnectionState.RECONNECTING, client.connectionState.value)
        teardownEnginesForScreenOff(
            isolatedAiClient = client,
            unloadLocalEngines = {}
        )
        assertEquals(IsolatedAiConnectionState.DISCONNECTED, client.connectionState.value)
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(2, bindCalls)
    }

    @Test
    fun suggestionStripGatesInfiniteAnimationsBehindPowerEfficiencyPolicy() {
        val stripFile = locateFile(
            "app/src/main/java/com/tapwing/keyboard/ui/keyboard/SuggestionStrip.kt",
            "src/main/java/com/tapwing/keyboard/ui/keyboard/SuggestionStrip.kt"
        )
        assertTrue("Missing SuggestionStrip.kt", stripFile != null)
        val source = stripFile!!.readText()
        assertTrue(
            "SuggestionStrip infinite transitions must be gated by PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation",
            "PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation" in source
        )
    }

    private fun locateFile(vararg candidates: String): File? =
        candidates.map(::File).firstOrNull { it.isFile }
}
