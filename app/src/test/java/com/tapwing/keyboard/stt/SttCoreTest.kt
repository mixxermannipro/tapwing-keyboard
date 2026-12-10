// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SttCoreTest {

    // ---------- State machine ----------

    @Test
    fun stateMachineTapFlowReachesCommittedActionBar() {
        val machine = VoiceSessionStateMachine()
        assertEquals(SttSessionState.IDLE, machine.state)
        assertTrue(machine.onStart(SttGesture.TAP))
        assertEquals(SttSessionState.RECORDING, machine.state)
        assertTrue(machine.onStop())
        assertEquals(SttSessionState.PROCESSING, machine.state)
        machine.markBufferRetained()
        assertTrue(machine.onCommitted())
        assertEquals(SttSessionState.COMMITTED_ACTION_BAR, machine.state)
        assertTrue(machine.onActionBarDismissed())
        assertEquals(SttSessionState.IDLE, machine.state)
    }

    @Test
    fun stateMachineHoldPauseResumeKeepsBuffer() {
        val machine = VoiceSessionStateMachine()
        assertTrue(machine.onStart(SttGesture.HOLD))
        assertTrue(machine.onPause())
        assertEquals(SttSessionState.PAUSED, machine.state)
        assertTrue(machine.onResume())
        assertEquals(SttSessionState.RECORDING, machine.state)
        assertTrue(machine.onStop())
        assertEquals(SttSessionState.PROCESSING, machine.state)
    }

    @Test
    fun stateMachineRejectsInvalidTransitions() {
        val machine = VoiceSessionStateMachine()
        assertFalse(machine.onPause())
        assertFalse(machine.onStop())
        assertFalse(machine.onCommitted())
        assertEquals(SttSessionState.IDLE, machine.state)
    }

    @Test
    fun stateMachineErrorRetryableOnlyWithRetainedBuffer() {
        val noBuffer = VoiceSessionStateMachine()
        noBuffer.onStart(SttGesture.TAP)
        noBuffer.onStop()
        assertTrue(noBuffer.onError(retryable = true))
        assertEquals(SttSessionState.IDLE, noBuffer.state)

        val withBuffer = VoiceSessionStateMachine()
        withBuffer.onStart(SttGesture.TAP)
        withBuffer.markBufferRetained()
        withBuffer.onStop()
        assertTrue(withBuffer.onError(retryable = true))
        assertEquals(SttSessionState.ERROR_RETRYABLE, withBuffer.state)
        assertTrue(withBuffer.onRetry())
        assertEquals(SttSessionState.PROCESSING, withBuffer.state)
        assertTrue(withBuffer.onCancel())
        assertEquals(SttSessionState.IDLE, withBuffer.state)
        assertFalse(withBuffer.audioBufferRetained)
    }

    // ---------- Context snapshot / privacy gate ----------

    @Test
    fun contextSnapshotTruncatesAndDetectsPasswordField() {
        val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val snapshot = EditorContextSnapshot.capture(
            packageName = "com.example.securemail",
            inputType = passwordType,
            imeOptions = 0,
            selectedText = "geheim",
            textBeforeCursor = "x".repeat(900),
            textAfterCursor = "y".repeat(400)
        )
        assertFalse(snapshot.mayUseCloud)
        assertTrue(snapshot.isPasswordField)
        assertEquals(500, snapshot.textBeforeCursor.length)
        assertEquals(200, snapshot.textAfterCursor.length)
    }

    @Test
    fun contextSnapshotHonoursNoPersonalizedLearningAndSensitiveOverride() {
        val noLearning = EditorContextSnapshot.capture(
            packageName = "com.example.app",
            inputType = InputType.TYPE_CLASS_TEXT,
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        )
        assertFalse(noLearning.mayUseCloud)
        assertTrue(noLearning.noPersonalizedLearning)

        val overridden = EditorContextSnapshot.capture(
            packageName = "com.example.app",
            inputType = InputType.TYPE_CLASS_TEXT,
            imeOptions = 0,
            sensitiveOverride = true
        )
        assertFalse(overridden.mayUseCloud)

        val normal = EditorContextSnapshot.capture(
            packageName = "com.example.app",
            inputType = InputType.TYPE_CLASS_TEXT,
            imeOptions = 0
        )
        assertTrue(normal.mayUseCloud)
    }

    @Test
    fun passwordFieldNeverInvokesCloudCandidate() {
        val snapshot = EditorContextSnapshot.capture(
            packageName = "com.example.login",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            imeOptions = 0
        )
        var cloudCalls = 0
        if (snapshot.mayUseCloud) {
            cloudCalls++
        }
        assertEquals(0, cloudCalls)
    }

    // ---------- Guardrails ----------

    @Test
    fun guardrailsStripThinkBlocksIncludingUnclosed() {
        assertEquals(
            "Hallo Welt",
            CleanupGuardrails.stripThinkBlocks("<think>heimliche Begründung</think>Hallo Welt")
        )
        // Unclosed block: everything from <think> to the end is reasoning.
        assertEquals(
            "",
            CleanupGuardrails.stripThinkBlocks("<think>offen Hallo")
        )
        assertEquals(
            "Hallo",
            CleanupGuardrails.stripThinkBlocks("Hallo <think>rest")
        )
        assertEquals(
            "Nach dem Block",
            CleanupGuardrails.stripThinkBlocks("<think>x</think>Nach dem Block<think>y</think>")
        )
    }

    @Test
    fun guardrailsLengthRatioUsesSpecFormula() {
        val shortRaw = "Hallo Welt" // 10 chars -> Grenze max(25, 190) = 190
        assertFalse(CleanupGuardrails.violatesLengthGuard(shortRaw, "x".repeat(150)))
        assertTrue(CleanupGuardrails.violatesLengthGuard(shortRaw, "x".repeat(300)))

        val longRaw = "Wort ".repeat(200) // 1000 chars -> Grenze 2500
        assertTrue(CleanupGuardrails.violatesLengthGuard(longRaw, "y".repeat(2600)))
        assertFalse(CleanupGuardrails.violatesLengthGuard(longRaw, "y".repeat(2000)))
    }

    @Test
    fun guardrailsPrefixGuardIgnoresPrefixesPresentInRaw() {
        assertTrue(
            CleanupGuardrails.hasChatbotPrefix(
                candidate = "Gerne! Proxmox ist besser, weil …",
                raw = "Warum sollte ich Proxmox statt ESXi nehmen?"
            )
        )
        assertTrue(
            CleanupGuardrails.hasChatbotPrefix(
                candidate = "Natürlich, hier ist die Antwort: …",
                raw = "Warum ist der Himmel blau?"
            )
        )
        assertFalse(
            CleanupGuardrails.hasChatbotPrefix(
                candidate = "Gerne helfe ich dir morgen früh.",
                raw = "Gerne helfe ich dir morgen früh"
            )
        )
    }

    @Test
    fun selectSafeOutputKeepsQuestionAndRejectsAnswer() {
        val rawQuestion = "Warum sollte ich Proxmox statt ESXi nehmen?"
        val answered =
            "Proxmox ist besser, weil es günstiger ist und keine Lizenzkosten verursacht."
        assertEquals(rawQuestion, CleanupGuardrails.selectSafeOutput(rawQuestion, answered))

        val cleanedQuestion = "Warum sollte ich Proxmox statt ESXi nehmen?"
        assertEquals(
            cleanedQuestion,
            CleanupGuardrails.selectSafeOutput(rawQuestion, cleanedQuestion)
        )
    }

    @Test
    fun selectSafeOutputFallsBackOnLengthAndPrefixViolations() {
        val raw = "Hallo Welt, ich brauche morgen um zehn Uhr einen Termin."
        val bloated = "Gerne! " + "x".repeat(500)
        assertEquals(raw, CleanupGuardrails.selectSafeOutput(raw, bloated))
        assertEquals(
            raw,
            CleanupGuardrails.selectSafeOutput(raw, "<think>plan</think>" + "y".repeat(500))
        )
    }

    // ---------- Snippet fast path ----------

    @Test
    fun snippetFastPathMatchesSpokenTriggerWithoutLlm() {
        val snippets = listOf(
            VoiceSnippet("/adresse", "Musterstraße 1, 12345 Berlin"),
            VoiceSnippet("/signatur", "Viele Grüße\nManuel")
        )
        assertEquals(
            "Musterstraße 1, 12345 Berlin",
            VoiceSnippetFastPath.match("Meine Adresse", snippets + VoiceSnippet("meine adresse", "Musterstraße 1, 12345 Berlin"))
        )
        assertEquals(
            "Viele Grüße\nManuel",
            VoiceSnippetFastPath.match("Signatur.", snippets)
        )
        assertNull(VoiceSnippetFastPath.match("Irgendein langer Satz mit Inhalt", snippets))
    }

    // ---------- Style profiles ----------

    @Test
    fun styleProfileResolvesFromFieldCategory() {
        assertEquals(AppStyleProfile.FORMAL_EMAIL, AppStyleProfiles.fromCategory("EMAIL"))
        assertEquals(AppStyleProfile.CASUAL_CHAT, AppStyleProfiles.fromCategory("CHAT"))
        assertEquals(AppStyleProfile.NOTES_STRUCTURED, AppStyleProfiles.fromCategory("NOTE"))
        assertEquals(AppStyleProfile.CODE_TECHNICAL, AppStyleProfiles.fromCategory("CODE"))
        assertEquals(AppStyleProfile.DEFAULT, AppStyleProfiles.fromCategory("SEARCH"))
        assertEquals(AppStyleProfile.DEFAULT, AppStyleProfiles.fromCategory("GENERAL"))
        assertEquals(AppStyleProfile.DEFAULT, AppStyleProfiles.fromCategory("unknown"))
    }

    // ---------- Vocabulary selection ----------

    @Test
    fun vocabularySelectionPutsContextTermsFirstAndLimits() {
        val terms = listOf("Zebra", "Proxmox", "ESXi", "x", "42", "  Tapwing  ", "proxmox")
        val selected = SttVocabularySelector.selectRelevant(
            terms = terms,
            contextText = "Ich nutze Proxmox und Tapwing täglich",
            limit = 3
        )
        assertEquals(listOf("Proxmox", "Tapwing", "Zebra"), selected)
    }

    @Test
    fun vocabularySelectionSanitizesEntries() {
        val selected = SttVocabularySelector.selectRelevant(
            terms = listOf("", "a", "123", "gültig-Wort", "gültig-Wort"),
            contextText = "",
            limit = 30
        )
        assertEquals(listOf("gültig-Wort"), selected)
    }

    // ---------- Auto-diff learner ----------

    @Test
    fun autoDiffDetectsNearSpellingCorrection() {
        val corrections = AutoDiffLearner.detectCorrections(
            committedText = "Ich fahre nach Hamburg.",
            currentText = "Ich fahre nach Hamburch."
        )
        assertEquals(listOf(WordCorrection("Hamburg", "Hamburch")), corrections)
    }

    @Test
    fun autoDiffIgnoresIdenticalAndFarChanges() {
        assertTrue(
            AutoDiffLearner.detectCorrections("Hallo Welt", "Hallo Welt").isEmpty()
        )
        assertTrue(
            AutoDiffLearner.detectCorrections(
                committedText = "Treffen am Samstag um zehn",
                currentText = "Treffen am Sonntag um zehn"
            ).isEmpty()
        )
    }

    // ---------- Edit applier ----------

    @Test
    fun editApplierInsertReplacesSelectionLikeCommitText() {
        val buffer = EditorBuffer(beforeCursor = "Hallo ", selectedText = "alter", afterCursor = "!")
        val record = EditApplier.apply(buffer, SttAction.INSERT, "neuer Text mit Ziel")
        assertEquals("Hallo neuer Text mit Ziel!", record?.after?.beforeCursor + record?.after?.afterCursor)
        assertEquals("", record?.after?.selectedText)
        assertEquals("alter", record?.replacedText)
        assertEquals(buffer, record?.let { EditApplier.undo(record.after, it) })
    }

    @Test
    fun editApplierReplaceSelectionRequiresSelection() {
        val empty = EditorBuffer(beforeCursor = "Hallo ")
        assertNull(EditApplier.apply(empty, SttAction.REPLACE_SELECTION, "Text"))

        val withSelection = EditorBuffer(beforeCursor = "Hallo ", selectedText = "Welt")
        val record = EditApplier.apply(withSelection, SttAction.REPLACE_SELECTION, "Tapwing")
        assertEquals("Hallo Tapwing", record?.after?.beforeCursor)
        assertEquals("Welt", record?.replacedText)
    }

    @Test
    fun editApplierEditBeforeCursorReplacesLastOccurrence() {
        val buffer = EditorBuffer(beforeCursor = "Treffen am Samstag, neuer Termin am Samstag")
        val record = EditApplier.apply(
            buffer,
            SttAction.EDIT_BEFORE_CURSOR,
            text = "Sonntag",
            target = "Samstag"
        )
        assertEquals("Treffen am Samstag, neuer Termin am Sonntag", record?.after?.beforeCursor)
        assertNull(
            EditApplier.apply(buffer, SttAction.EDIT_BEFORE_CURSOR, text = "Montag", target = "Freitag")
        )
        assertEquals(buffer, record?.let { EditApplier.undo(record.after, it) })
        assertNull(
            record?.let { EditApplier.undo(EditorBuffer(beforeCursor = "etwas anderes"), it) }
        )
    }

    @Test
    fun rawSwapPolicyOnlyWhenBlockUntouched() {
        assertTrue(RawSwapPolicy.shouldSwap("sauberer Text", "sauberer Text", "roher text"))
        assertFalse(RawSwapPolicy.shouldSwap("sauberer Text", "sauberer Text!", "roher text"))
        assertFalse(RawSwapPolicy.shouldSwap("gleich", "gleich", "gleich"))
        assertFalse(RawSwapPolicy.shouldSwap("", "", "roh"))
    }

    // ---------- VAD trimmer ----------

    private fun pcm(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        samples.forEachIndexed { index, sample ->
            out[index * 2] = (sample.toInt() and 0xFF).toByte()
            out[index * 2 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun energyVadDetectsLoudAndSilentFrames() {
        val classifier = EnergyVadClassifier()
        assertTrue(classifier.isSpeech(ShortArray(320) { 12_000 }, 16_000))
        assertFalse(classifier.isSpeech(ShortArray(320) { 0 }, 16_000))
    }

    @Test
    fun vadTrimmerCutsLongInternalPauseButKeepsShortOnes() {
        val sampleRate = 16_000
        val speechSecond = ShortArray(sampleRate) { 10_000 }
        val silence3s = ShortArray(sampleRate * 3)
        val withLongPause = pcm(speechSecond + silence3s + speechSecond)
        val trimmed = VadTrimmer.trimInternalPauses(
            pcm16Le = withLongPause,
            sampleRateHz = sampleRate,
            options = VadTrimmer.Options(minPauseToCutMs = 2_000, keepAroundSpeechMs = 300, frameMs = 20)
        )
        // 2s Sprache + max. 600ms Erhalt rund um die Schnitte < 5s Original
        assertTrue(trimmed.size < withLongPause.size)
        assertTrue(trimmed.size >= (2 * sampleRate - 100) * 2)

        val shortPause = pcm(speechSecond + ShortArray(sampleRate / 2) + speechSecond)
        val untouched = VadTrimmer.trimInternalPauses(
            pcm16Le = shortPause,
            sampleRateHz = sampleRate,
            options = VadTrimmer.Options(minPauseToCutMs = 2_000, keepAroundSpeechMs = 300, frameMs = 20)
        )
        assertEquals(shortPause.size, untouched.size)
    }

    @Test
    fun vadTrimmerLeavesAllSilenceUnchanged() {
        val silence = ByteArray(16_000 * 2)
        val result = VadTrimmer.trimInternalPauses(pcm16Le = silence, sampleRateHz = 16_000)
        assertEquals(silence.size, result.size)
    }

    // ---------- Ring buffer ----------

    @Test
    fun ringBufferStoresConsumesAndExpires() {
        var now = 1_000L
        val buffer = LastAudioRingBuffer(ttlMs = 600_000L, clockMs = { now })
        assertNull(buffer.peek())
        buffer.store(byteArrayOf(1, 2, 3), "audio/mp4")
        assertEquals("audio/mp4", buffer.peek()?.mimeType)
        assertEquals(3, buffer.peek()?.bytes?.size)
        now += 600_001L
        assertNull(buffer.peek())

        buffer.store(byteArrayOf(9, 9), "audio/wav")
        val consumed = buffer.consume()
        assertEquals(2, consumed?.bytes?.size)
        assertNull(buffer.peek())
    }
}
