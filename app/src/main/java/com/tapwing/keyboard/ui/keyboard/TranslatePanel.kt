// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_TRANSLATE_INPUT_LENGTH = 500
private val TRAILING_TRANSLATE_WORD = Regex("""\s*\S+\s*$""")

internal data class TranslateLanguageOption(
    val code: String,
    val labelDe: String,
    val labelEn: String
)

internal val TRANSLATE_LANGUAGES: List<TranslateLanguageOption> = listOf(
    TranslateLanguageOption("de", "Deutsch", "German"),
    TranslateLanguageOption("en", "Englisch", "English"),
    TranslateLanguageOption("fr", "Französisch", "French"),
    TranslateLanguageOption("es", "Spanisch", "Spanish"),
    TranslateLanguageOption("it", "Italienisch", "Italian"),
    TranslateLanguageOption("pt", "Portugiesisch", "Portuguese"),
    TranslateLanguageOption("nl", "Niederländisch", "Dutch"),
    TranslateLanguageOption("pl", "Polnisch", "Polish"),
    TranslateLanguageOption("tr", "Türkisch", "Turkish"),
    TranslateLanguageOption("ru", "Russisch", "Russian"),
    TranslateLanguageOption("uk", "Ukrainisch", "Ukrainian"),
    TranslateLanguageOption("ar", "Arabisch", "Arabic"),
    TranslateLanguageOption("el", "Griechisch", "Greek")
)

internal fun defaultTargetLocaleFor(activeLocale: String): String {
    val base = KeyboardLocales.baseLang(activeLocale)
    return if (base == "de") "en" else "de"
}

internal fun swapTranslateLanguages(
    sourceCode: String,
    targetCode: String,
    activeLocale: String
): Pair<String, String> {
    if (sourceCode == "auto") {
        val fallbackTarget = KeyboardLocales.baseLang(activeLocale).takeIf { it != targetCode }
            ?: defaultTargetLocaleFor(targetCode)
        return targetCode to fallbackTarget
    }
    return targetCode to sourceCode
}

internal fun translateLanguageDisplayName(code: String, isDe: Boolean, autoLabel: String): String {
    if (code == "auto") return autoLabel
    val opt = TRANSLATE_LANGUAGES.firstOrNull { it.code == code }
    return if (opt != null) {
        if (isDe) opt.labelDe else opt.labelEn
    } else {
        code.uppercase()
    }
}

private enum class TranslatePickerSide {
    NONE,
    SOURCE,
    TARGET
}

/**
 * Mic-button state for the TranslatePanel (Issue #350, UI only). The
 * speech-to-text wiring lands in #351; this part only owns the button,
 * its ready/recording states and the source-text preview. Transcripts
 * are appended through [applyMicTranscript] so the future STT hook does
 * not need to re-derive the merge rules.
 */
internal enum class TranslateMicState {
    IDLE,
    RECORDING
}

internal fun toggleTranslateMicState(current: TranslateMicState): TranslateMicState =
    if (current == TranslateMicState.RECORDING) TranslateMicState.IDLE else TranslateMicState.RECORDING

internal fun cancelTranslateMic(current: TranslateMicState): TranslateMicState =
    if (current == TranslateMicState.RECORDING) TranslateMicState.IDLE else current

internal fun applyMicTranscript(
    currentInput: String,
    transcript: String,
    maxLength: Int = MAX_TRANSLATE_INPUT_LENGTH
): String {
    val spoken = transcript.trim()
    if (spoken.isEmpty()) return currentInput
    val merged = if (currentInput.isBlank()) spoken else currentInput.trimEnd() + " " + spoken
    return merged.take(maxLength)
}

/**
 * Pure-JVM phase for speech-to-text translation inside [TranslatePanel] (Issue #352).
 */
internal enum class TranslateSpeechPhase {
    IDLE,
    RECORDING,
    TRANSLATING,
    PREVIEW_READY,
    COMMITTED
}

internal data class PendingSpeechTranslation(
    val sourceText: String,
    val translatedText: String,
    val badge: String = "",
    val isLocal: Boolean = true,
    val fallbackNote: String? = null
)

internal data class TranslateSpeechUiState(
    val micState: TranslateMicState = TranslateMicState.IDLE,
    val phase: TranslateSpeechPhase = TranslateSpeechPhase.IDLE,
    val inputText: String = "",
    val sourcePreviewText: String = "",
    val pendingTranslation: PendingSpeechTranslation? = null,
    val priorInputSnapshot: String? = null,
    val lastCommittedText: String? = null,
    val statusNote: String? = null
) {
    val isRecording: Boolean
        get() = micState == TranslateMicState.RECORDING
    val hasPendingPreview: Boolean
        get() = phase == TranslateSpeechPhase.PREVIEW_READY &&
            pendingTranslation != null &&
            pendingTranslation.translatedText.isNotBlank()
    val canUndoCommit: Boolean
        get() = lastCommittedText != null && priorInputSnapshot != null
}

/**
 * Pure-JVM state machine for TranslatePanel speech translation preview,
 * commit, cancel, and 1-tap Undo (Issue #352).
 */
internal object TranslateSpeechStateMachine {

    fun startRecording(state: TranslateSpeechUiState): TranslateSpeechUiState =
        state.copy(
            micState = TranslateMicState.RECORDING,
            phase = TranslateSpeechPhase.RECORDING,
            sourcePreviewText = state.inputText.trim(),
            pendingTranslation = null,
            statusNote = null
        )

    fun onTranscriptReceived(
        state: TranslateSpeechUiState,
        transcript: String,
        maxLength: Int = MAX_TRANSLATE_INPUT_LENGTH
    ): TranslateSpeechUiState {
        val merged = applyMicTranscript(state.inputText, transcript, maxLength)
        return state.copy(
            inputText = merged,
            sourcePreviewText = merged.trim(),
            pendingTranslation = null,
            statusNote = null
        )
    }

    fun onInputEdited(
        state: TranslateSpeechUiState,
        newText: String
    ): TranslateSpeechUiState = state.copy(
        inputText = newText,
        sourcePreviewText = if (state.isRecording) newText.trim() else state.sourcePreviewText,
        pendingTranslation = null,
        phase = if (state.isRecording) TranslateSpeechPhase.RECORDING else TranslateSpeechPhase.IDLE,
        statusNote = null
    )

    fun beginTranslating(
        state: TranslateSpeechUiState,
        sourceText: String = state.sourcePreviewText.ifBlank { state.inputText }
    ): TranslateSpeechUiState {
        val cleanSource = sourceText.trim()
        if (cleanSource.isEmpty()) {
            return cancelPending(state)
        }
        return state.copy(
            micState = TranslateMicState.IDLE,
            phase = TranslateSpeechPhase.TRANSLATING,
            sourcePreviewText = cleanSource,
            pendingTranslation = null,
            statusNote = null
        )
    }

    fun onTranslationReady(
        state: TranslateSpeechUiState,
        output: WritingToolsOutput,
        sourceText: String = state.sourcePreviewText.ifBlank { state.inputText },
        isLocal: Boolean = true
    ): TranslateSpeechUiState {
        val cleanSource = sourceText.trim()
        val cleanTranslated = output.rewrittenText.trim()
        if (cleanTranslated.isEmpty()) {
            return state.copy(
                micState = TranslateMicState.IDLE,
                phase = TranslateSpeechPhase.IDLE,
                sourcePreviewText = "",
                pendingTranslation = null,
                statusNote = output.fallbackNote?.takeIf { it.isNotBlank() }
            )
        }
        return state.copy(
            micState = TranslateMicState.IDLE,
            phase = TranslateSpeechPhase.PREVIEW_READY,
            sourcePreviewText = cleanSource,
            pendingTranslation = PendingSpeechTranslation(
                sourceText = cleanSource,
                translatedText = cleanTranslated,
                badge = output.badge,
                isLocal = isLocal,
                fallbackNote = output.fallbackNote
            ),
            statusNote = null
        )
    }

    fun commitPendingTranslation(
        state: TranslateSpeechUiState,
        currentInputSnapshot: String = state.inputText
    ): Pair<TranslateSpeechUiState, String?> {
        val translated = state.pendingTranslation?.translatedText?.trim()?.takeIf { it.isNotEmpty() }
            ?: return state to null
        val next = state.copy(
            micState = TranslateMicState.IDLE,
            phase = TranslateSpeechPhase.COMMITTED,
            sourcePreviewText = "",
            pendingTranslation = null,
            priorInputSnapshot = currentInputSnapshot,
            lastCommittedText = translated,
            statusNote = null
        )
        return next to translated
    }

    fun undoLastCommit(
        state: TranslateSpeechUiState
    ): Pair<TranslateSpeechUiState, String?> {
        val snapshot = state.priorInputSnapshot ?: return state to null
        if (state.lastCommittedText == null) return state to null
        val next = state.copy(
            micState = TranslateMicState.IDLE,
            phase = TranslateSpeechPhase.IDLE,
            inputText = snapshot,
            sourcePreviewText = "",
            pendingTranslation = null,
            priorInputSnapshot = null,
            lastCommittedText = null,
            statusNote = null
        )
        return next to snapshot
    }

    fun cancelPending(
        state: TranslateSpeechUiState,
        statusNote: String? = null
    ): TranslateSpeechUiState = state.copy(
        micState = cancelTranslateMic(state.micState),
        phase = TranslateSpeechPhase.IDLE,
        sourcePreviewText = "",
        pendingTranslation = null,
        statusNote = statusNote?.takeIf { it.isNotBlank() }
    )
}

/**
 * Inline Translate Panel matching Material 3 Expressive inline translation UX:
 * - Top bar: Back | Source language pill | Swap | Target language pill | Confirm/Apply
 * - Dark rounded input container ("Zum Übersetzen hier tippen") + live source/translated preview bar
 * - 1-tap Undo restoring the exact prior text snapshot after commit
 * - Embedded keyboard directly underneath for immediate typing.
 */
@Composable
fun TranslatePanel(
    prefs: TapwingPrefs,
    onBack: () -> Unit,
    onTranslateText: suspend (sourceText: String, targetLocale: String) -> WritingToolsOutput,
    onCommitTranslatedText: (String) -> Unit,
    onEnableInlineTranslate: (targetLocale: String) -> Unit = {},
    onSwitchLanguage: () -> Unit = {},
    onTranslateSpeech: (suspend (sourceText: String, sourceLocale: String, targetLocale: String) -> WritingToolsOutput)? = null,
    onStartVoiceDictation: ((onTranscript: (String) -> Unit, onError: (String?) -> Unit) -> Unit)? = null,
    onStopVoiceDictation: () -> Unit = {},
    onCancelVoiceDictation: () -> Unit = {},
    onCommitTranslatedWithUndo: ((translatedText: String, sourceText: String) -> Unit)? = null,
    onUndoCommittedTranslation: (() -> Boolean)? = null
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val isDe = KeyboardLocales.baseLang(
        if (prefs.appUiLocale.isBlank() || prefs.appUiLocale == "system") {
            androidx.compose.ui.platform.LocalLocale.current.platformLocale.language
        } else {
            prefs.appUiLocale
        }
    ) == "de"
    val autoDetectLabel = stringResource(R.string.translate_detect_language)

    var sourceLang by remember { mutableStateOf("auto") }
    var targetLang by remember(prefs.activeLocale) { mutableStateOf(defaultTargetLocaleFor(prefs.activeLocale)) }
    var pickerSide by remember { mutableStateOf(TranslatePickerSide.NONE) }
    var inputField by remember { mutableStateOf(TextFieldValue("")) }
    var translatedOutput by remember { mutableStateOf<WritingToolsOutput?>(null) }
    var isTranslating by remember { mutableStateOf(false) }
    var speechState by remember { mutableStateOf(TranslateSpeechUiState()) }

    var keyboardPage by remember { mutableStateOf(KeyboardLayoutPage.LETTERS) }
    var shiftState by remember { mutableStateOf(ShiftState.OFF) }
    val lastShiftTapMsHolder = remember { longArrayOf(0L) }

    val inputText = inputField.text
    val micState = speechState.micState

    DisposableEffect(Unit) {
        onDispose {
            onCancelVoiceDictation()
        }
    }

    fun cancelSpeechPreview(clearInput: Boolean = false, statusNote: String? = null) {
        if (speechState.isRecording) {
            onCancelVoiceDictation()
        }
        speechState = TranslateSpeechStateMachine.cancelPending(
            state = if (clearInput) speechState.copy(inputText = "") else speechState,
            statusNote = statusNote
        )
        translatedOutput = null
        isTranslating = false
        if (clearInput) {
            inputField = TextFieldValue("")
        }
    }

    fun commitPreviewOrOutput(candidateText: String, sourceOverride: String? = null) {
        val cleanCandidate = candidateText.trim()
        if (cleanCandidate.isEmpty()) return
        val sourceForCommit = sourceOverride?.trim()?.ifEmpty { null }
            ?: speechState.sourcePreviewText.trim().ifEmpty { inputField.text.trim() }
        val stateWithReady = if (speechState.hasPendingPreview) {
            speechState
        } else {
            TranslateSpeechStateMachine.onTranslationReady(
                state = speechState,
                output = translatedOutput ?: WritingToolsOutput(cleanCandidate, "On-Device"),
                sourceText = sourceForCommit
            )
        }
        val (committedState, committedText) = TranslateSpeechStateMachine.commitPendingTranslation(
            state = stateWithReady,
            currentInputSnapshot = inputField.text
        )
        if (committedText == null) return
        speechState = committedState
        translatedOutput = null
        if (onCommitTranslatedWithUndo != null) {
            onCommitTranslatedWithUndo(committedText, sourceForCommit)
        } else {
            onCommitTranslatedText(committedText)
        }
    }

    fun performUndo() {
        val (restoredState, restoredSnapshot) = TranslateSpeechStateMachine.undoLastCommit(speechState)
        if (restoredSnapshot == null) return
        val editorUndone = onUndoCommittedTranslation?.invoke() ?: true
        if (!editorUndone) return
        speechState = restoredState
        inputField = TextFieldValue(restoredSnapshot, TextRange(restoredSnapshot.length))
        translatedOutput = null
    }

    suspend fun translateSource(trimmed: String, viaSpeech: Boolean): WritingToolsOutput {
        val result = runCatchingCancellable {
            if (viaSpeech && onTranslateSpeech != null) {
                onTranslateSpeech(trimmed, sourceLang, targetLang)
            } else {
                onTranslateText(trimmed, targetLang)
            }
        }
        return result.getOrElse { error ->
            WritingToolsOutput(
                rewrittenText = "",
                badge = "On-Device",
                fallbackNote = error.message
            )
        }
    }

    // Debounced live translation as the user types (paused while dictating,
    // translating, preview-ready, or immediately after commit)
    LaunchedEffect(inputText, targetLang, speechState.phase) {
        if (speechState.isRecording ||
            speechState.phase == TranslateSpeechPhase.TRANSLATING ||
            speechState.phase == TranslateSpeechPhase.COMMITTED
        ) {
            return@LaunchedEffect
        }
        val trimmed = inputText.trim()
        if (trimmed.isEmpty()) {
            translatedOutput = null
            isTranslating = false
            return@LaunchedEffect
        }
        if (speechState.hasPendingPreview && speechState.sourcePreviewText == trimmed) {
            return@LaunchedEffect
        }
        delay(550L)
        isTranslating = true
        val hasVoicePreview = speechState.sourcePreviewText.isNotEmpty()
        speechState = TranslateSpeechStateMachine.beginTranslating(
            state = speechState.copy(inputText = inputText),
            sourceText = trimmed
        )
        try {
            val out = translateSource(trimmed, viaSpeech = onTranslateSpeech != null && hasVoicePreview)
            translatedOutput = out
            speechState = TranslateSpeechStateMachine.onTranslationReady(
                state = speechState,
                output = out,
                sourceText = trimmed
            )
        } finally {
            isTranslating = false
        }
    }

    fun replaceSelection(text: String, start: Int = inputField.selection.min) {
        val safeStart = start.coerceIn(0, inputField.text.length)
        val safeEnd = inputField.selection.max.coerceIn(safeStart, inputField.text.length)
        val next = inputField.text.replaceRange(safeStart, safeEnd, text)
        if (next.length <= MAX_TRANSLATE_INPUT_LENGTH) {
            inputField = TextFieldValue(next, TextRange(safeStart + text.length))
            speechState = TranslateSpeechStateMachine.onInputEdited(speechState, next)
        }
    }

    fun handleBackspace() {
        val cursor = inputField.selection.min.coerceIn(0, inputField.text.length)
        val from = if (inputField.selection.collapsed && cursor > 0) {
            runCatching { inputField.text.offsetByCodePoints(cursor, -1) }.getOrDefault(cursor - 1)
        } else cursor
        replaceSelection("", from)
    }

    fun runImmediateTranslateOrCommit() {
        val ready = speechState.pendingTranslation?.translatedText?.takeIf { it.isNotBlank() }
            ?: translatedOutput?.rewrittenText?.takeIf { it.isNotBlank() }
        if (ready != null) {
            commitPreviewOrOutput(ready)
            return
        }
        val trimmed = inputText.trim()
        if (trimmed.isEmpty() || isTranslating) return
        scope.launch {
            isTranslating = true
            speechState = TranslateSpeechStateMachine.beginTranslating(
                state = speechState.copy(inputText = inputText),
                sourceText = trimmed
            )
            try {
                val out = translateSource(trimmed, viaSpeech = onTranslateSpeech != null)
                translatedOutput = out
                speechState = TranslateSpeechStateMachine.onTranslationReady(
                    state = speechState,
                    output = out,
                    sourceText = trimmed
                )
            } finally {
                isTranslating = false
            }
        }
    }

    fun handleMicTap() {
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (toggleTranslateMicState(speechState.micState) == TranslateMicState.RECORDING) {
            speechState = TranslateSpeechStateMachine.startRecording(speechState.copy(inputText = inputField.text))
            translatedOutput = null
            onStartVoiceDictation?.invoke(
                { spoken ->
                    val next = TranslateSpeechStateMachine.onTranscriptReceived(speechState, spoken)
                    speechState = next
                    inputField = TextFieldValue(next.inputText, TextRange(next.inputText.length))
                },
                { errorNote ->
                    cancelSpeechPreview(clearInput = false, statusNote = errorNote)
                }
            )
        } else {
            onStopVoiceDictation()
            val trimmed = inputField.text.trim()
            if (trimmed.isEmpty()) {
                speechState = TranslateSpeechStateMachine.cancelPending(speechState)
                return
            }
            scope.launch {
                isTranslating = true
                speechState = TranslateSpeechStateMachine.beginTranslating(
                    state = speechState.copy(inputText = inputField.text),
                    sourceText = trimmed
                )
                try {
                    val out = translateSource(trimmed, viaSpeech = true)
                    translatedOutput = out
                    speechState = TranslateSpeechStateMachine.onTranslationReady(
                        state = speechState,
                        output = out,
                        sourceText = trimmed
                    )
                } finally {
                    isTranslating = false
                }
            }
        }
    }

    val langPillBg = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF3A4666) else kbColors.modifierSurface
    val inputBoxBg = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF0E1016) else kbColors.cardSurface

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(kbColors.boardBackground)
            .padding(top = 4.dp)
    ) {
        // Top Translate Header Row: <- | [Source Pill] ⇄ [Target Pill] | ✓
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = {
                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    cancelSpeechPreview(clearInput = false)
                    onBack()
                },
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = kbColors.keyText
                )
            }

            // Source Language Pill
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (pickerSide == TranslatePickerSide.SOURCE) kbColors.actionSurface else langPillBg,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        pickerSide = if (pickerSide == TranslatePickerSide.SOURCE) {
                            TranslatePickerSide.NONE
                        } else {
                            TranslatePickerSide.SOURCE
                        }
                    }
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (sourceLang == "auto") "Auto" else translateLanguageDisplayName(sourceLang, isDe, autoDetectLabel),
                        color = if (pickerSide == TranslatePickerSide.SOURCE) kbColors.actionText else kbColors.keyText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Swap Button
            IconButton(
                onClick = {
                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    val (nextSrc, nextDst) = swapTranslateLanguages(sourceLang, targetLang, prefs.activeLocale)
                    sourceLang = nextSrc
                    targetLang = nextDst
                    pickerSide = TranslatePickerSide.NONE
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = stringResource(R.string.translate_swap_languages),
                    tint = kbColors.keyHintText,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Target Language Pill
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (pickerSide == TranslatePickerSide.TARGET) kbColors.actionSurface else langPillBg,
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        pickerSide = if (pickerSide == TranslatePickerSide.TARGET) {
                            TranslatePickerSide.NONE
                        } else {
                            TranslatePickerSide.TARGET
                        }
                    }
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = translateLanguageDisplayName(targetLang, isDe, autoDetectLabel),
                        color = if (pickerSide == TranslatePickerSide.TARGET) kbColors.actionText else kbColors.keyText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Enable Inline Live Translation Pill
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = kbColors.actionSurface.copy(alpha = 0.22f),
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onEnableInlineTranslate(targetLang)
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Translate,
                        contentDescription = null,
                        tint = kbColors.keyText,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = stringResource(R.string.translate_inline_btn),
                        color = kbColors.keyText,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            // Active Translate / Apply Icon Pill
            val canApply = !translatedOutput?.rewrittenText.isNullOrBlank() || inputText.isNotBlank()
            Surface(
                shape = CircleShape,
                color = if (!translatedOutput?.rewrittenText.isNullOrBlank()) {
                    kbColors.actionSurface
                } else {
                    kbColors.modifierSurface
                },
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canApply, role = Role.Button) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        runImmediateTranslateOrCommit()
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isTranslating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            strokeCap = StrokeCap.Round,
                            color = kbColors.keyText
                        )
                    } else {
                        Icon(
                            imageVector = if (!translatedOutput?.rewrittenText.isNullOrBlank()) {
                                Icons.Rounded.Check
                            } else {
                                Icons.Rounded.Translate
                            },
                            contentDescription = stringResource(R.string.btn_apply),
                            tint = if (!translatedOutput?.rewrittenText.isNullOrBlank()) {
                                kbColors.actionText
                            } else {
                                kbColors.modifierText
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Inline language selector chips when user taps source or target pill
        if (pickerSide != TranslatePickerSide.NONE) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (pickerSide == TranslatePickerSide.SOURCE) {
                    val selected = sourceLang == "auto"
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) kbColors.actionSurface else kbColors.cardSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                sourceLang = "auto"
                                pickerSide = TranslatePickerSide.NONE
                            }
                    ) {
                        Text(
                            text = autoDetectLabel,
                            color = if (selected) kbColors.actionText else kbColors.keyText,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                TRANSLATE_LANGUAGES.forEach { lang ->
                    val currentCode = if (pickerSide == TranslatePickerSide.SOURCE) sourceLang else targetLang
                    val selected = currentCode == lang.code
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) kbColors.actionSurface else kbColors.cardSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                if (pickerSide == TranslatePickerSide.SOURCE) {
                                    sourceLang = lang.code
                                } else {
                                    targetLang = lang.code
                                }
                                pickerSide = TranslatePickerSide.NONE
                            }
                    ) {
                        Text(
                            text = if (isDe) lang.labelDe else lang.labelEn,
                            color = if (selected) kbColors.actionText else kbColors.keyText,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // Dark rounded translate input pill (#0E1016)
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = inputBoxBg,
            border = BorderStroke(1.dp, kbColors.keyBorder),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = stringResource(R.string.translate_input_placeholder),
                                color = kbColors.keyHintText,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = inputField,
                            onValueChange = { next ->
                                if (next.text.length <= MAX_TRANSLATE_INPUT_LENGTH) {
                                    inputField = next
                                    speechState = TranslateSpeechStateMachine.onInputEdited(speechState, next.text)
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
                            textStyle = TextStyle(color = kbColors.keyText, fontSize = 14.5.sp),
                            cursorBrush = SolidColor(kbColors.actionSurface),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (inputText.isNotEmpty() || speechState.hasPendingPreview) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    cancelSpeechPreview(clearInput = true)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_close),
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    // Mic button (Issues #350-#352): records speech, keeps a
                    // visible source-text preview alongside the translated
                    // output, supports cancel without commit and 1-tap Undo.
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(
                                if (micState == TranslateMicState.RECORDING) {
                                    kbColors.actionSurface
                                } else {
                                    kbColors.modifierSurface
                                }
                            )
                            .clickable(role = Role.Button) { handleMicTap() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = stringResource(R.string.cd_voice_mic),
                            tint = if (micState == TranslateMicState.RECORDING) {
                                kbColors.actionText
                            } else {
                                kbColors.modifierText
                            },
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                // Source-text preview while dictating or waiting for commit,
                // plus Cancel (clears pending preview, inserts nothing) and
                // 1-tap Undo (restores exact prior text snapshot after commit).
                val activeSourcePreview = speechState.sourcePreviewText.ifBlank { inputText }
                val showSourcePreviewRow =
                    (speechState.isRecording && activeSourcePreview.isNotEmpty()) ||
                        (speechState.phase == TranslateSpeechPhase.TRANSLATING && activeSourcePreview.isNotEmpty()) ||
                        speechState.canUndoCommit
                if (showSourcePreviewRow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (speechState.isRecording) kbColors.actionSurface
                                    else kbColors.keyHintText.copy(alpha = 0.6f)
                                )
                        )
                        Text(
                            text = if (speechState.canUndoCommit && !speechState.isRecording) {
                                stringResource(R.string.btn_undo)
                            } else {
                                activeSourcePreview
                            },
                            color = kbColors.keyHintText,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (speechState.canUndoCommit) {
                            IconButton(
                                onClick = {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    performUndo()
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Undo,
                                    contentDescription = stringResource(R.string.btn_undo),
                                    tint = kbColors.actionSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (speechState.isRecording || speechState.phase == TranslateSpeechPhase.TRANSLATING) {
                            IconButton(
                                onClick = {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    cancelSpeechPreview(clearInput = false)
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.btn_cancel),
                                    tint = kbColors.keyHintText,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }

                // Live translated preview alongside source preview before commit
                val pending = speechState.pendingTranslation
                val translatedText = pending?.translatedText?.takeIf { it.isNotBlank() }
                    ?: translatedOutput?.rewrittenText?.takeIf { it.isNotBlank() }
                val previewSourceText = pending?.sourceText?.takeIf { it.isNotBlank() }
                    ?: speechState.sourcePreviewText.takeIf { it.isNotBlank() }
                val noteText = speechState.statusNote?.takeIf { it.isNotBlank() }
                    ?: translatedOutput?.fallbackNote?.takeIf { it.isNotBlank() }
                if (translatedText != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(kbColors.actionSurface.copy(alpha = 0.16f))
                            .clickable(role = Role.Button) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                commitPreviewOrOutput(translatedText, previewSourceText)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!previewSourceText.isNullOrBlank() && previewSourceText != translatedText) {
                                Text(
                                    text = previewSourceText,
                                    color = kbColors.keyHintText,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = translatedText,
                                color = kbColors.actionSurface,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                cancelSpeechPreview(clearInput = false)
                            },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.btn_cancel),
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = stringResource(R.string.btn_apply),
                            tint = kbColors.actionSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else if (noteText != null && !isTranslating) {
                    Text(
                        text = noteText,
                        color = kbColors.keyHintText,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Embedded keyboard underneath
        val translateGridPrefs = remember(prefs) {
            prefs.copy(showNumberRow = false, oneHandedMode = OneHandedMode.OFF, glideTypingEnabled = false)
        }
        KeyboardGrid(
            prefs = translateGridPrefs,
            layoutPage = keyboardPage,
            shiftState = shiftState,
            imeActionLabel = KeyActionLabel.DONE,
            onKeyPress = { key, output ->
                when (key.type) {
                    KeyActionType.SHIFT -> {
                        val res = resolveShiftTap(
                            currentState = shiftState,
                            activatedByAutoCap = false,
                            lastManualTapUptimeMs = lastShiftTapMsHolder[0],
                            nowUptimeMs = android.os.SystemClock.uptimeMillis()
                        )
                        shiftState = res.nextState
                        lastShiftTapMsHolder[0] = res.lastManualTapUptimeMs
                    }
                    KeyActionType.BACKSPACE -> handleBackspace()
                    KeyActionType.SYMBOLS_TOGGLE -> keyboardPage = if (keyboardPage == KeyboardLayoutPage.LETTERS) {
                        KeyboardLayoutPage.SYMBOLS
                    } else KeyboardLayoutPage.LETTERS
                    KeyActionType.SYMBOLS_EXT_TOGGLE -> keyboardPage = if (keyboardPage == KeyboardLayoutPage.SYMBOLS_EXT) {
                        KeyboardLayoutPage.SYMBOLS
                    } else KeyboardLayoutPage.SYMBOLS_EXT
                    KeyActionType.NUMPAD_TOGGLE -> keyboardPage = if (keyboardPage == KeyboardLayoutPage.NUMPAD) {
                        KeyboardLayoutPage.SYMBOLS
                    } else KeyboardLayoutPage.NUMPAD
                    KeyActionType.LANGUAGE_SWITCH -> onSwitchLanguage()
                    KeyActionType.ENTER -> runImmediateTranslateOrCommit()
                    KeyActionType.SPACE -> replaceSelection(" ")
                    KeyActionType.EMOJI_PANEL -> onBack()
                    KeyActionType.CHAR, KeyActionType.COMMA, KeyActionType.PERIOD -> {
                        replaceSelection(output)
                        if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF
                    }
                }
            },
            onSwipeWord = { _, _ -> },
            onCursorMove = { dx, _ ->
                if (dx != 0 && inputField.text.isNotEmpty()) {
                    val cur = inputField.selection.end.coerceIn(0, inputField.text.length)
                    val target = runCatching {
                        Character.offsetByCodePoints(inputField.text, cur, dx)
                    }.getOrElse {
                        if (dx > 0) inputField.text.length else 0
                    }.coerceIn(0, inputField.text.length)
                    inputField = inputField.copy(selection = TextRange(target))
                }
            },
            onDeletePreviousWord = {
                val start = TRAILING_TRANSLATE_WORD.find(inputField.text.take(inputField.selection.min))?.range?.first
                if (start == null) handleBackspace() else replaceSelection("", start)
            },
            onSwitchLanguage = onSwitchLanguage,
            onToggleOneHandedSide = {},
            onExitOneHanded = {}
        )
    }
}
