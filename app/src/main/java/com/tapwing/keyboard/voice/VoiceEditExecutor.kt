// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalWritingAssistant
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore

internal data class VoiceEditExecutionResult(
    val updatedText: String,
    val changeSummary: String,
    val appliedOps: Int,
    val failedTarget: String? = null
)

/**
 * Deterministically executes validated [VoiceEditOp] plans against target text,
 * supporting offline restyling, tolerant replacement, insert, delete, and contextual emojis.
 */
internal object VoiceEditExecutor {

    private val WHITESPACE_PUNCT_CLEANUP = Regex("""[ \t]+([.,!?;:])""")
    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")

    fun applyOps(
        initialText: String,
        ops: List<VoiceEditOp>,
        locale: String,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        restyleOverride: ((String, VoiceEditStyle) -> String?)? = null
    ): VoiceEditExecutionResult {
        var current = initialText
        val summaryParts = ArrayList<String>(ops.size)
        var applied = 0

        for (op in ops) {
            when (op) {
                is VoiceEditOp.Replace -> {
                    val next = VoiceEditCommandParser.applyTolerantReplacement(
                        existingText = current,
                        target = op.target,
                        replacement = op.replacement
                    ) ?: return VoiceEditExecutionResult(
                        updatedText = current,
                        changeSummary = "",
                        appliedOps = applied,
                        failedTarget = op.target
                    )
                    current = next
                    applied++
                    summaryParts += "${op.target} → ${op.replacement}"
                }
                is VoiceEditOp.Delete -> {
                    val next = deleteOccurrence(current, op.target)
                        ?: return VoiceEditExecutionResult(
                            updatedText = current,
                            changeSummary = "",
                            appliedOps = applied,
                            failedTarget = op.target
                        )
                    current = next
                    applied++
                    summaryParts += "-${op.target}"
                }
                is VoiceEditOp.Insert -> {
                    current = insertAt(current, op.position, op.text, op.anchor)
                    applied++
                    summaryParts += "+${op.text.take(18)}"
                }
                is VoiceEditOp.Restyle -> {
                    val rewritten = restyleOverride?.invoke(current, op.style)?.takeIf { it.isNotBlank() }
                        ?: applyOfflineRestyle(current, op.style, locale, dictionaryStore)
                    if (rewritten.isNotBlank()) {
                        current = rewritten
                        applied++
                        summaryParts += op.style.name.lowercase()
                    }
                }
                is VoiceEditOp.AddEmoji -> {
                    val emojis = if (!op.contextual && !op.query.isNullOrBlank()) {
                        VoiceEditCommandParser.resolveEmojiByKeyword(op.query)
                            ?: VoiceEditCommandParser.selectContextualEmojis(current, op.count)
                    } else {
                        VoiceEditCommandParser.selectContextualEmojis(current, op.count)
                    }
                    if (emojis.isNotEmpty()) {
                        current = appendEmojisCleanly(current, emojis)
                        applied++
                        summaryParts += emojis
                    }
                }
            }
        }

        return VoiceEditExecutionResult(
            updatedText = current,
            changeSummary = summaryParts.joinToString(" · "),
            appliedOps = applied
        )
    }

    private fun applyOfflineRestyle(
        text: String,
        style: VoiceEditStyle,
        locale: String,
        dictionaryStore: AdaptiveDictionaryStore?
    ): String {
        val base = LocalWritingAssistant.transform(text, style.toWritingAction(), locale, dictionaryStore)
        if (style == VoiceEditStyle.POLITE) {
            val trimmed = base.trim()
            val de = locale.lowercase().startsWith("de")
            return if (de && !trimmed.contains("bitte", ignoreCase = true)) {
                if (trimmed.endsWith(".")) "${trimmed.dropLast(1)}, bitte." else "$trimmed, bitte."
            } else if (!de && !trimmed.contains("please", ignoreCase = true)) {
                if (trimmed.endsWith(".")) "${trimmed.dropLast(1)}, please." else "$trimmed, please."
            } else {
                trimmed
            }
        }
        return base
    }

    private fun deleteOccurrence(existingText: String, target: String): String? {
        if (existingText.isEmpty() || target.isEmpty()) return null
        val replaced = VoiceEditCommandParser.applyTolerantReplacement(existingText, target, "") ?: return null
        return replaced
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(WHITESPACE_PUNCT_CLEANUP, "$1")
            .trim()
    }

    private fun insertAt(
        existingText: String,
        position: InsertPosition,
        addition: String,
        anchor: String?
    ): String {
        val trimmedExisting = existingText.trim()
        val trimmedAdd = addition.trim()
        if (trimmedExisting.isEmpty()) return trimmedAdd
        return when (position) {
            InsertPosition.START -> "$trimmedAdd $trimmedExisting"
            InsertPosition.AFTER_TARGET -> {
                val anchorStr = anchor?.trim().orEmpty()
                val idx = if (anchorStr.isNotEmpty()) existingText.lastIndexOf(anchorStr, ignoreCase = true) else -1
                if (idx >= 0) {
                    val endIdx = idx + anchorStr.length
                    buildString {
                        append(existingText, 0, endIdx)
                        append(' ')
                        append(trimmedAdd)
                        append(existingText, endIdx, existingText.length)
                    }
                } else {
                    "$trimmedExisting $trimmedAdd"
                }
            }
            InsertPosition.END -> "$trimmedExisting $trimmedAdd"
        }
    }

    private fun appendEmojisCleanly(existingText: String, emojis: String): String {
        val trimmed = existingText.trimEnd()
        return if (trimmed.isEmpty()) emojis else "$trimmed $emojis"
    }
}
