// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.ime.VoiceSessionCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureNanoTime

class RamblerDictationParityTest {

    @Test
    fun resolvesNaturalGermanAndEnglishSelfCorrections() {
        assertEquals(
            "Treffen wir uns Mittwoch.",
            NaturalVoiceCleaner.clean("Treffen wir uns Dienstag, nein, Mittwoch", "de-DE")
        )
        assertEquals(
            "Um 15 Uhr im Büro.",
            NaturalVoiceCleaner.clean("um 14 Uhr, also 15 Uhr im Büro", "de-DE")
        )
        assertEquals(
            "See you Wednesday.",
            NaturalVoiceCleaner.clean("see you Tuesday, no, Wednesday", "en-US")
        )
    }

    @Test
    fun parsesFreeFormVoiceEditCommandsAndReplacements() {
        assertEquals(
            VoiceCommandResult.ReplaceText("blau", "grün"),
            NaturalVoiceCleaner.parseCommandOrClean("Ändere blau zu grün.", "de-DE")
        )
        assertEquals(
            VoiceCommandResult.ReplaceText("Samstag", "Sonntag"),
            NaturalVoiceCleaner.parseCommandOrClean("Ersetze Samstag durch Sonntag", "de-DE")
        )
        assertEquals(
            VoiceCommandResult.ReplaceText("blue", "green"),
            NaturalVoiceCleaner.parseCommandOrClean("change blue to green", "en-US")
        )
        assertEquals(
            VoiceCommandResult.RewriteAction(WritingAction.PROFESSIONAL),
            NaturalVoiceCleaner.parseCommandOrClean("Das klingt zu locker, mach das professioneller.", "de-DE")
        )
        assertEquals(
            VoiceCommandResult.RewriteAction(WritingAction.CONCISE),
            NaturalVoiceCleaner.parseCommandOrClean("Mach das kürzer und direkter", "de-DE")
        )
        assertEquals(
            VoiceCommandResult.RewriteAction(WritingAction.PROFESSIONAL),
            NaturalVoiceCleaner.parseCommandOrClean("Make it sound more formal.", "en-US")
        )

        val replaced = VoiceEditCommandParser.applyReplacement(
            existingText = "Treffen am Samstag um 10 Uhr.",
            target = "samstag",
            replacement = "sonntag"
        )
        assertEquals("Treffen am Sonntag um 10 Uhr.", replaced)
    }

    @Test
    fun parsesSpokenEmojiInsertionCommands() {
        val sushi = NaturalVoiceCleaner.parseCommandOrClean("Füge ein Sushi-Emoji hinzu.", "de-DE")
        assertEquals(VoiceCommandResult.AppendEmojis("🍣"), sushi)

        val multi = NaturalVoiceCleaner.parseCommandOrClean("Füge ein paar Emojis hinzu", "de-DE")
        assertTrue(multi is VoiceCommandResult.AppendEmojis && multi.emojis.isNotEmpty())

        val thumbs = NaturalVoiceCleaner.parseCommandOrClean("Add a thumbs up emoji", "en-US")
        assertEquals(VoiceCommandResult.AppendEmojis("👍"), thumbs)
    }

    @Test
    fun preservesMidSentenceGermanEnglishCodeSwitching() {
        val out = NaturalVoiceCleaner.clean(
            rawTranscript = "ähm das Meeting startet um three o'clock im Büro",
            locale = "de-DE",
            multilingual = true
        )
        assertTrue("Expected 'um' preserved in bilingual text, got '$out'", out.contains("um three o'clock"))
        assertTrue("Expected 'Meeting' preserved, got '$out'", out.contains("Meeting"))
    }

    @Test
    fun customVoiceVocabularyExcludesPrivateAndIncognitoEditors() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        repeat(3) {
            store.recordTypedWord("Tapwing", null, learningEnabled = true, incognito = false)
        }
        val prefs = TapwingPrefs(
            incognitoMode = false,
            personalProfile = PersonalProfile(
                firstName = "Manuel",
                lastName = "Muster",
                company = "TapwingLabs",
                city = "München",
                emails = listOf("secret@example.com"),
                phones = listOf("+49123456789")
            )
        )
        val allowed = VoiceSessionCoordinator.buildCustomVoiceVocabulary(
            prefs = prefs,
            privateEditor = false,
            dictionaryStore = store,
            appPackage = null
        )
        assertTrue("Tapwing" in allowed)
        assertTrue("Manuel" in allowed)
        assertTrue("TapwingLabs" in allowed)
        assertTrue("secret@example.com" !in allowed)
        assertTrue("+49123456789" !in allowed)

        assertTrue(
            VoiceSessionCoordinator.buildCustomVoiceVocabulary(
                prefs = prefs,
                privateEditor = true,
                dictionaryStore = store,
                appPackage = null
            ).isEmpty()
        )
        assertTrue(
            VoiceSessionCoordinator.buildCustomVoiceVocabulary(
                prefs = prefs.copy(incognitoMode = true),
                privateEditor = false,
                dictionaryStore = store,
                appPackage = null
            ).isEmpty()
        )
    }

    @Test
    fun fakeEngineStopToCommitPipelineOverheadStaysWellBelowRamblerBudget() {
        val fakeEngine: (String) -> String = { raw -> raw }
        val samples = listOf(
            "ähm treffen wir uns dienstag nein mittwoch um 15 uhr",
            "please change monday to tuesday and add a thumbs up emoji",
            "einkaufsliste: milch, brot und käse"
        )
        repeat(50) { idx ->
            NaturalVoiceCleaner.parseCommandOrClean(fakeEngine(samples[idx % samples.size]), "de-DE", multilingual = true)
        }
        val latenciesMs = samples.map { sample ->
            val ns = measureNanoTime {
                val raw = fakeEngine(sample)
                NaturalVoiceCleaner.parseCommandOrClean(raw, "de-DE", multilingual = true)
            }
            ns / 1_000_000.0
        }
        val maxMs = latenciesMs.max()
        assertTrue("Expected fake-engine stop-to-commit overhead < 50ms, got $maxMs ms", maxMs < 50.0)
    }
}
