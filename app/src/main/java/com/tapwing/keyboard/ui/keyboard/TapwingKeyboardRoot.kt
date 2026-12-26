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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SplitKeyboardMode
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.ime.InlineAutofillStripState
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.TapwingMotion
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.undo.UndoSnapshot
import com.tapwing.keyboard.util.runCatchingCancellable
import com.tapwing.keyboard.voice.VoiceUiState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Root IME keyboard composable.
 *
 * Stability contract (audited under Kotlin 2.5 Strong Skipping Mode, Issue #363):
 * - No `@Immutable`/`@Stable` types are declared in this file.
 * - Collection parameters (`suggestions`, `snippets`, `recentEmojis`, `emojiSkinTones`)
 *   and flows (`voiceStateFlow`, `clipsFlow`, `modelInstallStatesFlow`) are intentionally
 *   left unannotated so Strong Skipping compares them by reference (`===`) instead of
 *   running deep `.equals()` scans; do not wrap them in `@Immutable` raw-collection holders.
 * - Callback bundles (`*Callbacks`) hold function references only and remain `@Immutable`.
 * - External `@Immutable` models passed through this root (`TapwingPrefs`) are audited
 *   separately from this file; `InlineAutofillStripState` is intentionally unannotated.
 */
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
    voiceStateFlow: StateFlow<VoiceUiState>,
    writingSourceText: String,
    writingOutput: WritingToolsOutput?,
    writingLoading: Boolean,
    writingAction: WritingAction?,
    activeCloudLabel: String? = null,
    clipsFlow: StateFlow<List<ClipboardClip>>,
    clipsAllowed: Boolean,
    textEditSelectionActive: Boolean,
    reduceAnimations: Boolean = false,
    pendingVoiceDraft: String? = null,
    modelInstallStatesFlow: StateFlow<Map<String, ModelInstallState>>,
    bannerTrackedModelId: String? = null,
    bannerDismissedModelId: String? = null,
    onVoiceBannerInstalled: (String) -> Unit = {},
    inlineTranslateEnabled: Boolean = false,
    inlineTranslateTargetLocale: String = "en",
    inlineTranslatePreview: String = "",
    inlineTranslateLoading: Boolean = false,
    editorGeneration: Long = 0L,
    onTranslateSpeech: (suspend (sourceText: String, sourceLocale: String, targetLocale: String) -> WritingToolsOutput)? = null,
    onStartVoiceDictation: ((onTranscript: (String) -> Unit, onError: (String?) -> Unit) -> Unit)? = null,
    onStopVoiceDictation: () -> Unit = {},
    onCancelVoiceDictation: () -> Unit = {},
    onCommitTranslatedWithUndo: ((translatedText: String, sourceText: String) -> Unit)? = null,
    onUndoCommittedTranslation: (() -> Boolean)? = null,
    inputCallbacks: KeyboardInputCallbacks,
    clipboardCallbacks: ClipboardCallbacks,
    voiceCallbacks: VoiceCallbacks,
    panelCallbacks: PanelNavigationCallbacks
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedHideKeyboard = panelCallbacks.onHideKeyboard
    // Structural voice state only: rms-only emissions are filtered out, so
    // this root (and KeyboardGrid below it) never invalidates at 20 Hz.
    // Raw rmsDb is collected only inside VoiceToolbarRow.
    // Structural StateFlow: rms-only emissions are filtered out before
    // they reach a StateFlow, so this scope does not invalidate at 20 Hz.
    val structuralScope = rememberCoroutineScope()
    val structuralVoiceStateFlow = remember(voiceStateFlow, structuralScope) {
        voiceStateFlow.map { structuralVoiceState(it) }
            .distinctUntilChanged()
            .stateIn(structuralScope, SharingStarted.WhileSubscribed(), VoiceUiState())
    }
    val voiceState by structuralVoiceStateFlow.collectAsState()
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
            val configuration = androidx.compose.ui.platform.LocalConfiguration.current
            val orientation = configuration.orientation
            val foldPosture by produceState(
                initialValue = FoldPosture.NONE,
                key1 = baseCtx,
                key2 = prefs.splitKeyboardMode
            ) {
                if (prefs.splitKeyboardMode != SplitKeyboardMode.AUTO) {
                    value = FoldPosture.NONE
                    return@produceState
                }
                val tracker = runCatchingCancellable {
                    WindowInfoTracker.getOrCreate(baseCtx)
                }.getOrNull() ?: return@produceState
                runCatchingCancellable {
                    tracker.windowLayoutInfo(baseCtx)
                        .map(::extractFoldPosture)
                        .distinctUntilChanged()
                        .collect { posture ->
                            value = posture
                        }
                }
            }
            val effectiveSplitMode = resolveEffectiveSplitKeyboardMode(
                mode = prefs.splitKeyboardMode,
                smallestScreenWidthDp = configuration.smallestScreenWidthDp,
                foldPosture = foldPosture
            )
            val effectiveKeyboardPrefs = remember(prefs, effectiveSplitMode) {
                if (prefs.splitKeyboardMode == effectiveSplitMode) {
                    prefs
                } else {
                    prefs.copy(splitKeyboardMode = effectiveSplitMode)
                }
            }
            val keysHeightPxState = remember(orientation) { mutableIntStateOf(0) }
            val isFloating = prefs.floatingKeyboardEnabled
            val floatingOffsetXDpState = remember(prefs.floatingKeyboardOffsetXDp) {
                mutableFloatStateOf(prefs.floatingKeyboardOffsetXDp.toFloat())
            }
            val floatingOffsetYDpState = remember(prefs.floatingKeyboardOffsetYDp) {
                mutableFloatStateOf(prefs.floatingKeyboardOffsetYDp.toFloat())
            }
            var floatingWidthPercent by remember(prefs.floatingKeyboardWidthPercent) {
                mutableIntStateOf(clampFloatingWidthPercent(prefs.floatingKeyboardWidthPercent))
            }
            val footerReserveDp = if (prefs.showBottomNavBar) KEYBOARD_FOOTER_HEIGHT_DP else 0f
            val needsFloatingBounds = isFloating || panelMode == KeyboardPanelMode.RESIZE
            val measuredKbHeightDp = if (needsFloatingBounds && keysHeightPxState.intValue > 0) {
                with(density) { keysHeightPxState.intValue.toDp().value }
            } else {
                270f
            }
            val floatingTotalHeightDp = measuredKbHeightDp + FLOATING_HANDLE_HEIGHT_DP + footerReserveDp + navBarBottom.value
            val screenWidthDp = configuration.screenWidthDp.toFloat()
            val screenHeightDp = configuration.screenHeightDp.toFloat()
            // Read only width/max-offset bounds in Composition; live drag offsets
            // are deferred into Layout/offset lambdas so dragging never recomposes root.
            val floatingBounds = computeFloatingKeyboardBounds(
                screenWidthDp = screenWidthDp,
                screenHeightDp = screenHeightDp,
                keyboardHeightDp = floatingTotalHeightDp,
                widthPercent = floatingWidthPercent,
                offsetXDp = 0f,
                offsetYDp = 0f
            )
            val persistFloatingPrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit = remember(baseCtx, structuralScope) {
                { transform ->
                    structuralScope.launch(Dispatchers.IO) {
                        runCatchingCancellable {
                            TapwingPreferencesRepository.getInstance(baseCtx.applicationContext).update(transform)
                        }
                    }
                }
            }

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

            val outerModifier = if (isFloating) {
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = navBarBottom)
                    .layout { measurable, constraints ->
                        val liftPx = floatingOffsetYDpState.floatValue
                            .coerceIn(0f, floatingBounds.maxOffsetYDp)
                            .dp.roundToPx()
                        val minH = (constraints.minHeight - liftPx).coerceAtLeast(0)
                        val maxH = if (constraints.hasBoundedHeight) {
                            (constraints.maxHeight - liftPx).coerceAtLeast(minH)
                        } else {
                            Constraints.Infinity
                        }
                        val placeable = measurable.measure(
                            constraints.copy(minHeight = minH, maxHeight = maxH)
                        )
                        val height = (placeable.height + liftPx)
                            .coerceIn(constraints.minHeight, constraints.maxHeight)
                        layout(placeable.width, height) {
                            placeable.placeRelative(0, 0)
                        }
                    }
            } else {
                Modifier.fillMaxWidth()
            }
            val cardShape = RoundedCornerShape(24.dp)
            val cardContent: @Composable () -> Unit = {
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
                        .padding(bottom = if (isFloating) 0.dp else navBarBottom)
                ) {
                if (isFloating) {
                    FloatingDragHandleBar(
                        widthPercent = floatingBounds.widthPercent,
                        hapticFeedback = prefs.hapticFeedback,
                        screenWidthDp = screenWidthDp,
                        screenHeightDp = screenHeightDp,
                        keyboardHeightDp = floatingTotalHeightDp,
                        currentOffsetXDpProvider = { floatingOffsetXDpState.floatValue },
                        currentOffsetYDpProvider = { floatingOffsetYDpState.floatValue },
                        maxOffsetXDp = floatingBounds.maxOffsetXDp,
                        maxOffsetYDp = floatingBounds.maxOffsetYDp,
                        onDragPreview = { nextX, nextY ->
                            floatingOffsetXDpState.floatValue = nextX
                            floatingOffsetYDpState.floatValue = nextY
                        },
                        onDragCommit = { finalX, finalY ->
                            floatingOffsetXDpState.floatValue = finalX
                            floatingOffsetYDpState.floatValue = finalY
                            persistFloatingPrefs {
                                it.copy(
                                    floatingKeyboardOffsetXDp = clampFloatingOffsetXDp(finalX.roundToInt()),
                                    floatingKeyboardOffsetYDp = clampFloatingOffsetYDp(finalY.roundToInt())
                                )
                            }
                        },
                        onAdjustWidth = { deltaPercent ->
                            val nextWidth = clampFloatingWidthPercent(floatingBounds.widthPercent + deltaPercent)
                            floatingWidthPercent = nextWidth
                            val recomputed = computeFloatingKeyboardBounds(
                                screenWidthDp = screenWidthDp,
                                screenHeightDp = screenHeightDp,
                                keyboardHeightDp = floatingTotalHeightDp,
                                widthPercent = nextWidth,
                                offsetXDp = floatingOffsetXDpState.floatValue,
                                offsetYDp = floatingOffsetYDpState.floatValue
                            )
                            floatingOffsetXDpState.floatValue = recomputed.offsetXDp
                            persistFloatingPrefs {
                                it.copy(
                                    floatingKeyboardWidthPercent = nextWidth,
                                    floatingKeyboardOffsetXDp = clampFloatingOffsetXDp(recomputed.offsetXDp.roundToInt())
                                )
                            }
                        },
                        onDock = {
                            persistFloatingPrefs { it.copy(floatingKeyboardEnabled = false) }
                        }
                    )
                } else if (kbColors.appleLiquidGlass) {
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
                    val needsPanelHeight = mode != KeyboardPanelMode.KEYS &&
                        mode != KeyboardPanelMode.VOICE_ONBOARDING &&
                        mode != KeyboardPanelMode.WRITING_ONBOARDING &&
                        mode != KeyboardPanelMode.RESIZE &&
                        mode != KeyboardPanelMode.TRANSLATE
                    val panelHeight = if (needsPanelHeight) {
                        val measuredH = keysHeightPxState.intValue
                        if (measuredH > 0) with(density) { measuredH.toDp() } else 270.dp
                    } else {
                        270.dp
                    }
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
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                    ) {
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
                                    FloatingModeToggleStrip(
                                        isFloating = isFloating,
                                        hapticFeedback = prefs.hapticFeedback,
                                        onToggle = {
                                            persistFloatingPrefs {
                                                it.copy(floatingKeyboardEnabled = !it.floatingKeyboardEnabled)
                                            }
                                        }
                                    )
                                }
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
                                    clipsFlow = clipsFlow,
                                    clipsAllowed = clipsAllowed,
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
                                // Collected only while the snippets panel is visible.
                                val clips by clipsFlow.collectAsState()
                                val latestClipText = if (clipsAllowed) {
                                    clips.firstOrNull { !it.isImage }?.text.orEmpty()
                                } else {
                                    ""
                                }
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
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    FloatingResizeControlsStrip(
                                        isFloating = isFloating,
                                        widthPercent = floatingBounds.widthPercent,
                                        hapticFeedback = prefs.hapticFeedback,
                                        onToggleFloating = {
                                            persistFloatingPrefs {
                                                it.copy(floatingKeyboardEnabled = !it.floatingKeyboardEnabled)
                                            }
                                        },
                                        onAdjustWidth = { deltaPercent ->
                                            val nextWidth = clampFloatingWidthPercent(
                                                floatingBounds.widthPercent + deltaPercent
                                            )
                                            floatingWidthPercent = nextWidth
                                            val recomputed = computeFloatingKeyboardBounds(
                                                screenWidthDp = screenWidthDp,
                                                screenHeightDp = screenHeightDp,
                                                keyboardHeightDp = floatingTotalHeightDp,
                                                widthPercent = nextWidth,
                                                offsetXDp = floatingOffsetXDpState.floatValue,
                                                offsetYDp = floatingOffsetYDpState.floatValue
                                            )
                                            floatingOffsetXDpState.floatValue = recomputed.offsetXDp
                                            persistFloatingPrefs {
                                                it.copy(
                                                    floatingKeyboardWidthPercent = nextWidth,
                                                    floatingKeyboardOffsetXDp = clampFloatingOffsetXDp(
                                                        recomputed.offsetXDp.roundToInt()
                                                    )
                                                )
                                            }
                                        },
                                        onCenterReset = {
                                            floatingOffsetXDpState.floatValue = 0f
                                            floatingOffsetYDpState.floatValue = 0f
                                            floatingWidthPercent = FLOATING_WIDTH_DEFAULT_PERCENT
                                            persistFloatingPrefs {
                                                it.copy(
                                                    floatingKeyboardWidthPercent = FLOATING_WIDTH_DEFAULT_PERCENT,
                                                    floatingKeyboardOffsetXDp = 0,
                                                    floatingKeyboardOffsetYDp = 0
                                                )
                                            }
                                        }
                                    )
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
                                    onSwitchLanguage = inputCallbacks.onSwitchLanguage,
                                    onTranslateSpeech = onTranslateSpeech,
                                    onStartVoiceDictation = onStartVoiceDictation,
                                    onStopVoiceDictation = onStopVoiceDictation,
                                    onCancelVoiceDictation = onCancelVoiceDictation,
                                    onCommitTranslatedWithUndo = onCommitTranslatedWithUndo,
                                    onUndoCommittedTranslation = onUndoCommittedTranslation
                                )
                            }
                            KeyboardPanelMode.KEYS -> {
                                val altPopupVisibleState = remember { mutableStateOf(false) }
                                val altPopupVisible = altPopupVisibleState.value
                                // Non-snapshot holder: suggestion changes update the
                                // weights without invalidating KeyboardGrid. Keys
                                // read the current map only on pointer down.
                                val nextCharWeightsRef = remember { AtomicReference<Map<Char, Float>>(emptyMap()) }
                                val computedNextCharWeights = remember(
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
                                SideEffect { nextCharWeightsRef.set(computedNextCharWeights) }
                                val nextCharWeightsProvider: () -> Map<Char, Float> =
                                    remember { { nextCharWeightsRef.get() } }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onSizeChanged {
                                            if (!((voiceState.isListening || voiceState.isProcessing) && voiceState.isMinimized)) {
                                                keysHeightPxState.intValue = it.height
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
                                        voiceStateFlow = voiceStateFlow,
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
                                        modelInstallStatesFlow = modelInstallStatesFlow,
                                        bannerTrackedModelId = bannerTrackedModelId,
                                        bannerDismissedModelId = bannerDismissedModelId,
                                        onVoiceBannerInstalled = onVoiceBannerInstalled,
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
                                            prefs = effectiveKeyboardPrefs,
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
                                            onAltPopupVisibilityChanged = remember {
                                                { visible -> altPopupVisibleState.value = visible }
                                            },
                                            nextCharWeightsProvider = nextCharWeightsProvider,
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

                if (!isFloating && prefs.keyboardBottomLiftDp > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(prefs.keyboardBottomLiftDp.dp)
                    )
                }

                if (prefs.showBottomNavBar && panelMode == KeyboardPanelMode.KEYS) {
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
            Box(
                modifier = outerModifier,
                contentAlignment = Alignment.BottomCenter
            ) {
                if (isFloating) {
                    Surface(
                        shape = cardShape,
                        color = Color.Transparent,
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.dp, kbColors.keyHintText.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .width(floatingBounds.widthDp.dp)
                            .offset {
                                val clampedX = floatingOffsetXDpState.floatValue
                                    .coerceIn(-floatingBounds.maxOffsetXDp, floatingBounds.maxOffsetXDp)
                                IntOffset(
                                    x = clampedX.dp.roundToPx(),
                                    y = 0
                                )
                            }
                    ) {
                        cardContent()
                    }
                } else {
                    cardContent()
                }
            }
        }
    }
}

@Composable
private fun FloatingDragHandleBar(
    widthPercent: Int,
    hapticFeedback: Boolean,
    screenWidthDp: Float,
    screenHeightDp: Float,
    keyboardHeightDp: Float,
    currentOffsetXDpProvider: () -> Float,
    currentOffsetYDpProvider: () -> Float,
    maxOffsetXDp: Float,
    maxOffsetYDp: Float,
    onDragPreview: (Float, Float) -> Unit,
    onDragCommit: (Float, Float) -> Unit,
    onAdjustWidth: (Int) -> Unit,
    onDock: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val density = LocalDensity.current
    val latestScreenW by rememberUpdatedState(screenWidthDp)
    val latestScreenH by rememberUpdatedState(screenHeightDp)
    val latestKbH by rememberUpdatedState(keyboardHeightDp)
    val latestWidthPercent by rememberUpdatedState(widthPercent)
    val latestOffsetXProvider by rememberUpdatedState(currentOffsetXDpProvider)
    val latestOffsetYProvider by rememberUpdatedState(currentOffsetYDpProvider)
    val latestMaxOffsetX by rememberUpdatedState(maxOffsetXDp)
    val latestMaxOffsetY by rememberUpdatedState(maxOffsetYDp)
    val latestOnPreview by rememberUpdatedState(onDragPreview)
    val latestOnCommit by rememberUpdatedState(onDragCommit)
    val latestDensity by rememberUpdatedState(density)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(FLOATING_HANDLE_HEIGHT_DP.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(enabled = widthPercent > FLOATING_WIDTH_MIN_PERCENT) {
                    if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onAdjustWidth(-FLOATING_WIDTH_STEP_PERCENT)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Remove,
                contentDescription = "Narrower",
                tint = if (widthPercent > FLOATING_WIDTH_MIN_PERCENT) {
                    kbColors.keyHintText
                } else {
                    kbColors.keyHintText.copy(alpha = 0.35f)
                },
                modifier = Modifier.size(16.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(FLOATING_HANDLE_HEIGHT_DP.dp)
                .pointerInput(Unit) {
                    var dragX = 0f
                    var dragY = 0f
                    detectDragGestures(
                        onDragStart = {
                            dragX = latestOffsetXProvider().coerceIn(-latestMaxOffsetX, latestMaxOffsetX)
                            dragY = latestOffsetYProvider().coerceIn(0f, latestMaxOffsetY)
                        },
                        onDragEnd = {
                            latestOnCommit(dragX, dragY)
                        },
                        onDragCancel = {
                            latestOnCommit(dragX, dragY)
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val pxToDp = latestDensity.density.coerceAtLeast(0.5f)
                            val bounds = applyFloatingDragDelta(
                                currentOffsetXDp = dragX,
                                currentOffsetYDp = dragY,
                                dragDeltaXDp = dragAmount.x / pxToDp,
                                dragDeltaYDp = dragAmount.y / pxToDp,
                                screenWidthDp = latestScreenW,
                                screenHeightDp = latestScreenH,
                                keyboardHeightDp = latestKbH,
                                widthPercent = latestWidthPercent
                            )
                            dragX = bounds.offsetXDp
                            dragY = bounds.offsetYDp
                            latestOnPreview(dragX, dragY)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(kbColors.keyHintText.copy(alpha = 0.55f))
            )
        }

        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(enabled = widthPercent < FLOATING_WIDTH_MAX_PERCENT) {
                    if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onAdjustWidth(FLOATING_WIDTH_STEP_PERCENT)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Wider",
                tint = if (widthPercent < FLOATING_WIDTH_MAX_PERCENT) {
                    kbColors.keyHintText
                } else {
                    kbColors.keyHintText.copy(alpha = 0.35f)
                },
                modifier = Modifier.size(16.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable {
                    if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onDock()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.VerticalAlignBottom,
                contentDescription = "Dock",
                tint = kbColors.keyHintText,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun FloatingModeToggleStrip(
    isFloating: Boolean,
    hapticFeedback: Boolean,
    onToggle: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        FilterChip(
            selected = isFloating,
            onClick = {
                if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onToggle()
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.OpenWith,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            label = {
                Text(
                    text = if (isFloating) "Floating: On" else "Floating",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isFloating) kbColors.actionSurface else kbColors.keyText
                )
            }
        )
    }
}

@Composable
private fun FloatingResizeControlsStrip(
    isFloating: Boolean,
    widthPercent: Int,
    hapticFeedback: Boolean,
    onToggleFloating: () -> Unit,
    onAdjustWidth: (Int) -> Unit,
    onCenterReset: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterChip(
            selected = isFloating,
            onClick = {
                if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onToggleFloating()
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.OpenWith,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            },
            label = {
                Text(text = "Floating", fontSize = 12.sp)
            }
        )
        if (isFloating) {
            Spacer(modifier = Modifier.weight(1f))
            Surface(
                shape = CircleShape,
                color = kbColors.cardSurface,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = widthPercent > FLOATING_WIDTH_MIN_PERCENT) {
                        if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onAdjustWidth(-FLOATING_WIDTH_STEP_PERCENT)
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Narrower",
                        tint = kbColors.keyText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = "$widthPercent%",
                fontSize = 12.sp,
                color = kbColors.keyHintText,
                fontWeight = FontWeight.Medium
            )
            Surface(
                shape = CircleShape,
                color = kbColors.cardSurface,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = widthPercent < FLOATING_WIDTH_MAX_PERCENT) {
                        if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onAdjustWidth(FLOATING_WIDTH_STEP_PERCENT)
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Wider",
                        tint = kbColors.keyText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Text(
                text = "Center",
                fontSize = 12.sp,
                color = kbColors.actionSurface,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        if (hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onCenterReset()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

internal const val KEYBOARD_FOOTER_HEIGHT_DP: Float = 44f

internal fun computeKeyboardFooterTotalHeightDp(
    navBarBottomDp: Float,
    footerRowDp: Float = KEYBOARD_FOOTER_HEIGHT_DP,
    showBottomNavBar: Boolean = true
): Float = navBarBottomDp.coerceAtLeast(0f) + if (showBottomNavBar) footerRowDp else 0f

private fun extractFoldPosture(layoutInfo: WindowLayoutInfo): FoldPosture {
    val snapshots = layoutInfo.displayFeatures
        .filterIsInstance<FoldingFeature>()
        .map { feature ->
            FoldFeatureSnapshot(
                orientation = when (feature.orientation) {
                    FoldingFeature.Orientation.VERTICAL -> FoldHingeOrientation.VERTICAL
                    else -> FoldHingeOrientation.HORIZONTAL
                },
                state = when (feature.state) {
                    FoldingFeature.State.HALF_OPENED -> FoldHingeState.HALF_OPENED
                    else -> FoldHingeState.FLAT
                },
                isSeparating = feature.isSeparating
            )
        }
    return classifyFoldPosture(snapshots)
}

