// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import com.tapwing.keyboard.voice.DictationFidelityGuard
import java.util.Locale

/**
 * Client-side guardrails against LLM dictation failures (spec §2.4):
 *
 * 1. `<think>…</think>` reasoning blocks are stripped before any parsing.
 * 2. Length-ratio guard: a cleanup candidate is rejected when
 *    `candidate.length > max(raw.length × 2.5, raw.length + 180)`.
 * 3. Prefix guard: typical chatbot introductions (“Gerne”, “Natürlich”,
 *    “Sure”, “Here is”, …) are rejected unless they already stand at the
 *    start of the raw speech.
 * 4. Token fidelity (existing [DictationFidelityGuard]) rejects answers to
 *    dictated questions and invented content.
 *
 * Every rejection falls back to the lightly cleaned raw transcript — text
 * is never lost.
 */
object CleanupGuardrails {

    private val THINK_BLOCK_REGEX = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
    private val THINK_UNCLOSED_REGEX = Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE)

    /** Chatbot-style introductions that must never appear in dictated text. */
    val CHATBOT_PREFIXES: List<String> = listOf(
        "gerne",
        "natürlich",
        "sicher",
        "klar",
        "hier ist",
        "hier sind",
        "du solltest",
        "du kannst",
        "sure",
        "certainly",
        "of course",
        "here is",
        "here's",
        "you should"
    )

    private val LEADING_NOISE_REGEX = Regex("""^[\s"'“”„»«\-–—:]+""")

    fun stripThinkBlocks(text: String): String =
        text.replace(THINK_BLOCK_REGEX, "")
            .replace(THINK_UNCLOSED_REGEX, "")
            .trim()

    /** Spec length-ratio guard, evaluated on the think-stripped candidate. */
    fun violatesLengthGuard(raw: String, candidate: String): Boolean {
        val limit = maxOf(raw.length * 2.5, raw.length + 180.0)
        return candidate.length > limit
    }

    /**
     * True when [candidate] opens with a chatbot introduction that the raw
     * speech did not already start with.
     */
    fun hasChatbotPrefix(candidate: String, raw: String): Boolean {
        val candidateStart = normalizeStart(candidate)
        val rawStart = normalizeStart(raw)
        return CHATBOT_PREFIXES.any { prefix ->
            startsWithWord(candidateStart, prefix) && !startsWithWord(rawStart, prefix)
        }
    }

    private fun normalizeStart(text: String): String =
        text.trim().replace(LEADING_NOISE_REGEX, "").lowercase(Locale.ROOT)

    private fun startsWithWord(textStart: String, prefix: String): Boolean {
        if (!textStart.startsWith(prefix)) return false
        val next = textStart.getOrNull(prefix.length) ?: return true
        return !next.isLetter()
    }

    /** Lightweight cleanup of the raw transcript (think-strip + trim only). */
    fun lightweightFallback(rawTranscript: String): String =
        stripThinkBlocks(rawTranscript).trim()

    /**
     * Returns [candidate] (think-stripped) only when every guard passes;
     * otherwise returns the lightly cleaned raw transcript.
     */
    fun selectSafeOutput(
        rawTranscript: String,
        candidate: String,
        customVocabulary: Set<String> = emptySet()
    ): String {
        val stripped = stripThinkBlocks(candidate)
        if (stripped.isEmpty()) return lightweightFallback(rawTranscript)
        if (violatesLengthGuard(rawTranscript, stripped)) return lightweightFallback(rawTranscript)
        if (hasChatbotPrefix(stripped, rawTranscript)) return lightweightFallback(rawTranscript)
        if (!DictationFidelityGuard.isFaithfulCleanup(rawTranscript, stripped, customVocabulary)) {
            return lightweightFallback(rawTranscript)
        }
        return stripped
    }
}
