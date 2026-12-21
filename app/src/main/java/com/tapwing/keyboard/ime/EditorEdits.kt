// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.os.Build
import android.view.KeyEvent
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import com.tapwing.keyboard.undo.UndoAnchor

private const val ANCHOR_WINDOW = 24
private const val WRITING_LIMIT = 8_000

data class SurroundingSnapshot(
    val before: String = "",
    val selected: String = "",
    val after: String = ""
)

/**
 * Computes the UTF-16 length of the trailing grapheme cluster in [text],
 * keeping surrogate pairs, combining marks, variation selectors, ZWJ emoji sequences,
 * regional-indicator flag pairs, and CRLF intact.
 */
internal fun lastGraphemeClusterLength(text: String): Int {
    if (text.isEmpty()) return 0
    var idx = text.length

    // CRLF is a single grapheme cluster
    if (idx >= 2 && text[idx - 1] == '\n' && text[idx - 2] == '\r') {
        return 2
    }

    // Regional indicator flag pairs (e.g. 🇩🇪 = two RI codepoints)
    val lastCp = Character.codePointBefore(text, idx)
    if (isRegionalIndicator(lastCp)) {
        var riStart = idx
        var riCount = 0
        while (riStart > 0) {
            val cp = Character.codePointBefore(text, riStart)
            if (!isRegionalIndicator(cp)) break
            riStart -= Character.charCount(cp)
            riCount++
        }
        val toConsume = if (riCount >= 2 && riCount % 2 == 0) 2 else 1
        var consumed = 0
        var pos = idx
        repeat(toConsume) {
            val cp = Character.codePointBefore(text, pos)
            val cc = Character.charCount(cp)
            pos -= cc
            consumed += cc
        }
        return consumed
    }

    // Scan backward over combining/extending marks and ZWJ chains
    while (idx > 0) {
        val cp = Character.codePointBefore(text, idx)
        idx -= Character.charCount(cp)

        if (isGraphemeExtend(cp)) {
            continue
        }

        // Base character consumed; if preceded by ZWJ (0x200D), keep joining the previous emoji
        if (idx > 0 && Character.codePointBefore(text, idx) == ZWJ_CODEPOINT) {
            idx -= Character.charCount(ZWJ_CODEPOINT)
            continue
        }
        break
    }

    return (text.length - idx).coerceAtLeast(1)
}

internal fun lastGraphemeCodePointCount(text: String): Int {
    val len = lastGraphemeClusterLength(text)
    if (len == 0) return 0
    return Character.codePointCount(text, text.length - len, text.length)
}

/**
 * Computes the UTF-16 length of the leading grapheme cluster in [text],
 * keeping surrogate pairs, combining marks, variation selectors, ZWJ emoji sequences,
 * regional-indicator flag pairs, and CRLF intact.
 */
internal fun firstGraphemeClusterLength(text: String): Int {
    if (text.isEmpty()) return 0
    if (text.length >= 2 && text[0] == '\r' && text[1] == '\n') {
        return 2
    }
    val firstCp = Character.codePointAt(text, 0)
    var idx = Character.charCount(firstCp)
    if (isRegionalIndicator(firstCp)) {
        if (idx < text.length) {
            val secondCp = Character.codePointAt(text, idx)
            if (isRegionalIndicator(secondCp)) {
                idx += Character.charCount(secondCp)
            }
        }
        return idx
    }
    while (idx < text.length) {
        val cp = Character.codePointAt(text, idx)
        if (isGraphemeExtend(cp)) {
            idx += Character.charCount(cp)
            continue
        }
        if (cp == ZWJ_CODEPOINT) {
            idx += Character.charCount(cp)
            if (idx < text.length) {
                val joined = Character.codePointAt(text, idx)
                idx += Character.charCount(joined)
                continue
            }
        }
        break
    }
    return idx.coerceAtLeast(1)
}

/**
 * Drops a partial leading surrogate or orphaned combining mark produced when
 * `getTextBeforeCursor(n)` cuts mid-grapheme.
 */
internal fun trimLeadingPartialGrapheme(text: String): String {
    if (text.isEmpty()) return text
    var start = 0
    if (text[start].isLowSurrogate()) {
        start++
    }
    while (start < text.length) {
        val cp = Character.codePointAt(text, start)
        if (cp == ZWJ_CODEPOINT || isGraphemeExtend(cp)) {
            start += Character.charCount(cp)
        } else {
            break
        }
    }
    return if (start == 0) text else text.substring(start)
}

private const val ZWJ_CODEPOINT = 0x200D

private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

private fun isGraphemeExtend(cp: Int): Boolean {
    if (cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF) return true // Variation selectors
    if (cp in 0x1F3FB..0x1F3FF) return true // Emoji skin-tone modifiers
    if (cp in 0xE0020..0xE007F) return true // Tag characters (subdivision flags)
    if (cp == 0x20E3) return true // Combining enclosing keycap
    return when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }
}

internal fun InputConnection.safeGetTextBeforeCursor(n: Int): String =
    runCatching { getTextBeforeCursor(n, 0)?.toString().orEmpty() }.getOrDefault("")

internal fun InputConnection.safeGetTextAfterCursor(n: Int): String =
    runCatching { getTextAfterCursor(n, 0)?.toString().orEmpty() }.getOrDefault("")

internal fun InputConnection.safeGetSelectedText(): String =
    runCatching { getSelectedText(0)?.toString().orEmpty() }.getOrDefault("")

internal fun InputConnection.safeGetSurroundingSnapshot(
    beforeChars: Int = 160,
    afterChars: Int = 32
): SurroundingSnapshot = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getSurroundingText(beforeChars, afterChars, 0)?.let { surrounding ->
            val rawStart = surrounding.selectionStart
            val rawEnd = surrounding.selectionEnd
            val start = minOf(rawStart, rawEnd)
            val end = maxOf(rawStart, rawEnd)
            if (start in 0..surrounding.text.length && end in start..surrounding.text.length) {
                return SurroundingSnapshot(
                    before = surrounding.text.subSequence(0, start).toString(),
                    selected = surrounding.text.subSequence(start, end).toString(),
                    after = surrounding.text.subSequence(end, surrounding.text.length).toString()
                )
            }
        }
    }
    SurroundingSnapshot(
        before = safeGetTextBeforeCursor(beforeChars),
        selected = safeGetSelectedText(),
        after = safeGetTextAfterCursor(afterChars)
    )
}.getOrDefault(SurroundingSnapshot())

internal fun InputConnection.safeCommitText(text: CharSequence, newCursorPosition: Int = 1): Boolean =
    runCatching { commitText(text, newCursorPosition) }.getOrDefault(false)

internal fun InputConnection.safeFinishComposingText(): Boolean =
    runCatching { finishComposingText() }.getOrDefault(false)

internal fun InputConnection.safePerformEditorAction(editorAction: Int): Boolean =
    runCatching { performEditorAction(editorAction) }.getOrDefault(false)

internal fun InputConnection.safePerformContextMenuAction(id: Int): Boolean =
    runCatching { performContextMenuAction(id) }.getOrDefault(false)

internal fun InputConnection.safeSendKeyEvent(event: KeyEvent): Boolean =
    runCatching { sendKeyEvent(event) }.getOrDefault(false)

internal fun InputConnection.safeSetSelection(start: Int, end: Int): Boolean =
    runCatching { setSelection(start, end) }.getOrDefault(false)

internal inline fun InputConnection.safeBatchEdit(block: () -> Unit) {
    runCatching { beginBatchEdit() }
    try {
        block()
    } finally {
        runCatching { endBatchEdit() }
    }
}

internal fun InputConnection.safeDeleteSurroundingCodePoints(
    beforeCodePoints: Int,
    afterCodePoints: Int = 0
): Boolean = runCatching {
    if (beforeCodePoints <= 0 && afterCodePoints <= 0) return true
    deleteSurroundingTextInCodePoints(beforeCodePoints.coerceAtLeast(0), afterCodePoints.coerceAtLeast(0))
}.getOrDefault(false)

internal fun InputConnection.safeDeleteBeforeText(textToDelete: String): Boolean {
    if (textToDelete.isEmpty()) return true
    val cpCount = Character.codePointCount(textToDelete, 0, textToDelete.length)
    return safeDeleteSurroundingCodePoints(cpCount, 0)
}

internal fun InputConnection.safeDeleteLastGrapheme(): Boolean {
    val tail = runCatching { getTextBeforeCursor(64, 0)?.toString() }.getOrNull() ?: return false
    if (tail.isEmpty()) return false
    val cpCount = lastGraphemeCodePointCount(tail).coerceAtLeast(1)
    return safeDeleteSurroundingCodePoints(cpCount, 0)
}

internal fun InputConnection.readUndoAnchor(): UndoAnchor? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getSurroundingText(ANCHOR_WINDOW, ANCHOR_WINDOW, 0)?.let { surrounding ->
            val rawStart = surrounding.selectionStart
            val rawEnd = surrounding.selectionEnd
            val start = minOf(rawStart, rawEnd)
            val end = maxOf(rawStart, rawEnd)
            if (start !in 0..surrounding.text.length || end !in start..surrounding.text.length) return null
            return UndoAnchor(
                surrounding.text.subSequence(0, start).toString().takeLast(ANCHOR_WINDOW),
                surrounding.text.subSequence(start, end).toString(),
                surrounding.text.subSequence(end, surrounding.text.length).toString().take(ANCHOR_WINDOW),
                (surrounding.offset + start).takeIf { surrounding.offset >= 0 }
            )
        }
    }
    val before = getTextBeforeCursor(ANCHOR_WINDOW, 0)?.toString() ?: return null
    val after = getTextAfterCursor(ANCHOR_WINDOW, 0)?.toString() ?: return null
    UndoAnchor(before, getSelectedText(0)?.toString().orEmpty(), after, null)
}.getOrNull()

/** A write target is specific to the original selection or the original complete field. */
internal data class WritingTarget(
    val text: String,
    val beforeLength: Int,
    val afterLength: Int,
    val anchor: UndoAnchor
) {
    fun replace(connection: InputConnection, replacement: String): Boolean {
        if (connection.readWritingTarget() != this) return false
        return connection.replaceEditorText(beforeLength, afterLength, text, replacement)
    }
}

internal fun InputConnection.readWritingTarget(useSelection: Boolean = true): WritingTarget? = runCatching {
    val anchor = readUndoAnchor() ?: return null
    if (anchor.selected.isNotEmpty()) {
        return if (useSelection && anchor.selected.length <= WRITING_LIMIT) {
            WritingTarget(anchor.selected, 0, 0, anchor)
        } else null
    }

    val before = getTextBeforeCursor(WRITING_LIMIT + 1, 0)?.toString() ?: return null
    val after = getTextAfterCursor(WRITING_LIMIT + 1, 0)?.toString() ?: return null
    if (before.length + after.length > WRITING_LIMIT || (anchor.offset != null && anchor.offset != before.length)) return null
    val extracted = getExtractedText(ExtractedTextRequest(), 0)
    if (extracted != null && (extracted.startOffset != 0 || extracted.text?.toString() != before + after)) {
        return null
    }
    WritingTarget(before + after, before.length, after.length, anchor)
}.getOrNull()

/**
 * Returns a [WritingTarget] scoped strictly to [lastBlockText] when it sits immediately before
 * the cursor with no active selection, enabling Rambler-style edits on the last dictated block
 * without touching earlier paragraphs in the field.
 */
internal fun InputConnection.readLastBlockTarget(lastBlockText: String): WritingTarget? = runCatching {
    val block = lastBlockText
    if (block.isEmpty() || block.length > WRITING_LIMIT) return null
    val anchor = readUndoAnchor() ?: return null
    if (anchor.selected.isNotEmpty()) return null
    val before = getTextBeforeCursor(block.length, 0)?.toString() ?: return null
    if (before != block) return null
    WritingTarget(block, block.length, 0, anchor)
}.getOrNull()

internal fun InputConnection.replaceEditorText(
    beforeLength: Int,
    afterLength: Int,
    original: String,
    replacement: String
): Boolean = runCatching {
    beginBatchEdit()
    try {
        val hasMatchedLengths = beforeLength >= 0 && afterLength >= 0 &&
            beforeLength + afterLength == original.length
        if (beforeLength > 0 || afterLength > 0) {
            val deleted = if (hasMatchedLengths) {
                val beforeCp = Character.codePointCount(original, 0, beforeLength)
                val afterCp = Character.codePointCount(original, beforeLength, original.length)
                deleteSurroundingTextInCodePoints(beforeCp, afterCp)
            } else {
                deleteSurroundingText(beforeLength, afterLength)
            }
            if (!deleted) return false
        }
        if (replacement.isEmpty() && (beforeLength > 0 || afterLength > 0)) return true
        if (commitText(replacement, 1)) return true
        if (beforeLength > 0 || afterLength > 0) {
            if (afterLength > 0 && hasMatchedLengths) {
                val beforePart = original.substring(0, beforeLength)
                val afterPart = original.substring(beforeLength)
                if (beforePart.isNotEmpty()) commitText(beforePart, 1)
                if (afterPart.isNotEmpty()) commitText(afterPart, 0)
            } else {
                commitText(original, 1)
            }
        }
        return false
    } finally {
        runCatching { endBatchEdit() }
    }
}.getOrDefault(false)
