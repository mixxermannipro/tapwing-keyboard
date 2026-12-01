// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextInputCoordinatorTest {

    @Test
    fun doubleSpacePeriodInsertsPeriodAndSmartBackspaceRevertsToSingleSpace() {
        val target = FakeTextTarget("Hallo")
        val coord = TextInputCoordinator()

        assertTrue(coord.handleSpace(target, nowUptimeMs = 1_000L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertEquals("Hallo ", target.text)

        assertTrue(coord.handleSpace(target, nowUptimeMs = 1_250L, doubleSpacePeriodEnabled = true, languageToolsAllowed = true))
        assertEquals("Hallo. ", target.text)

        // 1-tap smart Backspace reverts ". " back to " "
        assertTrue(coord.handleBackspace(target, smartBackspaceUndo = true))
        assertEquals("Hallo ", target.text)
    }

    @Test
    fun deletingSelectedTextRecordsUndoAndSupportsFullUndoRedoCycle() {
        val target = FakeTextTarget("Hallo Welt")
        target.setSelection(6, 10) // select "Welt"
        val coord = TextInputCoordinator()

        assertTrue(coord.handleBackspace(target, smartBackspaceUndo = true))
        assertEquals("Hallo ", target.text)
        assertTrue(coord.undoManager.canUndo())

        assertTrue(coord.performUndo(target))
        assertEquals("Hallo Welt", target.text)
        assertTrue(coord.undoManager.canRedo())

        assertTrue(coord.performRedo(target))
        assertEquals("Hallo ", target.text)
    }

    @Test
    fun multiWordSwipeDeleteCombinesChunksIntoSingleUndoRestore() {
        val target = FakeTextTarget("eins zwei drei")
        val coord = TextInputCoordinator()

        assertEquals(" drei", coord.deletePreviousWordStep(target))
        assertEquals(" zwei", coord.deletePreviousWordStep(target))
        assertEquals("eins", target.text)

        val banner = coord.finishWordDeleteUndo(target, isGerman = true)
        assertNotNull(banner)
        assertEquals("2 Wörter wiederherstellen", banner?.label)

        assertTrue(coord.performUndo(target))
        assertEquals("eins zwei drei", target.text)
    }

    @Test
    fun clipboardSessionControllerEnforcesTtlAndKeepsOtpChipsOnTyping() {
        val clip = ClipboardSessionController(normalChipLifetimeMs = 20_000L, verificationCodeLifetimeMs = 90_000L)

        // Regular copy dismisses on key press
        val regular = clip.onClipboardText("Hello", timestampMs = 1_000L, nowMs = 2_000L, isVerificationCode = false)
        assertNotNull(regular)
        clip.onKeyPressedDismissRegular()
        assertNull(clip.activeChip)

        // 2FA OTP survives regular key press and expires only after 90s
        val otp = clip.onClipboardText("482910", timestampMs = 5_000L, nowMs = 6_000L, isVerificationCode = true)
        assertNotNull(otp)
        clip.onKeyPressedDismissRegular()
        assertNotNull(clip.activeChip)
        assertFalse(clip.expireIfNeeded(nowMs = 50_000L))
        assertTrue(clip.expireIfNeeded(nowMs = 100_000L))
        assertNull(clip.activeChip)
    }
}
