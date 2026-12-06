// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitKeyboardTest {

    @Test
    fun splitsLetterAndSpaceRowsIntoBalancedLeftAndRightHalves() {
        val topRow = "qwertzuiopü".map { ch ->
            KeySpec(label = ch.toString())
        }
        val splitTop = splitKeyboardRow(topRow)
        assertEquals(2, splitTop.size)
        assertEquals(5, splitTop[0].size)
        assertEquals(6, splitTop[1].size)

        val spaceRow = listOf(
            KeySpec(label = "?123", type = KeyActionType.SYMBOLS_TOGGLE, weight = 1.3f),
            KeySpec(label = ",", output = ","),
            KeySpec(label = "DE", type = KeyActionType.SPACE, output = " ", weight = 4.6f),
            KeySpec(label = ".", output = "."),
            KeySpec(label = "↵", type = KeyActionType.ENTER, weight = 1.6f)
        )
        val splitSpace = splitKeyboardRow(spaceRow)
        assertEquals(2, splitSpace.size)
        assertTrue(splitSpace[0].last().type == KeyActionType.SPACE)
        assertTrue(splitSpace[1].first().type == KeyActionType.SPACE)
    }

    @Test
    fun rowHeightScalingIsLinearAndLandscapeRemainsCompact() {
        val normalNoNum = computeScaledRowHeightDp(presetRowHeightDp = 48, scalePercent = 100, showNumberRow = false, isNumpadPage = false)
        val tallNoNum = computeScaledRowHeightDp(presetRowHeightDp = 56, scalePercent = 100, showNumberRow = false, isNumpadPage = false)
        val normalWithNum = computeScaledRowHeightDp(presetRowHeightDp = 48, scalePercent = 100, showNumberRow = true, isNumpadPage = false)
        val tallWithNum = computeScaledRowHeightDp(presetRowHeightDp = 56, scalePercent = 100, showNumberRow = true, isNumpadPage = false)

        // Scaling ratio from 48dp -> 56dp must be identical with and without number row (no double-multiplication!)
        val ratioNoNum = tallNoNum / normalNoNum
        val ratioWithNum = tallWithNum / normalWithNum
        assertEquals(ratioNoNum, ratioWithNum, 0.01f)

        // Phone in landscape (840x390dp, 5 rows): total grid height must stay <= 50% of screen height
        val landscapeRowH = computeScaledRowHeightDp(
            presetRowHeightDp = 52,
            scalePercent = 110,
            showNumberRow = true,
            isNumpadPage = false,
            screenWidthDp = 840,
            screenHeightDp = 390,
            rowCount = 5,
            rowGapDp = 6f
        )
        assertTrue("Expected landscape total grid <= 195dp, got ${(landscapeRowH + 6f) * 5}", (landscapeRowH + 6f) * 5 <= 195f)
    }

    @Test
    fun autoSplitRequiresTabletSmallestScreenWidthNotPhoneLandscape() {
        // Smartphone rotated to landscape: smallestScreenWidthDp = 390 (< 600) -> must NOT auto-split
        assertTrue(!shouldUseSplitKeyboard(com.tapwing.keyboard.data.SplitKeyboardMode.AUTO, smallestScreenWidthDp = 390, isOneHanded = false, isNumpad = false))
        // Tablet / unfolded foldable: smallestScreenWidthDp = 680 (>= 600) -> auto-splits
        assertTrue(shouldUseSplitKeyboard(com.tapwing.keyboard.data.SplitKeyboardMode.AUTO, smallestScreenWidthDp = 680, isOneHanded = false, isNumpad = false))
    }
}
