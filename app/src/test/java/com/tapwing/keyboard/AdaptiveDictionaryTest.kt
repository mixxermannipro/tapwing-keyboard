// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.ai.LocalWritingAssistant
import com.tapwing.keyboard.ai.WritingAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveDictionaryTest {

    @Test
    fun nextWordsPreferExactLocalContextAndMergeCaseVariants() {
        val store = AdaptiveDictionaryStore(null)
        repeat(40) {
            store.recordTypedWord("home", "am", true, false, "they", locale = "en", appPackage = "test.chat")
        }
        store.recordTypedWord("ready", "am", true, false, "I", locale = "en", appPackage = "test.chat")
        store.recordTypedWord("Ready", "am", true, false, "I", locale = "en", appPackage = "test.chat")
        val predictions = store.predictNextWords("am", previousTwoWord = "I", appPackage = "test.chat")
        assertEquals("ready", predictions.first().lowercase())
        assertEquals(1, predictions.count { it.equals("ready", ignoreCase = true) })
        store.recordTypedWord("am", "I", true, false, locale = "en")
        assertEquals(listOf("am"), store.predictNextWords("I"))
    }

    @Test
    fun importedWordsProtectFromAutocorrectAndPrioritizeSuggestions() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        store.importText("standart\nTapwingFlow,150\nbrb => Bin gleich zurück")

        assertNull(SuggestionEngine.autoCorrectionFor("standart", "de", store))

        val chips = SuggestionEngine.suggestionsFor("Tapw", "de", dictionaryStore = store)
        assertEquals("TapwingFlow", chips.first().text)

        val sc = SuggestionEngine.suggestionsFor("brb", "de", dictionaryStore = store)
        assertTrue(sc.any { it.isShortcut && it.text == "Bin gleich zurück" })
    }

    @Test
    fun adaptiveLearningPredictsNextWordAndRespectsRejectedCorrections() {
        val store = AdaptiveDictionaryStore(storageFile = null)

        repeat(4) {
            store.recordTypedWord("Kaffee", previousWord = "guten", learningEnabled = true, incognito = false)
        }
        val predictions = store.predictNextWords("guten")
        assertEquals("Kaffee", predictions.first())

        val stripSuggestions = SuggestionEngine.suggestionsFor("guten ", "de", dictionaryStore = store)
        assertEquals("Kaffee", stripSuggestions.first().text)

        store.recordCorrectionRejected("nciht", learningEnabled = true, incognito = false)
        assertNull(SuggestionEngine.autoCorrectionFor("nciht", "de", store))

        store.addCustomWord("TapwingAI")
        val proof = LocalWritingAssistant.transform("ich nutze tapwingai heute", WritingAction.PROOFREAD, "de", store)
        assertTrue(proof.contains("TapwingAI"))
    }

    @Test
    fun sentenceStartCapitalizationNeverForcesMidSentenceUnd() {
        val store = AdaptiveDictionaryStore(storageFile = null)

        // User repeatedly starts sentences with "Und"
        repeat(10) {
            store.recordTypedWord(
                word = "Und",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                wasSentenceStart = true,
                locale = "de"
            )
        }

        // Mid-sentence "und" MUST NOT be autocorrected to "Und"
        assertNull(SuggestionEngine.autoCorrectionFor("und", "de", store, atSentenceStart = false))

        // Proofreading mid-sentence "ich und du" keeps lowercase "und"
        val proof = LocalWritingAssistant.transform("ich und du", WritingAction.PROOFREAD, "de", store)
        assertEquals("Ich und du.", proof)
    }

    @Test
    fun trigramAndContextPrefixRankingImproveOverTime() {
        val store = AdaptiveDictionaryStore(storageFile = null)

        repeat(3) {
            store.recordTypedWord(
                word = "Büro",
                previousWord = "ins",
                previousTwoWord = "fahre",
                learningEnabled = true,
                incognito = false,
                wasSentenceStart = false,
                locale = "de"
            )
        }

        val next = store.predictNextWords(previousWord = "ins", previousTwoWord = "fahre")
        assertEquals("Büro", next.first())

        val strip = SuggestionEngine.suggestionsFor("ich fahre ins ", "de", dictionaryStore = store)
        assertEquals("Büro", strip.first().text)

        assertNotNull(store.lookupShortcut("/woche", "de"))
        assertNotNull(store.lookupShortcut("/jahr", "en"))
    }

    @Test
    fun perAppContextLearnsWordsAndWritingTonesSeparately() {
        val store = AdaptiveDictionaryStore(storageFile = null)

        // Teach "Quartalsbericht" specifically for Gmail and "Brudi" for WhatsApp
        repeat(4) {
            store.recordTypedWord(
                word = "Quartalsbericht",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                locale = "de",
                appPackage = "com.google.android.gm"
            )
            store.recordTypedWord(
                word = "Quartalsplan",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                locale = "de",
                appPackage = "com.slack"
            )
        }

        val gmCandidates = store.rankedPrefixCandidates("Quar", appPackage = "com.google.android.gm")
        val slackCandidates = store.rankedPrefixCandidates("Quar", appPackage = "com.slack")
        assertEquals("Quartalsbericht", gmCandidates.first())
        assertEquals("Quartalsplan", slackCandidates.first())

        assertEquals(WritingAction.CASUAL, store.preferredToneForApp("com.whatsapp"))
        assertEquals(WritingAction.PROFESSIONAL, store.preferredToneForApp("com.google.android.gm"))

        store.recordAppWritingAction("com.whatsapp", WritingAction.CONCISE, learningEnabled = true, incognito = false)
        assertEquals(WritingAction.CONCISE, store.preferredToneForApp("com.whatsapp"))
    }

    @Test
    fun perAppBigramsPersonalCorrectionsAndRecentEmojisPersist() {
        val tempFile = java.io.File.createTempFile("tapwing_dict_test", ".json")
        tempFile.deleteOnExit()
        val store = AdaptiveDictionaryStore(storageFile = tempFile)

        repeat(3) {
            store.recordTypedWord(
                word = "Alter",
                previousWord = "hallo",
                learningEnabled = true,
                incognito = false,
                locale = "de",
                appPackage = "com.whatsapp"
            )
            store.recordTypedWord(
                word = "Kollegen",
                previousWord = "hallo",
                learningEnabled = true,
                incognito = false,
                locale = "de",
                appPackage = "com.google.android.gm"
            )
        }

        assertEquals("Alter", store.predictNextWords("hallo", appPackage = "com.whatsapp").first())
        assertEquals("Kollegen", store.predictNextWords("hallo", appPackage = "com.google.android.gm").first())

        store.recordChosenCorrection("proejkt", "Projekt", learningEnabled = true, incognito = false)
        assertEquals("Projekt", SuggestionEngine.autoCorrectionFor("proejkt", "de", store))

        store.recordRecentEmoji("🚀", learningEnabled = true, incognito = false)
        store.recordRecentEmoji("🔥", learningEnabled = true, incognito = false)
        store.recordTextBatch("Morgen treffen wir uns", learningEnabled = true, incognito = false, locale = "de")

        val reloaded = AdaptiveDictionaryStore(storageFile = tempFile)
        assertEquals(listOf("🔥", "🚀"), reloaded.listRecentEmojis())
        assertEquals("Projekt", reloaded.preferredCorrectionFor("proejkt"))
        assertEquals("Alter", reloaded.predictNextWords("hallo", appPackage = "com.whatsapp").first())
        assertTrue(reloaded.isKnownWord("treffen") || reloaded.allKnownVocabularyWords().any { it.equals("treffen", ignoreCase = true) })
    }

    @Test
    fun removeLearnedWordCleansAllMapsAndBlocksStockSuggestionsPersistently() {
        val tempFile = java.io.File.createTempFile("tapwing_blocked_", ".json")
        tempFile.deleteOnExit()
        val store = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)
        store.recordTypedWord("morgen", previousWord = "hallo", previousTwoWord = "ach", learningEnabled = true, incognito = false, appPackage = "com.whatsapp")
        store.recordChosenCorrection("morgn", "morgen", learningEnabled = true, incognito = false)
        store.removeLearnedWord("morgen")

        assertTrue(store.isBlockedWord("morgen"))
        assertEquals(null, store.preferredCorrectionFor("morgn"))
        assertTrue(store.predictNextWords("hallo", appPackage = "com.whatsapp").none { it.equals("morgen", ignoreCase = true) })

        val reloaded = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)
        assertTrue(reloaded.isBlockedWord("morgen"))

        val suggestions = com.tapwing.keyboard.dictionary.SuggestionEngine.suggestionsFor(
            textBeforeCursor = "morg",
            locale = "de",
            dictionaryStore = reloaded
        )
        assertTrue("Blocked stock word must not appear in suggestions: $suggestions", suggestions.none { it.text.equals("morgen", ignoreCase = true) })
    }

    @Test
    fun oneTimeOovTypoWithPreviousWordNeverPollutesPredictionsOrAutocorrect() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        // Single accidental OOV typo after a common German word
        store.recordTypedWord(
            word = "Projekttypo",
            previousWord = "mein",
            previousTwoWord = "das",
            learningEnabled = true,
            incognito = false,
            locale = "de",
            appPackage = "com.whatsapp"
        )
        assertTrue(store.predictNextWords("mein", previousTwoWord = "das", appPackage = "com.whatsapp", locale = "de").none { it == "Projekttypo" })
        assertTrue(store.rankedPrefixCandidates("Projek", previousWord = "mein", previousTwoWord = "das", appPackage = "com.whatsapp", locale = "de").none { it == "Projekttypo" })
        assertNull(SuggestionEngine.autoCorrectionFor("Projekttypu", "de", store))
    }

    @Test
    fun personalizedLearningBeforeAfterRestartAndResetDeAndEn() {
        val tempFile = java.io.File.createTempFile("tapwing_learn_ba_", ".json")
        tempFile.deleteOnExit()
        val fresh = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)

        val deBefore = SuggestionEngine.suggestionsFor("Konz", "de", includeEmoji = false, dictionaryStore = fresh)
        val enBefore = SuggestionEngine.suggestionsFor("Deploy", "en", includeEmoji = false, dictionaryStore = fresh)
        assertTrue("Untrained fresh profile must not predict Konzepterstellung: $deBefore", deBefore.none { it.text == "Konzepterstellung" })
        assertTrue("Untrained fresh profile must not predict Deploymentplan: $enBefore", enBefore.none { it.text == "Deploymentplan" })

        val controlBefore = SuggestionEngine.suggestionsFor("morg", "de", includeEmoji = false, dictionaryStore = fresh)
        repeat(3) {
            fresh.recordTypedWord("Konzepterstellung", previousWord = "unsere", learningEnabled = true, incognito = false, locale = "de")
            fresh.recordTypedWord("Deploymentplan", previousWord = "review", learningEnabled = true, incognito = false, locale = "en")
        }
        // Single mixed-case slip must NOT lock canonical mid-sentence casing
        fresh.recordTypedWord("hAllo", previousWord = "und", learningEnabled = true, incognito = false, wasSentenceStart = false, locale = "de")
        assertNull(fresh.canonicalMidSentenceCasingFor("hallo", "de"))

        val deAfter = SuggestionEngine.suggestionsFor("Konz", "de", includeEmoji = false, dictionaryStore = fresh)
        val enAfter = SuggestionEngine.suggestionsFor("Deploy", "en", includeEmoji = false, dictionaryStore = fresh)
        val controlAfter = SuggestionEngine.suggestionsFor("morg", "de", includeEmoji = false, dictionaryStore = fresh)
        assertTrue("DE learned word must appear in Top 3: $deAfter", deAfter.any { it.text == "Konzepterstellung" })
        assertTrue("EN learned word must appear in Top 3: $enAfter", enAfter.any { it.text == "Deploymentplan" })
        assertEquals(controlBefore.map { it.text }, controlAfter.map { it.text })

        // Verify persistence across restart
        val reloaded = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)
        assertTrue(SuggestionEngine.suggestionsFor("Konz", "de", includeEmoji = false, dictionaryStore = reloaded).any { it.text == "Konzepterstellung" })
        assertTrue(SuggestionEngine.suggestionsFor("Deploy", "en", includeEmoji = false, dictionaryStore = reloaded).any { it.text == "Deploymentplan" })

        // Verify learningDisabled and incognito do not pollute
        repeat(3) {
            reloaded.recordTypedWord("Geheimwortoff", previousWord = "test", learningEnabled = false, incognito = false, locale = "de")
            reloaded.recordTypedWord("Geheimwortinc", previousWord = "test", learningEnabled = true, incognito = true, locale = "de")
        }
        assertTrue(SuggestionEngine.suggestionsFor("Geheim", "de", includeEmoji = false, dictionaryStore = reloaded).none { it.text.startsWith("Geheimwort") })

        // Verify reset clears learned data completely across restart
        reloaded.clearLearnedData()
        val afterReset = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)
        assertTrue(SuggestionEngine.suggestionsFor("Konz", "de", includeEmoji = false, dictionaryStore = afterReset).none { it.text == "Konzepterstellung" })
        assertTrue(SuggestionEngine.suggestionsFor("Deploy", "en", includeEmoji = false, dictionaryStore = afterReset).none { it.text == "Deploymentplan" })
    }

    @Test
    fun rollbackAutoLearnedCorrectionDecrementsWithoutForcingRejectedTarget() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        store.recordTypedWord("Fremdziel", previousWord = "mein", previousTwoWord = "ist", learningEnabled = true, incognito = false, locale = "de", appPackage = "com.example")
        store.recordTypedWord("Fremdziel", previousWord = "mein", previousTwoWord = "ist", learningEnabled = true, incognito = false, locale = "de", appPackage = "com.example")
        assertTrue(store.isKnownWord("Fremdziel"))
        store.rollbackAutoLearnedCorrection("Fremdziel", previousWord = "mein", previousTwoWord = "ist", appPackage = "com.example")
        assertTrue(!store.isKnownWord("Fremdziel"))
        store.recordCorrectionRejected("Fremdtypp", learningEnabled = true, incognito = false, rejectedTarget = "Fremdziel")
        assertTrue(store.isKnownWord("Fremdtypp"))
        assertTrue("Rejected word must not be artificially boosted into learnedUnigrams", store.listTopLearnedWords().none { it.first.equals("Fremdtypp", ignoreCase = true) })
    }

    @Test
    fun customUppercaseUndNeverForcesMidSentenceUnd() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        store.addCustomWord("Und")
        assertNull(store.canonicalMidSentenceCasingFor("und", "de"))
        assertNull(SuggestionEngine.autoCorrectionFor("und", "de", store, atSentenceStart = false))
    }
}
