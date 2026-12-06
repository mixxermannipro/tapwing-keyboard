// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiCatalogTest {

    @Test
    fun searchesGermanAndEnglishKeywordsWithUmlautFolding() {
        val laugh = EmojiCatalog.search("lachen")
        assertTrue("Expected 😂 in $laugh", "😂" in laugh)

        val coffee = EmojiCatalog.search("kaffee")
        assertTrue("Expected ☕ in $coffee", "☕" in coffee)

        // Umlaut-insensitive folding: "gluck" finds "glück"
        val luck = EmojiCatalog.search("gluck")
        assertTrue("Expected non-empty luck results", luck.isNotEmpty())

        val love = EmojiCatalog.search("love")
        assertTrue("Expected ❤️ or 😍 in $love", "❤️" in love || "😍" in love)
    }

    @Test
    fun quickSearchTagsAllReturnMatches() {
        (EmojiCatalog.quickSearchTagsDe + EmojiCatalog.quickSearchTagsEn).forEach { (_, tag) ->
            assertTrue("Expected matches for tag '$tag'", EmojiCatalog.search(tag).isNotEmpty())
        }
    }

    @Test
    fun catalogHasNoDuplicateEmojisAndFindsHeart() {
        val all = EmojiCatalog.categories.flatMap { cat -> cat.emojis.map { it.first } }
        val dupes = all.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue("Expected no duplicate emojis in catalog, found: $dupes", dupes.isEmpty())

        val heartResults = EmojiCatalog.search("heart")
        assertTrue("Expected ❤️ in search('heart'): $heartResults", "❤️" in heartResults)
    }

    @Test
    fun skinToneVariantsProvidedForSupportedGesturesAndPeople() {
        val thumbs = EmojiCatalog.skinToneVariantsFor("👍")
        assertTrue("Expected 6 variants (base + 5 skin tones) for 👍, got $thumbs", thumbs.size == 6)
        assertTrue("Expected base emoji first", thumbs.first() == "👍")
        assertTrue("Non-skin-tone emoji should return empty", EmojiCatalog.skinToneVariantsFor("😀").isEmpty())
    }
}
