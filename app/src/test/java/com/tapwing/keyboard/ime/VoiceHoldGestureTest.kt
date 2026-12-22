// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.stt.SttGesture
import com.tapwing.keyboard.stt.SttSessionState
import com.tapwing.keyboard.stt.VoiceSessionStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceHoldGestureTest {

    @Test
    fun holdStartAndReleaseFinishesExactlyOnce() {
        val tracker = VoiceHoldGestureTracker()
        val machine = VoiceSessionStateMachine()

        assertTrue(machine.onStart(SttGesture.HOLD))
        assertEquals(SttGesture.HOLD, machine.lastGesture)
        assertEquals(SttSessionState.RECORDING, machine.state)
        assertTrue(tracker.onHoldStart(canStart = true, started = true))
        assertTrue(tracker.active)

        assertTrue(tracker.consumeRelease(isListening = true))
        assertTrue(machine.onStop())
        assertEquals(SttSessionState.PROCESSING, machine.state)
        assertFalse(tracker.active)

        // Duplicate release must be a no-op.
        assertFalse(tracker.consumeRelease(isListening = true))
    }

    @Test
    fun holdBlockedByOnboardingDoesNotTriggerFinishOnRelease() {
        val tracker = VoiceHoldGestureTracker()
        assertFalse(tracker.onHoldStart(canStart = false, started = false))
        assertFalse(tracker.active)
        assertFalse(tracker.consumeRelease(isListening = false))
        assertFalse(tracker.consumeRelease(isListening = true))
    }

    @Test
    fun holdStartWhenRecordingRefusedDoesNotTriggerFinish() {
        val tracker = VoiceHoldGestureTracker()
        assertFalse(tracker.onHoldStart(canStart = true, started = false))
        assertFalse(tracker.consumeRelease(isListening = true))
    }

    @Test
    fun cancelDuringHoldPreventsReleaseFinish() {
        val tracker = VoiceHoldGestureTracker()
        val machine = VoiceSessionStateMachine()

        assertTrue(machine.onStart(SttGesture.HOLD))
        assertTrue(tracker.onHoldStart(canStart = true, started = true))

        tracker.cancel()
        assertTrue(machine.onCancel())
        assertEquals(SttSessionState.IDLE, machine.state)
        assertFalse(tracker.consumeRelease(isListening = true))
    }

    @Test
    fun tapGestureRecordsTapAndLeavesHoldTrackerInactive() {
        val tracker = VoiceHoldGestureTracker()
        val machine = VoiceSessionStateMachine()

        assertTrue(machine.onStart(SttGesture.TAP))
        assertEquals(SttGesture.TAP, machine.lastGesture)
        assertFalse(tracker.active)
        assertFalse(tracker.consumeRelease(isListening = true))
    }
}
