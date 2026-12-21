// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.KeyEvent
import com.tapwing.keyboard.undo.UndoAnchor

/**
 * Deterministic in-memory [TextTarget] for pure JVM end-to-end IME tests,
 * including composing-span tracking (`setComposingText`, `setComposingRegion`, `finishComposingText`).
 */
class FakeTextTarget(initialText: String = "", initialCursor: Int = initialText.length) : TextTarget {
    private val buffer = StringBuilder(initialText)
    var selStart: Int = initialCursor.coerceIn(0, initialText.length)
        private set
    var selEnd: Int = selStart
        private set
    var composingStart: Int = -1
        private set
    var composingEnd: Int = -1
        private set
    val sentKeyEvents = mutableListOf<KeyEvent>()
    val sentDownUpKeyCodes = mutableListOf<Int>()
    val performedEditorActions = mutableListOf<Int>()
    val performedContextMenuActions = mutableListOf<Int>()
    var defaultEditorActionResult: Boolean = true

    val text: String get() = buffer.toString()
    val composingText: String
        get() = if (composingStart in 0..composingEnd && composingEnd <= buffer.length) {
            buffer.substring(composingStart, composingEnd)
        } else ""

    override fun commitText(text: String, newCursorPosition: Int): Boolean {
        val (replaceStart, replaceEnd) = if (composingStart in 0..composingEnd && composingEnd <= buffer.length) {
            composingStart to composingEnd
        } else {
            selStart to selEnd
        }
        buffer.replace(replaceStart, replaceEnd, text)
        composingStart = -1
        composingEnd = -1
        val pos = if (newCursorPosition > 0) replaceStart + text.length else replaceStart
        selStart = pos.coerceIn(0, buffer.length)
        selEnd = selStart
        return true
    }

    override fun setComposingText(text: String, newCursorPosition: Int): Boolean {
        val (replaceStart, replaceEnd) = if (composingStart in 0..composingEnd && composingEnd <= buffer.length) {
            composingStart to composingEnd
        } else {
            selStart to selEnd
        }
        buffer.replace(replaceStart, replaceEnd, text)
        if (text.isEmpty()) {
            composingStart = -1
            composingEnd = -1
        } else {
            composingStart = replaceStart
            composingEnd = replaceStart + text.length
        }
        val pos = if (newCursorPosition > 0) replaceStart + text.length else replaceStart
        selStart = pos.coerceIn(0, buffer.length)
        selEnd = selStart
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        if (start < 0 || end < start || end > buffer.length) return false
        composingStart = start
        composingEnd = end
        return true
    }

    override fun finishComposingText(): Boolean {
        // Mimic real editors: finishing a composing region moves the cursor
        // to the end of the region. This is what made the mid-word delete bug
        // (Issue #139) real on device while unit tests stayed green.
        if (composingStart in 0..composingEnd && composingEnd <= buffer.length) {
            selStart = composingEnd
            selEnd = composingEnd
        }
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
        val delStart = runCatching {
            Character.offsetByCodePoints(buffer, selStart, -beforeLength)
        }.getOrElse { 0 }.coerceIn(0, selStart)
        val delEnd = runCatching {
            Character.offsetByCodePoints(buffer, selEnd, afterLength)
        }.getOrElse { buffer.length }.coerceIn(selEnd, buffer.length)
        buffer.delete(selEnd, delEnd)
        buffer.delete(delStart, selStart)
        composingStart = -1
        composingEnd = -1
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

    override fun getSurroundingSnapshot(beforeChars: Int, afterChars: Int): SurroundingSnapshot =
        SurroundingSnapshot(
            before = getTextBeforeCursor(beforeChars),
            selected = getSelectedText(),
            after = getTextAfterCursor(afterChars)
        )

    override fun getCursorCapsMode(reqModes: Int): Int {
        if ((reqModes and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) {
            return InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        return 0
    }

    override fun getSelectionStart(): Int = selStart

    override fun setSelection(start: Int, end: Int): Boolean {
        selStart = start.coerceIn(0, buffer.length)
        selEnd = end.coerceIn(selStart, buffer.length)
        return true
    }

    override fun replaceText(beforeLength: Int, afterLength: Int, original: String, replacement: String): Boolean {
        val start = (selStart - beforeLength).coerceAtLeast(0)
        val end = (selEnd + afterLength).coerceAtMost(buffer.length)
        if (buffer.substring(start, end) != original) return false
        buffer.replace(start, end, replacement)
        composingStart = -1
        composingEnd = -1
        selStart = start + replacement.length
        selEnd = selStart
        return true
    }

    override fun deleteLastGrapheme(): Boolean {
        if (selStart != selEnd) return commitText("", 1)
        if (selStart == 0) return false
        val len = lastGraphemeClusterLength(buffer.substring(0, selStart)).coerceAtLeast(1)
        val prev = (selStart - len).coerceAtLeast(0)
        buffer.delete(prev, selStart)
        if (composingStart >= 0 && selStart <= composingEnd) {
            composingEnd = (composingEnd - (selStart - prev)).coerceAtLeast(composingStart)
            if (composingEnd <= composingStart) {
                composingStart = -1
                composingEnd = -1
            }
        }
        selStart = prev
        selEnd = prev
        return true
    }

    override fun deleteBeforeText(expected: String): Boolean {
        if (expected.isEmpty() || selStart < expected.length) return false
        val start = selStart - expected.length
        if (buffer.substring(start, selStart) != expected) return false
        buffer.delete(start, selStart)
        composingStart = -1
        composingEnd = -1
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

    override fun sendDownUpKeyEvents(keyCode: Int): Boolean {
        sentDownUpKeyCodes += keyCode
        return true
    }

    override fun performEditorAction(actionCode: Int): Boolean {
        performedEditorActions += actionCode
        return true
    }

    override fun sendDefaultEditorAction(fromEnterKey: Boolean): Boolean = defaultEditorActionResult

    override fun performContextMenuAction(id: Int): Boolean {
        performedContextMenuActions += id
        return true
    }

    override fun batchEdit(block: () -> Unit) = block()
}
