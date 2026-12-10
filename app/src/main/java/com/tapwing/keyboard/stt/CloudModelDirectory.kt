// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import org.json.JSONObject

/**
 * Dynamic cloud model directory (spec §3): model IDs are fetched from the
 * provider (`GET /models`) instead of being hard-wired, so free-tier
 * rotations and new models reach the app without an app update.
 *
 * This file intentionally contains only pure URL builders and defensive
 * parsers. The actual HTTP fetch lives in the allowlisted central client
 * (`ai/CloudAiClient.kt`, see `fetchGroqModelIds` / `fetchGeminiModelIds`)
 * per the project's central-HTTP allowlist governance test.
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
}
