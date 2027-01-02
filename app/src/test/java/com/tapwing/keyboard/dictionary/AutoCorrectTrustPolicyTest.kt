// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCorrectTrustPolicyTest {

    @Test
    fun protectsHandlesHashtagsUrlsCodeAndMidSentenceProperNouns() {
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("@tapwing", atSentenceStart = false))
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("#android", atSentenceStart = false))
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("tapwing.pages.dev", atSentenceStart = false))
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("camelCase", atSentenceStart = false))
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("snake_case", atSentenceStart = false))
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("v3beta", atSentenceStart = false))
        assertTrue(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("Graz", atSentenceStart = false, isKnownCommonLowercaseWord = false))
        assertFalse(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("teh", atSentenceStart = false))
        assertFalse(AutoCorrectConfidencePolicy.isProtectedFromAutoCorrect("Hallo", atSentenceStart = true))
    }

    @Test
    fun respectsSessionBackspaceUndoSoftSuppression() {
        val rejected = setOf("teh" to "the")
        assertFalse(
            AutoCorrectConfidencePolicy.shouldAllowSilentAutoCorrect(
                typed = "teh",
                candidate = "the",
                atSentenceStart = false,
                rejectedPairs = rejected
            )
        )
        assertTrue(
            AutoCorrectConfidencePolicy.shouldAllowSilentAutoCorrect(
                typed = "adn",
                candidate = "and",
                atSentenceStart = false,
                rejectedPairs = rejected
            )
        )
    }

    @Test
    fun zeroTypoLearningGuardRejectsUndoneAndGibberishTokens() {
        assertFalse(AutoCorrectConfidencePolicy.shouldLearnWord("Tapwing", wasRecentlyUndone = true))
        assertFalse(AutoCorrectConfidencePolicy.shouldLearnWord("haaaallo", wasRecentlyUndone = false))
        assertFalse(AutoCorrectConfidencePolicy.shouldLearnWord("bcdfghjk", wasRecentlyUndone = false))
        assertTrue(AutoCorrectConfidencePolicy.shouldLearnWord("Tapwing", wasRecentlyUndone = false))
    }

    @Test
    fun detectsClickableRetroactiveGrammarFixChipsForGermanAndEnglish() {
        val deFix = AutoCorrectConfidencePolicy.detectRetroactiveGrammarChip("ich warte seid gestern", "de")
        assertNotNull(deFix)
        assertEquals("seid gestern", deFix!!.originalPhrase)
        assertEquals("seit gestern", deFix.suggestedPhrase)

        val enFix = AutoCorrectConfidencePolicy.detectRetroactiveGrammarChip("You should of told me", "en")
        assertNull(enFix) // trailing is "told me", not "should of"

        val enTrailing = AutoCorrectConfidencePolicy.detectRetroactiveGrammarChip("I should of", "en")
        assertNotNull(enTrailing)
        assertEquals("should have", enTrailing!!.suggestedPhrase)

        val welcome = AutoCorrectConfidencePolicy.detectRetroactiveGrammarChip("Your welcome", "en")
        assertNotNull(welcome)
        assertEquals("You're welcome", welcome!!.suggestedPhrase)
    }
}
