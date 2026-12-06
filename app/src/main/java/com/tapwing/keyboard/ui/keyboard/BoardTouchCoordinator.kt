// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import kotlin.math.hypot

data class KeyHitbox(
    val keyId: String,
    val key: KeySpec,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    fun distanceToPoint(x: Float, y: Float): Float {
        val dx = when {
            x < left -> left - x
            x > right -> x - right
            else -> 0f
        }
        val dy = when {
            y < top -> top - y
            y > bottom -> y - bottom
            else -> 0f
        }
        return hypot(dx, dy)
    }
}

sealed interface BoardTouchAction {
    data class CommitKey(
        val key: KeySpec,
        val forceShifted: Boolean = false
    ) : BoardTouchAction

    data class ModifierChordStarted(val key: KeySpec) : BoardTouchAction
    data class ModifierChordEnded(val key: KeySpec) : BoardTouchAction

    data class ShowPreview(
        val pointerId: Long,
        val keyId: String,
        val key: KeySpec,
        val centerX: Float,
        val topY: Float
    ) : BoardTouchAction

    data class HidePreview(val pointerId: Long) : BoardTouchAction
}

data class ShiftTapResult(
    val nextState: ShiftState,
    val activatedByAutoCap: Boolean,
    val lastManualTapUptimeMs: Long
)

/**
 * Pure Shift double-tap state machine:
 * - Single tap during auto-cap (`ONCE` with `activatedByAutoCap = true`) turns Shift `OFF`.
 * - Manual double-tap within [doubleTapTimeoutMs] (default 350ms) promotes `ONCE -> CAPS_LOCK`.
 * - Single tap on `ONCE` after the timeout turns Shift `OFF`.
 */
fun resolveShiftTap(
    currentState: ShiftState,
    activatedByAutoCap: Boolean,
    lastManualTapUptimeMs: Long,
    nowUptimeMs: Long,
    doubleTapTimeoutMs: Long = 350L
): ShiftTapResult = when (currentState) {
    ShiftState.OFF -> ShiftTapResult(
        nextState = ShiftState.ONCE,
        activatedByAutoCap = false,
        lastManualTapUptimeMs = nowUptimeMs
    )
    ShiftState.ONCE -> {
        val isDoubleTap = !activatedByAutoCap &&
            lastManualTapUptimeMs > 0L &&
            (nowUptimeMs - lastManualTapUptimeMs) in 0L..doubleTapTimeoutMs
        if (isDoubleTap) {
            ShiftTapResult(
                nextState = ShiftState.CAPS_LOCK,
                activatedByAutoCap = false,
                lastManualTapUptimeMs = 0L
            )
        } else {
            ShiftTapResult(
                nextState = ShiftState.OFF,
                activatedByAutoCap = false,
                lastManualTapUptimeMs = 0L
            )
        }
    }
    ShiftState.CAPS_LOCK -> ShiftTapResult(
        nextState = ShiftState.OFF,
        activatedByAutoCap = false,
        lastManualTapUptimeMs = 0L
    )
}

/**
 * Board-wide multi-touch coordinator supporting:
 * - Rollover auto-commit (`a↓ b↓ b↑ a↑` -> `"ab"` in exact press order)
 * - Shift / Symbols chording (`Shift↓ a↓ a↑ Shift↑` -> `"A"` and Shift snaps back)
 * - Shift slide-to-key (`Shift↓ -> slide to a -> up` -> `"A"` and Shift snaps back)
 * - Non-swipe drift-cancel (dragging > 1.5 key widths off a key cancels commit)
 * - Per-pointer preview bubble lifecycle
 */
class BoardTouchCoordinator(
    private val driftCancelWidthFactor: Float = 1.5f
) {
    private data class ActiveTouch(
        val pointerId: Long,
        val keyId: String,
        val key: KeySpec,
        val downX: Float,
        val downY: Float,
        var currentX: Float,
        var currentY: Float,
        val isModifierHold: Boolean,
        var alreadyCommitted: Boolean = false,
        var chordUsed: Boolean = false,
        var isSwiping: Boolean = false,
        var isAltPopup: Boolean = false,
        var cancelledByDrift: Boolean = false
    )

    private val hitboxes = LinkedHashMap<String, KeyHitbox>()
    private val activePointers = LinkedHashMap<Long, ActiveTouch>()

    fun registerHitbox(hitbox: KeyHitbox) {
        hitboxes[hitbox.keyId] = hitbox
    }

    fun clearHitboxes() {
        hitboxes.clear()
    }

    fun reset() {
        activePointers.clear()
    }

    fun isShiftChordHeld(): Boolean =
        activePointers.values.any { it.isModifierHold && it.key.type == KeyActionType.SHIFT }

    fun activePointerCount(): Int = activePointers.size

    fun hitTest(x: Float, y: Float): KeyHitbox? {
        for (box in hitboxes.values) {
            if (box.contains(x, y)) return box
        }
        return null
    }

    /** Commits any earlier held non-modifier keys in press order before an external key (e.g. Space/Backspace). */
    fun flushPendingRollover(): List<BoardTouchAction> {
        val actions = mutableListOf<BoardTouchAction>()
        val shiftHeld = isShiftChordHeld()
        for (other in activePointers.values) {
            if (!other.isModifierHold && !other.alreadyCommitted && !other.isSwiping &&
                !other.isAltPopup && !other.cancelledByDrift
            ) {
                other.alreadyCommitted = true
                if (shiftHeld) markModifierChordUsed(KeyActionType.SHIFT)
                actions += BoardTouchAction.CommitKey(
                    key = other.key,
                    forceShifted = shiftHeld && other.key.type == KeyActionType.CHAR
                )
                actions += BoardTouchAction.HidePreview(other.pointerId)
            }
        }
        return actions
    }

    fun onPointerDown(
        pointerId: Long,
        keyId: String,
        key: KeySpec,
        x: Float,
        y: Float
    ): List<BoardTouchAction> {
        val actions = mutableListOf<BoardTouchAction>()
        val isModifier = key.type == KeyActionType.SHIFT || key.type == KeyActionType.SYMBOLS_TOGGLE

        // Rollover auto-commit: commit any earlier held non-modifier key before registering the new key.
        actions += flushPendingRollover()

        val touch = ActiveTouch(
            pointerId = pointerId,
            keyId = keyId,
            key = key,
            downX = x,
            downY = y,
            currentX = x,
            currentY = y,
            isModifierHold = isModifier
        )
        activePointers[pointerId] = touch

        if (isModifier) {
            actions += BoardTouchAction.ModifierChordStarted(key)
        } else {
            val box = hitboxes[keyId]
            if (key.type == KeyActionType.CHAR && box != null) {
                actions += BoardTouchAction.ShowPreview(
                    pointerId = pointerId,
                    keyId = keyId,
                    key = key,
                    centerX = box.centerX,
                    topY = box.top
                )
            }
        }
        return actions
    }

    fun markPointerSwiping(pointerId: Long) {
        activePointers[pointerId]?.isSwiping = true
    }

    fun markPointerAltPopup(pointerId: Long) {
        activePointers[pointerId]?.isAltPopup = true
    }

    fun onPointerMove(
        pointerId: Long,
        x: Float,
        y: Float,
        canSwipe: Boolean = false
    ): List<BoardTouchAction> {
        val touch = activePointers[pointerId] ?: return emptyList()
        touch.currentX = x
        touch.currentY = y
        if (touch.isModifierHold || touch.alreadyCommitted || touch.isSwiping || touch.isAltPopup || canSwipe) {
            return emptyList()
        }
        val box = hitboxes[touch.keyId] ?: return emptyList()
        val maxDrift = box.width * driftCancelWidthFactor
        if (!touch.cancelledByDrift && box.distanceToPoint(x, y) > maxDrift) {
            touch.cancelledByDrift = true
            return listOf(BoardTouchAction.HidePreview(pointerId))
        }
        return emptyList()
    }

    fun onPointerUp(
        pointerId: Long,
        x: Float,
        y: Float
    ): List<BoardTouchAction> {
        val touch = activePointers.remove(pointerId) ?: return emptyList()
        val actions = mutableListOf<BoardTouchAction>()
        actions += BoardTouchAction.HidePreview(pointerId)

        if (touch.isSwiping || touch.isAltPopup) {
            return actions
        }

        if (touch.isModifierHold) {
            if (touch.chordUsed) {
                actions += BoardTouchAction.ModifierChordEnded(touch.key)
            } else {
                // Slide-to-key: if released over a different non-modifier key, commit that key with modifier active!
                val target = hitTest(x, y)
                if (target != null && target.keyId != touch.keyId &&
                    target.key.type != KeyActionType.SHIFT && target.key.type != KeyActionType.SYMBOLS_TOGGLE
                ) {
                    actions += BoardTouchAction.CommitKey(
                        key = target.key,
                        forceShifted = touch.key.type == KeyActionType.SHIFT && target.key.type == KeyActionType.CHAR
                    )
                    actions += BoardTouchAction.ModifierChordEnded(touch.key)
                } else {
                    // Normal modifier tap (e.g. Shift tap or ?123 tap)
                    actions += BoardTouchAction.CommitKey(key = touch.key, forceShifted = false)
                    actions += BoardTouchAction.ModifierChordEnded(touch.key)
                }
            }
            return actions
        }

        if (touch.alreadyCommitted || touch.cancelledByDrift) {
            return actions
        }

        val shiftHeld = isShiftChordHeld()
        if (shiftHeld) markModifierChordUsed(KeyActionType.SHIFT)
        actions += BoardTouchAction.CommitKey(
            key = touch.key,
            forceShifted = shiftHeld && touch.key.type == KeyActionType.CHAR
        )
        return actions
    }

    fun onPointerCancel(pointerId: Long): List<BoardTouchAction> {
        val touch = activePointers.remove(pointerId) ?: return emptyList()
        val actions = mutableListOf<BoardTouchAction>(BoardTouchAction.HidePreview(pointerId))
        if (touch.isModifierHold) {
            actions += BoardTouchAction.ModifierChordEnded(touch.key)
        }
        return actions
    }

    private fun markModifierChordUsed(type: KeyActionType) {
        activePointers.values
            .filter { it.isModifierHold && it.key.type == type }
            .forEach { it.chordUsed = true }
    }
}
