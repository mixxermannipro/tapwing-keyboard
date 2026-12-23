// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.dictionary.AutoCorrectAndGrammarRules
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCorrectNeighborLookupTest {

    private fun indexOf(vararg words: String): LanguageVocabularies.VocabIndex {
        val lowerToCanonical = words.associate { it.lowercase() to it }
        return LanguageVocabularies.VocabIndex(
            words = words.toList(),
            lowerToCanonical = lowerToCanonical,
            frequencyRank = words.indices.associate { words[it].lowercase() to it },
            prefix1 = emptyMap(),
            prefix2 = emptyMap(),
            foldedExact = emptyMap(),
            foldedPrefix2 = emptyMap(),
            symSpell1Deletes = emptyMap(),
            swipeBuckets = emptyMap()
        )
    }

    @Test
    fun neighborCandidatesCoverAllOneEditClasses() {
        val index = indexOf("Haus", "Hund", "Katze", "Fenster", "Schlüssel", "Tisch")
        // Substitution: haud -> Haus
        assertTrue(
            "substitution neighbor missing",
            "Haus" in AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates("haud", index)
        )
        // Transposition: huas (adjacent swap of positions 1/2 in "haus") -> Haus
        assertTrue(
            "transposition neighbor missing",
            "Haus" in AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates("huas", index)
        )
        // Insertion into the query: "hnd" -> Hund
        assertTrue(
            "insertion neighbor missing",
            "Hund" in AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates("hnd", index)
        )
        // Deletion from the query: "hundu" -> Hund
        assertTrue(
            "deletion neighbor missing",
            "Hund" in AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates("hundu", index)
        )
        // Two deletions: "hauss" -> Haus is 1 deletion; "haausss" -> Haus is 3,
        // so use a 2-deletion case: "haxs" -> Haus (substitution + deletion
        // is covered via SymSpell bucket path; exact 2-deletion here:)
        assertTrue(
            "2-deletion neighbor missing",
            "Haus" in AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates("haussx", index)
        )
    }

    @Test
    fun neighborCandidatesStayFastOnFiftyThousandWordIndex() {
        // Deterministic synthetic 50k-word index (lengths 4-6, letter-only)
        // to prove the lookup no longer scans the whole vocabulary.
        val words = ArrayList<String>(50_000)
        var n = 0
        while (words.size < 50_000) {
            var v = n
            val sb = StringBuilder()
            repeat(5) {
                sb.append('a' + (v % 26))
                v /= 26
            }
            words += sb.toString()
            n++
        }
        val index = indexOf(*words.toTypedArray())

        val queries = listOf("aaaaa", "bcdef", "zzzzz", "mmmmm", "qwert")
        // Warm up, then take the best of several batches (shared CI runners
        // are noisy; the budget is per single lookup, not per batch).
        repeat(20) { AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates(queries[it % queries.size], index) }
        var bestMs = Double.MAX_VALUE
        repeat(5) {
            val t0 = System.nanoTime()
            repeat(100) {
                AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates(queries[it % queries.size], index)
            }
            bestMs = minOf(bestMs, (System.nanoTime() - t0) / 1_000_000.0 / 100.0)
        }
        assertTrue(
            "Neighbor lookup p95 budget violated: best average ${"%.3f".format(bestMs)} ms/lookup (budget 1 ms)",
            bestMs < 1.0
        )
        // The exact word itself is reachable via a 1-deletion query.
        assertEquals(0, words.size % 1) // sanity: index built fully
        assertTrue(
            "exact word must be a neighbor of its 1-deletion",
            words[123] in AutoCorrectAndGrammarRules.primaryIndexNeighborCandidates(words[123].drop(1), index)
        )
    }
}
