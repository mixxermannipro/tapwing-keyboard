// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.media.AudioDeviceInfo
import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AudioHardening audit (Issue #354): focus and device-removal decisions
 * must be explicit — a denied focus request or a lost Bluetooth device
 * stops the capture visibly instead of failing silently.
 */
class WavAudioRecorderFocusTest {

    @Test
    fun onlyExplicitFocusGrantCounts() {
        assertTrue(WavAudioRecorder.isFocusGranted(AudioManager.AUDIOFOCUS_REQUEST_GRANTED))
        assertFalse(WavAudioRecorder.isFocusGranted(AudioManager.AUDIOFOCUS_REQUEST_FAILED))
        assertFalse(WavAudioRecorder.isFocusGranted(AUDIOFOCUS_REQUEST_DELAYED_GAIN))
    }

    @Test
    fun focusLossAndTransientLossStopButDuckingDoesNot() {
        assertTrue(WavAudioRecorder.shouldStopForFocusChange(AudioManager.AUDIOFOCUS_LOSS))
        assertTrue(WavAudioRecorder.shouldStopForFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
        assertFalse(WavAudioRecorder.shouldStopForFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertFalse(WavAudioRecorder.shouldStopForFocusChange(AudioManager.AUDIOFOCUS_GAIN))
        assertFalse(WavAudioRecorder.shouldStopForFocusChange(0))
    }

    @Test
    fun deviceRemovalStopsOnlyForActiveOrBluetoothInputs() {
        // The active BT device was unplugged.
        assertTrue(
            WavAudioRecorder.shouldStopForDeviceRemoval(
                removedIds = setOf(7), removedTypes = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET),
                activeBtDeviceId = 7
            )
        )
        // Any SCO / BLE headset removal stops, even without a tracked id.
        assertTrue(
            WavAudioRecorder.shouldStopForDeviceRemoval(
                removedIds = setOf(3), removedTypes = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO),
                activeBtDeviceId = null
            )
        )
        assertTrue(
            WavAudioRecorder.shouldStopForDeviceRemoval(
                removedIds = setOf(3), removedTypes = setOf(AudioDeviceInfo.TYPE_BLE_HEADSET),
                activeBtDeviceId = null
            )
        )
        // Unrelated device (e.g. a wired headset) does not stop the capture.
        assertFalse(
            WavAudioRecorder.shouldStopForDeviceRemoval(
                removedIds = setOf(3), removedTypes = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET),
                activeBtDeviceId = 9
            )
        )
        assertFalse(
            WavAudioRecorder.shouldStopForDeviceRemoval(
                removedIds = emptySet(), removedTypes = emptySet(), activeBtDeviceId = 9
            )
        )
    }

    private companion object {
        // AudioManager.AUDIOFOCUS_REQUEST_DELAYED_GAIN is not a compile-time
        // constant in the stub used here; mirror its platform value (2).
        const val AUDIOFOCUS_REQUEST_DELAYED_GAIN = 2
    }
}
