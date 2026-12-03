// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ime.PowerEfficiencyPolicy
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
