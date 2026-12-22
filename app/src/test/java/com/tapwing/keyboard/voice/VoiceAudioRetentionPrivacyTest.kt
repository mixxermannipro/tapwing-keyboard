// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceAudioRetentionPrivacyTest {

    private fun createTempWav(name: String): File {
        val file = File.createTempFile(name, ".wav")
        file.writeBytes(ByteArray(WavHeaderUtil.HEADER_BYTES + 128) { 1 })
        return file
    }

    @Test
    fun retryArtifactExpiresAndDeletesFileAfterTtl() {
        var now = 10_000L
        val guard = VoiceSessionLifecycleGuard(clockMs = { now })
        val sessionId = guard.beginSession()
        val wav = createTempWav("tapwing_ttl_")

        assertTrue(guard.registerRetryArtifact(sessionId, wav, maxAgeMs = 5_000L))
        assertTrue(guard.hasValidRetryArtifact())

        now += 5_001L
        assertFalse(guard.hasValidRetryArtifact())
        assertNull(guard.consumeValidRetryArtifact())
        assertFalse(wav.exists())
    }

    @Test
    fun retryArtifactClearedOnCancelNewSessionOrTrimMemory() {
        val guard = VoiceSessionLifecycleGuard()
        val firstSession = guard.beginSession()
        val firstWav = createTempWav("tapwing_cancel_")

        assertTrue(guard.registerRetryArtifact(firstSession, firstWav))
        guard.clearRetryArtifact()
        assertFalse(firstWav.exists())
        assertNull(guard.consumeValidRetryArtifact())

        val secondSession = guard.beginSession()
        val secondWav = createTempWav("tapwing_invalidate_")
        assertTrue(guard.registerRetryArtifact(secondSession, secondWav))
        guard.invalidateActiveSession()
        assertFalse(secondWav.exists())
        assertNull(guard.consumeValidRetryArtifact())
    }

    @Test
    fun retryArtifactCanOnlyBeConsumedOnce() {
        val guard = VoiceSessionLifecycleGuard()
        val sessionId = guard.beginSession()
        val wav = createTempWav("tapwing_consume_")
        try {
            assertTrue(guard.registerRetryArtifact(sessionId, wav))
            val consumed = guard.consumeValidRetryArtifact()
            assertNotNull(consumed)
            assertNull(guard.consumeValidRetryArtifact())
        } finally {
            wav.delete()
        }
    }

    @Test
    fun voiceControllerDoesNotRetainRawAudioInRam() {
        val controllerSrc = File("src/main/java/com/tapwing/keyboard/voice/TapwingVoiceController.kt").readText()
        assertFalse(controllerSrc.contains("LastAudioRingBuffer"))
        assertFalse(controllerSrc.contains("lastAudioRingBuffer"))
        assertFalse(controllerSrc.contains("recording.file.readBytes()"))
        assertTrue(controllerSrc.contains("clearPendingRetryAudio()"))
        assertTrue(controllerSrc.contains("activeAllowRetryArtifact"))

        val ringBufferFile = File("src/main/java/com/tapwing/keyboard/stt/LastAudioRingBuffer.kt")
        assertFalse("LastAudioRingBuffer.kt must stay deleted", ringBufferFile.exists())
    }

    @Test
    fun imeServiceWipesRetryAudioOnScreenOffAndTrimMemory() {
        val imeSrc = File("src/main/java/com/tapwing/keyboard/ime/TapwingInputMethodService.kt").readText()
        val trimIdx = imeSrc.indexOf("override fun onTrimMemory")
        assertTrue(trimIdx > 0)
        val trimBlock = imeSrc.substring(trimIdx, (trimIdx + 700).coerceAtMost(imeSrc.length))
        assertTrue(trimBlock.contains("clearPendingRetryAudio()"))

        val screenOffIdx = imeSrc.indexOf("Intent.ACTION_SCREEN_OFF")
        assertTrue(screenOffIdx > 0)
        val screenOffBlock = imeSrc.substring(screenOffIdx, (screenOffIdx + 600).coerceAtMost(imeSrc.length))
        assertTrue(screenOffBlock.contains("voiceCoordinator.cancel(keepRotationResume = false)"))
        assertTrue(screenOffBlock.contains("clearPendingRetryAudio()"))
    }
}
