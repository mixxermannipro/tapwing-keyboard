// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

/** One learned word correction: the heard/committed word and the user's fix. */
data class WordCorrection(
    val heardWord: String,
    val correctedWord: String
)

/**
 * Auto-diff learner (spec §2.5): compares the text that was committed by
 * dictation with the field text after the user's manual edits and proposes
 * single-word corrections. Matching is deliberately conservative —
 * same-position tokens at the edges of the changed region, near-spelling
 * only (bounded edit distance ≤ 2) — so style rewrites and phrase changes
 * are never mislearned as vocabulary.
 */
object AutoDiffLearner {

    private const val MAX_CHANGED_SPELLING_TOKENS = 2

    private val EDGE_PUNCTUATION = charArrayOf(
        '.', ',', ';', ':', '!', '?', '(', ')', '[', ']', '{', '}', '"', '\'', '«', '»', '„', '“'
    )

    fun detectCorrections(committedText: String, currentText: String): List<WordCorrection> {
        val committed = tokenize(committedText)
        val current = tokenize(currentText)
        if (committed.isEmpty() || current.isEmpty()) return emptyList()

        var start = 0
        val minSize = minOf(committed.size, current.size)
        while (start < minSize && committed[start] == current[start]) start++

        var endCommitted = committed.size - 1
        var endCurrent = current.size - 1
        while (endCommitted >= start && endCurrent >= start &&
            committed[endCommitted] == current[endCurrent]
        ) {
            endCommitted--
            endCurrent--
        }

        val changedCommitted = committed.subList(start, endCommitted + 1)
        val changedCurrent = current.subList(start, endCurrent + 1)
        if (changedCommitted.size != changedCurrent.size) return emptyList()

        // Ignore huge unrelated rewrites and contiguous multi-word phrase rewrites.
        val spellingChangedIndices = changedCommitted.indices.filter { i ->
            !changedCommitted[i].equals(changedCurrent[i], ignoreCase = true)
        }
        if (spellingChangedIndices.size > MAX_CHANGED_SPELLING_TOKENS) return emptyList()
        if (spellingChangedIndices.size > 1 && committed.size < 4) return emptyList()
        if (spellingChangedIndices.zipWithNext().any { (a, b) -> b == a + 1 }) return emptyList()
        if (committed.size >= 4 && spellingChangedIndices.size * 2 > committed.size) return emptyList()

        return changedCommitted.zip(changedCurrent)
            .filter { (heard, corrected) -> heard != corrected && isNearSpelling(heard, corrected) }
            .map { (heard, corrected) -> WordCorrection(heard, corrected) }
    }

    /**
     * Block-level variant used after a new dictation block is committed: the
     * previously committed block may have been edited by the user in the
     * meantime. Compares the committed block against the last N tokens of
     * [currentBeforeCursor] (N = token count of the committed block) and
     * returns conservative near-spelling corrections only.
     */
    fun correctionsFromEditedBlock(committedBlock: String, currentBeforeCursor: String): List<WordCorrection> {
        val committedTokens = tokenize(committedBlock)
        if (committedTokens.size < 2) return emptyList()
        val currentTokens = tokenize(currentBeforeCursor)
        if (currentTokens.size < committedTokens.size) return emptyList()
        val editedTail = currentTokens.takeLast(committedTokens.size).joinToString(" ")
        return detectCorrections(committedBlock, editedTail)
            .filter { it.heardWord.lowercase() != it.correctedWord.lowercase() }
    }

    /**
     * Returns the immediately preceding word token in the edited block tail when [correction]
     * maps unambiguously to a single position, or null otherwise.
     */
    fun precedingTokenForCorrection(
        committedText: String,
        editedText: String,
        correction: WordCorrection
    ): String? {
        val committedTokens = tokenize(committedText)
        val currentTokens = tokenize(editedText)
        if (committedTokens.size < 2 || currentTokens.size < committedTokens.size) return null
        val editedTail = currentTokens.takeLast(committedTokens.size)
        val matches = committedTokens.indices.filter { idx ->
            committedTokens[idx] == correction.heardWord &&
                editedTail[idx] == correction.correctedWord
        }
        val matchIdx = matches.singleOrNull() ?: return null
        return editedTail.getOrNull(matchIdx - 1)
            ?.takeIf { it.length >= 2 && it.any(Char::isLetter) }
    }

    private fun tokenize(text: String): List<String> =
        text.split(Regex("""\s+"""))
            .map { it.trim(*EDGE_PUNCTUATION) }
            .filter { it.isNotEmpty() }

    /** Bounded near-spelling test: length ≥ 3, contains letters, length diff ≤ 2, edit distance ≤ 2. */
    fun isNearSpelling(a: String, b: String): Boolean {
        if (a.equals(b, ignoreCase = true)) return true
        if (a.length < 3 || b.length < 3) return false
        if (a.none { it.isLetter() } || b.none { it.isLetter() }) return false
        if (!a.all { it.isLetterOrDigit() } || !b.all { it.isLetterOrDigit() }) return false
        if (kotlin.math.abs(a.length - b.length) > 2) return false
        return levenshtein(a.lowercase(), b.lowercase()) <= 2
    }

    private fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    minOf(previous[j] + 1, current[j - 1] + 1),
                    previous[j - 1] + cost
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }
}
