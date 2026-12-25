// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.ime.SpeechTranslationBlockReason
import com.tapwing.keyboard.ime.SpeechTranslationCommitStateMachine
import com.tapwing.keyboard.ime.SpeechTranslationExecutionResult
import com.tapwing.keyboard.ime.SpeechTranslationRoute
import com.tapwing.keyboard.ime.SpeechTranslationRouter
import com.tapwing.keyboard.ime.SpeechTranslationRoutingInput
import com.tapwing.keyboard.ime.SpeechTranslationSessionPhase
import com.tapwing.keyboard.ime.SpeechTranslationSessionState
import com.tapwing.keyboard.ui.keyboard.TranslateMicState
import com.tapwing.keyboard.ui.keyboard.TranslateSpeechPhase
import com.tapwing.keyboard.ui.keyboard.TranslateSpeechStateMachine
import com.tapwing.keyboard.ui.keyboard.TranslateSpeechUiState
import com.tapwing.keyboard.undo.UndoAnchor
import com.tapwing.keyboard.undo.UndoManager
import com.tapwing.keyboard.undo.UndoReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for speech translation source preview, commit with 1-tap Undo,
 * and cancel without insertion (Issue #352).
 */
class SpeechTranslationCommitUndoTest {

    @Test
    fun undoRestoresExactPriorTextSnapshotAfterCommit() {
        val priorText = "Vorheriger Entwurf mit Umlauten: äöü ß!"
        val sourceUtterance = "Guten Morgen zusammen"
        val translated = "Good morning everyone"

        val recording = SpeechTranslationCommitStateMachine.beginRecording()
        val withTranscript = SpeechTranslationCommitStateMachine.updateSourceTranscript(recording, sourceUtterance)
        val translating = SpeechTranslationCommitStateMachine.beginTranslating(withTranscript)
        val preview = SpeechTranslationCommitStateMachine.onTranslationResult(
            current = translating,
            sourceText = sourceUtterance,
            result = SpeechTranslationExecutionResult(
                translatedText = translated,
                usedRoute = SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH,
                isLocal = true
            ),
            priorEditorText = priorText,
            de = true
        )

        val (committed, commitSnapshot) = SpeechTranslationCommitStateMachine.commit(preview)
        assertNotNull(commitSnapshot)
        assertEquals(translated, commitSnapshot?.translatedText)
        assertEquals(sourceUtterance, commitSnapshot?.sourceText)
        assertEquals(priorText, commitSnapshot?.priorEditorText)
        assertEquals(SpeechTranslationSessionPhase.COMMITTED, committed.phase)
        assertTrue(committed.canUndo)
        assertFalse(committed.hasPendingPreview)

        // Verify UndoManager integration preserves exact snapshot + source provenance
        val undoManager = UndoManager()
        val anchor = UndoAnchor(before = priorText, selected = "", after = "", offset = priorText.length)
        undoManager.record(
            beforeText = commitSnapshot?.priorEditorText.orEmpty(),
            afterText = commitSnapshot?.translatedText.orEmpty(),
            reason = UndoReason.VOICE_INSERT,
            label = commitSnapshot?.undoLabel.orEmpty(),
            anchor = anchor,
            rawTranscript = commitSnapshot?.sourceText.orEmpty()
        )
        val banner = undoManager.activeBanner()
        assertNotNull(banner)
        assertEquals(priorText, banner?.beforeText)
        assertEquals(translated, banner?.afterText)
        assertEquals(sourceUtterance, banner?.rawTranscript)

        val (afterUndo, restoredText) = SpeechTranslationCommitStateMachine.undo(committed)
        assertEquals(priorText, restoredText)
        assertEquals(SpeechTranslationSessionPhase.IDLE, afterUndo.phase)
        assertFalse(afterUndo.canUndo)
        assertNull(afterUndo.lastCommitSnapshot)
    }

    @Test
    fun translatePanelUndoRestoresExactPriorInputSnapshotAfterCommit() {
        val priorInput = "Hallo Team, "
        val recorded = TranslateSpeechStateMachine.startRecording(
            TranslateSpeechUiState(inputText = priorInput)
        )
        val spoken = TranslateSpeechStateMachine.onTranscriptReceived(recorded, "bis morgen")
        assertEquals("Hallo Team, bis morgen", spoken.sourcePreviewText)

        val translating = TranslateSpeechStateMachine.beginTranslating(spoken)
        val preview = TranslateSpeechStateMachine.onTranslationReady(
            state = translating,
            output = WritingToolsOutput(rewrittenText = "Hello team, see you tomorrow", badge = "On-Device"),
            sourceText = spoken.sourcePreviewText,
            isLocal = true
        )
        assertTrue(preview.hasPendingPreview)
        assertEquals("Hallo Team, bis morgen", preview.sourcePreviewText)
        assertEquals("Hello team, see you tomorrow", preview.pendingTranslation?.translatedText)

        val (committed, insertedText) = TranslateSpeechStateMachine.commitPendingTranslation(
            state = preview,
            currentInputSnapshot = priorInput
        )
        assertEquals("Hello team, see you tomorrow", insertedText)
        assertEquals(TranslateSpeechPhase.COMMITTED, committed.phase)
        assertTrue(committed.canUndoCommit)
        assertFalse(committed.hasPendingPreview)

        val (undone, restoredSnapshot) = TranslateSpeechStateMachine.undoLastCommit(committed)
        assertEquals(priorInput, restoredSnapshot)
        assertEquals(priorInput, undone.inputText)
        assertEquals(TranslateSpeechPhase.IDLE, undone.phase)
        assertFalse(undone.canUndoCommit)
        assertNull(undone.pendingTranslation)
    }

    @Test
    fun previewShowsSourceTextAlongsideTranslatedOutputBeforeCommit() {
        val source = "Können wir das Meeting auf Freitag verschieben?"
        val translated = "Can we move the meeting to Friday?"

        val state = SpeechTranslationCommitStateMachine.onTranslationResult(
            current = SpeechTranslationCommitStateMachine.beginTranslating(
                SpeechTranslationCommitStateMachine.beginRecording(),
                sourceText = source
            ),
            sourceText = source,
            result = SpeechTranslationExecutionResult(
                translatedText = translated,
                usedRoute = SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM,
                isLocal = true
            ),
            priorEditorText = "",
            de = false
        )

        assertEquals(SpeechTranslationSessionPhase.PREVIEW_READY, state.phase)
        assertTrue(state.hasPendingPreview)
        assertEquals(source, state.sourceText)
        assertEquals(translated, state.translatedText)
        assertEquals(source, state.pendingCommit?.sourceText)
        assertEquals(translated, state.pendingCommit?.translatedText)
        assertEquals("Undo translation", state.pendingCommit?.undoLabel)
        assertTrue(state.isLocal)
        assertNull(state.lastCommitSnapshot)

        val panelState = TranslateSpeechStateMachine.onTranslationReady(
            state = TranslateSpeechStateMachine.beginTranslating(
                TranslateSpeechStateMachine.onTranscriptReceived(
                    TranslateSpeechStateMachine.startRecording(TranslateSpeechUiState()),
                    source
                )
            ),
            output = WritingToolsOutput(rewrittenText = translated, badge = "On-Device"),
            isLocal = true
        )
        assertEquals(TranslateSpeechPhase.PREVIEW_READY, panelState.phase)
        assertTrue(panelState.hasPendingPreview)
        assertEquals(source, panelState.sourcePreviewText)
        assertEquals(source, panelState.pendingTranslation?.sourceText)
        assertEquals(translated, panelState.pendingTranslation?.translatedText)
        assertNull(panelState.lastCommittedText)
    }

    @Test
    fun cancelInsertsNothingAndDiscardsPendingPreviewCleanly() {
        val preview = SpeechTranslationCommitStateMachine.onTranslationResult(
            current = SpeechTranslationCommitStateMachine.beginTranslating(
                SpeechTranslationCommitStateMachine.beginRecording(),
                sourceText = "Bitte abbrechen"
            ),
            sourceText = "Bitte abbrechen",
            result = SpeechTranslationExecutionResult(
                translatedText = "Please cancel",
                usedRoute = SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH,
                isLocal = true
            ),
            priorEditorText = "Bestehender Text",
            de = true
        )
        assertTrue(preview.hasPendingPreview)

        val cancelled = SpeechTranslationCommitStateMachine.cancel(preview)
        assertEquals(SpeechTranslationSessionPhase.CANCELLED, cancelled.phase)
        assertFalse(cancelled.hasPendingPreview)
        assertEquals("", cancelled.sourceText)
        assertEquals("", cancelled.translatedText)
        assertNull(cancelled.pendingCommit)
        assertNull(cancelled.errorMessage)
        assertNull(cancelled.lastCommitSnapshot)

        val (afterCommitAttempt, committedText) = SpeechTranslationCommitStateMachine.commit(cancelled)
        assertNull(committedText)
        assertEquals(SpeechTranslationSessionPhase.CANCELLED, afterCommitAttempt.phase)

        // Panel state machine cancel during recording and during preview
        val recordingPanel = TranslateSpeechStateMachine.onTranscriptReceived(
            TranslateSpeechStateMachine.startRecording(TranslateSpeechUiState()),
            "Entwurf"
        )
        val cancelledRecording = TranslateSpeechStateMachine.cancelPending(recordingPanel)
        assertEquals(TranslateMicState.IDLE, cancelledRecording.micState)
        assertEquals(TranslateSpeechPhase.IDLE, cancelledRecording.phase)
        assertEquals("", cancelledRecording.sourcePreviewText)
        assertNull(cancelledRecording.pendingTranslation)
        assertNull(cancelledRecording.lastCommittedText)

        val previewPanel = TranslateSpeechStateMachine.onTranslationReady(
            state = TranslateSpeechStateMachine.beginTranslating(recordingPanel),
            output = WritingToolsOutput(rewrittenText = "Draft", badge = "On-Device"),
            isLocal = true
        )
        val cancelledPreview = TranslateSpeechStateMachine.cancelPending(previewPanel)
        assertFalse(cancelledPreview.hasPendingPreview)
        assertEquals("", cancelledPreview.sourcePreviewText)
        assertNull(cancelledPreview.pendingTranslation)
        assertNull(cancelledPreview.lastCommittedText)

        val (_, panelCommitResult) = TranslateSpeechStateMachine.commitPendingTranslation(cancelledPreview)
        assertNull(panelCommitResult)
    }

    @Test
    fun privacyRefusalNeverCreatesPendingPreviewAndTranslationErrorClearsIt() {
        val refusedPlan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "en",
                isPrivateEditor = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )
        assertEquals(SpeechTranslationRoute.REFUSED_PRIVACY, refusedPlan.route)
        assertEquals(SpeechTranslationBlockReason.PRIVATE_EDITOR, refusedPlan.blockReason)

        val errored = SpeechTranslationCommitStateMachine.onTranslationError(
            current = SpeechTranslationCommitStateMachine.beginTranslating(
                SpeechTranslationCommitStateMachine.beginRecording(),
                sourceText = "Geheimtext"
            ),
            message = "Refused by privacy policy"
        )
        assertFalse(errored.hasPendingPreview)
        assertNull(errored.pendingCommit)
        assertEquals("", errored.translatedText)
        assertEquals("Refused by privacy policy", errored.errorMessage)
        assertNull(SpeechTranslationCommitStateMachine.commit(errored).second)
    }

    @Test
    fun undoWithoutPriorCommitAndCommitWithoutPreviewAreNoOps() {
        val idle = SpeechTranslationSessionState()
        assertEquals(idle, SpeechTranslationCommitStateMachine.commit(idle).first)
        assertNull(SpeechTranslationCommitStateMachine.commit(idle).second)
        assertEquals(idle, SpeechTranslationCommitStateMachine.undo(idle).first)
        assertNull(SpeechTranslationCommitStateMachine.undo(idle).second)

        val panelIdle = TranslateSpeechUiState()
        assertNull(TranslateSpeechStateMachine.commitPendingTranslation(panelIdle).second)
        assertNull(TranslateSpeechStateMachine.undoLastCommit(panelIdle).second)
    }

    @Test
    fun cancelPendingAfterPreviousCommitStillAllowsUndoingPreviousCommit() {
        val firstPreview = SpeechTranslationCommitStateMachine.onTranslationResult(
            current = SpeechTranslationCommitStateMachine.beginTranslating(
                SpeechTranslationCommitStateMachine.beginRecording(),
                sourceText = "Hallo"
            ),
            sourceText = "Hallo",
            result = SpeechTranslationExecutionResult(
                translatedText = "Hello",
                usedRoute = SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH,
                isLocal = true
            ),
            priorEditorText = "Start: ",
            de = true
        )
        val (firstCommitted, _) = SpeechTranslationCommitStateMachine.commit(firstPreview)
        assertTrue(firstCommitted.canUndo)

        val secondRecording = SpeechTranslationCommitStateMachine.beginRecording(firstCommitted)
        val secondCancelled = SpeechTranslationCommitStateMachine.cancel(secondRecording)
        assertFalse(secondCancelled.hasPendingPreview)
        assertTrue(secondCancelled.canUndo)

        val (_, restored) = SpeechTranslationCommitStateMachine.undo(secondCancelled)
        assertEquals("Start: ", restored)
    }
}
