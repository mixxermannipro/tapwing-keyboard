// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ui.keyboard.TranslateMicState
import com.tapwing.keyboard.ui.keyboard.applyMicTranscript
import com.tapwing.keyboard.ui.keyboard.cancelTranslateMic
import com.tapwing.keyboard.ui.keyboard.toggleTranslateMicState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Mic-button state machine for TranslatePanel (Issue #350, UI only). */
class TranslatePanelMicStateTest {

    @Test
    fun micTogglesIdleRecordingIdle() {
        val recording = toggleTranslateMicState(TranslateMicState.IDLE)
        assertEquals(TranslateMicState.RECORDING, recording)
        assertEquals(TranslateMicState.IDLE, toggleTranslateMicState(recording))
    }

    @Test
    fun cancelOnlyStopsRecording() {
        assertEquals(TranslateMicState.IDLE, cancelTranslateMic(TranslateMicState.RECORDING))
        assertEquals(TranslateMicState.IDLE, cancelTranslateMic(TranslateMicState.IDLE))
    }

    @Test
    fun transcriptIsAppendedWithSpaceSeparator() {
        assertEquals("Hallo Welt", applyMicTranscript("Hallo", "Welt"))
        assertEquals("Welt", applyMicTranscript("", "Welt"))
        assertEquals("Welt", applyMicTranscript("   ", "  Welt  "))
        assertEquals("Hallo", applyMicTranscript("Hallo", "   "))
        assertEquals("", applyMicTranscript("", ""))
    }

    @Test
    fun transcriptIsTruncatedToTheInputLimit() {
        val merged = applyMicTranscript("aaaa", "bbbb", maxLength = 6)
        assertEquals("aaaa b", merged)
        assertEquals(6, merged.length)
    }
}
