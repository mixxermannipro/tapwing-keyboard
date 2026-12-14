// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.speech.SpeechRecognizer
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.settings.DictationModeMapping
import com.tapwing.keyboard.settings.SimpleSttMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceBackendConsolidationTest {

    @Test
    fun curatedPrimarySpeechModelsReturnFastLocalAndMultilingualSherpaModels() {
        val deModels = LocalModelCatalog.curatedPrimarySpeechModels("de-DE")
        assertEquals(2, deModels.size)
        assertTrue(deModels.all { it.kind.isSherpa })
        assertEquals("sherpa-fastconformer-de-pc-int8", deModels[0].id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", deModels[1].id)
        assertTrue(deModels.all { it.sha256.length == 64 && it.exactSizeBytes > 0L })

        val enModels = LocalModelCatalog.curatedPrimarySpeechModels("en-US")
        assertEquals(2, enModels.size)
        assertTrue(enModels.all { it.kind.isSherpa })
        assertEquals("sherpa-canary-180m-flash-int8", enModels[0].id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", enModels[1].id)
        assertTrue(enModels.all { it.sha256.length == 64 && it.exactSizeBytes > 0L })

        val fallbackModels = LocalModelCatalog.curatedPrimarySpeechModels("zh-CN")
        assertTrue(fallbackModels.isNotEmpty())
        assertTrue(fallbackModels.all { it.kind.isSherpa })
        assertEquals(fallbackModels.size, fallbackModels.distinctBy { it.id }.size)
    }

    @Test
    fun systemSpeechErrorMessagesAreLocalizedAndClear() {
        assertEquals(
            "Netzwerk-Timeout bei Spracherkennung",
            SystemSpeechSessionRunner.mapSpeechError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT, "de-DE")
        )
        assertEquals(
            "Speech network timeout",
            SystemSpeechSessionRunner.mapSpeechError(SpeechRecognizer.ERROR_NETWORK, "en-US")
        )
        assertEquals(
            "Mikrofonberechtigung fehlt",
            SystemSpeechSessionRunner.mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, "de")
        )
        assertEquals(
            "No speech matched",
            SystemSpeechSessionRunner.mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH, "en-GB")
        )
        assertEquals(
            "Audio recording error",
            SystemSpeechSessionRunner.mapSpeechError(SpeechRecognizer.ERROR_AUDIO, "en")
        )
    }

    @Test
    fun legacyVoicePrefsMigrateCleanlyAndKeepConsentBoundariesIntact() {
        val legacyJson = """{"schemaVersion":1,"voiceEngineTier":"CLOUD","voiceEngine":"CLOUD","voiceTwoPassPipelineEnabled":false}"""
        val restored = SettingsBackupCodec.importFromJson(legacyJson, TapwingPrefs())
        assertEquals(VoiceProcessingMode.BEST_QUALITY, restored.voiceProcessingMode)
        assertFalse(restored.voiceTwoPassPipelineEnabled)
        assertFalse(CloudProviderPolicy.hasConsent(restored.consentedCloudProviders, AiProviderType.GROQ_API))

        val switchedLocal = DictationModeMapping.applySttMode(
            prefs = restored.copy(consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)),
            mode = SimpleSttMode.LOCAL,
            androidOnDeviceAvailable = true
        )
        assertFalse(switchedLocal.voiceEngine.usesCloudAudio)
        assertEquals(VoiceEngineMode.LOCAL_WHISPER, switchedLocal.voiceEngine)
        assertEquals(VoiceEngineTierPreference.AUTO, switchedLocal.voiceEngineTier)
    }
}
