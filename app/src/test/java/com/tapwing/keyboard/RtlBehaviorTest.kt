// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ime.FakeTextTarget
import com.tapwing.keyboard.ime.TextInputCoordinator
import com.tapwing.keyboard.ime.UndoLabelKind
import com.tapwing.keyboard.ime.UndoLabels
import com.tapwing.keyboard.ui.keyboard.RtlBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RtlBehaviorTest {
    @Test
    fun rtlLocalesDetected() {
        listOf("ar", "ar-SA", "he", "he_IL", "fa", "fa-IR", "ur").forEach { assertTrue(it, RtlBehavior.isRtlLocale(it)) }
        listOf("de", "en-US", "ru").forEach { assertFalse(it, RtlBehavior.isRtlLocale(it)) }
    }

    @Test
    fun cursorSwipeDirectionInvertedOnlyForRtl() {
        assertEquals(-3, RtlBehavior.cursorDeltaForSwipe("ar", 3))
        assertEquals(2, RtlBehavior.cursorDeltaForSwipe("he", -2))
        assertEquals(-1, RtlBehavior.cursorDeltaForSwipe("fa", 1))
        assertEquals(3, RtlBehavior.cursorDeltaForSwipe("de", 3))
        assertEquals(0, RtlBehavior.cursorDeltaForSwipe("ar", 0))
    }

    @Test
    fun coordinatorMovesCursorLogicallyBackwardOnRightSwipeInRtl() {
        val coord = TextInputCoordinator()
        val rtl = FakeTextTarget("abcdef", initialCursor = 3)
        coord.moveCursor2D(rtl, dx = 2, dy = 0, locale = "ar")
        assertEquals(1, rtl.selStart)
        val ltr = FakeTextTarget("abcdef", initialCursor = 3)
        coord.moveCursor2D(ltr, dx = 2, dy = 0, locale = "de")
        assertEquals(5, ltr.selStart)
    }

    @Test
    fun undoLabelsLocalizedForHebrewAndPersian() {
        UndoLabelKind.values().forEach { kind ->
            val en = UndoLabels.format("en", kind, count = 2, detail = "x")
            listOf("he", "fa", "he-IL", "fa-IR").forEach {
                val label = UndoLabels.format(it, kind, count = 2, detail = "x")
                assertNotEquals(" ", en, label)
            }
        }
    }
}
