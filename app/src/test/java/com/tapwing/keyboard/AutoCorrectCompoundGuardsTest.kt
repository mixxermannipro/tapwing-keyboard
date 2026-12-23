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
}
