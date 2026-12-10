// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import java.util.Locale

/**
 * Selects the Top-N most relevant personal-vocabulary terms for injection
 * into the Whisper `prompt` and the LLM context (spec §2.5). Terms that
 * already occur in the cursor context rank first; the remaining order is
 * the caller's ranking (frequency/recency from the dictionary store).
 * Keeping the list small bounds the token budget of every cloud call.
 */
object SttVocabularySelector {

    const val DEFAULT_LIMIT = 30
    const val MIN_TERM_LENGTH = 2
    const val MAX_TERM_LENGTH = 36

    fun selectRelevant(
        terms: Collection<String>,
        contextText: String,
        limit: Int = DEFAULT_LIMIT
    ): List<String> {
        if (limit <= 0) return emptyList()
        val seen = mutableSetOf<String>()
        val cleaned = terms
            .asSequence()
            .map { it.trim() }
            .filter { it.length in MIN_TERM_LENGTH..MAX_TERM_LENGTH && it.any(Char::isLetter) }
            .filter { seen.add(it.lowercase(Locale.ROOT)) }
            .toList()
        val contextLower = contextText.lowercase(Locale.ROOT)
        val (inContext, rest) = cleaned.partition { term ->
            term.lowercase(Locale.ROOT) in contextLower
        }
        return (inContext + rest).take(limit)
    }

    /** Comma-joined prompt hint from an already-selected term list. */
    fun buildPromptHint(terms: Collection<String>, limit: Int = DEFAULT_LIMIT): String =
        selectRelevant(terms, contextText = "", limit = limit).joinToString(", ")
}
