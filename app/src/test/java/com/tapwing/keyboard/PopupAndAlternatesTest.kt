// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.data.TapwingPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupAndAlternatesTest {

    @Test
    fun hintIsAlwaysDefaultSelectedEvenWhenNotALetter() {
        val eAlts = listOf("3", "|", "€", "é", "è", "ê")
        val (leftItems, leftDefault) = orderAlternatesForPopup(eAlts, hint = "3", isRightHalf = false)
        assertEquals("3", leftItems[leftDefault])
        assertEquals(0, leftDefault)

        val oAlts = listOf("9", "{", "ö", "ó", "ò")
        val (rightItems, rightDefault) = orderAlternatesForPopup(oAlts, hint = "9", isRightHalf = true)
        assertEquals("9", rightItems[rightDefault])
        assertEquals(rightItems.lastIndex, rightDefault)

        val aAlts = listOf("@", "ä", "á", "à")
        val (aItems, aDefault) = orderAlternatesForPopup(aAlts, hint = "@", isRightHalf = false)
        assertEquals("@", aItems[aDefault])
    }

    @Test
    fun germanUmlautIsDefaultSelectedOnLongPress() {
        // Issue #139: hold 'a' -> 'ä' is pre-selected, hold-and-release
        // commits it directly; the hint symbol must NOT come first.
        val aAlts = listOf("@", "ä", "á", "à", "â", "ā")
        val (leftItems, leftDefault) = orderAlternatesForPopup(
            aAlts, hint = "@", isRightHalf = false,
            preferredFirst = germanLongPressDefault("a", "de")
        )
        assertEquals("ä", leftItems[leftDefault])
        assertEquals(0, leftDefault)

        val oAlts = listOf("{", "ö", "ó", "ò", "9")
        val (rightItems, rightDefault) = orderAlternatesForPopup(
            oAlts, hint = "{", isRightHalf = true,
            preferredFirst = germanLongPressDefault("o", "de")
        )
        assertEquals("ö", rightItems[rightDefault])
        assertEquals(rightItems.lastIndex, rightDefault)

        val sAlts = listOf("#", "ß", "ş", "ś", "š", "ṣ")
        val (sItems, sDefault) = orderAlternatesForPopup(
            sAlts, hint = "#", isRightHalf = false,
            preferredFirst = germanLongPressDefault("s", "de")
        )
        assertEquals("ß", sItems[sDefault])

        val uAlts = listOf("<", "ü", "ú", "ù", "ū", "ů", "7")
        val (uItems, uDefault) = orderAlternatesForPopup(
            uAlts, hint = "<", isRightHalf = false,
            preferredFirst = germanLongPressDefault("u", "de")
        )
        assertEquals("ü", uItems[uDefault])

        // Non-German locales and other keys keep the old hint-first order.
        assertEquals(null, germanLongPressDefault("a", "en"))
        assertEquals(null, germanLongPressDefault("e", "de"))
    }

    @Test
    fun alternatePopupPositionsDirectlyAbovePressedKeyAndClampsHorizontally() {
        // Bottom-row '.' key at y = 320 (well below gridTop = 100) must open directly above '.' (~268), not at grid top
        val (left, top) = computeAlternatePopupPosition(
            centerXRoot = 900f,
            topYRoot = 320f,
            gridLeftRoot = 0f,
            gridWidthPx = 1080f,
            itemCount = 7,
            itemWidthPx = 88f,
            containerPaddingPx = 8f,
            popupHeightPx = 96f,
            gapPx = 8f,
            edgePx = 12f,
            isRightHalf = true
        )
        assertEquals(320f - 96f - 8f, top, 0.01f)
        assertTrue(left >= 12f)
        val totalWidth = 7 * 88f + 16f
        assertTrue(left + totalWidth <= 1080f - 12f + 0.01f)
    }

    @Test
    fun dragHitTestingAccountsForContainerPaddingAndResetsInsideDeadZone() {
        val leftRoot = 100f
        val pad = 8f
        val itemW = 80f
        val startX = 148f

        // Still in initial dead zone -> stays at defaultIndex = 0
        val (idx0, left0) = resolveAlternateDragIndex(
            xRoot = startX + 5f,
            startXRoot = startX,
            leftRootPx = leftRoot,
            itemCount = 4,
            itemWidthPx = itemW,
            containerPaddingPx = pad,
            deadZonePx = 20f,
            defaultIndex = 0,
            hasLeftDeadZone = false
        )
        assertEquals(0, idx0)
        assertFalse(left0)

        // Drag into item 2 (starts at leftRoot + pad + 2*itemW = 268)
        val (idx2, left2) = resolveAlternateDragIndex(
            xRoot = 270f,
            startXRoot = startX,
            leftRootPx = leftRoot,
            itemCount = 4,
            itemWidthPx = itemW,
            containerPaddingPx = pad,
            deadZonePx = 20f,
            defaultIndex = 0,
            hasLeftDeadZone = false
        )
        assertEquals(2, idx2)
        assertTrue(left2)

        // Slide back into dead zone -> resets to defaultIndex (0), NOT sticky on 2
        val (idxReset, leftReset) = resolveAlternateDragIndex(
            xRoot = startX + 3f,
            startXRoot = startX,
            leftRootPx = leftRoot,
            itemCount = 4,
            itemWidthPx = itemW,
            containerPaddingPx = pad,
            deadZonePx = 20f,
            defaultIndex = 0,
            hasLeftDeadZone = true
        )
        assertEquals(0, idxReset)
        assertTrue(leftReset)
    }

    @Test
    fun keyPreviewIsSuppressedInPasswordFieldsAndWhenDisabledInPrefs() {
        assertTrue(TapwingPrefs().showKeyPopupPreview)
        assertTrue(shouldShowKeyPreview(showKeyPopupPreviewPref = true, isPasswordField = false))
        assertFalse(shouldShowKeyPreview(showKeyPopupPreviewPref = true, isPasswordField = true))
        assertFalse(shouldShowKeyPreview(showKeyPopupPreviewPref = false, isPasswordField = false))
        assertFalse(shouldShowKeyPreview(showKeyPopupPreviewPref = false, isPasswordField = true))
    }

    @Test
    fun gboardTwoRowAndCenteredGermanUmlautPopupGridsMatchSpecification() {
        // 's' with 3 alternates (not on left edge): centers 'ß' -> ["š", "ß", "ś"]
        val sGrid = buildAlternatePopupGrid(
            alternates = listOf("ß", "ś", "š"),
            hint = null,
            isRightHalf = false,
            isLeftEdge = false,
            preferredFirst = germanLongPressDefault("s", "de")
        )
        assertEquals(listOf(listOf("š", "ß", "ś")), sGrid.rows)
        assertEquals(0, sGrid.defaultRow)
        assertEquals(1, sGrid.defaultCol)
        assertEquals("ß", sGrid.rows[sGrid.defaultRow][sGrid.defaultCol])

        // 'o' with 8 alternates on right half: 2 rows of 4, 'ö' pre-selected at bottom-right
        val oGrid = buildAlternatePopupGrid(
            alternates = listOf("ö", "ó", "ô", "ò", "õ", "œ", "ø", "ō"),
            hint = null,
            isRightHalf = true,
            isLeftEdge = false,
            preferredFirst = germanLongPressDefault("o", "de")
        )
        assertEquals(2, oGrid.rows.size)
        assertEquals(listOf("ō", "ø", "œ", "õ"), oGrid.rows[0])
        assertEquals(listOf("ò", "ô", "ó", "ö"), oGrid.rows[1])
        assertEquals(1, oGrid.defaultRow)
        assertEquals(3, oGrid.defaultCol)
        assertEquals("ö", oGrid.rows[oGrid.defaultRow][oGrid.defaultCol])

        // 'a' with 8 alternates on left edge: 2 rows of 4, 'ä' pre-selected at bottom-left
        val aGrid = buildAlternatePopupGrid(
            alternates = listOf("ä", "á", "à", "â", "ā", "å", "ã", "æ"),
            hint = null,
            isRightHalf = false,
            isLeftEdge = true,
            preferredFirst = germanLongPressDefault("a", "de")
        )
        assertEquals(2, aGrid.rows.size)
        assertEquals(1, aGrid.defaultRow)
        assertEquals(0, aGrid.defaultCol)
        assertEquals("ä", aGrid.rows[aGrid.defaultRow][aGrid.defaultCol])
    }

    @Test
    fun twoRowAlternatePopupDragSelectsTopRowAndResetsInsideDeadZone() {
        val rows = listOf(
            listOf("ō", "ø", "œ", "õ"),
            listOf("ò", "ô", "ó", "ö")
        )
        val (left, top) = computeAlternatePopupGridPosition(
            centerXRoot = 900f,
            topYRoot = 400f,
            gridLeftRoot = 0f,
            gridWidthPx = 1080f,
            rowCount = 2,
            colCount = 4,
            defaultCol = 3,
            itemWidthPx = 90f,
            itemHeightPx = 90f,
            containerPaddingPx = 12f,
            gapPx = 8f,
            edgePx = 12f
        )
        // Inside dead zone -> stays on default (bottom-right 'ö')
        val (r0, c0, left0) = resolveAlternateDrag2D(
            xRoot = 902f,
            yRoot = 420f,
            startXRoot = 900f,
            startYRoot = 420f,
            leftRootPx = left,
            topRootPx = top,
            rows = rows,
            itemWidthPx = 90f,
            itemHeightPx = 90f,
            containerPaddingPx = 12f,
            deadZonePx = 20f,
            defaultRow = 1,
            defaultCol = 3,
            hasLeftDeadZone = false
        )
        assertEquals(1, r0)
        assertEquals(3, c0)
        assertFalse(left0)

        // Drag upward & slightly left into top row col 1 ('ø')
        val targetX = left + 12f + 1.5f * 90f
        val targetY = top + 12f + 45f
        val (r1, c1, left1) = resolveAlternateDrag2D(
            xRoot = targetX,
            yRoot = targetY,
            startXRoot = 900f,
            startYRoot = 420f,
            leftRootPx = left,
            topRootPx = top,
            rows = rows,
            itemWidthPx = 90f,
            itemHeightPx = 90f,
            containerPaddingPx = 12f,
            deadZonePx = 20f,
            defaultRow = 1,
            defaultCol = 3,
            hasLeftDeadZone = false
        )
        assertEquals(0, r1)
        assertEquals(1, c1)
        assertTrue(left1)
        assertEquals("ø", rows[r1][c1])
    }

    @Test
    fun fingerOffsetDeadzoneKeepsDefaultOnJitterAndDragDownCancelsPopup() {
        val rows = listOf(listOf("ò", "ô", "ó", "ö"))
        val left = 640f
        val top = 280f
        // Finger landed slightly left of key center (x=885, y=418) and jittered 4px on release
        val (rJitter, cJitter, leftJitter) = resolveAlternateDrag2D(
            xRoot = 889f,
            yRoot = 420f,
            startXRoot = 885f,
            startYRoot = 418f,
            leftRootPx = left,
            topRootPx = top,
            rows = rows,
            itemWidthPx = 90f,
            itemHeightPx = 90f,
            containerPaddingPx = 12f,
            deadZonePx = 20f,
            defaultRow = 0,
            defaultCol = 3,
            hasLeftDeadZone = false
        )
        assertEquals(0, rJitter)
        assertEquals(3, cJitter)
        assertFalse(leftJitter)
        assertEquals("ö", rows[rJitter][cJitter])

        // Dragging clearly downward past key cancels popup (returns -1, -1, true)
        val (rCancel, cCancel, leftCancel) = resolveAlternateDrag2D(
            xRoot = 885f,
            yRoot = 418f + 120f,
            startXRoot = 885f,
            startYRoot = 418f,
            leftRootPx = left,
            topRootPx = top,
            rows = rows,
            itemWidthPx = 90f,
            itemHeightPx = 90f,
            containerPaddingPx = 12f,
            deadZonePx = 20f,
            defaultRow = 0,
            defaultCol = 3,
            hasLeftDeadZone = false
        )
        assertEquals(-1, rCancel)
        assertEquals(-1, cCancel)
        assertTrue(leftCancel)
    }
}
