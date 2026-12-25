// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.VersionInfo
import com.tapwing.keyboard.util.runCatchingCancellable
import com.tapwing.keyboard.voice.AudioSignalProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * On-device Moonshine ASR engine reusing Sherpa-ONNX's statically linked ONNX Runtime
 * (`sherpa-onnx-static-link-onnxruntime:2.0.3`, embedded ORT `1.28.2`, zero extra `.so` libraries).
 *
 * ## ORT & Layout Compatibility Note (verified against `sherpa-onnx` 2.0.3 AAR)
 * - `libsherpa-onnx-jni.so` compiles in ORT flatbuffer loading (`LoadFromOrtFormat`) and reports
 *   the linked ORT version via [VersionInfo.onnxruntimeVersion].
 * - However, `sherpa-onnx` 2.0.3 does **not** expose raw `ai.onnxruntime.*` Java/JNI session APIs
 *   and provides **only** [OfflineMoonshineModelConfig] (no `OnlineMoonshineModelConfig`).
 * - Sherpa's Moonshine v2 native implementation (`offline-moonshine-model-v2.cc`) requires the
 *   **2-graph** layout (`encoder` + `merged_decoder` + `tokens.txt`, `decodingMethod = "greedy_search"`).
 * - Official `moonshine-ai/moonshine-voice-assets` (`quantized_26_11_07`) packs pinned in
 *   [LocalModelCatalog.moonshineModels] use the **5-graph** incremental streaming `.ort` layout
 *   (`frontend.model.ort`, `frontend.weights.ort`, `encoder.ort`, `adapter.ort`, `cross_kv.ort`,
 *   `decoder_kv.ort`, `streaming_config.json`, `tokenizer.bin`). Those packs are explicitly reported
 *   as [MoonshineCompatibility.Unsupported] until either a 5-graph ORT runner is added or models
 *   are supplied in Sherpa's 2-graph layout.
 * - Sliding-window streaming here bounds audio to [MoonshineWindowConfig.maxWindowMs] (no 30 s
 *   zero-padding), but re-decodes the bounded window via the offline recognizer interface rather
 *   than incremental KV-cache reuse; true 50–107 ms incremental end-of-speech latency requires the
 *   5-graph runner.
 *
 * ## Lifecycle & Privacy
 * - Strictly lazy loading: warms only on explicit [loadModel] / [warmModel] (e.g. microphone press),
 *   never from `TapwingInputMethodService`.
 * - Immediate unload via [unload] / [unloadAll] / [close] (also triggered automatically by
 *   [SherpaOnnxEngine.unloadAll] on `ACTION_SCREEN_OFF` and `ON_STOP`).
 * - Every file in [LocalModelCatalog.MoonshineModelSpec.files] is verified with
 *   [DownloadIntegrityVerifier] before native loading. Zero network calls, zero telemetry.
 */
object MoonshineOnnxEngine : Closeable {

    const val SAMPLE_RATE: Int = 16_000
    internal const val IDLE_UNLOAD_MS: Long = 45_000L
    private const val TAG = "TapwingMoonshine"

    private val defaultWatchdogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val defaultEngine = MoonshineEngineInstance(
        adapter = SherpaMoonshineRuntimeAdapter,
        watchdogScope = defaultWatchdogScope,
        idleUnloadMs = IDLE_UNLOAD_MS,
        onEvictOtherSlots = {
            SherpaOnnxEngine.unloadSherpaSlotsBlocking()
            if (!NativeModelMemoryGuard.canCoexistLightSpeechAndLlm()) {
                LocalLlmEngine.unloadAllBlocking()
            }
            LocalInferenceEngine.unloadWhisperBlocking()
            LocalAudioLlmEngine.unloadAllBlocking()
        }
    )

    val loadedModelId: String?
        get() = defaultEngine.loadedModelId

    val activeSessionCount: Int
        get() = defaultEngine.activeSessionCount

    fun runtimeInfo(): MoonshineRuntimeInfo = defaultEngine.runtimeInfo()

    fun checkCompatibility(
        spec: LocalModelCatalog.MoonshineModelSpec,
        runtimeInfo: MoonshineRuntimeInfo = defaultEngine.runtimeInfo()
    ): MoonshineCompatibility = assessCompatibility(spec, runtimeInfo)

    fun verifyModelFiles(
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<Unit> = verifyPinnedFiles(spec, modelDir)

    suspend fun loadModel(
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<Unit> = defaultEngine.loadModel(spec, modelDir)

    suspend fun warmModel(
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<Unit> = loadModel(spec, modelDir)

    suspend fun transcribeWav(
        wavPath: String,
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<String> = defaultEngine.transcribeWav(wavPath, spec, modelDir)

    suspend fun createStreamingSession(
        scope: CoroutineScope,
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File,
        windowConfig: MoonshineWindowConfig = MoonshineWindowConfig(),
        onPreview: (String) -> Unit
    ): Result<MoonshineStreamingSession> =
        defaultEngine.createStreamingSession(scope, spec, modelDir, windowConfig, onPreview)

    fun unloadIfModel(modelId: String) {
        defaultEngine.unloadIfModel(modelId)
    }

    suspend fun unloadIfModelBlocking(modelId: String) {
        defaultEngine.unloadIfModelBlocking(modelId)
    }

    fun unload() {
        defaultEngine.unloadAll()
    }

    fun unloadAll() {
        defaultEngine.unloadAll()
    }

    suspend fun unloadAllBlocking() {
        defaultEngine.unloadAllBlocking()
    }

    override fun close() {
        unloadAll()
    }

    /**
     * Model layout classification distinguishing Sherpa-ONNX 2.0.3's 2-graph offline Moonshine v2
     * format from `moonshine-ai/moonshine-voice-assets`' 5-graph incremental streaming `.ort` layout.
     */
    enum class MoonshineModelLayout {
        SHERPA_V2_MERGED_GRAPH,
        MOONSHINE_VOICE_FIVE_GRAPH_ORT,
        UNSUPPORTED
    }

    data class MoonshineRuntimeInfo(
        val sherpaVersion: String,
        val onnxRuntimeVersion: String,
        val hasDirectOrtJavaApi: Boolean = false,
        val hasOrtFlatbufferLoader: Boolean = true,
        val supportsTwoGraphSherpaMoonshineV2: Boolean = true,
        val supportsFiveGraphMoonshineVoiceAssets: Boolean = false
    )

    sealed class MoonshineCompatibility {
        data class Supported(
            val layout: MoonshineModelLayout,
            val encoderFile: String,
            val mergedDecoderFile: String,
            val tokensFile: String,
            val ortVersion: String
        ) : MoonshineCompatibility()

        data class Unsupported(
            val layout: MoonshineModelLayout,
            val reason: String,
            val ortVersion: String
        ) : MoonshineCompatibility()
    }

    data class MoonshineWindowConfig(
        val sampleRate: Int = SAMPLE_RATE,
        val maxWindowMs: Int = 6_000,
        val stepMs: Int = 500,
        val minSpeechMs: Int = 200,
        val endOfSpeechTailMs: Int = 120
    ) {
        init {
            require(sampleRate > 0) { "sampleRate must be positive" }
            require(maxWindowMs > 0) { "maxWindowMs must be positive" }
            require(stepMs > 0) { "stepMs must be positive" }
            require(minSpeechMs >= 0) { "minSpeechMs must be non-negative" }
            require(endOfSpeechTailMs >= 0) { "endOfSpeechTailMs must be non-negative" }
        }

        val maxWindowSamples: Int
            get() = (sampleRate.toLong() * maxWindowMs / 1000L).toInt().coerceAtLeast(1)

        val stepSamples: Int
            get() = (sampleRate.toLong() * stepMs / 1000L).toInt().coerceAtLeast(1)

        val minSpeechSamples: Int
            get() = (sampleRate.toLong() * minSpeechMs / 1000L).toInt().coerceAtLeast(0)

        val endOfSpeechTailSamples: Int
            get() = (sampleRate.toLong() * endOfSpeechTailMs / 1000L).toInt().coerceAtLeast(0)
    }

    interface MoonshineRecognizerHandle {
        fun decode(samples: FloatArray, sampleRate: Int): String
        fun release()
    }

    interface MoonshineRuntimeAdapter {
        fun runtimeInfo(): MoonshineRuntimeInfo
        fun load(
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File,
            compatibility: MoonshineCompatibility.Supported,
            threads: Int
        ): MoonshineRecognizerHandle
    }

    private val FIVE_GRAPH_MARKER_FILES = setOf(
        "frontend.model.ort",
        "frontend.weights.ort",
        "adapter.ort",
        "cross_kv.ort",
        "decoder_kv.ort",
        "streaming_config.json",
        "tokenizer.bin"
    )

    internal fun assessCompatibility(
        spec: LocalModelCatalog.MoonshineModelSpec,
        runtimeInfo: MoonshineRuntimeInfo
    ): MoonshineCompatibility {
        val fileNames = spec.files.map { it.fileName }
        val fileNameSet = fileNames.toSet()

        if (FIVE_GRAPH_MARKER_FILES.any { it in fileNameSet }) {
            return if (runtimeInfo.supportsFiveGraphMoonshineVoiceAssets) {
                val encoderFile = fileNames.firstOrNull { it == "encoder.ort" || it == "encoder.onnx" } ?: "encoder.ort"
                val decoderFile = fileNames.firstOrNull { it == "decoder_kv.ort" || it == "decoder_kv.onnx" } ?: "decoder_kv.ort"
                val tokenizerFile = fileNames.firstOrNull { it == "tokenizer.bin" } ?: "tokenizer.bin"
                MoonshineCompatibility.Supported(
                    layout = MoonshineModelLayout.MOONSHINE_VOICE_FIVE_GRAPH_ORT,
                    encoderFile = encoderFile,
                    mergedDecoderFile = decoderFile,
                    tokensFile = tokenizerFile,
                    ortVersion = runtimeInfo.onnxRuntimeVersion
                )
            } else {
                MoonshineCompatibility.Unsupported(
                    layout = MoonshineModelLayout.MOONSHINE_VOICE_FIVE_GRAPH_ORT,
                    reason = "Model ${spec.id} uses moonshine-voice-assets 5-graph incremental streaming .ort files " +
                        "(frontend/encoder/adapter/cross_kv/decoder_kv + streaming_config.json + tokenizer.bin). " +
                        "Bundled sherpa-onnx ${runtimeInfo.sherpaVersion} (linked ORT ${runtimeInfo.onnxRuntimeVersion}) " +
                        "only exposes OfflineMoonshineModelConfig (2-graph encoder + merged_decoder + tokens.txt) and " +
                        "does not expose raw OrtSession Java APIs.",
                    ortVersion = runtimeInfo.onnxRuntimeVersion
                )
            }
        }

        val encoderFile = fileNames.firstOrNull { name ->
            !name.startsWith("frontend.") &&
                name.startsWith("encoder") &&
                (name.endsWith(".ort") || name.endsWith(".onnx"))
        }
        val mergedDecoderFile = fileNames.firstOrNull { name ->
            (name.startsWith("merged_decoder") || name.startsWith("decoder_model_merged")) &&
                (name.endsWith(".ort") || name.endsWith(".onnx"))
        }
        val tokensFile = fileNames.firstOrNull { it == "tokens.txt" }

        if (encoderFile == null || mergedDecoderFile == null || tokensFile == null) {
            return MoonshineCompatibility.Unsupported(
                layout = MoonshineModelLayout.UNSUPPORTED,
                reason = "Model ${spec.id} is missing required Sherpa Moonshine v2 files " +
                    "(encoder.{ort,onnx}, merged_decoder.{ort,onnx}, tokens.txt).",
                ortVersion = runtimeInfo.onnxRuntimeVersion
            )
        }

        if (!runtimeInfo.supportsTwoGraphSherpaMoonshineV2) {
            return MoonshineCompatibility.Unsupported(
                layout = MoonshineModelLayout.SHERPA_V2_MERGED_GRAPH,
                reason = "Runtime sherpa-onnx ${runtimeInfo.sherpaVersion} does not support 2-graph Moonshine v2.",
                ortVersion = runtimeInfo.onnxRuntimeVersion
            )
        }

        val usesOrtFlatbuffer = encoderFile.endsWith(".ort") || mergedDecoderFile.endsWith(".ort")
        if (usesOrtFlatbuffer && !runtimeInfo.hasOrtFlatbufferLoader) {
            return MoonshineCompatibility.Unsupported(
                layout = MoonshineModelLayout.SHERPA_V2_MERGED_GRAPH,
                reason = "Linked ONNX Runtime ${runtimeInfo.onnxRuntimeVersion} does not include .ort flatbuffer loading.",
                ortVersion = runtimeInfo.onnxRuntimeVersion
            )
        }

        return MoonshineCompatibility.Supported(
            layout = MoonshineModelLayout.SHERPA_V2_MERGED_GRAPH,
            encoderFile = encoderFile,
            mergedDecoderFile = mergedDecoderFile,
            tokensFile = tokensFile,
            ortVersion = runtimeInfo.onnxRuntimeVersion
        )
    }

    internal fun verifyPinnedFiles(
        spec: LocalModelCatalog.MoonshineModelSpec,
        modelDir: File
    ): Result<Unit> = runCatching {
        require(spec.files.isNotEmpty()) { "Model ${spec.id} defines no pinned files" }
        val canonicalDir = modelDir.canonicalFile
        for (pinned in spec.files) {
            val name = pinned.fileName
            if (name.isBlank() || name.contains('/') || name.contains('\\') || name == "." || name == "..") {
                throw SecurityException("Unsafe model filename: $name")
            }
            val file = File(canonicalDir, name)
            val canonicalFile = file.canonicalFile
            if (canonicalFile.parentFile != canonicalDir) {
                throw SecurityException("Model file escapes target directory: $name")
            }
            DownloadIntegrityVerifier.verify(
                file = canonicalFile,
                expectedSizeBytes = pinned.exactSizeBytes,
                expectedSha256 = pinned.sha256
            ).getOrThrow()
        }
    }

    /**
     * Bounded sliding-window PCM buffer (avoids Whisper's 30 s zero-padded window).
     * Pure JVM with no Android dependencies.
     */
    internal class SlidingWindowPcmBuffer(private val config: MoonshineWindowConfig) {
        private val maxSamples = config.maxWindowSamples
        private var buffer = FloatArray(maxSamples)
        private var writePos = 0
        private var bufferedCount = 0
        private var samplesSinceLastDecode = 0L

        val size: Int
            get() = bufferedCount

        fun append(samples: FloatArray) {
            if (samples.isEmpty()) return
            if (samples.size >= maxSamples) {
                val startOffset = samples.size - maxSamples
                samples.copyInto(buffer, destinationOffset = 0, startIndex = startOffset, endIndex = samples.size)
                writePos = 0
                bufferedCount = maxSamples
            } else {
                val firstChunk = minOf(samples.size, maxSamples - writePos)
                samples.copyInto(buffer, destinationOffset = writePos, startIndex = 0, endIndex = firstChunk)
                val remaining = samples.size - firstChunk
                if (remaining > 0) {
                    samples.copyInto(buffer, destinationOffset = 0, startIndex = firstChunk, endIndex = samples.size)
                }
                writePos = (writePos + samples.size) % maxSamples
                bufferedCount = minOf(maxSamples, bufferedCount + samples.size)
            }
            samplesSinceLastDecode += samples.size.toLong()
        }

        fun shouldDecodePreview(): Boolean =
            bufferedCount >= config.minSpeechSamples && samplesSinceLastDecode >= config.stepSamples.toLong()

        fun snapshot(extraTailSilenceSamples: Int = 0): FloatArray {
            if (bufferedCount == 0) return FloatArray(0)
            val tail = extraTailSilenceSamples.coerceAtLeast(0)
            val out = FloatArray(bufferedCount + tail)
            val startPos = if (bufferedCount < maxSamples) 0 else writePos
            val firstPart = minOf(bufferedCount, maxSamples - startPos)
            buffer.copyInto(out, destinationOffset = 0, startIndex = startPos, endIndex = startPos + firstPart)
            val remaining = bufferedCount - firstPart
            if (remaining > 0) {
                buffer.copyInto(out, destinationOffset = firstPart, startIndex = 0, endIndex = remaining)
            }
            samplesSinceLastDecode = 0L
            return out
        }

        fun clear() {
            writePos = 0
            bufferedCount = 0
            samplesSinceLastDecode = 0L
            buffer.fill(0f)
        }
    }

    /**
     * Isolated, unit-testable engine instance managing one Moonshine slot via [NativeEngineSlotController].
     */
    internal class MoonshineEngineInstance(
        private val adapter: MoonshineRuntimeAdapter,
        private val watchdogScope: CoroutineScope,
        idleUnloadMs: Long = IDLE_UNLOAD_MS,
        private val onEvictOtherSlots: suspend () -> Unit = {}
    ) {
        private val activeSessions = AtomicInteger(0)

        @Volatile
        private var recognizerHandle: MoonshineRecognizerHandle? = null

        private val slotController: NativeEngineSlotController = NativeEngineSlotController(
            slot = NativeModelSlot.SHERPA_ONLINE,
            idleUnloadMs = idleUnloadMs,
            watchdogScope = watchdogScope,
            canReleaseNow = { activeSessions.get() <= 0 },
            onReleaseNative = {
                val current = recognizerHandle
                recognizerHandle = null
                if (current != null) {
                    try {
                        current.release()
                    } catch (ex: Exception) {
                        Log.w(TAG, "Failed to release Moonshine recognizer", ex)
                    }
                }
            },
            onEvictOtherSlots = { onEvictOtherSlots() }
        )

        val loadedModelId: String?
            get() = slotController.loadedModelId

        val activeSessionCount: Int
            get() = activeSessions.get()

        fun runtimeInfo(): MoonshineRuntimeInfo = adapter.runtimeInfo()

        suspend fun loadModel(
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File
        ): Result<Unit> = withContext(Dispatchers.Default) {
            runCatchingCancellable {
                val compatibility = validateAndVerify(spec, modelDir)
                slotController.withLoadedModel(
                    modelId = spec.id,
                    loadNative = { loadLocked(spec, modelDir, compatibility) },
                    block = {}
                )
            }
        }

        suspend fun transcribeWav(
            wavPath: String,
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File
        ): Result<String> = withContext(Dispatchers.Default) {
            runCatchingCancellable {
                val compatibility = validateAndVerify(spec, modelDir)
                val parsed = AudioSignalProcessor.readWavToNormalizedFloats(File(wavPath))
                if (parsed.samples.isEmpty()) return@runCatchingCancellable ""
                val text = slotController.withLoadedModel(
                    modelId = spec.id,
                    loadNative = { loadLocked(spec, modelDir, compatibility) },
                    block = {
                        val handle = recognizerHandle ?: error("Moonshine recognizer not loaded")
                        handle.decode(parsed.samples, parsed.sampleRate)
                    }
                )
                SherpaOnnxEngine.cleanTranscript(text)
            }
        }

        suspend fun createStreamingSession(
            scope: CoroutineScope,
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File,
            windowConfig: MoonshineWindowConfig = MoonshineWindowConfig(),
            onPreview: (String) -> Unit
        ): Result<MoonshineStreamingSession> = withContext(Dispatchers.Default) {
            runCatchingCancellable {
                val compatibility = validateAndVerify(spec, modelDir)
                slotController.withLoadedModel(
                    modelId = spec.id,
                    loadNative = { loadLocked(spec, modelDir, compatibility) },
                    block = {
                        val handle = recognizerHandle ?: error("Moonshine recognizer not loaded")
                        activeSessions.incrementAndGet()
                        MoonshineStreamingSession(
                            scope = scope,
                            engine = this@MoonshineEngineInstance,
                            handle = handle,
                            windowConfig = windowConfig,
                            onPreview = onPreview
                        )
                    }
                )
            }
        }

        internal fun currentHandle(): MoonshineRecognizerHandle? = recognizerHandle

        internal suspend fun <T> withSlotLock(block: () -> T): T = slotController.withSlotLock(block)

        internal fun onSessionReleased(): Boolean {
            return if (activeSessions.decrementAndGet() <= 0) {
                activeSessions.set(0)
                true
            } else {
                false
            }
        }

        internal fun finalizeIdleSlot() {
            slotController.completeDeferredUnloadIfIdle()
            if (slotController.loadedModelId != null && activeSessions.get() <= 0) {
                slotController.scheduleIdleUnload()
            }
        }

        internal fun launchCleanup(block: suspend () -> Unit) {
            watchdogScope.launch {
                runCatchingCancellable { block() }
            }
        }

        fun unloadIfModel(modelId: String) {
            slotController.unloadIfModelNonBlocking(modelId)
        }

        suspend fun unloadIfModelBlocking(modelId: String) {
            slotController.unloadIfModelBlocking(modelId)
        }

        fun unloadAll() {
            slotController.unloadAllNonBlocking()
        }

        suspend fun unloadAllBlocking() {
            slotController.unloadAllBlocking()
        }

        private fun validateAndVerify(
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File
        ): MoonshineCompatibility.Supported {
            val compatibility = when (val result = assessCompatibility(spec, adapter.runtimeInfo())) {
                is MoonshineCompatibility.Supported -> result
                is MoonshineCompatibility.Unsupported -> throw UnsupportedOperationException(result.reason)
            }
            verifyPinnedFiles(spec, modelDir).getOrThrow()
            return compatibility
        }

        private fun loadLocked(
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File,
            compatibility: MoonshineCompatibility.Supported
        ) {
            val threads = SherpaOnnxEngine.optimalThreads()
            val handle = adapter.load(spec, modelDir, compatibility, threads)
            recognizerHandle = handle
            Log.i(TAG, "Loaded Moonshine model ${spec.id} (${compatibility.layout}, ORT=${compatibility.ortVersion}, threads=$threads)")
        }
    }

    /**
     * Sliding-window streaming session for Moonshine ASR.
     * Ensures deterministic single-release cleanup on both [finish] and [cancel].
     */
    class MoonshineStreamingSession internal constructor(
        scope: CoroutineScope,
        private val engine: MoonshineEngineInstance,
        private val handle: MoonshineRecognizerHandle,
        private val windowConfig: MoonshineWindowConfig,
        private val onPreview: (String) -> Unit
    ) : Closeable {
        private val pcmQueue = Channel<FloatArray>(capacity = 96)
        private val windowBuffer = SlidingWindowPcmBuffer(windowConfig)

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
                    engine.withSlotLock {
                        if (cancelled || released || engine.currentHandle() !== handle) return@withSlotLock
                        windowBuffer.append(chunk)
                        if (windowBuffer.shouldDecodePreview()) {
                            val snapshot = windowBuffer.snapshot()
                            if (snapshot.isNotEmpty()) {
                                val text = SherpaOnnxEngine.cleanTranscript(
                                    handle.decode(snapshot, windowConfig.sampleRate)
                                )
                                if (text.isNotEmpty() && text != lastEmitted) {
                                    lastEmitted = text
                                    onPreview(text)
                                }
                            }
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Normal session cancellation
            } catch (ex: Exception) {
                Log.w(TAG, "Moonshine streaming decode interrupted", ex)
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

        fun offerSamples(samples: FloatArray) {
            if (cancelled || released || samples.isEmpty()) return
            pcmQueue.trySend(samples.copyOf())
        }

        suspend fun finish(): String = withContext(Dispatchers.Default) {
            pcmQueue.close()
            worker.join()
            if (cancelled) return@withContext ""
            var becameIdle = false
            val result = engine.withSlotLock {
                if (cancelled || released) return@withSlotLock ""
                try {
                    if (engine.currentHandle() !== handle || windowBuffer.size == 0) {
                        ""
                    } else {
                        val tailSamples = windowConfig.endOfSpeechTailSamples
                        val audio = windowBuffer.snapshot(extraTailSilenceSamples = tailSamples)
                        SherpaOnnxEngine.cleanTranscript(handle.decode(audio, windowConfig.sampleRate))
                    }
                } finally {
                    becameIdle = releaseSessionLocked()
                }
            }
            if (becameIdle) {
                engine.finalizeIdleSlot()
            }
            result
        }

        fun cancel() {
            cancelled = true
            pcmQueue.cancel()
            worker.cancel()
            engine.launchCleanup {
                try {
                    worker.join()
                } catch (_: CancellationException) {
                    // Normal cancellation during teardown
                }
                var becameIdle = false
                engine.withSlotLock {
                    becameIdle = releaseSessionLocked()
                }
                if (becameIdle) {
                    engine.finalizeIdleSlot()
                }
            }
        }

        internal suspend fun cancelAndJoin() {
            cancelled = true
            pcmQueue.cancel()
            worker.cancel()
            try {
                worker.join()
            } catch (_: CancellationException) {
                // Normal cancellation during teardown
            }
            var becameIdle = false
            engine.withSlotLock {
                becameIdle = releaseSessionLocked()
            }
            if (becameIdle) {
                engine.finalizeIdleSlot()
            }
        }

        override fun close() {
            cancel()
        }

        private fun releaseSessionLocked(): Boolean {
            if (released) return false
            released = true
            windowBuffer.clear()
            return engine.onSessionReleased()
        }
    }

    /**
     * Production runtime adapter backed exclusively by verified classes in
     * `com.k2fsa.sherpa.onnx` (v2.0.3, static ORT 1.28.2).
     */
    private object SherpaMoonshineRuntimeAdapter : MoonshineRuntimeAdapter {
        override fun runtimeInfo(): MoonshineRuntimeInfo {
            val sherpaVer = runCatching { VersionInfo.version }.getOrDefault("2.0.3")
            val ortVer = runCatching { VersionInfo.onnxruntimeVersion }.getOrDefault("1.28.2")
            return MoonshineRuntimeInfo(
                sherpaVersion = sherpaVer,
                onnxRuntimeVersion = ortVer,
                hasDirectOrtJavaApi = false,
                hasOrtFlatbufferLoader = true,
                supportsTwoGraphSherpaMoonshineV2 = true,
                supportsFiveGraphMoonshineVoiceAssets = false
            )
        }

        override fun load(
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File,
            compatibility: MoonshineCompatibility.Supported,
            threads: Int
        ): MoonshineRecognizerHandle {
            SherpaOnnxEngine.ensureOffMainThread()
            check(compatibility.layout == MoonshineModelLayout.SHERPA_V2_MERGED_GRAPH) {
                "SherpaMoonshineRuntimeAdapter only supports 2-graph Sherpa Moonshine v2 models"
            }
            val modelConfig = OfflineModelConfig().apply {
                moonshine = OfflineMoonshineModelConfig().apply {
                    encoder = File(modelDir, compatibility.encoderFile).absolutePath
                    mergedDecoder = File(modelDir, compatibility.mergedDecoderFile).absolutePath
                }
                tokens = File(modelDir, compatibility.tokensFile).absolutePath
                numThreads = threads
                debug = false
                provider = "cpu"
            }
            val config = OfflineRecognizerConfig().apply {
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80)
                this.modelConfig = modelConfig
                decodingMethod = "greedy_search"
            }
            val recognizer = OfflineRecognizer(assetManager = null, config = config)
            return object : MoonshineRecognizerHandle {
                override fun decode(samples: FloatArray, sampleRate: Int): String {
                    val stream = recognizer.createStream()
                    return try {
                        stream.acceptWaveform(samples, sampleRate)
                        recognizer.decode(stream)
                        recognizer.getResult(stream).text.trim()
                    } finally {
                        try {
                            stream.release()
                        } catch (ex: Exception) {
                            Log.w(TAG, "Failed to release Moonshine stream", ex)
                        }
                    }
                }

                override fun release() {
                    try {
                        recognizer.release()
                    } catch (ex: Exception) {
                        Log.w(TAG, "Failed to release Moonshine recognizer", ex)
                    }
                }
            }
        }
    }
}
