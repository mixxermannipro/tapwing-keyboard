// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import kotlin.math.sqrt

/** Per-frame speech classifier used by [VadTrimmer]. */
fun interface FrameVoiceClassifier {
    fun isSpeech(samples: ShortArray, sampleRateHz: Int): Boolean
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
 * Silero evaluates a small ONNX network per 32 ms frame with recurrent
 * state. Wiring it for production needs: (1) the
 * `com.microsoft.onnxruntime:onnxruntime-android` dependency, (2) a pinned
 * `silero_vad.onnx` model in `LocalModelCatalog` (exact size + SHA-256 +
 * license, verified by `DownloadIntegrityVerifier`), and (3) a stateful
 * ONNX session implementing `(samples, sampleRateHz) -> Boolean` passed as
 * [onnxClassifier]. Until then this adapter reports
 * [isOnnxAvailable] = false and delegates to the energy classifier, so the
 * pipeline behaves identically with or without the model file.
 */
class SileroVadClassifier(
    private val onnxClassifier: FrameVoiceClassifier? = null,
    private val energyFallback: FrameVoiceClassifier = EnergyVadClassifier()
) : FrameVoiceClassifier {

    val isOnnxAvailable: Boolean
        get() = onnxClassifier != null

    override fun isSpeech(samples: ShortArray, sampleRateHz: Int): Boolean =
        onnxClassifier?.isSpeech(samples, sampleRateHz)
            ?: energyFallback.isSpeech(samples, sampleRateHz)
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
    )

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
            val samples = ShortArray(frameSamples)
            val base = frame * frameBytes
            for (i in 0 until frameSamples) {
                val lo = pcm16Le[base + i * 2].toInt() and 0xFF
                val hi = pcm16Le[base + i * 2 + 1].toInt()
                samples[i] = (lo or (hi shl 8)).toShort()
            }
            speech[frame] = classifier.isSpeech(samples, sampleRateHz)
            if (speech[frame]) anySpeech = true
        }
        if (!anySpeech) return pcm16Le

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

        val out = java.io.ByteArrayOutputStream(pcm16Le.size)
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
