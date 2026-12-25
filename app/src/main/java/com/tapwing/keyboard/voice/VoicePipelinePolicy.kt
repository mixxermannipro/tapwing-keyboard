// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.MoonshineOnnxEngine
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Feature-flag holder for the canonical two-pass dictation pipeline.
 * Two-Pass is now the single canonical runtime pipeline across all dictation modes.
 */
object VoicePipelineFeatureFlags {
    const val DEFAULT_TWO_PASS_PIPELINE_ENABLED: Boolean = true
}

enum class VoiceThermalState {
    NONE,
    LIGHT,
    MODERATE,
    SEVERE,
    CRITICAL;

    val restrictsHeavyLocalModels: Boolean
        get() = this == MODERATE || this == SEVERE || this == CRITICAL

    val skipsSecondHeavyLocalPass: Boolean
        get() = this == SEVERE || this == CRITICAL
}

enum class VoicePreviewEngine {
    SHERPA_STREAMING,
    MOONSHINE_STREAMING,
    INCREMENTAL_LOCAL_STT,
    ANDROID_ON_DEVICE,
    GEMINI_LIVE_STREAM,
    NONE
}

enum class VoiceFinalEngine {
    REUSE_PREVIEW,
    LOCAL_OFFLINE_STT,
    LOCAL_AUDIO_LLM,
    CLOUD_GEMINI_TRANSCRIBE,
    CLOUD_STT_HTTP,
    ANDROID_ON_DEVICE,
    NONE
}

enum class VoiceCleanupEngine {
    NONE_VERBATIM,
    LOCAL_RULES_ONLY,
    LOCAL_LLM,
    GEMINI_NANO,
    CLOUD_LLM
}

data class VoiceCaptureConfig(
    val sampleRateHz: Int = WavAudioRecorder.SAMPLE_RATE,
    val maxDurationSeconds: Int = 300,
    val maxPcmBytes: Long = 300L * WavAudioRecorder.SAMPLE_RATE * 2L,
    val keepFullCaptureForPass2: Boolean = true,
    val skipFinalTrim: Boolean = false,
    val chunkSoftMaxSeconds: Int = 14,
    val chunkHardMaxSeconds: Int = 18,
    /** Silence auto-stop timeout in ms; 0 = Off (Issue #321). */
    val silenceAutoStopMs: Long = 0L
)

data class VoicePrivacyPolicy(
    val cloudAudioAllowed: Boolean,
    val cloudCleanupAllowed: Boolean,
    val localCursorContextAllowed: Boolean,
    val cloudCursorContextAllowed: Boolean,
    val customVocabularyAllowed: Boolean,
    val recoverableDraftAllowed: Boolean,
    val diagnosticReason: String
)

data class VoiceResourceLimits(
    val allowSecondHeavyLocalDecode: Boolean,
    val allowLocalLlmCleanup: Boolean,
    val allowHeavyLocalModels: Boolean,
    val maxFinalDecodeTimeoutMs: Long,
    val maxCleanupTimeoutMs: Long,
    val skipSecondPassReason: String? = null
)

data class VoiceSessionPlan(
    val twoPassEnabled: Boolean,
    val processingMode: VoiceProcessingMode,
    val writingMode: VoiceDictationMode,
    val captureConfig: VoiceCaptureConfig,
    val previewEngine: VoicePreviewEngine,
    val finalEngine: VoiceFinalEngine,
    val cleanupEngine: VoiceCleanupEngine,
    val fallbackChain: List<VoiceFinalEngine>,
    val privacyPolicy: VoicePrivacyPolicy,
    val resourceLimits: VoiceResourceLimits,
    val preferredStreamingModelId: String? = null,
    val preferredFinalLocalModelId: String? = null,
    val preferredAudioLlmModelId: String? = null,
    val preferredMoonshineModelId: String? = null,
    val preferredCloudAudioProvider: AiProviderType? = null,
    val preferredCloudAudioModel: String? = null,
    val preferredCloudCleanupProvider: AiProviderType? = null,
    val preferredCloudCleanupModel: String? = null,
    val diagnosticSummary: String,
    val sttPipelineMode: SttPipelineMode = SttPipelineMode.TURBO_FREE_CASCADE,
    val directAudioEnabled: Boolean = false,
    val allowSystemSpeechFallback: Boolean = false,
    val preferMlKitGenAiSpeech: Boolean = false
)

data class InstalledVoiceModels(
    val streamingModel: LocalModelSpec? = null,
    val offlineSpeechModel: LocalModelSpec? = null,
    val localLlmModel: LocalModelSpec? = null,
    val audioLlmModel: LocalModelSpec? = null,
    val moonshineModel: LocalModelCatalog.MoonshineModelSpec? = null,
    val moonshineModelDir: File? = null
)

data class VoicePolicyInput(
    @Deprecated("Two-Pass is now the single canonical pipeline; this flag is ignored.")
    val twoPassFlagEnabled: Boolean = VoicePipelineFeatureFlags.DEFAULT_TWO_PASS_PIPELINE_ENABLED,
    val processingMode: VoiceProcessingMode,
    val writingMode: VoiceDictationMode,
    val sttPipelineMode: SttPipelineMode = SttPipelineMode.TURBO_FREE_CASCADE,
    val legacyEngineMode: VoiceEngineMode = VoiceEngineMode.AUTO_LOCAL_FIRST,
    val activeLocale: String = "de",
    val multilingualCodeSwitching: Boolean = true,
    val isPrivateEditor: Boolean = false,
    val isIncognitoMode: Boolean = false,
    val isSensitiveContextField: Boolean = false,
    val languageToolsAllowed: Boolean = true,
    val voiceCloudSendContext: Boolean = false,
    val voiceAiPolish: Boolean = true,
    val silenceAutoStopMs: Long = 0L,
    val hasValidatedNetwork: Boolean = false,
    val isPowerSaveMode: Boolean = false,
    val thermalState: VoiceThermalState = VoiceThermalState.NONE,
    val totalRamGb: Int = 6,
    val installedModels: InstalledVoiceModels = InstalledVoiceModels(),
    val androidOnDeviceAvailable: Boolean = false,
    val androidSystemSpeechAvailable: Boolean = false,
    val mlKitGenAiSpeechAvailable: Boolean = false,
    val geminiNanoAvailable: Boolean = false,
    val geminiNanoCooldownActive: Boolean = false,
    val consentedCloudProviders: Set<String> = emptySet(),
    val primaryCloudAudioProvider: AiProviderType = AiProviderType.GEMINI_API,
    val primaryCloudAudioModel: String = CloudDictation.GEMINI_MODEL,
    val hasPrimaryCloudAudioKey: Boolean = false,
    val fallbackCloudAudioProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val fallbackCloudAudioModel: String = "",
    val hasFallbackCloudAudioKey: Boolean = false,
    val hasGeminiApiKey: Boolean = false,
    val cleanupProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val cleanupModel: String = "",
    val hasCleanupCloudKey: Boolean = false,
    val sessionEngineFailures: Map<String, Int> = emptyMap(),
    val moonshineRuntimeInfo: MoonshineOnnxEngine.MoonshineRuntimeInfo? = null
)

/**
 * Tracks per-engine failures across recent dictation attempts so the session policy can
 * automatically avoid repeatedly selecting a broken engine within the same IME session.
 */
class VoiceEngineFailureTracker(
    private val failureCooldownMs: Long = 120_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class FailureRecord(val count: Int, val lastFailureMs: Long)

    private val records = ConcurrentHashMap<String, FailureRecord>()

    fun recordFailure(engineKey: String) {
        val now = clockMs()
        records.compute(engineKey) { _, prev ->
            if (prev == null || now - prev.lastFailureMs > failureCooldownMs) {
                FailureRecord(count = 1, lastFailureMs = now)
            } else {
                FailureRecord(count = prev.count + 1, lastFailureMs = now)
            }
        }
    }

    fun recordSuccess(engineKey: String) {
        records.remove(engineKey)
    }

    fun snapshot(): Map<String, Int> {
        val now = clockMs()
        val active = LinkedHashMap<String, Int>()
        for ((key, rec) in records) {
            if (now - rec.lastFailureMs <= failureCooldownMs) {
                active[key] = rec.count
            } else {
                records.remove(key, rec)
            }
        }
        return active
    }

    fun clear() {
        records.clear()
    }
}

/**
 * Central, pure, deterministic session planner for Tapwing's adaptive two-pass voice pipeline.
 * Produces an immutable [VoiceSessionPlan] per dictation session covering capture, preview,
 * final pass, cleanup, fallback chain, privacy rules, and resource limits.
 */
object VoicePipelinePolicy {

    const val ENGINE_KEY_SHERPA_STREAMING = "sherpa_streaming"
    const val ENGINE_KEY_MOONSHINE_STREAMING = "moonshine_streaming"
    const val ENGINE_KEY_LOCAL_OFFLINE = "local_offline"
    const val ENGINE_KEY_LOCAL_AUDIO_LLM = "local_audio_llm"
    const val ENGINE_KEY_CLOUD_GEMINI = "cloud_gemini"
    const val ENGINE_KEY_CLOUD_STT = "cloud_stt"
    const val ENGINE_KEY_GEMINI_LIVE = "gemini_live"
    const val ENGINE_KEY_ANDROID_ON_DEVICE = "android_on_device"
    const val ENGINE_KEY_MLKIT_GENAI_SPEECH = "mlkit_genai_speech"
    const val ENGINE_KEY_GEMINI_NANO = "gemini_nano"
    const val ENGINE_KEY_LOCAL_LLM = "local_llm"
    const val ENGINE_KEY_CLOUD_CLEANUP = "cloud_cleanup"

    private const val MAX_RECENT_FAILURES_BEFORE_SKIP = 2

    fun createPlan(input: VoicePolicyInput): VoiceSessionPlan {
        val reasons = mutableListOf<String>()

        // 1) Privacy & context policy
        val isPrivate = input.isPrivateEditor || input.isIncognitoMode
        val contextBlocked = isPrivate || input.isSensitiveContextField || !input.languageToolsAllowed
        val isOfflineMode = input.processingMode == VoiceProcessingMode.OFFLINE_ONLY ||
            input.sttPipelineMode == SttPipelineMode.LOCAL_ONLY

        val effectiveCloudAudioProvider = resolveConsentedCloudAudioProvider(input)
        val effectiveCloudAudioModel = resolveCloudAudioModel(input, effectiveCloudAudioProvider)
        val cloudAudioConsented = effectiveCloudAudioProvider != null
        val cloudAudioAllowed = !isPrivate && !isOfflineMode && cloudAudioConsented && input.hasValidatedNetwork

        val cloudCleanupProvider = input.cleanupProvider.takeIf {
            CloudProviderPolicy.isCloudProvider(it) &&
                CloudProviderPolicy.hasConsent(input.consentedCloudProviders, it) &&
                input.hasCleanupCloudKey
        }
        val cloudCleanupAllowed = !isPrivate && !isOfflineMode && cloudCleanupProvider != null && input.hasValidatedNetwork

        val privacyReason = when {
            isPrivate -> "private_or_incognito_blocks_cloud_and_context"
            isOfflineMode -> "offline_only_blocks_cloud"
            !cloudAudioConsented -> "no_consented_cloud_audio_provider"
            !input.hasValidatedNetwork -> "no_validated_network"
            contextBlocked -> "sensitive_field_blocks_context_and_vocab"
            else -> "standard_privacy_enforced"
        }
        val privacyPolicy = VoicePrivacyPolicy(
            cloudAudioAllowed = cloudAudioAllowed,
            cloudCleanupAllowed = cloudCleanupAllowed,
            localCursorContextAllowed = !contextBlocked,
            cloudCursorContextAllowed = !contextBlocked && input.voiceCloudSendContext && (cloudAudioAllowed || cloudCleanupAllowed),
            customVocabularyAllowed = !contextBlocked,
            recoverableDraftAllowed = !isPrivate,
            diagnosticReason = privacyReason
        )

        // 2) Device resource & thermal limits
        val lowRam = input.totalRamGb < 4
        val tightRam = input.totalRamGb < 6
        val skipSecondLocalReason = when {
            input.thermalState.skipsSecondHeavyLocalPass -> "thermal_${input.thermalState.name.lowercase()}"
            input.isPowerSaveMode -> "power_save_mode"
            lowRam -> "low_ram_${input.totalRamGb}gb"
            else -> null
        }
        val allowSecondHeavyLocal = skipSecondLocalReason == null
        val allowHeavyLocalModels = !tightRam && !input.isPowerSaveMode && !input.thermalState.restrictsHeavyLocalModels
        val allowLocalLlmCleanup = input.totalRamGb >= 4 && !input.isPowerSaveMode && !input.thermalState.restrictsHeavyLocalModels

        val resourceLimits = VoiceResourceLimits(
            allowSecondHeavyLocalDecode = allowSecondHeavyLocal,
            allowLocalLlmCleanup = allowLocalLlmCleanup,
            allowHeavyLocalModels = allowHeavyLocalModels,
            maxFinalDecodeTimeoutMs = if (input.isPowerSaveMode || lowRam) 15_000L else 30_000L,
            maxCleanupTimeoutMs = if (input.isPowerSaveMode) 5_000L else 12_000L,
            skipSecondPassReason = skipSecondLocalReason
        )
        if (skipSecondLocalReason != null) {
            reasons += "skip_second_local:$skipSecondLocalReason"
        }

        // 3) Check failure history
        fun isCoolingDown(engineKey: String): Boolean =
            (input.sessionEngineFailures[engineKey] ?: 0) >= MAX_RECENT_FAILURES_BEFORE_SKIP

        val streamingSpec = input.installedModels.streamingModel?.takeIf {
            !isCoolingDown(ENGINE_KEY_SHERPA_STREAMING) &&
                it.kind == LocalModelKind.SHERPA_STREAMING &&
                modelSupportsSessionLanguage(it, input.activeLocale, input.multilingualCodeSwitching)
        }
        val moonshineEligibility = evaluateMoonshineEligibility(
            spec = input.installedModels.moonshineModel,
            modelDir = input.installedModels.moonshineModelDir,
            activeLocale = input.activeLocale,
            isCoolingDown = isCoolingDown(ENGINE_KEY_MOONSHINE_STREAMING),
            runtimeInfo = input.moonshineRuntimeInfo
        )
        val moonshineSpec = if (moonshineEligibility == null) input.installedModels.moonshineModel else null
        if (input.installedModels.moonshineModel != null && moonshineEligibility != null) {
            reasons += "moonshine_skipped:$moonshineEligibility"
        }
        val offlineSpeechSpec = input.installedModels.offlineSpeechModel?.takeIf {
            !isCoolingDown(ENGINE_KEY_LOCAL_OFFLINE) &&
                modelSupportsSessionLanguage(it, input.activeLocale, input.multilingualCodeSwitching)
        } ?: input.installedModels.offlineSpeechModel?.takeIf {
            !isCoolingDown(ENGINE_KEY_LOCAL_OFFLINE)
        }
        val audioLlmSpec = input.installedModels.audioLlmModel?.takeIf {
            allowHeavyLocalModels && !isCoolingDown(ENGINE_KEY_LOCAL_AUDIO_LLM)
        }

        val cloudGeminiReady = cloudAudioAllowed &&
            effectiveCloudAudioProvider == AiProviderType.GEMINI_API &&
            !isCoolingDown(ENGINE_KEY_CLOUD_GEMINI)
        val cloudHttpReady = cloudAudioAllowed &&
            effectiveCloudAudioProvider != AiProviderType.GEMINI_API &&
            !isCoolingDown(ENGINE_KEY_CLOUD_STT)
        val directAudioEnabled = input.sttPipelineMode == SttPipelineMode.RAMBLER_DIRECT_AUDIO &&
            cloudGeminiReady
        val customByokCloudFirst = input.sttPipelineMode == SttPipelineMode.CUSTOM_BYOK &&
            cloudHttpReady

        val fallbackCloudReady = !isPrivate && !isOfflineMode && input.hasValidatedNetwork &&
            CloudProviderPolicy.isCloudProvider(input.fallbackCloudAudioProvider) &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, input.fallbackCloudAudioProvider) &&
            input.hasFallbackCloudAudioKey

        val androidOnDeviceReady = input.androidOnDeviceAvailable && !isCoolingDown(ENGINE_KEY_ANDROID_ON_DEVICE)
        val mlKitGenAiSpeechReady = input.mlKitGenAiSpeechAvailable &&
            !isPrivate &&
            !isCoolingDown(ENGINE_KEY_MLKIT_GENAI_SPEECH)

        // 4) Pass 1 Preview Engine selection
        val previewEngine: VoicePreviewEngine = when {
            directAudioEnabled -> VoicePreviewEngine.NONE
            streamingSpec != null -> VoicePreviewEngine.SHERPA_STREAMING
            moonshineSpec != null -> VoicePreviewEngine.MOONSHINE_STREAMING
            offlineSpeechSpec != null && !input.isPowerSaveMode && !lowRam -> VoicePreviewEngine.INCREMENTAL_LOCAL_STT
            !cloudAudioAllowed && androidOnDeviceReady -> VoicePreviewEngine.ANDROID_ON_DEVICE
            input.sttPipelineMode == SttPipelineMode.TURBO_FREE_CASCADE &&
                input.processingMode == VoiceProcessingMode.BEST_QUALITY &&
                input.legacyEngineMode == VoiceEngineMode.GEMINI_LIVE &&
                cloudGeminiReady && !isCoolingDown(ENGINE_KEY_GEMINI_LIVE) &&
                GeminiTranscribeCapabilities.forModel(GeminiLiveDictation.MODEL).isLiveSessionModel ->
                VoicePreviewEngine.GEMINI_LIVE_STREAM
            else -> VoicePreviewEngine.NONE
        }
        reasons += "preview:${previewEngine.name.lowercase()}"

        // 5) Pass 2 Final Engine + ordered fallback chain
        val chain = LinkedHashSet<VoiceFinalEngine>()

        fun addLocalFinalCandidates() {
            val isDedicatedStreamingPreview = previewEngine == VoicePreviewEngine.SHERPA_STREAMING ||
                previewEngine == VoicePreviewEngine.MOONSHINE_STREAMING
            if (isDedicatedStreamingPreview && !allowSecondHeavyLocal) {
                chain += VoiceFinalEngine.REUSE_PREVIEW
            }
            if (audioLlmSpec != null && allowSecondHeavyLocal && input.writingMode != VoiceDictationMode.VERBATIM) {
                chain += VoiceFinalEngine.LOCAL_AUDIO_LLM
            }
            if (offlineSpeechSpec != null) {
                val distinctFromPreview = previewEngine == VoicePreviewEngine.MOONSHINE_STREAMING ||
                    streamingSpec == null ||
                    offlineSpeechSpec.id != streamingSpec.id
                if (allowSecondHeavyLocal || !isDedicatedStreamingPreview || !distinctFromPreview) {
                    chain += VoiceFinalEngine.LOCAL_OFFLINE_STT
                }
            }
            if (isDedicatedStreamingPreview || previewEngine == VoicePreviewEngine.INCREMENTAL_LOCAL_STT) {
                chain += VoiceFinalEngine.REUSE_PREVIEW
            }
            if (androidOnDeviceReady) {
                chain += VoiceFinalEngine.ANDROID_ON_DEVICE
            }
        }

        fun addCloudFinalCandidates() {
            if (cloudGeminiReady) {
                chain += VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE
            }
            if (cloudHttpReady) {
                chain += VoiceFinalEngine.CLOUD_STT_HTTP
            }
            if (fallbackCloudReady) {
                if (input.fallbackCloudAudioProvider == AiProviderType.GEMINI_API) {
                    chain += VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE
                } else {
                    chain += VoiceFinalEngine.CLOUD_STT_HTTP
                }
            }
        }

        when {
            isOfflineMode -> {
                addLocalFinalCandidates()
            }
            directAudioEnabled -> {
                reasons += "direct_audio"
                addCloudFinalCandidates()
                addLocalFinalCandidates()
            }
            customByokCloudFirst -> {
                reasons += "custom_byok"
                addCloudFinalCandidates()
                addLocalFinalCandidates()
            }
            input.processingMode == VoiceProcessingMode.BEST_QUALITY -> {
                addCloudFinalCandidates()
                addLocalFinalCandidates()
            }
            else -> {
                val localMatchesMultilingual = offlineSpeechSpec != null &&
                    (!input.multilingualCodeSwitching || offlineSpeechSpec.supportsMultilingualCodeSwitching)
                val cloudBeneficial = cloudAudioAllowed && (
                    offlineSpeechSpec == null ||
                        !localMatchesMultilingual ||
                        isCoolingDown(ENGINE_KEY_LOCAL_OFFLINE)
                    )
                if (cloudBeneficial) {
                    reasons += "auto_cloud_beneficial"
                    addCloudFinalCandidates()
                    addLocalFinalCandidates()
                } else {
                    addLocalFinalCandidates()
                    if (cloudAudioAllowed) {
                        addCloudFinalCandidates()
                    }
                }
            }
        }

        val fallbackChain = chain.toList()
        val finalEngine = fallbackChain.firstOrNull() ?: VoiceFinalEngine.NONE
        reasons += "final:${finalEngine.name.lowercase()}"

        val usesPlatformSpeechOrFallback = previewEngine == VoicePreviewEngine.ANDROID_ON_DEVICE ||
            finalEngine == VoiceFinalEngine.ANDROID_ON_DEVICE ||
            (finalEngine == VoiceFinalEngine.NONE && previewEngine == VoicePreviewEngine.NONE)
        val preferMlKitGenAiSpeech = mlKitGenAiSpeechReady && usesPlatformSpeechOrFallback
        if (preferMlKitGenAiSpeech) {
            reasons += "prefer_mlkit_genai_speech"
        }

        val allowSystemSpeechFallback = finalEngine == VoiceFinalEngine.NONE &&
            previewEngine == VoicePreviewEngine.NONE &&
            !preferMlKitGenAiSpeech &&
            !isOfflineMode &&
            !isPrivate &&
            input.androidSystemSpeechAvailable
        if (allowSystemSpeechFallback) {
            reasons += "system_speech_fallback"
        }

        // 6) Cleanup Engine selection (strict order: raw -> rules -> optional model -> Fidelity Guard -> commit)
        val localLlmReady = input.installedModels.localLlmModel != null &&
            allowLocalLlmCleanup &&
            !isCoolingDown(ENGINE_KEY_LOCAL_LLM)
        val geminiNanoCoolingDown = input.geminiNanoCooldownActive ||
            isCoolingDown(ENGINE_KEY_GEMINI_NANO)
        val geminiNanoReady = input.geminiNanoAvailable &&
            !geminiNanoCoolingDown &&
            !isPrivate &&
            !input.isPowerSaveMode &&
            !input.thermalState.restrictsHeavyLocalModels
        if (input.geminiNanoAvailable && geminiNanoCoolingDown) {
            reasons += "gemini_nano_cooldown_local_fallback"
        }
        val cloudCleanupReady = cloudCleanupAllowed && !isCoolingDown(ENGINE_KEY_CLOUD_CLEANUP)

        val cleanupEngine = when {
            input.writingMode == VoiceDictationMode.VERBATIM -> VoiceCleanupEngine.NONE_VERBATIM
            !input.voiceAiPolish -> VoiceCleanupEngine.LOCAL_RULES_ONLY
            input.processingMode == VoiceProcessingMode.OFFLINE_ONLY -> when {
                geminiNanoReady -> VoiceCleanupEngine.GEMINI_NANO
                localLlmReady -> VoiceCleanupEngine.LOCAL_LLM
                else -> VoiceCleanupEngine.LOCAL_RULES_ONLY
            }
            input.processingMode == VoiceProcessingMode.BEST_QUALITY -> when {
                cloudCleanupReady -> VoiceCleanupEngine.CLOUD_LLM
                geminiNanoReady -> VoiceCleanupEngine.GEMINI_NANO
                localLlmReady -> VoiceCleanupEngine.LOCAL_LLM
                else -> VoiceCleanupEngine.LOCAL_RULES_ONLY
            }
            else -> when {
                geminiNanoReady -> VoiceCleanupEngine.GEMINI_NANO
                localLlmReady -> VoiceCleanupEngine.LOCAL_LLM
                cloudCleanupReady -> VoiceCleanupEngine.CLOUD_LLM
                else -> VoiceCleanupEngine.LOCAL_RULES_ONLY
            }
        }
        reasons += "cleanup:${cleanupEngine.name.lowercase()}"

        // 7) Capture config (single bounded 16 kHz mono PCM stream)
        val needsFullCapture = finalEngine != VoiceFinalEngine.ANDROID_ON_DEVICE &&
            finalEngine != VoiceFinalEngine.NONE
        val maxDurationSec = when {
            lowRam -> 240
            input.isPowerSaveMode -> 360
            else -> 600
        }
        val captureConfig = VoiceCaptureConfig(
            sampleRateHz = WavAudioRecorder.SAMPLE_RATE,
            maxDurationSeconds = maxDurationSec,
            maxPcmBytes = maxDurationSec.toLong() * WavAudioRecorder.SAMPLE_RATE * 2L,
            keepFullCaptureForPass2 = needsFullCapture,
            skipFinalTrim = false,
            chunkSoftMaxSeconds = 22,
            chunkHardMaxSeconds = 28,
            silenceAutoStopMs = input.silenceAutoStopMs
        )

        return VoiceSessionPlan(
            twoPassEnabled = true,
            processingMode = input.processingMode,
            writingMode = input.writingMode,
            captureConfig = captureConfig,
            previewEngine = previewEngine,
            finalEngine = finalEngine,
            cleanupEngine = cleanupEngine,
            fallbackChain = fallbackChain,
            privacyPolicy = privacyPolicy,
            resourceLimits = resourceLimits,
            preferredStreamingModelId = streamingSpec?.id,
            preferredFinalLocalModelId = offlineSpeechSpec?.id,
            preferredAudioLlmModelId = audioLlmSpec?.id,
            preferredMoonshineModelId = moonshineSpec?.id,
            preferredCloudAudioProvider = effectiveCloudAudioProvider.takeIf { cloudAudioAllowed },
            preferredCloudAudioModel = effectiveCloudAudioModel.takeIf { cloudAudioAllowed },
            preferredCloudCleanupProvider = cloudCleanupProvider.takeIf { cloudCleanupAllowed },
            preferredCloudCleanupModel = input.cleanupModel.takeIf { cloudCleanupAllowed && it.isNotBlank() },
            diagnosticSummary = reasons.joinToString(" | "),
            sttPipelineMode = input.sttPipelineMode,
            directAudioEnabled = directAudioEnabled,
            allowSystemSpeechFallback = allowSystemSpeechFallback,
            preferMlKitGenAiSpeech = preferMlKitGenAiSpeech
        )
    }

    private fun resolveConsentedCloudAudioProvider(input: VoicePolicyInput): AiProviderType? {
        if (input.sttPipelineMode == SttPipelineMode.LOCAL_ONLY) return null
        if (input.sttPipelineMode == SttPipelineMode.RAMBLER_DIRECT_AUDIO &&
            input.hasGeminiApiKey &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, AiProviderType.GEMINI_API)
        ) {
            return AiProviderType.GEMINI_API
        }
        if (input.sttPipelineMode == SttPipelineMode.CUSTOM_BYOK &&
            input.primaryCloudAudioProvider == AiProviderType.OPENAI_COMPATIBLE &&
            input.hasPrimaryCloudAudioKey &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, AiProviderType.OPENAI_COMPATIBLE)
        ) {
            return AiProviderType.OPENAI_COMPATIBLE
        }
        if (input.processingMode == VoiceProcessingMode.BEST_QUALITY &&
            input.hasGeminiApiKey &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, AiProviderType.GEMINI_API)
        ) {
            return AiProviderType.GEMINI_API
        }
        if (CloudProviderPolicy.isCloudProvider(input.primaryCloudAudioProvider) &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, input.primaryCloudAudioProvider) &&
            input.hasPrimaryCloudAudioKey
        ) {
            return input.primaryCloudAudioProvider
        }
        if (input.hasGeminiApiKey &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, AiProviderType.GEMINI_API)
        ) {
            return AiProviderType.GEMINI_API
        }
        if (CloudProviderPolicy.isCloudProvider(input.fallbackCloudAudioProvider) &&
            CloudProviderPolicy.hasConsent(input.consentedCloudProviders, input.fallbackCloudAudioProvider) &&
            input.hasFallbackCloudAudioKey
        ) {
            return input.fallbackCloudAudioProvider
        }
        return null
    }

    private fun resolveCloudAudioModel(
        input: VoicePolicyInput,
        provider: AiProviderType?
    ): String? {
        provider ?: return null
        return when {
            provider == AiProviderType.GEMINI_API &&
                (input.processingMode == VoiceProcessingMode.BEST_QUALITY ||
                    input.sttPipelineMode == SttPipelineMode.RAMBLER_DIRECT_AUDIO) -> {
                val configured = input.primaryCloudAudioModel.trim()
                val caps = GeminiTranscribeCapabilities.forModel(configured)
                if (configured.isNotEmpty() && !caps.isLiveSessionModel) configured else CloudDictation.GEMINI_MODEL
            }
            provider == input.primaryCloudAudioProvider && input.primaryCloudAudioModel.isNotBlank() ->
                input.primaryCloudAudioModel.trim()
            provider == input.fallbackCloudAudioProvider && input.fallbackCloudAudioModel.isNotBlank() ->
                input.fallbackCloudAudioModel.trim()
            else -> AiModelCatalog.defaultAudioModelFor(provider)
        }
    }

    /**
     * Returns `null` when [spec] is eligible for Moonshine two-pass selection, or a concise
     * fail-closed skip reason otherwise. Checks cooldown, catalogued locale routing, runtime
     * layout compatibility, and strict [com.tapwing.keyboard.ai.DownloadIntegrityVerifier]
     * verification via [LocalInferenceEngine.verifyMoonshineModel].
     */
    internal fun evaluateMoonshineEligibility(
        spec: LocalModelCatalog.MoonshineModelSpec?,
        modelDir: File?,
        activeLocale: String,
        isCoolingDown: Boolean,
        runtimeInfo: MoonshineOnnxEngine.MoonshineRuntimeInfo? = null
    ): String? {
        spec ?: return "not_installed"
        if (isCoolingDown) return "cooling_down"
        if (modelDir == null) return "missing_dir"
        if (LocalModelCatalog.moonshineModelsForLocale(activeLocale).isEmpty() || !spec.supportsLocale(activeLocale)) {
            return "locale_unsupported"
        }
        val effectiveRuntime = runtimeInfo ?: MoonshineOnnxEngine.runtimeInfo()
        val verification = LocalInferenceEngine.verifyMoonshineModel(spec, modelDir, effectiveRuntime)
        if (verification.isFailure) {
            return if (verification.exceptionOrNull() is UnsupportedOperationException) {
                "incompatible"
            } else {
                "integrity_failed"
            }
        }
        return null
    }

    private fun modelSupportsSessionLanguage(
        spec: LocalModelSpec,
        activeLocale: String,
        multilingual: Boolean
    ): Boolean {
        val base = KeyboardLocales.baseLang(activeLocale)
        if (spec.supportsLocale(base)) return true
        return multilingual && spec.supportsMultilingualCodeSwitching
    }

    fun queryThermalState(context: Context): VoiceThermalState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return VoiceThermalState.NONE
        val pm = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull()
            ?: return VoiceThermalState.NONE
        return mapAndroidThermalStatus(runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE))
    }

    internal fun mapAndroidThermalStatus(status: Int): VoiceThermalState = when {
        status >= PowerManager.THERMAL_STATUS_CRITICAL -> VoiceThermalState.CRITICAL
        status >= PowerManager.THERMAL_STATUS_SEVERE -> VoiceThermalState.SEVERE
        status >= PowerManager.THERMAL_STATUS_MODERATE -> VoiceThermalState.MODERATE
        status >= PowerManager.THERMAL_STATUS_LIGHT -> VoiceThermalState.LIGHT
        else -> VoiceThermalState.NONE
    }

    fun hasValidatedNetwork(context: Context): Boolean {
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            ?: return false
        val active = runCatching { cm.activeNetwork }.getOrNull() ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(active) }.getOrNull() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun queryTotalRamGb(context: Context): Int {
        val am = runCatching { context.getSystemService(ActivityManager::class.java) }.getOrNull() ?: return 4
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return ((info.totalMem + 512L * 1024L * 1024L) / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(1)
    }

    fun queryPowerSaveMode(context: Context): Boolean {
        val pm = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull() ?: return false
        return runCatching { pm.isPowerSaveMode }.getOrDefault(false)
    }

    fun resolveInstalledVoiceModels(
        modelManager: LocalModelManager,
        prefs: TapwingPrefs
    ): InstalledVoiceModels = resolveInstalledVoiceModels(
        modelManager = modelManager,
        locale = prefs.activeLocale,
        preferredSpeechId = prefs.selectedWhisperModelId,
        preferredLlmId = prefs.selectedLlmModelId,
        preferredAudioLlmId = prefs.selectedAudioLlmModelId,
        preferMultilingual = prefs.voiceMultilingualCodeSwitching
    )

    fun resolveInstalledVoiceModels(
        modelManager: LocalModelManager,
        locale: String,
        preferredSpeechId: String,
        preferredLlmId: String = "",
        preferredAudioLlmId: String = "",
        preferMultilingual: Boolean
    ): InstalledVoiceModels {
        val streaming = modelManager.bestInstalledStreamingModel(
            locale = locale,
            preferMultilingual = preferMultilingual
        )?.first
        val offline = modelManager.bestInstalledSpeechModel(
            preferredId = preferredSpeechId,
            locale = locale,
            preferMultilingual = preferMultilingual
        )?.first
        val localLlm = preferredLlmId.takeIf { it.isNotBlank() }
            ?.let { modelManager.bestInstalledLlmModel(it)?.first }
        val audioLlm = preferredAudioLlmId.takeIf { it.isNotBlank() }
            ?.let { modelManager.bestInstalledAudioLlmModel(it)?.first }
        return InstalledVoiceModels(
            streamingModel = streaming,
            offlineSpeechModel = offline,
            localLlmModel = localLlm,
            audioLlmModel = audioLlm
        )
    }
}

internal fun LocalModelManager.bestInstalledStreamingModel(
    locale: String,
    preferMultilingual: Boolean
): Pair<LocalModelSpec, File>? {
    val installed = com.tapwing.keyboard.ai.LocalModelCatalog.sherpaModels
        .filter { it.kind == LocalModelKind.SHERPA_STREAMING }
        .mapNotNull { spec ->
            val path = installedModelFile(spec.id)
            if (path != null) spec to path else null
        }
    if (installed.isEmpty()) return null
    val base = KeyboardLocales.baseLang(locale)
    return installed.firstOrNull { (spec, _) ->
        if (preferMultilingual) spec.supportsMultilingualCodeSwitching && spec.supportsLocale(base)
        else spec.supportsLocale(base)
    } ?: installed.firstOrNull { (spec, _) -> spec.supportsLocale(base) }
        ?: installed.firstOrNull { (spec, _) -> spec.supportsMultilingualCodeSwitching }
}
