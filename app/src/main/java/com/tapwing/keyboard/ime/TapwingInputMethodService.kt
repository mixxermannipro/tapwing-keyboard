package com.tapwing.keyboard.ime

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.inputmethodservice.InputMethodService
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.os.SystemClock
import android.text.InputType
import android.util.Size
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.clipboard.ScreenshotMonitor
import com.tapwing.keyboard.clipboard.SENSITIVE_CLIP_EXTRA
import com.tapwing.keyboard.data.openQuickSearch
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.ThemeMode
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.dictionary.SnippetPlaceholderResolver
import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.dictionary.SwipeGestureDecoder
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.ocr.OcrResultBus
import com.tapwing.keyboard.ocr.ScanTextActivity
import com.tapwing.keyboard.settings.SettingsActivity
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.KeyboardFieldContext
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.TapwingKeyboardRoot
import com.tapwing.keyboard.ui.keyboard.TextEditAction
import com.tapwing.keyboard.undo.UndoAnchor
import com.tapwing.keyboard.undo.UndoManager
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.undo.UndoSnapshot
import com.tapwing.keyboard.voice.CloudDictation
import com.tapwing.keyboard.voice.CloudSpeechProvider
import com.tapwing.keyboard.voice.GeminiLiveConfig
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.TapwingVoiceController
import com.tapwing.keyboard.voice.VoiceCommandResult
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val MAX_INLINE_SUGGESTIONS = 6
private const val PASTE_CHIP_LIFETIME_MS = 20_000L
private const val VERIFICATION_CODE_LIFETIME_MS = 90_000L
private const val SCREENSHOT_LIFETIME_SEC = 180L

private val PASTE_DISMISS_KEYS = setOf(
    KeyActionType.CHAR,
    KeyActionType.SPACE,
    KeyActionType.ENTER,
    KeyActionType.BACKSPACE,
    KeyActionType.COMMA,
    KeyActionType.PERIOD
)
private val PUNCTUATION_OUTPUTS = setOf(".", ",", "!", "?", ":", ";", ")", "]", "}", "…")
private val FRENCH_SPACE_PUNCTUATION = setOf("!", "?", ":", ";")
private val WORD_DELETE_REGEX = Regex("""\s*\S+\s*$""")
private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")
private val VOICE_WORD_REGEX = Regex("""[\p{L}]{2,}""")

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
    @Volatile
    private lateinit var dictionaryStore: AdaptiveDictionaryStore
    private lateinit var offlinePackManager: OfflineDictionaryPackManager
    @Volatile
    private lateinit var statsStore: TypingStatsStore
    private lateinit var modelManager: LocalModelManager
    private lateinit var writingToolsEngine: WritingToolsEngine
    @Volatile
    private var clipboardStoreRef: ClipboardStore = ClipboardStore(storageFile = null)
    private var clipboardStore by mutableStateOf(clipboardStoreRef)
    private var clipboardReady = false
    private val unlockEpoch = AtomicLong(0L)
    private val unlockHandled = AtomicBoolean(false)
    private lateinit var voiceController: TapwingVoiceController
    private val undoManager = UndoManager()

    private var currentPrefs by mutableStateOf(TapwingPrefs())
    private var panelMode by mutableStateOf(KeyboardPanelMode.KEYS)
    private var layoutPage by mutableStateOf(KeyboardLayoutPage.LETTERS)
    private var shiftState by mutableStateOf(ShiftState.ONCE)
    private var currentEditorInfo: EditorInfo? = null
    private var resolvedImeAction by mutableStateOf(ResolvedImeAction(KeyActionLabel.ENTER, insertNewlineDirectly = true))
    private var imeActionLabel by mutableStateOf(KeyActionLabel.ENTER)
    private var suggestions by mutableStateOf<List<SuggestionChip>>(emptyList())
    private var isTyping by mutableStateOf(false)
    private var proactiveUndoState by mutableStateOf<UndoSnapshot?>(null)
    private var recentScreenshot by mutableStateOf<RecentScreenshot?>(null)
    private var inlineAutofillViews by mutableStateOf<List<View>>(emptyList())
    private var inlineRequestGeneration = 0
    private var snippetsSnapshot by mutableStateOf<List<TextSnippet>>(emptyList())
    private var recentEmojisSnapshot by mutableStateOf<List<String>>(emptyList())
    private var currentTargetPackage: String = ""
    private var lastSyncedClipKey: String? = null

    private var writingSourceText by mutableStateOf("")
    private var writingOutput by mutableStateOf<WritingToolsOutput?>(null)
    private var writingLoading by mutableStateOf(false)
    private var writingAction by mutableStateOf<WritingAction?>(null)
    private var activeCloudLabel by mutableStateOf<String?>(null)
    private val profileLearningController = ImeProfileLearningController()
    private var userUnlockedReceiver: BroadcastReceiver? = null

    private var textEditSelectionActive by mutableStateOf(false)
    private var quickSearchInitial by mutableStateOf("")

    private var pasteSuggestion by mutableStateOf<CopiedText?>(null)
    private var dismissedCopyTimestamp = -1L
    private var pasteExpiryJob: Job? = null
    private var inputViewActive = false
    private var prefsLoaded = false
    private var privateEditor by mutableStateOf(true)
    private var editorField by mutableStateOf(EditorField.UNKNOWN)
    private var smartFieldType by mutableStateOf(SmartFieldType.NONE)
    private val languageToolsAllowed: Boolean
        get() = editorField.allowsLearning(currentEditorInfo?.imeOptions ?: 0)
    /** Allows smart suggestions, voice dictation & glide typing in browser omniboxes & non-private fields. */
    private val interactiveTypingAllowed: Boolean
        get() = !privateEditor && (languageToolsAllowed || isUrlField)
    private val isEmailField: Boolean get() = editorField == EditorField.EMAIL || smartFieldType == SmartFieldType.EMAIL
    private val isUrlField: Boolean get() = editorField == EditorField.URL
    private val hasSmartField: Boolean get() = !privateEditor && smartFieldType != SmartFieldType.NONE
    private var voicePrefs: TapwingPrefs? = null
    private var voiceEditJob: Job? = null
    private var voiceEditGeneration = 0
    private var lastVoiceInsertedWords: Set<String> = emptySet()

    private data class EditorFingerprint(
        val packageName: String,
        val fieldId: Int,
        val inputType: Int,
        val imeOptions: Int,
        val hintText: String,
        val initialSelStart: Int,
        val initialSelEnd: Int
    )
    private var lastEditorFingerprint: EditorFingerprint? = null

    private data class CopiedText(val text: String, val timestamp: Long, val verificationCode: Boolean)

    private var lastSpaceTapMs: Long = 0L
    private var manualShiftActive: Boolean = false
    private var lastManualShiftTapUptimeMs: Long = 0L
    private var shiftActivatedByAutoCap: Boolean = true

    // Smart typing trackers: 1-tap Backspace reverts autocorrect, and punctuation cleans chip space.
    private var pendingSmartUndoPair: Pair<String, String>? = null
    private var pendingSuggestionSpace: UndoAnchor? = null
    private var editorGeneration = 0L
    private var writingJob: Job? = null
    private var writingTarget: WritingTarget? = null
    private var lastWordBeforeEmoji: String = ""
    private var lastSuggestionKey: String = ""
    private val suggestionGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val pendingSwipeDeletedChunks = mutableListOf<String>()

    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        syncSystemClipboard(updateStrip = inputViewActive)
    }

    private fun syncSystemClipboard(updateStrip: Boolean = true) {
        if (!inputViewActive || !clipboardReady || !prefsLoaded) return
        val clip = runCatching { getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        if (updateStrip) updatePasteSuggestion(clip)
        if (clip == null || clip.itemCount == 0) return
        val first = clip.getItemAt(0)
        val key = "${clip.description.timestamp}_${clip.itemCount}_${first.uri ?: first.text?.hashCode()}"
        if (key == lastSyncedClipKey) return
        lastSyncedClipKey = key
        if (!clipboardAllowed() || clip.description.isSensitive()) {
            dismissedCopyTimestamp = clip.description.timestamp
            return
        }

        val uri = first.uri
        if (uri != null && clip.description.hasMimeType("image/*")) {
            if (ScreenshotMonitor.isSelfCopiedEvent(uri)) return
            val generation = editorGeneration
            serviceScope.launch {
                val image = ScreenshotMonitor.cacheImageLocally(this@TapwingInputMethodService, uri)
                    ?: return@launch
                if (!isCurrentEditor(generation) || !clipboardAllowed()) {
                    image.file.delete()
                    if (lastSyncedClipKey == key) lastSyncedClipKey = null
                    return@launch
                }
                val saved = saveClipboardImage(image, getString(R.string.clipboard_copied_image)) ?: return@launch
                val ageSec = (System.currentTimeMillis() - clip.description.timestamp) / 1000L
                if (key == lastSyncedClipKey && currentPrefs.screenshotSuggestionChip &&
                    ageSec in 0..SCREENSHOT_LIFETIME_SEC
                ) {
                    val file = File(requireNotNull(saved.imagePath))
                    recentScreenshot = RecentScreenshot(
                        uri = ScreenshotMonitor.fileProviderUri(this@TapwingInputMethodService, file),
                        displayName = saved.text,
                        dateAddedSec = clip.description.timestamp / 1000L,
                        localImagePath = file.absolutePath,
                        ocrText = saved.ocrText
                    )
                }
            }
            return
        }

        val parts = (0 until clip.itemCount).mapNotNull { idx ->
            clip.getItemAt(idx).text?.toString()
        }
        val text = parts.joinToString("\n")
        if (text.isNotBlank()) {
            val isVerificationCode = SuggestionEngine.extractOtpFromClipboard(text) != null
            if (SensitiveEditorGuard.shouldPersistClipboardEntry(
                    isMarkedSensitive = clip.description.isSensitive(),
                    isVerificationCode = isVerificationCode,
                    text = text
                )
            ) {
                clipboardStore.addClip(text, currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
            }
        }
    }

    private fun saveClipboardImage(image: ScreenshotMonitor.CachedImage, label: String): ClipboardClip? {
        val mime = if (image.file.extension.equals("webp", ignoreCase = true)) "image/webp" else "image/png"
        val saved = clipboardStore.addImageClip(
            imagePath = image.file.path,
            mimeType = mime,
            displayLabel = label,
            retention = currentPrefs.clipboardRetention,
            maxUnpinnedItems = currentPrefs.clipboardMaxItems,
            imageDigest = image.digest
        )
        if (saved == null) image.file.delete()
        return saved
    }

    private fun isCurrentEditor(generation: Long): Boolean =
        generation == editorGeneration && inputViewActive && currentInputConnection != null

    private fun clipboardAllowed() =
        clipboardReady && prefsLoaded && currentPrefs.clipboardEnabled && !currentPrefs.incognitoMode && !privateEditor

    private fun ClipDescription.isSensitive() =
        extras?.getBoolean(SENSITIVE_CLIP_EXTRA) == true

    private fun updatePasteSuggestion(
        clip: android.content.ClipData? = if (clipboardAllowed()) {
            runCatching { getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        } else null
    ) {
        pasteExpiryJob?.cancel()
        pasteExpiryJob = null
        pasteSuggestion = if (clipboardAllowed() && inputViewActive && clip != null &&
            clip.itemCount > 0 && !clip.description.isSensitive() && !clip.description.hasMimeType("image/*") &&
            clip.description.timestamp != dismissedCopyTimestamp
        ) {
            val timestamp = clip.description.timestamp
            val item = clip.getItemAt(0)
            val rawText = item.text?.toString()
            rawText?.takeIf { it.isNotBlank() }?.let { text ->
                val code = SuggestionEngine.extractOtpFromClipboard(text)
                when {
                    code == null && System.currentTimeMillis() - timestamp in 0 until PASTE_CHIP_LIFETIME_MS ->
                        CopiedText(text, timestamp, verificationCode = false)
                    code != null && System.currentTimeMillis() - timestamp in 0 until VERIFICATION_CODE_LIFETIME_MS ->
                        CopiedText(code, timestamp, verificationCode = true)
                    else -> null
                }
            }
        } else null
        val shown = pasteSuggestion
        if (shown != null) {
            val lifetime = if (shown.verificationCode) VERIFICATION_CODE_LIFETIME_MS else PASTE_CHIP_LIFETIME_MS
            pasteExpiryJob = serviceScope.launch {
                delay((shown.timestamp + lifetime - System.currentTimeMillis()).coerceAtLeast(0))
                if (pasteSuggestion == shown) pasteSuggestion = null
            }
        }
    }

    private fun pasteFromSuggestion(timestamp: Long) {
        val shown = pasteSuggestion?.takeIf { it.timestamp == timestamp } ?: return
        updatePasteSuggestion()
        if (shown != pasteSuggestion) return
        if (commitTextWithUndo(shown.text, addSpace = false)) dismissPasteSuggestion(timestamp)
    }

    private fun dismissPasteSuggestion(timestamp: Long) {
        if (pasteSuggestion?.timestamp != timestamp) return
        dismissedCopyTimestamp = timestamp
        pasteExpiryJob?.cancel()
        pasteSuggestion = null
    }

    private fun editorFieldFor(info: EditorInfo?): EditorField {
        val extraHints = info?.extras?.getStringArray("autofillHints")
            ?: info?.extras?.getString("autofillHints")?.let { arrayOf(it) }
        return EditorField.detect(
            inputType = info?.inputType ?: InputType.TYPE_NULL,
            fieldName = info?.fieldName,
            hint = info?.hintText?.toString(),
            label = info?.label?.toString(),
            autofillHints = extraHints
        )
    }

    private fun detectSmartField(info: EditorInfo?, isPrivate: Boolean): SmartFieldType {
        if (info == null || isPrivate) return SmartFieldType.NONE
        val extraHints = info.extras?.getStringArray("autofillHints")
            ?: info.extras?.getString("autofillHints")?.let { arrayOf(it) }
        return SmartFieldDetector.detectField(
            inputType = info.inputType,
            fieldName = info.fieldName,
            hint = info.hintText?.toString(),
            label = info.label?.toString(),
            autofillHints = extraHints
        )
    }

    private fun commitPendingProfileSnapshot() {
        val snapshot = profileLearningController.consumePending() ?: return
        if (!TapwingPreferencesRepository.isUserUnlocked(this)) return
        if (!currentPrefs.smartProfileAutoLearn || !currentPrefs.learningEnabled || currentPrefs.incognitoMode) return
        dictionaryStore.recordLearnedProfileValue(
            fieldType = snapshot.fieldType,
            rawValue = snapshot.text,
            appPackage = if (currentPrefs.perAppLearningEnabled) snapshot.appPackage else null,
            learningEnabled = true,
            incognito = false
        )
    }

    private fun refreshPendingProfileSnapshot(before: String, after: String) {
        if (privateEditor || smartFieldType == SmartFieldType.NONE ||
            !currentPrefs.smartProfileAutoLearn || !currentPrefs.learningEnabled || currentPrefs.incognitoMode
        ) {
            profileLearningController.clear()
            return
        }
        profileLearningController.updateActiveFieldText(
            fieldType = smartFieldType,
            rawText = before + after,
            appPackage = currentTargetPackage,
            editorGeneration = editorGeneration,
            privateEditor = privateEditor,
            autoLearnEnabled = currentPrefs.smartProfileAutoLearn,
            learningEnabled = currentPrefs.learningEnabled,
            incognitoMode = currentPrefs.incognitoMode
        )
    }

    private fun handleLongPressSuggestion(chip: SuggestionChip) {
        if (privateEditor || currentPrefs.incognitoMode) return
        if (chip.isEmoji || chip.isMath || chip.isShortcut || chip.isGrammarFix) return
        if (chip.isSmartFill && chip.smartFieldType != null) {
            dictionaryStore.removeLearnedProfileValue(chip.smartFieldType, chip.text)
        } else {
            dictionaryStore.removeLearnedWord(chip.text)
        }
        refreshContextAndSuggestions(force = true)
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        prefsRepo = TapwingPreferencesRepository.getInstance(this)
        secureKeyStorage = SecureKeyStorage.getInstance(this)
        dictionaryStore = AdaptiveDictionaryStore.createForContext(this)
        offlinePackManager = OfflineDictionaryPackManager(this)
        statsStore = TypingStatsStore.createForContext(this)
        modelManager = LocalModelManager.getInstance(this)
        writingToolsEngine = WritingToolsEngine(
            secureKeyStorage = secureKeyStorage,
            dictionaryStoreProvider = { dictionaryStore },
            modelManager = modelManager,
            appContext = applicationContext
        )
        val initialUnlockEpoch = unlockEpoch.get()
        serviceScope.launch {
            val loadedClipboard = withContext(Dispatchers.IO) {
                ClipboardStore.createForContext(this@TapwingInputMethodService)
            }
            if (unlockEpoch.get() != initialUnlockEpoch) return@launch
            clipboardStoreRef = loadedClipboard
            clipboardStore = loadedClipboard
            clipboardReady = true
            if (prefsLoaded) clipboardStore.prune(currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
            if (inputViewActive) {
                syncSystemClipboard()
            }
        }
        registerUserUnlockedReceiverIfNeeded()
        snippetsSnapshot = dictionaryStore.listSnippets()
        recentEmojisSnapshot = dictionaryStore.listRecentEmojis()
        voiceController = TapwingVoiceController(
            context = this,
            modelManager = modelManager,
            onTranscriptReady = ::handleVoiceTranscript,
            onNeedAudioPermission = { PermissionBridgeActivity.requestRecordAudio(this) }
        )

        serviceScope.launch {
            prefsRepo.prefsFlow.collect { prefs ->
                val previous = currentPrefs
                val hadPrefs = prefsLoaded
                val clipboardWasAllowed = clipboardAllowed()
                currentPrefs = prefs
                prefsLoaded = true
                if (!hadPrefs || previous.darkMode != prefs.darkMode ||
                    previous.themeMode != prefs.themeMode ||
                    previous.appleModeEnabled != prefs.appleModeEnabled
                ) {
                    updateSystemNavBarAppearance()
                }
                if (inputViewActive) {
                    val resolved = ImeActionResolver.resolve(
                        imeOptions = currentEditorInfo?.imeOptions ?: 0,
                        inputType = currentEditorInfo?.inputType ?: 0,
                        alwaysNewline = prefs.enterKeyAlwaysNewline,
                        packageName = currentEditorInfo?.packageName.orEmpty()
                    )
                    resolvedImeAction = resolved
                    imeActionLabel = resolved.label
                }
                if (inputViewActive && clipboardWasAllowed != clipboardAllowed()) {
                    if (clipboardAllowed()) {
                        syncSystemClipboard()
                    } else {
                        updatePasteSuggestion()
                    }
                }
                if (hadPrefs && previous.incognitoMode != prefs.incognitoMode) {
                    resetWritingRequest()
                    cancelVoice()
                    recentScreenshot = null
                }
                if (inputViewActive) refreshContextAndSuggestions()
                if (!prefs.inlineAutofillEnabled) clearAutofillSuggestions()
                val languageChanged = !hadPrefs || previous.activeLocale != prefs.activeLocale
                if (languageChanged) offlinePackManager.preloadLocaleAsync(prefs.activeLocale)
                if ((languageChanged || previous.voiceEngine != prefs.voiceEngine) &&
                    prefs.voiceEngine == VoiceEngineMode.AUTO_LOCAL_FIRST
                ) voiceController.prepareOfflineSpeech(prefs.activeLocale)
                if (clipboardReady && (!hadPrefs || previous.clipboardRetention != prefs.clipboardRetention ||
                        previous.clipboardMaxItems != prefs.clipboardMaxItems)
                ) clipboardStore.prune(prefs.clipboardRetention, prefs.clipboardMaxItems)
            }
        }

        runCatching {
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.addPrimaryClipChangedListener(clipboardListener)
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
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_USER_UNLOCKED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        // Close TOCTOU window if user unlocked between the initial check and registerReceiver().
        if (TapwingPreferencesRepository.isUserUnlocked(this)) {
            runCatching { unregisterReceiver(receiver) }
            userUnlockedReceiver = null
            handleUserUnlocked()
        }
    }

    private fun handleUserUnlocked() {
        if (!unlockHandled.compareAndSet(false, true)) return
        val epoch = unlockEpoch.incrementAndGet()
        prefsRepo.reloadAfterUnlock()
        offlinePackManager.onUserUnlocked()
        modelManager.onUserUnlocked()
        serviceScope.launch(Dispatchers.IO) {
            val unlockedDict = AdaptiveDictionaryStore.createForContext(this@TapwingInputMethodService)
            val unlockedStats = TypingStatsStore.createForContext(this@TapwingInputMethodService)
            val unlockedClipboard = ClipboardStore.createForContext(this@TapwingInputMethodService)
            val refreshedSnippets = unlockedDict.listSnippets()
            val refreshedEmojis = unlockedDict.listRecentEmojis()
            dictionaryStore = unlockedDict
            statsStore = unlockedStats
            clipboardStoreRef = unlockedClipboard
            withContext(Dispatchers.Main) {
                if (unlockEpoch.get() != epoch) return@withContext
                clipboardStore = unlockedClipboard
                clipboardReady = true
                snippetsSnapshot = refreshedSnippets
                recentEmojisSnapshot = refreshedEmojis
                if (prefsLoaded) {
                    clipboardStore.prune(currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
                }
                if (inputViewActive) {
                    syncSystemClipboard()
                    refreshContextAndSuggestions(force = true)
                }
            }
        }
    }

    override fun onCreateInputView(): View {
        attachTreeOwners(window?.window?.decorView)
        updateSystemNavBarAppearance()
        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            attachTreeOwners(this)
            setContent {
                val voiceUiState by voiceController.state.collectAsState()
                val clips by clipboardStore.items.collectAsState()
                LaunchedEffect(panelMode) {
                    syncBackCallback(panelMode)
                }

                TapwingKeyboardRoot(
                    prefs = currentPrefs,
                    panelMode = panelMode,
                    layoutPage = layoutPage,
                    shiftState = shiftState,
                    imeActionLabel = imeActionLabel,
                    fieldContext = when {
                        isEmailField -> KeyboardFieldContext.EMAIL
                        isUrlField -> KeyboardFieldContext.URL
                        else -> KeyboardFieldContext.DEFAULT
                    },
                    isPasswordField = editorField == EditorField.PASSWORD,
                    suggestions = suggestions,
                    isTyping = isTyping,
                    proactiveUndo = proactiveUndoState,
                    recentScreenshot = recentScreenshot.takeIf { !privateEditor && !currentPrefs.incognitoMode },
                    clipboardPreview = pasteSuggestion?.text?.take(160)?.replace(WHITESPACE_COLLAPSE_REGEX, " "),
                    clipboardTimestamp = pasteSuggestion?.timestamp,
                    clipboardVerificationCode = pasteSuggestion?.verificationCode == true,
                    onPasteClipboard = ::pasteFromSuggestion,
                    onDismissClipboard = ::dismissPasteSuggestion,
                    inlineAutofillViews = inlineAutofillViews,
                    snippets = snippetsSnapshot,
                    recentEmojis = recentEmojisSnapshot,
                    voiceState = voiceUiState,
                    writingSourceText = writingSourceText,
                    writingOutput = writingOutput,
                    writingLoading = writingLoading,
                    writingAction = writingAction,
                    activeCloudLabel = activeCloudLabel,
                    clips = clips.takeIf { clipboardAllowed() }.orEmpty(),
                    textEditSelectionActive = textEditSelectionActive,
                    quickSearchInitial = quickSearchInitial,
                    onKeyPress = ::handleKeyPress,
                    onSwipeWord = ::handleSwipeWord,
                    onSwipePreview = ::handleSwipePreview,
                    onCursorMove = ::moveCursor2D,
                    onDeletePreviousWord = ::deletePreviousWordSwipeStep,
                    onSwipeBackspaceEnd = ::finishBackspaceSwipe,
                    onSwitchLanguage = ::toggleLocale,
                    onToggleOneHandedSide = ::swapOneHandedSide,
                    onExitOneHanded = { updatePref { it.copy(oneHandedMode = OneHandedMode.OFF) } },
                    onSelectSuggestion = ::applySuggestionChip,
                    onLongPressSuggestion = ::handleLongPressSuggestion,
                    onTriggerUndo = { performUndo() },
                    onEditorUndo = { performUndo(allowHostUndo = true) },
                    onDismissUndo = {
                        undoManager.dismissBanner()
                        proactiveUndoState = null
                    },
                    onTapScreenshotChip = ::handleScreenshotPasteImage,
                    onTapScreenshotOcr = ::handleScreenshotPasteOcr,
                    onDismissScreenshotChip = { recentScreenshot = null },
                    onOpenToolsHub = { panelMode = KeyboardPanelMode.TOOLS_HUB },
                    onOpenCustomizeBar = { panelMode = KeyboardPanelMode.CUSTOMIZE_BAR },
                    onQuickAction = ::handleQuickBarAction,
                    onUpdateQuickBar = { list -> updatePref { it.copy(quickBarActions = list) } },
                    onResetQuickBar = { updatePref { it.copy(quickBarActions = QuickBarAction.DEFAULT_ACTIONS) } },
                    onCloseSubPanel = {
                        textEditSelectionActive = false
                        panelMode = KeyboardPanelMode.KEYS
                    },
                    onOpenWritingTools = ::openWritingTools,
                    onWritingOnboardingContinue = {
                        updatePref { it.copy(aiOnboardingSeen = true) }
                        openWritingToolsScreen()
                    },
                    onRunWritingAction = ::runWritingAction,
                    onApplyWritingResult = ::applyWritingToolsResult,
                    onOpenClipboard = {
                        if (clipboardAllowed()) {
                            syncSystemClipboard(updateStrip = false)
                            panelMode = KeyboardPanelMode.CLIPBOARD
                        }
                    },
                    onOpenSnippets = {
                        snippetsSnapshot = dictionaryStore.listSnippets()
                        panelMode = KeyboardPanelMode.SNIPPETS
                    },
                    onInsertSnippet = { _, resolvedText ->
                        if (languageToolsAllowed && commitTextWithUndo(resolvedText)) {
                            statsStore.recordSnippetInserted(resolvedText.length, privateEditor || currentPrefs.incognitoMode)
                            panelMode = KeyboardPanelMode.KEYS
                        }
                    },
                    onPasteClip = paste@{ clip ->
                        if (!clipboardAllowed()) return@paste
                        if (clip.isImage) {
                            pasteImageClip(clip)
                        } else {
                            commitTextWithUndo(clip.text, addSpace = false)
                        }
                        panelMode = KeyboardPanelMode.KEYS
                    },
                    onPasteClipOcr = { clip ->
                        handleClipOcrPaste(clip)
                        panelMode = KeyboardPanelMode.KEYS
                    },
                    onTogglePinClip = { clip ->
                        clipboardStore.togglePin(clip.id, currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
                    },
                    onDeleteClip = { clip ->
                        clipboardStore.deleteClip(clip.id, currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
                    },
                    onClearUnpinnedClips = {
                        clipboardStore.clearUnpinned(currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
                    },
                    onOpenResize = { panelMode = KeyboardPanelMode.RESIZE },
                    onUpdateScalePercent = { pct -> updatePref { it.copy(keyboardScalePercent = pct) } },
                    onUpdateBottomLiftDp = { dp -> updatePref { it.copy(keyboardBottomLiftDp = dp) } },
                    onResetResize = {
                        updatePref { it.copy(keyboardScalePercent = 100, keyboardBottomLiftDp = 0) }
                    },
                    onOpenTextEdit = { panelMode = KeyboardPanelMode.TEXT_EDIT },
                    onToggleTextEditSelection = { textEditSelectionActive = !textEditSelectionActive },
                    onTextEditAction = ::performTextEditAction,
                    onOpenScanText = ::launchScanTextActivity,
                    onOpenEmoji = { panelMode = KeyboardPanelMode.EMOJI },
                    onInsertEmoji = { emoji ->
                        if (languageToolsAllowed && lastWordBeforeEmoji.isNotEmpty()) {
                            dictionaryStore.recordEmojiAfterWord(
                                word = lastWordBeforeEmoji,
                                emoji = emoji,
                                learningEnabled = currentPrefs.learningEnabled,
                                incognito = currentPrefs.incognitoMode
                            )
                        }
                        dictionaryStore.recordRecentEmoji(
                            emoji = emoji,
                            learningEnabled = languageToolsAllowed && currentPrefs.learningEnabled,
                            incognito = currentPrefs.incognitoMode
                        )
                        recentEmojisSnapshot = dictionaryStore.listRecentEmojis()
                        currentInputConnection?.safeCommitText(emoji, 1)
                        pendingSmartUndoPair = null
                        pendingSuggestionSpace = null
                        refreshContextAndSuggestions()
                    },
                    onBackspace = { handleBackspace() },
                    onCycleOneHanded = ::cycleOneHanded,
                    onToggleIncognito = {
                        updatePref { it.copy(incognitoMode = !it.incognitoMode) }
                        panelMode = KeyboardPanelMode.KEYS
                    },
                    onOpenQuickSearch = ::openQuickSearchPanel,
                    onInsertSearchLink = { query ->
                        currentPrefs.quickSearchEngine.url(query)?.let { link ->
                            if (commitTextWithUndo(link)) panelMode = KeyboardPanelMode.KEYS
                        }
                    },
                    onOpenSearch = { query ->
                        if (openQuickSearch(this@TapwingInputMethodService, currentPrefs, query)) panelMode = KeyboardPanelMode.KEYS
                        else android.widget.Toast.makeText(this@TapwingInputMethodService, R.string.search_no_browser, android.widget.Toast.LENGTH_SHORT).show()
                    },
                    onToggleAppleMode = {
                        updatePref { it.copy(appleModeEnabled = !it.appleModeEnabled) }
                    },
                    onOpenSettings = ::launchSettingsActivity,
                    onStartVoice = ::handleVoiceMicClicked,
                    onVoiceOnboardingGetStarted = {
                        updatePref { it.copy(voiceOnboardingSeen = true) }
                        panelMode = KeyboardPanelMode.KEYS
                        startVoice()
                    },
                    onFinishVoice = { voiceController.finishAndCommit() },
                    onCancelVoice = { cancelVoice() },
                    onToggleVoiceMinimize = { voiceController.toggleMinimized() },
                    onToggleVoicePause = { voiceController.togglePause() },
                    onToggleVoiceMultilingual = { toggleVoiceMultilingual() },
                    onQuickVoicePolish = ::runQuickVoicePolish,
                    onDismissVoiceError = { voiceController.clearError() },
                    onHideKeyboard = ::hideKeyboard
                )
            }
        }
        return composeView
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private fun editorFingerprintFor(info: EditorInfo?): EditorFingerprint = EditorFingerprint(
        packageName = info?.packageName.orEmpty(),
        fieldId = info?.fieldId ?: 0,
        inputType = info?.inputType ?: 0,
        imeOptions = info?.imeOptions ?: 0,
        hintText = info?.hintText?.toString().orEmpty(),
        initialSelStart = info?.initialSelStart ?: -1,
        initialSelEnd = info?.initialSelEnd ?: -1
    )

    private fun updateEditorClassification(info: EditorInfo?) {
        val nextField = editorFieldFor(info)
        val nextPrivate = SensitiveEditorGuard.isSensitiveEditor(info) || nextField.isPrivate(info?.imeOptions ?: 0)
        currentEditorInfo = info
        currentTargetPackage = info?.packageName.orEmpty()
        editorField = nextField
        privateEditor = nextPrivate
        smartFieldType = detectSmartField(info, nextPrivate)
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        val nextField = editorFieldFor(info)
        val nextPrivate = SensitiveEditorGuard.isSensitiveEditor(info) || nextField.isPrivate(info?.imeOptions ?: 0)
        val nextFingerprint = editorFingerprintFor(info)
        val changedEditor = !restarting ||
            lastEditorFingerprint != nextFingerprint ||
            privateEditor != nextPrivate
        lastEditorFingerprint = nextFingerprint
        if (changedEditor) {
            commitPendingProfileSnapshot()
            editorGeneration++
            resetWritingRequest()
            if (nextPrivate) recentScreenshot = null
            cancelVoice()
            undoManager.clear()
            proactiveUndoState = null
            lastSuggestionKey = ""
            lastVoiceInsertedWords = emptySet()
            clearAutofillSuggestions()
        }
        updateEditorClassification(info)
        if (inputViewActive) {
            updatePasteSuggestion()
            refreshContextAndSuggestions()
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        commitPendingProfileSnapshot()
        editorGeneration++
        resetWritingRequest()
        clearAutofillSuggestions()
        cancelVoice()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        // Offload disk stat/reload I/O from Main Thread so keyboard opens with zero frame drops!
        serviceScope.launch(Dispatchers.IO) {
            dictionaryStore.reloadIfModifiedOnDisk()
            offlinePackManager.refreshStates()
            modelManager.refreshStates()
            val refreshedSnippets = dictionaryStore.listSnippets()
            val refreshedEmojis = dictionaryStore.listRecentEmojis()
            withContext(Dispatchers.Main) {
                snippetsSnapshot = refreshedSnippets
                recentEmojisSnapshot = refreshedEmojis
                if (inputViewActive) refreshContextAndSuggestions(force = true)
            }
        }
        offlinePackManager.preloadLocaleAsync(currentPrefs.activeLocale)
        if (currentPrefs.voiceEngine == VoiceEngineMode.AUTO_LOCAL_FIRST) {
            voiceController.prepareOfflineSpeech(currentPrefs.activeLocale)
        }
        if (currentPrefs.voiceEngine == VoiceEngineMode.AUTO_LOCAL_FIRST ||
            currentPrefs.voiceEngine == VoiceEngineMode.LOCAL_WHISPER
        ) {
            voiceController.warmInstalledLocalModel(
                locale = currentPrefs.activeLocale,
                preferredModelId = currentPrefs.selectedWhisperModelId,
                preferMultilingual = currentPrefs.voiceMultilingualCodeSwitching
            )
        }

        updateEditorClassification(info)
        lastEditorFingerprint = editorFingerprintFor(info)
        inputViewActive = true
        if (clipboardReady && prefsLoaded) {
            clipboardStore.prune(currentPrefs.clipboardRetention, currentPrefs.clipboardMaxItems)
        }
        syncSystemClipboard(updateStrip = true)

        resolvedImeAction = resolveImeAction(info)
        imeActionLabel = resolvedImeAction.label
        layoutPage = SmartLayoutBehavior.initialPageForInputType(info?.inputType ?: InputType.TYPE_CLASS_TEXT)
        panelMode = KeyboardPanelMode.KEYS
        textEditSelectionActive = false
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        pendingSwipeDeletedChunks.clear()
        lastSpaceTapMs = 0L
        lastSuggestionKey = ""

        consumePendingOcrText()
        refreshContextAndSuggestions()
        voiceController.resumeIfWithinGrace(
            graceMs = currentPrefs.voiceRotationGraceMs,
            strictLanguageLock = currentPrefs.voiceStrictLanguageLock
        )
    }

    override fun onWindowShown() {
        super.onWindowShown()
        syncSystemClipboard(updateStrip = inputViewActive)
        updateSystemNavBarAppearance()
        syncBackCallback(panelMode)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        commitPendingProfileSnapshot()
        inputViewActive = false
        pasteExpiryJob?.cancel()
        pasteSuggestion = null
        val dictToFlush = if (::dictionaryStore.isInitialized) dictionaryStore else null
        val statsToFlush = if (::statsStore.isInitialized) statsStore else null
        val clipToFlush = if (clipboardReady) clipboardStore else null
        serviceScope.launch(Dispatchers.IO) {
            dictToFlush?.flush()
            statsToFlush?.flush()
            clipToFlush?.flush()
        }
        if (finishingInput) clearAutofillSuggestions()
        cancelVoice(keepRotationResume = !finishingInput)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
    }

    private fun isKeyboardDark(): Boolean {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return when (currentPrefs.darkMode) {
            DarkModePreference.SYSTEM -> systemDark || currentPrefs.themeMode == ThemeMode.AMOLED_DARK
            DarkModePreference.LIGHT -> false
            DarkModePreference.DARK -> true
        }
    }

    // ViewStyle.BaseBuilder carries a library restriction annotation in androidx.autofill 1.3.0
    // even though ViewStyle.Builder is the documented public builder API for IME inline chips.
    @SuppressLint("RestrictedApi")
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!currentPrefs.inlineAutofillEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }
        val density = resources.displayMetrics.density
        val minW = (36f * density).toInt()
        val minH = (36f * density).toInt()
        val maxW = (resources.configuration.screenWidthDp - 88).coerceIn(96, 280).let { (it * density).toInt() }
        val maxH = (40f * density).toInt()

        val dark = isKeyboardDark()
        val chipDrawable = if (dark) R.drawable.bg_autofill_chip_dark else R.drawable.bg_autofill_chip_light
        val titleColor = if (dark) 0xFFF1F3F4.toInt() else 0xFF1F1F1F.toInt()
        val subtitleColor = if (dark) 0xFF9AA0A6.toInt() else 0xFF5F6368.toInt()
        val padH = (12f * density).toInt()
        val padV = (4f * density).toInt()
        val marginH = (3f * density).toInt()
        val marginV = (2f * density).toInt()

        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(
                ViewStyle.Builder()
                    .setBackground(Icon.createWithResource(this, chipDrawable))
                    .setPadding(padH, padV, padH, padV)
                    .setLayoutMargin(marginH, marginV, marginH, marginV)
                    .build()
            )
            .setTitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(titleColor)
                    .setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    .build()
            )
            .setSubtitleStyle(
                TextViewStyle.Builder()
                    .setTextColor(subtitleColor)
                    .setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    .build()
            )
            .setStartIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((20f * density).toInt())
                    .setMaxHeight((20f * density).toInt())
                    .setLayoutMargin(0, 0, (6f * density).toInt(), 0)
                    .build()
            )
            .setEndIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((16f * density).toInt())
                    .setMaxHeight((16f * density).toInt())
                    .setLayoutMargin((6f * density).toInt(), 0, 0, 0)
                    .build()
            )
            .setSingleIconChipStyle(
                ViewStyle.Builder()
                    .setBackground(Icon.createWithResource(this, chipDrawable))
                    .setPadding((8f * density).toInt(), padV, (8f * density).toInt(), padV)
                    .setLayoutMargin(marginH, marginV, marginH, marginV)
                    .build()
            )
            .setSingleIconChipIconStyle(
                ImageViewStyle.Builder()
                    .setMaxWidth((20f * density).toInt())
                    .setMaxHeight((20f * density).toInt())
                    .build()
            )
            .build()

        val stylesBundle = UiVersions.newStylesBuilder()
            .addStyle(style)
            .build()

        val chipSpec = InlinePresentationSpec.Builder(Size(minW, minH), Size(maxW, maxH))
            .setStyle(stylesBundle)
            .build()
        return InlineSuggestionsRequest.Builder(listOf(chipSpec))
            .setMaxSuggestionCount(MAX_INLINE_SUGGESTIONS)
            .setSupportedLocales(LocaleList.getDefault())
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setInlineTooltipPresentationSpec(chipSpec)
                }
            }.build()
    }

    private fun clearAutofillSuggestions() {
        inlineRequestGeneration++
        inlineAutofillViews = emptyList()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        clearAutofillSuggestions()
        if (!currentPrefs.inlineAutofillEnabled || currentInputConnection == null) return false
        val suggestions = response.inlineSuggestions
            .sortedByDescending { it.info.isPinned }
            .take(MAX_INLINE_SUGGESTIONS)
        if (suggestions.isEmpty()) return false

        val generation = inlineRequestGeneration
        val executor = ContextCompat.getMainExecutor(this)
        val rendered = arrayOfNulls<View>(suggestions.size)
        var requested = 0
        suggestions.forEachIndexed { index, suggestion ->
            val wrap = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            // InlineContentView's default surface order is required for provider touch events.
            val request = runCatching {
                suggestion.inflate(this, Size(wrap, wrap), executor) { view ->
                    if (generation == inlineRequestGeneration && currentPrefs.inlineAutofillEnabled && view != null) {
                        rendered[index] = view
                        inlineAutofillViews = rendered.filterNotNull()
                    }
                }
            }
            if (request.isSuccess) requested++
        }
        return requested > 0
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        voiceController.markConfigurationPause()
        super.onConfigurationChanged(newConfig)
    }

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: android.view.inputmethod.InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        @Suppress("DEPRECATION")
        val rawTag = newSubtype?.languageTag?.takeIf { it.isNotBlank() }
            ?: newSubtype?.locale?.takeIf { it.isNotBlank() }
            ?: return
        val mapped = KeyboardLocales.normalizeLocaleCode(rawTag)
        if (mapped != currentPrefs.activeLocale) {
            updatePref { prefs ->
                val nextEnabled = if (mapped in prefs.enabledLocales) prefs.enabledLocales else prefs.enabledLocales + mapped
                prefs.copy(activeLocale = mapped, enabledLocales = nextEnabled)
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
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            pendingSmartUndoPair = null
            pendingSuggestionSpace = null
            if (proactiveUndoState != null &&
                currentInputConnection?.readUndoAnchor()?.let(undoManager::matchingUndo) == null
            ) {
                undoManager.dismissBanner()
                proactiveUndoState = null
            }
            if (panelMode == KeyboardPanelMode.KEYS) {
                refreshContextAndSuggestions()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            LocalInferenceEngine.unloadAll()
            LocalLlmEngine.unloadAll()
            SherpaOnnxEngine.unloadAll()
            if (::offlinePackManager.isInitialized) offlinePackManager.clearMemoryCache()
        } else if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW) {
            LocalInferenceEngine.unloadWhisper()
            LocalLlmEngine.unloadAll()
            SherpaOnnxEngine.unloadAll()
        }
    }

    private var backCallbackRegistered: Boolean = false
    private var panelBackCallback: Any? = null

    private fun isSystemNightMode(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun updateSystemNavBarAppearance() {
        val win = window?.window ?: return
        runCatching {
            WindowCompat.setDecorFitsSystemWindows(win, false)
            val isDark = isDarkThemeForNavBar(currentPrefs, isSystemNightMode())
            WindowInsetsControllerCompat(win, win.decorView).isAppearanceLightNavigationBars = !isDark
        }
    }

    private fun syncBackCallback(mode: KeyboardPanelMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val dispatcher = runCatching { window?.window?.onBackInvokedDispatcher }.getOrNull() ?: return
        val shouldRegister = shouldInterceptBackForPanel(mode)
        if (shouldRegister && !backCallbackRegistered) {
            val cb = (panelBackCallback as? android.window.OnBackInvokedCallback)
                ?: android.window.OnBackInvokedCallback {
                    if (shouldInterceptBackForPanel(panelMode)) {
                        panelMode = KeyboardPanelMode.KEYS
                    }
                }.also { panelBackCallback = it }
            runCatching {
                dispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb
                )
                backCallbackRegistered = true
            }
        } else if (!shouldRegister && backCallbackRegistered) {
            (panelBackCallback as? android.window.OnBackInvokedCallback)?.let { cb ->
                runCatching { dispatcher.unregisterOnBackInvokedCallback(cb) }
            }
            backCallbackRegistered = false
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && shouldInterceptBackForPanel(panelMode)) {
            panelMode = KeyboardPanelMode.KEYS
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        syncBackCallback(KeyboardPanelMode.KEYS)
        if (::dictionaryStore.isInitialized) dictionaryStore.flush()
        if (::statsStore.isInitialized) statsStore.flush()
        if (clipboardReady) clipboardStore.flush()
        if (::offlinePackManager.isInitialized) offlinePackManager.close()
        runCatching {
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.removePrimaryClipChangedListener(clipboardListener)
        }
        userUnlockedReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
            userUnlockedReceiver = null
        }
        LocalInferenceEngine.unloadAll()
        LocalLlmEngine.unloadAll()
        SherpaOnnxEngine.unloadAll()
        voiceController.destroy()
        serviceScope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    private fun updatePref(transform: (TapwingPrefs) -> TapwingPrefs) {
        serviceScope.launch {
            prefsRepo.update(transform)
        }
    }

    private fun attachTreeOwners(view: View?) {
        view ?: return
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
    }

    private fun resolveImeAction(info: EditorInfo?): ResolvedImeAction =
        ImeActionResolver.resolve(
            imeOptions = info?.imeOptions ?: 0,
            inputType = info?.inputType ?: 0,
            alwaysNewline = currentPrefs.enterKeyAlwaysNewline,
            packageName = info?.packageName.orEmpty()
        )

    private fun secondaryLocales(): List<String> {
        return if (currentPrefs.multilingualPredictions) {
            currentPrefs.enabledLocales.filter { it != currentPrefs.activeLocale }
        } else {
            emptyList()
        }
    }

    private fun handleKeyPress(key: KeySpec, output: String) {
        voiceController.clearError()
        val ic = currentInputConnection ?: return
        if (key.type in PASTE_DISMISS_KEYS) {
            pasteSuggestion?.takeUnless { it.verificationCode }?.let { dismissPasteSuggestion(it.timestamp) }
        }
        when (key.type) {
            KeyActionType.SHIFT -> {
                if (tryCycleSelectedTextCase(ic)) return
                val res = com.tapwing.keyboard.ui.keyboard.resolveShiftTap(
                    currentState = shiftState,
                    activatedByAutoCap = shiftActivatedByAutoCap,
                    lastManualTapUptimeMs = lastManualShiftTapUptimeMs,
                    nowUptimeMs = SystemClock.uptimeMillis()
                )
                shiftState = res.nextState
                shiftActivatedByAutoCap = res.activatedByAutoCap
                lastManualShiftTapUptimeMs = res.lastManualTapUptimeMs
                manualShiftActive = shiftState == ShiftState.ONCE
            }
            KeyActionType.BACKSPACE -> handleBackspace()
            KeyActionType.SYMBOLS_TOGGLE -> {
                ic.safeFinishComposingText()
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                layoutPage = if (layoutPage == KeyboardLayoutPage.LETTERS) {
                    KeyboardLayoutPage.SYMBOLS
                } else {
                    KeyboardLayoutPage.LETTERS
                }
                if (layoutPage == KeyboardLayoutPage.LETTERS) {
                    refreshContextAndSuggestions(force = true)
                }
            }
            KeyActionType.SYMBOLS_EXT_TOGGLE -> {
                ic.safeFinishComposingText()
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                layoutPage = if (layoutPage == KeyboardLayoutPage.SYMBOLS_EXT) {
                    KeyboardLayoutPage.SYMBOLS
                } else {
                    KeyboardLayoutPage.SYMBOLS_EXT
                }
            }
            KeyActionType.EMOJI_PANEL -> {
                val before = ic.safeGetTextBeforeCursor(40)
                lastWordBeforeEmoji = SuggestionEngine.extractPreviousWord(before)
                panelMode = KeyboardPanelMode.EMOJI
            }
            KeyActionType.LANGUAGE_SWITCH -> toggleLocale()
            KeyActionType.ENTER -> {
                pendingSmartUndoPair = null
                pendingSuggestionSpace = null
                commitPendingProfileSnapshot()
                learnCompletedTrailingWord()
                performEditorEnterAction(ic)
                refreshContextAndSuggestions()
            }
            KeyActionType.SPACE -> handleSpaceKey()
            KeyActionType.COMMA, KeyActionType.PERIOD, KeyActionType.CHAR -> {
                pendingSmartUndoPair = null
                var correction: Pair<String, String>? = null
                var committed = false
                if (key.type == KeyActionType.PERIOD || key.type == KeyActionType.COMMA ||
                    output in PUNCTUATION_OUTPUTS
                ) {
                    val spaceAnchor = pendingSuggestionSpace
                    val keepFrenchSpace = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "fr" &&
                        output in FRENCH_SPACE_PUNCTUATION
                    val shouldDeletePendingSpace = !keepFrenchSpace &&
                        spaceAnchor != null && spaceAnchor == ic.readUndoAnchor() && spaceAnchor.before.endsWith(" ")
                    pendingSuggestionSpace = null
                    ic.safeBatchEdit {
                        // Remove only the space inserted by Tapwing at this caret position.
                        if (shouldDeletePendingSpace) {
                            ic.safeDeleteSurroundingCodePoints(1, 0)
                        }
                        val before = ic.safeGetTextBeforeCursor(140)
                        val activeCorrection = maybeAutoCorrectTrailingWord(before)
                        correction = activeCorrection
                        val learningBefore = if (activeCorrection != null) {
                            before.dropLast(activeCorrection.first.length) + activeCorrection.second
                        } else before
                        learnCompletedTrailingWord(learningBefore)
                        committed = ic.safeCommitText(output, 1)
                    }
                } else {
                    pendingSuggestionSpace = null
                    committed = ic.safeCommitText(output, 1)
                }
                val finalCorrection = correction
                if (finalCorrection != null) recordAutocorrection(finalCorrection, if (committed) output else "")
                else undoManager.dismissBanner()
                statsStore.recordKeystroke(output.length, privateEditor || currentPrefs.incognitoMode)
                proactiveUndoState = undoManager.activeBanner()
                if (shiftState == ShiftState.ONCE) {
                    shiftState = ShiftState.OFF
                    manualShiftActive = false
                }
                refreshContextAndSuggestions()
            }
        }
    }

    private fun performEditorEnterAction(ic: android.view.inputmethod.InputConnection) {
        if (resolvedImeAction.insertNewlineDirectly) {
            ic.safeCommitText("\n", 1)
        } else {
            val performed = (resolvedImeAction.editorActionId != EditorInfo.IME_ACTION_UNSPECIFIED &&
                ic.safePerformEditorAction(resolvedImeAction.editorActionId)) ||
                sendDefaultEditorAction(true)
            if (!performed) {
                if (resolvedImeAction.sendEnterKeyFallback) {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                } else {
                    ic.safeCommitText("\n", 1)
                }
            }
        }
    }

    private fun tryCycleSelectedTextCase(ic: android.view.inputmethod.InputConnection): Boolean {
        val selected = ic.safeGetSelectedText()
        if (selected.isEmpty() || selected.none(Char::isLetter)) return false
        val cycled = SelectedTextCaseCycler.cycle(selected, currentPrefs.activeLocale)
        if (cycled == selected) return false

        val selectionStart = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { ic.getSurroundingText(0, 0, 0) }.getOrNull()?.let { s ->
                if (s.offset >= 0 && s.selectionStart >= 0) s.offset + s.selectionStart else null
            }
        } else null

        var applied = false
        ic.safeBatchEdit {
            if (ic.safeCommitText(cycled, 1)) {
                applied = true
                if (selectionStart != null) {
                    ic.safeSetSelection(selectionStart, selectionStart + cycled.length)
                }
            }
        }
        return applied
    }

    private fun handleSwipePreview(points: List<SwipePoint>, keyCenters: List<KeyCenter>) {
        if (!interactiveTypingAllowed || !currentPrefs.glideTypingEnabled) return
        val prefsSnapshot = currentPrefs
        val dictSnapshot = dictionaryStore.takeUnless { prefsSnapshot.incognitoMode }
        val secondarySnapshot = secondaryLocales()
        val offlinePackSnapshot = offlinePackManager.getCachedPack(prefsSnapshot.activeLocale)
        val appPkg = if (prefsSnapshot.perAppLearningEnabled) currentTargetPackage else null
        val gen = suggestionGeneration.incrementAndGet()
        serviceScope.launch {
            val candidates = withContext(Dispatchers.Default) {
                SwipeGestureDecoder.decodeSwipe(
                    points = points,
                    keyCenters = keyCenters,
                    locale = prefsSnapshot.activeLocale,
                    dictionaryStore = dictSnapshot,
                    secondaryLocales = secondarySnapshot,
                    atSentenceStart = shiftState != ShiftState.OFF,
                    offlinePack = offlinePackSnapshot,
                    appPackage = appPkg,
                    blockOffensiveWords = prefsSnapshot.blockOffensiveWords
                )
            }
            if (suggestionGeneration.get() == gen && candidates.isNotEmpty()) {
                suggestions = candidates.map { SuggestionChip(text = it, isNextWord = false, replaceCharCount = 0) }
                isTyping = true
            }
        }
    }

    private fun handleSwipeWord(points: List<SwipePoint>, keyCenters: List<KeyCenter>) {
        if (!interactiveTypingAllowed || !currentPrefs.glideTypingEnabled) return
        val ic = currentInputConnection ?: return
        val before = ic.safeGetTextBeforeCursor(80)
        val atStart = SuggestionEngine.isAtSentenceStart(before, "")
        val (p1, p2) = SuggestionEngine.extractPreviousTwoWords(before)
        val appPkg = if (currentPrefs.perAppLearningEnabled) currentTargetPackage else null

        val candidates = SwipeGestureDecoder.decodeSwipe(
            points = points,
            keyCenters = keyCenters,
            locale = currentPrefs.activeLocale,
            previousWord = p1,
            dictionaryStore = dictionaryStore.takeUnless { currentPrefs.incognitoMode },
            secondaryLocales = secondaryLocales(),
            atSentenceStart = atStart,
            offlinePack = offlinePackManager.getCachedPack(currentPrefs.activeLocale),
            previousTwoWord = p2.takeIf { it.isNotEmpty() },
            appPackage = appPkg,
            blockOffensiveWords = currentPrefs.blockOffensiveWords
        )
        val top = candidates.firstOrNull() ?: return
        val needsSpace = before.isNotEmpty() && !before.last().isWhitespace()
        val insertion = (if (needsSpace) " " else "") + top + " "
        val selected = ic.safeGetSelectedText()
        if (!runCatching { ic.commitText(insertion, 1) }.getOrDefault(false)) return
        statsStore.recordSwipeWord(top.length, privateEditor || currentPrefs.incognitoMode)
        pendingSuggestionSpace = ic.readUndoAnchor()
        pendingSmartUndoPair = null

        if (languageToolsAllowed) {
            dictionaryStore.recordTypedWord(
                word = top,
                previousWord = p1.takeIf { it.isNotEmpty() },
                learningEnabled = currentPrefs.learningEnabled,
                incognito = currentPrefs.incognitoMode,
                previousTwoWord = p2.takeIf { it.isNotEmpty() },
                wasSentenceStart = atStart,
                locale = currentPrefs.activeLocale,
                appPackage = appPkg
            )
        }

        recordEditorUndo(
            beforeText = selected,
            afterText = insertion,
            reason = UndoReason.INSERT,
            label = if (KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de") {
                "Wischwort rückgängig"
            } else {
                "Undo swipe"
            }
        )
        proactiveUndoState = undoManager.activeBanner()
        if (shiftState == ShiftState.ONCE) shiftState = ShiftState.OFF

        refreshContextAndSuggestions()
        // Surface alternative swipe candidates so user can swap with 1 tap!
        if (candidates.size > 1) {
            suggestions = candidates.drop(1).map { alt ->
                SuggestionChip(
                    text = alt,
                    isCorrection = false,
                    replaceCharCount = top.length + 1
                )
            }
            isTyping = true
        }
    }

    private fun handleSpaceKey() {
        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        // Single consolidated Binder IPC read reused across double-space, autocorrect, and learning!
        val before = ic.safeGetTextBeforeCursor(140)
        pendingSuggestionSpace = null

        if (languageToolsAllowed && currentPrefs.doubleSpacePeriod && (now - lastSpaceTapMs) <= 420L &&
            before.endsWith(" ") && before.length >= 2 && before[before.length - 2].isLetterOrDigit() &&
            ic.safeGetSelectedText().isEmpty() && ic.replaceEditorText(1, 0, " ", ". ")
        ) {
            lastSpaceTapMs = 0L
            pendingSmartUndoPair = " " to ". "
            recordEditorUndo("  ", ". ", UndoReason.AUTOCORRECT, getString(R.string.btn_undo))
            refreshContextAndSuggestions()
            return
        }

        lastSpaceTapMs = now
        var correctedPair: Pair<String, String>? = null
        var committed = false
        ic.safeBatchEdit {
            val activeCorrection = maybeAutoCorrectTrailingWord(before)
            correctedPair = activeCorrection
            val learningBefore = if (activeCorrection != null) {
                before.dropLast(activeCorrection.first.length) + activeCorrection.second
            } else before
            learnCompletedTrailingWord(learningBefore)
            committed = ic.safeCommitText(" ", 1)
        }
        if (committed && SmartLayoutBehavior.shouldAutoReturnToLettersAfterSpace(layoutPage, before)) {
            layoutPage = KeyboardLayoutPage.LETTERS
        }
        if (correctedPair != null) {
            recordAutocorrection(correctedPair, if (committed) " " else "")
            pendingSmartUndoPair = correctedPair.takeIf { committed }
        } else {
            pendingSmartUndoPair = null
            undoManager.notifyUnrelatedTyping()
            proactiveUndoState = undoManager.activeBanner()
        }
        refreshContextAndSuggestions()
    }

    private fun recordAutocorrection(correction: Pair<String, String>, delimiter: String) {
        val (original, corrected) = correction
        val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
        recordEditorUndo(
            original + delimiter, corrected + delimiter, UndoReason.AUTOCORRECT,
            if (de) "Rückgängig: $original" else "Undo: $original",
            originalCorrectionWord = original
        )
    }

    private fun learnCompletedTrailingWord(preFetchedBefore: String? = null) {
        if (privateEditor || !languageToolsAllowed) return
        if (!currentPrefs.learningEnabled || currentPrefs.incognitoMode) return
        val ic = currentInputConnection ?: return
        val before = preFetchedBefore ?: ic.safeGetTextBeforeCursor(140)

        val trailing = SuggestionEngine.extractTrailingWord(before)
        if (trailing.isEmpty()) return

        val prefixBeforeTrailing = before.dropLast(trailing.length)
        val atSentenceStart = SuggestionEngine.isAtSentenceStart(prefixBeforeTrailing, "")
        val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeTrailing)
        statsStore.recordWordCompleted(privateEditor || currentPrefs.incognitoMode)
        dictionaryStore.recordTypedWord(
            word = trailing,
            previousWord = prev1.takeIf { it.isNotEmpty() },
            learningEnabled = currentPrefs.learningEnabled,
            incognito = currentPrefs.incognitoMode,
            previousTwoWord = prev2.takeIf { it.isNotEmpty() },
            wasSentenceStart = atSentenceStart,
            locale = currentPrefs.activeLocale,
            appPackage = if (currentPrefs.perAppLearningEnabled) currentTargetPackage else null
        )
    }

    private fun maybeAutoCorrectTrailingWord(preFetchedBefore: String? = null): Pair<String, String>? {
        if (!interactiveTypingAllowed || !currentPrefs.autoCorrect) return null
        val ic = currentInputConnection ?: return null
        val before = preFetchedBefore ?: ic.safeGetTextBeforeCursor(96)
        // Never autocorrect explicit URLs/domains in a browser address bar, while allowing normal searches!
        if (isUrlField) {
            val trailingToken = SuggestionEngine.extractTrailingToken(before)
            if (SuggestionEngine.isExplicitUrlInput(before, trailingToken)) return null
        }
        val trailing = SuggestionEngine.extractTrailingWord(before)
        if (trailing.isBlank()) return null

        val prefixBeforeTrailing = before.dropLast(trailing.length)
        val atStart = SuggestionEngine.isAtSentenceStart(before, trailing)
        val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(prefixBeforeTrailing)
        val secondary = secondaryLocales()
        val secondaryPacks = buildMap {
            for (sec in secondary) {
                offlinePackManager.getCachedPack(sec)?.let { pack ->
                    put(KeyboardLocales.baseLang(sec), pack)
                }
            }
        }
        val correction = SuggestionEngine.autoCorrectionFor(
            word = trailing,
            locale = currentPrefs.activeLocale,
            dictionaryStore = dictionaryStore.takeUnless { currentPrefs.incognitoMode },
            atSentenceStart = atStart,
            secondaryLocales = secondary,
            offlinePack = offlinePackManager.getCachedPack(currentPrefs.activeLocale),
            previousWord = prev1.takeIf { it.isNotEmpty() },
            previousTwoWord = prev2.takeIf { it.isNotEmpty() },
            appPackage = if (currentPrefs.perAppLearningEnabled) currentTargetPackage else null,
            secondaryOfflinePacks = secondaryPacks,
            blockOffensiveWords = currentPrefs.blockOffensiveWords
        )
        if (correction != null && correction != trailing &&
            ic.safeGetSelectedText().isEmpty() &&
            ic.replaceEditorText(trailing.length, 0, trailing, correction)
        ) {
            statsStore.recordAutocorrect(currentPrefs.incognitoMode)
            return trailing to correction
        }
        return null
    }

    private fun handleBackspace() {
        val ic = currentInputConnection ?: return
        pendingSuggestionSpace = null

        val selected = ic.safeGetSelectedText()
        if (selected.isNotEmpty()) {
            pendingSmartUndoPair = null
            if (ic.safeCommitText("", 1)) {
                val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
                recordEditorUndo(
                    beforeText = selected,
                    afterText = "",
                    reason = UndoReason.BULK_DELETE,
                    label = if (de) "Auswahl wiederherstellen" else "Restore selection"
                )
                proactiveUndoState = undoManager.activeBanner()
            }
            refreshContextAndSuggestions()
            return
        }

        if (currentPrefs.smartBackspaceUndo && performUndo(smartBackspace = true)) return
        pendingSmartUndoPair = null

        if (!ic.safeDeleteLastGrapheme()) {
            val now = SystemClock.uptimeMillis()
            ic.safeSendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0, 0))
            ic.safeSendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0, 0))
        }
        refreshContextAndSuggestions()
    }

    private fun deletePreviousWordSwipeStep() {
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        val ic = currentInputConnection ?: return
        val snapshot = ic.safeGetSurroundingSnapshot(beforeChars = 60, afterChars = 0)
        if (snapshot.selected.isNotEmpty()) return
        val match = WORD_DELETE_REGEX.find(snapshot.before) ?: return
        val deleted = match.value
        if (!ic.safeDeleteBeforeText(deleted)) return
        pendingSwipeDeletedChunks.add(0, deleted)
    }

    private fun finishBackspaceSwipe() {
        if (pendingSwipeDeletedChunks.isEmpty()) return
        val count = pendingSwipeDeletedChunks.size
        val combinedDeleted = pendingSwipeDeletedChunks.joinToString(separator = "")
        pendingSwipeDeletedChunks.clear()
        val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
        val label = when {
            count == 1 && de -> "Wort wiederherstellen"
            count == 1 -> "Restore word"
            de -> "$count Wörter wiederherstellen"
            else -> "Restore $count words"
        }
        recordEditorUndo(
            beforeText = combinedDeleted,
            afterText = "",
            reason = UndoReason.BULK_DELETE,
            label = label
        )
        proactiveUndoState = undoManager.activeBanner()
        refreshContextAndSuggestions(force = true)
    }

    private fun deletePreviousWordWithUndo() {
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        val ic = currentInputConnection ?: return
        val snapshot = ic.safeGetSurroundingSnapshot(beforeChars = 60, afterChars = 0)
        if (snapshot.selected.isNotEmpty()) return
        val match = WORD_DELETE_REGEX.find(snapshot.before) ?: return
        val deleted = match.value
        if (!ic.safeDeleteBeforeText(deleted)) return
        val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
        recordEditorUndo(
            beforeText = deleted,
            afterText = "",
            reason = UndoReason.BULK_DELETE,
            label = if (de) "Wort wiederherstellen" else "Restore word"
        )
        proactiveUndoState = undoManager.activeBanner()
        refreshContextAndSuggestions()
    }

    private fun moveCursor2D(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val ic = currentInputConnection ?: return
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        fun sendDpad(code: Int, count: Int) {
            repeat(count) {
                val now = SystemClock.uptimeMillis()
                runCatching {
                    ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0))
                    ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0))
                }
            }
        }
        if (dx != 0) {
            val hCode = if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            sendDpad(hCode, kotlin.math.abs(dx))
        }
        if (dy != 0) {
            val vCode = if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            sendDpad(vCode, kotlin.math.abs(dy))
        }
    }

    private fun performTextEditAction(action: TextEditAction) {
        val ic = currentInputConnection ?: return
        val metaShift = if (textEditSelectionActive) KeyEvent.META_SHIFT_ON else 0
        fun sendNav(code: Int, meta: Int = metaShift) {
            val now = SystemClock.uptimeMillis()
            ic.safeSendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
            ic.safeSendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
        }

        when (action) {
            TextEditAction.LEFT -> sendNav(KeyEvent.KEYCODE_DPAD_LEFT)
            TextEditAction.RIGHT -> sendNav(KeyEvent.KEYCODE_DPAD_RIGHT)
            TextEditAction.UP -> sendNav(KeyEvent.KEYCODE_DPAD_UP)
            TextEditAction.DOWN -> sendNav(KeyEvent.KEYCODE_DPAD_DOWN)
            TextEditAction.LINE_START -> sendNav(KeyEvent.KEYCODE_MOVE_HOME)
            TextEditAction.LINE_END -> sendNav(KeyEvent.KEYCODE_MOVE_END)
            TextEditAction.SELECT_ALL -> ic.safePerformContextMenuAction(android.R.id.selectAll)
            TextEditAction.COPY -> ic.safePerformContextMenuAction(android.R.id.copy)
            TextEditAction.CUT -> ic.safePerformContextMenuAction(android.R.id.cut)
            TextEditAction.PASTE -> ic.safePerformContextMenuAction(android.R.id.paste)
        }
        refreshContextAndSuggestions()
    }

    private fun applySuggestionChip(chip: SuggestionChip) {
        if (privateEditor || chip !in suggestions) return
        val ic = currentInputConnection ?: return
        if (ic.safeGetSelectedText().isNotEmpty()) return
        pendingSmartUndoPair = null
        val fullBefore = ic.safeGetTextBeforeCursor(160)
        val fullAfter = ic.safeGetTextAfterCursor(32)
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
        val contextBefore = if (languageToolsAllowed) {
            fullBefore.dropLast(before.length)
        } else ""
        val shouldAppendSpace = chip.appendSpace && !chip.isEmoji && !chip.isMath && !nextCharSuppressesSpace
        val insertion = if (shouldAppendSpace) "${chip.text} " else chip.text
        val originalReplaced = before + afterWord
        if (!ic.replaceEditorText(before.length, afterWord.length, originalReplaced, insertion)) return

        pendingSuggestionSpace = if (insertion.endsWith(" ") && !chip.isEmoji && !chip.isMath) ic.readUndoAnchor() else null
        val saved = (chip.text.length - originalReplaced.length).coerceAtLeast(0)
        if (chip.isShortcut) {
            statsStore.recordSnippetInserted(chip.text.length, privateEditor || currentPrefs.incognitoMode)
        } else if (!chip.isEmoji && !chip.isMath) {
            statsStore.recordSuggestionAccepted(saved, privateEditor || currentPrefs.incognitoMode)
        }

        if (chip.isSmartFill && chip.smartFieldType != null) {
            dictionaryStore.recordProfileSelection(
                fieldType = chip.smartFieldType,
                value = chip.text,
                appPackage = if (currentPrefs.perAppLearningEnabled) currentTargetPackage else null,
                learningEnabled = currentPrefs.learningEnabled && currentPrefs.smartProfileAutoLearn,
                incognito = currentPrefs.incognitoMode
            )
        } else if (languageToolsAllowed && !chip.isEmoji && !chip.isMath && !chip.isShortcut && !chip.isGrammarFix) {
            val cleanWord = chip.text.trim()
            val atStart = SuggestionEngine.isAtSentenceStart(contextBefore, "")
            val (prev1, prev2) = SuggestionEngine.extractPreviousTwoWords(contextBefore)
            dictionaryStore.recordTypedWord(
                word = cleanWord,
                previousWord = prev1.takeIf { it.isNotEmpty() },
                learningEnabled = currentPrefs.learningEnabled,
                incognito = currentPrefs.incognitoMode,
                previousTwoWord = prev2.takeIf { it.isNotEmpty() },
                wasSentenceStart = atStart,
                locale = currentPrefs.activeLocale,
                appPackage = if (currentPrefs.perAppLearningEnabled) currentTargetPackage else null
            )
        }

        if (languageToolsAllowed && before.isNotEmpty() && chip.isCorrection) {
            dictionaryStore.recordChosenCorrection(
                mistypedWord = before,
                chosenWord = chip.text,
                learningEnabled = currentPrefs.learningEnabled,
                incognito = currentPrefs.incognitoMode
            )
            if (before.lowercase() in lastVoiceInsertedWords) {
                dictionaryStore.recordVoiceCorrection(
                    heardWord = before,
                    correctedWord = chip.text,
                    learningEnabled = currentPrefs.learningEnabled,
                    incognito = currentPrefs.incognitoMode
                )
            }
        }

        val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
        recordEditorUndo(originalReplaced, insertion, if (chip.isCorrection) UndoReason.AUTOCORRECT else UndoReason.INSERT,
            if (de) "Vorschlag rückgängig" else "Undo suggestion")
        refreshContextAndSuggestions()
    }

    private fun recordEditorUndo(
        beforeText: String,
        afterText: String,
        reason: UndoReason,
        label: String,
        originalCorrectionWord: String? = null
    ) {
        if (privateEditor) return
        val anchor = currentInputConnection?.readUndoAnchor() ?: return
        if (anchor.selected.isNotEmpty()) return
        undoManager.record(beforeText, afterText, reason, label, anchor = anchor,
            originalCorrectionWord = originalCorrectionWord)
        proactiveUndoState = undoManager.activeBanner()
    }

    private fun performUndo(smartBackspace: Boolean = false, allowHostUndo: Boolean = false): Boolean {
        if (privateEditor || (smartBackspace && pendingSmartUndoPair == null)) return false
        val ic = currentInputConnection ?: return false
        val snapshot = if (undoManager.canUndo()) ic.readUndoAnchor()?.let(undoManager::matchingUndo) else null
        if (snapshot == null) {
            if (smartBackspace) return false
            undoManager.dismissBanner()
            proactiveUndoState = null
            val undone = allowHostUndo && runCatching { ic.performContextMenuAction(android.R.id.undo) }.getOrDefault(false)
            if (undone) refreshContextAndSuggestions()
            return undone
        }
        if (smartBackspace && (snapshot.reason != UndoReason.AUTOCORRECT ||
                pendingSmartUndoPair == null || !snapshot.afterText.endsWith(" "))) return false
        val actual = if (snapshot.afterText.isEmpty()) "" else {
            ic.safeGetTextBeforeCursor(snapshot.afterText.length)
        }
        if (actual != snapshot.afterText) return false
        val original = if (smartBackspace) snapshot.beforeText.removeSuffix(" ") else snapshot.beforeText
        if (!ic.replaceEditorText(snapshot.afterText.length, 0, snapshot.afterText, original)) return false

        undoManager.popUndo()
        proactiveUndoState = undoManager.activeBanner()
        pendingSmartUndoPair = null
        pendingSuggestionSpace = null
        lastSpaceTapMs = 0L
        if (snapshot.reason == UndoReason.AUTOCORRECT && languageToolsAllowed) {
            val rejectedWord = snapshot.originalCorrectionWord ?: snapshot.beforeText.trim()
            if (rejectedWord.isNotEmpty()) {
                dictionaryStore.recordCorrectionRejected(
                    originalWord = rejectedWord,
                    learningEnabled = currentPrefs.learningEnabled,
                    incognito = currentPrefs.incognitoMode
                )
            }
        }
        if (snapshot.reason == UndoReason.AI_REWRITE) resetWritingRequest()
        refreshContextAndSuggestions()
        return true
    }

    private fun refreshContextAndSuggestions(force: Boolean = false) {
        val ic = currentInputConnection
        val snapshot = if (privateEditor || (!languageToolsAllowed && !isEmailField && !isUrlField && !hasSmartField)) {
            null
        } else {
            ic?.safeGetSurroundingSnapshot(160, 120)
        }
        if (snapshot == null || snapshot.selected.isNotEmpty()) {
            suggestionGeneration.incrementAndGet()
            profileLearningController.clear()
            lastSuggestionKey = ""
            if (shiftState == ShiftState.ONCE && !manualShiftActive) shiftState = ShiftState.OFF
            isTyping = false
            suggestions = emptyList()
            return
        }
        val before = snapshot.before
        refreshPendingProfileSnapshot(before, snapshot.after)
        val contextKey = "${currentPrefs.activeLocale}|${currentPrefs.incognitoMode}|$isEmailField|$isUrlField|$smartFieldType|${currentPrefs.smartFillEnabled}|${currentPrefs.autoCapitalize}|${currentPrefs.personalProfile.hashCode()}|$before"
        if (!force && contextKey == lastSuggestionKey) return
        lastSuggestionKey = contextKey

        val trailing = SuggestionEngine.extractTrailingWord(before)
        if (layoutPage == KeyboardLayoutPage.LETTERS && shiftState != ShiftState.CAPS_LOCK) {
            val inputType = currentEditorInfo?.inputType ?: 0
            val capsMode = if (currentPrefs.autoCapitalize && inputType != 0 && ic != null) {
                runCatching { ic.getCursorCapsMode(inputType) }.getOrDefault(0)
            } else 0
            val fieldWantsAllCaps = (capsMode and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0
            val fieldWantsCap = (capsMode and (InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)) != 0
            val preservedManual = manualShiftActive && shiftState == ShiftState.ONCE
            val shouldCap = when {
                preservedManual -> true
                !currentPrefs.autoCapitalize -> false
                fieldWantsAllCaps -> true
                trailing.isNotEmpty() -> false
                fieldWantsCap -> true
                else -> (languageToolsAllowed && SuggestionEngine.isAtSentenceStart(before)) ||
                    (hasSmartField && smartFieldType.prefersLeadingCapitalization() && before.isBlank())
            }
            shiftState = if (shouldCap) ShiftState.ONCE else ShiftState.OFF
            if (shouldCap && !preservedManual) {
                shiftActivatedByAutoCap = true
                lastManualShiftTapUptimeMs = 0L
            } else if (!shouldCap) {
                manualShiftActive = false
                shiftActivatedByAutoCap = false
                lastManualShiftTapUptimeMs = 0L
            }
        }

        val gen = suggestionGeneration.incrementAndGet()
        val prefsSnapshot = currentPrefs
        val emailSnapshot = isEmailField
        val urlSnapshot = isUrlField
        val smartFieldSnapshot = smartFieldType
        val dictSnapshot = dictionaryStore.takeUnless { prefsSnapshot.incognitoMode }
        val secondarySnapshot = secondaryLocales()
        val offlinePackSnapshot = offlinePackManager.getCachedPack(prefsSnapshot.activeLocale)
        val appPkgSnapshot = if (prefsSnapshot.perAppLearningEnabled) currentTargetPackage else null
        val latestClipText = if (clipboardAllowed()) {
            clipboardStore.items.value.firstOrNull { !it.isImage }?.text.orEmpty()
        } else ""

        serviceScope.launch {
            val nextSuggestions = withContext(Dispatchers.Default) {
                SuggestionEngine.suggestionsFor(
                    textBeforeCursor = before,
                    locale = prefsSnapshot.activeLocale,
                    includeEmoji = prefsSnapshot.candidateEmojiSuggestions,
                    includeGrammarChips = prefsSnapshot.spellGrammarChips,
                    includeMath = prefsSnapshot.inlineMathEnabled,
                    dictionaryStore = dictSnapshot,
                    secondaryLocales = secondarySnapshot,
                    isEmailField = emailSnapshot,
                    isUrlField = urlSnapshot,
                    offlinePack = offlinePackSnapshot,
                    appPackage = appPkgSnapshot,
                    latestClipboardText = latestClipText,
                    userName = prefsSnapshot.snippetUserName,
                    userEmail = prefsSnapshot.snippetUserEmail,
                    smartFieldType = smartFieldSnapshot,
                    personalProfile = prefsSnapshot.personalProfile,
                    smartFillEnabled = prefsSnapshot.smartFillEnabled,
                    blockOffensiveWords = prefsSnapshot.blockOffensiveWords
                )
            }
            if (suggestionGeneration.get() == gen) {
                suggestions = nextSuggestions
                isTyping = trailing.isNotEmpty() || emailSnapshot || urlSnapshot || nextSuggestions.any { it.isSmartFill }
            }
        }
    }

    private fun handleVoiceMicClicked() {
        val vs = voiceController.state.value
        if (vs.isListening || vs.isProcessing) {
            voiceController.finishAndCommit()
            return
        }
        if (!currentPrefs.voiceOnboardingSeen && currentPrefs.voiceMode == VoiceDictationMode.NATURAL_CLEANUP) {
            panelMode = KeyboardPanelMode.VOICE_ONBOARDING
            return
        }
        panelMode = KeyboardPanelMode.KEYS
        startVoice()
    }

    private fun resolveMultilingualLanguages(prefs: TapwingPrefs): Pair<List<String>, String?> {
        if (!prefs.voiceMultilingualCodeSwitching) return emptyList<String>() to null
        val primarySpec = KeyboardLocales.specFor(prefs.activeLocale)
        val primaryBase = primarySpec.baseLanguage
        val tags = mutableListOf(primarySpec.bcp47Tag)
        val shortCodes = mutableListOf(primaryBase.uppercase())
        val enabled = prefs.enabledLocales
            .map { KeyboardLocales.specFor(it) }
            .filter { it.baseLanguage != primaryBase }
        enabled.firstOrNull()?.let { sec ->
            tags += sec.bcp47Tag
            shortCodes += sec.baseLanguage.uppercase()
        }
        // Always ensure at least a bilingual pair (add English when primary != en, else German)
        if (tags.size < 2) {
            val fallbackLocale = if (primaryBase == "en") "de" else "en"
            val sec = KeyboardLocales.specFor(fallbackLocale)
            tags += sec.bcp47Tag
            shortCodes += sec.baseLanguage.uppercase()
        }
        return tags to shortCodes.distinct().take(2).joinToString("+")
    }

    private fun toggleVoiceMultilingual() {
        val next = !currentPrefs.voiceMultilingualCodeSwitching
        updatePref {
            it.copy(
                voiceMultilingualCodeSwitching = next,
                voiceStrictLanguageLock = if (next) false else it.voiceStrictLanguageLock
            )
        }
        // If actively listening, restart seamlessly with the updated language mode
        if (voiceController.state.value.isListening) {
            cancelVoice()
            serviceScope.launch {
                kotlinx.coroutines.delay(90L)
                if (inputViewActive) startVoice()
            }
        }
    }

    private fun sanitizeProviderForPrivacy(
        provider: AiProviderType,
        prefs: TapwingPrefs
    ): AiProviderType {
        if (prefs.incognitoMode || privateEditor) {
            return provider.takeUnless { it in WritingToolsEngine.CLOUD_PROVIDERS } ?: AiProviderType.LOCAL_RULES
        }
        if (CloudProviderPolicy.isCloudProvider(provider) &&
            !CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, provider)
        ) {
            return AiProviderType.LOCAL_RULES
        }
        return provider
    }

    private fun runQuickVoicePolish(action: WritingAction) {
        if (privateEditor || !languageToolsAllowed || !currentPrefs.aiWritingToolsEnabled) return
        val target = currentInputConnection?.readWritingTarget() ?: return
        val fieldText = target.text
        if (fieldText.isBlank()) return
        val prefs = currentPrefs
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        val processingPrefs = prefs.copy(
            aiProvider = sanitizeProviderForPrivacy(prefs.aiProvider, prefs),
            aiFallbackProvider = sanitizeProviderForPrivacy(prefs.aiFallbackProvider, prefs)
        )
        val cloudBadge = CloudProviderPolicy.badgeLabelFor(processingPrefs.aiProvider)
            .takeIf { CloudProviderPolicy.isCloudProvider(processingPrefs.aiProvider) }
        voiceEditGeneration++
        val generation = voiceEditGeneration
        voiceEditJob?.cancel()
        activeCloudLabel = cloudBadge
        voiceController.beginExternalProcessing(
            when (action) {
                WritingAction.BULLET_LIST -> if (de) "Erstelle Stichpunkte …" else "Formatting bullets…"
                WritingAction.CONCISE -> if (de) "Kürze Text …" else "Shortening…"
                WritingAction.PROFESSIONAL -> if (de) "Formuliere formell …" else "Polishing tone…"
                else -> if (de) "Überarbeite Text …" else "Rewriting…"
            }
        )
        voiceEditJob = serviceScope.launch {
            try {
                val appPkg = if (prefs.perAppLearningEnabled) currentTargetPackage else null
                val out = writingToolsEngine.runAction(
                    sourceText = fieldText,
                    action = action,
                    prefs = processingPrefs,
                    appPackage = appPkg,
                    onProviderAttempt = { activeProvider ->
                        if (generation == voiceEditGeneration) {
                            activeCloudLabel = CloudProviderPolicy.badgeLabelFor(activeProvider)
                                .takeIf { CloudProviderPolicy.isCloudProvider(activeProvider) }
                        }
                    }
                )
                val connection = currentInputConnection
                if (generation == voiceEditGeneration && inputViewActive && connection != null &&
                    out.rewrittenText.isNotBlank() && target.replace(connection, out.rewrittenText)
                ) {
                    recordEditorUndo(
                        beforeText = fieldText,
                        afterText = out.rewrittenText,
                        reason = UndoReason.AI_REWRITE,
                        label = if (de) "KI rückgängig" else "Undo AI edit"
                    )
                    proactiveUndoState = undoManager.activeBanner()
                    refreshContextAndSuggestions()
                }
            } finally {
                if (generation == voiceEditGeneration) {
                    activeCloudLabel = null
                    voiceController.finishExternalProcessing()
                }
            }
        }
    }

    private fun startVoice() {
        if (privateEditor || !interactiveTypingAllowed) return
        val prefs = currentPrefs
        voicePrefs = prefs
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        if (prefs.voiceEngine.usesCloudAudio && (prefs.incognitoMode || privateEditor)) {
            voiceController.finishExternalProcessing(
                if (de) "Cloud-Diktat ist in privaten Feldern aus." else "Cloud dictation is off in private fields."
            )
            return
        }
        if (prefs.voiceEngine == VoiceEngineMode.GEMINI_LIVE &&
            !CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, AiProviderType.GEMINI_API)
        ) {
            voiceController.finishExternalProcessing(
                if (de) "Bitte zuerst Gemini-Zustimmung in Einstellungen bestätigen."
                else "Please confirm Gemini consent in Settings first."
            )
            return
        }
        if (prefs.voiceEngine == VoiceEngineMode.CLOUD &&
            CloudProviderPolicy.isCloudProvider(prefs.dictationProvider) &&
            !CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, prefs.dictationProvider)
        ) {
            voiceController.finishExternalProcessing(
                if (de) "Bitte zuerst Cloud-Zustimmung in Einstellungen bestätigen."
                else "Please confirm cloud provider consent in Settings first."
            )
            return
        }
        val natural = prefs.voiceMode == VoiceDictationMode.NATURAL_CLEANUP
        val appPkg = if (prefs.perAppLearningEnabled) currentTargetPackage else null
        val customVocab = if (prefs.incognitoMode) emptySet()
        else dictionaryStore.topVocabularyForVoice(appPackage = appPkg, limit = 30)
        val vocabHint = customVocab
            .asSequence()
            .map { it.trim() }
            .filter { it.length in 2..36 && it.any(Char::isLetter) }
            .take(20)
            .joinToString(", ")
            .takeIf { it.isNotEmpty() }
        val (multilingualTags, multilingualBadge) = resolveMultilingualLanguages(prefs)
        val isMultilingual = prefs.voiceMultilingualCodeSwitching && multilingualTags.size >= 2

        fun buildCloudDictation(providerType: AiProviderType, modelId: String): CloudDictation? {
            if (!CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, providerType)) return null
            val speechProv = CloudSpeechProvider.from(providerType, prefs.aiCustomEndpoint) ?: return null
            val key = secureKeyStorage.readKey(providerType).ifBlank {
                secureKeyStorage.readDictationKey(speechProv.name)
            }
            if (key.isBlank()) return null
            val effectiveModel = modelId.trim().ifEmpty { AiModelCatalog.defaultAudioModelFor(providerType) }
            return CloudDictation(
                provider = speechProv,
                apiKey = key,
                natural = natural,
                removeFillers = prefs.voiceRemoveFillers,
                autoPunctuate = prefs.voiceAutoPunctuate,
                customVocabulary = customVocab,
                model = effectiveModel,
                multilingualLanguages = if (isMultilingual) multilingualTags else emptyList(),
                autoBulletLists = prefs.voiceAutoBulletLists
            )
        }

        val cloud = if (prefs.voiceEngine == VoiceEngineMode.CLOUD) {
            buildCloudDictation(prefs.dictationProvider, prefs.dictationModel)
        } else null
        val geminiKey = if (prefs.voiceEngine == VoiceEngineMode.GEMINI_LIVE) {
            secureKeyStorage.readKey(AiProviderType.GEMINI_API)
                .ifBlank { secureKeyStorage.readDictationKey(CloudSpeechProvider.GEMINI.name) }
                .takeIf(SecureKeyStorage::isValidApiKey)
        } else null
        val live = if (geminiKey != null) {
            GeminiLiveConfig(
                apiKey = geminiKey,
                smartFormatting = natural && prefs.voiceRemoveFillers && prefs.voiceAutoPunctuate,
                languageCode = KeyboardLocales.specFor(prefs.activeLocale).bcp47Tag.takeIf {
                    prefs.voiceStrictLanguageLock && !isMultilingual
                },
                languageCodes = if (isMultilingual) multilingualTags else emptyList()
            )
        } else null
        val explicitFallbackCloud = buildCloudDictation(
            prefs.dictationFallbackProvider,
            prefs.dictationFallbackModel
        )
        val fallbackCloud = explicitFallbackCloud ?: if (live != null && geminiKey != null) {
            CloudDictation(
                provider = CloudSpeechProvider.GEMINI,
                apiKey = geminiKey,
                natural = natural,
                removeFillers = prefs.voiceRemoveFillers,
                autoPunctuate = prefs.voiceAutoPunctuate,
                customVocabulary = customVocab,
                model = prefs.dictationModel.trim().takeIf {
                    prefs.dictationProvider == AiProviderType.GEMINI_API && it.isNotEmpty()
                } ?: CloudDictation.GEMINI_MODEL,
                multilingualLanguages = if (isMultilingual) multilingualTags else emptyList(),
                autoBulletLists = prefs.voiceAutoBulletLists
            )
        } else null
        activeCloudLabel = when {
            prefs.voiceEngine == VoiceEngineMode.GEMINI_LIVE && live != null ->
                CloudProviderPolicy.badgeLabelFor(AiProviderType.GEMINI_API, isLive = true)
            prefs.voiceEngine == VoiceEngineMode.CLOUD && cloud != null ->
                CloudProviderPolicy.badgeLabelFor(prefs.dictationProvider)
            else -> null
        }
        voiceController.startListening(
            locale = prefs.activeLocale,
            strictLanguageLock = prefs.voiceStrictLanguageLock && !isMultilingual,
            engineMode = prefs.voiceEngine,
            offlineOnly = prefs.incognitoMode,
            whisperModelId = prefs.selectedWhisperModelId,
            formatText = natural && prefs.voiceAutoPunctuate,
            cloud = cloud,
            live = live,
            fallbackCloud = fallbackCloud,
            vocabularyHint = vocabHint,
            multilingual = isMultilingual,
            multilingualLabel = multilingualBadge
        )
    }

    private fun cancelVoice(keepRotationResume: Boolean = false) {
        voiceEditGeneration++
        voiceEditJob?.cancel()
        voiceEditJob = null
        activeCloudLabel = null
        if (!keepRotationResume) voicePrefs = null
        if (::voiceController.isInitialized) voiceController.cancel(keepRotationResume)
    }

    private fun handleVoiceTranscript(raw: String, alreadyFormatted: Boolean) {
        val prefs = voicePrefs ?: return
        activeCloudLabel = null
        if (!inputViewActive) return
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        if (prefs.voiceMode == VoiceDictationMode.STANDARD) {
            insertVoiceText(raw, prefs)
            return
        }
        val parsed = NaturalVoiceCleaner.parseCommandOrClean(
            rawTranscript = raw,
            locale = prefs.activeLocale,
            removeFillers = prefs.voiceRemoveFillers,
            autoPunctuate = prefs.voiceAutoPunctuate,
            dictionaryStore = dictionaryStore.takeUnless { prefs.incognitoMode },
            multilingual = prefs.voiceMultilingualCodeSwitching,
            autoBulletLists = prefs.voiceAutoBulletLists
        )
        val generation = voiceEditGeneration
        val appPkg = if (prefs.perAppLearningEnabled) currentTargetPackage else null
        val processingPrefs = prefs.copy(
            aiProvider = sanitizeProviderForPrivacy(prefs.aiProvider, prefs),
            aiFallbackProvider = sanitizeProviderForPrivacy(prefs.aiFallbackProvider, prefs),
            cleanupProvider = sanitizeProviderForPrivacy(prefs.cleanupProvider, prefs),
            cleanupFallbackProvider = sanitizeProviderForPrivacy(prefs.cleanupFallbackProvider, prefs)
        )

        when (parsed) {
            VoiceCommandResult.DeleteLastWord -> deletePreviousWordWithUndo()
            VoiceCommandResult.DeleteLastSentence -> deletePreviousSentence(de)
            VoiceCommandResult.ClearAll -> clearWholeFieldWithUndo(de)
            VoiceCommandResult.UndoLast -> { performUndo() }
            VoiceCommandResult.SelectAll -> {
                currentInputConnection?.safePerformContextMenuAction(android.R.id.selectAll)
            }
            VoiceCommandResult.CopyAll -> {
                currentInputConnection?.let { ic ->
                    ic.safePerformContextMenuAction(android.R.id.selectAll)
                    ic.safePerformContextMenuAction(android.R.id.copy)
                }
            }
            VoiceCommandResult.PasteClipboard -> {
                currentInputConnection?.safePerformContextMenuAction(android.R.id.paste)
                refreshContextAndSuggestions()
            }
            VoiceCommandResult.SendAction -> {
                val ic = currentInputConnection ?: return
                performEditorEnterAction(ic)
                refreshContextAndSuggestions()
            }
            is VoiceCommandResult.RewriteAction -> {
                val target = currentInputConnection?.readWritingTarget() ?: return
                val fieldText = target.text
                if (fieldText.isBlank()) return
                voiceController.beginExternalProcessing(if (de) "Überarbeite Text …" else "Rewriting text…")
                voiceEditJob = serviceScope.launch {
                    try {
                        val out = writingToolsEngine.runAction(fieldText, parsed.action, processingPrefs, appPackage = appPkg)
                        val connection = currentInputConnection
                        if (generation == voiceEditGeneration && inputViewActive && connection != null &&
                            out.rewrittenText.isNotBlank() && target.replace(connection, out.rewrittenText)
                        ) {
                            recordEditorUndo(
                                beforeText = fieldText,
                                afterText = out.rewrittenText,
                                reason = UndoReason.AI_REWRITE,
                                label = if (de) "KI rückgängig" else "Undo AI edit"
                            )
                            proactiveUndoState = undoManager.activeBanner()
                        }
                    } finally {
                        if (generation == voiceEditGeneration) voiceController.finishExternalProcessing()
                    }
                }
            }
            is VoiceCommandResult.Text -> {
                val fallback = if (alreadyFormatted) raw else parsed.cleanedText
                val noAiCleanup = processingPrefs.cleanupProvider == AiProviderType.LOCAL_RULES &&
                    processingPrefs.cleanupFallbackProvider == AiProviderType.LOCAL_RULES
                if (!prefs.voiceAiPolish ||
                    noAiCleanup ||
                    alreadyFormatted ||
                    WritingToolsEngine.shouldSkipCloudPolish(raw, fallback)
                ) {
                    insertVoiceText(fallback, prefs)
                    return
                }
                val isLocalLlm = processingPrefs.cleanupProvider == AiProviderType.LOCAL_LLM
                voiceController.beginExternalProcessing(
                    when {
                        isLocalLlm && de -> "Lokale KI bereinigt …"
                        isLocalLlm -> "Local AI polishing…"
                        de -> "Glätte Text …"
                        else -> "Polishing text…"
                    }
                )
                voiceEditJob = serviceScope.launch {
                    try {
                        val text = writingToolsEngine.cleanupVoiceTranscript(
                            rawTranscript = raw,
                            prefs = processingPrefs,
                            ruleCleaned = fallback,
                            appPackage = appPkg
                        )
                        if (generation == voiceEditGeneration && inputViewActive) {
                            insertVoiceText(text.rewrittenText, prefs)
                        }
                    } finally {
                        if (generation == voiceEditGeneration) voiceController.finishExternalProcessing()
                    }
                }
            }
        }
    }

    private fun insertVoiceText(text: String, prefs: TapwingPrefs) {
        if (text.isBlank()) return
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        if (!commitTextWithUndo(text, UndoReason.VOICE_INSERT, if (de) "Diktat rückgängig" else "Undo dictation")) return
        voiceController.recordInsertionTiming()
        statsStore.recordVoiceDictation(text.length, privateEditor || prefs.incognitoMode)
        lastVoiceInsertedWords = VOICE_WORD_REGEX
            .findAll(text)
            .map { it.value.lowercase() }
            .toSet()
        if (languageToolsAllowed) {
            dictionaryStore.recordTextBatch(
                text = text,
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode,
                locale = prefs.activeLocale,
                appPackage = if (prefs.perAppLearningEnabled) currentTargetPackage else null
            )
        }
    }

    private fun deletePreviousSentence(de: Boolean) {
        val ic = currentInputConnection ?: return
        val snapshot = ic.safeGetSurroundingSnapshot(beforeChars = 600, afterChars = 0)
        if (snapshot.selected.isNotEmpty()) return
        val before = snapshot.before
        if (before.isBlank()) return
        val trimmedEnd = before.trimEnd()
        if (trimmedEnd.isEmpty()) return
        val boundarySearchEnd = (trimmedEnd.length - 1).coerceAtLeast(0)
        var cutIdx = -1
        for (i in boundarySearchEnd downTo 0) {
            val ch = trimmedEnd[i]
            if (ch == '\n' || (ch in ".!?" && i < trimmedEnd.lastIndex && trimmedEnd[i + 1].isWhitespace())) {
                cutIdx = i + 1
                break
            }
        }
        val deleteFrom = if (cutIdx >= 0) cutIdx else 0
        val deleted = before.substring(deleteFrom)
        if (deleted.isEmpty()) return
        if (!ic.safeDeleteBeforeText(deleted)) return
        recordEditorUndo(
            beforeText = deleted,
            afterText = "",
            reason = UndoReason.BULK_DELETE,
            label = if (de) "Satz wiederherstellen" else "Restore sentence"
        )
        proactiveUndoState = undoManager.activeBanner()
        refreshContextAndSuggestions()
    }

    private fun clearWholeFieldWithUndo(de: Boolean) {
        val connection = currentInputConnection ?: return
        val target = connection.readWritingTarget(useSelection = false) ?: return
        if (target.text.isEmpty() || !target.replace(connection, "")) return
        recordEditorUndo(target.text, "", UndoReason.BULK_DELETE,
            if (de) "Text wiederherstellen" else "Restore text")
        refreshContextAndSuggestions()
    }

    private fun openWritingTools() {
        if (!languageToolsAllowed || !currentPrefs.aiWritingToolsEnabled) return
        if (!currentPrefs.aiOnboardingSeen) {
            panelMode = KeyboardPanelMode.WRITING_ONBOARDING
        } else {
            openWritingToolsScreen()
        }
    }

    private fun resetWritingRequest() {
        writingJob?.cancel()
        writingJob = null
        writingTarget = null
        writingLoading = false
        writingOutput = null
        writingSourceText = ""
        activeCloudLabel = null
    }

    private fun openWritingToolsScreen() {
        if (!languageToolsAllowed) return
        resetWritingRequest()
        writingSourceText = readWholeFieldText()
        writingAction = null
        panelMode = KeyboardPanelMode.WRITING_TOOLS
    }

    private fun runWritingAction(action: WritingAction) {
        if (privateEditor || !languageToolsAllowed) return
        val target = currentInputConnection?.readWritingTarget() ?: return
        if (target.text.isBlank()) return
        resetWritingRequest()
        writingTarget = target
        writingSourceText = target.text
        writingAction = action
        writingLoading = true
        val generation = editorGeneration
        val prefs = currentPrefs
        val appPkg = if (prefs.perAppLearningEnabled) currentTargetPackage else null
        val processingPrefs = prefs.copy(
            aiProvider = sanitizeProviderForPrivacy(prefs.aiProvider, prefs),
            aiFallbackProvider = sanitizeProviderForPrivacy(prefs.aiFallbackProvider, prefs)
        )
        activeCloudLabel = CloudProviderPolicy.badgeLabelFor(processingPrefs.aiProvider)
            .takeIf { CloudProviderPolicy.isCloudProvider(processingPrefs.aiProvider) }

        if (prefs.perAppLearningEnabled) {
            dictionaryStore.recordAppWritingAction(currentTargetPackage, action, prefs.learningEnabled, prefs.incognitoMode)
        }
        writingJob = serviceScope.launch {
            try {
                val out = writingToolsEngine.runAction(
                    sourceText = target.text,
                    action = action,
                    prefs = processingPrefs,
                    appPackage = appPkg,
                    onProviderAttempt = { activeProvider ->
                        if (writingTarget === target) {
                            activeCloudLabel = CloudProviderPolicy.badgeLabelFor(activeProvider)
                                .takeIf { CloudProviderPolicy.isCloudProvider(activeProvider) }
                        }
                    }
                )
                if (generation == editorGeneration && writingTarget === target &&
                    currentInputConnection?.readWritingTarget() == target
                ) writingOutput = out
            } finally {
                if (writingTarget === target) {
                    writingLoading = false
                    activeCloudLabel = null
                }
            }
        }
    }

    private fun applyWritingToolsResult(rewritten: String) {
        if (!languageToolsAllowed || writingOutput?.rewrittenText != rewritten) return
        val connection = currentInputConnection ?: return
        val target = writingTarget ?: return
        if (!target.replace(connection, rewritten)) {
            openWritingToolsScreen()
            return
        }
        val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
        recordEditorUndo(target.text, rewritten, UndoReason.AI_REWRITE,
            if (de) "Schreibhilfe rückgängig" else "Undo rewrite")
        resetWritingRequest()
        panelMode = KeyboardPanelMode.KEYS
        refreshContextAndSuggestions()
    }

    private fun readWholeFieldText(): String =
        currentInputConnection?.readWritingTarget()?.text.orEmpty()

    private fun commitTextWithUndo(
        text: String,
        reason: UndoReason = UndoReason.INSERT,
        label: String = getString(R.string.btn_undo),
        addSpace: Boolean = true
    ): Boolean {
        if (text.isEmpty()) return false
        val connection = currentInputConnection ?: return false
        val snapshot = connection.safeGetSurroundingSnapshot(beforeChars = 1, afterChars = 0)
        val selected = snapshot.selected
        val before = snapshot.before
        val needsSpace = addSpace && selected.isEmpty() && before.isNotEmpty() &&
            !before.last().isWhitespace() && !text.first().isWhitespace()
        val insertion = if (needsSpace) " $text" else text
        if (!connection.safeCommitText(insertion, 1)) return false
        recordEditorUndo(selected, insertion, reason, label)
        refreshContextAndSuggestions()
        return true
    }

    private fun consumePendingOcrText() {
        if (!languageToolsAllowed) return
        val pending = OcrResultBus.consumeIfFresh() ?: return
        val de = KeyboardLocales.baseLang(currentPrefs.activeLocale) == "de"
        commitTextWithUndo(pending, UndoReason.OCR_INSERT, if (de) "OCR rückgängig" else "Undo OCR")
    }

    private fun handleScreenshotPasteImage(shot: RecentScreenshot) {
        if (privateEditor || currentPrefs.incognitoMode) return
        val mime = when {
            shot.localImagePath?.endsWith(".webp", ignoreCase = true) == true -> "image/webp"
            shot.localImagePath != null -> "image/png"
            else -> contentResolver.getType(shot.uri) ?: "image/webp"
        }
        if (commitImageToEditor(shot.localImagePath, shot.uri, mime)) {
            if (recentScreenshot == shot) recentScreenshot = null
        } else {
            handleScreenshotPasteOcr(shot)
        }
    }

    private fun handleScreenshotPasteOcr(shot: RecentScreenshot) {
        if (privateEditor || currentPrefs.incognitoMode) return
        val generation = editorGeneration
        serviceScope.launch {
            val ocr = shot.ocrText ?: ScreenshotMonitor.extractTextFromImageUri(
                this@TapwingInputMethodService, shot.uri
            )
            if (isCurrentEditor(generation) && !privateEditor && !currentPrefs.incognitoMode && ocr.isNotBlank()) {
                commitTextWithUndo(ocr, UndoReason.OCR_INSERT)
                if (recentScreenshot == shot) recentScreenshot = null
            }
        }
    }

    private fun pasteImageClip(clip: ClipboardClip) {
        if (!clipboardAllowed()) return
        val path = clip.imagePath ?: return
        val file = File(path)
        if (!file.isFile) return
        val uri = ScreenshotMonitor.fileProviderUri(this, file)
        if (!commitImageToEditor(path, uri, clip.mimeType ?: "image/png")) {
            ScreenshotMonitor.copyImageToSystemClipboard(this, file)
            if (!clip.ocrText.isNullOrBlank()) commitTextWithUndo(clip.ocrText, UndoReason.OCR_INSERT)
        }
    }

    private fun handleClipOcrPaste(clip: ClipboardClip) {
        if (!clipboardAllowed()) return
        val cachedOcr = clip.ocrText
        if (!cachedOcr.isNullOrBlank()) {
            commitTextWithUndo(cachedOcr, UndoReason.OCR_INSERT)
            return
        }
        val path = clip.imagePath ?: return
        val generation = editorGeneration
        serviceScope.launch {
            val ocr = ScreenshotMonitor.extractTextFromFile(this@TapwingInputMethodService, File(path))
            if (isCurrentEditor(generation) && clipboardAllowed() && ocr.isNotBlank()) {
                clipboardStore.updateClipOcrText(
                    id = clip.id,
                    ocrText = ocr,
                    retention = currentPrefs.clipboardRetention,
                    maxUnpinnedItems = currentPrefs.clipboardMaxItems
                )
                commitTextWithUndo(ocr, UndoReason.OCR_INSERT)
            }
        }
    }

    private fun commitImageToEditor(localPath: String?, contentUri: Uri, mimeType: String): Boolean {
        val ic = currentInputConnection ?: return false
        val info = currentInputEditorInfo ?: return false
        val mimes = EditorInfoCompat.getContentMimeTypes(info)
        val supportsImages = mimes.any { ClipDescription.compareMimeTypes(mimeType, it) }
        val targetUri = if (!localPath.isNullOrBlank() && File(localPath).isFile) {
            ScreenshotMonitor.fileProviderUri(this, File(localPath))
        } else {
            contentUri
        }
        if (!supportsImages) return false

        val desc = ClipDescription("Tapwing Screenshot", arrayOf(mimeType))
        val contentInfo = InputContentInfoCompat(targetUri, desc, null)
        return runCatching {
            InputConnectionCompat.commitContent(
                ic,
                info,
                contentInfo,
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null
            )
        }.getOrDefault(false)
    }

    private fun toggleLocale() {
        val pool = currentPrefs.enabledLocales.ifEmpty { listOf(currentPrefs.activeLocale) }.distinct()
        if (pool.size <= 1) {
            val shouldOffer = runCatching { shouldOfferSwitchingToNextInputMethod() }.getOrDefault(false)
            val switched = if (shouldOffer) runCatching { switchToNextInputMethod(false) }.getOrDefault(false) else false
            if (!switched) {
                runCatching {
                    (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                        ?.showInputMethodPicker()
                }
            }
            return
        }
        val next = KeyboardLocales.nextEnabledLocale(currentPrefs.activeLocale, pool)
        updatePref { it.copy(activeLocale = next) }
    }

    private fun cycleOneHanded() {
        val next = when (currentPrefs.oneHandedMode) {
            OneHandedMode.OFF -> OneHandedMode.RIGHT
            OneHandedMode.RIGHT -> OneHandedMode.LEFT
            OneHandedMode.LEFT -> OneHandedMode.OFF
        }
        updatePref { it.copy(oneHandedMode = next) }
        panelMode = KeyboardPanelMode.KEYS
    }

    private fun swapOneHandedSide() {
        val next = if (currentPrefs.oneHandedMode == OneHandedMode.RIGHT) {
            OneHandedMode.LEFT
        } else {
            OneHandedMode.RIGHT
        }
        updatePref { it.copy(oneHandedMode = next) }
    }

    private fun launchScanTextActivity() {
        if (!languageToolsAllowed) return
        val intent = Intent(this, ScanTextActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun launchSettingsActivity() {
        val intent = Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun safeRunPanelAction(block: () -> Unit) {
        try {
            block()
        } catch (ex: Exception) {
            android.util.Log.w("TapwingIME", "Recovered from panel error: ${ex.javaClass.simpleName}")
            panelMode = KeyboardPanelMode.KEYS
        }
    }

    private fun handleQuickBarAction(action: QuickBarAction) = safeRunPanelAction {
        when (action) {
            QuickBarAction.WRITING_TOOLS -> openWritingTools()
            QuickBarAction.CLIPBOARD -> {
                if (clipboardAllowed()) {
                    syncSystemClipboard(updateStrip = false)
                    panelMode = KeyboardPanelMode.CLIPBOARD
                }
            }
            QuickBarAction.TEXT_EDIT -> panelMode = KeyboardPanelMode.TEXT_EDIT
            QuickBarAction.SCAN_TEXT -> launchScanTextActivity()
            QuickBarAction.SETTINGS -> launchSettingsActivity()
            QuickBarAction.RESIZE -> panelMode = KeyboardPanelMode.RESIZE
            QuickBarAction.EMOJI -> panelMode = KeyboardPanelMode.EMOJI
            QuickBarAction.ONE_HANDED -> cycleOneHanded()
            QuickBarAction.INCOGNITO -> {
                updatePref { it.copy(incognitoMode = !it.incognitoMode) }
                panelMode = KeyboardPanelMode.KEYS
            }
            QuickBarAction.QUICK_SEARCH -> openQuickSearchPanel()
            QuickBarAction.APPLE_MODE -> updatePref { it.copy(appleModeEnabled = !it.appleModeEnabled) }
            QuickBarAction.LANGUAGE -> toggleLocale()
            QuickBarAction.UNDO -> performUndo(allowHostUndo = true)
            QuickBarAction.SNIPPETS -> {
                snippetsSnapshot = dictionaryStore.listSnippets()
                panelMode = KeyboardPanelMode.SNIPPETS
            }
        }
    }

    private fun openQuickSearchPanel() {
        quickSearchInitial = if (privateEditor || currentPrefs.incognitoMode) "" else {
            currentInputConnection?.safeGetSelectedText().orEmpty().take(120)
        }
        panelMode = KeyboardPanelMode.QUICK_SEARCH
    }

    private fun hideKeyboard() {
        panelMode = KeyboardPanelMode.KEYS
        textEditSelectionActive = false
        voiceController.cancel()
        requestHideSelf(0)
    }
}

internal fun shouldInterceptBackForPanel(panelMode: KeyboardPanelMode): Boolean =
    panelMode != KeyboardPanelMode.KEYS

internal fun isDarkThemeForNavBar(prefs: TapwingPrefs, systemNightMode: Boolean): Boolean =
    when (prefs.darkMode) {
        com.tapwing.keyboard.data.DarkModePreference.SYSTEM ->
            systemNightMode || (!prefs.appleModeEnabled && prefs.themeMode == com.tapwing.keyboard.data.ThemeMode.AMOLED_DARK)
        com.tapwing.keyboard.data.DarkModePreference.LIGHT -> false
        com.tapwing.keyboard.data.DarkModePreference.DARK -> true
    }

