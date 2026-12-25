// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import android.content.Context
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.text.Normalizer
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Immutable quantized bigram candidate returned by [StaticNgramTable].
 * [score] is log-quantized in `1..255` (higher = more frequent in the source corpus).
 */
data class BigramScore(
    val nextWord: String,
    val score: Int
)

/**
 * Immutable, read-only static bigram table for a single base language.
 *
 * Provides O(1) lookup for both ranked next-word candidates ([nextWordScores]) and
 * pair scores ([bigramScore] / [containsPair]). Never learns or mutates user text,
 * so it is safe to query in `privateEditor`, `incognitoMode`, and
 * `IME_FLAG_NO_PERSONALIZED_LEARNING` contexts.
 */
class StaticNgramTable private constructor(
    val langCode: String,
    private val entries: Map<String, PrevWordEntry>,
    val pairCount: Int
) {
    private class PrevWordEntry(
        val sortedNext: List<BigramScore>,
        val scoreByNext: Map<String, Int>
    )

    val prevWordCount: Int
        get() = entries.size

    val isEmpty: Boolean
        get() = pairCount == 0

    /**
     * Returns up to [limit] follower words for [prevWord], ordered by descending quantized
     * score (ties broken alphabetically for deterministic ranking).
     */
    fun nextWordScores(
        prevWord: String,
        limit: Int = StaticNgramStore.DEFAULT_NEXT_WORD_LIMIT
    ): List<BigramScore> {
        if (limit <= 0 || entries.isEmpty()) return emptyList()
        val key = StaticNgramStore.normalizeKey(prevWord, langCode)
        val bucket = entries[key] ?: return emptyList()
        return if (bucket.sortedNext.size <= limit) {
            bucket.sortedNext
        } else {
            bucket.sortedNext.subList(0, limit)
        }
    }

    /**
     * Returns the quantized bigram score (`1..255`) for `(prevWord, nextWord)`, or `0` if absent.
     */
    fun bigramScore(prevWord: String, nextWord: String): Int {
        if (entries.isEmpty()) return 0
        val prevKey = StaticNgramStore.normalizeKey(prevWord, langCode)
        val bucket = entries[prevKey] ?: return 0
        val nextKey = StaticNgramStore.normalizeKey(nextWord, langCode)
        return bucket.scoreByNext[nextKey] ?: 0
    }

    /**
     * Returns `true` if `(prevWord, nextWord)` exists in this static bigram table.
     */
    fun containsPair(prevWord: String, nextWord: String): Boolean =
        bigramScore(prevWord, nextWord) > 0

    internal companion object {
        fun empty(langCode: String): StaticNgramTable = StaticNgramTable(
            langCode = KeyboardLocales.baseLang(langCode),
            entries = emptyMap(),
            pairCount = 0
        )

        fun build(langCode: String, rawPairs: Map<String, MutableMap<String, Int>>): StaticNgramTable {
            val baseLang = KeyboardLocales.baseLang(langCode)
            if (rawPairs.isEmpty()) return empty(baseLang)

            val tableEntries = HashMap<String, PrevWordEntry>(rawPairs.size)
            var totalPairs = 0

            for ((prev, followers) in rawPairs) {
                if (followers.isEmpty()) continue
                val sorted = followers.entries
                    .map { (next, score) -> BigramScore(nextWord = next, score = score) }
                    .sortedWith(
                        compareByDescending<BigramScore> { it.score }
                            .thenBy { it.nextWord }
                    )
                tableEntries[prev] = PrevWordEntry(
                    sortedNext = sorted,
                    scoreByNext = HashMap(followers)
                )
                totalPairs += sorted.size
            }

            return if (totalPairs == 0) {
                empty(baseLang)
            } else {
                StaticNgramTable(
                    langCode = baseLang,
                    entries = tableEntries,
                    pairCount = totalPairs
                )
            }
        }
    }
}

/**
 * Lazily loads and caches compact gzip-compressed static bigram tables
 * (`assets/ngrams/<lang>.tsv.gz`, UTF-8 TSV `prev\tnext\tscore`).
 *
 * - Performs zero network calls and zero telemetry.
 * - Never writes or learns user text (safe for incognito / private / no-personalized-learning editors).
 * - Keeps at most [maxLoadedTables] (default [MAX_LOADED_TABLES]) active tables in an LRU cache.
 * - Falls back cleanly to an empty [StaticNgramTable] when a locale asset is missing or malformed.
 */
class StaticNgramStore(
    private val assetOpener: (assetPath: String) -> InputStream?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxLoadedTables: Int = MAX_LOADED_TABLES
) {
    constructor(
        context: Context,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        maxLoadedTables: Int = MAX_LOADED_TABLES
    ) : this(
        assetOpener = { assetPath ->
            val assets = (context.applicationContext ?: context).assets
            try {
                assets.open(assetPath)
            } catch (_: IOException) {
                null
            }
        },
        ioDispatcher = ioDispatcher,
        maxLoadedTables = maxLoadedTables
    )

    private val lock = Any()
    private val effectiveMaxLoaded = maxLoadedTables.coerceAtLeast(1)

    // Access-ordered LRU cache holding only non-empty loaded tables so missing locales never evict active ones.
    private val loadedTables = object : LinkedHashMap<String, StaticNgramTable>(
        effectiveMaxLoaded,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StaticNgramTable>?): Boolean {
            return size > effectiveMaxLoaded
        }
    }

    // Memoizes missing/empty locales so repeated queries do not repeatedly hit asset IO.
    private val missingLocales = HashSet<String>()

    /**
     * Returns the already-cached table for [langCode], or an empty table without blocking IO.
     * Accessing a cached entry marks it as most-recently-used.
     */
    fun getIfLoaded(langCode: String): StaticNgramTable {
        val baseLang = KeyboardLocales.baseLang(langCode)
        synchronized(lock) {
            return loadedTables[baseLang] ?: StaticNgramTable.empty(baseLang)
        }
    }

    /**
     * Returns currently cached locale codes in LRU-to-MRU order.
     */
    fun loadedLocales(): List<String> = synchronized(lock) {
        loadedTables.keys.toList()
    }

    /**
     * Clears all cached tables and missing-locale memoization.
     */
    fun clear() {
        synchronized(lock) {
            loadedTables.clear()
            missingLocales.clear()
        }
    }

    /**
     * Lazily loads the static bigram table for [langCode] on [ioDispatcher].
     * Missing or corrupt assets fall back cleanly to an empty table without throwing.
     */
    suspend fun load(langCode: String): StaticNgramTable {
        val baseLang = KeyboardLocales.baseLang(langCode)
        synchronized(lock) {
            loadedTables[baseLang]?.let { return it }
            if (baseLang in missingLocales) return StaticNgramTable.empty(baseLang)
        }

        val loaded = runCatchingCancellable {
            withContext(ioDispatcher) {
                loadFromAssetInternal(baseLang)
            }
        }.getOrElse {
            StaticNgramTable.empty(baseLang)
        }

        synchronized(lock) {
            if (loaded.isEmpty) {
                missingLocales.add(baseLang)
            } else {
                missingLocales.remove(baseLang)
                loadedTables[baseLang] = loaded
            }
        }
        return loaded
    }

    /**
     * Synchronous loader for JVM tests and background callers already on an IO thread.
     */
    fun loadSync(langCode: String): StaticNgramTable {
        val baseLang = KeyboardLocales.baseLang(langCode)
        synchronized(lock) {
            loadedTables[baseLang]?.let { return it }
            if (baseLang in missingLocales) return StaticNgramTable.empty(baseLang)
        }

        val loaded = loadFromAssetInternal(baseLang)
        synchronized(lock) {
            if (loaded.isEmpty) {
                missingLocales.add(baseLang)
            } else {
                missingLocales.remove(baseLang)
                loadedTables[baseLang] = loaded
            }
        }
        return loaded
    }

    fun nextWordScores(
        langCode: String,
        prevWord: String,
        limit: Int = DEFAULT_NEXT_WORD_LIMIT
    ): List<BigramScore> = getIfLoaded(langCode).nextWordScores(prevWord, limit)

    fun bigramScore(langCode: String, prevWord: String, nextWord: String): Int =
        getIfLoaded(langCode).bigramScore(prevWord, nextWord)

    fun containsPair(langCode: String, prevWord: String, nextWord: String): Boolean =
        getIfLoaded(langCode).containsPair(prevWord, nextWord)

    private fun loadFromAssetInternal(baseLang: String): StaticNgramTable {
        val assetPath = defaultAssetPath(baseLang)
        return try {
            val stream = assetOpener(assetPath) ?: return StaticNgramTable.empty(baseLang)
            stream.use { parseStream(baseLang, it) }
        } catch (_: IOException) {
            StaticNgramTable.empty(baseLang)
        } catch (_: IllegalArgumentException) {
            StaticNgramTable.empty(baseLang)
        }
    }

    companion object {
        const val ASSETS_DIR = "ngrams"
        const val FILE_EXTENSION = ".tsv.gz"
        const val MAX_LOADED_TABLES = 2
        const val DEFAULT_NEXT_WORD_LIMIT = 8
        const val MIN_SCORE = 1
        const val MAX_SCORE = 255

        private const val MAX_DECOMPRESSED_BYTES = 8L * 1024L * 1024L
        private const val MAX_ENTRIES = 100_000
        private const val MAX_LINE_LENGTH = 256
        private val TURKISH_LOCALE = Locale.forLanguageTag("tr")

        fun defaultAssetPath(langCode: String): String =
            "$ASSETS_DIR/${KeyboardLocales.baseLang(langCode)}$FILE_EXTENSION"

        fun emptyTable(langCode: String): StaticNgramTable =
            StaticNgramTable.empty(langCode)

        /**
         * Normalizes a token for case-insensitive, NFC-normalized lookup.
         * Uses Turkish dotted/dotless `i` rules when [langCode] resolves to `tr`.
         */
        fun normalizeKey(word: String, langCode: String): String {
            val normalized = Normalizer.normalize(word.trim(), Normalizer.Form.NFC)
                .replace('\u2019', '\'')
                .replace('\u2018', '\'')
            val locale = if (KeyboardLocales.baseLang(langCode) == "tr") TURKISH_LOCALE else Locale.ROOT
            return normalized.lowercase(locale)
        }

        fun isValidWord(word: String, langCode: String): Boolean {
            if (word.isEmpty()) return false
            if (word.length == 1) {
                return KeyboardLocales.baseLang(langCode) == "en" && (word == "i" || word == "a")
            }
            if (word == "n't") return false
            val first = word.first()
            val last = word.last()
            if (first == '\'' || first == '-' || last == '\'' || last == '-') return false
            var hasLetter = false
            for (ch in word) {
                if (ch.isLetter()) {
                    hasLetter = true
                } else if (ch != '\'' && ch != '-') {
                    return false
                }
            }
            return hasLetter
        }

        /**
         * Parses UTF-8 TSV lines (`prevWord\tnextWord\tscore`).
         * Blank lines, `#` comment lines, and malformed rows are ignored cleanly.
         */
        fun parseLines(langCode: String, lines: Sequence<String>): StaticNgramTable {
            val baseLang = KeyboardLocales.baseLang(langCode)
            val grouped = HashMap<String, MutableMap<String, Int>>()
            var acceptedEntries = 0

            for (rawLine in lines) {
                if (rawLine.length > MAX_LINE_LENGTH) continue
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

                val firstTab = trimmed.indexOf('\t')
                if (firstTab <= 0) continue
                val secondTab = trimmed.indexOf('\t', firstTab + 1)
                if (secondTab <= firstTab + 1 || secondTab >= trimmed.lastIndex) continue
                // Reject extra trailing columns to keep the TSV contract strict.
                if (trimmed.indexOf('\t', secondTab + 1) != -1) continue

                val prevRaw = trimmed.substring(0, firstTab)
                val nextRaw = trimmed.substring(firstTab + 1, secondTab)
                val scoreRaw = trimmed.substring(secondTab + 1).trim()
                val score = scoreRaw.toIntOrNull() ?: continue
                if (score < MIN_SCORE || score > MAX_SCORE) continue

                val prev = normalizeKey(prevRaw, baseLang)
                val next = normalizeKey(nextRaw, baseLang)
                if (!isValidWord(prev, baseLang) || !isValidWord(next, baseLang)) continue

                val followers = grouped.getOrPut(prev) { HashMap() }
                val existing = followers[next]
                if (existing == null) {
                    if (acceptedEntries >= MAX_ENTRIES) break
                    followers[next] = score
                    acceptedEntries++
                } else if (score > existing) {
                    followers[next] = score
                }
            }

            return StaticNgramTable.build(baseLang, grouped)
        }

        /**
         * Parses a gzip-compressed UTF-8 TSV bigram stream.
         * Returns an empty table when the stream is corrupt, truncated, empty, or exceeds safety limits.
         */
        fun parseStream(langCode: String, input: InputStream): StaticNgramTable {
            val baseLang = KeyboardLocales.baseLang(langCode)
            return try {
                GZIPInputStream(input).use { gzip ->
                    val bounded = BoundedInputStream(gzip, MAX_DECOMPRESSED_BYTES)
                    BufferedReader(InputStreamReader(bounded, Charsets.UTF_8)).useLines { lines ->
                        parseLines(baseLang, lines)
                    }
                }
            } catch (_: IOException) {
                StaticNgramTable.empty(baseLang)
            } catch (_: IllegalArgumentException) {
                StaticNgramTable.empty(baseLang)
            }
        }
    }

    private class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long
    ) : InputStream() {
        private var bytesRead = 0L

        private fun track(count: Int): Int {
            if (count > 0) {
                bytesRead += count
                if (bytesRead > maxBytes) {
                    throw IOException("Static n-gram table exceeds $maxBytes decompressed bytes limit")
                }
            }
            return count
        }

        override fun read(): Int {
            val b = delegate.read()
            if (b != -1) track(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            return track(delegate.read(b, off, len))
        }
    }
}
