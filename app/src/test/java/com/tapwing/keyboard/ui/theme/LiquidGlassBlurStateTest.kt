// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.theme

import com.tapwing.keyboard.ui.keyboard.RichHapticsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassBlurStateTest {

    @Test
    fun blurEnabledOnlyWhenLiquidGlassAndGateAllow() {
        val enabled = resolveLiquidGlassBlurState(
            appleLiquidGlass = true,
            apiLevel = 31,
            powerSaveMode = false,
            highContrast = false,
            crossWindowBlurEnabled = false
        )
        assertTrue(enabled.hardwareBlurEnabled)
        assertEquals(LIQUID_GLASS_SURFACE_BLUR_DP, enabled.surfaceBlurRadiusDp, 0.001f)
        assertEquals(0f, enabled.windowBlurRadiusDp, 0.001f)

        val withWindowBlur = resolveLiquidGlassBlurState(
            appleLiquidGlass = true,
            apiLevel = 35,
            powerSaveMode = false,
            highContrast = false,
            crossWindowBlurEnabled = true
        )
        assertTrue(withWindowBlur.hardwareBlurEnabled)
        assertEquals(LIQUID_GLASS_SURFACE_BLUR_DP, withWindowBlur.surfaceBlurRadiusDp, 0.001f)
        assertEquals(LIQUID_GLASS_WINDOW_BLUR_DP, withWindowBlur.windowBlurRadiusDp, 0.001f)
    }

    @Test
    fun blurDisabledWithoutLiquidGlassMode() {
        val state = resolveLiquidGlassBlurState(
            appleLiquidGlass = false,
            apiLevel = 35,
            powerSaveMode = false,
            highContrast = false,
            crossWindowBlurEnabled = true
        )
        assertFalse(state.hardwareBlurEnabled)
        assertEquals(0f, state.surfaceBlurRadiusDp, 0.001f)
        assertEquals(0f, state.windowBlurRadiusDp, 0.001f)
    }

    @Test
    fun blurSuppressedBelowApi31InPowerSaveAndInHighContrast() {
        val api30 = resolveLiquidGlassBlurState(
            appleLiquidGlass = true,
            apiLevel = 30,
            powerSaveMode = false,
            highContrast = false,
            crossWindowBlurEnabled = true
        )
        val powerSave = resolveLiquidGlassBlurState(
            appleLiquidGlass = true,
            apiLevel = 35,
            powerSaveMode = true,
            highContrast = false,
            crossWindowBlurEnabled = true
        )
        val highContrast = resolveLiquidGlassBlurState(
            appleLiquidGlass = true,
            apiLevel = 35,
            powerSaveMode = false,
            highContrast = true,
            crossWindowBlurEnabled = true
        )

        listOf(api30, powerSave, highContrast).forEach { state ->
            assertFalse(state.hardwareBlurEnabled)
            assertEquals(0f, state.surfaceBlurRadiusDp, 0.001f)
            assertEquals(0f, state.windowBlurRadiusDp, 0.001f)
        }
    }

    @Test
    fun liquidGlassBlurStateMatchesRichHapticsGateMatrix() {
        val apiLevels = listOf(29, 30, 31, 34, 35)
        val flags = listOf(false, true)
        for (api in apiLevels) {
            for (powerSave in flags) {
                for (highContrast in flags) {
                    val expected = RichHapticsEngine.shouldUseHardwareBlur(
                        apiLevel = api,
                        powerSaveMode = powerSave,
                        highContrast = highContrast
                    )
                    val actual = resolveLiquidGlassBlurState(
                        appleLiquidGlass = true,
                        apiLevel = api,
                        powerSaveMode = powerSave,
                        highContrast = highContrast,
                        crossWindowBlurEnabled = true
                    )
                    assertEquals(expected, actual.hardwareBlurEnabled)
                    assertEquals(if (expected) LIQUID_GLASS_SURFACE_BLUR_DP else 0f, actual.surfaceBlurRadiusDp, 0.001f)
                    assertEquals(if (expected) LIQUID_GLASS_WINDOW_BLUR_DP else 0f, actual.windowBlurRadiusDp, 0.001f)
                }
            }
        }
    }
}
