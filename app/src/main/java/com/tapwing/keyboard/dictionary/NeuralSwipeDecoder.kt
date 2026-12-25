// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Request passed to a [SwipeDecoderBackend].
 *
 * Implementations must treat [points] and [previousWord] as ephemeral in-memory input:
 * never persist, log, or transmit them (safe for `privateEditor`, `incognitoMode`, and
 * `IME_FLAG_NO_PERSONALIZED_LEARNING`).
 */
data class SwipeDecodeRequest(
    val points: List<SwipePoint>,
    val keyCenters: List<KeyCenter>,
    val locale: String,
    val maxResults: Int = DEFAULT_MAX_RESULTS,
    val atSentenceStart: Boolean = false,
    val previousWord: String? = null,
    val blockOffensiveWords: Boolean = true
) {
    companion object {
        const val DEFAULT_MAX_RESULTS = 3
    }
}

/**
 * Ranked word candidate emitted by a swipe decoder backend.
 */
data class SwipeDecodeCandidate(
    val word: String,
    val score: Double
)

/**
 * Abstraction for on-device swipe/glide decoding backends (e.g., neural CTC+GRU encoder with
 * Trie-masked beam search, ONNX/LiteRT runners, or geometric DTW fallback).
 */
interface SwipeDecoderBackend {
    val backendName: String
    val supportedLocales: Set<String>
    val isAvailable: Boolean

    fun supportsLocale(locale: String): Boolean {
        if (supportedLocales.isEmpty()) return true
        return KeyboardLocales.baseLang(locale) in supportedLocales
    }

    fun decode(request: SwipeDecodeRequest): List<String>

    /**
     * Asynchronous decode entry point. Defaults to calling [decode] so existing synchronous
     * backends remain source- and binary-compatible.
     */
    suspend fun decodeAsync(request: SwipeDecodeRequest): List<String> = decode(request)
}

/**
 * Frame-by-frame CTC logits produced by a [NeuralSwipeModelRunner].
 *
 * Keeping [blankLogits] separate from [charLogits] avoids index-offset ambiguity across
 * runtimes (some use blank index `0`, others use blank index `vocabSize - 1`).
 */
class NeuralSwipeLogits(
    val alphabet: CharArray,
    val charLogits: Array<FloatArray>,
    val blankLogits: FloatArray
) {
    val frameCount: Int
        get() = charLogits.size

    fun isWellFormed(): Boolean {
        if (alphabet.isEmpty() || charLogits.isEmpty()) return false
        if (blankLogits.size != charLogits.size) return false
        for (frame in charLogits) {
            if (frame.size != alphabet.size) return false
        }
        return true
    }
}

/**
 * Pluggable inference runner for neural swipe encoders (e.g., custom `SKNN` v1 CTC+GRU weights
 * such as `youcoded/swipe-typing`'s `swipe-model.bin`, ONNX Runtime, or LiteRT).
 *
 * Note: the pinned `youcoded/swipe-typing` model (`swipe-model.bin`) uses a custom little-endian
 * `SKNN` v1 binary format (Conv1D + 2-layer BiGRU + shared pointer/blank scorer), not ONNX or
 * LiteRT.
 */
interface NeuralSwipeModelRunner {
    val modelName: String
    val modelFormat: String
    val supportedLocales: Set<String>
    val isReady: Boolean

    fun infer(
        points: List<SwipePoint>,
        keyCenters: List<KeyCenter>,
        locale: String
    ): NeuralSwipeLogits?
}

/**
 * Pure-Kotlin prefix trie constraining neural CTC beam search strictly to valid dictionary words.
 */
class SwipePrefixTrie(
    private val baseLang: String = "en"
) {
    class TrieNode {
        val children: MutableMap<Char, TrieNode> = HashMap()
        var isWord: Boolean = false
        var weight: Double = 0.0
        var displayForm: String? = null
    }

    val root: TrieNode = TrieNode()

    var wordCount: Int = 0
        private set

    val isEmpty: Boolean
        get() = wordCount == 0

    fun insert(word: String, weight: Double = 0.0, displayForm: String = word) {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return
        val normalized = normalizeSwipeToken(trimmed, baseLang)
        var node = root
        for (ch in normalized) {
            node = node.children.getOrPut(ch) { TrieNode() }
        }
        if (!node.isWord) {
            node.isWord = true
            wordCount++
        }
        if (weight >= node.weight || node.displayForm == null) {
            node.weight = weight
            node.displayForm = displayForm.trim().ifEmpty { trimmed }
        }
    }

    fun contains(word: String): Boolean {
        val node = findNode(word) ?: return false
        return node.isWord
    }

    fun containsPrefix(prefix: String): Boolean = findNode(prefix) != null

    fun findNode(text: String): TrieNode? {
        val normalized = normalizeSwipeToken(text.trim(), baseLang)
        if (normalized.isEmpty()) return null
        var node = root
        for (ch in normalized) {
            node = node.children[ch] ?: return null
        }
        return node
    }

    companion object {
        private val TURKISH_LOCALE: Locale = Locale.forLanguageTag("tr")

        internal fun normalizeSwipeToken(text: String, baseLang: String): String =
            if (baseLang == "tr") {
                BundledDictionaryLoader.normalizeKey(text, baseLang)
            } else {
                text.lowercase(Locale.ROOT)
            }

        internal fun normalizeSwipeChar(ch: Char, baseLang: String): Char =
            if (baseLang == "tr") {
                when (ch) {
                    'I' -> 'ı'
                    'İ' -> 'i'
                    else -> ch.lowercaseChar()
                }
            } else {
                ch.lowercaseChar()
            }

        internal fun capitalizeFirst(text: String, baseLang: String): String =
            text.replaceFirstChar { ch ->
                if (baseLang == "tr") ch.titlecase(TURKISH_LOCALE) else ch.titlecase(Locale.ROOT)
            }

        fun fromWords(words: Iterable<String>, locale: String = "en"): SwipePrefixTrie {
            val trie = SwipePrefixTrie(KeyboardLocales.baseLang(locale))
            for (word in words) {
                trie.insert(word)
            }
            return trie
        }

        fun fromWeightedWords(
            entries: Iterable<Pair<String, Double>>,
            locale: String = "en"
        ): SwipePrefixTrie {
            val trie = SwipePrefixTrie(KeyboardLocales.baseLang(locale))
            for ((word, weight) in entries) {
                trie.insert(word, weight = weight)
            }
            return trie
        }
    }
}

/**
 * On-device neural swipe decoder combining a pluggable [NeuralSwipeModelRunner] with strict
 * Trie-masked CTC prefix beam search.
 *
 * Guarantees:
 * - Zero network calls, zero telemetry, zero persistent logging of swipe gestures or context.
 * - Never emits a word absent from the active [SwipePrefixTrie].
 * - Gracefully returns an empty list when the runner is unavailable, locale is unsupported,
 *   logits are malformed/non-finite, or the dictionary trie is missing.
 */
class NeuralSwipeDecoder(
    private val runner: NeuralSwipeModelRunner,
    private val trieProvider: (locale: String) -> SwipePrefixTrie?,
    override val backendName: String = DEFAULT_BACKEND_NAME,
    override val supportedLocales: Set<String> = runner.supportedLocales,
    beamWidth: Int = DEFAULT_BEAM_WIDTH,
    lengthNormAlpha: Double = DEFAULT_LENGTH_NORM_ALPHA,
    private val priorWeight: Double = DEFAULT_PRIOR_WEIGHT,
    private val minWordLength: Int = DEFAULT_MIN_WORD_LENGTH,
    private val canonicalizer: ((word: String, request: SwipeDecodeRequest) -> String)? = null
) : SwipeDecoderBackend {

    private val effectiveBeamWidth: Int = beamWidth.coerceAtLeast(1)
    private val effectiveLengthNormAlpha: Double = lengthNormAlpha.coerceAtLeast(0.0)

    override val isAvailable: Boolean
        get() = runner.isReady

    override fun decode(request: SwipeDecodeRequest): List<String> =
        decodeWithScores(request).map { it.word }

    /**
     * Runs [decodeWithScores] asynchronously on [dispatcher] (defaulting to [Dispatchers.Default])
     * with a strict [budgetMs] timeout. Returns an empty list on timeout so callers can fall back
     * immediately to DTW while external cancellation propagates normally.
     */
    suspend fun decodeWithScoresAsync(
        request: SwipeDecodeRequest,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        budgetMs: Long = SwipeLatencyTracker.DEFAULT_BUDGET_MS
    ): List<SwipeDecodeCandidate> {
        val effectiveBudgetMs = budgetMs.coerceAtLeast(1L)
        return withTimeoutOrNull(effectiveBudgetMs) {
            withContext(dispatcher) {
                decodeWithScores(request)
            }
        } ?: emptyList()
    }

    fun decodeWithScores(request: SwipeDecodeRequest): List<SwipeDecodeCandidate> {
        if (!isAvailable || !supportsLocale(request.locale)) return emptyList()
        if (request.points.size < 2 || request.keyCenters.isEmpty() || request.maxResults <= 0) {
            return emptyList()
        }
        val trie = trieProvider(request.locale) ?: return emptyList()
        if (trie.isEmpty) return emptyList()

        val logits = runner.infer(request.points, request.keyCenters, request.locale) ?: return emptyList()
        if (!logits.isWellFormed()) return emptyList()

        val baseLang = KeyboardLocales.baseLang(request.locale)
        val rawCandidates = runTrieMaskedCtcBeamSearch(logits, trie, baseLang)
        if (rawCandidates.isEmpty()) return emptyList()

        val seen = HashSet<String>(rawCandidates.size)
        val results = ArrayList<SwipeDecodeCandidate>(minOf(request.maxResults, rawCandidates.size))
        for (candidate in rawCandidates) {
            val baseWord = canonicalizer?.invoke(candidate.word, request) ?: candidate.word
            val formatted = if (canonicalizer == null && request.atSentenceStart) {
                SwipePrefixTrie.capitalizeFirst(baseWord, baseLang)
            } else {
                baseWord
            }
            if (formatted.isNotEmpty() && seen.add(formatted)) {
                results += SwipeDecodeCandidate(formatted, candidate.score)
                if (results.size >= request.maxResults) break
            }
        }
        return results
    }

    private class BeamState(
        val prefix: String,
        val node: SwipePrefixTrie.TrieNode,
        var logProbBlank: Double,
        var logProbNonBlank: Double
    ) {
        val logProbTotal: Double
            get() = logSumExp(logProbBlank, logProbNonBlank)
    }

    private fun runTrieMaskedCtcBeamSearch(
        logits: NeuralSwipeLogits,
        trie: SwipePrefixTrie,
        baseLang: String
    ): List<SwipeDecodeCandidate> {
        val alphabet = logits.alphabet
        val charToLogitIndex = HashMap<Char, Int>(alphabet.size)
        for (i in alphabet.indices) {
            val normalized = SwipePrefixTrie.normalizeSwipeChar(alphabet[i], baseLang)
            // Keep first index if caller supplies duplicate normalized entries.
            if (!charToLogitIndex.containsKey(normalized)) {
                charToLogitIndex[normalized] = i
            }
        }
        if (charToLogitIndex.isEmpty()) return emptyList()

        val charLogProbs = DoubleArray(alphabet.size)
        var beams: List<BeamState> = listOf(
            BeamState(
                prefix = "",
                node = trie.root,
                logProbBlank = 0.0,
                logProbNonBlank = NEG_INF
            )
        )

        for (t in 0 until logits.frameCount) {
            val frame = logits.charLogits[t]
            val blankLogit = logits.blankLogits[t]
            val logProbBlank = computeFrameLogSoftmax(frame, blankLogit, charLogProbs)
            if (!logProbBlank.isFinite()) continue

            val nextMap = HashMap<String, BeamState>(beams.size * 4 + 8)

            fun getOrCreate(prefix: String, node: SwipePrefixTrie.TrieNode): BeamState =
                nextMap.getOrPut(prefix) { BeamState(prefix, node, NEG_INF, NEG_INF) }

            for (beam in beams) {
                val pTotal = beam.logProbTotal
                if (pTotal <= NEG_INF) continue

                // 1. Blank transition: keep current prefix unchanged.
                val same = getOrCreate(beam.prefix, beam.node)
                same.logProbBlank = logSumExp(same.logProbBlank, pTotal + logProbBlank)

                // 2. Repeat-collapse transition: emitting the last character while already in non-blank.
                val lastChar = if (beam.prefix.isNotEmpty()) beam.prefix[beam.prefix.length - 1] else null
                if (lastChar != null && beam.logProbNonBlank > NEG_INF) {
                    val lastIdx = charToLogitIndex[lastChar]
                    if (lastIdx != null) {
                        val lp = charLogProbs[lastIdx]
                        if (lp > NEG_INF) {
                            same.logProbNonBlank = logSumExp(same.logProbNonBlank, beam.logProbNonBlank + lp)
                        }
                    }
                }

                // 3. Strictly Trie-masked extensions: only valid child characters in the dictionary trie.
                for ((nextChar, childNode) in beam.node.children) {
                    val logitIdx = charToLogitIndex[nextChar] ?: continue
                    val lp = charLogProbs[logitIdx]
                    if (lp <= NEG_INF) continue

                    // In CTC, extending with the same character requires a preceding blank.
                    val transitionLogProb = if (nextChar == lastChar) {
                        beam.logProbBlank + lp
                    } else {
                        pTotal + lp
                    }
                    if (transitionLogProb <= NEG_INF) continue

                    val extendedPrefix = beam.prefix + nextChar
                    val extendedState = getOrCreate(extendedPrefix, childNode)
                    extendedState.logProbNonBlank = logSumExp(extendedState.logProbNonBlank, transitionLogProb)
                }
            }

            if (nextMap.isEmpty()) return emptyList()

            beams = nextMap.values
                .sortedWith(compareByDescending<BeamState> { it.logProbTotal }.thenBy { it.prefix })
                .take(effectiveBeamWidth)
        }

        return beams
            .asSequence()
            .filter { it.node.isWord && it.prefix.length >= minWordLength }
            .map { beam ->
                val rawLogProb = beam.logProbTotal
                val lengthNorm = beam.prefix.length.toDouble().pow(effectiveLengthNormAlpha)
                val normalizedScore = (rawLogProb / lengthNorm) + (priorWeight * beam.node.weight)
                val displayWord = beam.node.displayForm ?: beam.prefix
                SwipeDecodeCandidate(word = displayWord, score = normalizedScore)
            }
            .sortedWith(compareByDescending<SwipeDecodeCandidate> { it.score }.thenBy { it.word })
            .toList()
    }

    companion object {
        const val DEFAULT_BACKEND_NAME = "neural-swipe-ctc"
        const val DEFAULT_BEAM_WIDTH = 16
        const val DEFAULT_LENGTH_NORM_ALPHA = 0.6
        const val DEFAULT_PRIOR_WEIGHT = 0.05
        const val DEFAULT_MIN_WORD_LENGTH = 2

        private const val NEG_INF = -1.0e30
        private const val SANITIZED_NON_FINITE_LOGIT = -1.0e6

        /**
         * Computes numerically stable log-softmax across all character logits plus [blankLogit].
         * Writes per-character log probabilities into [outCharLogProbs] and returns the blank log probability.
         */
        internal fun computeFrameLogSoftmax(
            charLogits: FloatArray,
            blankLogit: Float,
            outCharLogProbs: DoubleArray
        ): Double {
            var maxVal = sanitizeLogit(blankLogit)
            for (v in charLogits) {
                val s = sanitizeLogit(v)
                if (s > maxVal) maxVal = s
            }
            if (!maxVal.isFinite()) return Double.NaN

            var sumExp = exp(sanitizeLogit(blankLogit) - maxVal)
            for (i in charLogits.indices) {
                sumExp += exp(sanitizeLogit(charLogits[i]) - maxVal)
            }
            if (sumExp <= 0.0 || !sumExp.isFinite()) return Double.NaN

            val logZ = maxVal + ln(sumExp)
            for (i in charLogits.indices) {
                val s = sanitizeLogit(charLogits[i])
                outCharLogProbs[i] = s - logZ
            }
            return sanitizeLogit(blankLogit) - logZ
        }

        private fun sanitizeLogit(value: Float): Double =
            if (value.isFinite()) value.toDouble() else SANITIZED_NON_FINITE_LOGIT

        internal fun logSumExp(a: Double, b: Double): Double {
            if (a <= NEG_INF) return b
            if (b <= NEG_INF) return a
            val hi = if (a >= b) a else b
            val lo = if (a >= b) b else a
            val diff = lo - hi
            return if (diff < -60.0) hi else hi + ln(1.0 + exp(diff))
        }
    }
}

/**
 * Identifies which decoder path produced a swipe decode result.
 */
enum class SwipeDecodeSource {
    NEURAL,
    DTW_FALLBACK
}

/**
 * Diagnostic reason explaining why decoding fell back to geometric DTW.
 * Contains no gesture coordinates, text, or personal data.
 */
enum class SwipeFallbackReason {
    NO_NEURAL_BACKEND,
    BACKEND_UNAVAILABLE,
    LOCALE_UNSUPPORTED,
    EMPTY_RESULT,
    BACKEND_ERROR,
    TIMEOUT,
    LATENCY_BUDGET_EXCEEDED
}

/**
 * Result of a composite swipe decode including the winning candidates and source metadata.
 */
data class SwipeDecodeOutcome(
    val candidates: List<String>,
    val source: SwipeDecodeSource,
    val fallbackReason: SwipeFallbackReason? = null,
    val backendName: String? = null,
    val latencyMs: Double? = null
)

/**
 * Thread-safe rolling ring-buffer tracker for neural swipe decode latencies.
 * Stores only monotonic durations in nanoseconds — never gesture paths, words, or user data.
 */
class SwipeLatencyTracker(
    windowSize: Int = DEFAULT_WINDOW_SIZE,
    private val minSamplesForGate: Int = DEFAULT_MIN_SAMPLES_FOR_GATE,
    private val budgetNanos: Long = DEFAULT_BUDGET_NANOS
) {
    private val effectiveWindowSize: Int = windowSize.coerceAtLeast(1)
    private val samples = LongArray(effectiveWindowSize)
    private val lock = Any()
    private var writeIndex = 0
    private var count = 0

    fun record(durationNanos: Long) {
        val clamped = durationNanos.coerceAtLeast(0L)
        synchronized(lock) {
            samples[writeIndex] = clamped
            writeIndex = (writeIndex + 1) % effectiveWindowSize
            if (count < effectiveWindowSize) count++
        }
    }

    fun sampleCount(): Int = synchronized(lock) { count }

    fun p95Nanos(): Long? = synchronized(lock) {
        if (count == 0) null else percentile95Locked()
    }

    fun p95Millis(): Double? = p95Nanos()?.let { it / NANOS_PER_MILLI }

    fun isOverBudget(): Boolean = synchronized(lock) {
        if (count < minSamplesForGate) false else percentile95Locked() > budgetNanos
    }

    fun reset() {
        synchronized(lock) {
            samples.fill(0L)
            writeIndex = 0
            count = 0
        }
    }

    private fun percentile95Locked(): Long {
        val snapshot = samples.copyOf(count)
        snapshot.sort()
        val idx = (ceil(0.95 * count).toInt() - 1).coerceIn(0, count - 1)
        return snapshot[idx]
    }

    companion object {
        const val DEFAULT_WINDOW_SIZE = 64
        const val DEFAULT_MIN_SAMPLES_FOR_GATE = 20
        const val DEFAULT_BUDGET_MS = 15L
        const val NANOS_PER_MILLI = 1_000_000.0
        const val DEFAULT_BUDGET_NANOS = DEFAULT_BUDGET_MS * 1_000_000L
    }
}

/**
 * Composite swipe decoder that prefers [neuralBackend] when available and supported for the
 * requested locale, falling back immediately and silently to geometric DTW ([dtwFallback]) on
 * unavailability, unsupported locale, empty output, latency budget overrun, timeout, or
 * non-cancellation errors.
 *
 * Guarantees:
 * - Zero network calls, zero telemetry, zero persistent logging of swipe paths or context.
 * - Safe in `privateEditor`, `incognitoMode`, and `IME_FLAG_NO_PERSONALIZED_LEARNING`.
 * - Always propagates [kotlinx.coroutines.CancellationException].
 */
class CompositeSwipeDecoder(
    private val neuralBackend: SwipeDecoderBackend? = null,
    private val dtwFallback: (SwipeDecodeRequest) -> List<String> = { request ->
        SwipeGestureDecoder.decodeSwipeDtw(
            points = request.points,
            keyCenters = request.keyCenters,
            locale = request.locale,
            previousWord = request.previousWord,
            atSentenceStart = request.atSentenceStart,
            blockOffensiveWords = request.blockOffensiveWords
        )
    },
    private val latencyTracker: SwipeLatencyTracker? = null
) : SwipeDecoderBackend {
    override val backendName: String
        get() = neuralBackend?.backendName ?: DTW_BACKEND_NAME

    override val supportedLocales: Set<String>
        get() = emptySet()

    override val isAvailable: Boolean
        get() = true

    override fun decode(request: SwipeDecodeRequest): List<String> =
        decodeWithFallback(request).candidates

    fun decodeWithFallback(request: SwipeDecodeRequest): SwipeDecodeOutcome {
        val maxResults = request.maxResults.coerceAtLeast(0)
        if (maxResults == 0 || request.points.size < 2 || request.keyCenters.isEmpty()) {
            return SwipeDecodeOutcome(
                candidates = emptyList(),
                source = SwipeDecodeSource.DTW_FALLBACK,
                fallbackReason = null,
                backendName = DTW_BACKEND_NAME
            )
        }

        val backend = neuralBackend
        val fallbackReason: SwipeFallbackReason = if (backend == null) {
            SwipeFallbackReason.NO_NEURAL_BACKEND
        } else {
            val isAvailable = runCatchingCancellable { backend.isAvailable }
                .getOrElse {
                    return fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults)
                }
            if (!isAvailable) {
                SwipeFallbackReason.BACKEND_UNAVAILABLE
            } else {
                val isLocaleSupported = runCatchingCancellable { backend.supportsLocale(request.locale) }
                    .getOrElse {
                        return fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults)
                    }
                if (!isLocaleSupported) {
                    SwipeFallbackReason.LOCALE_UNSUPPORTED
                } else {
                    val rawCandidates = runCatchingCancellable { backend.decode(request) }
                        .getOrElse {
                            return fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults)
                        }
                    val cleaned = rawCandidates
                        .asSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(maxResults)
                        .toList()
                    if (cleaned.isNotEmpty()) {
                        return SwipeDecodeOutcome(
                            candidates = cleaned,
                            source = SwipeDecodeSource.NEURAL,
                            fallbackReason = null,
                            backendName = backend.backendName
                        )
                    }
                    SwipeFallbackReason.EMPTY_RESULT
                }
            }
        }

        return fallbackOutcome(request, fallbackReason, maxResults)
    }

    /**
     * Runs neural swipe decoding asynchronously on [dispatcher] (defaulting to
     * [Dispatchers.Default]) under a strict [budgetMs] timeout (defaulting to 15 ms).
     *
     * Short-circuits immediately to DTW when [latencyTracker] reports rolling p95 latency above
     * budget, and falls back to DTW on timeout or non-cancellation errors while always
     * propagating [kotlinx.coroutines.CancellationException].
     */
    suspend fun decodeWithFallbackAsync(
        request: SwipeDecodeRequest,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        budgetMs: Long = SwipeLatencyTracker.DEFAULT_BUDGET_MS
    ): SwipeDecodeOutcome {
        val maxResults = request.maxResults.coerceAtLeast(0)
        if (maxResults == 0 || request.points.size < 2 || request.keyCenters.isEmpty()) {
            return SwipeDecodeOutcome(
                candidates = emptyList(),
                source = SwipeDecodeSource.DTW_FALLBACK,
                fallbackReason = null,
                backendName = DTW_BACKEND_NAME
            )
        }

        val backend = neuralBackend
        if (backend == null) {
            return withContext(dispatcher) {
                fallbackOutcome(request, SwipeFallbackReason.NO_NEURAL_BACKEND, maxResults)
            }
        }
        if (latencyTracker?.isOverBudget() == true) {
            return withContext(dispatcher) {
                fallbackOutcome(request, SwipeFallbackReason.LATENCY_BUDGET_EXCEEDED, maxResults)
            }
        }

        val effectiveBudgetMs = budgetMs.coerceAtLeast(1L)
        val startNanos = System.nanoTime()
        val timedResult: Result<Pair<List<String>?, SwipeFallbackReason?>>? =
            withTimeoutOrNull(effectiveBudgetMs) {
                withContext(dispatcher) {
                    runCatchingCancellable {
                        if (!backend.isAvailable) {
                            return@runCatchingCancellable null to SwipeFallbackReason.BACKEND_UNAVAILABLE
                        }
                        if (!backend.supportsLocale(request.locale)) {
                            return@runCatchingCancellable null to SwipeFallbackReason.LOCALE_UNSUPPORTED
                        }
                        val cleaned = backend.decodeAsync(request)
                            .asSequence()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .take(maxResults)
                            .toList()
                        if (cleaned.isNotEmpty()) {
                            cleaned to null
                        } else {
                            null to SwipeFallbackReason.EMPTY_RESULT
                        }
                    }
                }
            }
        val elapsedNanos = (System.nanoTime() - startNanos).coerceAtLeast(0L)
        val elapsedMs = elapsedNanos / SwipeLatencyTracker.NANOS_PER_MILLI

        if (timedResult == null) {
            latencyTracker?.record(maxOf(elapsedNanos, effectiveBudgetMs * 1_000_000L))
            return withContext(dispatcher) {
                fallbackOutcome(request, SwipeFallbackReason.TIMEOUT, maxResults)
                    .copy(latencyMs = elapsedMs)
            }
        }

        val (cleaned, fallbackReason) = timedResult.getOrElse {
            return withContext(dispatcher) {
                fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults)
                    .copy(latencyMs = elapsedMs)
            }
        }

        if (cleaned != null) {
            latencyTracker?.record(elapsedNanos)
            return SwipeDecodeOutcome(
                candidates = cleaned,
                source = SwipeDecodeSource.NEURAL,
                fallbackReason = null,
                backendName = backend.backendName,
                latencyMs = elapsedMs
            )
        }

        return withContext(dispatcher) {
            fallbackOutcome(request, fallbackReason ?: SwipeFallbackReason.EMPTY_RESULT, maxResults)
                .copy(latencyMs = elapsedMs)
        }
    }

    private fun fallbackOutcome(
        request: SwipeDecodeRequest,
        reason: SwipeFallbackReason,
        maxResults: Int
    ): SwipeDecodeOutcome {
        val dtwCandidates = runCatchingCancellable { dtwFallback(request) }
            .getOrDefault(emptyList())
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(maxResults)
            .toList()
        return SwipeDecodeOutcome(
            candidates = dtwCandidates,
            source = SwipeDecodeSource.DTW_FALLBACK,
            fallbackReason = reason,
            backendName = DTW_BACKEND_NAME
        )
    }

    companion object {
        const val DTW_BACKEND_NAME = "geometric-dtw"
    }
}
