// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.voice.AudioSignalProcessor
import com.tapwing.keyboard.voice.DictationFidelityGuard
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.VoiceSelfTest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class DictationPipelineInstrumentedTest {

    @Test
    fun onDeviceVoicePipelinePreservesProperNamesAndSignals(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wavFile = File(context.cacheDir, "tapwing_instr_108_manuel.wav")
        if (wavFile.exists()) wavFile.delete()

        val ttsResult = VoiceSelfTest.synthesizeGermanWav16k(
            context = context,
            text = "Hallo Manuel, wir treffen uns um 14 Uhr 30",
            dest16kWav = wavFile,
            locale = Locale.GERMAN
        )
        if (ttsResult.isSuccess) {
            val parsed = AudioSignalProcessor.readWavToNormalizedFloats(wavFile)
            assertEquals(16_000, parsed.sampleRate)
            assertTrue("Expected synthesized audio samples on device", parsed.samples.size >= 4_000)
        }
        wavFile.delete()

        val dictFile = File(context.cacheDir, "tapwing_instr_108_dict.json")
        if (dictFile.exists()) dictFile.delete()
        val store = AdaptiveDictionaryStore(dictFile, synchronousPersistence = true)
        store.addCustomWord("Mandel", weight = 50)
        store.addCustomWord("Manuela", weight = 50)
        assertNull(store.bestFuzzyCustomMatch("Manuel", "de-DE"))

        val raw = "Hallo Manuel, wir treffen uns um 14 Uhr 30"
        val cleaned = NaturalVoiceCleaner.clean(raw, locale = "de-DE", dictionaryStore = store)
        assertEquals("Hallo Manuel, wir treffen uns um 14:30 Uhr.", cleaned)

        val mutated = "Hallo Mandel, wir treffen uns um 14:30 Uhr."
        assertFalse(DictationFidelityGuard.isFaithfulCleanup(raw, mutated, setOf("Manuel")))
        assertEquals(cleaned, DictationFidelityGuard.selectSafeCleanup(raw, cleaned, mutated, setOf("Manuel")))
        dictFile.delete()
        Unit
    }
}
