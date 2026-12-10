// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import java.util.Locale

/** One user-defined voice snippet: spoken trigger → fixed expansion text. */
data class VoiceSnippet(
    val trigger: String,
    val body: String
)

/**
 * Zero-LLM fast path (spec §2.4): when the whole utterance equals a snippet
 * trigger, the expansion is returned immediately (0 ms model latency) and
 * the LLM cleanup is skipped entirely.
 */
object VoiceSnippetFastPath {

    private val WHITESPACE_REGEX = Regex("""\s+""")

    /**
     * Normalizes spoken text / a stored trigger for comparison: lowercase,
     * leading "/" removed (stored triggers use it for typed expansion),
     * trailing sentence punctuation stripped, whitespace collapsed.
     */
    fun normalize(text: String): String =
        text.trim()
            .lowercase(Locale.ROOT)
            .removePrefix("/")
            .trim()
            .trimEnd('.', '!', '?', ',', ';')
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    /** Returns the snippet body when [spoken] equals a trigger, else null. */
    fun match(spoken: String, snippets: List<VoiceSnippet>): String? {
        val normalizedSpoken = normalize(spoken)
        if (normalizedSpoken.isEmpty()) return null
        return snippets.firstOrNull { normalize(it.trigger) == normalizedSpoken }
            ?.body
            ?.takeIf { it.isNotBlank() }
    }
}
