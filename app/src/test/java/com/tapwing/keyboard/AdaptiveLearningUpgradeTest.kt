// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.text.InputType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ime.FakeTextTarget
import com.tapwing.keyboard.ime.ImeUiState
import com.tapwing.keyboard.ime.ResolvedImeAction
import com.tapwing.keyboard.ime.TextInputCoordinator
import com.tapwing.keyboard.ime.TextInputHost
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdaptiveLearningUpgradeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class LearningTestHost(
        private val store: AdaptiveDictionaryStore,
        override var currentPrefs: TapwingPrefs = TapwingPrefs(
            autoCorrect = false,
            activeLocale = "de",
            enabledLocales = listOf("de", "en"),
            learningEnabled = true,
            incognitoMode = false
        ),
        override var editorSnapshot: EditorSessionSnapshot = EditorSessionSnapshot(
            generation = 1L,
            packageName = "com.example.chat",
            inputType = InputType.TYPE_CLASS_TEXT,
            privateEditor = false,
            languageToolsAllowed = true,
            interactiveTypingAllowed = true
        ),
        var voiceWords: Set<String> = emptySet()
    ) : TextInputHost {
        override val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        override val resolvedImeAction: ResolvedImeAction = ResolvedImeAction(
            label = editorSnapshot.imeActionLabel,
            insertNewlineDirectly = true
        )
        override var uiState: ImeUiState = ImeUiState()
        override fun updateUiState(transform: (ImeUiState) -> ImeUiState) {
            uiState = transform(uiState)
        }
        override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore = store
        override fun offlinePack(locale: String): LoadedDictionaryPack? = null
        override fun statsStoreOrNull(): TypingStatsStore? = null
        override fun latestClipboardText(): String = ""
        override fun lastVoiceInsertedWords(): Set<String> = voiceWords
        override fun isUserUnlocked(): Boolean = true
        override fun onClearVoiceError() {}
        override fun onDismissRegularPasteChip() {}
        override fun onToggleLocale() {}
        override fun onResetWritingRequest() {}
        override fun defaultUndoLabel(): String = "Undo"
        override fun ocrUndoLabel(): String = "Undo OCR"
        fun close() = scope.cancel()
    }

    @Test
    fun sentenceStartWordsAndPerAppSentenceStartsPersistAcrossReload() {
        val file = tempFolder.newFile("dict_starts.json")
        val store = AdaptiveDictionaryStore(file)

        repeat(3) {
            store.recordTypedWord(
                word = "Servus",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                wasSentenceStart = true,
                locale = "de-DE",
                appPackage = "com.whatsapp"
            )
            store.recordTypedWord(
                word = "Guten",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                wasSentenceStart = true,
                locale = "de-DE",
                appPackage = "com.mail"
            )
        }
        store.flush()

        val reloaded = AdaptiveDictionaryStore(file)
        val whatsappStarts = reloaded.predictSentenceStartWords(
            limit = 4,
            appPackage = "com.whatsapp",
            locale = "de"
        )
        val mailStarts = reloaded.predictSentenceStartWords(
            limit = 4,
            appPackage = "com.mail",
            locale = "de"
        )
        assertTrue(
            "Expected Servus first in WhatsApp, got $whatsappStarts",
            whatsappStarts.firstOrNull().equals("Servus", ignoreCase = true)
        )
        assertTrue(
            "Expected Guten first in Mail, got $mailStarts",
            mailStarts.firstOrNull().equals("Guten", ignoreCase = true)
        )
    }

    @Test
    fun bilingualWordLanguageAffinitySeparatesGermanAndEnglishPredictions() {
        val file = tempFolder.newFile("dict_bilingual.json")
        val store = AdaptiveDictionaryStore(file)

        repeat(4) {
            store.recordTypedWord(
                word = "Projektplan",
                previousWord = "unser",
                learningEnabled = true,
                incognito = false,
                locale = "de-DE"
            )
            store.recordTypedWord(
                word = "Projectplan",
                previousWord = "our",
                learningEnabled = true,
                incognito = false,
                locale = "en-US"
            )
        }
        store.flush()

        val reloaded = AdaptiveDictionaryStore(file)
        assertEquals("de", reloaded.dominantLanguageFor("Projektplan"))
        assertEquals("en", reloaded.dominantLanguageFor("Projectplan"))

        val dePrefix = reloaded.rankedPrefixCandidates("pro", limit = 4, locale = "de")
        val enPrefix = reloaded.rankedPrefixCandidates("pro", limit = 4, locale = "en")
        assertEquals("Projektplan", dePrefix.firstOrNull())
        assertEquals("Projectplan", enPrefix.firstOrNull())
    }

    @Test
    fun confidenceWeightedCorrectionVotesAndPairRejectionWorkAndPersist() {
        val file = tempFolder.newFile("dict_votes.json")
        val store = AdaptiveDictionaryStore(file)

        // 1-tap immediate learning
        store.recordChosenCorrection("teh", "the", learningEnabled = true, incognito = false)
        assertEquals("the", store.preferredCorrectionFor("teh"))

        // Majority wins when user repeatedly prefers another target
        store.recordChosenCorrection("teh", "tee", learningEnabled = true, incognito = false)
        store.recordChosenCorrection("teh", "tee", learningEnabled = true, incognito = false)
        assertEquals("tee", store.preferredCorrectionFor("teh"))

        // Rejecting a specific correction pair blocks that exact correction without polluting customWords
        store.addCustomWord("Tapwing")
        store.recordCorrectionRejected(
            originalWord = "tapwingg",
            learningEnabled = true,
            incognito = false,
            rejectedTarget = "Tapwing"
        )
        assertTrue("tapwingg" in store.listRejectedCorrections())
        assertFalse(store.listCustomWords().any { it.first.equals("tapwingg", ignoreCase = true) })
        assertNull(store.bestFuzzyCustomMatch("tapwingg", "de"))

        store.flush()
        val reloaded = AdaptiveDictionaryStore(file)
        assertEquals("tee", reloaded.preferredCorrectionFor("teh"))
        assertTrue("tapwingg" in reloaded.listRejectedCorrections())
        assertNull(reloaded.bestFuzzyCustomMatch("tapwingg", "de"))

        reloaded.unrejectCorrection("tapwingg")
        assertFalse("tapwingg" in reloaded.listRejectedCorrections())
    }

    @Test
    fun mixedCaseBrandWordsPromoteAfterOneMidSentenceObservation() {
        val file = tempFolder.newFile("dict_brand.json")
        val store = AdaptiveDictionaryStore(file)

        store.recordTypedWord(
            word = "iPhone",
            previousWord = "mein",
            learningEnabled = true,
            incognito = false,
            wasSentenceStart = false,
            locale = "de"
        )
        store.recordTypedWord(
            word = "GitHub",
            previousWord = "auf",
            learningEnabled = true,
            incognito = false,
            wasSentenceStart = false,
            locale = "de"
        )

        assertEquals("iPhone", store.canonicalMidSentenceCasingFor("iphone", "de"))
        assertEquals("GitHub", store.canonicalMidSentenceCasingFor("github", "de"))
    }

    @Test
    fun voiceCorrectionsCanBeListedAndRemovedAndCountedInStats() {
        val file = tempFolder.newFile("dict_voice.json")
        val store = AdaptiveDictionaryStore(file)

        store.recordVoiceCorrection("Mandel", "Manuel", learningEnabled = true, incognito = false)
        store.recordVoiceCorrection("Tapwig", "Tapwing", learningEnabled = true, incognito = false)

        assertEquals(2, store.stats().voiceCorrectionCount)
        val listed = store.listVoiceCorrections()
        assertTrue(listed.any { it.first == "mandel" && it.second == "Manuel" })
        assertTrue(listed.any { it.first == "tapwig" && it.second == "Tapwing" })

        store.removeVoiceCorrection("Mandel")
        assertEquals(1, store.stats().voiceCorrectionCount)
        assertNull(store.preferredVoiceCorrectionFor("Mandel"))
        assertEquals("Tapwing", store.preferredVoiceCorrectionFor("Tapwig"))
    }

    @Test
    fun suggestionEngineAutoCorrectsSentenceStartPersonalWordAndProtectsGermanIm() {
        val file = tempFolder.newFile("dict_engine.json")
        val store = AdaptiveDictionaryStore(file)
        repeat(3) {
            store.recordTypedWord(
                word = "Blasaditsch",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                wasSentenceStart = true,
                locale = "de"
            )
        }

        // Autocorrect personal word even at sentence start
        val sentenceStartFix = SuggestionEngine.autoCorrectionFor(
            word = "Blasaditch",
            locale = "de",
            dictionaryStore = store,
            atSentenceStart = true,
            secondaryLocales = listOf("en")
        )
        assertEquals("Blasaditsch", sentenceStartFix)

        // English contractions work in English context
        val dontFix = SuggestionEngine.autoCorrectionFor(
            word = "dont",
            locale = "en",
            dictionaryStore = store,
            secondaryLocales = listOf("de"),
            previousWord = "please"
        )
        assertEquals("don't", dontFix)

        val enImFix = SuggestionEngine.autoCorrectionFor(
            word = "im",
            locale = "en",
            dictionaryStore = store,
            secondaryLocales = listOf("de"),
            previousWord = "because"
        )
        assertEquals("I'm", enImFix)

        // German "im" must NEVER be corrupted to "I'm"
        val deImFix = SuggestionEngine.autoCorrectionFor(
            word = "im",
            locale = "de",
            dictionaryStore = store,
            secondaryLocales = listOf("en"),
            previousWord = "bin"
        )
        assertNull("German 'im' must never autocorrect to I'm", deImFix)
    }

    @Test
    fun textInputCoordinatorLearnsManualBackspaceRetypeAndVoiceCorrectionsWithPrivacyGuards() {
        val file = tempFolder.newFile("dict_coord.json")
        val store = AdaptiveDictionaryStore(file)
        val host = LearningTestHost(store = store)
        val coord = TextInputCoordinator()
        val target = FakeTextTarget("Hallo Tapwig")

        try {
            // Delete "Tapwig" via selection backspace and retype "Tapwing "
            target.setSelection(6, 12)
            coord.handleBackspaceKey(host, target)
            assertEquals("Hallo ", target.text)

            for (ch in "Tapwing") {
                val s = ch.toString()
                coord.handleKeyPress(host, target, KeySpec(label = s, output = s), s)
            }
            coord.handleKeyPress(host, target, KeySpec(label = " ", output = " ", type = KeyActionType.SPACE), " ")
            assertEquals("Tapwing", store.preferredCorrectionFor("tapwig"))

            // Now simulate correcting a voice-inserted word "Mandel" -> "Manuel"
            host.voiceWords = setOf("mandel")
            val voiceTarget = FakeTextTarget("Hallo Mandel")
            voiceTarget.setSelection(6, 12)
            coord.handleBackspaceKey(host, voiceTarget)
            for (ch in "Manuel") {
                val s = ch.toString()
                coord.handleKeyPress(host, voiceTarget, KeySpec(label = s, output = s), s)
            }
            coord.handleKeyPress(host, voiceTarget, KeySpec(label = " ", output = " ", type = KeyActionType.SPACE), " ")
            assertEquals("Manuel", store.preferredVoiceCorrectionFor("Mandel"))

            // Privacy guard: incognito mode must NEVER learn replacements
            host.currentPrefs = host.currentPrefs.copy(incognitoMode = true)
            host.voiceWords = setOf("geheimx")
            val incogTarget = FakeTextTarget("Test Geheimx")
            incogTarget.setSelection(5, 12)
            coord.handleBackspaceKey(host, incogTarget)
            for (ch in "Geheimy") {
                val s = ch.toString()
                coord.handleKeyPress(host, incogTarget, KeySpec(label = s, output = s), s)
            }
            coord.handleKeyPress(host, incogTarget, KeySpec(label = " ", output = " ", type = KeyActionType.SPACE), " ")
            assertNull(store.preferredCorrectionFor("geheimx"))
            assertNull(store.preferredVoiceCorrectionFor("Geheimx"))
        } finally {
            host.close()
        }
    }
}
