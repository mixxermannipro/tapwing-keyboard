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
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.TextSnippet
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
    inlineAutofillState: InlineAutofillStripState = InlineAutofillStripState(),
    snippets: List<TextSnippet> = emptyList(),
    recentEmojis: List<String> = emptyList(),
    emojiSkinTones: Map<String, String> = emptyMap(),
    voiceState: VoiceUiState,
    writingSourceText: String,
    writingOutput: WritingToolsOutput?,
    writingLoading: Boolean,
    writingAction: WritingAction?,
    activeCloudLabel: String? = null,
    clips: List<ClipboardClip>,
    textEditSelectionActive: Boolean,
    reduceAnimations: Boolean = false,
    pendingVoiceDraft: String? = null,
    voiceDownloadBannerState: VoiceBannerDownloadState? = null,
    inlineTranslateEnabled: Boolean = false,
    inlineTranslateTargetLocale: String = "en",
    inlineTranslatePreview: String = "",
    inlineTranslateLoading: Boolean = false,
    editorGeneration: Long = 0L,
    inputCallbacks: KeyboardInputCallbacks,
    clipboardCallbacks: ClipboardCallbacks,
    voiceCallbacks: VoiceCallbacks,
    panelCallbacks: PanelNavigationCallbacks
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedHideKeyboard = panelCallbacks.onHideKeyboard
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
            val orientation = androidx.compose.ui.platform.LocalConfiguration.current.orientation
            var keysHeightPx by remember(orientation) { mutableIntStateOf(0) }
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
                        mode == KeyboardPanelMode.CLIPBOARD ||
                        mode == KeyboardPanelMode.EMOJI ||
                        mode == KeyboardPanelMode.TRANSLATE
                    ) Modifier else Modifier.fillMaxWidth().height(panelHeight)
                    Box(modifier = lockedModifier) {
                        when (mode) {
                            KeyboardPanelMode.VOICE_ONBOARDING -> {
                                NaturalVoiceOnboardingSheet(
                                    onGetStarted = voiceCallbacks.onVoiceOnboardingGetStarted,
                                    onDismiss = panelCallbacks.onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.WRITING_ONBOARDING -> {
                                WritingToolsOnboardingCard(
                                    onContinue = panelCallbacks.onWritingOnboardingContinue,
                                    onDismiss = panelCallbacks.onCloseSubPanel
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
                                    onBack = panelCallbacks.onCloseSubPanel,
                                    onRunAction = panelCallbacks.onRunWritingAction,
                                    onApplyResult = panelCallbacks.onApplyWritingResult,
                                    onUndoApplied = inputCallbacks.onTriggerUndo
                                )
                            }
                            KeyboardPanelMode.TOOLS_HUB -> {
                                ToolsHubPanel(
                                    prefs = prefs,
                                    onClose = panelCallbacks.onCloseSubPanel,
                                    onOpenCustomizeBar = panelCallbacks.onOpenCustomizeBar,
                                    onQuickAction = panelCallbacks.onQuickAction,
                                    onOpenWritingTools = panelCallbacks.onOpenWritingTools,
                                    onOpenTranslate = panelCallbacks.onOpenTranslate,
                                    onOpenClipboard = panelCallbacks.onOpenClipboard,
                                    onOpenSnippets = panelCallbacks.onOpenSnippets,
                                    onOpenResize = panelCallbacks.onOpenResize,
                                    onOpenTextEdit = panelCallbacks.onOpenTextEdit,
                                    onStartVoice = voiceCallbacks.onStartVoice,
                                    onOpenEmoji = panelCallbacks.onOpenEmoji,
                                    onCycleOneHanded = panelCallbacks.onCycleOneHanded,
                                    onToggleIncognito = panelCallbacks.onToggleIncognito,
                                    onToggleAppleMode = panelCallbacks.onToggleAppleMode,
                                    onOpenSettings = panelCallbacks.onOpenSettings,
                                    onSwitchLanguage = inputCallbacks.onSwitchLanguage,
                                    onEditorUndo = inputCallbacks.onEditorUndo
                                )
                            }
                            KeyboardPanelMode.CUSTOMIZE_BAR -> {
                                QuickBarCustomizePanel(
                                    prefs = prefs,
                                    onUpdateQuickBar = panelCallbacks.onUpdateQuickBar,
                                    onResetQuickBar = panelCallbacks.onResetQuickBar,
                                    onDone = panelCallbacks.onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.CLIPBOARD -> {
                                ClipboardPanel(
                                    prefs = prefs,
                                    clips = clips,
                                    panelHeight = panelHeight,
                                    onBack = panelCallbacks.onCloseSubPanel,
                                    onPasteClip = clipboardCallbacks.onPasteClip,
                                    onPasteRawText = clipboardCallbacks.onPasteClipboardRawText,
                                    onPasteClipOcr = clipboardCallbacks.onPasteClipOcr,
                                    onTogglePin = clipboardCallbacks.onTogglePinClip,
                                    onDeleteClip = clipboardCallbacks.onDeleteClip,
                                    onClearUnpinned = clipboardCallbacks.onClearUnpinnedClips,
                                    onEditClip = clipboardCallbacks.onEditClip,
                                    onAddManualClip = clipboardCallbacks.onAddManualClip,
                                    onBatchSetPinned = clipboardCallbacks.onBatchSetPinnedClips,
                                    onBatchDelete = clipboardCallbacks.onBatchDeleteClips,
                                    onDeleteClipWithUndo = clipboardCallbacks.onDeleteClipWithUndo,
                                    onClearUnpinnedWithUndo = clipboardCallbacks.onClearUnpinnedWithUndo,
                                    onRestoreClips = clipboardCallbacks.onRestoreClips,
                                    onToggleClipboardEnabled = clipboardCallbacks.onToggleClipboardEnabled,
                                    onSwitchLanguage = inputCallbacks.onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.SNIPPETS -> {
                                val latestClipText = clips.firstOrNull { !it.isImage }?.text.orEmpty()
                                SnippetsPanel(
                                    prefs = prefs,
                                    snippets = snippets,
                                    latestClipboardText = latestClipText,
                                    onBack = panelCallbacks.onCloseSubPanel,
                                    onInsertSnippet = inputCallbacks.onInsertSnippet
                                )
                            }
                            KeyboardPanelMode.EMOJI -> {
                                EmojiPanel(
                                    prefs = prefs,
                                    recentEmojis = recentEmojis,
                                    emojiSkinTones = emojiSkinTones,
                                    panelHeight = panelHeight,
                                    onBack = panelCallbacks.onCloseSubPanel,
                                    onInsertEmoji = inputCallbacks.onInsertEmoji,
                                    onInsertSticker = inputCallbacks.onInsertSticker,
                                    onBackspace = inputCallbacks.onBackspace,
                                    onSwitchLanguage = inputCallbacks.onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.RESIZE -> {
                                KeyboardResizePanel(
                                    prefs = prefs,
                                    layoutPage = layoutPage,
                                    shiftState = shiftState,
                                    imeActionLabel = imeActionLabel,
                                    onScaleChange = panelCallbacks.onUpdateScalePercent,
                                    onBottomLiftChange = panelCallbacks.onUpdateBottomLiftDp,
                                    onOneHandedModeChange = panelCallbacks.onSetOneHandedMode,
                                    onReset = panelCallbacks.onResetResize,
                                    onDone = panelCallbacks.onCloseSubPanel
                                )
                            }
                            KeyboardPanelMode.TEXT_EDIT -> {
                                TextEditPanel(
                                    prefs = prefs,
                                    selectionActive = textEditSelectionActive,
                                    onBack = panelCallbacks.onCloseSubPanel,
                                    onToggleSelection = inputCallbacks.onToggleTextEditSelection,
                                    onAction = inputCallbacks.onTextEditAction,
                                    onUndo = inputCallbacks.onEditorUndo
                                )
                            }
                            KeyboardPanelMode.TRANSLATE -> {
                                TranslatePanel(
                                    prefs = prefs,
                                    onBack = panelCallbacks.onCloseSubPanel,
                                    onTranslateText = panelCallbacks.onTranslateText,
                                    onCommitTranslatedText = panelCallbacks.onCommitTranslatedText,
                                    onEnableInlineTranslate = panelCallbacks.onEnableInlineTranslate,
                                    onSwitchLanguage = inputCallbacks.onSwitchLanguage
                                )
                            }
                            KeyboardPanelMode.KEYS -> {
                                var altPopupVisible by remember { mutableStateOf(false) }
                                val nextCharWeights = remember(
                                    suggestions,
                                    isPasswordField,
                                    fieldContext,
                                    prefs.incognitoMode,
                                    prefs.activeLocale
                                ) {
                                    computeNextCharWeights(
                                        suggestions = suggestions,
                                        isPasswordField = isPasswordField,
                                        fieldContext = fieldContext,
                                        incognitoMode = prefs.incognitoMode,
                                        locale = prefs.activeLocale
                                    )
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
                                        onPasteClipboard = clipboardCallbacks.onPasteClipboard,
                                        onDismissClipboard = clipboardCallbacks.onDismissClipboard,
                                        inlineAutofillState = inlineAutofillState,
                                        isPasswordField = isPasswordField,
                                        suppressAutofillSurfaces = altPopupVisible || panelMode != KeyboardPanelMode.KEYS,
                                        onOpenPasswordManager = panelCallbacks.onOpenPasswordManager,
                                        pendingVoiceDraft = pendingVoiceDraft,
                                        onRestoreVoiceDraft = voiceCallbacks.onRestoreVoiceDraft,
                                        onDismissVoiceDraft = voiceCallbacks.onDismissVoiceDraft,
                                        voiceState = voiceState,
                                        isTyping = isTyping,
                                        onOpenToolsHub = panelCallbacks.onOpenToolsHub,
                                        onQuickAction = panelCallbacks.onQuickAction,
                                        onLongPressQuickBar = panelCallbacks.onOpenCustomizeBar,
                                        onSelectSuggestion = inputCallbacks.onSelectSuggestion,
                                        onLongPressSuggestion = inputCallbacks.onLongPressSuggestion,
                                        onTriggerUndo = inputCallbacks.onTriggerUndo,
                                        onDismissUndo = inputCallbacks.onDismissUndo,
                                        onTapScreenshotChip = clipboardCallbacks.onTapScreenshotChip,
                                        onTapScreenshotOcr = clipboardCallbacks.onTapScreenshotOcr,
                                        onDismissScreenshotChip = clipboardCallbacks.onDismissScreenshotChip,


                                        onStartVoice = voiceCallbacks.onStartVoice,
                                        onHoldStartVoice = voiceCallbacks.onHoldStartVoice,
                                        onHoldReleaseVoice = voiceCallbacks.onHoldReleaseVoice,
                                        onFinishVoice = voiceCallbacks.onFinishVoice,
                                        onCancelVoice = voiceCallbacks.onCancelVoice,
                                        onToggleVoiceMinimize = voiceCallbacks.onToggleVoiceMinimize,
                                        onToggleVoicePause = voiceCallbacks.onToggleVoicePause,
                                        onToggleVoiceMultilingual = voiceCallbacks.onToggleVoiceMultilingual,
                                        onQuickVoicePolish = voiceCallbacks.onQuickVoicePolish,
                                        onShowRawTranscript = voiceCallbacks.onShowRawTranscript,
                                        onDismissVoiceError = voiceCallbacks.onDismissVoiceError,
                                        onRetryVoice = voiceCallbacks.onRetryVoice,
                                        onOpenVoiceModelDownload = voiceCallbacks.onOpenVoiceModelDownload,
                                        voiceDownloadBannerState = voiceDownloadBannerState,
                                        onStartVoiceModelDownload = voiceCallbacks.onStartVoiceModelDownload,
                                        onCancelVoiceModelDownload = voiceCallbacks.onCancelVoiceModelDownload,
                                        onDismissVoiceBanner = voiceCallbacks.onDismissVoiceBanner,
                                        inlineTranslateEnabled = inlineTranslateEnabled,
                                        inlineTranslateTargetLocale = inlineTranslateTargetLocale,
                                        inlineTranslatePreview = inlineTranslatePreview,
                                        inlineTranslateLoading = inlineTranslateLoading,
                                        onApplyInlineTranslation = panelCallbacks.onApplyInlineTranslation,
                                        onTriggerInlineTranslate = panelCallbacks.onTriggerInlineTranslate,
                                        onCloseInlineTranslate = panelCallbacks.onCloseInlineTranslate,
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
                                            onKeyPress = inputCallbacks.onKeyPress,
                                            onSwipeWord = inputCallbacks.onSwipeWord,
                                            onSwipePreview = inputCallbacks.onSwipePreview,
                                            onCursorMove = inputCallbacks.onCursorMove,
                                            onDeletePreviousWord = inputCallbacks.onDeletePreviousWord,
                                            onSwipeBackspaceEnd = inputCallbacks.onSwipeBackspaceEnd,
                                            onSwipeBackspaceSelectDelta = inputCallbacks.onSwipeBackspaceSelectDelta,
                                            onSwipeBackspaceCommit = inputCallbacks.onSwipeBackspaceCommit,
                                            onSwipeBackspaceCancel = inputCallbacks.onSwipeBackspaceCancel,
                                            onHoldBackspaceChar = inputCallbacks.onHoldBackspaceChar,
                                            editorGeneration = editorGeneration,
                                            onAltPopupVisibilityChanged = { visible -> altPopupVisible = visible },
                                            nextCharWeights = nextCharWeights,
                                            onSwitchLanguage = inputCallbacks.onSwitchLanguage,
                                            onToggleOneHandedSide = panelCallbacks.onToggleOneHandedSide,
                                            onExitOneHanded = panelCallbacks.onExitOneHanded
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
                            .height(footerHeight),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(64.dp)
                                .height(38.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(bounded = false, radius = 24.dp),
                                    onClick = {
                                        if (prefs.hapticFeedback) {
                                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        }
                                        inputCallbacks.onSwitchLanguage()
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

