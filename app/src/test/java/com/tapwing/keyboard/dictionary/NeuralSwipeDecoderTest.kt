// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.OpenSourceLicensesCatalog
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NeuralSwipeDecoderTest {

    private val samplePoints = listOf(
        SwipePoint(0f, 0f, 0L),
        SwipePoint(50f, 10f, 40L),
        SwipePoint(100f, 0f, 80L)
    )

    private val sampleKeys = listOf(
        KeyCenter('h', 0f, 0f),
        KeyCenter('e', 20f, 0f),
        KeyCenter('l', 40f, 0f),
        KeyCenter('o', 60f, 0f),
        KeyCenter('z', 80f, 0f)
    )

    private fun buildLogits(
        alphabet: CharArray,
        sequence: List<Char?>,
        peakLogit: Float = 12f,
        otherLogit: Float = -6f
    ): NeuralSwipeLogits {
        val charLogits = Array(sequence.size) { t ->
            val target = sequence[t]
            FloatArray(alphabet.size) { idx ->
                if (target != null && alphabet[idx] == target) peakLogit else otherLogit
            }
        }
        val blankLogits = FloatArray(sequence.size) { t ->
            if (sequence[t] == null) peakLogit else otherLogit
        }
        return NeuralSwipeLogits(alphabet, charLogits, blankLogits)
    }

    private fun fakeRunner(
        logits: NeuralSwipeLogits?,
        ready: Boolean = true,
        locales: Set<String> = setOf("en", "de")
    ): NeuralSwipeModelRunner = object : NeuralSwipeModelRunner {
        override val modelName: String = "fake-runner"
        override val modelFormat: String = "synthetic-test"
        override val supportedLocales: Set<String> = locales
        override val isReady: Boolean = ready

        override fun infer(
            points: List<SwipePoint>,
            keyCenters: List<KeyCenter>,
            locale: String
        ): NeuralSwipeLogits? = logits
    }

    @Test
    fun ctcRepeatCollapseAndBlankSeparationDecodeExactWords() {
        val alphabet = charArrayOf('h', 'e', 'l', 'o', 'p', 'a', 't')
        // "h-h-e-e-l-l-<blank>-l-o-o" must collapse repeats and preserve double 'l' across blank.
        val logits = buildLogits(
            alphabet = alphabet,
            sequence = listOf('h', 'h', 'e', null, 'e', 'l', 'l', null, 'l', 'o', 'o')
        )
        val trie = SwipePrefixTrie.fromWords(listOf("hello", "helo", "help", "hat"), locale = "en")
        val decoder = NeuralSwipeDecoder(
            runner = fakeRunner(logits),
            trieProvider = { trie }
        )

        val result = decoder.decode(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en-US"))
        assertEquals("hello", result.firstOrNull())
        assertTrue(result.all { trie.contains(it) })
    }

    @Test
    fun trieMaskingStrictlyBlocksInvalidNextCharactersEvenWithHugeLogits() {
        val alphabet = charArrayOf('h', 'e', 'l', 'o', 'z', 'x', 'q')
        // Force an overwhelming logit for "hezqx", which is NOT in the dictionary trie.
        val logits = buildLogits(
            alphabet = alphabet,
            sequence = listOf('h', 'e', 'z', 'q', 'x'),
            peakLogit = 40f,
            otherLogit = -2f
        )
        val trie = SwipePrefixTrie.fromWords(listOf("he", "help", "hello"), locale = "en")
        val decoder = NeuralSwipeDecoder(
            runner = fakeRunner(logits),
            trieProvider = { trie }
        )

        val result = decoder.decode(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en", maxResults = 5))
        assertTrue("Expected only dictionary words, got $result", result.all { trie.contains(it) })
        assertFalse(result.any { it.contains('z') || it.contains('q') || it.contains('x') })
    }

    @Test
    fun beamSearchRespectsBeamWidthAndNeverEmitsNonDictionaryPrefixes() {
        val alphabet = charArrayOf('a', 'b', 'c', 'd', 'e', 'f', 'g', 'h')
        val words = listOf("ab", "ac", "ad", "ae", "af", "ag", "ah", "abde")
        val trie = SwipePrefixTrie.fromWords(words, locale = "en")

        val frame0 = floatArrayOf(10f, -5f, -5f, -5f, -5f, -5f, -5f, -5f) // 'a'
        val frame1 = floatArrayOf(-5f, 8.0f, 7.9f, 7.8f, 7.7f, 7.6f, 7.5f, 7.4f) // b..h
        val frame2 = floatArrayOf(-5f, -5f, -5f, 10f, -5f, -5f, -5f, -5f) // 'd'
        val frame3 = floatArrayOf(-5f, -5f, -5f, -5f, 10f, -5f, -5f, -5f) // 'e'
        val logits = NeuralSwipeLogits(
            alphabet = alphabet,
            charLogits = arrayOf(frame0, frame1, frame2, frame3),
            blankLogits = floatArrayOf(-5f, -5f, -5f, -5f)
        )

        val narrowDecoder = NeuralSwipeDecoder(
            runner = fakeRunner(logits),
            trieProvider = { trie },
            beamWidth = 2
        )
        val results = narrowDecoder.decode(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en", maxResults = 10))
        assertTrue("Beam width 2 must emit at most 2 candidates, got $results", results.size <= 2)
        assertTrue("Every candidate must exist in trie, got $results", results.all { trie.contains(it) })
        assertFalse("Prefix 'abd' is not a dictionary word", "abd" in results)
    }

    @Test
    fun unavailableBackendUnsupportedLocaleAndMalformedLogitsReturnEmptySafely() {
        val alphabet = charArrayOf('h', 'i')
        val validLogits = buildLogits(alphabet, listOf('h', 'i'))
        val trie = SwipePrefixTrie.fromWords(listOf("hi"), locale = "en")

        val unavailable = NeuralSwipeDecoder(
            runner = fakeRunner(validLogits, ready = false),
            trieProvider = { trie }
        )
        assertFalse(unavailable.isAvailable)
        assertTrue(unavailable.decode(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")).isEmpty())

        val supported = NeuralSwipeDecoder(
            runner = fakeRunner(validLogits, ready = true, locales = setOf("en")),
            trieProvider = { trie }
        )
        assertTrue(supported.decode(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "ja-JP")).isEmpty())

        val malformed = NeuralSwipeLogits(
            alphabet = charArrayOf('h', 'i'),
            charLogits = arrayOf(floatArrayOf(1f)), // wrong width
            blankLogits = floatArrayOf(0f)
        )
        val malformedDecoder = NeuralSwipeDecoder(
            runner = fakeRunner(malformed),
            trieProvider = { trie }
        )
        assertTrue(malformedDecoder.decode(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")).isEmpty())
    }

    @Test
    fun pinnedNeuralSwipeModelHasVerifiedCommitSizeSha256AndMitLicense() {
        val spec = LocalModelCatalog.findNeuralSwipeById("youcoded-swipe-typing-sknn-v1")
        assertNotNull("Expected pinned youcoded/swipe-typing entry in LocalModelCatalog", spec)
        val model = spec!!
        assertEquals("c12f9e049ff9fba47c8f489ee807b92c2563a75d", model.commitSha)
        assertEquals(2_115_260L, model.exactSizeBytes)
        assertEquals("941272a7017229a73e07d1c0bd766757e739174db3a42fb622c26256b8c46110", model.sha256)
        assertTrue(Regex("^[0-9a-f]{64}$").matches(model.sha256))
        assertEquals("MIT", model.licenseName)
        assertTrue(model.downloadUrl.contains(model.commitSha))
        assertTrue(model.downloadUrl.startsWith("https://"))
        assertTrue(model.supportedLanguages.containsAll(setOf("en", "es", "fr", "de")))
        assertTrue("Expected SKNN custom format documentation", "SKNN" in model.format)

        val licenseNotice = OpenSourceLicensesCatalog.neuralSwipeModels.firstOrNull { it.name == model.displayName }
        assertNotNull("Expected neural swipe model in OpenSourceLicensesCatalog", licenseNotice)
        assertEquals("MIT", licenseNotice!!.license)
        assertTrue(licenseNotice.copyrightOrAuthor.contains("FUTO"))
        assertTrue(licenseNotice.copyrightOrAuthor.contains("Destin Moss"))
    }

    private fun fakeBackend(
        name: String = "fake-neural",
        available: Boolean = true,
        locales: Set<String> = setOf("en", "de"),
        onAvailable: (() -> Boolean)? = null,
        onSupportsLocale: ((String) -> Boolean)? = null,
        onDecode: (SwipeDecodeRequest) -> List<String>
    ): SwipeDecoderBackend = object : SwipeDecoderBackend {
        override val backendName: String = name
        override val supportedLocales: Set<String> = locales
        override val isAvailable: Boolean
            get() = onAvailable?.invoke() ?: available

        override fun supportsLocale(locale: String): Boolean =
            onSupportsLocale?.invoke(locale) ?: super.supportsLocale(locale)

        override fun decode(request: SwipeDecodeRequest): List<String> = onDecode(request)
    }

    private fun qwertyCenters(): List<KeyCenter> {
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val rowOffsets = listOf(0f, 35f, 80f)
        val out = ArrayList<KeyCenter>(26)
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { c, ch ->
                out += KeyCenter(ch, rowOffsets[r] + c * 90f, r * 110f)
            }
        }
        return out
    }

    private fun swipePathFor(word: String, centers: List<KeyCenter>): List<SwipePoint> {
        val map = centers.associateBy { it.char }
        return word.mapIndexed { idx, ch ->
            val kc = map.getValue(ch)
            SwipePoint(kc.x, kc.y, idx * 35L)
        }
    }

    @Test
    fun compositeDecoderReturnsNeuralCandidatesWithoutInvokingDtwOnSuccess() {
        var dtwCalls = 0
        val backend = fakeBackend {
            listOf(" hello ", "help", "hello", "", "hero", "ignored")
        }
        val composite = CompositeSwipeDecoder(
            neuralBackend = backend,
            dtwFallback = {
                dtwCalls++
                listOf("dtw-word")
            }
        )

        val outcome = composite.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en-US", maxResults = 3)
        )
        assertEquals(0, dtwCalls)
        assertEquals(SwipeDecodeSource.NEURAL, outcome.source)
        assertNull(outcome.fallbackReason)
        assertEquals("fake-neural", outcome.backendName)
        assertEquals(listOf("hello", "help", "hero"), outcome.candidates)
    }

    @Test
    fun compositeDecoderFallsBackToDtwWhenNeuralUnavailableEmptyOrUnsupported() {
        val dtwCandidates = listOf("fallback1", "fallback2")

        val noBackend = CompositeSwipeDecoder(neuralBackend = null, dtwFallback = { dtwCandidates })
        val noBackendOutcome = noBackend.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, noBackendOutcome.source)
        assertEquals(SwipeFallbackReason.NO_NEURAL_BACKEND, noBackendOutcome.fallbackReason)
        assertEquals(dtwCandidates, noBackendOutcome.candidates)

        var unavailableDecodeCalls = 0
        val unavailable = CompositeSwipeDecoder(
            neuralBackend = fakeBackend(available = false) {
                unavailableDecodeCalls++
                listOf("should-not-run")
            },
            dtwFallback = { dtwCandidates }
        )
        val unavailableOutcome = unavailable.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")
        )
        assertEquals(0, unavailableDecodeCalls)
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, unavailableOutcome.source)
        assertEquals(SwipeFallbackReason.BACKEND_UNAVAILABLE, unavailableOutcome.fallbackReason)
        assertEquals(dtwCandidates, unavailableOutcome.candidates)

        var unsupportedDecodeCalls = 0
        val unsupported = CompositeSwipeDecoder(
            neuralBackend = fakeBackend(locales = setOf("en")) {
                unsupportedDecodeCalls++
                listOf("should-not-run")
            },
            dtwFallback = { dtwCandidates }
        )
        val unsupportedOutcome = unsupported.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "ja-JP")
        )
        assertEquals(0, unsupportedDecodeCalls)
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, unsupportedOutcome.source)
        assertEquals(SwipeFallbackReason.LOCALE_UNSUPPORTED, unsupportedOutcome.fallbackReason)
        assertEquals(dtwCandidates, unsupportedOutcome.candidates)

        val empty = CompositeSwipeDecoder(
            neuralBackend = fakeBackend { emptyList() },
            dtwFallback = { dtwCandidates }
        )
        val emptyOutcome = empty.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, emptyOutcome.source)
        assertEquals(SwipeFallbackReason.EMPTY_RESULT, emptyOutcome.fallbackReason)
        assertEquals(dtwCandidates, emptyOutcome.candidates)

        val blankOnly = CompositeSwipeDecoder(
            neuralBackend = fakeBackend { listOf("  ", "") },
            dtwFallback = { dtwCandidates }
        )
        val blankOutcome = blankOnly.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, blankOutcome.source)
        assertEquals(SwipeFallbackReason.EMPTY_RESULT, blankOutcome.fallbackReason)
        assertEquals(dtwCandidates, blankOutcome.candidates)
    }

    @Test
    fun compositeDecoderFallsBackToDtwOnNeuralError() {
        val dtwCandidates = listOf("dtw-safe")

        val decodeThrows = CompositeSwipeDecoder(
            neuralBackend = fakeBackend { throw IllegalStateException("inference failure") },
            dtwFallback = { dtwCandidates }
        )
        val decodeErrorOutcome = decodeThrows.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, decodeErrorOutcome.source)
        assertEquals(SwipeFallbackReason.BACKEND_ERROR, decodeErrorOutcome.fallbackReason)
        assertEquals(dtwCandidates, decodeErrorOutcome.candidates)

        val availabilityThrows = CompositeSwipeDecoder(
            neuralBackend = fakeBackend(onAvailable = { throw RuntimeException("state error") }) {
                listOf("unreachable")
            },
            dtwFallback = { dtwCandidates }
        )
        val availabilityErrorOutcome = availabilityThrows.decodeWithFallback(
            SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en")
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, availabilityErrorOutcome.source)
        assertEquals(SwipeFallbackReason.BACKEND_ERROR, availabilityErrorOutcome.fallbackReason)
        assertEquals(dtwCandidates, availabilityErrorOutcome.candidates)
    }

    @Test
    fun compositeDecoderPropagatesCancellationExceptionWithoutInvokingDtw() {
        var dtwCalls = 0
        val cases = listOf(
            fakeBackend { throw CancellationException("decode cancelled") },
            fakeBackend(onAvailable = { throw CancellationException("availability cancelled") }) {
                listOf("unreachable")
            },
            fakeBackend(onSupportsLocale = { throw CancellationException("locale check cancelled") }) {
                listOf("unreachable")
            }
        )

        for (backend in cases) {
            val composite = CompositeSwipeDecoder(
                neuralBackend = backend,
                dtwFallback = {
                    dtwCalls++
                    listOf("should-not-run")
                }
            )
            try {
                composite.decodeWithFallback(SwipeDecodeRequest(samplePoints, sampleKeys, locale = "en"))
                fail("Expected CancellationException to propagate")
            } catch (_: CancellationException) {
                // Expected.
            }
        }
        assertEquals(0, dtwCalls)
    }

    @Test
    fun swipeGestureDecoderSeamlesslyUsesNeuralOrFallsBackToDtw() {
        val centers = qwertyCenters()
        val path = swipePathFor("hello", centers)

        val baselineDtw = SwipeGestureDecoder.decodeSwipe(path, centers, locale = "en")
        assertTrue("Expected geometric DTW to return candidates for 'hello'", baselineDtw.isNotEmpty())

        val nullOutcome = SwipeGestureDecoder.decodeSwipeWithOutcome(path, centers, locale = "en")
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, nullOutcome.source)
        assertEquals(SwipeFallbackReason.NO_NEURAL_BACKEND, nullOutcome.fallbackReason)
        assertEquals(baselineDtw, nullOutcome.candidates)

        val failingBackend = fakeBackend { throw IllegalStateException("model error") }
        val fallbackOutcome = SwipeGestureDecoder.decodeSwipeWithOutcome(
            path,
            centers,
            locale = "en",
            neuralBackend = failingBackend
        )
        assertEquals(SwipeDecodeSource.DTW_FALLBACK, fallbackOutcome.source)
        assertEquals(SwipeFallbackReason.BACKEND_ERROR, fallbackOutcome.fallbackReason)
        assertEquals(baselineDtw, fallbackOutcome.candidates)

        val neuralBackend = fakeBackend { listOf("neuralWord", "help") }
        val neuralOutcome = SwipeGestureDecoder.decodeSwipeWithOutcome(
            path,
            centers,
            locale = "en",
            neuralBackend = neuralBackend
        )
        assertEquals(SwipeDecodeSource.NEURAL, neuralOutcome.source)
        assertNull(neuralOutcome.fallbackReason)
        assertEquals(listOf("neuralWord", "help"), neuralOutcome.candidates)
        assertEquals(
            listOf("neuralWord", "help"),
            SwipeGestureDecoder.decodeSwipe(path, centers, locale = "en", neuralBackend = neuralBackend)
        )

        val cancellingBackend = fakeBackend { throw CancellationException("cancelled") }
        try {
            SwipeGestureDecoder.decodeSwipe(path, centers, locale = "en", neuralBackend = cancellingBackend)
            fail("Expected CancellationException to propagate through SwipeGestureDecoder")
        } catch (_: CancellationException) {
            // Expected.
        }
    }
}
