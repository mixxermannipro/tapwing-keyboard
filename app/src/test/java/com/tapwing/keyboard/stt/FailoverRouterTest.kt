// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import com.tapwing.keyboard.ai.ConnectionPreWarmer
import com.tapwing.keyboard.data.AiProviderType
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class FailoverRouterTest {

    @Test
    fun routerReturnsFirstSuccessWithoutTryingOthers() = runTest {
        val tracker = RateLimitCooldownTracker()
        val router = FailoverRouter(tracker)
        var secondCalls = 0
        val outcome = router.run(
            candidates = listOf(
                FailoverRouter.Candidate("groq") { Result.success("ok") },
                FailoverRouter.Candidate("gemini") {
                    secondCalls++
                    Result.success("other")
                }
            ),
            timeoutMsPerCandidate = 1_000
        ).getOrThrow()
        assertEquals("ok", outcome.value)
        assertEquals("groq", outcome.providerId)
        assertEquals(listOf("groq"), outcome.attemptedProviders)
        assertEquals(0, secondCalls)
    }

    @Test
    fun routerFallsOverOn429AndRecordsCooldown() = runTest {
        var now = 0L
        val tracker = RateLimitCooldownTracker(clockMs = { now })
        val router = FailoverRouter(tracker)
        val outcome = router.run(
            candidates = listOf(
                FailoverRouter.Candidate<String>("gemini-flash") {
                    Result.failure(
                        ProviderAttemptException(
                            providerId = "gemini-flash",
                            httpStatus = 429,
                            retryAfterMs = 45_000L
                        )
                    )
                },
                FailoverRouter.Candidate("gemini-flash-lite") { Result.success("lite") },
                FailoverRouter.Candidate("groq") { Result.success("groq") }
            ),
            timeoutMsPerCandidate = 1_000
        ).getOrThrow()
        assertEquals("lite", outcome.value)
        assertEquals("gemini-flash-lite", outcome.providerId)
        assertEquals(listOf("gemini-flash", "gemini-flash-lite"), outcome.attemptedProviders)
        assertTrue(tracker.isCoolingDown("gemini-flash"))
        assertEquals(45_000L, tracker.cooldownRemainingMs("gemini-flash"))
        now = 45_001L
        assertFalse(tracker.isCoolingDown("gemini-flash"))
    }

    @Test
    fun routerSkipsProvidersInCooldown() = runTest {
        val tracker = RateLimitCooldownTracker()
        tracker.recordRateLimited("gemini-flash", retryAfterMs = 60_000L)
        val router = FailoverRouter(tracker)
        var flashCalls = 0
        val outcome = router.run(
            candidates = listOf(
                FailoverRouter.Candidate<String>("gemini-flash") {
                    flashCalls++
                    Result.success("flash")
                },
                FailoverRouter.Candidate("groq") { Result.success("groq") }
            ),
            timeoutMsPerCandidate = 1_000
        ).getOrThrow()
        assertEquals(0, flashCalls)
        assertEquals(listOf("gemini-flash"), outcome.skippedProviders)
        assertEquals("groq", outcome.providerId)
    }

    @Test
    fun routerTimeoutFallsOverToNextCandidate() = runTest {
        val router = FailoverRouter(RateLimitCooldownTracker())
        val outcome = router.run(
            candidates = listOf(
                FailoverRouter.Candidate<String>("slow") {
                    delay(10_000)
                    Result.success("slow")
                },
                FailoverRouter.Candidate("fast") { Result.success("fast") }
            ),
            timeoutMsPerCandidate = 100
        ).getOrThrow()
        assertEquals("fast", outcome.value)
        assertEquals(listOf("slow", "fast"), outcome.attemptedProviders)
    }

    @Test
    fun routerReturnsExhaustedWhenAllCandidatesFail() = runTest {
        val router = FailoverRouter(RateLimitCooldownTracker())
        val result = router.run(
            candidates = listOf(
                FailoverRouter.Candidate<String>("a") { Result.failure(IllegalStateException("x")) },
                FailoverRouter.Candidate<String>("b") {
                    Result.failure(ProviderAttemptException("b", httpStatus = 503))
                }
            ),
            timeoutMsPerCandidate = 1_000
        )
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is FailoverRouter.ExhaustedException)
        assertEquals(
            listOf("a", "b"),
            (error as FailoverRouter.ExhaustedException).attemptedProviders
        )
    }

    @Test
    fun retryAfterParsingHandlesSecondsAndHttpDate() {
        assertEquals(120_000L, RateLimitCooldownTracker.parseRetryAfterMs("120", nowMs = 0L))
        assertEquals(null, RateLimitCooldownTracker.parseRetryAfterMs(null, nowMs = 0L))
        assertEquals(null, RateLimitCooldownTracker.parseRetryAfterMs(" ", nowMs = 0L))

        val now = Instant.parse("2026-12-10T10:00:00Z")
        val formatter = DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.ENGLISH)
            .withZone(ZoneOffset.UTC)
        val header = formatter.format(now.plusSeconds(90))
        val parsed = RateLimitCooldownTracker.parseRetryAfterMs(header, nowMs = now.toEpochMilli())
        assertTrue(parsed != null && parsed in 80_000L..100_000L)
    }

    @Test
    fun cooldownDefaultsAndSuccessClearing() {
        var now = 10_000L
        val tracker = RateLimitCooldownTracker(clockMs = { now })
        tracker.recordFailure("groq", httpStatus = 429, retryAfterMs = null)
        assertEquals(60_000L, tracker.cooldownRemainingMs("groq"))
        tracker.recordSuccess("groq")
        assertFalse(tracker.isCoolingDown("groq"))
        tracker.recordFailure("groq", httpStatus = 503, retryAfterMs = null)
        assertEquals(30_000L, tracker.cooldownRemainingMs("groq"))
        tracker.recordFailure("groq", httpStatus = 401, retryAfterMs = null)
        assertEquals(30_000L, tracker.cooldownRemainingMs("groq"))
        now += 30_001L
        assertFalse(tracker.isCoolingDown("groq"))
    }

    // ---------- Direct audio protocol ----------

    @Test
    fun directAudioParseAcceptsValidJson() {
        val parsed = DirectAudioProtocol.parseResponse(
            """{"raw_transcript":"mach den satz höflicher","action":"REPLACE_SELECTION","target":"Hallo!","text":"Sehr geehrte Damen und Herren,"}"""
        ).getOrThrow()
        assertEquals("mach den satz höflicher", parsed.rawTranscript)
        assertEquals(SttAction.REPLACE_SELECTION, parsed.action)
        assertEquals("Hallo!", parsed.target)
        assertEquals("Sehr geehrte Damen und Herren,", parsed.text)
    }

    @Test
    fun directAudioParseStripsThinkAndDefaultsActionToInsert() {
        val parsed = DirectAudioProtocol.parseResponse(
            """<think>überlegen</think>{"raw_transcript":"Hallo Welt","text":"Hallo Welt."}"""
        ).getOrThrow()
        assertEquals(SttAction.INSERT, parsed.action)
        assertEquals("", parsed.target)
        assertEquals("Hallo Welt.", parsed.text)
    }

    @Test
    fun directAudioParseRejectsBrokenJsonAndUnknownAction() {
        assertTrue(DirectAudioProtocol.parseResponse("kein json").isFailure)
        assertTrue(
            DirectAudioProtocol.parseResponse(
                """{"raw_transcript":"x","action":"DELETE_ALL","text":"y"}"""
            ).isFailure
        )
        assertTrue(
            DirectAudioProtocol.parseResponse(
                """{"action":"INSERT","text":"y"}"""
            ).isFailure
        )
    }

    @Test
    fun directAudioMimeTypeMapping() {
        assertEquals("audio/wav", DirectAudioProtocol.audioMimeTypeForExtension("wav"))
        assertEquals("audio/mp4", DirectAudioProtocol.audioMimeTypeForExtension(".M4A"))
        assertEquals("audio/ogg", DirectAudioProtocol.audioMimeTypeForExtension("ogg"))
        assertEquals("audio/ogg", DirectAudioProtocol.audioMimeTypeForExtension("opus"))
        assertEquals("audio/webm", DirectAudioProtocol.audioMimeTypeForExtension("webm"))
        assertEquals("audio/wav", DirectAudioProtocol.audioMimeTypeForExtension("xyz"))
    }

    // ---------- Cloud model directory ----------

    @Test
    fun groqModelDirectoryParsing() {
        val ids = CloudModelDirectory.parseGroqModelIds(
            """{"object":"list","data":[{"id":"whisper-large-v3-turbo"},{"id":"openai/gpt-oss-20b"},{"id":"whisper-large-v3-turbo"}]}"""
        )
        assertEquals(listOf("whisper-large-v3-turbo", "openai/gpt-oss-20b"), ids)
        assertTrue(CloudModelDirectory.parseGroqModelIds("kaputt").isEmpty())
        assertTrue(CloudModelDirectory.groqModelsUrl().endsWith("/openai/v1/models"))
    }

    @Test
    fun geminiModelDirectoryParsingStripsPrefix() {
        val ids = CloudModelDirectory.parseGeminiModelIds(
            """{"models":[{"name":"models/gemini-3.5-flash-lite"},{"name":"models/gemini-3.8-flash"}]}"""
        )
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), ids)
        assertTrue(
            CloudModelDirectory.geminiModelsUrl()
                .startsWith("https://generativelanguage.googleapis.com/v1beta/models")
        )
    }

    @Test
    fun preWarmUrlMappingIsPure() {
        assertEquals(
            "https://api.groq.com/",
            ConnectionPreWarmer.warmUrlForProvider(AiProviderType.GROQ_API, "")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/",
            ConnectionPreWarmer.warmUrlForProvider(AiProviderType.GEMINI_API, "")
        )
        assertEquals(
            null,
            ConnectionPreWarmer.warmUrlForProvider(AiProviderType.LOCAL_RULES, "")
        )
        assertEquals(
            "https://mein-server.example/",
            ConnectionPreWarmer.warmUrlForProvider(
                AiProviderType.OPENAI_COMPATIBLE,
                "https://mein-server.example/v1/chat/completions"
            )
        )
    }
}
