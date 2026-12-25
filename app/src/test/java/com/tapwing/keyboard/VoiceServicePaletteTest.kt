// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.R
import com.tapwing.keyboard.voice.VoiceImeUiState
import com.tapwing.keyboard.voice.VoiceServicePaletteResolver
import com.tapwing.keyboard.voice.scaledVoiceLevel
import com.tapwing.keyboard.voice.voiceCommitText
import com.tapwing.keyboard.voice.voiceImeMicLabelRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceServicePaletteTest {

    @Test
    fun lightAndDarkPalettesDifferAndUseMaterial3Primaries() {
        val light = VoiceServicePaletteResolver.resolve(nightMode = false)
        val dark = VoiceServicePaletteResolver.resolve(nightMode = true)
        assertEquals(0xFF1A73E8.toInt(), light.accent)
        assertEquals(0xFF8AB4F8.toInt(), dark.accent)
        assertNotEquals(light.card, dark.card)
        assertNotEquals(light.text, dark.text)
    }

    @Test
    fun accentContentIsContrastingOnBothAccents() {
        assertEquals(0xFFFFFFFF.toInt(), VoiceServicePaletteResolver.resolve(false).accentContent)
        assertEquals(0xFF001A40.toInt(), VoiceServicePaletteResolver.resolve(true).accentContent)
    }

    @Test
    fun micLabelFollowsListeningState() {
        assertEquals(R.string.voice_ime_start_btn, voiceImeMicLabelRes(isListening = false))
        assertEquals(R.string.voice_ime_stop_btn, voiceImeMicLabelRes(isListening = true))
        assertEquals(
            R.string.voice_ime_start_btn,
            voiceImeMicLabelRes(VoiceImeUiState(isListening = false).isListening)
        )
    }

    @Test
    fun levelFractionIsClampedAndStable() {
        assertEquals(0f, VoiceImeUiState(level = 0).levelFraction, 0f)
        assertEquals(0.5f, VoiceImeUiState(level = 50).levelFraction, 0f)
        assertEquals(1f, VoiceImeUiState(level = 100).levelFraction, 0f)
        assertEquals(0f, VoiceImeUiState(level = -10).levelFraction, 0f)
        assertEquals(1f, VoiceImeUiState(level = 250).levelFraction, 0f)
    }

    @Test
    fun rmsDbScalingMatchesPreviousProgressBarMapping() {
        assertEquals(8, scaledVoiceLevel(-2f))
        assertEquals(50, scaledVoiceLevel(5f))
        assertEquals(100, scaledVoiceLevel(12f))
        assertEquals(100, scaledVoiceLevel(40f))
    }

    @Test
    fun blankResultCommitsNothingAndTextGetsTrailingSpace() {
        assertNull(voiceCommitText(null))
        assertNull(voiceCommitText(""))
        assertNull(voiceCommitText("   "))
        assertEquals("Hallo ", voiceCommitText("Hallo"))
    }
}
