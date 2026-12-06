// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.CloudAiClient
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEngineTierAndFallbackTest {

    @Test
    fun autoSelectsAudioLlmOnHighRamHealthyOnlineOrOfflineDevice() {
        val caps = VoiceDeviceCapabilities(
            totalRamGb = 8,
            isPowerSaveMode = false,
            isThermalThrottled = false,
            isNetworkAvailable = false,
            hasGeminiNanoPrompt = true,
            hasInstalledAudioLlm = true,
            hasInstalledLocalLlm = true,
            hasInstalledLocalStt = true,
            hasConsentedCloudKey = false,
            isPrivateOrIncognito = false
        )
        val chain = VoiceEngineTierSelector.resolveFallbackChain(
            preference = VoiceEngineTierPreference.AUTO,
            caps = caps,
            preferCloudWhenAuto = false
        )
        assertEquals(ResolvedVoiceTier.LOCAL_AUDIO_LLM, chain.first())
        assertEquals(ResolvedVoiceTier.LOCAL_BASIC, chain.last())
        assertFalse(ResolvedVoiceTier.CLOUD in chain)
    }

    @Test
    fun dropsAudioLlmUnderThermalThrottleOrLowRamOrPowerSave() {
        val thermalCaps = VoiceDeviceCapabilities(
            totalRamGb = 8,
            isPowerSaveMode = false,
            isThermalThrottled = true,
            isNetworkAvailable = false,
            hasGeminiNanoPrompt = true,
            hasInstalledAudioLlm = true,
            hasInstalledLocalLlm = true,
            hasInstalledLocalStt = true,
            hasConsentedCloudKey = false,
            isPrivateOrIncognito = false
        )
        val thermalChain = VoiceEngineTierSelector.resolveFallbackChain(VoiceEngineTierPreference.AUTO, thermalCaps)
        assertFalse(ResolvedVoiceTier.LOCAL_AUDIO_LLM in thermalChain)
        assertEquals(ResolvedVoiceTier.GEMINI_NANO, thermalChain.first())

        val lowRamCaps = thermalCaps.copy(
            totalRamGb = 4,
            isThermalThrottled = false,
            hasGeminiNanoPrompt = false
        )
        val lowRamChain = VoiceEngineTierSelector.resolveFallbackChain(VoiceEngineTierPreference.AUTO, lowRamCaps)
        assertFalse(ResolvedVoiceTier.LOCAL_AUDIO_LLM in lowRamChain)
        assertEquals(ResolvedVoiceTier.LOCAL_PLUS, lowRamChain.first())

        val powerSaveCaps = thermalCaps.copy(
            totalRamGb = 8,
            isPowerSaveMode = true,
            isThermalThrottled = false,
            hasGeminiNanoPrompt = false
        )
        val powerSaveChain = VoiceEngineTierSelector.resolveFallbackChain(VoiceEngineTierPreference.AUTO, powerSaveCaps)
        assertEquals(listOf(ResolvedVoiceTier.LOCAL_BASIC), powerSaveChain)
    }

    @Test
    fun neverIncludesCloudInPrivateIncognitoOrAirplaneMode() {
        val incognitoCaps = VoiceDeviceCapabilities(
            totalRamGb = 8,
            isPowerSaveMode = false,
            isThermalThrottled = false,
            isNetworkAvailable = true,
            hasGeminiNanoPrompt = false,
            hasInstalledAudioLlm = true,
            hasInstalledLocalLlm = true,
            hasInstalledLocalStt = true,
            hasConsentedCloudKey = true,
            isPrivateOrIncognito = true
        )
        val incognitoChain = VoiceEngineTierSelector.resolveFallbackChain(
            preference = VoiceEngineTierPreference.CLOUD,
            caps = incognitoCaps,
            preferCloudWhenAuto = true
        )
        assertFalse(ResolvedVoiceTier.CLOUD in incognitoChain)
        assertEquals(ResolvedVoiceTier.LOCAL_BASIC, incognitoChain.last())

        val offlineCaps = incognitoCaps.copy(
            isPrivateOrIncognito = false,
            isNetworkAvailable = false
        )
        val offlineChain = VoiceEngineTierSelector.resolveFallbackChain(
            preference = VoiceEngineTierPreference.CLOUD,
            caps = offlineCaps,
            preferCloudWhenAuto = true
        )
        assertFalse(ResolvedVoiceTier.CLOUD in offlineChain)
    }

    @Test
    fun cloudDictationPayloadsTargetInteractionsForTranscribeAndSafeGenerateContentFallback() {
        val bigVocab = (1..140).map { "Fachbegriff$it" }
        val interactionsPayload = CloudDictation.buildGeminiInteractionsPayload(
            geminiModel = CloudDictation.GEMINI_MODEL,
            systemPrompt = "Transcribe accurately.",
            wavBase64 = "UklGRg==",
            natural = true,
            languageCodes = listOf("de-DE", "en-US"),
            customVocabularyTerms = bigVocab
        )
        assertEquals("gemini-3.5-transcribe", CloudDictation.GEMINI_MODEL)
        assertEquals("gemini-3.5-transcribe", interactionsPayload.getString("model"))
        val txConfig = interactionsPayload
            .getJSONObject("generation_config")
            .getJSONObject("transcription_config")
        assertEquals("smart", txConfig.getString("mode"))
        val vocabArr = txConfig.getJSONArray("custom_vocabulary")
        assertEquals(100, vocabArr.length())
        assertEquals("Fachbegriff1", vocabArr.getString(0))
        assertEquals("Fachbegriff100", vocabArr.getString(99))
        assertFalse(txConfig.has("diarization_mode"))
        assertFalse(txConfig.has("timestamp_granularities"))

        val stepsJson = JSONObject(
            """{"steps":[{"type":"model_output","content":{"parts":[{"type":"text","text":"Hallo Welt!"}]}}]}"""
        )
        assertEquals("Hallo Welt!", CloudDictation.extractGeminiInteractionsTranscript(stepsJson))

        val genPayload = CloudDictation.buildGeminiGenerateContentPayload(
            geminiModel = CloudDictation.GEMINI_INTERACTIONS_FALLBACK_MODEL,
            systemPrompt = "Transcribe accurately.",
            wavBase64 = "UklGRg==",
            customVocabularyTerms = bigVocab
        )
        assertTrue(genPayload.getJSONObject("generationConfig").has("thinkingConfig"))
        assertFalse(genPayload.getJSONObject("generationConfig").has("speechConfig"))
    }

    @Test
    fun geminiLiveSetupIncludesCustomVocabularyWithinLimitAndOmitsWhenEmpty() {
        val withVocab = GeminiLiveConfig(
            apiKey = "test-key-1234",
            smartFormatting = true,
            languageCode = "de-DE",
            customVocabulary = listOf("Tapwing", "Gemma", "München", "x")
        )
        val json = JSONObject(withVocab.setup())
        val transcription = json.getJSONObject("setup").getJSONObject("inputAudioTranscription")
        assertTrue(transcription.has("customVocabulary"))
        val vocab = transcription.getJSONArray("customVocabulary")
        assertEquals(3, vocab.length())
        assertEquals("Tapwing", vocab.getString(0))

        val withoutVocab = GeminiLiveConfig(
            apiKey = "test-key-1234",
            smartFormatting = true,
            languageCode = "de-DE"
        )
        val emptyJson = JSONObject(withoutVocab.setup())
        assertFalse(
            emptyJson.getJSONObject("setup")
                .getJSONObject("inputAudioTranscription")
                .has("customVocabulary")
        )
    }

    @Test
    fun cloudAiClientFallsBackFromCongestedGeminiModelOn503Or429Or404() {
        assertTrue(CloudAiClient.shouldFallbackGeminiModel("gemini-3.8-flash", 503))
        assertTrue(CloudAiClient.shouldFallbackGeminiModel("gemini-3.8-flash", 429))
        assertTrue(CloudAiClient.shouldFallbackGeminiModel("gemini-3.8-flash", 404))
        assertFalse(CloudAiClient.shouldFallbackGeminiModel("gemini-3.8-flash", 401))
        assertFalse(CloudAiClient.shouldFallbackGeminiModel("gemini-3.5-flash-lite", 503))
    }
}
