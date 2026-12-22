// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.content.Context
import com.tapwing.keyboard.ai.CloudAiClient
import com.tapwing.keyboard.ai.CloudConsent
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.stt.SttPipelineMode
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal sealed interface ExternalVoiceEngineChoice {
    data class LocalModel(val spec: LocalModelSpec, val modelPath: File) : ExternalVoiceEngineChoice
    data class ConsentedCloud(
        val provider: CloudSpeechProvider,
        val aiProvider: AiProviderType,
        val apiKey: String,
        val consent: CloudConsent
    ) : ExternalVoiceEngineChoice
    data object NoModelAvailable : ExternalVoiceEngineChoice
}

internal class ExternalVoiceNoModelException(
    val blockedByPrivacy: Boolean = false,
    message: String = if (blockedByPrivacy) {
        "Offline-only or private context requires an on-device speech model"
    } else {
        "No offline speech model or consented cloud speech provider is configured"
    }
) : IllegalStateException(message)

internal fun normalizeCustomAudioEndpoint(
    providerType: AiProviderType,
    rawEndpoint: String
): String {
    if (providerType != AiProviderType.OPENAI_COMPATIBLE) return ""
    val endpoint = rawEndpoint.trim().trimEnd('/')
    if (endpoint.isEmpty()) return ""
    val normalized = when {
        endpoint.endsWith("/chat/completions") ->
            endpoint.removeSuffix("/chat/completions") + "/audio/transcriptions"
        endpoint.endsWith("/audio/transcriptions") -> endpoint
        else -> "$endpoint/audio/transcriptions"
    }
    return if (CloudAiClient.isValidHttpUrl(normalized)) normalized else ""
}

internal fun isForceOfflineExternalVoice(
    prefs: TapwingPrefs,
    preferOffline: Boolean,
    isSensitiveEditor: Boolean = false,
    noPersonalizedLearning: Boolean = false
): Boolean = preferOffline ||
    prefs.incognitoMode ||
    isSensitiveEditor ||
    noPersonalizedLearning ||
    prefs.voiceProcessingMode == VoiceProcessingMode.OFFLINE_ONLY ||
    prefs.sttPipelineMode == SttPipelineMode.LOCAL_ONLY

internal fun cleanExternalTranscript(
    raw: String,
    prefs: TapwingPrefs,
    locale: String,
    isSensitiveEditor: Boolean = false,
    noPersonalizedLearning: Boolean = false,
    dictionaryStore: AdaptiveDictionaryStore? = null
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || prefs.voiceMode == VoiceDictationMode.VERBATIM) {
        return trimmed
    }
    val privateSession = isSensitiveEditor || noPersonalizedLearning || prefs.incognitoMode
    val effectiveDictionary = if (privateSession) null else dictionaryStore
    return NaturalVoiceCleaner.clean(
        rawTranscript = trimmed,
        locale = locale,
        removeFillers = prefs.voiceRemoveFillers,
        autoPunctuate = prefs.voiceAutoPunctuate,
        dictionaryStore = effectiveDictionary,
        multilingual = prefs.voiceMultilingualCodeSwitching,
        autoBulletLists = prefs.voiceAutoBulletLists
    ).trim()
}

internal fun normalizeLanguageHint(rawLanguage: String?, fallbackLocale: String): String {
    val cleaned = rawLanguage?.trim().orEmpty().replace('_', '-')
    if (cleaned.isEmpty()) return KeyboardLocales.baseLang(fallbackLocale)
    val base = cleaned.substringBefore('-').lowercase(Locale.ROOT)
    return if (base.length in 2..3 && base.all(Char::isLetter)) {
        base
    } else {
        KeyboardLocales.baseLang(fallbackLocale)
    }
}

internal fun selectExternalVoiceEngine(
    localCandidate: Pair<LocalModelSpec, File>?,
    prefs: TapwingPrefs,
    preferOffline: Boolean,
    apiKeyFor: (AiProviderType) -> String,
    isSensitiveEditor: Boolean = false,
    noPersonalizedLearning: Boolean = false
): ExternalVoiceEngineChoice {
    if (localCandidate != null) {
        return ExternalVoiceEngineChoice.LocalModel(localCandidate.first, localCandidate.second)
    }
    val forceOffline = isForceOfflineExternalVoice(
        prefs = prefs,
        preferOffline = preferOffline,
        isSensitiveEditor = isSensitiveEditor,
        noPersonalizedLearning = noPersonalizedLearning
    )
    if (forceOffline) {
        return ExternalVoiceEngineChoice.NoModelAvailable
    }
    val speechProvider = listOf(prefs.dictationProvider, prefs.aiProvider)
        .distinct()
        .mapNotNull { candidate -> CloudSpeechProvider.from(candidate, prefs.aiCustomEndpoint) }
        .firstOrNull { candidate ->
            val aiProv = candidate.toAiProviderType()
            CloudProviderPolicy.consentOrNull(prefs.consentedCloudProviders, aiProv) != null &&
                apiKeyFor(aiProv).trim().isNotEmpty()
        }
        ?: return ExternalVoiceEngineChoice.NoModelAvailable
    val aiProvider = speechProvider.toAiProviderType()
    val consent = CloudProviderPolicy.consentOrNull(prefs.consentedCloudProviders, aiProvider)
        ?: return ExternalVoiceEngineChoice.NoModelAvailable
    val apiKey = apiKeyFor(aiProvider).trim()
    return ExternalVoiceEngineChoice.ConsentedCloud(
        provider = speechProvider,
        aiProvider = aiProvider,
        apiKey = apiKey,
        consent = consent
    )
}

/**
 * Shared recording + transcription runner used by Tapwing's system-wide voice entrypoints
 * ([TapwingRecognitionService], [TapwingVoiceRecognitionActivity], [TapwingVoiceInputMethodService]).
 * Never delegates back to Android's system SpeechRecognizer to prevent infinite recursion.
 */
internal class ExternalVoiceSessionRunner(
    context: Context
) {
    private val appContext = context.applicationContext
    private val recorderLock = Any()
    private var recorder: WavAudioRecorder? = null
    private val modelManager = com.tapwing.keyboard.ai.LocalModelManager.getInstance(appContext)
    private val prefsRepo = TapwingPreferencesRepository.getInstance(appContext)
    private val keyStorage = SecureKeyStorage.getInstance(appContext)

    @Volatile
    private var lastKnownPrefs: TapwingPrefs? = null

    @Volatile
    private var activeCaptureFile: File? = null

    @Volatile
    private var activeLocale: String = "de"

    @Volatile
    private var activePreferOffline: Boolean = false

    @Volatile
    private var activeSensitiveEditor: Boolean = false

    @Volatile
    private var activeNoPersonalizedLearning: Boolean = false

    private fun requireRecorder(): WavAudioRecorder = synchronized(recorderLock) {
        recorder ?: WavAudioRecorder(appContext).also { recorder = it }
    }

    fun hasReadySpeechEngineSync(
        prefs: TapwingPrefs = lastKnownPrefs ?: TapwingPrefs(),
        preferOffline: Boolean = false,
        isSensitiveEditor: Boolean = false,
        noPersonalizedLearning: Boolean = false
    ): Boolean {
        val localCandidate = modelManager.states.value.entries.firstNotNullOfOrNull { (id, state) ->
            if (state is com.tapwing.keyboard.ai.ModelInstallState.Installed) {
                com.tapwing.keyboard.ai.LocalModelCatalog.findById(id)
                    ?.takeIf { it.kind.isSpeechModel }
                    ?.let { spec -> spec to File(state.filePath) }
            } else {
                null
            }
        }
        return selectExternalVoiceEngine(
            localCandidate = localCandidate,
            prefs = prefs,
            preferOffline = preferOffline,
            apiKeyFor = { provider -> keyStorage.readKey(provider) },
            isSensitiveEditor = isSensitiveEditor,
            noPersonalizedLearning = noPersonalizedLearning
        ) !is ExternalVoiceEngineChoice.NoModelAvailable
    }

    suspend fun startListening(
        languageHint: String?,
        preferOffline: Boolean,
        onReady: () -> Unit,
        onRmsDb: (Float) -> Unit,
        onError: (String) -> Unit,
        isSensitiveEditor: Boolean = false,
        noPersonalizedLearning: Boolean = false
    ): Boolean {
        val prefs = withContext(Dispatchers.IO) { prefsRepo.prefsFlow.first() }
        lastKnownPrefs = prefs
        val resolvedLocale = normalizeLanguageHint(languageHint, prefs.activeLocale)
        val localCandidate = withContext(Dispatchers.IO) {
            modelManager.refreshStates()
            modelManager.bestInstalledSpeechModel(
                preferredId = prefs.selectedWhisperModelId,
                locale = resolvedLocale,
                preferMultilingual = prefs.voiceMultilingualCodeSwitching
            )
        }
        val forceOffline = isForceOfflineExternalVoice(
            prefs = prefs,
            preferOffline = preferOffline,
            isSensitiveEditor = isSensitiveEditor,
            noPersonalizedLearning = noPersonalizedLearning
        )
        val choice = selectExternalVoiceEngine(
            localCandidate = localCandidate,
            prefs = prefs,
            preferOffline = preferOffline,
            apiKeyFor = { provider -> keyStorage.readKey(provider) },
            isSensitiveEditor = isSensitiveEditor,
            noPersonalizedLearning = noPersonalizedLearning
        )
        if (choice is ExternalVoiceEngineChoice.NoModelAvailable) {
            throw ExternalVoiceNoModelException(blockedByPrivacy = forceOffline)
        }

        activeLocale = resolvedLocale
        activePreferOffline = preferOffline
        activeSensitiveEditor = isSensitiveEditor
        activeNoPersonalizedLearning = noPersonalizedLearning

        val dir = File(appContext.cacheDir, "external_voice").apply { mkdirs() }
        val captureFile = File(dir, "capture_${System.currentTimeMillis()}.wav")
        activeCaptureFile = captureFile

        val started = requireRecorder().start(
            outputFile = captureFile,
            onRmsDb = onRmsDb,
            onElapsedSeconds = {},
            onError = onError,
            onReady = onReady,
            skipFinalTrim = false
        )
        if (!started) {
            activeCaptureFile = null
            runCatching { captureFile.delete() }
        }
        return started
    }

    suspend fun stopAndTranscribe(): Result<String> = withContext(Dispatchers.IO) {
        val captureFile = activeCaptureFile
        val isSensitiveEditor = activeSensitiveEditor
        val noPersonalizedLearning = activeNoPersonalizedLearning
        val preferOffline = activePreferOffline
        try {
            val activeRecorder = synchronized(recorderLock) { recorder }
            val recording = activeRecorder?.stopAndGetResult()
            val wavFile = recording?.file ?: captureFile
                ?: return@withContext Result.failure(IllegalStateException("No active voice recording"))
            if (!wavFile.isFile || wavFile.length() <= 44L) {
                return@withContext Result.success("")
            }

            val prefs = prefsRepo.prefsFlow.first()
            lastKnownPrefs = prefs
            val locale = activeLocale
            val localCandidate = modelManager.bestInstalledSpeechModel(
                preferredId = prefs.selectedWhisperModelId,
                locale = locale,
                preferMultilingual = prefs.voiceMultilingualCodeSwitching
            )
            val forceOffline = isForceOfflineExternalVoice(
                prefs = prefs,
                preferOffline = preferOffline,
                isSensitiveEditor = isSensitiveEditor,
                noPersonalizedLearning = noPersonalizedLearning
            )
            val choice = selectExternalVoiceEngine(
                localCandidate = localCandidate,
                prefs = prefs,
                preferOffline = preferOffline,
                apiKeyFor = { provider -> keyStorage.readKey(provider) },
                isSensitiveEditor = isSensitiveEditor,
                noPersonalizedLearning = noPersonalizedLearning
            )

            when (choice) {
                is ExternalVoiceEngineChoice.LocalModel -> {
                    val rawResult = LocalInferenceEngine.transcribeWav(
                        wavPath = wavFile.absolutePath,
                        spec = choice.spec,
                        modelPath = choice.modelPath,
                        languageCode = locale
                    )
                    // Never fall back to cloud if local transcription fails.
                    rawResult.map { raw ->
                        cleanExternalTranscript(
                            raw = raw,
                            prefs = prefs,
                            locale = locale,
                            isSensitiveEditor = isSensitiveEditor,
                            noPersonalizedLearning = noPersonalizedLearning
                        )
                    }
                }
                is ExternalVoiceEngineChoice.ConsentedCloud -> {
                    val rawEndpoint = prefs.aiCustomEndpoint.trim()
                    val customAudioUrl = if (
                        choice.aiProvider == AiProviderType.OPENAI_COMPATIBLE &&
                        rawEndpoint.isNotEmpty()
                    ) {
                        normalizeCustomAudioEndpoint(choice.aiProvider, rawEndpoint).ifEmpty {
                            return@withContext Result.failure(
                                IllegalArgumentException("Invalid custom audio transcription endpoint URL")
                            )
                        }
                    } else {
                        ""
                    }
                    val modelId = when (choice.provider) {
                        CloudSpeechProvider.GEMINI -> CloudDictation.GEMINI_MODEL
                        CloudSpeechProvider.GROQ -> CloudDictation.GROQ_MODEL
                        CloudSpeechProvider.OPENAI -> CloudDictation.OPENAI_MODEL
                    }
                    val cloud = CloudDictation(
                        provider = choice.provider,
                        apiKey = choice.apiKey,
                        natural = prefs.voiceMode != VoiceDictationMode.VERBATIM,
                        removeFillers = prefs.voiceRemoveFillers,
                        autoPunctuate = prefs.voiceAutoPunctuate,
                        model = modelId,
                        autoBulletLists = prefs.voiceAutoBulletLists,
                        consent = choice.consent,
                        concise = prefs.voiceMode == VoiceDictationMode.CONCISE,
                        customAudioUrl = customAudioUrl
                    )
                    cloud.transcribe(wavFile, locale).map { raw ->
                        cleanExternalTranscript(
                            raw = raw,
                            prefs = prefs,
                            locale = locale,
                            isSensitiveEditor = isSensitiveEditor,
                            noPersonalizedLearning = noPersonalizedLearning
                        )
                    }
                }
                is ExternalVoiceEngineChoice.NoModelAvailable -> {
                    Result.failure(ExternalVoiceNoModelException(blockedByPrivacy = forceOffline))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            Result.failure(ex)
        } finally {
            activeCaptureFile = null
            activeSensitiveEditor = false
            activeNoPersonalizedLearning = false
            runCatching { captureFile?.delete() }
        }
    }

    fun cancel() {
        synchronized(recorderLock) {
            recorder?.cancelAndDelete()
        }
        val leftover = activeCaptureFile
        activeCaptureFile = null
        activeSensitiveEditor = false
        activeNoPersonalizedLearning = false
        runCatching { leftover?.delete() }
    }

    fun releaseNativeEngines() {
        val activeRecorder: WavAudioRecorder?
        synchronized(recorderLock) {
            activeRecorder = recorder
            recorder = null
        }
        val leftover = activeCaptureFile
        activeCaptureFile = null
        activeSensitiveEditor = false
        activeNoPersonalizedLearning = false
        activeRecorder?.cancelAndDelete()
        activeRecorder?.close()
        runCatching { leftover?.delete() }
        LocalInferenceEngine.unloadAll()
    }
}
