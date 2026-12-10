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
        val skinToneCount = EmojiCatalog.categories
            .flatMap { it.emojis }
            .count { (emoji, _) -> EmojiCatalog.skinToneVariantsFor(emoji).size == 6 }
        assertTrue("Expected >= 100 skin-tone-capable bases, got $skinToneCount", skinToneCount >= 100)
        assertTrue("Non-skin-tone emoji should return empty", EmojiCatalog.skinToneVariantsFor("😀").isEmpty())
    }

    @Test
    fun unicode16CatalogCoversAllNineCategoriesAndFlags() {
        assertTrue(
            "Expected full Unicode 16.0 catalog (>= 1700 emojis), got ${EmojiCatalog.totalEmojiCount}",
            EmojiCatalog.totalEmojiCount >= 1700
        )
        assertTrue(
            "Expected all 9 Unicode emoji categories, got ${EmojiCatalog.categories.size}",
            EmojiCatalog.categories.size == 9
        )
        EmojiCatalog.categories.forEach { cat ->
            assertTrue("Category ${cat.id} should not be empty", cat.emojis.isNotEmpty())
        }
        val flags = EmojiCatalog.categories.first { it.id == "flags" }
        assertTrue("Expected >= 250 flags, got ${flags.emojis.size}", flags.emojis.size >= 250)
    }

    @Test
    fun inlineEmojiSearchMatchesChristmasAndCountries() {
        val weihnachten = EmojiCatalog.search("weihna")
        assertTrue("Expected 🎄 in search('weihna'): $weihnachten", "🎄" in weihnachten)
        assertTrue("Expected 🎅 in search('weihna'): $weihnachten", "🎅" in weihnachten)

        val germany = EmojiCatalog.search("deutschland")
        assertTrue("Expected 🇩🇪 in search('deutschland'): $germany", "🇩🇪" in germany)
    }

    @Test
    fun kaomojiCombosAndSymbolsCatalogsArePopulated() {
        assertTrue("Expected 10 kaomoji categories", KaomojiCatalog.categories.size == 10)
        KaomojiCatalog.categories.forEach { cat ->
            assertTrue("Kaomoji category ${cat.id} should not be empty", cat.items.isNotEmpty())
        }
        assertTrue("Expected >= 70 quick symbols", KaomojiCatalog.quickSymbols.size >= 70)
        assertTrue("Expected >= 12 emoji combos", KaomojiCatalog.emojiCombos.size >= 12)
    }
}
