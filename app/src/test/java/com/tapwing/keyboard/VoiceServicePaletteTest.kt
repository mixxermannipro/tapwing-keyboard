// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.voice.VoiceServicePaletteResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
}
