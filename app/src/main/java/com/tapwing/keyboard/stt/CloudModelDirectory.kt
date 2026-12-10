// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client for the STT subsystem. `CloudDictation` uploads and
 * the connection pre-warmer use the same instance so a warmed TLS
 * connection is actually reused by the next request (connection pool).
 */
object SttHttpClient {
    val shared: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
}

/**
 * Dynamic cloud model directory (spec §3): model IDs are fetched from the
 * provider (`GET /models`) instead of being hard-wired, so free-tier
 * rotations and new models reach the app without an app update. Parsers are
 * pure and defensive (malformed payloads yield an empty list).
 */
object CloudModelDirectory {

    const val DEFAULT_GROQ_BASE_URL = "https://api.groq.com/openai/v1"
    const val GEMINI_MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models"

    fun groqModelsUrl(baseUrl: String = DEFAULT_GROQ_BASE_URL): String =
        baseUrl.trim().trimEnd('/') + "/models"

    fun geminiModelsUrl(): String = GEMINI_MODELS_URL

    /** Groq/OpenAI-compatible `GET /models` payload → distinct model IDs. */
    fun parseGroqModelIds(responseJson: String): List<String> {
        val root = runCatching { JSONObject(responseJson) }.getOrNull() ?: return emptyList()
        val data = root.optJSONArray("data") ?: return emptyList()
        val ids = LinkedHashSet<String>()
        for (index in 0 until data.length()) {
            val id = data.optJSONObject(index)?.optString("id")?.trim().orEmpty()
            if (id.isNotEmpty()) ids += id
        }
        return ids.toList()
    }

    /** Gemini `GET /v1beta/models` payload → IDs without the `models/` prefix. */
    fun parseGeminiModelIds(responseJson: String): List<String> {
        val root = runCatching { JSONObject(responseJson) }.getOrNull() ?: return emptyList()
        val models = root.optJSONArray("models") ?: return emptyList()
        val ids = LinkedHashSet<String>()
        for (index in 0 until models.length()) {
            val name = models.optJSONObject(index)?.optString("name")?.trim().orEmpty()
            val id = name.removePrefix("models/")
            if (id.isNotEmpty()) ids += id
        }
        return ids.toList()
    }

    suspend fun fetchGroqModelIds(
        apiKey: String,
        baseUrl: String = DEFAULT_GROQ_BASE_URL,
        client: OkHttpClient = SttHttpClient.shared
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(groqModelsUrl(baseUrl))
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Groq models HTTP ${response.code}" }
                parseGroqModelIds(response.body?.string().orEmpty())
            }
        }
    }

    suspend fun fetchGeminiModelIds(
        apiKey: String,
        client: OkHttpClient = SttHttpClient.shared
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(geminiModelsUrl())
                .header("x-goog-api-key", apiKey)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Gemini models HTTP ${response.code}" }
                parseGeminiModelIds(response.body?.string().orEmpty())
            }
        }
    }
}

/**
 * Warms the TLS connection to the primary cloud host when recording starts,
 * so the upload after "Done" does not pay the handshake latency. Only ever
 * called for a consented, key-backed cloud session — never on keyboard open
 * (battery policy). The request carries no payload and no credentials.
 */
object ConnectionPreWarmer {

    fun warmUrlForProvider(
        provider: com.tapwing.keyboard.data.AiProviderType,
        customEndpoint: String
    ): String? = when (provider) {
        com.tapwing.keyboard.data.AiProviderType.GROQ_API -> "https://api.groq.com/"
        com.tapwing.keyboard.data.AiProviderType.GEMINI_API -> "https://generativelanguage.googleapis.com/"
        com.tapwing.keyboard.data.AiProviderType.XAI_API -> "https://api.x.ai/"
        com.tapwing.keyboard.data.AiProviderType.OPENROUTER_API -> "https://openrouter.ai/"
        com.tapwing.keyboard.data.AiProviderType.OPENAI_COMPATIBLE -> {
            val endpoint = customEndpoint.trim()
            if (endpoint.isEmpty()) {
                "https://api.openai.com/"
            } else {
                runCatching {
                    val url = URL(endpoint)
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

    fun warm(url: String, client: OkHttpClient = SttHttpClient.shared): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        runCatching {
            val request = Request.Builder().url(trimmed).get().build()
            client.newCall(request).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: IOException) = Unit
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    response.close()
                }
            })
        }
        return true
    }

    fun warmForProvider(
        provider: com.tapwing.keyboard.data.AiProviderType,
        customEndpoint: String = ""
    ): Boolean = warmUrlForProvider(provider, customEndpoint)?.let { warm(it) } ?: false
}
