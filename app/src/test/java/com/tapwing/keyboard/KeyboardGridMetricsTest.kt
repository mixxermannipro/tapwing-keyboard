// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ui.keyboard.KeyboardFieldContext
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.ui.keyboard.ShiftGlyphVisual
import com.tapwing.keyboard.ui.keyboard.ShiftState
import com.tapwing.keyboard.ui.keyboard.computeKeyboardGridMetrics
import com.tapwing.keyboard.ui.keyboard.resolveShiftGlyphVisual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardGridMetricsTest {

    @Test
    fun shiftGlyphVisualClearlyDistinguishesOffSingleShiftAndCapsLock() {
        assertEquals(
            ShiftGlyphVisual(filled = false, showCapsLockBar = false),
            resolveShiftGlyphVisual(ShiftState.OFF)
        )
        assertEquals(
            ShiftGlyphVisual(filled = true, showCapsLockBar = false),
            resolveShiftGlyphVisual(ShiftState.ONCE)
        )
        assertEquals(
            ShiftGlyphVisual(filled = true, showCapsLockBar = true),
            resolveShiftGlyphVisual(ShiftState.CAPS_LOCK)
        )
    }

    @Test
    fun totalGridHeightRemainsConstantAcrossAllLayoutPages() {
        val presets = listOf(44, 48, 56)
        val scales = listOf(85, 100, 115)
        val screenConfigs = listOf(400 to 800, 840 to 390)

        for ((screenW, screenH) in screenConfigs) {
            for (preset in presets) {
                for (scale in scales) {
                    for (showNumberRow in listOf(true, false)) {
                        for (rounded in listOf(true, false)) {
                            val lettersRows = if (showNumberRow) 5 else 4
                            val letters = computeKeyboardGridMetrics(
                                presetRowHeightDp = preset,
                                scalePercent = scale,
                                showNumberRow = showNumberRow,
                                roundedExpressiveKeys = rounded,
                                activeRowCount = lettersRows,
                                screenWidthDp = screenW,
                                screenHeightDp = screenH
                            )
                            val symbols = computeKeyboardGridMetrics(
                                presetRowHeightDp = preset,
                                scalePercent = scale,
                                showNumberRow = showNumberRow,
                                roundedExpressiveKeys = rounded,
                                activeRowCount = 4,
                                screenWidthDp = screenW,
                                screenHeightDp = screenH
                            )
                            assertEquals(letters.totalGridHeightDp, symbols.totalGridHeightDp, 0.01f)
                            assertEquals(
                                letters.totalGridHeightDp,
                                lettersRows * letters.rowSlotHeightDp,
                                0.05f
                            )
                            assertEquals(
                                symbols.totalGridHeightDp,
                                4 * symbols.rowSlotHeightDp,
                                0.05f
                            )
                            assertTrue(symbols.keyVisualHeightDp >= 24f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun symbolsPageUsesWiderVerticalSpacingWhenNumberRowIsEnabled() {
        val letters = computeKeyboardGridMetrics(
            presetRowHeightDp = 48,
            scalePercent = 100,
            showNumberRow = true,
            roundedExpressiveKeys = true,
            activeRowCount = 5
        )
        val symbols = computeKeyboardGridMetrics(
            presetRowHeightDp = 48,
            scalePercent = 100,
            showNumberRow = true,
            roundedExpressiveKeys = true,
            activeRowCount = 4
        )

        assertTrue(
            "Expected wider vertical spacing in 4-row ?123 mode than 5-row LETTERS",
            symbols.keyInnerPaddingVerticalDp > letters.keyInnerPaddingVerticalDp + 3f
        )
        assertTrue(
            "Expected key pill height in ?123 mode to stay balanced close to LETTERS",
            kotlin.math.abs(symbols.keyVisualHeightDp - letters.keyVisualHeightDp) <= 4f
        )
        assertFalse(symbols.rowSlotHeightDp == letters.rowSlotHeightDp)
    }

    @Test
    fun realKeyboardLayoutsProduceIdenticalTotalHeightAcrossAllPages() {
        for (locale in listOf("de_DE", "en_US")) {
            for (showNumberRow in listOf(true, false)) {
                val pages = listOf(
                    KeyboardLayoutPage.LETTERS,
                    KeyboardLayoutPage.SYMBOLS,
                    KeyboardLayoutPage.SYMBOLS_EXT,
                    KeyboardLayoutPage.NUMPAD,
                    KeyboardLayoutPage.PHONE_PAD
                )
                val heights = pages.map { page ->
                    val rowCount = KeyboardLayouts.rowsFor(
                        page = page,
                        locale = locale,
                        showGermanUmlauts = false,
                        showNumberRow = showNumberRow,
                        fieldContext = KeyboardFieldContext.DEFAULT
                    ).size
                    val metrics = computeKeyboardGridMetrics(
                        presetRowHeightDp = 48,
                        scalePercent = 100,
                        showNumberRow = showNumberRow,
                        roundedExpressiveKeys = true,
                        activeRowCount = rowCount
                    )
                    rowCount * metrics.rowSlotHeightDp
                }
                val expected = heights.first()
                heights.forEachIndexed { idx, h ->
                    assertEquals("Page ${pages[idx]} height mismatch for $locale", expected, h, 0.05f)
                }
            }
        }
    }
}
