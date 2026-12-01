// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.tapwing.keyboard.undo.UndoManager
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.undo.UndoSnapshot

/**
 * Pure, JVM-testable text editing coordinator operating on [TextTarget] and [UndoManager].
 * Handles double-space period, 1-tap Backspace undo, selection-delete undo, deduplicated
 * word-delete / swipe-delete undo, and Undo/Redo execution.
 */
class TextInputCoordinator(
    val undoManager: UndoManager = UndoManager(),
    private val doubleSpaceWindowMs: Long = 420L
) {
    private val wordDeleteRegex = Regex("""\s*\S+\s*$""")
    private val pendingSwipeDeletedChunks = mutableListOf<String>()
    private var lastSpaceTapUptimeMs: Long = 0L
    private var pendingSmartUndoPair: Pair<String, String>? = null

    fun clearTransientState() {
        pendingSmartUndoPair = null
        pendingSwipeDeletedChunks.clear()
        lastSpaceTapUptimeMs = 0L
    }

    fun handleSpace(
        target: TextTarget,
        nowUptimeMs: Long,
        doubleSpacePeriodEnabled: Boolean,
        languageToolsAllowed: Boolean,
        undoLabel: String = "Undo"
    ): Boolean {
        val before = target.getTextBeforeCursor(140)
        if (languageToolsAllowed && doubleSpacePeriodEnabled &&
            lastSpaceTapUptimeMs > 0L && (nowUptimeMs - lastSpaceTapUptimeMs) <= doubleSpaceWindowMs &&
            before.endsWith(" ") && before.length >= 2 && before[before.length - 2].isLetterOrDigit() &&
            target.getSelectedText().isEmpty() && target.replaceText(1, 0, " ", ". ")
        ) {
            lastSpaceTapUptimeMs = 0L
            pendingSmartUndoPair = " " to ". "
            val anchor = target.readUndoAnchor()
            if (anchor != null && anchor.selected.isEmpty()) {
                undoManager.record("  ", ". ", UndoReason.AUTOCORRECT, undoLabel, anchor = anchor)
            }
            return true
        }
        lastSpaceTapUptimeMs = nowUptimeMs
        pendingSmartUndoPair = null
        val committed = target.commitText(" ", 1)
        if (committed) {
            undoManager.notifyUnrelatedTyping()
        }
        return committed
    }

    fun handleBackspace(
        target: TextTarget,
        smartBackspaceUndo: Boolean,
        restoreSelectionLabel: String = "Restore selection"
    ): Boolean {
        val selected = target.getSelectedText()
        if (selected.isNotEmpty()) {
            pendingSmartUndoPair = null
            if (target.commitText("", 1)) {
                val anchor = target.readUndoAnchor()
                if (anchor != null && anchor.selected.isEmpty()) {
                    undoManager.record(selected, "", UndoReason.BULK_DELETE, restoreSelectionLabel, anchor = anchor)
                }
                return true
            }
            return false
        }

        if (smartBackspaceUndo && performUndo(target, smartBackspace = true)) {
            return true
        }
        pendingSmartUndoPair = null
        return target.deleteLastGrapheme()
    }

    /** Deduplicated word deletion shared by Backspace-swipe steps and single word-delete actions. */
    fun deletePreviousWordStep(target: TextTarget): String? {
        pendingSmartUndoPair = null
        if (target.getSelectedText().isNotEmpty()) return null
        val before = target.getTextBeforeCursor(60)
        val deleted = wordDeleteRegex.find(before)?.value ?: return null
        if (!target.deleteBeforeText(deleted)) return null
        pendingSwipeDeletedChunks.add(0, deleted)
        return deleted
    }

    fun finishWordDeleteUndo(target: TextTarget, isGerman: Boolean = false): UndoSnapshot? {
        if (pendingSwipeDeletedChunks.isEmpty()) return null
        val count = pendingSwipeDeletedChunks.size
        val combined = pendingSwipeDeletedChunks.joinToString(separator = "")
        pendingSwipeDeletedChunks.clear()
        val label = when {
            count == 1 && isGerman -> "Wort wiederherstellen"
            count == 1 -> "Restore word"
            isGerman -> "$count Wörter wiederherstellen"
            else -> "Restore $count words"
        }
        val anchor = target.readUndoAnchor() ?: return null
        if (anchor.selected.isNotEmpty()) return null
        undoManager.record(combined, "", UndoReason.BULK_DELETE, label, anchor = anchor)
        return undoManager.activeBanner()
    }

    fun performUndo(target: TextTarget, smartBackspace: Boolean = false): Boolean {
        if (smartBackspace && pendingSmartUndoPair == null) return false
        val snapshot = if (undoManager.canUndo()) target.readUndoAnchor()?.let(undoManager::matchingUndo) else null
        if (snapshot == null) return false
        if (smartBackspace && (snapshot.reason != UndoReason.AUTOCORRECT || !snapshot.afterText.endsWith(" "))) {
            return false
        }
        val actual = if (snapshot.afterText.isEmpty()) "" else target.getTextBeforeCursor(snapshot.afterText.length)
        if (actual != snapshot.afterText) return false
        val original = if (smartBackspace) snapshot.beforeText.removeSuffix(" ") else snapshot.beforeText
        if (!target.replaceText(snapshot.afterText.length, 0, snapshot.afterText, original)) return false
        undoManager.popUndo()
        pendingSmartUndoPair = null
        lastSpaceTapUptimeMs = 0L
        return true
    }

    fun performRedo(target: TextTarget): Boolean {
        val snapshot = undoManager.popRedo() ?: return false
        val actual = if (snapshot.beforeText.isEmpty()) "" else target.getTextBeforeCursor(snapshot.beforeText.length)
        if (actual != snapshot.beforeText) return false
        return target.replaceText(snapshot.beforeText.length, 0, snapshot.beforeText, snapshot.afterText)
    }
}
