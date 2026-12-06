// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.tapwing.keyboard.data.AiProviderType

data class AiModelPreset(
    val id: String,
    val label: String,
    val isFreeTier: Boolean,
    val supportsAudio: Boolean,
    val supportsText: Boolean,
    val noteDe: String,
    val noteEn: String
)

/**
 * Curated catalog of verified free-tier & low-latency models per provider,
 * while always allowing users to type any custom model ID.
 */
object AiModelCatalog {

    val allModels: Map<AiProviderType, List<AiModelPreset>> = mapOf(
        AiProviderType.GEMINI_API to listOf(
            AiModelPreset(
                id = "gemini-3.5-transcribe",
                label = "Gemini 3.5 Transcribe",
                isFreeTier = true,
                supportsAudio = true,
                supportsText = false,
                noteDe = "Free Tier · spezialisiertes Diktatmodell mit eigenem Vokabular",
                noteEn = "Free tier · dedicated transcription model with custom vocabulary"
            ),
            AiModelPreset(
                id = "gemini-3.8-flash",
                label = "Gemini 3.8 Flash",
                isFreeTier = true,
                supportsAudio = true,
                supportsText = true,
                noteDe = "Bestes Free-Tier-Modell (Qualität & Tempo)",
                noteEn = "Best Free-Tier model (quality & speed)"
            ),
            AiModelPreset(
                id = "gemini-3.5-flash-lite",
                label = "Gemini 3.5 Flash-Lite",
                isFreeTier = true,
                supportsAudio = true,
                supportsText = true,
                noteDe = "Free Tier · extrem schnell für Diktat & Bereinigung",
                noteEn = "Free tier · ultra-fast for dictation & cleanup"
            ),
            AiModelPreset(
                id = "gemma-4",
                label = "Gemma 4",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Free Tier · Open Weights von Google",
                noteEn = "Free tier · open-weight Google model"
            )
        ),
        AiProviderType.GROQ_API to listOf(
            AiModelPreset(
                id = "whisper-large-v3-turbo",
                label = "Whisper Large v3 Turbo",
                isFreeTier = true,
                supportsAudio = true,
                supportsText = false,
                noteDe = "Free Tier · bestes schnelles Diktat (~0,2 s)",
                noteEn = "Free tier · best fast dictation (~0.2s)"
            ),
            AiModelPreset(
                id = "whisper-large-v3",
                label = "Whisper Large v3",
                isFreeTier = true,
                supportsAudio = true,
                supportsText = false,
                noteDe = "Free Tier · maximale Erkennungsgenauigkeit",
                noteEn = "Free tier · maximum speech accuracy"
            ),
            AiModelPreset(
                id = "llama-3.1-8b-instant",
                label = "Llama 3.1 8B Instant",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Free Tier · sofortige Bereinigung",
                noteEn = "Free tier · instant cleanup"
            ),
            AiModelPreset(
                id = "llama-3.3-70b-versatile",
                label = "Llama 3.3 70B Versatile",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Free Tier · beste Textqualität auf Groq",
                noteEn = "Free tier · best writing quality on Groq"
            ),
            AiModelPreset(
                id = "openai/gpt-oss-120b",
                label = "GPT-OSS 120B",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Free Tier · Open-Weight Flagship (~500 tok/s)",
                noteEn = "Free tier · open-weight flagship (~500 tok/s)"
            ),
            AiModelPreset(
                id = "openai/gpt-oss-20b",
                label = "GPT-OSS 20B",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Free Tier · extrem schnell (~1000 tok/s)",
                noteEn = "Free tier · ultra-fast (~1000 tok/s)"
            ),
            AiModelPreset(
                id = "qwen/qwen3.8-27b",
                label = "Qwen 3.8 27B",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Free Tier · stark bei Deutsch & Mehrsprachigkeit",
                noteEn = "Free tier · strong multilingual & German"
            )
        ),
        AiProviderType.OPENROUTER_API to listOf(
            AiModelPreset(
                id = "openrouter/free",
                label = "OpenRouter Free Router",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Kostenlos · wählt automatisch ein aktives :free-Modell",
                noteEn = "Free tier · auto-routes to an active :free model"
            ),
            AiModelPreset(
                id = "google/gemma-4-31b-it:free",
                label = "Gemma 4 31B (:free)",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Kostenlos · stark auf Deutsch & Englisch",
                noteEn = "Free tier · strong German & English"
            ),
            AiModelPreset(
                id = "google/gemma-4-26b-a4b-it:free",
                label = "Gemma 4 26B A4B (:free)",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Kostenlos · schnell & kompakt",
                noteEn = "Free tier · fast & compact"
            ),
            AiModelPreset(
                id = "nvidia/nemotron-3.5-lightning:free",
                label = "Nemotron 3.5 Lightning (:free)",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Kostenlos · extrem niedrige Latenz",
                noteEn = "Free tier · ultra-low latency"
            ),
            AiModelPreset(
                id = "nvidia/nemotron-3-ultra-550b-a55b:free",
                label = "Nemotron 3 Ultra (:free)",
                isFreeTier = true,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Kostenlos · großes Open-Weight-Modell",
                noteEn = "Free tier · large open-weight model"
            )
        ),
        AiProviderType.XAI_API to listOf(
            AiModelPreset(
                id = "grok-4.20",
                label = "Grok 4.20",
                isFreeTier = false,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Schnell & präzise bei xAI",
                noteEn = "Fast & accurate xAI model"
            ),
            AiModelPreset(
                id = "grok-4.7",
                label = "Grok 4.7",
                isFreeTier = false,
                supportsAudio = false,
                supportsText = true,
                noteDe = "xAI Flagship-Schreibmodell",
                noteEn = "xAI flagship writing model"
            )
        ),
        AiProviderType.OPENAI_COMPATIBLE to listOf(
            AiModelPreset(
                id = "gpt-transcribe",
                label = "GPT Transcribe",
                isFreeTier = false,
                supportsAudio = true,
                supportsText = false,
                noteDe = "OpenAI Audio-Transkription (/v1/audio/transcriptions)",
                noteEn = "OpenAI audio transcription (/v1/audio/transcriptions)"
            ),
            AiModelPreset(
                id = "gpt-5.4-mini",
                label = "GPT-5.4 Mini",
                isFreeTier = false,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Schnelles, aktuelles OpenAI-Schreibmodell",
                noteEn = "Fast current OpenAI writing model"
            ),
            AiModelPreset(
                id = "gpt-5.4-nano",
                label = "GPT-5.4 Nano",
                isFreeTier = false,
                supportsAudio = false,
                supportsText = true,
                noteDe = "Ultra-schnell & besonders sparsam",
                noteEn = "Ultra-fast & ultra-low cost"
            )
        )
    )

    /**
     * Retired, shut-down, or scheduled-deprecation model IDs that must not appear in [allModels]
     * or defaults and are automatically migrated to the provider's current default on startup.
     */
    val KNOWN_DEPRECATED_MODEL_IDS: Set<String> = setOf(
        // OpenAI retired / scheduled deprecations
        "gpt-4.1-nano",
        "gpt-4.1-mini",
        "gpt-4.1",
        "gpt-4o-mini",
        "gpt-4o",
        "whisper-1",
        "gpt-4o-mini-transcribe",
        "gpt-4o-transcribe",
        // Gemini deprecated
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.5-pro",
        "gemini-3.7-flash",
        // xAI retired
        "grok-3-mini",
        "grok-3",
        "grok-2-latest",
        "grok-2",
        "grok-2-1212",
        "grok-4.1-fast",
        // Groq deprecated
        "distil-whisper-large-v3-en",
        "llama3-70b-8192",
        "llama3-8b-8192",
        "qwen/qwen3-32b",
        "qwen/qwen3.6-27b",
        // OpenRouter rotated :free slugs
        "meta-llama/llama-3.3-70b-instruct:free",
        "google/gemma-3-27b-it:free",
        "qwen/qwen3-32b:free",
        "deepseek/deepseek-r1:free"
    )

    private val DEPRECATED_AUDIO_MODEL_IDS: Set<String> = setOf(
        "whisper-1",
        "gpt-4o-mini-transcribe",
        "gpt-4o-transcribe",
        "distil-whisper-large-v3-en"
    )

    fun textModelsFor(provider: AiProviderType): List<AiModelPreset> =
        allModels[provider].orEmpty().filter { it.supportsText }

    fun audioModelsFor(provider: AiProviderType): List<AiModelPreset> =
        allModels[provider].orEmpty().filter { it.supportsAudio }

    fun defaultTextModelFor(provider: AiProviderType): String = when (provider) {
        AiProviderType.GEMINI_API -> "gemini-3.8-flash"
        AiProviderType.GROQ_API -> "llama-3.3-70b-versatile"
        AiProviderType.OPENROUTER_API -> "openrouter/free"
        AiProviderType.XAI_API -> "grok-4.20"
        AiProviderType.OPENAI_COMPATIBLE -> "gpt-5.4-mini"
        AiProviderType.LOCAL_LLM -> LocalModelCatalog.recommendedLlm().id
        AiProviderType.GEMINI_NANO, AiProviderType.LOCAL_RULES -> ""
    }

    fun defaultAudioModelFor(provider: AiProviderType): String = when (provider) {
        AiProviderType.GEMINI_API -> "gemini-3.5-transcribe"
        AiProviderType.GROQ_API -> "whisper-large-v3-turbo"
        AiProviderType.OPENAI_COMPATIBLE -> "gpt-transcribe"
        else -> ""
    }

    fun isDeprecatedModelId(modelId: String): Boolean =
        modelId.trim().lowercase(java.util.Locale.ROOT) in KNOWN_DEPRECATED_MODEL_IDS

    /**
     * Migrates known retired/deprecated model IDs to the current default model for [provider]
     * (or the provider inferred from the deprecated ID when [provider] is local/unassigned),
     * while leaving blank or user-entered custom model IDs untouched.
     */
    fun migrateDeprecatedModelId(
        provider: AiProviderType,
        modelId: String,
        isAudio: Boolean
    ): String {
        val trimmed = modelId.trim()
        if (trimmed.isEmpty()) return modelId
        val lower = trimmed.lowercase(java.util.Locale.ROOT)
        if (lower !in KNOWN_DEPRECATED_MODEL_IDS) return modelId

        val targetProvider = when (provider) {
            AiProviderType.GEMINI_API,
            AiProviderType.GROQ_API,
            AiProviderType.OPENROUTER_API,
            AiProviderType.XAI_API,
            AiProviderType.OPENAI_COMPATIBLE -> provider
            AiProviderType.LOCAL_RULES,
            AiProviderType.LOCAL_LLM,
            AiProviderType.GEMINI_NANO -> inferProviderForDeprecatedId(lower)
        }
        return if (isAudio || lower in DEPRECATED_AUDIO_MODEL_IDS) {
            defaultAudioModelFor(targetProvider)
        } else {
            defaultTextModelFor(targetProvider)
        }
    }

    private fun inferProviderForDeprecatedId(lowerModelId: String): AiProviderType = when {
        lowerModelId.startsWith("gemini-") -> AiProviderType.GEMINI_API
        lowerModelId.startsWith("grok-") -> AiProviderType.XAI_API
        lowerModelId.endsWith(":free") -> AiProviderType.OPENROUTER_API
        lowerModelId.startsWith("distil-whisper") ||
            lowerModelId.startsWith("llama3-") ||
            lowerModelId.startsWith("qwen/") -> AiProviderType.GROQ_API
        else -> AiProviderType.OPENAI_COMPATIBLE
    }

    fun displayName(provider: AiProviderType, de: Boolean): String = when (provider) {
        AiProviderType.LOCAL_RULES -> if (de) "On-Device Regeln (Offline)" else "On-Device Rules (Offline)"
        AiProviderType.LOCAL_LLM -> if (de) "Lokales KI-Modell (Offline)" else "Local AI Model (Offline)"
        AiProviderType.GEMINI_NANO -> "Gemini Nano (AICore)"
        AiProviderType.GEMINI_API -> "Google Gemini"
        AiProviderType.GROQ_API -> "Groq (LPU)"
        AiProviderType.OPENROUTER_API -> "OpenRouter"
        AiProviderType.XAI_API -> "xAI Grok"
        AiProviderType.OPENAI_COMPATIBLE -> if (de) "OpenAI / Eigener Endpunkt" else "OpenAI / Custom"
    }

    fun modelsUrl(provider: AiProviderType): String? = when (provider) {
        AiProviderType.GEMINI_API -> "https://ai.google.dev/gemini-api/docs/models"
        AiProviderType.GROQ_API -> "https://console.groq.com/docs/models"
        AiProviderType.OPENROUTER_API -> "https://openrouter.ai/models"
        AiProviderType.XAI_API -> "https://docs.x.ai/developers/models"
        AiProviderType.OPENAI_COMPATIBLE -> "https://developers.openai.com/api/docs/models"
        AiProviderType.GEMINI_NANO -> "https://developer.android.com/ai/gemini-nano"
        AiProviderType.LOCAL_LLM, AiProviderType.LOCAL_RULES -> null
    }

    fun signupUrl(provider: AiProviderType): String = when (provider) {
        AiProviderType.GEMINI_API -> "https://aistudio.google.com/apikey"
        AiProviderType.GROQ_API -> "https://console.groq.com/keys"
        AiProviderType.OPENROUTER_API -> "https://openrouter.ai/keys"
        AiProviderType.XAI_API -> "https://console.x.ai"
        AiProviderType.OPENAI_COMPATIBLE -> "https://platform.openai.com/api-keys"
        else -> ""
    }

    fun freeTierSummary(provider: AiProviderType, de: Boolean): String = when (provider) {
        AiProviderType.GEMINI_API -> if (de) {
            "Kostenlos ohne Kreditkarte (gemini-3.8-flash, gemini-3.5-flash-lite, gemma-4)."
        } else {
            "Free tier without credit card (gemini-3.8-flash, gemini-3.5-flash-lite, gemma-4)."
        }
        AiProviderType.GROQ_API -> if (de) {
            "Großzügiger Free Account ohne Karte: Whisper Turbo + Llama 3.3 70B + GPT-OSS 120B."
        } else {
            "Generous free tier without card: Whisper Turbo + Llama 3.3 70B + GPT-OSS 120B."
        }
        AiProviderType.OPENROUTER_API -> if (de) {
            "Viele :free-Modelle (OpenRouter Free Router, Gemma 4, Nemotron) kostenlos nutzbar."
        } else {
            "Many :free models (OpenRouter Free Router, Gemma 4, Nemotron) at $0."
        }
        AiProviderType.XAI_API -> if (de) {
            "xAI Grok API (grok-4.20, grok-4.7) über console.x.ai."
        } else {
            "xAI Grok API (grok-4.20, grok-4.7) via console.x.ai."
        }
        AiProviderType.OPENAI_COMPATIBLE -> if (de) {
            "OpenAI oder beliebiger OpenAI-kompatibler Server (Ollama, Together, Mistral, LM Studio)."
        } else {
            "OpenAI or any OpenAI-compatible endpoint (Ollama, Together, Mistral, LM Studio)."
        }
        else -> ""
    }
}
