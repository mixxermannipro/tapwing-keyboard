// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalAudioLlmEngine
import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.data.VoiceEngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SttGboardParityUpgradeTest {

    @Test
    fun audioLlmIsNeverPreemptedBySherpaInAutoLocalFirstOrLocalWhisper() {
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.AUDIO_LLM,
            TapwingVoiceController.resolveLocalVoiceRoute(
                engineMode = VoiceEngineMode.AUTO_LOCAL_FIRST,
                hasAudioLlm = true,
                hasSherpaMatchingLocale = true,
                hasStrictAndroidOffline = true,
                hasBestLocal = true
            )
        )
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.AUDIO_LLM,
            TapwingVoiceController.resolveLocalVoiceRoute(
                engineMode = VoiceEngineMode.LOCAL_WHISPER,
                hasAudioLlm = true,
                hasSherpaMatchingLocale = true,
                hasStrictAndroidOffline = true,
                hasBestLocal = true
            )
        )
        // Without Audio-LLM, AUTO_LOCAL_FIRST routes to locale-matching Sherpa
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.SHERPA_LOCAL,
            TapwingVoiceController.resolveLocalVoiceRoute(
                engineMode = VoiceEngineMode.AUTO_LOCAL_FIRST,
                hasAudioLlm = false,
                hasSherpaMatchingLocale = true,
                hasStrictAndroidOffline = true,
                hasBestLocal = true
            )
        )
    }

    @Test
    fun sherpaBeamHotwordCacheKeyMatchesWarmupAndInference() {
        val spec = LocalModelCatalog.sherpaModels.first {
            it.kind == LocalModelKind.SHERPA_STREAMING || it.kind == LocalModelKind.SHERPA_TRANSDUCER
        }
        assertEquals("${spec.id}:beam", SherpaOnnxEngine.cacheKeyFor(spec, "de", useBeamHotwords = true))
        assertEquals(spec.id, SherpaOnnxEngine.cacheKeyFor(spec, "de", useBeamHotwords = false))
    }

    @Test
    fun voiceCommandParserAndCleanerRejectFalsePositiveGermanDictation() {
        // Normal German dictation mentioning "Liste" or "kürzer" must NOT be hijacked as restyle commands
        assertNull(VoiceEditCommandParser.parsePlan("Ich mach heute eine Einkaufsliste"))
        assertNull(VoiceEditCommandParser.parsePlan("Ich schreib dir später kürzer"))
        assertNull(VoiceEditCommandParser.parsePlan("Kannst du das morgen kurz prüfen"))

        // Explicit imperative restyle commands MUST still parse reliably
        val explicitShorter = VoiceEditCommandParser.parsePlan("Mach das kürzer") as? VoicePlan.Edit
        assertNotNull(explicitShorter)
        assertTrue(explicitShorter!!.ops.any { it is VoiceEditOp.Restyle && it.style == VoiceEditStyle.CONCISE })

        val explicitList = VoiceEditCommandParser.parsePlan("Mach daraus eine Liste") as? VoicePlan.Edit
        assertNotNull(explicitList)
        assertTrue(explicitList!!.ops.any { it is VoiceEditOp.Restyle && it.style == VoiceEditStyle.BULLET_LIST })

        // Spoken punctuation words preceded by German articles must stay literal nouns
        val commaNote = NaturalVoiceCleaner.parseCommandOrClean("Ich habe ein Komma vergessen", "de")
        assertTrue(commaNote is VoiceCommandResult.Text)
        assertTrue((commaNote as VoiceCommandResult.Text).cleanedText.contains("Komma", ignoreCase = true))

        // Prepositional "während der Fahrt" and pronominal "damit einverstanden" must NOT get spurious commas
        val duringDrive = NaturalVoiceCleaner.parseCommandOrClean("Wir telefonieren während der Fahrt", "de")
        assertEquals("Wir telefonieren während der Fahrt.", (duringDrive as VoiceCommandResult.Text).cleanedText)

        val agreeWithThat = NaturalVoiceCleaner.parseCommandOrClean("Ich bin damit einverstanden", "de")
        assertEquals("Ich bin damit einverstanden.", (agreeWithThat as VoiceCommandResult.Text).cleanedText)
    }

    @Test
    fun fidelityGuardAllowsDiscourseFillersButRejectsEntityCorruptionEvenWithStyleWords() {
        // Removing common discourse fillers ("halt", "quasi", "eigentlich") must NOT trigger fidelity rejection
        val rawFillers = "Ich komme halt quasi eigentlich um 15 Uhr vorbei"
        val cleanFillers = "Ich komme um 15 Uhr vorbei."
        assertTrue(DictationFidelityGuard.isFaithfulCleanup(rawFillers, cleanFillers))

        // Corrupting numbers/emails MUST be rejected even if the dictation casually mentions "kürzer"
        val rawWithNumber = "Ich schreib dir später kürzer wegen Rechnung 482910"
        val corruptedNumber = "Ich schreibe dir später kürzer wegen Rechnung 999999."
        assertFalse(DictationFidelityGuard.isFaithfulCleanup(rawWithNumber, corruptedNumber))
    }

    @Test
    fun adaptiveVadRejectsHighZcrBroadbandNoiseAndWavChunkerPreservesOverlap() {
        val vad = AdaptiveSpeechDetector(initialFloor = 120.0)
        // High-ZCR keyboard clatter / paper rustle above RMS threshold (below strong SNR override) must NOT trigger voiced state
        assertFalse(vad.observe(rms = 300.0, zcr = 0.55))
        assertFalse(vad.observe(rms = 320.0, zcr = 0.52))
        assertFalse(vad.observe(rms = 310.0, zcr = 0.50))

        // Normal speech ZCR (~0.10) triggers voiced cleanly
        assertTrue(vad.observe(rms = 340.0, zcr = 0.11))

        // WavChunker splits 10s WAV into overlapping chunks with valid WAV headers
        val tmpWav = File.createTempFile("tapwing_test_overlap_", ".wav")
        val chunks = mutableListOf<File>()
        try {
            val pcmBytes = ByteArray((10L * WavHeaderUtil.PCM_BYTES_PER_SECOND).toInt()) { 1 }
            tmpWav.outputStream().use { out ->
                out.write(WavHeaderUtil.buildHeader(pcmBytes.size.toLong()))
                out.write(pcmBytes)
            }
            chunks += WavChunker.splitIfNeeded(tmpWav, maxChunkSeconds = 4, overlapSeconds = 1)
            assertTrue("Expected >= 3 overlapping chunks for 10s audio with 4s/1s stride", chunks.size >= 3)
            for (c in chunks) {
                assertTrue(c.length() > WavHeaderUtil.HEADER_BYTES)
            }
        } finally {
            chunks.filter { it != tmpWav }.forEach { it.delete() }
            tmpWav.delete()
        }
    }

    @Test
    fun audioLlmCleanOutputStripsAssistantPreambleAndLocalLlmScalesTokenBudget() {
        val stripped = LocalAudioLlmEngine.cleanOutput("Here is the cleaned transcript:\n\"Wir treffen uns morgen um 10 Uhr.\"")
        assertEquals("Wir treffen uns morgen um 10 Uhr.", stripped)

        val longText = "Das ist ein langer Beispielsatz für die lokale Sprachbereinigung. ".repeat(40)
        val tokens = LocalLlmEngine.computeMaxTokens(longText, WritingAction.VOICE_CLEANUP)
        assertTrue("Expected expanded token budget > 512 for long dictation, got $tokens", tokens > 512)
        assertTrue("Expected token budget capped <= 1280, got $tokens", tokens <= 1280)
    }
}
