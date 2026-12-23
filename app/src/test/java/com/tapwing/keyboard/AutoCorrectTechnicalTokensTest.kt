// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.dictionary.AutoCorrectAndGrammarRules
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCorrectTechnicalTokensTest {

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
    fun technicalTokensAreSkippedForAutocorrect() {
        for (token in listOf(
            "user@example.com", "https://example.com", "www.example.com", "@handle",
            "user+tag@example.com", "#hashtag", "snake_case_name", "myVariableName",
            "docs/readme.md", "version2", "UPPERCASE", "example.com#section"
        )) {
            assertTrue("$token should be skipped", AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken(token, "en"))
            assertNull("$token should not be autocorrected", AutoCorrectAndGrammarRules.autoCorrectionFor(token, "en"))
        }
    }

    @Test
    fun plainWordsAreNotSkipped() {
        assertFalse(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("hello", "en"))
        assertFalse(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("haus", "de"))
    }

    @Test
    fun technicalTokensAreNeverSplit() {
        val index = indexOf("user", "example", "docs", "readme", "hello", "world")
        for (token in listOf("user@example", "docs/readme", "hello_world", "hello#world", "hello+world")) {
            assertNull("$token should not be split", AutoCorrectAndGrammarRules.findWordSplitCorrection(token, "en", index))
        }
    }
}
