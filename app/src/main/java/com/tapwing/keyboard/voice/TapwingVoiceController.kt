// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.ai.LocalAudioLlmEngine
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.stt.DirectTranscription
import com.tapwing.keyboard.stt.LastAudioRingBuffer
import com.tapwing.keyboard.stt.SttAction
import com.tapwing.keyboard.stt.SttGesture
import com.tapwing.keyboard.stt.SttSessionState
import com.tapwing.keyboard.stt.VoiceSessionStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

data class VoiceUiState(
    val isListening: Boolean = false,
    val isProcessing: Boolean = false,
    val isPaused: Boolean = false,
    val canPause: Boolean = false,
    val isMinimized: Boolean = false,
    val rmsDb: Float = 0f,
    val elapsedSeconds: Int = 0,
    val isLocalWhisper: Boolean = false,
    val isCloud: Boolean = false,
    val isAndroidOffline: Boolean = false,
    val partialText: String = "",
    val processingLabel: String? = null,
    val errorMessage: String? = null,
    val canRetry: Boolean = false,
    val activeLocaleTag: String = "de-DE",
    val engineLabel: String? = null,
    val isMultilingual: Boolean = false,
    val multilingualLabel: String? = null,
    val isSystemCloudFallback: Boolean = false,
    val missingModelNotice: MissingLocalModelNotice? = null
)

internal class TapwingVoiceController(
    private val context: Context,
    private val modelManager: LocalModelManager,
    private val onTranscriptReady: (String, Boolean) -> Unit,
    private val onNeedAudioPermission: () -> Unit,
    private val onPartialTextChanged: ((String) -> Unit)? = null,
    private val onDirectAudioReady: ((DirectTranscription) -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wavRecorder = WavAudioRecorder(context.applicationContext)

    private var recognizer: SpeechRecognizer? = null
    private var supportRecognizer: SpeechRecognizer? = null
    private var checkedLanguageTag: String? = null
    private var checkedLanguageAt = 0L
    private var readyLanguageTag: String? = null
    private var useOfflineAndroidSession = false
    private var pausedAtMs: Long = 0L
    private var wasListeningBeforeConfigChange: Boolean = false
    private var activeLocale: String = "de"
    private var activeEngineMode: VoiceEngineMode = VoiceEngineMode.AUTO_LOCAL_FIRST
    private var activeWhisperModelId: String = "sherpa-fastconformer-de-pc-int8"
    private var activeLocalModel: Pair<LocalModelSpec, File>? = null
    private var activeAudioLlmModel: Pair<LocalModelSpec, File>? = null
    private var activeVoiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP
    private var activeDialectProfile: DialectProfile = DialectProfile.STANDARD
    private var activeCustomVocabulary: Set<String> = emptySet()
    private var activeLocalCursorContext: String = ""
    private var activeCloud: CloudDictation? = null
    private var activeFallbackCloud: CloudDictation? = null
    private var activeFallbackLocalModel: Pair<LocalModelSpec, File>? = null
    private var activeLive: GeminiLiveDictation? = null
    @Volatile
    private var liveFailed: Boolean = false
    private var activeIncremental: IncrementalWhisper? = null
    private var activeSherpaStreamJob: Deferred<SherpaOnnxEngine.SherpaStreamingSession?>? = null
    @Volatile
    private var activeSherpaStream: SherpaOnnxEngine.SherpaStreamingSession? = null
    private var activeVocabularyHint: String? = null
    private var stopStartedAt = 0L
    private var lastPartialChangedAt = 0L
    private var segmentSpeechEnded = false
    private var activeStrictLanguage = false
    private var activeMultilingual = true
    private var activeMultilingualLabel: String? = null
    private var activeOfflineOnly = false
    private var activeFormatting = true
    private var transcriptionJob: Job? = null
    private var warmJob: Job? = null
    @Volatile
    private var usingLocalAudioCapture: Boolean = false
    private var systemSpeechStartedAtMs: Long = 0L
    private var consecutiveSegmentErrors: Int = 0

    private val lifecycleGuard = VoiceSessionLifecycleGuard()

    /** Rambler-style session state machine (IDLE…ERROR_RETRYABLE), driven by the callbacks below. */
    private val sttStateMachine = VoiceSessionStateMachine()

    /** Last recording's audio for retry/re-processing; cleared on new dictation, cancel, and TTL. */
    private val lastAudioRingBuffer = LastAudioRingBuffer()

    fun sttSessionState(): SttSessionState = sttStateMachine.state

    fun hasBufferedAudio(): Boolean = lastAudioRingBuffer.peek() != null

    private val partialStabilizer = PartialHypothesisStabilizer()
    private val engineFailureTracker = VoiceEngineFailureTracker()
    private var activeSessionPlan: VoiceSessionPlan? = null
    private var activeMissingModelNotice: MissingLocalModelNotice? = null
    private var activeSessionId: Long = 0L
    private var activeStreamingModel: Pair<LocalModelSpec, File>? = null
    private var lastPreviewText: String = ""
    private var lastStopReason: WavStopReason = WavStopReason.USER_STOP

    private data class PendingCloudRetry(
        val wavFile: File,
        val cloud: CloudDictation?,
        val fallbackCloud: CloudDictation?,
        val fallbackLocal: Pair<LocalModelSpec, File>?,
        val languageHint: String?,
        val vocabHint: String?,
        val locale: String,
        val sessionId: Long = 0L,
        val usesTwoPassArtifact: Boolean = false
    )
    private var pendingCloudRetry: PendingCloudRetry? = null

    private var lastCommittedSnapshot: String = ""
    private val accumulated = StringBuilder()
    private var segmentPartial: String = ""
    @Volatile
    private var sessionActive: Boolean = false
    @Volatile
    private var stopRequested: Boolean = false
    @Volatile
    private var sessionGeneration: Int = 0

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    fun currentSessionId(): Long = activeSessionId

    fun tryMarkSessionCommitted(sessionId: Long): Boolean = lifecycleGuard.tryMarkCommitted(sessionId)

    fun currentSessionPlan(): VoiceSessionPlan? = activeSessionPlan

    fun engineFailureSnapshot(): Map<String, Int> = engineFailureTracker.snapshot()

    init {
        val createdAt = System.currentTimeMillis()
        controllerScope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.cacheDir.listFiles()?.filter {
                        (it.name.startsWith("tapwing_voice_") || it.name.startsWith("tapwing_cloud_chunk_")) &&
                            it.extension == "wav" &&
                            it.lastModified() < createdAt
                    }?.forEach { it.delete() }
                }
            }
        }
    }

    fun warmInstalledLocalModel(
        locale: String,
        preferredModelId: String,
        preferMultilingual: Boolean = false,
        hotwords: Set<String> = emptySet()
    ) {
        if (sessionActive || _state.value.isProcessing) return
        val best = modelManager.bestInstalledSpeechModel(
            preferredId = preferredModelId,
            locale = locale,
            preferMultilingual = preferMultilingual
        ) ?: return
        warmJob?.cancel()
        warmJob = controllerScope.launch {
            LocalInferenceEngine.warmSpeechModel(
                spec = best.first,
                modelPath = best.second,
                languageCode = if (preferMultilingual) null else KeyboardLocales.baseLang(locale),
                hotwords = hotwords
            )
        }
    }

    fun prepareOfflineSpeech(locale: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !isOnDeviceSpeechAvailable(context)) return
        val tag = KeyboardLocales.specFor(locale).bcp47Tag
        val now = SystemClock.elapsedRealtime()
        if (checkedLanguageTag == tag && now - checkedLanguageAt < 60_000L) return
        checkedLanguageTag = tag
        checkedLanguageAt = now
        supportRecognizer?.destroy()
        supportRecognizer = null
        val checker = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull() ?: return
        supportRecognizer = checker
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        fun finish(installed: Boolean) {
            if (supportRecognizer !== checker) return
            supportRecognizer = null
            readyLanguageTag = tag.takeIf { installed }
            checker.destroy()
        }
        runCatching {
            checker.checkRecognitionSupport(intent, context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    finish(support.installedOnDeviceLanguages.any { it.replace('_', '-').equals(tag, ignoreCase = true) })
                }

                override fun onError(error: Int) = finish(installed = false)
            })
        }.onFailure { finish(installed = false) }
    }

    fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun markConfigurationPause() {
        if (_state.value.isListening && !usingLocalAudioCapture) {
            wasListeningBeforeConfigChange = true
            pausedAtMs = System.currentTimeMillis()
        }
    }

    fun resumeIfWithinGrace(graceMs: Long, strictLanguageLock: Boolean) {
        if (!wasListeningBeforeConfigChange) return
        val elapsed = System.currentTimeMillis() - pausedAtMs
        wasListeningBeforeConfigChange = false
        if (elapsed <= graceMs && hasAudioPermission() && !_state.value.isListening) {
            startListening(
                locale = activeLocale,
                strictLanguageLock = strictLanguageLock,
                engineMode = activeEngineMode,
                offlineOnly = activeOfflineOnly,
                whisperModelId = activeWhisperModelId,
                formatText = activeFormatting,
                vocabularyHint = activeVocabularyHint,
                multilingual = activeMultilingual,
                multilingualLabel = activeMultilingualLabel
            )
        }
    }

    fun toggleMinimized() {
        _state.value = _state.value.copy(isMinimized = !_state.value.isMinimized)
    }

    fun togglePause() {
        if (!sessionActive || !usingLocalAudioCapture || stopRequested) return
        val nextPaused = !wavRecorder.isPaused()
        if (wavRecorder.setPaused(nextPaused)) {
            if (nextPaused) sttStateMachine.onPause() else sttStateMachine.onResume()
            _state.value = _state.value.copy(
                isPaused = nextPaused,
                rmsDb = if (nextPaused) 0f else _state.value.rmsDb
            )
        }
    }

    fun clearError() {
        clearPendingRetry()
        if (_state.value.errorMessage != null || _state.value.canRetry) {
            _state.value = _state.value.copy(errorMessage = null, canRetry = false)
        }
    }

    private fun clearPendingRetry() {
        lifecycleGuard.clearRetryArtifact()
        val pending = pendingCloudRetry ?: return
        pendingCloudRetry = null
        runCatching { pending.wavFile.delete() }
    }

    fun retryLastFailedCloud(): Boolean {
        val pending = pendingCloudRetry ?: return false
        pendingCloudRetry = null
        sttStateMachine.onRetry()
        val retryFile = if (pending.usesTwoPassArtifact) {
            val artifact = lifecycleGuard.consumeValidRetryArtifact()
            if (artifact == null || artifact.sessionId != pending.sessionId) {
                runCatching { pending.wavFile.delete() }
                _state.value = _state.value.copy(errorMessage = null, canRetry = false)
                return false
            }
            artifact.wavFile
        } else {
            pending.wavFile
        }
        if (!retryFile.isFile) {
            _state.value = _state.value.copy(errorMessage = null, canRetry = false)
            return false
        }
        val de = KeyboardLocales.baseLang(pending.locale) == "de"
        val generation = ++sessionGeneration
        activeSessionId = lifecycleGuard.beginSession()
        sessionActive = true
        stopRequested = true
        stopStartedAt = SystemClock.elapsedRealtime()
        _state.value = VoiceUiState(
            isProcessing = true,
            processingLabel = if (de) "Wiederhole Diktat …" else "Retrying dictation…",
            activeLocaleTag = KeyboardLocales.specFor(pending.locale).bcp47Tag
        )
        transcriptionJob = controllerScope.launch {
            var outputFormatted = false
            val keepForAnotherRetry = false
            val result: Result<String> = try {
                when {
                    pending.cloud != null -> {
                        val res = pending.cloud.transcribe(retryFile, pending.languageHint)
                        if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = pending.cloud.formatsText
                            res
                        } else if (pending.fallbackCloud != null) {
                            val fcRes = pending.fallbackCloud.transcribe(retryFile, pending.languageHint)
                            if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
                                outputFormatted = pending.fallbackCloud.formatsText
                                fcRes
                            } else if (pending.fallbackLocal != null) {
                                transcribeLocalWavSafely(retryFile, pending.fallbackLocal, pending.languageHint, pending.vocabHint)
                            } else {
                                fcRes
                            }
                        } else if (pending.fallbackLocal != null) {
                            transcribeLocalWavSafely(retryFile, pending.fallbackLocal, pending.languageHint, pending.vocabHint)
                        } else {
                            res
                        }
                    }
                    pending.fallbackCloud != null -> {
                        val fcRes = pending.fallbackCloud.transcribe(retryFile, pending.languageHint)
                        if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = pending.fallbackCloud.formatsText
                            fcRes
                        } else if (pending.fallbackLocal != null) {
                            transcribeLocalWavSafely(retryFile, pending.fallbackLocal, pending.languageHint, pending.vocabHint)
                        } else {
                            fcRes
                        }
                    }
                    pending.fallbackLocal != null -> {
                        transcribeLocalWavSafely(retryFile, pending.fallbackLocal, pending.languageHint, pending.vocabHint)
                    }
                    else -> Result.failure(IllegalStateException("No retry engine available"))
                }
            } finally {
                if (!keepForAnotherRetry) {
                    runCatching { retryFile.delete() }
                }
            }
            if (generation != sessionGeneration || !sessionActive) return@launch
            finishSession()
            val text = result.getOrNull().orEmpty()
            when {
                result.isFailure -> showError(
                    if (de) "Wiederholen fehlgeschlagen. Prüfe Netz und Schlüssel."
                    else "Retry failed. Check your connection and API key."
                )
                text.isBlank() -> showError(
                    if (de) "Keine Sprache erkannt. Versuch es erneut."
                    else "No speech detected. Try again."
                )
                else -> {
                    _state.value = VoiceUiState()
                    sttStateMachine.onCommitted()
                    onTranscriptReady(text, outputFormatted)
                }
            }
        }
        return true
    }

    fun beginExternalProcessing(label: String) {
        _state.value = _state.value.copy(
            isListening = false,
            isPaused = false,
            isProcessing = true,
            processingLabel = label,
            errorMessage = null
        )
    }

    fun finishExternalProcessing(errorMessage: String? = null) {
        _state.value = VoiceUiState(errorMessage = errorMessage)
    }

    fun startListening(
        locale: String,
        strictLanguageLock: Boolean,
        engineMode: VoiceEngineMode,
        offlineOnly: Boolean,
        whisperModelId: String,
        formatText: Boolean,
        cloud: CloudDictation? = null,
        live: GeminiLiveConfig? = null,
        fallbackCloud: CloudDictation? = null,
        vocabularyHint: String? = null,
        multilingual: Boolean = false,
        multilingualLabel: String? = null,
        audioLlmModel: Pair<LocalModelSpec, File>? = null,
        voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
        dialectProfile: DialectProfile = DialectProfile.STANDARD,
        customVocabulary: Set<String> = emptySet(),
        cursorContextForLocal: String = "",
        sessionPlan: VoiceSessionPlan? = null,
        missingModelNotice: MissingLocalModelNotice? = null
    ) {
        if (sessionActive || _state.value.isProcessing) return
        sttStateMachine.onStart(SttGesture.TAP)
        lastAudioRingBuffer.clear()
        activeLocale = locale
        activeEngineMode = engineMode
        activeWhisperModelId = whisperModelId
        activeMultilingual = multilingual
        activeMultilingualLabel = multilingualLabel
        activeStrictLanguage = strictLanguageLock && !multilingual
        activeFormatting = formatText
        activeOfflineOnly = offlineOnly
        activeVocabularyHint = vocabularyHint?.trim()?.takeIf { it.isNotEmpty() }
        activeVoiceMode = voiceMode
        activeDialectProfile = dialectProfile
        activeCustomVocabulary = customVocabulary
        activeLocalCursorContext = cursorContextForLocal
        activeSessionPlan = sessionPlan
        activeMissingModelNotice = missingModelNotice
        partialStabilizer.reset()
        lastPreviewText = ""
        lastStopReason = WavStopReason.USER_STOP
        stopStartedAt = 0L
        lastPartialChangedAt = 0L

        if (!hasAudioPermission()) {
            onNeedAudioPermission()
            return
        }
        if (sessionPlan != null && sessionPlan.twoPassEnabled) {
            startTwoPassSession(
                plan = sessionPlan,
                locale = locale,
                strictLanguageLock = strictLanguageLock,
                cloud = cloud,
                live = live,
                fallbackCloud = fallbackCloud,
                audioLlmModel = audioLlmModel
            )
            return
        }
        activeSessionId = lifecycleGuard.beginSession()
        val de = KeyboardLocales.baseLang(locale) == "de"
        val bestLocal = modelManager.bestInstalledSpeechModel(
            preferredId = whisperModelId,
            locale = locale,
            preferMultilingual = multilingual
        )

        if (engineMode == VoiceEngineMode.GEMINI_LIVE) {
            if (offlineOnly || live == null) {
                if (bestLocal != null) {
                    startAudioCapture(locale, localModel = bestLocal, cloud = null)
                } else {
                    showError(
                        if (de) "Speichere für Gemini Live einen Google-API-Schlüssel"
                        else "Save a Google API key for Gemini Live"
                    )
                }
            } else {
                startAudioCapture(
                    locale = locale,
                    localModel = null,
                    cloud = null,
                    liveConfig = live,
                    fallbackCloud = fallbackCloud,
                    fallbackLocalModel = bestLocal
                )
            }
            return
        }
        if (engineMode == VoiceEngineMode.CLOUD) {
            val effectiveCloud = cloud ?: fallbackCloud
            val effectiveFallback = if (cloud != null) fallbackCloud else null
            when (resolveCloudModeRoute(offlineOnly, effectiveCloud != null, bestLocal != null)) {
                CloudModeRoute.USE_LOCAL_FALLBACK -> {
                    startAudioCapture(locale, localModel = bestLocal, cloud = null)
                }
                CloudModeRoute.USE_CLOUD -> {
                    startAudioCapture(
                        locale = locale,
                        localModel = null,
                        cloud = effectiveCloud,
                        fallbackCloud = effectiveFallback,
                        fallbackLocalModel = bestLocal
                    )
                }
                CloudModeRoute.ERROR_OFFLINE_NO_MODEL -> {
                    showError(
                        if (de) "Offline-Modus aktiv: Lade ein lokales Sprachmodell"
                        else "Offline mode active: download a local speech model"
                    )
                }
                CloudModeRoute.ERROR_MISSING_KEY -> {
                    showError(
                        if (de) "Cloud-Diktat braucht einen API-Schlüssel"
                        else "Cloud dictation needs an API key"
                    )
                }
            }
            return
        }

        val hasSherpaForLocale = bestLocal != null &&
            bestLocal.first.kind.isSherpa &&
            bestLocal.first.supportsLocale(locale)
        val hasStrictAndroidOffline = strictLanguageLock &&
            readyLanguageTag == KeyboardLocales.specFor(locale).bcp47Tag

        when (
            resolveLocalVoiceRoute(
                engineMode = engineMode,
                hasAudioLlm = audioLlmModel != null,
                hasSherpaMatchingLocale = hasSherpaForLocale,
                hasStrictAndroidOffline = hasStrictAndroidOffline,
                hasBestLocal = bestLocal != null
            )
        ) {
            LocalVoiceRoute.AUDIO_LLM -> {
                startAudioCapture(
                    locale = locale,
                    localModel = bestLocal,
                    cloud = null,
                    fallbackLocalModel = bestLocal,
                    audioLlmModel = audioLlmModel
                )
            }
            LocalVoiceRoute.SHERPA_LOCAL,
            LocalVoiceRoute.BEST_LOCAL -> {
                startAudioCapture(locale, localModel = bestLocal, cloud = null)
            }
            LocalVoiceRoute.ANDROID_OFFLINE_STRICT -> {
                startSystemSpeechSession(locale, strictLanguageLock, onDevice = true)
            }
            LocalVoiceRoute.ERROR_NO_LOCAL_MODEL -> {
                showError(
                    if (de) "Lade unter Diktat ein Offline-Sprachmodell"
                    else "Download an offline model in Dictation settings"
                )
            }
            LocalVoiceRoute.SYSTEM_SPEECH -> {
                val onDevice = offlineOnly || engineMode == VoiceEngineMode.ON_DEVICE_SPEECH
                val available = if (onDevice) {
                    isOnDeviceSpeechAvailable(context)
                } else {
                    SpeechRecognizer.isRecognitionAvailable(context)
                }
                if (available) {
                    startSystemSpeechSession(locale, strictLanguageLock, onDevice)
                } else {
                    showError(
                        if (de) "Android-Diktat fehlt. Lade ein Offline-Sprachmodell"
                        else "Android dictation unavailable. Download an offline model"
                    )
                }
            }
        }
    }

    private fun showError(message: String, canRetry: Boolean = false) {
        sttStateMachine.onError(retryable = canRetry)
        _state.value = VoiceUiState(errorMessage = message, canRetry = canRetry)
    }

    private fun resolveInstalledPairById(modelId: String?): Pair<LocalModelSpec, File>? {
        val id = modelId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val spec = LocalModelCatalog.findById(id) ?: return null
        val file = modelManager.installedModelFile(id) ?: return null
        return spec to file
    }

    private fun startTwoPassSession(
        plan: VoiceSessionPlan,
        locale: String,
        strictLanguageLock: Boolean,
        cloud: CloudDictation?,
        live: GeminiLiveConfig?,
        fallbackCloud: CloudDictation?,
        audioLlmModel: Pair<LocalModelSpec, File>?
    ) {
        val de = KeyboardLocales.baseLang(locale) == "de"
        if (plan.finalEngine == VoiceFinalEngine.NONE && plan.previewEngine == VoicePreviewEngine.NONE) {
            showError(
                if (de) "Kein Sprachmodell verfügbar. Lade in den Diktat-Einstellungen ein Offline-Modell."
                else "No speech model available. Download an offline model in Dictation settings."
            )
            return
        }
        if (plan.previewEngine == VoicePreviewEngine.ANDROID_ON_DEVICE && !plan.captureConfig.keepFullCaptureForPass2) {
            activeSessionId = lifecycleGuard.beginSession()
            startSystemSpeechSession(locale, strictLanguageLock, onDevice = true)
            return
        }

        clearPendingRetry()
        val sessionId = lifecycleGuard.beginSession()
        activeSessionId = sessionId
        val generation = ++sessionGeneration
        sessionActive = true
        stopRequested = false
        usingLocalAudioCapture = true
        liveFailed = false
        partialStabilizer.reset()
        lastPreviewText = ""
        lastStopReason = WavStopReason.USER_STOP

        val streamingPair = resolveInstalledPairById(plan.preferredStreamingModelId)
            ?: modelManager.bestInstalledStreamingModel(locale, activeMultilingual)
        val finalLocalPair = resolveInstalledPairById(plan.preferredFinalLocalModelId)
            ?: modelManager.bestInstalledSpeechModel(
                preferredId = activeWhisperModelId,
                locale = locale,
                preferMultilingual = activeMultilingual
            )
        val finalAudioLlmPair = audioLlmModel ?: resolveInstalledPairById(plan.preferredAudioLlmModelId)

        activeStreamingModel = streamingPair
        activeLocalModel = finalLocalPair
        activeAudioLlmModel = finalAudioLlmPair
        activeCloud = if (plan.privacyPolicy.cloudAudioAllowed) cloud else null
        activeFallbackCloud = if (plan.privacyPolicy.cloudAudioAllowed) fallbackCloud else null
        activeFallbackLocalModel = finalLocalPair ?: streamingPair
        activeSherpaStream = null
        activeSherpaStreamJob = null

        fun emitStabilizedPreview(rawText: String) {
            if (generation != sessionGeneration || !lifecycleGuard.isCurrent(sessionId) || !_state.value.isListening) {
                return
            }
            val stabilized = partialStabilizer.update(rawText)
            if (stabilized.isNotEmpty() && stabilized != lastPreviewText) {
                lastPreviewText = stabilized
                _state.value = _state.value.copy(partialText = stabilized)
                onPartialTextChanged?.invoke(stabilized)
            }
        }

        val liveSession = if (plan.previewEngine == VoicePreviewEngine.GEMINI_LIVE_STREAM &&
            plan.privacyPolicy.cloudAudioAllowed &&
            live != null
        ) {
            GeminiLiveDictation(
                config = live,
                onPreview = { text -> mainHandler.post { if (!liveFailed) emitStabilizedPreview(text) } },
                onFailure = {
                    mainHandler.post {
                        if (generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && sessionActive) {
                            liveFailed = true
                            engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_GEMINI_LIVE)
                            activeLive?.close()
                            activeLive = null
                        }
                    }
                }
            )
        } else null

        val baseLang = KeyboardLocales.baseLang(locale)
        val langHint = if (finalLocalPair?.first?.kind == LocalModelKind.SHERPA_CANARY) {
            baseLang
        } else {
            baseLang.takeIf { activeStrictLanguage && !activeMultilingual }
        }
        val useSherpaStreamingPreview = plan.previewEngine == VoicePreviewEngine.SHERPA_STREAMING && streamingPair != null
        val hotwords = IncrementalWhisper.parseHotwords(activeVocabularyHint)
        val preStreamBuffer = if (useSherpaStreamingPreview) ConcurrentLinkedQueue<ByteArray>() else null
        val streamingDeferred = if (plan.previewEngine == VoicePreviewEngine.SHERPA_STREAMING && streamingPair != null) {
            controllerScope.async(Dispatchers.Default) {
                val res = SherpaOnnxEngine.createStreamingSession(
                    scope = controllerScope,
                    spec = streamingPair.first,
                    modelDir = streamingPair.second,
                    languageCode = if (activeMultilingual) "auto" else baseLang,
                    hotwords = hotwords,
                    onPreview = { text -> mainHandler.post { emitStabilizedPreview(text) } }
                )
                val session = res.getOrNull()
                if (session == null) {
                    engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_SHERPA_STREAMING)
                }
                if (session != null && generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && sessionActive) {
                    val buf = preStreamBuffer
                    if (buf != null) {
                        synchronized(buf) {
                            while (true) {
                                val queued = buf.poll() ?: break
                                session.offerPcm(queued, queued.size)
                            }
                            activeSherpaStream = session
                        }
                    } else {
                        activeSherpaStream = session
                    }
                } else {
                    preStreamBuffer?.clear()
                    session?.cancel()
                }
                session
            }
        } else null
        activeSherpaStreamJob = streamingDeferred

        val incremental = if (plan.previewEngine == VoicePreviewEngine.INCREMENTAL_LOCAL_STT && finalLocalPair != null) {
            IncrementalWhisper(
                scope = controllerScope,
                model = finalLocalPair.second,
                language = langHint,
                vocabularyHint = activeVocabularyHint,
                modelSpec = finalLocalPair.first,
                onPreview = ::emitStabilizedPreview
            )
        } else null

        activeLive = liveSession
        activeIncremental = incremental
        val wavFile = File(context.cacheDir, "tapwing_voice_${java.util.UUID.randomUUID()}.wav")

        val pcmHook: ((ByteArray, Int) -> Unit)? = when {
            liveSession != null -> { pcmBytes, count -> if (!liveFailed) liveSession.offerPcm(pcmBytes, count) }
            useSherpaStreamingPreview -> { pcmBytes, count ->
                val session = activeSherpaStream
                if (session != null) {
                    session.offerPcm(pcmBytes, count)
                } else if (preStreamBuffer != null) {
                    synchronized(preStreamBuffer) {
                        val active = activeSherpaStream
                        if (active != null) {
                            active.offerPcm(pcmBytes, count)
                        } else if (preStreamBuffer.size < 320) {
                            preStreamBuffer.offer(pcmBytes.copyOf(count))
                        }
                    }
                }
            }
            else -> null
        }

        val started = wavRecorder.start(
            outputFile = wavFile,
            onPcm = pcmHook,
            canScheduleChunk = incremental?.let { it::canSchedule },
            onSpeechChunk = incremental?.let { it::offer },
            skipFinalTrim = plan.captureConfig.skipFinalTrim,
            chunkSoftMaxSeconds = plan.captureConfig.chunkSoftMaxSeconds,
            chunkHardMaxSeconds = plan.captureConfig.chunkHardMaxSeconds,
            maxDurationSeconds = plan.captureConfig.maxDurationSeconds,
            maxPcmBytes = plan.captureConfig.maxPcmBytes,
            onReady = {
                mainHandler.post {
                    if (generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && _state.value.isListening) {
                        _state.value = _state.value.copy(processingLabel = null)
                    }
                }
            },
            onRmsDb = { db ->
                mainHandler.post {
                    if (generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && _state.value.isListening) {
                        _state.value = _state.value.copy(rmsDb = db)
                    }
                }
            },
            onElapsedSeconds = { seconds ->
                mainHandler.post {
                    if (generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && _state.value.isListening) {
                        _state.value = _state.value.copy(elapsedSeconds = seconds)
                        if (seconds >= plan.captureConfig.maxDurationSeconds) finishAndCommit()
                    }
                }
            },
            onAutoStop = { reason ->
                mainHandler.post {
                    if (generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && sessionActive && !stopRequested) {
                        lastStopReason = reason
                        finishAndCommit()
                    }
                }
            },
            onError = {
                mainHandler.post {
                    if (generation == sessionGeneration && lifecycleGuard.isCurrent(sessionId) && sessionActive) {
                        wavRecorder.cancelAndDelete()
                        finishSession(clearComposing = true)
                        showError(if (de) "Mikrofon nicht verfügbar" else "Microphone unavailable")
                    }
                }
            }
        )
        if (!started) {
            finishSession(clearComposing = true)
            showError(if (de) "Mikrofon wird noch freigegeben" else "Microphone is still closing")
            return
        }

        val isCloudFinal = plan.finalEngine == VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE ||
            plan.finalEngine == VoiceFinalEngine.CLOUD_STT_HTTP
        val engineLabel = when {
            isCloudFinal -> "Cloud"
            finalAudioLlmPair != null && plan.finalEngine == VoiceFinalEngine.LOCAL_AUDIO_LLM ->
                finalAudioLlmPair.first.shortEngineLabel
            streamingPair != null -> streamingPair.first.shortEngineLabel
            finalLocalPair != null -> finalLocalPair.first.shortEngineLabel
            else -> if (de) "Lokal" else "Local"
        }
        _state.value = VoiceUiState(
            isListening = true,
            canPause = true,
            isLocalWhisper = !isCloudFinal,
            isCloud = isCloudFinal,
            processingLabel = if (de) "Mikrofon startet …" else "Starting microphone…",
            activeLocaleTag = KeyboardLocales.specFor(locale).bcp47Tag,
            engineLabel = engineLabel,
            isMultilingual = activeMultilingual,
            multilingualLabel = activeMultilingualLabel,
            missingModelNotice = activeMissingModelNotice
        )
        Log.i("TapwingVoice", "Two-pass plan: ${plan.diagnosticSummary}")
    }

    private fun startAudioCapture(
        locale: String,
        localModel: Pair<LocalModelSpec, File>?,
        cloud: CloudDictation?,
        liveConfig: GeminiLiveConfig? = null,
        fallbackCloud: CloudDictation? = null,
        fallbackLocalModel: Pair<LocalModelSpec, File>? = null,
        audioLlmModel: Pair<LocalModelSpec, File>? = null
    ) {
        clearPendingRetry()
        sessionGeneration++
        val generation = sessionGeneration
        sessionActive = true
        stopRequested = false
        usingLocalAudioCapture = true
        liveFailed = false
        activeLocalModel = localModel
        activeAudioLlmModel = audioLlmModel
        activeCloud = cloud
        activeFallbackCloud = fallbackCloud
        activeFallbackLocalModel = fallbackLocalModel
        activeSherpaStream = null
        activeSherpaStreamJob = null
        val de = KeyboardLocales.baseLang(locale) == "de"

        fun preview(text: String) {
            if (generation == sessionGeneration && _state.value.isListening) {
                _state.value = _state.value.copy(partialText = text)
                onPartialTextChanged?.invoke(text)
            }
        }

        val live = liveConfig?.let { config ->
            GeminiLiveDictation(
                config = config,
                onPreview = { text -> mainHandler.post { if (!liveFailed) preview(text) } },
                onFailure = {
                    mainHandler.post {
                        if (generation == sessionGeneration && sessionActive && !stopRequested) {
                            liveFailed = true
                            activeLive?.close()
                            activeLive = null
                            val hasFallback = activeFallbackCloud != null || activeFallbackLocalModel != null
                            if (hasFallback) {
                                _state.value = _state.value.copy(
                                    isCloud = activeFallbackCloud != null,
                                    isLocalWhisper = activeFallbackCloud == null && activeFallbackLocalModel != null,
                                    engineLabel = activeFallbackCloud?.let { "Cloud" }
                                        ?: activeFallbackLocalModel?.first?.shortEngineLabel,
                                    processingLabel = null
                                )
                            } else {
                                wavRecorder.cancelAndDelete()
                                finishSession()
                                showError(
                                    if (de) "Gemini Live ist nicht erreichbar. Prüfe Netz und Schlüssel."
                                    else "Gemini Live is unavailable. Check your connection and key."
                                )
                            }
                        }
                    }
                }
            )
        }

        val baseLang = KeyboardLocales.baseLang(locale)
        val langHint = if (localModel?.first?.kind == LocalModelKind.SHERPA_CANARY) {
            baseLang
        } else {
            baseLang.takeIf { activeStrictLanguage && !activeMultilingual }
        }
        val streamingPair = if (audioLlmModel == null) {
            localModel?.takeIf {
                it.first.kind == LocalModelKind.SHERPA_STREAMING && live == null && cloud == null
            }
        } else null
        val isStreamingSherpa = streamingPair != null

        val hotwords = IncrementalWhisper.parseHotwords(activeVocabularyHint)
        val preStreamBuffer = if (streamingPair != null) ConcurrentLinkedQueue<ByteArray>() else null
        val streamingDeferred = if (streamingPair != null) {
            controllerScope.async(Dispatchers.Default) {
                val res = SherpaOnnxEngine.createStreamingSession(
                    scope = controllerScope,
                    spec = streamingPair.first,
                    modelDir = streamingPair.second,
                    languageCode = if (activeMultilingual) "auto" else baseLang,
                    hotwords = hotwords,
                    onPreview = { text -> mainHandler.post { preview(text) } }
                )
                val session = res.getOrNull()
                if (session != null && generation == sessionGeneration && sessionActive) {
                    val buf = preStreamBuffer
                    if (buf != null) {
                        synchronized(buf) {
                            while (true) {
                                val queued = buf.poll() ?: break
                                session.offerPcm(queued, queued.size)
                            }
                            activeSherpaStream = session
                        }
                    } else {
                        activeSherpaStream = session
                    }
                } else {
                    preStreamBuffer?.clear()
                    session?.cancel()
                }
                session
            }
        } else null
        activeSherpaStreamJob = streamingDeferred

        val incremental = if (audioLlmModel == null && !isStreamingSherpa && localModel != null) {
            IncrementalWhisper(
                scope = controllerScope,
                model = localModel.second,
                language = langHint,
                vocabularyHint = activeVocabularyHint,
                modelSpec = localModel.first,
                onPreview = ::preview
            )
        } else null

        activeLive = live
        activeIncremental = incremental
        val wavFile = File(context.cacheDir, "tapwing_voice_${java.util.UUID.randomUUID()}.wav")

        val pcmHook: ((ByteArray, Int) -> Unit)? = when {
            live != null -> { pcmBytes, count -> if (!liveFailed) live.offerPcm(pcmBytes, count) }
            isStreamingSherpa -> { pcmBytes, count ->
                val session = activeSherpaStream
                if (session != null) {
                    session.offerPcm(pcmBytes, count)
                } else if (preStreamBuffer != null) {
                    synchronized(preStreamBuffer) {
                        val active = activeSherpaStream
                        if (active != null) {
                            active.offerPcm(pcmBytes, count)
                        } else if (preStreamBuffer.size < 320) {
                            preStreamBuffer.offer(pcmBytes.copyOf(count))
                        }
                    }
                }
            }
            else -> null
        }

        val softMaxSec = if (localModel?.first?.kind?.isSherpa == true) 14 else 16
        val hardMaxSec = if (localModel?.first?.kind?.isSherpa == true) 18 else 24

        val started = wavRecorder.start(
            outputFile = wavFile,
            onPcm = pcmHook,
            canScheduleChunk = incremental?.let { it::canSchedule },
            onSpeechChunk = incremental?.let { it::offer },
            chunkSoftMaxSeconds = softMaxSec,
            chunkHardMaxSeconds = hardMaxSec,
            onReady = {
                mainHandler.post {
                    if (generation == sessionGeneration && _state.value.isListening) {
                        _state.value = _state.value.copy(processingLabel = null)
                    }
                }
            },
            onRmsDb = { db ->
                mainHandler.post {
                    if (generation == sessionGeneration && _state.value.isListening) {
                        _state.value = _state.value.copy(rmsDb = db)
                    }
                }
            },
            onElapsedSeconds = { seconds ->
                mainHandler.post {
                    if (generation == sessionGeneration && _state.value.isListening) {
                        _state.value = _state.value.copy(elapsedSeconds = seconds)
                        if (seconds >= MAX_RECORDING_SECONDS) finishAndCommit()
                    }
                }
            },
            onError = {
                mainHandler.post {
                    if (generation == sessionGeneration && sessionActive) {
                        wavRecorder.cancelAndDelete()
                        finishSession()
                        showError(if (de) "Mikrofon nicht verfügbar" else "Microphone unavailable")
                    }
                }
            }
        )
        if (!started) {
            finishSession()
            showError(if (de) "Mikrofon wird noch freigegeben" else "Microphone is still closing")
            return
        }
        val engineLabel = when {
            live != null -> "Gemini Live"
            cloud != null -> "Cloud"
            audioLlmModel != null -> audioLlmModel.first.shortEngineLabel
            localModel != null -> localModel.first.shortEngineLabel
            else -> if (de) "Lokal" else "Local"
        }
        _state.value = VoiceUiState(
            isListening = true,
            canPause = true,
            isLocalWhisper = localModel != null || audioLlmModel != null,
            isCloud = cloud != null || live != null,
            processingLabel = if (de) "Mikrofon startet …" else "Starting microphone…",
            activeLocaleTag = KeyboardLocales.specFor(locale).bcp47Tag,
            engineLabel = engineLabel,
            isMultilingual = activeMultilingual,
            multilingualLabel = activeMultilingualLabel,
            missingModelNotice = activeMissingModelNotice
        )
        if (audioLlmModel != null && live == null && cloud == null) {
            controllerScope.launch {
                LocalAudioLlmEngine.warmModel(audioLlmModel.second, audioLlmModel.first)
            }
        } else if (localModel != null && incremental == null && streamingDeferred == null) {
            controllerScope.launch {
                LocalInferenceEngine.warmSpeechModel(
                    spec = localModel.first,
                    modelPath = localModel.second,
                    languageCode = langHint,
                    hotwords = hotwords
                )
            }
        }
    }

    private fun startSystemSpeechSession(locale: String, strictLanguageLock: Boolean, onDevice: Boolean) {
        useOfflineAndroidSession = onDevice
        sessionGeneration++
        sessionActive = true
        stopRequested = false
        usingLocalAudioCapture = false
        activeLocalModel = null
        activeAudioLlmModel = null
        activeCloud = null
        activeFallbackCloud = null
        activeFallbackLocalModel = null
        accumulated.setLength(0)
        lastCommittedSnapshot = ""
        segmentPartial = ""
        consecutiveSegmentErrors = 0
        systemSpeechStartedAtMs = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacksAndMessages(null)
        val de = KeyboardLocales.baseLang(locale) == "de"
        val honestLabel = when {
            onDevice -> if (de) "Android Lokal" else "Android Offline"
            de -> "System (evtl. Cloud)"
            else -> "System (may use cloud)"
        }
        _state.value = VoiceUiState(
            isListening = true,
            canPause = false,
            isAndroidOffline = onDevice,
            elapsedSeconds = 0,
            activeLocaleTag = KeyboardLocales.specFor(locale).bcp47Tag,
            engineLabel = honestLabel,
            isMultilingual = activeMultilingual,
            multilingualLabel = activeMultilingualLabel,
            isSystemCloudFallback = !onDevice,
            missingModelNotice = activeMissingModelNotice
        )
        scheduleSystemSpeechTimer(sessionGeneration)
        startSegment(locale, strictLanguageLock && !activeMultilingual)
    }

    private fun scheduleSystemSpeechTimer(generation: Int) {
        mainHandler.postDelayed({
            if (generation == sessionGeneration && sessionActive && !stopRequested && !usingLocalAudioCapture) {
                val secs = ((SystemClock.elapsedRealtime() - systemSpeechStartedAtMs) / 1000L).toInt()
                if (secs != _state.value.elapsedSeconds) {
                    _state.value = _state.value.copy(elapsedSeconds = secs)
                }
                if (secs >= MAX_RECORDING_SECONDS) {
                    finishAndCommit()
                } else {
                    scheduleSystemSpeechTimer(generation)
                }
            }
        }, 1_000L)
    }

    private fun startSegment(locale: String, strictLanguageLock: Boolean) {
        destroyRecognizerLocked()
        val generation = sessionGeneration
        val languageTag = KeyboardLocales.specFor(locale).bcp47Tag
        val localRecognizer = useOfflineAndroidSession
        val sr = runCatching {
            if (localRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            }
        }.getOrElse {
            finishSession()
            showError(mapSpeechError(SpeechRecognizer.ERROR_CLIENT, locale))
            return
        }
        recognizer = sr
        segmentPartial = ""
        segmentSpeechEnded = false

        fun isCurrent() = generation == sessionGeneration && sessionActive && recognizer === sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!isCurrent()) return
                _state.value = _state.value.copy(
                    isListening = !stopRequested,
                    isProcessing = stopRequested,
                    errorMessage = null,
                    activeLocaleTag = languageTag
                )
            }

            override fun onBeginningOfSpeech() {
                if (isCurrent()) {
                    segmentSpeechEnded = false
                    consecutiveSegmentErrors = 0
                }
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isCurrent()) return
                _state.value = _state.value.copy(rmsDb = rmsdB.coerceIn(-2f, 12f))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (!isCurrent()) return
                segmentSpeechEnded = true
                if (stopRequested) {
                    _state.value = _state.value.copy(isListening = false, isProcessing = true)
                }
            }

            override fun onError(error: Int) {
                if (!isCurrent()) return
                val keepGoing = shouldRestartSpeechSegment(
                    stopRequested = stopRequested,
                    error = error,
                    consecutiveErrors = consecutiveSegmentErrors
                )
                if (keepGoing) {
                    appendSegment(segmentPartial)
                    consecutiveSegmentErrors++
                    val backoffMs = when {
                        consecutiveSegmentErrors <= 1 -> 150L
                        consecutiveSegmentErrors == 2 -> 300L
                        else -> 500L
                    }
                    scheduleNextSegment(locale, strictLanguageLock, delayMs = backoffMs)
                    return
                }
                appendSegment(segmentPartial)
                val message = mapSpeechError(error, locale)
                val wasStopping = stopRequested
                val text = accumulated.toString().trim()
                if (text.isNotEmpty()) {
                    commitAccumulated()
                } else {
                    finishSession()
                    _state.value = _state.value.copy(
                        isListening = false,
                        isProcessing = false,
                        errorMessage = if (wasStopping && error in RESTARTABLE_ERRORS) null else message
                    )
                }
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent()) return
                consecutiveSegmentErrors = 0
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                appendSegment(if (best.isNotEmpty()) best else segmentPartial)
                if (stopRequested) {
                    commitAccumulated()
                } else {
                    scheduleNextSegment(locale, strictLanguageLock, delayMs = 40L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent()) return
                consecutiveSegmentErrors = 0
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull().orEmpty()
                if (text.isNotEmpty()) {
                    if (segmentPartial != text) lastPartialChangedAt = SystemClock.elapsedRealtime()
                    segmentPartial = text
                    val joined = joinText(accumulated.toString(), text)
                    val display = if (activeSessionPlan?.twoPassEnabled == true) {
                        partialStabilizer.update(joined)
                    } else {
                        joined
                    }
                    lastPreviewText = display
                    _state.value = _state.value.copy(partialText = display)
                    onPartialTextChanged?.invoke(display)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activeFormatting) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
                putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, true)
            }
            if (localRecognizer) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (strictLanguageLock) putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 20_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 20_000L)
            if (strictLanguageLock) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            }
        }
        try {
            sr.startListening(intent)
        } catch (_: RuntimeException) {
            finishSession()
            showError(mapSpeechError(SpeechRecognizer.ERROR_CLIENT, locale))
        }
    }

    private fun scheduleNextSegment(locale: String, strictLanguageLock: Boolean, delayMs: Long) {
        val generation = sessionGeneration
        destroyRecognizerLocked()
        segmentPartial = ""
        _state.value = _state.value.copy(
            isListening = true,
            isProcessing = false,
            partialText = accumulated.toString().trim()
        )
        mainHandler.postDelayed({
            if (generation == sessionGeneration && sessionActive && !stopRequested) {
                startSegment(locale, strictLanguageLock)
            }
        }, delayMs)
    }

    private fun appendSegment(text: String) {
        val clean = text.trim()
        segmentPartial = ""
        if (clean.isEmpty()) return
        val joined = joinText(accumulated.toString(), clean)
        accumulated.setLength(0)
        accumulated.append(joined)
    }

    private fun joinText(a: String, b: String): String =
        IncrementalWhisper.joinTranscriptSegments(a, b)

    private fun finishSession(clearComposing: Boolean = true) {
        sessionActive = false
        stopRequested = false
        usingLocalAudioCapture = false
        liveFailed = false
        activeLocalModel = null
        activeStreamingModel = null
        activeAudioLlmModel = null
        activeCloud = null
        activeFallbackCloud = null
        activeFallbackLocalModel = null
        activeLive?.close()
        activeLive = null
        activeIncremental?.cancel()
        activeIncremental = null
        activeSherpaStream?.cancel()
        activeSherpaStream = null
        activeSherpaStreamJob?.cancel()
        activeSherpaStreamJob = null
        partialStabilizer.reset()
        mainHandler.removeCallbacksAndMessages(null)
        destroyRecognizerLocked()
        if (clearComposing) {
            onPartialTextChanged?.invoke("")
        }
    }

    private fun commitAccumulated() {
        val text = accumulated.toString().trim()
        accumulated.setLength(0)
        val keepComposingForAtomicReplace = activeSessionPlan?.twoPassEnabled == true && text.isNotEmpty()
        finishSession(clearComposing = !keepComposingForAtomicReplace)
        _state.value = VoiceUiState()
        if (text.isNotEmpty() && text != lastCommittedSnapshot) {
            lastCommittedSnapshot = text
            sttStateMachine.onCommitted()
            onTranscriptReady(text, false)
        }
    }

    fun finishAndCommit() {
        if (!sessionActive || stopRequested) return
        stopRequested = true
        if (usingLocalAudioCapture) sttStateMachine.markBufferRetained()
        sttStateMachine.onStop()
        stopStartedAt = SystemClock.elapsedRealtime()
        val generation = sessionGeneration
        _state.value = _state.value.copy(isListening = false, isPaused = false, isProcessing = true)
        if (usingLocalAudioCapture) {
            val plan = activeSessionPlan
            if (plan != null && plan.twoPassEnabled) {
                transcribeCaptureTwoPass(generation, activeSessionId, plan)
            } else {
                transcribeCapture(generation)
            }
            return
        }

        val sr = recognizer
        if (sr == null) {
            appendSegment(segmentPartial)
            commitAccumulated()
        } else {
            val speechHadEnded = segmentSpeechEnded
            runCatching { sr.stopListening() }
            val waitMs = when {
                segmentPartial.isBlank() -> 2_200L
                speechHadEnded && SystemClock.elapsedRealtime() - lastPartialChangedAt >= 220L -> 650L
                else -> 1_200L
            }
            mainHandler.postDelayed({
                if (generation == sessionGeneration && sessionActive) {
                    appendSegment(segmentPartial)
                    commitAccumulated()
                }
            }, waitMs)
        }
    }

    private fun transcribeCapture(generation: Int) {
        val localModel = activeLocalModel
        val audioLlm = activeAudioLlmModel
        val cloud = activeCloud
        val fallbackCloud = activeFallbackCloud
        val fallbackLocal = activeFallbackLocalModel
        val live = activeLive?.takeUnless { liveFailed }
        val incremental = activeIncremental
        val streamDeferred = activeSherpaStreamJob
        val vocabHint = activeVocabularyHint
        val lang = KeyboardLocales.baseLang(activeLocale)
        val languageHint = if (localModel?.first?.kind == LocalModelKind.SHERPA_CANARY) {
            lang
        } else {
            lang.takeIf { activeStrictLanguage && !activeMultilingual }
        }
        val de = lang == "de"
        _state.value = _state.value.copy(
            processingLabel = when {
                live != null && de -> "Diktat abschließen …"
                live != null -> "Finishing dictation…"
                cloud != null && de -> "Cloud transkribiert …"
                cloud != null -> "Transcribing in the cloud…"
                audioLlm != null && de -> "Audio-KI verarbeitet …"
                audioLlm != null -> "Audio AI transcribing…"
                de -> "Erkenne blitzschnell lokal …"
                else -> "Transcribing locally…"
            }
        )
        transcriptionJob = controllerScope.launch {
            val recording = wavRecorder.stopAndGetResult()
            if (generation != sessionGeneration || !sessionActive) {
                recording?.file?.delete()
                return@launch
            }
            if (recording == null || recording.durationMs < 250L || recording.peakSampleAbs < 35) {
                recording?.file?.delete()
                finishSession()
                showError(
                    if (de) "Keine Sprache erkannt. Sprich nach dem Start."
                    else "No speech detected. Speak after starting."
                )
                return@launch
            }

            var outputFormatted = false
            var keepWavForRetry = false
            var directInsert: DirectTranscription? = null
            val result: Result<String> = try {
                when {
                    live != null -> {
                        val liveRes = live.finish()
                        val liveText = liveRes.getOrNull().orEmpty()
                        if (liveRes.isSuccess && liveText.isNotBlank()) {
                            outputFormatted = live.formatsText
                            liveRes
                        } else if (fallbackCloud != null) {
                            val fcRes = fallbackCloud.transcribe(recording.file, languageHint)
                            if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
                                outputFormatted = fallbackCloud.formatsText
                                fcRes
                            } else if (fallbackLocal != null) {
                                transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                            } else {
                                fcRes
                            }
                        } else if (fallbackLocal != null) {
                            transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                        } else {
                            liveRes
                        }
                    }
                    cloud != null && cloud.isDirectAudioEnabled -> {
                        // Direct-audio 1-hop: INSERT commits through the direct
                        // callback (no second cleanup); edit actions fall back
                        // to the raw transcript so the deterministic local
                        // edit parser handles the intent offline-safely.
                        val directRes = cloud.transcribeDirect(recording.file, languageHint)
                        val direct = directRes.getOrNull()
                        when {
                            direct != null && direct.action == SttAction.INSERT &&
                                direct.text.isNotBlank() -> {
                                directInsert = direct
                                outputFormatted = true
                                Result.success(direct.text)
                            }
                            direct != null && direct.rawTranscript.isNotBlank() -> {
                                Result.success(direct.rawTranscript)
                            }
                            fallbackCloud != null -> {
                                val fcRes = fallbackCloud.transcribe(recording.file, languageHint)
                                if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
                                    outputFormatted = fallbackCloud.formatsText
                                    fcRes
                                } else if (fallbackLocal != null) {
                                    transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                                } else {
                                    fcRes
                                }
                            }
                            fallbackLocal != null -> {
                                transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                            }
                            else -> directRes.map { it.text }
                        }
                    }
                    cloud != null -> {
                        val cloudRes = cloud.transcribe(recording.file, languageHint)
                        if (cloudRes.isSuccess && cloudRes.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = cloud.formatsText
                            cloudRes
                        } else if (fallbackCloud != null) {
                            val fcRes = fallbackCloud.transcribe(recording.file, languageHint)
                            if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
                                outputFormatted = fallbackCloud.formatsText
                                fcRes
                            } else if (fallbackLocal != null) {
                                transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                            } else {
                                fcRes
                            }
                        } else if (fallbackLocal != null) {
                            transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                        } else {
                            cloudRes
                        }
                    }
                    fallbackCloud != null && liveFailed -> {
                        val fcRes = fallbackCloud.transcribe(recording.file, languageHint)
                        if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = fallbackCloud.formatsText
                            fcRes
                        } else if (fallbackLocal != null) {
                            transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                        } else {
                            fcRes
                        }
                    }
                    fallbackLocal != null && liveFailed -> {
                        transcribeLocalWavSafely(recording.file, fallbackLocal, languageHint, vocabHint)
                    }
                    audioLlm != null -> {
                        val audioRes = LocalAudioLlmEngine.transcribeAudio(
                            wavPath = recording.file.absolutePath,
                            modelFile = audioLlm.second,
                            spec = audioLlm.first,
                            mode = activeVoiceMode,
                            languageCode = languageHint,
                            customVocabulary = activeCustomVocabulary,
                            dialectProfile = activeDialectProfile,
                            cursorContext = activeLocalCursorContext,
                            onPartialToken = { streamedPreview ->
                                mainHandler.post {
                                    if (generation == sessionGeneration && sessionActive) {
                                        _state.value = _state.value.copy(partialText = streamedPreview)
                                        onPartialTextChanged?.invoke(streamedPreview)
                                    }
                                }
                            }
                        )
                        val audioText = audioRes.getOrNull().orEmpty()
                        if (audioRes.isSuccess && audioText.isNotBlank()) {
                            outputFormatted = activeVoiceMode != VoiceDictationMode.VERBATIM
                            audioRes
                        } else {
                            val sttFallback = fallbackLocal ?: localModel
                            if (sttFallback != null) {
                                transcribeLocalWavSafely(recording.file, sttFallback, languageHint, vocabHint)
                            } else {
                                audioRes
                            }
                        }
                    }
                    streamDeferred != null && localModel != null -> {
                        val session = runCatching { streamDeferred.await() }.getOrNull()
                        val streamed = session?.let { runCatching { it.finish() }.getOrNull() }.orEmpty()
                        activeSherpaStream = null
                        if (streamed.isNotBlank()) {
                            Result.success(streamed)
                        } else {
                            transcribeLocalWavSafely(recording.file, localModel, languageHint, vocabHint)
                        }
                    }
                    localModel != null -> {
                        val incText = incremental?.finish()
                        if (!incText.isNullOrBlank()) {
                            Result.success(incText)
                        } else {
                            transcribeLocalWavSafely(recording.file, localModel, languageHint, vocabHint)
                        }
                    }
                    else -> Result.failure(IllegalStateException("Missing speech model"))
                }.also { res ->
                    if (res.isFailure && (cloud != null || live != null || fallbackCloud != null)) {
                        keepWavForRetry = true
                    }
                }
            } finally {
                // Keep WAV temporarily only if a cloud request failed so the user can tap Retry.
                // Any dismissal, new session, cancel, or destroy deletes the file immediately.
                if (!keepWavForRetry) {
                    if (cloud != null || live != null || fallbackCloud != null) {
                        runCatching {
                            lastAudioRingBuffer.store(recording.file.readBytes(), "audio/wav")
                        }
                    }
                    recording.file.delete()
                }
            }
            if (generation != sessionGeneration || !sessionActive) {
                if (keepWavForRetry) runCatching { recording.file.delete() }
                return@launch
            }
            finishSession()
            val text = result.getOrNull().orEmpty()
            when {
                result.isFailure && (cloud != null || live != null || fallbackCloud != null) -> {
                    if (recording.file.isFile) {
                        clearPendingRetry()
                        pendingCloudRetry = PendingCloudRetry(
                            wavFile = recording.file,
                            cloud = cloud,
                            fallbackCloud = fallbackCloud,
                            fallbackLocal = fallbackLocal,
                            languageHint = languageHint,
                            vocabHint = vocabHint,
                            locale = activeLocale
                        )
                        showError(
                            message = if (de) "Cloud-Diktat fehlgeschlagen." else "Cloud dictation failed.",
                            canRetry = true
                        )
                    } else {
                        showError(
                            if (de) "Cloud-Diktat fehlgeschlagen. Prüfe Netz und Schlüssel."
                            else "Cloud dictation failed. Check your connection and API key."
                        )
                    }
                }
                result.isFailure -> {
                    showError(
                        if (de) "Offline-Modell fehlgeschlagen. Prüfe den Download."
                        else "Offline model failed. Check the download."
                    )
                }
                text.isBlank() -> showError(
                    if (de) "Keine Sprache erkannt. Versuch es erneut."
                    else "No speech detected. Try again."
                )
                else -> {
                    _state.value = VoiceUiState()
                    sttStateMachine.onCommitted()
                    val direct = directInsert
                    if (direct != null && onDirectAudioReady != null) {
                        onDirectAudioReady.invoke(direct)
                    } else {
                        onTranscriptReady(text, outputFormatted)
                    }
                }
            }
        }
    }

    private fun transcribeCaptureTwoPass(
        generation: Int,
        sessionId: Long,
        plan: VoiceSessionPlan
    ) {
        val finalLocalModel = activeLocalModel
        val streamingModel = activeStreamingModel
        val audioLlm = activeAudioLlmModel
        val cloud = activeCloud
        val fallbackCloud = activeFallbackCloud
        val fallbackLocal = activeFallbackLocalModel ?: finalLocalModel ?: streamingModel
        val live = activeLive?.takeUnless { liveFailed }
        val incremental = activeIncremental
        val streamDeferred = activeSherpaStreamJob
        val vocabHint = activeVocabularyHint
        val lang = KeyboardLocales.baseLang(activeLocale)
        val languageHint = if (finalLocalModel?.first?.kind == LocalModelKind.SHERPA_CANARY) {
            lang
        } else {
            lang.takeIf { activeStrictLanguage && !activeMultilingual }
        }
        val de = lang == "de"
        val isCloudFirst = plan.finalEngine == VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE ||
            plan.finalEngine == VoiceFinalEngine.CLOUD_STT_HTTP

        _state.value = _state.value.copy(
            processingLabel = when {
                isCloudFirst && de -> "Verbessere Transkript …"
                isCloudFirst -> "Refining transcript…"
                plan.finalEngine == VoiceFinalEngine.REUSE_PREVIEW && de -> "Schließe Diktat ab …"
                plan.finalEngine == VoiceFinalEngine.REUSE_PREVIEW -> "Finishing dictation…"
                de -> "Erstelle finales Transkript …"
                else -> "Finalizing transcript…"
            }
        )

        transcriptionJob = controllerScope.launch {
            val recording = wavRecorder.stopAndGetResult()
            if (generation != sessionGeneration || !lifecycleGuard.isCurrent(sessionId) || !sessionActive) {
                recording?.file?.delete()
                return@launch
            }

            // Finish Pass-1 preview handles so we have any fallback preview text and release native streams.
            val streamedSherpa = if (streamDeferred != null) {
                val session = runCatching { streamDeferred.await() }.getOrNull()
                val text = session?.let { runCatching { it.finish() }.getOrNull() }.orEmpty()
                activeSherpaStream = null
                text
            } else ""
            val incrementalPreview = incremental?.finish().orEmpty()
            val livePreview = live?.finish()?.getOrNull().orEmpty()
            val bestPreviewText = listOf(streamedSherpa, livePreview, incrementalPreview, lastPreviewText)
                .firstOrNull { it.isNotBlank() }
                .orEmpty()

            if (recording == null || recording.isTooShort || recording.isSilent) {
                recording?.file?.delete()
                finishSession(clearComposing = true)
                val stopReason = recording?.stopReason ?: lastStopReason
                val msg = when (stopReason) {
                    WavStopReason.AUDIO_FOCUS_LOST ->
                        if (de) "Aufnahme unterbrochen (Audiofokus verloren)." else "Recording interrupted (audio focus lost)."
                    WavStopReason.DEVICE_DISCONNECTED ->
                        if (de) "Mikrofon oder Headset getrennt." else "Microphone or headset disconnected."
                    else ->
                        if (de) "Keine Sprache erkannt. Sprich nach dem Start." else "No speech detected. Speak after starting."
                }
                showError(msg)
                return@launch
            }

            var outputFormatted = false
            var keepWavForRetry = false
            var finalResult: Result<String> = Result.failure(IllegalStateException("No final pass engine succeeded"))
            var usedEngine: VoiceFinalEngine? = null
            val timeoutMs = plan.resourceLimits.maxFinalDecodeTimeoutMs

            try {
                for (candidate in plan.fallbackChain) {
                    if (generation != sessionGeneration || !lifecycleGuard.isCurrent(sessionId) || !sessionActive) {
                        return@launch
                    }
                    val attempt: Result<String> = when (candidate) {
                        VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE -> {
                            val geminiClient = listOfNotNull(cloud, fallbackCloud)
                                .firstOrNull { it.provider == CloudSpeechProvider.GEMINI }
                            if (geminiClient == null) {
                                Result.failure(IllegalStateException("No Gemini cloud dictation client"))
                            } else {
                                val res = withTimeoutOrNull(timeoutMs) {
                                    geminiClient.transcribe(recording.file, languageHint)
                                } ?: Result.failure(IllegalStateException("Gemini final pass timeout"))
                                if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                                    outputFormatted = geminiClient.formatsText
                                    engineFailureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                                } else {
                                    engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                                }
                                res
                            }
                        }
                        VoiceFinalEngine.CLOUD_STT_HTTP -> {
                            val httpClient = listOfNotNull(cloud, fallbackCloud)
                                .firstOrNull { it.provider != CloudSpeechProvider.GEMINI }
                                ?: cloud
                                ?: fallbackCloud
                            if (httpClient == null) {
                                Result.failure(IllegalStateException("No HTTP cloud dictation client"))
                            } else {
                                val res = withTimeoutOrNull(timeoutMs) {
                                    httpClient.transcribe(recording.file, languageHint)
                                } ?: Result.failure(IllegalStateException("Cloud STT timeout"))
                                if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                                    outputFormatted = httpClient.formatsText
                                    engineFailureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_CLOUD_STT)
                                } else {
                                    engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_STT)
                                }
                                res
                            }
                        }
                        VoiceFinalEngine.LOCAL_AUDIO_LLM -> {
                            if (audioLlm == null) {
                                Result.failure(IllegalStateException("No local audio LLM installed"))
                            } else {
                                val res = withTimeoutOrNull(timeoutMs) {
                                    LocalAudioLlmEngine.transcribeAudio(
                                        wavPath = recording.file.absolutePath,
                                        modelFile = audioLlm.second,
                                        spec = audioLlm.first,
                                        mode = activeVoiceMode,
                                        languageCode = languageHint,
                                        customVocabulary = activeCustomVocabulary,
                                        dialectProfile = activeDialectProfile,
                                        cursorContext = activeLocalCursorContext
                                    )
                                } ?: Result.failure(IllegalStateException("Local audio LLM timeout"))
                                if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                                    outputFormatted = activeVoiceMode != VoiceDictationMode.VERBATIM
                                    engineFailureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_LOCAL_AUDIO_LLM)
                                } else {
                                    engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_LOCAL_AUDIO_LLM)
                                }
                                res
                            }
                        }
                        VoiceFinalEngine.LOCAL_OFFLINE_STT -> {
                            val sttModel = finalLocalModel ?: streamingModel
                            if (sttModel == null) {
                                Result.failure(IllegalStateException("No local offline STT installed"))
                            } else {
                                val res = withTimeoutOrNull(timeoutMs) {
                                    transcribeLocalWavSafely(recording.file, sttModel, languageHint, vocabHint)
                                } ?: Result.failure(IllegalStateException("Local offline STT timeout"))
                                if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                                    outputFormatted = false
                                    engineFailureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_LOCAL_OFFLINE)
                                } else {
                                    engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_LOCAL_OFFLINE)
                                }
                                res
                            }
                        }
                        VoiceFinalEngine.REUSE_PREVIEW,
                        VoiceFinalEngine.ANDROID_ON_DEVICE -> {
                            if (bestPreviewText.isNotBlank()) {
                                outputFormatted = live != null && live.formatsText && livePreview.isNotBlank()
                                Result.success(bestPreviewText)
                            } else {
                                Result.failure(IllegalStateException("No preview text to reuse"))
                            }
                        }
                        VoiceFinalEngine.NONE -> Result.failure(IllegalStateException("No final engine"))
                    }

                    if (attempt.isSuccess && attempt.getOrNull().orEmpty().isNotBlank()) {
                        finalResult = attempt
                        usedEngine = candidate
                        break
                    } else {
                        finalResult = attempt
                    }
                }

                if ((finalResult.isFailure || finalResult.getOrNull().isNullOrBlank()) &&
                    (cloud != null || fallbackCloud != null || fallbackLocal != null) &&
                    lifecycleGuard.registerRetryArtifact(sessionId, recording.file)
                ) {
                    keepWavForRetry = true
                }
            } finally {
                if (!keepWavForRetry) {
                    runCatching { recording.file.delete() }
                }
            }

            if (generation != sessionGeneration || !lifecycleGuard.isCurrent(sessionId) || !sessionActive) {
                if (keepWavForRetry) {
                    lifecycleGuard.clearRetryArtifact()
                    runCatching { recording.file.delete() }
                }
                return@launch
            }

            val text = finalResult.getOrNull().orEmpty().trim()
            if (text.isNotEmpty()) {
                Log.i(
                    "TapwingVoice",
                    "Two-pass final succeeded via=${usedEngine?.name} (skipReason=${plan.resourceLimits.skipSecondPassReason ?: "none"})"
                )
                // Keep composing text intact until VoiceSessionCoordinator atomically replaces it.
                finishSession(clearComposing = false)
                _state.value = VoiceUiState()
                sttStateMachine.onCommitted()
                onTranscriptReady(text, outputFormatted)
            } else {
                finishSession(clearComposing = true)
                if (keepWavForRetry && recording.file.isFile) {
                    pendingCloudRetry = PendingCloudRetry(
                        wavFile = recording.file,
                        cloud = cloud,
                        fallbackCloud = fallbackCloud,
                        fallbackLocal = fallbackLocal,
                        languageHint = languageHint,
                        vocabHint = vocabHint,
                        locale = activeLocale,
                        sessionId = sessionId,
                        usesTwoPassArtifact = true
                    )
                    showError(
                        message = if (de) "Diktat fehlgeschlagen. Tippe zum Wiederholen." else "Dictation failed. Tap to retry.",
                        canRetry = true
                    )
                } else {
                    showError(
                        if (de) "Keine Sprache erkannt. Versuch es erneut."
                        else "No speech detected. Try again."
                    )
                }
            }
        }
    }

    private suspend fun transcribeLocalWavSafely(
        wavFile: File,
        localModel: Pair<LocalModelSpec, File>,
        languageHint: String?,
        vocabularyHint: String?
    ): Result<String> {
        val (spec, path) = localModel
        val chunkSecs = if (spec.kind.isSherpa) SHERPA_CHUNK_SECONDS else LOCAL_FALLBACK_CHUNK_SECONDS
        val parts = withContext(Dispatchers.IO) {
            WavChunker.splitIfNeeded(wavFile, maxChunkSeconds = chunkSecs, overlapSeconds = 1)
        }
        val tempParts = parts.filter { it != wavFile }
        return try {
            var stitched = ""
            val hotwords = IncrementalWhisper.parseHotwords(vocabularyHint)
            var lastError: Throwable? = null
            for (part in parts) {
                val prompt = IncrementalWhisper.buildContextPrompt(vocabularyHint, stitched)
                var res = LocalInferenceEngine.transcribeWav(
                    wavPath = part.absolutePath,
                    spec = spec,
                    modelPath = path,
                    languageCode = languageHint,
                    initialPrompt = prompt,
                    hotwords = hotwords
                )
                if (res.isFailure) {
                    res = LocalInferenceEngine.transcribeWav(
                        wavPath = part.absolutePath,
                        spec = spec,
                        modelPath = path,
                        languageCode = languageHint,
                        initialPrompt = prompt,
                        hotwords = hotwords
                    )
                }
                if (res.isFailure) {
                    lastError = res.exceptionOrNull()
                    if (stitched.isBlank()) return res
                    continue
                }
                val seg = res.getOrNull()?.trim().orEmpty()
                if (seg.isNotEmpty()) {
                    stitched = IncrementalWhisper.joinTranscriptSegments(stitched, seg)
                }
            }
            if (stitched.isBlank() && lastError != null) {
                Result.failure(lastError)
            } else {
                Result.success(stitched)
            }
        } finally {
            withContext(Dispatchers.IO) {
                tempParts.forEach { it.delete() }
            }
        }
    }

    fun recordInsertionTiming() {
        if (stopStartedAt == 0L) return
        Log.i("TapwingVoice", "Stop to insert (${activeEngineMode.name}): ${SystemClock.elapsedRealtime() - stopStartedAt} ms")
        stopStartedAt = 0L
    }

    fun cancel(keepRotationResume: Boolean = false) {
        if (keepRotationResume && usingLocalAudioCapture && sessionActive && !stopRequested) {
            return
        }
        stopStartedAt = 0L
        clearPendingRetry()
        sttStateMachine.onCancel()
        lastAudioRingBuffer.clear()
        if (!keepRotationResume) wasListeningBeforeConfigChange = false
        sessionGeneration++
        lifecycleGuard.invalidateActiveSession()
        activeSessionId = 0L
        transcriptionJob?.cancel()
        transcriptionJob = null
        wavRecorder.cancelAndDelete()
        accumulated.setLength(0)
        finishSession(clearComposing = true)
        _state.value = VoiceUiState()
    }

    fun destroy() {
        cancel(keepRotationResume = false)
        wavRecorder.close()
        warmJob?.cancel()
        supportRecognizer?.destroy()
        supportRecognizer = null
        controllerScope.cancel()
    }

    private fun destroyRecognizerLocked() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    private fun mapSpeechError(code: Int, locale: String): String {
        val de = KeyboardLocales.baseLang(locale) == "de"
        return when (code) {
            SpeechRecognizer.ERROR_AUDIO -> if (de) "Mikrofonfehler" else "Audio recording error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                if (de) "Mikrofonberechtigung fehlt" else "Microphone permission required"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                if (de) "Netzwerk-Timeout bei Spracherkennung" else "Speech network timeout"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                if (de) "Android-Sprachpaket fehlt. Prüfe die Spracheinstellungen." else "Android language pack missing. Check language settings."
            SpeechRecognizer.ERROR_NO_MATCH ->
                if (de) "Keine Sprache erkannt" else "No speech matched"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                if (de) "Spracherkennung beschäftigt" else "Speech recognizer busy"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                if (de) "Keine Eingabe gehört" else "No speech input"
            else -> if (de) "Spracherkennung fehlgeschlagen ($code)" else "Speech recognition error ($code)"
        }
    }

    internal enum class CloudModeRoute {
        USE_CLOUD,
        USE_LOCAL_FALLBACK,
        ERROR_OFFLINE_NO_MODEL,
        ERROR_MISSING_KEY
    }

    internal enum class LocalVoiceRoute {
        AUDIO_LLM,
        SHERPA_LOCAL,
        ANDROID_OFFLINE_STRICT,
        BEST_LOCAL,
        SYSTEM_SPEECH,
        ERROR_NO_LOCAL_MODEL
    }

    companion object {
        private const val MAX_RECORDING_SECONDS = 3600
        private const val SHERPA_CHUNK_SECONDS = 16
        private const val LOCAL_FALLBACK_CHUNK_SECONDS = 24
        internal const val MAX_CONSECUTIVE_SPEECH_ERRORS = 5

        fun isOnDeviceSpeechAvailable(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        internal fun shouldRestartSpeechSegment(
            stopRequested: Boolean,
            error: Int,
            consecutiveErrors: Int
        ): Boolean = !stopRequested && error in RESTARTABLE_ERRORS && consecutiveErrors < MAX_CONSECUTIVE_SPEECH_ERRORS

        internal fun resolveCloudModeRoute(
            offlineOnly: Boolean,
            hasCloud: Boolean,
            hasBestLocal: Boolean
        ): CloudModeRoute = when {
            offlineOnly && hasBestLocal -> CloudModeRoute.USE_LOCAL_FALLBACK
            offlineOnly -> CloudModeRoute.ERROR_OFFLINE_NO_MODEL
            hasCloud -> CloudModeRoute.USE_CLOUD
            hasBestLocal -> CloudModeRoute.USE_LOCAL_FALLBACK
            else -> CloudModeRoute.ERROR_MISSING_KEY
        }

        internal fun resolveLocalVoiceRoute(
            engineMode: VoiceEngineMode,
            hasAudioLlm: Boolean,
            hasSherpaMatchingLocale: Boolean,
            hasStrictAndroidOffline: Boolean,
            hasBestLocal: Boolean
        ): LocalVoiceRoute {
            if ((engineMode == VoiceEngineMode.LOCAL_WHISPER || engineMode == VoiceEngineMode.AUTO_LOCAL_FIRST) && hasAudioLlm) {
                return LocalVoiceRoute.AUDIO_LLM
            }
            if (engineMode == VoiceEngineMode.AUTO_LOCAL_FIRST && hasSherpaMatchingLocale) {
                return LocalVoiceRoute.SHERPA_LOCAL
            }
            if (engineMode == VoiceEngineMode.AUTO_LOCAL_FIRST && hasStrictAndroidOffline) {
                return LocalVoiceRoute.ANDROID_OFFLINE_STRICT
            }
            if (engineMode == VoiceEngineMode.LOCAL_WHISPER || engineMode == VoiceEngineMode.AUTO_LOCAL_FIRST) {
                if (hasBestLocal) return LocalVoiceRoute.BEST_LOCAL
                if (engineMode == VoiceEngineMode.LOCAL_WHISPER) return LocalVoiceRoute.ERROR_NO_LOCAL_MODEL
            }
            return LocalVoiceRoute.SYSTEM_SPEECH
        }

        private val RESTARTABLE_ERRORS = setOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        )
    }
}
