// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

/**
 * Pure string-buffer model of the editor around the cursor, used to define
 * and test the three Rambler edit actions deterministically (the Android
 * coordinator executes the same semantics on the real `InputConnection`).
 */
data class EditorBuffer(
    val beforeCursor: String = "",
    val selectedText: String = "",
    val afterCursor: String = ""
)

/** An applied edit with enough information for exact undo. */
data class EditRecord(
    val before: EditorBuffer,
    val after: EditorBuffer,
    val insertedText: String,
    val replacedText: String
)

/**
 * Deterministic application of [SttAction]s on an [EditorBuffer]:
 * - INSERT mirrors `commitText`: inserts at the cursor and replaces any selection.
 * - REPLACE_SELECTION requires a non-empty selection.
 * - EDIT_BEFORE_CURSOR replaces the last occurrence of `target` before the cursor.
 *
 * Returns null when the action cannot be applied (no selection / target not
 * found) — callers then keep the text untouched. Undo is exact: it only
 * succeeds when the current buffer still equals the recorded result.
 */
object EditApplier {

    fun apply(
        buffer: EditorBuffer,
        action: SttAction,
        text: String,
        target: String = ""
    ): EditRecord? = when (action) {
        SttAction.INSERT -> {
            val after = EditorBuffer(
                beforeCursor = buffer.beforeCursor + text,
                selectedText = "",
                afterCursor = buffer.afterCursor
            )
            EditRecord(buffer, after, insertedText = text, replacedText = buffer.selectedText)
        }

        SttAction.REPLACE_SELECTION -> {
            if (buffer.selectedText.isEmpty()) {
                null
            } else {
                val after = EditorBuffer(
                    beforeCursor = buffer.beforeCursor + text,
                    selectedText = "",
                    afterCursor = buffer.afterCursor
                )
                EditRecord(
                    buffer, after,
                    insertedText = text,
                    replacedText = buffer.selectedText
                )
            }
        }

        SttAction.EDIT_BEFORE_CURSOR -> {
            val cleanTarget = target.trim()
            val index = if (cleanTarget.isEmpty()) -1 else buffer.beforeCursor.lastIndexOf(cleanTarget)
            if (index < 0) {
                null
            } else {
                val newBefore = buffer.beforeCursor.substring(0, index) +
                    text +
                    buffer.beforeCursor.substring(index + cleanTarget.length)
                val after = buffer.copy(beforeCursor = newBefore)
                EditRecord(
                    buffer, after,
                    insertedText = text,
                    replacedText = cleanTarget
                )
            }
        }
    }

    /** Exact undo: succeeds only when [current] is still the recorded result. */
    fun undo(current: EditorBuffer, record: EditRecord): EditorBuffer? =
        if (current == record.after) record.before else null
}

/**
 * Safety policy for the post-commit "raw transcript" swap: the swap is only
 * offered/applied when the field block still equals the committed text
 * exactly (the user has not edited inside it since).
 */
object RawSwapPolicy {

    fun shouldSwap(committedText: String, currentTargetText: String, rawTranscript: String): Boolean =
        committedText.isNotBlank() &&
            committedText == currentTargetText &&
            rawTranscript.isNotBlank() &&
            rawTranscript.trim() != committedText
}
