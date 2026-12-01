// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ocr

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

data class OcrPendingResult(
    val text: String,
    val createdAtUptimeMs: Long
)

object OcrResultBus {
    const val DEFAULT_TTL_MS: Long = 120_000L

    private val _pendingResult = MutableStateFlow<OcrPendingResult?>(null)
    val pendingResult: StateFlow<OcrPendingResult?> = _pendingResult.asStateFlow()

    fun publish(text: String, nowUptimeMs: Long = SystemClock.uptimeMillis()) {
        val cleaned = text.trim()
        if (cleaned.isNotEmpty()) {
            _pendingResult.value = OcrPendingResult(
                text = cleaned,
                createdAtUptimeMs = nowUptimeMs
            )
        }
    }

    fun consumeIfFresh(
        nowUptimeMs: Long = SystemClock.uptimeMillis(),
        ttlMs: Long = DEFAULT_TTL_MS
    ): String? {
        val pending = _pendingResult.getAndUpdate { null } ?: return null
        val ageMs = nowUptimeMs - pending.createdAtUptimeMs
        if (ageMs < 0L || ageMs > ttlMs) {
            return null
        }
        return pending.text
    }

    fun consume(): String? = consumeIfFresh()

    fun clear() {
        _pendingResult.value = null
    }
}
