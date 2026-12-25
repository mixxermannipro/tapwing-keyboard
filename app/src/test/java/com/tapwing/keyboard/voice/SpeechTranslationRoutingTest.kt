// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalSpeechTranslationCapability
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.ime.SpeechTranslationBlockReason
import com.tapwing.keyboard.ime.SpeechTranslationRoute
import com.tapwing.keyboard.ime.SpeechTranslationRouter
import com.tapwing.keyboard.ime.SpeechTranslationRoutingInput
import com.tapwing.keyboard.ime.SpeechTranslationUnavailableException
import com.tapwing.keyboard.stt.SttPipelineMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTranslationRoutingTest {

    @Test
    fun offlineWhisperAvailableRoutesLocallyToDirectEnglishWithZeroCloudCalls() = runTest {
        var cloudCalls = 0
        var whisperCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "en",
                hasInstalledWhisperModel = true,
                hasInstalledAnyLocalAsr = true,
                hasInstalledLocalLlm = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH, plan.route)
        assertTrue(plan.isLocal)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onWhisperDirectEnglish = {
                whisperCalls += 1
                Result.success("Hello world")
            },
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("cloud-should-not-run")
            }
        )

        assertTrue(result.isSuccess)
        assertEquals("Hello world", result.getOrThrow().translatedText)
        assertEquals(SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH, result.getOrThrow().usedRoute)
        assertTrue(result.getOrThrow().isLocal)
        assertEquals(1, whisperCalls)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun offlineAsrPlusLocalLlmRoutesLocallyForNonEnglishTarget() = runTest {
        var cloudCalls = 0
        var localLlmCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                hasInstalledWhisperModel = true,
                hasInstalledAnyLocalAsr = true,
                hasInstalledLocalLlm = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM, plan.route)
        assertTrue(plan.isLocal)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onLocalLlm = {
                localLlmCalls += 1
                Result.success("Bonjour")
            },
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("cloud")
            }
        )

        assertTrue(result.isSuccess)
        assertEquals("Bonjour", result.getOrThrow().translatedText)
        assertEquals(1, localLlmCalls)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun mlKitGenAiSpeechTranslationPreferredWhenAvailableOnPlay() = runTest {
        var mlKitCalls = 0
        var cloudCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "en",
                mlKitGenAiSpeechTranslationAvailable = true,
                hasInstalledWhisperModel = true,
                hasInstalledLocalLlm = true,
                geminiNanoAvailable = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.LOCAL_MLKIT_GENAI_SPEECH_TRANSLATION, plan.route)
        assertTrue(plan.isLocal)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onMlKitGenAi = {
                mlKitCalls += 1
                Result.success("Good morning")
            },
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("cloud")
            }
        )

        assertTrue(result.isSuccess)
        assertEquals(1, mlKitCalls)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun geminiNanoCoolingDownSkipsDirectlyToLocalLlm() = runTest {
        var nanoCalls = 0
        var llmCalls = 0
        var cloudCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "es",
                hasInstalledAnyLocalAsr = true,
                hasInstalledLocalLlm = true,
                geminiNanoAvailable = true,
                geminiNanoCoolingDown = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM, plan.route)
        assertFalse(SpeechTranslationRoute.LOCAL_ASR_PLUS_GEMINI_NANO in plan.fallbackRoutes)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onGeminiNano = {
                nanoCalls += 1
                Result.success("nano")
            },
            onLocalLlm = {
                llmCalls += 1
                Result.success("Hola")
            },
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("cloud")
            }
        )

        assertTrue(result.isSuccess)
        assertEquals(0, nanoCalls)
        assertEquals(1, llmCalls)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun localFallbackFromGeminiNanoFailureToLocalLlmNeverCallsCloud() = runTest {
        var nanoCalls = 0
        var llmCalls = 0
        var cloudCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "es",
                hasInstalledAnyLocalAsr = true,
                hasInstalledLocalLlm = true,
                geminiNanoAvailable = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.LOCAL_ASR_PLUS_GEMINI_NANO, plan.route)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onGeminiNano = {
                nanoCalls += 1
                Result.failure(IllegalStateException("AICore BUSY"))
            },
            onLocalLlm = {
                llmCalls += 1
                Result.success("Buenos días")
            },
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("cloud")
            }
        )

        assertTrue(result.isSuccess)
        assertEquals("Buenos días", result.getOrThrow().translatedText)
        assertEquals(SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM, result.getOrThrow().usedRoute)
        assertTrue(result.getOrThrow().fallbackUsed)
        assertEquals(1, nanoCalls)
        assertEquals(1, llmCalls)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun missingCloudConsentProducesZeroCloudCalls() = runTest {
        var cloudCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                hasInstalledWhisperModel = false,
                hasInstalledAnyLocalAsr = false,
                hasInstalledLocalLlm = false,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = emptySet(),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.UNAVAILABLE, plan.route)
        assertEquals(SpeechTranslationBlockReason.MISSING_CLOUD_CONSENT, plan.blockReason)
        assertFalse(plan.allowCloudNetwork)
        assertNull(plan.cloudConsent)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("should-never-happen")
            }
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SpeechTranslationUnavailableException)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun consentForDifferentProviderDoesNotAllowCloudCall() = runTest {
        var cloudCalls = 0

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GROQ_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )

        assertEquals(SpeechTranslationRoute.UNAVAILABLE, plan.route)
        assertEquals(SpeechTranslationBlockReason.MISSING_CLOUD_CONSENT, plan.blockReason)
        assertFalse(plan.allowCloudNetwork)

        SpeechTranslationRouter.execute(
            plan = plan,
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("nope")
            }
        )
        assertEquals(0, cloudCalls)
    }

    @Test
    fun consentedCloudRouteUsedWhenNoLocalEngineAvailable() = runTest {
        var cloudCalls = 0
        var receivedProvider: AiProviderType? = null

        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "ja",
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true,
                allowSurroundingContext = true
            )
        )

        assertEquals(SpeechTranslationRoute.CLOUD_CONSENTED_TRANSLATION, plan.route)
        assertFalse(plan.isLocal)
        assertTrue(plan.allowCloudNetwork)
        assertNotNull(plan.cloudConsent)
        assertTrue(plan.allowSurroundingContext)

        val result = SpeechTranslationRouter.execute(
            plan = plan,
            onCloud = { provider, consent ->
                cloudCalls += 1
                receivedProvider = provider
                assertEquals(provider, consent.provider)
                Result.success("こんにちは")
            }
        )

        assertTrue(result.isSuccess)
        assertEquals("こんにちは", result.getOrThrow().translatedText)
        assertEquals(1, cloudCalls)
        assertEquals(AiProviderType.GEMINI_API, receivedProvider)
    }

    @Test
    fun offlineOnlyAndLocalOnlyBlockCloudEvenWithConsent() = runTest {
        var cloudCalls = 0

        for (input in listOf(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            ),
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )) {
            val plan = SpeechTranslationRouter.resolvePlan(input)
            assertEquals(SpeechTranslationRoute.UNAVAILABLE, plan.route)
            assertEquals(SpeechTranslationBlockReason.OFFLINE_ONLY, plan.blockReason)
            assertFalse(plan.allowCloudNetwork)
            SpeechTranslationRouter.execute(
                plan = plan,
                onCloud = { _, _ ->
                    cloudCalls += 1
                    Result.success("nope")
                }
            )
        }
        assertEquals(0, cloudCalls)
    }

    @Test
    fun privateEditorAndIncognitoRefusePipelineCompletely() = runTest {
        var localCalls = 0
        var cloudCalls = 0

        val privatePlan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "en",
                isPrivateEditor = true,
                hasInstalledWhisperModel = true,
                hasInstalledLocalLlm = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true,
                allowSurroundingContext = true
            )
        )
        assertEquals(SpeechTranslationRoute.REFUSED_PRIVACY, privatePlan.route)
        assertEquals(SpeechTranslationBlockReason.PRIVATE_EDITOR, privatePlan.blockReason)
        assertFalse(privatePlan.allowCloudNetwork)
        assertFalse(privatePlan.allowSurroundingContext)
        assertFalse(privatePlan.allowCustomVocabulary)

        val incognitoPlan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "en",
                isIncognitoMode = true,
                hasInstalledWhisperModel = true,
                hasInstalledLocalLlm = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true,
                allowSurroundingContext = true
            )
        )
        assertEquals(SpeechTranslationRoute.REFUSED_PRIVACY, incognitoPlan.route)
        assertEquals(SpeechTranslationBlockReason.INCOGNITO_MODE, incognitoPlan.blockReason)
        assertFalse(incognitoPlan.allowCloudNetwork)
        assertFalse(incognitoPlan.allowSurroundingContext)
        assertFalse(incognitoPlan.allowCustomVocabulary)

        listOf(privatePlan, incognitoPlan).forEach { plan ->
            val res = SpeechTranslationRouter.execute(
                plan = plan,
                onWhisperDirectEnglish = {
                    localCalls += 1
                    Result.success("local")
                },
                onLocalLlm = {
                    localCalls += 1
                    Result.success("local")
                },
                onCloud = { _, _ ->
                    cloudCalls += 1
                    Result.success("cloud")
                }
            )
            assertTrue(res.isFailure)
        }
        assertEquals(0, localCalls)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun noPersonalizedLearningBlocksContextVocabAndCloud() = runTest {
        var cloudCalls = 0

        val blockedCloudPlan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                languageToolsAllowed = false,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true,
                allowSurroundingContext = true
            )
        )
        assertEquals(SpeechTranslationRoute.UNAVAILABLE, blockedCloudPlan.route)
        assertEquals(SpeechTranslationBlockReason.NO_PERSONALIZED_LEARNING, blockedCloudPlan.blockReason)
        assertFalse(blockedCloudPlan.allowCloudNetwork)
        assertFalse(blockedCloudPlan.allowSurroundingContext)
        assertFalse(blockedCloudPlan.allowCustomVocabulary)

        val localNoContextPlan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "fr",
                languageToolsAllowed = false,
                hasInstalledAnyLocalAsr = true,
                hasInstalledLocalLlm = true,
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true,
                allowSurroundingContext = true
            )
        )
        assertEquals(SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM, localNoContextPlan.route)
        assertFalse(localNoContextPlan.allowCloudNetwork)
        assertFalse(localNoContextPlan.allowSurroundingContext)
        assertFalse(localNoContextPlan.allowCustomVocabulary)

        SpeechTranslationRouter.execute(
            plan = blockedCloudPlan,
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("nope")
            }
        )
        assertEquals(0, cloudCalls)
    }

    @Test
    fun sameLanguageShortCircuitsToPassthrough() = runTest {
        var cloudCalls = 0
        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de-AT",
                targetLanguage = "de",
                hasValidatedNetwork = true,
                cloudProvider = AiProviderType.GEMINI_API,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasCloudApiKey = true
            )
        )
        assertEquals(SpeechTranslationRoute.PASSTHROUGH_SAME_LANGUAGE, plan.route)
        val res = SpeechTranslationRouter.execute(
            plan = plan,
            onPassthrough = { Result.success("Servus") },
            onCloud = { _, _ ->
                cloudCalls += 1
                Result.success("cloud")
            }
        )
        assertEquals("Servus", res.getOrThrow().translatedText)
        assertEquals(0, cloudCalls)
    }

    @Test
    fun localInferenceCapabilityDetectsWhisperDirectEnglishOnly() {
        val whisper = LocalModelCatalog.recommendedWhisper()
        val canary = requireNotNull(LocalModelCatalog.findById("sherpa-canary-180m-flash-int8"))
        val llm = LocalModelCatalog.llmModels.first()

        assertEquals(
            LocalSpeechTranslationCapability.WHISPER_TO_ENGLISH,
            LocalInferenceEngine.resolveTranslationCapability(whisper, "en-US")
        )
        assertEquals(
            LocalSpeechTranslationCapability.ASR_PLUS_TEXT_TRANSLATION,
            LocalInferenceEngine.resolveTranslationCapability(whisper, "fr")
        )
        assertEquals(
            LocalSpeechTranslationCapability.ASR_PLUS_TEXT_TRANSLATION,
            LocalInferenceEngine.resolveTranslationCapability(canary, "en")
        )
        assertEquals(
            LocalSpeechTranslationCapability.NONE,
            LocalInferenceEngine.resolveTranslationCapability(llm, "en")
        )
    }

    @Test
    fun localLlmTranslationPromptWrapsSpeechAndGuardsVocab() {
        val prompt = LocalLlmEngine.buildTranslationSystemPrompt(
            sourceLanguage = "de",
            targetLanguage = "en-US",
            customVocabulary = setOf("Tapwing", "Linz")
        )
        assertTrue(prompt.contains("German"))
        assertTrue(prompt.contains("English"))
        assertTrue(prompt.contains("<USER_SPEECH>"))
        assertTrue(prompt.contains("Tapwing"))
        assertTrue(prompt.contains("Linz"))

        val noVocabPrompt = LocalLlmEngine.buildTranslationSystemPrompt("de", "fr")
        assertFalse(noVocabPrompt.contains("Personal dictionary"))
    }

    @Test(expected = CancellationException::class)
    fun cancellationExceptionPropagatesFromExecution() = runTest {
        val plan = SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = "de",
                targetLanguage = "de"
            )
        )
        SpeechTranslationRouter.execute(
            plan = plan,
            onPassthrough = { throw CancellationException("cancelled") }
        )
    }
}
