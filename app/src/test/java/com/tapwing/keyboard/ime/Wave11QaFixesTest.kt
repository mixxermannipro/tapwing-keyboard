// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.data.HardwareKeyboardCompactState
import com.tapwing.keyboard.emoji.KaomojiCatalog
import com.tapwing.keyboard.emoji.StickerCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wave11QaFixesTest {

    private fun locateFile(vararg candidates: String): File =
        candidates.map(::File).firstOrNull { it.exists() }
            ?: error("Could not locate any of: ${candidates.joinToString()}")

    @Test
    fun hardwareKeyboardCompactStateRespectsShowImeWithHardKeyboardAndExpand() {
        val compact = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY,
            softKeysExpanded = false,
            panelOpen = false,
            showImeWithHardKeyboard = false
        )
        assertTrue(compact.showCompanionBar)
        assertFalse(compact.showSoftKeys)

        val systemOverride = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY,
            softKeysExpanded = false,
            panelOpen = false,
            showImeWithHardKeyboard = true
        )
        assertFalse(systemOverride.showCompanionBar)
        assertTrue(systemOverride.showSoftKeys)

        val manuallyExpanded = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY,
            softKeysExpanded = true,
            panelOpen = false,
            showImeWithHardKeyboard = false
        )
        assertFalse(manuallyExpanded.showCompanionBar)
        assertTrue(manuallyExpanded.showSoftKeys)
    }

    @Test
    fun voiceImeServiceAppliesNavBarPaddingUserThemeAndLocalizedContext() {
        val src = locateFile(
            "app/src/main/java/com/tapwing/keyboard/voice/TapwingVoiceInputMethodService.kt",
            "src/main/java/com/tapwing/keyboard/voice/TapwingVoiceInputMethodService.kt"
        ).readText()

        assertTrue("Voice IME must read WindowInsets.navigationBars", "WindowInsets.navigationBars" in src)
        assertTrue("Voice IME must set light/dark nav bar icon contrast", "isAppearanceLightNavigationBars = !isDark" in src)
        assertTrue("Voice IME must pass user theme preferences into TapwingTheme", "appleModeEnabled = prefs.appleModeEnabled" in src)
        assertTrue("Voice IME must apply appUiLocale via localizedContext", "KeyboardLocales.localizedContext(baseCtx, prefs.appUiLocale)" in src)
        assertTrue("Voice IME must hide stop indicator dot at 0f", "drawStopIndicator = {}" in src)
    }

    @Test
    fun twoPaneSettingsPlaceholderFillsPaneAndHasStatusBarPadding() {
        val src = locateFile(
            "app/src/main/java/com/tapwing/keyboard/settings/SettingsScreens.kt",
            "src/main/java/com/tapwing/keyboard/settings/SettingsScreens.kt"
        ).readText()

        assertTrue(
            "Two-pane placeholder Box must fillMaxSize() and respect statusBarsPadding()",
            ".fillMaxSize()\n                                        .statusBarsPadding()" in src
        )
    }

    @Test
    fun stickerBadgesLocalizeToEnglishAndKaomojisAreDeduplicatedAndCompact() {
        val thanks = StickerCatalog.builtInStickers.first { it.id == "stk_react_thanks" }
        assertEquals("DANKE!", thanks.localizedBadge(isGerman = true))
        assertEquals("THANKS!", thanks.localizedBadge(isGerman = false))

        val classic = KaomojiCatalog.categories.first { it.id == "classic" }.items
        assertEquals("Classic kaomojis must be unique", classic.size, classic.toSet().size)
        assertFalse("Classic kaomojis should not include near-duplicate ^-^ next to ^_^", "^-^" in classic)

        val xmas = KaomojiCatalog.emojiCombos.first { it.id == "xmas" }
        assertFalse("Xmas combo should not wrap to 4 emojis", xmas.text.contains("❄️"))
    }
}
