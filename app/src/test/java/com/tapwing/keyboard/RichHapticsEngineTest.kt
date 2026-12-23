// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ui.keyboard.RichHapticsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RichHapticsEngineTest {

    @Test
    fun compositionOnlyOnApi31WithSupportedPrimitives() {
        assertTrue(
            RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 100, apiLevel = 31, primitivesSupported = true)
                .useComposition
        )
        assertFalse(
            RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 100, apiLevel = 30, primitivesSupported = true)
                .useComposition
        )
        assertFalse(
            RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 100, apiLevel = 35, primitivesSupported = false)
                .useComposition
        )
    }

    @Test
    fun kindsMapToDistinctPrimitivesAndFallbacks() {
        assertEquals(RichHapticsEngine.PRIMITIVE_LOW_TICK, RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 100, 31, true).primitive)
        assertEquals(RichHapticsEngine.PRIMITIVE_CLICK, RichHapticsEngine.decide(RichHapticsEngine.Kind.CONFIRM, 100, 31, true).primitive)
        assertEquals(RichHapticsEngine.PRIMITIVE_THUD, RichHapticsEngine.decide(RichHapticsEngine.Kind.SOFT, 100, 31, true).primitive)
        assertEquals(RichHapticsEngine.PRIMITIVE_TICK, RichHapticsEngine.decide(RichHapticsEngine.Kind.TRACKPAD_TICK, 100, 31, true).primitive)
        assertEquals(RichHapticsEngine.FALLBACK_CONFIRM, RichHapticsEngine.decide(RichHapticsEngine.Kind.CONFIRM, 100, 29, false).fallbackConstant)
        assertEquals(RichHapticsEngine.FALLBACK_CLOCK_TICK, RichHapticsEngine.decide(RichHapticsEngine.Kind.TRACKPAD_TICK, 100, 29, false).fallbackConstant)
    }

    @Test
    fun intensityIsClampedToSliderRange() {
        assertEquals(10, RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 0, 31, true).amplitudePercent)
        assertEquals(100, RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 250, 31, true).amplitudePercent)
        assertEquals(42, RichHapticsEngine.decide(RichHapticsEngine.Kind.LETTER, 42, 31, true).amplitudePercent)
    }

    @Test
    fun hardwareBlurGateSuppressesPowerSaveAndHighContrast() {
        assertTrue(RichHapticsEngine.shouldUseHardwareBlur(apiLevel = 31, powerSaveMode = false, highContrast = false))
        assertFalse(RichHapticsEngine.shouldUseHardwareBlur(apiLevel = 30, powerSaveMode = false, highContrast = false))
        assertFalse(RichHapticsEngine.shouldUseHardwareBlur(apiLevel = 35, powerSaveMode = true, highContrast = false))
        assertFalse(RichHapticsEngine.shouldUseHardwareBlur(apiLevel = 35, powerSaveMode = false, highContrast = true))
    }
}
