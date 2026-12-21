// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.ime.VoiceSessionCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class DictationIssue202RegressionTest {

    @Test
    fun silenceWithStopClickTransientIsRejectedWhileQuietHumanSpeechPasses() {
        val dummyFile = File("dummy.wav")
        // Pure silence: peak 0, 0 voiced frames -> rejected
        val pureSilence = WavRecordingResult(
            file = dummyFile,
            durationMs = 1500L,
            peakSampleAbs = 0,
            voicedFrames = 0
        )
        assertTrue(pureSilence.shouldRejectCapture())

        // Silence + 35ms mechanical stop click: high peak (6835) but only 1-2 voiced frames -> rejected
        val clickSilence = WavRecordingResult(
            file = dummyFile,
            durationMs = 2200L,
            peakSampleAbs = 6835,
            voicedFrames = 1
        )
        assertTrue(clickSilence.shouldRejectCapture())

        // Quiet human speech (like FLEURS ho_en_fleurs_05, peak 113, sustained voiced frames) -> accepted
        val quietSpeech = WavRecordingResult(
            file = dummyFile,
            durationMs = 4320L,
            peakSampleAbs = 113,
            voicedFrames = 32
        )
        assertFalse(quietSpeech.shouldRejectCapture())
    }

    @Test
    fun adaptiveSpeechDetectorDetectsQuietHumanSpeechWithoutLockingOnRoomNoise() {
        val vad = AdaptiveSpeechDetector(initialFloor = 24.0)
        // Settle onto quiet background (1.2 RMS like FLEURS ho_en_fleurs_05)
        repeat(20) { assertFalse(vad.observe(1.2, zcr = 0.08)) }
        // Quiet speech burst (28 RMS, ZCR ~0.07) must register as voiced!
        assertTrue(vad.observe(28.0, zcr = 0.07))
        assertTrue(vad.observe(39.7, zcr = 0.048))
        // Pure silence with stop-click ZCR near noise must stay unvoiced when low energy
        assertFalse(vad.observe(2.0, zcr = 0.50))
    }

    @Test
    fun streamingGainDoesNotAmplifyPureSilenceOrLowNoiseFloor() {
        assertEquals(1.0f, AudioSignalProcessor.nextStreamingGain(framePeak = 0.002f, currentGain = 3.2f), 0.0001f)
        assertEquals(1.0f, AudioSignalProcessor.nextStreamingGain(framePeak = 0.007f, currentGain = 2.5f), 0.0001f)
        assertTrue(AudioSignalProcessor.nextStreamingGain(framePeak = 0.08f, currentGain = 1.0f) > 1.0f)
    }

    @Test
    fun findWavDataChunkHandlesFfmpegListInfoMetadataHeader() {
        // Build a synthetic WAV with a 26-byte LIST metadata chunk before `data` (total header = 78 bytes).
        val pcm = byteArrayOf(0x34, 0x12, 0x78, 0x56, 0x00, 0x00, 0x01, 0x00)
        val out = ByteArrayOutputStream()
        val listPayload = "INFOISFT".toByteArray(Charsets.US_ASCII) + ByteArray(10)
        val totalAfterRiff = 4 + 24 + 8 + listPayload.size + 8 + pcm.size
        fun leInt(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
        fun leShort(v: Short) = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v).array()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(leInt(totalAfterRiff))
        out.write("WAVE".toByteArray(Charsets.US_ASCII))
        out.write("fmt ".toByteArray(Charsets.US_ASCII))
        out.write(leInt(16))
        out.write(leShort(1)); out.write(leShort(1))
        out.write(leInt(16_000)); out.write(leInt(32_000))
        out.write(leShort(2)); out.write(leShort(16))
        out.write("LIST".toByteArray(Charsets.US_ASCII))
        out.write(leInt(listPayload.size))
        out.write(listPayload)
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(leInt(pcm.size))
        out.write(pcm)

        val loc = AudioSignalProcessor.findWavDataChunk(out.toByteArray())
        assertNotNull(loc)
        val (offset, size) = checkNotNull(loc)
        assertTrue("data offset must skip LIST chunk (>44), got $offset", offset > 44)
        assertEquals(pcm.size, size)
    }

    @Test
    fun wholeWavSinglePassThresholdCoversTypicalDictations() {
        val tempDir = Files.createTempDirectory("tapwing-wholewav").toFile()
        try {
            val sherpa = checkNotNull(LocalModelCatalog.findById("sherpa-fastconformer-de-pc-int8"))
            val shortWav = File(tempDir, "short.wav").apply {
                writeBytes(ByteArray(44 + 32_000 * 18)) // 18s
            }
            val longWav = File(tempDir, "long.wav").apply {
                writeBytes(ByteArray(44 + 32_000 * 30)) // 30s
            }
            assertTrue(VoiceCaptureTranscriber.shouldPreferWholeWavDecode(shortWav, sherpa))
            assertFalse(VoiceCaptureTranscriber.shouldPreferWholeWavDecode(longWav, sherpa))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun sherpaHotwordsTokenizeUmlautWordsUsingStandaloneSentencePieceMarker() {
        val tempDir = Files.createTempDirectory("tapwing-hw-umlaut").toFile()
        try {
            val tokensFile = File(tempDir, "tokens.txt")
            tokensFile.writeText(
                listOf(
                    "<blk> 0",
                    "▁ 1",
                    "Ö 2",
                    "z 3",
                    "t 4",
                    "ü 5",
                    "r 6",
                    "k 7"
                ).joinToString("\n"),
                Charsets.UTF_8
            )
            val hw = SherpaOnnxEngine.buildHotwordsString(listOf("Öztürk"), tokensFile)
            assertEquals("▁ Ö z t ü r k", hw)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun dictionaryFuzzyMatchNeverOverwritesEnglishManualOrGermanMandelManuela() {
        val tempDir = Files.createTempDirectory("tapwing-dict-202").toFile()
        try {
            val store = AdaptiveDictionaryStore(File(tempDir, "dict.json"), synchronousPersistence = true)
            store.addCustomWord("Manuel", weight = 90)
            assertNull(store.bestFuzzyCustomMatch("manual", "en-US"))
            assertNull(store.bestFuzzyCustomMatch("manuals", "en-US"))
            assertNull(store.bestFuzzyCustomMatch("almond", "en-US"))
            assertNull(store.bestFuzzyCustomMatch("Mandel", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Mangel", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Mantel", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("manuell", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Manuela", "de-DE"))

            val cleanedEn = NaturalVoiceCleaner.clean(
                "Please read the user manual carefully",
                locale = "en-US",
                dictionaryStore = store
            )
            assertEquals("Please read the user manual carefully.", cleanedEn)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun personalProfileNamesRankAheadOfGenericLearnedWordsForHotwords() {
        val tempDir = Files.createTempDirectory("tapwing-vocab-prio").toFile()
        try {
            val store = AdaptiveDictionaryStore(File(tempDir, "dict.json"), synchronousPersistence = true)
            // Add many frequent generic words so learnedUnigrams would evict profile names if placed first.
            repeat(30) { idx ->
                val word = "alltagswort${'a' + (idx % 26)}${'a' + (idx / 26)}"
                repeat(5) {
                    store.recordTypedWord(word, previousWord = null, learningEnabled = true, incognito = false, locale = "de-DE")
                }
            }
            val prefs = TapwingPrefs(
                incognitoMode = false,
                personalProfile = PersonalProfile(firstName = "Manuel", lastName = "Blasaditsch", city = "Karlshuld")
            )
            val vocab = VoiceSessionCoordinator.buildCustomVoiceVocabulary(
                prefs = prefs,
                privateEditor = false,
                dictionaryStore = store,
                appPackage = null
            )
            val firstThree = vocab.take(3)
            assertEquals(listOf("Manuel", "Blasaditsch", "Karlshuld"), firstThree)
            assertTrue(store.topCustomHotwordsForVoice(25).isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cleanerAndSystemSpeechJoinAvoidFalseMidClauseCapitalization() {
        val cleaned = NaturalVoiceCleaner.clean(
            "Ich wollte dir sagen, Dass wir morgen um zehn starten",
            locale = "de-DE"
        )
        assertEquals("Ich wollte dir sagen, dass wir morgen um zehn starten.", cleaned)

        // Genuine sentence boundary after period must keep capitalization!
        val twoSentences = NaturalVoiceCleaner.clean(
            "Der Bericht ist fertig. Dass wir starten, freut mich.",
            locale = "de-DE"
        )
        assertEquals("Der Bericht ist fertig. Dass wir starten, freut mich.", twoSentences)

        // SystemSpeechSessionRunner continuation join lowers mid-clause conjunction capitalization
        assertEquals(
            "Ich wollte dir sagen dass wir morgen starten",
            SystemSpeechSessionRunner.joinContinuationSegment("Ich wollte dir sagen", "Dass wir morgen starten")
        )
        assertEquals(
            "Der Bericht ist fertig. Dass wir starten",
            SystemSpeechSessionRunner.joinContinuationSegment("Der Bericht ist fertig.", "Dass wir starten")
        )
    }

    @Test
    fun joinTranscriptSegmentsStitchesMidClauseThinkingPausesWithoutBrokenPeriods() {
        assertEquals(
            "Ich wollte dir noch sagen, dass wir den Termin auf Freitag verschieben können.",
            IncrementalWhisper.joinTranscriptSegments(
                "Ich wollte dir noch sagen.",
                "Dass wir den Termin auf Freitag verschieben können."
            )
        )
        assertEquals(
            "I was wondering if we could move the call.",
            IncrementalWhisper.joinTranscriptSegments(
                "I was wondering.",
                "If we could move the call."
            )
        )
    }

    @Test
    fun ordinalListFormattingStripsDanglingConjunctionBeforeSecondItem() {
        val cleanedDe = NaturalVoiceCleaner.clean(
            "erstens müssen wir testen, und zweitens schauen wir nochmal",
            locale = "de-DE"
        )
        assertFalse("Must not leave dangling 'und' before 2.: $cleanedDe", cleanedDe.contains("und\n2."))
        assertTrue("Expected numbered items: $cleanedDe", cleanedDe.contains("1.") && cleanedDe.contains("\n2."))
    }

    @Test
    fun cleanupPromptIncludesLongPauseContinuityAndNoDegradationRule() {
        val prompt = com.tapwing.keyboard.ai.CleanupPromptBuilder.buildDefaultPrompt(
            activeKeyboardLocale = "de",
            useSystemLanguage = false
        )
        assertTrue(prompt.contains("mid-sentence thinking pauses"))
        assertTrue(prompt.contains("no-degradation rule"))
    }

    @Test
    fun dictionaryFuzzyMatchUniversallyProtectsUnseenMinimalPairs() {
        val tempDir = Files.createTempDirectory("tapwing-dict-universal").toFile()
        try {
            val store = AdaptiveDictionaryStore(File(tempDir, "dict.json"), synchronousPersistence = true)
            store.addCustomWord("Berger", weight = 90)
            store.addCustomWord("Keller", weight = 90)
            store.addCustomWord("Martin", weight = 90)
            store.addCustomWord("Lukas", weight = 90)
            store.addCustomWord("Sommer", weight = 90)
            store.addCustomWord("Tapwing", weight = 50)
            store.addCustomWord("Kubernetes", weight = 50)

            assertNull(store.bestFuzzyCustomMatch("Bürger", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Killer", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Marten", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Luken", "de-DE"))
            assertNull(store.bestFuzzyCustomMatch("Hammer", "de-DE"))
            assertEquals("Tapwing", store.bestFuzzyCustomMatch("Tapwig", "de-DE"))
            assertEquals("Kubernetes", store.bestFuzzyCustomMatch("Kubernetis", "en-US"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun englishCompactClockTimeFormatsTimeWithoutTouchingCounts() {
        assertEquals(
            "Send the slides before 4:30.",
            NaturalVoiceCleaner.clean("Send the slides before 430", locale = "en-US")
        )
        assertEquals(
            "We need it before 500 people arrive.",
            NaturalVoiceCleaner.clean("We need it before 500 people arrive", locale = "en-US")
        )
        assertEquals(
            "Let us meet at 9:15.",
            NaturalVoiceCleaner.clean("Let us meet at 915", locale = "de-DE", multilingual = true)
        )
    }

    @Test
    fun otherLanguagesPreserveMidClauseContinuationsWithoutAlteringSentenceBoundaries() {
        // Space-stitched languages (fr, es, it, pt, nl, tr)
        assertEquals(
            "Je voulais dire que nous partons demain.",
            IncrementalWhisper.joinTranscriptSegments("Je voulais dire.", "Que nous partons demain.")
        )
        assertEquals(
            "Quería decir porque llegamos tarde.",
            IncrementalWhisper.joinTranscriptSegments("Quería decir.", "Porque llegamos tarde.")
        )
        assertEquals(
            "Volevo sapere quando iniziate.",
            IncrementalWhisper.joinTranscriptSegments("Volevo sapere.", "Quando iniziate.")
        )
        assertEquals(
            "Ik wilde zeggen omdat we tijd hebben.",
            IncrementalWhisper.joinTranscriptSegments("Ik wilde zeggen.", "Omdat we tijd hebben.")
        )
        assertEquals(
            "Geciktim çünkü trafik vardı.",
            IncrementalWhisper.joinTranscriptSegments("Geciktim.", "Çünkü trafik vardı.")
        )

        // Comma-stitched languages (pl, ru, uk, el)
        assertEquals(
            "Chciałem powiedzieć, że zaczynamy jutro.",
            IncrementalWhisper.joinTranscriptSegments("Chciałem powiedzieć.", "Że zaczynamy jutro.")
        )
        assertEquals(
            "Я хотел сказать, что мы готовы.",
            IncrementalWhisper.joinTranscriptSegments("Я хотел сказать.", "Что мы готовы.")
        )
        assertEquals(
            "Я хотів сказати, що ми готові.",
            IncrementalWhisper.joinTranscriptSegments("Я хотів сказати.", "Що ми готові.")
        )
        assertEquals(
            "Ήθελα να πω, ότι είμαστε έτοιμοι.",
            IncrementalWhisper.joinTranscriptSegments("Ήθελα να πω.", "Ότι είμαστε έτοιμοι.")
        )

        // SystemSpeechSessionRunner mid-clause join vs genuine sentence end
        assertEquals(
            "Je pensais que c'est prêt",
            SystemSpeechSessionRunner.joinContinuationSegment("Je pensais", "Que c'est prêt")
        )
        assertEquals(
            "C'est fini. Que faisons-nous",
            SystemSpeechSessionRunner.joinContinuationSegment("C'est fini.", "Que faisons-nous")
        )

        // NaturalVoiceCleaner comma-cap normalization for other languages
        assertEquals(
            "Je pense, que nous pouvons partir.",
            NaturalVoiceCleaner.clean("Je pense, Que nous pouvons partir", locale = "fr-FR")
        )
        assertEquals(
            "Penso, che possiamo iniziare.",
            NaturalVoiceCleaner.clean("Penso, Che possiamo iniziare", locale = "it-IT")
        )
        assertEquals(
            "Я думаю, что мы готовы.",
            NaturalVoiceCleaner.clean("Я думаю, Что мы готовы", locale = "ru-RU")
        )
        assertEquals(
            "C'est fini. Que faisons-nous.",
            NaturalVoiceCleaner.clean("C'est fini. Que faisons-nous", locale = "fr-FR")
        )
        // Portuguese & Polish
        assertEquals(
            "Eu fui, mas ela ficou.",
            NaturalVoiceCleaner.clean("Eu fui, Mas ela ficou", locale = "pt-PT")
        )
        assertEquals(
            "Wiem, że to działa.",
            NaturalVoiceCleaner.clean("Wiem, Że to działa", locale = "pl-PL")
        )
        // Ukrainian & Greek
        assertEquals(
            "Я знаю, що це працює.",
            NaturalVoiceCleaner.clean("Я знаю, Що це працює", locale = "uk-UA")
        )
        assertEquals(
            "Ξέρω, ότι λειτουργεί.",
            NaturalVoiceCleaner.clean("Ξέρω, Ότι λειτουργεί", locale = "el-GR")
        )
    }
}
