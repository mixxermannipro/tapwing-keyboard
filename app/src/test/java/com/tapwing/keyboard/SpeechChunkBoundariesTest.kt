// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunkBoundariesTest {
    @Test
    fun waitsForAPauseAndLeavesTheNextSpeechInTheTail() {
        val chunks = SpeechChunkBoundaries()
        assertNull(chunks.observe(3_200, voiced = true, decoderReady = true))
        assertNull(chunks.observe(80_000, voiced = true, decoderReady = true))
        // Thinking pause (2.0s) must NOT split the utterance prematurely.
        assertNull(chunks.observe(144_000, voiced = false, decoderReady = true))
        // Sustained pause (2.45s) cuts cleanly after trailing padding.
        assertEquals(0L until 86_400L, chunks.observe(158_400, voiced = false, decoderReady = true))
        assertNull(chunks.tail(161_000))
        chunks.observe(164_000, voiced = true, decoderReady = false)
        chunks.observe(190_000, voiced = true, decoderReady = false)
        assertEquals(86_400L until 192_000L, chunks.tail(192_000))
    }

    @Test
    fun ignoresNoiseOnlyTrailingSignalWithoutVoicedSpeechAfterCut() {
        val chunks = SpeechChunkBoundaries()
        chunks.observe(3_200, voiced = true, decoderReady = true)
        chunks.observe(80_000, voiced = true, decoderReady = true)
        chunks.observe(158_400, voiced = false, decoderReady = true)
        // Non-voiced signal/click after cut must NOT emit a spurious empty trailing chunk.
        chunks.observe(168_000, voiced = false, decoderReady = false, hasSignal = true)
        assertNull(chunks.tail(173_000))
    }

    @Test
    fun preservesOneContiguousRecordingWhenTheDecoderIsBusyOrThereIsNoPause() {
        val chunks = SpeechChunkBoundaries()
        chunks.observe(1_000, voiced = true, decoderReady = true)
        chunks.observe(90_000, voiced = true, decoderReady = true)
        assertNull(chunks.observe(168_400, voiced = false, decoderReady = false))
        assertNull(chunks.tail(168_400))
    }

    @Test
    fun forcesMaxChunkSplitOnContinuous28SecondSpeechWithoutPause() {
        val chunks = SpeechChunkBoundaries()
        val step = 2_656L // ~83ms PCM
        var offset = step
        var forcedSplit: LongRange? = null
        while (offset <= SpeechChunkBoundaries.PCM_BYTES_PER_SECOND * 30L) {
            val cut = chunks.observe(offset, voiced = true, decoderReady = true)
            if (cut != null) {
                forcedSplit = cut
                break
            }
            offset += step
        }
        assertNotNull(forcedSplit)
        assertTrue(forcedSplit!!.last - forcedSplit.first >= SpeechChunkBoundaries.HARD_MAX_CHUNK_BYTES)
    }

    @Test
    fun cutsOnMicroPauseAfter22SecondsOfSpeech() {
        val chunks = SpeechChunkBoundaries()
        chunks.observe(3_200L, voiced = true, decoderReady = true)
        chunks.observe(SpeechChunkBoundaries.SOFT_MAX_CHUNK_BYTES + 10_000L, voiced = true, decoderReady = true)
        // 350ms micro-pause (< normal 2400ms pause, >= 300ms micro-pause)
        val cut = chunks.observe(
            SpeechChunkBoundaries.SOFT_MAX_CHUNK_BYTES + 10_000L + 11_200L,
            voiced = false,
            decoderReady = true
        )
        assertNotNull(cut)
    }

    @Test
    fun adaptiveSpeechDetectorAdaptsToRoomNoiseWithoutTriggeringOnSilence() {
        val vad = AdaptiveSpeechDetector(initialFloor = 24.0)
        repeat(20) {
            assertFalse(vad.observe(18.0))
        }
        assertTrue(vad.noiseFloor < 22.0)
        assertTrue(vad.observe(120.0))

        // In a noisier room (~100 RMS), floor rises gradually while real speech (~400 RMS) still triggers
        val noisyVad = AdaptiveSpeechDetector(initialFloor = 80.0)
        repeat(15) { noisyVad.observe(110.0) }
        assertFalse(noisyVad.observe(120.0))
        assertTrue(noisyVad.observe(450.0))
    }

    @Test
    fun adaptiveSpeechDetectorReleasesContinuous120RmsBackgroundNoiseWithin4Seconds() {
        val vad = AdaptiveSpeechDetector(initialFloor = 24.0)
        // 80 frames at 50ms = 4.0 seconds of continuous 120 RMS room noise
        var released = false
        for (i in 1..80) {
            val voiced = vad.observe(120.0)
            if (i > 10 && !voiced) {
                released = true
                break
            }
        }
        assertTrue("Expected VAD to adapt upward and release 120 RMS within 4s", released)
        assertTrue("Real speech (420 RMS) must still trigger", vad.observe(420.0))
    }
}
