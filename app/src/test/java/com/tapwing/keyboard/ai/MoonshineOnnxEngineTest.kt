// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class MoonshineOnnxEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeHandle(
        private val transcriptProvider: (FloatArray, Int) -> String = { samples, _ -> "decoded:${samples.size}" }
    ) : MoonshineOnnxEngine.MoonshineRecognizerHandle {
        val decodeCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        @Volatile
        var lastSampleCount: Int = 0
        @Volatile
        var lastSampleRate: Int = 0

        override fun decode(samples: FloatArray, sampleRate: Int): String {
            decodeCalls.incrementAndGet()
            lastSampleCount = samples.size
            lastSampleRate = sampleRate
            return transcriptProvider(samples, sampleRate)
        }

        override fun release() {
            releaseCalls.incrementAndGet()
        }
    }

    private class FakeAdapter(
        private val info: MoonshineOnnxEngine.MoonshineRuntimeInfo = MoonshineOnnxEngine.MoonshineRuntimeInfo(
            sherpaVersion = "2.0.3",
            onnxRuntimeVersion = "1.28.2",
            hasDirectOrtJavaApi = false,
            hasOrtFlatbufferLoader = true,
            supportsTwoGraphSherpaMoonshineV2 = true,
            supportsFiveGraphMoonshineVoiceAssets = false
        ),
        private val handleFactory: () -> FakeHandle = { FakeHandle() }
    ) : MoonshineOnnxEngine.MoonshineRuntimeAdapter {
        val loadCalls = AtomicInteger(0)
        val createdHandles = mutableListOf<FakeHandle>()

        override fun runtimeInfo(): MoonshineOnnxEngine.MoonshineRuntimeInfo = info

        override fun load(
            spec: LocalModelCatalog.MoonshineModelSpec,
            modelDir: File,
            compatibility: MoonshineOnnxEngine.MoonshineCompatibility.Supported,
            threads: Int
        ): MoonshineOnnxEngine.MoonshineRecognizerHandle {
            loadCalls.incrementAndGet()
            return handleFactory().also { createdHandles += it }
        }
    }

    private fun createPinnedSherpaV2Spec(
        modelDir: File,
        id: String = "moonshine-v2-sherpa-test",
        encoderName: String = "encoder.ort",
        decoderName: String = "merged_decoder.ort"
    ): LocalModelCatalog.MoonshineModelSpec {
        val files = listOf(
            encoderName to "fake-encoder-bytes".toByteArray(),
            decoderName to "fake-decoder-bytes".toByteArray(),
            "tokens.txt" to "<blk> 0\na 1\n".toByteArray()
        ).map { (name, bytes) ->
            val file = File(modelDir, name)
            file.writeBytes(bytes)
            LocalModelCatalog.PinnedModelFile(
                fileName = name,
                exactSizeBytes = file.length(),
                sha256 = DownloadIntegrityVerifier.sha256Of(file)
            )
        }
        return LocalModelCatalog.MoonshineModelSpec(
            id = id,
            displayName = "Moonshine Test",
            sizeTier = "tiny",
            languageCode = "en",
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
            formatNote = "Test fixture"
        )
    }

    @Test
    fun catalogFiveGraphOrtModelsAreReportedIncompatibleWithSherpa203() {
        val adapter = FakeAdapter()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = MoonshineOnnxEngine.MoonshineEngineInstance(
                adapter = adapter,
                watchdogScope = scope,
                idleUnloadMs = 60_000L
            )
            val catalogSpec = LocalModelCatalog.moonshineModels.first()
            val compat = MoonshineOnnxEngine.assessCompatibility(catalogSpec, adapter.runtimeInfo())
            assertTrue("Expected Unsupported for 5-graph .ort catalog pack", compat is MoonshineOnnxEngine.MoonshineCompatibility.Unsupported)
            compat as MoonshineOnnxEngine.MoonshineCompatibility.Unsupported
            assertEquals(MoonshineOnnxEngine.MoonshineModelLayout.MOONSHINE_VOICE_FIVE_GRAPH_ORT, compat.layout)
            assertEquals("1.28.2", compat.ortVersion)
            assertTrue(compat.reason.contains("5-graph"))
            assertTrue(compat.reason.contains("OfflineMoonshineModelConfig"))

            val loadResult = runBlocking { engine.loadModel(catalogSpec, tempFolder.newFolder()) }
            assertTrue(loadResult.isFailure)
            assertTrue(loadResult.exceptionOrNull() is UnsupportedOperationException)
            assertEquals(0, adapter.loadCalls.get())
            assertNull(engine.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun twoGraphSherpaV2RequiresOrtLoaderAndPassesCompatibilityCheck() {
        val modelDir = tempFolder.newFolder()
        val spec = createPinnedSherpaV2Spec(modelDir)

        val supportedInfo = MoonshineOnnxEngine.MoonshineRuntimeInfo("2.0.3", "1.28.2", hasOrtFlatbufferLoader = true)
        val ok = MoonshineOnnxEngine.assessCompatibility(spec, supportedInfo)
        assertTrue(ok is MoonshineOnnxEngine.MoonshineCompatibility.Supported)
        ok as MoonshineOnnxEngine.MoonshineCompatibility.Supported
        assertEquals(MoonshineOnnxEngine.MoonshineModelLayout.SHERPA_V2_MERGED_GRAPH, ok.layout)
        assertEquals("encoder.ort", ok.encoderFile)
        assertEquals("merged_decoder.ort", ok.mergedDecoderFile)
        assertEquals("tokens.txt", ok.tokensFile)

        val noOrtInfo = supportedInfo.copy(hasOrtFlatbufferLoader = false)
        val rejected = MoonshineOnnxEngine.assessCompatibility(spec, noOrtInfo)
        assertTrue(rejected is MoonshineOnnxEngine.MoonshineCompatibility.Unsupported)
    }

    @Test
    fun integrityCheckRejectsMissingTamperedAndTraversalFilesBeforeNativeLoad() {
        val modelDir = tempFolder.newFolder()
        val spec = createPinnedSherpaV2Spec(modelDir)
        val adapter = FakeAdapter()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = MoonshineOnnxEngine.MoonshineEngineInstance(
                adapter = adapter,
                watchdogScope = scope,
                idleUnloadMs = 60_000L
            )

            // Tamper with encoder file
            File(modelDir, "encoder.ort").writeText("corrupted-encoder")
            val tampered = runBlocking { engine.loadModel(spec, modelDir) }
            assertTrue(tampered.isFailure)
            assertTrue(tampered.exceptionOrNull() is SecurityException)
            assertEquals(0, adapter.loadCalls.get())

            // Missing file
            File(modelDir, "tokens.txt").delete()
            val missing = runBlocking { engine.loadModel(spec, modelDir) }
            assertTrue(missing.isFailure)
            assertEquals(0, adapter.loadCalls.get())

            // Path traversal filename
            val traversalSpec = spec.copy(
                files = listOf(
                    LocalModelCatalog.PinnedModelFile("../escape.ort", 4L, "0".repeat(64))
                )
            )
            val traversal = MoonshineOnnxEngine.verifyPinnedFiles(traversalSpec, modelDir)
            assertTrue(traversal.isFailure)
            assertTrue(traversal.exceptionOrNull() is SecurityException)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun lazyLoadMutualEvictionAndScreenOffUnloadWorkDeterministically() = runBlocking {
        val modelDir = tempFolder.newFolder()
        val spec = createPinnedSherpaV2Spec(modelDir)
        val adapter = FakeAdapter()
        val evicted = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = MoonshineOnnxEngine.MoonshineEngineInstance(
                adapter = adapter,
                watchdogScope = scope,
                idleUnloadMs = 60_000L,
                onEvictOtherSlots = { evicted.incrementAndGet() }
            )

            // Strictly lazy: zero loads before explicit call
            assertEquals(0, adapter.loadCalls.get())
            assertNull(engine.loadedModelId)

            assertTrue(engine.loadModel(spec, modelDir).isSuccess)
            assertEquals(1, adapter.loadCalls.get())
            assertEquals(1, evicted.get())
            assertEquals(spec.id, engine.loadedModelId)

            // Repeated load reuses warm handle without reloading
            assertTrue(engine.loadModel(spec, modelDir).isSuccess)
            assertEquals(1, adapter.loadCalls.get())

            // Screen-off / blocking unload releases native handle immediately
            engine.unloadAllBlocking()
            assertNull(engine.loadedModelId)
            assertEquals(1, adapter.createdHandles.single().releaseCalls.get())

            // Reload after unload works cleanly
            assertTrue(engine.loadModel(spec, modelDir).isSuccess)
            assertEquals(2, adapter.loadCalls.get())
            engine.unloadIfModelBlocking("other-model-id")
            assertEquals(spec.id, engine.loadedModelId)
            engine.unloadIfModelBlocking(spec.id)
            assertNull(engine.loadedModelId)
            assertEquals(1, adapter.createdHandles[1].releaseCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun streamingSessionSlidingWindowFinishCancelAndDeferredUnloadDoNotLeak() = runBlocking {
        val modelDir = tempFolder.newFolder()
        val spec = createPinnedSherpaV2Spec(modelDir)
        val adapter = FakeAdapter(handleFactory = { FakeHandle { samples, _ -> "  hello   world ${samples.size}  " } })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val engine = MoonshineOnnxEngine.MoonshineEngineInstance(
                adapter = adapter,
                watchdogScope = scope,
                idleUnloadMs = 60_000L
            )
            val previews = mutableListOf<String>()
            val windowConfig = MoonshineOnnxEngine.MoonshineWindowConfig(
                sampleRate = 16_000,
                maxWindowMs = 1_000,
                stepMs = 100,
                minSpeechMs = 100,
                endOfSpeechTailMs = 100
            )

            // Finish path: bounded sliding window (<= 1s + 0.1s tail, never 30s)
            val session = engine.createStreamingSession(
                scope = scope,
                spec = spec,
                modelDir = modelDir,
                windowConfig = windowConfig,
                onPreview = { previews += it }
            ).getOrThrow()
            assertEquals(1, engine.activeSessionCount)

            // Feed 1.5s of audio -> buffer must cap at 1.0s (16_000 samples)
            session.offerSamples(FloatArray(8_000) { 0.1f })
            session.offerSamples(FloatArray(8_000) { 0.1f })
            session.offerSamples(FloatArray(8_000) { 0.1f })
            delay(50)

            // Request unload while session is active -> must defer release
            val firstHandle = adapter.createdHandles[0]
            engine.unloadAll()
            assertEquals(spec.id, engine.loadedModelId)
            assertEquals(0, firstHandle.releaseCalls.get())

            val finalTranscript = session.finish()
            assertEquals("hello world 17600", finalTranscript)
            assertEquals(17_600, firstHandle.lastSampleCount) // 16_000 window + 1_600 tail
            assertEquals(0, engine.activeSessionCount)
            // Deferred unload executes immediately once session releases
            assertNull(engine.loadedModelId)
            assertEquals(1, firstHandle.releaseCalls.get())

            // Cancel path: must decrement activeSessions once and trigger deferred unload
            val session2 = engine.createStreamingSession(
                scope = scope,
                spec = spec,
                modelDir = modelDir,
                windowConfig = windowConfig,
                onPreview = {}
            ).getOrThrow()
            assertEquals(1, engine.activeSessionCount)
            session2.offerSamples(FloatArray(3_200) { 0.05f })
            engine.unloadAll()
            session2.cancelAndJoin()
            // Calling cancel again must be idempotent
            session2.cancelAndJoin()
            assertEquals(0, engine.activeSessionCount)
            assertNull(engine.loadedModelId)
            assertEquals(1, adapter.createdHandles[1].releaseCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun slidingWindowBufferBoundsMemoryAndRespectsStepThreshold() {
        val config = MoonshineOnnxEngine.MoonshineWindowConfig(
            sampleRate = 100,
            maxWindowMs = 1_000, // 100 samples max
            stepMs = 400,        // 40 samples step
            minSpeechMs = 300,   // 30 samples min
            endOfSpeechTailMs = 100 // 10 samples tail
        )
        val buffer = MoonshineOnnxEngine.SlidingWindowPcmBuffer(config)
        assertFalse(buffer.shouldDecodePreview())

        buffer.append(FloatArray(20) { it.toFloat() })
        assertEquals(20, buffer.size)
        assertFalse(buffer.shouldDecodePreview())

        buffer.append(FloatArray(25) { (20 + it).toFloat() })
        assertEquals(45, buffer.size)
        assertTrue(buffer.shouldDecodePreview())

        val firstSnap = buffer.snapshot()
        assertEquals(45, firstSnap.size)
        assertEquals(0f, firstSnap.first(), 0.001f)
        assertEquals(44f, firstSnap.last(), 0.001f)
        assertFalse(buffer.shouldDecodePreview())

        // Overflow window: keep only the newest 100 samples
        buffer.append(FloatArray(120) { (100 + it).toFloat() })
        assertEquals(100, buffer.size)
        val capped = buffer.snapshot(extraTailSilenceSamples = config.endOfSpeechTailSamples)
        assertEquals(110, capped.size)
        assertEquals(120f, capped.first(), 0.001f)
        assertEquals(219f, capped[99], 0.001f)
        assertEquals(0f, capped.last(), 0.001f)
    }
}
