// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.keyboard.SuggestionStrip
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.voice.VoiceUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SuggestionStripHoldToTalkInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun mountStrip(
        onStartVoice: () -> Unit = {},
        onHoldStartVoice: () -> Boolean = { true },
        onHoldReleaseVoice: () -> Unit = {},
        onFinishVoice: () -> Unit = {},
        onCancelVoice: () -> Unit = {},
        stateHolder: androidx.compose.runtime.MutableState<VoiceUiState> = mutableStateOf(VoiceUiState())
    ) {
        composeRule.setContent {
            val voiceState by stateHolder
            TapwingTheme {
                SuggestionStrip(
                    prefs = TapwingPrefs(hapticFeedback = false),
                    suggestions = emptyList(),
                    proactiveUndo = null,
                    recentScreenshot = null,
                    clipboardPreview = null,
                    clipboardTimestamp = null,
                    clipboardVerificationCode = false,
                    onPasteClipboard = {},
                    onDismissClipboard = {},
                    voiceState = voiceState,
                    isTyping = false,
                    onOpenToolsHub = {},
                    onQuickAction = {},
                    onLongPressQuickBar = {},
                    onSelectSuggestion = {},
                    onTriggerUndo = {},
                    onDismissUndo = {},
                    onTapScreenshotChip = {},
                    onTapScreenshotOcr = {},
                    onDismissScreenshotChip = {},
                    onStartVoice = onStartVoice,
                    onHoldStartVoice = onHoldStartVoice,
                    onHoldReleaseVoice = onHoldReleaseVoice,
                    onFinishVoice = onFinishVoice,
                    onCancelVoice = onCancelVoice,
                    onToggleVoiceMinimize = {}
                )
            }
        }
    }

    @Test
    fun holdPastThresholdSurvivesVoiceToolbarSwapAndReleasesOnce() {
        val voiceState = mutableStateOf(VoiceUiState())
        var tapCount = 0
        var holdStartCount = 0
        var holdReleaseCount = 0

        mountStrip(
            onStartVoice = { tapCount++ },
            onHoldStartVoice = {
                holdStartCount++
                voiceState.value = VoiceUiState(isListening = true)
                true
            },
            onHoldReleaseVoice = {
                holdReleaseCount++
                voiceState.value = VoiceUiState()
            },
            onFinishVoice = {
                holdReleaseCount++
                voiceState.value = VoiceUiState()
            },
            stateHolder = voiceState
        )

        val mic = composeRule.onNodeWithTag("voice_mic_button", useUnmergedTree = true)
        mic.performTouchInput {
            down(center)
            advanceEventTime(340L)
            // Drift slightly off the button while holding; release must still fire once.
            moveBy(Offset(-120f, 0f))
            advanceEventTime(80L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(0, tapCount)
        assertEquals(1, holdStartCount)
        assertEquals(1, holdReleaseCount)
    }

    @Test
    fun quickTapTriggersTapNotHold() {
        var tapCount = 0
        var holdStartCount = 0
        var holdReleaseCount = 0

        mountStrip(
            onStartVoice = { tapCount++ },
            onHoldStartVoice = {
                holdStartCount++
                true
            },
            onHoldReleaseVoice = { holdReleaseCount++ }
        )

        composeRule.onNodeWithTag("voice_mic_button", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(80L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(1, tapCount)
        assertEquals(0, holdStartCount)
        assertEquals(0, holdReleaseCount)
    }

    @Test
    fun quickDragOutOfBoundsDoesNotStartHoldOrTap() {
        var tapCount = 0
        var holdStartCount = 0
        var holdReleaseCount = 0

        mountStrip(
            onStartVoice = { tapCount++ },
            onHoldStartVoice = {
                holdStartCount++
                true
            },
            onHoldReleaseVoice = { holdReleaseCount++ }
        )

        composeRule.onNodeWithTag("voice_mic_button", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(40L)
            moveBy(Offset(-200f, 0f))
            advanceEventTime(40L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(0, tapCount)
        assertEquals(0, holdStartCount)
        assertEquals(0, holdReleaseCount)
    }

    @Test
    fun holdWhenStartReturnsFalseDoesNotFireRelease() {
        var holdStartCount = 0
        var holdReleaseCount = 0

        mountStrip(
            onHoldStartVoice = {
                holdStartCount++
                false
            },
            onHoldReleaseVoice = { holdReleaseCount++ }
        )

        composeRule.onNodeWithTag("voice_mic_button", useUnmergedTree = true).performTouchInput {
            down(center)
            advanceEventTime(340L)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(1, holdStartCount)
        assertEquals(0, holdReleaseCount)
    }
}
