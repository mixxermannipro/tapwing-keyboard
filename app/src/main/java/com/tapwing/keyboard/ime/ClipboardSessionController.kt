// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

/**
 * Pure controller managing transient clipboard paste-chip lifetimes (normal copy vs 2FA OTP)
 * and dismissal state without Android framework dependencies.
 */
class ClipboardSessionController(
    private val normalChipLifetimeMs: Long = 20_000L,
    private val verificationCodeLifetimeMs: Long = 90_000L
) {
    data class PasteChip(
        val text: String,
        val timestampMs: Long,
        val isVerificationCode: Boolean
    )

    var activeChip: PasteChip? = null
        private set

    private var dismissedTimestampMs: Long = -1L

    fun onClipboardText(
        text: String,
        timestampMs: Long,
        nowMs: Long,
        isVerificationCode: Boolean
    ): PasteChip? {
        if (text.isBlank() || timestampMs <= dismissedTimestampMs) return activeChip
        val lifetime = if (isVerificationCode) verificationCodeLifetimeMs else normalChipLifetimeMs
        if ((nowMs - timestampMs) > lifetime) {
            activeChip = null
            return null
        }
        val chip = PasteChip(text = text, timestampMs = timestampMs, isVerificationCode = isVerificationCode)
        activeChip = chip
        return chip
    }

    fun dismiss(timestampMs: Long) {
        dismissedTimestampMs = maxOf(dismissedTimestampMs, timestampMs)
        if (activeChip?.timestampMs == timestampMs) {
            activeChip = null
        }
    }

    fun onKeyPressedDismissRegular() {
        val current = activeChip ?: return
        if (!current.isVerificationCode) {
            dismiss(current.timestampMs)
        }
    }

    fun expireIfNeeded(nowMs: Long): Boolean {
        val current = activeChip ?: return false
        val lifetime = if (current.isVerificationCode) verificationCodeLifetimeMs else normalChipLifetimeMs
        if ((nowMs - current.timestampMs) > lifetime) {
            activeChip = null
            return true
        }
        return false
    }
}
