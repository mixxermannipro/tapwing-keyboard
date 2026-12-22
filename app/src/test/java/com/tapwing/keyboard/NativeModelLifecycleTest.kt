// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.NativeEngineSlotController
import com.tapwing.keyboard.ai.NativeModelMemoryGuard
import com.tapwing.keyboard.ai.NativeModelSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NativeModelLifecycleTest {

    private val gib = 1024L * 1024L * 1024L

    @Test
    fun memoryGuardRejectsModelsAboveDeviceRamWithClearMessage() {
        val ram4GbReported = (3.65 * gib).toLong()
        val ram8GbReported = (7.40 * gib).toLong()

        assertTrue(NativeModelMemoryGuard.hasEnoughRam(ram4GbReported, 4))
        assertFalse(NativeModelMemoryGuard.hasEnoughRam(ram4GbReported, 6))
        assertFalse(NativeModelMemoryGuard.hasEnoughRam(ram4GbReported, 8))
        assertTrue(NativeModelMemoryGuard.hasEnoughRam(ram8GbReported, 8))

        val heavySpec = LocalModelCatalog.llmModels.first { it.minRamGb >= 6 }
        val err = runCatching {
            NativeModelMemoryGuard.requireSufficientRam(heavySpec, totalRamBytes = ram4GbReported)
        }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message.orEmpty().contains("RAM"))
        assertTrue(err.message.orEmpty().contains("${heavySpec.minRamGb} GB"))
    }

    @Test
    fun singleHeavyModelPolicyEvictsOtherSlotsBeforeLoading() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val events = mutableListOf<String>()
            lateinit var llmSlot: NativeEngineSlotController
            lateinit var sherpaSlot: NativeEngineSlotController

            llmSlot = NativeEngineSlotController(
                slot = NativeModelSlot.LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onReleaseNative = { events += "release:llm" },
                onEvictOtherSlots = { sherpaSlot.unloadAllBlocking() }
            )
            sherpaSlot = NativeEngineSlotController(
                slot = NativeModelSlot.SHERPA_OFFLINE,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onReleaseNative = { events += "release:sherpa" },
                onEvictOtherSlots = { llmSlot.unloadAllBlocking() }
            )

            sherpaSlot.withLoadedModel(
                modelId = "sherpa-1",
                loadNative = { events += "load:sherpa" },
                block = { "ok" }
            )
            assertEquals("sherpa-1", sherpaSlot.loadedModelId)
            assertNull(llmSlot.loadedModelId)

            llmSlot.withLoadedModel(
                modelId = "llm-1",
                loadNative = { events += "load:llm" },
                block = { "ok" }
            )
            assertNull(sherpaSlot.loadedModelId)
            assertEquals("llm-1", llmSlot.loadedModelId)
            assertEquals(listOf("load:sherpa", "release:sherpa", "load:llm"), events)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun blockingUnloadCancelsActiveInferenceAndWaitsBeforeReturning(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val inferenceStarted = CompletableDeferred<Unit>()
            val cancelSignal = CountDownLatch(1)
            val released = AtomicBoolean(false)
            val cancelCalls = AtomicInteger(0)

            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onCancelNativeInference = {
                    cancelCalls.incrementAndGet()
                    cancelSignal.countDown()
                },
                onReleaseNative = {
                    released.set(true)
                }
            )

            val inferJob = async(Dispatchers.IO) {
                slot.withLoadedModel(
                    modelId = "/models/test.gguf",
                    loadNative = {},
                    block = {
                        inferenceStarted.complete(Unit)
                        // Simulate blocking JNI call that unblocks when nativeCancelGenerate() fires
                        cancelSignal.await(3, TimeUnit.SECONDS)
                        "partial"
                    }
                )
            }

            inferenceStarted.await()
            assertFalse(released.get())

            // Simulates LocalModelManager.deleteModelBlocking() awaiting unload before file.delete()
            slot.unloadIfModelBlocking("/models/test.gguf")

            assertTrue("Model must be fully released before delete proceeds", released.get())
            assertNull(slot.loadedModelId)
            assertTrue("nativeCancelGenerate must have been invoked", cancelCalls.get() >= 1)
            assertEquals("partial", inferJob.await())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nonBlockingUnloadDuringInferenceDefersReleaseToFinally() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val inferenceStarted = CompletableDeferred<Unit>()
            val allowFinish = CountDownLatch(1)
            val released = AtomicBoolean(false)

            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.WHISPER,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onReleaseNative = { released.set(true) }
            )

            val inferJob = async(Dispatchers.IO) {
                slot.withLoadedModel(
                    modelId = "/models/whisper.bin",
                    loadNative = {},
                    block = {
                        inferenceStarted.complete(Unit)
                        allowFinish.await(3, TimeUnit.SECONDS)
                        "transcript"
                    }
                )
            }

            inferenceStarted.await()
            // Request non-blocking unload (e.g. onTrimMemory) while inference is active
            slot.unloadAllNonBlocking()
            assertFalse("Must not release while inference holds native resources", released.get())

            allowFinish.countDown()
            assertEquals("transcript", inferJob.await())
            assertTrue("Deferred pendingUnload must release immediately in finally", released.get())
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun timeoutWatcherActivelyCancelsBlockingNativeCall() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val cancelLatch = CountDownLatch(1)
            val cancelInvoked = AtomicBoolean(false)
            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onCancelNativeInference = {
                    cancelInvoked.set(true)
                    cancelLatch.countDown()
                }
            )

            val result = runCatching {
                slot.withLoadedModel(
                    modelId = "/models/slow.gguf",
                    timeoutMs = 80L,
                    loadNative = {},
                    block = {
                        cancelLatch.await(3, TimeUnit.SECONDS)
                        "late-output"
                    }
                )
            }

            assertTrue("Timeout watcher must invoke native cancel", cancelInvoked.get())
            assertTrue("Timed out inference must fail", result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("timeout", ignoreCase = true))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun idleUnloadTimerReleasesModelAfterInactivity() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val released = CompletableDeferred<Unit>()
            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.SHERPA_OFFLINE,
                idleUnloadMs = 60L,
                watchdogScope = scope,
                onReleaseNative = { released.complete(Unit) }
            )

            slot.withLoadedModel(
                modelId = "sherpa-idle",
                loadNative = {},
                block = { "ok" }
            )
            assertEquals("sherpa-idle", slot.loadedModelId)

            delay(150L)
            assertTrue(released.isCompleted)
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun promptContextBudgetClampsOversizedInputWithinWindow() {
        val shortText = "Hallo Welt, bitte korrigiere diesen Satz."
        assertEquals(
            shortText,
            LocalLlmEngine.clampTextForContextBudget(
                text = shortText,
                systemPromptLength = 400,
                reservedOutputTokens = 256
            )
        )

        val hugeInput = "Wort ".repeat(5_000)
        val clamped = LocalLlmEngine.clampTextForContextBudget(
            text = hugeInput,
            systemPromptLength = 600,
            reservedOutputTokens = 640
        )
        assertTrue(clamped.length < hugeInput.length)
        val maxExpected = (LocalLlmEngine.CONTEXT_LENGTH - 640 - 64) * 3 - 600
        assertTrue(clamped.length <= maxExpected)
    }

    @Test
    fun nonBlockingUnloadDuringInferenceCancelsImmediatelyAndReleasesOnUnwind(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val inferenceStarted = CompletableDeferred<Unit>()
            val cancelSignal = CountDownLatch(1)
            val cancelCalls = AtomicInteger(0)
            val releaseCalls = AtomicInteger(0)

            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onCancelNativeInference = {
                    cancelCalls.incrementAndGet()
                    cancelSignal.countDown()
                },
                onReleaseNative = {
                    releaseCalls.incrementAndGet()
                }
            )

            val inferJob = async(Dispatchers.IO) {
                slot.withLoadedModel(
                    modelId = "/models/screen-off.gguf",
                    loadNative = {},
                    block = {
                        inferenceStarted.complete(Unit)
                        val cancelled = cancelSignal.await(3, TimeUnit.SECONDS)
                        assertTrue("onCancelNativeInference must fire promptly on unloadAllNonBlocking", cancelled)
                        "cancelled-early"
                    }
                )
            }

            inferenceStarted.await()
            assertEquals(0, releaseCalls.get())

            slot.unloadAllNonBlocking()

            assertEquals("cancelled-early", inferJob.await())
            assertTrue("Cancel hook must be called immediately", cancelCalls.get() >= 1)
            assertEquals("Native resource must be released once after unwind", 1, releaseCalls.get())
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nonBlockingUnloadMidLoadSkipsBlockAndReleasesCleanly(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CountDownLatch(1)
            val blockRan = AtomicBoolean(false)
            val cancelCalls = AtomicInteger(0)
            val releaseCalls = AtomicInteger(0)

            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onCancelNativeInference = { cancelCalls.incrementAndGet() },
                onReleaseNative = { releaseCalls.incrementAndGet() }
            )

            val loadJob = async(Dispatchers.IO) {
                slot.withLoadedModel(
                    modelId = "/models/mid-load.gguf",
                    loadNative = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await(3, TimeUnit.SECONDS)
                    },
                    block = {
                        blockRan.set(true)
                        "should-not-run"
                    }
                )
            }

            loadStarted.await()
            slot.unloadAllNonBlocking()
            assertEquals(1, cancelCalls.get())
            allowLoadFinish.countDown()

            val failure = runCatching { loadJob.await() }.exceptionOrNull()
            assertTrue("Mid-load unload must abort with CancellationException", failure is CancellationException)
            assertFalse("Inference block must not execute after mid-load unload", blockRan.get())
            assertEquals("Loaded model must be released immediately in finally", 1, releaseCalls.get())
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun reloadAfterScreenOffUnloadSucceeds(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val loadCount = AtomicInteger(0)
            val releaseCount = AtomicInteger(0)

            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onReleaseNative = { releaseCount.incrementAndGet() }
            )

            val first = slot.withLoadedModel(
                modelId = "/models/reusable.gguf",
                loadNative = { loadCount.incrementAndGet() },
                block = { "first-run" }
            )
            assertEquals("first-run", first)
            slot.unloadAllNonBlocking()
            assertNull(slot.loadedModelId)
            assertEquals(1, releaseCount.get())

            val second = slot.withLoadedModel(
                modelId = "/models/reusable.gguf",
                loadNative = { loadCount.incrementAndGet() },
                block = { "second-run" }
            )
            assertEquals("second-run", second)
            assertEquals("/models/reusable.gguf", slot.loadedModelId)
            assertEquals(2, loadCount.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun repeatedNonBlockingUnloadReleasesAtMostOnce(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val releaseCount = AtomicInteger(0)
            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.AUDIO_LLM,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                onReleaseNative = { releaseCount.incrementAndGet() }
            )

            slot.withLoadedModel(
                modelId = "/models/gemma-audio.litertlm",
                loadNative = {},
                block = { "ok" }
            )
            assertEquals("/models/gemma-audio.litertlm", slot.loadedModelId)

            repeat(5) { slot.unloadAllNonBlocking() }
            assertEquals("Native resource must be released at most once", 1, releaseCount.get())
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mutualEvictionCoversAllFiveNativeModelSlotsIncludingAudioLlm(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val allSlots = NativeModelSlot.entries
            assertEquals(
                setOf(
                    NativeModelSlot.LLM,
                    NativeModelSlot.AUDIO_LLM,
                    NativeModelSlot.SHERPA_OFFLINE,
                    NativeModelSlot.SHERPA_ONLINE,
                    NativeModelSlot.WHISPER
                ),
                allSlots.toSet()
            )

            val controllers = mutableMapOf<NativeModelSlot, NativeEngineSlotController>()
            val releaseCounts = mutableMapOf<NativeModelSlot, AtomicInteger>()

            for (slotKind in allSlots) {
                val counter = AtomicInteger(0)
                releaseCounts[slotKind] = counter
                controllers[slotKind] = NativeEngineSlotController(
                    slot = slotKind,
                    idleUnloadMs = 0L,
                    watchdogScope = scope,
                    onReleaseNative = { counter.incrementAndGet() },
                    onEvictOtherSlots = { current ->
                        controllers.forEach { (otherKind, otherController) ->
                            if (otherKind != current) {
                                otherController.unloadAllBlocking()
                            }
                        }
                    }
                )
            }

            var previousSlot: NativeModelSlot? = null
            for (slotKind in allSlots) {
                val controller = controllers.getValue(slotKind)
                controller.withLoadedModel(
                    modelId = "model-${slotKind.name}",
                    loadNative = {},
                    block = { slotKind.name }
                )
                assertEquals("model-${slotKind.name}", controller.loadedModelId)
                controllers.forEach { (otherKind, otherController) ->
                    if (otherKind != slotKind) {
                        assertNull("Slot $otherKind must be evicted when $slotKind loads", otherController.loadedModelId)
                    }
                }
                if (previousSlot != null) {
                    assertEquals(1, releaseCounts.getValue(previousSlot).get())
                }
                previousSlot = slotKind
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun deferredReleaseWaitsUntilCanReleaseNowAndCompletesOnIdleCheck(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val canRelease = AtomicBoolean(false)
            val releaseCount = AtomicInteger(0)
            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.SHERPA_ONLINE,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                canReleaseNow = { canRelease.get() },
                onReleaseNative = { releaseCount.incrementAndGet() }
            )

            slot.withLoadedModel(
                modelId = "streaming-model",
                loadNative = {},
                block = { "session-open" }
            )
            assertEquals("streaming-model", slot.loadedModelId)

            slot.unloadAllNonBlocking()
            assertEquals("Must not release while canReleaseNow is false", 0, releaseCount.get())
            assertEquals("streaming-model", slot.loadedModelId)

            slot.completeDeferredUnloadIfIdle()
            assertEquals("Must still hold while canReleaseNow is false", 0, releaseCount.get())

            canRelease.set(true)
            slot.completeDeferredUnloadIfIdle()
            assertEquals("Deferred unload must release once idle", 1, releaseCount.get())
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun prefixMatcherUnloadsVariantModelIdsMidLoad(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CountDownLatch(1)
            val releaseCount = AtomicInteger(0)

            val slot = NativeEngineSlotController(
                slot = NativeModelSlot.SHERPA_ONLINE,
                idleUnloadMs = 0L,
                watchdogScope = scope,
                matchesModelId = { candidate, target ->
                    candidate != null && (candidate == target || candidate.startsWith("$target:"))
                },
                onReleaseNative = { releaseCount.incrementAndGet() }
            )

            val loadJob = async(Dispatchers.IO) {
                slot.withLoadedModel(
                    modelId = "kroko-de:beam",
                    loadNative = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await(3, TimeUnit.SECONDS)
                    },
                    block = { "should-skip" }
                )
            }

            loadStarted.await()
            slot.unloadIfModelNonBlocking("kroko-de")
            allowLoadFinish.countDown()

            val failure = runCatching { loadJob.await() }.exceptionOrNull()
            assertTrue(failure is CancellationException)
            assertEquals(1, releaseCount.get())
            assertNull(slot.loadedModelId)
        } finally {
            scope.cancel()
        }
    }
}
