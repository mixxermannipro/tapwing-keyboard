// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.stt.AppStyleProfiles
import com.tapwing.keyboard.stt.CloudModelDirectory
import com.tapwing.keyboard.stt.CloudRateLimitTracker
import com.tapwing.keyboard.stt.RateLimitCooldownTracker
import com.tapwing.keyboard.util.runCatchingCancellable
import com.tapwing.keyboard.voice.DictationFieldCategory
import com.tapwing.keyboard.voice.PromptInjectionGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
    const val DEFAULT_GROQ_MODEL = "openai/gpt-oss-20b"
    const val OPENROUTER_REFERER = "https://github.com/mixxermannipro/tapwing-keyboard"

    private val MODEL_NAME_REGEX = Regex("""^[a-zA-Z0-9._-]+$""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val noRedirectFastClient: OkHttpClient = SttHttpClient.shared.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(FAST_CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(FAST_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(FAST_READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .build()

    private val noRedirectStandardClient: OkHttpClient = SttHttpClient.shared.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .build()

    private fun clientFor(fastMode: Boolean): OkHttpClient =
        if (fastMode) noRedirectFastClient else noRedirectStandardClient

    private class ResponseTooLargeException(message: String) : IOException(message)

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
    ): CloudAiResult = executeRewrite(
        text = text,
        action = action,
        locale = locale,
        provider = provider,
        apiKey = apiKey,
        model = model,
        customEndpoint = customEndpoint,
        customCleanupPrompt = customCleanupPrompt,
        useSystemLanguageForCleanup = useSystemLanguageForCleanup,
        customVocabulary = customVocabulary,
        autoBulletLists = autoBulletLists,
        consent = consent,
        dialectProfile = dialectProfile,
        voiceMode = voiceMode,
        fieldCategory = fieldCategory,
        logRequestKind = if (action == WritingAction.VOICE_CLEANUP) "voice_cleanup" else "writing_aid"
    )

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
        return executeRewrite(
            text = sample,
            action = WritingAction.PROOFREAD,
            locale = locale,
            provider = provider,
            apiKey = apiKey,
            model = effectiveModel,
            customEndpoint = customEndpoint,
            consent = consent,
            logRequestKind = "connection_test"
        )
    }

    private suspend fun executeRewrite(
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
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL,
        logRequestKind: String
    ): CloudAiResult = withContext(Dispatchers.IO) {
        if (!DistributionCapabilities.CLOUD_ENABLED &&
            provider != AiProviderType.LOCAL_RULES &&
            provider != AiProviderType.GEMINI_NANO &&
            provider != AiProviderType.LOCAL_LLM
        ) {
            return@withContext CloudAiResult.Failure("Cloud providers are not part of this build")
        }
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
        val cooldownRemainingMs = CloudRateLimitTracker.shared.cooldownRemainingMs(provider.name)
        if (cooldownRemainingMs > 0L) {
            val remainingSeconds = ((cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(1L)
            val displayName = CloudProviderPolicy.disclosureFor(provider)?.displayName ?: provider.name
            return@withContext CloudAiResult.Failure(
                "$displayName rate-limited; retry in ${remainingSeconds}s"
            )
        }
        com.tapwing.keyboard.data.CloudTransparencyLog.recordGlobal(
            providerLabel = CloudProviderPolicy.disclosureFor(provider)?.displayName ?: provider.name,
            requestKind = logRequestKind
        )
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
                fieldCategory = fieldCategory,
                styleProfile = AppStyleProfiles.fromCategory(fieldCategory.name)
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

    internal fun buildOpenAiPayload(
        model: String,
        parts: CloudPromptParts,
        fastMode: Boolean,
        endpointIsGroq: Boolean = false
    ): JSONObject {
        return JSONObject().apply {
            put("model", model)
            put("temperature", if (fastMode) 0.1 else 0.25)
            // GPT-OSS on Groq is a reasoning model: keep effort minimal so
            // cleanup stays fast and <think> blocks never leak into output.
            if (endpointIsGroq && model.contains("gpt-oss", ignoreCase = true)) {
                put("reasoning_effort", "low")
            }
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
                    throw ResponseTooLargeException("Response exceeds ${maxBytes / (1024 * 1024)} MB limit")
                }
                out.write(buf, 0, read)
            }
            out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun readBodySafely(body: ResponseBody?, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        if (body == null) return ""
        val declaredLength = body.contentLength()
        if (declaredLength > maxBytes) {
            throw ResponseTooLargeException("Response exceeds ${maxBytes / (1024 * 1024)} MB limit")
        }
        return readStreamSafely(body.byteStream(), maxBytes)
    }

    private suspend fun <T> executeCall(
        client: OkHttpClient,
        request: Request,
        block: (Response) -> T
    ): T = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        // invokeOnCancellation fires immediately on cancel (unlike Job.invokeOnCompletion,
        // which waits until the blocked socket read returns).
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use(block)
                    if (cont.isActive) cont.resume(value)
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        })
    }

    private suspend fun executeWithTransientRetry(
        rateLimitKey: String = "",
        retryAfterMsProvider: () -> Long? = { null },
        block: suspend () -> Pair<Int, CloudAiResult>
    ): CloudAiResult {
        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val (status, result) = block()
            if (result is CloudAiResult.Success) return result
            val coolingDown = rateLimitKey.isNotBlank() &&
                CloudRateLimitTracker.shared.isCoolingDown(rateLimitKey)
            val isTransient = status == -1 || (status == 429 && !coolingDown) || status in 500..599
            if (attempt >= 1 || !isTransient) return result
            attempt++
            // Honor the server's Retry-After hint (bounded) instead of a fixed guess.
            val sleepMs = retryAfterMsProvider()?.coerceIn(RETRY_DELAY_MS, 10_000L) ?: RETRY_DELAY_MS
            delay(sleepMs)
        }
    }

    private suspend fun callGemini(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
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

    internal suspend fun callGeminiSingleModel(
        apiKey: String,
        cleanModel: String,
        parts: CloudPromptParts,
        fastMode: Boolean,
        geminiEndpointOverride: String? = null
    ): Pair<Int, CloudAiResult> {
        val rateLimitKey = AiProviderType.GEMINI_API.name
        val endpoint = geminiEndpointOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"
        if (!isValidHttpUrl(endpoint)) {
            return 0 to CloudAiResult.Failure("Invalid Gemini endpoint URL")
        }
        val body = buildGeminiPayload(cleanModel, parts, fastMode).toString()
        val request = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", apiKey)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val client = clientFor(fastMode)
        var lastStatus = 0
        var retryAfterMs: Long? = null
        val result = executeWithTransientRetry(
            rateLimitKey = rateLimitKey,
            retryAfterMsProvider = { retryAfterMs }
        ) {
            val cooldownRemainingMs = CloudRateLimitTracker.shared.cooldownRemainingMs(rateLimitKey)
            if (cooldownRemainingMs > 0L) {
                lastStatus = 429
                retryAfterMs = cooldownRemainingMs
                val seconds = ((cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(1L)
                return@executeWithTransientRetry 429 to CloudAiResult.Failure(
                    "Gemini HTTP 429 (cooldown ${seconds}s)"
                )
            }
            try {
                executeCall(client, request) { response ->
                    val code = response.code
                    lastStatus = code
                    retryAfterMs = RateLimitCooldownTracker.parseRetryAfterMs(
                        response.header("Retry-After"), System.currentTimeMillis()
                    )
                    if (code == 429) {
                        CloudRateLimitTracker.shared.recordRateLimited(rateLimitKey, retryAfterMs)
                    } else if (code in 200..299) {
                        CloudRateLimitTracker.shared.recordSuccess(rateLimitKey)
                    }
                    val raw = readBodySafely(response.body)
                    if (code !in 200..299) {
                        return@executeCall code to CloudAiResult.Failure("Gemini HTTP $code")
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
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                currentCoroutineContext().ensureActive()
                val status = if (ex is IOException && ex !is ResponseTooLargeException) -1 else 0
                lastStatus = status
                status to CloudAiResult.Failure(ex.localizedMessage ?: "Network error")
            }
        }
        return lastStatus to result
    }

    private suspend fun callGroq(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { DEFAULT_GROQ_MODEL }
        val (primaryStatus, primaryResult) = callOpenAiCompatibleWithStatus(
            apiKey = apiKey,
            model = cleanModel,
            endpoint = GROQ_ENDPOINT,
            parts = parts,
            fastMode = fastMode,
            label = "Groq ($cleanModel)",
            rateLimitKey = "GROQ_API"
        )
        if (primaryResult is CloudAiResult.Success) return primaryResult
        if (shouldFallbackGroqModel(cleanModel, primaryStatus)) {
            val (_, fallbackResult) = callOpenAiCompatibleWithStatus(
                apiKey = apiKey,
                model = GROQ_FALLBACK_TEXT_MODEL,
                endpoint = GROQ_ENDPOINT,
                parts = parts,
                fastMode = fastMode,
                label = "Groq ($GROQ_FALLBACK_TEXT_MODEL)",
                rateLimitKey = "GROQ_API"
            )
            if (fallbackResult is CloudAiResult.Success) return fallbackResult
        }
        return primaryResult
    }

    private suspend fun callOpenRouter(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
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
            ),
            rateLimitKey = "OPENROUTER_API"
        )
    }

    private suspend fun callXai(apiKey: String, model: String, parts: CloudPromptParts, fastMode: Boolean): CloudAiResult {
        val cleanModel = model.trim().ifEmpty { AiModelCatalog.defaultTextModelFor(AiProviderType.XAI_API) }
        return callOpenAiCompatible(
            apiKey = apiKey,
            model = cleanModel,
            endpoint = XAI_ENDPOINT,
            parts = parts,
            fastMode = fastMode,
            label = "Grok ($cleanModel)",
            rateLimitKey = "XAI_API"
        )
    }

    private suspend fun callOpenAi(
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
            label = "API ($cleanModel)",
            rateLimitKey = "OPENAI_COMPATIBLE"
        )
    }

    private suspend fun callOpenAiCompatible(
        apiKey: String,
        model: String,
        endpoint: String,
        parts: CloudPromptParts,
        fastMode: Boolean,
        label: String,
        extraHeaders: Map<String, String> = emptyMap(),
        rateLimitKey: String = ""
    ): CloudAiResult = callOpenAiCompatibleWithStatus(
        apiKey = apiKey,
        model = model,
        endpoint = endpoint,
        parts = parts,
        fastMode = fastMode,
        label = label,
        extraHeaders = extraHeaders,
        rateLimitKey = rateLimitKey
    ).second

    internal suspend fun callOpenAiCompatibleWithStatus(
        apiKey: String,
        model: String,
        endpoint: String,
        parts: CloudPromptParts,
        fastMode: Boolean,
        label: String,
        extraHeaders: Map<String, String> = emptyMap(),
        rateLimitKey: String = ""
    ): Pair<Int, CloudAiResult> {
        val body = buildOpenAiPayload(
            model, parts, fastMode,
            endpointIsGroq = endpoint.contains("api.groq.com")
        ).toString()
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
        extraHeaders.forEach { (k, v) -> requestBuilder.header(k, v) }
        val request = requestBuilder.build()
        val client = clientFor(fastMode)
        var lastStatus = 0
        var retryAfterMs: Long? = null

        val result = executeWithTransientRetry(
            rateLimitKey = rateLimitKey,
            retryAfterMsProvider = { retryAfterMs }
        ) {
            if (rateLimitKey.isNotBlank()) {
                val cooldownRemainingMs = CloudRateLimitTracker.shared.cooldownRemainingMs(rateLimitKey)
                if (cooldownRemainingMs > 0L) {
                    lastStatus = 429
                    retryAfterMs = cooldownRemainingMs
                    val seconds = ((cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(1L)
                    return@executeWithTransientRetry 429 to CloudAiResult.Failure(
                        "API HTTP 429 (cooldown ${seconds}s)"
                    )
                }
            }
            try {
                executeCall(client, request) { response ->
                    val code = response.code
                    lastStatus = code
                    retryAfterMs = RateLimitCooldownTracker.parseRetryAfterMs(
                        response.header("Retry-After"), System.currentTimeMillis()
                    )
                    if (rateLimitKey.isNotBlank()) {
                        if (code == 429) {
                            CloudRateLimitTracker.shared.recordRateLimited(rateLimitKey, retryAfterMs)
                        } else if (code in 200..299) {
                            CloudRateLimitTracker.shared.recordSuccess(rateLimitKey)
                        }
                    }
                    val raw = readBodySafely(response.body)
                    if (code !in 200..299) {
                        return@executeCall code to CloudAiResult.Failure("API HTTP $code")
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
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                currentCoroutineContext().ensureActive()
                val status = if (ex is IOException && ex !is ResponseTooLargeException) -1 else 0
                lastStatus = status
                status to CloudAiResult.Failure(ex.localizedMessage ?: "Network error")
            }
        }
        return lastStatus to result
    }

    private const val GEMINI_FALLBACK_TEXT_MODEL = "gemini-3.5-flash-lite"
    private const val GROQ_FALLBACK_TEXT_MODEL = "openai/gpt-oss-120b"
    private const val RETRY_DELAY_MS = 350L
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

    /** Dynamic model list from Groq (`GET /models`); IDs are never hard-wired. */
    suspend fun fetchGroqModelIds(
        apiKey: String,
        baseUrl: String = CloudModelDirectory.DEFAULT_GROQ_BASE_URL
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            check(DistributionCapabilities.CLOUD_ENABLED) { "Cloud providers are not part of this build" }
            val request = Request.Builder()
                .url(CloudModelDirectory.groqModelsUrl(baseUrl))
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            executeCall(noRedirectStandardClient, request) { response ->
                check(response.isSuccessful) { "Groq models HTTP ${response.code}" }
                CloudModelDirectory.parseGroqModelIds(readBodySafely(response.body))
            }
        }
    }

    /** Dynamic model list from Gemini (`GET /v1beta/models`). */
    suspend fun fetchGeminiModelIds(apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                check(DistributionCapabilities.CLOUD_ENABLED) { "Cloud providers are not part of this build" }
                val request = Request.Builder()
                    .url(CloudModelDirectory.geminiModelsUrl())
                    .header("x-goog-api-key", apiKey)
                    .get()
                    .build()
                executeCall(noRedirectStandardClient, request) { response ->
                    check(response.isSuccessful) { "Gemini models HTTP ${response.code}" }
                    CloudModelDirectory.parseGeminiModelIds(readBodySafely(response.body))
                }
            }
        }

    internal fun shouldFallbackGeminiModel(model: String, statusCode: Int): Boolean =
        !model.equals(GEMINI_FALLBACK_TEXT_MODEL, ignoreCase = true) &&
            statusCode in setOf(404, 429, 503)

    internal fun shouldFallbackGroqModel(model: String, statusCode: Int): Boolean =
        !model.equals(GROQ_FALLBACK_TEXT_MODEL, ignoreCase = true) &&
            statusCode in setOf(404, 429, 503)
}

/**
 * Shared HTTP client for the STT subsystem. `CloudDictation` uploads and the
 * connection pre-warmer use the same instance so a warmed TLS connection is
 * actually reused by the next request (connection pool). Lives in this
 * allowlisted central client file per project HTTP governance.
 */
object SttHttpClient {
    val shared: okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}

/**
 * Warms the TLS connection to the primary cloud host when recording starts,
 * so the upload after "Done" does not pay the handshake latency. Only ever
 * called for a consented, key-backed cloud session — never on keyboard open
 * (battery policy). The request carries no payload and no credentials.
 */
object ConnectionPreWarmer {

    fun warmUrlForProvider(provider: AiProviderType, customEndpoint: String): String? =
        when (provider) {
            AiProviderType.GROQ_API -> "https://api.groq.com/"
            AiProviderType.GEMINI_API -> "https://generativelanguage.googleapis.com/"
            AiProviderType.XAI_API -> "https://api.x.ai/"
            AiProviderType.OPENROUTER_API -> "https://openrouter.ai/"
            AiProviderType.OPENAI_COMPATIBLE -> {
                val endpoint = customEndpoint.trim()
                if (endpoint.isEmpty()) {
                    "https://api.openai.com/"
                } else {
                    runCatching {
                        val url = java.net.URL(endpoint)
                        if (url.protocol.equals("https", ignoreCase = true) && url.host.isNotBlank()) {
                            "https://${url.host}/"
                        } else {
                            null
                        }
                    }.getOrNull()
                }
            }
            else -> null
        }

    fun warm(url: String): Boolean {
        if (!DistributionCapabilities.CLOUD_ENABLED) return false
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        runCatching {
            val request = okhttp3.Request.Builder().url(trimmed).get().build()
            SttHttpClient.shared.newCall(request).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = Unit
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    response.close()
                }
            })
        }
        return true
    }

    fun warmForProvider(provider: AiProviderType, customEndpoint: String = ""): Boolean =
        warmUrlForProvider(provider, customEndpoint)?.let { warm(it) } ?: false
}
