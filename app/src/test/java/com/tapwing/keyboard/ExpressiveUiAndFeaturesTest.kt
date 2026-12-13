// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ime.shouldInterceptBackForPanel
import com.tapwing.keyboard.ui.keyboard.EmojiGridItem
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.TRANSLATE_LANGUAGES
import com.tapwing.keyboard.ui.keyboard.buildEmojiGridItems
import com.tapwing.keyboard.ui.keyboard.computeKeyCornerRadiusDp
import com.tapwing.keyboard.ui.keyboard.computeRowHeightForIndexDp
import com.tapwing.keyboard.ui.keyboard.defaultTargetLocaleFor
import com.tapwing.keyboard.ui.keyboard.isHighlighted
import com.tapwing.keyboard.ui.keyboard.partitionToolsIntoPages
import com.tapwing.keyboard.ui.keyboard.resolveActiveCategoryForScrollIndex
import com.tapwing.keyboard.ui.keyboard.swapTranslateLanguages
import com.tapwing.keyboard.ui.keyboard.translateLanguageDisplayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpressiveUiAndFeaturesTest {

    @Test
    fun keyCornerRadiusMorphsOnPressAcrossAllStyles() {
        // Pixelboard Material 3 Expressive: every key has pill/stadium corners (28dp idle -> 14dp pressed)
        assertEquals(28f, computeKeyCornerRadiusDp(pressed = false, isNumpadKey = false, roundedExpressiveKeys = true, appleLiquidGlass = false), 0.01f)
        assertEquals(14f, computeKeyCornerRadiusDp(pressed = true, isNumpadKey = false, roundedExpressiveKeys = true, appleLiquidGlass = false), 0.01f)

        // Numpad keys also get pill corners when roundedExpressiveKeys is enabled
        assertEquals(28f, computeKeyCornerRadiusDp(pressed = false, isNumpadKey = true, roundedExpressiveKeys = true, appleLiquidGlass = false), 0.01f)
        assertEquals(14f, computeKeyCornerRadiusDp(pressed = true, isNumpadKey = true, roundedExpressiveKeys = true, appleLiquidGlass = false), 0.01f)

        // Apple Liquid Glass keys: 22dp idle -> 12dp pressed
        assertEquals(22f, computeKeyCornerRadiusDp(pressed = false, isNumpadKey = false, roundedExpressiveKeys = true, appleLiquidGlass = true), 0.01f)
        assertEquals(12f, computeKeyCornerRadiusDp(pressed = true, isNumpadKey = false, roundedExpressiveKeys = true, appleLiquidGlass = true), 0.01f)

        // Numpad fallback when roundedExpressiveKeys is off: 11dp idle -> 7dp pressed
        assertEquals(11f, computeKeyCornerRadiusDp(pressed = false, isNumpadKey = true, roundedExpressiveKeys = false, appleLiquidGlass = false), 0.01f)
        assertEquals(7f, computeKeyCornerRadiusDp(pressed = true, isNumpadKey = true, roundedExpressiveKeys = false, appleLiquidGlass = false), 0.01f)

        // Classic rectangular keys: 6dp idle -> 3.5dp pressed
        assertEquals(6f, computeKeyCornerRadiusDp(pressed = false, isNumpadKey = false, roundedExpressiveKeys = false, appleLiquidGlass = false), 0.01f)
        assertEquals(3.5f, computeKeyCornerRadiusDp(pressed = true, isNumpadKey = false, roundedExpressiveKeys = false, appleLiquidGlass = false), 0.01f)
    }

    @Test
    fun numberRowHasSameHeightAsAllOtherRows() {
        // PixelBoard/Gboard-style: the number row is a full-height row.
        val baseRow = 50f
        assertEquals(50f, computeRowHeightForIndexDp(baseRow, rowIndex = 0, showNumberRow = true, layoutPage = KeyboardLayoutPage.LETTERS), 0.01f)
        assertEquals(50f, computeRowHeightForIndexDp(baseRow, rowIndex = 1, showNumberRow = true, layoutPage = KeyboardLayoutPage.LETTERS), 0.01f)
        assertEquals(50f, computeRowHeightForIndexDp(baseRow, rowIndex = 0, showNumberRow = false, layoutPage = KeyboardLayoutPage.LETTERS), 0.01f)
        assertEquals(50f, computeRowHeightForIndexDp(baseRow, rowIndex = 0, showNumberRow = true, layoutPage = KeyboardLayoutPage.SYMBOLS), 0.01f)
        assertEquals(34f, computeRowHeightForIndexDp(34f, rowIndex = 0, showNumberRow = true, layoutPage = KeyboardLayoutPage.LETTERS), 0.01f)
    }

    @Test
    fun continuousEmojiGridBuildsHeadersAndSyncsScrollCategory() {
        val emptyRecentModel = buildEmojiGridItems(recentEmojis = emptyList())
        assertEquals("recent", emptyRecentModel.categoryIds.first())
        assertEquals(10, emptyRecentModel.categoryIds.size) // recent + 9 Unicode categories
        assertTrue(emptyRecentModel.items[1] is EmojiGridItem.EmptyRecent)
        assertEquals("recent", resolveActiveCategoryForScrollIndex(0, emptyRecentModel))

        val smileysIndex = emptyRecentModel.categoryHeaderIndex.getValue("smileys")
        assertEquals("smileys", resolveActiveCategoryForScrollIndex(smileysIndex, emptyRecentModel))

        val flagsIndex = emptyRecentModel.categoryHeaderIndex.getValue("flags")
        assertEquals("flags", resolveActiveCategoryForScrollIndex(flagsIndex + 5, emptyRecentModel))

        val populatedModel = buildEmojiGridItems(recentEmojis = listOf("😂", "❤️", "😂"))
        assertTrue(populatedModel.items[1] is EmojiGridItem.EmojiCell)
        assertEquals("😂", (populatedModel.items[1] as EmojiGridItem.EmojiCell).emoji)
        assertEquals("❤️", (populatedModel.items[2] as EmojiGridItem.EmojiCell).emoji)
        // Deduplicated recent emojis: smileys starts right after header + 2 items = index 3
        assertEquals(3, populatedModel.categoryHeaderIndex.getValue("smileys"))
    }

    @Test
    fun toolsHubPartitionsIntoTwoPagesOfEight() {
        val sampleTools = (1..14).toList()
        val pages = partitionToolsIntoPages(sampleTools, pageSize = 8)
        assertEquals(2, pages.size)
        assertEquals(8, pages[0].size)
        assertEquals(6, pages[1].size)
        assertTrue(partitionToolsIntoPages(emptyList<Int>()).isEmpty())
    }

    @Test
    fun translatePanelLanguageHelpersWorkForGermanAndOtherLocales() {
        assertEquals("en", defaultTargetLocaleFor("de_DE"))
        assertEquals("de", defaultTargetLocaleFor("en_US"))
        assertEquals("de", defaultTargetLocaleFor("fr_FR"))

        // Swapping from "auto" resolves target -> activeLocale
        assertEquals("en" to "de", swapTranslateLanguages("auto", "en", "de_DE"))
        // Swapping explicit pair flips cleanly
        assertEquals("fr" to "de", swapTranslateLanguages("de", "fr", "de_DE"))

        assertEquals("Sprache erkennen", translateLanguageDisplayName("auto", isDe = true, autoLabel = "Sprache erkennen"))
        assertEquals("Englisch", translateLanguageDisplayName("en", isDe = true, autoLabel = "Sprache erkennen"))
        assertEquals("German", translateLanguageDisplayName("de", isDe = false, autoLabel = "Detect language"))
        assertTrue(TRANSLATE_LANGUAGES.size >= 9)
    }

    @Test
    fun translateQuickBarActionAndBackInterceptionWork() {
        val serialized = QuickBarAction.serialize(listOf(QuickBarAction.TRANSLATE, QuickBarAction.CLIPBOARD))
        assertEquals(listOf(QuickBarAction.TRANSLATE, QuickBarAction.CLIPBOARD), QuickBarAction.parse(serialized))

        assertTrue(shouldInterceptBackForPanel(KeyboardPanelMode.TRANSLATE))
        assertTrue(shouldInterceptBackForPanel(KeyboardPanelMode.TOOLS_HUB))
        assertTrue(shouldInterceptBackForPanel(KeyboardPanelMode.EMOJI))
        assertFalse(shouldInterceptBackForPanel(KeyboardPanelMode.KEYS))
    }

    @Test
    fun quickBarHighlightsOnlyActiveToggleStates() {
        val defaultPrefs = TapwingPrefs()
        // Writing tools should NOT stay permanently highlighted when idle
        assertFalse(QuickBarAction.WRITING_TOOLS.isHighlighted(defaultPrefs))
        assertFalse(QuickBarAction.TRANSLATE.isHighlighted(defaultPrefs))
        assertFalse(QuickBarAction.ONE_HANDED.isHighlighted(defaultPrefs))
        assertFalse(QuickBarAction.INCOGNITO.isHighlighted(defaultPrefs))
        assertFalse(QuickBarAction.APPLE_MODE.isHighlighted(defaultPrefs))

        val activePrefs = defaultPrefs.copy(
            oneHandedMode = OneHandedMode.RIGHT,
            incognitoMode = true,
            appleModeEnabled = true
        )
        assertTrue(QuickBarAction.ONE_HANDED.isHighlighted(activePrefs))
        assertTrue(QuickBarAction.INCOGNITO.isHighlighted(activePrefs))
        assertTrue(QuickBarAction.APPLE_MODE.isHighlighted(activePrefs))
    }
}
