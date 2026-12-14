// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ux

import com.tapwing.keyboard.data.SplitKeyboardMode
import com.tapwing.keyboard.settings.OnboardingFlow
import com.tapwing.keyboard.settings.OnboardingStep
import com.tapwing.keyboard.ui.keyboard.computeScaledRowHeightDp
import com.tapwing.keyboard.ui.keyboard.shouldUseSplitKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingAndDirectResizeTest {

    @Test
    fun onboarding_hasThreeBeginnerSteps() {
        assertEquals(3, OnboardingFlow.TOTAL_STEPS)
        assertEquals(3, OnboardingStep.entries.size)
    }

    @Test
    fun onboarding_resolveInitialStep_tracksImeActivationState() {
        assertEquals(
            OnboardingStep.ENABLE_KEYBOARD,
            OnboardingFlow.resolveInitialStep(imeEnabled = false, imeSelected = false)
        )
        assertEquals(
            OnboardingStep.SELECT_KEYBOARD,
            OnboardingFlow.resolveInitialStep(imeEnabled = true, imeSelected = false)
        )
        assertEquals(
            OnboardingStep.READY,
            OnboardingFlow.resolveInitialStep(imeEnabled = true, imeSelected = true)
        )
    }

    @Test
    fun onboarding_resolveAutoAdvanceStep_advancesMonotonically() {
        assertEquals(
            OnboardingStep.SELECT_KEYBOARD,
            OnboardingFlow.resolveAutoAdvanceStep(
                current = OnboardingStep.ENABLE_KEYBOARD,
                imeEnabled = true,
                imeSelected = false
            )
        )
        assertEquals(
            OnboardingStep.READY,
            OnboardingFlow.resolveAutoAdvanceStep(
                current = OnboardingStep.ENABLE_KEYBOARD,
                imeEnabled = true,
                imeSelected = true
            )
        )
        assertEquals(
            OnboardingStep.READY,
            OnboardingFlow.resolveAutoAdvanceStep(
                current = OnboardingStep.SELECT_KEYBOARD,
                imeEnabled = true,
                imeSelected = true
            )
        )
        assertEquals(
            OnboardingStep.READY,
            OnboardingFlow.resolveAutoAdvanceStep(
                current = OnboardingStep.READY,
                imeEnabled = false,
                imeSelected = false
            )
        )
    }

    @Test
    fun onboarding_recommendedBeginnerVoiceModel_returnsPinnedSherpaModelForDeAndEn() {
        val deModel = OnboardingFlow.recommendedBeginnerVoiceModel("de")
        val enModel = OnboardingFlow.recommendedBeginnerVoiceModel("en")

        assertTrue(deModel.kind.isSherpa)
        assertTrue(deModel.exactSizeBytes > 0L)
        assertEquals(64, deModel.sha256.length)
        assertTrue(deModel.supportsLocale("de"))

        assertTrue(enModel.kind.isSherpa)
        assertTrue(enModel.exactSizeBytes > 0L)
        assertEquals(64, enModel.sha256.length)
        assertTrue(enModel.supportsLocale("en"))
    }

    @Test
    fun directResize_scaledRowHeight_respectsMinMaxScaleAndClamps() {
        val compact = computeScaledRowHeightDp(
            presetRowHeightDp = 48,
            scalePercent = 75,
            showNumberRow = false,
            isNumpadPage = false
        )
        val normal = computeScaledRowHeightDp(
            presetRowHeightDp = 48,
            scalePercent = 100,
            showNumberRow = false,
            isNumpadPage = false
        )
        val tall = computeScaledRowHeightDp(
            presetRowHeightDp = 48,
            scalePercent = 135,
            showNumberRow = false,
            isNumpadPage = false
        )

        assertTrue(compact < normal)
        assertTrue(normal < tall)
        assertTrue(compact >= 33f)
        assertTrue(tall <= 74f)
    }

    @Test
    fun oneHanded_disablesSplitKeyboardEvenOnLargeScreens() {
        assertFalse(
            shouldUseSplitKeyboard(
                mode = SplitKeyboardMode.ALWAYS,
                smallestScreenWidthDp = 720,
                isOneHanded = true,
                isNumpad = false
            )
        )
        assertTrue(
            shouldUseSplitKeyboard(
                mode = SplitKeyboardMode.AUTO,
                smallestScreenWidthDp = 720,
                isOneHanded = false,
                isNumpad = false
            )
        )
    }
}
