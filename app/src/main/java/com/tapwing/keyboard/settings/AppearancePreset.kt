// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import androidx.annotation.StringRes
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.ThemeMode

/**
 * Single-choice visual design presets that unify Tapwing's theme color,
 * Liquid Glass mode, and High-Contrast accessibility mode so axes never
 * silently override one another.
 */
internal enum class AppearancePreset {
    PIXELBOARD,
    MATERIAL_YOU,
    COBALT,
    LAVENDER,
    AMOLED_DARK,
    LIQUID_GLASS,
    HIGH_CONTRAST;

    val supportsDarkModeSwitch: Boolean
        get() = this != AMOLED_DARK

    val supportsKeyBordersToggle: Boolean
        get() = this != LIQUID_GLASS && this != HIGH_CONTRAST

    @StringRes
    fun labelRes(): Int = when (this) {
        PIXELBOARD -> R.string.theme_slate
        MATERIAL_YOU -> R.string.theme_material_you
        COBALT -> R.string.theme_cobalt
        LAVENDER -> R.string.theme_lavender
        AMOLED_DARK -> R.string.theme_amoled_dark
        LIQUID_GLASS -> R.string.qb_title_glass_mode
        HIGH_CONTRAST -> R.string.appearance_high_contrast
    }

    fun applyTo(prefs: TapwingPrefs): TapwingPrefs = when (this) {
        PIXELBOARD -> prefs.copy(
            themeMode = ThemeMode.SLATE,
            appleModeEnabled = false,
            highContrastKeys = false
        )
        MATERIAL_YOU -> prefs.copy(
            themeMode = ThemeMode.DYNAMIC,
            appleModeEnabled = false,
            highContrastKeys = false
        )
        COBALT -> prefs.copy(
            themeMode = ThemeMode.COBALT,
            appleModeEnabled = false,
            highContrastKeys = false
        )
        LAVENDER -> prefs.copy(
            themeMode = ThemeMode.EXPRESSIVE_LAVENDER,
            appleModeEnabled = false,
            highContrastKeys = false
        )
        AMOLED_DARK -> prefs.copy(
            themeMode = ThemeMode.AMOLED_DARK,
            darkMode = DarkModePreference.DARK,
            appleModeEnabled = false,
            highContrastKeys = false
        )
        LIQUID_GLASS -> prefs.copy(
            appleModeEnabled = true,
            highContrastKeys = false
        )
        HIGH_CONTRAST -> prefs.copy(
            highContrastKeys = true,
            appleModeEnabled = false
        )
    }

    companion object {
        fun fromPrefs(prefs: TapwingPrefs): AppearancePreset = when {
            prefs.highContrastKeys -> HIGH_CONTRAST
            prefs.appleModeEnabled -> LIQUID_GLASS
            prefs.themeMode == ThemeMode.AMOLED_DARK -> AMOLED_DARK
            prefs.themeMode == ThemeMode.DYNAMIC -> MATERIAL_YOU
            prefs.themeMode == ThemeMode.COBALT -> COBALT
            prefs.themeMode == ThemeMode.EXPRESSIVE_LAVENDER -> LAVENDER
            else -> PIXELBOARD
        }
    }
}
