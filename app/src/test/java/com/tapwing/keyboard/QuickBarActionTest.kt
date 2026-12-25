// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickBarActionTest {

    @Test
    fun serializesAndParsesCustomOrderEmptyAndDefaults() {
        assertEquals(QuickBarAction.DEFAULT_ACTIONS, QuickBarAction.parse(null))
        assertEquals(QuickBarAction.DEFAULT_ACTIONS, QuickBarAction.parse("INVALID_ENTRY"))

        val custom = listOf(
            QuickBarAction.APPLE_MODE,
            QuickBarAction.RESIZE,
            QuickBarAction.WRITING_TOOLS,
            QuickBarAction.CLIPBOARD
        )
        val encoded = QuickBarAction.serialize(custom)
        assertEquals("APPLE_MODE,RESIZE,WRITING_TOOLS,CLIPBOARD", encoded)
        assertEquals(custom, QuickBarAction.parse(encoded))

        val emptyEncoded = QuickBarAction.serialize(emptyList())
        assertTrue(QuickBarAction.parse(emptyEncoded).isEmpty())

        val deduped = QuickBarAction.parse("RESIZE,UNKNOWN,RESIZE,EMOJI,UNDO")
        assertEquals(listOf(QuickBarAction.RESIZE, QuickBarAction.EMOJI, QuickBarAction.UNDO), deduped)

        val legacyScanIgnored = QuickBarAction.parse("SETTINGS,SCAN_TEXT,QUICK_SEARCH,CLIPBOARD")
        assertEquals(listOf(QuickBarAction.SETTINGS, QuickBarAction.CLIPBOARD), legacyScanIgnored)
        assertEquals(QuickBarAction.DEFAULT_ACTIONS, QuickBarAction.parse("SCAN_TEXT,QUICK_SEARCH"))
    }

    @Test
    fun moveAddRemoveEnforceBoundsAndCap() {
        var list = listOf(QuickBarAction.WRITING_TOOLS, QuickBarAction.CLIPBOARD, QuickBarAction.SETTINGS)

        list = QuickBarAction.move(list, 2, 0)
        assertEquals(
            listOf(QuickBarAction.SETTINGS, QuickBarAction.WRITING_TOOLS, QuickBarAction.CLIPBOARD),
            list
        )
        // Out of bounds leaves list unchanged
        assertEquals(list, QuickBarAction.move(list, -1, 1))
        assertEquals(list, QuickBarAction.move(list, 0, 99))

        // Duplicate add ignored
        assertEquals(list, QuickBarAction.add(list, QuickBarAction.SETTINGS))

        // Fill up to MAX_PINNED_ACTIONS and confirm cap is respected
        var full = emptyList<QuickBarAction>()
        QuickBarAction.entries.forEach { full = QuickBarAction.add(full, it) }
        assertEquals(QuickBarAction.MAX_PINNED_ACTIONS, full.size)

        // Remove works cleanly
        val removed = QuickBarAction.remove(list, QuickBarAction.WRITING_TOOLS)
        assertEquals(listOf(QuickBarAction.SETTINGS, QuickBarAction.CLIPBOARD), removed)
    }

    @Test
    fun migratesLegacyIconTogglesCleanly() {
        val migrated = QuickBarAction.fromLegacyToggles(
            showWritingTools = false,
            showClipboard = true,
            showScanText = false
        )
        assertEquals(
            listOf(QuickBarAction.SETTINGS, QuickBarAction.TRANSLATE, QuickBarAction.CLIPBOARD),
            migrated
        )
    }

    @Test
    fun hardwareKeyboardActiveShows44DpCompanionBarAndHidesSoftKeys() {
        val qwerty = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY
        )
        assertTrue(qwerty.hardwareKeyboardActive)
        assertTrue(qwerty.showCompanionBar)
        assertFalse(qwerty.showSoftKeys)

        val twelveKey = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_12KEY
        )
        assertTrue(twelveKey.hardwareKeyboardActive)
        assertTrue(twelveKey.showCompanionBar)
        assertFalse(twelveKey.showSoftKeys)

        assertEquals(44, HardwareKeyboardCompactState.COMPANION_BAR_HEIGHT_DP)
        assertEquals(
            listOf(QuickBarAction.CLIPBOARD, QuickBarAction.EMOJI),
            QuickBarAction.COMPANION_BAR_ACTIONS
        )
    }

    @Test
    fun hardwareKeyboardInactiveOrMissingKeysRestoresNormalSoftKeys() {
        val hidden = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_YES,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY
        )
        assertFalse(hidden.hardwareKeyboardActive)
        assertFalse(hidden.showCompanionBar)
        assertTrue(hidden.showSoftKeys)

        val undefinedHidden = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_UNDEFINED,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY
        )
        assertFalse(undefinedHidden.hardwareKeyboardActive)
        assertFalse(undefinedHidden.showCompanionBar)
        assertTrue(undefinedHidden.showSoftKeys)

        val noKeys = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_NO_KEYS
        )
        assertFalse(noKeys.hardwareKeyboardActive)
        assertFalse(noKeys.showCompanionBar)
        assertTrue(noKeys.showSoftKeys)

        val undefinedKeys = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_UNDEFINED
        )
        assertFalse(undefinedKeys.hardwareKeyboardActive)
        assertFalse(undefinedKeys.showCompanionBar)
        assertTrue(undefinedKeys.showSoftKeys)
    }

    @Test
    fun panelOpenOrExpandedSoftKeysTemporarilyHidesCompanionBar() {
        val withPanelOpen = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY,
            panelOpen = true
        )
        assertTrue(withPanelOpen.hardwareKeyboardActive)
        assertFalse(withPanelOpen.showCompanionBar)
        assertTrue(withPanelOpen.showSoftKeys)

        val expanded = HardwareKeyboardCompactState.resolve(
            hardKeyboardHidden = HardwareKeyboardCompactState.HARD_KEYBOARD_HIDDEN_NO,
            keyboardType = HardwareKeyboardCompactState.KEYBOARD_QWERTY,
            softKeysExpanded = true
        )
        assertTrue(expanded.hardwareKeyboardActive)
        assertFalse(expanded.showCompanionBar)
        assertTrue(expanded.showSoftKeys)
    }

    @Test
    fun evaluatesInputViewShownForHardwareKeyboardWithoutBreakingNormalMode() {
        assertTrue(
            HardwareKeyboardCompactState.shouldEvaluateInputViewShown(
                systemWantsInputView = false,
                hardwareKeyboardActive = true
            )
        )
        assertTrue(
            HardwareKeyboardCompactState.shouldEvaluateInputViewShown(
                systemWantsInputView = true,
                hardwareKeyboardActive = true
            )
        )
        assertTrue(
            HardwareKeyboardCompactState.shouldEvaluateInputViewShown(
                systemWantsInputView = true,
                hardwareKeyboardActive = false
            )
        )
        assertFalse(
            HardwareKeyboardCompactState.shouldEvaluateInputViewShown(
                systemWantsInputView = false,
                hardwareKeyboardActive = false
            )
        )
    }
}
