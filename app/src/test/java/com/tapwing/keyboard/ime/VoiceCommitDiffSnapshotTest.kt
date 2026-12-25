// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.SuggestionChip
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommitDiffSnapshotTest {

    private class FakeTextInputHost(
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
        )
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
        override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore? = null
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

    private fun charKey(label: String): KeySpec = KeySpec(label = label, type = KeyActionType.CHAR)
    private fun spaceKey(): KeySpec = KeySpec(label = " ", type = KeyActionType.SPACE)
    private fun backspaceKey(): KeySpec = KeySpec(label = "⌫", type = KeyActionType.BACKSPACE)
    private fun enterKey(): KeySpec = KeySpec(label = "↵", type = KeyActionType.ENTER)
    private fun periodKey(): KeySpec = KeySpec(label = ".", type = KeyActionType.PERIOD)

    private fun typeText(
        coord: TextInputCoordinator,
        host: TextInputHost,
        target: TextTarget,
        text: String
    ) {
        text.forEach { ch ->
            coord.handleKeyPress(host, target, charKey(ch.toString()), ch.toString())
        }
    }

    @Test
    fun capturesSnapshotOnVoiceCommitWhenPrivacyAllows() {
        val host = FakeTextInputHost()
        try {
            val coord = TextInputCoordinator()
            val target = FakeTextTarget("")
            assertTrue(
                coord.commitTextWithUndo(
                    host = host,
                    target = target,
                    text = "Rufen Sie bitte Frau Maier an.",
                    reason = UndoReason.VOICE_INSERT,
                    label = "Diktat rückgängig"
                )
            )
            val snap = coord.currentVoiceCommitSnapshot()
            assertNotNull(snap)
            assertEquals("Rufen Sie bitte Frau Maier an.", snap?.committedText)
            assertEquals(1L, snap?.editorGeneration)
            assertEquals(0, snap?.anchorStartOffset)
            assertEquals(30, snap?.anchorEndOffset)
        } finally {
            host.close()
        }
    }

    @Test
    fun neverCapturesSnapshotInPrivateIncognitoNoPersonalizedLearningOrLearningDisabled() {
        val cases = listOf(
            "privateEditor" to FakeTextInputHost(
                editorSnapshot = EditorSessionSnapshot(
                    generation = 1L,
                    privateEditor = true,
                    languageToolsAllowed = true,
                    interactiveTypingAllowed = true
                )
            ),
            "incognitoMode" to FakeTextInputHost(
                currentPrefs = TapwingPrefs(learningEnabled = true, incognitoMode = true)
            ),
            "NO_PERSONALIZED_LEARNING" to FakeTextInputHost(
                editorSnapshot = EditorSessionSnapshot(
                    generation = 1L,
                    privateEditor = false,
                    languageToolsAllowed = false,
                    interactiveTypingAllowed = true
                )
            ),
            "learningDisabled" to FakeTextInputHost(
                currentPrefs = TapwingPrefs(learningEnabled = false, incognitoMode = false)
            )
        )
        for ((name, host) in cases) {
            try {
                val events = mutableListOf<VoiceCommitDiffEvent>()
                val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
                val target = FakeTextTarget("")
                coord.commitTextWithUndo(
                    host = host,
                    target = target,
                    text = "Vertraulicher Text Maier",
                    reason = UndoReason.VOICE_INSERT,
                    label = "Undo"
                )
                assertNull("Expected no snapshot for $name", coord.currentVoiceCommitSnapshot())
                assertTrue("Expected no diff events for $name", events.isEmpty())
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun switchingIntoPrivacyModeClearsExistingSnapshotWithoutEmittingEvent() {
        val transitions = listOf<(FakeTextInputHost) -> Unit>(
            { it.editorSnapshot = it.editorSnapshot.copy(privateEditor = true) },
            { it.currentPrefs = it.currentPrefs.copy(incognitoMode = true) },
            { it.editorSnapshot = it.editorSnapshot.copy(languageToolsAllowed = false) },
            { it.currentPrefs = it.currentPrefs.copy(learningEnabled = false) }
        )
        for (flip in transitions) {
            val host = FakeTextInputHost()
            try {
                val events = mutableListOf<VoiceCommitDiffEvent>()
                val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
                val target = FakeTextTarget("")
                coord.commitTextWithUndo(
                    host = host,
                    target = target,
                    text = "Frau Maier",
                    reason = UndoReason.VOICE_INSERT,
                    label = "Undo"
                )
                assertNotNull(coord.currentVoiceCommitSnapshot())
                // Edit before privacy flips
                repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
                typeText(coord, host, target, "Meyer")

                flip(host)
                // Any subsequent interaction or space must clear immediately with zero events
                coord.handleKeyPress(host, target, spaceKey(), " ")
                coord.resetForNewEditor()
                assertNull(coord.currentVoiceCommitSnapshot())
                assertTrue(events.isEmpty())
            } finally {
                host.close()
            }
        }
    }

    @Test
    fun backspaceRetypeAndSpaceTriggersEditBoundaryDiffAndClearsSnapshot() {
        val host = FakeTextInputHost()
        try {
            val events = mutableListOf<VoiceCommitDiffEvent>()
            val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
            val target = FakeTextTarget("")
            coord.commitTextWithUndo(
                host = host,
                target = target,
                text = "Hallo Frau Maier",
                reason = UndoReason.VOICE_INSERT,
                label = "Undo"
            )
            repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
            typeText(coord, host, target, "Meyer")
            // Mid-word: no diff emitted yet
            assertTrue(events.isEmpty())
            assertNotNull(coord.currentVoiceCommitSnapshot())

            // Boundary key (space) triggers diff and clears snapshot
            coord.handleKeyPress(host, target, spaceKey(), " ")
            assertEquals(1, events.size)
            val event = events.single()
            assertEquals(VoiceCommitDiffReason.EDIT_BOUNDARY, event.reason)
            assertEquals("Hallo Frau Maier", event.committedText)
            assertEquals("Hallo Frau Meyer", event.editedText)
            assertNull(coord.currentVoiceCommitSnapshot())

            val corrections = AutoDiffLearner.correctionsFromEditedBlock(event.committedText, event.editedText)
            assertEquals(1, corrections.size)
            assertEquals("Maier", corrections.single().heardWord)
            assertEquals("Meyer", corrections.single().correctedWord)
        } finally {
            host.close()
        }
    }

    @Test
    fun midSentenceEditPreservesTrailingBlockTextOnPunctuationBoundary() {
        val host = FakeTextInputHost()
        try {
            val events = mutableListOf<VoiceCommitDiffEvent>()
            val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
            val target = FakeTextTarget("Hallo, ")
            coord.commitTextWithUndo(
                host = host,
                target = target,
                text = "rufen Sie Frau Maier an",
                reason = UndoReason.VOICE_INSERT,
                label = "Undo"
            )
            // Move cursor right after "Maier" inside the committed block
            val maierEnd = target.text.indexOf("Maier") + "Maier".length
            target.setSelection(maierEnd, maierEnd)
            coord.onSelectionChanged(host, target, target.text.length, target.text.length, maierEnd, maierEnd)
            assertNotNull(coord.currentVoiceCommitSnapshot())

            repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
            typeText(coord, host, target, "Meyer")
            coord.handleKeyPress(host, target, periodKey(), ".")

            assertEquals(1, events.size)
            val event = events.single()
            assertEquals(VoiceCommitDiffReason.EDIT_BOUNDARY, event.reason)
            val corrections = AutoDiffLearner.correctionsFromEditedBlock(event.committedText, event.editedText)
            assertEquals(1, corrections.size)
            assertEquals("Maier", corrections.single().heardWord)
            assertEquals("Meyer", corrections.single().correctedWord)
            assertNull(coord.currentVoiceCommitSnapshot())
        } finally {
            host.close()
        }
    }

    @Test
    fun enterAndSuggestionReplacementEmitDiffWhileNextWordChipDoesNot() {
        val host = FakeTextInputHost()
        try {
            val events = mutableListOf<VoiceCommitDiffEvent>()
            val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
            val target = FakeTextTarget("")

            // Case 1: Enter boundary after edit
            coord.commitTextWithUndo(host, target, "Hallo Frau Maier", UndoReason.VOICE_INSERT, "Undo")
            repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
            typeText(coord, host, target, "Meyer")
            coord.handleKeyPress(host, target, enterKey(), "\n")
            assertEquals(1, events.size)
            assertEquals(VoiceCommitDiffReason.EDIT_BOUNDARY, events.last().reason)
            assertNull(coord.currentVoiceCommitSnapshot())

            // Case 2: Replacement suggestion chip emits MANUAL_EDIT
            coord.commitTextWithUndo(host, target, "Hallo Frau Maier", UndoReason.VOICE_INSERT, "Undo")
            val fixChip = SuggestionChip(text = "Meyer", isCorrection = true, replaceCharCount = 5, appendSpace = false)
            host.uiState = host.uiState.copy(suggestions = listOf(fixChip))
            coord.applySuggestionChip(host, target, fixChip)
            assertEquals(2, events.size)
            assertEquals(VoiceCommitDiffReason.MANUAL_EDIT, events.last().reason)
            assertEquals("Hallo Frau Maier", events.last().committedText)
            assertTrue(events.last().editedText.endsWith("Meyer"))
            assertNull(coord.currentVoiceCommitSnapshot())

            // Case 3: Next-word prediction chip (replaceCharCount == 0) does NOT emit diff
            coord.commitTextWithUndo(host, target, "Hallo Welt", UndoReason.VOICE_INSERT, "Undo")
            val nextChip = SuggestionChip(text = "heute", isCorrection = false, isNextWord = true, replaceCharCount = 0)
            host.uiState = host.uiState.copy(suggestions = listOf(nextChip))
            coord.applySuggestionChip(host, target, nextChip)
            assertEquals(2, events.size)
            assertNotNull(coord.currentVoiceCommitSnapshot())
        } finally {
            host.close()
        }
    }

    @Test
    fun cursorJumpAwayClearsCleanSnapshotSilentlyAndFlushesDirtySnapshot() {
        val host = FakeTextInputHost()
        try {
            val events = mutableListOf<VoiceCommitDiffEvent>()
            val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
            val prefix = "x".repeat(100)
            val target = FakeTextTarget(prefix)

            // Clean cursor jump -> clears silently, zero events
            coord.commitTextWithUndo(host, target, "Hallo Frau Maier", UndoReason.VOICE_INSERT, "Undo")
            assertNotNull(coord.currentVoiceCommitSnapshot())
            coord.onSelectionChanged(host, target, 117, 117, 5, 5)
            assertNull(coord.currentVoiceCommitSnapshot())
            assertTrue(events.isEmpty())

            // Dirty cursor jump -> emits CURSOR_JUMP from observed text and clears snapshot
            target.setSelection(target.text.length, target.text.length)
            coord.commitTextWithUndo(host, target, "Hallo Frau Maier", UndoReason.VOICE_INSERT, "Undo")
            repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
            typeText(coord, host, target, "Meyer")
            coord.onSelectionChanged(host, target, 117, 117, 5, 5)
            assertNull(coord.currentVoiceCommitSnapshot())
            assertEquals(1, events.size)
            assertEquals(VoiceCommitDiffReason.CURSOR_JUMP, events.single().reason)
            assertTrue(events.single().editedText.endsWith("Meyer"))
        } finally {
            host.close()
        }
    }

    @Test
    fun editorChangeAndUndoClearSnapshotProperly() {
        val host = FakeTextInputHost()
        try {
            val events = mutableListOf<VoiceCommitDiffEvent>()
            val coord = TextInputCoordinator(onVoiceCommitDiff = { events += it })
            val target = FakeTextTarget("")

            // Clean resetForNewEditor -> clears silently
            coord.commitTextWithUndo(host, target, "Hallo Welt", UndoReason.VOICE_INSERT, "Undo")
            coord.resetForNewEditor()
            assertNull(coord.currentVoiceCommitSnapshot())
            assertTrue(events.isEmpty())

            // Dirty resetForNewEditor -> flushes EDITOR_CHANGE and clears
            coord.commitTextWithUndo(host, target, "Hallo Frau Maier", UndoReason.VOICE_INSERT, "Undo")
            repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
            typeText(coord, host, target, "Meyer")
            coord.resetForNewEditor()
            assertNull(coord.currentVoiceCommitSnapshot())
            assertEquals(1, events.size)
            assertEquals(VoiceCommitDiffReason.EDITOR_CHANGE, events.single().reason)

            // Dirty clearUndoHistory (view finish) -> flushes EDITOR_CHANGE and clears
            coord.commitTextWithUndo(host, target, "Guten Tag Maier", UndoReason.VOICE_INSERT, "Undo")
            repeat(5) { coord.handleKeyPress(host, target, backspaceKey(), "") }
            typeText(coord, host, target, "Meyer")
            coord.clearUndoHistory()
            assertNull(coord.currentVoiceCommitSnapshot())
            assertEquals(2, events.size)
            assertEquals(VoiceCommitDiffReason.EDITOR_CHANGE, events.last().reason)

            // Undoing the voice insert itself clears snapshot with zero events
            coord.commitTextWithUndo(host, target, "Test Diktat", UndoReason.VOICE_INSERT, "Undo")
            assertNotNull(coord.currentVoiceCommitSnapshot())
            assertTrue(coord.performUndoWithSideEffects(host, target))
            assertNull(coord.currentVoiceCommitSnapshot())
            assertEquals(2, events.size)

            // resetForInputViewStart always clears snapshot with zero events
            coord.commitTextWithUndo(host, target, "Test Neustart", UndoReason.VOICE_INSERT, "Undo")
            assertNotNull(coord.currentVoiceCommitSnapshot())
            coord.resetForInputViewStart()
            assertNull(coord.currentVoiceCommitSnapshot())
            assertEquals(2, events.size)
        } finally {
            host.close()
        }
    }

    @Test
    fun trackerPureJvmEdgeCasesWorkDeterministically() {
        val tracker = VoiceCommitDiffTracker()
        assertTrue(
            tracker.capture(
                committedText = "Frau Maier anrufen",
                editorGeneration = 2L,
                anchorStartOffset = 10,
                anchorEndOffset = 28,
                learningEnabled = true,
                incognitoMode = false,
                privateEditor = false,
                languageToolsAllowed = true
            )
        )
        // Unchanged text emits nothing and clears when clearAfterEmit = true
        assertNull(
            tracker.triggerDiffIfChanged(
                editedText = "Frau Maier anrufen",
                reason = VoiceCommitDiffReason.EXPLICIT_FLUSH,
                editorGeneration = 2L,
                learningEnabled = true,
                incognitoMode = false,
                privateEditor = false,
                languageToolsAllowed = true
            )
        )
        assertFalse(tracker.hasSnapshot())

        // Generation mismatch clears snapshot without emitting
        assertTrue(
            tracker.capture(
                committedText = "Frau Maier",
                editorGeneration = 2L,
                anchorStartOffset = 0,
                anchorEndOffset = 10,
                learningEnabled = true,
                incognitoMode = false,
                privateEditor = false,
                languageToolsAllowed = true
            )
        )
        assertNull(
            tracker.triggerDiffIfChanged(
                editedText = "Frau Meyer",
                reason = VoiceCommitDiffReason.NEW_VOICE_COMMIT,
                editorGeneration = 3L,
                learningEnabled = true,
                incognitoMode = false,
                privateEditor = false,
                languageToolsAllowed = true
            )
        )
        assertFalse(tracker.hasSnapshot())

        // Raw swap / voice edit updates baseline without firing false diff
        assertTrue(
            tracker.capture(
                committedText = "Frau Maier",
                editorGeneration = 4L,
                anchorStartOffset = 0,
                anchorEndOffset = 10,
                learningEnabled = true,
                incognitoMode = false,
                privateEditor = false,
                languageToolsAllowed = true
            )
        )
        tracker.updateCommittedText(
            expectedOriginal = "Frau Maier",
            updatedText = "Frau Meyer",
            editorGeneration = 4L,
            learningEnabled = true,
            incognitoMode = false,
            privateEditor = false,
            languageToolsAllowed = true
        )
        assertEquals("Frau Meyer", tracker.currentSnapshot()?.committedText)
        assertFalse(tracker.isDirty())

        // Explicit bounds check
        val snap = tracker.currentSnapshot()
        assertNotNull(snap)
        if (snap != null) {
            assertFalse(VoiceCommitDiffTracker.isCursorOutsideSnapshot(snap, 5, 5))
            assertTrue(VoiceCommitDiffTracker.isCursorOutsideSnapshot(snap, 80, 80))
        }
    }
}
