// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

/**
 * Deterministic dictation session state machine.
 *
 * ```text
 * IDLE ──start(TAP|HOLD)──▶ RECORDING ⇄ PAUSED ──stop──▶ PROCESSING ──committed──▶ COMMITTED_ACTION_BAR ──dismiss──▶ IDLE
 * PROCESSING ──error(retryable && Puffer)──▶ ERROR_RETRYABLE ──retry──▶ PROCESSING
 * beliebig ──cancel──▶ IDLE (Puffer wird verworfen)
 * ```
 *
 * The machine is pure Kotlin so every transition (including invalid ones,
 * which are rejected without state change) is unit-testable. The Android
 * controller drives it from the existing mic/pause/stop callbacks.
 */
class VoiceSessionStateMachine {

    var state: SttSessionState = SttSessionState.IDLE
        private set

    /** True while the last recording's audio is kept for a retry. */
    var audioBufferRetained: Boolean = false
        private set

    var lastGesture: SttGesture = SttGesture.TAP
        private set

    fun markBufferRetained() {
        audioBufferRetained = true
    }

    fun onStart(gesture: SttGesture): Boolean {
        if (state != SttSessionState.IDLE &&
            state != SttSessionState.COMMITTED_ACTION_BAR &&
            state != SttSessionState.ERROR_RETRYABLE
        ) {
            return false
        }
        // A fresh dictation always discards the previous recording's buffer.
        audioBufferRetained = false
        lastGesture = gesture
        state = SttSessionState.RECORDING
        return true
    }

    fun onPause(): Boolean {
        if (state != SttSessionState.RECORDING) return false
        state = SttSessionState.PAUSED
        return true
    }

    fun onResume(): Boolean {
        if (state != SttSessionState.PAUSED) return false
        state = SttSessionState.RECORDING
        return true
    }

    fun onStop(): Boolean {
        if (state != SttSessionState.RECORDING && state != SttSessionState.PAUSED) return false
        state = SttSessionState.PROCESSING
        return true
    }

    fun onCommitted(): Boolean {
        if (state != SttSessionState.PROCESSING) return false
        audioBufferRetained = false
        state = SttSessionState.COMMITTED_ACTION_BAR
        return true
    }

    fun onActionBarDismissed(): Boolean {
        if (state != SttSessionState.COMMITTED_ACTION_BAR) return false
        state = SttSessionState.IDLE
        return true
    }

    fun onError(retryable: Boolean): Boolean {
        if (state != SttSessionState.PROCESSING) return false
        state = if (retryable && audioBufferRetained) {
            SttSessionState.ERROR_RETRYABLE
        } else {
            audioBufferRetained = false
            SttSessionState.IDLE
        }
        return true
    }

    fun onRetry(): Boolean {
        if (state != SttSessionState.ERROR_RETRYABLE || !audioBufferRetained) return false
        state = SttSessionState.PROCESSING
        return true
    }

    fun onCancel(): Boolean {
        if (state == SttSessionState.IDLE) return false
        audioBufferRetained = false
        state = SttSessionState.IDLE
        return true
    }

    fun reset() {
        audioBufferRetained = false
        state = SttSessionState.IDLE
    }
}
