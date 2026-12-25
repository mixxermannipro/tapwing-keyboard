// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.text.InputType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ime.FakeTextTarget
import com.tapwing.keyboard.ime.ImeUiState
import com.tapwing.keyboard.ime.ResolvedImeAction
import com.tapwing.keyboard.ime.TextInputCoordinator
import com.tapwing.keyboard.ime.TextInputHost
import com.tapwing.keyboard.ime.VoiceCommitDiffEvent
import com.tapwing.keyboard.ime.VoiceCommitDiffReason
import com.tapwing.keyboard.ime.VoiceCoordinatorCore
import com.tapwing.keyboard.stt.AutoDiffLearner
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.undo.UndoReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutoDiffBlockLearningTest {

    private class FakeHost(
        override var currentPrefs: TapwingPrefs = TapwingPrefs(
            autoCorrect = false,
            autoCapitalize = false,
            doubleSpacePeriod = false,
            activeLocale = "de",
            learningEnabled = true,
            incognitoMode = false
        ),
        override var editorSnapshot: EditorSessionSnapshot = EditorSessionSnapshot(
            generation = 1L,
            packageName = "com.example.notes",
            inputType = InputType.TYPE_CLASS_TEXT,
            privateEditor = false,
            languageToolsAllowed = true,
            interactiveTypingAllowed = true
        ),
        private val store: AdaptiveDictionaryStore? = null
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
        override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore? = store
        override fun offlinePack(locale: String): LoadedDictionaryPack? = null
        override fun statsStoreOrNull(): TypingStatsStore? = null
        override fun latestClipboardText(): String = ""
        override fun lastVoiceInsertedWords(): Set<String> = emptySet()
        override fun isUserUnlocked(): Boolean = false
        override fun onClearVoiceError() {}
        override fun onDismissRegularPasteChip() {}
        override fun onToggleLocale() {}
        override fun onResetWritingRequest() {}
        override fun defaultUndoLabel(): String = "Undo"
        fun close() = scope.cancel()
    }

    @Test
    fun learnsSingleWordNameFixInEditedBlockTail() {
        val corrections = AutoDiffLearner.correctionsFromEditedBlock(
            committedBlock = "Rufen Sie bitte Frau Maier an.",
            currentBeforeCursor = "Hallo, rufen Sie bitte Frau Meyer an. "
        )
        assertEquals(1, corrections.size)
        assertEquals("Maier", corrections.single().heardWord)
        assertEquals("Meyer", corrections.single().correctedWord)
    }

    @Test
    fun unchangedBlockLearnsNothing() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock(
                "Wir treffen uns morgen um 14 Uhr.",
                "Wir treffen uns morgen um 14 Uhr. "
            ).isEmpty()
        )
    }

    @Test
    fun multiWordRewriteDoesNotFalseLearn() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock(
                "Ich gehe morgen zum Arzt.",
                "Ich gehe am Donnerstag zum Arzt. "
            ).isEmpty()
        )
    }

    @Test
    fun singleWordBlockIsNotLearned() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock("Maier", "Meyer ").isEmpty()
        )
    }

    @Test
    fun shortEditedTailIsIgnored() {
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock(
                "Rufen Sie bitte Frau Maier an.",
                "Meyer "
            ).isEmpty()
        )
    }

    @Test
    fun noiseWhitespacePunctuationAdjacentAndNumericDiffsAreIgnored() {
        // Whitespace & punctuation only
        assertTrue(
            AutoDiffLearner.detectCorrections("Hallo   Frau Maier.", "Hallo Frau Maier!").isEmpty()
        )
        // Adjacent 2-word rewrite (even though each word has edit distance <= 2)
        assertTrue(
            AutoDiffLearner.detectCorrections("Ich mag den Hund", "Ich sah der Hund").isEmpty()
        )
        assertTrue(
            AutoDiffLearner.correctionsFromEditedBlock("Ich mag den Hund", "Ich sah der Hund").isEmpty()
        )
        // Huge unrelated same-length rewrite
        assertTrue(
            AutoDiffLearner.detectCorrections(
                "Wir gehen heute nach Hause",
                "Wir sehen leider noch Pause"
            ).isEmpty()
        )
        // Pure-number edit (dates/times/amounts must never become STT hotwords)
        assertTrue(
            AutoDiffLearner.detectCorrections(
                "Wir treffen uns um 2024 Uhr",
                "Wir treffen uns um 2025 Uhr"
            ).isEmpty()
        )
        // Direct store guard rejects multi-word and digit-only corrections
        val store = AdaptiveDictionaryStore(storageFile = null)
        store.recordVoiceCorrection("Frau Maier", "Frau Meyer", learningEnabled = true, incognito = false)
        store.recordVoiceCorrection("2024", "2025", learningEnabled = true, incognito = false)
        assertTrue(store.listVoiceCorrections().isEmpty())
        assertTrue(store.topCustomHotwordsForVoice().isEmpty())
    }

    @Test
    fun learnsHotwordUnigramBigramAndPersistsAcrossReload() {
        val tempFile = File.createTempFile("tapwing_autodiff_persist_", ".json")
        tempFile.deleteOnExit()
        try {
            val store = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)
            // Seed a different casing first to verify deduplication in learnedUnigrams.
            store.recordTypedWord(
                word = "meyer",
                previousWord = null,
                learningEnabled = true,
                incognito = false,
                locale = "de"
            )
            val event = VoiceCommitDiffEvent(
                committedText = "Rufen Sie bitte Frau Maier an.",
                editedText = "Hallo, rufen Sie bitte Frau Meyer an.",
                reason = VoiceCommitDiffReason.EDIT_BOUNDARY,
                editorGeneration = 3L
            )
            val learnedCount = VoiceCoordinatorCore.learnFromVoiceCommitDiff(
                event = event,
                dictionaryStore = store,
                learningEnabled = true,
                incognitoMode = false,
                privateEditor = false,
                languageToolsAllowed = true,
                currentEditorGeneration = 3L
            )
            assertEquals(1, learnedCount)
            assertEquals("Meyer", store.preferredVoiceCorrectionFor("Maier"))
            assertTrue("Meyer" in store.topCustomHotwordsForVoice())
            assertTrue("Meyer" in store.topVocabularyForVoice())
            assertTrue(store.isKnownWord("Meyer"))
            assertEquals(listOf("Meyer"), store.predictNextWords("Frau"))
            assertEquals(
                1,
                store.listTopLearnedWords().count { it.first.equals("meyer", ignoreCase = true) }
            )
            assertEquals(
                3,
                store.listTopLearnedWords().first { it.first == "Meyer" }.second
            )
            store.flush()

            val reloaded = AdaptiveDictionaryStore(storageFile = tempFile, synchronousPersistence = true)
            assertEquals("Meyer", reloaded.preferredVoiceCorrectionFor("Maier"))
            assertTrue("Meyer" in reloaded.topCustomHotwordsForVoice())
            assertTrue("Meyer" in reloaded.topVocabularyForVoice())
            assertTrue(reloaded.isKnownWord("Meyer"))
            assertEquals(listOf("Meyer"), reloaded.predictNextWords("Frau"))
            assertEquals(1, reloaded.stats().voiceCorrectionCount)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun learnsTwoIsolatedNonAdjacentFixesWithExactBigramContext() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        val event = VoiceCommitDiffEvent(
            committedText = "Frau Maier und Herr Schmid kommen",
            editedText = "Frau Meyer und Herr Schmidt kommen",
            reason = VoiceCommitDiffReason.EDIT_BOUNDARY,
            editorGeneration = 1L
        )
        val count = VoiceCoordinatorCore.learnFromVoiceCommitDiff(
            event = event,
            dictionaryStore = store,
            learningEnabled = true,
            incognitoMode = false,
            privateEditor = false,
            languageToolsAllowed = true,
            currentEditorGeneration = 1L
        )
        assertEquals(2, count)
        assertEquals("Meyer", store.preferredVoiceCorrectionFor("Maier"))
        assertEquals("Schmidt", store.preferredVoiceCorrectionFor("Schmid"))
        assertEquals(listOf("Meyer"), store.predictNextWords("Frau"))
        assertEquals(listOf("Schmidt"), store.predictNextWords("Herr"))
    }

    @Test
    fun privacyGatesAndStaleGenerationBlockAllLearning() {
        data class BlockedCase(
            val name: String,
            val learningEnabled: Boolean = true,
            val incognitoMode: Boolean = false,
            val privateEditor: Boolean = false,
            val languageToolsAllowed: Boolean = true,
            val reason: VoiceCommitDiffReason = VoiceCommitDiffReason.EDIT_BOUNDARY,
            val eventGeneration: Long = 1L,
            val currentGeneration: Long = 1L
        )

        val cases = listOf(
            BlockedCase("privateEditor", privateEditor = true),
            BlockedCase("incognitoMode", incognitoMode = true),
            BlockedCase("NO_PERSONALIZED_LEARNING", languageToolsAllowed = false),
            BlockedCase("learningDisabled", learningEnabled = false),
            BlockedCase("staleGeneration", eventGeneration = 1L, currentGeneration = 2L),
            BlockedCase(
                "editorChangeIntoPrivateEditor",
                privateEditor = true,
                reason = VoiceCommitDiffReason.EDITOR_CHANGE,
                eventGeneration = 1L,
                currentGeneration = 2L
            )
        )

        for (case in cases) {
            val store = AdaptiveDictionaryStore(storageFile = null)
            val event = VoiceCommitDiffEvent(
                committedText = "Rufen Sie bitte Frau Maier an.",
                editedText = "Rufen Sie bitte Frau Meyer an.",
                reason = case.reason,
                editorGeneration = case.eventGeneration
            )
            val count = VoiceCoordinatorCore.learnFromVoiceCommitDiff(
                event = event,
                dictionaryStore = store,
                learningEnabled = case.learningEnabled,
                incognitoMode = case.incognitoMode,
                privateEditor = case.privateEditor,
                languageToolsAllowed = case.languageToolsAllowed,
                currentEditorGeneration = case.currentGeneration
            )
            assertEquals("Expected zero learned corrections for ${case.name}", 0, count)
            assertNull("Expected no voice correction for ${case.name}", store.preferredVoiceCorrectionFor("Maier"))
            assertTrue("Expected empty hotwords for ${case.name}", store.topCustomHotwordsForVoice().isEmpty())
            assertTrue("Expected empty learned words for ${case.name}", store.listTopLearnedWords().isEmpty())
            assertFalse("Expected unknown word for ${case.name}", store.isKnownWord("Meyer"))
            assertTrue("Expected empty bigram predictions for ${case.name}", store.predictNextWords("Frau").isEmpty())
        }
    }

    @Test
    fun editorChangeBetweenAllowedEditorsStillLearns() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        val event = VoiceCommitDiffEvent(
            committedText = "Hallo Frau Maier",
            editedText = "Hallo Frau Meyer",
            reason = VoiceCommitDiffReason.EDITOR_CHANGE,
            editorGeneration = 1L
        )
        val count = VoiceCoordinatorCore.learnFromVoiceCommitDiff(
            event = event,
            dictionaryStore = store,
            learningEnabled = true,
            incognitoMode = false,
            privateEditor = false,
            languageToolsAllowed = true,
            currentEditorGeneration = 2L
        )
        assertEquals(1, count)
        assertEquals("Meyer", store.preferredVoiceCorrectionFor("Maier"))
    }

    @Test
    fun endToEndTextInputCoordinatorDiffFeedsAdaptiveDictionaryStore() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        val host = FakeHost(store = store)
        try {
            val coord = TextInputCoordinator(
                onVoiceCommitDiff = { event ->
                    VoiceCoordinatorCore.learnFromVoiceCommitDiff(
                        event = event,
                        dictionaryStore = store,
                        learningEnabled = host.currentPrefs.learningEnabled,
                        incognitoMode = host.currentPrefs.incognitoMode,
                        privateEditor = host.editorSnapshot.privateEditor,
                        languageToolsAllowed = host.editorSnapshot.languageToolsAllowed,
                        currentEditorGeneration = host.editorSnapshot.generation
                    )
                }
            )
            val target = FakeTextTarget("")
            coord.commitTextWithUndo(
                host = host,
                target = target,
                text = "Hallo Frau Maier",
                reason = UndoReason.VOICE_INSERT,
                label = "Undo"
            )
            repeat(5) {
                coord.handleKeyPress(host, target, KeySpec(label = "⌫", type = KeyActionType.BACKSPACE), "")
            }
            "Meyer".forEach { ch ->
                coord.handleKeyPress(host, target, KeySpec(label = ch.toString(), type = KeyActionType.CHAR), ch.toString())
            }
            // Mid-word: not learned yet
            assertNull(store.preferredVoiceCorrectionFor("Maier"))

            // Word boundary triggers diff -> AutoDiffLearner -> AdaptiveDictionaryStore
            coord.handleKeyPress(host, target, KeySpec(label = " ", type = KeyActionType.SPACE), " ")
            assertEquals("Meyer", store.preferredVoiceCorrectionFor("Maier"))
            assertTrue("Meyer" in store.topCustomHotwordsForVoice())
            assertEquals(listOf("Meyer"), store.predictNextWords("Frau"))
        } finally {
            host.close()
        }
    }

    @Test
    fun endToEndPrivacySuppressionAcrossCoordinatorAndStore() {
        val blockedHosts = listOf(
            "privateEditor" to FakeHost(
                editorSnapshot = EditorSessionSnapshot(
                    generation = 1L,
                    privateEditor = true,
                    languageToolsAllowed = true,
                    interactiveTypingAllowed = true
                )
            ),
            "incognitoMode" to FakeHost(
                currentPrefs = TapwingPrefs(learningEnabled = true, incognitoMode = true)
            ),
            "NO_PERSONALIZED_LEARNING" to FakeHost(
                editorSnapshot = EditorSessionSnapshot(
                    generation = 1L,
                    privateEditor = false,
                    languageToolsAllowed = false,
                    interactiveTypingAllowed = true
                )
            ),
            "learningDisabled" to FakeHost(
                currentPrefs = TapwingPrefs(learningEnabled = false, incognitoMode = false)
            )
        )
        for ((name, host) in blockedHosts) {
            try {
                val store = AdaptiveDictionaryStore(storageFile = null)
                val coord = TextInputCoordinator(
                    onVoiceCommitDiff = { event ->
                        VoiceCoordinatorCore.learnFromVoiceCommitDiff(
                            event = event,
                            dictionaryStore = store,
                            learningEnabled = host.currentPrefs.learningEnabled,
                            incognitoMode = host.currentPrefs.incognitoMode,
                            privateEditor = host.editorSnapshot.privateEditor,
                            languageToolsAllowed = host.editorSnapshot.languageToolsAllowed,
                            currentEditorGeneration = host.editorSnapshot.generation
                        )
                    }
                )
                val target = FakeTextTarget("")
                coord.commitTextWithUndo(host, target, "Hallo Frau Maier", UndoReason.VOICE_INSERT, "Undo")
                repeat(5) {
                    coord.handleKeyPress(host, target, KeySpec(label = "⌫", type = KeyActionType.BACKSPACE), "")
                }
                "Meyer".forEach { ch ->
                    coord.handleKeyPress(host, target, KeySpec(label = ch.toString(), type = KeyActionType.CHAR), ch.toString())
                }
                coord.handleKeyPress(host, target, KeySpec(label = " ", type = KeyActionType.SPACE), " ")
                assertTrue("Expected zero voice corrections in $name", store.listVoiceCorrections().isEmpty())
                assertTrue("Expected zero hotwords in $name", store.topCustomHotwordsForVoice().isEmpty())
            } finally {
                host.close()
            }
        }
    }
}
