// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.graphics.BitmapFactory
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.emoji.LocalSticker
import com.tapwing.keyboard.ime.InlineAutofillStripState
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.TapwingMotion
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.undo.UndoSnapshot
import com.tapwing.keyboard.voice.VoiceUiState

@Composable
fun TapwingKeyboardRoot(
    prefs: TapwingPrefs,
    panelMode: KeyboardPanelMode,
    layoutPage: KeyboardLayoutPage,
    shiftState: ShiftState,
    imeActionLabel: KeyActionLabel,
    fieldContext: KeyboardFieldContext = KeyboardFieldContext.DEFAULT,
    isPasswordField: Boolean = false,
    suggestions: List<SuggestionChip>,
    isTyping: Boolean,
    proactiveUndo: UndoSnapshot?,
    recentScreenshot: RecentScreenshot?,

    clipboardPreview: String?,
    clipboardTimestamp: Long?,
    clipboardVerificationCode: Boolean,
    clipboardSensitive: Boolean = false,
    clipboardCategory: ClipboardCategory = ClipboardCategory.TEXT,
    onPasteClipboard: (Long) -> Unit,
    onDismissClipboard: (Long) -> Unit,
    inlineAutofillState: InlineAutofillStripState = InlineAutofillStripState(),
    snippets: List<TextSnippet> = emptyList(),
    recentEmojis: List<String> = emptyList(),
    voiceState: VoiceUiState,
    writingSourceText: String,
    writingOutput: WritingToolsOutput?,
    writingLoading: Boolean,
    writingAction: WritingAction?,
    activeCloudLabel: String? = null,
    clips: List<ClipboardClip>,
    textEditSelectionActive: Boolean,
    quickSearchInitial: String,
    reduceAnimations: Boolean = false,
    onKeyPress: (KeySpec, String) -> Unit,
    onSwipeWord: (List<SwipePoint>, List<KeyCenter>) -> Unit,
    onSwipePreview: ((List<SwipePoint>, List<KeyCenter>) -> Unit)? = null,
    onCursorMove: (Int, Int) -> Unit,
    onDeletePreviousWord: () -> Unit,
    onSwipeBackspaceEnd: () -> Unit = {},
    onSwipeBackspaceSelectDelta: ((Int) -> Unit)? = null,
    onSwipeBackspaceCommit: (() -> Unit)? = null,
    onHoldBackspaceChar: (() -> Unit)? = null,
    onOpenPasswordManager: (() -> Unit)? = null,
    pendingVoiceDraft: String? = null,
    onRestoreVoiceDraft: () -> Unit = {},
    onDismissVoiceDraft: () -> Unit = {},
    onSwitchLanguage: () -> Unit,
    onToggleOneHandedSide: () -> Unit,
    onExitOneHanded: () -> Unit,
    onSelectSuggestion: (SuggestionChip) -> Unit,
    onLongPressSuggestion: (SuggestionChip) -> Unit = {},
    onTriggerUndo: () -> Unit,
    onEditorUndo: () -> Unit,
    onDismissUndo: () -> Unit,
    onTapScreenshotChip: (RecentScreenshot) -> Unit,
    onTapScreenshotOcr: (RecentScreenshot) -> Unit,
    onDismissScreenshotChip: () -> Unit,


    onOpenToolsHub: () -> Unit,
    onOpenCustomizeBar: () -> Unit,
    onQuickAction: (QuickBarAction) -> Unit,
    onUpdateQuickBar: (List<QuickBarAction>) -> Unit,
    onResetQuickBar: () -> Unit,
    onCloseSubPanel: () -> Unit,
    onOpenWritingTools: () -> Unit,
    onOpenTranslate: () -> Unit = {},
    onTranslateText: suspend (String, String) -> WritingToolsOutput = { _, _ -> WritingToolsOutput("", "On-Device") },
    onCommitTranslatedText: (String) -> Unit = {},
    onWritingOnboardingContinue: () -> Unit,
    onRunWritingAction: (WritingAction) -> Unit,
    onApplyWritingResult: (String) -> Unit,
    onOpenClipboard: () -> Unit,
    onToggleClipboardEnabled: ((Boolean) -> Unit)? = null,
    onOpenSnippets: () -> Unit = {},
    onInsertSnippet: (TextSnippet, String) -> Unit = { _, _ -> },
    onPasteClip: (ClipboardClip) -> Unit,
    onPasteClipboardRawText: ((String, Boolean) -> Unit)? = null,
    onPasteClipOcr: (ClipboardClip) -> Unit,
    onTogglePinClip: (ClipboardClip) -> Unit,
    onDeleteClip: (ClipboardClip) -> Unit,
    onClearUnpinnedClips: () -> Unit,
    onEditClip: (ClipboardClip, String) -> Boolean = { _, _ -> false },
    onAddManualClip: (String, Boolean) -> Boolean = { _, _ -> false },
    onBatchSetPinnedClips: (Set<String>, Boolean) -> Unit = { _, _ -> },
    onBatchDeleteClips: (Set<String>) -> List<ClipboardClip> = { emptyList() },
    onDeleteClipWithUndo: ((ClipboardClip) -> ClipboardClip?)? = null,
    onClearUnpinnedWithUndo: (() -> List<ClipboardClip>)? = null,
    onRestoreClips: (List<ClipboardClip>) -> Unit = {},
    onOpenResize: () -> Unit,
    onUpdateScalePercent: (Int) -> Unit,
    onUpdateBottomLiftDp: (Int) -> Unit,
    onResetResize: () -> Unit,
    onOpenTextEdit: () -> Unit,
    onToggleTextEditSelection: () -> Unit,
    onTextEditAction: (TextEditAction) -> Unit,
    onOpenScanText: () -> Unit,
    onOpenEmoji: () -> Unit,
    onInsertEmoji: (String) -> Unit,
    onInsertSticker: (LocalSticker) -> Unit = {},
    onBackspace: () -> Unit,
    onCycleOneHanded: () -> Unit,
    onToggleIncognito: () -> Unit,
    onOpenQuickSearch: () -> Unit,
    onInsertSearchLink: (String) -> Unit,
    onOpenSearch: (String) -> Unit,
    onToggleAppleMode: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartVoice: () -> Unit,
    onVoiceOnboardingGetStarted: () -> Unit,
    onFinishVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onToggleVoiceMinimize: () -> Unit,
    onToggleVoicePause: () -> Unit = {},
    onToggleVoiceMultilingual: () -> Unit = {},
    onQuickVoicePolish: (WritingAction) -> Unit = {},
    onShowRawTranscript: () -> Unit = {},
    onDismissVoiceError: () -> Unit = {},
    onRetryVoice: () -> Unit = {},
    onOpenVoiceModelDownload: () -> Unit = {},
    inlineTranslateEnabled: Boolean = false,
    inlineTranslateTargetLocale: String = "en",
    inlineTranslatePreview: String = "",
    inlineTranslateLoading: Boolean = false,
    onEnableInlineTranslate: (String) -> Unit = {},
    onApplyInlineTranslation: () -> Unit = {},
    onTriggerInlineTranslate: () -> Unit = {},
    onCloseInlineTranslate: () -> Unit = {},
    onHideKeyboard: () -> Unit
) {
    val baseCtx = LocalContext.current
    val localizedCtx = remember(baseCtx, prefs.appUiLocale) {
        KeyboardLocales.localizedContext(baseCtx, prefs.appUiLocale)
    }

    CompositionLocalProvider(LocalContext provides localizedCtx) {
        TapwingTheme(
            themeMode = prefs.themeMode,
            darkModePreference = prefs.darkMode,
            appleModeEnabled = prefs.appleModeEnabled,
            highContrast = prefs.highContrastKeys
        ) {
            val kbColors = LocalTapwingKeyboardColors.current
            val view = LocalView.current
            val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val footerHeight = KEYBOARD_FOOTER_HEIGHT_DP.dp
            val density = LocalDensity.current
            var keysHeightPx by remember { mutableIntStateOf(0) }
            val panelHeight = if (keysHeightPx > 0) with(density) { keysHeightPx.toDp() } else 270.dp

            val customBgBitmap by produceState<ImageBitmap?>(
                initialValue = null,
                key1 = prefs.customBackgroundImagePath
            ) {
                value = if (prefs.customBackgroundImagePath.isBlank()) {
                    null
                } else {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            BitmapFactory.decodeFile(prefs.customBackgroundImagePath)?.asImageBitmap()
                        }.getOrNull()
                    }
                }
            }

            val backgroundModifier = when {
                customBgBitmap != null -> Modifier.background(Color.Transparent)
                kbColors.appleLiquidGlass -> Modifier.background(
                    Brush.verticalGradient(
                        listOf(kbColors.boardBackground, kbColors.boardGradientBottom)
                    )
                )
                else -> Modifier.background(kbColors.boardBackground)
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                val bgBmp = customBgBitmap
                if (bgBmp != null) {
                    Image(
                        bitmap = bgBmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                    val scrimBase = if (kbColors.isDark) Color.Black else Color.White
                    val scrimAlpha = (prefs.customBackgroundDimPercent.coerceIn(30, 85) / 100f)
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(scrimBase.copy(alpha = scrimAlpha))
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(backgroundModifier)
                        .padding(bottom = navBarBottom)
                ) {
                if (kbColors.appleLiquidGlass) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.8.dp)
                            .background(kbColors.keyGlassHighlight)
                    )
                }

                AnimatedContent(
                    targetState = panelMode,
                    transitionSpec = {
                        if (reduceAnimations) {
                            (fadeIn(snap()) togetherWith fadeOut(snap())).using(
                                SizeTransform(clip = false) { _, _ -> snap<IntSize>() }
                            )
                        } else {
                            val spatialScale = TapwingMotion.defaultSpatial<Float>()
                            val spatialOffset = TapwingMotion.defaultSpatial<IntOffset>()
                            val spatialSize = TapwingMotion.defaultSpatial<IntSize>()
                            val effectsFade = TapwingMotion.fastEffects<Float>()
                            val enter = fadeIn(effectsFade) +
                                scaleIn(initialScale = 0.965f, animationSpec = spatialScale) +
                                slideInVertically(animationSpec = spatialOffset) { it / 26 }
                            val exit = fadeOut(effectsFade)
                            (enter togetherWith exit).using(
                                SizeTransform(clip = false) { _, _ -> spatialSize }
                            )
                        }
                    },
                    label = "keyboardPanelTransition"
                ) { mode ->
                    val lockedModifier = if (
                        mode == KeyboardPanelMode.KEYS ||
                        mode == KeyboardPanelMode.VOICE_ONBOARDING ||
                        mode == KeyboardPanelMode.WRITING_ONBOARDING ||
                        mode == KeyboardPanelMode.RESIZE ||
                        mode == KeyboardPanelMode.QUICK_SEARCH ||
                        mode == KeyboardPanelMode.CLIPBOARD ||
                        mode == KeyboardPanelMode.EMOJI ||
                        mode == KeyboardPanelMode.TRANSLATE
                    ) Modifier else Modifier.fillMaxWidth().height(panelHeight)
                    Box(modifier = lockedModifier) {
                        when (mode) {
                            KeyboardPanelMode.VOICE_ONBOARDING -> {
                                NaturalVoiceOnboardingSheet(
                                    onGetStarted = onVoiceOnboardingGetStarted,
                                    onDismiss = onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.WRITING_ONBOARDING -> {
                                WritingToolsOnboardingCard(
                                    onContinue = onWritingOnboardingContinue,
                                    onDismiss = onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.WRITING_TOOLS -> {
                                WritingToolsPanel(
                                    prefs = prefs,
                                    sourceText = writingSourceText,
                                    output = writingOutput,
                                    isLoading = writingLoading,
                                    selectedAction = writingAction,
                                    activeCloudLabel = activeCloudLabel,
                                    onBack = onCloseSubPanel,
                                    onRunAction = onRunWritingAction,
                                    onApplyResult = onApplyWritingResult,
                                    onUndoApplied = onTriggerUndo
                                )
                            }
                            KeyboardPanelMode.TOOLS_HUB -> {
                                ToolsHubPanel(
                                    prefs = prefs,
                                    onClose = onCloseSubPanel,
                                    onOpenCustomizeBar = onOpenCustomizeBar,
                                    onQuickAction = onQuickAction,
                                    onOpenWritingTools = onOpenWritingTools,
                                    onOpenTranslate = onOpenTranslate,
                                    onOpenClipboard = onOpenClipboard,
                                    onOpenSnippets = onOpenSnippets,
                                    onOpenResize = onOpenResize,
                                    onOpenTextEdit = onOpenTextEdit,
                                    onOpenScanText = onOpenScanText,
                                    onStartVoice = onStartVoice,
                                    onOpenEmoji = onOpenEmoji,
                                    onCycleOneHanded = onCycleOneHanded,
                                    onToggleIncognito = onToggleIncognito,
                                    onOpenQuickSearch = onOpenQuickSearch,
                                    onToggleAppleMode = onToggleAppleMode,
                                    onOpenSettings = onOpenSettings,
                                    onSwitchLanguage = onSwitchLanguage,
                                    onEditorUndo = onEditorUndo
                                )
                            }
                            KeyboardPanelMode.CUSTOMIZE_BAR -> {
                                QuickBarCustomizePanel(
                                    prefs = prefs,
                                    onUpdateQuickBar = onUpdateQuickBar,
                                    onResetQuickBar = onResetQuickBar,
                                    onDone = onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.CLIPBOARD -> {
                                ClipboardPanel(
                                    prefs = prefs,
                                    clips = clips,
                                    panelHeight = panelHeight,
                                    onBack = onCloseSubPanel,
                                    onPasteClip = onPasteClip,
                                    onPasteRawText = onPasteClipboardRawText,
                                    onPasteClipOcr = onPasteClipOcr,
                                    onTogglePin = onTogglePinClip,
                                    onDeleteClip = onDeleteClip,
                                    onClearUnpinned = onClearUnpinnedClips,
                                    onEditClip = onEditClip,
                                    onAddManualClip = onAddManualClip,
                                    onBatchSetPinned = onBatchSetPinnedClips,
                                    onBatchDelete = onBatchDeleteClips,
                                    onDeleteClipWithUndo = onDeleteClipWithUndo,
                                    onClearUnpinnedWithUndo = onClearUnpinnedWithUndo,
                                    onRestoreClips = onRestoreClips,
                                    onToggleClipboardEnabled = onToggleClipboardEnabled,
                                    onSwitchLanguage = onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.SNIPPETS -> {
                                val latestClipText = clips.firstOrNull { !it.isImage }?.text.orEmpty()
                                SnippetsPanel(
                                    prefs = prefs,
                                    snippets = snippets,
                                    latestClipboardText = latestClipText,
                                    onBack = onCloseSubPanel,
                                    onInsertSnippet = onInsertSnippet
                                )
                            }
                            KeyboardPanelMode.EMOJI -> {
                                EmojiPanel(
                                    prefs = prefs,
                                    recentEmojis = recentEmojis,
                                    panelHeight = panelHeight,
                                    onBack = onCloseSubPanel,
                                    onInsertEmoji = onInsertEmoji,
                                    onInsertSticker = onInsertSticker,
                                    onBackspace = onBackspace,
                                    onSwitchLanguage = onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.RESIZE -> {
                                KeyboardResizePanel(
                                    prefs = prefs,
                                    layoutPage = layoutPage,
                                    shiftState = shiftState,
                                    imeActionLabel = imeActionLabel,
                                    onScaleChange = onUpdateScalePercent,
                                    onBottomLiftChange = onUpdateBottomLiftDp,
                                    onReset = onResetResize,
                                    onDone = onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.TEXT_EDIT -> {
                                TextEditPanel(
                                    prefs = prefs,
                                    selectionActive = textEditSelectionActive,
                                    onBack = onCloseSubPanel,
                                    onToggleSelection = onToggleTextEditSelection,
                                    onAction = onTextEditAction,
                                    onUndo = onEditorUndo
                                )
                            }
                            KeyboardPanelMode.QUICK_SEARCH -> {
                                QuickSearchPanel(
                                    prefs = prefs,
                                    initialQuery = quickSearchInitial,
                                    onBack = onCloseSubPanel,
                                    onInsertSearchLink = onInsertSearchLink,
                                    onOpenSearch = onOpenSearch,
                                    onSwitchLanguage = onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.TRANSLATE -> {
                                TranslatePanel(
                                    prefs = prefs,
                                    onBack = onCloseSubPanel,
                                    onTranslateText = onTranslateText,
                                    onCommitTranslatedText = onCommitTranslatedText,
                                    onEnableInlineTranslate = onEnableInlineTranslate,
                                    onSwitchLanguage = onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.KEYS -> {
                                var altPopupVisible by remember { mutableStateOf(false) }
                                val nextCharWeights = remember(suggestions, isPasswordField) {
                                    if (isPasswordField || suggestions.isEmpty()) {
                                        emptyMap()
                                    } else {
                                        val weights = HashMap<Char, Float>(4)
                                        suggestions.take(3).forEachIndexed { idx, chip ->
                                            val pos = chip.replaceCharCount
                                            if (pos > 0 && chip.text.length > pos && !chip.isEmoji && !chip.isMath) {
                                                val ch = chip.text[pos].lowercaseChar()
                                                if (ch.isLetter()) {
                                                    val rankW = when (idx) {
                                                        0 -> 1.0f
                                                        1 -> 0.65f
                                                        else -> 0.4f
                                                    }
                                                    val prev = weights[ch] ?: 0f
                                                    if (rankW > prev) weights[ch] = rankW
                                                }
                                            }
                                        }
                                        weights
                                    }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged {
                                            if (!((voiceState.isListening || voiceState.isProcessing) && voiceState.isMinimized)) {
                                                keysHeightPx = it.height
                                            }
                                        }
                                ) {
                                    SuggestionStrip(
                                        prefs = prefs,
                                        suggestions = suggestions,
                                        proactiveUndo = proactiveUndo,
                                        recentScreenshot = recentScreenshot,
                                        activeCloudLabel = activeCloudLabel,

                                        clipboardPreview = clipboardPreview,
                                        clipboardTimestamp = clipboardTimestamp,
                                        clipboardVerificationCode = clipboardVerificationCode,
                                        clipboardSensitive = clipboardSensitive,
                                        clipboardCategory = clipboardCategory,
                                        onPasteClipboard = onPasteClipboard,
                                        onDismissClipboard = onDismissClipboard,
                                        inlineAutofillState = inlineAutofillState,
                                        isPasswordField = isPasswordField,
                                        suppressAutofillSurfaces = altPopupVisible || panelMode != KeyboardPanelMode.KEYS,
                                        onOpenPasswordManager = onOpenPasswordManager,
                                        pendingVoiceDraft = pendingVoiceDraft,
                                        onRestoreVoiceDraft = onRestoreVoiceDraft,
                                        onDismissVoiceDraft = onDismissVoiceDraft,
                                        voiceState = voiceState,
                                        isTyping = isTyping,
                                        onOpenToolsHub = onOpenToolsHub,
                                        onQuickAction = onQuickAction,
                                        onLongPressQuickBar = onOpenCustomizeBar,
                                        onSelectSuggestion = onSelectSuggestion,
                                        onLongPressSuggestion = onLongPressSuggestion,
                                        onTriggerUndo = onTriggerUndo,
                                        onDismissUndo = onDismissUndo,
                                        onTapScreenshotChip = onTapScreenshotChip,
                                        onTapScreenshotOcr = onTapScreenshotOcr,
                                        onDismissScreenshotChip = onDismissScreenshotChip,


                                        onStartVoice = onStartVoice,
                                        onFinishVoice = onFinishVoice,
                                        onCancelVoice = onCancelVoice,
                                        onToggleVoiceMinimize = onToggleVoiceMinimize,
                                        onToggleVoicePause = onToggleVoicePause,
                                        onToggleVoiceMultilingual = onToggleVoiceMultilingual,
                                        onQuickVoicePolish = onQuickVoicePolish,
                                        onShowRawTranscript = onShowRawTranscript,
                                        onDismissVoiceError = onDismissVoiceError,
                                        onRetryVoice = onRetryVoice,
                                        onOpenVoiceModelDownload = onOpenVoiceModelDownload,
                                        inlineTranslateEnabled = inlineTranslateEnabled,
                                        inlineTranslateTargetLocale = inlineTranslateTargetLocale,
                                        inlineTranslatePreview = inlineTranslatePreview,
                                        inlineTranslateLoading = inlineTranslateLoading,
                                        onApplyInlineTranslation = onApplyInlineTranslation,
                                        onTriggerInlineTranslate = onTriggerInlineTranslate,
                                        onCloseInlineTranslate = onCloseInlineTranslate,
                                        reduceAnimations = reduceAnimations
                                    )

                                    if (!((voiceState.isListening || voiceState.isProcessing) && voiceState.isMinimized)) {
                                        KeyboardGrid(
                                            prefs = prefs,
                                            layoutPage = layoutPage,
                                            shiftState = shiftState,
                                            imeActionLabel = imeActionLabel,
                                            fieldContext = fieldContext,
                                            isPasswordField = isPasswordField,
                                            reduceAnimations = reduceAnimations,
                                            onKeyPress = onKeyPress,
                                            onSwipeWord = onSwipeWord,
                                            onSwipePreview = onSwipePreview,
                                            onCursorMove = onCursorMove,
                                            onDeletePreviousWord = onDeletePreviousWord,
                                            onSwipeBackspaceEnd = onSwipeBackspaceEnd,
                                            onSwipeBackspaceSelectDelta = onSwipeBackspaceSelectDelta,
                                            onSwipeBackspaceCommit = onSwipeBackspaceCommit,
                                            onHoldBackspaceChar = onHoldBackspaceChar,
                                            onAltPopupVisibilityChanged = { visible -> altPopupVisible = visible },
                                            nextCharWeights = nextCharWeights,
                                            onSwitchLanguage = onSwitchLanguage,
                                            onToggleOneHandedSide = onToggleOneHandedSide,
                                            onExitOneHanded = onExitOneHanded
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (prefs.keyboardBottomLiftDp > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(prefs.keyboardBottomLiftDp.dp)
                    )
                }

                if (prefs.showBottomNavBar) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(footerHeight)
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 22.dp, top = 4.dp)
                                .width(52.dp)
                                .height(40.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = false, radius = 24.dp),
                                    onClick = {
                                        if (prefs.hapticFeedback) {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                        onSwitchLanguage()
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = stringResource(R.string.cd_switch_language),
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 30.dp, top = 4.dp)
                                .width(52.dp)
                                .height(40.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = false, radius = 24.dp),
                                    onClick = {
                                        if (prefs.hapticFeedback) {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                        onHideKeyboard()
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.cd_hide_keyboard),
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

internal const val KEYBOARD_FOOTER_HEIGHT_DP: Float = 44f

internal fun computeKeyboardFooterTotalHeightDp(
    navBarBottomDp: Float,
    footerRowDp: Float = KEYBOARD_FOOTER_HEIGHT_DP,
    showBottomNavBar: Boolean = true
): Float = navBarBottomDp.coerceAtLeast(0f) + if (showBottomNavBar) footerRowDp else 0f

