// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dialect

import com.tapwing.keyboard.ai.CleanupPromptBuilder
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.BavarianVocabulary
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialectAndBavarianTest {

    @Test
    fun dialectCorpusNormalizationReducesStandardGermanWerWithoutManglingNames() {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("dialect/dialect-corpus.tsv")
        ) { "Missing dialect/dialect-corpus.tsv test resource" }

        val rows = stream.bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val cols = line.split('\t')
                assertEquals(5, cols.size)
                cols
            }
        assertTrue(rows.size >= 8)

        fun wordErrorRate(hyp: String, ref: String): Double {
            val h = hyp.lowercase().replace(Regex("[^\\p{L}\\d\\s']"), "").split(Regex("\\s+")).filter { it.isNotEmpty() }
            val r = ref.lowercase().replace(Regex("[^\\p{L}\\d\\s']"), "").split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (r.isEmpty()) return 0.0
            val dp = Array(h.size + 1) { IntArray(r.size + 1) }
            for (i in 0..h.size) dp[i][0] = i
            for (j in 0..r.size) dp[0][j] = j
            for (i in 1..h.size) {
                for (j in 1..r.size) {
                    val cost = if (h[i - 1] == r[j - 1]) 0 else 1
                    dp[i][j] = minOf(dp[i - 1][j] + 1, dp[i][j - 1] + 1, dp[i - 1][j - 1] + cost)
                }
            }
            return dp[h.size][r.size].toDouble() / r.size.toDouble()
        }

        val dialectRows = rows.filter { it[0] != "STANDARD" }
        var baselineWerSum = 0.0
        var improvedWerSum = 0.0
        for (cols in dialectRows) {
            val profile = DialectProfile.valueOf(cols[0])
            val locale = cols[1]
            val raw = cols[2]
            val expected = cols[3]
            val baselineOut = NaturalVoiceCleaner.clean(raw, locale, dialectProfile = DialectProfile.STANDARD)
            val improvedOut = NaturalVoiceCleaner.clean(raw, locale, dialectProfile = profile)
            baselineWerSum += wordErrorRate(baselineOut, expected)
            improvedWerSum += wordErrorRate(improvedOut, expected)
        }
        val baselineWer = baselineWerSum / dialectRows.size
        val improvedWer = improvedWerSum / dialectRows.size
        println("DIALECT_CORPUS baselineWER=${"%.3f".format(baselineWer)} improvedWER=${"%.3f".format(improvedWer)}")
        assertTrue(
            "Expected dialect normalization to lower WER (baseline=$baselineWer, improved=$improvedWer)",
            improvedWer < baselineWer * 0.5
        )

        // Verify prompt includes dialect hint when non-standard
        val bavPrompt = CleanupPromptBuilder.buildDefaultPrompt(dialectProfile = DialectProfile.BAVARIAN)
        assertTrue(bavPrompt.contains("Bavarian"))
        assertTrue(bavPrompt.contains("NEVER alter proper names"))
    }

    @Test
    fun bavarianTypingSuggestsDialectWordsHandlesTyposAndProtectsFromHighGermanOverwrite() {
        val store = AdaptiveDictionaryStore(storageFile = null)

        // Dialect words, apostrophe forms, and short forms are NOT autocorrected to High German when enabled
        val protectedWords = listOf("Servus", "g'scheit", "hob", "ned", "nix", "ois", "heit", "Semmel", "Brezn", "gell", "bisserl", "dahoam", "basst")
        for (word in protectedWords) {
            assertNull(
                "Expected '$word' not to be overwritten when bavarianEnabled=true",
                SuggestionEngine.autoCorrectionFor(word, "de", store, bavarianEnabled = true)
            )
        }

        // Prefix suggestions & typo tolerance for Bavarian
        val gscheitChips = SuggestionEngine.suggestionsFor("g'sch", "de", dictionaryStore = store, bavarianEnabled = true)
        assertTrue("Expected g'scheit in $gscheitChips", gscheitChips.any { it.text == "g'scheit" })

        val bissChips = SuggestionEngine.suggestionsFor("biss", "de", dictionaryStore = store, bavarianEnabled = true)
        assertTrue("Expected bisserl in $bissChips", bissChips.any { it.text == "bisserl" })

        assertEquals("bisserl", SuggestionEngine.autoCorrectionFor("bissel", "de", store, bavarianEnabled = true))
        assertEquals("Servus", SuggestionEngine.autoCorrectionFor("servs", "de", store, bavarianEnabled = true))

        // Next-word Bavarian phrase completion
        val afterGriass = SuggestionEngine.suggestionsFor("Griaß ", "de", dictionaryStore = store, bavarianEnabled = true)
        assertEquals("di", afterGriass.first().text)

        // AdaptiveDictionaryStore retains Bavarian words locally
        repeat(3) {
            store.recordTypedWord("Schmankerl", previousWord = null, learningEnabled = true, incognito = false, locale = "de")
        }
        assertTrue(store.isKnownWord("Schmankerl"))
    }

    @Test
    fun longPressAlternatesContainTurkishSlavicArabicCharactersAndNamesAreNotCorrupted() {
        val deRows = KeyboardLayouts.rowsFor(
            page = KeyboardLayoutPage.LETTERS,
            locale = "de",
            showGermanUmlauts = false,
            showNumberRow = true
        )
        val enRows = KeyboardLayouts.rowsFor(
            page = KeyboardLayoutPage.LETTERS,
            locale = "en",
            showGermanUmlauts = false,
            showNumberRow = true
        )
        val deAllAlts = deRows.flatten().flatMap { it.alternates }.toSet()
        val enAllAlts = enRows.flatten().flatMap { it.alternates }.toSet()

        val requiredSpecials = listOf(
            // Turkish
            "ç", "ğ", "ı", "İ", "ö", "ş", "ü",
            // Slavic
            "č", "ć", "đ", "ł", "ń", "ř", "š", "ś", "ž", "ź",
            // Arabic transliteration
            "ā", "ī", "ū", "ḥ", "ṣ", "ṭ", "ḍ", "ẓ"
        )
        for (ch in requiredSpecials) {
            assertTrue("German layout missing long-press alternate '$ch'", ch in deAllAlts)
            assertTrue("English layout missing long-press alternate '$ch'", ch in enAllAlts)
        }

        // Names with Turkish, Slavic, and Arabic diacritics must never be autocorrected
        val accentedNames = listOf("Çağrı", "Şükran", "Łukasz", "Željko", "Đorđe", "Jiří", "Ṭāriq", "Ḥasan", "Mücahit")
        for (name in accentedNames) {
            assertNull(
                "Accented name '$name' must not be altered by autocorrect",
                SuggestionEngine.autoCorrectionFor(name, "de")
            )
        }
    }
}
