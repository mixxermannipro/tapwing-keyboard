// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.CandidateRanker
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.MicroNeuralReranker
import com.tapwing.keyboard.dictionary.StaticNgramTable
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.dictionary.SwipeGestureDecoder
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.RtlBehavior
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.TextEditAction
import com.tapwing.keyboard.ui.keyboard.resolveShiftTap
import com.tapwing.keyboard.util.runCatchingCancellable
import com.tapwing.keyboard.undo.UndoAnchor
import com.tapwing.keyboard.undo.UndoManager
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.undo.UndoSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.hypot

private val PASTE_DISMISS_KEYS = setOf(
    KeyActionType.CHAR,
    KeyActionType.ENTER,
    KeyActionType.BACKSPACE,
    KeyActionType.COMMA,
    KeyActionType.PERIOD
)
private val PUNCTUATION_OUTPUTS = setOf(".", ",", "!", "?", ":", ";", ")", "]", "}", "…")
private val DOUBLE_SPACE_CLOSERS = setOf(')', ']', '"', '”', '“', '»', '’', '\'')
private val FRENCH_SPACE_PUNCTUATION = setOf("!", "?", ":", ";")
private const val SOFT_KEY_FLAGS = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE

/**
 * Latest live-preview decode result, cached so finger-up can commit in 0 ms
 * when the gesture barely moved after the last preview (Issue #235).
 * [beforeText]/[locale] pin the decode context; [timestampMs] is the last
 * preview point's timestamp.
 */
internal data class CachedSwipePreview(
    val candidates: List<String>,
    val lastPoint: SwipePoint,
    val beforeText: String,
    val locale: String,
    val timestampMs: Long
)

internal const val SWIPE_PREVIEW_CACHE_MAX_AGE_MS: Long = 2_000L
internal const val SWIPE_PREVIEW_CACHE_MAX_ENDPOINT_DISTANCE_PX: Float = 56f

/**
 * Pure cache-validity check for the finger-up fast path. Any context drift
 * (editor text, locale), staleness, or endpoint movement falls back to the
 * asynchronous decode instead of committing a stale preview result.
 */
internal fun swipePreviewCacheMatches(
    cache: CachedSwipePreview,
    fingerUpPoints: List<SwipePoint>,
    beforeText: String,
    locale: String,
    nowUptimeMs: Long
): Boolean {
    if (cache.candidates.isEmpty() || fingerUpPoints.isEmpty()) return false
    if (cache.beforeText != beforeText || cache.locale != locale) return false
    val ageMs = (nowUptimeMs - cache.timestampMs).coerceAtLeast(0L)
    if (ageMs > SWIPE_PREVIEW_CACHE_MAX_AGE_MS) return false
    val end = fingerUpPoints.last()
    val dx = end.x - cache.lastPoint.x
    val dy = end.y - cache.lastPoint.y
    return hypot(dx, dy) <= SWIPE_PREVIEW_CACHE_MAX_ENDPOINT_DISTANCE_PX
}

/**
 * Host contract providing environment dependencies for [TextInputCoordinator].
 */
internal interface TextInputHost {
    val scope: CoroutineScope
    val currentPrefs: TapwingPrefs
    val editorSnapshot: EditorSessionSnapshot
    val resolvedImeAction: ResolvedImeAction
    val uiState: ImeUiState
    fun updateUiState(transform: (ImeUiState) -> ImeUiState)
    fun dictionaryStoreOrNull(): AdaptiveDictionaryStore?
    fun offlinePack(locale: String): LoadedDictionaryPack?
    fun statsStoreOrNull(): TypingStatsStore?
    fun latestClipboardText(): String
    fun lastVoiceInsertedWords(): Set<String>
    fun isUserUnlocked(): Boolean
    fun onClearVoiceError()
    fun onDismissRegularPasteChip()
    fun onToggleLocale()
    fun onResetWritingRequest()
    fun defaultUndoLabel(): String
}

/**
 * Pure, JVM-testable text editing coordinator operating on [TextTarget] and [UndoManager].
 * Handles double-space period, 1-tap Backspace undo, selection-delete undo, deduplicated
 * word-delete / swipe-delete undo, composing/typing, autocorrect, suggestions, and Undo/Redo.
 */
class TextInputCoordinator(
    val undoManager: UndoManager = UndoManager(),
    private val doubleSpaceWindowMs: Long = 420L,
    private val uptimeMsProvider: () -> Long = { SystemClock.uptimeMillis() },
    private val swipeDecodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onVoiceCommitDiff: ((VoiceCommitDiffEvent) -> Unit)? = null,
    private val staticNgramTableProvider: ((String) -> StaticNgramTable?)? = null,
    private val microRerankerProvider: (() -> MicroNeuralReranker?)? = null
) {
    private val wordDeleteRegex = Regex("""[\p{Zs}\t]*[^\s]+[\p{Zs}\t]*$""")
    private val trailingHorizontalWsRegex = Regex("""[\p{Zs}\t]+$""")
    private val trailingNewlineRegex = Regex("""\r?\n$""")
    private val pendingSwipeDeletedChunks = mutableListOf<String>()
    private var pendingHoldCharCount: Int = 0
    private var swipeSelectionAnchorEnd: Int = -1
    private val swipeSelectionStarts = mutableListOf<Int>()
    private var swipeSelectionUsedFallback: Boolean = false
    private var lastSpaceTapUptimeMs: Long = 0L
    private var pendingSmartUndoPair: Pair<String, String>? = null
    private var pendingSuggestionSpace: UndoAnchor? = null
    private var pendingSwipeWordUndo: Pair<String, UndoAnchor?>? = null
    private var pendingSelfSelectionTarget: Int? = null
    private var pendingSelfSelectionUptimeMs: Long = 0L
    private var pastedSkipAnchor: UndoAnchor? = null
    private var lastUndoPostAnchor: UndoAnchor? = null
    private var swipePreviewJob: Job? = null
    private var swipeCommitJob: Job? = null
    private val swipeCommitGeneration = AtomicLong(0L)
    private var lastSwipePreviewCache: CachedSwipePreview? = null
    private var manualShiftActive: Boolean = false
    private var lastManualShiftTapUptimeMs: Long = 0L
    private var lastAutoCapDismissUptimeMs: Long = 0L
    private var shiftActivatedByAutoCap: Boolean = true
    private var lastWordBeforeEmoji: String = ""
    private var lastSuggestionKey: String = ""
    private val suggestionGeneration = AtomicLong(0L)
    private val profileLearningController = ImeProfileLearningController()
    private val composingWord = StringBuilder()
    private var composingActive: Boolean = false
    // Tracks the most recently deleted single word so manual backspace-and-retype edits
    // automatically teach personal typing corrections & voice corrections ("Remember Corrected Words").
    private var pendingDeletedWord: String? = null
    private var pendingDeletedWordWasVoice: Boolean = false
    private var pendingDeletedContextBefore: String = ""
    private val activeDeleteBuffer = StringBuilder()
    private val sessionRejectedCorrections = mutableSetOf<Pair<String, String>>()
    private var lastAutoLearnedCorrection: AutoLearnedRecord? = null
    private val voiceCommitDiffTracker = VoiceCommitDiffTracker()
    private var lastVoiceDiffLearningAllowed: Boolean = false

    private data class AutoLearnedRecord(
        val targetWord: String,
        val previousWord: String?,
        val previousTwoWord: String?,
        val appPackage: String?
    )

    internal fun currentVoiceCommitSnapshot(): VoiceCommitSnapshot? =
        voiceCommitDiffTracker.currentSnapshot()

    internal fun clearVoiceCommitSnapshot() {
        voiceCommitDiffTracker.clear()
        lastVoiceDiffLearningAllowed = false
    }

    private fun isVoiceDiffAllowed(host: TextInputHost): Boolean {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        val allowed = prefs.learningEnabled &&
            !prefs.incognitoMode &&
            !editor.privateEditor &&
            editor.languageToolsAllowed
        lastVoiceDiffLearningAllowed = allowed
        if (!allowed) {
            voiceCommitDiffTracker.clear()
        }
        return allowed
    }

    private fun captureVoiceCommitSnapshot(
        host: TextInputHost,
        target: TextTarget,
        committedText: String
    ) {
        if (!isVoiceDiffAllowed(host)) return
        val clean = committedText.trim()
        if (clean.isEmpty()) {
            voiceCommitDiffTracker.clear()
            return
        }
        val endOffset = target.getSelectionStart()
        val trailingWs = committedText.length - committedText.trimEnd().length
        val adjustedEnd = endOffset?.let { (it - trailingWs).coerceAtLeast(0) }
        val adjustedStart = adjustedEnd?.let { (it - clean.length).coerceAtLeast(0) }
        voiceCommitDiffTracker.capture(
            committedText = clean,
            editorGeneration = host.editorSnapshot.generation,
            anchorStartOffset = adjustedStart,
            anchorEndOffset = adjustedEnd,
            learningEnabled = host.currentPrefs.learningEnabled,
            incognitoMode = host.currentPrefs.incognitoMode,
            privateEditor = host.editorSnapshot.privateEditor,
            languageToolsAllowed = host.editorSnapshot.languageToolsAllowed
        )
    }

    private fun readVoiceDiffCandidate(host: TextInputHost, target: TextTarget): String? {
        if (!isVoiceDiffAllowed(host)) return null
        val snap = voiceCommitDiffTracker.currentSnapshot() ?: return null
        val surrounding = target.getSurroundingSnapshot(beforeChars = 600, afterChars = 300)
        return VoiceCommitDiffTracker.extractEditedBlockCandidate(
            snapshot = snap,
            beforeCursor = surrounding.before,
            afterCursor = surrounding.after,
            currentSelStart = target.getSelectionStart()
        )
    }

    private fun recordVoiceCommitManualEdit(host: TextInputHost, target: TextTarget) {
        if (!isVoiceDiffAllowed(host) || !voiceCommitDiffTracker.hasSnapshot()) return
        val observed = readVoiceDiffCandidate(host, target)
        voiceCommitDiffTracker.markManualEdit(
            observedText = observed,
            editorGeneration = host.editorSnapshot.generation,
            learningEnabled = host.currentPrefs.learningEnabled,
            incognitoMode = host.currentPrefs.incognitoMode,
            privateEditor = host.editorSnapshot.privateEditor,
            languageToolsAllowed = host.editorSnapshot.languageToolsAllowed
        )
    }

    private fun observeVoiceCommitText(host: TextInputHost, target: TextTarget) {
        if (!isVoiceDiffAllowed(host) || !voiceCommitDiffTracker.isDirty()) return
        val observed = readVoiceDiffCandidate(host, target)
        voiceCommitDiffTracker.observeEditedText(
            observedText = observed,
            editorGeneration = host.editorSnapshot.generation,
            learningEnabled = host.currentPrefs.learningEnabled,
            incognitoMode = host.currentPrefs.incognitoMode,
            privateEditor = host.editorSnapshot.privateEditor,
            languageToolsAllowed = host.editorSnapshot.languageToolsAllowed
        )
    }

    private fun maybeEmitVoiceCommitDiff(
        host: TextInputHost,
        target: TextTarget,
        reason: VoiceCommitDiffReason,
        requireDirty: Boolean = true
    ): VoiceCommitDiffEvent? {
        if (!isVoiceDiffAllowed(host) || !voiceCommitDiffTracker.hasSnapshot()) return null
        if (requireDirty && !voiceCommitDiffTracker.isDirty()) return null
        val candidate = readVoiceDiffCandidate(host, target).orEmpty()
        val event = voiceCommitDiffTracker.triggerDiffIfChanged(
            editedText = candidate,
            reason = reason,
            editorGeneration = host.editorSnapshot.generation,
            learningEnabled = host.currentPrefs.learningEnabled,
            incognitoMode = host.currentPrefs.incognitoMode,
            privateEditor = host.editorSnapshot.privateEditor,
            languageToolsAllowed = host.editorSnapshot.languageToolsAllowed,
            requireDirty = requireDirty,
            clearAfterEmit = true
        )
        if (event != null) {
            onVoiceCommitDiff?.invoke(event)
        }
        return event
    }

    private fun flushObservedVoiceCommitDiff(reason: VoiceCommitDiffReason): VoiceCommitDiffEvent? {
        val allowed = lastVoiceDiffLearningAllowed
        lastVoiceDiffLearningAllowed = false
        val event = voiceCommitDiffTracker.flushObserved(
            reason = reason,
            learningEnabled = allowed,
            incognitoMode = !allowed,
            privateEditor = !allowed,
            languageToolsAllowed = allowed
        )
        if (event != null) {
            onVoiceCommitDiff?.invoke(event)
        }
        return event
    }

    fun clearTransientState() {
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        pendingSwipeWordUndo = null
        pendingSelfSelectionTarget = null
        pendingSelfSelectionUptimeMs = 0L
        pastedSkipAnchor = null
        lastUndoPostAnchor = null
        lastAutoLearnedCorrection = null
        swipePreviewJob?.cancel()
        swipePreviewJob = null
        swipeCommitJob?.cancel()
        swipeCommitJob = null
        swipeCommitGeneration.incrementAndGet()
        lastSwipePreviewCache = null
        pendingSwipeDeletedChunks.clear()
        pendingHoldCharCount = 0
        swipeSelectionAnchorEnd = -1
        swipeSelectionStarts.clear()
        swipeSelectionUsedFallback = false
        lastSpaceTapUptimeMs = 0L
        clearDeletedWordTracking()
    }

    private fun markSelfSelectionEdit(target: TextTarget, deltaChars: Int = 0) {
        val start = target.getSelectionStart()
        pendingSelfSelectionTarget = start?.let { (it + deltaChars).coerceAtLeast(0) }
        pendingSelfSelectionUptimeMs = uptimeMsProvider()
    }

    private fun clearDeletedWordTracking() {
        pendingDeletedWord = null
        pendingDeletedWordWasVoice = false
        pendingDeletedContextBefore = ""
        activeDeleteBuffer.clear()
    }

    fun resetForNewEditor() {
        flushObservedVoiceCommitDiff(VoiceCommitDiffReason.EDITOR_CHANGE)
        suggestionGeneration.incrementAndGet()
        clearTransientState()
        sessionRejectedCorrections.clear()
        composingWord.clear()
        composingActive = false
        undoManager.clear()
        lastSuggestionKey = ""
        lastWordBeforeEmoji = ""
        manualShiftActive = false
        shiftActivatedByAutoCap = false
        lastManualShiftTapUptimeMs = 0L
        lastAutoCapDismissUptimeMs = 0L
    }

    fun resetForInputViewStart() {
        clearVoiceCommitSnapshot()
        suggestionGeneration.incrementAndGet()
        clearTransientState()
        composingWord.clear()
        composingActive = false
        lastSuggestionKey = ""
        manualShiftActive = false
        shiftActivatedByAutoCap = false
        lastManualShiftTapUptimeMs = 0L
        lastAutoCapDismissUptimeMs = 0L
    }

    fun clearUndoHistory() {
        flushObservedVoiceCommitDiff(VoiceCommitDiffReason.EDITOR_CHANGE)
        clearTransientState()
        undoManager.clear()
    }

    internal fun finishComposing(target: TextTarget?) {
        if (composingActive) {
            target?.finishComposingText()
            composingWord.clear()
            composingActive = false
        }
    }

    private fun shouldUseComposing(editor: EditorSessionSnapshot): Boolean =
        !editor.privateEditor &&
            !editor.isPasswordField &&
            (editor.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0

    private fun isWordChar(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '\'' || ch == '-' || ch == '_'

    private fun isComposingInputChar(output: String): Boolean {
        if (output.isEmpty() || output in PUNCTUATION_OUTPUTS) return false
        if (output == "-") return composingWord.isNotEmpty()
        return output.all { it.isLetterOrDigit() || it == '\'' }
    }

    fun handleSpace(
        target: TextTarget,
        nowUptimeMs: Long,
        doubleSpacePeriodEnabled: Boolean,
        languageToolsAllowed: Boolean,
        undoLabel: String = "Undo",
        privateEditor: Boolean = false
    ): Boolean {
        val before = target.getTextBeforeCursor(140)
        val hasTrailingWord = target.getTextAfterCursor(1).firstOrNull()?.let(::isWordChar) == true
        val prevCharBeforeSpace = if (before.endsWith(" ") && before.length >= 2) before[before.length - 2] else null
        val eligibleForPeriod = prevCharBeforeSpace != null &&
            (prevCharBeforeSpace.isLetterOrDigit() || prevCharBeforeSpace in DOUBLE_SPACE_CLOSERS)
        if (languageToolsAllowed && doubleSpacePeriodEnabled && !hasTrailingWord &&
            lastSpaceTapUptimeMs > 0L && (nowUptimeMs - lastSpaceTapUptimeMs) <= doubleSpaceWindowMs &&
            eligibleForPeriod &&
            target.getSelectedText().isEmpty() && target.replaceText(1, 0, " ", ". ")
        ) {
            lastSpaceTapUptimeMs = 0L
            if (!privateEditor) {
                pendingSmartUndoPair = " " to ". "
                val anchor = target.readUndoAnchor()
                if (anchor != null && anchor.selected.isEmpty()) {
                    undoManager.record("  ", ". ", UndoReason.AUTOCORRECT, undoLabel, anchor = anchor)
                }
            } else {
                pendingSmartUndoPair = null
            }
            return true
        }
        lastSpaceTapUptimeMs = nowUptimeMs
        pendingSmartUndoPair = null
        val committed = target.commitText(" ", 1)
        if (committed) {
            undoManager.notifyUnrelatedTyping()
        }
        return committed
    }

    fun handleBackspace(
        target: TextTarget,
        smartBackspaceUndo: Boolean,
        restoreSelectionLabel: String = "Restore selection",
        privateEditor: Boolean = false
    ): Boolean {
        val selected = target.getSelectedText()
        if (selected.isNotEmpty()) {
            pendingSmartUndoPair = null
            if (target.commitText("", 1)) {
                if (!privateEditor) {
                    val anchor = target.readUndoAnchor()
                    if (anchor != null && anchor.selected.isEmpty()) {
                        undoManager.record(selected, "", UndoReason.BULK_DELETE, restoreSelectionLabel, anchor = anchor)
                    }
                }
                return true
            }
            return false
        }

        if (!privateEditor && smartBackspaceUndo && performUndo(target, smartBackspace = true)) {
            return true
        }
        pendingSmartUndoPair = null
        if (target.deleteLastGrapheme()) return true
        val now = uptimeMsProvider()
        return target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0, 0)) &&
            target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0, 0))
    }

    internal fun findWordDeleteSlice(before: String): String? {
        val clean = trimLeadingPartialGrapheme(before)
        if (clean.isEmpty()) return null
        if (clean.endsWith("\r\n")) return "\r\n"
        if (clean.endsWith("\n") || clean.endsWith("\r")) return clean.takeLast(1)
        return wordDeleteRegex.find(clean)?.value
            ?: trailingHorizontalWsRegex.find(clean)?.value
            ?: trailingNewlineRegex.find(clean)?.value
    }

    /** Deduplicated word deletion shared by Backspace-swipe steps and single word-delete actions. */
    fun deletePreviousWordStep(target: TextTarget): String? {
        finishComposing(target)
        pendingSmartUndoPair = null
        pendingSwipeWordUndo = null
        pendingSuggestionSpace = null
        if (target.getSelectedText().isNotEmpty()) return null
        val before = target.getTextBeforeCursor(60)
        val deleted = findWordDeleteSlice(before) ?: return null
        if (!target.deleteBeforeText(deleted)) return null
        pendingSwipeDeletedChunks.add(0, deleted)
        return deleted
    }

    fun finishWordDeleteUndo(
        target: TextTarget,
        isGerman: Boolean = false,
        privateEditor: Boolean = false,
        locale: String = if (isGerman) "de" else "en"
    ): UndoSnapshot? {
        if (pendingSwipeDeletedChunks.isEmpty()) return null
        val count = pendingSwipeDeletedChunks.size
        val charCount = pendingHoldCharCount
        val combined = pendingSwipeDeletedChunks.joinToString(separator = "")
        pendingSwipeDeletedChunks.clear()
        pendingHoldCharCount = 0
        if (privateEditor) return null
        val label = if (charCount > 0 && charCount == count) {
            UndoLabels.format(locale, UndoLabelKind.RESTORE_CHARS, count = charCount)
        } else {
            UndoLabels.format(locale, UndoLabelKind.RESTORE_WORDS, count = count)
        }
        val anchor = target.readUndoAnchor() ?: return null
        if (anchor.selected.isNotEmpty()) return null
        undoManager.record(combined, "", UndoReason.BULK_DELETE, label, anchor = anchor)
        return undoManager.activeBanner()
    }

    fun performUndo(target: TextTarget, smartBackspace: Boolean = false): Boolean {
        finishComposing(target)
        if (smartBackspace && pendingSmartUndoPair == null) return false
        val snapshot = if (undoManager.canUndo()) target.readUndoAnchor()?.let(undoManager::matchingUndo) else null
        if (snapshot == null) return false
        if (smartBackspace && (snapshot.reason != UndoReason.AUTOCORRECT || !snapshot.afterText.endsWith(" "))) {
            return false
        }
        val actual = if (snapshot.afterText.isEmpty()) "" else target.getTextBeforeCursor(snapshot.afterText.length)
        if (actual != snapshot.afterText) return false
        val original = if (smartBackspace) snapshot.beforeText.removeSuffix(" ") else snapshot.beforeText
        if (!target.replaceText(snapshot.afterText.length, 0, snapshot.afterText, original)) return false
        undoManager.popUndo()
        lastUndoPostAnchor = target.readUndoAnchor()
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        lastSpaceTapUptimeMs = 0L
        return true
    }

    fun performRedo(target: TextTarget, privateEditor: Boolean = false): Boolean {
        if (privateEditor) return false
        finishComposing(target)
        val expectedAnchor = lastUndoPostAnchor
        if (expectedAnchor != null) {
            val currentAnchor = target.readUndoAnchor()
            if (currentAnchor != expectedAnchor) {
                lastUndoPostAnchor = null
                return false
            }
        }
        val snapshot = undoManager.popRedo() ?: return false
        val actual = if (snapshot.beforeText.isEmpty()) "" else target.getTextBeforeCursor(snapshot.beforeText.length)
        if (actual != snapshot.beforeText) return false
        lastUndoPostAnchor = null
        return target.replaceText(snapshot.beforeText.length, 0, snapshot.beforeText, snapshot.afterText)
    }

    internal fun commitPendingProfileSnapshot(host: TextInputHost) {
        val snapshot = profileLearningController.consumePending() ?: return
        if (!host.isUserUnlocked()) return
        val prefs = host.currentPrefs
        if (!prefs.smartProfileAutoLearn || !prefs.learningEnabled || prefs.incognitoMode) return
        host.dictionaryStoreOrNull()?.recordLearnedProfileValue(
            fieldType = snapshot.fieldType,
            rawValue = snapshot.text,
            appPackage = if (prefs.perAppLearningEnabled) snapshot.appPackage else null,
            learningEnabled = true,
            incognito = false
        )
    }

    private fun refreshPendingProfileSnapshot(host: TextInputHost, before: String, after: String) {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        if (editor.privateEditor || editor.smartFieldType == SmartFieldType.NONE ||
            !prefs.smartProfileAutoLearn || !prefs.learningEnabled || prefs.incognitoMode
        ) {
            profileLearningController.clear()
            return
        }
        profileLearningController.updateActiveFieldText(
            fieldType = editor.smartFieldType,
            rawText = before + after,
            appPackage = editor.packageName,
            editorGeneration = editor.generation,
            privateEditor = editor.privateEditor,
            autoLearnEnabled = prefs.smartProfileAutoLearn,
            learningEnabled = prefs.learningEnabled,
            incognitoMode = prefs.incognitoMode
        )
    }

    private fun secondaryLocales(prefs: TapwingPrefs): List<String> =
        if (prefs.multilingualPredictions) {
            prefs.enabledLocales.filter { it != prefs.activeLocale }
        } else {
            emptyList()
        }

    internal fun handleKeyPress(host: TextInputHost, target: TextTarget, key: KeySpec, output: String) {
        host.onClearVoiceError()
        if (key.type in PASTE_DISMISS_KEYS) {
            host.onDismissRegularPasteChip()
        }
        if (key.type != KeyActionType.SPACE) {
            lastSpaceTapUptimeMs = 0L
        }
        if (key.type != KeyActionType.BACKSPACE) {
            pendingSwipeWordUndo = null
        }
        val prefs = host.currentPrefs
        when (key.type) {
            KeyActionType.SHIFT -> {
                if (tryCycleSelectedTextCase(host, target)) return
                val res = resolveShiftTap(
                    currentState = host.uiState.shiftState,
                    activatedByAutoCap = shiftActivatedByAutoCap,
                    lastManualTapUptimeMs = lastManualShiftTapUptimeMs,
                    nowUptimeMs = uptimeMsProvider(),
                    lastAutoCapDismissUptimeMs = lastAutoCapDismissUptimeMs
                )
                shiftActivatedByAutoCap = res.activatedByAutoCap
                lastManualShiftTapUptimeMs = res.lastManualTapUptimeMs
                lastAutoCapDismissUptimeMs = res.lastAutoCapDismissUptimeMs
                manualShiftActive = res.nextState == ShiftState.ONCE
                host.updateUiState { it.copy(shiftState = res.nextState) }
            }
            KeyActionType.BACKSPACE -> handleBackspaceKey(host, target)
            KeyActionType.SYMBOLS_TOGGLE -> {
                finishComposing(target)
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                val nextPage = if (host.uiState.layoutPage == KeyboardLayoutPage.LETTERS) {
                    KeyboardLayoutPage.SYMBOLS
                } else {
                    KeyboardLayoutPage.LETTERS
                }
                host.updateUiState { it.copy(layoutPage = nextPage) }
                if (nextPage == KeyboardLayoutPage.LETTERS) {
                    refreshContextAndSuggestions(host, target, force = true)
                }
            }
            KeyActionType.SYMBOLS_EXT_TOGGLE -> {
                finishComposing(target)
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                val nextPage = if (host.uiState.layoutPage == KeyboardLayoutPage.SYMBOLS_EXT) {
                    KeyboardLayoutPage.SYMBOLS
                } else {
                    KeyboardLayoutPage.SYMBOLS_EXT
                }
                host.updateUiState { it.copy(layoutPage = nextPage) }
            }
            KeyActionType.NUMPAD_TOGGLE -> {
                finishComposing(target)
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                val nextPage = if (host.uiState.layoutPage == KeyboardLayoutPage.NUMPAD) {
                    KeyboardLayoutPage.SYMBOLS
                } else {
                    KeyboardLayoutPage.NUMPAD
                }
                host.updateUiState { it.copy(layoutPage = nextPage) }
            }
            KeyActionType.EMOJI_PANEL -> {
                finishComposing(target)
                val before = target.getTextBeforeCursor(40)
                lastWordBeforeEmoji = SuggestionEngine.extractPreviousWord(before)
                host.updateUiState { it.copy(panelMode = KeyboardPanelMode.EMOJI) }
            }
            KeyActionType.LANGUAGE_SWITCH -> {
                finishComposing(target)
                host.onToggleLocale()
            }
            KeyActionType.ENTER -> {
                finishComposing(target)
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.EDIT_BOUNDARY)
                commitPendingProfileSnapshot(host)
                learnCompletedTrailingWord(host, target)
                performEditorEnterAction(host, target)
                refreshContextAndSuggestions(host, target)
            }
            KeyActionType.SPACE -> handleSpaceKey(host, target)
            KeyActionType.COMMA, KeyActionType.PERIOD, KeyActionType.CHAR -> {
                pendingSmartUndoPair = null
                var correction: Pair<String, String>? = null
                var committed = false
                val hasSelection = target.getSelectedText().isNotEmpty()
                val hasTrailingWord = target.getTextAfterCursor(1).firstOrNull()?.let(::isWordChar) == true
                if (output in PUNCTUATION_OUTPUTS) {
                    finishComposing(target)
                    val spaceAnchor = pendingSuggestionSpace
                    val keepFrenchSpace = KeyboardLocales.baseLang(prefs.activeLocale) == "fr" &&
                        output in FRENCH_SPACE_PUNCTUATION
                    val shouldDeletePendingSpace = !hasSelection && !keepFrenchSpace &&
                        spaceAnchor != null && spaceAnchor == target.readUndoAnchor() && spaceAnchor.before.endsWith(" ")
                    pendingSuggestionSpace = null
                    val skipFromPaste = pastedSkipAnchor != null && target.readUndoAnchor() == pastedSkipAnchor
                    pastedSkipAnchor = null
                    target.batchEdit {
                        if (shouldDeletePendingSpace) {
                            target.deleteSurroundingTextInCodePoints(1, 0)
                        }
                        if (!hasSelection && !hasTrailingWord && !skipFromPaste) {
                            val before = target.getTextBeforeCursor(140)
                            val activeCorrection = maybeAutoCorrectTrailingWord(host, target, before)
                            correction = activeCorrection
                            val learningBefore = if (activeCorrection != null) {
                                before.dropLast(activeCorrection.first.length) + activeCorrection.second
                            } else before
                            learnCompletedTrailingWord(host, target, learningBefore)
                        }
                        committed = target.commitText(output, 1)
                    }
                } else {
                    pendingSuggestionSpace = null
                    val useComposing = shouldUseComposing(host.editorSnapshot) && isComposingInputChar(output)
                    if (useComposing && !hasTrailingWord && !hasSelection) {
                        if (composingActive && composingWord.isNotEmpty() &&
                            target.getTextBeforeCursor(composingWord.length) != composingWord.toString()
                        ) {
                            composingWord.clear()
                            composingActive = false
                        }
                        if (!composingActive) {
                            val beforeWord = target.getTextBeforeCursor(64).takeLastWhile(::isWordChar)
                            if (beforeWord.isEmpty()) {
                                composingWord.clear()
                                composingActive = true
                            } else {
                                val start = target.getSelectionStart()
                                if (start != null && start >= beforeWord.length &&
                                    target.setComposingRegion(start - beforeWord.length, start)
                                ) {
                                    composingWord.clear()
                                    composingWord.append(beforeWord)
                                    composingActive = true
                                } else {
                                    finishComposing(target)
                                    composingWord.clear()
                                    composingActive = false
                                    committed = target.commitText(output, 1)
                                }
                            }
                        }
                        if (composingActive) {
                            composingWord.append(output)
                            committed = target.setComposingText(composingWord.toString(), 1)
                            if (!committed) {
                                composingWord.clear()
                                composingActive = false
                                committed = target.commitText(output, 1)
                            }
                        }
                    } else {
                        target.finishComposingText()
                        composingWord.clear()
                        composingActive = false
                        committed = target.commitText(output, 1)
                    }
                }
                val finalCorrection = correction
                if (finalCorrection != null) {
                    recordAutocorrection(host, target, finalCorrection, if (committed) output else "")
                } else {
                    undoManager.dismissBanner()
                }
                if (committed) {
                    if (output in PUNCTUATION_OUTPUTS) {
                        maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.EDIT_BOUNDARY)
                    } else {
                        observeVoiceCommitText(host, target)
                    }
                }
                host.statsStoreOrNull()?.recordKeystroke(
                    output.length,
                    host.editorSnapshot.privateEditor || prefs.incognitoMode
                )
                val nextShift = if (host.uiState.shiftState == ShiftState.ONCE) {
                    manualShiftActive = false
                    ShiftState.OFF
                } else {
                    host.uiState.shiftState
                }
                host.updateUiState {
                    it.copy(
                        proactiveUndo = undoManager.activeBanner(),
                        shiftState = nextShift
                    )
                }
                refreshContextAndSuggestions(host, target)
            }
        }
    }

    internal fun performEditorEnterAction(host: TextInputHost, target: TextTarget) {
        val resolved = host.resolvedImeAction
        if (resolved.insertNewlineDirectly) {
            target.commitText("\n", 1)
            return
        }
        val performed = (resolved.editorActionId != EditorInfo.IME_ACTION_UNSPECIFIED &&
            target.performEditorAction(resolved.editorActionId)) ||
            target.sendDefaultEditorAction(true)
        if (!performed) {
            if (resolved.sendEnterKeyFallback) {
                target.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            } else if (resolved.editorActionId == EditorInfo.IME_ACTION_UNSPECIFIED || resolved.editorActionId == EditorInfo.IME_ACTION_NONE) {
                target.commitText("\n", 1)
            }
        }
    }

    internal fun tryCycleSelectedTextCase(host: TextInputHost, target: TextTarget): Boolean {
        val selected = target.getSelectedText()
        if (selected.isEmpty() || selected.none(Char::isLetter)) return false
        val cycled = SelectedTextCaseCycler.cycle(selected, host.currentPrefs.activeLocale)
        if (cycled == selected) return false
        val selectionStart = target.getSelectionStart()
        var applied = false
        target.batchEdit {
            if (target.commitText(cycled, 1)) {
                applied = true
                if (selectionStart != null) {
                    target.setSelection(selectionStart, selectionStart + cycled.length)
                }
            }
        }
        return applied
    }

    internal fun handleSwipePreview(
        host: TextInputHost,
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        target: TextTarget? = null
    ) {
        val prefs = host.currentPrefs
        val editor = host.editorSnapshot
        if (editor.privateEditor ||
            editor.isPasswordField ||
            editor.isEmailField ||
            !editor.interactiveTypingAllowed ||
            !prefs.glideTypingEnabled
        ) {
            return
        }
        pendingSwipeWordUndo = null
        swipePreviewJob?.cancel()
        val before = target?.getTextBeforeCursor(80).orEmpty()
        val atStart = if (before.isEmpty()) {
            host.uiState.shiftState != ShiftState.OFF
        } else {
            SuggestionEngine.isAtSentenceStart(before, "")
        }
        val (p1, p2) = SuggestionEngine.extractPreviousTwoWords(before)
        val dictSnapshot = host.dictionaryStoreOrNull()?.takeUnless { prefs.incognitoMode }
        val secondarySnapshot = secondaryLocales(prefs)
        val offlinePackSnapshot = host.offlinePack(prefs.activeLocale)
        val appPkg = if (prefs.perAppLearningEnabled) editor.packageName else null
        val gen = suggestionGeneration.incrementAndGet()
        swipePreviewJob = host.scope.launch {
            val candidates = withContext(Dispatchers.Default) {
                SwipeGestureDecoder.decodeSwipe(
                    points = points,
                    keyCenters = keyCenters,
                    locale = prefs.activeLocale,
                    previousWord = p1,
                    dictionaryStore = dictSnapshot,
                    secondaryLocales = secondarySnapshot,
                    atSentenceStart = atStart,
                    offlinePack = offlinePackSnapshot,
                    previousTwoWord = p2.takeIf { it.isNotEmpty() },
                    appPackage = appPkg,
                    blockOffensiveWords = prefs.blockOffensiveWords
                )
            }
            if (suggestionGeneration.get() == gen && candidates.isNotEmpty()) {
                // Cache for the 0 ms finger-up commit (Issue #235): valid only
                // while editor text + locale stay identical and the finger
                // barely moves after this point (see swipePreviewCacheMatches).
                val lastPoint = points.lastOrNull()
                if (lastPoint != null) {
                    lastSwipePreviewCache = CachedSwipePreview(
                        candidates = candidates,
                        lastPoint = lastPoint,
                        beforeText = before,
                        locale = prefs.activeLocale,
                        timestampMs = lastPoint.timestampMs
                    )
                }
                undoManager.dismissBanner()
                host.updateUiState {
                    it.copy(
                        proactiveUndo = null,
                        suggestions = candidates.mapIndexed { idx, word ->
                            SuggestionChip(
                                text = word,
                                isCorrection = idx == 0,
                                isNextWord = false,
                                replaceCharCount = 0
                            )
                        },
                        isTyping = true
                    )
                }
            }
        }
    }

    internal fun handleSwipeWord(host: TextInputHost, target: TextTarget, points: List<SwipePoint>, keyCenters: List<KeyCenter>) {
        val prefs = host.currentPrefs
        val editor = host.editorSnapshot
        if (!editor.interactiveTypingAllowed || !prefs.glideTypingEnabled) return
        swipePreviewJob?.cancel()
        swipePreviewJob = null
        swipeCommitJob?.cancel()
        val commitGen = swipeCommitGeneration.incrementAndGet()
        val suggestionGenAtStart = suggestionGeneration.get()
        finishComposing(target)
        val before = target.getTextBeforeCursor(80)
        val atStart = SuggestionEngine.isAtSentenceStart(before, "")
        val (p1, p2) = SuggestionEngine.extractPreviousTwoWords(before)
        val appPkg = if (prefs.perAppLearningEnabled) editor.packageName else null

        // 0 ms fast path (Issue #235): the live preview already decoded this
        // exact gesture/context and the finger barely moved since. The cache
        // is single-use — consumed whether it matches or not.
        val cache = lastSwipePreviewCache
        lastSwipePreviewCache = null
        if (cache != null && swipePreviewCacheMatches(
                cache = cache,
                fingerUpPoints = points,
                beforeText = before,
                locale = prefs.activeLocale,
                nowUptimeMs = uptimeMsProvider()
            )
        ) {
            commitSwipeWord(
                host = host,
                target = target,
                candidates = cache.candidates,
                before = before,
                p1 = p1,
                p2 = p2,
                atStart = atStart,
                appPkg = appPkg,
                prefs = prefs,
                editor = editor
            )
            return
        }

        // Asynchronous path (Issue #235): decode off the Main thread, then
        // commit on Main. Guards drop stale results so rapid consecutive
        // swipes can never commit out of order: a newer finger-up bumps
        // swipeCommitGeneration (and cancels this job), preview/editor
        // resets bump suggestionGeneration, and any text typed meanwhile is
        // caught by the before-text comparison at commit time.
        val dictSnapshot = host.dictionaryStoreOrNull()?.takeUnless { prefs.incognitoMode }
        val secondarySnapshot = secondaryLocales(prefs)
        val offlinePackSnapshot = host.offlinePack(prefs.activeLocale)
        swipeCommitJob = host.scope.launch {
            val candidates = runCatchingCancellable {
                withContext(swipeDecodeDispatcher) {
                    SwipeGestureDecoder.decodeSwipe(
                        points = points,
                        keyCenters = keyCenters,
                        locale = prefs.activeLocale,
                        previousWord = p1,
                        dictionaryStore = dictSnapshot,
                        secondaryLocales = secondarySnapshot,
                        atSentenceStart = atStart,
                        offlinePack = offlinePackSnapshot,
                        previousTwoWord = p2.takeIf { it.isNotEmpty() },
                        appPackage = appPkg,
                        blockOffensiveWords = prefs.blockOffensiveWords
                    )
                }
            }.getOrDefault(emptyList())
            if (swipeCommitGeneration.get() != commitGen) return@launch
            if (suggestionGeneration.get() != suggestionGenAtStart) return@launch
            if (target.getTextBeforeCursor(80) != before) return@launch
            commitSwipeWord(
                host = host,
                target = target,
                candidates = candidates,
                before = before,
                p1 = p1,
                p2 = p2,
                atStart = atStart,
                appPkg = appPkg,
                prefs = prefs,
                editor = editor
            )
        }
    }

    private fun commitSwipeWord(
        host: TextInputHost,
        target: TextTarget,
        candidates: List<String>,
        before: String,
        p1: String,
        p2: String,
        atStart: Boolean,
        appPkg: String?,
        prefs: TapwingPrefs,
        editor: EditorSessionSnapshot
    ) {
        val top = candidates.firstOrNull() ?: return
        val needsSpace = before.isNotEmpty() && !before.last().isWhitespace()
        val insertion = (if (needsSpace) " " else "") + top + " "
        val selected = target.getSelectedText()
        if (!target.commitText(insertion, 1)) return
        host.statsStoreOrNull()?.recordSwipeWord(top.length, editor.privateEditor || prefs.incognitoMode)
        pendingSuggestionSpace = target.readUndoAnchor()
        pendingSwipeWordUndo = insertion to pendingSuggestionSpace
        pendingSmartUndoPair = null

        if (editor.languageToolsAllowed) {
            host.dictionaryStoreOrNull()?.recordTypedWord(
                word = top,
                previousWord = p1.takeIf { it.isNotEmpty() },
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode,
                previousTwoWord = p2.takeIf { it.isNotEmpty() },
                wasSentenceStart = atStart,
                locale = prefs.activeLocale,
                appPackage = appPkg
            )
        }

        recordEditorUndo(
            host = host,
            target = target,
            beforeText = selected,
            afterText = insertion,
            reason = UndoReason.INSERT,
            label = UndoLabels.format(prefs.activeLocale, UndoLabelKind.UNDO_SWIPE)
        )
        host.updateUiState {
            it.copy(
                proactiveUndo = undoManager.activeBanner(),
                shiftState = if (it.shiftState == ShiftState.ONCE) ShiftState.OFF else it.shiftState
            )
        }

        refreshContextAndSuggestions(host, target)
        if (candidates.size > 1) {
            host.updateUiState {
                it.copy(
                    suggestions = candidates.drop(1).map { alt ->
                        SuggestionChip(
                            text = alt,
                            isCorrection = false,
                            replaceCharCount = top.length + 1
                        )
                    },
                    isTyping = true
                )
            }
        }
    }

    internal fun handleSpaceKey(host: TextInputHost, target: TextTarget) {
        val prefs = host.currentPrefs
        val editor = host.editorSnapshot
        val now = uptimeMsProvider()
        finishComposing(target)
        val before = target.getTextBeforeCursor(140)
        val hasSelection = target.getSelectedText().isNotEmpty()
        val hasTrailingWord = target.getTextAfterCursor(1).firstOrNull()?.let(::isWordChar) == true
        pendingSuggestionSpace = null

        if (editor.languageToolsAllowed && prefs.doubleSpacePeriod && !hasSelection && !hasTrailingWord &&
            lastSpaceTapUptimeMs > 0L && (now - lastSpaceTapUptimeMs) <= doubleSpaceWindowMs &&
            before.endsWith(" ") && before.length >= 2 &&
            (before[before.length - 2].isLetterOrDigit() || before[before.length - 2] in DOUBLE_SPACE_CLOSERS) &&
            target.replaceText(1, 0, " ", ". ")
        ) {
            lastSpaceTapUptimeMs = 0L
            pendingSmartUndoPair = " " to ". "
            markSelfSelectionEdit(target)
            recordEditorUndo(host, target, "  ", ". ", UndoReason.AUTOCORRECT, host.defaultUndoLabel())
            refreshContextAndSuggestions(host, target)
            return
        }

        lastSpaceTapUptimeMs = now
        val skipFromPaste = pastedSkipAnchor != null && target.readUndoAnchor() == pastedSkipAnchor
        pastedSkipAnchor = null
        var correctedPair: Pair<String, String>? = null
        var committed = false
        target.batchEdit {
            if (!hasSelection && !hasTrailingWord && !skipFromPaste) {
                val activeCorrection = maybeAutoCorrectTrailingWord(host, target, before)
                correctedPair = activeCorrection
                val learningBefore = if (activeCorrection != null) {
                    before.dropLast(activeCorrection.first.length) + activeCorrection.second
                } else before
                learnCompletedTrailingWord(host, target, learningBefore)
            }
            committed = target.commitText(" ", 1)
        }
        if (committed) {
            markSelfSelectionEdit(target)
            maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.EDIT_BOUNDARY)
        }
        if (committed && SmartLayoutBehavior.shouldAutoReturnToLettersAfterSpace(host.uiState.layoutPage, before)) {
            host.updateUiState { it.copy(layoutPage = KeyboardLayoutPage.LETTERS) }
        }
        val finalCorrected = correctedPair
        if (finalCorrected != null) {
            recordAutocorrection(host, target, finalCorrected, if (committed) " " else "")
            pendingSmartUndoPair = finalCorrected.takeIf { committed }
        } else {
            pendingSmartUndoPair = null
            undoManager.notifyUnrelatedTyping()
            host.updateUiState { it.copy(proactiveUndo = undoManager.activeBanner()) }
        }
        refreshContextAndSuggestions(host, target)
    }

    private fun recordAutocorrection(
        host: TextInputHost,
        target: TextTarget,
        correction: Pair<String, String>,
        delimiter: String
    ) {
        val (original, corrected) = correction
        recordEditorUndo(
            host = host,
            target = target,
            beforeText = original + delimiter,
            afterText = corrected + delimiter,
            reason = UndoReason.AUTOCORRECT,
            label = UndoLabels.format(host.currentPrefs.activeLocale, UndoLabelKind.UNDO_AUTOCORRECT, detail = original),
            originalCorrectionWord = original
        )
    }

    private fun learnCompletedTrailingWord(
        host: TextInputHost,
        target: TextTarget,
        preFetchedBefore: String? = null
    ) {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        if (editor.privateEditor || !editor.languageToolsAllowed) {
            clearDeletedWordTracking()
            return
        }
        if (!prefs.learningEnabled || prefs.incognitoMode) {
            clearDeletedWordTracking()
            return
        }
        val before = preFetchedBefore ?: target.getTextBeforeCursor(140)
        if (CandidateRanker.shouldSkipTrailingToken(before)) {
            clearDeletedWordTracking()
            return
        }
        val trailing = SuggestionEngine.extractTrailingWord(before)
        if (trailing.isEmpty()) {
            clearDeletedWordTracking()
            return
        }

        val prefixBeforeTrailing = before.dropLast(trailing.length)
        val atSentenceStart = SuggestionEngine.isAtSentenceStart(prefixBeforeTrailing, "")
        val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeTrailing)
        val dict = host.dictionaryStoreOrNull()
        val detectedLocale = SuggestionEngine.detectSentenceLocale(
            primaryLocale = prefs.activeLocale,
            secondaryLocales = secondaryLocales(prefs),
            prevWord = prev1,
            prevTwoWord = prev2,
            currentWord = trailing,
            dictionaryStore = dict
        )
        host.statsStoreOrNull()?.recordWordCompleted(editor.privateEditor || prefs.incognitoMode)
        dict?.recordTypedWord(
            word = trailing,
            previousWord = prev1.takeIf { it.isNotEmpty() },
            learningEnabled = prefs.learningEnabled,
            incognito = prefs.incognitoMode,
            previousTwoWord = prev2.takeIf { it.isNotEmpty() },
            wasSentenceStart = atSentenceStart,
            locale = detectedLocale,
            appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null
        )

        // Check if the user just backspaced/deleted a word and retyped a near-spelling replacement
        maybeLearnFromManualWordReplacement(
            host = host,
            dict = dict,
            prefixBeforeReplacement = prefixBeforeTrailing,
            replacementWord = trailing,
            detectedLocale = detectedLocale
        )
    }

    private fun maybeLearnFromManualWordReplacement(
        host: TextInputHost,
        dict: AdaptiveDictionaryStore?,
        prefixBeforeReplacement: String,
        replacementWord: String,
        detectedLocale: String
    ) {
        val deleted = pendingDeletedWord
        val wasVoice = pendingDeletedWordWasVoice
        val expectedContext = pendingDeletedContextBefore
        clearDeletedWordTracking()
        if (dict == null || deleted == null) return
        if (expectedContext.isNotEmpty() && !prefixBeforeReplacement.endsWith(expectedContext)) return
        val prefs = host.currentPrefs
        if (!prefs.learningEnabled || prefs.incognitoMode || host.editorSnapshot.privateEditor) return
        if (!isPlausibleSpellingReplacement(deleted, replacementWord)) return

        if (wasVoice) {
            dict.recordVoiceCorrection(
                heardWord = deleted,
                correctedWord = replacementWord,
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode
            )
        } else {
            // Only learn manual typing typo -> replacement if the deleted word is not already a standard dictionary word
            val isStandardDeleted = LanguageVocabularies.containsStandardWord(deleted, detectedLocale) ||
                host.offlinePack(detectedLocale)?.contains(deleted) == true ||
                (KeyboardLocales.baseLang(detectedLocale) == "de" &&
                    SuggestionEngine.isLikelyValidGermanCompoundOrInflection(
                        deleted.lowercase(),
                        LanguageVocabularies.indexFor(detectedLocale),
                        host.offlinePack(detectedLocale),
                        dict
                    ))
            if (!isStandardDeleted) {
                dict.recordChosenCorrection(
                    mistypedWord = deleted,
                    chosenWord = replacementWord,
                    learningEnabled = prefs.learningEnabled,
                    incognito = prefs.incognitoMode
                )
            }
        }
    }

    internal fun isPlausibleSpellingReplacement(deleted: String, replacement: String): Boolean {
        val a = deleted.trim()
        val b = replacement.trim()
        if (a.length < 3 || b.length < 3) return false
        if (a == b) return false
        if (a.any { !it.isLetter() && it !in "'’-" } || b.any { !it.isLetter() && it !in "'’-" }) return false
        val al = a.lowercase()
        val bl = b.lowercase()
        // Pure case correction (e.g. "maier" -> "Maier" or "tapwing" -> "Tapwing") is valid!
        if (al == bl) return true
        if (abs(al.length - bl.length) > 2) return false
        val dist = SuggestionEngine.damerauLevenshtein(al, bl)
        val maxDist = if (minOf(al.length, bl.length) >= 5) 2 else 1
        if (dist !in 1..maxDist) return false
        // Guard against completely unrelated short words (require matching first letter or edit dist == 1)
        if (dist > 1 && al[0] != bl[0]) return false
        return true
    }

    private fun noteDeletedWordCandidate(
        host: TextInputHost,
        word: String,
        contextBeforeWord: String
    ) {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        if (editor.privateEditor || !editor.languageToolsAllowed || !prefs.learningEnabled || prefs.incognitoMode) {
            clearDeletedWordTracking()
            return
        }
        val clean = word.trim()
        if (clean.length < 3 || clean.any { !it.isLetter() && it !in "'’-" }) return
        pendingDeletedWord = clean
        pendingDeletedWordWasVoice = clean.lowercase() in host.lastVoiceInsertedWords()
        pendingDeletedContextBefore = contextBeforeWord.takeLast(24)
    }

    private fun maybeAutoCorrectTrailingWord(
        host: TextInputHost,
        target: TextTarget,
        preFetchedBefore: String? = null
    ): Pair<String, String>? {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        if (editor.privateEditor ||
            editor.isPasswordField ||
            editor.isEmailField ||
            !editor.interactiveTypingAllowed ||
            !prefs.autoCorrect
        ) {
            return null
        }
        val before = preFetchedBefore ?: target.getTextBeforeCursor(96)
        if (editor.isUrlField || editor.isEmailField) return null
        if (CandidateRanker.shouldSkipTrailingToken(before)) return null
        val trailing = SuggestionEngine.extractTrailingWord(before)
        if (trailing.isBlank()) return null

        val prefixBeforeTrailing = before.dropLast(trailing.length)
        val atStart = SuggestionEngine.isAtSentenceStart(before, trailing)
        val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeTrailing)
        val secondary = secondaryLocales(prefs)
        val secondaryPacks = buildMap<String, LoadedDictionaryPack> {
            for (sec in secondary) {
                host.offlinePack(sec)?.let { pack ->
                    put(KeyboardLocales.baseLang(sec), pack)
                }
            }
        }
        val staticNgramTableSnapshot = staticNgramTableProvider?.invoke(prefs.activeLocale)
        val correction = SuggestionEngine.autoCorrectionFor(
            word = trailing,
            locale = prefs.activeLocale,
            dictionaryStore = host.dictionaryStoreOrNull()?.takeUnless { prefs.incognitoMode },
            atSentenceStart = atStart,
            secondaryLocales = secondary,
            offlinePack = host.offlinePack(prefs.activeLocale),
            previousWord = prev1.takeIf { it.isNotEmpty() },
            previousTwoWord = prev2.takeIf { it.isNotEmpty() },
            appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null,
            secondaryOfflinePacks = secondaryPacks,
            blockOffensiveWords = prefs.blockOffensiveWords,
            bavarianEnabled = prefs.bavarianTypingEnabled,
            staticNgramTable = staticNgramTableSnapshot
        )
        if (correction != null && correction != trailing &&
            (trailing.lowercase() to correction.lowercase()) !in sessionRejectedCorrections &&
            target.getSelectedText().isEmpty() &&
            target.replaceText(trailing.length, 0, trailing, correction)
        ) {
            host.statsStoreOrNull()?.recordAutocorrect(prefs.incognitoMode)
            lastAutoLearnedCorrection = AutoLearnedRecord(
                targetWord = correction,
                previousWord = prev1.takeIf { it.isNotEmpty() },
                previousTwoWord = prev2.takeIf { it.isNotEmpty() },
                appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null
            )
            return trailing to correction
        }
        return null
    }

    internal fun handleBackspaceKey(host: TextInputHost, target: TextTarget) {
        pendingSuggestionSpace = null
        lastSpaceTapUptimeMs = 0L
        val prefs = host.currentPrefs
        val selected = target.getSelectedText()
        if (selected.isNotEmpty()) {
            val ctxBeforeSelection = target.getTextBeforeCursor(32)
            finishComposing(target)
            pendingSmartUndoPair = null
            if (target.commitText("", 1)) {
                val trimmedSel = selected.trim()
                if (trimmedSel.isNotEmpty() && !trimmedSel.any(Char::isWhitespace)) {
                    noteDeletedWordCandidate(host, trimmedSel, ctxBeforeSelection)
                } else {
                    clearDeletedWordTracking()
                }
                recordVoiceCommitManualEdit(host, target)
                recordEditorUndo(
                    host = host,
                    target = target,
                    beforeText = selected,
                    afterText = "",
                    reason = UndoReason.BULK_DELETE,
                    label = UndoLabels.format(prefs.activeLocale, UndoLabelKind.RESTORE_SELECTION)
                )
            }
            refreshContextAndSuggestions(host, target)
            return
        }

        if (composingActive && composingWord.isNotEmpty()) {
            if (target.getTextBeforeCursor(composingWord.length) == composingWord.toString()) {
                pendingSmartUndoPair = null
                val graphemeLen = lastGraphemeClusterLength(composingWord.toString()).coerceAtLeast(1)
                val deletedPart = composingWord.substring((composingWord.length - graphemeLen).coerceAtLeast(0))
                if (activeDeleteBuffer.isEmpty() && composingWord.length >= 3) {
                    val beforeAll = target.getTextBeforeCursor(composingWord.length + 24)
                    val ctxBefore = beforeAll.dropLast(composingWord.length)
                    noteDeletedWordCandidate(host, composingWord.toString(), ctxBefore)
                }
                activeDeleteBuffer.insert(0, deletedPart)
                composingWord.delete((composingWord.length - graphemeLen).coerceAtLeast(0), composingWord.length)
                if (composingWord.isNotEmpty()) {
                    target.setComposingText(composingWord.toString(), 1)
                } else {
                    composingActive = false
                    target.setComposingText("", 1)
                    target.finishComposingText()
                }
                recordVoiceCommitManualEdit(host, target)
                refreshContextAndSuggestions(host, target)
                return
            } else {
                finishComposing(target)
            }
        }

        finishComposing(target)
        val swipeUndo = pendingSwipeWordUndo
        pendingSwipeWordUndo = null
        if (swipeUndo != null &&
            swipeUndo.second != null &&
            target.readUndoAnchor() == swipeUndo.second &&
            target.getTextBeforeCursor(swipeUndo.first.length) == swipeUndo.first &&
            target.replaceText(swipeUndo.first.length, 0, swipeUndo.first, "")
        ) {
            pendingSmartUndoPair = null
            recordEditorUndo(
                host = host,
                target = target,
                beforeText = swipeUndo.first,
                afterText = "",
                reason = UndoReason.BULK_DELETE,
                label = UndoLabels.format(prefs.activeLocale, UndoLabelKind.RESTORE_SWIPED_WORD)
            )
            refreshContextAndSuggestions(host, target)
            return
        }
        if (prefs.smartBackspaceUndo && performUndoWithSideEffects(host, target, smartBackspace = true)) return
        pendingSmartUndoPair = null

        // Capture the grapheme about to be deleted *before* deleting, so the
        // "Rückgängig machen" chip (Issue #139) can restore exactly that char
        // at the cursor position, even mid-word.
        val tailBeforeDelete = trimLeadingPartialGrapheme(target.getTextBeforeCursor(64))
        val deletedGrapheme = if (tailBeforeDelete.isEmpty()) {
            ""
        } else {
            tailBeforeDelete.takeLast(lastGraphemeClusterLength(tailBeforeDelete).coerceAtLeast(1))
        }
        val trailingWordBeforeDelete = SuggestionEngine.extractTrailingWord(tailBeforeDelete)
        val deleted = if (deletedGrapheme.isNotEmpty()) {
            target.deleteBeforeText(deletedGrapheme)
        } else if (target.getSelectionStart() == 0) {
            false
        } else if (target.deleteLastGrapheme()) {
            true
        } else {
            // Avoid blind KEYCODE_DEL at offset 0 or on unreadable editors where selection start is known 0
            val sel = target.getSelectionStart()
            if (sel != null && sel == 0) {
                false
            } else {
                val now = uptimeMsProvider()
                target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0, 0, -1, 0, SOFT_KEY_FLAGS)) &&
                    target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0, 0, -1, 0, SOFT_KEY_FLAGS))
            }
        }
        if (deleted && deletedGrapheme.isNotEmpty()) {
            if (deletedGrapheme.all { it.isLetter() || it in "'’-" }) {
                if (activeDeleteBuffer.isEmpty() && trailingWordBeforeDelete.length >= 3) {
                    val ctxBefore = tailBeforeDelete.dropLast(trailingWordBeforeDelete.length)
                    noteDeletedWordCandidate(host, trailingWordBeforeDelete, ctxBefore)
                }
                activeDeleteBuffer.insert(0, deletedGrapheme)
            } else if (deletedGrapheme.all(Char::isWhitespace)) {
                activeDeleteBuffer.clear()
            }
            // Same label/banner mechanism as other edits; tapping the chip
            // restores the deleted grapheme via performUndoWithSideEffects().
            recordVoiceCommitManualEdit(host, target)
            recordEditorUndo(
                host = host,
                target = target,
                beforeText = deletedGrapheme,
                afterText = "",
                reason = UndoReason.BULK_DELETE,
                label = host.defaultUndoLabel()
            )
        }
        refreshContextAndSuggestions(host, target)
    }

    /**
     * Rapid hold-repeat Backspace deletes one grapheme at a time and coalesces all deleted
     * graphemes into [pendingSwipeDeletedChunks] so releasing Backspace creates a single Undo
     * banner instead of spamming 15+ individual single-char snapshots.
     */
    internal fun handleHoldBackspaceChar(host: TextInputHost, target: TextTarget): Boolean {
        pendingSuggestionSpace = null
        lastSpaceTapUptimeMs = 0L
        pendingSmartUndoPair = null
        val selected = target.getSelectedText()
        if (selected.isNotEmpty()) {
            finishComposing(target)
            if (target.commitText("", 1)) {
                recordEditorUndo(
                    host = host,
                    target = target,
                    beforeText = selected,
                    afterText = "",
                    reason = UndoReason.BULK_DELETE,
                    label = UndoLabels.format(host.currentPrefs.activeLocale, UndoLabelKind.RESTORE_SELECTION)
                )
                refreshContextAndSuggestions(host, target)
                return true
            }
            return false
        }
        finishComposing(target)
        val tailBeforeDelete = trimLeadingPartialGrapheme(target.getTextBeforeCursor(64))
        if (tailBeforeDelete.isEmpty() && target.getSelectionStart() == 0) {
            return false
        }
        val deletedGrapheme = if (tailBeforeDelete.isEmpty()) {
            ""
        } else {
            tailBeforeDelete.takeLast(lastGraphemeClusterLength(tailBeforeDelete).coerceAtLeast(1))
        }
        val deleted = if (deletedGrapheme.isNotEmpty()) {
            target.deleteBeforeText(deletedGrapheme)
        } else if (target.deleteLastGrapheme()) {
            true
        } else {
            false
        }
        if (deleted && deletedGrapheme.isNotEmpty()) {
            pendingSwipeDeletedChunks.add(0, deletedGrapheme)
            pendingHoldCharCount++
        }
        return deleted
    }

    /**
     * Gboard-style live-selection swipe-backspace:
     * - [deltaWords] < 0 extends the editor selection one word to the left.
     * - [deltaWords] > 0 shrinks the editor selection one word back to the right (can cancel cleanly).
     * Falls back to immediate word deletion on editors where [TextTarget.getSelectionStart] is unavailable.
     */
    internal fun adjustBackspaceSwipeSelection(target: TextTarget, deltaWords: Int) {
        if (deltaWords == 0) return
        finishComposing(target)
        pendingSmartUndoPair = null
        pendingSwipeWordUndo = null
        pendingSuggestionSpace = null
        lastSpaceTapUptimeMs = 0L

        if (swipeSelectionUsedFallback) {
            if (deltaWords < 0) deletePreviousWordStep(target)
            return
        }

        if (swipeSelectionAnchorEnd < 0) {
            if (deltaWords > 0) return
            val cursorPos = target.getSelectionStart()
            if (cursorPos == null || target.getSelectedText().isNotEmpty()) {
                swipeSelectionUsedFallback = true
                deletePreviousWordStep(target)
                return
            }
            swipeSelectionAnchorEnd = cursorPos
            swipeSelectionStarts.clear()
        }

        if (deltaWords < 0) {
            val currentStart = swipeSelectionStarts.lastOrNull() ?: swipeSelectionAnchorEnd
            if (currentStart <= 0) return
            val before = target.getTextBeforeCursor(minOf(60, currentStart))
            val slice = findWordDeleteSlice(before) ?: return
            val nextStart = (currentStart - slice.length).coerceAtLeast(0)
            if (nextStart == currentStart) return
            if (target.setSelection(nextStart, swipeSelectionAnchorEnd)) {
                swipeSelectionStarts.add(nextStart)
            } else {
                // Editor rejected setSelection -> gracefully fall back to direct word deletion
                swipeSelectionAnchorEnd = -1
                swipeSelectionStarts.clear()
                swipeSelectionUsedFallback = true
                deletePreviousWordStep(target)
            }
        } else {
            if (swipeSelectionStarts.isEmpty()) return
            val nextStart = if (swipeSelectionStarts.size >= 2) {
                swipeSelectionStarts[swipeSelectionStarts.lastIndex - 1]
            } else {
                swipeSelectionAnchorEnd
            }
            if (target.setSelection(nextStart, swipeSelectionAnchorEnd)) {
                swipeSelectionStarts.removeAt(swipeSelectionStarts.lastIndex)
            }
        }
    }

    /**
     * Cancels an active live-selection swipe-backspace without deleting highlighted text,
     * collapsing the selection back to the original cursor position.
     */
    internal fun cancelBackspaceSwipeSelection(host: TextInputHost, target: TextTarget?) {
        val anchor = swipeSelectionAnchorEnd
        val hadSelection = swipeSelectionStarts.isNotEmpty()
        swipeSelectionAnchorEnd = -1
        swipeSelectionStarts.clear()
        swipeSelectionUsedFallback = false
        if (hadSelection && anchor >= 0 && target != null) {
            target.setSelection(anchor, anchor)
        }
        if (pendingSwipeDeletedChunks.isNotEmpty()) {
            finishBackspaceSwipe(host, target ?: return)
        }
    }

    internal fun commitBackspaceSwipeSelection(host: TextInputHost, target: TextTarget) {
        if (swipeSelectionUsedFallback) {
            swipeSelectionUsedFallback = false
            finishBackspaceSwipe(host, target)
            return
        }
        val wordCount = swipeSelectionStarts.size
        swipeSelectionAnchorEnd = -1
        swipeSelectionStarts.clear()
        if (wordCount == 0) {
            refreshContextAndSuggestions(host, target, force = true)
            return
        }
        val selected = target.getSelectedText()
        if (selected.isEmpty()) {
            refreshContextAndSuggestions(host, target, force = true)
            return
        }
        val ctxBefore = target.getTextBeforeCursor(24)
        if (target.commitText("", 1)) {
            val activeLocale = host.currentPrefs.activeLocale
            val isPrivate = host.editorSnapshot.privateEditor || host.currentPrefs.incognitoMode
            val trimmed = selected.trim()
            if (!isPrivate && wordCount == 1 && trimmed.isNotEmpty() && !trimmed.any(Char::isWhitespace)) {
                noteDeletedWordCandidate(host, trimmed, ctxBefore)
            }
            recordVoiceCommitManualEdit(host, target)
            val label = UndoLabels.format(activeLocale, UndoLabelKind.RESTORE_WORDS, count = wordCount)
            recordEditorUndo(
                host = host,
                target = target,
                beforeText = selected,
                afterText = "",
                reason = UndoReason.BULK_DELETE,
                label = label
            )
        }
        refreshContextAndSuggestions(host, target, force = true)
    }

    internal fun finishBackspaceSwipe(host: TextInputHost, target: TextTarget) {
        if (pendingSwipeDeletedChunks.isEmpty()) return
        val singleDeleted = if (pendingSwipeDeletedChunks.size == 1) pendingSwipeDeletedChunks.first().trim() else null
        val ctxBeforeSwipe = if (singleDeleted != null) target.getTextBeforeCursor(24) else ""
        val activeLocale = host.currentPrefs.activeLocale
        val isPrivate = host.editorSnapshot.privateEditor || host.currentPrefs.incognitoMode
        val banner = finishWordDeleteUndo(target, privateEditor = isPrivate, locale = activeLocale)
        if (!isPrivate && singleDeleted != null && !singleDeleted.any(Char::isWhitespace)) {
            noteDeletedWordCandidate(host, singleDeleted, ctxBeforeSwipe)
        }
        recordVoiceCommitManualEdit(host, target)
        host.updateUiState {
            it.copy(proactiveUndo = if (isPrivate) null else (banner ?: undoManager.activeBanner()))
        }
        refreshContextAndSuggestions(host, target, force = true)
    }

    internal fun deletePreviousWordWithUndo(host: TextInputHost, target: TextTarget) {
        deletePreviousWordStep(target)
        finishBackspaceSwipe(host, target)
    }

    internal fun moveCursor2D(
        target: TextTarget,
        dx: Int,
        @Suppress("UNUSED_PARAMETER") dy: Int,
        locale: String = "en"
    ) {
        moveCursorLogical(target, RtlBehavior.cursorDeltaForSwipe(locale, dx))
    }

    private fun moveCursorLogical(target: TextTarget, dx: Int) {
        if (dx == 0) return
        finishComposing(target)
        pendingSmartUndoPair = null
        pendingSwipeWordUndo = null
        pendingSuggestionSpace = null
        lastSpaceTapUptimeMs = 0L

        // Prefer direct setSelection() when surrounding cursor offsets are available so Compose,
        // Chrome WebView, and rich editors move reliably without dropped DPAD key events.
        val selStart = target.getSelectionStart()
        if (selStart != null && target.getSelectedText().isEmpty()) {
            var remainingSteps = abs(dx)
            var utf16Delta = 0
            if (dx > 0) {
                val after = target.getTextAfterCursor(maxOf(64, abs(dx) * 16))
                var pos = 0
                while (remainingSteps > 0 && pos < after.length) {
                    val stepLen = firstGraphemeClusterLength(after.substring(pos))
                    pos += stepLen
                    remainingSteps--
                }
                utf16Delta = pos
            } else {
                val before = trimLeadingPartialGrapheme(target.getTextBeforeCursor(maxOf(64, abs(dx) * 16)))
                var pos = before.length
                while (remainingSteps > 0 && pos > 0) {
                    val stepLen = lastGraphemeClusterLength(before.substring(0, pos))
                    pos -= stepLen
                    remainingSteps--
                }
                utf16Delta = pos - before.length
            }
            if (utf16Delta != 0) {
                val newPos = (selStart + utf16Delta).coerceAtLeast(0)
                if (target.setSelection(newPos, newPos)) {
                    return
                }
            } else if (dx < 0 && selStart == 0) {
                return
            } else if (dx > 0 && target.getTextAfterCursor(1).isEmpty()) {
                return
            }
        }

        val hCode = if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(abs(dx)) {
            val now = uptimeMsProvider()
            target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, hCode, 0, 0, -1, 0, SOFT_KEY_FLAGS))
            target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, hCode, 0, 0, -1, 0, SOFT_KEY_FLAGS))
        }
    }

    internal fun performTextEditAction(host: TextInputHost, target: TextTarget, action: TextEditAction) {
        finishComposing(target)
        val selecting = host.uiState.textEditSelectionActive
        val metaShift = if (selecting) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
        fun sendNav(code: Int, meta: Int = metaShift) {
            val now = uptimeMsProvider()
            if (selecting) {
                target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta, -1, 0, SOFT_KEY_FLAGS))
            }
            target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta, -1, 0, SOFT_KEY_FLAGS))
            target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta, -1, 0, SOFT_KEY_FLAGS))
            if (selecting) {
                target.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0, -1, 0, SOFT_KEY_FLAGS))
            }
        }

        when (action) {
            TextEditAction.LEFT -> sendNav(KeyEvent.KEYCODE_DPAD_LEFT)
            TextEditAction.RIGHT -> sendNav(KeyEvent.KEYCODE_DPAD_RIGHT)
            TextEditAction.UP -> sendNav(KeyEvent.KEYCODE_DPAD_UP)
            TextEditAction.DOWN -> sendNav(KeyEvent.KEYCODE_DPAD_DOWN)
            TextEditAction.LINE_START -> sendNav(KeyEvent.KEYCODE_MOVE_HOME)
            TextEditAction.LINE_END -> sendNav(KeyEvent.KEYCODE_MOVE_END)
            TextEditAction.SELECT_ALL -> target.performContextMenuAction(android.R.id.selectAll)
            TextEditAction.COPY -> target.performContextMenuAction(android.R.id.copy)
            TextEditAction.CUT -> target.performContextMenuAction(android.R.id.cut)
            TextEditAction.PASTE -> {
                target.performContextMenuAction(android.R.id.paste)
                pastedSkipAnchor = target.readUndoAnchor()
                profileLearningController.clear()
            }
            TextEditAction.REDO -> performRedoWithSideEffects(host, target)
        }
        refreshContextAndSuggestions(host, target)
    }

    internal fun performRedoWithSideEffects(host: TextInputHost, target: TextTarget?): Boolean {
        if (host.editorSnapshot.privateEditor || target == null) return false
        val redone = performRedo(target, privateEditor = host.editorSnapshot.privateEditor) ||
            target.performContextMenuAction(android.R.id.redo)
        if (redone) {
            host.updateUiState { it.copy(proactiveUndo = undoManager.activeBanner()) }
            refreshContextAndSuggestions(host, target)
        }
        return redone
    }

    internal fun applySuggestionChip(host: TextInputHost, target: TextTarget, chip: SuggestionChip) {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        if (editor.privateEditor || chip !in host.uiState.suggestions) return
        if (target.getSelectedText().isNotEmpty()) return
        finishComposing(target)
        pendingSmartUndoPair = null
        pendingSwipeWordUndo = null
        val fullBefore = target.getTextBeforeCursor(160)
        val fullAfter = target.getTextAfterCursor(32)
        val before = if (chip.replaceCharCount > 0) {
            if (fullBefore.length < chip.replaceCharCount) return
            fullBefore.takeLast(chip.replaceCharCount)
        } else ""
        if (before.length != chip.replaceCharCount) return
        val afterWord = if (chip.replaceCharCount > 0 && !chip.isEmoji && !chip.isMath && !chip.isGrammarFix) {
            fullAfter.takeWhile { it.isLetterOrDigit() || it == '\'' || it == '-' || it == '_' }
        } else ""
        val remainingAfter = fullAfter.drop(afterWord.length)
        val nextCharSuppressesSpace = remainingAfter.firstOrNull()?.let { ch ->
            ch.isWhitespace() || ch.toString() in PUNCTUATION_OUTPUTS
        } == true
        val contextBefore = if (editor.languageToolsAllowed) {
            fullBefore.dropLast(before.length)
        } else ""
        val shouldAppendSpace = chip.appendSpace && !chip.isEmoji && !chip.isMath && !nextCharSuppressesSpace
        val insertion = if (shouldAppendSpace) "${chip.text} " else chip.text
        val originalReplaced = before + afterWord
        if (!target.replaceText(before.length, afterWord.length, originalReplaced, insertion)) return

        pendingSuggestionSpace = if (insertion.endsWith(" ") && !chip.isEmoji && !chip.isMath) target.readUndoAnchor() else null
        val saved = (chip.text.length - originalReplaced.length).coerceAtLeast(0)
        val stats = host.statsStoreOrNull()
        if (chip.isShortcut) {
            stats?.recordSnippetInserted(chip.text.length, editor.privateEditor || prefs.incognitoMode)
        } else if (!chip.isEmoji && !chip.isMath) {
            stats?.recordSuggestionAccepted(saved, editor.privateEditor || prefs.incognitoMode)
        }

        val dict = host.dictionaryStoreOrNull()
        if (chip.isSmartFill && chip.smartFieldType != null) {
            dict?.recordProfileSelection(
                fieldType = chip.smartFieldType,
                value = chip.text,
                appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null,
                learningEnabled = prefs.learningEnabled && prefs.smartProfileAutoLearn,
                incognito = prefs.incognitoMode
            )
        } else if (editor.languageToolsAllowed && !chip.isEmoji && !chip.isMath && !chip.isShortcut && !chip.isGrammarFix) {
            val cleanWord = chip.text.trim()
            val atStart = SuggestionEngine.isAtSentenceStart(contextBefore, "")
            val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(contextBefore)
            val detectedLocale = SuggestionEngine.detectSentenceLocale(
                primaryLocale = prefs.activeLocale,
                secondaryLocales = secondaryLocales(prefs),
                prevWord = prev1,
                prevTwoWord = prev2,
                currentWord = cleanWord,
                dictionaryStore = dict
            )
            dict?.recordTypedWord(
                word = cleanWord,
                previousWord = prev1.takeIf { it.isNotEmpty() },
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode,
                previousTwoWord = prev2.takeIf { it.isNotEmpty() },
                wasSentenceStart = atStart,
                locale = detectedLocale,
                appPackage = if (prefs.perAppLearningEnabled) editor.packageName else null
            )
            maybeLearnFromManualWordReplacement(
                host = host,
                dict = dict,
                prefixBeforeReplacement = contextBefore,
                replacementWord = cleanWord,
                detectedLocale = detectedLocale
            )
        }

        if (editor.languageToolsAllowed && before.isNotEmpty() && chip.isCorrection) {
            dict?.recordChosenCorrection(
                mistypedWord = before,
                chosenWord = chip.text,
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode
            )
            if (before.lowercase() in host.lastVoiceInsertedWords()) {
                dict?.recordVoiceCorrection(
                    heardWord = before,
                    correctedWord = chip.text,
                    learningEnabled = prefs.learningEnabled,
                    incognito = prefs.incognitoMode
                )
            }
        }

        if (before.isNotEmpty()) {
            recordVoiceCommitManualEdit(host, target)
            maybeEmitVoiceCommitDiff(host, target, VoiceCommitDiffReason.MANUAL_EDIT)
        }
        recordEditorUndo(
            host = host,
            target = target,
            beforeText = originalReplaced,
            afterText = insertion,
            reason = if (chip.isCorrection) UndoReason.AUTOCORRECT else UndoReason.INSERT,
            label = UndoLabels.format(prefs.activeLocale, UndoLabelKind.UNDO_SUGGESTION)
        )
        refreshContextAndSuggestions(host, target)
    }

    internal fun recordEditorUndo(
        host: TextInputHost,
        target: TextTarget,
        beforeText: String,
        afterText: String,
        reason: UndoReason,
        label: String,
        originalCorrectionWord: String? = null
    ) {
        if (host.editorSnapshot.privateEditor || host.currentPrefs.incognitoMode) {
            voiceCommitDiffTracker.clear()
            lastVoiceDiffLearningAllowed = false
            return
        }
        if (reason == UndoReason.VOICE_INSERT) {
            captureVoiceCommitSnapshot(host, target, afterText)
        }
        val anchor = target.readUndoAnchor() ?: return
        if (anchor.selected.isNotEmpty()) return
        undoManager.record(
            beforeText,
            afterText,
            reason,
            label,
            anchor = anchor,
            originalCorrectionWord = originalCorrectionWord
        )
        host.updateUiState { it.copy(proactiveUndo = undoManager.activeBanner()) }
    }

    /**
     * Attaches the raw dictation transcript to the just-recorded voice undo
     * snapshot so the strip can offer the 1-tap raw-text swap. Privacy: the
     * undo snapshot itself is already blocked in private/incognito editors.
     */
    internal fun attachRawTranscript(host: TextInputHost, rawTranscript: String) {
        if (undoManager.attachRawTranscript(rawTranscript)) {
            host.updateUiState { it.copy(proactiveUndo = undoManager.activeBanner()) }
        }
    }

    internal fun performUndoWithSideEffects(
        host: TextInputHost,
        target: TextTarget?,
        smartBackspace: Boolean = false,
        allowHostUndo: Boolean = false
    ): Boolean {
        val editor = host.editorSnapshot
        if (editor.privateEditor || (smartBackspace && pendingSmartUndoPair == null)) return false
        if (target == null) return false
        val snapshot = if (undoManager.canUndo()) target.readUndoAnchor()?.let(undoManager::matchingUndo) else null
        if (snapshot == null) {
            if (smartBackspace) {
                val pair = pendingSmartUndoPair ?: return false
                val expectedAfter = pair.second + " "
                val actualAfter = target.getTextBeforeCursor(expectedAfter.length)
                if (actualAfter != expectedAfter) return false
                if (!target.replaceText(expectedAfter.length, 0, expectedAfter, pair.first)) return false
                sessionRejectedCorrections += (pair.first.lowercase() to pair.second.lowercase())
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                lastSpaceTapUptimeMs = 0L
                refreshContextAndSuggestions(host, target)
                return true
            }
            undoManager.dismissBanner()
            host.updateUiState { it.copy(proactiveUndo = null) }
            val undone = allowHostUndo && target.performContextMenuAction(android.R.id.undo)
            if (undone) refreshContextAndSuggestions(host, target)
            return undone
        }
        if (smartBackspace && (snapshot.reason != UndoReason.AUTOCORRECT ||
                pendingSmartUndoPair == null || !snapshot.afterText.endsWith(" "))
        ) {
            return false
        }
        val actual = if (snapshot.afterText.isEmpty()) "" else target.getTextBeforeCursor(snapshot.afterText.length)
        if (actual != snapshot.afterText) return false
        val original = if (smartBackspace) snapshot.beforeText.removeSuffix(" ") else snapshot.beforeText
        if (!target.replaceText(snapshot.afterText.length, 0, snapshot.afterText, original)) return false

        undoManager.popUndo()
        host.updateUiState { it.copy(proactiveUndo = undoManager.activeBanner()) }
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        lastSpaceTapUptimeMs = 0L
        val prefs = host.currentPrefs
        if (snapshot.reason == UndoReason.AUTOCORRECT) {
            val rejectedWord = snapshot.originalCorrectionWord ?: snapshot.beforeText.trim()
            val rejectedTarget = snapshot.afterText.trim().takeIf { it.isNotEmpty() }
            if (rejectedWord.isNotEmpty() && rejectedTarget != null) {
                sessionRejectedCorrections += (rejectedWord.lowercase() to rejectedTarget.lowercase())
            }
            val learned = lastAutoLearnedCorrection
            if (learned != null && rejectedTarget != null && learned.targetWord.equals(rejectedTarget, ignoreCase = true)) {
                host.dictionaryStoreOrNull()?.rollbackAutoLearnedCorrection(
                    targetWord = learned.targetWord,
                    previousWord = learned.previousWord,
                    previousTwoWord = learned.previousTwoWord,
                    appPackage = learned.appPackage
                )
                lastAutoLearnedCorrection = null
            }
            if (editor.languageToolsAllowed && rejectedWord.isNotEmpty()) {
                host.dictionaryStoreOrNull()?.recordCorrectionRejected(
                    originalWord = rejectedWord,
                    learningEnabled = prefs.learningEnabled,
                    incognito = prefs.incognitoMode,
                    rejectedTarget = rejectedTarget
                )
            }
        }
        if (snapshot.reason == UndoReason.VOICE_INSERT) {
            clearVoiceCommitSnapshot()
        } else {
            observeVoiceCommitText(host, target)
        }
        if (snapshot.reason == UndoReason.AI_REWRITE) host.onResetWritingRequest()
        refreshContextAndSuggestions(host, target)
        return true
    }

    internal fun insertEmoji(host: TextInputHost, target: TextTarget?, emoji: String) {
        val prefs = host.currentPrefs
        val dict = host.dictionaryStoreOrNull()
        if (host.editorSnapshot.languageToolsAllowed && lastWordBeforeEmoji.isNotEmpty()) {
            dict?.recordEmojiAfterWord(
                word = lastWordBeforeEmoji,
                emoji = emoji,
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode
            )
        }
        val emojiLearningAllowed = prefs.learningEnabled &&
            host.editorSnapshot.languageToolsAllowed &&
            !host.editorSnapshot.privateEditor &&
            !prefs.incognitoMode
        dict?.recordRecentEmoji(
            emoji = emoji,
            learningEnabled = emojiLearningAllowed,
            incognito = prefs.incognitoMode || !emojiLearningAllowed
        )
        dict?.recordEmojiSkinTone(
            emoji = emoji,
            incognito = prefs.incognitoMode || !emojiLearningAllowed
        )
        host.updateUiState {
            it.copy(
                recentEmojis = dict?.listRecentEmojis() ?: it.recentEmojis,
                emojiSkinTones = dict?.listEmojiSkinTones() ?: it.emojiSkinTones
            )
        }
        finishComposing(target)
        target?.commitText(emoji, 1)
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        refreshContextAndSuggestions(host, target)
    }

    internal fun handleLongPressSuggestion(host: TextInputHost, target: TextTarget?, chip: SuggestionChip) {
        val prefs = host.currentPrefs
        if (host.editorSnapshot.privateEditor || prefs.incognitoMode) return
        if (chip.isEmoji || chip.isMath || chip.isShortcut || chip.isGrammarFix) return
        val dict = host.dictionaryStoreOrNull() ?: return
        if (chip.isSmartFill && chip.smartFieldType != null) {
            dict.removeLearnedProfileValue(chip.smartFieldType, chip.text)
        } else {
            dict.removeLearnedWord(chip.text)
        }
        refreshContextAndSuggestions(host, target, force = true)
    }

    /**
     * Replaces the trailing line before the cursor with [translatedText] (or commits it when
     * the current line is empty), always closing any active or external composing span, using
     * codepoint-safe replacement, and recording an [UndoReason.AI_REWRITE] snapshot.
     */
    internal fun applyInlineTranslation(
        host: TextInputHost,
        target: TextTarget?,
        translatedText: String,
        undoLabel: String
    ): Boolean {
        if (target == null || translatedText.isBlank()) return false
        finishComposing(target)
        target.finishComposingText()
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        pendingSwipeWordUndo = null
        val beforeRaw = target.getSurroundingSnapshot(240, 0).before
        val trailingLine = beforeRaw.substringAfterLast('\n')
        return if (trailingLine.isNotEmpty()) {
            val replaced = target.replaceText(trailingLine.length, 0, trailingLine, translatedText)
            if (replaced) {
                recordEditorUndo(
                    host = host,
                    target = target,
                    beforeText = trailingLine,
                    afterText = translatedText,
                    reason = UndoReason.AI_REWRITE,
                    label = undoLabel
                )
                refreshContextAndSuggestions(host, target)
            }
            replaced
        } else {
            commitTextWithUndo(host, target, translatedText, UndoReason.AI_REWRITE, undoLabel)
        }
    }

    internal fun commitTextWithUndo(
        host: TextInputHost,
        target: TextTarget?,
        text: String,
        reason: UndoReason = UndoReason.INSERT,
        label: String = host.defaultUndoLabel(),
        addSpace: Boolean = true,
        recordUndo: Boolean = true,
        suppressLearning: Boolean = false
    ): Boolean {
        if (text.isEmpty() || target == null) return false
        finishComposing(target)
        val snapshot = target.getSurroundingSnapshot(beforeChars = 1, afterChars = 0)
        val selected = snapshot.selected
        val before = snapshot.before
        val needsSpace = addSpace && selected.isEmpty() && before.isNotEmpty() &&
            !before.last().isWhitespace() && !text.first().isWhitespace()
        val insertion = if (needsSpace) " $text" else text
        if (!target.commitText(insertion, 1)) return false
        if (suppressLearning) {
            pastedSkipAnchor = target.readUndoAnchor()
            profileLearningController.clear()
        }
        if (recordUndo) {
            recordEditorUndo(host, target, selected, insertion, reason, label)
        }
        if (!suppressLearning) {
            refreshContextAndSuggestions(host, target)
        } else {
            // Keep UI suggestions in sync without staging pasted content into ProfileLearningStore.
            val editor = host.editorSnapshot
            if (editor.hasSmartField) {
                host.updateUiState { it.copy(suggestions = emptyList(), isTyping = false) }
            } else {
                refreshContextAndSuggestions(host, target)
                profileLearningController.clear()
            }
        }
        return true
    }

    private fun isExpectedBackspaceSwipeSelectionUpdate(newSelStart: Int, newSelEnd: Int): Boolean {
        val anchor = swipeSelectionAnchorEnd
        if (anchor < 0) return false
        val normStart = minOf(newSelStart, newSelEnd)
        val normEnd = maxOf(newSelStart, newSelEnd)
        return normEnd == anchor && normStart in swipeSelectionStarts
    }

    internal fun onSelectionChanged(
        host: TextInputHost,
        target: TextTarget?,
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int = -1,
        candidatesEnd: Int = -1
    ) {
        if (!isVoiceDiffAllowed(host)) {
            voiceCommitDiffTracker.clear()
        } else if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            val jumpEvent = voiceCommitDiffTracker.onSelectionChanged(
                newSelStart = newSelStart,
                newSelEnd = newSelEnd,
                editorGeneration = host.editorSnapshot.generation,
                learningEnabled = host.currentPrefs.learningEnabled,
                incognitoMode = host.currentPrefs.incognitoMode,
                privateEditor = host.editorSnapshot.privateEditor,
                languageToolsAllowed = host.editorSnapshot.languageToolsAllowed
            )
            if (jumpEvent != null) {
                onVoiceCommitDiff?.invoke(jumpEvent)
            }
        }
        if (oldSelStart == newSelStart && oldSelEnd == newSelEnd) {
            // Still clear stale composing state if cursor offset is unchanged after an in-place replacement
            if (composingActive && composingWord.isNotEmpty() &&
                target?.getTextBeforeCursor(composingWord.length) != composingWord.toString()
            ) {
                composingWord.clear()
                composingActive = false
            }
            return
        }
        val isActiveComposingUpdate = composingActive &&
            candidatesStart >= 0 &&
            candidatesEnd >= candidatesStart &&
            newSelStart == candidatesEnd &&
            newSelEnd == candidatesEnd
        if (!isActiveComposingUpdate) {
            composingWord.clear()
            composingActive = false
        }
        val expectedSelf = pendingSelfSelectionTarget
        val withinSelfWindow = pendingSelfSelectionUptimeMs > 0L &&
            (uptimeMsProvider() - pendingSelfSelectionUptimeMs) in 0L..250L
        val isSwipeSelectionUpdate = isExpectedBackspaceSwipeSelectionUpdate(newSelStart, newSelEnd)
        val isSelfSelectionUpdate = (withinSelfWindow &&
            newSelStart == newSelEnd &&
            (expectedSelf == null || newSelStart == expectedSelf)) || isSwipeSelectionUpdate
        pendingSelfSelectionTarget = null
        pendingSelfSelectionUptimeMs = 0L
        if (!isSelfSelectionUpdate) {
            lastSpaceTapUptimeMs = 0L
            pendingSmartUndoPair = null
            pendingSuggestionSpace = null
            pendingSwipeWordUndo = null
            swipeSelectionAnchorEnd = -1
            swipeSelectionStarts.clear()
            swipeSelectionUsedFallback = false
        }
        if (host.uiState.proactiveUndo != null &&
            target?.readUndoAnchor()?.let(undoManager::matchingUndo) == null
        ) {
            undoManager.dismissBanner()
            host.updateUiState { it.copy(proactiveUndo = null) }
        }
        if (host.uiState.panelMode == KeyboardPanelMode.KEYS) {
            refreshContextAndSuggestions(host, target)
        }
    }

    internal fun refreshContextAndSuggestions(host: TextInputHost, target: TextTarget?, force: Boolean = false) {
        val editor = host.editorSnapshot
        val prefs = host.currentPrefs
        if (!isVoiceDiffAllowed(host)) {
            voiceCommitDiffTracker.clear()
        }
        val snapshot = if (editor.privateEditor || (!editor.languageToolsAllowed && !editor.isEmailField && !editor.isUrlField && !editor.hasSmartField)) {
            null
        } else {
            target?.getSurroundingSnapshot(160, 120)
        }
        if (snapshot == null || snapshot.selected.isNotEmpty()) {
            suggestionGeneration.incrementAndGet()
            profileLearningController.clear()
            lastSuggestionKey = ""
            val nextShift = if (host.uiState.shiftState == ShiftState.ONCE && !manualShiftActive) {
                ShiftState.OFF
            } else {
                host.uiState.shiftState
            }
            host.updateUiState {
                it.copy(
                    shiftState = nextShift,
                    isTyping = false,
                    suggestions = emptyList()
                )
            }
            return
        }
        val before = snapshot.before
        val afterWordSuffix = snapshot.after.takeWhile(::isWordChar)
        refreshPendingProfileSnapshot(host, before, snapshot.after)
        val noPersonalizedLearning =
            (editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        val isPowerSaveMode = host.uiState.isPowerSaveMode
        val contextKey = buildString {
            append(prefs.activeLocale).append('|')
            append(prefs.incognitoMode).append('|')
            append(prefs.learningEnabled).append('|')
            append(prefs.perAppLearningEnabled).append('|')
            append(prefs.multilingualPredictions).append('|')
            append(prefs.enabledLocales.joinToString(",")).append('|')
            append(prefs.candidateEmojiSuggestions).append('|')
            append(prefs.spellGrammarChips).append('|')
            append(prefs.inlineMathEnabled).append('|')
            append(prefs.blockOffensiveWords).append('|')
            append(prefs.bavarianTypingEnabled).append('|')
            append(prefs.naturalShortcutsEnabled).append('|')
            append(editor.privateEditor).append('|')
            append(editor.isPasswordField).append('|')
            append(noPersonalizedLearning).append('|')
            append(isPowerSaveMode).append('|')
            append(editor.languageToolsAllowed).append('|')
            append(editor.isEmailField).append('|')
            append(editor.isUrlField).append('|')
            append(editor.smartFieldType).append('|')
            append(prefs.smartFillEnabled).append('|')
            append(prefs.autoCapitalize).append('|')
            append(prefs.personalProfile.hashCode()).append('|')
            append(before).append('|')
            append(afterWordSuffix)
        }
        if (!force && contextKey == lastSuggestionKey) return
        lastSuggestionKey = contextKey

        val trailing = SuggestionEngine.extractTrailingWord(before)
        if (host.uiState.layoutPage == KeyboardLayoutPage.LETTERS && host.uiState.shiftState != ShiftState.CAPS_LOCK) {
            val inputType = editor.inputType
            val capsMode = if (prefs.autoCapitalize && inputType != 0 && target != null) {
                target.getCursorCapsMode(inputType)
            } else 0
            val fieldWantsAllCaps = (capsMode and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0
            val fieldWantsCap = (capsMode and (InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)) != 0
            val preservedManual = manualShiftActive && host.uiState.shiftState == ShiftState.ONCE
            val shouldCap = when {
                preservedManual -> true
                !prefs.autoCapitalize -> false
                fieldWantsAllCaps -> true
                trailing.isNotEmpty() -> false
                fieldWantsCap -> true
                else -> (editor.languageToolsAllowed && SuggestionEngine.isAtSentenceStart(before)) ||
                    (editor.hasSmartField && editor.smartFieldType.prefersLeadingCapitalization() && before.isBlank())
            }
            val nextShift = if (shouldCap) ShiftState.ONCE else ShiftState.OFF
            if (shouldCap && !preservedManual) {
                shiftActivatedByAutoCap = true
                lastManualShiftTapUptimeMs = 0L
            } else if (!shouldCap) {
                manualShiftActive = false
                shiftActivatedByAutoCap = false
                lastManualShiftTapUptimeMs = 0L
            }
            host.updateUiState { it.copy(shiftState = nextShift) }
        }

        val gen = suggestionGeneration.incrementAndGet()
        val editorGen = editor.generation
        val dictSnapshot = host.dictionaryStoreOrNull()?.takeUnless { prefs.incognitoMode }
        val secondarySnapshot = secondaryLocales(prefs)
        val offlinePackSnapshot = host.offlinePack(prefs.activeLocale)
        val secondaryOfflinePacksSnapshot = buildMap<String, LoadedDictionaryPack> {
            for (sec in secondarySnapshot) {
                host.offlinePack(sec)?.let { pack ->
                    put(KeyboardLocales.baseLang(sec), pack)
                }
            }
        }
        val appPkgSnapshot = if (prefs.perAppLearningEnabled) editor.packageName else null
        val latestClipText = host.latestClipboardText()
        val staticNgramTableSnapshot = staticNgramTableProvider?.invoke(prefs.activeLocale)
        val microRerankerSnapshot = microRerankerProvider?.invoke()

        host.scope.launch {
            val nextSuggestions = withContext(Dispatchers.Default) {
                SuggestionEngine.suggestionsFor(
                    textBeforeCursor = before,
                    locale = prefs.activeLocale,
                    includeEmoji = prefs.candidateEmojiSuggestions,
                    includeGrammarChips = prefs.spellGrammarChips,
                    includeMath = prefs.inlineMathEnabled,
                    dictionaryStore = dictSnapshot,
                    secondaryLocales = secondarySnapshot,
                    isEmailField = editor.isEmailField,
                    isUrlField = editor.isUrlField,
                    offlinePack = offlinePackSnapshot,
                    appPackage = appPkgSnapshot,
                    latestClipboardText = latestClipText,
                    userName = prefs.snippetUserName,
                    userEmail = prefs.snippetUserEmail,
                    smartFieldType = editor.smartFieldType,
                    personalProfile = prefs.personalProfile,
                    smartFillEnabled = prefs.smartFillEnabled,
                    blockOffensiveWords = prefs.blockOffensiveWords,
                    bavarianEnabled = prefs.bavarianTypingEnabled,
                    includeNaturalShortcuts = prefs.naturalShortcutsEnabled && !editor.privateEditor && !prefs.incognitoMode,
                    secondaryOfflinePacks = secondaryOfflinePacksSnapshot,
                    staticNgramTable = staticNgramTableSnapshot,
                    staticNgramProvider = staticNgramTableProvider,
                    microReranker = microRerankerSnapshot,
                    privateEditor = editor.privateEditor,
                    incognitoMode = prefs.incognitoMode,
                    isPasswordField = editor.isPasswordField,
                    noPersonalizedLearning = noPersonalizedLearning,
                    isPowerSaveMode = isPowerSaveMode
                )
            }
            if (suggestionGeneration.get() == gen && host.editorSnapshot.generation == editorGen) {
                host.updateUiState {
                    it.copy(
                        suggestions = nextSuggestions,
                        isTyping = trailing.isNotEmpty() || editor.isEmailField || editor.isUrlField ||
                            nextSuggestions.any { chip -> chip.isSmartFill }
                    )
                }
            }
        }
    }
}
