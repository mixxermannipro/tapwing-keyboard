// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.view.KeyEvent
import com.tapwing.keyboard.undo.UndoAnchor

/**
 * Deterministic in-memory [TextTarget] for pure JVM end-to-end IME tests.
 */
class FakeTextTarget(initialText: String = "", initialCursor: Int = initialText.length) : TextTarget {
    private val buffer = StringBuilder(initialText)
    var selStart: Int = initialCursor.coerceIn(0, initialText.length)
        private set
    var selEnd: Int = selStart
        private set
    val sentKeyEvents = mutableListOf<KeyEvent>()
    val performedEditorActions = mutableListOf<Int>()

    val text: String get() = buffer.toString()

    fun setSelection(start: Int, end: Int = start) {
        selStart = start.coerceIn(0, buffer.length)
        selEnd = end.coerceIn(selStart, buffer.length)
    }

    override fun commitText(text: String, newCursorPosition: Int): Boolean {
        buffer.replace(selStart, selEnd, text)
        val pos = if (newCursorPosition > 0) selStart + text.length else selStart
        selStart = pos.coerceIn(0, buffer.length)
        selEnd = selStart
        return true
    }

    override fun setComposingText(text: String, newCursorPosition: Int): Boolean =
        commitText(text, newCursorPosition)

    override fun finishComposingText(): Boolean = true

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        val delStart = runCatching {
            Character.offsetByCodePoints(buffer, selStart, -beforeLength)
        }.getOrElse { 0 }.coerceIn(0, selStart)
        val delEnd = runCatching {
            Character.offsetByCodePoints(buffer, selEnd, afterLength)
        }.getOrElse { buffer.length }.coerceIn(selEnd, buffer.length)
        buffer.delete(selEnd, delEnd)
        buffer.delete(delStart, selStart)
        selStart = delStart
        selEnd = delStart
        return true
    }

    override fun getTextBeforeCursor(n: Int): String {
        val start = (selStart - n).coerceAtLeast(0)
        return buffer.substring(start, selStart)
    }

    override fun getTextAfterCursor(n: Int): String {
        val end = (selEnd + n).coerceAtMost(buffer.length)
        return buffer.substring(selEnd, end)
    }

    override fun getSelectedText(): String =
        if (selStart < selEnd) buffer.substring(selStart, selEnd) else ""

    override fun replaceText(beforeLength: Int, afterLength: Int, original: String, replacement: String): Boolean {
        val start = (selStart - beforeLength).coerceAtLeast(0)
        val end = (selEnd + afterLength).coerceAtMost(buffer.length)
        if (buffer.substring(start, end) != original) return false
        buffer.replace(start, end, replacement)
        selStart = start + replacement.length
        selEnd = selStart
        return true
    }

    override fun deleteLastGrapheme(): Boolean {
        if (selStart != selEnd) return commitText("", 1)
        if (selStart == 0) return false
        val prev = Character.offsetByCodePoints(buffer, selStart, -1)
        buffer.delete(prev, selStart)
        selStart = prev
        selEnd = prev
        return true
    }

    override fun deleteBeforeText(expected: String): Boolean {
        if (expected.isEmpty() || selStart < expected.length) return false
        val start = selStart - expected.length
        if (buffer.substring(start, selStart) != expected) return false
        buffer.delete(start, selStart)
        selStart = start
        selEnd = start
        return true
    }

    override fun readUndoAnchor(): UndoAnchor = UndoAnchor(
        before = getTextBeforeCursor(64),
        selected = getSelectedText(),
        after = getTextAfterCursor(64),
        offset = selStart
    )

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        sentKeyEvents += event
        return true
    }

    override fun performEditorAction(actionCode: Int): Boolean {
        performedEditorActions += actionCode
        return true
    }

    override fun batchEdit(block: () -> Unit) = block()
}
