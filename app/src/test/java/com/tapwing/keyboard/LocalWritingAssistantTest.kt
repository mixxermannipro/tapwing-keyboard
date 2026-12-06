// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWritingAssistantTest {

    @Test
    fun proofreadFixesTyposDuplicatesAndPunctuation() {
        val de = LocalWritingAssistant.transform("ihc bin bin heut spät dran", WritingAction.PROOFREAD, "de")
        assertEquals("Ich bin heute spät dran.", de)

        val en = LocalWritingAssistant.transform("teh meeting is at at noon", WritingAction.PROOFREAD, "en")
        assertEquals("The meeting is at noon.", en)
    }

    @Test
    fun professionalRewritesInformalGreeting() {
        val de = LocalWritingAssistant.transform("hey kannst du mir das schicken? lg", WritingAction.PROFESSIONAL, "de")
        assertTrue(de.startsWith("Guten Tag"))
        assertTrue(de.contains("könnten Sie"))
        assertTrue(de.contains("Mit freundlichen Grüßen"))
    }

    @Test
    fun conciseRemovesFillers() {
        val en = LocalWritingAssistant.transform(
            "I basically just really want to actually verify this",
            WritingAction.CONCISE,
            "en"
        )
        assertFalse(en.contains("basically", ignoreCase = true))
        assertFalse(en.contains("actually", ignoreCase = true))
    }

    @Test
    fun emotiveAddsWarmEnding() {
        val de = LocalWritingAssistant.transform("Danke für die Hilfe.", WritingAction.EMOTIVE, "de")
        assertTrue(de.endsWith("! 😊"))
    }

    @Test
    fun proofreadPreservesUrlsEmailsTimesAndDecimalNumbers() {
        val out = LocalWritingAssistant.proofread(
            "Besuch https://tapwing.de um 14:30 für 1,50 € oder schreib an max@tapwing.de",
            "de"
        )
        assertEquals(
            "Besuch https://tapwing.de um 14:30 für 1,50 € oder schreib an max@tapwing.de.",
            out
        )
    }

    @Test
    fun translateConciseInOrderToAndRephraseCasingBehaveCorrectly() {
        val translateMsg = LocalWritingAssistant.transform("Hallo Welt", WritingAction.TRANSLATE, "de")
        assertTrue(translateMsg.contains("lokales KI-Modell") || translateMsg.contains("Cloud"))

        val concise = LocalWritingAssistant.transform("We need this in order to finish.", WritingAction.CONCISE, "en")
        assertTrue("got: $concise", concise.contains("to finish"))

        val rephrased = LocalWritingAssistant.transform("Alles läuft nach Plan.", WritingAction.REPHRASE, "de")
        assertTrue(rephrased.startsWith("Kurz gesagt: Alles"))
    }
}
