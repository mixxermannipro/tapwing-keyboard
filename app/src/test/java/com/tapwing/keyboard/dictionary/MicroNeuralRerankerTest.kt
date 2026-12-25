// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ime.FakeTextTarget
import com.tapwing.keyboard.ime.ImeUiState
import com.tapwing.keyboard.ime.ResolvedImeAction
import com.tapwing.keyboard.ime.TextInputCoordinator
import com.tapwing.keyboard.ime.TextInputHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

    @Test
    fun pipelineRerankTopCandidatesBypassesBelowEightContextWordsIncludingBlanks() {
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)
        val input = sampleCandidates(10)

        // 0 words
        val outZero = CandidateRanker.rerankTopCandidates(
            candidates = input,
            precedingWords = emptyList(),
            locale = "de-DE",
            microReranker = reranker
        )
        assertSame(input, outZero)

        // 7 non-blank words + blanks must still bypass (< 8 threshold)
        val outSeven = CandidateRanker.rerankTopCandidates(
            candidates = input,
            precedingWords = listOf("eins", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "  ", ""),
            locale = "de-DE",
            microReranker = reranker
        )
        assertSame(input, outSeven)
        assertEquals(0, backend.callCount)

        // Exactly 8 non-blank words activates reranking of Top-8 only
        val eightWords = listOf("eins", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht")
        val outEight = CandidateRanker.rerankTopCandidates(
            candidates = input,
            precedingWords = eightWords,
            locale = "de-DE",
            microReranker = reranker
        )
        assertEquals(1, backend.callCount)
        assertEquals(8, backend.lastCandidateCount)
        assertEquals(input.toSet(), outEight.toSet())
        assertEquals(input.subList(0, 8).reversed().map { it.text }, outEight.subList(0, 8).map { it.text })
        for (i in 8 until 10) {
            assertSame(input[i], outEight[i])
        }
    }

    @Test
    fun pipelineRerankTopCandidatesCapsAtEightEvenWithLargerSpecAndIsDeterministic() {
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val largerSpecReranker = MicroNeuralReranker(
            backend = backend,
            spec = MicroRerankerSpec(maxCandidates = 12)
        )
        val input = sampleCandidates(12)
        val contextWords = listOf("w1", "w2", "w3", "w4", "w5", "w6", "w7", "w8", "w9")

        val first = CandidateRanker.rerankTopCandidates(input, contextWords, "en-US", largerSpecReranker)
        val second = CandidateRanker.rerankTopCandidates(input, contextWords, "en-US", largerSpecReranker)

        assertEquals(first, second)
        assertEquals(8, backend.lastCandidateCount)
        assertEquals(input.toSet(), first.toSet())
        assertEquals(input.subList(0, 8).reversed().map { it.text }, first.subList(0, 8).map { it.text })
        for (i in 8 until 12) {
            assertSame(input[i], first[i])
        }
    }

    @Test
    fun blendNextWordCandidatesSupportsNullNoOpThresholdAndTopEightSetPreservation() {
        val contextual = (0 until 12).map { "word$it" }
        val learned = listOf("word0" to 0.9, "word1" to 0.8)
        val staticBigrams = listOf(BigramScore("word2", 180), BigramScore("word3", 120))
        val baseline = CandidateRanker.blendNextWordCandidates(
            learnedScored = learned,
            contextual = contextual,
            staticBigrams = staticBigrams
        )
        val withNull = CandidateRanker.blendNextWordCandidates(
            learnedScored = learned,
            contextual = contextual,
            staticBigrams = staticBigrams,
            microReranker = null,
            precedingWords = (1..10).map { "ctx$it" },
            locale = "de-DE"
        )
        assertEquals(baseline, withNull)

        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)

        // Fewer than 8 context words -> old ranker verbatim, backend never invoked
        val underThreshold = CandidateRanker.blendNextWordCandidates(
            learnedScored = learned,
            contextual = contextual,
            staticBigrams = staticBigrams,
            microReranker = reranker,
            precedingWords = (1..7).map { "ctx$it" },
            locale = "de-DE"
        )
        assertEquals(baseline, underThreshold)
        assertEquals(0, backend.callCount)

        // 8+ context words -> Top-8 reversed, full set preserved, tail untouched, deterministic
        val contextEightPlus = (1..9).map { "ctx$it" }
        val first = CandidateRanker.blendNextWordCandidates(
            learnedScored = learned,
            contextual = contextual,
            staticBigrams = staticBigrams,
            microReranker = reranker,
            precedingWords = contextEightPlus,
            locale = "de-DE"
        )
        val second = CandidateRanker.blendNextWordCandidates(
            learnedScored = learned,
            contextual = contextual,
            staticBigrams = staticBigrams,
            microReranker = reranker,
            precedingWords = contextEightPlus,
            locale = "de-DE"
        )
        assertEquals(first, second)
        assertEquals(2, backend.callCount)
        assertEquals(8, backend.lastCandidateCount)
        assertEquals(baseline.toSet(), first.toSet())
        assertEquals(baseline.subList(0, 8).reversed(), first.subList(0, 8))
        assertEquals(baseline.subList(8, baseline.size), first.subList(8, first.size))
    }

    @Test
    fun extractPrecedingContextWordsPreservesOrderAndExcludesTrailingPartialWord() {
        val text = "Hallo! Wir treffen uns heute abend im kleinen Cafe am Bahnhof in München bei st"
        val endExclusive = text.length - 2 // exclude incomplete "st"
        val words = CandidateRanker.extractPrecedingContextWords(text, endExclusive)
        assertEquals(
            listOf(
                "Hallo", "Wir", "treffen", "uns", "heute", "abend", "im", "kleinen",
                "Cafe", "am", "Bahnhof", "in", "München", "bei"
            ),
            words
        )

        val allWords = listOf(
            "eins", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht",
            "neun", "zehn", "elf", "zwölf", "dreizehn", "vierzehn", "fünfzehn", "sechzehn",
            "siebzehn", "achtzehn", "neunzehn", "zwanzig", "einundzwanzig", "zweiundzwanzig"
        )
        val longText = allWords.joinToString(" ") + " "
        assertEquals(allWords.takeLast(16), CandidateRanker.extractPrecedingContextWords(longText))
    }

    @Test
    fun suggestionEngineUsesRerankerOnlyWithEightPlusWordsAndPreservesNullBaseline() {
        // Typed-word scenario with 8+ preceding words where prefix "st" yields >3 candidates.
        val longSentencePrefix = "ich gehe heute abend mit meinen freunden in die st"
        val shortSentencePrefix = "ich gehe heute abend mit meinen freunden st" // 7 preceding words

        val baselineLong = SuggestionEngine.suggestionsFor(
            textBeforeCursor = longSentencePrefix,
            locale = "de-DE"
        )
        val nullRerankerLong = SuggestionEngine.suggestionsFor(
            textBeforeCursor = longSentencePrefix,
            locale = "de-DE",
            microReranker = null
        )
        assertEquals(baselineLong, nullRerankerLong)

        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            // Promote the last candidate in the Top-8 head to rank #1.
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)

        // Short sentence (7 preceding words) -> bypass reranker completely
        val baselineShort = SuggestionEngine.suggestionsFor(
            textBeforeCursor = shortSentencePrefix,
            locale = "de-DE"
        )
        val shortWithReranker = SuggestionEngine.suggestionsFor(
            textBeforeCursor = shortSentencePrefix,
            locale = "de-DE",
            microReranker = reranker
        )
        assertEquals(baselineShort, shortWithReranker)
        assertEquals(0, backend.callCount)

        // Long sentence (9 preceding words) -> invokes reranker on up to Top-8 candidates deterministically
        val rerankedFirst = SuggestionEngine.suggestionsFor(
            textBeforeCursor = longSentencePrefix,
            locale = "de-DE",
            microReranker = reranker
        )
        val rerankedSecond = SuggestionEngine.suggestionsFor(
            textBeforeCursor = longSentencePrefix,
            locale = "de-DE",
            microReranker = reranker
        )
        assertEquals(rerankedFirst, rerankedSecond)
        assertTrue("Expected reranker to be invoked with >= 8 context words", backend.callCount >= 2)
        assertTrue("Expected Top-8 candidate cap", backend.lastCandidateCount in 2..8)
        assertEquals(9, backend.lastContext?.precedingWords?.size)
        if (backend.lastCandidateCount > 3 && baselineLong.size == 3) {
            assertTrue(
                "Expected reversed Top-8 to change Top-3 when >3 candidates exist",
                rerankedFirst.map { it.text } != baselineLong.map { it.text }
            )
        }
    }

    @Test
    fun suggestionEngineNextWordReranksWithEightPlusWordsAndBypassesBelowEight() {
        val longContext = "ich weiß dass wir heute abend noch mal nach "
        val shortContext = "wir treffen uns heute abend nach "
        val baselineLong = SuggestionEngine.suggestionsFor(
            textBeforeCursor = longContext,
            locale = "de-DE"
        )
        val baselineShort = SuggestionEngine.suggestionsFor(
            textBeforeCursor = shortContext,
            locale = "de-DE"
        )

        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)

        val shortResult = SuggestionEngine.suggestionsFor(
            textBeforeCursor = shortContext,
            locale = "de-DE",
            microReranker = reranker
        )
        assertEquals(baselineShort, shortResult)
        assertEquals(0, backend.callCount)

        val longResult = SuggestionEngine.suggestionsFor(
            textBeforeCursor = longContext,
            locale = "de-DE",
            microReranker = reranker
        )
        assertEquals(3, longResult.size.coerceAtMost(3))
        if (baselineLong.size >= 2) {
            assertEquals(1, backend.callCount)
            assertTrue(backend.lastCandidateCount <= 8)
            assertEquals(9, backend.lastContext?.precedingWords?.size)
        }
    }

    @Test
    fun directRerankerBypassesEveryPrivacyAndPowerSaveGuardWithZeroBackendAndContextReads() {
        val blockedGuards = listOf(
            "privateEditor" to RerankerGuardContext(privateEditor = true),
            "incognitoMode" to RerankerGuardContext(incognitoMode = true),
            "isPasswordField" to RerankerGuardContext(isPasswordField = true),
            "isUrlField" to RerankerGuardContext(isUrlField = true),
            "isEmailField" to RerankerGuardContext(isEmailField = true),
            "noPersonalizedLearning" to RerankerGuardContext(noPersonalizedLearning = true),
            "isPowerSaveMode" to RerankerGuardContext(isPowerSaveMode = true),
            "combined" to RerankerGuardContext(privateEditor = true, isPowerSaveMode = true)
        )
        val input = sampleCandidates(10)
        val context = RerankContext(
            precedingWords = (1..10).map { "word$it" },
            locale = "de-DE"
        )
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)

        var expectedNoOps = 0L
        for ((label, guard) in blockedGuards) {
            assertFalse("Guard $label must block reranking", guard.allowsReranking)
            val directOut = reranker.rerank(input, context, guardContext = guard)
            expectedNoOps++
            assertSame("Guard $label must preserve exact input list", input, directOut)
            assertEquals("Guard $label must not invoke backend", 0, backend.callCount)

            var contextReads = 0
            val lazyOut = reranker.rerank(input, guard) {
                contextReads++
                context
            }
            expectedNoOps++
            assertSame("Lazy guard $label must preserve exact input list", input, lazyOut)
            assertEquals("Lazy guard $label must never read context", 0, contextReads)
            assertEquals("Lazy guard $label must not invoke backend", 0, backend.callCount)
        }

        val blockedMetrics = reranker.metricsSnapshot()
        assertEquals(expectedNoOps, blockedMetrics.totalCalls)
        assertEquals(expectedNoOps, blockedMetrics.noOpCalls)
        assertEquals(0L, blockedMetrics.rerankedCalls)

        // Positive control: default guard permits reranking and reads context exactly once.
        var allowedContextReads = 0
        val allowedOut = reranker.rerank(input, RerankerGuardContext.DEFAULT) {
            allowedContextReads++
            context
        }
        assertEquals(1, allowedContextReads)
        assertEquals(1, backend.callCount)
        assertEquals(input.subList(0, 8).reversed().map { it.text }, allowedOut.subList(0, 8).map { it.text })
        assertEquals(1L, reranker.metricsSnapshot().rerankedCalls)
    }

    @Test
    fun suggestionEngineTypedWordBypassesRerankerInEveryBlockedFieldAndPowerSaveMode() {
        val text = "ich gehe heute abend mit meinen freunden in die st"
        val cases = listOf(
            BlockedSuggestionCase("privateEditor", privateEditor = true),
            BlockedSuggestionCase("incognitoMode", incognitoMode = true),
            BlockedSuggestionCase("isPasswordField", isPasswordField = true),
            BlockedSuggestionCase("isUrlField", isUrlField = true),
            BlockedSuggestionCase("isEmailField", isEmailField = true),
            BlockedSuggestionCase("smartFieldEmail", smartFieldType = SmartFieldType.EMAIL),
            BlockedSuggestionCase("smartFieldWebsite", smartFieldType = SmartFieldType.WEBSITE),
            BlockedSuggestionCase("noPersonalizedLearning", noPersonalizedLearning = true),
            BlockedSuggestionCase("isPowerSaveMode", isPowerSaveMode = true)
        )

        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)

        // Positive control proves the test prompt actually triggers reranking when unguarded.
        val unguardedBaseline = SuggestionEngine.suggestionsFor(textBeforeCursor = text, locale = "de-DE")
        val unguardedReranked = SuggestionEngine.suggestionsFor(
            textBeforeCursor = text,
            locale = "de-DE",
            microReranker = reranker
        )
        assertTrue("Expected positive control to call backend", backend.callCount >= 1)
        if (backend.lastCandidateCount > 3 && unguardedBaseline.size == 3) {
            assertTrue(
                "Expected unguarded reranking to change order",
                unguardedReranked.map { it.text } != unguardedBaseline.map { it.text }
            )
        }

        for (case in cases) {
            val callsBefore = backend.callCount
            val metricsBefore = reranker.metricsSnapshot()
            val baseline = SuggestionEngine.suggestionsFor(
                textBeforeCursor = text,
                locale = "de-DE",
                isEmailField = case.isEmailField,
                isUrlField = case.isUrlField,
                smartFieldType = case.smartFieldType,
                privateEditor = case.privateEditor,
                incognitoMode = case.incognitoMode,
                isPasswordField = case.isPasswordField,
                noPersonalizedLearning = case.noPersonalizedLearning,
                isPowerSaveMode = case.isPowerSaveMode
            )
            val withReranker = SuggestionEngine.suggestionsFor(
                textBeforeCursor = text,
                locale = "de-DE",
                isEmailField = case.isEmailField,
                isUrlField = case.isUrlField,
                smartFieldType = case.smartFieldType,
                microReranker = reranker,
                privateEditor = case.privateEditor,
                incognitoMode = case.incognitoMode,
                isPasswordField = case.isPasswordField,
                noPersonalizedLearning = case.noPersonalizedLearning,
                isPowerSaveMode = case.isPowerSaveMode
            )
            assertEquals("Case ${case.label} must preserve exact pre-rerank order", baseline, withReranker)
            assertEquals("Case ${case.label} must make 0 backend calls", callsBefore, backend.callCount)
            assertEquals(
                "Case ${case.label} must not record reranker invocation",
                metricsBefore.totalCalls,
                reranker.metricsSnapshot().totalCalls
            )
        }
    }

    @Test
    fun suggestionEngineNextWordBypassesRerankerInEveryBlockedFieldAndPowerSaveMode() {
        val text = "ich weiß dass wir heute abend noch mal nach "
        val cases = listOf(
            BlockedSuggestionCase("privateEditor", privateEditor = true),
            BlockedSuggestionCase("incognitoMode", incognitoMode = true),
            BlockedSuggestionCase("isPasswordField", isPasswordField = true),
            BlockedSuggestionCase("isUrlField", isUrlField = true),
            BlockedSuggestionCase("isEmailField", isEmailField = true),
            BlockedSuggestionCase("smartFieldEmail", smartFieldType = SmartFieldType.EMAIL),
            BlockedSuggestionCase("smartFieldWebsite", smartFieldType = SmartFieldType.WEBSITE),
            BlockedSuggestionCase("noPersonalizedLearning", noPersonalizedLearning = true),
            BlockedSuggestionCase("isPowerSaveMode", isPowerSaveMode = true)
        )

        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)

        // Positive control for next-word path.
        val baselineOpen = SuggestionEngine.suggestionsFor(textBeforeCursor = text, locale = "de-DE")
        SuggestionEngine.suggestionsFor(
            textBeforeCursor = text,
            locale = "de-DE",
            microReranker = reranker
        )
        if (baselineOpen.size >= 2) {
            assertEquals("Expected positive control to call backend", 1, backend.callCount)
        }

        for (case in cases) {
            val callsBefore = backend.callCount
            val metricsBefore = reranker.metricsSnapshot()
            val baseline = SuggestionEngine.suggestionsFor(
                textBeforeCursor = text,
                locale = "de-DE",
                isEmailField = case.isEmailField,
                isUrlField = case.isUrlField,
                smartFieldType = case.smartFieldType,
                privateEditor = case.privateEditor,
                incognitoMode = case.incognitoMode,
                isPasswordField = case.isPasswordField,
                noPersonalizedLearning = case.noPersonalizedLearning,
                isPowerSaveMode = case.isPowerSaveMode
            )
            val withReranker = SuggestionEngine.suggestionsFor(
                textBeforeCursor = text,
                locale = "de-DE",
                isEmailField = case.isEmailField,
                isUrlField = case.isUrlField,
                smartFieldType = case.smartFieldType,
                microReranker = reranker,
                privateEditor = case.privateEditor,
                incognitoMode = case.incognitoMode,
                isPasswordField = case.isPasswordField,
                noPersonalizedLearning = case.noPersonalizedLearning,
                isPowerSaveMode = case.isPowerSaveMode
            )
            assertEquals("Case ${case.label} must preserve exact pre-rerank order", baseline, withReranker)
            assertEquals("Case ${case.label} must make 0 backend calls", callsBefore, backend.callCount)
            assertEquals(
                "Case ${case.label} must not record reranker invocation",
                metricsBefore.totalCalls,
                reranker.metricsSnapshot().totalCalls
            )
        }
    }

    private data class BlockedSuggestionCase(
        val label: String,
        val privateEditor: Boolean = false,
        val incognitoMode: Boolean = false,
        val isPasswordField: Boolean = false,
        val isUrlField: Boolean = false,
        val isEmailField: Boolean = false,
        val smartFieldType: SmartFieldType = SmartFieldType.NONE,
        val noPersonalizedLearning: Boolean = false,
        val isPowerSaveMode: Boolean = false
    )

    @Test
    fun textInputCoordinatorForwardsPrivacyPowerSaveAndStaticBigramsToSuggestionEngine() = runBlocking {
        val longText = "ich gehe heute abend mit meinen freunden in die st"
        val backend = FakeBackend(modelInfo = validModelInfo()) { candidates, _ ->
            DoubleArray(candidates.size) { idx -> idx.toDouble() }
        }
        val reranker = MicroNeuralReranker(backend = backend)
        val deNgramTable = StaticNgramStore.parseLines(
            "de",
            sequenceOf("ihr\tseid\t220", "ihr\tseit\t15")
        )

        class CoordinatorTestHost(
            override var currentPrefs: TapwingPrefs,
            override var editorSnapshot: EditorSessionSnapshot,
            override var uiState: ImeUiState = ImeUiState()
        ) : TextInputHost {
            override val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            override val resolvedImeAction: ResolvedImeAction = ResolvedImeAction(editorSnapshot.imeActionLabel, true)
            override fun updateUiState(transform: (ImeUiState) -> ImeUiState) {
                uiState = transform(uiState)
            }
            override fun dictionaryStoreOrNull(): AdaptiveDictionaryStore? = null
            override fun offlinePack(locale: String): LoadedDictionaryPack? = null
            override fun statsStoreOrNull(): TypingStatsStore? = null
            override fun latestClipboardText(): String = ""
            override fun lastVoiceInsertedWords(): Set<String> = emptySet()
            override fun isUserUnlocked(): Boolean = false
            override fun onClearVoiceError() {}
            override fun onDismissRegularPasteChip() {}
            override fun onToggleLocale() {}
            override fun onResetWritingRequest() {}
            override fun defaultUndoLabel(): String = "Undo"
            fun close() = scope.cancel()
        }

        suspend fun awaitSuggestions(host: CoordinatorTestHost): List<SuggestionChip> {
            repeat(100) {
                if (host.uiState.suggestions.isNotEmpty()) return host.uiState.suggestions
                delay(10L)
            }
            return host.uiState.suggestions
        }

        val coord = TextInputCoordinator(
            staticNgramTableProvider = { lang -> if (lang.startsWith("de")) deNgramTable else null },
            microRerankerProvider = { reranker }
        )

        val baseEditor = EditorSessionSnapshot(
            generation = 1L,
            packageName = "com.example.notes",
            inputType = InputType.TYPE_CLASS_TEXT,
            privateEditor = false,
            languageToolsAllowed = true,
            interactiveTypingAllowed = true
        )

        // Positive control: normal editor with power save off triggers reranker.
        val openHost = CoordinatorTestHost(
            currentPrefs = TapwingPrefs(activeLocale = "de-DE", autoCorrect = false),
            editorSnapshot = baseEditor
        )
        try {
            coord.refreshContextAndSuggestions(openHost, FakeTextTarget(longText), force = true)
            assertTrue("Expected positive control suggestions", awaitSuggestions(openHost).isNotEmpty())
            assertTrue("Expected reranker call in open editor", backend.callCount >= 1)
        } finally {
            openHost.close()
        }

        // Blocked cases must all produce 0 new backend calls.
        val blockedCases = listOf(
            "incognitoMode" to Pair(
                TapwingPrefs(activeLocale = "de-DE", incognitoMode = true),
                baseEditor.copy(generation = 2L)
            ),
            "isPasswordField" to Pair(
                TapwingPrefs(activeLocale = "de-DE"),
                baseEditor.copy(generation = 3L, isPasswordField = true)
            ),
            "noPersonalizedLearning" to Pair(
                TapwingPrefs(activeLocale = "de-DE"),
                baseEditor.copy(
                    generation = 4L,
                    isUrlField = true,
                    languageToolsAllowed = false,
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                )
            ),
            "isPowerSaveMode" to Pair(
                TapwingPrefs(activeLocale = "de-DE"),
                baseEditor.copy(generation = 5L)
            ),
            "privateEditor" to Pair(
                TapwingPrefs(activeLocale = "de-DE"),
                baseEditor.copy(generation = 6L, privateEditor = true, languageToolsAllowed = false)
            )
        )

        for ((label, pair) in blockedCases) {
            val (prefs, editor) = pair
            val host = CoordinatorTestHost(
                currentPrefs = prefs,
                editorSnapshot = editor,
                uiState = ImeUiState(isPowerSaveMode = label == "isPowerSaveMode")
            )
            val callsBefore = backend.callCount
            try {
                coord.refreshContextAndSuggestions(host, FakeTextTarget(longText), force = true)
                if (!editor.privateEditor) {
                    awaitSuggestions(host)
                }
                assertEquals("Guard $label must block microReranker", callsBefore, backend.callCount)
            } finally {
                host.close()
            }
        }

        // Static bigram table provider is also forwarded into live suggestions.
        val bigramHost = CoordinatorTestHost(
            currentPrefs = TapwingPrefs(activeLocale = "de-DE", spellGrammarChips = true),
            editorSnapshot = baseEditor.copy(generation = 7L)
        )
        try {
            coord.refreshContextAndSuggestions(bigramHost, FakeTextTarget("Ihr seit"), force = true)
            val chips = awaitSuggestions(bigramHost)
            assertTrue("Expected bigram grammar fix 'seid' in $chips", chips.any { it.isGrammarFix && it.text == "seid" })
        } finally {
            bigramHost.close()
        }
    }
}
