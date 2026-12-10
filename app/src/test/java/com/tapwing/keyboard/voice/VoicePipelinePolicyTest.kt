// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.os.PowerManager
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePipelinePolicyTest {

    private val streamingDeModel = LocalModelSpec(
        id = "sherpa-streaming-de-test",
        kind = LocalModelKind.SHERPA_STREAMING,
        displayName = "Streaming DE Test",
        fileName = "streaming-de",
        approxSizeMb = 65,
        minRamGb = 3,
        downloadUrl = "https://example.invalid/streaming-de.tar.bz2",
        repoUrl = "https://example.invalid/streaming-de",
        summaryDe = "Streaming DE Test",
        summaryEn = "Streaming DE Test",
        supportedLanguages = setOf("de"),
        supportsStreaming = true,
        supportsMultilingualCodeSwitching = false
    )

    private val offlineMultiModel = LocalModelSpec(
        id = "sherpa-parakeet-v3-test",
        kind = LocalModelKind.SHERPA_TRANSDUCER,
        displayName = "Parakeet v3 Test",
        fileName = "parakeet-v3",
        approxSizeMb = 450,
        minRamGb = 4,
        downloadUrl = "https://example.invalid/parakeet.tar.bz2",
        repoUrl = "https://example.invalid/parakeet",
        summaryDe = "Parakeet v3 Test",
        summaryEn = "Parakeet v3 Test",
        supportedLanguages = setOf("de", "en"),
        supportsMultilingualCodeSwitching = true
    )

    private val offlineDeOnlyModel = LocalModelSpec(
        id = "sherpa-de-only-test",
        kind = LocalModelKind.SHERPA_TRANSDUCER,
        displayName = "Offline DE Test",
        fileName = "offline-de",
        approxSizeMb = 180,
        minRamGb = 3,
        downloadUrl = "https://example.invalid/offline-de.tar.bz2",
        repoUrl = "https://example.invalid/offline-de",
        summaryDe = "Offline DE Test",
        summaryEn = "Offline DE Test",
        supportedLanguages = setOf("de"),
        supportsMultilingualCodeSwitching = false
    )

    private val localLlmModel = LocalModelSpec(
        id = "qwen-local-llm-test",
        kind = LocalModelKind.LOCAL_LLM,
        displayName = "Local LLM Test",
        fileName = "llm.gguf",
        approxSizeMb = 500,
        minRamGb = 4,
        downloadUrl = "https://example.invalid/llm.gguf",
        repoUrl = "https://example.invalid/llm",
        summaryDe = "Local LLM Test",
        summaryEn = "Local LLM Test"
    )

    private val localAudioLlmModel = LocalModelSpec(
        id = "gemma-audio-test",
        kind = LocalModelKind.LOCAL_AUDIO_LLM,
        displayName = "Local Audio LLM Test",
        fileName = "audio.litertlm",
        approxSizeMb = 2100,
        minRamGb = 6,
        downloadUrl = "https://example.invalid/audio.litertlm",
        repoUrl = "https://example.invalid/audio",
        summaryDe = "Local Audio LLM Test",
        summaryEn = "Local Audio LLM Test"
    )

    @Test
    fun rolloutFlagDefaultsToFalseForSafeRollback() {
        assertFalse(VoicePipelineFeatureFlags.DEFAULT_TWO_PASS_PIPELINE_ENABLED)
    }

    @Test
    fun automaticModePrefersLocalWhenMultilingualOfflineModelInstalled() {
        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de",
                multilingualCodeSwitching = true,
                hasValidatedNetwork = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineMultiModel,
                    localLlmModel = localLlmModel
                ),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )

        assertTrue(plan.twoPassEnabled)
        assertEquals(VoicePreviewEngine.SHERPA_STREAMING, plan.previewEngine)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, plan.finalEngine)
        assertEquals(VoiceCleanupEngine.LOCAL_LLM, plan.cleanupEngine)
        assertTrue(plan.fallbackChain.contains(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE))
        assertTrue(plan.privacyPolicy.cloudAudioAllowed)
        assertTrue(plan.resourceLimits.allowSecondHeavyLocalDecode)
    }

    @Test
    fun automaticModeUsesConsentedCloudWhenNoMultilingualLocalModelMatchesCodeSwitching() {
        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de",
                multilingualCodeSwitching = true,
                hasValidatedNetwork = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineDeOnlyModel
                ),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )

        assertEquals(VoicePreviewEngine.SHERPA_STREAMING, plan.previewEngine)
        assertEquals(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE, plan.finalEngine)
        assertTrue(plan.fallbackChain.contains(VoiceFinalEngine.LOCAL_OFFLINE_STT))
        assertTrue(plan.diagnosticSummary.contains("auto_cloud_beneficial"))
    }

    @Test
    fun offlineOnlyNeverAllowsCloudAudioOrCloudCleanup() {
        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineMultiModel,
                    localLlmModel = localLlmModel
                ),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name, AiProviderType.GROQ_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true,
                cleanupProvider = AiProviderType.GROQ_API,
                hasCleanupCloudKey = true
            )
        )

        assertFalse(plan.privacyPolicy.cloudAudioAllowed)
        assertFalse(plan.privacyPolicy.cloudCleanupAllowed)
        assertFalse(plan.privacyPolicy.cloudCursorContextAllowed)
        assertNull(plan.preferredCloudAudioProvider)
        assertNull(plan.preferredCloudCleanupProvider)
        assertFalse(plan.fallbackChain.contains(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE))
        assertFalse(plan.fallbackChain.contains(VoiceFinalEngine.CLOUD_STT_HTTP))
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, plan.finalEngine)
        assertEquals(VoiceCleanupEngine.LOCAL_LLM, plan.cleanupEngine)
    }

    @Test
    fun bestQualityPrefersGeminiTranscribeWithLocalFallback() {
        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineMultiModel
                ),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true,
                primaryCloudAudioModel = CloudDictation.GEMINI_MODEL
            )
        )

        assertEquals(VoicePreviewEngine.SHERPA_STREAMING, plan.previewEngine)
        assertEquals(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE, plan.finalEngine)
        assertEquals(CloudDictation.GEMINI_MODEL, plan.preferredCloudAudioModel)
        assertTrue(plan.fallbackChain.indexOf(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE) < plan.fallbackChain.indexOf(VoiceFinalEngine.LOCAL_OFFLINE_STT))
    }

    @Test
    fun privateEditorAndIncognitoBlockCloudContextVocabAndRecoverableDraft() {
        val privatePlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                isPrivateEditor = true,
                voiceCloudSendContext = true,
                hasValidatedNetwork = true,
                installedModels = InstalledVoiceModels(offlineSpeechModel = offlineMultiModel),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )

        assertFalse(privatePlan.privacyPolicy.cloudAudioAllowed)
        assertFalse(privatePlan.privacyPolicy.cloudCleanupAllowed)
        assertFalse(privatePlan.privacyPolicy.localCursorContextAllowed)
        assertFalse(privatePlan.privacyPolicy.cloudCursorContextAllowed)
        assertFalse(privatePlan.privacyPolicy.customVocabularyAllowed)
        assertFalse(privatePlan.privacyPolicy.recoverableDraftAllowed)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, privatePlan.finalEngine)

        val incognitoPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                isIncognitoMode = true,
                hasValidatedNetwork = true,
                installedModels = InstalledVoiceModels(offlineSpeechModel = offlineMultiModel),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )

        assertFalse(incognitoPlan.privacyPolicy.cloudAudioAllowed)
        assertFalse(incognitoPlan.privacyPolicy.recoverableDraftAllowed)
    }

    @Test
    fun missingConsentOrNoValidatedNetworkBlocksCloudEvenInBestQuality() {
        val noConsentPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = true,
                installedModels = InstalledVoiceModels(offlineSpeechModel = offlineMultiModel),
                consentedCloudProviders = emptySet(),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )
        assertFalse(noConsentPlan.privacyPolicy.cloudAudioAllowed)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, noConsentPlan.finalEngine)

        val offlineNetPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = false,
                installedModels = InstalledVoiceModels(offlineSpeechModel = offlineMultiModel),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )
        assertFalse(offlineNetPlan.privacyPolicy.cloudAudioAllowed)
        assertEquals("no_validated_network", offlineNetPlan.privacyPolicy.diagnosticReason)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, offlineNetPlan.finalEngine)
    }

    @Test
    fun thermalSeverePowerSaveAndLowRamSkipSecondHeavyLocalPassWithDiagnosticReason() {
        val hotPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                thermalState = VoiceThermalState.SEVERE,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineMultiModel,
                    localLlmModel = localLlmModel,
                    audioLlmModel = localAudioLlmModel
                )
            )
        )
        assertFalse(hotPlan.resourceLimits.allowSecondHeavyLocalDecode)
        assertFalse(hotPlan.resourceLimits.allowLocalLlmCleanup)
        assertFalse(hotPlan.resourceLimits.allowHeavyLocalModels)
        assertEquals("thermal_severe", hotPlan.resourceLimits.skipSecondPassReason)
        assertEquals(VoiceFinalEngine.REUSE_PREVIEW, hotPlan.finalEngine)
        assertEquals(VoiceCleanupEngine.LOCAL_RULES_ONLY, hotPlan.cleanupEngine)
        assertNull(hotPlan.preferredAudioLlmModelId)

        val powerSavePlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                isPowerSaveMode = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineMultiModel
                )
            )
        )
        assertFalse(powerSavePlan.resourceLimits.allowSecondHeavyLocalDecode)
        assertEquals("power_save_mode", powerSavePlan.resourceLimits.skipSecondPassReason)
        assertEquals(VoiceFinalEngine.REUSE_PREVIEW, powerSavePlan.finalEngine)

        val lowRamPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                totalRamGb = 3,
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineMultiModel
                )
            )
        )
        assertFalse(lowRamPlan.resourceLimits.allowSecondHeavyLocalDecode)
        assertEquals("low_ram_3gb", lowRamPlan.resourceLimits.skipSecondPassReason)
        assertEquals(180, lowRamPlan.captureConfig.maxDurationSeconds)
    }

    @Test
    fun engineFailureTrackerSkipsRepeatedlyBrokenEngineUntilCooldownExpires() {
        var nowMs = 1_000L
        val tracker = VoiceEngineFailureTracker(failureCooldownMs = 60_000L, clockMs = { nowMs })
        tracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)
        tracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_CLOUD_GEMINI)

        val planCoolingDown = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = true,
                installedModels = InstalledVoiceModels(offlineSpeechModel = offlineMultiModel),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true,
                sessionEngineFailures = tracker.snapshot()
            )
        )
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, planCoolingDown.finalEngine)
        assertFalse(planCoolingDown.fallbackChain.contains(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE))

        nowMs += 65_000L
        val planRecovered = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = true,
                installedModels = InstalledVoiceModels(offlineSpeechModel = offlineMultiModel),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true,
                sessionEngineFailures = tracker.snapshot()
            )
        )
        assertEquals(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE, planRecovered.finalEngine)
    }

    @Test
    fun verbatimModeAlwaysSelectsNoneVerbatimCleanupAndSkipsLocalAudioLlm() {
        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.VERBATIM,
                totalRamGb = 12,
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineMultiModel,
                    localLlmModel = localLlmModel,
                    audioLlmModel = localAudioLlmModel
                )
            )
        )

        assertEquals(VoiceCleanupEngine.NONE_VERBATIM, plan.cleanupEngine)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, plan.finalEngine)
        assertFalse(plan.fallbackChain.contains(VoiceFinalEngine.LOCAL_AUDIO_LLM))
    }

    @Test
    fun androidThermalStatusMappingAndGeminiCapabilitiesAreDistinct() {
        assertEquals(VoiceThermalState.NONE, VoicePipelinePolicy.mapAndroidThermalStatus(PowerManager.THERMAL_STATUS_NONE))
        assertEquals(VoiceThermalState.LIGHT, VoicePipelinePolicy.mapAndroidThermalStatus(PowerManager.THERMAL_STATUS_LIGHT))
        assertEquals(VoiceThermalState.MODERATE, VoicePipelinePolicy.mapAndroidThermalStatus(PowerManager.THERMAL_STATUS_MODERATE))
        assertEquals(VoiceThermalState.SEVERE, VoicePipelinePolicy.mapAndroidThermalStatus(PowerManager.THERMAL_STATUS_SEVERE))
        assertEquals(VoiceThermalState.CRITICAL, VoicePipelinePolicy.mapAndroidThermalStatus(PowerManager.THERMAL_STATUS_CRITICAL))

        val batchCaps = GeminiTranscribeCapabilities.forModel("gemini-3.5-transcribe")
        assertTrue(batchCaps.supportsInteractionsTranscriptionConfig)
        assertTrue(batchCaps.supportsSmartMode)
        assertTrue(batchCaps.supportsCustomVocabularyField)
        assertFalse(batchCaps.isLiveSessionModel)

        val liveCaps = GeminiTranscribeCapabilities.forModel(GeminiLiveDictation.MODEL)
        assertTrue(liveCaps.isLiveSessionModel)
        assertFalse(liveCaps.supportsInteractionsTranscriptionConfig)
        assertFalse(liveCaps.supportsCustomVocabularyField)

        val genContentCaps = GeminiTranscribeCapabilities.forModel("gemini-2.5-flash")
        assertFalse(genContentCaps.isLiveSessionModel)
        assertFalse(genContentCaps.supportsInteractionsTranscriptionConfig)
        assertFalse(genContentCaps.supportsSmartMode)
        assertFalse(genContentCaps.supportsCustomVocabularyField)

        assertEquals("verbatim", GeminiTranscribeCapabilities.transcriptionModeFor(VoiceDictationMode.VERBATIM))
        assertEquals("smart", GeminiTranscribeCapabilities.transcriptionModeFor(VoiceDictationMode.NATURAL_CLEANUP))
        assertEquals("smart", GeminiTranscribeCapabilities.transcriptionModeFor(VoiceDictationMode.CONCISE))

        val bestPlanWithLiveConfigured = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                twoPassFlagEnabled = true,
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                legacyEngineMode = VoiceEngineMode.GEMINI_LIVE,
                hasValidatedNetwork = true,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                primaryCloudAudioModel = GeminiLiveDictation.MODEL,
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true
            )
        )
        assertNotNull(bestPlanWithLiveConfigured.preferredCloudAudioModel)
        assertEquals(CloudDictation.GEMINI_MODEL, bestPlanWithLiveConfigured.preferredCloudAudioModel)
    }
}
