// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream

class RealWordBigramCorrectionTest {

    private fun loadBundledTable(lang: String): StaticNgramTable {
        val store = StaticNgramStore(
            assetOpener = { assetPath ->
                val candidates = listOf(
                    File("app/src/main/assets/$assetPath"),
                    File("../app/src/main/assets/$assetPath"),
                    File("../../app/src/main/assets/$assetPath")
                )
                candidates.firstOrNull { it.isFile }?.let { FileInputStream(it) }
            },
            ioDispatcher = Dispatchers.Unconfined
        )
        return runBlocking { store.load(lang) }
    }

    private fun applyHint(text: String, hint: GrammarHint): String {
        assertTrue(
            "replaceCharCount=${hint.replaceCharCount} out of bounds for '${text}'",
            hint.replaceCharCount in 0..text.length
        )
        return text.substring(0, text.length - hint.replaceCharCount) + hint.replacement
    }

    private fun syntheticTable(lang: String, vararg pairs: Triple<String, String, Int>): StaticNgramTable {
        val lines = pairs.map { (prev, next, score) -> "$prev\t$next\t$score" }.asSequence()
        return StaticNgramStore.parseLines(lang, lines)
    }

    private val deTable: StaticNgramTable by lazy { loadBundledTable("de") }
    private val enTable: StaticNgramTable by lazy { loadBundledTable("en") }

    @Test
    fun noContextOrEmptyTableNeverForcesRealWordCorrection() {
        val deWords = listOf("das", "dass", "seid", "seit", "Das", "Dass", "Seid", "Seit")
        val enWords = listOf("their", "there", "its", "it's", "Their", "There", "Its", "It's")
        val emptyDe = StaticNgramStore.emptyTable("de")
        val emptyEn = StaticNgramStore.emptyTable("en")

        for (w in deWords) {
            assertNull("DE '$w' must not be corrected without context", AutoCorrectAndGrammarRules.autoCorrectionFor(w, "de", staticNgramTable = deTable))
            assertNull("DE '$w' must not be corrected with empty table", AutoCorrectAndGrammarRules.autoCorrectionFor(w, "de", previousWord = "ihr", staticNgramTable = emptyDe))
            assertNull("DE '$w' must not trigger grammar hint without context", AutoCorrectAndGrammarRules.detectGrammarHint(w, "de", staticNgramTable = deTable))
            assertNull("DE '$w' resolveRealWordConfusion must be null without context", CandidateRanker.resolveRealWordConfusion(w, "de", deTable))
        }
        for (w in enWords) {
            assertNull("EN '$w' must not be corrected without context", AutoCorrectAndGrammarRules.autoCorrectionFor(w, "en", staticNgramTable = enTable))
            assertNull("EN '$w' must not be corrected with empty table", AutoCorrectAndGrammarRules.autoCorrectionFor(w, "en", previousWord = "over", staticNgramTable = emptyEn))
            assertNull("EN '$w' must not trigger grammar hint without context", AutoCorrectAndGrammarRules.detectGrammarHint(w, "en", staticNgramTable = enTable))
            assertNull("EN '$w' resolveRealWordConfusion must be null without context", CandidateRanker.resolveRealWordConfusion(w, "en", enTable))
        }
    }

    @Test
    fun germanDasDassPairUsesDecisiveBigramContext() {
        // autoCorrectionFor in sentence context
        assertEquals(
            "dass",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "das",
                locale = "de",
                previousWord = "so",
                nextWord = "es",
                staticNgramTable = deTable
            )
        )
        assertEquals(
            "dass",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "das",
                locale = "de",
                previousWord = "glaube",
                nextWord = "er",
                staticNgramTable = deTable
            )
        )
        assertEquals(
            "das",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "dass",
                locale = "de",
                previousWord = "ist",
                nextWord = "buch",
                staticNgramTable = deTable
            )
        )
        assertEquals(
            "Das",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "Dass",
                locale = "de",
                previousWord = "ist",
                nextWord = "haus",
                staticNgramTable = deTable
            )
        )

        // Ambiguous / relative-clause right-only context must NOT force correction
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "das",
                locale = "de",
                previousWord = null,
                nextWord = "er",
                staticNgramTable = deTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "das",
                locale = "de",
                previousWord = "und",
                nextWord = "sie",
                staticNgramTable = deTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "das",
                locale = "de",
                previousWord = "als",
                nextWord = "er",
                staticNgramTable = deTable
            )
        )

        // Already correct stays null
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "das",
                locale = "de",
                previousWord = "ist",
                nextWord = "buch",
                staticNgramTable = deTable
            )
        )

        // detectGrammarHint end-to-end string replacement
        val input1 = "Ich glaube das er"
        val hint1 = AutoCorrectAndGrammarRules.detectGrammarHint(input1, "de-DE", deTable)
        requireNotNull(hint1)
        assertEquals("Ich glaube dass er", applyHint(input1, hint1))

        val input2 = "Das ist dass Buch"
        val hint2 = AutoCorrectAndGrammarRules.detectGrammarHint(input2, "de-DE", deTable)
        requireNotNull(hint2)
        assertEquals("Das ist das Buch", applyHint(input2, hint2))
        assertEquals("„das“ statt „dass“", hint2.description)
    }

    @Test
    fun germanSeidSeitPairUsesDecisiveBigramContext() {
        assertEquals(
            "seid",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seit",
                locale = "de",
                previousWord = "ihr",
                staticNgramTable = deTable
            )
        )
        assertEquals(
            "seid",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seit",
                locale = "de",
                previousWord = "wo",
                nextWord = "ihr",
                staticNgramTable = deTable
            )
        )
        assertEquals(
            "seit",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seid",
                locale = "de",
                previousWord = "schon",
                nextWord = "jahren",
                staticNgramTable = deTable
            )
        )
        assertEquals(
            "seit",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seid",
                locale = "de",
                previousWord = "schon",
                staticNgramTable = deTable
            )
        )

        // Already correct stays null
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seid",
                locale = "de",
                previousWord = "ihr",
                staticNgramTable = deTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seit",
                locale = "de",
                previousWord = "schon",
                nextWord = "gestern",
                staticNgramTable = deTable
            )
        )

        // Grammar hints including trailing whitespace preservation and sentence-initial capitalization
        val h1 = AutoCorrectAndGrammarRules.detectGrammarHint("Wo seit ihr ", "de-DE", deTable)
        requireNotNull(h1)
        assertEquals("Wo seid ihr ", applyHint("Wo seit ihr ", h1))

        val h2 = AutoCorrectAndGrammarRules.detectGrammarHint("Ich bin seid Jahren", "de-DE", deTable)
        requireNotNull(h2)
        assertEquals("Ich bin seit Jahren", applyHint("Ich bin seid Jahren", h2))

        val h3 = AutoCorrectAndGrammarRules.detectGrammarHint("Seit ihr", "de-DE", deTable)
        requireNotNull(h3)
        assertEquals("Seid ihr", applyHint("Seit ihr", h3))
    }

    @Test
    fun englishTheirTherePairUsesDecisiveBigramContext() {
        assertEquals(
            "there",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "their",
                locale = "en",
                previousWord = "over",
                staticNgramTable = enTable
            )
        )
        assertEquals(
            "there",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "their",
                locale = "en",
                previousWord = "is",
                nextWord = "a",
                staticNgramTable = enTable
            )
        )
        assertEquals(
            "their",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "there",
                locale = "en",
                previousWord = "in",
                nextWord = "house",
                staticNgramTable = enTable
            )
        )
        assertEquals(
            "their",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "there",
                locale = "en",
                previousWord = "for",
                nextWord = "children",
                staticNgramTable = enTable
            )
        )

        // Ambiguous contexts must NOT force correction
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "their",
                locale = "en",
                previousWord = "and",
                staticNgramTable = enTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "there",
                locale = "en",
                previousWord = "in",
                staticNgramTable = enTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "their",
                locale = "en",
                previousWord = "in",
                staticNgramTable = enTable
            )
        )

        // Grammar hints
        val h1 = AutoCorrectAndGrammarRules.detectGrammarHint("Over their", "en-US", enTable)
        requireNotNull(h1)
        assertEquals("Over there", applyHint("Over their", h1))
        assertEquals("Use 'there'", h1.description)

        val h2 = AutoCorrectAndGrammarRules.detectGrammarHint("For there children", "en-US", enTable)
        requireNotNull(h2)
        assertEquals("For their children", applyHint("For there children", h2))

        val h3 = AutoCorrectAndGrammarRules.detectGrammarHint("There house", "en-US", enTable)
        requireNotNull(h3)
        assertEquals("Their house", applyHint("There house", h3))
    }

    @Test
    fun englishItsItsContractionPairUsesDecisiveBigramContext() {
        assertEquals(
            "it's",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "its",
                locale = "en",
                previousWord = "think",
                nextWord = "a",
                staticNgramTable = enTable
            )
        )
        assertEquals(
            "it's",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "its",
                locale = "en",
                previousWord = "because",
                nextWord = "too",
                staticNgramTable = enTable
            )
        )
        assertEquals(
            "its",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "it's",
                locale = "en",
                previousWord = "in",
                nextWord = "own",
                staticNgramTable = enTable
            )
        )
        assertEquals(
            "its",
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "it’s",
                locale = "en",
                previousWord = "on",
                nextWord = "way",
                staticNgramTable = enTable
            )
        )

        // Ambiguous left-only context stays untouched
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "its",
                locale = "en",
                previousWord = "and",
                staticNgramTable = enTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "it's",
                locale = "en",
                previousWord = "and",
                staticNgramTable = enTable
            )
        )

        // Already correct stays null
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "it's",
                locale = "en",
                previousWord = "think",
                nextWord = "a",
                staticNgramTable = enTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "its",
                locale = "en",
                previousWord = "with",
                nextWord = "tail",
                staticNgramTable = enTable
            )
        )

        // Grammar hints
        val h1 = AutoCorrectAndGrammarRules.detectGrammarHint("I think its a", "en-US", enTable)
        requireNotNull(h1)
        assertEquals("I think it's a", applyHint("I think its a", h1))
        assertEquals("Use 'it's'", h1.description)

        val h2 = AutoCorrectAndGrammarRules.detectGrammarHint("In it's own", "en-US", enTable)
        requireNotNull(h2)
        assertEquals("In its own", applyHint("In it's own", h2))

        val h3 = AutoCorrectAndGrammarRules.detectGrammarHint("Its a", "en-US", enTable)
        requireNotNull(h3)
        assertEquals("It's a", applyHint("Its a", h3))
    }

    @Test
    fun mismatchedLanguageTableAndCommaBoundariesStaySafe() {
        // Passing an EN table for DE text or DE table for EN text must do nothing
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "seit",
                locale = "de",
                previousWord = "ihr",
                staticNgramTable = enTable
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.autoCorrectionFor(
                word = "their",
                locale = "en",
                previousWord = "over",
                staticNgramTable = deTable
            )
        )
        assertNull(AutoCorrectAndGrammarRules.detectGrammarHint("Wo seit ihr", "de-DE", enTable))
        assertNull(AutoCorrectAndGrammarRules.detectGrammarHint("Over their", "en-US", deTable))

        // Comma prevents crossing clause boundary for bigram matching
        val commaTable = syntheticTable(
            "en",
            Triple("over", "there", 220),
            Triple("over", "their", 10)
        )
        assertNull(AutoCorrectAndGrammarRules.detectGrammarHint("Come over, their", "en-US", commaTable))
        assertNull(AutoCorrectAndGrammarRules.detectGrammarHint("Come over, their ", "en-US", commaTable))

        // Relative-clause right-only guard: das -> dass must not fire without left context
        val relativeTable = syntheticTable(
            "de",
            Triple("dass", "er", 196),
            Triple("das", "er", 85)
        )
        assertNull(AutoCorrectAndGrammarRules.detectGrammarHint("das er", "de-DE", relativeTable))
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("das", "de", previousWord = null, nextWord = "er", staticNgramTable = relativeTable))
    }

    @Test
    fun bigramContextBonusBreaksAutocorrectTiesWithoutOverridingWhenAbsent() {
        val tieTable = syntheticTable(
            "de",
            Triple("mein", "haus", 250),
            Triple("mein", "maus", 10)
        )

        assertEquals(0.0, CandidateRanker.bigramContextBonus("mein", "haus", null), 0.0001)
        assertEquals(0.0, CandidateRanker.bigramContextBonus("", "haus", tieTable), 0.0001)
        assertEquals(0.0, CandidateRanker.bigramContextBonus("mein", "unbekannt", tieTable), 0.0001)

        val highBonus = CandidateRanker.bigramContextBonus("mein", "haus", tieTable)
        val lowBonus = CandidateRanker.bigramContextBonus("mein", "maus", tieTable)
        assertTrue("Expected highBonus=$highBonus > lowBonus=$lowBonus > 0", highBonus > lowBonus && lowBonus > 0.0)
        assertTrue("Expected highBonus=$highBonus <= 0.22", highBonus <= 0.22)

        // Equidistant typo "baus" between "haus" and "maus" (both distance 1 from "baus" on DE layout? check with known equidistant pair)
        val pairCountBefore = tieTable.pairCount
        assertEquals(pairCountBefore, tieTable.pairCount)
        assertEquals(250, tieTable.bigramScore("mein", "haus"))
        assertEquals(10, tieTable.bigramScore("mein", "maus"))

        // Equidistant insertion tie: "ater" -> "water" vs "later" (both rawDist = 1.0, freqBonus = 0.28).
        // Without decisive bigram context, it stays untouched; with strong bigram context, "water" wins.
        val enTieTable = syntheticTable(
            "en",
            Triple("cold", "water", 250)
        )
        val withoutBigram = AutoCorrectAndGrammarRules.autoCorrectionFor(
            word = "ater",
            locale = "en",
            previousWord = "cold",
            staticNgramTable = null
        )
        val withBigram = AutoCorrectAndGrammarRules.autoCorrectionFor(
            word = "ater",
            locale = "en",
            previousWord = "cold",
            staticNgramTable = enTieTable
        )
        assertNull("Without bigram context, ambiguous 'ater' should not be forced: got $withoutBigram", withoutBigram)
        assertEquals("water", withBigram)
    }

    @Test
    fun staticTableRemainsImmutableAfterRealWordQueries() {
        val pairsBefore = enTable.pairCount
        val scoreBefore = enTable.bigramScore("think", "it's")
        assertEquals("it's", AutoCorrectAndGrammarRules.autoCorrectionFor("its", "en", previousWord = "think", nextWord = "a", staticNgramTable = enTable))
        assertEquals(pairsBefore, enTable.pairCount)
        assertEquals(scoreBefore, enTable.bigramScore("think", "it's"))
    }

    @Test
    fun suggestionEngineForwardsStaticNgramTableToAutoCorrectAndGrammarHints() {
        // Direct SuggestionEngine.autoCorrectionFor forwarding
        assertEquals(
            "seid",
            SuggestionEngine.autoCorrectionFor("seit", "de", previousWord = "ihr", staticNgramTable = deTable)
        )
        assertEquals(
            "dass",
            SuggestionEngine.autoCorrectionFor("das", "de", previousWord = "glaube", nextWord = "er", staticNgramTable = deTable)
        )
        assertEquals(
            "there",
            SuggestionEngine.autoCorrectionFor("their", "en", previousWord = "over", staticNgramTable = enTable)
        )
        assertEquals(
            "it's",
            SuggestionEngine.autoCorrectionFor("its", "en", previousWord = "think", nextWord = "a", staticNgramTable = enTable)
        )
        assertNull(
            SuggestionEngine.autoCorrectionFor("seit", "de", previousWord = "ihr", staticNgramTable = null)
        )

        // Direct SuggestionEngine.detectGrammarHint forwarding
        val deHint = SuggestionEngine.detectGrammarHint("Wo seit ihr", "de-DE", staticNgramTable = deTable)
        requireNotNull(deHint)
        assertEquals("Wo seid ihr", applyHint("Wo seit ihr", deHint))

        val enHint = SuggestionEngine.detectGrammarHint("I think its a", "en-US", staticNgramTable = enTable)
        requireNotNull(enHint)
        assertEquals("I think it's a", applyHint("I think its a", enHint))

        assertNull(SuggestionEngine.detectGrammarHint("Wo seit ihr", "de-DE", staticNgramTable = null))

        // SuggestionEngine.suggestionsFor with staticNgramTable (grammar chips ON)
        val deChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Wo seit ihr",
            locale = "de-DE",
            includeGrammarChips = true,
            staticNgramTable = deTable
        )
        assertTrue("Expected grammar fix chip 'seid ihr' in $deChips", deChips.any { it.isGrammarFix && it.text == "seid ihr" })

        val enItsChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "I think its a",
            locale = "en-US",
            includeGrammarChips = true,
            staticNgramTable = enTable
        )
        assertTrue("Expected grammar fix chip \"it's a\" in $enItsChips", enItsChips.any { it.isGrammarFix && it.text == "it's a" })

        // SuggestionEngine.suggestionsFor with staticNgramProvider (grammar chips ON, no direct table)
        val providerChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Ich glaube das er",
            locale = "de-DE",
            includeGrammarChips = true,
            staticNgramProvider = { lang -> if (lang.startsWith("de")) deTable else enTable }
        )
        assertTrue("Expected grammar fix chip 'dass er' in $providerChips", providerChips.any { it.isGrammarFix && it.text == "dass er" })

        // SuggestionEngine.suggestionsFor with grammar chips OFF still surfaces real-word correction chip
        // (use an offline pack containing the typed word so fuzzy fallback is suppressed)
        val enPackWithTheir = OfflineDictionaryPackManager.parseFrequencyWordList(
            "en",
            sequenceOf("their 1000", "there 1000", "over 1000")
        )
        val noGrammarEnWithoutTable = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Over their",
            locale = "en-US",
            includeGrammarChips = false,
            includeEmoji = false,
            offlinePack = enPackWithTheir,
            staticNgramTable = null
        )
        assertTrue(
            "Without table, 'there' must not be injected for known word 'their': $noGrammarEnWithoutTable",
            noGrammarEnWithoutTable.none { it.isCorrection && it.text == "there" }
        )
        val noGrammarEn = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Over their",
            locale = "en-US",
            includeGrammarChips = false,
            includeEmoji = false,
            offlinePack = enPackWithTheir,
            staticNgramTable = enTable
        )
        assertTrue("Expected real-word correction chip 'there' in $noGrammarEn", noGrammarEn.any { it.isCorrection && it.text == "there" })

        val dePackWithSeit = OfflineDictionaryPackManager.parseFrequencyWordList(
            "de",
            sequenceOf("seid 1000", "seit 1000", "ihr 1000")
        )
        val noGrammarDeWithoutTable = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "ihr seit",
            locale = "de-DE",
            includeGrammarChips = false,
            includeEmoji = false,
            offlinePack = dePackWithSeit,
            staticNgramTable = null
        )
        assertTrue(
            "Without table, 'seid' must not be injected for known word 'seit': $noGrammarDeWithoutTable",
            noGrammarDeWithoutTable.none { it.isCorrection && it.text == "seid" }
        )
        val noGrammarDe = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "ihr seit",
            locale = "de-DE",
            includeGrammarChips = false,
            includeEmoji = false,
            offlinePack = dePackWithSeit,
            staticNgramTable = deTable
        )
        assertTrue("Expected real-word correction chip 'seid' in $noGrammarDe", noGrammarDe.any { it.isCorrection && it.text == "seid" })

        // Null-safe fallback when no table is provided (grammar chips ON)
        val noTableChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Over their",
            locale = "en-US",
            includeGrammarChips = true,
            offlinePack = enPackWithTheir,
            staticNgramTable = null
        )
        assertTrue("Without table, 'there' grammar fix must not be forced: $noTableChips", noTableChips.none { it.isGrammarFix || it.text == "there" })

        // Mismatched table language via provider is ignored safely
        val mismatchedChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Over their",
            locale = "en-US",
            includeGrammarChips = true,
            offlinePack = enPackWithTheir,
            staticNgramProvider = { deTable }
        )
        assertTrue("Mismatched DE table must not fix EN text: $mismatchedChips", mismatchedChips.none { it.isGrammarFix || it.text == "there" })
    }
}
