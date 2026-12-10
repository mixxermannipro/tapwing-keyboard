// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

/**
 * Stabilizes streaming Pass-1 partial hypotheses so visible composing text rarely flickers
 * or backtracks on already-confirmed words while remaining responsive on the active tail.
 */
internal class PartialHypothesisStabilizer(
    private val confirmFrames: Int = 2,
    private val unstableTailWords: Int = 1,
    private val retractionConfirmFrames: Int = 2
) {
    private var lockedWords: List<String> = emptyList()
    private var previousWords: List<String> = emptyList()
    private var lastDisplayed: String = ""
    private var consecutiveRetractionFrames: Int = 0
    private var pendingRetractionSignature: String = ""
    private var updateCount: Int = 0
    private var retractedWordCount: Int = 0
    private var emittedWordCount: Int = 0

    data class PartialStabilityMetrics(
        val updates: Int,
        val emittedWords: Int,
        val retractedWords: Int,
        val stabilityScore: Double
    )

    fun reset() {
        lockedWords = emptyList()
        previousWords = emptyList()
        lastDisplayed = ""
        consecutiveRetractionFrames = 0
        pendingRetractionSignature = ""
        updateCount = 0
        retractedWordCount = 0
        emittedWordCount = 0
    }

    fun update(rawPartial: String): String {
        val cleaned = rawPartial.trim().replace(WHITESPACE_REGEX, " ")
        if (cleaned.isEmpty()) {
            return lastDisplayed
        }
        updateCount++
        val words = cleaned.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return lastDisplayed

        val prefixMatches = lockedWords.size <= words.size &&
            lockedWords.indices.all { i -> normalizeWord(lockedWords[i]) == normalizeWord(words[i]) }

        val effectiveWords: List<String> = if (prefixMatches) {
            consecutiveRetractionFrames = 0
            pendingRetractionSignature = ""
            val common = commonNormalizedPrefixLength(previousWords, words)
            val lockableCount = (common - unstableTailWords).coerceAtLeast(lockedWords.size)
            if (confirmFrames <= 1 || common >= lockedWords.size + 1) {
                if (lockableCount > lockedWords.size && lockableCount <= words.size) {
                    lockedWords = words.subList(0, lockableCount).toList()
                }
            }
            words
        } else {
            val sig = words.take(lockedWords.size).joinToString(" ") { normalizeWord(it) }
            if (sig == pendingRetractionSignature) {
                consecutiveRetractionFrames++
            } else {
                pendingRetractionSignature = sig
                consecutiveRetractionFrames = 1
            }
            if (consecutiveRetractionFrames >= retractionConfirmFrames) {
                val common = commonNormalizedPrefixLength(lockedWords, words)
                retractedWordCount += (lockedWords.size - common).coerceAtLeast(0)
                val newLock = (words.size - unstableTailWords).coerceAtLeast(0)
                lockedWords = words.subList(0, newLock).toList()
                consecutiveRetractionFrames = 0
                pendingRetractionSignature = ""
                words
            } else {
                val tail = if (words.size > lockedWords.size) {
                    words.subList(lockedWords.size, words.size)
                } else {
                    emptyList()
                }
                lockedWords + tail
            }
        }

        val previousDisplayedWords = if (lastDisplayed.isEmpty()) emptyList() else lastDisplayed.split(' ')
        if (effectiveWords.size > previousDisplayedWords.size) {
            emittedWordCount += effectiveWords.size - previousDisplayedWords.size
        }
        val displayedCommon = commonNormalizedPrefixLength(previousDisplayedWords, effectiveWords)
        val hiddenTailDrops = (previousDisplayedWords.size - displayedCommon).coerceAtLeast(0)
        if (prefixMatches && hiddenTailDrops > 0) {
            retractedWordCount += hiddenTailDrops
        }

        previousWords = words
        lastDisplayed = effectiveWords.joinToString(" ")
        return lastDisplayed
    }

    fun currentText(): String = lastDisplayed

    fun metrics(): PartialStabilityMetrics {
        val denom = emittedWordCount.coerceAtLeast(1)
        val stability = (1.0 - (retractedWordCount.toDouble() / denom.toDouble())).coerceIn(0.0, 1.0)
        return PartialStabilityMetrics(
            updates = updateCount,
            emittedWords = emittedWordCount,
            retractedWords = retractedWordCount,
            stabilityScore = stability
        )
    }

    private fun commonNormalizedPrefixLength(a: List<String>, b: List<String>): Int {
        val limit = minOf(a.size, b.size)
        var i = 0
        while (i < limit && normalizeWord(a[i]) == normalizeWord(b[i])) {
            i++
        }
        return i
    }

    private fun normalizeWord(word: String): String =
        word.lowercase().trim { !it.isLetterOrDigit() }

    companion object {
        private val WHITESPACE_REGEX = Regex("""\s+""")
    }
}
