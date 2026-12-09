// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import kotlin.math.abs

data class CursorStepDelta(
    val dx: Int = 0,
    val dy: Int = 0
) {
    val hasMovement: Boolean get() = dx != 0 || dy != 0
}

/**
 * Pure, density-independent tracker for horizontal spacebar cursor control:
 * - Quick horizontal swipe or long-press + swipe left/right moves the cursor smoothly
 *   within the current line with gentle velocity acceleration.
 * - Vertical drift is always ignored (`dy == 0`) so cursor movement never jumps lines accidentally.
 */
class SpacebarTrackpadTracker(
    private val horizontalStepPx: Float,
    @Suppress("UNUSED_PARAMETER") verticalStepPx: Float,
    private val activationSlopPx: Float,
    private val fastVelocityPxPerMove: Float = horizontalStepPx * 1.8f,
    private val requireHorizontalDominance: Boolean = false
) {
    var is2DTrackpadActive: Boolean = false
        private set

    var isQuickHorizontalSwiping: Boolean = false
        private set

    private var accumX: Float = 0f
    private var totalDxFromDown: Float = 0f
    private var totalDyFromDown: Float = 0f

    fun activate2DTrackpad() {
        is2DTrackpadActive = true
        isQuickHorizontalSwiping = false
        accumX = 0f
        totalDyFromDown = 0f
    }

    fun reset() {
        is2DTrackpadActive = false
        isQuickHorizontalSwiping = false
        accumX = 0f
        totalDxFromDown = 0f
        totalDyFromDown = 0f
    }

    fun onDragDelta(dx: Float, dy: Float, dtMs: Long = 16L): CursorStepDelta {
        if (horizontalStepPx <= 0f) return CursorStepDelta()

        if (!is2DTrackpadActive) {
            totalDxFromDown += dx
            totalDyFromDown += dy
            val horizontalDominant = !requireHorizontalDominance ||
                abs(totalDxFromDown) >= abs(totalDyFromDown) * 1.35f
            if (!isQuickHorizontalSwiping && abs(totalDxFromDown) >= activationSlopPx && horizontalDominant) {
                isQuickHorizontalSwiping = true
                // Carry accumulated travel up to the current delta so cursor responds immediately upon crossing slop
                accumX = totalDxFromDown - dx
            }
            if (!isQuickHorizontalSwiping) return CursorStepDelta()
        }

        val boostedDx = applyAcceleration(dx, fastVelocityPxPerMove, dtMs)
        accumX += boostedDx
        var stepsX = 0
        while (accumX >= horizontalStepPx) {
            stepsX++
            accumX -= horizontalStepPx
        }
        while (accumX <= -horizontalStepPx) {
            stepsX--
            accumX += horizontalStepPx
        }
        return CursorStepDelta(dx = stepsX, dy = 0)
    }

    private fun applyAcceleration(delta: Float, fastThreshold: Float, dtMs: Long): Float {
        // Normalize event delta to 60Hz (16ms) equivalent velocity so 90Hz/120Hz/144Hz screens accelerate identically
        val safeDt = dtMs.coerceIn(1L, 64L).toFloat()
        val normalizedMag = abs(delta) * (16f / safeDt)
        return when {
            normalizedMag >= fastThreshold * 1.6f -> delta * 1.85f
            normalizedMag >= fastThreshold -> delta * 1.35f
            else -> delta
        }
    }
}
