// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ui.keyboard.structuralVoiceState
import com.tapwing.keyboard.voice.VoiceUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStructuralStateTest {

    @Test
    fun rmsOnlyChangeProducesEqualStructuralState() {
        // This equality is what lets distinctUntilChanged() suppress 20 Hz
        // rmsDb emissions for every caller except the waveform leaf.
        val first = VoiceUiState(isListening = true, rmsDb = -12f, elapsedSeconds = 3)
        val second = VoiceUiState(isListening = true, rmsDb = -4f, elapsedSeconds = 3)
        assertEquals(structuralVoiceState(first), structuralVoiceState(second))
        assertEquals(0f, structuralVoiceState(first).rmsDb, 0f)
    }

    @Test
    fun structuralChangesStillDiffer() {
        assertTrue(
            "isListening change must survive structural projection",
            structuralVoiceState(VoiceUiState(isListening = true)) !=
                structuralVoiceState(VoiceUiState(isListening = false))
        )
        assertTrue(
            "partialText change must survive structural projection",
            structuralVoiceState(VoiceUiState(partialText = "Hallo")) !=
                structuralVoiceState(VoiceUiState(partialText = "Hallo Welt"))
        )
        assertTrue(
            "missingModelNotice change must survive structural projection",
            structuralVoiceState(VoiceUiState()) !=
                structuralVoiceState(
                    VoiceUiState(
                        missingModelNotice = com.tapwing.keyboard.voice.MissingLocalModelNotice(
                            modelId = "sherpa-fastconformer-de-pc-int8",
                            displayName = "FastConformer DE",
                            approxSizeMb = 42,
                            isWeakerFallback = false
                        )
                    )
                )
        )
    }

    @Test
    fun structuralProjectionPreservesAllOtherFields() {
        val original = VoiceUiState(
            isListening = true,
            isProcessing = false,
            isPaused = true,
            canPause = true,
            isMinimized = true,
            rmsDb = -7.5f,
            elapsedSeconds = 65,
            isLocalWhisper = true,
            isCloud = false,
            isAndroidOffline = false,
            partialText = "Test",
            processingLabel = null,
            errorMessage = null,
            canRetry = false,
            activeLocaleTag = "de-DE",
            engineLabel = "Local",
            isMultilingual = true,
            multilingualLabel = "DE+EN",
            isSystemCloudFallback = false,
            missingModelNotice = null
        )
        assertEquals(original.copy(rmsDb = 0f), structuralVoiceState(original))
    }
}
