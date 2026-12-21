// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.inputmethodservice.InputMethodService
import android.os.Build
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
    fun setComposingRegion(start: Int, end: Int): Boolean
    fun finishComposingText(): Boolean
    fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean
    fun getTextBeforeCursor(n: Int): String
    fun getTextAfterCursor(n: Int): String
    fun getSelectedText(): String
    fun getSurroundingSnapshot(beforeChars: Int = 160, afterChars: Int = 32): SurroundingSnapshot
    fun getCursorCapsMode(reqModes: Int): Int
    fun getSelectionStart(): Int?
    fun setSelection(start: Int, end: Int = start): Boolean
    fun replaceText(beforeLength: Int, afterLength: Int, original: String, replacement: String): Boolean
    fun deleteLastGrapheme(): Boolean
    fun deleteBeforeText(expected: String): Boolean
    fun readUndoAnchor(): UndoAnchor?
    fun sendKeyEvent(event: KeyEvent): Boolean
    fun sendDownUpKeyEvents(keyCode: Int): Boolean
    fun performEditorAction(actionCode: Int): Boolean
    fun sendDefaultEditorAction(fromEnterKey: Boolean): Boolean
    fun performContextMenuAction(id: Int): Boolean
    fun batchEdit(block: () -> Unit)
}

internal class InputConnectionTextTarget(
    private val ic: InputConnection,
    private val service: InputMethodService? = null
) : TextTarget {
    override fun commitText(text: String, newCursorPosition: Int): Boolean =
        ic.safeCommitText(text, newCursorPosition)

    override fun setComposingText(text: String, newCursorPosition: Int): Boolean =
        runCatching { ic.setComposingText(text, newCursorPosition) }.getOrDefault(false)

    override fun setComposingRegion(start: Int, end: Int): Boolean =
        runCatching { ic.setComposingRegion(start, end) }.getOrDefault(false)

    override fun finishComposingText(): Boolean {
        ic.safeFinishComposingText()
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        ic.safeDeleteSurroundingCodePoints(beforeLength, afterLength)

    override fun getTextBeforeCursor(n: Int): String = ic.safeGetTextBeforeCursor(n)

    override fun getTextAfterCursor(n: Int): String = ic.safeGetTextAfterCursor(n)

    override fun getSelectedText(): String = ic.safeGetSelectedText()

    override fun getSurroundingSnapshot(beforeChars: Int, afterChars: Int): SurroundingSnapshot =
        ic.safeGetSurroundingSnapshot(beforeChars, afterChars)

    override fun getCursorCapsMode(reqModes: Int): Int =
        runCatching { ic.getCursorCapsMode(reqModes) }.getOrDefault(0)

    override fun getSelectionStart(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching { ic.getSurroundingText(0, 0, 0) }.getOrNull()?.let { s ->
            val normalizedStart = minOf(s.selectionStart, s.selectionEnd)
            if (s.offset >= 0 && normalizedStart >= 0) s.offset + normalizedStart else null
        }
    }

    override fun setSelection(start: Int, end: Int): Boolean = ic.safeSetSelection(start, end)

    override fun replaceText(beforeLength: Int, afterLength: Int, original: String, replacement: String): Boolean =
        ic.replaceEditorText(beforeLength, afterLength, original, replacement)

    override fun deleteLastGrapheme(): Boolean = ic.safeDeleteLastGrapheme()

    override fun deleteBeforeText(expected: String): Boolean = ic.safeDeleteBeforeText(expected)

    override fun readUndoAnchor(): UndoAnchor? = ic.readUndoAnchor()

    override fun sendKeyEvent(event: KeyEvent): Boolean = ic.safeSendKeyEvent(event)

    override fun sendDownUpKeyEvents(keyCode: Int): Boolean {
        service?.sendDownUpKeyEvents(keyCode) ?: return false
        return true
    }

    override fun performEditorAction(actionCode: Int): Boolean = ic.safePerformEditorAction(actionCode)

    override fun sendDefaultEditorAction(fromEnterKey: Boolean): Boolean =
        service?.sendDefaultEditorAction(fromEnterKey) ?: false

    override fun performContextMenuAction(id: Int): Boolean = ic.safePerformContextMenuAction(id)

    override fun batchEdit(block: () -> Unit) = ic.safeBatchEdit(block)
}
