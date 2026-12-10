// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A provider failed with an HTTP status (and optionally a Retry-After hint). */
class ProviderAttemptException(
    val providerId: String,
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
    message: String = "Provider $providerId failed (HTTP ${httpStatus ?: "network"})",
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Per-provider rate-limit cooldown tracking for the failover router.
 *
 * A `429` (optionally with a server `Retry-After`) puts the provider to sleep
 * so the router goes straight to the next candidate instead of burning the
 * free-tier quota on doomed retries. Thread-safe; clock is injectable for tests.
 */
class RateLimitCooldownTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val coolingUntilMs = ConcurrentHashMap<String, Long>()

    fun recordRateLimited(providerId: String, retryAfterMs: Long? = null) {
        val cooldownMs = retryAfterMs?.takeIf { it > 0 } ?: DEFAULT_RATE_LIMIT_COOLDOWN_MS
        coolingUntilMs[providerId] = clockMs() + cooldownMs
    }

    fun recordFailure(providerId: String, httpStatus: Int?, retryAfterMs: Long? = null) {
        when {
            httpStatus == 429 -> recordRateLimited(providerId, retryAfterMs)
            httpStatus != null && httpStatus in 500..599 -> {
                val cooldownMs = retryAfterMs?.takeIf { it > 0 } ?: DEFAULT_SERVER_ERROR_COOLDOWN_MS
                coolingUntilMs[providerId] = clockMs() + cooldownMs
            }
            else -> Unit // 4xx (außer 429): kein Cooldown, nächster Kandidat genügt
        }
    }

    fun recordSuccess(providerId: String) {
        coolingUntilMs.remove(providerId)
    }

    fun isCoolingDown(providerId: String): Boolean = cooldownRemainingMs(providerId) > 0

    fun cooldownRemainingMs(providerId: String): Long {
        val until = coolingUntilMs[providerId] ?: return 0L
        val remaining = until - clockMs()
        if (remaining <= 0L) {
            coolingUntilMs.remove(providerId)
            return 0L
        }
        return remaining
    }

    fun clear() {
        coolingUntilMs.clear()
    }

    companion object {
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 60_000L
        const val DEFAULT_SERVER_ERROR_COOLDOWN_MS = 30_000L
        const val MAX_RETRY_AFTER_MS = 3_600_000L

        /**
         * Parses a `Retry-After` header value: delta-seconds or HTTP-date
         * (RFC 1123). Returns null when blank/unparseable.
         */
        fun parseRetryAfterMs(headerValue: String?, nowMs: Long): Long? {
            val trimmed = headerValue?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            trimmed.toLongOrNull()?.let { seconds ->
                if (seconds < 0) return null
                return (seconds * 1_000L).coerceAtMost(MAX_RETRY_AFTER_MS)
            }
            return runCatching {
                val retryAtMs = ZonedDateTime.parse(
                    trimmed,
                    DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.ENGLISH)
                ).toInstant().toEpochMilli()
                (retryAtMs - nowMs).coerceIn(0L, MAX_RETRY_AFTER_MS)
            }.getOrNull()
        }
    }
}

/** Process-wide tracker shared by the cloud clients and the failover router. */
object CloudRateLimitTracker {
    val shared: RateLimitCooldownTracker = RateLimitCooldownTracker()
}
