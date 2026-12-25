// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class MlKitGenAiSpeechRunnerTest {

    private class FakeAdapter(
        private val availability: MlKitSpeechAvailability = MlKitSpeechAvailability.AVAILABLE,
        private val eventsFactory: (Boolean) -> Flow<MlKitSpeechEvent> = {
            flow { emit(MlKitSpeechEvent.Completed) }
        }
    ) : MlKitSpeechStreamAdapter {
        var checkCalls = 0
        var warmupCalls = 0
        var stopCalls = 0
        var closeCalls = 0
        var lastIncludeWordTiming: Boolean? = null

        override suspend fun checkAvailability(): MlKitSpeechAvailability {
            checkCalls++
            return availability
        }

        override suspend fun warmup() {
            warmupCalls++
        }

        override fun recognitionEvents(includeWordTiming: Boolean): Flow<MlKitSpeechEvent> {
            lastIncludeWordTiming = includeWordTiming
            return eventsFactory(includeWordTiming)
        }

        override suspend fun stopRecognition() {
            stopCalls++
        }

        override fun close() {
            closeCalls++
        }
    }

    @Test
    fun streamsPartialsAndStitchesMultipleFinalSegmentsContinuously() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val adapter = FakeAdapter(
            eventsFactory = {
                flow {
                    emit(MlKitSpeechEvent.AudioLevel(7))
                    emit(MlKitSpeechEvent.PartialText("Ich wollte"))
                    emit(MlKitSpeechEvent.PartialText("Ich wollte dir sagen"))
                    emit(
                        MlKitSpeechEvent.FinalText(
                            text = "Ich wollte dir sagen",
                            wordTimings = listOf(MlKitSpeechEvent.WordTiming("Ich", 100L))
                        )
                    )
                    emit(MlKitSpeechEvent.PartialText("Dass wir starten"))
                    emit(MlKitSpeechEvent.FinalText("Dass wir starten"))
                    emit(MlKitSpeechEvent.Completed)
                }
            }
        )
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        val partials = mutableListOf<String>()
        val finals = mutableListOf<Pair<String, List<MlKitSpeechEvent.WordTiming>>>()
        val audioLevels = mutableListOf<Int>()
        var completedText: String? = null

        val result = runner.streamRecognition(
            locale = Locale.GERMAN,
            mode = MlKitSpeechMode.ADVANCED,
            includeWordTiming = true,
            onPartialText = { partials += it },
            onFinalSegment = { text, timings -> finals += text to timings },
            onAudioLevel = { audioLevels += it },
            onCompleted = { completedText = it }
        )

        assertTrue(result.isSuccess)
        assertEquals("Ich wollte dir sagen dass wir starten", result.getOrNull())
        assertEquals("Ich wollte dir sagen dass wir starten", completedText)
        assertEquals(
            listOf(
                "Ich wollte",
                "Ich wollte dir sagen",
                "Ich wollte dir sagen dass wir starten"
            ),
            partials
        )
        assertEquals(2, finals.size)
        assertEquals(listOf(MlKitSpeechEvent.WordTiming("Ich", 100L)), finals[0].second)
        assertEquals(listOf(7), audioLevels)
        assertEquals(true, adapter.lastIncludeWordTiming)
        assertEquals(1, adapter.warmupCalls)
        assertEquals(1, adapter.stopCalls)
        assertEquals(1, adapter.closeCalls)
    }

    @Test
    fun completedFlushesTrailingPartialText() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val adapter = FakeAdapter(
            eventsFactory = {
                flow {
                    emit(MlKitSpeechEvent.PartialText("Hello world"))
                    emit(MlKitSpeechEvent.Completed)
                }
            }
        )
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        val result = runner.streamRecognition(Locale.US)
        assertEquals("Hello world", result.getOrNull())
        assertEquals(1, adapter.closeCalls)
    }

    @Test
    fun cancellationStopsAndClosesStreamCleanlyAndRethrows() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val started = CompletableDeferred<Unit>()
        var upstreamCancelled = false
        val adapter = FakeAdapter(
            eventsFactory = {
                flow {
                    emit(MlKitSpeechEvent.PartialText("Listening"))
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } catch (ce: CancellationException) {
                        upstreamCancelled = true
                        throw ce
                    }
                }
            }
        )
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        var caughtCancellation = false
        val job = launch(dispatcher) {
            try {
                runner.streamRecognition(Locale.US)
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
        }
        started.await()
        job.cancel()
        advanceUntilIdle()

        assertTrue("CancellationException must propagate", caughtCancellation)
        assertTrue("Upstream Flow must be cancelled", upstreamCancelled)
        assertEquals(1, adapter.stopCalls)
        assertEquals(1, adapter.closeCalls)
    }

    @Test
    fun unavailableStatusSkipsWarmupAndReturnsFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val adapter = FakeAdapter(availability = MlKitSpeechAvailability.DOWNLOADABLE)
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        val result = runner.streamRecognition(Locale.US)

        assertTrue(result.isFailure)
        assertEquals(1, adapter.checkCalls)
        assertEquals(0, adapter.warmupCalls)
        assertEquals(1, adapter.closeCalls)
    }

    @Test
    fun errorWithoutTextFailsAndStopsCollectingFurtherEmissions() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var emissionAfterError = false
        val adapter = FakeAdapter(
            eventsFactory = {
                flow {
                    emit(
                        MlKitSpeechEvent.Error(
                            errorCode = GenAiException.ErrorCode.BUSY,
                            message = "AICore busy",
                            retryable = true
                        )
                    )
                    emissionAfterError = true
                    emit(MlKitSpeechEvent.PartialText("should not arrive"))
                }
            }
        )
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        val errors = mutableListOf<MlKitSpeechEvent.Error>()
        val partials = mutableListOf<String>()
        val result = runner.streamRecognition(
            locale = Locale.US,
            onPartialText = { partials += it },
            onError = { errors += it }
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is MlKitSpeechException)
        assertEquals(1, errors.size)
        assertTrue(errors.first().retryable)
        assertTrue(partials.isEmpty())
        assertFalse(emissionAfterError)
        assertEquals(1, adapter.closeCalls)
    }

    @Test
    fun errorAfterCapturedTextPreservesTranscript() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val adapter = FakeAdapter(
            eventsFactory = {
                flow {
                    emit(MlKitSpeechEvent.FinalText("Saved words"))
                    emit(
                        MlKitSpeechEvent.Error(
                            errorCode = GenAiException.ErrorCode.AUDIO_BUFFER_OVERFLOW,
                            message = "overflow",
                            retryable = true
                        )
                    )
                }
            }
        )
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        val result = runner.streamRecognition(Locale.US)
        assertTrue(result.isSuccess)
        assertEquals("Saved words", result.getOrNull())
    }

    @Test
    fun stopDelegatesToActiveAdapter() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val started = CompletableDeferred<Unit>()
        val adapter = FakeAdapter(
            eventsFactory = {
                flow {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
        )
        val runner = MlKitGenAiSpeechRunner(
            ioDispatcher = dispatcher,
            adapterFactory = { _, _ -> adapter }
        )

        val deferred = async(dispatcher) { runner.streamRecognition(Locale.US) }
        started.await()
        runner.stop()
        assertEquals(1, adapter.stopCalls)
        deferred.cancel()
        advanceUntilIdle()
    }

    @Test
    fun mapsFeatureStatusesResponsesAndRetryableErrors() {
        assertEquals(MlKitSpeechAvailability.AVAILABLE, MlKitGenAiSpeechRunner.mapFeatureStatus(FeatureStatus.AVAILABLE))
        assertEquals(MlKitSpeechAvailability.DOWNLOADABLE, MlKitGenAiSpeechRunner.mapFeatureStatus(FeatureStatus.DOWNLOADABLE))
        assertEquals(MlKitSpeechAvailability.DOWNLOADING, MlKitGenAiSpeechRunner.mapFeatureStatus(FeatureStatus.DOWNLOADING))
        assertEquals(MlKitSpeechAvailability.UNAVAILABLE, MlKitGenAiSpeechRunner.mapFeatureStatus(FeatureStatus.UNAVAILABLE))

        assertEquals(
            MlKitSpeechEvent.PartialText("hi"),
            MlKitGenAiSpeechRunner.mapResponse(SpeechRecognizerResponse.PartialTextResponse("hi"))
        )
        assertEquals(
            MlKitSpeechEvent.AudioLevel(4),
            MlKitGenAiSpeechRunner.mapResponse(SpeechRecognizerResponse.AudioLevelResponse(4))
        )
        assertEquals(
            MlKitSpeechEvent.Completed,
            MlKitGenAiSpeechRunner.mapResponse(SpeechRecognizerResponse.CompletedResponse)
        )
        assertEquals(
            MlKitSpeechEvent.FinalText(
                "hello",
                listOf(MlKitSpeechEvent.WordTiming("hello", 42L))
            ),
            MlKitGenAiSpeechRunner.mapResponse(
                SpeechRecognizerResponse.FinalTextResponse(
                    "hello",
                    listOf(SpeechRecognizerResponse.WordTiming("hello", 42L))
                )
            )
        )
        assertTrue(MlKitGenAiSpeechRunner.isRetryableErrorCode(GenAiException.ErrorCode.BUSY))
        assertTrue(MlKitGenAiSpeechRunner.isRetryableErrorCode(GenAiException.ErrorCode.AUDIO_BUFFER_OVERFLOW))
        assertFalse(MlKitGenAiSpeechRunner.isRetryableErrorCode(GenAiException.ErrorCode.NOT_SUPPORTED))
        assertEquals(MlKitSpeechMode.BASIC, MlKitGenAiSpeechRunner.selectPreferredMode(preferBasic = true))
        assertEquals(MlKitSpeechMode.ADVANCED, MlKitGenAiSpeechRunner.selectPreferredMode(preferBasic = false))
    }

    @Test
    fun policyPrefersMlKitStreamingOverLegacySpeechAndRespectsPrivacyAndCooldown() {
        val preferred = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                androidOnDeviceAvailable = true,
                androidSystemSpeechAvailable = true,
                mlKitGenAiSpeechAvailable = true
            )
        )
        assertTrue(preferred.preferMlKitGenAiSpeech)
        assertFalse(preferred.allowSystemSpeechFallback)
        assertTrue(preferred.diagnosticSummary.contains("prefer_mlkit_genai_speech"))

        val fallbackPreferred = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                androidOnDeviceAvailable = false,
                androidSystemSpeechAvailable = true,
                mlKitGenAiSpeechAvailable = true
            )
        )
        assertTrue(fallbackPreferred.preferMlKitGenAiSpeech)
        assertFalse(fallbackPreferred.allowSystemSpeechFallback)

        val blockedPrivate = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                isPrivateEditor = true,
                androidOnDeviceAvailable = true,
                mlKitGenAiSpeechAvailable = true
            )
        )
        assertFalse(blockedPrivate.preferMlKitGenAiSpeech)

        val blockedIncognito = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                isIncognitoMode = true,
                androidOnDeviceAvailable = true,
                mlKitGenAiSpeechAvailable = true
            )
        )
        assertFalse(blockedIncognito.preferMlKitGenAiSpeech)

        val coolingDown = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                androidOnDeviceAvailable = false,
                androidSystemSpeechAvailable = true,
                mlKitGenAiSpeechAvailable = true,
                sessionEngineFailures = mapOf(VoicePipelinePolicy.ENGINE_KEY_MLKIT_GENAI_SPEECH to 2)
            )
        )
        assertFalse(coolingDown.preferMlKitGenAiSpeech)
        assertTrue(coolingDown.allowSystemSpeechFallback)

        val cloudWins = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.BEST_QUALITY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                hasValidatedNetwork = true,
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true,
                mlKitGenAiSpeechAvailable = true
            )
        )
        assertFalse(cloudWins.preferMlKitGenAiSpeech)
        assertEquals(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE, cloudWins.finalEngine)
    }
}
