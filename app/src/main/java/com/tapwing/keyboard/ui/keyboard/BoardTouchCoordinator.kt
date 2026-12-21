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
    val lastManualTapUptimeMs: Long,
    val lastAutoCapDismissUptimeMs: Long = 0L
)

/**
 * Pure Shift double-tap state machine:
 * - Single tap during auto-cap (`ONCE` with `activatedByAutoCap = true`) turns Shift `OFF`
 *   and stamps [ShiftTapResult.lastAutoCapDismissUptimeMs] so a quick second tap within
 *   [doubleTapTimeoutMs] promotes straight to `CAPS_LOCK` in 2 taps (Gboard behavior).
 * - Manual double-tap within [doubleTapTimeoutMs] (default 350ms) promotes `ONCE -> CAPS_LOCK`.
 * - Single tap on `ONCE` after the timeout turns Shift `OFF`.
 */
fun resolveShiftTap(
    currentState: ShiftState,
    activatedByAutoCap: Boolean,
    lastManualTapUptimeMs: Long,
    nowUptimeMs: Long,
    doubleTapTimeoutMs: Long = 350L,
    lastAutoCapDismissUptimeMs: Long = 0L
): ShiftTapResult = when (currentState) {
    ShiftState.OFF -> {
        val promoteFromAutoCapDoubleTap = lastAutoCapDismissUptimeMs > 0L &&
            (nowUptimeMs - lastAutoCapDismissUptimeMs) in 0L..doubleTapTimeoutMs
        if (promoteFromAutoCapDoubleTap) {
            ShiftTapResult(
                nextState = ShiftState.CAPS_LOCK,
                activatedByAutoCap = false,
                lastManualTapUptimeMs = 0L,
                lastAutoCapDismissUptimeMs = 0L
            )
        } else {
            ShiftTapResult(
                nextState = ShiftState.ONCE,
                activatedByAutoCap = false,
                lastManualTapUptimeMs = nowUptimeMs,
                lastAutoCapDismissUptimeMs = 0L
            )
        }
    }
    ShiftState.ONCE -> {
        val isDoubleTap = !activatedByAutoCap &&
            lastManualTapUptimeMs > 0L &&
            (nowUptimeMs - lastManualTapUptimeMs) in 0L..doubleTapTimeoutMs
        if (isDoubleTap) {
            ShiftTapResult(
                nextState = ShiftState.CAPS_LOCK,
                activatedByAutoCap = false,
                lastManualTapUptimeMs = 0L,
                lastAutoCapDismissUptimeMs = 0L
            )
        } else {
            ShiftTapResult(
                nextState = ShiftState.OFF,
                activatedByAutoCap = false,
                lastManualTapUptimeMs = 0L,
                lastAutoCapDismissUptimeMs = if (activatedByAutoCap) nowUptimeMs else 0L
            )
        }
    }
    ShiftState.CAPS_LOCK -> ShiftTapResult(
        nextState = ShiftState.OFF,
        activatedByAutoCap = false,
        lastManualTapUptimeMs = 0L,
        lastAutoCapDismissUptimeMs = 0L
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

    fun isSymbolsChordHeld(): Boolean =
        activePointers.values.any { it.isModifierHold && it.key.type == KeyActionType.SYMBOLS_TOGGLE }

    fun activePointerCount(): Int = activePointers.size

    fun hitTest(x: Float, y: Float): KeyHitbox? {
        for (box in hitboxes.values) {
            if (box.contains(x, y)) return box
        }
        return null
    }

    /**
     * Dynamic LM-guided hitbox resolution: when a tap lands near the border of a letter key
     * (outer rim zone), a statistically much more probable adjacent letter key gets a subtle,
     * strictly bounded effective-radius boost (max 20% of key width). Disabled when
     * [nextCharWeights] is empty (e.g. password/URL/email/incognito fields or non-letter layouts).
     */
    fun hitTestBiased(
        x: Float,
        y: Float,
        nextCharWeights: Map<Char, Float>
    ): KeyHitbox? {
        val direct = hitTest(x, y)
        if (nextCharWeights.isEmpty() || direct == null) return direct
        if (direct.key.type != KeyActionType.CHAR || direct.key.label.length != 1) return direct
        val directChar = direct.key.label[0].lowercaseChar()
        if (!directChar.isLetter()) return direct

        // Only consider biasing near the outer rim of the directly hit key; center taps always win.
        val normDx = kotlin.math.abs(x - direct.centerX) / (direct.width * 0.5f)
        val normDy = kotlin.math.abs(y - direct.centerY) / (direct.height * 0.5f)
        if (normDx < 0.56f && normDy < 0.60f) return direct

        val directWeight = (nextCharWeights[directChar] ?: 0f).coerceIn(0f, 1f)
        var bestBox = direct
        var bestScore = hypot(x - direct.centerX, y - direct.centerY) - directWeight * direct.width * 0.20f

        val maxSearchDist = direct.width * 0.88f
        for (box in hitboxes.values) {
            if (box.keyId == direct.keyId) continue
            if (box.key.type != KeyActionType.CHAR || box.key.label.length != 1) continue
            val candidateChar = box.key.label[0].lowercaseChar()
            val weight = (nextCharWeights[candidateChar] ?: 0f).coerceIn(0f, 1f)
            if (weight <= directWeight + 0.20f) continue
            val edgeDist = box.distanceToPoint(x, y)
            if (edgeDist > direct.width * 0.20f) continue
            val centerDist = hypot(x - box.centerX, y - box.centerY)
            if (centerDist > maxSearchDist) continue
            val biasedScore = centerDist - weight * box.width * 0.20f
            if (biasedScore < bestScore) {
                bestScore = biasedScore
                bestBox = box
            }
        }
        return bestBox
    }

    fun removeHitbox(keyId: String) {
        hitboxes.remove(keyId)
    }

    fun isPointerCommittedOrCancelled(pointerId: Long): Boolean {
        val touch = activePointers[pointerId] ?: return true
        return touch.alreadyCommitted || touch.cancelledByDrift
    }

    /** Commits any earlier held non-modifier keys in press order before an external key (e.g. Space/Backspace). */
    fun flushPendingRollover(markExternalChord: Boolean = false): List<BoardTouchAction> {
        val actions = mutableListOf<BoardTouchAction>()
        val shiftHeld = isShiftChordHeld()
        val symbolsHeld = isSymbolsChordHeld()
        if (markExternalChord) {
            if (shiftHeld) markModifierChordUsed(KeyActionType.SHIFT)
            if (symbolsHeld) markModifierChordUsed(KeyActionType.SYMBOLS_TOGGLE)
        }
        for (other in activePointers.values) {
            if (!other.isModifierHold && !other.alreadyCommitted && !other.isSwiping &&
                !other.isAltPopup && !other.cancelledByDrift
            ) {
                other.alreadyCommitted = true
                if (shiftHeld) markModifierChordUsed(KeyActionType.SHIFT)
                if (symbolsHeld) markModifierChordUsed(KeyActionType.SYMBOLS_TOGGLE)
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
        val symbolsHeld = isSymbolsChordHeld()
        if (shiftHeld) markModifierChordUsed(KeyActionType.SHIFT)
        if (symbolsHeld) markModifierChordUsed(KeyActionType.SYMBOLS_TOGGLE)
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
