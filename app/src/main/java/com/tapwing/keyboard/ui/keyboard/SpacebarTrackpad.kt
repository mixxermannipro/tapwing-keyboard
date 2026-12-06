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
 * Pure, density-independent tracker for spacebar cursor control:
 * - Quick horizontal swipe mode: moves cursor left/right immediately without waiting for long-press.
 * - Full 2D trackpad mode (after long-press on spacebar): moves cursor left, right, up, and down
 *   with axis-drift damping and gentle velocity acceleration for effortless navigation.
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

    private var accumX: Float = 0f
    private var accumY: Float = 0f
    private var totalDxFromDown: Float = 0f
    private var totalDyFromDown: Float = 0f

    fun activate2DTrackpad() {
        is2DTrackpadActive = true
        isQuickHorizontalSwiping = false
        accumX = 0f
        accumY = 0f
        totalDyFromDown = 0f
    }

    fun reset() {
        is2DTrackpadActive = false
        isQuickHorizontalSwiping = false
        accumX = 0f
        accumY = 0f
        totalDxFromDown = 0f
        totalDyFromDown = 0f
    }

    fun onDragDelta(dx: Float, dy: Float, dtMs: Long = 16L): CursorStepDelta {
        if (horizontalStepPx <= 0f || verticalStepPx <= 0f) return CursorStepDelta()

        if (!is2DTrackpadActive) {
            totalDxFromDown += dx
            totalDyFromDown += dy
            val horizontalDominant = !requireHorizontalDominance ||
                abs(totalDxFromDown) >= abs(totalDyFromDown) * 1.35f
            if (!isQuickHorizontalSwiping && abs(totalDxFromDown) >= activationSlopPx && horizontalDominant) {
                isQuickHorizontalSwiping = true
                accumX = 0f
            }
            if (!isQuickHorizontalSwiping) return CursorStepDelta()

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

        // Full 2D trackpad mode with gentle dominant-axis stabilization to prevent accidental diagonal drift
        val absDx = abs(dx)
        val absDy = abs(dy)
        val effectiveDx = when {
            absDy > absDx * 2.2f -> dx * 0.25f
            else -> applyAcceleration(dx, fastVelocityPxPerMove, dtMs)
        }
        val effectiveDy = when {
            absDx > absDy * 2.2f -> dy * 0.25f
            else -> dy
        }

        accumX += effectiveDx
        accumY += effectiveDy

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
        while (accumY >= verticalStepPx) {
            stepsY++
            accumY -= verticalStepPx
        }
        while (accumY <= -verticalStepPx) {
            stepsY--
            accumY += verticalStepPx
        }

        return CursorStepDelta(dx = stepsX, dy = stepsY)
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
