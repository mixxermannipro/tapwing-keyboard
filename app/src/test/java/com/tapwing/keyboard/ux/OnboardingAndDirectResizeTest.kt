// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ux

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.data.SplitKeyboardMode
import com.tapwing.keyboard.settings.EnableKeyboardAction
import com.tapwing.keyboard.settings.EnableKeyboardExplainerState
import com.tapwing.keyboard.settings.OnboardingFlow
import com.tapwing.keyboard.settings.OnboardingPlayground
import com.tapwing.keyboard.settings.OnboardingStep
import com.tapwing.keyboard.settings.PlaygroundPrompt
import com.tapwing.keyboard.settings.PlaygroundState
import com.tapwing.keyboard.settings.PlaygroundStatus
import com.tapwing.keyboard.ui.keyboard.computeScaledRowHeightDp
import com.tapwing.keyboard.ui.keyboard.shouldUseSplitKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun onboarding_selectRecommendedSpeechModel_matrixFitsRamBudgetAndLocale() {
        val expectedModelIds = mapOf(
            (2 to "de") to "sherpa-streaming-zipformer-de",
            (2 to "en") to "whisper-tiny-q5_1",
            (2 to "fr") to "whisper-tiny-q5_1",
            (2 to "es") to "whisper-tiny-q5_1",
            (4 to "de") to "sherpa-fastconformer-de-pc-int8",
            (4 to "en") to "sherpa-canary-180m-flash-int8",
            (4 to "fr") to "sherpa-canary-180m-flash-int8",
            (4 to "es") to "sherpa-canary-180m-flash-int8",
            (8 to "de") to "sherpa-parakeet-ultra-0.6b-int8",
            (8 to "en") to "sherpa-parakeet-v2-en-int8",
            (8 to "fr") to "sherpa-parakeet-ultra-0.6b-int8",
            (8 to "es") to "sherpa-parakeet-ultra-0.6b-int8"
        )

        for (ramGb in listOf(2, 4, 8)) {
            for (lang in listOf("de", "en", "fr", "es")) {
                val selected = OnboardingFlow.selectRecommendedSpeechModel(
                    models = LocalModelCatalog.speechModels,
                    totalRamGb = ramGb,
                    languageCode = lang
                )
                assertNotNull("Expected model for $ramGb GB / $lang", selected)
                requireNotNull(selected)
                assertTrue("Expected speech model for $ramGb GB / $lang", selected.kind.isSpeechModel)
                assertTrue(
                    "Model ${selected.id} requires ${selected.minRamGb} GB > budget $ramGb GB",
                    selected.minRamGb <= ramGb
                )
                assertTrue(
                    "Model ${selected.id} does not support locale $lang",
                    selected.supportsLocale(lang)
                )
                assertEquals(
                    "Unexpected model for $ramGb GB / $lang",
                    expectedModelIds[ramGb to lang],
                    selected.id
                )
                assertTrue(selected.exactSizeBytes > 0L)
                assertEquals(64, selected.sha256.length)
            }
        }
    }

    @Test
    fun onboarding_selectRecommendedSpeechModel_normalizesRegionalLocalesAndNonEuFallbacks() {
        val deAt4 = OnboardingFlow.selectRecommendedSpeechModel(LocalModelCatalog.speechModels, 4, "de-AT")
        val enGb8 = OnboardingFlow.selectRecommendedSpeechModel(LocalModelCatalog.speechModels, 8, "en-GB")
        val frCa4 = OnboardingFlow.selectRecommendedSpeechModel(LocalModelCatalog.speechModels, 4, "fr-CA")
        val esMx8 = OnboardingFlow.selectRecommendedSpeechModel(LocalModelCatalog.speechModels, 8, "es-MX")
        val ja8 = OnboardingFlow.selectRecommendedSpeechModel(LocalModelCatalog.speechModels, 8, "ja-JP")

        assertEquals("sherpa-fastconformer-de-pc-int8", deAt4?.id)
        assertEquals("sherpa-parakeet-v2-en-int8", enGb8?.id)
        assertEquals("sherpa-canary-180m-flash-int8", frCa4?.id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", esMx8?.id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", ja8?.id)
    }

    @Test
    fun onboarding_selectRecommendedSpeechModel_neverExceedsRamBudgetOrPicksNonSpeechModels() {
        assertNull(
            OnboardingFlow.selectRecommendedSpeechModel(
                models = LocalModelCatalog.speechModels,
                totalRamGb = 1,
                languageCode = "de"
            )
        )
        assertNull(
            OnboardingFlow.selectRecommendedSpeechModel(
                models = LocalModelCatalog.llmModels + LocalModelCatalog.audioLlmModels,
                totalRamGb = 16,
                languageCode = "en"
            )
        )
        assertNull(
            OnboardingFlow.selectRecommendedSpeechModel(
                models = LocalModelCatalog.allModels,
                totalRamGb = 0,
                languageCode = "fr"
            )
        )
    }

    @Test
    fun onboarding_step1_showsPrivacyExplainerBeforeSystemSettingsIntent() {
        val events = mutableListOf<String>()
        var explainerState = EnableKeyboardExplainerState.NOT_SHOWN

        // First tap while Tapwing is not enabled must show the explainer, never open settings.
        val (afterFirstTap, firstAction) = OnboardingFlow.onEnableKeyboardClick(
            imeEnabled = false,
            explainerState = explainerState
        )
        explainerState = afterFirstTap
        events += firstAction.name

        assertEquals(EnableKeyboardExplainerState.VISIBLE, explainerState)
        assertEquals(EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER, firstAction)
        assertEquals(listOf(EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER.name), events)

        // Confirming the visible explainer is what unlocks the system settings intent.
        val (afterConfirm, confirmAction) = OnboardingFlow.onConfirmPrivacyExplainer(explainerState)
        explainerState = afterConfirm
        if (confirmAction != null) events += confirmAction.name

        assertEquals(EnableKeyboardExplainerState.CONFIRMED, explainerState)
        assertEquals(EnableKeyboardAction.OPEN_SYSTEM_SETTINGS, confirmAction)
        assertEquals(
            listOf(
                EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER.name,
                EnableKeyboardAction.OPEN_SYSTEM_SETTINGS.name
            ),
            events
        )
        assertTrue(
            events.indexOf(EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER.name) <
                events.indexOf(EnableKeyboardAction.OPEN_SYSTEM_SETTINGS.name)
        )
    }

    @Test
    fun onboarding_step1_dismissingExplainerStaysBlockedUntilConfirmed() {
        val (visibleState, firstAction) = OnboardingFlow.onEnableKeyboardClick(
            imeEnabled = false,
            explainerState = EnableKeyboardExplainerState.NOT_SHOWN
        )
        assertEquals(EnableKeyboardExplainerState.VISIBLE, visibleState)
        assertEquals(EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER, firstAction)

        val dismissedState = OnboardingFlow.onDismissPrivacyExplainer()
        assertEquals(EnableKeyboardExplainerState.NOT_SHOWN, dismissedState)

        // Confirm cannot fire when the explainer is not visible.
        val (unchangedState, blockedAction) = OnboardingFlow.onConfirmPrivacyExplainer(dismissedState)
        assertEquals(EnableKeyboardExplainerState.NOT_SHOWN, unchangedState)
        assertNull(blockedAction)

        // A subsequent tap shows the explainer again rather than bypassing it.
        val (reopenedState, retryAction) = OnboardingFlow.onEnableKeyboardClick(
            imeEnabled = false,
            explainerState = dismissedState
        )
        assertEquals(EnableKeyboardExplainerState.VISIBLE, reopenedState)
        assertEquals(EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER, retryAction)
    }

    @Test
    fun onboarding_step1_opensSettingsDirectlyWhenAlreadyEnabledOrConfirmed() {
        val (enabledState, enabledAction) = OnboardingFlow.onEnableKeyboardClick(
            imeEnabled = true,
            explainerState = EnableKeyboardExplainerState.NOT_SHOWN
        )
        assertEquals(EnableKeyboardExplainerState.NOT_SHOWN, enabledState)
        assertEquals(EnableKeyboardAction.OPEN_SYSTEM_SETTINGS, enabledAction)

        val (confirmedState, confirmedAction) = OnboardingFlow.onEnableKeyboardClick(
            imeEnabled = false,
            explainerState = EnableKeyboardExplainerState.CONFIRMED
        )
        assertEquals(EnableKeyboardExplainerState.CONFIRMED, confirmedState)
        assertEquals(EnableKeyboardAction.OPEN_SYSTEM_SETTINGS, confirmedAction)
    }

    @Test
    fun onboarding_playground_bothPromptsAreReachableAndKeepSeparateDrafts() {
        var fakeClockMs = 1_000L
        var state = PlaygroundState()

        assertEquals(PlaygroundStatus.IDLE, state.status)
        assertEquals(PlaygroundPrompt.SWIPE_OR_TYPE, state.activePrompt)
        assertEquals(OnboardingPlayground.DURATION_SECONDS, state.remainingSeconds)

        // Selecting prompt 2 directly starts the 15s timer and switches active prompt.
        state = OnboardingPlayground.selectPrompt(state, PlaygroundPrompt.DICTATE_SELF_CORRECTION, fakeClockMs)
        assertEquals(PlaygroundStatus.RUNNING, state.status)
        assertEquals(PlaygroundPrompt.DICTATE_SELF_CORRECTION, state.activePrompt)
        assertEquals(1_000L, state.startedAtMs)

        // Updating draft on prompt 2 keeps prompt 1 draft isolated.
        fakeClockMs = 3_000L
        state = OnboardingPlayground.updateDraft(
            state = state,
            prompt = PlaygroundPrompt.DICTATE_SELF_CORRECTION,
            text = "let's meet at 7 PM",
            nowMs = fakeClockMs
        )
        assertEquals("let's meet at 7 PM", state.dictationDraft)
        assertEquals("", state.swipeDraft)
        assertEquals(13, state.remainingSeconds)

        // Switching back to prompt 1 keeps timer running and allows separate input.
        fakeClockMs = 5_000L
        state = OnboardingPlayground.selectPrompt(state, PlaygroundPrompt.SWIPE_OR_TYPE, fakeClockMs)
        assertEquals(PlaygroundPrompt.SWIPE_OR_TYPE, state.activePrompt)
        assertEquals(11, state.remainingSeconds)

        state = OnboardingPlayground.updateDraft(
            state = state,
            prompt = PlaygroundPrompt.SWIPE_OR_TYPE,
            text = "Good morning",
            nowMs = fakeClockMs
        )
        assertEquals("Good morning", state.swipeDraft)
        assertEquals("let's meet at 7 PM", state.dictationDraft)
        assertFalse(state.isReadyToFinish)
    }

    @Test
    fun onboarding_playground_completingBothPromptsTransitionsToReadyFinish() {
        var fakeClockMs = 10_000L
        var state = OnboardingPlayground.start(PlaygroundState(), fakeClockMs)

        // Completing prompt 1 advances to prompt 2 without finishing yet.
        fakeClockMs = 12_000L
        state = OnboardingPlayground.completePrompt(state, PlaygroundPrompt.SWIPE_OR_TYPE, fakeClockMs)
        assertEquals(PlaygroundStatus.RUNNING, state.status)
        assertEquals(setOf(PlaygroundPrompt.SWIPE_OR_TYPE), state.completedPrompts)
        assertEquals(PlaygroundPrompt.DICTATE_SELF_CORRECTION, state.activePrompt)
        assertFalse(state.isReadyToFinish)

        // Completing prompt 2 finishes cleanly into the READY finish state.
        fakeClockMs = 14_500L
        state = OnboardingPlayground.completePrompt(state, PlaygroundPrompt.DICTATE_SELF_CORRECTION, fakeClockMs)
        assertEquals(PlaygroundStatus.COMPLETED, state.status)
        assertEquals(PlaygroundPrompt.entries.toSet(), state.completedPrompts)
        assertEquals(0, state.remainingSeconds)
        assertTrue(state.isReadyToFinish)
        assertEquals(1f, OnboardingPlayground.elapsedProgress(state), 0.001f)
    }

    @Test
    fun onboarding_playground_timerCountsDownDeterministicallyWithFakeClock() {
        var fakeClockMs = 50_000L
        var state = OnboardingPlayground.start(PlaygroundState(), fakeClockMs)

        assertEquals(15, state.remainingSeconds)
        assertEquals(0f, OnboardingPlayground.elapsedProgress(state), 0.001f)

        // Tick before start (clock skew) clamps safely to full duration.
        state = OnboardingPlayground.tick(state, 49_500L)
        assertEquals(15, state.remainingSeconds)
        assertEquals(PlaygroundStatus.RUNNING, state.status)

        // Advance 5 seconds -> 10 seconds left.
        fakeClockMs = 55_000L
        state = OnboardingPlayground.tick(state, fakeClockMs)
        assertEquals(10, state.remainingSeconds)
        assertEquals(PlaygroundStatus.RUNNING, state.status)
        assertEquals(5f / 15f, OnboardingPlayground.elapsedProgress(state), 0.001f)

        // Advance to 14.2 seconds -> rounds up to 1s remaining.
        fakeClockMs = 64_200L
        state = OnboardingPlayground.tick(state, fakeClockMs)
        assertEquals(1, state.remainingSeconds)
        assertEquals(PlaygroundStatus.RUNNING, state.status)
        assertFalse(state.isReadyToFinish)

        // Advance to 15.0 seconds -> completes cleanly into READY finish state.
        fakeClockMs = 65_000L
        state = OnboardingPlayground.tick(state, fakeClockMs)
        assertEquals(0, state.remainingSeconds)
        assertEquals(PlaygroundStatus.COMPLETED, state.status)
        assertTrue(state.isReadyToFinish)
        assertEquals(1f, OnboardingPlayground.elapsedProgress(state), 0.001f)

        // Further ticks stay completed and reset returns cleanly to IDLE.
        state = OnboardingPlayground.tick(state, 80_000L)
        assertEquals(PlaygroundStatus.COMPLETED, state.status)
        assertEquals(0, state.remainingSeconds)

        val resetState = OnboardingPlayground.reset()
        assertEquals(PlaygroundStatus.IDLE, resetState.status)
        assertEquals(15, resetState.remainingSeconds)
        assertTrue(resetState.completedPrompts.isEmpty())
        assertFalse(resetState.isReadyToFinish)
    }

    @Test
    fun onboarding_playground_typingAutoStartsFromIdleAndRestartClearsState() {
        val started = OnboardingPlayground.updateDraft(
            state = PlaygroundState(),
            prompt = PlaygroundPrompt.SWIPE_OR_TYPE,
            text = "hi",
            nowMs = 2_000L
        )
        assertEquals(PlaygroundStatus.RUNNING, started.status)
        assertEquals(2_000L, started.startedAtMs)
        assertEquals("hi", started.swipeDraft)

        val completed = OnboardingPlayground.tick(started, 17_000L)
        assertEquals(PlaygroundStatus.COMPLETED, completed.status)
        assertTrue(completed.isReadyToFinish)

        // Typing after completion keeps READY finish state intact.
        val afterComplete = OnboardingPlayground.updateDraft(
            state = completed,
            prompt = PlaygroundPrompt.SWIPE_OR_TYPE,
            text = "hi there",
            nowMs = 18_000L
        )
        assertEquals(PlaygroundStatus.COMPLETED, afterComplete.status)
        assertTrue(afterComplete.isReadyToFinish)
        assertEquals("hi there", afterComplete.swipeDraft)

        // Starting again from COMPLETED resets prompts and drafts cleanly.
        val restarted = OnboardingPlayground.start(afterComplete, 20_000L)
        assertEquals(PlaygroundStatus.RUNNING, restarted.status)
        assertEquals(20_000L, restarted.startedAtMs)
        assertEquals(15, restarted.remainingSeconds)
        assertEquals("", restarted.swipeDraft)
        assertEquals("", restarted.dictationDraft)
        assertTrue(restarted.completedPrompts.isEmpty())
        assertFalse(restarted.isReadyToFinish)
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
