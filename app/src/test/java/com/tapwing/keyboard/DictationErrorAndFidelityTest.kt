// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.CleanupPromptBuilder
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.voice.AudioSignalProcessor
import com.tapwing.keyboard.voice.DictationFidelityGuard
import com.tapwing.keyboard.voice.IncrementalWhisper
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt

class DictationErrorAndFidelityTest {

    private fun locateDictationResourceDir(): File {
        val candidates = listOf(
            File("src/test/resources/dictation"),
            File("app/src/test/resources/dictation")
        )
        return candidates.firstOrNull { it.isDirectory && File(it, "corpus.json").isFile }
            ?: error("Could not locate dictation test resources directory")
    }

    @Test
    fun syntheticAudioClipsDecodeAt16kMonoWithValidSpeechEnergy() {
        val dir = locateDictationResourceDir()
        val corpus = JSONObject(File(dir, "corpus.json").readText(Charsets.UTF_8))
        val clips = corpus.getJSONArray("audioClips")
        assertTrue("Expected at least 6 synthetic audio clips", clips.length() >= 6)

        for (i in 0 until clips.length()) {
            val clip = clips.getJSONObject(i)
            val wavFile = File(dir, clip.getString("file"))
            assertTrue("Missing synthetic WAV ${wavFile.path}", wavFile.isFile)
            val parsed = AudioSignalProcessor.readWavToNormalizedFloats(wavFile)
            assertEquals("WAV must be 16kHz: ${wavFile.name}", 16_000, parsed.sampleRate)
            assertTrue("WAV has too few samples: ${wavFile.name}", parsed.samples.size >= 4_000)

            var sumSq = 0.0
            for (s in parsed.samples) sumSq += s * s.toDouble()
            val rms = sqrt(sumSq / parsed.samples.size)
            assertTrue("Synthetic TTS WAV ${wavFile.name} appears silent (rms=$rms)", rms > 0.01)
        }
    }

    @Test
    fun regressionCorpusAchievesNearZeroWerAndHighProperNounHitRate() {
        val dir = locateDictationResourceDir()
        val corpus = JSONObject(File(dir, "corpus.json").readText(Charsets.UTF_8))
        val cases = corpus.getJSONArray("cases")
        assertTrue(cases.length() >= 10)

        val pairs = mutableListOf<Pair<String, List<String>>>()
        var totalWer = 0.0

        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val raw = c.getString("raw")
            val expected = c.getString("expected")
            val locale = c.getString("locale")
            val multilingual = c.getBoolean("multilingual")
            val nounsJson = c.getJSONArray("requiredProperNouns")
            val requiredNouns = (0 until nounsJson.length()).map { nounsJson.getString(it) }

            val cleaned = NaturalVoiceCleaner.clean(
                rawTranscript = raw,
                locale = locale,
                removeFillers = true,
                autoPunctuate = true,
                dictionaryStore = null,
                multilingual = multilingual,
                autoBulletLists = true
            )

            assertEquals("Failed corpus case '${c.getString("id")}'", expected, cleaned)
            totalWer += DictationFidelityGuard.wordErrorRate(expected, cleaned)
            pairs += cleaned to requiredNouns
        }

        val avgWer = totalWer / cases.length()
        val nounHitRate = DictationFidelityGuard.properNounHitRate(pairs)
        assertTrue("Expected avg WER <= 0.05 on regression corpus, got $avgWer", avgWer <= 0.05)
        assertTrue("Expected proper-noun hit rate >= 0.95, got $nounHitRate", nounHitRate >= 0.95)
    }

    @Test
    fun personalDictionaryFuzzyMatchNeverSwapsManuelAndMandelOrManuela() {
        val tempDir = Files.createTempDirectory("tapwing-dict-108").toFile()
        try {
            val storeWithMandelAndManuela = AdaptiveDictionaryStore(
                storageFile = File(tempDir, "dict1.json"),
                synchronousPersistence = true
            )
            storeWithMandelAndManuela.addCustomWord("Mandel", weight = 50)
            storeWithMandelAndManuela.addCustomWord("Manuela", weight = 50)
            storeWithMandelAndManuela.addCustomWord("Tapwing", weight = 50)
            storeWithMandelAndManuela.addCustomWord("Kubernetes", weight = 40)

            assertNull(storeWithMandelAndManuela.bestFuzzyCustomMatch("Manuel", "de-DE"))
            assertNull(storeWithMandelAndManuela.bestFuzzyCustomMatch("manuel", "de-DE"))
            assertEquals("Tapwing", storeWithMandelAndManuela.bestFuzzyCustomMatch("Tapwig", "de-DE"))
            assertEquals("Kubernetes", storeWithMandelAndManuela.bestFuzzyCustomMatch("Kubernetis", "de-DE"))

            val cleanedManuel = NaturalVoiceCleaner.clean(
                "Hallo Manuel, wir treffen Manuela wegen Mandel und Tapwig",
                locale = "de-DE",
                dictionaryStore = storeWithMandelAndManuela
            )
            assertEquals("Hallo Manuel, wir treffen Manuela wegen Mandel und Tapwing.", cleanedManuel)

            val storeWithManuel = AdaptiveDictionaryStore(
                storageFile = File(tempDir, "dict2.json"),
                synchronousPersistence = true
            )
            storeWithManuel.addCustomWord("Manuel", weight = 80)
            assertNull(storeWithManuel.bestFuzzyCustomMatch("Mandel", "de-DE"))
            assertNull(storeWithManuel.bestFuzzyCustomMatch("Manuell", "de-DE"))
            assertNull(storeWithManuel.bestFuzzyCustomMatch("Emanuel", "de-DE"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fidelityGuardRejectsAiWordSubstitutionAndFallsBackToRuleCleaned() {
        val raw = "Hallo Manuel, wir treffen uns um 14 Uhr 30"
        val ruleCleaned = NaturalVoiceCleaner.clean(raw, locale = "de-DE")
        assertEquals("Hallo Manuel, wir treffen uns um 14:30 Uhr.", ruleCleaned)

        // Simulated LLM hallucination: "Manuel" replaced by similar-sounding "Mandel"
        val hallucinated = "Hallo Mandel, wir treffen uns um 14:30 Uhr."
        assertFalse(DictationFidelityGuard.isFaithfulCleanup(raw, hallucinated, setOf("Manuel")))
        assertEquals(
            ruleCleaned,
            DictationFidelityGuard.selectSafeCleanup(raw, ruleCleaned, hallucinated, setOf("Manuel"))
        )

        // Faithful AI formatting cleanup is preserved
        val faithfulAi = "Hallo Manuel, wir treffen uns um 14:30 Uhr!"
        assertTrue(DictationFidelityGuard.isFaithfulCleanup(raw, faithfulAi, setOf("Manuel")))
        assertEquals(
            faithfulAi,
            DictationFidelityGuard.selectSafeCleanup(raw, ruleCleaned, faithfulAi, setOf("Manuel"))
        )

        // Custom vocabulary typo fix stays allowed when the word is explicitly in customVocabulary
        val typoRaw = "ich treffe maier wegen tapwig"
        val customClean = "Ich treffe Meyer wegen Tapwing."
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                typoRaw,
                customClean,
                setOf("Meyer", "Tapwing")
            )
        )
    }

    @Test
    fun sherpaHotwordTokenizationBuildsSentencePieceSequencesSafely() {
        val tempDir = Files.createTempDirectory("tapwing-sherpa-hw").toFile()
        try {
            val tokensFile = File(tempDir, "tokens.txt")
            tokensFile.writeText(
                listOf(
                    "<blk> 0",
                    "<unk> 1",
                    "▁ 2",
                    "▁Man 3",
                    "u 4",
                    "el 5",
                    "▁Tap 6",
                    "w 7",
                    "ing 8",
                    "▁K 9",
                    "uber 10",
                    "net 11",
                    "es 12"
                ).joinToString("\n"),
                Charsets.UTF_8
            )

            val parsedHint = IncrementalWhisper.parseHotwords("Manuel, Tapwing, 1, UnknownWord")
            assertEquals(setOf("Manuel", "Tapwing", "UnknownWord"), parsedHint)

            val hotwordsStr = SherpaOnnxEngine.buildHotwordsString(
                listOf("Manuel", "Tapwing", "Kubernetes", "UnmöglichesWort"),
                tokensFile
            )
            assertEquals(
                "▁Man u el\n▁Tap w ing\n▁K uber net es",
                hotwordsStr
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun promptsEnforceStrictProperNameAndWordFidelity() {
        val prompt = CleanupPromptBuilder.buildDefaultPrompt()
        assertTrue(prompt.contains("Strict word-fidelity"))
        assertTrue(prompt.contains("NEVER replace a recognized word or proper name"))
    }
}
