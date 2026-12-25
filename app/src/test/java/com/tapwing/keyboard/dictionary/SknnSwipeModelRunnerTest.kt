// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.ai.LocalModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

class SknnSwipeModelRunnerTest {

    private fun buildSyntheticSknnBytes(
        magic: String = "SKNN",
        version: Int = 1,
        dtype: Int = 0,
        steps: Int = 8,
        inFeatures: Int = 8,
        keyFeatures: Int = 4,
        convChannels: IntArray = intArrayOf(4, 4),
        kernel: Int = 3,
        hidden: Int = 4,
        layers: Int = 1,
        pointer: Int = 4,
        weightGenerator: (Int) -> Float = { idx -> ((idx % 17) - 8) * 0.05f },
        trailingBytes: Int = 0,
        truncateBytes: Int = 0
    ): ByteArray {
        var paramCount = 0
        var cin = inFeatures
        for (cout in convChannels) {
            paramCount += cout * cin * kernel + cout
            cin = cout
        }
        var inDim = cin
        for (l in 0 until layers) {
            paramCount += 2 * (3 * hidden * inDim + 3 * hidden * hidden + 6 * hidden)
            inDim = 2 * hidden
        }
        paramCount += pointer * (2 * hidden) + pointer
        paramCount += pointer * keyFeatures + pointer
        paramCount += pointer + 1
        paramCount += (2 * hidden) + 1

        val headerBytes = 4 + 10 * 4 + convChannels.size * 4
        val bytesPerParam = if (dtype == 1) 2 else 4
        val totalBytes = (headerBytes + paramCount * bytesPerParam + trailingBytes - truncateBytes)
            .coerceAtLeast(0)
        val raw = ByteArray(headerBytes + paramCount * bytesPerParam + trailingBytes)
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(magic.toByteArray(Charsets.US_ASCII).copyOf(4))
        buf.putInt(version)
        buf.putInt(dtype)
        buf.putInt(steps)
        buf.putInt(inFeatures)
        buf.putInt(keyFeatures)
        buf.putInt(convChannels.size)
        buf.putInt(kernel)
        buf.putInt(hidden)
        buf.putInt(layers)
        buf.putInt(pointer)
        for (c in convChannels) {
            buf.putInt(c)
        }
        for (i in 0 until paramCount) {
            val v = weightGenerator(i)
            if (dtype == 1) {
                buf.putShort(floatToHalfBits(v))
            } else {
                buf.putFloat(v)
            }
        }
        return if (truncateBytes > 0) raw.copyOf(totalBytes) else raw
    }

    private fun floatToHalfBits(value: Float): Short {
        val bits = java.lang.Float.floatToRawIntBits(value)
        val sign = (bits ushr 16) and 0x8000
        val exp = ((bits ushr 23) and 0xFF) - 127 + 15
        val man = bits and 0x7FFFFF
        return when {
            value.isNaN() -> (sign or 0x7E00).toShort()
            value.isInfinite() -> (sign or 0x7C00).toShort()
            exp >= 31 -> (sign or 0x7C00).toShort()
            exp <= 0 -> sign.toShort()
            else -> (sign or (exp shl 10) or (man ushr 13)).toShort()
        }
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
            SwipePoint(kc.x, kc.y, idx * 40L)
        }
    }

    @Test
    fun parsesValidFloat32AndFloat16Headers() {
        val f32Bytes = buildSyntheticSknnBytes(dtype = 0, steps = 12, convChannels = intArrayOf(6, 8), kernel = 5, hidden = 6, layers = 2, pointer = 4)
        val f32Result = SknnSwipeModelRunner.loadFromBytes(f32Bytes)
        assertTrue("Expected valid float32 SKNN load, got ${f32Result.exceptionOrNull()}", f32Result.isSuccess)
        val runner = f32Result.getOrThrow()
        assertTrue(runner.isReady)
        assertEquals(1, runner.config.version)
        assertEquals(0, runner.config.dtype)
        assertEquals(12, runner.config.steps)
        assertEquals(5, runner.config.kernelSize)
        assertEquals(6, runner.config.hiddenSize)
        assertEquals(2, runner.config.gruLayers)
        assertEquals(4, runner.config.pointerWidth)
        assertTrue(runner.config.convChannels.contentEquals(intArrayOf(6, 8)))

        val f16Bytes = buildSyntheticSknnBytes(dtype = 1, steps = 8, convChannels = intArrayOf(4), kernel = 3, hidden = 4, layers = 1, pointer = 3)
        val f16Result = SknnSwipeModelRunner.loadFromBytes(f16Bytes)
        assertTrue("Expected valid float16 SKNN load, got ${f16Result.exceptionOrNull()}", f16Result.isSuccess)
        assertEquals(1, f16Result.getOrThrow().config.dtype)
    }

    @Test
    fun rejectsBadMagicVersionDtypeTruncationTrailingAndNonFiniteWeights() {
        assertTrue(SknnSwipeModelRunner.loadFromBytes(ByteArray(12)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(magic = "ONNX")).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(version = 2)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(dtype = 2)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(inFeatures = 7)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(keyFeatures = 3)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(kernel = 4)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(truncateBytes = 4)).isFailure)
        assertTrue(SknnSwipeModelRunner.loadFromBytes(buildSyntheticSknnBytes(trailingBytes = 4)).isFailure)

        val nanBytes = buildSyntheticSknnBytes(weightGenerator = { i -> if (i == 10) Float.NaN else 0.01f })
        assertTrue("Must reject NaN weights", SknnSwipeModelRunner.loadFromBytes(nanBytes).isFailure)

        val infBytes = buildSyntheticSknnBytes(weightGenerator = { i -> if (i == 5) Float.POSITIVE_INFINITY else 0.01f })
        assertTrue("Must reject +Inf weights", SknnSwipeModelRunner.loadFromBytes(infBytes).isFailure)

        val negInfF16 = buildSyntheticSknnBytes(
            dtype = 1,
            weightGenerator = { i -> if (i == 3) Float.NEGATIVE_INFINITY else 0.01f }
        )
        assertTrue("Must reject float16 -Inf weights", SknnSwipeModelRunner.loadFromBytes(negInfF16).isFailure)
    }

    @Test
    fun forwardPassIsDeterministicProducesWellFormedFiniteLogitsAndReusesBuffers() {
        val bytes = buildSyntheticSknnBytes(steps = 16, convChannels = intArrayOf(6, 6), kernel = 3, hidden = 8, layers = 2, pointer = 6)
        val runner = SknnSwipeModelRunner.loadFromBytes(bytes).getOrThrow()
        val centers = qwertyCenters()
        val path = swipePathFor("hello", centers)

        val first = runner.infer(path, centers, "en-US")
        assertNotNull(first)
        val logits1 = first!!
        assertTrue(logits1.isWellFormed())
        assertEquals(16, logits1.frameCount)
        assertEquals(centers.size, logits1.alphabet.size)
        assertEquals(16, logits1.blankLogits.size)
        assertTrue(logits1.blankLogits.all { it.isFinite() })
        assertTrue(logits1.charLogits.all { row -> row.all { it.isFinite() } })

        val second = runner.infer(path, centers, "en-US")!!
        assertEquals(logits1.blankLogits.toList(), second.blankLogits.toList())
        for (t in 0 until logits1.frameCount) {
            assertEquals(logits1.charLogits[t].toList(), second.charLogits[t].toList())
        }

        // Subsequent inference with a different path must not mutate previously returned logits.
        val snapshotBlank = logits1.blankLogits.copyOf()
        val snapshotChar0 = logits1.charLogits[0].copyOf()
        val other = runner.infer(swipePathFor("world", centers), centers, "en-US")!!
        assertEquals(snapshotBlank.toList(), logits1.blankLogits.toList())
        assertEquals(snapshotChar0.toList(), logits1.charLogits[0].toList())
        assertFalse(other.charLogits[0].contentEquals(logits1.charLogits[0]))
    }

    @Test
    fun fastMathMatchesStandardMathWithinTolerance() {
        val samples = floatArrayOf(-20f, -8f, -2f, -0.5f, 0f, 0.5f, 2f, 8f, 20f)
        for (x in samples) {
            val expectedExp = exp(x.toDouble()).toFloat()
            val actualExp = SknnSwipeModelRunner.fastExp(x)
            val relErr = abs(actualExp - expectedExp) / expectedExp.coerceAtLeast(1e-6f)
            assertTrue("fastExp($x): expected=$expectedExp actual=$actualExp relErr=$relErr", relErr < 1e-5f)

            val expectedTanh = tanh(x.toDouble()).toFloat()
            val actualTanh = SknnSwipeModelRunner.fastTanh(x)
            assertTrue("fastTanh($x): expected=$expectedTanh actual=$actualTanh", abs(actualTanh - expectedTanh) < 1e-5f)

            val expectedSig = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()
            val actualSig = SknnSwipeModelRunner.sigmoid(x)
            assertTrue("sigmoid($x): expected=$expectedSig actual=$actualSig", abs(actualSig - expectedSig) < 1e-5f)
        }
    }

    @Test
    fun integratesEndToEndWithNeuralSwipeDecoderAndTrieMasking() {
        val bytes = buildSyntheticSknnBytes(steps = 10, convChannels = intArrayOf(4), kernel = 3, hidden = 4, layers = 1, pointer = 4)
        val runner = SknnSwipeModelRunner.loadFromBytes(bytes).getOrThrow()
        val centers = qwertyCenters()
        val path = swipePathFor("hello", centers)
        val vocab = listOf("hello", "world", "help", "tapwing")
        val trie = SwipePrefixTrie.fromWords(vocab, locale = "en")

        val decoder = NeuralSwipeDecoder(
            runner = runner,
            trieProvider = { trie }
        )
        val results = decoder.decode(SwipeDecodeRequest(path, centers, locale = "en-US", maxResults = 3))
        assertTrue("All decoded words must come from the trie, got $results", results.all { trie.contains(it) })
        assertTrue("Must respect maxResults", results.size <= 3)
    }

    @Test
    fun verifyModelFileDelegatesToDownloadIntegrityVerifier() {
        val spec = LocalModelCatalog.findNeuralSwipeById("youcoded-swipe-typing-sknn-v1")!!
        val tempFile = File.createTempFile("sknn-test-", ".bin")
        try {
            tempFile.writeBytes(buildSyntheticSknnBytes())
            val result = SknnSwipeModelRunner.loadFromFile(tempFile, spec = spec)
            assertTrue("Wrong size/SHA-256 must fail integrity verification", result.isFailure)
        } finally {
            tempFile.delete()
        }
    }
}
