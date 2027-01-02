// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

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

    fun decodeWithFallback(
        request: SwipeDecodeRequest,
        rerankContext: SwipeRerankContext? = null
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
        val fallbackReason: SwipeFallbackReason = if (backend == null) {
            SwipeFallbackReason.NO_NEURAL_BACKEND
        } else {
            val isAvailable = runCatchingCancellable { backend.isAvailable }
                .getOrElse {
                    return fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults, rerankContext)
                }
            if (!isAvailable) {
                SwipeFallbackReason.BACKEND_UNAVAILABLE
            } else {
                val isLocaleSupported = runCatchingCancellable { backend.supportsLocale(request.locale) }
                    .getOrElse {
                        return fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults, rerankContext)
                    }
                if (!isLocaleSupported) {
                    SwipeFallbackReason.LOCALE_UNSUPPORTED
                } else {
                    val rawCandidates = runCatchingCancellable { backend.decode(request) }
                        .getOrElse {
                            return fallbackOutcome(request, SwipeFallbackReason.BACKEND_ERROR, maxResults, rerankContext)
                        }
                    val cleaned = rawCandidates
                        .asSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(SwipeContextLmReranker.MAX_POOL_SIZE)
                        .toList()
                    if (cleaned.isNotEmpty()) {
                        val finalCandidates = applyOptionalRerank(cleaned, rerankContext, maxResults)
                        return SwipeDecodeOutcome(
                            candidates = finalCandidates,
                            source = SwipeDecodeSource.NEURAL,
                            fallbackReason = null,
                            backendName = backend.backendName
                        )
                    }
                    SwipeFallbackReason.EMPTY_RESULT
                }
            }
        }

        return fallbackOutcome(request, fallbackReason, maxResults, rerankContext)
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

    private fun applyOptionalRerank(
        cleaned: List<String>,
        rerankContext: SwipeRerankContext?,
        maxResults: Int
    ): List<String> {
        if (rerankContext == null || cleaned.size <= 1) {
            return cleaned.take(maxResults)
        }
        val scored = cleaned.mapIndexed { idx, word ->
            ScoredSwipeCandidate(word = word, baseScore = (cleaned.size - idx).toFloat() / cleaned.size.toFloat())
        }
        return SwipeContextLmReranker.rerank(scored, rerankContext, maxResults = maxResults)
    }

    private fun fallbackOutcome(
        request: SwipeDecodeRequest,
        reason: SwipeFallbackReason,
        maxResults: Int,
        rerankContext: SwipeRerankContext? = null
    ): SwipeDecodeOutcome {
        val dtwCandidates = runCatchingCancellable { dtwFallback(request) }
            .getOrDefault(emptyList())
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(SwipeContextLmReranker.MAX_POOL_SIZE)
            .toList()
        return SwipeDecodeOutcome(
            candidates = applyOptionalRerank(dtwCandidates, rerankContext, maxResults),
            source = SwipeDecodeSource.DTW_FALLBACK,
            fallbackReason = reason,
            backendName = DTW_BACKEND_NAME
        )
    }

    companion object {
        const val DTW_BACKEND_NAME = "geometric-dtw"
    }
}
