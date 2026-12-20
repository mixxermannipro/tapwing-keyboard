// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.os.Looper
import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.util.runCatchingCancellable
import com.tapwing.keyboard.voice.AudioSignalProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Thread-safe on-device speech recognition engine powered by Sherpa-ONNX (v2.0.3).
 * Supports both ultra-fast offline NeMo models (FastConformer DE PC, Parakeet Ultra 0.6B, Canary 180M Flash)
 * and real-time word-by-word streaming transducers (Kroko Zipformer DE).
 */
object SherpaOnnxEngine {

    private const val TAG = "TapwingSherpa"
    private const val SAMPLE_RATE = 16_000
    private const val IDLE_UNLOAD_MS = 45_000L
    internal const val DEFAULT_HOTWORDS_SCORE = 1.2f
    private val CANARY_LANGS = setOf("de", "en", "fr", "es")

    private val engineMutex = Mutex()
    private val watchdogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingUnload = AtomicBoolean(false)
    private val activeStreamingSessions = AtomicInteger(0)
    private var idleUnloadJob: Job? = null

    @Volatile
    private var loadedOfflineKey: String? = null
    private var offlineRecognizer: OfflineRecognizer? = null

    @Volatile
    private var loadedOnlineKey: String? = null
    private var onlineRecognizer: OnlineRecognizer? = null

    private data class CachedTokenVocab(val tokens: Set<String>, val maxTokenLen: Int)
    private val tokenVocabCache = ConcurrentHashMap<String, CachedTokenVocab>()

    private fun optimalThreads(): Int =
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    private fun scheduleIdleUnload() {
        if (activeStreamingSessions.get() > 0) return
        idleUnloadJob?.cancel()
        idleUnloadJob = watchdogScope.launch {
            delay(IDLE_UNLOAD_MS)
            if (activeStreamingSessions.get() == 0) {
                unloadAll()
            }
        }
    }

    private fun cancelIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
    }

    private fun hasLoadedModel(): Boolean = offlineRecognizer != null || onlineRecognizer != null

    private fun finishOperationLocked() {
        if (pendingUnload.get() && activeStreamingSessions.get() == 0) {
            pendingUnload.set(false)
            releaseOfflineLocked()
            releaseOnlineLocked()
        } else if (hasLoadedModel() && activeStreamingSessions.get() == 0) {
            scheduleIdleUnload()
        }
    }

    internal fun cacheKeyFor(
        spec: LocalModelSpec,
        languageCode: String? = null,
        useBeamHotwords: Boolean = false
    ): String {
        val allowBeam = useBeamHotwords &&
            (spec.kind == LocalModelKind.SHERPA_TRANSDUCER || spec.kind == LocalModelKind.SHERPA_STREAMING)
        return when (spec.kind) {
            LocalModelKind.SHERPA_CANARY -> "${spec.id}:${resolveCanaryLanguage(languageCode)}"
            LocalModelKind.SHERPA_STREAMING,
            LocalModelKind.SHERPA_TRANSDUCER -> if (allowBeam) "${spec.id}:beam" else spec.id
            else -> spec.id
        }
    }

    private suspend fun evictOtherHeavyModelsIfNeeded(
        spec: LocalModelSpec,
        languageCode: String?,
        useBeamHotwords: Boolean = false
    ) {
        val key = cacheKeyFor(spec, languageCode, useBeamHotwords)
        val alreadyLoaded = when (spec.kind) {
            LocalModelKind.SHERPA_STREAMING -> loadedOnlineKey == key && onlineRecognizer != null
            LocalModelKind.SHERPA_TRANSDUCER,
            LocalModelKind.SHERPA_CANARY -> loadedOfflineKey == key && offlineRecognizer != null
            else -> true
        }
        if (alreadyLoaded) return
        val allowCoResidencyWithLlm = spec.kind == LocalModelKind.SHERPA_STREAMING &&
            NativeModelMemoryGuard.canCoexistLightSpeechAndLlm()
        if (!allowCoResidencyWithLlm) {
            LocalLlmEngine.unloadAllBlocking()
        }
        LocalInferenceEngine.unloadWhisperBlocking()
        LocalAudioLlmEngine.unloadAllBlocking()
    }

    suspend fun warmModel(
        spec: LocalModelSpec,
        modelDir: File,
        languageCode: String? = null,
        hotwords: Set<String> = emptySet()
    ): Result<Unit> = withContext(Dispatchers.Default) {
        runCatchingCancellable {
            val useBeamHotwords = if (hotwords.isNotEmpty() &&
                (spec.kind == LocalModelKind.SHERPA_TRANSDUCER || spec.kind == LocalModelKind.SHERPA_STREAMING)
            ) {
                buildHotwordsString(hotwords, File(modelDir, "tokens.txt")).isNotEmpty()
            } else {
                false
            }
            if (spec.kind.isSherpa) {
                NativeModelMemoryGuard.requireSufficientRam(spec)
                evictOtherHeavyModelsIfNeeded(spec, languageCode, useBeamHotwords)
            }
            engineMutex.withLock {
                cancelIdleUnload()
                try {
                    when (spec.kind) {
                        LocalModelKind.SHERPA_STREAMING -> {
                            ensureOnlineLocked(spec, modelDir, useBeamHotwords)
                            Unit
                        }
                        LocalModelKind.SHERPA_TRANSDUCER,
                        LocalModelKind.SHERPA_CANARY -> {
                            ensureOfflineLocked(spec, modelDir, languageCode, useBeamHotwords)
                            Unit
                        }
                        LocalModelKind.WHISPER_STT,
                        LocalModelKind.LOCAL_LLM,
                        LocalModelKind.LOCAL_AUDIO_LLM -> Unit
                    }
                } finally {
                    finishOperationLocked()
                }
            }
        }
    }

    suspend fun transcribeWav(
        wavPath: String,
        spec: LocalModelSpec,
        modelDir: File,
        languageCode: String? = null,
        hotwords: Set<String> = emptySet()
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatchingCancellable {
            val tokensFile = File(modelDir, "tokens.txt")
            val hotwordsStr = if (hotwords.isNotEmpty() &&
                (spec.kind == LocalModelKind.SHERPA_TRANSDUCER || spec.kind == LocalModelKind.SHERPA_STREAMING)
            ) {
                buildHotwordsString(hotwords, tokensFile)
            } else {
                ""
            }
            val useBeamHotwords = hotwordsStr.isNotEmpty()
            if (spec.kind.isSherpa) {
                NativeModelMemoryGuard.requireSufficientRam(spec)
                evictOtherHeavyModelsIfNeeded(spec, languageCode, useBeamHotwords)
            }
            engineMutex.withLock {
                cancelIdleUnload()
                try {
                    require(LocalModelManager.hasValidSherpaInstallation(spec, modelDir)) {
                        "Sherpa model files missing for ${spec.id}"
                    }
                    val parsed = AudioSignalProcessor.readWavToNormalizedFloats(File(wavPath))
                    if (parsed.samples.isEmpty()) return@withLock ""
                    val t0 = System.currentTimeMillis()
                    val text = when (spec.kind) {
                        LocalModelKind.SHERPA_STREAMING -> {
                            val rec = ensureOnlineLocked(spec, modelDir, useBeamHotwords)
                            val stream = createOnlineStreamSafe(rec, hotwordsStr)
                            try {
                                configureStreamingLanguage(spec, stream, languageCode)
                                stream.acceptWaveform(parsed.samples, parsed.sampleRate)
                                stream.acceptWaveform(FloatArray(SAMPLE_RATE / 3), parsed.sampleRate)
                                stream.inputFinished()
                                while (rec.isReady(stream)) {
                                    rec.decode(stream)
                                }
                                rec.getResult(stream).text.trim()
                            } finally {
                                runCatching { stream.release() }
                            }
                        }
                        LocalModelKind.SHERPA_TRANSDUCER,
                        LocalModelKind.SHERPA_CANARY -> {
                            val rec = ensureOfflineLocked(spec, modelDir, languageCode, useBeamHotwords)
                            val stream = createOfflineStreamSafe(rec, hotwordsStr)
                            try {
                                stream.acceptWaveform(parsed.samples, parsed.sampleRate)
                                rec.decode(stream)
                                rec.getResult(stream).text.trim()
                            } finally {
                                runCatching { stream.release() }
                            }
                        }
                        LocalModelKind.WHISPER_STT,
                        LocalModelKind.LOCAL_LLM,
                        LocalModelKind.LOCAL_AUDIO_LLM -> ""
                    }
                    val cleaned = cleanTranscript(text)
                    Log.i(
                        TAG,
                        "Sherpa(${spec.id}) transcribed ${parsed.samples.size} samples in ${System.currentTimeMillis() - t0} ms -> ${cleaned.length} chars (hotwords=${if (useBeamHotwords) "on" else "off"})"
                    )
                    cleaned
                } finally {
                    finishOperationLocked()
                }
            }
        }
    }

    suspend fun createStreamingSession(
        scope: CoroutineScope,
        spec: LocalModelSpec,
        modelDir: File,
        languageCode: String? = null,
        hotwords: Set<String> = emptySet(),
        onPreview: (String) -> Unit
    ): Result<SherpaStreamingSession> = withContext(Dispatchers.Default) {
        runCatchingCancellable {
            require(spec.kind == LocalModelKind.SHERPA_STREAMING) {
                "Model ${spec.id} is not a streaming model"
            }
            val hotwordsStr = if (hotwords.isNotEmpty()) {
                buildHotwordsString(hotwords, File(modelDir, "tokens.txt"))
            } else {
                ""
            }
            val useBeamHotwords = hotwordsStr.isNotEmpty()
            NativeModelMemoryGuard.requireSufficientRam(spec)
            evictOtherHeavyModelsIfNeeded(spec, languageCode, useBeamHotwords)
            engineMutex.withLock {
                cancelIdleUnload()
                val rec = ensureOnlineLocked(spec, modelDir, useBeamHotwords)
                val stream = createOnlineStreamSafe(rec, hotwordsStr)
                configureStreamingLanguage(spec, stream, languageCode)
                activeStreamingSessions.incrementAndGet()
                SherpaStreamingSession(
                    scope = scope,
                    recognizer = rec,
                    stream = stream,
                    onPreview = onPreview
                )
            }
        }
    }

    private fun configureStreamingLanguage(
        spec: LocalModelSpec,
        stream: OnlineStream,
        languageCode: String?
    ) {
        if (spec.streamingModelType.isEmpty()) {
            // Auto-detected streaming architectures such as NVIDIA Nemotron 3.5 accept a stream-level language option.
            val lang = languageCode?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "auto"
            runCatching { stream.setOption("language", lang) }
        }
    }

    private fun matchesModelId(modelId: String): Boolean =
        loadedOfflineKey?.startsWith("$modelId:") == true ||
            loadedOfflineKey == modelId ||
            loadedOnlineKey?.startsWith("$modelId:") == true ||
            loadedOnlineKey == modelId

    fun unloadIfModel(modelId: String) {
        if (!engineMutex.tryLock()) {
            if (matchesModelId(modelId)) {
                pendingUnload.set(true)
            }
            return
        }
        try {
            if (loadedOfflineKey?.startsWith("$modelId:") == true || loadedOfflineKey == modelId) {
                cancelIdleUnload()
                releaseOfflineLocked()
            }
            if (loadedOnlineKey?.startsWith("$modelId:") == true || loadedOnlineKey == modelId) {
                cancelIdleUnload()
                releaseOnlineLocked()
            }
        } finally {
            engineMutex.unlock()
        }
    }

    suspend fun unloadIfModelBlocking(modelId: String) {
        cancelIdleUnload()
        if (matchesModelId(modelId)) {
            pendingUnload.set(true)
        }
        engineMutex.withLock {
            if (loadedOfflineKey?.startsWith("$modelId:") == true || loadedOfflineKey == modelId) {
                releaseOfflineLocked()
            }
            if (loadedOnlineKey?.startsWith("$modelId:") == true || loadedOnlineKey == modelId) {
                releaseOnlineLocked()
            }
            if (!hasLoadedModel()) {
                pendingUnload.set(false)
            }
        }
    }

    fun unloadAll() {
        if (!engineMutex.tryLock()) {
            if (hasLoadedModel()) {
                pendingUnload.set(true)
            }
            return
        }
        try {
            cancelIdleUnload()
            releaseOfflineLocked()
            releaseOnlineLocked()
        } finally {
            engineMutex.unlock()
        }
    }

    suspend fun unloadAllBlocking() {
        cancelIdleUnload()
        if (hasLoadedModel()) {
            pendingUnload.set(true)
        }
        engineMutex.withLock {
            releaseOfflineLocked()
            releaseOnlineLocked()
            pendingUnload.set(false)
        }
    }

    private fun ensureOfflineLocked(
        spec: LocalModelSpec,
        modelDir: File,
        languageCode: String?,
        useBeamHotwords: Boolean = false
    ): OfflineRecognizer {
        ensureOffMainThread()
        val canaryLang = resolveCanaryLanguage(languageCode)
        val allowBeam = useBeamHotwords && spec.kind == LocalModelKind.SHERPA_TRANSDUCER
        val cacheKey = when {
            spec.kind == LocalModelKind.SHERPA_CANARY -> "${spec.id}:$canaryLang"
            allowBeam -> "${spec.id}:beam"
            else -> spec.id
        }
        offlineRecognizer?.let { existing ->
            if (loadedOfflineKey == cacheKey) return existing
        }

        require(LocalModelManager.hasValidSherpaInstallation(spec, modelDir)) {
            "Sherpa model files missing for ${spec.id}"
        }
        val t0 = System.nanoTime()
        releaseOnlineLocked()
        releaseOfflineLocked()

        val threads = optimalThreads()
        val tokensPath = File(modelDir, "tokens.txt").absolutePath
        val bpeVocabPath = File(modelDir, "bpe.vocab").takeIf { it.isFile }?.absolutePath
        val modelConfig = OfflineModelConfig().apply {
            tokens = tokensPath
            numThreads = threads
            debug = false
            provider = "cpu"
            if (bpeVocabPath != null) {
                modelingUnit = "bpe"
                bpeVocab = bpeVocabPath
            }
            when (spec.kind) {
                LocalModelKind.SHERPA_TRANSDUCER -> {
                    transducer = OfflineTransducerModelConfig().apply {
                        encoder = File(modelDir, "encoder.int8.onnx").absolutePath
                        decoder = File(modelDir, "decoder.int8.onnx").absolutePath
                        joiner = File(modelDir, "joiner.int8.onnx").absolutePath
                    }
                    modelType = "nemo_transducer"
                }
                LocalModelKind.SHERPA_CANARY -> {
                    canary = OfflineCanaryModelConfig().apply {
                        encoder = File(modelDir, "encoder.int8.onnx").absolutePath
                        decoder = File(modelDir, "decoder.int8.onnx").absolutePath
                        srcLang = canaryLang
                        tgtLang = canaryLang
                        usePnc = true
                    }
                    modelType = "canary"
                }
                else -> error("Unsupported offline Sherpa kind: ${spec.kind}")
            }
        }

        val config = OfflineRecognizerConfig().apply {
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80)
            this.modelConfig = modelConfig
            if (allowBeam) {
                decodingMethod = "modified_beam_search"
                maxActivePaths = 4
                hotwordsScore = DEFAULT_HOTWORDS_SCORE
            } else {
                decodingMethod = "greedy_search"
            }
        }

        val created = if (allowBeam) {
            runCatching { OfflineRecognizer(assetManager = null, config = config) }
                .getOrElse { ex ->
                    Log.w(TAG, "modified_beam_search failed for ${spec.id}, falling back to greedy_search", ex)
                    config.decodingMethod = "greedy_search"
                    OfflineRecognizer(assetManager = null, config = config)
                }
        } else {
            OfflineRecognizer(assetManager = null, config = config)
        }
        offlineRecognizer = created
        loadedOfflineKey = cacheKey
        Log.i(TAG, "Loaded offline Sherpa model $cacheKey in ${(System.nanoTime() - t0) / 1_000_000} ms (threads=$threads)")
        return created
    }

    private fun ensureOnlineLocked(
        spec: LocalModelSpec,
        modelDir: File,
        useBeamHotwords: Boolean = false
    ): OnlineRecognizer {
        ensureOffMainThread()
        val cacheKey = if (useBeamHotwords) "${spec.id}:beam" else spec.id
        onlineRecognizer?.let { existing ->
            if (loadedOnlineKey == cacheKey) return existing
        }

        require(LocalModelManager.hasValidSherpaInstallation(spec, modelDir)) {
            "Sherpa streaming model files missing for ${spec.id}"
        }
        val t0 = System.nanoTime()
        releaseOfflineLocked()
        releaseOnlineLocked()

        val threads = optimalThreads()
        val encoderName = spec.requiredFiles.firstOrNull { it.startsWith("encoder") && it.endsWith(".onnx") } ?: "encoder.onnx"
        val decoderName = spec.requiredFiles.firstOrNull { it.startsWith("decoder") && it.endsWith(".onnx") } ?: "decoder.onnx"
        val joinerName = spec.requiredFiles.firstOrNull { it.startsWith("joiner") && it.endsWith(".onnx") } ?: "joiner.onnx"
        val bpeVocabPath = File(modelDir, "bpe.vocab").takeIf { it.isFile }?.absolutePath
        val modelConfig = OnlineModelConfig().apply {
            transducer = OnlineTransducerModelConfig().apply {
                encoder = File(modelDir, encoderName).absolutePath
                decoder = File(modelDir, decoderName).absolutePath
                joiner = File(modelDir, joinerName).absolutePath
            }
            tokens = File(modelDir, "tokens.txt").absolutePath
            numThreads = threads
            debug = false
            provider = "cpu"
            modelType = spec.streamingModelType
            if (bpeVocabPath != null) {
                modelingUnit = "bpe"
                bpeVocab = bpeVocabPath
            }
        }

        val config = OnlineRecognizerConfig().apply {
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80)
            this.modelConfig = modelConfig
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 6.0f, 0f),
                rule2 = EndpointRule(true, 4.0f, 0f),
                rule3 = EndpointRule(false, 0f, 45.0f)
            )
            enableEndpoint = true
            if (useBeamHotwords) {
                decodingMethod = "modified_beam_search"
                maxActivePaths = 4
                hotwordsScore = DEFAULT_HOTWORDS_SCORE
            } else {
                decodingMethod = "greedy_search"
            }
        }

        val created = if (useBeamHotwords) {
            runCatching { OnlineRecognizer(assetManager = null, config = config) }
                .getOrElse { ex ->
                    Log.w(TAG, "Streaming modified_beam_search failed for ${spec.id}, falling back to greedy_search", ex)
                    config.decodingMethod = "greedy_search"
                    OnlineRecognizer(assetManager = null, config = config)
                }
        } else {
            OnlineRecognizer(assetManager = null, config = config)
        }
        onlineRecognizer = created
        loadedOnlineKey = cacheKey
        Log.i(TAG, "Loaded streaming Sherpa model $cacheKey in ${(System.nanoTime() - t0) / 1_000_000} ms (threads=$threads)")
        return created
    }

    private fun createOfflineStreamSafe(rec: OfflineRecognizer, hotwordsStr: String) =
        if (hotwordsStr.isNotEmpty()) {
            runCatching { rec.createStream(hotwordsStr) }.getOrElse { rec.createStream() }
        } else {
            rec.createStream()
        }

    private fun createOnlineStreamSafe(rec: OnlineRecognizer, hotwordsStr: String): OnlineStream =
        if (hotwordsStr.isNotEmpty()) {
            runCatching { rec.createStream(hotwordsStr) }.getOrElse { rec.createStream("") }
        } else {
            rec.createStream("")
        }

    /**
     * Converts personal hotwords (names, domain terms, custom dictionary words) into
     * SentencePiece/BPE token lines compatible with Sherpa-ONNX's per-stream hotwords parameter.
     */
    private fun loadTokenVocabCached(tokensFile: File): CachedTokenVocab {
        val cacheKey = "${tokensFile.absolutePath}:${tokensFile.lastModified()}:${tokensFile.length()}"
        tokenVocabCache[cacheKey]?.let { return it }
        val vocab = hashSetOf<String>()
        var maxTokenLen = 1
        tokensFile.forEachLine(Charsets.UTF_8) { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEachLine
            val sym = trimmed.substringBeforeLast(' ', "").trim()
            if (sym.isNotEmpty() && !sym.startsWith("<")) {
                vocab += sym
                if (sym.length > maxTokenLen) maxTokenLen = sym.length
            }
        }
        val entry = CachedTokenVocab(vocab, maxTokenLen)
        if (tokenVocabCache.size >= 8) tokenVocabCache.clear()
        tokenVocabCache[cacheKey] = entry
        return entry
    }

    internal fun buildHotwordsString(
        hotwords: Collection<String>,
        tokensFile: File?,
        maxTerms: Int = 25
    ): String {
        if (hotwords.isEmpty() || tokensFile == null || !tokensFile.isFile) return ""
        val (vocab, maxTokenLen) = loadTokenVocabCached(tokensFile)
        if (vocab.isEmpty()) return ""

        val seenLower = hashSetOf<String>()
        val lines = ArrayList<String>(minOf(maxTerms, hotwords.size))
        for (raw in hotwords) {
            if (lines.size >= maxTerms) break
            val term = raw.trim()
            if (term.length !in 2..36 || term.none { it.isLetter() } || term.any { it == '\n' || it == '\r' || it == ':' }) {
                continue
            }
            if (!seenLower.add(term.lowercase())) continue
            val tokenized = tokenizeForSentencePieceVocab(term, vocab, maxTokenLen)
                ?: tokenizeForSentencePieceVocab(term.lowercase(), vocab, maxTokenLen)
            if (!tokenized.isNullOrEmpty()) {
                lines += tokenized.joinToString(" ")
            }
        }
        return lines.joinToString("\n")
    }

    private fun tokenizeForSentencePieceVocab(
        term: String,
        vocab: Set<String>,
        maxTokenLen: Int
    ): List<String>? {
        val spWord = "\u2581${term.trim().replace(' ', '\u2581')}"
        val pieces = ArrayList<String>()
        var idx = 0
        while (idx < spWord.length) {
            val endLimit = minOf(spWord.length, idx + maxTokenLen)
            var matched: String? = null
            for (end in endLimit downTo (idx + 1)) {
                val sub = spWord.substring(idx, end)
                if (sub in vocab) {
                    matched = sub
                    break
                }
            }
            if (matched == null) return null
            pieces += matched
            idx += matched.length
        }
        return pieces
    }

    private fun ensureOffMainThread() {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "Sherpa-ONNX model loading must execute on a background dispatcher"
        }
    }

    private fun releaseOfflineLocked() {
        val current = offlineRecognizer
        offlineRecognizer = null
        loadedOfflineKey = null
        runCatching { current?.release() }
    }

    private fun releaseOnlineLocked() {
        val current = onlineRecognizer
        onlineRecognizer = null
        loadedOnlineKey = null
        runCatching { current?.release() }
    }

    internal fun resolveCanaryLanguage(languageCode: String?, defaultLanguage: String = Locale.getDefault().language): String {
        val candidate = languageCode ?: defaultLanguage
        val base = KeyboardLocales.baseLang(candidate)
        return if (base in CANARY_LANGS) base else "en"
    }

    internal fun applyEndpointPreview(
        committedSegments: StringBuilder,
        segment: String,
        wasEndpoint: Boolean
    ): String {
        val cleanSegment = segment.trim()
        if (wasEndpoint) {
            if (cleanSegment.isNotEmpty()) {
                if (committedSegments.isNotEmpty()) committedSegments.append(' ')
                committedSegments.append(cleanSegment)
            }
            return committedSegments.toString().trim()
        }
        val base = committedSegments.toString().trim()
        return when {
            base.isEmpty() -> cleanSegment
            cleanSegment.isEmpty() -> base
            else -> "$base $cleanSegment"
        }
    }

    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")

    internal fun cleanTranscript(raw: String): String =
        raw.replace(MULTI_SPACE_REGEX, " ").trim()

    class SherpaStreamingSession internal constructor(
        scope: CoroutineScope,
        private val recognizer: OnlineRecognizer,
        private val stream: OnlineStream,
        private val onPreview: (String) -> Unit
    ) {
        private val pcmQueue = Channel<FloatArray>(capacity = 96)
        private val committedSegments = StringBuilder()

        @Volatile
        private var currentGain: Float = 1.0f

        @Volatile
        private var cancelled: Boolean = false

        @Volatile
        private var released: Boolean = false

        @Volatile
        private var lastEmitted: String = ""

        private val worker: Job = scope.launch(Dispatchers.Default) {
            try {
                for (chunk in pcmQueue) {
                    if (cancelled) break
                    engineMutex.withLock {
                        if (cancelled || released || onlineRecognizer !== recognizer) return@withLock
                        stream.acceptWaveform(chunk, SAMPLE_RATE)
                        while (recognizer.isReady(stream)) {
                            recognizer.decode(stream)
                        }
                        val segment = recognizer.getResult(stream).text.trim()
                        val wasEndpoint = recognizer.isEndpoint(stream)
                        val previewText = applyEndpointPreview(committedSegments, segment, wasEndpoint)
                        if (wasEndpoint) {
                            recognizer.reset(stream)
                        }
                        if (previewText.isNotEmpty() && previewText != lastEmitted) {
                            lastEmitted = previewText
                            onPreview(previewText)
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Normal session cancellation
            } catch (ex: Exception) {
                Log.w(TAG, "Streaming decode interrupted", ex)
            }
        }

        fun offerPcm(pcmBytes: ByteArray, byteCount: Int) {
            if (cancelled || released) return
            val (floats, rawPeak) = AudioSignalProcessor.pcm16BytesToNormalizedFloats(
                pcmBytes = pcmBytes,
                byteCount = byteCount,
                gain = currentGain
            )
            if (floats.isEmpty()) return
            var peakScaled = 0f
            for (s in floats) {
                val a = abs(s)
                if (a > peakScaled) peakScaled = a
            }
            if (peakScaled > 0.001f) {
                currentGain = AudioSignalProcessor.nextStreamingGain(rawPeak, currentGain)
            }
            pcmQueue.trySend(floats)
        }

        suspend fun finish(): String = withContext(Dispatchers.Default) {
            pcmQueue.close()
            worker.join()
            if (cancelled) return@withContext ""
            engineMutex.withLock {
                if (cancelled || released) return@withContext ""
                try {
                    if (onlineRecognizer === recognizer) {
                        // Feed 0.35s silence tail so Zipformer flushes the final word lookahead window.
                        stream.acceptWaveform(FloatArray(SAMPLE_RATE * 35 / 100), SAMPLE_RATE)
                        stream.inputFinished()
                        while (recognizer.isReady(stream)) {
                            recognizer.decode(stream)
                        }
                        val tail = recognizer.getResult(stream).text.trim()
                        if (tail.isNotEmpty()) {
                            if (committedSegments.isNotEmpty()) committedSegments.append(' ')
                            committedSegments.append(tail)
                        }
                    }
                    cleanTranscript(committedSegments.toString())
                } finally {
                    releaseStreamLocked()
                }
            }
        }

        fun cancel() {
            cancelled = true
            pcmQueue.cancel()
            worker.cancel()
            CoroutineScope(Dispatchers.Default).launch {
                runCatching { worker.join() }
                engineMutex.withLock {
                    releaseStreamLocked()
                }
            }
        }

        private fun releaseStreamLocked() {
            if (released) return
            released = true
            runCatching { stream.release() }
            if (activeStreamingSessions.decrementAndGet() <= 0) {
                activeStreamingSessions.set(0)
                finishOperationLocked()
            }
        }
    }
}
