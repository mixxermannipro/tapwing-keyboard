// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.DirectTranscription
import com.tapwing.keyboard.stt.SttGesture
import com.tapwing.keyboard.stt.SttSessionState
import com.tapwing.keyboard.stt.VoiceSessionStateMachine
import com.tapwing.keyboard.util.runCatchingCancellable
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
    private var activeStrictLanguage = false
    private var activeMultilingual = true
    private var activeMultilingualLabel: String? = null
    private var activeOfflineOnly = false
    private var activeFormatting = true
    private var transcriptionJob: Job? = null
    private var warmJob: Job? = null
    @Volatile
    private var usingLocalAudioCapture: Boolean = false

    private val lifecycleGuard = VoiceSessionLifecycleGuard()

    /** Session state machine (IDLE…ERROR_RETRYABLE), driven by the callbacks below. */
    private val sttStateMachine = VoiceSessionStateMachine()

    fun sttSessionState(): SttSessionState = sttStateMachine.state

    private val partialStabilizer = PartialHypothesisStabilizer()
    private val engineFailureTracker = VoiceEngineFailureTracker()
    private var activeSessionPlan: VoiceSessionPlan? = null
    private var activeMissingModelNotice: MissingLocalModelNotice? = null
    private var activeSessionId: Long = 0L
    private var activeStreamingModel: Pair<LocalModelSpec, File>? = null
    private var lastPreviewText: String = ""
    private var lastStopReason: WavStopReason = WavStopReason.USER_STOP

    private var activeAllowRetryArtifact: Boolean = true

    private data class PendingCloudRetry(
        val wavFile: File,
        val cloud: CloudDictation?,
        val fallbackCloud: CloudDictation?,
        val fallbackLocal: Pair<LocalModelSpec, File>?,
        val languageHint: String?,
        val vocabHint: String?,
        val locale: String,
        val sessionId: Long = 0L
    )
    private var pendingCloudRetry: PendingCloudRetry? = null

    private var lastCommittedSnapshot: String = ""
    @Volatile
    private var sessionActive: Boolean = false
    @Volatile
    private var stopRequested: Boolean = false
    @Volatile
    private var sessionGeneration: Int = 0

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private val systemSpeechRunner = SystemSpeechSessionRunner(
        context = context,
        mainHandler = mainHandler,
        isCurrentGeneration = { gen -> gen == sessionGeneration },
        isSessionActive = { sessionActive },
        isStopRequested = { stopRequested },
        isFormattingEnabled = { activeFormatting },
        onElapsedSeconds = { secs ->
            if (secs != _state.value.elapsedSeconds) {
                _state.value = _state.value.copy(elapsedSeconds = secs)
            }
        },
        onMaxDurationReached = { finishAndCommit() },
        onStateReady = { listening, processing, tag ->
            _state.value = _state.value.copy(
                isListening = listening,
                isProcessing = processing,
                errorMessage = null,
                activeLocaleTag = tag
            )
        },
        onRmsChanged = { rms -> _state.value = _state.value.copy(rmsDb = rms) },
        onEndOfSpeechWhileStopping = {
            _state.value = _state.value.copy(isListening = false, isProcessing = true)
        },
        onPartialJoined = { joined ->
            val display = partialStabilizer.update(joined)
            lastPreviewText = display
            _state.value = _state.value.copy(partialText = display)
            onPartialTextChanged?.invoke(display)
        },
        onSegmentRestartUi = { partial ->
            _state.value = _state.value.copy(
                isListening = true,
                isProcessing = false,
                partialText = partial
            )
        },
        onCommitText = { text -> commitAccumulatedText(text) },
        onFatalSessionError = { wasStopping, restartableError, message ->
            finishSession()
            _state.value = _state.value.copy(
                isListening = false,
                isProcessing = false,
                errorMessage = if (wasStopping && restartableError) null else message
            )
        }
    )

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
        systemSpeechRunner.prepareOfflineSpeech(locale)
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

    fun clearPendingRetryAudio() {
        clearPendingRetry()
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
        val artifact = lifecycleGuard.consumeValidRetryArtifact()
        if (artifact == null || artifact.sessionId != pending.sessionId) {
            runCatching { pending.wavFile.delete() }
            _state.value = _state.value.copy(errorMessage = null, canRetry = false)
            return false
        }
        val retryFile = artifact.wavFile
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
                val (chainResult, fmt) = VoiceCaptureTranscriber.transcribeWithCloudFallbackChain(
                    wavFile = retryFile,
                    cloud = pending.cloud,
                    fallbackCloud = pending.fallbackCloud,
                    fallbackLocal = pending.fallbackLocal,
                    languageHint = pending.languageHint,
                    vocabHint = pending.vocabHint
                )
                outputFormatted = fmt
                chainResult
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
        missingModelNotice: MissingLocalModelNotice? = null,
        gesture: SttGesture = SttGesture.TAP,
        allowRetryArtifact: Boolean = true
    ) {
        if (sessionActive || _state.value.isProcessing) return
        clearPendingRetry()
        sttStateMachine.onStart(gesture)
        activeAllowRetryArtifact = allowRetryArtifact && !offlineOnly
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

        if (!hasAudioPermission()) {
            onNeedAudioPermission()
            return
        }
        val effectivePlan = sessionPlan ?: VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = if (offlineOnly) VoiceProcessingMode.OFFLINE_ONLY else VoiceProcessingMode.AUTOMATIC,
                writingMode = voiceMode,
                legacyEngineMode = engineMode,
                activeLocale = locale,
                multilingualCodeSwitching = multilingual,
                isIncognitoMode = offlineOnly,
                installedModels = VoicePipelinePolicy.resolveInstalledVoiceModels(
                    modelManager = modelManager,
                    locale = locale,
                    preferredSpeechId = whisperModelId,
                    preferredAudioLlmId = audioLlmModel?.first?.id.orEmpty(),
                    preferMultilingual = multilingual
                ),
                androidOnDeviceAvailable = isOnDeviceSpeechAvailable(context),
                androidSystemSpeechAvailable = !offlineOnly && SpeechRecognizer.isRecognitionAvailable(context),
                sessionEngineFailures = engineFailureSnapshot()
            )
        )
        activeSessionPlan = effectivePlan
        startTwoPassSession(
            plan = effectivePlan,
            locale = locale,
            strictLanguageLock = strictLanguageLock,
            cloud = cloud,
            live = live,
            fallbackCloud = fallbackCloud,
            audioLlmModel = audioLlmModel
        )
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
            if (plan.allowSystemSpeechFallback && SpeechRecognizer.isRecognitionAvailable(context)) {
                activeSessionId = lifecycleGuard.beginSession()
                startSystemSpeechSession(locale, strictLanguageLock, onDevice = false)
                return
            }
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

        val liveSession = if (!plan.directAudioEnabled &&
            plan.previewEngine == VoicePreviewEngine.GEMINI_LIVE_STREAM &&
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
                            val hasFallback = activeFallbackCloud != null || activeFallbackLocalModel != null
                            if (hasFallback && !stopRequested) {
                                _state.value = _state.value.copy(
                                    isCloud = activeFallbackCloud != null,
                                    isLocalWhisper = activeFallbackCloud == null && activeFallbackLocalModel != null,
                                    engineLabel = activeFallbackCloud?.let { "Cloud" }
                                        ?: activeFallbackLocalModel?.first?.shortEngineLabel,
                                    processingLabel = null
                                )
                            } else if (!stopRequested) {
                                wavRecorder.cancelAndDelete()
                                finishSession(clearComposing = true)
                                showError(
                                    if (de) "Gemini Live ist nicht erreichbar. Prüfe Netz und Schlüssel."
                                    else "Gemini Live is unavailable. Check your connection and key."
                                )
                            }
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
            silenceAutoStopMs = plan.captureConfig.silenceAutoStopMs,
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
            liveSession != null -> "Gemini Live"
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
        if (!isCloudFinal && !plan.directAudioEnabled) {
            if (finalAudioLlmPair != null && plan.finalEngine == VoiceFinalEngine.LOCAL_AUDIO_LLM) {
                controllerScope.launch {
                    LocalAudioLlmEngine.warmModel(finalAudioLlmPair.second, finalAudioLlmPair.first)
                }
            } else if (finalLocalPair != null && incremental == null && streamingDeferred == null) {
                controllerScope.launch {
                    LocalInferenceEngine.warmSpeechModel(
                        spec = finalLocalPair.first,
                        modelPath = finalLocalPair.second,
                        languageCode = langHint,
                        hotwords = hotwords
                    )
                }
            }
        }
        Log.i("TapwingVoice", "Canonical two-pass plan: ${plan.diagnosticSummary}")
    }

    private fun startSystemSpeechSession(locale: String, strictLanguageLock: Boolean, onDevice: Boolean) {
        sessionGeneration++
        sessionActive = true
        stopRequested = false
        usingLocalAudioCapture = false
        activeLocalModel = null
        activeAudioLlmModel = null
        activeCloud = null
        activeFallbackCloud = null
        activeFallbackLocalModel = null
        lastCommittedSnapshot = ""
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
        systemSpeechRunner.startSession(
            generation = sessionGeneration,
            locale = locale,
            strictLanguageLock = strictLanguageLock && !activeMultilingual,
            onDevice = onDevice
        )
    }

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
        systemSpeechRunner.resetSegmentBuffers()
        if (clearComposing) {
            onPartialTextChanged?.invoke("")
        }
    }

    private fun commitAccumulatedText(rawText: String) {
        val text = rawText.trim()
        val keepComposingForAtomicReplace = text.isNotEmpty()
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
            if (plan != null) {
                transcribeCaptureTwoPass(generation, activeSessionId, plan)
            } else {
                finishSession(clearComposing = true)
                showError(
                    if (KeyboardLocales.baseLang(activeLocale) == "de") "Keine aktive Diktat-Sitzung."
                    else "No active dictation session."
                )
            }
            return
        }
        systemSpeechRunner.finishAndCommit(generation)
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
                val session = runCatchingCancellable { streamDeferred.await() }.getOrNull()
                val text = session?.let { runCatchingCancellable { it.finish() }.getOrNull() }.orEmpty()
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
            var directInsert: DirectTranscription? = null

            try {
                var handledDirect = false
                var chainPlan = plan
                if (plan.directAudioEnabled && cloud != null && cloud.isDirectAudioEnabled) {
                    val directRes = withTimeoutOrNull(plan.resourceLimits.maxFinalDecodeTimeoutMs) {
                        cloud.transcribeDirect(recording.file, languageHint)
                    } ?: Result.failure(IllegalStateException("Gemini direct-audio timeout"))
                    val direct = directRes.getOrNull()
                    when {
                        direct != null && direct.text.isNotBlank() -> {
                            engineFailureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                            directInsert = direct
                            outputFormatted = true
                            finalResult = Result.success(direct.text)
                            usedEngine = VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE
                            handledDirect = true
                        }
                        direct != null && direct.rawTranscript.isNotBlank() -> {
                            engineFailureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                            outputFormatted = false
                            finalResult = Result.success(direct.rawTranscript)
                            usedEngine = VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE
                            handledDirect = true
                        }
                        else -> {
                            engineFailureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                            finalResult = directRes.map { it.text }
                            chainPlan = plan.copy(
                                fallbackChain = plan.fallbackChain.filterNot {
                                    it == VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE
                                }
                            )
                        }
                    }
                }

                if (!handledDirect) {
                    val outcome = VoiceCaptureTranscriber.runTwoPassFinalChain(
                        TwoPassFinalRequest(
                            wavFile = recording.file,
                            plan = chainPlan,
                            cloud = cloud,
                            fallbackCloud = fallbackCloud,
                            fallbackLocal = fallbackLocal,
                            finalLocalModel = finalLocalModel,
                            streamingModel = streamingModel,
                            audioLlm = audioLlm,
                            liveFormatsText = live?.formatsText == true,
                            livePreviewNotBlank = livePreview.isNotBlank(),
                            bestPreviewText = bestPreviewText,
                            languageHint = languageHint,
                            vocabHint = vocabHint,
                            voiceMode = activeVoiceMode,
                            customVocabulary = activeCustomVocabulary,
                            dialectProfile = activeDialectProfile,
                            cursorContext = activeLocalCursorContext,
                            failureTracker = engineFailureTracker
                        )
                    )
                    outputFormatted = outcome.outputFormatted
                    finalResult = outcome.result
                    usedEngine = outcome.usedEngine
                }

                if ((finalResult.isFailure || finalResult.getOrNull().isNullOrBlank()) &&
                    activeAllowRetryArtifact &&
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
                    "Canonical two-pass final succeeded via=${usedEngine?.name} (direct=${directInsert != null}, skipReason=${plan.resourceLimits.skipSecondPassReason ?: "none"})"
                )
                val direct = directInsert
                finishSession(clearComposing = direct != null)
                _state.value = VoiceUiState()
                sttStateMachine.onCommitted()
                if (direct != null && onDirectAudioReady != null) {
                    onDirectAudioReady.invoke(direct)
                } else {
                    onTranscriptReady(text, outputFormatted)
                }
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
                        sessionId = sessionId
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
        if (!keepRotationResume) wasListeningBeforeConfigChange = false
        sessionGeneration++
        lifecycleGuard.invalidateActiveSession()
        activeSessionId = 0L
        transcriptionJob?.cancel()
        transcriptionJob = null
        wavRecorder.cancelAndDelete()
        systemSpeechRunner.resetSegmentBuffers()
        finishSession(clearComposing = true)
        _state.value = VoiceUiState()
    }

    fun destroy() {
        cancel(keepRotationResume = false)
        wavRecorder.close()
        warmJob?.cancel()
        systemSpeechRunner.destroy()
        controllerScope.cancel()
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
        internal const val MAX_CONSECUTIVE_SPEECH_ERRORS =
            SystemSpeechSessionRunner.MAX_CONSECUTIVE_SPEECH_ERRORS

        fun isOnDeviceSpeechAvailable(context: Context): Boolean =
            SystemSpeechSessionRunner.isOnDeviceSpeechAvailable(context)

        internal fun shouldRestartSpeechSegment(
            stopRequested: Boolean,
            error: Int,
            consecutiveErrors: Int
        ): Boolean = SystemSpeechSessionRunner.shouldRestartSpeechSegment(
            stopRequested = stopRequested,
            error = error,
            consecutiveErrors = consecutiveErrors
        )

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
    }
}
