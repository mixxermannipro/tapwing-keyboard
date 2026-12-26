// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.emoji.StickerRenderer
import com.tapwing.keyboard.settings.SettingsActivity
import com.tapwing.keyboard.ui.keyboard.ClipboardCallbacks
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.KeyboardInputCallbacks
import com.tapwing.keyboard.ui.keyboard.PanelNavigationCallbacks
import com.tapwing.keyboard.ui.keyboard.VoiceCallbacks
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.TapwingKeyboardRoot
import com.tapwing.keyboard.ui.keyboard.TextEditAction
import com.tapwing.keyboard.undo.UndoReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface KeyboardServiceBridge {
    val context: Context
    val scope: CoroutineScope
    val prefs: TapwingPrefs
    val prefsLoaded: Boolean
    val uiState: ImeUiState
    val inputViewActive: Boolean
    val editorController: EditorSessionController
    val textCoordinator: TextInputCoordinator
    val clipboardController: ClipboardSessionController
    val writingCoordinator: WritingToolsCoordinator
    val voiceCoordinator: VoiceSessionCoordinator
    val autofillCoordinator: InlineAutofillCoordinator
    val textInputHost: TextInputHost
    val writingToolsEngine: WritingToolsEngine
    val modelManager: LocalModelManager
    fun activeDictionaryStore(): AdaptiveDictionaryStore
    fun activeStatsStore(): TypingStatsStore
    fun currentInputConnection(): InputConnection?
    fun currentInputEditorInfo(): EditorInfo?
    fun currentTarget(): TextTarget?
    fun updateUiState(transform: (ImeUiState) -> ImeUiState)
    fun updatePref(transform: (TapwingPrefs) -> TapwingPrefs)
    fun clipboardAllowed(): Boolean
    fun isCurrentEditor(generation: Long): Boolean
    fun syncClipboard(updateStrip: Boolean = true)
    fun syncWritingUiState()
    fun toggleLocale()
    fun cycleOneHanded()
    fun swapOneHandedSide()
    fun hideKeyboard()
    fun syncBackCallback(mode: KeyboardPanelMode)
}

internal fun attachViewTreeOwners(
    view: View?,
    lifecycleOwner: LifecycleOwner,
    viewModelStoreOwner: ViewModelStoreOwner,
    savedStateRegistryOwner: SavedStateRegistryOwner
) {
    view ?: return
    view.setViewTreeLifecycleOwner(lifecycleOwner)
    view.setViewTreeViewModelStoreOwner(viewModelStoreOwner)
    view.setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
}

internal fun updateWindowNavBarAppearance(window: Window?, prefs: TapwingPrefs, systemNightMode: Boolean) {
    val win = window ?: return
    runCatching {
        WindowCompat.setDecorFitsSystemWindows(win, false)
        val isDark = isDarkThemeForNavBar(prefs, systemNightMode)
        WindowInsetsControllerCompat(win, win.decorView).isAppearanceLightNavigationBars = !isDark
    }
}

internal class PanelBackSyncState {
    var registered: Boolean = false
    var callback: Any? = null

    fun sync(window: Window?, mode: KeyboardPanelMode, onCloseToKeys: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val dispatcher = runCatching { window?.onBackInvokedDispatcher }.getOrNull() ?: return
        val shouldRegister = shouldInterceptBackForPanel(mode)
        if (shouldRegister && !registered) {
            val cb = (callback as? android.window.OnBackInvokedCallback)
                ?: android.window.OnBackInvokedCallback { onCloseToKeys() }.also { callback = it }
            runCatching {
                dispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb
                )
                registered = true
            }
        } else if (!shouldRegister && registered) {
            (callback as? android.window.OnBackInvokedCallback)?.let { cb ->
                runCatching { dispatcher.unregisterOnBackInvokedCallback(cb) }
            }
            registered = false
        }
    }
}

internal fun isLocalInlineTranslateProvider(
    prefs: TapwingPrefs,
    isSensitiveOrIncognito: Boolean
): Boolean {
    val safePrimary = WritingToolsCoordinator.sanitizeProviderForPrivacy(
        provider = prefs.aiProvider,
        prefs = prefs,
        privateEditor = isSensitiveOrIncognito
    )
    return safePrimary !in WritingToolsEngine.CLOUD_PROVIDERS
}

internal fun shouldAutoRunInlineTranslate(
    inlineTranslateEnabled: Boolean,
    panelMode: KeyboardPanelMode,
    isSensitiveOrIncognito: Boolean,
    languageToolsAllowed: Boolean,
    prefs: TapwingPrefs,
    trailingLine: String,
    lastTranslatedHash: Int?,
    lastAppliedTranslation: String?
): Boolean {
    if (!inlineTranslateEnabled || panelMode != KeyboardPanelMode.KEYS) return false
    if (isSensitiveOrIncognito || !languageToolsAllowed) return false
    if (!isLocalInlineTranslateProvider(prefs, isSensitiveOrIncognito)) return false
    val trimmed = trailingLine.trim()
    if (trimmed.length < 2) return false
    if (lastAppliedTranslation != null && trimmed == lastAppliedTranslation.trim()) return false
    if (lastTranslatedHash != null && trimmed.hashCode() == lastTranslatedHash) return false
    return true
}

internal fun createKeyboardComposeView(
    bridge: KeyboardServiceBridge,
    lifecycleOwner: LifecycleOwner,
    viewModelStoreOwner: ViewModelStoreOwner,
    savedStateRegistryOwner: SavedStateRegistryOwner
): ComposeView = ComposeView(bridge.context).apply {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    attachViewTreeOwners(this, lifecycleOwner, viewModelStoreOwner, savedStateRegistryOwner)
    setContent {
        val prefs = bridge.prefs
        val ui = bridge.uiState
        // No flow is collected at this root: voice/clips/install-state
        // collection happens in leaf composables (SuggestionStrip,
        // VoiceToolbarRow, ClipboardPanel), so a 20 Hz rmsDb emission
        // never invalidates this composition or KeyboardGrid.
        var trackedBannerModelId by remember { mutableStateOf<String?>(null) }
        var dismissedBannerModelId by remember { mutableStateOf<String?>(null) }
        val pasteChip = bridge.clipboardController.pasteSuggestion
        val recentShot = bridge.clipboardController.recentScreenshot
            .takeIf { !ui.privateEditor && !prefs.incognitoMode }

        LaunchedEffect(ui.panelMode) {
            bridge.syncBackCallback(ui.panelMode)
        }

        var lastTranslatedHash by remember { mutableStateOf<Int?>(null) }
        var lastAppliedInlineTranslation by remember { mutableStateOf<String?>(null) }
        var inlineTranslateTextRevision by remember { mutableIntStateOf(0) }

        fun bumpInlineTranslateRevisionIfActive() {
            if (bridge.uiState.inlineTranslateEnabled) {
                inlineTranslateTextRevision++
            }
        }

        suspend fun runInlineTranslationNow(targetLocale: String, allowCloud: Boolean) {
            val snapshot = bridge.editorController.snapshot
            val isSensitive = snapshot.privateEditor || bridge.prefs.incognitoMode || snapshot.isPasswordField
            if (isSensitive || !snapshot.languageToolsAllowed) {
                bridge.updateUiState { it.copy(inlineTranslatePreview = "", inlineTranslateLoading = false) }
                return
            }
            val rawSafePrimary = WritingToolsCoordinator.sanitizeProviderForPrivacy(bridge.prefs.aiProvider, bridge.prefs, snapshot.privateEditor)
            val rawSafeFallback = WritingToolsCoordinator.sanitizeProviderForPrivacy(bridge.prefs.aiFallbackProvider, bridge.prefs, snapshot.privateEditor)
            if (!allowCloud && rawSafePrimary in WritingToolsEngine.CLOUD_PROVIDERS) {
                bridge.updateUiState { it.copy(inlineTranslateLoading = false) }
                return
            }
            val safeFallback = if (!allowCloud && rawSafeFallback in WritingToolsEngine.CLOUD_PROVIDERS) {
                AiProviderType.LOCAL_RULES
            } else {
                rawSafeFallback
            }
            val beforeRaw = bridge.currentInputConnection()?.safeGetSurroundingSnapshot(240, 0)?.before.orEmpty()
            val trailingLine = beforeRaw.substringAfterLast('\n').trim()
            if (trailingLine.length < 2) {
                bridge.updateUiState { it.copy(inlineTranslatePreview = "", inlineTranslateLoading = false) }
                return
            }
            lastTranslatedHash = trailingLine.hashCode()
            bridge.updateUiState { it.copy(inlineTranslateLoading = true) }
            val translatePrefs = bridge.prefs.copy(activeLocale = targetLocale, aiProvider = rawSafePrimary, aiFallbackProvider = safeFallback)
            val appPkg = if (bridge.prefs.perAppLearningEnabled) snapshot.packageName else null
            val out = withContext(Dispatchers.IO) {
                bridge.writingToolsEngine.runAction(
                    sourceText = trailingLine,
                    action = WritingAction.TRANSLATE,
                    prefs = translatePrefs,
                    appPackage = appPkg
                )
            }
            if (!bridge.uiState.inlineTranslateEnabled || bridge.editorController.snapshot.generation != snapshot.generation) {
                bridge.updateUiState { it.copy(inlineTranslateLoading = false) }
                return
            }
            bridge.updateUiState {
                it.copy(
                    inlineTranslateLoading = false,
                    inlineTranslatePreview = out.rewrittenText.trim()
                )
            }
        }

        LaunchedEffect(
            ui.inlineTranslateEnabled,
            ui.inlineTranslateTargetLocale,
            ui.panelMode,
            ui.editorGeneration,
            inlineTranslateTextRevision,
            prefs.aiProvider,
            prefs.incognitoMode,
            ui.privateEditor,
            prefs.consentedCloudProviders
        ) {
            if (!ui.inlineTranslateEnabled || ui.panelMode != KeyboardPanelMode.KEYS) return@LaunchedEffect
            val snapshot = bridge.editorController.snapshot
            val isSensitive = snapshot.privateEditor || prefs.incognitoMode || snapshot.isPasswordField
            if (isSensitive || !snapshot.languageToolsAllowed) {
                bridge.updateUiState { it.copy(inlineTranslatePreview = "", inlineTranslateLoading = false) }
                return@LaunchedEffect
            }
            if (!isLocalInlineTranslateProvider(prefs, isSensitive)) {
                return@LaunchedEffect
            }
            val beforeRaw = bridge.currentInputConnection()?.safeGetSurroundingSnapshot(240, 0)?.before.orEmpty()
            val trailingLine = beforeRaw.substringAfterLast('\n')
            if (!shouldAutoRunInlineTranslate(
                    inlineTranslateEnabled = ui.inlineTranslateEnabled,
                    panelMode = ui.panelMode,
                    isSensitiveOrIncognito = isSensitive,
                    languageToolsAllowed = snapshot.languageToolsAllowed,
                    prefs = prefs,
                    trailingLine = trailingLine,
                    lastTranslatedHash = lastTranslatedHash,
                    lastAppliedTranslation = lastAppliedInlineTranslation
                )
            ) {
                if (trailingLine.trim().length < 2) {
                    lastTranslatedHash = null
                    bridge.updateUiState { it.copy(inlineTranslatePreview = "", inlineTranslateLoading = false) }
                }
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(600L)
            val latestSnapshot = bridge.editorController.snapshot
            val latestSensitive = latestSnapshot.privateEditor || bridge.prefs.incognitoMode || latestSnapshot.isPasswordField
            val latestTrailing = bridge.currentInputConnection()
                ?.safeGetSurroundingSnapshot(240, 0)
                ?.before
                .orEmpty()
                .substringAfterLast('\n')
            if (shouldAutoRunInlineTranslate(
                    inlineTranslateEnabled = bridge.uiState.inlineTranslateEnabled,
                    panelMode = bridge.uiState.panelMode,
                    isSensitiveOrIncognito = latestSensitive,
                    languageToolsAllowed = latestSnapshot.languageToolsAllowed,
                    prefs = bridge.prefs,
                    trailingLine = latestTrailing,
                    lastTranslatedHash = lastTranslatedHash,
                    lastAppliedTranslation = lastAppliedInlineTranslation
                )
            ) {
                runInlineTranslationNow(bridge.uiState.inlineTranslateTargetLocale, allowCloud = false)
            }
        }

        fun safeRunPanelAction(block: () -> Unit) {
            try {
                block()
            } catch (ex: Exception) {
                android.util.Log.w("TapwingIME", "Recovered from panel error: ${ex.javaClass.simpleName}")
                bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
            }
        }

        fun openWritingTools() = bridge.writingCoordinator.openWritingTools(
            prefs = bridge.prefs,
            languageToolsAllowed = bridge.editorController.snapshot.languageToolsAllowed,
            connectionProvider = bridge::currentInputConnection,
            onPanelChange = { mode -> bridge.updateUiState { it.copy(panelMode = mode) } },
            onStateSync = bridge::syncWritingUiState
        )

        fun openClipboard() {
            val isPrivate = bridge.editorController.snapshot.privateEditor || bridge.prefs.incognitoMode
            if (!isPrivate) {
                if (bridge.clipboardAllowed()) {
                    bridge.syncClipboard(updateStrip = false)
                }
                bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.CLIPBOARD) }
            }
        }

        fun openTranslate() {
            if (!bridge.editorController.snapshot.languageToolsAllowed) return
            bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.TRANSLATE) }
        }

        fun openSnippets() {
            bridge.updateUiState {
                it.copy(snippets = bridge.activeDictionaryStore().listSnippets(), panelMode = KeyboardPanelMode.SNIPPETS)
            }
        }

        fun launchSettings() {
            bridge.context.startActivity(
                Intent(bridge.context, SettingsActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
        }

        val inputCallbacks = remember(bridge) {
            KeyboardInputCallbacks(
                onKeyPress = { key: KeySpec, output: String ->
                    bridge.currentTarget()?.let { bridge.textCoordinator.handleKeyPress(bridge.textInputHost, it, key, output) }
                    bumpInlineTranslateRevisionIfActive()
                },
                onSwipeWord = { points: List<SwipePoint>, keyCenters: List<KeyCenter> ->
                    bridge.currentTarget()?.let { bridge.textCoordinator.handleSwipeWord(bridge.textInputHost, it, points, keyCenters) }
                    bumpInlineTranslateRevisionIfActive()
                },
                onSwipePreview = { points, keyCenters ->
                    bridge.textCoordinator.handleSwipePreview(
                        host = bridge.textInputHost,
                        points = points,
                        keyCenters = keyCenters,
                        target = bridge.currentTarget()
                    )
                },
                onCursorMove = { dx, dy ->
                    bridge.currentTarget()?.let { bridge.textCoordinator.moveCursor2D(it, dx, dy, bridge.textInputHost.currentPrefs.activeLocale) }
                },
                onDeletePreviousWord = {
                    bridge.currentTarget()?.let { bridge.textCoordinator.deletePreviousWordStep(it) }
                },
                onSwipeBackspaceEnd = {
                    bridge.currentTarget()?.let { bridge.textCoordinator.finishBackspaceSwipe(bridge.textInputHost, it) }
                    bumpInlineTranslateRevisionIfActive()
                },
                onSwipeBackspaceSelectDelta = { delta ->
                    bridge.currentTarget()?.let { bridge.textCoordinator.adjustBackspaceSwipeSelection(it, delta) }
                },
                onSwipeBackspaceCommit = {
                    bridge.currentTarget()?.let { bridge.textCoordinator.commitBackspaceSwipeSelection(bridge.textInputHost, it) }
                    bumpInlineTranslateRevisionIfActive()
                },
                onSwipeBackspaceCancel = {
                    bridge.textCoordinator.cancelBackspaceSwipeSelection(bridge.textInputHost, bridge.currentTarget())
                },
                onHoldBackspaceChar = {
                    val deleted = bridge.currentTarget()?.let { bridge.textCoordinator.handleHoldBackspaceChar(bridge.textInputHost, it) } ?: false
                    if (deleted) bumpInlineTranslateRevisionIfActive()
                    deleted
                },
                onBackspace = {
                    bridge.currentTarget()?.let { bridge.textCoordinator.handleBackspaceKey(bridge.textInputHost, it) }
                    bumpInlineTranslateRevisionIfActive()
                },
                onSwitchLanguage = bridge::toggleLocale,
                onSelectSuggestion = { chip ->
                    bridge.currentTarget()?.let { bridge.textCoordinator.applySuggestionChip(bridge.textInputHost, it, chip) }
                    bumpInlineTranslateRevisionIfActive()
                },
                onLongPressSuggestion = { chip ->
                    bridge.textCoordinator.handleLongPressSuggestion(bridge.textInputHost, bridge.currentTarget(), chip)
                },
                onTriggerUndo = {
                    bridge.textCoordinator.performUndoWithSideEffects(bridge.textInputHost, bridge.currentTarget())
                    bumpInlineTranslateRevisionIfActive()
                },
                onEditorUndo = {
                    bridge.textCoordinator.performUndoWithSideEffects(
                        bridge.textInputHost,
                        bridge.currentTarget(),
                        allowHostUndo = true
                    )
                    bumpInlineTranslateRevisionIfActive()
                },
                onDismissUndo = {
                    bridge.textCoordinator.undoManager.dismissBanner()
                    bridge.updateUiState { it.copy(proactiveUndo = null) }
                },
                onInsertEmoji = { emoji ->
                    bridge.textCoordinator.insertEmoji(bridge.textInputHost, bridge.currentTarget(), emoji)
                    bumpInlineTranslateRevisionIfActive()
                },
                onInsertSticker = { sticker ->
                    val targetIc = bridge.currentInputConnection()
                    val targetInfo = bridge.currentInputEditorInfo()
                    bridge.scope.launch(Dispatchers.IO) {
                        val rendered = StickerRenderer.ensureRenderedFile(bridge.context, sticker)
                        withContext(Dispatchers.Main) {
                            val committedImage = rendered != null && bridge.clipboardController.commitImageToEditor(
                                context = bridge.context,
                                ic = targetIc,
                                info = targetInfo,
                                localPath = rendered.first.absolutePath,
                                contentUri = StickerRenderer.fileProviderUri(bridge.context, rendered.first),
                                mimeType = rendered.second
                            )
                            if (!committedImage) {
                                bridge.textCoordinator.commitTextWithUndo(
                                    bridge.textInputHost,
                                    bridge.currentTarget(),
                                    "${sticker.artwork} ${sticker.badgeText}"
                                )
                            }
                        }
                    }
                },
                onInsertSnippet = { _: TextSnippet, resolvedText: String ->
                    if (bridge.editorController.snapshot.languageToolsAllowed &&
                        bridge.textCoordinator.commitTextWithUndo(bridge.textInputHost, bridge.currentTarget(), resolvedText)
                    ) {
                        bridge.activeStatsStore().recordSnippetInserted(
                            resolvedText.length,
                            bridge.editorController.snapshot.privateEditor || bridge.prefs.incognitoMode
                        )
                        bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                    }
                },
                onToggleTextEditSelection = {
                    bridge.updateUiState { it.copy(textEditSelectionActive = !it.textEditSelectionActive) }
                },
                onTextEditAction = { action: TextEditAction ->
                    bridge.currentTarget()?.let { bridge.textCoordinator.performTextEditAction(bridge.textInputHost, it, action) }
                }
            )
        }

        val clipboardCallbacks = remember(bridge) {
            ClipboardCallbacks(
                onPasteClipboard = { ts ->
                    bridge.clipboardController.pasteFromSuggestion(
                        timestamp = ts,
                        context = bridge.context,
                        scope = bridge.scope,
                        inputViewActive = bridge.inputViewActive,
                        historyAllowed = bridge.clipboardAllowed(),
                        sensitiveChipAllowed = bridge.clipboardController.isSensitiveChipAllowed(bridge.prefsLoaded, bridge.prefs),
                        autoClearSystemOnSensitive = bridge.prefs.clipboardAutoClearSystemSensitive,
                        commitText = { text ->
                            val isProtected = bridge.uiState.clipboardVerificationCode ||
                                bridge.clipboardController.pasteSuggestion?.isProtected == true
                            bridge.textCoordinator.commitTextWithUndo(
                                bridge.textInputHost,
                                bridge.currentTarget(),
                                text,
                                addSpace = false,
                                recordUndo = !isProtected,
                                suppressLearning = true
                            )
                        }
                    )
                },
                onDismissClipboard = bridge.clipboardController::dismiss,
                onTapScreenshotChip = { shot: RecentScreenshot ->
                    bridge.clipboardController.handleScreenshotPasteImage(
                        context = bridge.context,
                        scope = bridge.scope,
                        shot = shot,
                        ic = bridge.currentInputConnection(),
                        info = bridge.currentInputEditorInfo(),
                        privateEditor = bridge.editorController.snapshot.privateEditor,
                        prefs = bridge.prefs,
                        editorGeneration = bridge.editorController.snapshot.generation,
                        isCurrentEditor = bridge::isCurrentEditor,
                        commitOcr = { ocr ->
                            bridge.textCoordinator.commitTextWithUndo(
                                bridge.textInputHost,
                                bridge.currentTarget(),
                                ocr,
                                UndoReason.OCR_INSERT,
                                suppressLearning = true
                            )
                        }
                    )
                },
                onTapScreenshotOcr = { shot: RecentScreenshot ->
                    bridge.clipboardController.handleScreenshotPasteOcr(
                        context = bridge.context,
                        scope = bridge.scope,
                        shot = shot,
                        privateEditor = bridge.editorController.snapshot.privateEditor,
                        prefs = bridge.prefs,
                        editorGeneration = bridge.editorController.snapshot.generation,
                        isCurrentEditor = bridge::isCurrentEditor,
                        commitOcr = { ocr ->
                            bridge.textCoordinator.commitTextWithUndo(
                                bridge.textInputHost,
                                bridge.currentTarget(),
                                ocr,
                                UndoReason.OCR_INSERT,
                                suppressLearning = true
                            )
                        }
                    )
                },
                onDismissScreenshotChip = { bridge.clipboardController.recentScreenshot = null },
                onToggleClipboardEnabled = { enabled ->
                    bridge.updatePref { it.copy(clipboardEnabled = enabled) }
                    if (enabled) {
                        bridge.syncClipboard(updateStrip = false)
                    }
                },
                onPasteClip = { clip: ClipboardClip ->
                    if (bridge.clipboardAllowed()) {
                        if (clip.isImage) {
                            val outcome = bridge.clipboardController.pasteImageClip(
                                context = bridge.context,
                                clip = clip,
                                ic = bridge.currentInputConnection(),
                                info = bridge.currentInputEditorInfo(),
                                allowed = true,
                                commitOcr = { ocr ->
                                    bridge.textCoordinator.commitTextWithUndo(
                                        bridge.textInputHost,
                                        bridge.currentTarget(),
                                        ocr,
                                        UndoReason.OCR_INSERT,
                                        suppressLearning = true
                                    )
                                }
                            )
                            if (outcome == ImagePasteOutcome.COPIED_FALLBACK) {
                                Toast.makeText(
                                    bridge.context,
                                    R.string.clipboard_image_copied_fallback,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } else {
                            bridge.textCoordinator.commitTextWithUndo(
                                bridge.textInputHost,
                                bridge.currentTarget(),
                                clip.text,
                                addSpace = false,
                                suppressLearning = true
                            )
                        }
                        bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                    }
                },
                onPasteClipboardRawText = { text: String, closePanel: Boolean ->
                    if (bridge.clipboardAllowed() && text.isNotEmpty()) {
                        bridge.textCoordinator.commitTextWithUndo(
                            bridge.textInputHost,
                            bridge.currentTarget(),
                            text,
                            addSpace = false,
                            suppressLearning = true
                        )
                        if (closePanel) {
                            bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                        }
                    }
                },
                onPasteClipOcr = { clip: ClipboardClip ->
                    bridge.clipboardController.handleClipOcrPaste(
                        context = bridge.context,
                        scope = bridge.scope,
                        clip = clip,
                        allowed = bridge.clipboardAllowed(),
                        prefs = bridge.prefs,
                        editorGeneration = bridge.editorController.snapshot.generation,
                        isCurrentEditor = bridge::isCurrentEditor,
                        commitOcr = { ocr, reason ->
                            bridge.textCoordinator.commitTextWithUndo(
                                bridge.textInputHost,
                                bridge.currentTarget(),
                                ocr,
                                reason,
                                suppressLearning = true
                            )
                        }
                    )
                    bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                },
                onTogglePinClip = { clip ->
                    bridge.clipboardController.clipboardStore.togglePin(
                        clip.id,
                        bridge.prefs.clipboardRetention,
                        bridge.prefs.clipboardMaxItems
                    )
                },
                onDeleteClip = { clip ->
                    bridge.clipboardController.clipboardStore.deleteClip(
                        clip.id,
                        bridge.prefs.clipboardRetention,
                        bridge.prefs.clipboardMaxItems
                    )
                },
                onClearUnpinnedClips = {
                    bridge.clipboardController.clipboardStore.clearUnpinned(
                        bridge.prefs.clipboardRetention,
                        bridge.prefs.clipboardMaxItems
                    )
                },
                onEditClip = { clip, newText ->
                    bridge.clipboardController.clipboardStore.editClip(
                        id = clip.id,
                        rawText = newText,
                        retention = bridge.prefs.clipboardRetention,
                        maxUnpinnedItems = bridge.prefs.clipboardMaxItems
                    )
                },
                onAddManualClip = { text, pinned ->
                    bridge.clipboardController.clipboardStore.addManualClip(
                        rawText = text,
                        pinned = pinned,
                        retention = bridge.prefs.clipboardRetention,
                        maxUnpinnedItems = bridge.prefs.clipboardMaxItems
                    ) != null
                },
                onBatchSetPinnedClips = { ids, pinned ->
                    bridge.clipboardController.clipboardStore.setPinnedForClips(
                        ids = ids,
                        pinned = pinned,
                        retention = bridge.prefs.clipboardRetention,
                        maxUnpinnedItems = bridge.prefs.clipboardMaxItems
                    )
                },
                onBatchDeleteClips = { ids ->
                    bridge.clipboardController.clipboardStore.deleteClips(
                        ids = ids,
                        retention = bridge.prefs.clipboardRetention,
                        maxUnpinnedItems = bridge.prefs.clipboardMaxItems
                    )
                },
                onDeleteClipWithUndo = { clip ->
                    bridge.clipboardController.clipboardStore.deleteClip(
                        clip.id,
                        bridge.prefs.clipboardRetention,
                        bridge.prefs.clipboardMaxItems
                    )
                },
                onClearUnpinnedWithUndo = {
                    bridge.clipboardController.clipboardStore.clearUnpinned(
                        bridge.prefs.clipboardRetention,
                        bridge.prefs.clipboardMaxItems
                    )
                },
                onRestoreClips = { removed ->
                    bridge.clipboardController.clipboardStore.restoreClips(
                        clipsToRestore = removed,
                        retention = bridge.prefs.clipboardRetention,
                        maxUnpinnedItems = bridge.prefs.clipboardMaxItems
                    )
                }
            )
        }

        val voiceCallbacks = remember(bridge) {
            VoiceCallbacks(
                onStartVoice = bridge.voiceCoordinator::handleMicClicked,
                onHoldStartVoice = bridge.voiceCoordinator::handleMicHoldStart,
                onHoldReleaseVoice = bridge.voiceCoordinator::handleMicHoldRelease,
                onVoiceOnboardingGetStarted = {
                    bridge.updatePref { it.copy(voiceOnboardingSeen = true) }
                    bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                    bridge.voiceCoordinator.startVoice()
                },
                onFinishVoice = { bridge.voiceCoordinator.voiceController.finishAndCommit() },
                onCancelVoice = { bridge.voiceCoordinator.cancel() },
                onToggleVoiceMinimize = { bridge.voiceCoordinator.voiceController.toggleMinimized() },
                onToggleVoicePause = { bridge.voiceCoordinator.voiceController.togglePause() },
                onToggleVoiceMultilingual = bridge.voiceCoordinator::toggleMultilingual,
                onQuickVoicePolish = bridge.voiceCoordinator::runQuickVoicePolish,
                onShowRawTranscript = bridge.voiceCoordinator::applyRawTranscriptSwap,
                onDismissVoiceError = { bridge.voiceCoordinator.voiceController.clearError() },
                onRetryVoice = bridge.voiceCoordinator::retryLastVoice,
                onOpenVoiceModelDownload = {
                    bridge.voiceCoordinator.cancel(keepRotationResume = false)
                    val intent = Intent(bridge.context, SettingsActivity::class.java)
                        .putExtra(SettingsActivity.EXTRA_INITIAL_ROUTE, com.tapwing.keyboard.settings.SettingsRoute.VOICE.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    bridge.context.startActivity(intent)
                },
                onStartVoiceModelDownload = { modelId ->
                    dismissedBannerModelId = null
                    trackedBannerModelId = modelId
                    LocalModelCatalog.findById(modelId)?.let { spec ->
                        bridge.modelManager.startDownload(spec)
                    }
                },
                onCancelVoiceModelDownload = { modelId ->
                    bridge.modelManager.cancelDownload(modelId)
                    trackedBannerModelId = null
                },
                onDismissVoiceBanner = { modelId ->
                    dismissedBannerModelId = modelId
                    if (trackedBannerModelId == modelId) {
                        trackedBannerModelId = null
                    }
                },
                onRestoreVoiceDraft = {
                    val draft = bridge.uiState.pendingVoiceDraft
                    bridge.updateUiState { it.copy(pendingVoiceDraft = null) }
                    if (!draft.isNullOrBlank()) {
                        bridge.textCoordinator.commitTextWithUndo(
                            bridge.textInputHost,
                            bridge.currentTarget(),
                            draft,
                            UndoReason.VOICE_INSERT
                        )
                    }
                },
                onDismissVoiceDraft = {
                    bridge.updateUiState { it.copy(pendingVoiceDraft = null) }
                }
            )
        }

        val panelCallbacks = remember(bridge) {
            PanelNavigationCallbacks(
                onOpenToolsHub = { bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.TOOLS_HUB) } },
                onOpenCustomizeBar = { bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.CUSTOMIZE_BAR) } },
                onQuickAction = { action ->
                    safeRunPanelAction {
                        when (action) {
                            QuickBarAction.WRITING_TOOLS -> openWritingTools()
                            QuickBarAction.CLIPBOARD -> openClipboard()
                            QuickBarAction.TEXT_EDIT -> bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.TEXT_EDIT) }
                            QuickBarAction.SETTINGS -> launchSettings()
                            QuickBarAction.RESIZE -> bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.RESIZE) }
                            QuickBarAction.EMOJI -> bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.EMOJI) }
                            QuickBarAction.ONE_HANDED -> bridge.cycleOneHanded()
                            QuickBarAction.INCOGNITO -> {
                                bridge.updatePref { it.copy(incognitoMode = !it.incognitoMode) }
                                bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                            }
                            QuickBarAction.APPLE_MODE -> bridge.updatePref { it.copy(appleModeEnabled = !it.appleModeEnabled) }
                            QuickBarAction.LANGUAGE -> bridge.toggleLocale()
                            QuickBarAction.UNDO -> {
                                bridge.textCoordinator.performUndoWithSideEffects(
                                    bridge.textInputHost,
                                    bridge.currentTarget(),
                                    allowHostUndo = true
                                )
                            }
                            QuickBarAction.SNIPPETS -> openSnippets()
                            QuickBarAction.TRANSLATE -> openTranslate()
                        }
                    }
                },
                onUpdateQuickBar = { list -> bridge.updatePref { it.copy(quickBarActions = list) } },
                onResetQuickBar = { bridge.updatePref { it.copy(quickBarActions = QuickBarAction.DEFAULT_ACTIONS) } },
                onCloseSubPanel = {
                    if (bridge.uiState.panelMode == KeyboardPanelMode.TRANSLATE) {
                        bridge.voiceCoordinator.cancelPendingSpeechTranslation()
                    }
                    bridge.updateUiState { it.copy(textEditSelectionActive = false, panelMode = KeyboardPanelMode.KEYS) }
                },
                onOpenWritingTools = ::openWritingTools,
                onOpenTranslate = ::openTranslate,
                onTranslateText = { sourceText, targetLocale ->
                    val snapshot = bridge.editorController.snapshot
                    if (snapshot.privateEditor || !snapshot.languageToolsAllowed) {
                        WritingToolsOutput(
                            rewrittenText = "",
                            badge = "On-Device",
                            fallbackNote = bridge.context.getString(R.string.ai_fallback_offline)
                        )
                    } else {
                        val safePrimary = WritingToolsCoordinator.sanitizeProviderForPrivacy(
                            bridge.prefs.aiProvider,
                            bridge.prefs,
                            snapshot.privateEditor
                        )
                        val safeFallback = WritingToolsCoordinator.sanitizeProviderForPrivacy(
                            bridge.prefs.aiFallbackProvider,
                            bridge.prefs,
                            snapshot.privateEditor
                        )
                        val translatePrefs = bridge.prefs.copy(
                            activeLocale = targetLocale,
                            aiProvider = safePrimary,
                            aiFallbackProvider = safeFallback
                        )
                        val appPkg = if (bridge.prefs.perAppLearningEnabled) snapshot.packageName else null
                        bridge.writingToolsEngine.runAction(
                            sourceText = sourceText,
                            action = WritingAction.TRANSLATE,
                            prefs = translatePrefs,
                            appPackage = appPkg
                        )
                    }
                },
                onCommitTranslatedText = { translated ->
                    if (translated.isNotBlank()) {
                        bridge.textCoordinator.commitTextWithUndo(
                            bridge.textInputHost,
                            bridge.currentTarget(),
                            translated
                        )
                    }
                    bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                },
                onWritingOnboardingContinue = {
                    bridge.updatePref { it.copy(aiOnboardingSeen = true) }
                    bridge.writingCoordinator.openWritingToolsScreen(
                        languageToolsAllowed = bridge.editorController.snapshot.languageToolsAllowed,
                        connectionProvider = bridge::currentInputConnection,
                        onPanelChange = { mode -> bridge.updateUiState { it.copy(panelMode = mode) } },
                        onStateSync = bridge::syncWritingUiState
                    )
                },
                onRunWritingAction = { action: WritingAction ->
                    bridge.writingCoordinator.runWritingAction(
                        action = action,
                        prefs = bridge.prefs,
                        editorSnapshot = bridge.editorController.snapshot,
                        scope = bridge.scope,
                        writingToolsEngine = bridge.writingToolsEngine,
                        dictionaryStore = bridge.activeDictionaryStore(),
                        connectionProvider = bridge::currentInputConnection,
                        editorGenerationProvider = { bridge.editorController.snapshot.generation },
                        onStateSync = bridge::syncWritingUiState
                    )
                },
                onApplyWritingResult = { rewritten ->
                    bridge.writingCoordinator.applyResult(
                        rewritten = rewritten,
                        prefs = bridge.prefs,
                        languageToolsAllowed = bridge.editorController.snapshot.languageToolsAllowed,
                        connectionProvider = bridge::currentInputConnection,
                        onRecordUndo = { before, after, reason, label ->
                            bridge.currentTarget()?.let {
                                bridge.textCoordinator.recordEditorUndo(bridge.textInputHost, it, before, after, reason, label)
                            }
                        },
                        onPanelChange = { mode -> bridge.updateUiState { it.copy(panelMode = mode) } },
                        onStateSync = bridge::syncWritingUiState,
                        onRefreshContext = {
                            bridge.textCoordinator.refreshContextAndSuggestions(bridge.textInputHost, bridge.currentTarget())
                        }
                    )
                },
                onOpenClipboard = ::openClipboard,
                onOpenSnippets = ::openSnippets,
                onOpenResize = { bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.RESIZE) } },
                onUpdateScalePercent = { pct -> bridge.updatePref { it.copy(keyboardScalePercent = pct) } },
                onUpdateBottomLiftDp = { dp -> bridge.updatePref { it.copy(keyboardBottomLiftDp = dp) } },
                onResetResize = {
                    bridge.updatePref {
                        it.copy(
                            keyboardScalePercent = 100,
                            keyboardBottomLiftDp = 0,
                            oneHandedMode = OneHandedMode.OFF
                        )
                    }
                },
                onOpenTextEdit = { bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.TEXT_EDIT) } },
                onOpenEmoji = { bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.EMOJI) } },
                onCycleOneHanded = bridge::cycleOneHanded,
                onSetOneHandedMode = { mode -> bridge.updatePref { it.copy(oneHandedMode = mode) } },
                onToggleOneHandedSide = bridge::swapOneHandedSide,
                onExitOneHanded = { bridge.updatePref { it.copy(oneHandedMode = OneHandedMode.OFF) } },
                onToggleIncognito = {
                    bridge.updatePref { it.copy(incognitoMode = !it.incognitoMode) }
                    bridge.updateUiState { it.copy(panelMode = KeyboardPanelMode.KEYS) }
                },
                onToggleAppleMode = { bridge.updatePref { it.copy(appleModeEnabled = !it.appleModeEnabled) } },
                onOpenSettings = ::launchSettings,
                onOpenPasswordManager = {
                    AutofillProviderInspector.launchActiveOrInstalledPasswordManager(bridge.context)
                },
                onEnableInlineTranslate = { targetLocale ->
                    lastTranslatedHash = null
                    lastAppliedInlineTranslation = null
                    bridge.updateUiState {
                        it.copy(
                            panelMode = KeyboardPanelMode.KEYS,
                            inlineTranslateEnabled = true,
                            inlineTranslateTargetLocale = targetLocale,
                            inlineTranslatePreview = ""
                        )
                    }
                },
                onTriggerInlineTranslate = {
                    lastAppliedInlineTranslation = null
                    bridge.scope.launch {
                        runInlineTranslationNow(bridge.uiState.inlineTranslateTargetLocale, allowCloud = true)
                    }
                },
                onApplyInlineTranslation = {
                    val translated = bridge.uiState.inlineTranslatePreview
                    if (translated.isNotBlank()) {
                        val de = KeyboardLocales.baseLang(bridge.prefs.activeLocale) == "de"
                        val applied = bridge.textCoordinator.applyInlineTranslation(
                            host = bridge.textInputHost,
                            target = bridge.currentTarget(),
                            translatedText = translated,
                            undoLabel = if (de) "Übersetzung rückgängig" else "Undo translation"
                        )
                        if (applied) {
                            lastAppliedInlineTranslation = translated.trim()
                            lastTranslatedHash = translated.trim().hashCode()
                        }
                        bridge.updateUiState { it.copy(inlineTranslatePreview = "") }
                    }
                },
                onCloseInlineTranslate = {
                    lastTranslatedHash = null
                    lastAppliedInlineTranslation = null
                    bridge.updateUiState {
                        it.copy(
                            inlineTranslateEnabled = false,
                            inlineTranslatePreview = "",
                            inlineTranslateLoading = false
                        )
                    }
                },
                onHideKeyboard = bridge::hideKeyboard
            )
        }

        val onTranslateSpeech: suspend (String, String, String) -> WritingToolsOutput = remember(bridge) {
            { sourceText, sourceLocale, targetLocale ->
                val snapshot = bridge.editorController.snapshot
                if (snapshot.privateEditor || bridge.prefs.incognitoMode || !snapshot.languageToolsAllowed) {
                    bridge.voiceCoordinator.cancelPendingSpeechTranslation()
                    WritingToolsOutput(
                        rewrittenText = "",
                        badge = "On-Device",
                        fallbackNote = bridge.context.getString(R.string.ai_fallback_offline)
                    )
                } else {
                    bridge.voiceCoordinator.previewSpeechTranslation(
                        transcript = sourceText,
                        sourceLanguage = sourceLocale,
                        targetLanguage = targetLocale
                    ).fold(
                        onSuccess = { state ->
                            val badge = when {
                                state.isLocal -> "On-Device"
                                state.usedCloudProvider != null -> CloudProviderPolicy.badgeLabelFor(state.usedCloudProvider)
                                else -> "On-Device"
                            }
                            WritingToolsOutput(
                                rewrittenText = state.translatedText,
                                badge = badge,
                                fallbackNote = state.errorMessage
                            )
                        },
                        onFailure = { error ->
                            WritingToolsOutput(
                                rewrittenText = "",
                                badge = "On-Device",
                                fallbackNote = error.message ?: bridge.context.getString(R.string.ai_fallback_offline)
                            )
                        }
                    )
                }
            }
        }
        val onStartVoiceDictation: ((onTranscript: (String) -> Unit, onError: (String?) -> Unit) -> Unit) = remember(bridge) {
            { onTranscript, onError ->
                bridge.voiceCoordinator.startDetachedDictation(
                    onTranscript = onTranscript,
                    onError = onError
                )
            }
        }
        val onStopVoiceDictation: () -> Unit = remember(bridge) {
            { bridge.voiceCoordinator.stopDetachedDictation() }
        }
        val onCancelVoiceDictation: () -> Unit = remember(bridge) {
            {
                bridge.voiceCoordinator.cancelDetachedDictation()
                bridge.voiceCoordinator.cancelPendingSpeechTranslation()
            }
        }
        val onCommitTranslatedWithUndo: (String, String) -> Unit = remember(bridge) {
            { translatedText, _ ->
                val snapshot = bridge.editorController.snapshot
                if (!snapshot.privateEditor && snapshot.interactiveTypingAllowed) {
                    val pending = bridge.voiceCoordinator.currentSpeechTranslationState()
                    val committed = if (pending.hasPendingPreview &&
                        pending.translatedText.trim() == translatedText.trim()
                    ) {
                        bridge.voiceCoordinator.commitPendingSpeechTranslation()
                    } else if (translatedText.isNotBlank()) {
                        val de = KeyboardLocales.baseLang(bridge.prefs.activeLocale) == "de"
                        bridge.textCoordinator.commitTextWithUndo(
                            bridge.textInputHost,
                            bridge.currentTarget(),
                            translatedText,
                            UndoReason.VOICE_INSERT,
                            if (de) "Übersetzung rückgängig" else "Undo translation"
                        )
                    } else {
                        false
                    }
                    if (!committed) {
                        bridge.voiceCoordinator.cancelPendingSpeechTranslation()
                    }
                } else {
                    bridge.voiceCoordinator.cancelPendingSpeechTranslation()
                }
            }
        }
        val onUndoCommittedTranslation: () -> Boolean = remember(bridge) {
            {
                if (bridge.voiceCoordinator.currentSpeechTranslationState().canUndo) {
                    bridge.voiceCoordinator.undoLastSpeechTranslation()
                } else {
                    bridge.textCoordinator.performUndoWithSideEffects(
                        bridge.textInputHost,
                        bridge.currentTarget()
                    )
                }
            }
        }

        TapwingKeyboardRoot(
            prefs = prefs,
            panelMode = ui.panelMode,
            layoutPage = ui.layoutPage,
            shiftState = ui.shiftState,
            imeActionLabel = ui.imeActionLabel,
            fieldContext = ui.fieldContext,
            isPasswordField = ui.isPasswordField,
            suggestions = ui.suggestions,
            isTyping = ui.isTyping,
            proactiveUndo = ui.proactiveUndo,
            recentScreenshot = recentShot,
            clipboardPreview = bridge.clipboardController.previewText(),
            clipboardTimestamp = pasteChip?.timestampMs,
            clipboardVerificationCode = pasteChip?.isVerificationCode == true,
            clipboardSensitive = pasteChip?.isSensitive == true,
            clipboardCategory = pasteChip?.category ?: ClipboardCategory.TEXT,
            inlineAutofillState = bridge.autofillCoordinator.stripState,
            snippets = ui.snippets,
            recentEmojis = ui.recentEmojis,
            emojiSkinTones = ui.emojiSkinTones,
            voiceStateFlow = bridge.voiceCoordinator.voiceController.state,
            writingSourceText = ui.writingSourceText,
            writingOutput = ui.writingOutput,
            writingLoading = ui.writingLoading,
            writingAction = ui.writingAction,
            activeCloudLabel = ui.activeCloudLabel,
            clipsFlow = bridge.clipboardController.clipboardStore.items,
            clipsAllowed = bridge.clipboardAllowed(),
            textEditSelectionActive = ui.textEditSelectionActive,
            reduceAnimations = ui.isPowerSaveMode,
            pendingVoiceDraft = ui.pendingVoiceDraft,
            modelInstallStatesFlow = bridge.modelManager.states,
            bannerTrackedModelId = trackedBannerModelId,
            bannerDismissedModelId = dismissedBannerModelId,
            onVoiceBannerInstalled = { modelId ->
                val spec = LocalModelCatalog.findById(modelId)
                bridge.updatePref { current ->
                    when {
                        spec?.kind?.isAudioLlm == true -> current.copy(selectedAudioLlmModelId = modelId)
                        else -> current.copy(selectedWhisperModelId = modelId)
                    }
                }
                bridge.scope.launch {
                    kotlinx.coroutines.delay(3_200L)
                    if (trackedBannerModelId == modelId) {
                        trackedBannerModelId = null
                    }
                }
            },
            inlineTranslateEnabled = ui.inlineTranslateEnabled,
            inlineTranslateTargetLocale = ui.inlineTranslateTargetLocale,
            inlineTranslatePreview = ui.inlineTranslatePreview,
            inlineTranslateLoading = ui.inlineTranslateLoading,
            editorGeneration = ui.editorGeneration,
            onTranslateSpeech = onTranslateSpeech,
            onStartVoiceDictation = onStartVoiceDictation,
            onStopVoiceDictation = onStopVoiceDictation,
            onCancelVoiceDictation = onCancelVoiceDictation,
            onCommitTranslatedWithUndo = onCommitTranslatedWithUndo,
            onUndoCommittedTranslation = onUndoCommittedTranslation,
            inputCallbacks = inputCallbacks,
            clipboardCallbacks = clipboardCallbacks,
            voiceCallbacks = voiceCallbacks,
            panelCallbacks = panelCallbacks
        )
    }
}
