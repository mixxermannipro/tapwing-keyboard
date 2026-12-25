// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.content.Context
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.SnippetPlaceholderResolver
import com.tapwing.keyboard.stt.FailoverRouter
import com.tapwing.keyboard.stt.VoiceSnippet
import com.tapwing.keyboard.stt.VoiceSnippetFastPath
import com.tapwing.keyboard.voice.DictationFidelityGuard
import com.tapwing.keyboard.voice.DictationFieldCategory
import kotlinx.coroutines.withTimeoutOrNull

data class WritingToolsOutput(
    val rewrittenText: String,
    val badge: String,
    val fallbackNote: String? = null,
    val usedProvider: AiProviderType = AiProviderType.LOCAL_RULES
)

class WritingToolsEngine(
    private val secureKeyStorage: SecureKeyStorage,
    private val dictionaryStoreProvider: () -> AdaptiveDictionaryStore? = { null },
    private val modelManager: LocalModelManager? = null,
    appContext: Context? = null,
    private val isolatedAiClient: IsolatedAiClient? = null
) {
    private val appContext: Context? = appContext?.applicationContext

    constructor(
        secureKeyStorage: SecureKeyStorage,
        dictionaryStore: AdaptiveDictionaryStore?,
        modelManager: LocalModelManager? = null,
        appContext: Context? = null,
        isolatedAiClient: IsolatedAiClient? = null
    ) : this(
        secureKeyStorage = secureKeyStorage,
        dictionaryStoreProvider = { dictionaryStore },
        modelManager = modelManager,
        appContext = appContext,
        isolatedAiClient = isolatedAiClient
    )

    private val currentDictionaryStore: AdaptiveDictionaryStore?
        get() = dictionaryStoreProvider()

    suspend fun runAction(
        sourceText: String,
        action: WritingAction,
        prefs: TapwingPrefs,
        appPackage: String? = null,
        onProviderAttempt: ((AiProviderType) -> Unit)? = null
    ): WritingToolsOutput {
        val locale = prefs.activeLocale
        if (sourceText.isBlank()) {
            return WritingToolsOutput("", "On-Device")
        }

        onProviderAttempt?.invoke(prefs.aiProvider)
        val primary = tryProvider(
            sourceText = sourceText,
            action = action,
            locale = locale,
            provider = prefs.aiProvider,
            model = prefs.aiModel,
            prefs = prefs,
            appPackage = appPackage
        )
        if (primary is ProviderAttempt.Success) {
            return primary.output
        }

        val fallback = if (prefs.aiFallbackProvider != AiProviderType.LOCAL_RULES &&
            (prefs.aiFallbackProvider != prefs.aiProvider || prefs.aiFallbackModel != prefs.aiModel)
        ) {
            onProviderAttempt?.invoke(prefs.aiFallbackProvider)
            tryProvider(
                sourceText = sourceText,
                action = action,
                locale = locale,
                provider = prefs.aiFallbackProvider,
                model = prefs.aiFallbackModel,
                prefs = prefs,
                appPackage = appPackage
            )
        } else null

        if (fallback is ProviderAttempt.Success) {
            return fallback.output.copy(
                fallbackNote = (primary as? ProviderAttempt.Failure)?.reason
            )
        }

        onProviderAttempt?.invoke(AiProviderType.LOCAL_RULES)
        if (action == WritingAction.TRANSLATE) {
            val de = KeyboardLocales.baseLang(locale) == "de"
            val reason = (primary as? ProviderAttempt.Failure)?.reason
                ?: (fallback as? ProviderAttempt.Failure)?.reason
                ?: if (de) {
                    "Übersetzung erfordert lokales KI-Modell oder Cloud-Schreibhilfe"
                } else {
                    "Translation requires a local LLM or cloud writing aid"
                }
            return WritingToolsOutput(
                rewrittenText = "",
                badge = "On-Device",
                fallbackNote = reason,
                usedProvider = AiProviderType.LOCAL_RULES
            )
        }

        val local = LocalWritingAssistant.transform(sourceText, action, locale, currentDictionaryStore)
        val reason = (primary as? ProviderAttempt.Failure)?.reason
            ?: (fallback as? ProviderAttempt.Failure)?.reason
        return WritingToolsOutput(
            rewrittenText = local,
            badge = if (reason != null) "On-Device (Fallback)" else "On-Device",
            fallbackNote = reason,
            usedProvider = AiProviderType.LOCAL_RULES
        )
    }

    /**
     * Cleans up voice dictation text using the configured Cleanup provider + optional Fallback provider:
     * 1) Smart-Bypass for ultra-short clean utterances (< 1 ms local)
     * 2) Primary Cleanup backend (Local GGUF LLM / Gemini / Groq / OpenRouter / Grok / OpenAI / Gemini Nano)
     * 3) Configured Cleanup Fallback provider if primary fails or key/model is missing
     * 4) Instant offline rule-based NaturalVoiceCleaner fallback
     */
    suspend fun cleanupVoiceTranscript(
        rawTranscript: String,
        prefs: TapwingPrefs,
        ruleCleaned: String,
        appPackage: String? = null,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): WritingToolsOutput {
        if (rawTranscript.isBlank()) return WritingToolsOutput("", "On-Device")

        // Zero-LLM fast path: a spoken snippet trigger expands locally in
        // ~0 ms and never reaches a model (spec §2.4).
        currentDictionaryStore?.let { store ->
            val snippets = store.listSnippets().map { VoiceSnippet(it.trigger, it.body) }
            VoiceSnippetFastPath.match(rawTranscript, snippets)?.let { body ->
                val resolved = SnippetPlaceholderResolver.resolve(
                    template = body,
                    locale = prefs.activeLocale,
                    userName = prefs.snippetUserName,
                    userEmail = prefs.snippetUserEmail,
                    profile = prefs.personalProfile
                )
                if (resolved.isNotBlank()) {
                    return WritingToolsOutput(rewrittenText = resolved, badge = "Snippet")
                }
            }
        }

        val primaryProvider = prefs.cleanupProvider
        val primaryModel = prefs.cleanupModel.ifBlank { AiModelCatalog.defaultTextModelFor(primaryProvider) }

        if (!prefs.voiceAiPolish || shouldSkipCloudPolish(rawTranscript, ruleCleaned, prefs.dialectProfile, prefs.voiceMode)) {
            return WritingToolsOutput(
                rewrittenText = ruleCleaned,
                badge = "On-Device Rules"
            )
        }

        if (primaryProvider == AiProviderType.LOCAL_RULES &&
            prefs.cleanupFallbackProvider == AiProviderType.LOCAL_RULES
        ) {
            return WritingToolsOutput(
                rewrittenText = ruleCleaned,
                badge = "On-Device Rules"
            )
        }

        val personalVocabulary = readPersonalVocabulary(prefs, appPackage)

        if (primaryProvider != AiProviderType.LOCAL_RULES) {
            // Hard timeout for cloud attempts (3.5 s): on expiry we fall through
            // to the fallback provider / rules instead of blocking the commit.
            val primary = if (CloudProviderPolicy.isCloudProvider(primaryProvider)) {
                withTimeoutOrNull(FailoverRouter.DEFAULT_CLOUD_CLEANUP_TIMEOUT_MS) {
                    tryProvider(
                        sourceText = rawTranscript,
                        action = WritingAction.VOICE_CLEANUP,
                        locale = prefs.activeLocale,
                        provider = primaryProvider,
                        model = primaryModel,
                        prefs = prefs,
                        appPackage = appPackage,
                        fieldCategory = fieldCategory
                    )
                }
            } else {
                tryProvider(
                    sourceText = if (primaryProvider == AiProviderType.GEMINI_NANO) ruleCleaned.ifBlank { rawTranscript } else rawTranscript,
                    action = WritingAction.VOICE_CLEANUP,
                    locale = prefs.activeLocale,
                    provider = primaryProvider,
                    model = primaryModel,
                    prefs = prefs,
                    appPackage = appPackage,
                    fieldCategory = fieldCategory
                )
            }
            if (primary is ProviderAttempt.Success &&
                !looksOverTruncated(rawTranscript, primary.output.rewrittenText) &&
                !com.tapwing.keyboard.voice.PromptInjectionGuard.isSuspiciousOutput(rawTranscript, primary.output.rewrittenText) &&
                DictationFidelityGuard.isFaithfulForMode(rawTranscript, primary.output.rewrittenText, prefs.voiceMode, personalVocabulary)
            ) {
                return primary.output
            }
        }

        val fallbackProvider = prefs.cleanupFallbackProvider
        if (fallbackProvider != AiProviderType.LOCAL_RULES &&
            (fallbackProvider != primaryProvider || prefs.cleanupFallbackModel != primaryModel)
        ) {
            val fallbackModel = prefs.cleanupFallbackModel.ifBlank { AiModelCatalog.defaultTextModelFor(fallbackProvider) }
            val fallback = if (CloudProviderPolicy.isCloudProvider(fallbackProvider)) {
                withTimeoutOrNull(FailoverRouter.DEFAULT_CLOUD_CLEANUP_TIMEOUT_MS) {
                    tryProvider(
                        sourceText = rawTranscript,
                        action = WritingAction.VOICE_CLEANUP,
                        locale = prefs.activeLocale,
                        provider = fallbackProvider,
                        model = fallbackModel,
                        prefs = prefs,
                        appPackage = appPackage,
                        fieldCategory = fieldCategory
                    )
                }
            } else {
                tryProvider(
                    sourceText = if (fallbackProvider == AiProviderType.GEMINI_NANO) ruleCleaned.ifBlank { rawTranscript } else rawTranscript,
                    action = WritingAction.VOICE_CLEANUP,
                    locale = prefs.activeLocale,
                    provider = fallbackProvider,
                    model = fallbackModel,
                    prefs = prefs,
                    appPackage = appPackage,
                    fieldCategory = fieldCategory
                )
            }
            if (fallback is ProviderAttempt.Success &&
                !looksOverTruncated(rawTranscript, fallback.output.rewrittenText) &&
                !com.tapwing.keyboard.voice.PromptInjectionGuard.isSuspiciousOutput(rawTranscript, fallback.output.rewrittenText) &&
                DictationFidelityGuard.isFaithfulForMode(rawTranscript, fallback.output.rewrittenText, prefs.voiceMode, personalVocabulary)
            ) {
                return fallback.output
            }
        }

        return WritingToolsOutput(
            rewrittenText = ruleCleaned,
            badge = "On-Device Rules"
        )
    }

    private sealed interface ProviderAttempt {
        data class Success(val output: WritingToolsOutput) : ProviderAttempt
        data class Failure(val reason: String) : ProviderAttempt
    }

    private suspend fun tryProvider(
        sourceText: String,
        action: WritingAction,
        locale: String,
        provider: AiProviderType,
        model: String,
        prefs: TapwingPrefs,
        appPackage: String?,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): ProviderAttempt {
        if (provider == AiProviderType.LOCAL_RULES) {
            if (action == WritingAction.TRANSLATE) {
                val de = KeyboardLocales.baseLang(locale) == "de"
                return ProviderAttempt.Failure(
                    if (de) "Übersetzung erfordert lokales KI-Modell oder Cloud-Schreibhilfe"
                    else "Translation requires a local LLM or cloud writing aid"
                )
            }
            return ProviderAttempt.Success(
                WritingToolsOutput(
                    rewrittenText = LocalWritingAssistant.transform(sourceText, action, locale, currentDictionaryStore),
                    badge = "On-Device",
                    usedProvider = AiProviderType.LOCAL_RULES
                )
            )
        }

        val personalVocabulary = readPersonalVocabulary(prefs, appPackage)

        if (provider == AiProviderType.LOCAL_LLM) {
            val preferredLlmId = model.trim().takeIf { LocalModelCatalog.findById(it)?.kind?.isLlm == true }
                ?: prefs.selectedLlmModelId
            val installed = modelManager?.bestInstalledLlmModel(preferredLlmId)
            if (installed == null) {
                val msg = if (KeyboardLocales.baseLang(locale) == "de") {
                    "Kein lokales KI-Modell geladen – lade eins unter Schreibhilfe"
                } else {
                    "No local LLM downloaded – install one in Writing Aid"
                }
                return ProviderAttempt.Failure(msg)
            }
            val (spec, modelFile) = installed
            val res: Result<String> = runLocalLlm(
                sourceText = sourceText,
                action = action,
                locale = locale,
                spec = spec,
                modelFile = modelFile,
                prefs = prefs,
                personalVocabulary = personalVocabulary,
                fieldCategory = fieldCategory
            )
            return if (res.isSuccess) {
                ProviderAttempt.Success(
                    WritingToolsOutput(
                        rewrittenText = res.getOrThrow(),
                        badge = "Lokal · ${spec.shortEngineLabel}",
                        usedProvider = AiProviderType.LOCAL_LLM
                    )
                )
            } else {
                ProviderAttempt.Failure(
                    res.exceptionOrNull()?.localizedMessage
                        ?: if (KeyboardLocales.baseLang(locale) == "de") "Lokales LLM fehlgeschlagen" else "Local LLM failed"
                )
            }
        }

        if (provider == AiProviderType.GEMINI_NANO) {
            val ctx = appContext
            if (ctx != null) {
                if (action == WritingAction.VOICE_CLEANUP ||
                    action == WritingAction.BULLET_LIST ||
                    action == WritingAction.SUMMARIZE ||
                    action == WritingAction.CONCISE ||
                    action == WritingAction.PROFESSIONAL ||
                    action == WritingAction.CASUAL ||
                    action == WritingAction.REPHRASE
                ) {
                    val prompt = buildNanoPrompt(sourceText, action, locale, prefs, personalVocabulary, fieldCategory)
                    val promptRes = GeminiNanoClient.runPrompt(prompt)
                    if (promptRes.isSuccess) {
                        val cleaned = promptRes.getOrThrow().trim()
                        if (cleaned.isNotEmpty()) {
                            return ProviderAttempt.Success(
                                WritingToolsOutput(
                                    rewrittenText = cleaned,
                                    badge = "Gemini Nano Prompt (AICore)",
                                    usedProvider = AiProviderType.GEMINI_NANO
                                )
                            )
                        }
                    }
                }
                val nano = GeminiNanoClient.processText(ctx, sourceText, action, locale)
                if (nano.isSuccess) {
                    return ProviderAttempt.Success(
                        WritingToolsOutput(
                            rewrittenText = nano.getOrThrow(),
                            badge = "Gemini Nano (AICore)",
                            usedProvider = AiProviderType.GEMINI_NANO
                        )
                    )
                }
            }
            val msg = if (KeyboardLocales.baseLang(locale) == "de") {
                "Gemini Nano auf diesem Gerät nicht verfügbar"
            } else {
                "Gemini Nano unavailable on this device"
            }
            return ProviderAttempt.Failure(msg)
        }

        if (provider in CLOUD_PROVIDERS) {
            if (prefs.incognitoMode) {
                val msg = if (KeyboardLocales.baseLang(locale) == "de") {
                    "Cloud-KI im Inkognito-Modus deaktiviert"
                } else {
                    "Cloud AI disabled in incognito mode"
                }
                return ProviderAttempt.Failure(msg)
            }
            val consent = CloudProviderPolicy.consentOrNull(prefs.consentedCloudProviders, provider)
            if (consent == null) {
                val msg = if (KeyboardLocales.baseLang(locale) == "de") {
                    "Fehlende Cloud-Einwilligung für ${AiModelCatalog.displayName(provider, true)}"
                } else {
                    "Missing cloud consent for ${AiModelCatalog.displayName(provider, false)}"
                }
                return ProviderAttempt.Failure(msg)
            }
            val apiKey = secureKeyStorage.readKey(provider)
            if (apiKey.isBlank()) {
                val msg = if (KeyboardLocales.baseLang(locale) == "de") {
                    "Kein API-Key für ${AiModelCatalog.displayName(provider, true)}"
                } else {
                    "No API key for ${AiModelCatalog.displayName(provider, false)}"
                }
                return ProviderAttempt.Failure(msg)
            }
            val resolvedModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(provider) }
            return when (
                val res = CloudAiClient.rewrite(
                    text = sourceText,
                    action = action,
                    locale = locale,
                    provider = provider,
                    apiKey = apiKey,
                    model = resolvedModel,
                    customEndpoint = prefs.aiCustomEndpoint,
                    customCleanupPrompt = prefs.voiceCleanupPrompt,
                    useSystemLanguageForCleanup = prefs.voiceCleanupUseSystemLanguage,
                    customVocabulary = if (prefs.voiceCloudSendVocabulary) personalVocabulary else emptySet(),
                    autoBulletLists = prefs.voiceAutoBulletLists,
                    consent = consent,
                    dialectProfile = prefs.dialectProfile,
                    voiceMode = prefs.voiceMode,
                    fieldCategory = fieldCategory
                )
            ) {
                is CloudAiResult.Success -> ProviderAttempt.Success(
                    WritingToolsOutput(
                        rewrittenText = res.text,
                        badge = res.providerLabel,
                        usedProvider = provider
                    )
                )
                is CloudAiResult.Failure -> ProviderAttempt.Failure(res.message)
            }
        }

        return ProviderAttempt.Failure("Unsupported provider")
    }

    private fun readPersonalVocabulary(prefs: TapwingPrefs, appPackage: String?): Set<String> =
        if (prefs.incognitoMode) {
            emptySet()
        } else {
            currentDictionaryStore?.topVocabularyForVoice(appPackage = appPackage, limit = 25).orEmpty()
        }

    private suspend fun runLocalLlm(
        sourceText: String,
        action: WritingAction,
        locale: String,
        spec: LocalModelSpec,
        modelFile: java.io.File,
        prefs: TapwingPrefs,
        personalVocabulary: Set<String>,
        fieldCategory: DictationFieldCategory
    ): Result<String> {
        val client = isolatedAiClient
        if (client != null) {
            // Never fall back in-process when :ai dies or is unavailable so a 2+ GB GGUF
            // model cannot be loaded into TapwingInputMethodService and OOM-kill the IME.
            return when (
                val outcome = client.processText(
                    text = sourceText,
                    actionName = action.name,
                    locale = locale,
                    modelId = spec.id,
                    modelPath = modelFile.absolutePath,
                    customCleanupPrompt = prefs.voiceCleanupPrompt,
                    useSystemLanguageForCleanup = prefs.voiceCleanupUseSystemLanguage,
                    customVocabulary = personalVocabulary,
                    autoBulletLists = prefs.voiceAutoBulletLists,
                    dialectProfileName = prefs.dialectProfile.name,
                    voiceModeName = prefs.voiceMode.name,
                    fieldCategoryName = fieldCategory.name
                )
            ) {
                is IsolatedAiOutcome.Success -> Result.success(outcome.value)
                is IsolatedAiOutcome.Fallback -> {
                    val de = KeyboardLocales.baseLang(locale) == "de"
                    val msg = when (outcome.reason) {
                        IsolatedAiFallbackReason.PROCESS_DIED ->
                            if (de) "Lokaler KI-Prozess beendet – Fallback aktiv"
                            else "Isolated AI process stopped – using fallback"
                        IsolatedAiFallbackReason.SERVICE_UNAVAILABLE ->
                            if (de) "Lokaler KI-Prozess nicht verfügbar – Fallback aktiv"
                            else "Isolated AI process unavailable – using fallback"
                        IsolatedAiFallbackReason.REMOTE_ERROR,
                        IsolatedAiFallbackReason.INFERENCE_ERROR ->
                            outcome.detail.ifBlank {
                                if (de) "Lokales LLM fehlgeschlagen" else "Local LLM failed"
                            }
                    }
                    Result.failure(IllegalStateException(msg))
                }
            }
        }
        return LocalLlmEngine.processText(
            text = sourceText,
            action = action,
            locale = locale,
            spec = spec,
            modelFile = modelFile,
            customCleanupPrompt = prefs.voiceCleanupPrompt,
            useSystemLanguageForCleanup = prefs.voiceCleanupUseSystemLanguage,
            customVocabulary = personalVocabulary,
            autoBulletLists = prefs.voiceAutoBulletLists,
            dialectProfile = prefs.dialectProfile,
            voiceMode = prefs.voiceMode,
            fieldCategory = fieldCategory
        )
    }

    private fun buildNanoPrompt(
        sourceText: String,
        action: WritingAction,
        locale: String,
        prefs: TapwingPrefs,
        personalVocabulary: Set<String>,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): String {
        val sysPrompt = if (action == WritingAction.VOICE_CLEANUP) {
            CleanupPromptBuilder.resolveSystemPrompt(
                customPrompt = prefs.voiceCleanupPrompt,
                useSystemLanguage = prefs.voiceCleanupUseSystemLanguage,
                activeKeyboardLocale = locale,
                customVocabulary = personalVocabulary,
                autoBulletLists = prefs.voiceAutoBulletLists,
                dialectProfile = prefs.dialectProfile,
                mode = prefs.voiceMode,
                fieldCategory = fieldCategory
            )
        } else {
            CleanupPromptBuilder.buildWritingActionSystemPrompt(
                action = action,
                locale = locale,
                customCleanupPrompt = prefs.voiceCleanupPrompt,
                useSystemLanguageForCleanup = prefs.voiceCleanupUseSystemLanguage,
                customVocabulary = personalVocabulary,
                autoBulletLists = prefs.voiceAutoBulletLists
            )
        }
        val userPayload = com.tapwing.keyboard.voice.PromptInjectionGuard.wrapUserSpeech(sourceText)
        return "$sysPrompt\n\n$userPayload"
    }

    private fun looksOverTruncated(raw: String, cleaned: String): Boolean {
        val rawWords = raw.trim().split(WHITESPACE_REGEX).count { it.isNotBlank() }
        if (rawWords < 6) return false
        val lower = raw.lowercase()
        val hasShortenCmd = lower.contains("kürzer") || lower.contains("shorter") ||
            lower.contains("zusammenfass") || lower.contains("summarize")
        if (hasShortenCmd) return false
        val cleanWords = cleaned.trim().split(WHITESPACE_REGEX).count { it.isNotBlank() }
        return cleanWords * 100 < rawWords * 45
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("""\s+""")

        val CLOUD_PROVIDERS = setOf(
            AiProviderType.GROQ_API,
            AiProviderType.GEMINI_API,
            AiProviderType.OPENROUTER_API,
            AiProviderType.XAI_API,
            AiProviderType.OPENAI_COMPATIBLE
        )

        private val BYPASS_BLOCKING_CUES = setOf(
            "äh", "ähm", "öhm", "um", "uh", "erm", "nein", "warte", "meine",
            "besser", "eigentlich", "actually", "wait", "scratch", "bullet",
            "stichpunkt", "stichpunkte", "komma", "punkt", "fragezeichen",
            "einkaufsliste", "aufgaben", "liste", "todo", "to-do", "tasks",
            "erstens", "zweitens", "first", "second", "agenda", "checkliste"
        )

        /**
         * Avoids a network/LLM round-trip when a short 1-4 word phrase already needs no AI semantic rewrite.
         */
        fun shouldSkipCloudPolish(
            rawTranscript: String,
            ruleCleaned: String,
            dialectProfile: DialectProfile = DialectProfile.STANDARD,
            voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP
        ): Boolean {
            val trimmed = rawTranscript.trim()
            if (trimmed.isEmpty() || ruleCleaned.isBlank()) return true
            if (dialectProfile != DialectProfile.STANDARD) return false
            if (voiceMode == VoiceDictationMode.CONCISE) return false
            val words = trimmed.split(WHITESPACE_REGEX).filter { it.isNotBlank() }
            if (words.size > 4) return false
            return words.none { word ->
                word.lowercase().trim(',', '.', '!', '?', ':') in BYPASS_BLOCKING_CUES
            }
        }
    }
}
