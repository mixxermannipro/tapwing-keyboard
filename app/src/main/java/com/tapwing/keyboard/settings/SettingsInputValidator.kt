// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import com.tapwing.keyboard.ai.AiModelCatalog
import java.net.URI

internal sealed interface ValidationResult {
    data object Valid : ValidationResult
    data class Error(val reason: ValidationErrorReason) : ValidationResult

    val isValid: Boolean get() = this is Valid
}

internal enum class ValidationErrorReason {
    ENDPOINT_WHITESPACE,
    ENDPOINT_INVALID_URL,
    ENDPOINT_HTTPS_REQUIRED,
    MODEL_WHITESPACE,
    MODEL_INVALID_CHARS,
    MODEL_LENGTH,
    MODEL_DEPRECATED,
    PROMPT_TOO_SHORT,
    PROMPT_TOO_LONG,
    PROMPT_NO_WORDS
}

/**
 * Validates free-text user settings (custom endpoint URLs, custom model IDs,
 * and custom cleanup prompts) before saving so typos produce immediate,
 * actionable feedback instead of silently broken requests.
 */
internal object SettingsInputValidator {

    private val MODEL_ID_REGEX = Regex("""^[A-Za-z0-9._:/@-]{2,128}$""")
    private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun validateCustomEndpoint(raw: String): ValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ValidationResult.Valid
        if (trimmed.any { it.isWhitespace() }) {
            return ValidationResult.Error(ValidationErrorReason.ENDPOINT_WHITESPACE)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return ValidationResult.Error(ValidationErrorReason.ENDPOINT_INVALID_URL)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()?.trim('[', ']')
        if (scheme.isNullOrBlank() || host.isNullOrBlank()) {
            return ValidationResult.Error(ValidationErrorReason.ENDPOINT_INVALID_URL)
        }
        return when (scheme) {
            "https" -> ValidationResult.Valid
            "http" -> if (isLocalOrLanHost(host)) {
                ValidationResult.Valid
            } else {
                ValidationResult.Error(ValidationErrorReason.ENDPOINT_HTTPS_REQUIRED)
            }
            else -> ValidationResult.Error(ValidationErrorReason.ENDPOINT_HTTPS_REQUIRED)
        }
    }

    fun validateCustomModelId(raw: String): ValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ValidationResult.Valid
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            return ValidationResult.Error(ValidationErrorReason.MODEL_WHITESPACE)
        }
        if (trimmed.length !in 2..128) {
            return ValidationResult.Error(ValidationErrorReason.MODEL_LENGTH)
        }
        if (!MODEL_ID_REGEX.matches(trimmed)) {
            return ValidationResult.Error(ValidationErrorReason.MODEL_INVALID_CHARS)
        }
        if (AiModelCatalog.isDeprecatedModelId(trimmed)) {
            return ValidationResult.Error(ValidationErrorReason.MODEL_DEPRECATED)
        }
        return ValidationResult.Valid
    }

    fun validateCustomPrompt(raw: String): ValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ValidationResult.Valid
        if (trimmed.length < 10) {
            return ValidationResult.Error(ValidationErrorReason.PROMPT_TOO_SHORT)
        }
        if (trimmed.length > 4000) {
            return ValidationResult.Error(ValidationErrorReason.PROMPT_TOO_LONG)
        }
        val letterCount = trimmed.count { it.isLetter() }
        if (letterCount < 3) {
            return ValidationResult.Error(ValidationErrorReason.PROMPT_NO_WORDS)
        }
        return ValidationResult.Valid
    }

    private fun isLocalOrLanHost(host: String): Boolean {
        if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true
        val match = IPV4_REGEX.matchEntire(host) ?: return false
        val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }
}
