// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.data.VoiceDictationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationFidelityGuardHardeningTest {

    @Test
    fun rejectsDroppedOrFlippedGermanAndEnglishNegations() {
        val rawDe = "Ich kann morgen nicht kommen und habe kein Auto."
        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = rawDe,
                candidate = "Ich kann morgen kommen und habe ein Auto."
            )
        )

        val rawEn = "Please do not deploy this release without tests."
        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = rawEn,
                candidate = "Please deploy this release with tests."
            )
        )

        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "I don't think this is ready.",
                candidate = "I do not think this is ready."
            )
        )
    }

    @Test
    fun rejectsAlteredNumbersUnitsVersionsCodesAndIds() {
        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Das Paket wiegt 12 kg und kostet 45,50 EUR.",
                candidate = "Das Paket wiegt 12 g und kostet 45,50 EUR."
            )
        )

        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Bitte Release v2.9.4 für Ticket PROJ-4821 prüfen.",
                candidate = "Bitte Release v2.9.5 für Ticket PROJ-4821 prüfen."
            )
        )

        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Ticket PROJ-4821 ist auf https://status.example.org sichtbar.",
                candidate = "Ticket PROJ-9999 ist auf https://status.example.org sichtbar."
            )
        )

        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "ähm bitte release v2.9.4 für ticket PROJ-4821 mit 12 kg prüfen",
                candidate = "Bitte Release v2.9.4 für Ticket PROJ-4821 mit 12 kg prüfen."
            )
        )
    }

    @Test
    fun rejectsCollapsedIntentionalEmphaticRepeats() {
        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Das war sehr sehr wichtig für uns.",
                candidate = "Das war sehr wichtig für uns."
            )
        )
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Das war sehr sehr wichtig für uns.",
                candidate = "Das war sehr, sehr wichtig für uns."
            )
        )
    }

    @Test
    fun rejectsUnintendedTranslationDuringGermanEnglishCodeSwitching() {
        val rawMixed = "Wir müssen das Deployment für den Release Branch heute abschließen."
        val wronglyTranslated = "We must finish the deployment for the release branch today."
        assertFalse(
            DictationFidelityGuard.isFaithfulForMode(
                rawTranscript = rawMixed,
                candidate = wronglyTranslated,
                mode = VoiceDictationMode.NATURAL_CLEANUP
            )
        )
        assertFalse(
            DictationFidelityGuard.isFaithfulForMode(
                rawTranscript = rawMixed,
                candidate = wronglyTranslated,
                mode = VoiceDictationMode.CONCISE
            )
        )
    }

    @Test
    fun rejectsPromptTagLeakageAndFallsBackToRuleCleanedOutput() {
        val raw = "ähm schick mir bitte die Rechnung"
        val ruleCleaned = "Schick mir bitte die Rechnung."
        val leaked = "<USER_SPEECH>Schick mir bitte die Rechnung.</USER_SPEECH>"

        val selected = DictationFidelityGuard.selectSafeCleanupForMode(
            rawTranscript = raw,
            ruleCleaned = ruleCleaned,
            aiCandidate = leaked,
            mode = VoiceDictationMode.NATURAL_CLEANUP
        )
        assertEquals(ruleCleaned, selected)

        val expanded = "Schick mir bitte die Rechnung. Außerdem wollte ich noch fragen wie das Wetter nächste Woche in München wird und ob wir einen neuen Vertrag aufsetzen sollen."
        val selectedAfterHallucination = DictationFidelityGuard.selectSafeCleanupForMode(
            rawTranscript = raw,
            ruleCleaned = ruleCleaned,
            aiCandidate = expanded,
            mode = VoiceDictationMode.NATURAL_CLEANUP
        )
        assertEquals(ruleCleaned, selectedAfterHallucination)
    }
}
