// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.CloudAiClient
import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.ime.VoiceSessionCoordinator
import com.tapwing.keyboard.voice.DictationFidelityGuard
import com.tapwing.keyboard.voice.DictationFieldCategory
import com.tapwing.keyboard.voice.DictationSetupAdvisor
import com.tapwing.keyboard.voice.DictationSetupProfile
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.ResolvedVoiceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationProfilesAndCleanupUpgradeTest {

    @Test
    fun naturalVoiceCleanerCollapsesMultiWordStuttersAndPreservesIntentionalRepeats() {
        val de = NaturalVoiceCleaner.clean("ich wollte ich wollte fragen ob es klappt", "de-DE")
        assertEquals("Ich wollte fragen, ob es klappt.", de)

        val en = NaturalVoiceCleaner.clean("we need to we need to check the build", "en-US")
        assertEquals("We need to check the build.", en)

        val keepIntentional = NaturalVoiceCleaner.clean("das war sehr sehr gut", "de-DE")
        assertEquals("Das war sehr sehr gut.", keepIntentional)
    }

    @Test
    fun naturalVoiceCleanerResolvesNewGermanAndEnglishSelfCorrections() {
        val deKorrektur = NaturalVoiceCleaner.clean("Treffen um 15 Uhr, ich korrigiere, 16 Uhr", "de-DE")
        assertEquals("Treffen um 16 Uhr.", deKorrektur)

        val deDoch = NaturalVoiceCleaner.clean("Wir fahren am Montag, nein doch, am Dienstag", "de-DE")
        assertEquals("Wir fahren am Dienstag.", deDoch)

        val enMakeIt = NaturalVoiceCleaner.clean("Meeting at 3 PM, no make it 4 PM", "en-US")
        assertEquals("Meeting at 4 PM.", enMakeIt)

        val enWaitMake = NaturalVoiceCleaner.clean("Let's meet on Tuesday, wait make that Thursday", "en-US")
        assertEquals("Let's meet on Thursday.", enWaitMake)
    }

    @Test
    fun naturalVoiceCleanerFormatsEuroCentsPercentsAndTimeRangesWithoutBreakingCorpus() {
        assertEquals("Das kostet 25,50 €.", NaturalVoiceCleaner.clean("das kostet 25 euro 50", "de-DE"))
        assertEquals("Wir geben 20 % Rabatt.", NaturalVoiceCleaner.clean("wir geben 20 prozent Rabatt", "de-DE"))
        assertEquals("We offer 15% off.", NaturalVoiceCleaner.clean("we offer 15 percent off", "en-US"))
        assertEquals("Termin von 14–16 Uhr.", NaturalVoiceCleaner.clean("termin von 14 bis 16 uhr", "de-DE"))
        // Existing corpus behavior for plain "1250 Euro" stays intact
        assertEquals(
            "Manuel überweist 1250 Euro am 15. Mai um 9:15 Uhr.",
            NaturalVoiceCleaner.clean("Manuel überweist 1250 Euro am 15. Mai um 9 uhr 15", "de-DE")
        )
    }

    @Test
    fun fidelityGuardAcceptsSafeGrammarAndSymbolFixesWhileStrictlyRejectingNameSubstitutions() {
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Ich hoffe das es klappt",
                candidate = "Ich hoffe, dass es klappt."
            )
        )
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Ich glaube seid gestern",
                candidate = "Ich glaube, seit gestern."
            )
        )
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "dont worry about it",
                candidate = "Don't worry about it."
            )
        )
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Das kostet 25 Euro und 20 Prozent Rabatt",
                candidate = "Das kostet 25 € und 20 % Rabatt."
            )
        )
        assertTrue(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Wir arbeiteten gestern lange",
                candidate = "Wir arbeiten gestern lange."
            )
        )
        // Proper name substitution MUST still be strictly rejected!
        assertFalse(
            DictationFidelityGuard.isFaithfulCleanup(
                rawTranscript = "Hallo Manuel, wie geht es dir?",
                candidate = "Hallo Mandel, wie geht es dir?",
                customVocabulary = setOf("Manuel")
            )
        )
    }

    @Test
    fun cloudAndLocalLlmPromptsWrapUserSpeechForwardContextAndEnableGroqFallback() {
        val parts = CloudAiClient.buildPromptParts(
            text = "Servus, i kim glei",
            action = WritingAction.VOICE_CLEANUP,
            locale = "de-DE",
            dialectProfile = DialectProfile.BAVARIAN,
            voiceMode = VoiceDictationMode.CONCISE,
            fieldCategory = DictationFieldCategory.EMAIL
        )
        assertTrue(parts.userPrompt.contains("<USER_SPEECH>"))
        assertTrue(parts.userPrompt.contains("</USER_SPEECH>"))
        assertTrue(parts.systemPrompt.contains("Mode CONCISE"))
        assertTrue(parts.systemPrompt.contains(DialectProfile.BAVARIAN.promptLabel))
        assertTrue(parts.systemPrompt.contains(DictationFieldCategory.EMAIL.promptHint))

        val localMsg = LocalLlmEngine.buildUserMessage(
            text = "Hallo Welt",
            action = WritingAction.VOICE_CLEANUP,
            disableThinking = true
        )
        assertTrue(localMsg.contains("<USER_SPEECH>"))
        assertTrue(localMsg.endsWith("/no_think"))

        assertTrue(CloudAiClient.shouldFallbackGroqModel("llama-3.3-70b-versatile", 429))
        assertTrue(CloudAiClient.shouldFallbackGroqModel("llama-3.3-70b-versatile", 503))
        assertFalse(CloudAiClient.shouldFallbackGroqModel("llama-3.1-8b-instant", 429))
        assertFalse(CloudAiClient.shouldFallbackGroqModel("llama-3.3-70b-versatile", 401))

        assertFalse(
            WritingToolsEngine.shouldSkipCloudPolish(
                rawTranscript = "Servus i kim",
                ruleCleaned = "Servus, ich komme.",
                dialectProfile = DialectProfile.BAVARIAN
            )
        )
        assertFalse(
            WritingToolsEngine.shouldSkipCloudPolish(
                rawTranscript = "Hallo wie geht es",
                ruleCleaned = "Hallo wie geht es?",
                voiceMode = VoiceDictationMode.CONCISE
            )
        )
    }

    @Test
    fun dictationSetupAdvisorCoversAllFourProfilesAndHardwareRecommendations() {
        val basePrefs = TapwingPrefs(activeLocale = "de", voiceMultilingualCodeSwitching = true)

        for (profile in DictationSetupProfile.entries) {
            val applied = DictationSetupAdvisor.applyProfile(
                prefs = basePrefs,
                profile = profile,
                totalRamGb = 6,
                preferredCloudProvider = AiProviderType.GROQ_API,
                hasInstalledLocalLlm = true,
                hasInstalledAudioLlm = false
            )
            assertEquals("Profile round-trip mismatch for $profile", profile, DictationSetupAdvisor.detectActiveProfile(applied))
        }

        // Consent requirements
        assertNull(DictationSetupAdvisor.requiredConsentProviderFor(DictationSetupProfile.NO_AI_STANDARD, AiProviderType.GROQ_API))
        assertNull(DictationSetupAdvisor.requiredConsentProviderFor(DictationSetupProfile.PURE_LOCAL_AI, AiProviderType.GROQ_API))
        assertEquals(
            AiProviderType.GROQ_API,
            DictationSetupAdvisor.requiredConsentProviderFor(DictationSetupProfile.CLOUD_FREE_TIER, AiProviderType.GROQ_API)
        )
        assertEquals(
            AiProviderType.GEMINI_API,
            DictationSetupAdvisor.requiredConsentProviderFor(DictationSetupProfile.HYBRID_LOCAL_CLOUD, AiProviderType.GEMINI_API)
        )

        // Hardware-aware local recommendations across RAM tiers
        assertEquals("sherpa-streaming-zipformer-de", DictationSetupAdvisor.recommendedLocalStt("de", false, 2).id)
        assertEquals("sherpa-fastconformer-de-pc-int8", DictationSetupAdvisor.recommendedLocalStt("de", false, 4).id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", DictationSetupAdvisor.recommendedLocalStt("de", true, 6).id)
        assertEquals("llm-qwen3.5-0.8b-q4km", DictationSetupAdvisor.recommendedLocalLlm(3).id)
        assertEquals("llm-lfm2.5-1.2b-q4km", DictationSetupAdvisor.recommendedLocalLlm(4).id)
        assertEquals("llm-qwen3.5-2b-q4km", DictationSetupAdvisor.recommendedLocalLlm(8).id)
        assertNull(DictationSetupAdvisor.recommendedAudioLlm(4))
        assertEquals("gemma-4-e2b-it-litertlm", DictationSetupAdvisor.recommendedAudioLlm(6)?.id)
        assertEquals("gemma-4-e4b-it-litertlm", DictationSetupAdvisor.recommendedAudioLlm(8)?.id)

        // Recommendation chooses Hybrid when free-tier key exists, Pure Local AI on 4+ GB without key, Standard on 2 GB
        val recHybrid = DictationSetupAdvisor.recommend(6, "de", true, hasGroqKey = true, hasGeminiKey = false)
        assertEquals(DictationSetupProfile.HYBRID_LOCAL_CLOUD, recHybrid.recommendedProfile)
        assertNotNull(recHybrid.recommendedAudioLlm)

        val recLocal = DictationSetupAdvisor.recommend(6, "de", false, hasGroqKey = false, hasGeminiKey = false)
        assertEquals(DictationSetupProfile.PURE_LOCAL_AI, recLocal.recommendedProfile)

        val recLowRam = DictationSetupAdvisor.recommend(2, "de", false, hasGroqKey = false, hasGeminiKey = false)
        assertEquals(DictationSetupProfile.NO_AI_STANDARD, recLowRam.recommendedProfile)
    }

    @Test
    fun voiceSessionCoordinatorTierRoutingEnforcesBasicLocalPlusAndOfflineCloudFallback() {
        val cloudPrefs = TapwingPrefs(
            voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
            voiceEngineTier = VoiceEngineTierPreference.AUTO,
            voiceAiPolish = true,
            cleanupProvider = AiProviderType.GROQ_API,
            cleanupFallbackProvider = AiProviderType.LOCAL_RULES
        )

        // Offline: CLOUD not in tierChain -> downgrades cleanly to LOCAL_LLM if installed
        val offlineWithLlm = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = cloudPrefs,
            tierChain = listOf(ResolvedVoiceTier.LOCAL_PLUS, ResolvedVoiceTier.LOCAL_BASIC),
            hasInstalledLocalLlm = true
        )
        assertEquals(AiProviderType.LOCAL_LLM, offlineWithLlm.cleanupProvider)

        // Offline without local LLM -> downgrades to LOCAL_RULES immediately
        val offlineNoLlm = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = cloudPrefs,
            tierChain = listOf(ResolvedVoiceTier.LOCAL_BASIC),
            hasInstalledLocalLlm = false
        )
        assertEquals(AiProviderType.LOCAL_RULES, offlineNoLlm.cleanupProvider)

        // Explicit LOCAL_BASIC forces zero AI cleanup
        val basicForced = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = cloudPrefs.copy(voiceEngineTier = VoiceEngineTierPreference.LOCAL_BASIC),
            tierChain = listOf(ResolvedVoiceTier.LOCAL_BASIC),
            hasInstalledLocalLlm = true
        )
        assertFalse(basicForced.voiceAiPolish)
        assertEquals(AiProviderType.LOCAL_RULES, basicForced.cleanupProvider)
    }
}
