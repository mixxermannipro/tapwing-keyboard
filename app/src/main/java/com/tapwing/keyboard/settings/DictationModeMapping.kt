// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode

/**
 * Consumer-facing simplification of the dictation settings onto the single
 * canonical Two-Pass pipeline: three clear top-level choices (`FAST_OFFLINE`,
 * `SMART_OFFLINE_AI`, `CUSTOM_CLOUD_KEY`).
 *
 * This is a pure mapping layer only. It writes the very same preference fields
 * the existing pipeline already reads (`voiceTwoPassPipelineEnabled`,
 * `voiceEngine`, `sttPipelineMode`, `voiceProcessingMode`, `voiceEngineTier`,
 * `dictationProvider`/`dictationModel`, `cleanupProvider`/`cleanupModel`,
 * `voiceAiPolish`), so every existing route — Android speech, Sherpa/Whisper
 * local models (incl. Parakeet), Audio-LLM, cloud STT incl. direct-audio and
 * BYOK variants, Gemini Live, local/cloud cleanup — keeps working unchanged.
 * Cloud consent is handled by the UI layer before a cloud mode is applied;
 * the expert dropdowns in "Advanced" still expose the full underlying axes and
 * stay in sync because they read and write the same fields.
 */
internal enum class SimpleVoiceMode {
    /** Fast on-device speech recognition with deterministic rule cleanup (100% offline). */
    FAST_OFFLINE,

    /** On-device speech recognition paired with local AI cleanup or Audio-LLM (100% offline). */
    SMART_OFFLINE_AI,

    /** User-configured cloud provider key (consented cloud audio and/or cleanup, local fallback). */
    CUSTOM_CLOUD_KEY
}

/**
 * Speech-recognition axis used by the Advanced disclosure, consent dialogs,
 * and backward-compatible mapping helpers.
 */
internal enum class SimpleSttMode {
    /** Standard Android speech recognition, no extra AI. */
    ANDROID,

    /** Already integrated on-device speech models (Sherpa-ONNX / Whisper). */
    LOCAL,

    /** Cloud speech recognition with the existing provider/model/key logic. */
    CLOUD
}

/** What happens to the transcript right after dictation. */
internal enum class SimpleCleanupMode {
    /** No AI cleanup — only the built-in non-AI rules (fillers, punctuation). */
    OFF,

    /** Cleanup on-device with an already integrated local AI model. */
    LOCAL,

    /** Cleanup via cloud AI with the existing cleanup system prompt. */
    CLOUD
}

internal object DictationModeMapping {

    /**
     * Derives the single consumer-facing choice shown on the primary voice
     * settings screen and mirrored inside the Advanced disclosure.
     *
     * Hybrid configurations (local STT + cloud cleanup) surface honestly as
     * [SimpleVoiceMode.CUSTOM_CLOUD_KEY] so a cloud-connected cleanup path is
     * never labeled as offline.
     */
    fun voiceModeFor(prefs: TapwingPrefs): SimpleVoiceMode = when {
        sttModeFor(prefs) == SimpleSttMode.CLOUD -> SimpleVoiceMode.CUSTOM_CLOUD_KEY
        cleanupModeFor(prefs) == SimpleCleanupMode.CLOUD -> SimpleVoiceMode.CUSTOM_CLOUD_KEY
        cleanupModeFor(prefs) == SimpleCleanupMode.LOCAL ||
            prefs.voiceEngineTier == VoiceEngineTierPreference.LOCAL_AUDIO_LLM ||
            prefs.voiceEngineTier == VoiceEngineTierPreference.GEMINI_NANO -> SimpleVoiceMode.SMART_OFFLINE_AI
        else -> SimpleVoiceMode.FAST_OFFLINE
    }

    /** True when audio stays local while transcript cleanup uses a cloud provider. */
    fun isHybridCloudCleanup(prefs: TapwingPrefs): Boolean =
        sttModeFor(prefs) != SimpleSttMode.CLOUD && cleanupModeFor(prefs) == SimpleCleanupMode.CLOUD

    /** Resolves the cloud provider that requires consent before switching to [SimpleVoiceMode.CUSTOM_CLOUD_KEY]. */
    fun preferredCloudProviderFor(
        prefs: TapwingPrefs,
        fallbackProvider: AiProviderType = AiProviderType.GEMINI_API
    ): AiProviderType = when {
        prefs.sttPipelineMode == SttPipelineMode.RAMBLER_DIRECT_AUDIO -> AiProviderType.GEMINI_API
        prefs.sttPipelineMode == SttPipelineMode.CUSTOM_BYOK -> AiProviderType.OPENAI_COMPATIBLE
        CloudProviderPolicy.isCloudProvider(prefs.dictationProvider) -> prefs.dictationProvider
        CloudProviderPolicy.isCloudProvider(prefs.cleanupProvider) -> prefs.cleanupProvider
        CloudProviderPolicy.isCloudProvider(fallbackProvider) -> fallbackProvider
        else -> AiProviderType.GEMINI_API
    }

    /**
     * Applies one of the three consumer-facing choices deterministically onto
     * the single canonical Two-Pass pipeline model. Does not grant cloud
     * consent; callers must gate [SimpleVoiceMode.CUSTOM_CLOUD_KEY] behind
     * per-provider consent first.
     */
    fun applyVoiceMode(
        prefs: TapwingPrefs,
        mode: SimpleVoiceMode,
        localLlmModelId: String? = null,
        cloudProvider: AiProviderType? = null,
        cloudModel: String? = null,
        hasInstalledAudioLlm: Boolean = false
    ): TapwingPrefs = when (mode) {
        SimpleVoiceMode.FAST_OFFLINE -> prefs.copy(
            voiceTwoPassPipelineEnabled = true,
            voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
            sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
            voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
            voiceEngineTier = VoiceEngineTierPreference.LOCAL_BASIC,
            voiceAiPolish = false,
            cleanupProvider = AiProviderType.LOCAL_RULES
        )

        SimpleVoiceMode.SMART_OFFLINE_AI -> {
            val modelId = localLlmModelId?.takeIf { it.isNotBlank() }
                ?: prefs.selectedLlmModelId.takeIf { it.isNotBlank() }
                ?: prefs.cleanupModel.takeIf { prefs.cleanupProvider == AiProviderType.LOCAL_LLM }
                ?: ""
            prefs.copy(
                voiceTwoPassPipelineEnabled = true,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
                voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
                voiceEngineTier = if (hasInstalledAudioLlm) {
                    VoiceEngineTierPreference.LOCAL_AUDIO_LLM
                } else {
                    VoiceEngineTierPreference.LOCAL_PLUS
                },
                voiceAiPolish = true,
                cleanupProvider = AiProviderType.LOCAL_LLM,
                cleanupModel = modelId,
                selectedLlmModelId = modelId.ifBlank { prefs.selectedLlmModelId }
            )
        }

        SimpleVoiceMode.CUSTOM_CLOUD_KEY -> {
            val nextDictProvider = when {
                CloudProviderPolicy.isCloudProvider(prefs.dictationProvider) -> prefs.dictationProvider
                cloudProvider != null && CloudProviderPolicy.isCloudProvider(cloudProvider) -> cloudProvider
                else -> AiProviderType.GEMINI_API
            }
            val nextCleanupProvider = when {
                cloudProvider != null && CloudProviderPolicy.isCloudProvider(cloudProvider) -> cloudProvider
                CloudProviderPolicy.isCloudProvider(prefs.cleanupProvider) -> prefs.cleanupProvider
                else -> nextDictProvider
            }
            val nextCleanupModel = cloudModel?.takeIf { it.isNotBlank() }
                ?: prefs.cleanupModel.takeIf {
                    nextCleanupProvider == prefs.cleanupProvider && it.isNotBlank()
                }
                ?: AiModelCatalog.defaultTextModelFor(nextCleanupProvider)
            prefs.copy(
                voiceTwoPassPipelineEnabled = true,
                voiceEngine = if (prefs.voiceEngine.usesCloudAudio) prefs.voiceEngine else VoiceEngineMode.CLOUD,
                sttPipelineMode = if (prefs.sttPipelineMode == SttPipelineMode.TURBO_FREE_CASCADE ||
                    prefs.sttPipelineMode == SttPipelineMode.LOCAL_ONLY
                ) {
                    SttPipelineMode.TURBO_FREE_CASCADE
                } else {
                    prefs.sttPipelineMode
                },
                voiceProcessingMode = VoiceProcessingMode.BEST_QUALITY,
                voiceEngineTier = VoiceEngineTierPreference.CLOUD,
                dictationProvider = nextDictProvider,
                dictationModel = prefs.dictationModel.ifBlank {
                    AiModelCatalog.defaultAudioModelFor(nextDictProvider)
                },
                voiceAiPolish = true,
                cleanupProvider = nextCleanupProvider,
                cleanupModel = nextCleanupModel
            )
        }
    }

    fun sttModeFor(prefs: TapwingPrefs): SimpleSttMode = when (prefs.sttPipelineMode) {
        // The session coordinator forces a cloud call for these two pipeline
        // variants regardless of the legacy voice engine.
        SttPipelineMode.RAMBLER_DIRECT_AUDIO,
        SttPipelineMode.CUSTOM_BYOK -> SimpleSttMode.CLOUD

        SttPipelineMode.LOCAL_ONLY -> when (prefs.voiceEngine) {
            VoiceEngineMode.ON_DEVICE_SPEECH,
            VoiceEngineMode.SYSTEM_SPEECH -> SimpleSttMode.ANDROID
            else -> SimpleSttMode.LOCAL
        }

        SttPipelineMode.TURBO_FREE_CASCADE -> when {
            prefs.voiceEngine.usesCloudAudio -> SimpleSttMode.CLOUD
            prefs.voiceEngine == VoiceEngineMode.ON_DEVICE_SPEECH ||
                prefs.voiceEngine == VoiceEngineMode.SYSTEM_SPEECH -> SimpleSttMode.ANDROID
            prefs.voiceProcessingMode == VoiceProcessingMode.BEST_QUALITY -> SimpleSttMode.CLOUD
            // AUTO_LOCAL_FIRST is local-first by design; it surfaces as the
            // Local choice and can be restored from the Advanced engine list.
            else -> SimpleSttMode.LOCAL
        }
    }

    fun applySttMode(
        prefs: TapwingPrefs,
        mode: SimpleSttMode,
        androidOnDeviceAvailable: Boolean
    ): TapwingPrefs = when (mode) {
        SimpleSttMode.ANDROID -> prefs.copy(
            voiceEngine = if (androidOnDeviceAvailable) {
                VoiceEngineMode.ON_DEVICE_SPEECH
            } else {
                VoiceEngineMode.SYSTEM_SPEECH
            },
            sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
            voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
            voiceEngineTier = if (prefs.voiceEngineTier == VoiceEngineTierPreference.CLOUD) {
                VoiceEngineTierPreference.AUTO
            } else {
                prefs.voiceEngineTier
            }
        )

        SimpleSttMode.LOCAL -> prefs.copy(
            voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
            sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
            voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
            voiceEngineTier = if (prefs.voiceEngineTier == VoiceEngineTierPreference.CLOUD) {
                VoiceEngineTierPreference.AUTO
            } else {
                prefs.voiceEngineTier
            }
        )

        SimpleSttMode.CLOUD -> prefs.copy(
            voiceTwoPassPipelineEnabled = true,
            voiceEngine = VoiceEngineMode.CLOUD,
            // Keep an explicitly chosen cloud pipeline variant (direct-audio
            // or custom BYOK); coming from a local mode, start with Turbo.
            sttPipelineMode = if (prefs.sttPipelineMode == SttPipelineMode.TURBO_FREE_CASCADE ||
                prefs.sttPipelineMode == SttPipelineMode.LOCAL_ONLY
            ) {
                SttPipelineMode.TURBO_FREE_CASCADE
            } else {
                prefs.sttPipelineMode
            },
            voiceProcessingMode = VoiceProcessingMode.BEST_QUALITY,
            voiceEngineTier = VoiceEngineTierPreference.CLOUD
        )
    }

    fun cleanupModeFor(prefs: TapwingPrefs): SimpleCleanupMode = when {
        !prefs.voiceAiPolish -> SimpleCleanupMode.OFF
        prefs.cleanupProvider == AiProviderType.LOCAL_LLM ||
            prefs.cleanupProvider == AiProviderType.GEMINI_NANO -> SimpleCleanupMode.LOCAL
        CloudProviderPolicy.isCloudProvider(prefs.cleanupProvider) -> SimpleCleanupMode.CLOUD
        // LOCAL_RULES with polish on runs only the deterministic rules in the
        // writing engine, i.e. no AI model — presented as "Off".
        else -> SimpleCleanupMode.OFF
    }

    fun applyCleanupMode(
        prefs: TapwingPrefs,
        mode: SimpleCleanupMode,
        localLlmModelId: String? = null,
        cloudProvider: AiProviderType? = null,
        cloudModel: String? = null
    ): TapwingPrefs = when (mode) {
        // Only the AI polish switch and the primary provider change. The
        // stored cleanup model/fallback stay untouched so re-enabling a
        // mode restores the previous choice exactly.
        SimpleCleanupMode.OFF -> prefs.copy(
            voiceAiPolish = false,
            cleanupProvider = AiProviderType.LOCAL_RULES
        )

        SimpleCleanupMode.LOCAL -> {
            val modelId = localLlmModelId?.takeIf { it.isNotBlank() }
                ?: prefs.selectedLlmModelId.takeIf { it.isNotBlank() }
                ?: prefs.cleanupModel.takeIf { prefs.cleanupProvider == AiProviderType.LOCAL_LLM }
                ?: ""
            prefs.copy(
                voiceAiPolish = true,
                cleanupProvider = AiProviderType.LOCAL_LLM,
                cleanupModel = modelId,
                selectedLlmModelId = modelId.ifBlank { prefs.selectedLlmModelId },
                // LOCAL_BASIC would force rule-only cleanup in the tier
                // resolver, so move off it; every other tier is kept.
                voiceEngineTier = if (prefs.voiceEngineTier == VoiceEngineTierPreference.LOCAL_BASIC) {
                    VoiceEngineTierPreference.LOCAL_PLUS
                } else {
                    prefs.voiceEngineTier
                }
            )
        }

        SimpleCleanupMode.CLOUD -> {
            val provider = cloudProvider
                ?: prefs.cleanupProvider.takeIf { CloudProviderPolicy.isCloudProvider(it) }
                ?: prefs.dictationProvider.takeIf { CloudProviderPolicy.isCloudProvider(it) }
                ?: AiProviderType.GEMINI_API
            val model = cloudModel?.takeIf { it.isNotBlank() }
                ?: prefs.cleanupModel.takeIf { provider == prefs.cleanupProvider && it.isNotBlank() }
                ?: AiModelCatalog.defaultTextModelFor(provider)
            prefs.copy(
                voiceAiPolish = true,
                cleanupProvider = provider,
                cleanupModel = model,
                voiceEngineTier = if (prefs.voiceEngineTier == VoiceEngineTierPreference.LOCAL_BASIC) {
                    VoiceEngineTierPreference.AUTO
                } else {
                    prefs.voiceEngineTier
                }
            )
        }
    }

    /**
     * Synchronizes expert speech engine / pipeline choices with [voiceProcessingMode],
     * [sttPipelineMode], and [voiceEngineTier] so Simple and Expert levels never contradict
     * or overwrite each other.
     */
    fun applyExpertEngine(
        prefs: TapwingPrefs,
        engine: VoiceEngineMode,
        pipelineMode: SttPipelineMode? = null
    ): TapwingPrefs {
        val nextPipeline = when {
            engine.usesCloudAudio -> {
                val chosen = pipelineMode ?: prefs.sttPipelineMode
                if (chosen == SttPipelineMode.LOCAL_ONLY) SttPipelineMode.TURBO_FREE_CASCADE else chosen
            }
            engine == VoiceEngineMode.ON_DEVICE_SPEECH ||
                engine == VoiceEngineMode.SYSTEM_SPEECH ||
                engine == VoiceEngineMode.LOCAL_WHISPER -> SttPipelineMode.LOCAL_ONLY
            else -> SttPipelineMode.TURBO_FREE_CASCADE
        }
        val nextProcessing = if (engine.usesCloudAudio || nextPipeline == SttPipelineMode.RAMBLER_DIRECT_AUDIO || nextPipeline == SttPipelineMode.CUSTOM_BYOK) {
            VoiceProcessingMode.BEST_QUALITY
        } else if (nextPipeline == SttPipelineMode.LOCAL_ONLY) {
            VoiceProcessingMode.OFFLINE_ONLY
        } else {
            VoiceProcessingMode.AUTOMATIC
        }
        val nextTier = when {
            engine.usesCloudAudio || nextProcessing == VoiceProcessingMode.BEST_QUALITY -> VoiceEngineTierPreference.CLOUD
            prefs.voiceEngineTier == VoiceEngineTierPreference.CLOUD -> VoiceEngineTierPreference.AUTO
            else -> prefs.voiceEngineTier
        }
        return prefs.copy(
            voiceEngine = engine,
            sttPipelineMode = nextPipeline,
            voiceProcessingMode = nextProcessing,
            voiceEngineTier = nextTier
        )
    }
}
