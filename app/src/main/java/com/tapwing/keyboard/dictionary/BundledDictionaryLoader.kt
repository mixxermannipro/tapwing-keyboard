// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import android.content.Context
import com.tapwing.keyboard.data.KeyboardLocales
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.text.Normalizer
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Immutable case-preserving frequency dictionary loaded from a compact gzip-compressed TSV
 * (`word\tfreq`) stream or APK asset.
 */
data class BundledDictionaryPack(
    val langCode: String,
    val wordFreq: Map<String, Int>,
    val lowerToCanonical: Map<String, String>
) {
    val size: Int
        get() = wordFreq.size

    val isEmpty: Boolean
        get() = wordFreq.isEmpty()

    fun contains(word: String): Boolean {
        val key = BundledDictionaryLoader.normalizeKey(word, langCode)
        return wordFreq.containsKey(key)
    }

    fun canonicalOf(word: String): String? {
        val key = BundledDictionaryLoader.normalizeKey(word, langCode)
        return lowerToCanonical[key]
    }

    fun frequencyOf(word: String): Int {
        val key = BundledDictionaryLoader.normalizeKey(word, langCode)
        return wordFreq[key] ?: 0
    }
}

/**
 * Reads and writes compact, gzip-compressed, case-preserving offline frequency dictionaries
 * in UTF-8 TSV format (`word\tfreq` per line, `#` comments allowed).
 */
object BundledDictionaryLoader {
    const val ASSETS_DIR = "dictionaries"
    const val FILE_EXTENSION = ".tsv.gz"

    private const val MAX_DECOMPRESSED_BYTES = 16L * 1024L * 1024L
    private const val MAX_ENTRIES = 100_000
    private const val MAX_LINE_LENGTH = 256
    private val TURKISH_LOCALE = Locale.forLanguageTag("tr")

    fun defaultAssetPath(langCode: String): String =
        "$ASSETS_DIR/${KeyboardLocales.baseLang(langCode)}$FILE_EXTENSION"

    fun emptyPack(langCode: String): BundledDictionaryPack = BundledDictionaryPack(
        langCode = KeyboardLocales.baseLang(langCode),
        wordFreq = emptyMap(),
        lowerToCanonical = emptyMap()
    )

    fun normalizeKey(word: String, langCode: String): String {
        val normalized = Normalizer.normalize(word, Normalizer.Form.NFC)
        val locale = if (KeyboardLocales.baseLang(langCode) == "tr") TURKISH_LOCALE else Locale.ROOT
        return normalized.lowercase(locale)
    }

    fun isValidWord(word: String): Boolean {
        if (word.length < 2) return false
        if (word.equals("n't", ignoreCase = true)) return false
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

    fun parseTsvLines(langCode: String, lines: Sequence<String>): BundledDictionaryPack {
        val baseLang = KeyboardLocales.baseLang(langCode)
        val wordFreq = LinkedHashMap<String, Int>()
        val lowerToCanonical = LinkedHashMap<String, String>()

        for (rawLine in lines) {
            if (rawLine.length > MAX_LINE_LENGTH) continue
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue

            val tabIdx = trimmed.indexOf('\t')
            if (tabIdx <= 0 || tabIdx >= trimmed.lastIndex) continue

            val wordRaw = trimmed.substring(0, tabIdx).trim()
            val freq = trimmed.substring(tabIdx + 1).trim().toIntOrNull() ?: continue
            if (freq <= 0) continue

            val canonical = Normalizer.normalize(wordRaw, Normalizer.Form.NFC)
            if (!isValidWord(canonical)) continue

            val lower = normalizeKey(canonical, baseLang)
            val existingFreq = wordFreq[lower]
            if (existingFreq == null) {
                if (wordFreq.size >= MAX_ENTRIES) break
                wordFreq[lower] = freq
                lowerToCanonical[lower] = canonical
            } else if (freq > existingFreq) {
                wordFreq[lower] = freq
                lowerToCanonical[lower] = canonical
            }
        }

        return BundledDictionaryPack(
            langCode = baseLang,
            wordFreq = wordFreq,
            lowerToCanonical = lowerToCanonical
        )
    }

    /**
     * Loads a gzip-compressed UTF-8 `word\tfreq` dictionary stream.
     * Returns an empty pack if the stream is corrupt, truncated, or exceeds safety limits.
     */
    fun loadGzip(langCode: String, input: InputStream): BundledDictionaryPack {
        val baseLang = KeyboardLocales.baseLang(langCode)
        return try {
            GZIPInputStream(input).use { gzip ->
                val bounded = BoundedInputStream(gzip, MAX_DECOMPRESSED_BYTES)
                BufferedReader(InputStreamReader(bounded, Charsets.UTF_8)).useLines { lines ->
                    parseTsvLines(baseLang, lines)
                }
            }
        } catch (_: IOException) {
            emptyPack(baseLang)
        } catch (_: IllegalArgumentException) {
            emptyPack(baseLang)
        }
    }

    /**
     * Loads a bundled dictionary from APK assets. Returns an empty pack when missing or corrupt.
     */
    fun loadFromAsset(
        context: Context,
        langCode: String,
        assetPath: String = defaultAssetPath(langCode)
    ): BundledDictionaryPack {
        val baseLang = KeyboardLocales.baseLang(langCode)
        return try {
            context.assets.open(assetPath).use { stream ->
                loadGzip(baseLang, stream)
            }
        } catch (_: IOException) {
            emptyPack(baseLang)
        }
    }

    /**
     * Encodes canonical `word -> freq` entries into deterministic UTF-8 TSV text (`word\tfreq`).
     */
    fun encodeTsv(
        entries: Iterable<Pair<String, Int>>,
        langCode: String,
        comments: List<String> = emptyList()
    ): String {
        val baseLang = KeyboardLocales.baseLang(langCode)
        val dedup = LinkedHashMap<String, Pair<String, Int>>()

        for ((rawWord, freq) in entries) {
            if (freq <= 0) continue
            val canonical = Normalizer.normalize(rawWord.trim(), Normalizer.Form.NFC)
            if (!isValidWord(canonical)) continue
            val lower = normalizeKey(canonical, baseLang)
            val existing = dedup[lower]
            if (existing == null || freq > existing.second) {
                dedup[lower] = canonical to freq
            }
        }

        val sorted = dedup.entries.sortedWith(
            compareByDescending<Map.Entry<String, Pair<String, Int>>> { it.value.second }
                .thenBy { it.key }
                .thenBy { it.value.first }
        )

        val sb = StringBuilder(comments.size * 32 + sorted.size * 16)
        for (comment in comments) {
            val clean = comment.replace('\r', ' ').replace('\n', ' ').trim()
            if (clean.isNotEmpty()) {
                sb.append("# ").append(clean).append('\n')
            }
        }
        for (entry in sorted) {
            sb.append(entry.value.first).append('\t').append(entry.value.second).append('\n')
        }
        return sb.toString()
    }

    fun writeGzip(
        entries: Iterable<Pair<String, Int>>,
        langCode: String,
        output: OutputStream,
        comments: List<String> = emptyList()
    ) {
        val tsv = encodeTsv(entries, langCode, comments)
        GZIPOutputStream(output).use { gzip ->
            OutputStreamWriter(gzip, Charsets.UTF_8).use { writer ->
                writer.write(tsv)
            }
        }
    }

    fun writeGzip(
        pack: BundledDictionaryPack,
        output: OutputStream,
        comments: List<String> = emptyList()
    ) {
        val entries = pack.wordFreq.entries.mapNotNull { (lower, freq) ->
            val canonical = pack.lowerToCanonical[lower] ?: return@mapNotNull null
            canonical to freq
        }
        writeGzip(entries, pack.langCode, output, comments)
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
                    throw IOException("Bundled dictionary exceeds $maxBytes decompressed bytes limit")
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
