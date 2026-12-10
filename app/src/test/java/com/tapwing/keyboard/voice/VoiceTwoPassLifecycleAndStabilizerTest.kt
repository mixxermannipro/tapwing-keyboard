// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.text.InputType
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceTwoPassLifecycleAndStabilizerTest {

    @Test
    fun partialStabilizerLocksPrefixSuppressesSingleFrameJitterAndAcceptsSustainedRevision() {
        val stabilizer = PartialHypothesisStabilizer(
            confirmFrames = 2,
            unstableTailWords = 1,
            retractionConfirmFrames = 2
        )

        assertEquals("Hallo Welt", stabilizer.update("Hallo Welt"))
        assertEquals("Hallo Welt heute", stabilizer.update("Hallo Welt heute"))
        assertEquals("Hallo Welt heute", stabilizer.update("   "))
        val afterGlitch = stabilizer.update("Halle Welt heute Abend")
        assertTrue(afterGlitch.startsWith("Hallo Welt"))

        stabilizer.update("Guten Tag heute Abend")
        val afterSustained = stabilizer.update("Guten Tag heute Abend")
        assertEquals("Guten Tag heute Abend", afterSustained)

        val metrics = stabilizer.metrics()
        assertTrue(metrics.updates >= 5)
        assertTrue(metrics.emittedWords > 0)
        assertTrue(metrics.stabilityScore in 0.0..1.0)
    }

    @Test
    fun sessionLifecycleGuardPreventsStaleCallbacksDoubleCommitAndCleansTempRetryFiles() {
        var nowMs = 10_000L
        val guard = VoiceSessionLifecycleGuard(clockMs = { nowMs })

        val s1 = guard.beginSession()
        assertTrue(guard.isCurrent(s1))
        assertTrue(guard.tryMarkCommitted(s1))
        assertFalse(guard.tryMarkCommitted(s1))

        val s2 = guard.beginSession()
        assertTrue(s2 > s1)
        assertFalse(guard.isCurrent(s1))
        assertFalse(guard.tryMarkCommitted(s1))

        val tempWav = File.createTempFile("tapwing_retry_test_", ".wav")
        tempWav.writeBytes(ByteArray(WavHeaderUtil.HEADER_BYTES + 640) { 1 })
        assertTrue(guard.registerRetryArtifact(s2, tempWav, maxAgeMs = 5_000L))
        assertTrue(guard.hasValidRetryArtifact())

        val staleWav = File.createTempFile("tapwing_stale_test_", ".wav")
        staleWav.writeBytes(ByteArray(WavHeaderUtil.HEADER_BYTES + 640) { 1 })
        assertFalse(guard.registerRetryArtifact(s1, staleWav, maxAgeMs = 5_000L))
        assertFalse(staleWav.exists())

        val consumed = guard.consumeValidRetryArtifact()
        assertNotNull(consumed)
        assertEquals(s2, consumed?.sessionId)
        assertFalse(guard.hasValidRetryArtifact())

        assertTrue(guard.registerRetryArtifact(s2, tempWav, maxAgeMs = 2_000L))
        nowMs += 3_000L
        assertFalse(guard.hasValidRetryArtifact())
        assertFalse(tempWav.exists())

        val s3 = guard.beginSession()
        val cancelWav = File.createTempFile("tapwing_cancel_test_", ".wav")
        cancelWav.writeBytes(ByteArray(WavHeaderUtil.HEADER_BYTES + 640) { 1 })
        assertTrue(guard.registerRetryArtifact(s3, cancelWav, maxAgeMs = 60_000L))
        guard.invalidateActiveSession()
        assertFalse(guard.isCurrent(s3))
        assertFalse(cancelWav.exists())
        assertNull(guard.consumeValidRetryArtifact())
    }

    @Test
    fun atomicVoiceCommitFormatterAvoidsDuplicateSpacesAndRespectsPunctuation() {
        assertEquals("Hallo Welt.", AtomicVoiceCommitFormatter.formatForInsertion("Hallo Welt.", ""))
        assertEquals("Hallo Welt.", AtomicVoiceCommitFormatter.formatForInsertion("Hallo Welt.", "Vorher "))
        assertEquals(" Hallo Welt.", AtomicVoiceCommitFormatter.formatForInsertion("Hallo Welt.", "Vorher"))
        assertEquals(", oder?", AtomicVoiceCommitFormatter.formatForInsertion(", oder?", "Vorher"))
        assertEquals("Hallo", AtomicVoiceCommitFormatter.formatForInsertion("Hallo", "("))
        assertEquals(
            "Hallo ",
            AtomicVoiceCommitFormatter.stripTrailingComposing("Hallo vorläufig", "vorläufig")
        )
    }

    @Test
    fun consumerVoiceProcessingModeMigrationAndBackupRoundTripAreBackwardCompatible() {
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = VoiceProcessingMode.OFFLINE_ONLY.name,
                voiceEngine = VoiceEngineMode.CLOUD,
                voiceEngineTier = VoiceEngineTierPreference.CLOUD,
                cleanupProvider = AiProviderType.GEMINI_API,
                voiceAiPolish = true
            )
        )

        assertEquals(
            VoiceProcessingMode.BEST_QUALITY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.CLOUD,
                voiceEngineTier = VoiceEngineTierPreference.AUTO,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceAiPolish = false
            )
        )

        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_BASIC,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceAiPolish = true
            )
        )

        assertEquals(
            VoiceProcessingMode.AUTOMATIC,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
                voiceEngineTier = VoiceEngineTierPreference.AUTO,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceAiPolish = true
            )
        )

        val offlineApplied = TapwingPreferencesRepository.applyConsumerProcessingMode(
            TapwingPrefs(voiceEngine = VoiceEngineMode.CLOUD, voiceEngineTier = VoiceEngineTierPreference.CLOUD),
            VoiceProcessingMode.OFFLINE_ONLY
        )
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, offlineApplied.voiceProcessingMode)
        assertEquals(VoiceEngineMode.LOCAL_WHISPER, offlineApplied.voiceEngine)
        assertEquals(VoiceEngineTierPreference.AUTO, offlineApplied.voiceEngineTier)

        val exported = SettingsBackupCodec.exportToJson(
            TapwingPrefs(voiceProcessingMode = VoiceProcessingMode.BEST_QUALITY)
        )
        val restored = SettingsBackupCodec.importFromJson(exported, TapwingPrefs())
        assertEquals(VoiceProcessingMode.BEST_QUALITY, restored.voiceProcessingMode)

        val legacyJson = """{"schemaVersion":1,"voiceEngineTier":"CLOUD","voiceEngine":"CLOUD"}"""
        val migratedBackup = SettingsBackupCodec.importFromJson(legacyJson, TapwingPrefs())
        assertEquals(VoiceProcessingMode.BEST_QUALITY, migratedBackup.voiceProcessingMode)
    }

    @Test
    fun sensitiveContextFieldPolicyBlocksPasswordsPinsPhonesUrlsAndNonInteractiveFields() {
        val normal = EditorSessionSnapshot(
            packageName = "com.example.notes",
            inputType = InputType.TYPE_CLASS_TEXT,
            interactiveTypingAllowed = true,
            languageToolsAllowed = true,
            privateEditor = false,
            isPasswordField = false,
            isUrlField = false,
            smartFieldType = SmartFieldType.NONE
        )
        assertFalse(DictationContextPolicy.isSensitiveContextField(normal))

        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(isPasswordField = true)))
        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(privateEditor = true)))
        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(inputType = InputType.TYPE_CLASS_NUMBER)))
        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(inputType = InputType.TYPE_CLASS_PHONE)))
        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(smartFieldType = SmartFieldType.PHONE)))
        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(isUrlField = true)))
        assertTrue(DictationContextPolicy.isSensitiveContextField(normal.copy(smartFieldType = SmartFieldType.WEBSITE)))
        assertTrue(
            DictationContextPolicy.isSensitiveContextField(
                normal.copy(interactiveTypingAllowed = false, languageToolsAllowed = false)
            )
        )
    }
}
