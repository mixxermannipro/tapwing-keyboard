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

    @Test
    fun classifyFoldPostureHandlesUnfoldedBookTabletopAndFlat() {
        assertEquals(FoldPosture.NONE, classifyFoldPosture(emptyList()))
        assertEquals(
            FoldPosture.FLAT_HORIZONTAL,
            classifyFoldPosture(
                listOf(
                    FoldFeatureSnapshot(
                        orientation = FoldHingeOrientation.HORIZONTAL,
                        state = FoldHingeState.FLAT,
                        isSeparating = false
                    )
                )
            )
        )
        assertEquals(
            FoldPosture.UNFOLDED_VERTICAL,
            classifyFoldPosture(
                listOf(
                    FoldFeatureSnapshot(
                        orientation = FoldHingeOrientation.VERTICAL,
                        state = FoldHingeState.FLAT,
                        isSeparating = false
                    )
                )
            )
        )
        assertEquals(
            FoldPosture.BOOK,
            classifyFoldPosture(
                listOf(
                    FoldFeatureSnapshot(
                        orientation = FoldHingeOrientation.VERTICAL,
                        state = FoldHingeState.HALF_OPENED,
                        isSeparating = true
                    )
                )
            )
        )
        assertEquals(
            FoldPosture.TABLETOP,
            classifyFoldPosture(
                listOf(
                    FoldFeatureSnapshot(
                        orientation = FoldHingeOrientation.HORIZONTAL,
                        state = FoldHingeState.HALF_OPENED,
                        isSeparating = true
                    )
                )
            )
        )
        // Half-opened posture takes precedence over flat features if multiple are reported.
        assertEquals(
            FoldPosture.TABLETOP,
            classifyFoldPosture(
                listOf(
                    FoldFeatureSnapshot(FoldHingeOrientation.VERTICAL, FoldHingeState.FLAT, isSeparating = false),
                    FoldFeatureSnapshot(FoldHingeOrientation.HORIZONTAL, FoldHingeState.HALF_OPENED, isSeparating = true)
                )
            )
        )
        assertEquals(
            FoldPosture.BOOK,
            classifyFoldPosture(
                listOf(
                    FoldFeatureSnapshot(FoldHingeOrientation.HORIZONTAL, FoldHingeState.FLAT, isSeparating = false),
                    FoldFeatureSnapshot(FoldHingeOrientation.VERTICAL, FoldHingeState.HALF_OPENED, isSeparating = true)
                )
            )
        )
    }

    @Test
    fun autoSplitDetectsFoldablePosturesEvenBelow600dpAndStaysOffOnFlatPhones() {
        val auto = com.tapwing.keyboard.data.SplitKeyboardMode.AUTO
        val off = com.tapwing.keyboard.data.SplitKeyboardMode.OFF
        val always = com.tapwing.keyboard.data.SplitKeyboardMode.ALWAYS

        // Unfolded vertical, book, and tabletop trigger split even when smallestScreenWidthDp < 600.
        for (posture in listOf(FoldPosture.UNFOLDED_VERTICAL, FoldPosture.BOOK, FoldPosture.TABLETOP)) {
            assertTrue(
                "Expected split for $posture below 600dp",
                shouldUseSplitKeyboard(auto, smallestScreenWidthDp = 500, isOneHanded = false, isNumpad = false, foldPosture = posture)
            )
            assertEquals(always, resolveEffectiveSplitKeyboardMode(auto, smallestScreenWidthDp = 500, foldPosture = posture))
            // One-handed, numpad, and explicit OFF still suppress split.
            assertTrue(!shouldUseSplitKeyboard(auto, smallestScreenWidthDp = 500, isOneHanded = true, isNumpad = false, foldPosture = posture))
            assertTrue(!shouldUseSplitKeyboard(auto, smallestScreenWidthDp = 500, isOneHanded = false, isNumpad = true, foldPosture = posture))
            assertTrue(!shouldUseSplitKeyboard(off, smallestScreenWidthDp = 500, isOneHanded = false, isNumpad = false, foldPosture = posture))
            assertEquals(off, resolveEffectiveSplitKeyboardMode(off, smallestScreenWidthDp = 500, foldPosture = posture))
        }

        // Flat horizontal flip phone stays unsplit below 600dp, splits on wide tablet >= 600dp.
        assertTrue(!shouldUseSplitKeyboard(auto, smallestScreenWidthDp = 390, isOneHanded = false, isNumpad = false, foldPosture = FoldPosture.FLAT_HORIZONTAL))
        assertEquals(off, resolveEffectiveSplitKeyboardMode(auto, smallestScreenWidthDp = 390, foldPosture = FoldPosture.FLAT_HORIZONTAL))
        assertTrue(shouldUseSplitKeyboard(auto, smallestScreenWidthDp = 680, isOneHanded = false, isNumpad = false, foldPosture = FoldPosture.FLAT_HORIZONTAL))
        assertEquals(always, resolveEffectiveSplitKeyboardMode(auto, smallestScreenWidthDp = 680, foldPosture = FoldPosture.FLAT_HORIZONTAL))

        // Standard flat phone / tablet (NONE) keeps smallestScreenWidthDp >= 600 fallback.
        assertEquals(off, resolveEffectiveSplitKeyboardMode(auto, smallestScreenWidthDp = 390, foldPosture = FoldPosture.NONE))
        assertEquals(always, resolveEffectiveSplitKeyboardMode(auto, smallestScreenWidthDp = 600, foldPosture = FoldPosture.NONE))

        // Explicit ALWAYS stays ALWAYS regardless of posture or width.
        assertEquals(always, resolveEffectiveSplitKeyboardMode(always, smallestScreenWidthDp = 360, foldPosture = FoldPosture.NONE))
    }
}
