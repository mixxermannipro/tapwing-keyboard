// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.IsolatedAiClient
import com.tapwing.keyboard.ai.IsolatedAiFallbackReason
import com.tapwing.keyboard.ai.IsolatedAiOutcome
import com.tapwing.keyboard.ai.LocalAudioLlmEngine
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.stt.DirectTranscription
import com.tapwing.keyboard.stt.SttAction
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal data class SinglePassTranscriptionRequest(
    val wavFile: File,
    val cloud: CloudDictation?,
    val fallbackCloud: CloudDictation?,
    val fallbackLocal: Pair<LocalModelSpec, File>?,
    val localModel: Pair<LocalModelSpec, File>?,
    val audioLlm: Pair<LocalModelSpec, File>?,
    val live: GeminiLiveDictation?,
    val liveFailed: Boolean,
    val hasStreamedSherpa: Boolean,
    val finishStreamedSherpa: suspend () -> String,
    val finishIncremental: suspend () -> String?,
    val languageHint: String?,
    val vocabHint: String?,
    val voiceMode: VoiceDictationMode,
    val customVocabulary: Set<String>,
    val dialectProfile: DialectProfile,
    val cursorContext: String,
    val onAudioLlmPartial: (String) -> Unit
)

internal data class SinglePassTranscriptionOutcome(
    val result: Result<String>,
    val outputFormatted: Boolean,
    val directInsert: DirectTranscription?
)

internal data class TwoPassFinalRequest(
    val wavFile: File,
    val plan: VoiceSessionPlan,
    val cloud: CloudDictation?,
    val fallbackCloud: CloudDictation?,
    val fallbackLocal: Pair<LocalModelSpec, File>?,
    val finalLocalModel: Pair<LocalModelSpec, File>?,
    val streamingModel: Pair<LocalModelSpec, File>?,
    val audioLlm: Pair<LocalModelSpec, File>?,
    val liveFormatsText: Boolean,
    val livePreviewNotBlank: Boolean,
    val bestPreviewText: String,
    val languageHint: String?,
    val vocabHint: String?,
    val voiceMode: VoiceDictationMode,
    val customVocabulary: Set<String>,
    val dialectProfile: DialectProfile,
    val cursorContext: String,
    val failureTracker: VoiceEngineFailureTracker
)

internal data class TwoPassFinalOutcome(
    val result: Result<String>,
    val outputFormatted: Boolean,
    val usedEngine: VoiceFinalEngine?
)

/**
 * Executes single-pass, cloud retry, two-pass finalization, and chunked local WAV transcription.
 */
internal object VoiceCaptureTranscriber {
    private const val SHERPA_CHUNK_SECONDS = 28
    private const val LOCAL_FALLBACK_CHUNK_SECONDS = 28

    @Volatile
    private var isolatedAiClient: IsolatedAiClient? = null

    internal fun attachIsolatedAiClient(client: IsolatedAiClient?) {
        isolatedAiClient = client
    }

    internal fun detachIsolatedAiClient(client: IsolatedAiClient) {
        if (isolatedAiClient === client) {
            isolatedAiClient = null
        }
    }

    private fun formatIsolatedFallback(
        label: String,
        fallback: IsolatedAiOutcome.Fallback
    ): String = when (fallback.reason) {
        IsolatedAiFallbackReason.PROCESS_DIED -> "$label unavailable: isolated AI process died"
        IsolatedAiFallbackReason.SERVICE_UNAVAILABLE -> "$label unavailable: isolated AI service unavailable"
        IsolatedAiFallbackReason.REMOTE_ERROR,
        IsolatedAiFallbackReason.INFERENCE_ERROR ->
            fallback.detail.ifBlank { "$label failed in isolated AI process" }
    }

    /**
     * Returns true when a WAV recording fits inside a single continuous local ASR decode window,
     * avoiding mid-clause chunk splits that cause false sentence breaks or dropped fragments.
     */
    internal fun shouldPreferWholeWavDecode(wavFile: File, spec: LocalModelSpec): Boolean {
        if (!wavFile.isFile) return true
        val maxSec = if (spec.kind.isSherpa) SHERPA_CHUNK_SECONDS else LOCAL_FALLBACK_CHUNK_SECONDS
        val pcmBytes = (wavFile.length() - WavHeaderUtil.HEADER_BYTES).coerceAtLeast(0L)
        return pcmBytes <= maxSec.toLong() * WavHeaderUtil.PCM_BYTES_PER_SECOND
    }

    suspend fun transcribeWithCloudFallbackChain(
        wavFile: File,
        cloud: CloudDictation?,
        fallbackCloud: CloudDictation?,
        fallbackLocal: Pair<LocalModelSpec, File>?,
        languageHint: String?,
        vocabHint: String?
    ): Pair<Result<String>, Boolean> {
        if (cloud != null) {
            val res = cloud.transcribe(wavFile, languageHint)
            if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                return res to cloud.formatsText
            }
            if (fallbackCloud != null) {
                return tryFallbackCloudOrLocal(
                    wavFile, fallbackCloud, fallbackLocal, languageHint, vocabHint
                )
            }
            if (fallbackLocal != null) {
                return transcribeLocalWavSafely(wavFile, fallbackLocal, languageHint, vocabHint) to false
            }
            return res to false
        }
        if (fallbackCloud != null) {
            return tryFallbackCloudOrLocal(wavFile, fallbackCloud, fallbackLocal, languageHint, vocabHint)
        }
        if (fallbackLocal != null) {
            return transcribeLocalWavSafely(wavFile, fallbackLocal, languageHint, vocabHint) to false
        }
        return Result.failure<String>(IllegalStateException("No engine available")) to false
    }

    private suspend fun tryFallbackCloudOrLocal(
        wavFile: File,
        fallbackCloud: CloudDictation,
        fallbackLocal: Pair<LocalModelSpec, File>?,
        languageHint: String?,
        vocabHint: String?
    ): Pair<Result<String>, Boolean> {
        val fcRes = fallbackCloud.transcribe(wavFile, languageHint)
        if (fcRes.isSuccess && fcRes.getOrNull().orEmpty().isNotBlank()) {
            return fcRes to fallbackCloud.formatsText
        }
        if (fallbackLocal != null) {
            return transcribeLocalWavSafely(wavFile, fallbackLocal, languageHint, vocabHint) to false
        }
        return fcRes to false
    }

    suspend fun transcribeSinglePass(
        request: SinglePassTranscriptionRequest
    ): SinglePassTranscriptionOutcome {
        var outputFormatted = false
        var directInsert: DirectTranscription? = null
        val cloud = request.cloud
        val fallbackCloud = request.fallbackCloud
        val fallbackLocal = request.fallbackLocal
        val localModel = request.localModel
        val audioLlm = request.audioLlm
        val live = request.live

        val result: Result<String> = when {
            live != null -> {
                val liveRes = live.finish()
                val liveText = liveRes.getOrNull().orEmpty()
                if (liveRes.isSuccess && liveText.isNotBlank()) {
                    outputFormatted = live.formatsText
                    liveRes
                } else if (fallbackCloud != null) {
                    val (res, fmt) = tryFallbackCloudOrLocal(
                        request.wavFile, fallbackCloud, fallbackLocal, request.languageHint, request.vocabHint
                    )
                    outputFormatted = fmt
                    res
                } else if (fallbackLocal != null) {
                    transcribeLocalWavSafely(request.wavFile, fallbackLocal, request.languageHint, request.vocabHint)
                } else {
                    liveRes
                }
            }
            cloud != null && cloud.isDirectAudioEnabled -> {
                val directRes = cloud.transcribeDirect(request.wavFile, request.languageHint)
                val direct = directRes.getOrNull()
                when {
                    direct != null && direct.text.isNotBlank() -> {
                        directInsert = direct
                        outputFormatted = true
                        Result.success(direct.text)
                    }
                    direct != null && direct.rawTranscript.isNotBlank() -> {
                        Result.success(direct.rawTranscript)
                    }
                    fallbackCloud != null -> {
                        val (res, fmt) = tryFallbackCloudOrLocal(
                            request.wavFile, fallbackCloud, fallbackLocal, request.languageHint, request.vocabHint
                        )
                        outputFormatted = fmt
                        res
                    }
                    fallbackLocal != null -> {
                        transcribeLocalWavSafely(request.wavFile, fallbackLocal, request.languageHint, request.vocabHint)
                    }
                    else -> directRes.map { it.text }
                }
            }
            cloud != null -> {
                val (res, fmt) = transcribeWithCloudFallbackChain(
                    request.wavFile, cloud, fallbackCloud, fallbackLocal, request.languageHint, request.vocabHint
                )
                outputFormatted = fmt
                res
            }
            fallbackCloud != null && request.liveFailed -> {
                val (res, fmt) = tryFallbackCloudOrLocal(
                    request.wavFile, fallbackCloud, fallbackLocal, request.languageHint, request.vocabHint
                )
                outputFormatted = fmt
                res
            }
            fallbackLocal != null && request.liveFailed -> {
                transcribeLocalWavSafely(request.wavFile, fallbackLocal, request.languageHint, request.vocabHint)
            }
            audioLlm != null -> {
                val audioRes = transcribeAudioLlmSafely(
                    wavFile = request.wavFile,
                    audioLlm = audioLlm,
                    voiceMode = request.voiceMode,
                    languageHint = request.languageHint,
                    customVocabulary = request.customVocabulary,
                    dialectProfile = request.dialectProfile,
                    cursorContext = request.cursorContext,
                    onPartialToken = request.onAudioLlmPartial
                )
                val audioText = audioRes.getOrNull().orEmpty()
                if (audioRes.isSuccess && audioText.isNotBlank()) {
                    outputFormatted = request.voiceMode != VoiceDictationMode.VERBATIM
                    audioRes
                } else {
                    val sttFallback = fallbackLocal ?: localModel
                    if (sttFallback != null) {
                        transcribeLocalWavSafely(request.wavFile, sttFallback, request.languageHint, request.vocabHint)
                    } else {
                        audioRes
                    }
                }
            }
            request.hasStreamedSherpa && localModel != null -> {
                val streamed = request.finishStreamedSherpa()
                if (streamed.isNotBlank()) {
                    Result.success(streamed)
                } else {
                    transcribeLocalWavSafely(request.wavFile, localModel, request.languageHint, request.vocabHint)
                }
            }
            localModel != null -> {
                if (shouldPreferWholeWavDecode(request.wavFile, localModel.first)) {
                    transcribeLocalWavSafely(request.wavFile, localModel, request.languageHint, request.vocabHint)
                } else {
                    val incText = request.finishIncremental()
                    if (!incText.isNullOrBlank()) {
                        Result.success(incText)
                    } else {
                        transcribeLocalWavSafely(request.wavFile, localModel, request.languageHint, request.vocabHint)
                    }
                }
            }
            else -> Result.failure(IllegalStateException("Missing speech model"))
        }

        return SinglePassTranscriptionOutcome(
            result = result,
            outputFormatted = outputFormatted,
            directInsert = directInsert
        )
    }

    suspend fun runTwoPassFinalChain(request: TwoPassFinalRequest): TwoPassFinalOutcome {
        var outputFormatted = false
        var finalResult: Result<String> = Result.failure(IllegalStateException("No final pass engine succeeded"))
        var usedEngine: VoiceFinalEngine? = null
        val timeoutMs = request.plan.resourceLimits.maxFinalDecodeTimeoutMs

        for (candidate in request.plan.fallbackChain) {
            val attempt: Result<String> = when (candidate) {
                VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE -> {
                    val geminiClient = listOfNotNull(request.cloud, request.fallbackCloud)
                        .firstOrNull { it.provider == CloudSpeechProvider.GEMINI }
                    if (geminiClient == null) {
                        Result.failure(IllegalStateException("No Gemini cloud dictation client"))
                    } else {
                        val res = withTimeoutOrNull(timeoutMs) {
                            geminiClient.transcribe(request.wavFile, request.languageHint)
                        } ?: Result.failure(IllegalStateException("Gemini final pass timeout"))
                        if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = geminiClient.formatsText
                            request.failureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                        } else {
                            request.failureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
                        }
                        res
                    }
                }
                VoiceFinalEngine.CLOUD_STT_HTTP -> {
                    val httpClient = listOfNotNull(request.cloud, request.fallbackCloud)
                        .firstOrNull { it.provider != CloudSpeechProvider.GEMINI }
                        ?: request.cloud
                        ?: request.fallbackCloud
                    if (httpClient == null) {
                        Result.failure(IllegalStateException("No HTTP cloud dictation client"))
                    } else {
                        val res = withTimeoutOrNull(timeoutMs) {
                            httpClient.transcribe(request.wavFile, request.languageHint)
                        } ?: Result.failure(IllegalStateException("Cloud STT timeout"))
                        if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = httpClient.formatsText
                            request.failureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_CLOUD_STT)
                        } else {
                            request.failureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_STT)
                        }
                        res
                    }
                }
                VoiceFinalEngine.LOCAL_AUDIO_LLM -> {
                    val audioLlm = request.audioLlm
                    if (audioLlm == null) {
                        Result.failure(IllegalStateException("No local audio LLM installed"))
                    } else {
                        val res = withTimeoutOrNull(timeoutMs) {
                            transcribeAudioLlmSafely(
                                wavFile = request.wavFile,
                                audioLlm = audioLlm,
                                voiceMode = request.voiceMode,
                                languageHint = request.languageHint,
                                customVocabulary = request.customVocabulary,
                                dialectProfile = request.dialectProfile,
                                cursorContext = request.cursorContext,
                                onPartialToken = null
                            )
                        } ?: Result.failure(IllegalStateException("Local audio LLM timeout"))
                        if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = request.voiceMode != VoiceDictationMode.VERBATIM
                            request.failureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_LOCAL_AUDIO_LLM)
                        } else {
                            request.failureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_LOCAL_AUDIO_LLM)
                        }
                        res
                    }
                }
                VoiceFinalEngine.LOCAL_OFFLINE_STT -> {
                    val sttModel = request.finalLocalModel ?: request.streamingModel
                    if (sttModel == null) {
                        Result.failure(IllegalStateException("No local offline STT installed"))
                    } else {
                        val res = withTimeoutOrNull(timeoutMs) {
                            transcribeLocalWavSafely(
                                request.wavFile, sttModel, request.languageHint, request.vocabHint
                            )
                        } ?: Result.failure(IllegalStateException("Local offline STT timeout"))
                        if (res.isSuccess && res.getOrNull().orEmpty().isNotBlank()) {
                            outputFormatted = false
                            request.failureTracker.recordSuccess(VoicePipelinePolicy.ENGINE_KEY_LOCAL_OFFLINE)
                        } else {
                            request.failureTracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_LOCAL_OFFLINE)
                        }
                        res
                    }
                }
                VoiceFinalEngine.REUSE_PREVIEW,
                VoiceFinalEngine.ANDROID_ON_DEVICE -> {
                    if (request.bestPreviewText.isNotBlank()) {
                        outputFormatted = request.liveFormatsText && request.livePreviewNotBlank
                        Result.success(request.bestPreviewText)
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

        return TwoPassFinalOutcome(
            result = finalResult,
            outputFormatted = outputFormatted,
            usedEngine = usedEngine
        )
    }

    suspend fun transcribeLocalWavSafely(
        wavFile: File,
        localModel: Pair<LocalModelSpec, File>,
        languageHint: String?,
        vocabularyHint: String?
    ): Result<String> {
        val (spec, path) = localModel
        val chunkSecs = if (spec.kind.isSherpa) SHERPA_CHUNK_SECONDS else LOCAL_FALLBACK_CHUNK_SECONDS
        val parts = withContext(Dispatchers.IO) {
            runCatchingCancellable {
                WavChunker.splitIfNeeded(wavFile, maxChunkSeconds = chunkSecs, overlapSeconds = 1)
            }.getOrElse { listOf(wavFile) }
        }
        val tempParts = parts.filter { it != wavFile }
        return try {
            var stitched = ""
            val hotwords = IncrementalWhisper.parseHotwords(vocabularyHint)
            var lastError: Throwable? = null
            for (part in parts) {
                val prompt = IncrementalWhisper.buildContextPrompt(vocabularyHint, stitched)
                var (res, retryable) = transcribeWavPart(
                    wavFile = part,
                    spec = spec,
                    modelPath = path,
                    languageHint = languageHint,
                    initialPrompt = prompt,
                    hotwords = hotwords
                )
                if (res.isFailure && retryable) {
                    res = transcribeWavPart(
                        wavFile = part,
                        spec = spec,
                        modelPath = path,
                        languageHint = languageHint,
                        initialPrompt = prompt,
                        hotwords = hotwords
                    ).first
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

    private suspend fun transcribeAudioLlmSafely(
        wavFile: File,
        audioLlm: Pair<LocalModelSpec, File>,
        voiceMode: VoiceDictationMode,
        languageHint: String?,
        customVocabulary: Set<String>,
        dialectProfile: DialectProfile,
        cursorContext: String,
        onPartialToken: ((String) -> Unit)?
    ): Result<String> {
        val client = isolatedAiClient
        if (client != null) {
            // IAiInferenceService.transcribeAudioLlm returns the final transcript directly
            // without streaming partial tokens over binder IPC. Never fall back in-process
            // so a :ai OOM kill cannot pull a large Audio-LLM into the IME process.
            return when (
                val outcome = client.transcribeAudioLlm(
                    wavPath = wavFile.absolutePath,
                    modelId = audioLlm.first.id,
                    modelPath = audioLlm.second.absolutePath,
                    voiceModeName = voiceMode.name,
                    languageCode = languageHint,
                    customVocabulary = customVocabulary,
                    dialectProfileName = dialectProfile.name,
                    cursorContext = cursorContext
                )
            ) {
                is IsolatedAiOutcome.Success -> Result.success(outcome.value)
                is IsolatedAiOutcome.Fallback -> Result.failure(
                    IllegalStateException(formatIsolatedFallback("Local audio LLM", outcome))
                )
            }
        }
        return LocalAudioLlmEngine.transcribeAudio(
            wavPath = wavFile.absolutePath,
            modelFile = audioLlm.second,
            spec = audioLlm.first,
            mode = voiceMode,
            languageCode = languageHint,
            customVocabulary = customVocabulary,
            dialectProfile = dialectProfile,
            cursorContext = cursorContext,
            onPartialToken = onPartialToken
        )
    }

    private suspend fun transcribeWavPart(
        wavFile: File,
        spec: LocalModelSpec,
        modelPath: File,
        languageHint: String?,
        initialPrompt: String?,
        hotwords: Set<String>
    ): Pair<Result<String>, Boolean> {
        val client = isolatedAiClient
        if (client != null) {
            // Never fall back in-process when :ai is unavailable or dead; only retry
            // transient inference errors reported by a live :ai process.
            return when (
                val outcome = client.transcribeWav(
                    wavPath = wavFile.absolutePath,
                    modelId = spec.id,
                    modelPath = modelPath.absolutePath,
                    languageCode = languageHint,
                    initialPrompt = initialPrompt,
                    hotwords = hotwords
                )
            ) {
                is IsolatedAiOutcome.Success -> Result.success(outcome.value) to false
                is IsolatedAiOutcome.Fallback -> {
                    val retryable = outcome.reason == IsolatedAiFallbackReason.INFERENCE_ERROR
                    Result.failure<String>(
                        IllegalStateException(formatIsolatedFallback("Local speech model", outcome))
                    ) to retryable
                }
            }
        }
        val res = LocalInferenceEngine.transcribeWav(
            wavPath = wavFile.absolutePath,
            spec = spec,
            modelPath = modelPath,
            languageCode = languageHint,
            initialPrompt = initialPrompt,
            hotwords = hotwords
        )
        return res to res.isFailure
    }
}
