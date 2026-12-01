// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsOutput

data class WritingSessionState(
    val sourceText: String = "",
    val output: WritingToolsOutput? = null,
    val isLoading: Boolean = false,
    val activeAction: WritingAction? = null,
    val activeCloudLabel: String? = null
)

/**
 * Pure state coordinator for AI Writing Tools sessions (request generation guarding,
 * cloud-processing badge, and clean reset/cancellation).
 */
class WritingToolsCoordinator {

    var state: WritingSessionState = WritingSessionState()
        private set

    private var requestGeneration: Long = 0L

    fun beginSession(sourceText: String): WritingSessionState {
        requestGeneration++
        state = WritingSessionState(sourceText = sourceText)
        return state
    }

    fun startAction(action: WritingAction, cloudLabel: String? = null): Long {
        val gen = ++requestGeneration
        state = state.copy(
            isLoading = true,
            activeAction = action,
            activeCloudLabel = cloudLabel
        )
        return gen
    }

    fun completeAction(generation: Long, result: WritingToolsOutput): Boolean {
        if (generation != requestGeneration) return false
        state = state.copy(
            output = result,
            isLoading = false,
            activeCloudLabel = null
        )
        return true
    }

    fun failAction(generation: Long): Boolean {
        if (generation != requestGeneration) return false
        state = state.copy(
            isLoading = false,
            activeCloudLabel = null
        )
        return true
    }

    fun reset() {
        requestGeneration++
        state = WritingSessionState()
    }
}
