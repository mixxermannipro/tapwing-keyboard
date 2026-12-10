// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeoutException

/**
 * Ordered provider failover with per-candidate hard timeout and
 * rate-limit cooldowns.
 *
 * Semantics: candidates are tried in order; a provider inside its `429`
 * cooldown is skipped without a call; each attempt is bounded by
 * [timeoutMsPerCandidate]; a failed attempt records a cooldown when the
 * error carries an HTTP 429/5xx (see [RateLimitCooldownTracker]) and the
 * router continues with the next candidate. First success wins and clears
 * that provider's cooldown. When everything fails, the result is an
 * [ExhaustedException] listing every attempted provider — callers fall back
 * to the raw transcript / local engine, never to text loss.
 */
class FailoverRouter(
    private val cooldowns: RateLimitCooldownTracker = RateLimitCooldownTracker()
) {

    class Candidate<T>(
        val providerId: String,
        val attempt: suspend () -> Result<T>
    )

    data class Outcome<T>(
        val value: T,
        val providerId: String,
        val attemptedProviders: List<String>,
        val skippedProviders: List<String>
    )

    class ExhaustedException(
        val attemptedProviders: List<String>,
        val skippedProviders: List<String> = emptyList(),
        message: String = "All providers exhausted: $attemptedProviders",
        cause: Throwable? = null
    ) : Exception(message, cause)

    suspend fun <T> run(
        candidates: List<Candidate<T>>,
        timeoutMsPerCandidate: Long
    ): Result<Outcome<T>> {
        val attempted = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        var lastError: Throwable? = null

        for (candidate in candidates) {
            if (cooldowns.isCoolingDown(candidate.providerId)) {
                skipped += candidate.providerId
                continue
            }
            attempted += candidate.providerId

            val result: Result<T>? = try {
                withTimeoutOrNull(timeoutMsPerCandidate) { candidate.attempt() }
            } catch (ex: TimeoutCancellationException) {
                null
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Throwable) {
                Result.failure(ex)
            }

            if (result == null) {
                lastError = TimeoutException(
                    "Provider ${candidate.providerId} timed out after $timeoutMsPerCandidate ms"
                )
                continue
            }

            val value = result.getOrNull()
            if (result.isSuccess && value != null) {
                cooldowns.recordSuccess(candidate.providerId)
                return Result.success(
                    Outcome(
                        value = value,
                        providerId = candidate.providerId,
                        attemptedProviders = attempted.toList(),
                        skippedProviders = skipped.toList()
                    )
                )
            }

            val error = result.exceptionOrNull()
            lastError = error
            findProviderError(error)?.let { providerError ->
                cooldowns.recordFailure(
                    providerId = candidate.providerId,
                    httpStatus = providerError.httpStatus,
                    retryAfterMs = providerError.retryAfterMs
                )
            }
        }

        return Result.failure(
            ExhaustedException(
                attemptedProviders = attempted.toList(),
                skippedProviders = skipped.toList(),
                cause = lastError
            )
        )
    }

    private fun findProviderError(error: Throwable?): ProviderAttemptException? {
        var current = error
        while (current != null) {
            if (current is ProviderAttemptException) return current
            current = current.cause
        }
        return null
    }

    companion object {
        /** Hard timeout for one cloud cleanup attempt (spec default: 3.5 s). */
        const val DEFAULT_CLOUD_CLEANUP_TIMEOUT_MS = 3_500L

        /** Hard timeout for one cloud ASR attempt. */
        const val DEFAULT_ASR_TIMEOUT_MS = 30_000L
    }
}
