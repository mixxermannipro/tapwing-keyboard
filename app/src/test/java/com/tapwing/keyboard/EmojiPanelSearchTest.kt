// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ui.keyboard.emojiSearchResults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiPanelSearchTest {

    @Test
    fun localizedSearchUsesActiveLocalesFromPanel() {
        // ❤️ is absent from the DE/EN base catalog for these keywords, so a
        // hit only happens when the matching locale is passed through.
        assertTrue(
            "Expected ❤️ for fr 'amour' with fr active",
            "❤️" in emojiSearchResults("amour", emptyList(), emptyMap(), listOf("de", "fr"))
        )
        assertTrue(
            "Expected ❤️ for ru 'сердце' with ru active",
            "❤️" in emojiSearchResults("сердце", emptyList(), emptyMap(), listOf("en", "ru"))
        )
        assertTrue(
            "Expected ❤️ for ar 'قلب' with ar active",
            "❤️" in emojiSearchResults("قلب", emptyList(), emptyMap(), listOf("ar"))
        )
    }

    @Test
    fun localizedSearchDoesNotLeakWithoutActiveLocale() {
        assertFalse(
            "FR keyword 'amour' must not hit when fr is not active",
            "❤️" in emojiSearchResults("amour", emptyList(), emptyMap(), listOf("de", "en"))
        )
        // DE/EN keep working through the base catalog.
        assertTrue("Expected ❤️ for de 'liebe'", "❤️" in emojiSearchResults("liebe", emptyList(), emptyMap(), listOf("de")))
        assertTrue("Expected ❤️ for en 'heart'", "❤️" in emojiSearchResults("heart", emptyList(), emptyMap(), listOf("en")))
    }

    @Test
    fun emptyQueryKeepsRecentFirstFallback() {
        val results = emojiSearchResults("  ", listOf("😂", "❤️"), emptyMap(), listOf("fr"))
        assertEquals("😂", results.first())
        assertEquals("❤️", results[1])
        assertTrue("Expected <= 40 results for empty query", results.size <= 40)
        assertEquals("Expected distinct results", results.size, results.distinct().size)
    }

    @Test
    fun searchResultsAreCappedAndSkinToneApplied() {
        // A broad CLDR keyword must stay capped at 80 like before.
        val results = emojiSearchResults("amour", emptyList(), emptyMap(), listOf("fr"))
        assertTrue("Expected <= 80 results, got ${results.size}", results.size <= 80)

        // Skin-tone preference still applies to search hits.
        val thumbs = emojiSearchResults("daumen", emptyList(), mapOf("👍" to "👍🏽"), listOf("de"))
        assertTrue("Expected skin-toned 👍🏽 in $thumbs", "👍🏽" in thumbs)
    }
}
