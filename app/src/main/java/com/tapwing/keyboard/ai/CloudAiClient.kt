// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.voice.DictationFieldCategory
import com.tapwing.keyboard.voice.PromptInjectionGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

sealed interface CloudAiResult {
    data class Success(val text: String, val providerLabel: String) : CloudAiResult
    data class Failure(val message: String) : CloudAiResult
}

internal data class CloudPromptParts(
    val systemPrompt: String,
    val userPrompt: String
)

/**
 * Clean REST client for user-configured Gemini, Groq, OpenRouter, xAI Grok, and OpenAI-compatible endpoints.
 * API keys are transmitted strictly via request headers, never logged or embedded in URLs.
 */
object CloudAiClient {

    private const val TIMEOUT_MS = 20_000
    private const val FAST_CONNECT_TIMEOUT_MS = 5_000
    private const val FAST_READ_TIMEOUT_MS = 10_000
    const val GROQ_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
    const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
    const val XAI_ENDPOINT = "https://api.x.ai/api/v1/chat/completions"
    const val OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
    const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"
    const val OPENROUTER_REFERER = "https://github.com/mixxermannipro/tapwing-keyboard"

    private val MODEL_NAME_REGEX = Regex("""^[a-zA-Z0-9._-]+$""")
    private val WHITESPACE_REGEX = Regex("""\s+""")

    suspend fun rewrite(
        text: String,
        action: WritingAction,
        locale: String,
        provider: AiProviderType,
        apiKey: String,
        model: String,
        customEndpoint: String,
        customCleanupPrompt: String = "",
        useSystemLanguageForCleanup: Boolean = true,
        customVocabulary: Set<String> = emptySet(),
        autoBulletLists: Boolean = true,
        consent: CloudConsent? = null,
        dialectProfile: DialectProfile = DialectProfile.STANDARD,
        voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): CloudAiResult = withContext(Dispatchers.IO) {
        if (provider == AiProviderType.LOCAL_RULES ||
            provider == AiProviderType.GEMINI_NANO ||
            provider == AiProviderType.LOCAL_LLM
        ) {
            return@withContext CloudAiResult.Success(
                LocalWritingAssistant.transform(text, action, locale),
                "On-Device"
            )
        }
        if (!CloudProviderPolicy.isConsentValid(consent, provider)) {
            return@withContext CloudAiResult.Failure(
                "Cloud consent required for ${CloudProviderPolicy.disclosureFor(provider)?.displayName ?: provider.name}"
            )
        }
        if (apiKey.isBlank()) {
            return@withContext CloudAiResult.Failure("No API key configured")
        }
        val promptParts = buildPromptParts(
            text = text,
            action = action,
            locale = locale,
            customCleanupPrompt = customCleanupPrompt,
            useSystemLanguageForCleanup = useSystemLanguageForCleanup,
            customVocabulary = customVocabulary,
            autoBulletLists = autoBulletLists,
            dialectProfile = dialectProfile,
            voiceMode = voiceMode,
            fieldCategory = fieldCategory
        )
        val fastMode = action == WritingAction.VOICE_CLEANUP
        return@withContext when (provider) {
            AiProviderType.GROQ_API -> callGroq(apiKey, model, promptParts, fastMode)
            AiProviderType.GEMINI_API -> callGemini(apiKey, model, promptParts, fastMode)
            AiProviderType.OPENROUTER_API -> callOpenRouter(apiKey, model, promptParts, fastMode)
            AiProviderType.XAI_API -> callXai(apiKey, model, promptParts, fastMode)
            AiProviderType.OPENAI_COMPATIBLE -> callOpenAi(apiKey, model, customEndpoint, promptParts, fastMode)
            AiProviderType.LOCAL_RULES,
            AiProviderType.GEMINI_NANO,
            AiProviderType.LOCAL_LLM -> CloudAiResult.Success(
                LocalWritingAssistant.transform(text, action, locale),
                "On-Device"
            )
        }
    }

    suspend fun testConnection(
        provider: AiProviderType,
        apiKey: String,
        model: String,
        customEndpoint: String,
        locale: String,
        consent: CloudConsent? = null
    ): CloudAiResult {
        val sample = if (KeyboardLocales.baseLang(locale) == "de") "Hallo Welt" else "Hello world"
        val effectiveModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(provider) }
        return rewrite(
            text = sample,
            action = WritingAction.PROOFREAD,
            locale = locale,
            provider = provider,
            apiKey = apiKey,
            model = effectiveModel,
            customEndpoint = customEndpoint,
            consent = consent
        )
    }

    internal fun buildPromptParts(
        text: String,
        action: WritingAction,
        locale: String,
        customCleanupPrompt: String = "",
        useSystemLanguageForCleanup: Boolean = true,
        customVocabulary: Set<String> = emptySet(),
        autoBulletLists: Boolean = true,
        dialectProfile: DialectProfile = DialectProfile.STANDARD,
        voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): CloudPromptParts {
        val sanitizedUserText = CleanupPromptBuilder.sanitizeUserInput(text)
        if (action == WritingAction.VOICE_CLEANUP) {
            val sys = CleanupPromptBuilder.resolveSystemPrompt(
                customPrompt = customCleanupPrompt,
                useSystemLanguage = useSystemLanguageForCleanup,
                activeKeyboardLocale = locale,
                customVocabulary = customVocabulary,
                autoBulletLists = autoBulletLists,
                dialectProfile = dialectProfile,
                mode = voiceMode,
                fieldCategory = fieldCategory
            )
            return CloudPromptParts(sys, PromptInjectionGuard.wrapUserSpeech(sanitizedUserText))
        }
        val sys = CleanupPromptBuilder.buildWritingActionSystemPrompt(
            action = action,
            locale = locale,
            customVocabulary = customVocabulary
        )
        return CloudPromptParts(sys, "Text:\n$sanitizedUserText")
    }

    fun buildPrompt(
        text: String,
        action: WritingAction,
        locale: String,
        customCleanupPrompt: String = "",
        useSystemLanguageForCleanup: Boolean = true,
        customVocabulary: Set<String> = emptySet(),
        autoBulletLists: Boolean = true,
        dialectProfile: DialectProfile = DialectProfile.STANDARD,
        voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): String {
        val parts = buildPromptParts(
            text = text,
            action = action,
            locale = locale,
            customCleanupPrompt = customCleanupPrompt,
            useSystemLanguageForCleanup = useSystemLanguageForCleanup,
            customVocabulary = customVocabulary,
            autoBulletLists = autoBulletLists,
            dialectProfile = dialectProfile,
            voiceMode = voiceMode,
            fieldCategory = fieldCategory
        )
        return "${parts.systemPrompt}\n\n${parts.userPrompt}"
    }

    internal fun isValidGeminiModel(model: String): Boolean = MODEL_NAME_REGEX.matches(model)

    internal fun computeFastMaxTokens(userText: String): Int {
        val words = userText.trim().split(WHITESPACE_REGEX).count { it.isNotBlank() }
        return maxOf(512, words * 2).coerceAtMost(4096)
    }

    internal fun buildGeminiPayload(cleanModel: String, parts: CloudPromptParts, fastMode: Boolean): JSONObject {
        val genConfig = JSONObject().put("temperature", if (fastMode) 0.1 else 0.25)
        if (fastMode && cleanModel.startsWith("gemini-")) {
            val thinking = if (cleanModel.contains("2.5")) {
                JSONObject().put("thinkingBudget", 0)
            } else {
                JSONObject().put("thinkingLevel", "MINIMAL")
            }
            genConfig.put("thinkingConfig", thinking)
        }
        if (fastMode) {
            genConfig.put("maxOutputTokens", computeFastMaxTokens(parts.userPrompt))
        }
        return JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", parts.systemPrompt))
                )
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", parts.userPrompt)))
                )
            )
            put("generationConfig", genConfig)
        }
    }

    internal fun buildOpenAiPayload(model: String, parts: CloudPromptParts, fastMode: Boolean): JSONObject {
        return JSONObject().apply {
            put("model", model)
            put("temperature", if (fastMode) 0.1 else 0.25)
            if (fastMode) put("max_tokens", computeFastMaxTokens(parts.userPrompt))
            put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", parts.systemPrompt)
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", parts.userPrompt)
                    )
            )
        }
    }

    internal fun isValidHttpUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        return runCatching {
            val u = URL(trimmed)
            val host = u.host.lowercase()
            if (host.isBlank()) return@runCatching false
            when (u.protocol.lowercase()) {
                "https" -> true
                "http" -> isLoopbackHost(host)
                else -> false
            }
        }.getOrDefault(false)
    }

    internal fun isLoopbackHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase().removePrefix("[").removeSuffix("]")
        return host == "localhost" || host == "127.0.0.1" || host == "::1"
    }

    private fun readStreamSafely(stream: InputStream?, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        if (stream == null) return ""
        return stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8_192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw java.io.IOException("Response exceeds ${maxBytes / (1024 * 1024)} MB limit")
                }
                out.write(buf, 0, read)
            }
            out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun executeWithTransientRetry(block: () -> Pair<Int, CloudAiResult>): CloudAiResult {
        var attempt = 0
        while (true) {
            val (status, result) = block()
            if (result is CloudAiResult.Success) return result
            val isTransient = status == -1 || status == 429 || status in 500..599
            if (attempt >= 1 || !isTransient) return result
            attempt++
            runCatching { Thread.sleep(RETRY_DELAY_MS) }
        }
    }

    private fun callGemini(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(AiProviderType.GEMINI_API) }
        if (!isValidGeminiModel(cleanModel)) {
            return CloudAiResult.Failure("Invalid Gemini model identifier")
        }
        val (primaryStatus, primaryResult) = callGeminiSingleModel(apiKey, cleanModel, parts, fastMode)
        if (primaryResult is CloudAiResult.Success) return primaryResult
        if (shouldFallbackGeminiModel(cleanModel, primaryStatus)) {
            val (_, fallbackResult) = callGeminiSingleModel(apiKey, GEMINI_FALLBACK_TEXT_MODEL, parts, fastMode)
            if (fallbackResult is CloudAiResult.Success) return fallbackResult
        }
        return primaryResult
    }

    private fun callGeminiSingleModel(
        apiKey: String,
        cleanModel: String,
        parts: CloudPromptParts,
        fastMode: Boolean
    ): Pair<Int, CloudAiResult> {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"
        val body = buildGeminiPayload(cleanModel, parts, fastMode).toString()
        var lastStatus = 0
        val result = executeWithTransientRetry {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    instanceFollowRedirects = false
                    connectTimeout = if (fastMode) FAST_CONNECT_TIMEOUT_MS else TIMEOUT_MS
                    readTimeout = if (fastMode) FAST_READ_TIMEOUT_MS else TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("x-goog-api-key", apiKey)
                }
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
                val code = conn.responseCode
                lastStatus = code
                val raw = readStreamSafely(if (code in 200..299) conn.inputStream else conn.errorStream)
                if (code !in 200..299) {
                    return@executeWithTransientRetry code to CloudAiResult.Failure("Gemini HTTP $code")
                }
                val json = JSONObject(raw)
                val candidates = json.optJSONArray("candidates")
                val first = candidates?.optJSONObject(0)
                val content = first?.optJSONObject("content")
                val respParts = content?.optJSONArray("parts")
                val out = (0 until (respParts?.length() ?: 0)).mapNotNull { idx ->
                    respParts?.optJSONObject(idx)?.takeUnless { it.optBoolean("thought") }?.optString("text")
                }.joinToString("").trim()
                if (out.isEmpty()) {
                    code to CloudAiResult.Failure("Empty Gemini response")
                } else {
                    code to CloudAiResult.Success(CleanupPromptBuilder.sanitizeModelOutput(out), "Gemini ($cleanModel)")
                }
            } catch (ex: Exception) {
                val status = if (ex is java.io.IOException) -1 else 0
                lastStatus = status
                status to CloudAiResult.Failure(ex.localizedMessage ?: "Network error")
            } finally {
                conn?.disconnect()
            }
        }
        return lastStatus to result
    }

    private fun callGroq(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { DEFAULT_GROQ_MODEL }
        val (primaryStatus, primaryResult) = callOpenAiCompatibleWithStatus(
            apiKey = apiKey,
            model = cleanModel,
            endpoint = GROQ_ENDPOINT,
            parts = parts,
            fastMode = fastMode,
            label = "Groq ($cleanModel)"
        )
        if (primaryResult is CloudAiResult.Success) return primaryResult
        if (shouldFallbackGroqModel(cleanModel, primaryStatus)) {
            val (_, fallbackResult) = callOpenAiCompatibleWithStatus(
                apiKey = apiKey,
                model = GROQ_FALLBACK_TEXT_MODEL,
                endpoint = GROQ_ENDPOINT,
                parts = parts,
                fastMode = fastMode,
                label = "Groq ($GROQ_FALLBACK_TEXT_MODEL)"
            )
            if (fallbackResult is CloudAiResult.Success) return fallbackResult
        }
        return primaryResult
    }

    private fun callOpenRouter(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(AiProviderType.OPENROUTER_API) }
        return callOpenAiCompatible(
            apiKey = apiKey,
            model = cleanModel,
            endpoint = OPENROUTER_ENDPOINT,
            parts = parts,
            fastMode = fastMode,
            label = "OpenRouter ($cleanModel)",
            extraHeaders = mapOf(
                "HTTP-Referer" to OPENROUTER_REFERER,
                "X-Title" to "Tapwing Keyboard"
            )
        )
    }

    private fun callXai(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(AiProviderType.XAI_API) }
        return callOpenAiCompatible(
            apiKey = apiKey,
            model = cleanModel,
            endpoint = XAI_ENDPOINT,
            parts = parts,
            fastMode = fastMode,
            label = "Grok ($cleanModel)"
        )
    }

    private fun callOpenAi(
        apiKey: String,
        model: String,
        customEndpoint: String,
        parts: CloudPromptParts,
        fastMode: Boolean
    ): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(AiProviderType.OPENAI_COMPATIBLE) }
        val base = customEndpoint.trim().ifEmpty { OPENAI_ENDPOINT }
        if (!isValidHttpUrl(base)) {
            return CloudAiResult.Failure("Invalid custom endpoint URL (HTTPS required; HTTP only for localhost)")
        }
        return callOpenAiCompatible(
            apiKey = apiKey,
            model = cleanModel,
            endpoint = base,
            parts = parts,
            fastMode = fastMode,
            label = "API ($cleanModel)"
        )
    }

    private fun callOpenAiCompatible(
        apiKey: String,
        model: String,
        endpoint: String,
        parts: CloudPromptParts,
        fastMode: Boolean,
        label: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): CloudAiResult = callOpenAiCompatibleWithStatus(
        apiKey = apiKey,
        model = model,
        endpoint = endpoint,
        parts = parts,
        fastMode = fastMode,
        label = label,
        extraHeaders = extraHeaders
    ).second

    private fun callOpenAiCompatibleWithStatus(
        apiKey: String,
        model: String,
        endpoint: String,
        parts: CloudPromptParts,
        fastMode: Boolean,
        label: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): Pair<Int, CloudAiResult> {
        val body = buildOpenAiPayload(model, parts, fastMode).toString()
        var lastStatus = 0

        val result = executeWithTransientRetry {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    instanceFollowRedirects = false
                    connectTimeout = if (fastMode) FAST_CONNECT_TIMEOUT_MS else TIMEOUT_MS
                    readTimeout = if (fastMode) FAST_READ_TIMEOUT_MS else TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Authorization", "Bearer $apiKey")
                    extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body) }
                val code = conn.responseCode
                lastStatus = code
                val raw = readStreamSafely(if (code in 200..299) conn.inputStream else conn.errorStream)
                if (code !in 200..299) {
                    return@executeWithTransientRetry code to CloudAiResult.Failure("API HTTP $code")
                }
                val json = JSONObject(raw)
                val choices = json.optJSONArray("choices")
                val message = choices?.optJSONObject(0)?.optJSONObject("message")
                val out = message?.optString("content")?.trim().orEmpty()
                if (out.isEmpty()) {
                    code to CloudAiResult.Failure("Empty API response")
                } else {
                    code to CloudAiResult.Success(CleanupPromptBuilder.sanitizeModelOutput(out), label)
                }
            } catch (ex: Exception) {
                val status = if (ex is java.io.IOException) -1 else 0
                lastStatus = status
                status to CloudAiResult.Failure(ex.localizedMessage ?: "Network error")
            } finally {
                conn?.disconnect()
            }
        }
        return lastStatus to result
    }

    private const val GEMINI_FALLBACK_TEXT_MODEL = "gemini-3.5-flash-lite"
    private const val GROQ_FALLBACK_TEXT_MODEL = "llama-3.1-8b-instant"
    private const val RETRY_DELAY_MS = 350L
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

    internal fun shouldFallbackGeminiModel(model: String, statusCode: Int): Boolean =
        !model.equals(GEMINI_FALLBACK_TEXT_MODEL, ignoreCase = true) &&
            statusCode in setOf(404, 429, 503)

    internal fun shouldFallbackGroqModel(model: String, statusCode: Int): Boolean =
        !model.equals(GROQ_FALLBACK_TEXT_MODEL, ignoreCase = true) &&
            statusCode in setOf(404, 429, 503)
}
