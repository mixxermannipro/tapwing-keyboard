// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.NativeEngineSlotController
import com.tapwing.keyboard.ai.NativeModelMemoryGuard
import com.tapwing.keyboard.ai.NativeModelSlot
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
}
