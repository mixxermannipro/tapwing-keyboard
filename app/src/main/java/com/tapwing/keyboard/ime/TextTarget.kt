// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import com.tapwing.keyboard.undo.UndoAnchor

/**
 * Lean abstraction over Android's [InputConnection] so IME editing logic can be
 * tested directly on the JVM with a deterministic fake without Robolectric/emulators.
 */
interface TextTarget {
    fun commitText(text: String, newCursorPosition: Int = 1): Boolean
    fun setComposingText(text: String, newCursorPosition: Int = 1): Boolean
    fun finishComposingText(): Boolean
    fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean
    fun getTextBeforeCursor(n: Int): String
    fun getTextAfterCursor(n: Int): String
    fun getSelectedText(): String
    fun replaceText(beforeLength: Int, afterLength: Int, original: String, replacement: String): Boolean
    fun deleteLastGrapheme(): Boolean
    fun deleteBeforeText(expected: String): Boolean
    fun readUndoAnchor(): UndoAnchor?
    fun sendKeyEvent(event: KeyEvent): Boolean
    fun performEditorAction(actionCode: Int): Boolean
    fun batchEdit(block: () -> Unit)
}

internal class InputConnectionTextTarget(
    private val ic: InputConnection
) : TextTarget {
    override fun commitText(text: String, newCursorPosition: Int): Boolean =
        ic.safeCommitText(text, newCursorPosition)

    override fun setComposingText(text: String, newCursorPosition: Int): Boolean =
        runCatching { ic.setComposingText(text, newCursorPosition) }.getOrDefault(false)

    override fun finishComposingText(): Boolean {
        ic.safeFinishComposingText()
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        ic.safeDeleteSurroundingCodePoints(beforeLength, afterLength)

    override fun getTextBeforeCursor(n: Int): String = ic.safeGetTextBeforeCursor(n)

    override fun getTextAfterCursor(n: Int): String = ic.safeGetTextAfterCursor(n)

    override fun getSelectedText(): String = ic.safeGetSelectedText()

    override fun replaceText(beforeLength: Int, afterLength: Int, original: String, replacement: String): Boolean =
        ic.replaceEditorText(beforeLength, afterLength, original, replacement)

    override fun deleteLastGrapheme(): Boolean = ic.safeDeleteLastGrapheme()

    override fun deleteBeforeText(expected: String): Boolean = ic.safeDeleteBeforeText(expected)

    override fun readUndoAnchor(): UndoAnchor? = ic.readUndoAnchor()

    override fun sendKeyEvent(event: KeyEvent): Boolean = ic.safeSendKeyEvent(event)

    override fun performEditorAction(actionCode: Int): Boolean = ic.safePerformEditorAction(actionCode)

    override fun batchEdit(block: () -> Unit) = ic.safeBatchEdit(block)
}
