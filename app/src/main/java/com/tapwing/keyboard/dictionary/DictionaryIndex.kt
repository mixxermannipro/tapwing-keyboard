// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

/**
 * In-memory prefix, 1-delete SymSpell, and spatial swipe-bucket index for custom and learned words.
 * Callers must hold [AdaptiveDictionaryStore]'s read/write lock when invoking methods on this index.
 */
internal class DictionaryIndex {

    private val prefix1Index = HashMap<Char, LinkedHashSet<String>>(32)
    private val prefix2Index = HashMap<String, LinkedHashSet<String>>(256)
    private val symSpell1Deletes = HashMap<String, LinkedHashSet<String>>(512)
    private val swipeBuckets = HashMap<Int, LinkedHashSet<String>>(512)

    private fun swipeBucketKeyFor(lower: String): Int {
        val first = LanguageVocabularies.foldCharBase(lower[0]).code
        val last = LanguageVocabularies.foldCharBase(lower[lower.length - 1]).code
        return (first shl 16) or last
    }

    fun indexWord(word: String) {
        if (word.isEmpty()) return
        val lower = word.lowercase()
        prefix1Index.getOrPut(lower[0]) { linkedSetOf() }.add(word)
        if (lower.length >= 2) {
            val key = lower.substring(0, 2)
            prefix2Index.getOrPut(key) { linkedSetOf() }.add(word)
            swipeBuckets.getOrPut(swipeBucketKeyFor(lower)) { linkedSetOf() }.add(word)
        }
        if (lower.length in 3..24) {
            val sb = StringBuilder(lower.length - 1)
            for (i in lower.indices) {
                sb.setLength(0)
                sb.append(lower, 0, i)
                sb.append(lower, i + 1, lower.length)
                val del = sb.toString()
                val bucket = symSpell1Deletes.getOrPut(del) { linkedSetOf() }
                if (bucket.size < 8) bucket.add(word)
            }
        }
    }

    fun unindexWord(word: String) {
        if (word.isEmpty()) return
        val lower = word.lowercase()
        prefix1Index[lower[0]]?.let { bucket ->
            bucket.remove(word)
            if (bucket.isEmpty()) prefix1Index.remove(lower[0])
        }
        if (lower.length >= 2) {
            val key = lower.substring(0, 2)
            prefix2Index[key]?.let { bucket ->
                bucket.remove(word)
                if (bucket.isEmpty()) prefix2Index.remove(key)
            }
            val swipeKey = swipeBucketKeyFor(lower)
            swipeBuckets[swipeKey]?.let { bucket ->
                bucket.remove(word)
                if (bucket.isEmpty()) swipeBuckets.remove(swipeKey)
            }
        }
        if (lower.length in 3..24) {
            val sb = StringBuilder(lower.length - 1)
            for (i in lower.indices) {
                sb.setLength(0)
                sb.append(lower, 0, i)
                sb.append(lower, i + 1, lower.length)
                val del = sb.toString()
                symSpell1Deletes[del]?.let { bucket ->
                    bucket.remove(word)
                    if (bucket.isEmpty()) symSpell1Deletes.remove(del)
                }
            }
        }
    }

    fun clear() {
        prefix1Index.clear()
        prefix2Index.clear()
        symSpell1Deletes.clear()
        swipeBuckets.clear()
    }

    fun rebuild(vararg wordCollections: Collection<String>) {
        clear()
        for (collection in wordCollections) {
            for (word in collection) {
                indexWord(word)
            }
        }
    }

    fun prefixBucket(lowerPrefix: String): Set<String>? {
        if (lowerPrefix.isEmpty()) return null
        return if (lowerPrefix.length >= 2) {
            prefix2Index[lowerPrefix.substring(0, 2)]
        } else {
            prefix1Index[lowerPrefix[0]]
        }
    }

    fun swipeCandidatesForBuckets(bucketKeys: IntArray): List<String> {
        if (bucketKeys.isEmpty() || swipeBuckets.isEmpty()) return emptyList()
        val out = ArrayList<String>(32)
        for (key in bucketKeys) {
            swipeBuckets[key]?.let { out.addAll(it) }
        }
        return out
    }

    fun symSpellCandidates(
        lowerQuery: String,
        customWordsLower: Map<String, String>,
        learnedUnigramsLower: Map<String, String>,
        limit: Int = 32
    ): List<String> {
        if (lowerQuery.length < 3) return emptyList()
        val out = LinkedHashSet<String>(limit)
        symSpell1Deletes[lowerQuery]?.forEach { if (out.size < limit) out += it }
        val sb = StringBuilder(lowerQuery.length - 1)
        for (i in lowerQuery.indices) {
            if (out.size >= limit) break
            sb.setLength(0)
            sb.append(lowerQuery, 0, i)
            sb.append(lowerQuery, i + 1, lowerQuery.length)
            val del = sb.toString()
            customWordsLower[del]?.let { if (out.size < limit) out += it }
            learnedUnigramsLower[del]?.let { if (out.size < limit) out += it }
            symSpell1Deletes[del]?.forEach { if (out.size < limit) out += it }
        }
        return out.toList()
    }
}
