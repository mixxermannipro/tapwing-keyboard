// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Adaptive Voice Activity Detector that tracks ambient noise floor using an asymmetric EMA
 * so quiet environments remain sensitive while noisy rooms don't falsely lock as continuous speech.
 */
internal class AdaptiveSpeechDetector(
    initialFloor: Double = INITIAL_NOISE_FLOOR
) {
    var noiseFloor: Double = initialFloor.coerceIn(MIN_FLOOR, MAX_FLOOR)
        private set

    private val recentRms = DoubleArray(WINDOW_FRAMES)
    private var ringIndex = 0
    private var filledFrames = 0

    fun observe(rms: Double, zcr: Double = -1.0): Boolean {
        recentRms[ringIndex] = rms
        ringIndex = (ringIndex + 1) % WINDOW_FRAMES
        if (filledFrames < WINDOW_FRAMES) filledFrames++

        val energyVoiced = isVoiced(rms)
        val zcrLooksLikeNoise = zcr >= 0.0 &&
            (zcr < MIN_SPEECH_ZCR || zcr > MAX_SPEECH_ZCR) &&
            rms < noiseFloor * STRONG_SNR_MULTIPLIER
        val voiced = energyVoiced && !zcrLooksLikeNoise
        if (!voiced) {
            val alpha = if (rms < noiseFloor) ALPHA_DOWN else ALPHA_UP
            noiseFloor = (noiseFloor * (1.0 - alpha) + rms * alpha).coerceIn(MIN_FLOOR, MAX_FLOOR)
        } else if (filledFrames >= WINDOW_FRAMES) {
            var windowMin = Double.MAX_VALUE
            for (v in recentRms) {
                if (v < windowMin) windowMin = v
            }
            if (windowMin > noiseFloor) {
                val target = windowMin.coerceAtMost(MAX_TRACK_FLOOR)
                if (target > noiseFloor) {
                    noiseFloor = (noiseFloor * (1.0 - ALPHA_TRACK_MIN) + target * ALPHA_TRACK_MIN)
                        .coerceIn(MIN_FLOOR, MAX_FLOOR)
                }
            }
        }
        return voiced
    }

    fun isVoiced(rms: Double): Boolean = rms >= maxOf(MIN_VOICED_RMS, noiseFloor * SNR_MULTIPLIER)

    fun hasSignal(framePeak: Int): Boolean = framePeak >= MIN_SIGNAL_PEAK

    companion object {
        private const val INITIAL_NOISE_FLOOR = 24.0
        private const val MIN_FLOOR = 4.0
        private const val MAX_FLOOR = 260.0
        private const val MAX_TRACK_FLOOR = 160.0
        private const val MIN_VOICED_RMS = 12.0
        private const val SNR_MULTIPLIER = 2.35
        private const val STRONG_SNR_MULTIPLIER = 3.6
        private const val MIN_SPEECH_ZCR = 0.008
        private const val MAX_SPEECH_ZCR = 0.48
        private const val ALPHA_DOWN = 0.25
        private const val ALPHA_UP = 0.04
        private const val ALPHA_TRACK_MIN = 0.14
        private const val WINDOW_FRAMES = 25
        private const val MIN_SIGNAL_PEAK = 35
    }
}

/**
 * Byte ranges in a 16 kHz mono PCM stream.
 * Cuts naturally on pauses, uses micro-pauses after [softMaxSeconds], and forces a split at [hardMaxSeconds]
 * so both Whisper (30 s window) and Parakeet/FastConformer (15-20 s optimal window) stay blazing fast on long speech.
 */
internal class SpeechChunkBoundaries(
    softMaxSeconds: Int = 22,
    hardMaxSeconds: Int = 28
) {
    private val softMaxChunkBytes = PCM_BYTES_PER_SECOND * softMaxSeconds.coerceAtLeast(4)
    private val hardMaxChunkBytes = PCM_BYTES_PER_SECOND * hardMaxSeconds.coerceAtLeast(softMaxSeconds + 2)
    private var nextOffset = 0L
    private var firstVoicedEnd = -1L
    private var lastVoicedEnd = 0L
    private var voicedBytesAfterOffset = 0L
    private var lastVoicedFrameStart = 0L

    fun observe(end: Long, voiced: Boolean, decoderReady: Boolean, @Suppress("UNUSED_PARAMETER") hasSignal: Boolean = voiced): LongRange? {
        if (voiced) {
            if (firstVoicedEnd < 0) firstVoicedEnd = end
            val frameStep = (end - lastVoicedFrameStart).coerceIn(0L, PCM_BYTES_PER_SECOND / 4)
            if (end > nextOffset) {
                voicedBytesAfterOffset += if (lastVoicedFrameStart == 0L) 0L else frameStep
            }
            lastVoicedFrameStart = end
            lastVoicedEnd = end
            if (decoderReady && firstVoicedEnd >= 0 && end - firstVoicedEnd >= hardMaxChunkBytes) {
                val start = if (nextOffset == 0L) (firstVoicedEnd - PADDING_BYTES).coerceAtLeast(0) else nextOffset
                val range = start until end
                // Overlap hard cuts by 0.5s so mid-word splits are stitched cleanly by joinTranscriptSegments.
                nextOffset = (end - HARD_CUT_OVERLAP_BYTES).coerceAtLeast(start)
                firstVoicedEnd = -1L
                voicedBytesAfterOffset = 0L
                return range
            }
            return null
        }
        lastVoicedFrameStart = end
        if (!decoderReady || firstVoicedEnd < 0) return null

        val speechBytes = lastVoicedEnd - firstVoicedEnd
        val pauseBytes = end - lastVoicedEnd
        val requiredPause = if (speechBytes >= softMaxChunkBytes) MICRO_PAUSE_BYTES else PAUSE_BYTES
        if (speechBytes < MIN_SPEECH_BYTES || pauseBytes < requiredPause) return null

        val cut = minOf(end, lastVoicedEnd + PADDING_BYTES)
        val start = if (nextOffset == 0L) (firstVoicedEnd - PADDING_BYTES).coerceAtLeast(0) else nextOffset
        val range = start until cut
        nextOffset = cut
        firstVoicedEnd = -1L
        voicedBytesAfterOffset = 0L
        return range
    }

    fun tail(end: Long): LongRange? {
        // With no earlier cut, transcribe the original WAV once.
        if (nextOffset == 0L) return null
        // Require genuine voiced audio after the last cut so trailing noise/clicks never spawn empty hallucination chunks.
        if (lastVoicedEnd <= nextOffset || lastVoicedEnd - nextOffset < MIN_TAIL_VOICED_BYTES) return null
        return nextOffset until minOf(end, lastVoicedEnd + PADDING_BYTES)
    }

    companion object {
        internal const val PCM_BYTES_PER_SECOND = 32_000L
        internal const val SOFT_MAX_CHUNK_BYTES = PCM_BYTES_PER_SECOND * 22
        internal const val HARD_MAX_CHUNK_BYTES = PCM_BYTES_PER_SECOND * 28
        private const val MIN_SPEECH_BYTES = PCM_BYTES_PER_SECOND * 2
        private const val PAUSE_BYTES = PCM_BYTES_PER_SECOND * 240 / 100
        private const val MICRO_PAUSE_BYTES = PCM_BYTES_PER_SECOND * 30 / 100
        private const val PADDING_BYTES = PCM_BYTES_PER_SECOND * 20 / 100
        private const val HARD_CUT_OVERLAP_BYTES = PCM_BYTES_PER_SECOND / 2
        private const val MIN_TAIL_VOICED_BYTES = PCM_BYTES_PER_SECOND * 16 / 100
    }
}

internal class IncrementalWhisper(
    scope: CoroutineScope,
    private val model: File,
    private val language: String?,
    private val vocabularyHint: String? = null,
    private val modelSpec: LocalModelSpec? = null,
    onPreview: (String) -> Unit
) {
    private val pending = Channel<File>(Channel.UNLIMITED, onUndeliveredElement = { it.delete() })
    private val busy = AtomicBoolean()
    private val worker = scope.async {
        val hotwords = parseHotwords(vocabularyHint)
        val warmRes = if (modelSpec != null) {
            LocalInferenceEngine.warmSpeechModel(modelSpec, model, language, hotwords = hotwords)
        } else {
            LocalInferenceEngine.warmWhisper(model)
        }
        if (warmRes.isFailure) {
            for (part in pending) part.delete()
            return@async null
        }
        var combined = ""
        var successfulChunks = 0
        var consecutiveFailures = 0
        for (part in pending) {
            try {
                if (consecutiveFailures < 2) {
                    val prompt = buildContextPrompt(vocabularyHint, combined)
                    val transcribeOnce = suspend {
                        if (modelSpec != null) {
                            LocalInferenceEngine.transcribeWav(
                                wavPath = part.absolutePath,
                                spec = modelSpec,
                                modelPath = model,
                                languageCode = language,
                                initialPrompt = prompt,
                                hotwords = hotwords
                            )
                        } else {
                            LocalInferenceEngine.transcribeWav(
                                wavPath = part.absolutePath,
                                modelFile = model,
                                languageCode = language,
                                initialPrompt = prompt
                            )
                        }
                    }
                    var result = transcribeOnce()
                    if (result.isFailure) {
                        result = transcribeOnce()
                    }
                    if (result.isFailure) {
                        consecutiveFailures++
                    } else {
                        consecutiveFailures = 0
                        successfulChunks++
                        val text = result.getOrNull()?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            combined = joinTranscriptSegments(combined, text)
                            onPreview(combined)
                        }
                    }
                }
            } finally {
                part.delete()
                busy.set(false)
            }
        }
        if (successfulChunks == 0 || combined.isBlank()) null else combined
    }

    fun canSchedule(): Boolean = !busy.get() && !worker.isCompleted

    fun offer(file: File) {
        busy.set(true)
        if (pending.trySend(file).isFailure) {
            busy.set(false)
            file.delete()
        }
    }

    suspend fun finish(): String? {
        pending.close()
        return worker.await()
    }

    fun cancel() {
        pending.cancel()
        worker.cancel()
    }

    companion object {
        internal fun buildContextPrompt(vocabularyHint: String?, existingText: String): String? {
            val tail = existingText.trim().takeLast(140)
            val vocab = vocabularyHint?.trim().orEmpty()
            val combined = listOf(vocab, tail).filter { it.isNotEmpty() }.joinToString(". ")
            return combined.ifEmpty { null }
        }

        internal fun parseHotwords(vocabularyHint: String?): Set<String> {
            val raw = vocabularyHint?.trim().orEmpty()
            if (raw.isEmpty()) return emptySet()
            return raw.split(',')
                .asSequence()
                .map { it.trim() }
                .filter { it.length in 2..36 && it.any(Char::isLetter) }
                .toCollection(LinkedHashSet())
        }

        internal fun joinTranscriptSegments(
            existing: String,
            next: String,
            stitchMidClausePeriodContinuation: Boolean = true
        ): String {
            val left = existing.trim()
            val right = next.trim()
            if (left.isEmpty()) return right
            if (right.isEmpty()) return left

            val leftWords = left.split(Regex("""\s+"""))
            val rightWords = right.split(Regex("""\s+"""))
            val maxOverlap = minOf(4, leftWords.size, rightWords.size)
            for (k in maxOverlap downTo 1) {
                val leftTail = leftWords.takeLast(k).map(::normalizeWordForOverlap)
                val rightHead = rightWords.take(k).map(::normalizeWordForOverlap)
                if (leftTail == rightHead && leftTail.all { it.isNotEmpty() }) {
                    val remainder = rightWords.drop(k).joinToString(" ")
                    return if (remainder.isEmpty()) left else "$left $remainder"
                }
            }
            if (stitchMidClausePeriodContinuation && left.endsWith('.') && !left.endsWith("..")) {
                val firstRightToken = rightWords.firstOrNull()?.let(::normalizeWordForOverlap).orEmpty()
                val rawFirstWord = rightWords.firstOrNull().orEmpty()
                if (firstRightToken in DE_SUBORDINATE_CONTINUATIONS || firstRightToken in OTHER_LANG_COMMA_CONTINUATIONS) {
                    val trimmedLeft = left.dropLast(1).trimEnd()
                    val loweredRight = lowercaseLeadingCharUnlessPronounI(right, rawFirstWord)
                    return "$trimmedLeft, $loweredRight"
                }
                if (firstRightToken in CLAUSE_CONTINUATIONS || firstRightToken in OTHER_LANG_SPACE_CONTINUATIONS) {
                    val trimmedLeft = left.dropLast(1).trimEnd()
                    val loweredRight = lowercaseLeadingCharUnlessPronounI(right, rawFirstWord)
                    return "$trimmedLeft $loweredRight"
                }
            }
            return "$left $right"
        }

        private val DE_SUBORDINATE_CONTINUATIONS = setOf(
            "dass", "weil", "obwohl", "damit", "wenn", "bevor", "nachdem", "während", "ob", "sondern", "denn"
        )

        private val CLAUSE_CONTINUATIONS = setOf(
            "und", "oder", "aber",
            "if", "that", "because", "although", "unless", "and", "or", "but",
            "before", "after", "while", "whether", "which", "who", "where"
        )

        private val OTHER_LANG_COMMA_CONTINUATIONS = setOf(
            // pl
            "że", "ponieważ", "chociaż", "żeby", "kiedy", "ale", "lecz",
            // ru
            "что", "чтобы", "потому", "хотя", "если", "когда", "но",
            // uk
            "що", "щоб", "тому", "хоча", "якщо", "коли", "але",
            // el
            "ότι", "επειδή", "αλλά", "όταν"
        )

        private val OTHER_LANG_SPACE_CONTINUATIONS = setOf(
            // fr
            "que", "qui", "parce", "mais", "donc", "quand", "pendant", "avant", "après",
            // es
            "porque", "pero", "aunque", "cuando", "mientras", "antes", "después", "sino",
            // it
            "che", "perché", "però", "quando", "mentre", "dopo",
            // pt
            "mas", "embora", "enquanto", "depois",
            // nl
            "omdat", "hoewel", "zodat", "wanneer", "terwijl", "voordat", "nadat", "maar",
            // pl
            "oraz", "albo",
            // tr
            "çünkü", "ama", "fakat", "ancak", "eğer", "veya",
            // ru / uk / el
            "или", "або", "και", "γιατί"
        )

        private fun lowercaseLeadingCharUnlessPronounI(text: String, rawFirstWord: String): String {
            if (text.isEmpty() || rawFirstWord == "I") return text
            val first = text[0]
            return if (first.isUpperCase()) first.lowercaseChar() + text.substring(1) else text
        }

        private fun normalizeWordForOverlap(word: String): String =
            word.lowercase().trim('.', ',', '!', '?', ':', ';', '"', '\'', '(', ')')
    }
}
