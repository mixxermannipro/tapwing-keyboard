// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class MicroNeuralRerankerTest {

    private fun sampleCandidates(count: Int = 12): List<RerankCandidate> =
        (0 until count).map { idx ->
            RerankCandidate(
                text = "cand$idx",
                baseScore = (count - idx).toDouble(),
                origin = when (idx % 3) {
                    0 -> RerankCandidateOrigin.TRIE_PREFIX
                    1 -> RerankCandidateOrigin.NGRAM_BIGRAM
                    else -> RerankCandidateOrigin.AUTOCORRECT
                }
            )
        }

    private fun validModelInfo(
        diskBytes: Long = 8L * 1024L * 1024L,
        estimatedRamBytes: Long = 16L * 1024L * 1024L
    ): MicroRerankerModelInfo = MicroRerankerModelInfo(
        modelId = "fake-micro-reranker-int8",
        diskBytes = diskBytes,
        estimatedRamBytes = estimatedRamBytes,
        quantization = "INT8",
        runtime = MicroRerankerRuntime.ONNX,
        licenseName = "Apache-2.0"
    )

    private class FakeBackend(
        override val modelInfo: MicroRerankerModelInfo,
        override val isAvailable: Boolean = true,
        private val scorer: (List<RerankCandidate>, RerankContext) -> DoubleArray
    ) : MicroRerankerBackend {
        var callCount: Int = 0
            private set
        var lastCandidateCount: Int = 0
            private set
        var lastContext: RerankContext? = null
            private set
        var closed: Boolean = false
            private set

        override fun scoreCandidates(
            candidates: List<RerankCandidate>,
            context: RerankContext
        ): DoubleArray {
            callCount++
            lastCandidateCount = candidates.size
            lastContext = context
            return scorer(candidates, context)
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun noOpWithoutBackendReturnsExactSameListAndInstances() {
        val reranker = MicroNeuralReranker.noOp()
        val input = sampleCandidates(10)
        val context = RerankContext(precedingWords = listOf("ich", "möchte", "heute"), locale = "de-DE")

        val output = reranker.rerank(input, context)

        assertFalse(reranker.isActive)
        assertSame(input, output)
        for (i in input.indices) {
            assertSame(input[i], output[i])
        }
        val metrics = reranker.metricsSnapshot()
        assertEquals(1L, metrics.totalCalls)
        assertEquals(1L, metrics.noOpCalls)
        assertEquals(0L, metrics.rerankedCalls)
    }

    @Test
    fun unavailableBackendActsAsNoOpWithoutInvokingScorer() {
        val backend = FakeBackend(modelInfo = validModelInfo(), isAvailable = false) { _, _ ->
            error("Must not be called when unavailable")
        }
        val reranker = MicroNeuralReranker(backend = backend)
        val input = sampleCandidates(6)
        val output = reranker.rerank(input, RerankContext(listOf("hello"), "en-US"))

        assertFalse(reranker.isActive)
        assertEquals(0, backend.callCount)
        assertSame(input, output)
    }

    @Test
    fun fakeInt8BackendReranksOnlyTopEightAndPreservesFullSetAndTail() {
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            // Reverse preference strictly inside the scored head.
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)
        val input = sampleCandidates(12)
        val context = RerankContext(precedingWords = listOf("wir", "treffen", "uns"), locale = "de-DE")

        val output = reranker.rerank(input, context)

        assertTrue(reranker.isActive)
        assertEquals(1, backend.callCount)
        assertEquals(8, backend.lastCandidateCount)
        assertEquals(input.size, output.size)
        // Full candidate set preserved with exact same object identities.
        assertEquals(input.toSet(), output.toSet())
        // Top 8 were reversed by the fake backend scores.
        assertEquals(input.subList(0, 8).reversed().map { it.text }, output.subList(0, 8).map { it.text })
        for (i in 0 until 8) {
            assertSame(input[7 - i], output[i])
        }
        // Tail (indices 8..11) stayed strictly untouched in order and identity.
        for (i in 8 until 12) {
            assertSame(input[i], output[i])
        }
    }

    @Test
    fun contextIsTrimmedToLastSixteenNonBlankWords() {
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { (candidates.size - it).toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)
        val words = (1..24).map { "w$it" } + listOf("   ", "")
        val input = sampleCandidates(5)

        reranker.rerank(input, RerankContext(precedingWords = words, locale = "de-DE"))

        val passed = backend.lastContext?.precedingWords
        assertEquals((9..24).map { "w$it" }, passed)
    }

    @Test
    fun memoryGuardRejectsModelsExceedingDiskOrRamBudgets() {
        val oversizeDisk = FakeBackend(
            modelInfo = validModelInfo(
                diskBytes = MicroRerankerSpec.DEFAULT_MAX_DISK_BYTES + 1L,
                estimatedRamBytes = 20L * 1024L * 1024L
            )
        ) { _, _ -> error("Oversize disk model must never execute") }
        val diskReranker = MicroNeuralReranker(backend = oversizeDisk)
        assertFalse(diskReranker.isModelAccepted)
        assertTrue(diskReranker.modelValidation is ModelValidationResult.Rejected)
        assertEquals(
            ModelRejectionReason.DISK_BUDGET_EXCEEDED,
            (diskReranker.modelValidation as ModelValidationResult.Rejected).reason
        )

        val oversizeRam = FakeBackend(
            modelInfo = validModelInfo(
                diskBytes = 10L * 1024L * 1024L,
                estimatedRamBytes = MicroRerankerSpec.DEFAULT_MAX_RAM_BYTES + 1L
            )
        ) { _, _ -> error("Oversize RAM model must never execute") }
        val ramReranker = MicroNeuralReranker(backend = oversizeRam)
        assertFalse(ramReranker.isModelAccepted)
        assertEquals(
            ModelRejectionReason.RAM_BUDGET_EXCEEDED,
            (ramReranker.modelValidation as ModelValidationResult.Rejected).reason
        )

        val input = sampleCandidates(6)
        assertSame(input, diskReranker.rerank(input, RerankContext(listOf("test"), "en-US")))
        assertSame(input, ramReranker.rerank(input, RerankContext(listOf("test"), "en-US")))
        assertEquals(0, oversizeDisk.callCount)
        assertEquals(0, oversizeRam.callCount)

        val estimated = MicroNeuralReranker.estimateRamBytes(diskBytes = 12L * 1024L * 1024L)
        assertTrue(
            "Estimated RAM $estimated must stay below 25 MiB ceiling",
            estimated < MicroRerankerSpec.DEFAULT_MAX_RAM_BYTES
        )

        val invalidZero = MicroNeuralReranker.validateModelSpec(validModelInfo(diskBytes = 0L))
        assertEquals(
            ModelRejectionReason.INVALID_SIZE,
            (invalidZero as ModelValidationResult.Rejected).reason
        )
    }

    @Test
    fun latencyGuardVerifiesFastFakeP95UnderSixMsAndFallsBackOnSlowBackend() {
        val fastBackend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx ->
                if (candidates[idx].text == "cand3") 100.0 else (candidates.size - idx).toDouble()
            }
        }
        val fastReranker = MicroNeuralReranker(backend = fastBackend)
        val input = sampleCandidates(10)
        val ctx = RerankContext(listOf("das", "ist", "ein"), "de-DE")

        repeat(40) {
            val out = fastReranker.rerank(input, ctx)
            assertEquals("cand3", out.first().text)
        }
        val fastMetrics = fastReranker.metricsSnapshot()
        assertEquals(40L, fastMetrics.rerankedCalls)
        assertEquals(0L, fastMetrics.timeoutCalls)
        assertTrue(
            "Expected fake model p95 < 6.0 ms, was ${fastMetrics.p95LatencyMs} ms",
            fastMetrics.p95LatencyMs < 6.0
        )

        // Deterministic slow backend using injected monotonic clock (8.5 ms > 6.0 ms budget).
        val fakeClock = AtomicLong(0L)
        val slowBackend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            fakeClock.addAndGet(8_500_000L)
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val slowReranker = MicroNeuralReranker(
            backend = slowBackend,
            clockNanos = { fakeClock.get() }
        )
        val slowOutput = slowReranker.rerank(input, ctx)
        assertSame(input, slowOutput)
        val slowMetrics = slowReranker.metricsSnapshot()
        assertEquals(1L, slowMetrics.timeoutCalls)
        assertEquals(1L, slowMetrics.fallbackCalls)
        assertEquals(0L, slowMetrics.rerankedCalls)
        assertEquals(8.5, slowMetrics.p95LatencyMs, 0.001)
    }

    @Test
    fun failingAndInvalidScoreBackendsFallBackCleanlyWhileRethrowingCancellation() {
        val input = sampleCandidates(6)
        val ctx = RerankContext(listOf("ich", "bin"), "de-DE")

        val throwingBackend = FakeBackend(modelInfo = validModelInfo()) { _, _ ->
            throw IllegalStateException("ONNX runtime failure")
        }
        val throwingReranker = MicroNeuralReranker(backend = throwingBackend)
        assertSame(input, throwingReranker.rerank(input, ctx))
        assertEquals(1L, throwingReranker.metricsSnapshot().errorCalls)
        assertEquals(1L, throwingReranker.metricsSnapshot().fallbackCalls)

        val wrongSizeBackend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size - 1) { 1.0 }
        }
        assertSame(input, MicroNeuralReranker(backend = wrongSizeBackend).rerank(input, ctx))

        val nanBackend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { if (it == 2) Double.NaN else 1.0 }
        }
        assertSame(input, MicroNeuralReranker(backend = nanBackend).rerank(input, ctx))

        val cancellingBackend = FakeBackend(modelInfo = validModelInfo()) { _, _ ->
            throw CancellationException("Cancelled by caller")
        }
        var cancelled = false
        try {
            MicroNeuralReranker(backend = cancellingBackend).rerank(input, ctx)
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue("CancellationException must never be swallowed", cancelled)
    }

    @Test
    fun rerankingIsDeterministicAndPreservesOrderOnTiesAndCloseDelegatesSafely() {
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx ->
                when (idx) {
                    2, 4 -> 5.0 // tie: original index 2 must stay before 4
                    else -> 1.0 // tie among remaining entries
                }
            }
        }
        val reranker = MicroNeuralReranker(backend = backend)
        val input = sampleCandidates(6)
        val ctx = RerankContext(listOf("guten", "morgen"), "de-DE")

        val first = reranker.rerank(input, ctx)
        val second = reranker.rerank(input, ctx)

        assertEquals(first, second)
        assertEquals(listOf("cand2", "cand4", "cand0", "cand1", "cand3", "cand5"), first.map { it.text })

        reranker.close()
        assertTrue(backend.closed)
    }
}
