// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode

/**
 * The four clear, free-tier-oriented dictation setups:
 * 1) Standard without AI (pure offline Sherpa-ONNX + instant rule cleanup)
 * 2) Pure Local AI (100% offline: local STT + local GGUF LLM or native Audio-LLM)
 * 3) Cloud AI Free Tier (Groq Whisper Turbo or Google AI Studio free tier + offline fallback)
 * 4) Hybrid Local + Cloud Free Tier (local STT keeps audio on-device + free-tier cloud text cleanup)
 */
enum class DictationSetupProfile {
    NO_AI_STANDARD,
    PURE_LOCAL_AI,
    CLOUD_FREE_TIER,
    HYBRID_LOCAL_CLOUD
}

data class DictationSetupRecommendation(
    val recommendedProfile: DictationSetupProfile,
    val recommendedLocalStt: LocalModelSpec,
    val recommendedLocalLlm: LocalModelSpec,
    val recommendedAudioLlm: LocalModelSpec?,
    val recommendedCloudProvider: AiProviderType,
    val summaryDe: String,
    val summaryEn: String
)

/**
 * Pure, device-aware advisor for choosing and applying one of the 4 dictation profiles
 * (Standard without AI, Pure Local AI, Cloud Free Tier, Hybrid Local + Cloud) based on
 * RAM, active language, multilingual setting, and available free-tier API keys.
 */
object DictationSetupAdvisor {

    fun recommendedLocalStt(
        locale: String,
        multilingual: Boolean,
        totalRamGb: Int
    ): LocalModelSpec {
        val base = KeyboardLocales.baseLang(locale)
        if (totalRamGb <= 2) {
            return if (base == "de") {
                LocalModelCatalog.findById("sherpa-streaming-zipformer-de")
                    ?: LocalModelCatalog.recommendedWhisper()
            } else {
                LocalModelCatalog.findById("whisper-tiny-q5_1")
                    ?: LocalModelCatalog.recommendedWhisper()
            }
        }
        if (multilingual) {
            return when {
                totalRamGb >= 6 ->
                    LocalModelCatalog.findById("sherpa-parakeet-ultra-0.6b-int8")
                        ?: LocalModelCatalog.recommendedForLocale(locale, true)
                base in setOf("de", "en", "fr", "es") ->
                    LocalModelCatalog.findById("sherpa-canary-180m-flash-int8")
                        ?: LocalModelCatalog.recommendedWhisper()
                else -> LocalModelCatalog.recommendedWhisper()
            }
        }
        return when {
            base == "de" -> LocalModelCatalog.findById("sherpa-fastconformer-de-pc-int8")
                ?: LocalModelCatalog.recommendedSherpa()
            base == "en" && totalRamGb >= 6 ->
                LocalModelCatalog.findById("sherpa-parakeet-v2-en-int8")
                    ?: LocalModelCatalog.recommendedForLocale(locale, false)
            base in setOf("en", "fr", "es") ->
                LocalModelCatalog.findById("sherpa-canary-180m-flash-int8")
                    ?: LocalModelCatalog.recommendedSherpa()
            totalRamGb >= 6 -> LocalModelCatalog.recommendedForLocale(locale, false)
            else -> LocalModelCatalog.recommendedWhisper()
        }
    }

    fun recommendedLocalLlm(totalRamGb: Int): LocalModelSpec = when {
        totalRamGb >= 6 ->
            LocalModelCatalog.findById("llm-qwen3.5-2b-q4km") ?: LocalModelCatalog.recommendedLlm()
        totalRamGb >= 4 ->
            LocalModelCatalog.findById("llm-lfm2.5-1.2b-q4km") ?: LocalModelCatalog.recommendedLlm()
        else ->
            LocalModelCatalog.findById("llm-qwen3.5-0.8b-q4km") ?: LocalModelCatalog.recommendedLlm()
    }

    fun recommendedAudioLlm(totalRamGb: Int): LocalModelSpec? = when {
        totalRamGb >= 8 -> LocalModelCatalog.findById("gemma-4-e4b-it-litertlm")
        totalRamGb >= 6 -> LocalModelCatalog.findById("gemma-4-e2b-it-litertlm")
        else -> null
    }

    fun preferredFreeCloudProvider(
        hasGroqKey: Boolean,
        hasGeminiKey: Boolean,
        hasOpenRouterKey: Boolean = false
    ): AiProviderType = when {
        hasGroqKey -> AiProviderType.GROQ_API
        hasGeminiKey -> AiProviderType.GEMINI_API
        hasOpenRouterKey -> AiProviderType.OPENROUTER_API
        else -> AiProviderType.GROQ_API
    }

    fun detectActiveProfile(prefs: TapwingPrefs): DictationSetupProfile {
        if (prefs.voiceEngine.usesCloudAudio) {
            return DictationSetupProfile.CLOUD_FREE_TIER
        }
        val usesCloudCleanup = prefs.voiceAiPolish &&
            prefs.cleanupProvider in WritingToolsEngine.CLOUD_PROVIDERS &&
            prefs.voiceEngineTier != VoiceEngineTierPreference.LOCAL_BASIC
        if (usesCloudCleanup) {
            return DictationSetupProfile.HYBRID_LOCAL_CLOUD
        }
        val usesLocalAi = prefs.voiceEngineTier == VoiceEngineTierPreference.LOCAL_AUDIO_LLM ||
            prefs.voiceEngineTier == VoiceEngineTierPreference.LOCAL_PLUS ||
            prefs.voiceEngineTier == VoiceEngineTierPreference.GEMINI_NANO ||
            (prefs.voiceAiPolish && (
                prefs.cleanupProvider == AiProviderType.LOCAL_LLM ||
                    prefs.cleanupProvider == AiProviderType.GEMINI_NANO
                ))
        return if (usesLocalAi && prefs.voiceEngineTier != VoiceEngineTierPreference.LOCAL_BASIC) {
            DictationSetupProfile.PURE_LOCAL_AI
        } else {
            DictationSetupProfile.NO_AI_STANDARD
        }
    }

    fun requiredConsentProviderFor(
        profile: DictationSetupProfile,
        preferredCloudProvider: AiProviderType
    ): AiProviderType? = when (profile) {
        DictationSetupProfile.NO_AI_STANDARD,
        DictationSetupProfile.PURE_LOCAL_AI -> null
        DictationSetupProfile.CLOUD_FREE_TIER ->
            if (preferredCloudProvider == AiProviderType.GEMINI_API) {
                AiProviderType.GEMINI_API
            } else {
                AiProviderType.GROQ_API
            }
        DictationSetupProfile.HYBRID_LOCAL_CLOUD ->
            if (preferredCloudProvider in WritingToolsEngine.CLOUD_PROVIDERS) {
                preferredCloudProvider
            } else {
                AiProviderType.GROQ_API
            }
    }

    fun recommend(
        totalRamGb: Int,
        locale: String,
        multilingual: Boolean,
        hasGroqKey: Boolean,
        hasGeminiKey: Boolean,
        hasOpenRouterKey: Boolean = false,
        hasInstalledLocalLlm: Boolean = false,
        hasInstalledAudioLlm: Boolean = false
    ): DictationSetupRecommendation {
        val stt = recommendedLocalStt(locale, multilingual, totalRamGb)
        val llm = recommendedLocalLlm(totalRamGb)
        val audioLlm = recommendedAudioLlm(totalRamGb)
        val cloudProv = preferredFreeCloudProvider(hasGroqKey, hasGeminiKey, hasOpenRouterKey)
        val hasAnyFreeCloudKey = hasGroqKey || hasGeminiKey || hasOpenRouterKey

        val profile = when {
            hasAnyFreeCloudKey -> DictationSetupProfile.HYBRID_LOCAL_CLOUD
            hasInstalledAudioLlm || hasInstalledLocalLlm || totalRamGb >= 4 -> DictationSetupProfile.PURE_LOCAL_AI
            else -> DictationSetupProfile.NO_AI_STANDARD
        }

        val sttShort = stt.displayName.substringBefore(" (")
        val llmShort = llm.shortEngineLabel
        val cloudNameDe = when (cloudProv) {
            AiProviderType.GEMINI_API -> "Google AI Studio (Free Tier)"
            AiProviderType.OPENROUTER_API -> "OpenRouter (:free)"
            else -> "Groq (Free Tier)"
        }
        val cloudNameEn = when (cloudProv) {
            AiProviderType.GEMINI_API -> "Google AI Studio (Free Tier)"
            AiProviderType.OPENROUTER_API -> "OpenRouter (:free)"
            else -> "Groq (Free Tier)"
        }

        val summaryDe = when (profile) {
            DictationSetupProfile.HYBRID_LOCAL_CLOUD ->
                "Empfohlen (${totalRamGb} GB RAM): $sttShort lokal für Audio + $cloudNameDe für kostenlose KI-Bereinigung (mit Offline-Schutz)."
            DictationSetupProfile.PURE_LOCAL_AI ->
                if (audioLlm != null) {
                    "Empfohlen (${totalRamGb} GB RAM): $sttShort + $llmShort (oder ${audioLlm.shortEngineLabel} Audio-LLM) – 100 % offline & kostenlos."
                } else {
                    "Empfohlen (${totalRamGb} GB RAM): $sttShort + $llmShort – 100 % offline & kostenlos ohne API-Schlüssel."
                }
            DictationSetupProfile.NO_AI_STANDARD ->
                "Empfohlen (${totalRamGb} GB RAM): $sttShort + schnelle Offline-Regeln – minimaler RAM- & Akkuverbrauch."
            DictationSetupProfile.CLOUD_FREE_TIER ->
                "Empfohlen: $cloudNameDe für Diktat & Bereinigung mit $sttShort als Offline-Schutz."
        }
        val summaryEn = when (profile) {
            DictationSetupProfile.HYBRID_LOCAL_CLOUD ->
                "Recommended (${totalRamGb} GB RAM): $sttShort locally for private audio + $cloudNameEn for free AI cleanup with offline fallback."
            DictationSetupProfile.PURE_LOCAL_AI ->
                if (audioLlm != null) {
                    "Recommended (${totalRamGb} GB RAM): $sttShort + $llmShort (or ${audioLlm.shortEngineLabel} Audio-LLM) — 100% offline & free."
                } else {
                    "Recommended (${totalRamGb} GB RAM): $sttShort + $llmShort — 100% offline & free with no API key."
                }
            DictationSetupProfile.NO_AI_STANDARD ->
                "Recommended (${totalRamGb} GB RAM): $sttShort + instant offline rules — minimal RAM & battery usage."
            DictationSetupProfile.CLOUD_FREE_TIER ->
                "Recommended: $cloudNameEn for dictation & cleanup with $sttShort as offline fallback."
        }

        return DictationSetupRecommendation(
            recommendedProfile = profile,
            recommendedLocalStt = stt,
            recommendedLocalLlm = llm,
            recommendedAudioLlm = audioLlm,
            recommendedCloudProvider = cloudProv,
            summaryDe = summaryDe,
            summaryEn = summaryEn
        )
    }

    /**
     * Produces updated [TapwingPrefs] for one of the 4 dictation profiles while preserving
     * installed offline fallback safety and free-tier defaults.
     */
    fun applyProfile(
        prefs: TapwingPrefs,
        profile: DictationSetupProfile,
        totalRamGb: Int,
        preferredCloudProvider: AiProviderType,
        hasInstalledLocalLlm: Boolean = false,
        hasInstalledAudioLlm: Boolean = false
    ): TapwingPrefs {
        val stt = recommendedLocalStt(prefs.activeLocale, prefs.voiceMultilingualCodeSwitching, totalRamGb)
        val llm = recommendedLocalLlm(totalRamGb)
        val audioLlm = recommendedAudioLlm(totalRamGb)

        return when (profile) {
            DictationSetupProfile.NO_AI_STANDARD -> prefs.copy(
                voiceTwoPassPipelineEnabled = true,
                voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
                sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_BASIC,
                voiceAiPolish = false,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                cleanupModel = "",
                cleanupFallbackProvider = AiProviderType.LOCAL_RULES,
                cleanupFallbackModel = "",
                selectedWhisperModelId = prefs.selectedWhisperModelId.ifBlank { stt.id }
            )
            DictationSetupProfile.PURE_LOCAL_AI -> {
                val tier = if (hasInstalledAudioLlm && audioLlm != null) {
                    VoiceEngineTierPreference.LOCAL_AUDIO_LLM
                } else {
                    VoiceEngineTierPreference.LOCAL_PLUS
                }
                prefs.copy(
                    voiceTwoPassPipelineEnabled = true,
                    voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
                    sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
                    voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                    voiceEngineTier = tier,
                    voiceAiPolish = true,
                    cleanupProvider = AiProviderType.LOCAL_LLM,
                    cleanupModel = llm.id,
                    cleanupFallbackProvider = AiProviderType.LOCAL_RULES,
                    cleanupFallbackModel = "",
                    selectedWhisperModelId = prefs.selectedWhisperModelId.ifBlank { stt.id },
                    selectedLlmModelId = prefs.selectedLlmModelId.ifBlank { llm.id },
                    selectedAudioLlmModelId = audioLlm?.id ?: prefs.selectedAudioLlmModelId
                )
            }
            DictationSetupProfile.CLOUD_FREE_TIER -> {
                val cloudAudioProvider = if (preferredCloudProvider == AiProviderType.GEMINI_API) {
                    AiProviderType.GEMINI_API
                } else {
                    AiProviderType.GROQ_API
                }
                val fallbackCleanup = if (hasInstalledLocalLlm) AiProviderType.LOCAL_LLM else AiProviderType.LOCAL_RULES
                val nextPipeline = if (prefs.sttPipelineMode == SttPipelineMode.LOCAL_ONLY) {
                    SttPipelineMode.TURBO_FREE_CASCADE
                } else {
                    prefs.sttPipelineMode
                }
                prefs.copy(
                    voiceTwoPassPipelineEnabled = true,
                    voiceProcessingMode = VoiceProcessingMode.BEST_QUALITY,
                    sttPipelineMode = nextPipeline,
                    voiceEngine = VoiceEngineMode.CLOUD,
                    voiceEngineTier = VoiceEngineTierPreference.CLOUD,
                    dictationProvider = cloudAudioProvider,
                    dictationModel = AiModelCatalog.defaultAudioModelFor(cloudAudioProvider),
                    dictationFallbackProvider = AiProviderType.LOCAL_RULES,
                    dictationFallbackModel = "",
                    voiceAiPolish = true,
                    cleanupProvider = cloudAudioProvider,
                    cleanupModel = AiModelCatalog.defaultTextModelFor(cloudAudioProvider),
                    cleanupFallbackProvider = fallbackCleanup,
                    cleanupFallbackModel = if (fallbackCleanup == AiProviderType.LOCAL_LLM) llm.id else "",
                    selectedWhisperModelId = prefs.selectedWhisperModelId.ifBlank { stt.id }
                )
            }
            DictationSetupProfile.HYBRID_LOCAL_CLOUD -> {
                val cloudCleanupProvider = if (preferredCloudProvider in WritingToolsEngine.CLOUD_PROVIDERS) {
                    preferredCloudProvider
                } else {
                    AiProviderType.GROQ_API
                }
                val fallbackCleanup = if (hasInstalledLocalLlm) AiProviderType.LOCAL_LLM else AiProviderType.LOCAL_RULES
                prefs.copy(
                    voiceTwoPassPipelineEnabled = true,
                    voiceProcessingMode = VoiceProcessingMode.AUTOMATIC,
                    sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
                    voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                    voiceEngineTier = VoiceEngineTierPreference.AUTO,
                    voiceAiPolish = true,
                    cleanupProvider = cloudCleanupProvider,
                    cleanupModel = AiModelCatalog.defaultTextModelFor(cloudCleanupProvider),
                    cleanupFallbackProvider = fallbackCleanup,
                    cleanupFallbackModel = if (fallbackCleanup == AiProviderType.LOCAL_LLM) llm.id else "",
                    selectedWhisperModelId = prefs.selectedWhisperModelId.ifBlank { stt.id }
                )
            }
        }
    }
}
