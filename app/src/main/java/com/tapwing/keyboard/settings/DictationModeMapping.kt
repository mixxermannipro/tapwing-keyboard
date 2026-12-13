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
 * Consumer-facing simplification of the dictation settings (OpenWhispr-style):
 * three plain choices for speech recognition and three for the cleanup pass
 * that runs right after dictation.
 *
 * This is a pure mapping layer only. It writes the very same preference fields
 * the existing pipeline already reads (`voiceEngine`, `sttPipelineMode`,
 * `voiceProcessingMode`, `voiceEngineTier`, `cleanupProvider`/`cleanupModel`,
 * `voiceAiPolish`), so every existing route — Android speech, Sherpa/Whisper
 * local models (incl. Parakeet), cloud STT incl. direct-audio and BYOK
 * variants, Gemini Live, local/cloud cleanup — keeps working unchanged.
 * Cloud consent is handled by the UI layer before a cloud mode is applied;
 * the expert dropdowns in "Advanced" still expose the full legacy axes and
 * stay in sync because they read and write the same fields.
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
