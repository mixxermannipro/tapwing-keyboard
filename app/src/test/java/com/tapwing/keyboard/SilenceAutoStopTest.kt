// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.data.SilenceAutoStop
import com.tapwing.keyboard.voice.WavRecordingResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceAutoStopTest {

    @Test
    fun offNeverAutoStops() {
        assertFalse(WavRecordingResult.shouldAutoStopForSilence(0L, silenceMs = 60_000L, hasVoicedSpeech = true))
        assertFalse(WavRecordingResult.shouldAutoStopForSilence(-1L, silenceMs = 60_000L, hasVoicedSpeech = true))
    }

    @Test
    fun thresholdsStopOnlyAfterConfiguredSilence() {
        assertFalse(WavRecordingResult.shouldAutoStopForSilence(3_000L, silenceMs = 2_999L, hasVoicedSpeech = true))
        assertTrue(WavRecordingResult.shouldAutoStopForSilence(3_000L, silenceMs = 3_000L, hasVoicedSpeech = true))
        assertFalse(WavRecordingResult.shouldAutoStopForSilence(6_000L, silenceMs = 5_999L, hasVoicedSpeech = true))
        assertTrue(WavRecordingResult.shouldAutoStopForSilence(6_000L, silenceMs = 6_000L, hasVoicedSpeech = true))
        assertTrue(WavRecordingResult.shouldAutoStopForSilence(10_000L, silenceMs = 10_000L, hasVoicedSpeech = true))
    }

    @Test
    fun manualStopAlwaysWinsOverSilenceAutoStop() {
        // Even long past every configured threshold, a requested manual
        // stop must never be reported as a silence auto-stop.
        for (timeoutMs in listOf(3_000L, 6_000L, 10_000L)) {
            assertFalse(
                WavRecordingResult.shouldAutoStopForSilence(
                    timeoutMs = timeoutMs,
                    silenceMs = 60_000L,
                    hasVoicedSpeech = true,
                    manualStopRequested = true
                )
            )
        }
        // Control: without a manual stop the same silence does auto-stop.
        assertTrue(
            WavRecordingResult.shouldAutoStopForSilence(
                timeoutMs = 3_000L,
                silenceMs = 60_000L,
                hasVoicedSpeech = true,
                manualStopRequested = false
            )
        )
    }

    @Test
    fun initialSilenceBeforeFirstSpeechNeverStops() {
        assertFalse(WavRecordingResult.shouldAutoStopForSilence(3_000L, silenceMs = 30_000L, hasVoicedSpeech = false))
    }

    @Test
    fun silenceDurationIsDerivedFromPcmBytes() {
        // 3 seconds of 16 kHz mono 16-bit PCM = 96_000 bytes.
        assertEquals(3_000L, WavRecordingResult.silenceMsSinceLastVoiced(96_000L, 0L))
        assertEquals(0L, WavRecordingResult.silenceMsSinceLastVoiced(10L, 20L))
    }

    @Test
    fun prefEnumCarriesTimeouts() {
        assertEquals(0L, SilenceAutoStop.OFF.timeoutMs)
        assertEquals(3_000L, SilenceAutoStop.SECONDS_3.timeoutMs)
        assertEquals(6_000L, SilenceAutoStop.SECONDS_6.timeoutMs)
        assertEquals(10_000L, SilenceAutoStop.SECONDS_10.timeoutMs)
    }
}
