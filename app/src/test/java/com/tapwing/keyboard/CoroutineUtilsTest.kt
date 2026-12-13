// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CoroutineUtilsTest {

    @Test
    fun returnsSuccessResultForNormalCompletion() {
        val result = runCatchingCancellable { "ok-42" }
        assertTrue(result.isSuccess)
        assertEquals("ok-42", result.getOrNull())
    }

    @Test
    fun capturesRegularExceptionsIntoFailureResult() {
        val ioResult = runCatchingCancellable<String> { throw IOException("network down") }
        assertTrue(ioResult.isFailure)
        assertTrue(ioResult.exceptionOrNull() is IOException)

        val stateResult = runCatchingCancellable<Int> { throw IllegalStateException("bad state") }
        assertTrue(stateResult.isFailure)
        assertTrue(stateResult.exceptionOrNull() is IllegalStateException)
    }

    @Test(expected = CancellationException::class)
    fun rethrowsDirectCancellationExceptionInsteadOfWrappingInResultFailure() {
        runCatchingCancellable {
            throw CancellationException("cancelled")
        }
    }

    @Test
    fun cancellingCoroutineInsideRunCatchingCancellablePropagatesCancellation() = runTest {
        var reachedPostCatchFallback = false
        val started = CompletableDeferred<Unit>()
        val job = launch {
            runCatchingCancellable {
                started.complete(Unit)
                delay(10_000L)
            }.onFailure {
                reachedPostCatchFallback = true
            }
        }
        started.await()
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertTrue(
            "CancellationException must not be swallowed into Result.onFailure",
            !reachedPostCatchFallback
        )
    }
}
