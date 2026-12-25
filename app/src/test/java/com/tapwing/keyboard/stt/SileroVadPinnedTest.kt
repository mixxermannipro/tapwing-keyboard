// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import com.tapwing.keyboard.ai.DownloadIntegrityVerifier
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.OpenSourceLicensesCatalog
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SileroVadPinnedTest {

    private val expectedCommit = "63d4a2a7bfce8cd9bb39ed8fa0afcb5236d73e01"
    private val sha256Regex = Regex("^[0-9a-f]{64}$")
    private val commitRegex = Regex("^[0-9a-f]{40}$")

    private fun pcm(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = samples[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun sileroVadCatalogEntryIsCommitPinnedMitVerifiedAndDisjoint() {
        val vadModels = LocalModelCatalog.vadModels
        assertEquals(1, vadModels.size)

        val spec = LocalModelCatalog.recommendedVad()
        assertEquals("silero-vad-v6.3-onnx", spec.id)
        assertEquals(spec, LocalModelCatalog.findVadById("silero-vad-v6.3-onnx"))
        assertNull(LocalModelCatalog.findVadById("missing-vad"))

        assertTrue(commitRegex.matches(spec.commitSha))
        assertEquals(expectedCommit, spec.commitSha)
        assertEquals("silero_vad.onnx", spec.fileName)
        assertEquals(2_204_103L, spec.exactSizeBytes)
        assertTrue(sha256Regex.matches(spec.sha256))
        assertEquals("f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31", spec.sha256)
        assertEquals("MIT", spec.licenseName)
        assertTrue(spec.licenseUrl.startsWith("https://"))
        assertTrue(spec.licenseUrl.contains(expectedCommit))
        assertTrue(spec.downloadUrl.startsWith("https://raw.githubusercontent.com/snakers4/silero-vad/$expectedCommit/"))
        assertTrue("/main/" !in spec.downloadUrl && "/master/" !in spec.downloadUrl)
        assertTrue(spec.attributionNotice.contains("Silero Team"))
        assertTrue(spec.commercialUseNote.isNotBlank())
        assertTrue(spec.formatNote.isNotBlank())
        assertTrue(spec.supportsSampleRate(16_000))
        assertTrue(spec.supportsSampleRate(8_000))
        assertFalse(spec.supportsSampleRate(44_100))
        assertEquals(512, spec.windowSamplesAt16kHz)
        assertEquals(64, spec.contextSamplesAt16kHz)

        val vadIds = vadModels.map { it.id }.toSet()
        val allIds = LocalModelCatalog.allModels.map { it.id }.toSet()
        assertTrue(vadIds.intersect(allIds).isEmpty())

        val notices = OpenSourceLicensesCatalog.vadModels
        assertEquals(vadModels.size, notices.size)
        val notice = notices.single()
        assertEquals("MIT", notice.license)
        assertEquals(spec.displayName, notice.name)
        assertTrue(notice.url.startsWith("https://"))
        assertTrue(notice.note.contains(expectedCommit))
        assertTrue(notice.note.contains(spec.sha256))
        assertTrue(notice.note.contains(spec.exactSizeBytes.toString()))
    }

    @Test
    fun verifyInstalledVadModelRejectsMissingTamperedAndAcceptsMatchingFile() {
        val dir = Files.createTempDirectory("silero-vad-test").toFile()
        try {
            val missing = File(dir, "missing.onnx")
            assertTrue(VadTrimmer.verifyInstalledVadModel(missing).isFailure)

            val file = File(dir, "silero_vad.onnx")
            val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            file.writeBytes(payload)
            val realSha = DownloadIntegrityVerifier.sha256Of(file)
            val validSpec = LocalModelCatalog.recommendedVad().copy(
                exactSizeBytes = payload.size.toLong(),
                sha256 = realSha
            )
            assertEquals(file, VadTrimmer.verifyInstalledVadModel(file, validSpec).getOrThrow())

            val badSizeSpec = validSpec.copy(exactSizeBytes = payload.size.toLong() + 1L)
            assertTrue(VadTrimmer.verifyInstalledVadModel(file, badSizeSpec).isFailure)

            val badHashSpec = validSpec.copy(sha256 = "0".repeat(64))
            assertTrue(VadTrimmer.verifyInstalledVadModel(file, badHashSpec).isFailure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sileroOptionsProduceExpectedFrameSamples() {
        val options = VadTrimmer.Options.forSileroVad()
        assertEquals(32, options.frameMs)
        assertEquals(512, 16_000 * options.frameMs / 1_000)
        assertEquals(256, 8_000 * options.frameMs / 1_000)
    }

    @Test
    fun sileroVadClassifierFallsBackWhenMissingUnavailableUnsupportedOrThrowing() {
        val loud = ShortArray(512) { 12_000 }
        val quiet = ShortArray(512) { 0 }

        val defaultAdapter = SileroVadClassifier()
        assertFalse(defaultAdapter.isOnnxAvailable)
        assertTrue(defaultAdapter.isSpeech(loud, 16_000))
        assertFalse(defaultAdapter.isSpeech(quiet, 16_000))

        val unavailableBackend = object : NeuralVadBackend {
            override val isAvailable: Boolean = false
            override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float = 0.0f
        }
        val unavailableAdapter = SileroVadClassifier.fromBackend(unavailableBackend)
        assertFalse(unavailableAdapter.isOnnxAvailable)
        assertTrue(unavailableAdapter.isSpeech(loud, 16_000))

        val throwingBackend = object : NeuralVadBackend {
            override val isAvailable: Boolean = true
            override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float =
                throw IllegalStateException("ONNX runtime failure")
        }
        val throwingAdapter = SileroVadClassifier.fromBackend(throwingBackend)
        assertTrue(throwingAdapter.isOnnxAvailable)
        assertTrue(throwingAdapter.isSpeech(loud, 16_000))
        assertFalse(throwingAdapter.isSpeech(quiet, 16_000))

        val nanScorer = SileroVadClassifier.fromScorer(SileroVadFrameScorer { _, _ -> Float.NaN })
        assertTrue(nanScorer.isSpeech(loud, 16_000))
        assertFalse(nanScorer.isSpeech(quiet, 16_000))

        val neuralScorer = SileroVadClassifier.fromScorer(
            SileroVadFrameScorer { samples, _ -> if (samples.firstOrNull() == 0.toShort()) 0.9f else 0.1f },
            speechThreshold = 0.5f
        )
        assertTrue(neuralScorer.isSpeech(quiet, 16_000))
        assertFalse(neuralScorer.isSpeech(loud, 16_000))
    }

    @Test
    fun trimWithNeuralVadUsesBackendProbabilitiesAndResetsState() {
        val sampleRate = 16_000
        val options = VadTrimmer.Options.forSileroVad(minPauseToCutMs = 1_000, keepAroundSpeechMs = 160)
        // Low-energy speech (marker = 1) separated by loud constant noise (marker = 10_000).
        // Energy VAD would treat the whole clip as speech; neural VAD cuts the noise pause.
        val quietSpeech = ShortArray(sampleRate) { 1 }
        val loudNoise = ShortArray(sampleRate * 2) { 10_000 }
        val audio = pcm(quietSpeech + loudNoise + quietSpeech)

        var resetCalls = 0
        val backend = object : NeuralVadBackend {
            override val modelId: String = "fake-silero"
            override val isAvailable: Boolean = true
            override fun reset() {
                resetCalls++
            }
            override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float =
                if (samples.firstOrNull() == 1.toShort()) 0.92f else 0.05f
        }

        val result = VadTrimmer.trimWithNeuralVad(
            pcm16Le = audio,
            sampleRateHz = sampleRate,
            options = options,
            backend = backend
        )

        assertTrue(result.usedNeuralVad)
        assertNull(result.fallbackReason)
        assertEquals("fake-silero", result.modelId)
        assertEquals(1, resetCalls)
        assertTrue(result.framesScored > 0)
        assertTrue("Neural VAD should trim the 2s non-speech noise gap", result.pcm16Le.size < audio.size)
        assertEquals(result, result.copy(pcm16Le = result.pcm16Le.copyOf()))
        assertEquals(result.hashCode(), result.copy(pcm16Le = result.pcm16Le.copyOf()).hashCode())
    }

    @Test
    fun trimWithNeuralVadFallsBackGracefullyOnAllFailureModes() {
        val sampleRate = 16_000
        val speech = ShortArray(sampleRate) { 10_000 }
        val pause = ShortArray(sampleRate * 3)
        val audio = pcm(speech + pause + speech)
        val options = VadTrimmer.Options.forSileroVad(minPauseToCutMs = 2_000, keepAroundSpeechMs = 300)
        val expectedEnergy = VadTrimmer.trimInternalPauses(audio, sampleRate, options)

        val nullResult = VadTrimmer.trimWithNeuralVad(audio, sampleRate, options, backend = null)
        assertFalse(nullResult.usedNeuralVad)
        assertEquals(VadFallbackReason.BACKEND_NULL, nullResult.fallbackReason)
        assertTrue(expectedEnergy.contentEquals(nullResult.pcm16Le))

        val unavailableResult = VadTrimmer.trimWithNeuralVad(
            audio, sampleRate, options,
            backend = object : NeuralVadBackend {
                override val isAvailable: Boolean = false
                override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float = 1f
            }
        )
        assertFalse(unavailableResult.usedNeuralVad)
        assertEquals(VadFallbackReason.BACKEND_UNAVAILABLE, unavailableResult.fallbackReason)
        assertTrue(expectedEnergy.contentEquals(unavailableResult.pcm16Le))

        val unsupportedRateResult = VadTrimmer.trimWithNeuralVad(
            audio, sampleRate, options,
            backend = object : NeuralVadBackend {
                override val isAvailable: Boolean = true
                override fun supportsSampleRate(sampleRateHz: Int): Boolean = false
                override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float = 1f
            }
        )
        assertFalse(unsupportedRateResult.usedNeuralVad)
        assertEquals(VadFallbackReason.SAMPLE_RATE_UNSUPPORTED, unsupportedRateResult.fallbackReason)
        assertTrue(expectedEnergy.contentEquals(unsupportedRateResult.pcm16Le))

        val resetFailResult = VadTrimmer.trimWithNeuralVad(
            audio, sampleRate, options,
            backend = object : NeuralVadBackend {
                override val isAvailable: Boolean = true
                override fun reset() {
                    throw IllegalStateException("reset boom")
                }
                override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float = 1f
            }
        )
        assertFalse(resetFailResult.usedNeuralVad)
        assertEquals(VadFallbackReason.INFERENCE_FAILED, resetFailResult.fallbackReason)
        assertTrue(expectedEnergy.contentEquals(resetFailResult.pcm16Le))

        val inferenceFailResult = VadTrimmer.trimWithNeuralVad(
            audio, sampleRate, options,
            backend = object : NeuralVadBackend {
                override val isAvailable: Boolean = true
                override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float =
                    throw RuntimeException("onnx error")
            }
        )
        assertFalse(inferenceFailResult.usedNeuralVad)
        assertEquals(VadFallbackReason.INFERENCE_FAILED, inferenceFailResult.fallbackReason)
        assertTrue(expectedEnergy.contentEquals(inferenceFailResult.pcm16Le))

        val nanResult = VadTrimmer.trimWithNeuralVad(
            audio, sampleRate, options,
            backend = object : NeuralVadBackend {
                override val isAvailable: Boolean = true
                override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float = Float.NaN
            }
        )
        assertFalse(nanResult.usedNeuralVad)
        assertEquals(VadFallbackReason.INFERENCE_FAILED, nanResult.fallbackReason)
        assertTrue(expectedEnergy.contentEquals(nanResult.pcm16Le))
    }

    @Test(expected = CancellationException::class)
    fun trimWithNeuralVadRethrowsCancellationException() {
        val audio = pcm(ShortArray(1024) { 5_000 })
        val cancellingBackend = object : NeuralVadBackend {
            override val isAvailable: Boolean = true
            override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float =
                throw CancellationException("cancelled")
        }
        VadTrimmer.trimWithNeuralVad(audio, 16_000, VadTrimmer.Options.forSileroVad(), cancellingBackend)
    }

    @Test
    fun trimWithNeuralVadLeavesAllSilenceUnchanged() {
        val silence = ByteArray(16_000 * 2)
        val backend = object : NeuralVadBackend {
            override val isAvailable: Boolean = true
            override fun speechProbability(samples: ShortArray, sampleRateHz: Int): Float = 0.01f
        }
        val result = VadTrimmer.trimWithNeuralVad(silence, 16_000, backend = backend)
        assertTrue(result.usedNeuralVad)
        assertEquals(silence.size, result.pcm16Le.size)
        assertNotNull(result.modelId)
    }
}
