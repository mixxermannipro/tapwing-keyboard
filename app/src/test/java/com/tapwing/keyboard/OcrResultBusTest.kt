// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ocr

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class OcrResultBusTest {

    @Before
    fun setUp() {
        OcrResultBus.clear()
    }

    @After
    fun tearDown() {
        OcrResultBus.clear()
    }

    @Test
    fun consumeIfFreshReturnsTrimmedTextOnce() {
        OcrResultBus.publish("  Hallo Welt  ", nowUptimeMs = 1_000L)

        val first = OcrResultBus.consumeIfFresh(nowUptimeMs = 5_000L)
        val second = OcrResultBus.consumeIfFresh(nowUptimeMs = 5_001L)

        assertEquals("Hallo Welt", first)
        assertNull(second)
    }

    @Test
    fun blankTextIsNotPublished() {
        OcrResultBus.publish("   \n\t  ", nowUptimeMs = 1_000L)
        assertNull(OcrResultBus.consumeIfFresh(nowUptimeMs = 1_500L))
    }

    @Test
    fun expiredResultIsDiscardedAfterTtl() {
        OcrResultBus.publish("Rechnung 42", nowUptimeMs = 10_000L)

        val expired = OcrResultBus.consumeIfFresh(
            nowUptimeMs = 10_000L + OcrResultBus.DEFAULT_TTL_MS + 1L
        )

        assertNull(expired)
        assertNull(OcrResultBus.pendingResult.value)
    }

    @Test
    fun resultAtExactTtlBoundaryRemainsValid() {
        OcrResultBus.publish("Gültig", nowUptimeMs = 10_000L)

        val exact = OcrResultBus.consumeIfFresh(
            nowUptimeMs = 10_000L + OcrResultBus.DEFAULT_TTL_MS
        )

        assertEquals("Gültig", exact)
    }

    @Test
    fun negativeAgeResultIsDiscardedSafely() {
        OcrResultBus.publish("Text", nowUptimeMs = 20_000L)

        assertNull(OcrResultBus.consumeIfFresh(nowUptimeMs = 19_999L))
        assertNull(OcrResultBus.pendingResult.value)
    }
}
