// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLlmBackendSelectorTest {

    @Test
    fun npuIsUsedWhenAvailableAndNoFallbackIsTried() {
        val selector = AudioLlmBackendSelector()
        val tried = mutableListOf<AudioLlmBackend>()
        val used = selector.selectAndLoad("model.litertlm") { tried += it }
        assertEquals(AudioLlmBackend.NPU, used)
        assertEquals(listOf(AudioLlmBackend.NPU), tried)
        assertTrue(selector.failedBackends("model.litertlm").isEmpty())
    }

    @Test
    fun npuFailureFallsBackToGpuAndIsCachedForTheSession() {
        val selector = AudioLlmBackendSelector()
        val firstTried = mutableListOf<AudioLlmBackend>()
        val used = selector.selectAndLoad("model.litertlm") { backend ->
            firstTried += backend
            if (backend == AudioLlmBackend.NPU) error("NPU delegate missing")
        }
        assertEquals(AudioLlmBackend.GPU, used)
        assertEquals(listOf(AudioLlmBackend.NPU, AudioLlmBackend.GPU), firstTried)
        assertEquals(setOf(AudioLlmBackend.NPU), selector.failedBackends("model.litertlm"))

        // Second load in the same session must not retry the failed NPU.
        val secondTried = mutableListOf<AudioLlmBackend>()
        val usedAgain = selector.selectAndLoad("model.litertlm") { secondTried += it }
        assertEquals(AudioLlmBackend.GPU, usedAgain)
        assertEquals(listOf(AudioLlmBackend.GPU), secondTried)
    }

    @Test
    fun npuAndGpuFailureFallsBackToCpu() {
        val selector = AudioLlmBackendSelector()
        val tried = mutableListOf<AudioLlmBackend>()
        val used = selector.selectAndLoad("model.litertlm") { backend ->
            tried += backend
            if (backend != AudioLlmBackend.CPU) error("$backend unavailable")
        }
        assertEquals(AudioLlmBackend.CPU, used)
        assertEquals(
            listOf(AudioLlmBackend.NPU, AudioLlmBackend.GPU, AudioLlmBackend.CPU),
            tried
        )
        assertEquals(
            setOf(AudioLlmBackend.NPU, AudioLlmBackend.GPU),
            selector.failedBackends("model.litertlm")
        )
    }

    @Test
    fun allBackendsFailingRethrowsTheLastError() {
        val selector = AudioLlmBackendSelector()
        val thrown = assertThrows(IllegalStateException::class.java) {
            selector.selectAndLoad("model.litertlm") { backend ->
                error("backend $backend broken")
            }
        }
        assertTrue("CPU was the last attempt", "CPU" in (thrown.message ?: ""))
    }

    @Test
    fun failureCacheIsPerModelAndResettable() {
        val selector = AudioLlmBackendSelector()
        selector.selectAndLoad("a.litertlm") { backend ->
            if (backend == AudioLlmBackend.NPU) error("no NPU")
        }
        // A different model still gets its NPU attempt.
        val triedForB = mutableListOf<AudioLlmBackend>()
        selector.selectAndLoad("b.litertlm") { triedForB += it }
        assertEquals(listOf(AudioLlmBackend.NPU), triedForB)

        selector.reset()
        assertTrue(selector.failedBackends("a.litertlm").isEmpty())
        val triedAfterReset = mutableListOf<AudioLlmBackend>()
        selector.selectAndLoad("a.litertlm") { triedAfterReset += it }
        assertEquals(listOf(AudioLlmBackend.NPU), triedAfterReset)
    }
}
