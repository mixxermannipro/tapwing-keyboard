// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.content.Context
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

internal class ExternalVoiceNoModelException :
    IllegalStateException("No offline speech model or consented cloud speech provider is configured")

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
    apiKeyFor: (AiProviderType) -> String
): ExternalVoiceEngineChoice {
    if (localCandidate != null) {
        return ExternalVoiceEngineChoice.LocalModel(localCandidate.first, localCandidate.second)
    }
    if (preferOffline) {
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
    private val recorder = WavAudioRecorder(appContext)
    private val modelManager = com.tapwing.keyboard.ai.LocalModelManager.getInstance(appContext)
    private val prefsRepo = TapwingPreferencesRepository.getInstance(appContext)
    private val keyStorage = SecureKeyStorage.getInstance(appContext)

    @Volatile
    private var activeCaptureFile: File? = null

    @Volatile
    private var activeLocale: String = "de"

    @Volatile
    private var activePreferOffline: Boolean = false

    fun hasReadySpeechEngineSync(preferOffline: Boolean = false): Boolean {
        val modelStates = modelManager.states.value
        val installedAny = modelStates.entries.any { (id, state) ->
            state is com.tapwing.keyboard.ai.ModelInstallState.Installed &&
                com.tapwing.keyboard.ai.LocalModelCatalog.findById(id)?.kind?.isSpeechModel == true
        }
        if (installedAny) return true
        if (preferOffline) return false
        return CloudSpeechProvider.entries.any { provider ->
            keyStorage.readKey(provider.toAiProviderType()).isNotBlank()
        }
    }

    suspend fun startListening(
        languageHint: String?,
        preferOffline: Boolean,
        onReady: () -> Unit,
        onRmsDb: (Float) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        val prefs = withContext(Dispatchers.IO) { prefsRepo.prefsFlow.first() }
        val resolvedLocale = normalizeLanguageHint(languageHint, prefs.activeLocale)
        val localCandidate = withContext(Dispatchers.IO) {
            modelManager.refreshStates()
            modelManager.bestInstalledSpeechModel(
                preferredId = prefs.selectedWhisperModelId,
                locale = resolvedLocale,
                preferMultilingual = prefs.voiceMultilingualCodeSwitching
            )
        }
        val choice = selectExternalVoiceEngine(
            localCandidate = localCandidate,
            prefs = prefs,
            preferOffline = preferOffline,
            apiKeyFor = { provider -> keyStorage.readKey(provider) }
        )
        if (choice is ExternalVoiceEngineChoice.NoModelAvailable) {
            throw ExternalVoiceNoModelException()
        }

        activeLocale = resolvedLocale
        activePreferOffline = preferOffline

        val dir = File(appContext.cacheDir, "external_voice").apply { mkdirs() }
        val captureFile = File(dir, "capture_${System.currentTimeMillis()}.wav")
        activeCaptureFile = captureFile

        val started = recorder.start(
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
        try {
            val recording = recorder.stopAndGetResult()
            val wavFile = recording?.file ?: captureFile
                ?: return@withContext Result.failure(IllegalStateException("No active voice recording"))
            if (!wavFile.isFile || wavFile.length() <= 44L) {
                return@withContext Result.success("")
            }

            val prefs = prefsRepo.prefsFlow.first()
            val locale = activeLocale
            val localCandidate = modelManager.bestInstalledSpeechModel(
                preferredId = prefs.selectedWhisperModelId,
                locale = locale,
                preferMultilingual = prefs.voiceMultilingualCodeSwitching
            )
            val choice = selectExternalVoiceEngine(
                localCandidate = localCandidate,
                prefs = prefs,
                preferOffline = activePreferOffline,
                apiKeyFor = { provider -> keyStorage.readKey(provider) }
            )

            when (choice) {
                is ExternalVoiceEngineChoice.LocalModel -> {
                    val rawResult = LocalInferenceEngine.transcribeWav(
                        wavPath = wavFile.absolutePath,
                        spec = choice.spec,
                        modelPath = choice.modelPath,
                        languageCode = locale
                    )
                    rawResult.map { raw -> cleanTranscript(raw, prefs, locale) }
                }
                is ExternalVoiceEngineChoice.ConsentedCloud -> {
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
                        customAudioUrl = prefs.aiCustomEndpoint.trim()
                    )
                    cloud.transcribe(wavFile, locale).map { raw -> cleanTranscript(raw, prefs, locale) }
                }
                is ExternalVoiceEngineChoice.NoModelAvailable -> {
                    Result.failure(ExternalVoiceNoModelException())
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            Result.failure(ex)
        } finally {
            activeCaptureFile = null
            runCatching { captureFile?.delete() }
        }
    }

    private fun cleanTranscript(raw: String, prefs: TapwingPrefs, locale: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || prefs.voiceMode == VoiceDictationMode.VERBATIM) {
            return trimmed
        }
        return NaturalVoiceCleaner.clean(
            rawTranscript = trimmed,
            locale = locale,
            removeFillers = prefs.voiceRemoveFillers,
            autoPunctuate = prefs.voiceAutoPunctuate,
            dictionaryStore = null,
            multilingual = prefs.voiceMultilingualCodeSwitching,
            autoBulletLists = prefs.voiceAutoBulletLists
        ).trim()
    }

    fun cancel() {
        recorder.cancelAndDelete()
        val leftover = activeCaptureFile
        activeCaptureFile = null
        runCatching { leftover?.delete() }
    }
}
