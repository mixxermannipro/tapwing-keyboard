// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.google.mlkit.genai.common.GenAiException
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.voice.InstalledVoiceModels
import com.tapwing.keyboard.voice.VoiceCleanupEngine
import com.tapwing.keyboard.voice.VoiceEngineFailureTracker
import com.tapwing.keyboard.voice.VoicePipelinePolicy
import com.tapwing.keyboard.voice.VoicePolicyInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

/** Unit tests for Gemini Nano BUSY / AICore quota instant local fallback (Issue #346). */
class GeminiNanoBusyQuotaFallbackTest {

    private val localLlmModel = LocalModelSpec(
        id = "qwen-local-llm-test",
        kind = LocalModelKind.LOCAL_LLM,
        displayName = "Local LLM Test",
        fileName = "llm.gguf",
        approxSizeMb = 500,
        minRamGb = 4,
        downloadUrl = "https://example.invalid/llm.gguf",
        repoUrl = "https://example.invalid/llm",
        summaryDe = "Local LLM Test",
        summaryEn = "Local LLM Test"
    )

    @Test
    fun busyExceptionTriggersSingleInstantLocalFallbackWithoutRetryStorm() = runBlocking {
        var nowMs = 10_000L
        var closeCount = 0
        val gate = NanoFallbackGate(
            clockMs = { nowMs },
            onFallbackActivated = { closeCount += 1 }
        )
        var nanoAttempts = 0
        var fallbackAttempts = 0

        val first = gate.executeOrLocalFallback(
            operation = {
                nanoAttempts += 1
                throw GenAiException("AICore busy", null, GenAiException.ErrorCode.BUSY)
            },
            localFallback = { err ->
                fallbackAttempts += 1
                assertEquals(GeminiNanoFallbackReason.BUSY, err.reason)
                assertEquals(GenAiException.ErrorCode.BUSY, err.errorCode)
                assertEquals(1, err.fallbackAttempt)
                "local-fallback-text"
            }
        )

        assertEquals("local-fallback-text", first.getOrNull())
        assertEquals(1, nanoAttempts)
        assertEquals(1, fallbackAttempts)
        assertEquals(1, closeCount)
        assertEquals(1, gate.fallbackTransitionCount())
        assertTrue(gate.isCoolingDown())
        assertEquals(GeminiNanoClient.DEFAULT_BUSY_COOLDOWN_MS, gate.cooldownRemainingMs())

        // Subsequent calls during cooldown short-circuit without touching AICore or looping.
        val second = gate.executeOrLocalFallback(
            operation = {
                nanoAttempts += 1
                "should-not-run"
            },
            localFallback = { err ->
                fallbackAttempts += 1
                assertEquals(GeminiNanoFallbackReason.BUSY, err.reason)
                "short-circuited-local"
            }
        )

        assertEquals("short-circuited-local", second.getOrNull())
        assertEquals(1, nanoAttempts)
        assertEquals(2, fallbackAttempts)
        assertEquals(1, closeCount)
        assertEquals(1, gate.fallbackTransitionCount())
        assertEquals(1, gate.shortCircuitedCallCount())

        // After cooldown expires, genuine responses pass through unchanged.
        nowMs += GeminiNanoClient.DEFAULT_BUSY_COOLDOWN_MS + 1L
        assertFalse(gate.isCoolingDown())

        val recovered = gate.executeOrLocalFallback(
            operation = {
                nanoAttempts += 1
                "genuine-nano-response"
            },
            localFallback = {
                fallbackAttempts += 1
                "unexpected-fallback"
            }
        )

        assertEquals("genuine-nano-response", recovered.getOrNull())
        assertEquals(2, nanoAttempts)
        assertEquals(2, fallbackAttempts)
        assertNull(gate.lastReason())
    }

    @Test
    fun quotaExceptionTriggersQuotaCooldownAndRespectsServerRetryDelay() = runBlocking {
        var nowMs = 5_000L
        var closeCount = 0
        val gate = NanoFallbackGate(
            clockMs = { nowMs },
            onFallbackActivated = { closeCount += 1 }
        )
        var nanoAttempts = 0
        var fallbackAttempts = 0

        val result = gate.executeOrLocalFallback(
            operation = {
                nanoAttempts += 1
                throw GenAiException(
                    "Battery quota exceeded",
                    null,
                    GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
                    Duration.ofSeconds(42)
                )
            },
            localFallback = { err ->
                fallbackAttempts += 1
                assertEquals(GeminiNanoFallbackReason.QUOTA_EXCEEDED, err.reason)
                assertEquals(42_000L, err.cooldownMs)
                "local-rules-text"
            }
        )

        assertEquals("local-rules-text", result.getOrNull())
        assertEquals(1, nanoAttempts)
        assertEquals(1, fallbackAttempts)
        assertEquals(1, closeCount)
        assertEquals(42_000L, gate.cooldownRemainingMs())

        nowMs += 41_999L
        assertTrue(gate.isCoolingDown())
        nowMs += 2L
        assertFalse(gate.isCoolingDown())
    }

    @Test
    fun genuineSuccessNeverTriggersFallbackOrCooldown() = runBlocking {
        var closeCount = 0
        val gate = NanoFallbackGate(onFallbackActivated = { closeCount += 1 })
        var fallbackAttempts = 0

        val result = gate.executeOrLocalFallback(
            operation = { "Cleaned sentence." },
            localFallback = {
                fallbackAttempts += 1
                "fallback"
            }
        )

        assertEquals("Cleaned sentence.", result.getOrNull())
        assertEquals(0, fallbackAttempts)
        assertEquals(0, closeCount)
        assertEquals(0, gate.fallbackTransitionCount())
        assertFalse(gate.isCoolingDown())
        assertNull(gate.lastReason())
    }

    @Test
    fun classifyFailureHandlesErrorCodesWrappedCausesAndIgnoresUnrelatedErrors() {
        val busy = GeminiNanoClient.classifyFailure(
            GenAiException("busy", null, GenAiException.ErrorCode.BUSY)
        )
        assertEquals(GeminiNanoFallbackReason.BUSY, busy?.reason)

        val maxTurns = GeminiNanoClient.classifyFailure(
            GenAiException("limit", null, GenAiException.ErrorCode.MAX_TURNS_EXCEEDED)
        )
        assertEquals(GeminiNanoFallbackReason.QUOTA_EXCEEDED, maxTurns?.reason)

        val background = GeminiNanoClient.classifyFailure(
            GenAiException("bg", null, GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED)
        )
        assertEquals(GeminiNanoFallbackReason.BACKGROUND_BLOCKED, background?.reason)

        val wrapped = GeminiNanoClient.classifyFailure(
            IllegalStateException(
                "wrapper",
                GenAiException("busy nested", null, GenAiException.ErrorCode.BUSY)
            )
        )
        assertEquals(GeminiNanoFallbackReason.BUSY, wrapped?.reason)

        val aicoreMessage = GeminiNanoClient.classifyFailure(
            RuntimeException("AICore quota exceeded for caller")
        )
        assertEquals(GeminiNanoFallbackReason.QUOTA_EXCEEDED, aicoreMessage?.reason)

        assertNull(
            GeminiNanoClient.classifyFailure(
                GenAiException("too large", null, GenAiException.ErrorCode.REQUEST_TOO_LARGE)
            )
        )
        assertNull(GeminiNanoClient.classifyFailure(IllegalStateException("Unparsable VoiceEditPlan response")))
        assertNull(GeminiNanoClient.classifyFailure(CancellationException("cancelled")))
    }

    @Test
    fun cancellationAndNonQuotaErrorsDoNotStartCooldown() = runBlocking {
        val gate = NanoFallbackGate()
        var cancelledPropagated = false
        try {
            gate.runWithFallback<String> { throw CancellationException("job cancelled") }
        } catch (_: CancellationException) {
            cancelledPropagated = true
        }
        assertTrue(cancelledPropagated)
        assertFalse(gate.isCoolingDown())
        assertEquals(0, gate.fallbackTransitionCount())

        val badReq = gate.runWithFallback<String> {
            throw GenAiException("too large", null, GenAiException.ErrorCode.REQUEST_TOO_LARGE)
        }
        assertTrue(badReq.isFailure)
        assertFalse(badReq.exceptionOrNull() is GeminiNanoFallbackException)
        assertFalse(gate.isCoolingDown())
        assertEquals(0, gate.fallbackTransitionCount())
    }

    @Test
    fun retryDelayClampsToSafeBounds() {
        val tiny = NanoFallbackClassification(GeminiNanoFallbackReason.BUSY, GenAiException.ErrorCode.BUSY, 50L)
        assertEquals(GeminiNanoClient.MIN_COOLDOWN_MS, GeminiNanoClient.computeCooldownMs(tiny))

        val huge = NanoFallbackClassification(
            GeminiNanoFallbackReason.QUOTA_EXCEEDED,
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
            9_999_999L
        )
        assertEquals(GeminiNanoClient.MAX_COOLDOWN_MS, GeminiNanoClient.computeCooldownMs(huge))

        val none = NanoFallbackClassification(GeminiNanoFallbackReason.QUOTA_EXCEEDED, null, null)
        assertEquals(GeminiNanoClient.DEFAULT_QUOTA_COOLDOWN_MS, GeminiNanoClient.computeCooldownMs(none))
    }

    @Test
    fun voicePipelinePolicyFallsBackLocallyWhenGeminiNanoIsCoolingDown() {
        val healthyPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                geminiNanoAvailable = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(localLlmModel = localLlmModel)
            )
        )
        assertEquals(VoiceCleanupEngine.GEMINI_NANO, healthyPlan.cleanupEngine)

        val cooldownFlagPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                geminiNanoAvailable = true,
                geminiNanoCooldownActive = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(localLlmModel = localLlmModel)
            )
        )
        assertEquals(VoiceCleanupEngine.LOCAL_LLM, cooldownFlagPlan.cleanupEngine)
        assertTrue(cooldownFlagPlan.diagnosticSummary.contains("gemini_nano_cooldown_local_fallback"))

        val rulesFallbackPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                geminiNanoAvailable = true,
                geminiNanoCooldownActive = true,
                totalRamGb = 8
            )
        )
        assertEquals(VoiceCleanupEngine.LOCAL_RULES_ONLY, rulesFallbackPlan.cleanupEngine)

        // Failure tracker using ENGINE_KEY_GEMINI_NANO also routes to local fallback cleanly.
        var nowMs = 1_000L
        val tracker = VoiceEngineFailureTracker(failureCooldownMs = 60_000L, clockMs = { nowMs })
        tracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_GEMINI_NANO)
        tracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_GEMINI_NANO)

        val trackedPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                geminiNanoAvailable = true,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(localLlmModel = localLlmModel),
                sessionEngineFailures = tracker.snapshot()
            )
        )
        assertEquals(VoiceCleanupEngine.LOCAL_LLM, trackedPlan.cleanupEngine)
        assertTrue(trackedPlan.diagnosticSummary.contains("gemini_nano_cooldown_local_fallback"))

        // Privacy gates remain intact even if Gemini Nano is healthy and cloud is configured.
        val privatePlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                isPrivateEditor = true,
                geminiNanoAvailable = true,
                hasValidatedNetwork = true,
                consentedCloudProviders = setOf(AiProviderType.GROQ_API.name),
                cleanupProvider = AiProviderType.GROQ_API,
                hasCleanupCloudKey = true,
                totalRamGb = 8
            )
        )
        assertEquals(VoiceCleanupEngine.LOCAL_RULES_ONLY, privatePlan.cleanupEngine)
        assertNotNull(privatePlan.privacyPolicy)
        assertFalse(privatePlan.privacyPolicy.cloudCleanupAllowed)
    }
}
