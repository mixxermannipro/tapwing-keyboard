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
}
