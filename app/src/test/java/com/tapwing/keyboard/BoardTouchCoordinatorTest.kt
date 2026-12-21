// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeySpec
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.BoardTouchAction
import com.tapwing.keyboard.ui.keyboard.BoardTouchCoordinator
import com.tapwing.keyboard.ui.keyboard.KeyHitbox
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.ui.keyboard.keyboardKeyIdentity
import com.tapwing.keyboard.ui.keyboard.keyboardRowIdentity
import com.tapwing.keyboard.ui.keyboard.resolveShiftTap
import com.tapwing.keyboard.ui.keyboard.splitKeyboardRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardTouchCoordinatorTest {

    private val keyA = KeySpec(label = "a", output = "a", type = KeyActionType.CHAR)
    private val keyB = KeySpec(label = "b", output = "b", type = KeyActionType.CHAR)
    private val keyShift = KeySpec(label = "⇧", output = "", type = KeyActionType.SHIFT)

    private fun setupCoordinator(): BoardTouchCoordinator {
        val coord = BoardTouchCoordinator()
        coord.registerHitbox(KeyHitbox("shift", keyShift, 0f, 100f, 60f, 160f))
        coord.registerHitbox(KeyHitbox("a", keyA, 60f, 100f, 120f, 160f))
        coord.registerHitbox(KeyHitbox("b", keyB, 120f, 100f, 180f, 160f))
        return coord
    }

    @Test
    fun rolloverAutoCommitsInExactPressOrder() {
        val coord = setupCoordinator()
        val committed = mutableListOf<String>()

        // a↓ b↓ b↑ a↑ must produce "ab", NOT "ba"
        coord.onPointerDown(1L, "a", keyA, 90f, 130f)
            .filterIsInstance<BoardTouchAction.CommitKey>()
            .forEach { committed += it.key.output }
        assertTrue("First key should wait until rollover or up", committed.isEmpty())

        coord.onPointerDown(2L, "b", keyB, 150f, 130f)
            .filterIsInstance<BoardTouchAction.CommitKey>()
            .forEach { committed += it.key.output }
        assertEquals(listOf("a"), committed)

        coord.onPointerUp(2L, 150f, 130f)
            .filterIsInstance<BoardTouchAction.CommitKey>()
            .forEach { committed += it.key.output }
        assertEquals(listOf("a", "b"), committed)

        coord.onPointerUp(1L, 90f, 130f)
            .filterIsInstance<BoardTouchAction.CommitKey>()
            .forEach { committed += it.key.output }
        assertEquals(listOf("a", "b"), committed)
    }

    @Test
    fun shiftHoldChordProducesUppercaseAndSnapsBackOnRelease() {
        val coord = setupCoordinator()

        val downShift = coord.onPointerDown(1L, "shift", keyShift, 30f, 130f)
        assertTrue(downShift.any { it is BoardTouchAction.ModifierChordStarted })
        assertTrue(coord.isShiftChordHeld())

        coord.onPointerDown(2L, "a", keyA, 90f, 130f)
        val upA = coord.onPointerUp(2L, 90f, 130f)
        val commitA = upA.filterIsInstance<BoardTouchAction.CommitKey>().single()
        assertEquals("a", commitA.key.output)
        assertTrue("Expected forceShifted=true during Shift chord", commitA.forceShifted)

        val upShift = coord.onPointerUp(1L, 30f, 130f)
        assertTrue("Releasing Shift after chord should NOT emit normal Shift tap", upShift.none { it is BoardTouchAction.CommitKey })
        assertTrue(upShift.any { it is BoardTouchAction.ModifierChordEnded })
        assertFalse(coord.isShiftChordHeld())
    }

    @Test
    fun shiftSlideToKeyCommitsShiftedTargetAndEndsChord() {
        val coord = setupCoordinator()

        coord.onPointerDown(1L, "shift", keyShift, 30f, 130f)
        coord.onPointerMove(1L, 90f, 130f)
        val up = coord.onPointerUp(1L, 90f, 130f)

        val commit = up.filterIsInstance<BoardTouchAction.CommitKey>().single()
        assertEquals("a", commit.key.output)
        assertTrue("Slide from Shift to 'a' must commit shifted 'A'", commit.forceShifted)
        assertTrue(up.any { it is BoardTouchAction.ModifierChordEnded })
    }

    @Test
    fun driftBeyondOnePointFiveKeyWidthsCancelsNonSwipeCommit() {
        val coord = setupCoordinator()

        coord.onPointerDown(1L, "a", keyA, 90f, 130f)
        // Key 'a' is 60px wide -> 1.5x = 90px outside right edge (120 + 95 = 215)
        val moveActions = coord.onPointerMove(1L, 220f, 130f, canSwipe = false)
        assertTrue(moveActions.any { it is BoardTouchAction.HidePreview })

        val upActions = coord.onPointerUp(1L, 220f, 130f)
        assertTrue("Drifted touch must not commit key", upActions.none { it is BoardTouchAction.CommitKey })
    }

    @Test
    fun shiftDoubleTapTimeoutAndAutoCapSingleTapBehavior() {
        // Single tap on Shift while auto-cap is active -> OFF (never CAPS_LOCK)
        val fromAutoCap = resolveShiftTap(
            currentState = ShiftState.ONCE,
            activatedByAutoCap = true,
            lastManualTapUptimeMs = 0L,
            nowUptimeMs = 1_000L
        )
        assertEquals(ShiftState.OFF, fromAutoCap.nextState)

        // Manual tap 1 -> ONCE
        val tap1 = resolveShiftTap(
            currentState = ShiftState.OFF,
            activatedByAutoCap = false,
            lastManualTapUptimeMs = 0L,
            nowUptimeMs = 2_000L
        )
        assertEquals(ShiftState.ONCE, tap1.nextState)

        // Manual tap 2 within 350ms -> CAPS_LOCK
        val tap2Fast = resolveShiftTap(
            currentState = tap1.nextState,
            activatedByAutoCap = tap1.activatedByAutoCap,
            lastManualTapUptimeMs = tap1.lastManualTapUptimeMs,
            nowUptimeMs = 2_250L
        )
        assertEquals(ShiftState.CAPS_LOCK, tap2Fast.nextState)

        // Manual tap 2 after > 350ms -> OFF
        val tap2Slow = resolveShiftTap(
            currentState = tap1.nextState,
            activatedByAutoCap = tap1.activatedByAutoCap,
            lastManualTapUptimeMs = tap1.lastManualTapUptimeMs,
            nowUptimeMs = 2_500L
        )
        assertEquals(ShiftState.OFF, tap2Slow.nextState)

        // Tap from CAPS_LOCK -> OFF
        val fromCaps = resolveShiftTap(
            currentState = ShiftState.CAPS_LOCK,
            activatedByAutoCap = false,
            lastManualTapUptimeMs = 0L,
            nowUptimeMs = 3_000L
        )
        assertEquals(ShiftState.OFF, fromCaps.nextState)
    }

    @Test
    fun flushPendingRolloverCommitsHeldCharBeforeSpaceOrBackspace() {
        val coord = setupCoordinator()

        // Hold 'a' down without lifting yet (fast thumb rollover into Space/Backspace)
        val downA = coord.onPointerDown(1L, "a", keyA, 90f, 130f)
        assertTrue(downA.none { it is BoardTouchAction.CommitKey })

        // Space or Backspace flushes pending held character BEFORE handling Space/Backspace
        val flushed = coord.flushPendingRollover()
        val committed = flushed.filterIsInstance<BoardTouchAction.CommitKey>()
        assertEquals(1, committed.size)
        assertEquals("a", committed.single().key.output)
        assertTrue(flushed.any { it is BoardTouchAction.HidePreview && it.pointerId == 1L })

        // Subsequent lift of 'a' must NOT double-commit 'a'
        val upA = coord.onPointerUp(1L, 90f, 130f)
        assertTrue(upA.none { it is BoardTouchAction.CommitKey })
    }

    @Test
    fun shiftDoubleTapFromAutoCapPromotesToCapsLockInTwoTaps() {
        // Tap 1 dismisses auto-cap ONCE -> OFF and records lastAutoCapDismissUptimeMs
        val tap1 = resolveShiftTap(
            currentState = ShiftState.ONCE,
            activatedByAutoCap = true,
            lastManualTapUptimeMs = 0L,
            nowUptimeMs = 1_000L
        )
        assertEquals(ShiftState.OFF, tap1.nextState)
        assertEquals(1_000L, tap1.lastAutoCapDismissUptimeMs)

        // Tap 2 within 350ms promotes directly to CAPS_LOCK (2 taps total, Gboard behavior)
        val tap2Fast = resolveShiftTap(
            currentState = tap1.nextState,
            activatedByAutoCap = tap1.activatedByAutoCap,
            lastManualTapUptimeMs = tap1.lastManualTapUptimeMs,
            nowUptimeMs = 1_220L,
            lastAutoCapDismissUptimeMs = tap1.lastAutoCapDismissUptimeMs
        )
        assertEquals(ShiftState.CAPS_LOCK, tap2Fast.nextState)

        // Slow Tap 2 (> 350ms) stays normal manual ONCE
        val tap2Slow = resolveShiftTap(
            currentState = tap1.nextState,
            activatedByAutoCap = tap1.activatedByAutoCap,
            lastManualTapUptimeMs = tap1.lastManualTapUptimeMs,
            nowUptimeMs = 1_500L,
            lastAutoCapDismissUptimeMs = tap1.lastAutoCapDismissUptimeMs
        )
        assertEquals(ShiftState.ONCE, tap2Slow.nextState)
    }

    @Test
    fun dynamicLmHitboxBiasAssistsOuterRimTapWithoutOverridingCenterTap() {
        val coord = setupCoordinator()
        // 'a' is [60..120], centerX=90; 'b' is [120..180], centerX=150
        val strongBWeights = mapOf('b' to 0.95f, 'a' to 0.05f)

        // Dead-center tap on 'a' ALWAYS stays 'a' regardless of LM weights
        assertEquals("a", coord.hitTestBiased(90f, 130f, strongBWeights)?.keyId)

        // Rim tap 3px inside 'a' right next to 'b' (x = 117f) snaps to strongly predicted 'b'
        assertEquals("b", coord.hitTestBiased(117f, 130f, strongBWeights)?.keyId)

        // With empty weights (e.g. password field), exact geometric box 'a' wins
        assertEquals("a", coord.hitTestBiased(117f, 130f, emptyMap())?.keyId)
    }

    @Test
    fun externalKeyFlushMarksActiveModifierChordsUsedAndPreventsStuckSymbolsOrShift() {
        val coord = setupCoordinator()
        val symKey = KeySpec(label = "?123", type = KeyActionType.SYMBOLS_TOGGLE)
        val shiftKey = KeySpec(label = "⇧", type = KeyActionType.SHIFT)

        coord.onPointerDown(1L, "sym", symKey, 20f, 200f)
        coord.flushPendingRollover(markExternalChord = true)
        val upSym = coord.onPointerUp(1L, 20f, 200f)
        assertTrue("Expected no SYMBOLS_TOGGLE commit after chorded Space/Backspace: $upSym", upSym.none { it is BoardTouchAction.CommitKey })

        coord.onPointerDown(2L, "shift", shiftKey, 20f, 180f)
        coord.flushPendingRollover(markExternalChord = true)
        val upShift = coord.onPointerUp(2L, 20f, 180f)
        assertTrue("Expected no SHIFT commit after chorded Space/Backspace: $upShift", upShift.none { it is BoardTouchAction.CommitKey })
    }

    @Test
    fun rolloverCommittedPointerReportsCommittedAndMultiCharAlternatesPreserveCase() {
        val coord = setupCoordinator()
        val aKey = KeySpec(label = "a", type = KeyActionType.CHAR)
        val bKey = KeySpec(label = "b", type = KeyActionType.CHAR)

        coord.onPointerDown(10L, "a", aKey, 90f, 130f)
        assertTrue(!coord.isPointerCommittedOrCancelled(10L))
        coord.onPointerDown(11L, "b", bKey, 150f, 130f)
        assertTrue("Rollover-committed pointer must be flagged so hold/swipe cannot double-commit", coord.isPointerCommittedOrCancelled(10L))

        assertEquals(".de", com.tapwing.keyboard.ui.keyboard.applyShiftCase(".de", ShiftState.CAPS_LOCK, "de"))
        assertEquals("https://", com.tapwing.keyboard.ui.keyboard.applyShiftCase("https://", ShiftState.ONCE, "en"))
        assertEquals("Ä", com.tapwing.keyboard.ui.keyboard.applyShiftCase("ä", ShiftState.ONCE, "de"))
        assertEquals("ẞ", com.tapwing.keyboard.ui.keyboard.applyShiftCase("ß", ShiftState.CAPS_LOCK, "de"))
    }

    @Test
    fun symbolsToggleRowAndKeyIdentityRemainStableAcrossNumberRowTransition() {
        val locales = listOf("de", "en", "fr", "ar")
        for (locale in locales) {
            for (showNumberRow in listOf(true, false)) {
                for (isSplit in listOf(false, true)) {
                    val lettersRows = KeyboardLayouts.rowsFor(
                        page = KeyboardLayoutPage.LETTERS,
                        locale = locale,
                        showGermanUmlauts = false,
                        showNumberRow = showNumberRow
                    )
                    val symbolsRows = KeyboardLayouts.rowsFor(
                        page = KeyboardLayoutPage.SYMBOLS,
                        locale = locale,
                        showGermanUmlauts = false,
                        showNumberRow = showNumberRow
                    )

                    val lettersToggle = findSymbolsToggle(lettersRows, isSplit)
                    val symbolsToggle = findSymbolsToggle(symbolsRows, isSplit)

                    assertEquals(
                        "Row identity mismatch for locale=$locale showNumberRow=$showNumberRow isSplit=$isSplit",
                        keyboardRowIdentity(lettersToggle.rowIndex, lettersRows.size),
                        keyboardRowIdentity(symbolsToggle.rowIndex, symbolsRows.size)
                    )
                    assertEquals(
                        "Key identity mismatch for locale=$locale showNumberRow=$showNumberRow isSplit=$isSplit",
                        keyboardKeyIdentity(
                            effectiveLayoutPage = KeyboardLayoutPage.LETTERS,
                            rowIndex = lettersToggle.rowIndex,
                            totalRows = lettersRows.size,
                            halfIdx = lettersToggle.halfIdx,
                            keyIdx = lettersToggle.keyIdx,
                            keySpec = lettersToggle.keySpec
                        ),
                        keyboardKeyIdentity(
                            effectiveLayoutPage = KeyboardLayoutPage.SYMBOLS,
                            rowIndex = symbolsToggle.rowIndex,
                            totalRows = symbolsRows.size,
                            halfIdx = symbolsToggle.halfIdx,
                            keyIdx = symbolsToggle.keyIdx,
                            keySpec = symbolsToggle.keySpec
                        )
                    )
                }
            }
        }
    }

    @Test
    fun symbolsToggleTapCommitsAfterHeightChangeAndChordSnapsBackWithoutCommit() {
        val coord = BoardTouchCoordinator()
        val symToggleKey = KeySpec(label = "?123", type = KeyActionType.SYMBOLS_TOGGLE)
        val atKey = KeySpec(label = "@", output = "@", type = KeyActionType.CHAR)
        val toggleKeyId = "KEY_SYMBOLS_TOGGLE_0_0_0"
        val atKeyId = "SYMBOLS_1_0_0_CHAR_@"

        // 5-row LETTERS bottom key hitbox
        coord.registerHitbox(KeyHitbox(toggleKeyId, symToggleKey, 0f, 400f, 60f, 500f))
        val downActions = coord.onPointerDown(1L, toggleKeyId, symToggleKey, 30f, 450f)
        assertTrue(downActions.any { it is BoardTouchAction.ModifierChordStarted && it.key.type == KeyActionType.SYMBOLS_TOGGLE })
        assertTrue(coord.isSymbolsChordHeld())

        // Simulate 4-row SYMBOLS layout resizing the bottom key hitbox in-place and adding '@'
        coord.registerHitbox(KeyHitbox(toggleKeyId, KeySpec(label = "ABC", type = KeyActionType.SYMBOLS_TOGGLE), 0f, 375f, 60f, 500f))
        coord.registerHitbox(KeyHitbox(atKeyId, atKey, 0f, 125f, 60f, 250f))

        val tapUpActions = coord.onPointerUp(1L, 30f, 450f)
        assertTrue(
            "Expected CommitKey(SYMBOLS_TOGGLE) on tap release: $tapUpActions",
            tapUpActions.any { it is BoardTouchAction.CommitKey && it.key.type == KeyActionType.SYMBOLS_TOGGLE }
        )
        assertTrue(
            "Expected ModifierChordEnded on tap release: $tapUpActions",
            tapUpActions.any { it is BoardTouchAction.ModifierChordEnded && it.key.type == KeyActionType.SYMBOLS_TOGGLE }
        )

        // Second sequence: hold ?123, tap '@', release ?123 -> chord ends without CommitKey(SYMBOLS_TOGGLE)
        coord.onPointerDown(2L, toggleKeyId, symToggleKey, 30f, 450f)
        assertTrue(coord.isSymbolsChordHeld())
        coord.onPointerDown(3L, atKeyId, atKey, 30f, 180f)
        val atUpActions = coord.onPointerUp(3L, 30f, 180f)
        assertTrue(atUpActions.any { it is BoardTouchAction.CommitKey && it.key.output == "@" })

        val chordUpActions = coord.onPointerUp(2L, 30f, 450f)
        assertTrue(
            "Expected ModifierChordEnded on chord release: $chordUpActions",
            chordUpActions.any { it is BoardTouchAction.ModifierChordEnded && it.key.type == KeyActionType.SYMBOLS_TOGGLE }
        )
        assertTrue(
            "Releasing ?123 after chording '@' must NOT commit SYMBOLS_TOGGLE: $chordUpActions",
            chordUpActions.none { it is BoardTouchAction.CommitKey }
        )
        assertFalse(coord.isSymbolsChordHeld())
    }

    private data class ToggleLocation(
        val rowIndex: Int,
        val halfIdx: Int,
        val keyIdx: Int,
        val keySpec: KeySpec
    )

    private fun findSymbolsToggle(rows: List<List<KeySpec>>, isSplit: Boolean): ToggleLocation {
        rows.forEachIndexed { rowIndex, row ->
            val halves = if (isSplit) splitKeyboardRow(row) else listOf(row)
            halves.forEachIndexed { halfIdx, half ->
                half.forEachIndexed { keyIdx, keySpec ->
                    if (keySpec.type == KeyActionType.SYMBOLS_TOGGLE) {
                        return ToggleLocation(rowIndex, halfIdx, keyIdx, keySpec)
                    }
                }
            }
        }
        error("No SYMBOLS_TOGGLE key found in layout (isSplit=$isSplit)")
    }
}
