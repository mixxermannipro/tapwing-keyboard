// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

/**
 * Pure, JVM-testable policies governing background wakeups, disk scans,
 * decorative Compose animations, and native model idle retention.
 */
object PowerEfficiencyPolicy {

    const val INPUT_VIEW_DISK_REFRESH_COOLDOWN_MS = 30_000L
    const val NORMAL_IDLE_UNLOAD_MS = 45_000L
    const val POWER_SAVE_IDLE_UNLOAD_MS = 15_000L
    const val LLM_IDLE_UNLOAD_MS = 60_000L

    fun shouldRefreshDiskState(
        lastRefreshElapsedMs: Long,
        nowElapsedMs: Long,
        cooldownMs: Long = INPUT_VIEW_DISK_REFRESH_COOLDOWN_MS
    ): Boolean {
        if (lastRefreshElapsedMs < 0L) return true
        val elapsed = nowElapsedMs - lastRefreshElapsedMs
        return elapsed < 0L || elapsed >= cooldownMs
    }

    fun shouldRunDecorativeVoiceAnimation(
        isListening: Boolean,
        isPaused: Boolean,
        isPowerSaveMode: Boolean
    ): Boolean = isListening && !isPaused && !isPowerSaveMode

    fun idleUnloadTimeoutMs(isPowerSaveMode: Boolean): Long =
        if (isPowerSaveMode) POWER_SAVE_IDLE_UNLOAD_MS else NORMAL_IDLE_UNLOAD_MS
}
