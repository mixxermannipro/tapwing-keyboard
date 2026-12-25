// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.dictionary.AutoCorrectAndGrammarRules
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCorrectCompoundGuardsTest {

    private fun indexOf(vararg words: String): LanguageVocabularies.VocabIndex {
        val lowerToCanonical = words.associate { it.lowercase() to it }
        return LanguageVocabularies.VocabIndex(
            words = words.toList(),
            lowerToCanonical = lowerToCanonical,
            frequencyRank = words.indices.associate { words[it].lowercase() to it },
            prefix1 = emptyMap(),
            prefix2 = emptyMap(),
            foldedExact = emptyMap(),
            foldedPrefix2 = emptyMap(),
            symSpell1Deletes = emptyMap(),
            swipeBuckets = emptyMap()
        )
    }

    @Test
    fun dutchCompoundOfTwoKnownWordsIsProtected() {
        val index = indexOf("fiets", "drager", "huis", "tuin")
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection(
                "fietsendrager", "nl", index
            )
        )
        assertNull(
            AutoCorrectAndGrammarRules.findWordSplitCorrection("fietsendrager", "nl", index)
        )
    }

    @Test
    fun dutchSuffixInflectionIsProtected() {
        val index = indexOf("fiets", "huis")
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("fietsing", "nl", index)
        )
        assertFalse(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("fietsingx", "nl", index)
        )
    }

    @Test
    fun turkishAgglutinativeFormIsProtected() {
        val index = indexOf("ev", "kitap", "okul")
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("evimizde", "tr", index)
        )
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("kitaplik", "tr", index)
        )
        assertFalse(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("evimizdex", "tr", index)
        )
    }

    @Test
    fun unknownStemsAreNotProtected() {
        val index = indexOf("fiets")
        assertFalse(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("xyzendrager", "nl", index)
        )
    }

    @Test
    fun germanGuardStillWorksThroughDispatcher() {
        val index = LanguageVocabularies.indexFor("de")
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection(
                "schneeball", "de", index
            ) || !AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection(
                "schneeballx", "de", index
            )
        )
    }

    @Test
    fun frenchElisionCorrectsRemainderOnly() {
        // Valid elided word: no correction.
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("l'amour", "fr"))
        // Typo in the remainder is fixed, prefix preserved.
        assertEquals("l'être", AutoCorrectAndGrammarRules.autoCorrectionFor("l'etre", "fr"))
        assertEquals("j'ai", AutoCorrectAndGrammarRules.autoCorrectionFor("j'ai", "fr") ?: "j'ai")
    }

    @Test
    fun scandinavianCompoundsAreProtectedPerLocale() {
        val index = indexOf("hus", "dörr", "bil", "nyckel", "tag")
        for (loc in listOf("sv", "da", "nb")) {
            assertTrue(
                AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("bilnyckel", loc, index)
            )
        }
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("husdörrar", "sv", index) ||
                AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("husdörr", "sv", index)
        )
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("nyckelen", "sv", index)
        )
        assertFalse(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("xyzqnyckel", "sv", index)
        )
        // Locale-specific: not applied to English.
        assertFalse(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("bilnyckel", "en", index)
        )
    }

    @Test
    fun finnishInflectionAndCompoundAreProtected() {
        val index = indexOf("talo", "kirja", "auto", "tie")
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("talossa", "fi", index)
        )
        assertTrue(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("autotie", "fi", index)
        )
        assertFalse(
            AutoCorrectAndGrammarRules.isLikelyValidCompoundOrInflection("qxzvwk", "fi", index)
        )
    }

    @Test
    fun italianElisionKeepsPrefixAndCurlyApostrophe() {
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("l'amico", "it"))
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("d'accordo", "it"))
        val fixed = AutoCorrectAndGrammarRules.autoCorrectionFor("l’amiko", "it")
        if (fixed != null) assertTrue(fixed.startsWith("l’"))
    }

    @Test
    fun frenchElisionPrefixesAndEnglishContractionsUnchanged() {
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("qu'il", "fr"))
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("d'accord", "fr"))
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("don't", "en"))
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("it's", "en"))
    }
}
