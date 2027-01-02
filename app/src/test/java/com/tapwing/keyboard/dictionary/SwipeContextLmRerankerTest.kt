// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeContextLmRerankerTest {

    @Test
    fun rerankerUsesSpatialAnchorToPromoteMatchingStartAndEndKeys() {
        val keys = listOf(
            KeyCenter('h', 100f, 100f),
            KeyCenter('o', 500f, 100f),
            KeyCenter('b', 300f, 200f),
            KeyCenter('t', 400f, 100f)
        )
        val candidates = listOf(
            ScoredSwipeCandidate("boat", baseScore = 0.80f),
            ScoredSwipeCandidate("hallo", baseScore = 0.72f)
        )
        val ranked = SwipeContextLmReranker.rerank(
            candidates = candidates,
            context = SwipeRerankContext(
                startPoint = SwipePoint(102f, 100f, 0L),
                endPoint = SwipePoint(498f, 102f, 100L),
                keyCenters = keys
            )
        )
        assertEquals("hallo", ranked.first())
    }

    @Test
    fun rerankerBoostsSessionTopicWhenNotPrivateAndBlocksInIncognito() {
        val candidates = listOf(
            ScoredSwipeCandidate("alpha", baseScore = 0.80f),
            ScoredSwipeCandidate("beta", baseScore = 0.55f)
        )
        val normalRanked = SwipeContextLmReranker.rerank(
            candidates = candidates,
            context = SwipeRerankContext(
                sessionTopicWords = setOf("beta"),
                privateOrIncognito = false
            )
        )
        assertEquals("beta", normalRanked.first())

        val privateRanked = SwipeContextLmReranker.rerank(
            candidates = candidates,
            context = SwipeRerankContext(
                sessionTopicWords = setOf("beta"),
                privateOrIncognito = true
            )
        )
        assertEquals("alpha", privateRanked.first())
    }

    @Test
    fun rerankerCapsPoolToTop16AndHandlesEmptyInput() {
        assertTrue(SwipeContextLmReranker.rerank(emptyList(), SwipeRerankContext()).isEmpty())
        val many = (1..25).map { ScoredSwipeCandidate("word$it", baseScore = 1f / it) }
        val ranked = SwipeContextLmReranker.rerank(many, SwipeRerankContext(), maxResults = 16)
        assertEquals(16, ranked.size)
    }
}
