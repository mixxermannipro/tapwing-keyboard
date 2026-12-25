// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.DownloadIntegrityVerifier
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.MoonshineOnnxEngine
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MoonshineTwoPassIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sherpa203Runtime = MoonshineOnnxEngine.MoonshineRuntimeInfo(
        sherpaVersion = "2.0.3",
        onnxRuntimeVersion = "1.28.2",
        hasDirectOrtJavaApi = false,
        hasOrtFlatbufferLoader = true,
        supportsTwoGraphSherpaMoonshineV2 = true,
        supportsFiveGraphMoonshineVoiceAssets = false
    )

    private val offlineDeModel = LocalModelSpec(
        id = "sherpa-de-offline-test",
        kind = LocalModelKind.SHERPA_TRANSDUCER,
        displayName = "Offline DE Test",
        fileName = "offline-de",
        approxSizeMb = 120,
        minRamGb = 3,
        downloadUrl = "https://example.invalid/offline-de.tar.bz2",
        repoUrl = "https://example.invalid/offline-de",
        summaryDe = "Offline DE Test",
        summaryEn = "Offline DE Test",
        supportedLanguages = setOf("de"),
        supportsMultilingualCodeSwitching = false
    )

    private val streamingDeModel = LocalModelSpec(
        id = "sherpa-streaming-de-test",
        kind = LocalModelKind.SHERPA_STREAMING,
        displayName = "Streaming DE Test",
        fileName = "streaming-de",
        approxSizeMb = 65,
        minRamGb = 3,
        downloadUrl = "https://example.invalid/streaming-de.tar.bz2",
        repoUrl = "https://example.invalid/streaming-de",
        summaryDe = "Streaming DE Test",
        summaryEn = "Streaming DE Test",
        supportedLanguages = setOf("de"),
        supportsStreaming = true,
        supportsMultilingualCodeSwitching = false
    )

    private fun createVerifiedTwoGraphMoonshine(
        dir: File,
        id: String = "moonshine-v2-sherpa-test-de",
        languageCode: String = "de"
    ): LocalModelCatalog.MoonshineModelSpec {
        val files = listOf(
            "encoder.ort" to "encoder-payload-$languageCode".toByteArray(),
            "merged_decoder.ort" to "decoder-payload-$languageCode".toByteArray(),
            "tokens.txt" to "<blk> 0\na 1\n".toByteArray()
        ).map { (name, bytes) ->
            val file = File(dir, name)
            file.writeBytes(bytes)
            LocalModelCatalog.PinnedModelFile(
                fileName = name,
                exactSizeBytes = file.length(),
                sha256 = DownloadIntegrityVerifier.sha256Of(file)
            )
        }
        return LocalModelCatalog.MoonshineModelSpec(
            id = id,
            displayName = "Moonshine Test ($languageCode)",
            sizeTier = "tiny",
            languageCode = languageCode,
            format = "Sherpa 2-graph",
            commitSha = "0123456789abcdef0123456789abcdef01234567",
            baseRepoUrl = "https://example.invalid/base",
            repoUrl = "https://example.invalid/repo",
            baseDirPath = "model/test",
            files = files,
            totalSizeBytes = files.sumOf { it.exactSizeBytes },
            licenseName = "MIT",
            licenseUrl = "https://github.com/moonshine-ai/moonshine/blob/main/LICENSE",
            attributionNotice = "Moonshine AI",
            commercialUseNote = "Permitted (MIT)",
            formatNote = "Unit test fixture"
        )
    }

    @Test
    fun verifiedTwoGraphMoonshineSelectedDeterministicallyForCataloguedLocale() {
        val modelDir = tempFolder.newFolder("moonshine-de")
        val spec = createVerifiedTwoGraphMoonshine(modelDir, languageCode = "de")

        val input = VoicePolicyInput(
            processingMode = VoiceProcessingMode.OFFLINE_ONLY,
            writingMode = VoiceDictationMode.NATURAL_CLEANUP,
            activeLocale = "de-AT",
            totalRamGb = 8,
            installedModels = InstalledVoiceModels(
                offlineSpeechModel = offlineDeModel,
                moonshineModel = spec,
                moonshineModelDir = modelDir
            ),
            moonshineRuntimeInfo = sherpa203Runtime
        )

        val planA = VoicePipelinePolicy.createPlan(input)
        val planB = VoicePipelinePolicy.createPlan(input)

        assertEquals(VoicePreviewEngine.MOONSHINE_STREAMING, planA.previewEngine)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, planA.finalEngine)
        assertEquals(listOf(VoiceFinalEngine.LOCAL_OFFLINE_STT, VoiceFinalEngine.REUSE_PREVIEW), planA.fallbackChain)
        assertEquals(spec.id, planA.preferredMoonshineModelId)
        assertEquals(planA, planB)

        val previewOnlyPlan = VoicePipelinePolicy.createPlan(
            input.copy(
                installedModels = InstalledVoiceModels(
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                )
            )
        )
        assertEquals(VoicePreviewEngine.MOONSHINE_STREAMING, previewOnlyPlan.previewEngine)
        assertEquals(VoiceFinalEngine.REUSE_PREVIEW, previewOnlyPlan.finalEngine)
        assertEquals(spec.id, previewOnlyPlan.preferredMoonshineModelId)
    }

    @Test
    fun sherpaStreamingTakesPrecedenceOverMoonshineWhenBothAreHealthy() {
        val modelDir = tempFolder.newFolder("moonshine-de-precedence")
        val spec = createVerifiedTwoGraphMoonshine(modelDir, languageCode = "de")

        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                installedModels = InstalledVoiceModels(
                    streamingModel = streamingDeModel,
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )

        assertEquals(VoicePreviewEngine.SHERPA_STREAMING, plan.previewEngine)
        assertEquals(streamingDeModel.id, plan.preferredStreamingModelId)
    }

    @Test
    fun incompatibleFiveGraphCatalogPackFailsClosedAndFallsBackToLocalCascade() {
        val modelDir = tempFolder.newFolder("moonshine-five-graph")
        val catalogSpec = LocalModelCatalog.moonshineModels.first { it.languageCode == "de" }

        val verifyResult = LocalInferenceEngine.verifyMoonshineModel(catalogSpec, modelDir, sherpa203Runtime)
        assertTrue(verifyResult.isFailure)
        assertTrue(verifyResult.exceptionOrNull() is UnsupportedOperationException)

        val plan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = catalogSpec,
                    moonshineModelDir = modelDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )

        assertEquals(VoicePreviewEngine.INCREMENTAL_LOCAL_STT, plan.previewEngine)
        assertEquals(VoiceFinalEngine.LOCAL_OFFLINE_STT, plan.finalEngine)
        assertNull(plan.preferredMoonshineModelId)
        assertTrue(plan.diagnosticSummary.contains("moonshine_skipped:incompatible"))
    }

    @Test
    fun integrityFailureBlocksMoonshineInBothPolicyAndInferenceEngine() = runBlocking {
        val modelDir = tempFolder.newFolder("moonshine-tampered")
        val spec = createVerifiedTwoGraphMoonshine(modelDir, languageCode = "de")

        // Tamper with pinned encoder file
        File(modelDir, "encoder.ort").writeText("tampered-encoder-bytes")

        val verifyTampered = LocalInferenceEngine.verifyMoonshineModel(spec, modelDir, sherpa203Runtime)
        assertTrue(verifyTampered.isFailure)
        assertTrue(verifyTampered.exceptionOrNull() is SecurityException)

        val warmTampered = LocalInferenceEngine.warmMoonshineModel(spec, modelDir)
        assertTrue(warmTampered.isFailure)

        val wav = File(modelDir, "sample.wav").apply { writeBytes(ByteArray(128)) }
        val transcribeTampered = LocalInferenceEngine.transcribeMoonshineWav(wav.absolutePath, spec, modelDir)
        assertTrue(transcribeTampered.isFailure)

        val planTampered = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.INCREMENTAL_LOCAL_STT, planTampered.previewEngine)
        assertNull(planTampered.preferredMoonshineModelId)
        assertTrue(planTampered.diagnosticSummary.contains("moonshine_skipped:integrity_failed"))

        // Missing file must also fail closed
        File(modelDir, "tokens.txt").delete()
        val verifyMissing = LocalInferenceEngine.verifyMoonshineModel(spec, modelDir, sherpa203Runtime)
        assertTrue(verifyMissing.isFailure)

        // Path traversal must fail closed even when required layout filenames are present
        val traversalSpec = spec.copy(
            files = listOf(LocalModelCatalog.PinnedModelFile("../escape.ort", 4L, "0".repeat(64))) + spec.files
        )
        val verifyTraversal = LocalInferenceEngine.verifyMoonshineModel(traversalSpec, modelDir, sherpa203Runtime)
        assertTrue(verifyTraversal.isFailure)
        val traversalEx = verifyTraversal.exceptionOrNull()
        assertTrue(traversalEx is SecurityException)
        assertTrue(traversalEx?.message?.contains("Unsafe model filename") == true)
    }

    @Test
    fun localeRoutingAllowsOnlyCataloguedMatchingLocalesAndExcludesUkrainian() {
        val ukDir = tempFolder.newFolder("moonshine-uk")
        val ukSpec = createVerifiedTwoGraphMoonshine(ukDir, id = "moonshine-rogue-uk", languageCode = "uk")
        val ukPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "uk-UA",
                installedModels = InstalledVoiceModels(
                    moonshineModel = ukSpec,
                    moonshineModelDir = ukDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.NONE, ukPlan.previewEngine)
        assertNull(ukPlan.preferredMoonshineModelId)
        assertTrue(ukPlan.diagnosticSummary.contains("moonshine_skipped:locale_unsupported"))

        val enDir = tempFolder.newFolder("moonshine-en")
        val enSpec = createVerifiedTwoGraphMoonshine(enDir, id = "moonshine-test-en", languageCode = "en")
        val mismatchPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = enSpec,
                    moonshineModelDir = enDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertNull(mismatchPlan.preferredMoonshineModelId)
        assertTrue(mismatchPlan.diagnosticSummary.contains("moonshine_skipped:locale_unsupported"))

        val matchedPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "en-US",
                installedModels = InstalledVoiceModels(
                    moonshineModel = enSpec,
                    moonshineModelDir = enDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.MOONSHINE_STREAMING, matchedPlan.previewEngine)
        assertEquals(enSpec.id, matchedPlan.preferredMoonshineModelId)
    }

    @Test
    fun missingModelDirectoryAndCooldownSkipMoonshineCleanly() {
        val modelDir = tempFolder.newFolder("moonshine-cooldown")
        val spec = createVerifiedTwoGraphMoonshine(modelDir, languageCode = "de")

        val missingDirPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = null
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertNull(missingDirPlan.preferredMoonshineModelId)
        assertTrue(missingDirPlan.diagnosticSummary.contains("moonshine_skipped:missing_dir"))

        var nowMs = 10_000L
        val tracker = VoiceEngineFailureTracker(failureCooldownMs = 60_000L, clockMs = { nowMs })
        tracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_MOONSHINE_STREAMING)
        tracker.recordFailure(VoicePipelinePolicy.ENGINE_KEY_MOONSHINE_STREAMING)

        val coolingPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                ),
                sessionEngineFailures = tracker.snapshot(),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.INCREMENTAL_LOCAL_STT, coolingPlan.previewEngine)
        assertNull(coolingPlan.preferredMoonshineModelId)
        assertTrue(coolingPlan.diagnosticSummary.contains("moonshine_skipped:cooling_down"))

        nowMs += 65_000L
        val recoveredPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                ),
                sessionEngineFailures = tracker.snapshot(),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.MOONSHINE_STREAMING, recoveredPlan.previewEngine)
        assertEquals(spec.id, recoveredPlan.preferredMoonshineModelId)
    }

    @Test
    fun thermalSevereAndDirectAudioPreserveBatteryAndNoFlickerContracts() {
        val modelDir = tempFolder.newFolder("moonshine-limits")
        val spec = createVerifiedTwoGraphMoonshine(modelDir, languageCode = "de")

        val hotPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                activeLocale = "de-DE",
                thermalState = VoiceThermalState.SEVERE,
                totalRamGb = 8,
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                ),
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.MOONSHINE_STREAMING, hotPlan.previewEngine)
        assertEquals(VoiceFinalEngine.REUSE_PREVIEW, hotPlan.finalEngine)
        assertEquals("thermal_severe", hotPlan.resourceLimits.skipSecondPassReason)

        val directPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.AUTOMATIC,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP,
                sttPipelineMode = SttPipelineMode.RAMBLER_DIRECT_AUDIO,
                activeLocale = "de-DE",
                hasValidatedNetwork = true,
                installedModels = InstalledVoiceModels(
                    offlineSpeechModel = offlineDeModel,
                    moonshineModel = spec,
                    moonshineModelDir = modelDir
                ),
                consentedCloudProviders = setOf(AiProviderType.GEMINI_API.name),
                primaryCloudAudioProvider = AiProviderType.GEMINI_API,
                hasPrimaryCloudAudioKey = true,
                hasGeminiApiKey = true,
                moonshineRuntimeInfo = sherpa203Runtime
            )
        )
        assertEquals(VoicePreviewEngine.NONE, directPlan.previewEngine)
        assertEquals(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE, directPlan.finalEngine)
    }

    @Test
    fun unloadAllClearsLoadedStateCleanlyAndDefaultsRemainBackwardsCompatible() = runBlocking {
        val defaultPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceProcessingMode.OFFLINE_ONLY,
                writingMode = VoiceDictationMode.NATURAL_CLEANUP
            )
        )
        assertNull(defaultPlan.preferredMoonshineModelId)

        LocalInferenceEngine.unloadAll()
        LocalInferenceEngine.unloadAllBlocking()
        assertNull(MoonshineOnnxEngine.loadedModelId)
    }
}
