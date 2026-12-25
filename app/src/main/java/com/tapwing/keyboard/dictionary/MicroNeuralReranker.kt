// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.util.runCatchingCancellable
import kotlin.math.ceil
import kotlin.math.min

/**
 * Source stage that produced a [RerankCandidate] before neural contextual reranking.
 */
enum class RerankCandidateOrigin {
    TRIE_PREFIX,
    NGRAM_BIGRAM,
    AUTOCORRECT,
    PERSONAL_HISTORY,
    SWIPE,
    OTHER
}

/**
 * Candidate word passed into [MicroNeuralReranker].
 *
 * The reranker never mutates candidate fields and never alters the candidate set;
 * it may only reorder up to the top `maxCandidates` entries.
 */
data class RerankCandidate(
    val text: String,
    val baseScore: Double,
    val origin: RerankCandidateOrigin = RerankCandidateOrigin.OTHER
)

/**
 * Sentence context supplied to [MicroNeuralReranker] for a single keystroke.
 *
 * Implementations must treat this context as ephemeral and must never log, persist,
 * learn from, or transmit [precedingWords] or [currentPrefix].
 */
data class RerankContext(
    val precedingWords: List<String>,
    val locale: String,
    val currentPrefix: String = "",
    val atSentenceStart: Boolean = false
) {
    /**
     * Returns a copy whose [precedingWords] contains at most the last [maxContextWords]
     * non-blank words in chronological order.
     */
    fun trimmed(maxContextWords: Int): RerankContext {
        if (maxContextWords <= 0) {
            return if (precedingWords.isEmpty()) this else copy(precedingWords = emptyList())
        }
        val needsFilter = precedingWords.any { it.isBlank() }
        val nonBlank = if (needsFilter) precedingWords.filter { it.isNotBlank() } else precedingWords
        if (nonBlank.size <= maxContextWords) {
            return if (!needsFilter) this else copy(precedingWords = nonBlank)
        }
        return copy(precedingWords = nonBlank.subList(nonBlank.size - maxContextWords, nonBlank.size).toList())
    }
}

/**
 * Target runtime format for a pluggable INT8 micro-reranker backend.
 */
enum class MicroRerankerRuntime {
    ONNX,
    LITERT,
    OTHER
}

/**
 * Resource and latency guardrails enforced by [MicroNeuralReranker].
 */
data class MicroRerankerSpec(
    val maxDiskBytes: Long = DEFAULT_MAX_DISK_BYTES,
    val maxRamBytes: Long = DEFAULT_MAX_RAM_BYTES,
    val maxLatencyBudgetMs: Double = DEFAULT_MAX_LATENCY_BUDGET_MS,
    val maxCandidates: Int = DEFAULT_MAX_CANDIDATES,
    val maxContextWords: Int = DEFAULT_MAX_CONTEXT_WORDS
) {
    init {
        require(maxDiskBytes > 0L) { "maxDiskBytes must be positive" }
        require(maxRamBytes > 0L) { "maxRamBytes must be positive" }
        require(maxLatencyBudgetMs > 0.0 && maxLatencyBudgetMs.isFinite()) {
            "maxLatencyBudgetMs must be finite and positive"
        }
        require(maxCandidates >= 1) { "maxCandidates must be at least 1" }
        require(maxContextWords >= 0) { "maxContextWords must be non-negative" }
    }

    companion object {
        const val DEFAULT_MAX_DISK_BYTES: Long = 15L * 1024L * 1024L
        const val DEFAULT_MAX_RAM_BYTES: Long = 25L * 1024L * 1024L
        const val DEFAULT_MAX_LATENCY_BUDGET_MS: Double = 6.0
        const val DEFAULT_MAX_CANDIDATES: Int = 8
        const val DEFAULT_MAX_CONTEXT_WORDS: Int = 16
    }
}

/**
 * Static metadata describing a candidate INT8 micro-reranker model before activation.
 */
data class MicroRerankerModelInfo(
    val modelId: String,
    val diskBytes: Long,
    val estimatedRamBytes: Long,
    val quantization: String = "INT8",
    val runtime: MicroRerankerRuntime = MicroRerankerRuntime.ONNX,
    val sha256: String = "",
    val licenseName: String = ""
)

enum class ModelRejectionReason {
    INVALID_SIZE,
    DISK_BUDGET_EXCEEDED,
    RAM_BUDGET_EXCEEDED
}

sealed interface ModelValidationResult {
    data object Accepted : ModelValidationResult
    data class Rejected(val reason: ModelRejectionReason, val detail: String) : ModelValidationResult
}

/**
 * Pure JVM privacy and power-efficiency flags checked strictly before reading sentence context
 * or invoking any [MicroRerankerBackend].
 */
data class RerankerGuardContext(
    val privateEditor: Boolean = false,
    val incognitoMode: Boolean = false,
    val isPasswordField: Boolean = false,
    val isUrlField: Boolean = false,
    val isEmailField: Boolean = false,
    val noPersonalizedLearning: Boolean = false,
    val isPowerSaveMode: Boolean = false
) {
    /**
     * Returns `true` only when every privacy and power-save gate permits neural reranking.
     */
    val allowsReranking: Boolean
        get() = !privateEditor &&
            !incognitoMode &&
            !isPasswordField &&
            !isUrlField &&
            !isEmailField &&
            !noPersonalizedLearning &&
            !isPowerSaveMode

    companion object {
        val DEFAULT: RerankerGuardContext = RerankerGuardContext()
    }
}

/**
 * Pure JVM snapshot of numeric reranker metrics. Contains zero user text or context.
 */
data class RerankerMetricsSnapshot(
    val totalCalls: Long,
    val rerankedCalls: Long,
    val noOpCalls: Long,
    val fallbackCalls: Long,
    val timeoutCalls: Long,
    val errorCalls: Long,
    val sampleCount: Int,
    val lastLatencyMs: Double,
    val p95LatencyMs: Double
)

/**
 * Pluggable CPU inference backend (e.g., ONNX Runtime or LiteRT INT8 subword scorer).
 *
 * Pure JVM contract with zero Android dependencies so backends can be swapped or mocked
 * cleanly in unit tests.
 */
interface MicroRerankerBackend {
    val modelInfo: MicroRerankerModelInfo
    val isAvailable: Boolean

    /**
     * Scores [candidates] (at most `spec.maxCandidates`) using [context] (already trimmed to
     * at most `spec.maxContextWords` preceding words).
     *
     * Must return one finite score per candidate aligned by index; higher scores rank earlier.
     */
    fun scoreCandidates(
        candidates: List<RerankCandidate>,
        context: RerankContext
    ): DoubleArray

    /**
     * Releases any native runtime resources (e.g. on `ACTION_SCREEN_OFF`).
     */
    fun close() {}
}

/**
 * Optional INT8 subword micro-neural reranker orchestrator with strict invariants:
 * - **No-Op contract:** When no backend is installed, unavailable, or rejected by memory guards,
 *   returns the exact input list reference unchanged (same order, same instances).
 * - **Top-K constraint:** Never adds, removes, or mutates candidates; only reorders up to
 *   `spec.maxCandidates` (default 8) leading entries using at most `spec.maxContextWords`
 *   (default 16) preceding words.
 * - **Memory & latency guards:** Rejects models exceeding `maxDiskBytes` (15 MiB) or
 *   `maxRamBytes` (25 MiB), tracks rolling p95 latency, and falls back to the original order
 *   on latency budget overruns, invalid scores, or non-cancellation errors.
 * - **Privacy & offline guarantee:** Zero network access, zero telemetry, zero context retention.
 */
class MicroNeuralReranker(
    private val backend: MicroRerankerBackend? = null,
    val spec: MicroRerankerSpec = MicroRerankerSpec(),
    private val latencyWindowSize: Int = DEFAULT_LATENCY_WINDOW_SIZE,
    private val clockNanos: () -> Long = System::nanoTime
) {
    init {
        require(latencyWindowSize >= 1) { "latencyWindowSize must be at least 1" }
    }

    val modelValidation: ModelValidationResult = backend?.let { validateModelSpec(it.modelInfo, spec) }
        ?: ModelValidationResult.Rejected(ModelRejectionReason.INVALID_SIZE, "No backend configured")

    val isModelAccepted: Boolean
        get() = backend != null && modelValidation is ModelValidationResult.Accepted

    val isActive: Boolean
        get() = backend != null && isModelAccepted && backend.isAvailable

    private val metricsLock = Any()
    private val latencySamplesMs = DoubleArray(latencyWindowSize)
    private var sampleWriteIndex: Int = 0
    private var sampleCount: Int = 0
    private var lastLatencyMs: Double = 0.0
    private var totalCalls: Long = 0L
    private var rerankedCalls: Long = 0L
    private var noOpCalls: Long = 0L
    private var fallbackCalls: Long = 0L
    private var timeoutCalls: Long = 0L
    private var errorCalls: Long = 0L

    /**
     * Optionally reorders up to the first `spec.maxCandidates` entries of [candidates]
     * based on [context]. Evaluates [guardContext] strictly before trimming context or
     * invoking the backend. Never mutates the candidate set or returns a different tail.
     */
    fun rerank(
        candidates: List<RerankCandidate>,
        context: RerankContext,
        guardContext: RerankerGuardContext = RerankerGuardContext.DEFAULT
    ): List<RerankCandidate> = rerankInternal(
        candidates = candidates,
        guardContext = guardContext,
        contextProvider = { context }
    )

    /**
     * Lazily invokes [contextProvider] only after all privacy, power-save, model, and
     * candidate-count guards pass. In blocked fields or power-save mode, [contextProvider]
     * and the backend are never called.
     */
    fun rerank(
        candidates: List<RerankCandidate>,
        guardContext: RerankerGuardContext,
        contextProvider: () -> RerankContext
    ): List<RerankCandidate> = rerankInternal(
        candidates = candidates,
        guardContext = guardContext,
        contextProvider = contextProvider
    )

    private fun rerankInternal(
        candidates: List<RerankCandidate>,
        guardContext: RerankerGuardContext,
        contextProvider: () -> RerankContext
    ): List<RerankCandidate> {
        if (!guardContext.allowsReranking) {
            recordNoOp()
            return candidates
        }

        val activeBackend = backend
        if (activeBackend == null || !isModelAccepted || !activeBackend.isAvailable || candidates.size <= 1) {
            recordNoOp()
            return candidates
        }

        val topCount = min(candidates.size, spec.maxCandidates)
        val head = if (candidates.size > topCount) {
            ArrayList(candidates.subList(0, topCount))
        } else {
            candidates
        }
        val trimmedContext = contextProvider().trimmed(spec.maxContextWords)

        val startNanos = clockNanos()
        val scoreResult = runCatchingCancellable {
            activeBackend.scoreCandidates(head, trimmedContext)
        }
        val elapsedMs = ((clockNanos() - startNanos).coerceAtLeast(0L)) / NANOS_PER_MILLISECOND

        val scores = scoreResult.getOrElse {
            recordError(elapsedMs)
            return candidates
        }

        if (elapsedMs > spec.maxLatencyBudgetMs) {
            recordTimeout(elapsedMs)
            return candidates
        }

        if (scores.size != topCount || !allFinite(scores)) {
            recordError(elapsedMs)
            return candidates
        }

        recordReranked(elapsedMs)

        val order = stableDescendingOrder(scores)
        var orderChanged = false
        for (i in 0 until topCount) {
            if (order[i] != i) {
                orderChanged = true
                break
            }
        }
        if (!orderChanged) {
            return candidates
        }

        val reordered = ArrayList<RerankCandidate>(candidates.size)
        for (i in 0 until topCount) {
            reordered.add(candidates[order[i]])
        }
        for (i in topCount until candidates.size) {
            reordered.add(candidates[i])
        }
        return reordered
    }

    /**
     * Returns an immutable snapshot of numeric call counters and rolling latency stats.
     */
    fun metricsSnapshot(): RerankerMetricsSnapshot = synchronized(metricsLock) {
        val p95 = computePercentileMs(latencySamplesMs, sampleCount, P95_QUANTILE)
        RerankerMetricsSnapshot(
            totalCalls = totalCalls,
            rerankedCalls = rerankedCalls,
            noOpCalls = noOpCalls,
            fallbackCalls = fallbackCalls,
            timeoutCalls = timeoutCalls,
            errorCalls = errorCalls,
            sampleCount = sampleCount,
            lastLatencyMs = lastLatencyMs,
            p95LatencyMs = p95
        )
    }

    /**
     * Clears rolling latency samples and counters.
     */
    fun resetMetrics() = synchronized(metricsLock) {
        latencySamplesMs.fill(0.0)
        sampleWriteIndex = 0
        sampleCount = 0
        lastLatencyMs = 0.0
        totalCalls = 0L
        rerankedCalls = 0L
        noOpCalls = 0L
        fallbackCalls = 0L
        timeoutCalls = 0L
        errorCalls = 0L
    }

    /**
     * Releases resources owned by the configured backend, ignoring non-cancellation errors.
     */
    fun close() {
        val activeBackend = backend ?: return
        runCatchingCancellable {
            activeBackend.close()
        }
    }

    private fun recordNoOp() = synchronized(metricsLock) {
        totalCalls++
        noOpCalls++
    }

    private fun recordReranked(elapsedMs: Double) = synchronized(metricsLock) {
        totalCalls++
        rerankedCalls++
        recordSampleLocked(elapsedMs)
    }

    private fun recordTimeout(elapsedMs: Double) = synchronized(metricsLock) {
        totalCalls++
        fallbackCalls++
        timeoutCalls++
        recordSampleLocked(elapsedMs)
    }

    private fun recordError(elapsedMs: Double) = synchronized(metricsLock) {
        totalCalls++
        fallbackCalls++
        errorCalls++
        recordSampleLocked(elapsedMs)
    }

    private fun recordSampleLocked(elapsedMs: Double) {
        lastLatencyMs = elapsedMs
        latencySamplesMs[sampleWriteIndex] = elapsedMs
        sampleWriteIndex = (sampleWriteIndex + 1) % latencyWindowSize
        if (sampleCount < latencyWindowSize) {
            sampleCount++
        }
    }

    companion object {
        const val DEFAULT_LATENCY_WINDOW_SIZE: Int = 64
        private const val NANOS_PER_MILLISECOND: Double = 1_000_000.0
        private const val P95_QUANTILE: Double = 0.95

        /**
         * Returns a strict no-op reranker with no backend attached.
         */
        fun noOp(spec: MicroRerankerSpec = MicroRerankerSpec()): MicroNeuralReranker =
            MicroNeuralReranker(backend = null, spec = spec)

        /**
         * Validates a model's disk and estimated RAM footprint against [spec].
         */
        fun validateModelSpec(
            modelInfo: MicroRerankerModelInfo,
            spec: MicroRerankerSpec = MicroRerankerSpec()
        ): ModelValidationResult {
            if (modelInfo.diskBytes <= 0L || modelInfo.estimatedRamBytes <= 0L) {
                return ModelValidationResult.Rejected(
                    reason = ModelRejectionReason.INVALID_SIZE,
                    detail = "Model sizes must be positive (disk=${modelInfo.diskBytes}, ram=${modelInfo.estimatedRamBytes})"
                )
            }
            if (modelInfo.diskBytes > spec.maxDiskBytes) {
                return ModelValidationResult.Rejected(
                    reason = ModelRejectionReason.DISK_BUDGET_EXCEEDED,
                    detail = "Model disk size ${modelInfo.diskBytes} exceeds limit ${spec.maxDiskBytes}"
                )
            }
            if (modelInfo.estimatedRamBytes > spec.maxRamBytes) {
                return ModelValidationResult.Rejected(
                    reason = ModelRejectionReason.RAM_BUDGET_EXCEEDED,
                    detail = "Estimated RAM ${modelInfo.estimatedRamBytes} exceeds limit ${spec.maxRamBytes}"
                )
            }
            return ModelValidationResult.Accepted
        }

        /**
         * Conservative RAM estimate for a quantized CPU model including runtime arena overhead.
         */
        fun estimateRamBytes(
            diskBytes: Long,
            overheadFactor: Double = 1.5,
            runtimeArenaBytes: Long = 2L * 1024L * 1024L
        ): Long {
            if (diskBytes <= 0L) return 0L
            require(overheadFactor >= 1.0 && overheadFactor.isFinite()) {
                "overheadFactor must be finite and >= 1.0"
            }
            require(runtimeArenaBytes >= 0L) {
                "runtimeArenaBytes must be non-negative"
            }
            return ceil(diskBytes.toDouble() * overheadFactor).toLong() + runtimeArenaBytes
        }

        private fun allFinite(scores: DoubleArray): Boolean {
            for (value in scores) {
                if (!value.isFinite()) return false
            }
            return true
        }

        /**
         * Returns indices `0 until scores.size` sorted stably in descending score order.
         * Ties keep their original relative order.
         */
        private fun stableDescendingOrder(scores: DoubleArray): IntArray {
            val order = IntArray(scores.size) { it }
            for (i in 1 until order.size) {
                val key = order[i]
                val keyScore = scores[key]
                var j = i - 1
                while (j >= 0 && keyScore > scores[order[j]]) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = key
            }
            return order
        }

        private fun computePercentileMs(samples: DoubleArray, count: Int, quantile: Double): Double {
            if (count <= 0) return 0.0
            val copy = samples.copyOf(count)
            copy.sort()
            val rank = ceil(quantile * count).toInt().coerceIn(1, count)
            return copy[rank - 1]
        }
    }
}
