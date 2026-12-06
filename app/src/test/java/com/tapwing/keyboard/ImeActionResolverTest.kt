// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeActionResolverTest {

    @Test
    fun alwaysNewlineOverridesSendButRespectsSingleLineDoneSearchGoNextAndPrevious() {
        val sendRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEND,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.ENTER, sendRes.label)
        assertTrue(sendRes.insertNewlineDirectly)

        val doneRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_DONE,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.DONE, doneRes.label)
        assertFalse(doneRes.insertNewlineDirectly)

        val doneMultilineRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_DONE,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.ENTER, doneMultilineRes.label)
        assertTrue(doneMultilineRes.insertNewlineDirectly)

        val prevRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_PREVIOUS,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.PREVIOUS, prevRes.label)
        assertFalse(prevRes.insertNewlineDirectly)
    }

    @Test
    fun alwaysNewlineKeepsSearchGoAndNextInSingleLineNavigationFields() {
        val searchRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEARCH,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.SEARCH, searchRes.label)
        assertFalse(searchRes.insertNewlineDirectly)

        val goRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_GO,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.GO, goRes.label)
        assertFalse(goRes.insertNewlineDirectly)

        val nextRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_NEXT,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = true
        )
        assertEquals(KeyActionLabel.NEXT, nextRes.label)
        assertFalse(nextRes.insertNewlineDirectly)
    }

    @Test
    fun whatsappRespectsExplicitSendOrSearchAndUsesNewlineWhenNoEnterActionOrMultilineNone() {
        val explicitSend = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEND,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            alwaysNewline = false,
            packageName = "com.whatsapp"
        )
        assertEquals(KeyActionLabel.SEND, explicitSend.label)
        assertFalse(explicitSend.insertNewlineDirectly)

        val chatWithNoEnter = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            alwaysNewline = false,
            packageName = "com.whatsapp"
        )
        assertEquals(KeyActionLabel.ENTER, chatWithNoEnter.label)
        assertTrue(chatWithNoEnter.insertNewlineDirectly)

        val chatWithoutSend = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_NONE,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            alwaysNewline = false,
            packageName = "com.whatsapp"
        )
        assertEquals(KeyActionLabel.ENTER, chatWithoutSend.label)
        assertTrue(chatWithoutSend.insertNewlineDirectly)

        val searchRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEARCH,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false,
            packageName = "com.whatsapp"
        )
        assertEquals(KeyActionLabel.SEARCH, searchRes.label)
        assertFalse(searchRes.insertNewlineDirectly)
        assertTrue(searchRes.sendEnterKeyFallback)
    }

    @Test
    fun browserUrlBarAndGoogleSearchExecuteGoAndSearch() {
        val chromeUrl = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_NONE,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            alwaysNewline = false,
            packageName = "com.android.chrome"
        )
        assertEquals(KeyActionLabel.GO, chromeUrl.label)
        assertFalse(chromeUrl.insertNewlineDirectly)
        assertTrue(chromeUrl.sendEnterKeyFallback)

        val googleSearch = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_UNSPECIFIED,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false,
            packageName = "com.google.android.googlequicksearchbox"
        )
        assertEquals(KeyActionLabel.SEARCH, googleSearch.label)
        assertFalse(googleSearch.insertNewlineDirectly)
        assertTrue(googleSearch.sendEnterKeyFallback)
    }

    @Test
    fun dynamicModeRespectsFormNextPreviousDoneAndMultilineEmailBody() {
        val nextRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_NEXT,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false
        )
        assertEquals(KeyActionLabel.NEXT, nextRes.label)
        assertFalse(nextRes.insertNewlineDirectly)

        val prevRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_PREVIOUS,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false
        )
        assertEquals(KeyActionLabel.PREVIOUS, prevRes.label)
        assertFalse(prevRes.insertNewlineDirectly)
        assertEquals(EditorInfo.IME_ACTION_PREVIOUS, prevRes.editorActionId)

        val doneRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_DONE,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false
        )
        assertEquals(KeyActionLabel.DONE, doneRes.label)
        assertFalse(doneRes.insertNewlineDirectly)

        val multilineEmail = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_NONE,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            alwaysNewline = false,
            packageName = "com.google.android.gm"
        )
        assertEquals(KeyActionLabel.ENTER, multilineEmail.label)
        assertTrue(multilineEmail.insertNewlineDirectly)
    }

    @Test
    fun noEnterActionFlagAlwaysForcesNewlineEvenWithSearchOrGo() {
        val sendRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false
        )
        assertEquals(KeyActionLabel.ENTER, sendRes.label)
        assertTrue(sendRes.insertNewlineDirectly)

        val searchRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false
        )
        assertEquals(KeyActionLabel.ENTER, searchRes.label)
        assertTrue(searchRes.insertNewlineDirectly)

        val goRes = ImeActionResolver.resolve(
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_ENTER_ACTION,
            inputType = InputType.TYPE_CLASS_TEXT,
            alwaysNewline = false
        )
        assertEquals(KeyActionLabel.ENTER, goRes.label)
        assertTrue(goRes.insertNewlineDirectly)
    }
}
