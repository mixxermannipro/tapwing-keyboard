// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

import kotlin.math.hypot
import kotlin.math.ln1p

/**
 * Pluggable interface for a next-generation neural swipe decoder backend.
 * The bundled default remains the MIT-licensed `youcoded-swipe-typing-sknn-v1` model;
 * no unlicensed third-party weights are bundled.
 */
interface NeuralSwipeV2Runner {
    val modelId: String
    val supportedLocales: Set<String>
    val isAvailable: Boolean
    fun decodeTopN(request: SwipeDecodeRequest, topN: Int = SwipeContextLmReranker.MAX_POOL_SIZE): List<ScoredSwipeCandidate>
}

data class ScoredSwipeCandidate(
    val word: String,
    val baseScore: Float
)

data class SwipeRerankContext(
    val previousWord: String = "",
    val previousTwoWord: String = "",
    val sessionTopicWords: Set<String> = emptySet(),
    val privateOrIncognito: Boolean = false,
    val startPoint: SwipePoint? = null,
    val endPoint: SwipePoint? = null,
    val keyCenters: List<KeyCenter> = emptyList(),
    val staticNgramTable: StaticNgramTable? = null,
    val trigramTable: TrigramTable? = null,
    val dictionaryStore: AdaptiveDictionaryStore? = null
)

/**
 * Pure JVM context-aware swipe candidate reranker combining:
 * - base acoustic/geometric swipe score (top-16 pool),
 * - static bigram & trigram language model probabilities,
 * - adaptive personal bigram boost (strictly disabled in private/incognito fields),
 * - in-memory session-topic word boost (strictly disabled in private/incognito fields),
 * - start/end spatial-anchor proximity score.
 */
object SwipeContextLmReranker {

    const val MAX_POOL_SIZE = 16
    private const val WEIGHT_BASE = 1.0
    private const val WEIGHT_BIGRAM = 2.4
    private const val WEIGHT_TRIGRAM = 3.2
    private const val WEIGHT_USER_BIGRAM = 1.8
    private const val WEIGHT_SESSION_TOPIC = 0.65
    private const val WEIGHT_SPATIAL_ANCHOR = 1.1

    fun rerank(
        candidates: List<ScoredSwipeCandidate>,
        context: SwipeRerankContext,
        maxResults: Int = MAX_POOL_SIZE
    ): List<String> {
        if (candidates.isEmpty() || maxResults <= 0) return emptyList()
        val pool = candidates
            .asSequence()
            .filter { it.word.isNotBlank() }
            .take(MAX_POOL_SIZE)
            .toList()
        if (pool.size <= 1) return pool.map { it.word }

        val prevLower = context.previousWord.trim().lowercase()
        val prevTwoLower = context.previousTwoWord.trim().lowercase()
        val allowPersonalContext = !context.privateOrIncognito
        val keyLookup = if (context.keyCenters.isNotEmpty() && (context.startPoint != null || context.endPoint != null)) {
            context.keyCenters.associateBy { it.char.lowercaseChar() }
        } else {
            emptyMap()
        }
        val avgKeySpacing = estimateKeySpacing(context.keyCenters)
        val userNextScores: Map<String, Double> = if (allowPersonalContext && prevLower.isNotEmpty() && context.dictionaryStore != null) {
            context.dictionaryStore.predictNextWordsScored(
                previousWord = prevLower,
                limit = MAX_POOL_SIZE,
                previousTwoWord = prevTwoLower.ifEmpty { null }
            ).associate { (w, s) -> w.lowercase() to s }
        } else {
            emptyMap()
        }

        val topicLower = if (allowPersonalContext && context.sessionTopicWords.isNotEmpty()) {
            context.sessionTopicWords.mapTo(HashSet()) { it.lowercase() }
        } else {
            emptySet()
        }

        return pool
            .mapIndexed { idx, candidate ->
                val lower = candidate.word.trim().lowercase()
                val base = candidate.baseScore.toDouble() - idx * 0.001
                val bgScore = if (prevLower.isNotEmpty() && context.staticNgramTable != null) {
                    (context.staticNgramTable.bigramScore(prevLower, lower) / 255.0) * WEIGHT_BIGRAM
                } else {
                    0.0
                }
                val triScore = if (prevLower.isNotEmpty() && prevTwoLower.isNotEmpty() && context.trigramTable != null) {
                    (context.trigramTable.trigramScore(prevTwoLower, prevLower, lower) / 255.0) * WEIGHT_TRIGRAM
                } else {
                    0.0
                }
                val userBg = if (userNextScores.isNotEmpty()) {
                    val rawScore = userNextScores[lower] ?: 0.0
                    if (rawScore > 0.0) (ln1p(rawScore) / 4.0).coerceAtMost(1.0) * WEIGHT_USER_BIGRAM else 0.0
                } else {
                    0.0
                }
                val topicBoost = if (lower in topicLower) WEIGHT_SESSION_TOPIC else 0.0
                val anchorBonus = computeSpatialAnchorBonus(lower, context.startPoint, context.endPoint, keyLookup, avgKeySpacing)
                candidate.word to (base * WEIGHT_BASE + bgScore + triScore + userBg + topicBoost + anchorBonus)
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.lowercase() }
            .take(maxResults)
    }

    private fun computeSpatialAnchorBonus(
        wordLower: String,
        startPoint: SwipePoint?,
        endPoint: SwipePoint?,
        keyLookup: Map<Char, KeyCenter>,
        avgKeySpacing: Float
    ): Double {
        if (wordLower.isEmpty() || keyLookup.isEmpty() || avgKeySpacing <= 0f) return 0.0
        var bonus = 0.0
        var counted = 0
        if (startPoint != null) {
            keyLookup[wordLower.first()]?.let { kc ->
                val normDist = hypot(startPoint.x - kc.x, startPoint.y - kc.y) / avgKeySpacing
                bonus += (1.0 - (normDist / 2.2).coerceIn(0.0, 1.0)) * WEIGHT_SPATIAL_ANCHOR
                counted++
            }
        }
        if (endPoint != null) {
            keyLookup[wordLower.last()]?.let { kc ->
                val normDist = hypot(endPoint.x - kc.x, endPoint.y - kc.y) / avgKeySpacing
                bonus += (1.0 - (normDist / 2.2).coerceIn(0.0, 1.0)) * WEIGHT_SPATIAL_ANCHOR
                counted++
            }
        }
        return if (counted > 0) bonus / counted else 0.0
    }

    private fun estimateKeySpacing(keyCenters: List<KeyCenter>): Float {
        if (keyCenters.size < 2) return 100f
        var minDist = Float.MAX_VALUE
        for (i in 0 until minOf(keyCenters.size, 12)) {
            for (j in i + 1 until minOf(keyCenters.size, 12)) {
                val d = hypot(keyCenters[i].x - keyCenters[j].x, keyCenters[i].y - keyCenters[j].y)
                if (d > 10f && d < minDist) minDist = d
            }
        }
        return if (minDist.isFinite() && minDist < Float.MAX_VALUE) minDist else 100f
    }
}
