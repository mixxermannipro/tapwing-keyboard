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
    fun localizedCldrKeywordsFindHeartInAllThirteenLanguages() {
        // Each keyword below is absent from the DE/EN base catalog (verified
        // against emoji_catalog_v16.tsv), so a hit proves the per-locale CLDR
        // file for that language was loaded. ❤️ = U+2764 U+FE0F.
        val heartCases: List<Pair<String, String>> = listOf(
            "fr" to "amour",
            "es" to "rojo",
            "it" to "amore",
            "pt" to "coracao",
            "nl" to "liefde",
            "pl" to "serce",
            "tr" to "kalp",
            "ru" to "сердце",
            "uk" to "серце",
            "ar" to "قلب",
            "el" to "καρδια"
        )
        for ((lang, keyword) in heartCases) {
            val results = EmojiCatalog.search(keyword, listOf(lang))
            assertTrue("Expected ❤️ for $lang keyword '$keyword' with locale active, got $results", "❤️" in results)
        }
        // DE/EN keep working through the base catalog with locales active.
        assertTrue("Expected ❤️ for de 'liebe'", "❤️" in EmojiCatalog.search("liebe", listOf("de", "fr")))
        assertTrue("Expected ❤️ for en 'heart'", "❤️" in EmojiCatalog.search("heart", listOf("en", "es")))
        // Regional locale codes resolve to their base language.
        assertTrue(
            "Expected ❤️ for pt_BR 'coracao'",
            "❤️" in EmojiCatalog.search("coracao", listOf("pt_BR"))
        )
    }

    @Test
    fun localizedKeywordsDoNotLeakWhenLocaleIsNotActive() {
        assertTrue(
            "FR keyword 'amour' must not hit without fr active",
            "❤️" !in EmojiCatalog.search("amour")
        )
        assertTrue(
            "RU keyword must not hit without ru active",
            "❤️" !in EmojiCatalog.search("сердце", listOf("de"))
        )
    }

    @Test
    fun diacriticFoldingCoversLatinGreekAndArabicScripts() {
        // Spanish ñ/ó-less query finds accented CLDR keyword "corazón".
        assertTrue(
            "Expected ❤️ for unaccented es 'corazon'",
            "❤️" in EmojiCatalog.search("corazon", listOf("es"))
        )
        // Accented query folds the same way.
        assertTrue(
            "Expected ❤️ for accented es 'corazón'",
            "❤️" in EmojiCatalog.search("corazón", listOf("es"))
        )
        // Greek tonos-less query finds "καρδιά".
        assertTrue(
            "Expected ❤️ for tonos-free el 'καρδια'",
            "❤️" in EmojiCatalog.search("καρδια", listOf("el"))
        )
        // Arabic harakat (vowel marks) in the query are stripped: قَلْب = قلب.
        assertTrue(
            "Expected ❤️ for harakat-bearing ar query",
            "❤️" in EmojiCatalog.search("قَلْب", listOf("ar"))
        )
        // German folding unchanged (ä→a) via the base catalog.
        assertTrue(
            "Expected non-empty results for folded de 'gluck'",
            EmojiCatalog.search("gluck", listOf("de")).isNotEmpty()
        )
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
