// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import com.tapwing.keyboard.ai.DownloadIntegrityVerifier
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.util.runCatchingCancellable
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt

/** Per-frame speech classifier used by [VadTrimmer]. */
fun interface FrameVoiceClassifier {
    fun isSpeech(samples: ShortArray, sampleRateHz: Int): Boolean
}

/**
 * Pure-JVM frame probability scorer for neural VAD models (e.g. Silero VAD v6.3 ONNX).
 * Returns a speech probability in `[0f, 1f]` for one PCM frame.
 */
fun interface SileroVadFrameScorer {
    fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float
}

/**
 * Stateful neural VAD backend seam (reuses Sherpa-ONNX's bundled ONNX Runtime on Android without
 * adding duplicate native `.so` libraries; pure-JVM fakeable in unit tests).
 */
interface NeuralVadBackend : AutoCloseable {
    val modelId: String
        get() = LocalModelCatalog.recommendedVad().id

    val isAvailable: Boolean

    fun supportsSampleRate(sampleRateHz: Int): Boolean =
        LocalModelCatalog.recommendedVad().supportsSampleRate(sampleRateHz)

    fun reset() {}

    fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float

    override fun close() {}
}

/** Reason why [VadTrimmer.trimWithNeuralVad] fell back to the energy-based classifier. */
enum class VadFallbackReason {
    BACKEND_NULL,
    BACKEND_UNAVAILABLE,
    SAMPLE_RATE_UNSUPPORTED,
    INFERENCE_FAILED
}

/** Result of [VadTrimmer.trimWithNeuralVad] describing whether neural VAD or fallback ran. */
data class NeuralVadTrimResult(
    val pcm16Le: ByteArray,
    val usedNeuralVad: Boolean,
    val fallbackReason: VadFallbackReason? = null,
    val framesScored: Int = 0,
    val modelId: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NeuralVadTrimResult) return false
        return pcm16Le.contentEquals(other.pcm16Le) &&
            usedNeuralVad == other.usedNeuralVad &&
            fallbackReason == other.fallbackReason &&
            framesScored == other.framesScored &&
            modelId == other.modelId
    }

    override fun hashCode(): Int {
        var result = pcm16Le.contentHashCode()
        result = 31 * result + usedNeuralVad.hashCode()
        result = 31 * result + (fallbackReason?.hashCode() ?: 0)
        result = 31 * result + framesScored
        result = 31 * result + (modelId?.hashCode() ?: 0)
        return result
    }
}

/**
 * Energy-based voice activity classifier (normalized RMS threshold).
 * Always available on-device; used as the fallback when no neural VAD
 * model is installed.
 */
class EnergyVadClassifier(
    private val rmsThresholdNormalized: Float = 0.015f
) : FrameVoiceClassifier {

    override fun isSpeech(samples: ShortArray, sampleRateHz: Int): Boolean {
        if (samples.isEmpty()) return false
        var sumSquares = 0.0
        for (sample in samples) {
            val value = sample.toDouble() / Short.MAX_VALUE
            sumSquares += value * value
        }
        val rms = sqrt(sumSquares / samples.size)
        return rms >= rmsThresholdNormalized
    }
}

/**
 * Silero VAD adapter seam.
 *
 * The MIT-licensed `silero_vad.onnx` model (`v6.3`) is commit-pinned in
 * [LocalModelCatalog.vadModels] (exact byte size + SHA-256 + license metadata, verified by
 * [DownloadIntegrityVerifier]). Live Android inference should reuse Sherpa-ONNX's bundled
 * ONNX Runtime via [NeuralVadBackend] without adding duplicate `.so` binaries. When no backend
 * is supplied, unavailable, unsupported for the sample rate, or throws during scoring, this
 * adapter falls back cleanly to [energyFallback].
 */
class SileroVadClassifier private constructor(
    private val onnxClassifier: FrameVoiceClassifier?,
    private val neuralBackend: NeuralVadBackend?,
    private val energyFallback: FrameVoiceClassifier,
    private val speechThreshold: Float
) : FrameVoiceClassifier {

    constructor(
        onnxClassifier: FrameVoiceClassifier? = null,
        energyFallback: FrameVoiceClassifier = EnergyVadClassifier()
    ) : this(
        onnxClassifier = onnxClassifier,
        neuralBackend = null,
        energyFallback = energyFallback,
        speechThreshold = LocalModelCatalog.recommendedVad().defaultThreshold
    )

    val isOnnxAvailable: Boolean
        get() = onnxClassifier != null ||
            (neuralBackend != null && runCatchingCancellable { neuralBackend.isAvailable }.getOrDefault(false))

    override fun isSpeech(samples: ShortArray, sampleRateHz: Int): Boolean {
        val backend = neuralBackend
        if (backend != null) {
            val available = runCatchingCancellable { backend.isAvailable }.getOrDefault(false)
            val supported = available &&
                runCatchingCancellable { backend.supportsSampleRate(sampleRateHz) }.getOrDefault(false)
            if (!supported) return energyFallback.isSpeech(samples, sampleRateHz)
            val probability = runCatchingCancellable {
                backend.speechProbability(samples, sampleRateHz)
            }.getOrNull()
            return if (probability != null && probability.isFinite()) {
                probability >= speechThreshold
            } else {
                energyFallback.isSpeech(samples, sampleRateHz)
            }
        }
        val direct = onnxClassifier ?: return energyFallback.isSpeech(samples, sampleRateHz)
        return runCatchingCancellable { direct.isSpeech(samples, sampleRateHz) }
            .getOrElse { energyFallback.isSpeech(samples, sampleRateHz) }
    }

    companion object {
        fun fromBackend(
            backend: NeuralVadBackend?,
            speechThreshold: Float = LocalModelCatalog.recommendedVad().defaultThreshold,
            energyFallback: FrameVoiceClassifier = EnergyVadClassifier()
        ): SileroVadClassifier = SileroVadClassifier(
            onnxClassifier = null,
            neuralBackend = backend,
            energyFallback = energyFallback,
            speechThreshold = speechThreshold
        )

        fun fromScorer(
            scorer: SileroVadFrameScorer,
            speechThreshold: Float = LocalModelCatalog.recommendedVad().defaultThreshold,
            energyFallback: FrameVoiceClassifier = EnergyVadClassifier()
        ): SileroVadClassifier = SileroVadClassifier(
            onnxClassifier = FrameVoiceClassifier { samples, sampleRateHz ->
                val probability = scorer.speechProbability(samples, sampleRateHz)
                if (probability.isFinite()) {
                    probability >= speechThreshold
                } else {
                    energyFallback.isSpeech(samples, sampleRateHz)
                }
            },
            neuralBackend = null,
            energyFallback = energyFallback,
            speechThreshold = speechThreshold
        )
    }
}

/**
 * Removes long internal silences from 16-bit mono PCM before upload.
 *
 * Rationale: trailing/leading silence is already trimmed by the recorder,
 * but long pauses *inside* a dictation invite Whisper hallucinations and
 * waste upload/quota. Pauses shorter than [Options.minPauseToCutMs] are
 * kept untouched; around every cut, [Options.keepAroundSpeechMs] of audio
 * is preserved so word onsets/offsets are never clipped. All-silence input
 * is returned unchanged (callers decide how to handle silence).
 */
object VadTrimmer {

    data class Options(
        val frameMs: Int = 20,
        val minPauseToCutMs: Long = 2_000,
        val keepAroundSpeechMs: Long = 300
    ) {
        companion object {
            /**
             * Silero VAD v5/v6 expects 512-sample frames at 16 kHz (32 ms) and 256-sample frames
             * at 8 kHz (32 ms).
             */
            fun forSileroVad(
                minPauseToCutMs: Long = 2_000,
                keepAroundSpeechMs: Long = 300
            ): Options = Options(
                frameMs = 32,
                minPauseToCutMs = minPauseToCutMs,
                keepAroundSpeechMs = keepAroundSpeechMs
            )
        }
    }

    /**
     * Validates an installed Silero VAD ONNX file against its pinned byte size and SHA-256
     * digest via [DownloadIntegrityVerifier] before opening an inference session.
     */
    fun verifyInstalledVadModel(
        modelFile: File,
        spec: LocalModelCatalog.SileroVadModelSpec = LocalModelCatalog.recommendedVad()
    ): Result<File> = DownloadIntegrityVerifier.verify(
        file = modelFile,
        expectedSizeBytes = spec.exactSizeBytes,
        expectedSha256 = spec.sha256
    ).map { modelFile }

    fun trimInternalPauses(
        pcm16Le: ByteArray,
        sampleRateHz: Int = 16_000,
        options: Options = Options(),
        classifier: FrameVoiceClassifier = EnergyVadClassifier()
    ): ByteArray {
        val frameSamples = (sampleRateHz * options.frameMs / 1_000).coerceAtLeast(1)
        val frameBytes = frameSamples * 2
        val frameCount = pcm16Le.size / frameBytes
        if (frameCount == 0) return pcm16Le

        val speech = BooleanArray(frameCount)
        var anySpeech = false
        for (frame in 0 until frameCount) {
            val samples = decodeFrame(pcm16Le, frame * frameBytes, frameSamples)
            speech[frame] = classifier.isSpeech(samples, sampleRateHz)
            if (speech[frame]) anySpeech = true
        }
        if (!anySpeech) return pcm16Le
        return trimWithFrameDecisions(pcm16Le, frameBytes, frameCount, speech, options)
    }

    /**
     * Trims long internal pauses using a stateful [NeuralVadBackend], falling back cleanly to
     * energy-based [trimInternalPauses] when no backend is installed, unavailable, unsupported
     * for [sampleRateHz], or throws / emits non-finite probabilities during inference.
     *
     * Never swallows [kotlinx.coroutines.CancellationException] (uses [runCatchingCancellable]),
     * performs zero network calls, and records zero telemetry.
     */
    fun trimWithNeuralVad(
        pcm16Le: ByteArray,
        sampleRateHz: Int = 16_000,
        options: Options = Options.forSileroVad(),
        backend: NeuralVadBackend? = null,
        speechThreshold: Float = LocalModelCatalog.recommendedVad().defaultThreshold,
        energyFallback: FrameVoiceClassifier = EnergyVadClassifier()
    ): NeuralVadTrimResult {
        fun fallback(reason: VadFallbackReason): NeuralVadTrimResult = NeuralVadTrimResult(
            pcm16Le = trimInternalPauses(pcm16Le, sampleRateHz, options, energyFallback),
            usedNeuralVad = false,
            fallbackReason = reason
        )

        if (backend == null) return fallback(VadFallbackReason.BACKEND_NULL)

        val available = runCatchingCancellable { backend.isAvailable }.getOrDefault(false)
        if (!available) return fallback(VadFallbackReason.BACKEND_UNAVAILABLE)

        val supported = runCatchingCancellable { backend.supportsSampleRate(sampleRateHz) }.getOrDefault(false)
        if (!supported) return fallback(VadFallbackReason.SAMPLE_RATE_UNSUPPORTED)

        val frameSamples = (sampleRateHz * options.frameMs / 1_000).coerceAtLeast(1)
        val frameBytes = frameSamples * 2
        val frameCount = pcm16Le.size / frameBytes
        if (frameCount == 0) {
            return NeuralVadTrimResult(
                pcm16Le = pcm16Le,
                usedNeuralVad = true,
                fallbackReason = null,
                framesScored = 0,
                modelId = backend.modelId
            )
        }

        if (runCatchingCancellable { backend.reset() }.isFailure) {
            return fallback(VadFallbackReason.INFERENCE_FAILED)
        }

        val speech = BooleanArray(frameCount)
        var anySpeech = false
        for (frame in 0 until frameCount) {
            val samples = decodeFrame(pcm16Le, frame * frameBytes, frameSamples)
            val probability = runCatchingCancellable {
                backend.speechProbability(samples, sampleRateHz)
            }.getOrNull()
            if (probability == null || !probability.isFinite()) {
                return fallback(VadFallbackReason.INFERENCE_FAILED)
            }
            val isSpeech = probability >= speechThreshold
            speech[frame] = isSpeech
            if (isSpeech) anySpeech = true
        }

        val output = if (!anySpeech) {
            pcm16Le
        } else {
            trimWithFrameDecisions(pcm16Le, frameBytes, frameCount, speech, options)
        }
        return NeuralVadTrimResult(
            pcm16Le = output,
            usedNeuralVad = true,
            fallbackReason = null,
            framesScored = frameCount,
            modelId = backend.modelId
        )
    }

    private fun decodeFrame(pcm16Le: ByteArray, base: Int, frameSamples: Int): ShortArray {
        val samples = ShortArray(frameSamples)
        for (i in 0 until frameSamples) {
            val lo = pcm16Le[base + i * 2].toInt() and 0xFF
            val hi = pcm16Le[base + i * 2 + 1].toInt()
            samples[i] = (lo or (hi shl 8)).toShort()
        }
        return samples
    }

    private fun trimWithFrameDecisions(
        pcm16Le: ByteArray,
        frameBytes: Int,
        frameCount: Int,
        speech: BooleanArray,
        options: Options
    ): ByteArray {
        val keepFramesAround = (options.keepAroundSpeechMs / options.frameMs).toInt().coerceAtLeast(0)
        val minPauseFrames = (options.minPauseToCutMs / options.frameMs).toInt().coerceAtLeast(1)
        val keep = BooleanArray(frameCount)

        // Speech segments (start..endInclusive frame ranges).
        val segments = mutableListOf<IntRange>()
        var segmentStart = -1
        for (frame in 0 until frameCount) {
            if (speech[frame] && segmentStart < 0) segmentStart = frame
            if (!speech[frame] && segmentStart >= 0) {
                segments += segmentStart..(frame - 1)
                segmentStart = -1
            }
        }
        if (segmentStart >= 0) segments += segmentStart..(frameCount - 1)
        if (segments.isEmpty()) return pcm16Le

        for (segment in segments) {
            for (frame in segment) keep[frame] = true
        }
        fun keepRange(from: Int, to: Int) {
            val lo = maxOf(0, from)
            val hi = minOf(frameCount - 1, to)
            for (frame in lo..hi) keep[frame] = true
        }
        // Leading silence: keep only the tail right before the first word.
        keepRange(segments.first().first - keepFramesAround, segments.first().first - 1)
        // Trailing silence: keep only the head right after the last word.
        keepRange(segments.last().last + 1, segments.last().last + keepFramesAround)
        // Internal pauses: cut the middle only when longer than the limit.
        for (index in 0 until segments.size - 1) {
            val gapStart = segments[index].last + 1
            val gapEnd = segments[index + 1].first - 1
            val gapFrames = gapEnd - gapStart + 1
            if (gapFrames > minPauseFrames) {
                keepRange(gapStart, gapStart + keepFramesAround - 1)
                keepRange(gapEnd - keepFramesAround + 1, gapEnd)
            } else {
                keepRange(gapStart, gapEnd)
            }
        }

        val out = ByteArrayOutputStream(pcm16Le.size)
        for (frame in 0 until frameCount) {
            if (keep[frame]) {
                out.write(pcm16Le, frame * frameBytes, frameBytes)
            }
        }
        // Preserve a trailing partial frame when the last full frame is kept.
        val remainder = pcm16Le.size - frameCount * frameBytes
        if (remainder > 0 && frameCount > 0 && keep[frameCount - 1]) {
            out.write(pcm16Le, frameCount * frameBytes, remainder)
        }
        return out.toByteArray()
    }
}
