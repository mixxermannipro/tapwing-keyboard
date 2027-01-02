// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.ui.keyboard

import kotlin.math.abs

data class CursorStepDelta(
    val dx: Int = 0,
    val dy: Int = 0
) {
    val hasMovement: Boolean get() = dx != 0 || dy != 0
}

/**
 * Pure, density-independent tracker for spacebar cursor control:
 * - Quick horizontal swipe moves the cursor smoothly within the current line (`dy == 0`).
 * - Long-press (260 ms) + drag with `allowVertical = true` enables full 2D cursor trackpad
 *   navigation with drift dampening and gentle velocity acceleration.
 */
class SpacebarTrackpadTracker(
    private val horizontalStepPx: Float,
    private val verticalStepPx: Float,
    private val activationSlopPx: Float,
    private val fastVelocityPxPerMove: Float = horizontalStepPx * 1.8f,
    private val requireHorizontalDominance: Boolean = false
) {
    var is2DTrackpadActive: Boolean = false
        private set

    var isQuickHorizontalSwiping: Boolean = false
        private set

    private var verticalEnabled: Boolean = false
    private var accumX: Float = 0f
    private var accumY: Float = 0f
    private var totalDxFromDown: Float = 0f
    private var totalDyFromDown: Float = 0f

    fun activate2DTrackpad(allowVertical: Boolean = false) {
        is2DTrackpadActive = true
        verticalEnabled = allowVertical
        isQuickHorizontalSwiping = false
        accumX = 0f
        accumY = 0f
        totalDyFromDown = 0f
    }

    fun reset() {
        is2DTrackpadActive = false
        verticalEnabled = false
        isQuickHorizontalSwiping = false
        accumX = 0f
        accumY = 0f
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

        var stepsY = 0
        if (is2DTrackpadActive && verticalEnabled && verticalStepPx > 0f) {
            val deliberateVertical = abs(dy) >= abs(dx) * 0.6f || abs(accumY) >= verticalStepPx * 0.7f
            if (deliberateVertical) {
                accumY += dy
                while (accumY >= verticalStepPx) {
                    stepsY++
                    accumY -= verticalStepPx
                }
                while (accumY <= -verticalStepPx) {
                    stepsY--
                    accumY += verticalStepPx
                }
            }
        }
        return CursorStepDelta(dx = stepsX, dy = stepsY)
    }

    companion object {
        const val HOLD_2D_ACTIVATION_MS = 260L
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
