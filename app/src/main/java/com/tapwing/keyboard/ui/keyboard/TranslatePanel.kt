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
 * Inline Translate Panel matching Material 3 Expressive inline translation UX:
 * - Top bar: Back | Source language pill | Swap | Target language pill | Confirm/Apply
 * - Dark rounded input container ("Zum Übersetzen hier tippen") + live translated preview bar
 * - Embedded keyboard directly underneath for immediate typing.
 */
@Composable
fun TranslatePanel(
    prefs: TapwingPrefs,
    onBack: () -> Unit,
    onTranslateText: suspend (sourceText: String, targetLocale: String) -> WritingToolsOutput,
    onCommitTranslatedText: (String) -> Unit,
    onEnableInlineTranslate: (targetLocale: String) -> Unit = {},
    onSwitchLanguage: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val isDe = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
    val autoDetectLabel = stringResource(R.string.translate_detect_language)

    var sourceLang by remember { mutableStateOf("auto") }
    var targetLang by remember(prefs.activeLocale) { mutableStateOf(defaultTargetLocaleFor(prefs.activeLocale)) }
    var pickerSide by remember { mutableStateOf(TranslatePickerSide.NONE) }
    var inputField by remember { mutableStateOf(TextFieldValue("")) }
    var translatedOutput by remember { mutableStateOf<WritingToolsOutput?>(null) }
    var isTranslating by remember { mutableStateOf(false) }
    // UI-only mic state (Issue #350); STT wiring is #351.
    var micState by remember { mutableStateOf(TranslateMicState.IDLE) }

    var keyboardPage by remember { mutableStateOf(KeyboardLayoutPage.LETTERS) }
    var shiftState by remember { mutableStateOf(ShiftState.OFF) }
    val lastShiftTapMsHolder = remember { longArrayOf(0L) }

    val inputText = inputField.text

    // Debounced live translation as the user types
    LaunchedEffect(inputText, targetLang) {
        val trimmed = inputText.trim()
        if (trimmed.isEmpty()) {
            translatedOutput = null
            isTranslating = false
            return@LaunchedEffect
        }
        delay(550L)
        isTranslating = true
        try {
            translatedOutput = onTranslateText(trimmed, targetLang)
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
        val ready = translatedOutput?.rewrittenText?.takeIf { it.isNotBlank() }
        if (ready != null) {
            onCommitTranslatedText(ready)
            return
        }
        val trimmed = inputText.trim()
        if (trimmed.isEmpty() || isTranslating) return
        scope.launch {
            isTranslating = true
            try {
                val out = onTranslateText(trimmed, targetLang)
                translatedOutput = out
                if (out.rewrittenText.isNotBlank()) {
                    onCommitTranslatedText(out.rewrittenText)
                }
            } finally {
                isTranslating = false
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
                        text = translateLanguageDisplayName(sourceLang, isDe, autoDetectLabel),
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
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
                            textStyle = TextStyle(color = kbColors.keyText, fontSize = 14.5.sp),
                            cursorBrush = SolidColor(kbColors.actionSurface),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (inputText.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    inputField = TextFieldValue("")
                                    translatedOutput = null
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
                    // Mic button (Issue #350, UI only): toggles the
                    // ready/recording state; dictation itself is wired in
                    // #351. While recording, the source preview below shows
                    // the text that will be translated.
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
                            .clickable(role = Role.Button) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                micState = toggleTranslateMicState(micState)
                            },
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

                // Source-text preview while dictating (Issue #350). The
                // Undo button is a placeholder: it stays disabled until
                // #351 delivers transcripts that can be undone.
                if (micState == TranslateMicState.RECORDING && inputText.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(kbColors.actionSurface)
                        )
                        Text(
                            text = inputText,
                            color = kbColors.keyHintText,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Undo,
                                contentDescription = stringResource(R.string.btn_undo),
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Live translated preview or status hint
                val translatedText = translatedOutput?.rewrittenText?.takeIf { it.isNotBlank() }
                val noteText = translatedOutput?.fallbackNote?.takeIf { it.isNotBlank() }
                if (translatedText != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(kbColors.actionSurface.copy(alpha = 0.16f))
                            .clickable(role = Role.Button) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onCommitTranslatedText(translatedText)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = translatedText,
                            color = kbColors.actionSurface,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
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
