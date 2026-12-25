// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.util.Log
import com.llamatik.library.platform.WhisperBridge
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Capability of a local speech model when routing Speech-to-Text translation (Issue #351). */
enum class LocalSpeechTranslationCapability {
    /** Single-pass on-device speech-to-English translation (e.g. Whisper `translate=true`). */
    WHISPER_TO_ENGLISH,
    /** On-device ASR transcription paired with a separate text translator (local LLM / Gemini Nano). */
    ASR_PLUS_TEXT_TRANSLATION,
    /** Model cannot transcribe speech for translation. */
    NONE
}

/** Result of the local ASR stage in the Speech-Translation pipeline (Issue #351). */
data class LocalSpeechTranslationOutput(
    val text: String,
    val sourceLanguage: String?,
    val targetLanguage: String,
    val alreadyTranslated: Boolean,
    val capability: LocalSpeechTranslationCapability
)

/**
 * Thread-safe on-device speech inference engine orchestrating:
 * - Sherpa-ONNX v2.0.3 (FastConformer, Kroko Live-Streaming, Parakeet Ultra 0.6B, Canary 180M Flash)
 * - Moonshine v2 ONNX/ORT (via [MoonshineOnnxEngine], reusing Sherpa-ONNX's statically linked ORT)
 * - Llamatik whisper.cpp (GGML Whisper models for universal 99-language fallback)
 */
object LocalInferenceEngine {

    private const val TAG = "TapwingAI"
    private const val IDLE_UNLOAD_MS = 45_000L

    internal fun resolveTranslationCapability(
        spec: LocalModelSpec,
        targetLanguage: String
    ): LocalSpeechTranslationCapability {
        if (!spec.kind.isSpeechModel) return LocalSpeechTranslationCapability.NONE
        val targetBase = normalizeTranslationLanguage(targetLanguage)
        return if (spec.kind == LocalModelKind.WHISPER_STT && targetBase == "en") {
            LocalSpeechTranslationCapability.WHISPER_TO_ENGLISH
        } else {
            LocalSpeechTranslationCapability.ASR_PLUS_TEXT_TRANSLATION
        }
    }

    internal fun normalizeTranslationLanguage(language: String?): String {
        val cleaned = language?.trim()?.lowercase().orEmpty()
        if (cleaned.isEmpty() || cleaned == "auto") return ""
        return KeyboardLocales.baseLang(cleaned)
    }

    /**
     * Runs the on-device speech stage for Speech-to-Text translation (Issue #351).
     * Uses single-pass Whisper translation directly when translating into English with a Whisper
     * model; otherwise returns the local ASR transcript with `alreadyTranslated = false` so the
     * coordinator routes it to an on-device text translator.
     */
    suspend fun transcribeForTranslation(
        wavPath: String,
        spec: LocalModelSpec,
        modelPath: File,
        sourceLanguage: String? = null,
        targetLanguage: String,
        initialPrompt: String? = null,
        hotwords: Set<String> = emptySet()
    ): Result<LocalSpeechTranslationOutput> {
        val capability = resolveTranslationCapability(spec, targetLanguage)
        if (capability == LocalSpeechTranslationCapability.NONE) {
            return Result.failure(IllegalArgumentException("Model ${spec.id} is not a speech model"))
        }
        val directToEnglish = capability == LocalSpeechTranslationCapability.WHISPER_TO_ENGLISH
        return transcribeWav(
            wavPath = wavPath,
            spec = spec,
            modelPath = modelPath,
            languageCode = sourceLanguage,
            initialPrompt = initialPrompt,
            translateToEnglish = directToEnglish,
            hotwords = hotwords
        ).map { text ->
            LocalSpeechTranslationOutput(
                text = text,
                sourceLanguage = normalizeTranslationLanguage(sourceLanguage).ifEmpty { null },
                targetLanguage = normalizeTranslationLanguage(targetLanguage).ifEmpty { targetLanguage.trim().lowercase() },
                alreadyTranslated = directToEnglish,
                capability = capability
            )
        }
    }

    private val whisperController = NativeEngineSlotController(
        slot = NativeModelSlot.WHISPER,
        idleUnloadMs = IDLE_UNLOAD_MS,
        onReleaseNative = { runCatching { WhisperBridge.release() } },
        onEvictOtherSlots = {
            LocalLlmEngine.unloadAllBlocking()
            SherpaOnnxEngine.unloadAllBlocking()
            MoonshineOnnxEngine.unloadAllBlocking()
            LocalAudioLlmEngine.unloadAllBlocking()
        }
    )

    /**
     * Checks runtime layout compatibility and verifies every pinned file of [spec] in [modelDir]
     * via [DownloadIntegrityVerifier] (delegated through [MoonshineOnnxEngine]).
     * Fails closed on unsupported layouts (e.g. 5-graph `.ort` packs), missing/tampered files,
     * or path traversal.
     */
    fun verifyMoonshineModel(
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File,
        runtimeInfo: MoonshineOnnxEngine.MoonshineRuntimeInfo = MoonshineOnnxEngine.runtimeInfo()
    ): Result<MoonshineOnnxEngine.MoonshineCompatibility.Supported> {
        val compatibility = when (val result = MoonshineOnnxEngine.checkCompatibility(spec, runtimeInfo)) {
            is MoonshineOnnxEngine.MoonshineCompatibility.Supported -> result
            is MoonshineOnnxEngine.MoonshineCompatibility.Unsupported ->
                return Result.failure(UnsupportedOperationException(result.reason))
        }
        return MoonshineOnnxEngine.verifyModelFiles(spec, modelDir).map { compatibility }
    }

    /**
     * Lazily warms a verified Moonshine model. Call only on explicit user intent
     * (e.g. microphone press), never from `TapwingInputMethodService`.
     * Compatibility and [DownloadIntegrityVerifier] checks are enforced before native loading.
     */
    suspend fun warmMoonshineModel(
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<Unit> = MoonshineOnnxEngine.warmModel(spec, modelDir)

    /**
     * Transcribes a WAV file with a verified Moonshine model.
     * Compatibility and [DownloadIntegrityVerifier] checks are enforced before native loading.
     */
    suspend fun transcribeMoonshineWav(
        wavPath: String,
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<String> = MoonshineOnnxEngine.transcribeWav(wavPath, spec, modelDir)

    suspend fun transcribeWav(
        wavPath: String,
        spec: LocalModelSpec,
        modelPath: File,
        languageCode: String? = null,
        initialPrompt: String? = null,
        translateToEnglish: Boolean = false,
        hotwords: Set<String> = emptySet()
    ): Result<String> {
        return when {
            spec.kind.isLlm -> Result.failure(IllegalArgumentException("Model ${spec.id} is an LLM, not a speech model"))
            spec.kind.isSherpa -> SherpaOnnxEngine.transcribeWav(
                wavPath = wavPath,
                spec = spec,
                modelDir = modelPath,
                languageCode = languageCode,
                hotwords = hotwords
            )
            else -> transcribeWav(
                wavPath = wavPath,
                modelFile = modelPath,
                languageCode = languageCode,
                initialPrompt = initialPrompt,
                translateToEnglish = translateToEnglish,
                spec = spec
            )
        }
    }

    suspend fun warmSpeechModel(
        spec: LocalModelSpec,
        modelPath: File,
        languageCode: String? = null,
        hotwords: Set<String> = emptySet()
    ): Result<Unit> {
        return when {
            spec.kind.isLlm -> LocalLlmEngine.warmModel(modelPath, spec)
            spec.kind.isAudioLlm -> LocalAudioLlmEngine.warmModel(modelPath, spec)
            spec.kind.isSherpa -> SherpaOnnxEngine.warmModel(spec, modelPath, languageCode, hotwords)
            else -> warmWhisper(modelPath, spec)
        }
    }

    suspend fun transcribeWav(
        wavPath: String,
        modelFile: File,
        languageCode: String? = null,
        initialPrompt: String? = null,
        translateToEnglish: Boolean = false,
        spec: LocalModelSpec? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            if (!modelFile.isFile) error("Whisper model file missing")
            val wav = File(wavPath)
            if (!wav.isFile || wav.length() <= 44L) error("Audio capture is empty")
            whisperController.withLoadedModel(
                modelId = modelFile.absolutePath,
                spec = spec,
                loadNative = { loadWhisperLocked(modelFile) },
                block = {
                    val tRun = System.currentTimeMillis()
                    val langArg = languageCode?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
                    val raw = if (translateToEnglish) {
                        val json = WhisperBridge.transcribeWavSegments(
                            wavPath = wavPath,
                            language = langArg,
                            initialPrompt = initialPrompt,
                            translate = true,
                            diarize = false
                        )
                        extractSegmentsText(json)
                    } else {
                        WhisperBridge.transcribeWav(
                            wavPath = wavPath,
                            language = langArg,
                            initialPrompt = initialPrompt
                        )
                    }
                    val cleaned = cleanWhisperArtifacts(raw)
                    Log.i(
                        TAG,
                        "Whisper transcribe took ${System.currentTimeMillis() - tRun} ms " +
                            "(wav=${wav.length()}B, chars=${cleaned.length})"
                    )
                    cleaned
                }
            )
        }
    }

    suspend fun warmWhisper(modelFile: File, spec: LocalModelSpec? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            whisperController.withLoadedModel(
                modelId = modelFile.absolutePath,
                spec = spec,
                loadNative = { loadWhisperLocked(modelFile) },
                block = {}
            )
        }
    }

    private fun loadWhisperLocked(modelFile: File) {
        check(modelFile.isFile) { "Whisper model file missing" }
        val start = System.nanoTime()
        check(WhisperBridge.initModel(modelFile.absolutePath)) { "Could not load the speech model" }
        Log.i(TAG, "Whisper model loaded in ${(System.nanoTime() - start) / 1_000_000} ms")
    }

    fun unloadWhisper() {
        whisperController.unloadAllNonBlocking()
    }

    suspend fun unloadWhisperBlocking() {
        whisperController.unloadAllBlocking()
    }

    fun unloadIfModel(path: String) {
        whisperController.unloadIfModelNonBlocking(path)
    }

    suspend fun unloadIfModelBlocking(path: String) {
        whisperController.unloadIfModelBlocking(path)
    }

    fun unloadAll() {
        unloadWhisper()
        SherpaOnnxEngine.unloadAll()
        MoonshineOnnxEngine.unloadAll()
        LocalLlmEngine.unloadAll()
        LocalAudioLlmEngine.unloadAll()
        GeminiNanoClient.closePersistentClient()
    }

    suspend fun unloadAllBlocking() {
        unloadWhisperBlocking()
        SherpaOnnxEngine.unloadAllBlocking()
        MoonshineOnnxEngine.unloadAllBlocking()
        LocalLlmEngine.unloadAllBlocking()
        LocalAudioLlmEngine.unloadAllBlocking()
        GeminiNanoClient.closePersistentClient()
    }

    private fun extractSegmentsText(jsonRaw: String): String {
        return runCatching {
            val obj = org.json.JSONObject(jsonRaw)
            val arr = obj.optJSONArray("segments") ?: return jsonRaw
            buildString {
                for (i in 0 until arr.length()) {
                    val seg = arr.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                    if (seg.isNotEmpty()) {
                        if (isNotEmpty()) append(' ')
                        append(seg)
                    }
                }
            }
        }.getOrDefault(jsonRaw)
    }

    private val BRACKET_ARTIFACT_REGEX = Regex(
        """\[(?:BLANK_AUDIO|SILENCE|MUSIC|APPLAUSE|LAUGHTER|INAUDIBLE|NOISE|MUSIK|STILLE|LACHEN|APPLAUS|GERÄUSCH|STÖHNT)[^\]]*]""",
        RegexOption.IGNORE_CASE
    )
    private val PAREN_ARTIFACT_REGEX = Regex(
        """\((?:Musik|Music|Silence|Stille|Lachen|Laughter|Applaus|Applause|Stöhnt|Groaning|Sighs|Seufzt|Noise|Geräusche?)\)""",
        RegexOption.IGNORE_CASE
    )
    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")
    private val STOCK_CAPTION_REGEX = Regex(
        """(?:Untertitel\s+der\s+Amara\.org-Community|Vielen\s+Dank\s+für(?:'s|s)?\s+Zuschauen|Thanks?\s+for\s+watching)[.!?]*""",
        RegexOption.IGNORE_CASE
    )

    internal fun cleanWhisperArtifacts(raw: String): String {
        var cleaned = raw
            .replace(BRACKET_ARTIFACT_REGEX, "")
            .replace(PAREN_ARTIFACT_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        if (cleaned.all { !it.isLetterOrDigit() } || STOCK_CAPTION_REGEX.matches(cleaned)) cleaned = ""
        return cleaned
    }
}
