// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

/**
 * Theme-derived palette for the standalone voice IME window
 * ([TapwingVoiceInputMethodService]), which still builds a `LinearLayout`
 * instead of Compose. Accents follow the Material 3 light/dark primaries
 * used by `TapwingTheme` instead of a hardcoded blue.
 */
data class VoiceServicePalette(
    val background: Int,
    val card: Int,
    val text: Int,
    val accent: Int,
    val accentContent: Int
)

object VoiceServicePaletteResolver {

    fun resolve(nightMode: Boolean): VoiceServicePalette = if (nightMode) {
        VoiceServicePalette(
            background = 0xFF1A1C22.toInt(),
            card = 0xFF252832.toInt(),
            text = 0xFFEAECEF.toInt(),
            accent = 0xFF8AB4F8.toInt(), // Material 3 dark primary
            accentContent = 0xFF001A40.toInt()
        )
    } else {
        VoiceServicePalette(
            background = 0xFFF3F4F8.toInt(),
            card = 0xFFFFFFFF.toInt(),
            text = 0xFF1C1E26.toInt(),
            accent = 0xFF1A73E8.toInt(), // Material 3 light primary
            accentContent = 0xFFFFFFFF.toInt()
        )
    }
}
