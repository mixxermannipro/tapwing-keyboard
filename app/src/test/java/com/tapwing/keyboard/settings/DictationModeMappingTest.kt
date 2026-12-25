// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationModeMappingTest {

    // --- Three primary consumer options onto the single Two-Pass pipeline ---

    @Test
    fun threeVoiceModesMapDeterministicallyOntoSingleTwoPassPipeline() {
        val base = TapwingPrefs(
            voiceTwoPassPipelineEnabled = false,
            selectedWhisperModelId = "sherpa-parakeet-ultra-0.6b-int8",
            voiceCleanupPrompt = "keep names verbatim",
            consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)
        )

        val fastOffline = DictationModeMapping.applyVoiceMode(base, SimpleVoiceMode.FAST_OFFLINE)
        assertTrue(fastOffline.voiceTwoPassPipelineEnabled)
        assertEquals(VoiceEngineMode.LOCAL_WHISPER, fastOffline.voiceEngine)
        assertEquals(SttPipelineMode.LOCAL_ONLY, fastOffline.sttPipelineMode)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, fastOffline.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.LOCAL_BASIC, fastOffline.voiceEngineTier)
        assertFalse(fastOffline.voiceAiPolish)
        assertEquals(AiProviderType.LOCAL_RULES, fastOffline.cleanupProvider)
        assertEquals(SimpleVoiceMode.FAST_OFFLINE, DictationModeMapping.voiceModeFor(fastOffline))
        assertEquals(SimpleSttMode.LOCAL, DictationModeMapping.sttModeFor(fastOffline))
        assertEquals(SimpleCleanupMode.OFF, DictationModeMapping.cleanupModeFor(fastOffline))
        assertFalse(DictationModeMapping.isHybridCloudCleanup(fastOffline))
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", fastOffline.selectedWhisperModelId)
        assertEquals("keep names verbatim", fastOffline.voiceCleanupPrompt)

        val smartOffline = DictationModeMapping.applyVoiceMode(
            fastOffline,
            SimpleVoiceMode.SMART_OFFLINE_AI,
            localLlmModelId = "llm-lfm2.5-1.2b-q4km"
        )
        assertTrue(smartOffline.voiceTwoPassPipelineEnabled)
        assertEquals(VoiceEngineMode.LOCAL_WHISPER, smartOffline.voiceEngine)
        assertEquals(SttPipelineMode.LOCAL_ONLY, smartOffline.sttPipelineMode)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, smartOffline.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.LOCAL_PLUS, smartOffline.voiceEngineTier)
        assertTrue(smartOffline.voiceAiPolish)
        assertEquals(AiProviderType.LOCAL_LLM, smartOffline.cleanupProvider)
        assertEquals("llm-lfm2.5-1.2b-q4km", smartOffline.cleanupModel)
        assertEquals("llm-lfm2.5-1.2b-q4km", smartOffline.selectedLlmModelId)
        assertEquals(SimpleVoiceMode.SMART_OFFLINE_AI, DictationModeMapping.voiceModeFor(smartOffline))
        assertEquals(SimpleSttMode.LOCAL, DictationModeMapping.sttModeFor(smartOffline))
        assertEquals(SimpleCleanupMode.LOCAL, DictationModeMapping.cleanupModeFor(smartOffline))
        assertFalse(DictationModeMapping.isHybridCloudCleanup(smartOffline))

        val smartAudioLlm = DictationModeMapping.applyVoiceMode(
            fastOffline,
            SimpleVoiceMode.SMART_OFFLINE_AI,
            localLlmModelId = "llm-lfm2.5-1.2b-q4km",
            hasInstalledAudioLlm = true
        )
        assertEquals(VoiceEngineTierPreference.LOCAL_AUDIO_LLM, smartAudioLlm.voiceEngineTier)
        assertEquals(SimpleVoiceMode.SMART_OFFLINE_AI, DictationModeMapping.voiceModeFor(smartAudioLlm))

        val cloudKey = DictationModeMapping.applyVoiceMode(
            smartOffline,
            SimpleVoiceMode.CUSTOM_CLOUD_KEY,
            cloudProvider = AiProviderType.GROQ_API,
            cloudModel = "openai/gpt-oss-20b"
        )
        assertTrue(cloudKey.voiceTwoPassPipelineEnabled)
        assertEquals(VoiceEngineMode.CLOUD, cloudKey.voiceEngine)
        assertEquals(SttPipelineMode.TURBO_FREE_CASCADE, cloudKey.sttPipelineMode)
        assertEquals(VoiceProcessingMode.BEST_QUALITY, cloudKey.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.CLOUD, cloudKey.voiceEngineTier)
        assertTrue(cloudKey.voiceAiPolish)
        assertEquals(AiProviderType.GROQ_API, cloudKey.cleanupProvider)
        assertEquals("openai/gpt-oss-20b", cloudKey.cleanupModel)
        assertEquals(SimpleVoiceMode.CUSTOM_CLOUD_KEY, DictationModeMapping.voiceModeFor(cloudKey))
        assertEquals(SimpleSttMode.CLOUD, DictationModeMapping.sttModeFor(cloudKey))
        assertEquals(SimpleCleanupMode.CLOUD, DictationModeMapping.cleanupModeFor(cloudKey))
        assertFalse(DictationModeMapping.isHybridCloudCleanup(cloudKey))
        assertEquals("keep names verbatim", cloudKey.voiceCleanupPrompt)
        // Consent is never granted implicitly by the mapping layer.
        val noConsent = DictationModeMapping.applyVoiceMode(
            TapwingPrefs(consentedCloudProviders = emptySet()),
            SimpleVoiceMode.CUSTOM_CLOUD_KEY,
            cloudProvider = AiProviderType.GEMINI_API
        )
        assertTrue(noConsent.consentedCloudProviders.isEmpty())
    }

    @Test
    fun advancedDisclosureAndHybridConfigsStaySyncedWithThreeVoiceModes() {
        assertEquals(SimpleVoiceMode.FAST_OFFLINE, DictationModeMapping.voiceModeFor(TapwingPrefs()))
        assertEquals(
            SimpleVoiceMode.FAST_OFFLINE,
            DictationModeMapping.voiceModeFor(
                DictationModeMapping.applyExpertEngine(TapwingPrefs(), VoiceEngineMode.ON_DEVICE_SPEECH)
            )
        )
        assertEquals(
            SimpleVoiceMode.SMART_OFFLINE_AI,
            DictationModeMapping.voiceModeFor(
                TapwingPrefs(
                    voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                    sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
                    voiceEngineTier = VoiceEngineTierPreference.GEMINI_NANO,
                    cleanupProvider = AiProviderType.GEMINI_NANO
                )
            )
        )
        // Hybrid (local STT + cloud cleanup) surfaces honestly as CUSTOM_CLOUD_KEY.
        val hybrid = TapwingPrefs(
            voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
            sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
            voiceProcessingMode = VoiceProcessingMode.AUTOMATIC,
            voiceAiPolish = true,
            cleanupProvider = AiProviderType.GROQ_API,
            cleanupModel = "openai/gpt-oss-20b"
        )
        assertEquals(SimpleVoiceMode.CUSTOM_CLOUD_KEY, DictationModeMapping.voiceModeFor(hybrid))
        assertTrue(DictationModeMapping.isHybridCloudCleanup(hybrid))

        val directAudio = DictationModeMapping.applyExpertEngine(
            TapwingPrefs(),
            VoiceEngineMode.CLOUD,
            pipelineMode = SttPipelineMode.RAMBLER_DIRECT_AUDIO
        )
        assertEquals(SimpleVoiceMode.CUSTOM_CLOUD_KEY, DictationModeMapping.voiceModeFor(directAudio))
        assertEquals(
            AiProviderType.GEMINI_API,
            DictationModeMapping.preferredCloudProviderFor(directAudio)
        )
        val byok = DictationModeMapping.applyExpertEngine(
            TapwingPrefs(),
            VoiceEngineMode.CLOUD,
            pipelineMode = SttPipelineMode.CUSTOM_BYOK
        )
        assertEquals(SimpleVoiceMode.CUSTOM_CLOUD_KEY, DictationModeMapping.voiceModeFor(byok))
        assertEquals(
            AiProviderType.OPENAI_COMPATIBLE,
            DictationModeMapping.preferredCloudProviderFor(byok)
        )
        // Enum stays strictly 3 primary options.
        assertEquals(3, SimpleVoiceMode.entries.size)
    }

    // --- Simple speech recognition (STT) derivation ---

    @Test
    fun defaultAutoLocalFirstSurfacesAsLocal() {
        val prefs = TapwingPrefs()
        assertEquals(SimpleSttMode.LOCAL, DictationModeMapping.sttModeFor(prefs))
    }

    @Test
    fun androidEnginesSurfaceAsAndroid() {
        assertEquals(
            SimpleSttMode.ANDROID,
            DictationModeMapping.sttModeFor(
                TapwingPrefs(voiceEngine = VoiceEngineMode.ON_DEVICE_SPEECH)
            )
        )
        assertEquals(
            SimpleSttMode.ANDROID,
            DictationModeMapping.sttModeFor(
                TapwingPrefs(
                    voiceEngine = VoiceEngineMode.SYSTEM_SPEECH,
                    sttPipelineMode = SttPipelineMode.LOCAL_ONLY
                )
            )
        )
    }

    @Test
    fun cloudEnginesAndPipelineVariantsSurfaceAsCloud() {
        assertEquals(
            SimpleSttMode.CLOUD,
            DictationModeMapping.sttModeFor(TapwingPrefs(voiceEngine = VoiceEngineMode.CLOUD))
        )
        assertEquals(
            SimpleSttMode.CLOUD,
            DictationModeMapping.sttModeFor(TapwingPrefs(voiceEngine = VoiceEngineMode.GEMINI_LIVE))
        )
        // Direct-audio / custom-BYOK pipeline variants force cloud in the coordinator.
        assertEquals(
            SimpleSttMode.CLOUD,
            DictationModeMapping.sttModeFor(
                TapwingPrefs(sttPipelineMode = SttPipelineMode.RAMBLER_DIRECT_AUDIO)
            )
        )
        assertEquals(
            SimpleSttMode.CLOUD,
            DictationModeMapping.sttModeFor(
                TapwingPrefs(sttPipelineMode = SttPipelineMode.CUSTOM_BYOK)
            )
        )
        assertEquals(
            SimpleSttMode.LOCAL,
            DictationModeMapping.sttModeFor(
                TapwingPrefs(sttPipelineMode = SttPipelineMode.LOCAL_ONLY)
            )
        )
    }

    @Test
    fun applyAndroidUsesOnDeviceWhenAvailableElseSystemSpeech() {
        val onDevice = DictationModeMapping.applySttMode(
            TapwingPrefs(voiceEngineTier = VoiceEngineTierPreference.CLOUD),
            SimpleSttMode.ANDROID,
            androidOnDeviceAvailable = true
        )
        assertEquals(VoiceEngineMode.ON_DEVICE_SPEECH, onDevice.voiceEngine)
        assertEquals(SttPipelineMode.LOCAL_ONLY, onDevice.sttPipelineMode)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, onDevice.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.AUTO, onDevice.voiceEngineTier)

        val system = DictationModeMapping.applySttMode(
            TapwingPrefs(),
            SimpleSttMode.ANDROID,
            androidOnDeviceAvailable = false
        )
        assertEquals(VoiceEngineMode.SYSTEM_SPEECH, system.voiceEngine)
        assertEquals(system, system.copy().let { DictationModeMapping.applySttMode(it, SimpleSttMode.ANDROID, false) })
    }

    @Test
    fun applyLocalKeepsModelChoiceAndLocalTier() {
        val before = TapwingPrefs(
            voiceEngine = VoiceEngineMode.CLOUD,
            voiceEngineTier = VoiceEngineTierPreference.LOCAL_PLUS,
            selectedWhisperModelId = "sherpa-parakeet-ultra-0.6b-int8",
            dictationProvider = AiProviderType.GROQ_API,
            dictationModel = "whisper-large-v3-turbo"
        )
        val local = DictationModeMapping.applySttMode(before, SimpleSttMode.LOCAL, true)
        assertEquals(VoiceEngineMode.LOCAL_WHISPER, local.voiceEngine)
        assertEquals(SttPipelineMode.LOCAL_ONLY, local.sttPipelineMode)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, local.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.LOCAL_PLUS, local.voiceEngineTier)
        // Existing model/provider choices survive untouched for the way back.
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", local.selectedWhisperModelId)
        assertEquals(AiProviderType.GROQ_API, local.dictationProvider)
        assertEquals("whisper-large-v3-turbo", local.dictationModel)
        assertEquals(SimpleSttMode.LOCAL, DictationModeMapping.sttModeFor(local))
    }

    @Test
    fun applyCloudKeepsChosenCloudPipelineVariant() {
        val direct = DictationModeMapping.applySttMode(
            TapwingPrefs(
                sttPipelineMode = SttPipelineMode.RAMBLER_DIRECT_AUDIO,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER
            ),
            SimpleSttMode.CLOUD,
            androidOnDeviceAvailable = true
        )
        assertEquals(SttPipelineMode.RAMBLER_DIRECT_AUDIO, direct.sttPipelineMode)
        assertEquals(VoiceEngineMode.CLOUD, direct.voiceEngine)
        assertEquals(VoiceProcessingMode.BEST_QUALITY, direct.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.CLOUD, direct.voiceEngineTier)
        assertEquals(SimpleSttMode.CLOUD, DictationModeMapping.sttModeFor(direct))

        val fromLocalOnly = DictationModeMapping.applySttMode(
            TapwingPrefs(sttPipelineMode = SttPipelineMode.LOCAL_ONLY),
            SimpleSttMode.CLOUD,
            androidOnDeviceAvailable = true
        )
        assertEquals(SttPipelineMode.TURBO_FREE_CASCADE, fromLocalOnly.sttPipelineMode)
    }

    // --- Cleanup derivation ---

    @Test
    fun cleanupOffWhenPolishDisabledOrRulesOnly() {
        assertEquals(
            SimpleCleanupMode.OFF,
            DictationModeMapping.cleanupModeFor(TapwingPrefs(voiceAiPolish = false))
        )
        // Default prefs: LOCAL_RULES + polish on runs rules only (no AI model).
        assertEquals(
            SimpleCleanupMode.OFF,
            DictationModeMapping.cleanupModeFor(TapwingPrefs())
        )
        assertEquals(
            SimpleCleanupMode.OFF,
            DictationModeMapping.cleanupModeFor(
                TapwingPrefs(
                    voiceAiPolish = false,
                    cleanupProvider = AiProviderType.GROQ_API,
                    cleanupModel = "openai/gpt-oss-20b"
                )
            )
        )
    }

    @Test
    fun cleanupLocalForLocalLlmAndGeminiNano() {
        assertEquals(
            SimpleCleanupMode.LOCAL,
            DictationModeMapping.cleanupModeFor(
                TapwingPrefs(cleanupProvider = AiProviderType.LOCAL_LLM, cleanupModel = "llm-x")
            )
        )
        assertEquals(
            SimpleCleanupMode.LOCAL,
            DictationModeMapping.cleanupModeFor(
                TapwingPrefs(cleanupProvider = AiProviderType.GEMINI_NANO)
            )
        )
    }

    @Test
    fun cleanupCloudForCloudProviders() {
        assertEquals(
            SimpleCleanupMode.CLOUD,
            DictationModeMapping.cleanupModeFor(
                TapwingPrefs(cleanupProvider = AiProviderType.GROQ_API, cleanupModel = "openai/gpt-oss-20b")
            )
        )
        assertEquals(
            SimpleCleanupMode.CLOUD,
            DictationModeMapping.cleanupModeFor(
                TapwingPrefs(cleanupProvider = AiProviderType.OPENAI_COMPATIBLE)
            )
        )
    }

    @Test
    fun cleanupOffIsReversibleAndKeepsStoredModel() {
        val before = TapwingPrefs(
            voiceAiPolish = true,
            cleanupProvider = AiProviderType.GROQ_API,
            cleanupModel = "openai/gpt-oss-20b",
            cleanupFallbackProvider = AiProviderType.LOCAL_LLM,
            cleanupFallbackModel = "llm-lfm2.5-1.2b-q4km"
        )
        val off = DictationModeMapping.applyCleanupMode(before, SimpleCleanupMode.OFF)
        assertFalse(off.voiceAiPolish)
        assertEquals(AiProviderType.LOCAL_RULES, off.cleanupProvider)
        assertEquals(SimpleCleanupMode.OFF, DictationModeMapping.cleanupModeFor(off))
        // Dormant choices survive so switching back restores them exactly.
        assertEquals("openai/gpt-oss-20b", off.cleanupModel)
        assertEquals(AiProviderType.LOCAL_LLM, off.cleanupFallbackProvider)

        val back = DictationModeMapping.applyCleanupMode(off, SimpleCleanupMode.CLOUD)
        assertTrue(back.voiceAiPolish)
        assertEquals(AiProviderType.GROQ_API, back.cleanupProvider)
        assertEquals("openai/gpt-oss-20b", back.cleanupModel)
    }

    @Test
    fun cleanupLocalLeavesLocalBasicTier() {
        val applied = DictationModeMapping.applyCleanupMode(
            TapwingPrefs(
                voiceAiPolish = false,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_BASIC
            ),
            SimpleCleanupMode.LOCAL,
            localLlmModelId = "llm-qwen3.5-0.8b-q4km"
        )
        assertTrue(applied.voiceAiPolish)
        assertEquals(AiProviderType.LOCAL_LLM, applied.cleanupProvider)
        assertEquals("llm-qwen3.5-0.8b-q4km", applied.cleanupModel)
        assertEquals("llm-qwen3.5-0.8b-q4km", applied.selectedLlmModelId)
        assertEquals(VoiceEngineTierPreference.LOCAL_PLUS, applied.voiceEngineTier)
        assertEquals(SimpleCleanupMode.LOCAL, DictationModeMapping.cleanupModeFor(applied))
    }

    @Test
    fun cleanupCloudDefaultsModelAndLeavesBasicTier() {
        val applied = DictationModeMapping.applyCleanupMode(
            TapwingPrefs(
                voiceAiPolish = false,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_BASIC,
                dictationProvider = AiProviderType.GEMINI_API
            ),
            SimpleCleanupMode.CLOUD,
            cloudProvider = AiProviderType.GROQ_API
        )
        assertEquals(AiProviderType.GROQ_API, applied.cleanupProvider)
        assertTrue(applied.cleanupModel.isNotBlank())
        assertEquals(VoiceEngineTierPreference.AUTO, applied.voiceEngineTier)
        assertEquals(SimpleCleanupMode.CLOUD, DictationModeMapping.cleanupModeFor(applied))
    }

    @Test
    fun cleanupModesNeverTouchSystemPrompt() {
        val withPrompt = TapwingPrefs(voiceCleanupPrompt = "custom prompt")
        assertEquals(
            "custom prompt",
            DictationModeMapping.applyCleanupMode(withPrompt, SimpleCleanupMode.OFF).voiceCleanupPrompt
        )
        assertEquals(
            "custom prompt",
            DictationModeMapping.applyCleanupMode(
                withPrompt, SimpleCleanupMode.LOCAL, localLlmModelId = "llm-x"
            ).voiceCleanupPrompt
        )
        assertEquals(
            "custom prompt",
            DictationModeMapping.applySttMode(withPrompt, SimpleSttMode.LOCAL, true).voiceCleanupPrompt
        )
    }
}
