// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.OpenSourceLicensesCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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
}
