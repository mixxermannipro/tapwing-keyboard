// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.IsolatedAiClient
import com.tapwing.keyboard.ai.LocalAudioLlmEngine
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.voice.VoiceCaptureTranscriber
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.data.AppLocaleMemory
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.HardwareKeyboardCompactState
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.ThemeMode
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.dictionary.StaticNgramStore
import com.tapwing.keyboard.ui.keyboard.HardwareKeyboardCompanionBar
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.ui.theme.resolveLiquidGlassBlurState
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.function.Consumer
import kotlin.math.roundToInt

class TapwingInputMethodService :
    InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    private val crashGuard = CoroutineExceptionHandler { _, throwable ->
        android.util.Log.w("TapwingIME", "Recovered from background coroutine error: ${throwable.javaClass.simpleName}")
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + crashGuard)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var prefsRepo: TapwingPreferencesRepository
    private lateinit var secureKeyStorage: SecureKeyStorage
    private val storeInitLock = Any()
    @Volatile
    private var dictionaryStore: AdaptiveDictionaryStore? = null
    private lateinit var offlinePackManager: OfflineDictionaryPackManager
    private lateinit var staticNgramStore: StaticNgramStore
    @Volatile
    private var statsStore: TypingStatsStore? = null
    private lateinit var modelManager: LocalModelManager
    private lateinit var isolatedAiClient: IsolatedAiClient
    private lateinit var writingToolsEngine: WritingToolsEngine

    private fun getOrCreateDictionaryStore(): AdaptiveDictionaryStore =
        dictionaryStore ?: synchronized(storeInitLock) {
            dictionaryStore ?: AdaptiveDictionaryStore.createForContext(this).also { dictionaryStore = it }
        }

    private fun getOrCreateStatsStore(): TypingStatsStore =
        statsStore ?: synchronized(storeInitLock) {
            statsStore ?: TypingStatsStore.createForContext(this).also { statsStore = it }
        }

    private val editorController = EditorSessionController()
    private val textCoordinator = TextInputCoordinator(
        onVoiceCommitDiff = { event ->
            if (::voiceCoordinator.isInitialized) {
                voiceCoordinator.handleVoiceCommitDiff(event)
            }
        },
        staticNgramTableProvider = { locale ->
            if (::staticNgramStore.isInitialized) {
                staticNgramStore.getIfLoaded(locale).takeUnless { it.isEmpty }
            } else {
                null
            }
        }
    )
    private val clipboardController = ClipboardSessionController()
    private val writingCoordinator = WritingToolsCoordinator()
    private val autofillCoordinator = InlineAutofillCoordinator()
    private lateinit var stylusController: StylusHandwritingController
    private lateinit var voiceCoordinator: VoiceSessionCoordinator

    private var prefs by mutableStateOf(TapwingPrefs())
    private var uiState by mutableStateOf(ImeUiState())
    private var hardwareKeyboardActive by mutableStateOf(false)
    private var hardwareSoftKeysExpanded by mutableStateOf(false)
    private var showImeWithHardKeyboard by mutableStateOf(false)
    private var inputViewActive: Boolean = false
    private var inputRootContainer: FrameLayout? = null
    private var fullKeyboardView: ComposeView? = null
    private var companionBarView: ComposeView? = null
    private var showingCompanionBar: Boolean? = null

    private val unlockEpoch = AtomicLong(0L)
    private val unlockHandled = AtomicBoolean(false)
    private var userUnlockedReceiver: BroadcastReceiver? = null
    private var screenOffReceiver: BroadcastReceiver? = null
    private var crossWindowBlurListener: Consumer<Boolean>? = null
    private var lastDiskStateRefreshElapsedMs: Long = -1L
    private var prefsLoaded = false
    private val panelBackSync = PanelBackSyncState()

    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        syncClipboard(updateStrip = inputViewActive)
    }

    private val textInputHost: TextInputHost = object : TextInputHost {
        override val scope: CoroutineScope get() = serviceScope
        override val currentPrefs: TapwingPrefs get() = prefs
        override val editorSnapshot: EditorSessionSnapshot get() = editorController.snapshot
        override val resolvedImeAction: ResolvedImeAction get() = editorController.resolvedImeAction
        override val uiState: ImeUiState get() = this@TapwingInputMethodService.uiState
        override fun updateUiState(transform: (ImeUiState) -> ImeUiState) {
            this@TapwingInputMethodService.uiState = transform(this@TapwingInputMethodService.uiState)
        }
        override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore? = dictionaryStore
        override fun offlinePack(locale: String): LoadedDictionaryPack? =
            if (::offlinePackManager.isInitialized) offlinePackManager.getCachedPack(locale) else null
        override fun statsStoreOrNull(): TypingStatsStore? = statsStore
        override fun latestClipboardText(): String =
            if (clipboardAllowed()) clipboardController.clipboardStore.items.value.firstOrNull { !it.isImage }?.text.orEmpty() else ""
        override fun lastVoiceInsertedWords(): Set<String> =
            if (::voiceCoordinator.isInitialized) voiceCoordinator.lastVoiceInsertedWords else emptySet()
        override fun isUserUnlocked(): Boolean = TapwingPreferencesRepository.isUserUnlocked(this@TapwingInputMethodService)
        override fun onClearVoiceError() {
            if (::voiceCoordinator.isInitialized) voiceCoordinator.voiceController.clearError()
        }
        override fun onDismissRegularPasteChip() = clipboardController.onKeyPressedDismissRegular()
        override fun onToggleLocale() = toggleLocale()
        override fun onResetWritingRequest() = resetWritingRequest()
        override fun defaultUndoLabel(): String = getString(R.string.btn_undo)
    }

    private val viewBridge: KeyboardServiceBridge = object : KeyboardServiceBridge {
        override val context: Context get() = this@TapwingInputMethodService
        override val scope: CoroutineScope get() = serviceScope
        override val prefs: TapwingPrefs get() = this@TapwingInputMethodService.prefs
        override val prefsLoaded: Boolean get() = this@TapwingInputMethodService.prefsLoaded
        override val uiState: ImeUiState get() = this@TapwingInputMethodService.uiState
        override val inputViewActive: Boolean get() = this@TapwingInputMethodService.inputViewActive
        override val editorController get() = this@TapwingInputMethodService.editorController
        override val textCoordinator get() = this@TapwingInputMethodService.textCoordinator
        override val clipboardController get() = this@TapwingInputMethodService.clipboardController
        override val writingCoordinator get() = this@TapwingInputMethodService.writingCoordinator
        override val voiceCoordinator get() = this@TapwingInputMethodService.voiceCoordinator
        override val autofillCoordinator get() = this@TapwingInputMethodService.autofillCoordinator
        override val textInputHost get() = this@TapwingInputMethodService.textInputHost
        override val writingToolsEngine get() = this@TapwingInputMethodService.writingToolsEngine
        override val modelManager get() = this@TapwingInputMethodService.modelManager
        override fun activeDictionaryStore(): AdaptiveDictionaryStore = getOrCreateDictionaryStore()
        override fun activeStatsStore(): TypingStatsStore = getOrCreateStatsStore()
        override fun currentInputConnection(): InputConnection? = getCurrentInputConnection()
        override fun currentInputEditorInfo(): EditorInfo? = getCurrentInputEditorInfo()
        override fun currentTarget(): TextTarget? = this@TapwingInputMethodService.currentTarget()
        override fun updateUiState(transform: (ImeUiState) -> ImeUiState) {
            this@TapwingInputMethodService.updateUiStateAndSync(transform)
        }
        override fun updatePref(transform: (TapwingPrefs) -> TapwingPrefs) = this@TapwingInputMethodService.updatePref(transform)
        override fun clipboardAllowed(): Boolean = this@TapwingInputMethodService.clipboardAllowed()
        override fun isCurrentEditor(generation: Long): Boolean = this@TapwingInputMethodService.isCurrentEditor(generation)
        override fun syncClipboard(updateStrip: Boolean) = this@TapwingInputMethodService.syncClipboard(updateStrip)
        override fun syncWritingUiState() = this@TapwingInputMethodService.syncWritingUiState()
        override fun toggleLocale() = this@TapwingInputMethodService.toggleLocale()
        override fun cycleOneHanded() = this@TapwingInputMethodService.cycleOneHanded()
        override fun swapOneHandedSide() = this@TapwingInputMethodService.swapOneHandedSide()
        override fun hideKeyboard() = this@TapwingInputMethodService.hideKeyboard()
        override fun syncBackCallback(mode: KeyboardPanelMode) = this@TapwingInputMethodService.syncBackCallback(mode)
    }

    private fun currentTarget(): TextTarget? = currentInputConnection?.let { InputConnectionTextTarget(it, this) }
    private fun updatePref(transform: (TapwingPrefs) -> TapwingPrefs) {
        serviceScope.launch {
            prefsRepo.update(transform)
        }
    }

    private fun clipboardAllowed(): Boolean =
        clipboardController.isAllowed(prefsLoaded, prefs, editorController.snapshot.privateEditor)

    private fun isCurrentEditor(generation: Long): Boolean =
        generation == editorController.snapshot.generation && inputViewActive && currentInputConnection != null

    private fun syncClipboard(updateStrip: Boolean = true) {
        clipboardController.syncSystemClipboard(
            context = this,
            scope = serviceScope,
            inputViewActive = inputViewActive,
            prefsLoaded = prefsLoaded,
            prefs = prefs,
            privateEditor = editorController.snapshot.privateEditor,
            editorGeneration = editorController.snapshot.generation,
            isCurrentEditor = ::isCurrentEditor,
            updateStrip = updateStrip
        )
    }

    private fun syncEditorUiState() {
        val snap = editorController.snapshot
        uiState = uiState.copy(
            privateEditor = snap.privateEditor,
            smartFieldType = snap.smartFieldType,
            isPasswordField = snap.isPasswordField,
            fieldContext = snap.fieldContext,
            imeActionLabel = snap.imeActionLabel,
            editorGeneration = snap.generation
        )
    }

    private fun syncWritingUiState() {
        val ws = writingCoordinator.state
        uiState = uiState.copy(
            writingSourceText = ws.sourceText,
            writingOutput = ws.output,
            writingLoading = ws.isLoading,
            writingAction = ws.activeAction,
            activeCloudLabel = ws.activeCloudLabel
        )
    }

    private fun resetWritingRequest() {
        writingCoordinator.reset()
        syncWritingUiState()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        prefsRepo = TapwingPreferencesRepository.getInstance(this)
        secureKeyStorage = SecureKeyStorage.getInstance(this)
        com.tapwing.keyboard.data.CloudTransparencyLog.init(this)
        offlinePackManager = OfflineDictionaryPackManager(this)
        staticNgramStore = StaticNgramStore(this)
        stylusController = StylusHandwritingController(
            config = StylusGestureConfig.fromDensity(resources.displayMetrics.density),
            inkRecognizer = MlKitDigitalInkRecognizer.create()
        )
        modelManager = LocalModelManager.getInstance(this)
        isolatedAiClient = IsolatedAiClient.create(this, serviceScope)
        VoiceCaptureTranscriber.attachIsolatedAiClient(isolatedAiClient)
        writingToolsEngine = WritingToolsEngine(
            secureKeyStorage = secureKeyStorage,
            dictionaryStoreProvider = { dictionaryStore },
            modelManager = modelManager,
            appContext = applicationContext,
            isolatedAiClient = isolatedAiClient
        )

        val initialUnlockEpoch = unlockEpoch.get()
        serviceScope.launch {
            val (loadedDict, loadedStats, loadedClipboard) = withContext(Dispatchers.IO) {
                val dict = getOrCreateDictionaryStore()
                val stats = getOrCreateStatsStore()
                val clip = ClipboardStore.createForContext(this@TapwingInputMethodService)
                Triple(dict, stats, clip)
            }
            if (unlockEpoch.get() != initialUnlockEpoch) return@launch
            val initialSnippets = withContext(Dispatchers.IO) { loadedDict.listSnippets() }
            val initialEmojis = withContext(Dispatchers.IO) { loadedDict.listRecentEmojis() }
            val initialSkinTones = withContext(Dispatchers.IO) { loadedDict.listEmojiSkinTones() }
            if (unlockEpoch.get() != initialUnlockEpoch) return@launch
            clipboardController.attachStore(loadedClipboard, prefsLoaded, prefs)
            uiState = uiState.copy(
                snippets = initialSnippets,
                recentEmojis = initialEmojis,
                emojiSkinTones = initialSkinTones
            )
            if (inputViewActive) {
                syncClipboard()
                textCoordinator.refreshContextAndSuggestions(textInputHost, currentTarget(), force = true)
            }
        }
        registerUserUnlockedReceiverIfNeeded()
        registerScreenOffReceiver()
        registerCrossWindowBlurListenerIfNeeded()
        uiState = uiState.copy(isPowerSaveMode = isDevicePowerSaveMode())
        hardwareKeyboardActive = isHardwareKeyboardActive(resources.configuration)
        showImeWithHardKeyboard = queryShowImeWithHardKeyboard()

        voiceCoordinator = VoiceSessionCoordinator(
            context = this,
            scope = serviceScope,
            modelManager = modelManager,
            secureKeyStorage = secureKeyStorage,
            writingToolsEngine = writingToolsEngine,
            dictionaryStoreProvider = { getOrCreateDictionaryStore() },
            statsStoreProvider = { getOrCreateStatsStore() },
            prefsProvider = { prefs },
            editorSnapshotProvider = { editorController.snapshot },
            inputViewActiveProvider = { inputViewActive },
            connectionProvider = { currentInputConnection },
            updatePref = ::updatePref,
            onPanelChange = { mode -> updateUiStateAndSync { it.copy(panelMode = mode) } },
            onCloudBadgeChange = { badge -> uiState = uiState.copy(activeCloudLabel = badge) },
            onCommitTextWithUndo = { text, reason, label ->
                textCoordinator.commitTextWithUndo(textInputHost, currentTarget(), text, reason, label)
            },
            onRecordEditorUndo = { before, after, reason, label ->
                currentTarget()?.let { textCoordinator.recordEditorUndo(textInputHost, it, before, after, reason, label) }
            },
            onDeletePreviousWord = {
                currentTarget()?.let { textCoordinator.deletePreviousWordWithUndo(textInputHost, it) }
            },
            onPerformUndo = { textCoordinator.performUndoWithSideEffects(textInputHost, currentTarget()) },
            onPerformEnter = { target -> textCoordinator.performEditorEnterAction(textInputHost, target) },
            onRefreshContext = { textCoordinator.refreshContextAndSuggestions(textInputHost, currentTarget()) },
            onSavePendingVoiceDraft = { draft -> uiState = uiState.copy(pendingVoiceDraft = draft) },
            onAttachRawTranscript = { raw -> textCoordinator.attachRawTranscript(textInputHost, raw) },
            onTranscriptReady = { raw, formatted ->
                if (!voiceCoordinator.dispatchDetachedTranscript(raw)) {
                    voiceCoordinator.handleTranscript(raw, formatted)
                }
            }
        )

        collectPreferences()
        runCatching {
            getSystemService(ClipboardManager::class.java)?.addPrimaryClipChangedListener(clipboardListener)
        }
    }

    private fun collectPreferences() {
        serviceScope.launch {
            prefsRepo.prefsFlow.collect { nextPrefs ->
                val previous = prefs
                val hadPrefs = prefsLoaded
                val clipboardWasAllowed = clipboardAllowed()
                prefs = nextPrefs
                prefsLoaded = true
                val blurPrefsChanged = !hadPrefs ||
                    previous.appleModeEnabled != nextPrefs.appleModeEnabled ||
                    previous.highContrastKeys != nextPrefs.highContrastKeys
                if (!hadPrefs || previous.darkMode != nextPrefs.darkMode ||
                    previous.themeMode != nextPrefs.themeMode ||
                    previous.appleModeEnabled != nextPrefs.appleModeEnabled
                ) {
                    updateWindowNavBarAppearance(window?.window, nextPrefs, isSystemNightMode())
                }
                if (blurPrefsChanged) {
                    syncWindowBackgroundBlur(targetPrefs = nextPrefs)
                }
                if (inputViewActive) {
                    editorController.refreshImeAction(nextPrefs.enterKeyAlwaysNewline)
                    syncEditorUiState()
                }
                val sensitiveChipWasAllowed = clipboardController.isSensitiveChipAllowed(hadPrefs, previous)
                val sensitiveChipNowAllowed = clipboardController.isSensitiveChipAllowed(prefsLoaded, nextPrefs)
                if (inputViewActive && (clipboardWasAllowed != clipboardAllowed() || sensitiveChipWasAllowed != sensitiveChipNowAllowed)) {
                    if (clipboardAllowed() || sensitiveChipNowAllowed) syncClipboard()
                    else clipboardController.updatePasteSuggestion(
                        this@TapwingInputMethodService,
                        serviceScope,
                        inputViewActive,
                        historyAllowed = false,
                        sensitiveChipAllowed = false
                    )
                }
                if (hadPrefs && previous.incognitoMode != nextPrefs.incognitoMode) {
                    resetWritingRequest()
                    voiceCoordinator.cancel()
                    clipboardController.recentScreenshot = null
                    if (nextPrefs.incognitoMode) {
                        clipboardController.clearSensitiveVolatile()
                        uiState = uiState.copy(pendingVoiceDraft = null)
                    }
                }
                if (!nextPrefs.clipboardSensitiveMaskedChip) {
                    clipboardController.clearSensitiveVolatile()
                }
                if (inputViewActive) textCoordinator.refreshContextAndSuggestions(textInputHost, currentTarget())
                if (!nextPrefs.inlineAutofillEnabled) autofillCoordinator.clear()
                val languageChanged = !hadPrefs || previous.activeLocale != nextPrefs.activeLocale
                if (languageChanged) {
                    offlinePackManager.preloadLocaleAsync(nextPrefs.activeLocale)
                    preloadStaticNgramsAsync(nextPrefs.activeLocale)
                }
                if (!hadPrefs || previous.clipboardRetention != nextPrefs.clipboardRetention ||
                    previous.clipboardMaxItems != nextPrefs.clipboardMaxItems
                ) {
                    clipboardController.pruneIfReady(nextPrefs)
                }
            }
        }
    }

    private fun isDevicePowerSaveMode(): Boolean =
        runCatching { getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)

    private fun isCrossWindowBlurActive(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
        }.getOrDefault(false)
    }

    private fun syncWindowBackgroundBlur(
        targetPrefs: TapwingPrefs = prefs,
        powerSaveMode: Boolean = isDevicePowerSaveMode(),
        crossWindowBlurEnabled: Boolean = isCrossWindowBlurActive()
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val win = window?.window ?: return
        val radiusPx = resolveWindowBackgroundBlurRadiusPx(
            prefs = targetPrefs,
            apiLevel = Build.VERSION.SDK_INT,
            powerSaveMode = powerSaveMode,
            crossWindowBlurEnabled = crossWindowBlurEnabled,
            density = resources.displayMetrics.density
        )
        runCatching { win.setBackgroundBlurRadius(radiusPx) }
    }

    private fun registerCrossWindowBlurListenerIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || crossWindowBlurListener != null) return
        val windowManager = runCatching { getSystemService(WindowManager::class.java) }.getOrNull() ?: return
        val listener = Consumer<Boolean> { enabled ->
            syncWindowBackgroundBlur(crossWindowBlurEnabled = enabled)
        }
        val registered = runCatching {
            windowManager.addCrossWindowBlurEnabledListener(ContextCompat.getMainExecutor(this), listener)
            true
        }.getOrDefault(false)
        if (registered) {
            crossWindowBlurListener = listener
        }
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_SCREEN_OFF) return
                teardownEnginesForScreenOff(
                    isolatedAiClient = if (::isolatedAiClient.isInitialized) isolatedAiClient else null,
                    cancelVoice = {
                        if (::voiceCoordinator.isInitialized) {
                            voiceCoordinator.cancel(keepRotationResume = false)
                            voiceCoordinator.clearPendingRetryAudio()
                        }
                    },
                    clearSensitiveClipboard = { clipboardController.clearSensitiveVolatile() },
                    clearKeyCache = {
                        if (::secureKeyStorage.isInitialized) {
                            secureKeyStorage.clearMemoryCache()
                        }
                    },
                    unloadLocalEngines = {
                        LocalInferenceEngine.unloadAll()
                        LocalLlmEngine.unloadAll()
                        LocalAudioLlmEngine.unloadAll()
                        SherpaOnnxEngine.unloadAll()
                    }
                )
            }
        }
        screenOffReceiver = receiver
        runCatching {
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun registerUserUnlockedReceiverIfNeeded() {
        if (TapwingPreferencesRepository.isUserUnlocked(this) || userUnlockedReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_USER_UNLOCKED) return
                runCatching { unregisterReceiver(this) }
                userUnlockedReceiver = null
                handleUserUnlocked()
            }
        }
        userUnlockedReceiver = receiver
        runCatching {
            ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        if (TapwingPreferencesRepository.isUserUnlocked(this)) {
            runCatching { unregisterReceiver(receiver) }
            userUnlockedReceiver = null
            handleUserUnlocked()
        }
    }

    private fun handleUserUnlocked() {
        if (!unlockHandled.compareAndSet(false, true)) return
        val epoch = unlockEpoch.incrementAndGet()
        com.tapwing.keyboard.data.CloudTransparencyLog.init(this)
        prefsRepo.reloadAfterUnlock()
        offlinePackManager.onUserUnlocked()
        modelManager.onUserUnlocked()
        serviceScope.launch(Dispatchers.IO) {
            val unlockedDict = AdaptiveDictionaryStore.createForContext(this@TapwingInputMethodService)
            val unlockedStats = TypingStatsStore.createForContext(this@TapwingInputMethodService)
            val unlockedClipboard = ClipboardStore.createForContext(this@TapwingInputMethodService)
            val refreshedSnippets = unlockedDict.listSnippets()
            val refreshedEmojis = unlockedDict.listRecentEmojis()
            val refreshedSkinTones = unlockedDict.listEmojiSkinTones()
            synchronized(storeInitLock) {
                dictionaryStore = unlockedDict
                statsStore = unlockedStats
            }
            withContext(Dispatchers.Main) {
                if (unlockEpoch.get() != epoch) return@withContext
                clipboardController.attachStore(unlockedClipboard, prefsLoaded, prefs)
                uiState = uiState.copy(
                    snippets = refreshedSnippets,
                    recentEmojis = refreshedEmojis,
                    emojiSkinTones = refreshedSkinTones
                )
                if (inputViewActive) {
                    syncClipboard()
                    textCoordinator.refreshContextAndSuggestions(textInputHost, currentTarget(), force = true)
                }
            }
        }
    }

    override fun onCreateInputView(): View {
        attachViewTreeOwners(window?.window?.decorView, this, this, this)
        updateWindowNavBarAppearance(window?.window, prefs, isSystemNightMode())
        syncWindowBackgroundBlur()
        val container = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        inputRootContainer = container
        syncInputRootView(force = true)
        return container
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onEvaluateInputViewShown(): Boolean {
        val systemWantsInputView = super.onEvaluateInputViewShown()
        val hwActive = isHardwareKeyboardActive(resources.configuration)
        hardwareKeyboardActive = hwActive
        return shouldShowInputViewForHardwareKeyboard(
            systemWantsInputView = systemWantsInputView,
            hardwareKeyboardActive = hwActive
        )
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        hardwareKeyboardActive = isHardwareKeyboardActive(resources.configuration)
        showImeWithHardKeyboard = queryShowImeWithHardKeyboard()
        val changedEditor = editorController.onStartEditor(info, prefs.enterKeyAlwaysNewline, restarting)
        if (changedEditor) {
            textCoordinator.commitPendingProfileSnapshot(textInputHost)
            resetWritingRequest()
            if (editorController.snapshot.privateEditor) clipboardController.recentScreenshot = null
            voiceCoordinator.cancel()
            voiceCoordinator.clearLastInsertedWords()
            textCoordinator.resetForNewEditor()
            autofillCoordinator.clearForEditorChange(currentEditorKey(info), restarting)
            uiState = uiState.copy(
                proactiveUndo = null,
                suggestions = emptyList(),
                isTyping = false,
                shiftState = ShiftState.OFF,
                layoutPage = SmartLayoutBehavior.initialPageForInputType(info?.inputType ?: InputType.TYPE_CLASS_TEXT),
                panelMode = KeyboardPanelMode.KEYS,
                textEditSelectionActive = false
            )
        }
        syncInputRootView()
        syncEditorUiState()
        syncWindowBackgroundBlur(powerSaveMode = uiState.isPowerSaveMode)
        if (inputViewActive) {
            clipboardController.updatePasteSuggestion(
                context = this,
                scope = serviceScope,
                inputViewActive = inputViewActive,
                historyAllowed = clipboardAllowed(),
                sensitiveChipAllowed = clipboardController.isSensitiveChipAllowed(prefsLoaded, prefs)
            )
            textCoordinator.refreshContextAndSuggestions(textInputHost, currentTarget())
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        textCoordinator.finishComposing(currentTarget())
        textCoordinator.commitPendingProfileSnapshot(textInputHost)
        textCoordinator.resetForNewEditor()
        clipboardController.clearSensitiveVolatile()
        editorController.reset()
        uiState = uiState.copy(
            proactiveUndo = null,
            suggestions = emptyList(),
            isTyping = false,
            shiftState = ShiftState.OFF,
            textEditSelectionActive = false
        )
        syncEditorUiState()
        resetWritingRequest()
        autofillCoordinator.clear()
        voiceCoordinator.cancel()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        val nowElapsedMs = SystemClock.elapsedRealtime()
        val shouldRefreshDisk = PowerEfficiencyPolicy.shouldRefreshDiskState(lastDiskStateRefreshElapsedMs, nowElapsedMs)
        if (shouldRefreshDisk) {
            lastDiskStateRefreshElapsedMs = nowElapsedMs
        }
        serviceScope.launch(Dispatchers.IO) {
            val dict = getOrCreateDictionaryStore()
            dict.reloadIfModifiedOnDisk()
            if (shouldRefreshDisk) {
                offlinePackManager.refreshStates()
                modelManager.refreshStates()
            }
            val refreshedSnippets = dict.listSnippets()
            val refreshedEmojis = dict.listRecentEmojis()
            val refreshedSkinTones = dict.listEmojiSkinTones()
            withContext(Dispatchers.Main) {
                if (uiState.snippets != refreshedSnippets ||
                    uiState.recentEmojis != refreshedEmojis ||
                    uiState.emojiSkinTones != refreshedSkinTones
                ) {
                    uiState = uiState.copy(
                        snippets = refreshedSnippets,
                        recentEmojis = refreshedEmojis,
                        emojiSkinTones = refreshedSkinTones
                    )
                }
                if (inputViewActive) {
                    textCoordinator.refreshContextAndSuggestions(textInputHost, currentTarget(), force = true)
                }
            }
        }
        val changedEditor = editorController.onStartEditor(
            info = info,
            enterKeyAlwaysNewline = prefs.enterKeyAlwaysNewline,
            restarting = restarting,
            fromInputViewStart = true
        )
        if (changedEditor) {
            textCoordinator.resetForNewEditor()
            autofillCoordinator.clearForEditorChange(currentEditorKey(info), restarting)
        } else {
            textCoordinator.resetForInputViewStart()
        }
        val rememberedLocale = AppLocaleMemory.resolveLocaleForApp(
            existing = prefs.perAppLocaleMap,
            packageName = editorController.snapshot.packageName,
            enabledLocales = prefs.enabledLocales,
            enabled = prefs.perAppLanguageMemoryEnabled,
            incognitoMode = prefs.incognitoMode
        )
        if (rememberedLocale != null && rememberedLocale != prefs.activeLocale) {
            updatePref { it.copy(activeLocale = rememberedLocale) }
        }
        offlinePackManager.preloadLocaleAsync(rememberedLocale ?: prefs.activeLocale)
        preloadStaticNgramsAsync(rememberedLocale ?: prefs.activeLocale)
        inputViewActive = true
        clipboardController.pruneIfReady(prefs)
        syncClipboard(updateStrip = true)

        hardwareKeyboardActive = isHardwareKeyboardActive(resources.configuration)
        showImeWithHardKeyboard = queryShowImeWithHardKeyboard()
        uiState = uiState.copy(
            panelMode = KeyboardPanelMode.KEYS,
            layoutPage = SmartLayoutBehavior.initialPageForInputType(info?.inputType ?: InputType.TYPE_CLASS_TEXT),
            shiftState = if (changedEditor || uiState.shiftState == ShiftState.CAPS_LOCK) ShiftState.OFF else uiState.shiftState,
            proactiveUndo = if (changedEditor) null else uiState.proactiveUndo,
            suggestions = if (changedEditor) emptyList() else uiState.suggestions,
            isTyping = if (changedEditor) false else uiState.isTyping,
            textEditSelectionActive = false,
            isPowerSaveMode = isDevicePowerSaveMode()
        )
        syncInputRootView()
        syncEditorUiState()
        syncWindowBackgroundBlur(powerSaveMode = uiState.isPowerSaveMode)

        val target = currentTarget()
        textCoordinator.refreshContextAndSuggestions(textInputHost, target)
        voiceCoordinator.voiceController.resumeIfWithinGrace(
            graceMs = prefs.voiceRotationGraceMs,
            strictLanguageLock = prefs.voiceStrictLanguageLock
        )
    }

    override fun onWindowShown() {
        super.onWindowShown()
        val powerSave = isDevicePowerSaveMode()
        if (uiState.isPowerSaveMode != powerSave) {
            uiState = uiState.copy(isPowerSaveMode = powerSave)
        }
        syncClipboard(updateStrip = inputViewActive)
        updateWindowNavBarAppearance(window?.window, prefs, isSystemNightMode())
        syncWindowBackgroundBlur(powerSaveMode = powerSave)
        syncBackCallback(uiState.panelMode)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        textCoordinator.finishComposing(currentTarget())
        textCoordinator.commitPendingProfileSnapshot(textInputHost)
        textCoordinator.clearUndoHistory()
        inputViewActive = false
        uiState = uiState.copy(proactiveUndo = null)
        clipboardController.clearTransientOnViewFinish()
        if (::stylusController.isInitialized) stylusController.finishSession()
        val dictToFlush = dictionaryStore
        val statsToFlush = statsStore
        serviceScope.launch(Dispatchers.IO) {
            dictToFlush?.flush()
            statsToFlush?.flush()
            clipboardController.clipboardStore.commitPendingDeletions()
            clipboardController.flushIfReady()
        }
        if (finishingInput) autofillCoordinator.clear()
        voiceCoordinator.cancel(keepRotationResume = !finishingInput)
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    private fun isSystemNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun isKeyboardDark(): Boolean = isDarkThemeForNavBar(prefs, isSystemNightMode())

    private fun currentEditorKey(info: EditorInfo?): String? {
        if (info == null) return null
        val hintHash = info.hintText?.toString()?.hashCode() ?: 0
        return "${info.packageName.orEmpty()}:${info.fieldId}:${info.fieldName.orEmpty()}:${info.inputType}:${info.imeOptions}:$hintHash"
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? =
        autofillCoordinator.createRequest(
            context = this,
            enabled = prefs.inlineAutofillEnabled,
            isDark = isKeyboardDark(),
            uiExtras = uiExtras,
            isAmoled = prefs.themeMode == ThemeMode.AMOLED_DARK,
            isHighContrast = prefs.highContrastKeys,
            activeLocale = prefs.activeLocale,
            editorKey = currentEditorKey(currentInputEditorInfo)
        )

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean =
        autofillCoordinator.handleResponse(
            context = this,
            response = response,
            isEnabled = { prefs.inlineAutofillEnabled },
            editorKey = currentEditorKey(currentInputEditorInfo),
            isEditorActive = currentInputEditorInfo != null
        )

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onStartStylusHandwriting(): Boolean {
        if (currentInputConnection == null || editorController.snapshot.isPasswordField) return false
        if (!::stylusController.isInitialized) return false
        stylusController.startSession()
        stylusController.attachOverlay(this, stylusHandwritingWindow)
        return true
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onStylusHandwritingMotionEvent(motionEvent: MotionEvent) {
        if (!::stylusController.isInitialized) return
        val strokeFinished = stylusController.onMotionEvent(motionEvent, currentInputConnection)
        if (strokeFinished) {
            finishStylusHandwriting()
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onFinishStylusHandwriting() {
        super.onFinishStylusHandwriting()
        if (::stylusController.isInitialized) stylusController.finishSession()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        voiceCoordinator.voiceController.markConfigurationPause()
        super.onConfigurationChanged(newConfig)
        val hwActive = isHardwareKeyboardActive(newConfig)
        if (hardwareKeyboardActive != hwActive) {
            hardwareKeyboardActive = hwActive
            if (!hwActive) hardwareSoftKeysExpanded = false
            syncInputRootView()
            runCatching { updateInputViewShown() }
        }
    }

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        @Suppress("DEPRECATION")
        val rawTag = newSubtype?.languageTag?.takeIf { it.isNotBlank() }
            ?: newSubtype?.locale?.takeIf { it.isNotBlank() }
            ?: return
        val mapped = KeyboardLocales.normalizeLocaleCode(rawTag)
        if (mapped != prefs.activeLocale) {
            updatePref { current ->
                val nextEnabled = if (mapped in current.enabledLocales) current.enabledLocales else current.enabledLocales + mapped
                current.copy(activeLocale = mapped, enabledLocales = nextEnabled)
            }
        }
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        textCoordinator.onSelectionChanged(
            host = textInputHost,
            target = currentTarget(),
            oldSelStart = oldSelStart,
            oldSelEnd = oldSelEnd,
            newSelStart = newSelStart,
            newSelEnd = newSelEnd,
            candidatesStart = candidatesStart,
            candidatesEnd = candidatesEnd
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            if (::voiceCoordinator.isInitialized) voiceCoordinator.clearPendingRetryAudio()
            if (::isolatedAiClient.isInitialized) isolatedAiClient.disconnect()
            LocalInferenceEngine.unloadAll()
            LocalLlmEngine.unloadAll()
            LocalAudioLlmEngine.unloadAll()
            SherpaOnnxEngine.unloadAll()
            if (::offlinePackManager.isInitialized) offlinePackManager.clearMemoryCache()
            if (::staticNgramStore.isInitialized) staticNgramStore.clear()
        } else if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW) {
            if (::voiceCoordinator.isInitialized) voiceCoordinator.clearPendingRetryAudio()
            if (::isolatedAiClient.isInitialized) isolatedAiClient.unloadAll()
            LocalInferenceEngine.unloadWhisper()
            LocalLlmEngine.unloadAll()
            LocalAudioLlmEngine.unloadAll()
            SherpaOnnxEngine.unloadAll()
        }
    }

    private fun syncBackCallback(mode: KeyboardPanelMode) {
        panelBackSync.sync(window?.window, mode) {
            if (shouldInterceptBackForPanel(uiState.panelMode)) {
                updateUiStateAndSync { it.copy(panelMode = KeyboardPanelMode.KEYS) }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && shouldInterceptBackForPanel(uiState.panelMode)) {
            updateUiStateAndSync { it.copy(panelMode = KeyboardPanelMode.KEYS) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        syncBackCallback(KeyboardPanelMode.KEYS)
        companionBarView?.disposeComposition()
        fullKeyboardView?.disposeComposition()
        companionBarView = null
        fullKeyboardView = null
        inputRootContainer = null
        showingCompanionBar = null
        if (::stylusController.isInitialized) stylusController.close()
        dictionaryStore?.flush()
        statsStore?.flush()
        clipboardController.flushIfReady()
        if (::offlinePackManager.isInitialized) offlinePackManager.close()
        if (::staticNgramStore.isInitialized) staticNgramStore.clear()
        runCatching { getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(clipboardListener) }
        userUnlockedReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
            userUnlockedReceiver = null
        }
        screenOffReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
            screenOffReceiver = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            crossWindowBlurListener?.let { listener ->
                runCatching {
                    getSystemService(WindowManager::class.java)?.removeCrossWindowBlurEnabledListener(listener)
                }
                crossWindowBlurListener = null
            }
        }
        if (::isolatedAiClient.isInitialized) {
            VoiceCaptureTranscriber.detachIsolatedAiClient(isolatedAiClient)
            isolatedAiClient.close()
        }
        LocalInferenceEngine.unloadAll()
        LocalLlmEngine.unloadAll()
        LocalAudioLlmEngine.unloadAll()
        SherpaOnnxEngine.unloadAll()
        if (::secureKeyStorage.isInitialized) {
            secureKeyStorage.clearMemoryCache()
        }
        if (::voiceCoordinator.isInitialized) voiceCoordinator.voiceController.destroy()
        serviceScope.cancel()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
        super.onDestroy()
    }

    private fun updateUiStateAndSync(transform: (ImeUiState) -> ImeUiState) {
        val previousPanel = uiState.panelMode
        val next = transform(uiState)
        uiState = next
        if (next.panelMode != previousPanel) {
            syncInputRootView()
        }
    }

    private fun queryShowImeWithHardKeyboard(): Boolean =
        runCatching {
            Settings.Secure.getInt(contentResolver, "show_ime_with_hard_keyboard", 0) == 1
        }.getOrDefault(false)

    private fun syncInputRootView(force: Boolean = false) {
        val container = inputRootContainer ?: return
        val compactState = HardwareKeyboardCompactState(
            hardwareKeyboardActive = hardwareKeyboardActive,
            softKeysExpanded = hardwareSoftKeysExpanded || uiState.panelMode != KeyboardPanelMode.KEYS,
            showImeWithHardKeyboard = showImeWithHardKeyboard
        )
        val showCompanion = compactState.showCompanionBar
        if (!force && showingCompanionBar == showCompanion && container.childCount > 0) return
        showingCompanionBar = showCompanion
        val nextView = if (showCompanion) {
            // Dispose the full keyboard view only if we were previously showing it so
            // InlineAutofillStripHost never keeps two live remote-surface owners mounted.
            fullKeyboardView?.disposeComposition()
            fullKeyboardView = null
            companionBarView ?: createHardwareCompanionComposeView().also { companionBarView = it }
        } else {
            companionBarView?.disposeComposition()
            companionBarView = null
            fullKeyboardView ?: createKeyboardComposeView(viewBridge, this, this, this).also { fullKeyboardView = it }
        }
        if (container.childCount == 1 && container.getChildAt(0) === nextView) return
        container.removeAllViews()
        (nextView.parent as? ViewGroup)?.removeView(nextView)
        container.addView(
            nextView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        container.requestLayout()
        syncBackCallback(uiState.panelMode)
    }

    private fun createHardwareCompanionComposeView(): ComposeView = ComposeView(this).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        attachViewTreeOwners(this, this@TapwingInputMethodService, this@TapwingInputMethodService, this@TapwingInputMethodService)
        setContent {
            val currentPrefs = prefs
            val currentUi = uiState
            val baseCtx = LocalContext.current
            val localizedCtx = remember(baseCtx, currentPrefs.appUiLocale) {
                KeyboardLocales.localizedContext(baseCtx, currentPrefs.appUiLocale)
            }
            val pasteChip = clipboardController.pasteSuggestion
            val isPrivate = editorController.snapshot.privateEditor || currentPrefs.incognitoMode

            CompositionLocalProvider(LocalContext provides localizedCtx) {
                TapwingTheme(
                    themeMode = currentPrefs.themeMode,
                    darkModePreference = currentPrefs.darkMode,
                    appleModeEnabled = currentPrefs.appleModeEnabled,
                    highContrast = currentPrefs.highContrastKeys
                ) {
                    val kbColors = LocalTapwingKeyboardColors.current
                    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(kbColors.boardBackground)
                            .padding(bottom = navBarBottom + 20.dp)
                    ) {
                        HardwareKeyboardCompanionBar(
                            prefs = currentPrefs,
                            suggestions = currentUi.suggestions,
                            clipboardPreview = clipboardController.previewText(),
                            clipboardTimestamp = pasteChip?.timestampMs,
                            clipboardVerificationCode = pasteChip?.isVerificationCode == true,
                            clipboardSensitive = pasteChip?.isSensitive == true,
                            showClipboardAction = !isPrivate,
                            inlineAutofillState = autofillCoordinator.stripState,
                            voiceStateFlow = voiceCoordinator.voiceController.state,
                            onSelectSuggestion = { chip ->
                                currentTarget()?.let {
                                    textCoordinator.applySuggestionChip(textInputHost, it, chip)
                                }
                            },
                            onPasteClipboard = { ts ->
                                clipboardController.pasteFromSuggestion(
                                    timestamp = ts,
                                    context = this@TapwingInputMethodService,
                                    scope = serviceScope,
                                    inputViewActive = inputViewActive,
                                    historyAllowed = clipboardAllowed(),
                                    sensitiveChipAllowed = clipboardController.isSensitiveChipAllowed(prefsLoaded, prefs),
                                    autoClearSystemOnSensitive = prefs.clipboardAutoClearSystemSensitive,
                                    commitText = { text ->
                                        val isProtected = uiState.clipboardVerificationCode ||
                                            clipboardController.pasteSuggestion?.isProtected == true
                                        textCoordinator.commitTextWithUndo(
                                            textInputHost,
                                            currentTarget(),
                                            text,
                                            addSpace = false,
                                            recordUndo = !isProtected,
                                            suppressLearning = true
                                        )
                                    }
                                )
                            },
                            onDismissClipboard = clipboardController::dismiss,
                            onOpenClipboard = {
                                val privateNow = editorController.snapshot.privateEditor || prefs.incognitoMode
                                if (!privateNow) {
                                    if (clipboardAllowed()) {
                                        syncClipboard(updateStrip = false)
                                    }
                                    updateUiStateAndSync { it.copy(panelMode = KeyboardPanelMode.CLIPBOARD) }
                                }
                            },
                            onOpenEmoji = {
                                updateUiStateAndSync { it.copy(panelMode = KeyboardPanelMode.EMOJI) }
                            },
                            onExpandSoftKeys = {
                                hardwareSoftKeysExpanded = true
                                syncInputRootView()
                            },
                            onStartVoice = voiceCoordinator::handleMicClicked,
                            onHoldStartVoice = voiceCoordinator::handleMicHoldStart,
                            onHoldReleaseVoice = voiceCoordinator::handleMicHoldRelease,
                            onFinishVoice = { voiceCoordinator.voiceController.finishAndCommit() },
                            onCancelVoice = { voiceCoordinator.cancel() }
                        )
                    }
                }
            }
        }
    }

    private fun preloadStaticNgramsAsync(locale: String) {
        if (!::staticNgramStore.isInitialized) return
        val baseLang = KeyboardLocales.baseLang(locale)
        serviceScope.launch(Dispatchers.IO) {
            staticNgramStore.load(baseLang)
        }
    }

    private fun toggleLocale() {
        val pool = prefs.enabledLocales.ifEmpty { listOf(prefs.activeLocale) }.distinct()
        if (pool.size <= 1) {
            val shouldOffer = runCatching { shouldOfferSwitchingToNextInputMethod() }.getOrDefault(false)
            val switched = if (shouldOffer) runCatching { switchToNextInputMethod(false) }.getOrDefault(false) else false
            if (!switched) {
                runCatching { (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker() }
            }
            return
        }
        val next = KeyboardLocales.nextEnabledLocale(prefs.activeLocale, pool)
        val snapshot = editorController.snapshot
        updatePref {
            it.copy(
                activeLocale = next,
                perAppLocaleMap = AppLocaleMemory.recordLocaleForApp(
                    existing = it.perAppLocaleMap,
                    packageName = snapshot.packageName,
                    locale = next,
                    enabled = it.perAppLanguageMemoryEnabled,
                    incognitoMode = it.incognitoMode,
                    privateEditor = snapshot.privateEditor
                )
            )
        }
    }

    private fun cycleOneHanded() {
        val next = when (prefs.oneHandedMode) {
            OneHandedMode.OFF -> OneHandedMode.RIGHT
            OneHandedMode.RIGHT -> OneHandedMode.LEFT
            OneHandedMode.LEFT -> OneHandedMode.OFF
        }
        updatePref { it.copy(oneHandedMode = next) }
        updateUiStateAndSync { it.copy(panelMode = KeyboardPanelMode.KEYS) }
    }

    private fun swapOneHandedSide() {
        val next = if (prefs.oneHandedMode == OneHandedMode.RIGHT) OneHandedMode.LEFT else OneHandedMode.RIGHT
        updatePref { it.copy(oneHandedMode = next) }
    }

    private fun hideKeyboard() {
        textCoordinator.clearUndoHistory()
        updateUiStateAndSync { it.copy(panelMode = KeyboardPanelMode.KEYS, textEditSelectionActive = false, proactiveUndo = null) }
        voiceCoordinator.cancel()
        requestHideSelf(0)
    }
}

internal fun isHardwareKeyboardActive(config: Configuration?): Boolean {
    if (config == null) return false
    return HardwareKeyboardCompactState.isHardwareKeyboardActive(
        hardKeyboardHidden = config.hardKeyboardHidden,
        keyboardType = config.keyboard
    )
}

internal fun shouldShowInputViewForHardwareKeyboard(
    systemWantsInputView: Boolean,
    hardwareKeyboardActive: Boolean
): Boolean = HardwareKeyboardCompactState.shouldEvaluateInputViewShown(
    systemWantsInputView = systemWantsInputView,
    hardwareKeyboardActive = hardwareKeyboardActive
)

internal fun resolveHardwareKeyboardCompactState(
    config: Configuration?,
    panelMode: KeyboardPanelMode,
    softKeysExpanded: Boolean = false,
    showImeWithHardKeyboard: Boolean = false
): HardwareKeyboardCompactState = HardwareKeyboardCompactState(
    hardwareKeyboardActive = isHardwareKeyboardActive(config),
    softKeysExpanded = softKeysExpanded || panelMode != KeyboardPanelMode.KEYS,
    showImeWithHardKeyboard = showImeWithHardKeyboard
)

internal fun shouldInterceptBackForPanel(panelMode: KeyboardPanelMode): Boolean =
    panelMode != KeyboardPanelMode.KEYS

internal fun isDarkThemeForNavBar(prefs: TapwingPrefs, systemNightMode: Boolean): Boolean =
    when (prefs.darkMode) {
        DarkModePreference.SYSTEM -> systemNightMode || prefs.themeMode == ThemeMode.AMOLED_DARK
        DarkModePreference.LIGHT -> false
        DarkModePreference.DARK -> true
    }

internal fun resolveWindowBackgroundBlurRadiusPx(
    prefs: TapwingPrefs,
    apiLevel: Int,
    powerSaveMode: Boolean,
    crossWindowBlurEnabled: Boolean,
    density: Float
): Int {
    val blurState = resolveLiquidGlassBlurState(
        appleLiquidGlass = prefs.appleModeEnabled,
        apiLevel = apiLevel,
        powerSaveMode = powerSaveMode,
        highContrast = prefs.highContrastKeys,
        crossWindowBlurEnabled = crossWindowBlurEnabled
    )
    return if (blurState.hardwareBlurEnabled && blurState.windowBlurRadiusDp > 0f && density > 0f) {
        (blurState.windowBlurRadiusDp * density).roundToInt()
    } else {
        0
    }
}

internal fun teardownEnginesForScreenOff(
    isolatedAiClient: IsolatedAiClient?,
    cancelVoice: () -> Unit = {},
    clearSensitiveClipboard: () -> Unit = {},
    clearKeyCache: () -> Unit = {},
    unloadLocalEngines: () -> Unit
) {
    cancelVoice()
    clearSensitiveClipboard()
    clearKeyCache()
    isolatedAiClient?.disconnect()
    unloadLocalEngines()
}
