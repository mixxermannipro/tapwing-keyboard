// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.text.Normalizer
import java.util.zip.GZIPOutputStream

class StaticNgramStoreTest {

    private fun locateAssetFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath),
            File("../..", relativePath)
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath (tried ${candidates.map { it.path }})")
    }

    private fun gzipBytes(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gz ->
            gz.write(text.toByteArray(Charsets.UTF_8))
        }
        return out.toByteArray()
    }

    @Test
    fun bundledGermanAndEnglishAssetsStayWithinSizeBoundsAndLoadRealWorldBigrams() {
        val deFile = locateAssetFile("app/src/main/assets/ngrams/de.tsv.gz")
        val enFile = locateAssetFile("app/src/main/assets/ngrams/en.tsv.gz")

        assertTrue(
            "DE n-gram asset size ${deFile.length()} must be in 50 KB..250 KB",
            deFile.length() in (50L * 1024L)..(250L * 1024L)
        )
        assertTrue(
            "EN n-gram asset size ${enFile.length()} must be in 50 KB..250 KB",
            enFile.length() in (50L * 1024L)..(250L * 1024L)
        )

        val store = StaticNgramStore(
            assetOpener = { assetPath ->
                val candidates = listOf(
                    File("app/src/main/assets/$assetPath"),
                    File("../app/src/main/assets/$assetPath"),
                    File("../../app/src/main/assets/$assetPath")
                )
                candidates.firstOrNull { it.isFile }?.let { FileInputStream(it) }
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val deTable = runBlocking { store.load("de_DE") }
        val enTable = runBlocking { store.load("en_US") }

        assertEquals("de", deTable.langCode)
        assertEquals("en", enTable.langCode)
        assertTrue("DE pair count ${deTable.pairCount} should be in 15k..30k", deTable.pairCount in 15_000..30_000)
        assertTrue("EN pair count ${enTable.pairCount} should be in 15k..30k", enTable.pairCount in 15_000..30_000)

        // German real-world high-frequency pairs
        listOf("habe", "bin", "kann", "möchte", "will").forEach { next ->
            assertTrue("Expected DE pair 'ich -> $next'", deTable.containsPair("ich", next))
            assertTrue("Positive score expected for 'ich -> $next'", deTable.bigramScore("ich", next) > 0)
        }
        assertTrue(deTable.containsPair("es", "ist"))
        assertTrue(deTable.containsPair("es", "gibt"))
        assertTrue(deTable.bigramScore("ICH", "HABE") == deTable.bigramScore("ich", "habe"))
        assertFalse(deTable.containsPair("tom", "ist"))
        assertFalse(deTable.containsPair("dass", "tom"))

        val deIchTop = store.nextWordScores("de", "ich", limit = 10)
        assertEquals(10, deIchTop.size)
        assertTrue(
            "DE 'ich' followers must be sorted descending by score",
            deIchTop.zipWithNext().all { (a, b) ->
                a.score > b.score || (a.score == b.score && a.nextWord <= b.nextWord)
            }
        )

        // English real-world high-frequency pairs
        listOf("have", "am", "can", "will", "think").forEach { next ->
            assertTrue("Expected EN pair 'i -> $next'", enTable.containsPair("i", next))
            assertTrue("Positive score expected for 'i -> $next'", enTable.bigramScore("i", next) > 0)
        }
        assertTrue(enTable.containsPair("it", "is"))
        assertTrue(enTable.containsPair("it", "was"))
        assertTrue(enTable.containsPair("I", "HAVE"))
        assertFalse(enTable.containsPair("tom", "and"))
        assertFalse(enTable.containsPair("and", "mary"))

        val enITop = store.nextWordScores("en", "I", limit = 10)
        assertEquals(10, enITop.size)
        assertTrue(
            "EN 'i' followers must be sorted descending by score",
            enITop.zipWithNext().all { (a, b) ->
                a.score > b.score || (a.score == b.score && a.nextWord <= b.nextWord)
            }
        )
    }

    @Test
    fun missingLocaleAndCorruptStreamsFallBackCleanlyWithoutThrowing() {
        val store = StaticNgramStore(
            assetOpener = { assetPath ->
                when (assetPath) {
                    "ngrams/de.tsv.gz" -> FileInputStream(locateAssetFile("app/src/main/assets/ngrams/de.tsv.gz"))
                    "ngrams/bad.tsv.gz" -> ByteArrayInputStream(byteArrayOf(0x01, 0x02, 0x03, 0x04))
                    else -> null
                }
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        val missing = runBlocking { store.load("xx") }
        assertTrue(missing.isEmpty)
        assertEquals(0, missing.pairCount)
        assertTrue(store.nextWordScores("xx", "hello").isEmpty())
        assertEquals(0, store.bigramScore("xx", "hello", "world"))
        assertFalse(store.containsPair("xx", "hello", "world"))

        val missingZz = store.loadSync("zz_ZZ")
        assertTrue(missingZz.isEmpty)
        assertEquals("zz", missingZz.langCode)

        val corrupt = runBlocking { store.load("bad") }
        assertTrue(corrupt.isEmpty)
        assertEquals(0, corrupt.pairCount)

        val emptyStream = StaticNgramStore.parseStream("en", ByteArrayInputStream(ByteArray(0)))
        assertTrue(emptyStream.isEmpty)

        val valid = gzipBytes("hello\tworld\t120\n")
        val truncated = StaticNgramStore.parseStream("en", ByteArrayInputStream(valid.copyOf(valid.size / 2)))
        assertTrue(truncated.isEmpty)
    }

    @Test
    fun parseLinesIgnoresMalformedCommentAndBlankLinesAndNormalizesNfcAndTurkish() {
        val nfdMoeglich = Normalizer.normalize("möglich", Normalizer.Form.NFD)
        val tableDe = StaticNgramStore.parseLines(
            "de",
            sequenceOf(
                "",
                "   ",
                "# comment line",
                "onlyonecolumn",
                "two\tcolumns",
                "a\tb\t10\textra",
                "ich\t$nfdMoeglich\t0",
                "ich\t$nfdMoeglich\t300",
                "ich\t$nfdMoeglich\tabc",
                "ich\t$nfdMoeglich\t80",
                "ICH\tMÖGLICH\t150",
                "es\tist\t220",
                "123\tist\t100"
            )
        )

        assertEquals(2, tableDe.pairCount)
        assertEquals(150, tableDe.bigramScore("ich", "möglich"))
        assertEquals(220, tableDe.bigramScore("es", "ist"))
        assertFalse(tableDe.containsPair("123", "ist"))

        val tableTr = StaticNgramStore.parseLines(
            "tr",
            sequenceOf(
                "IŞIK\tİSTANBUL\t190",
                "ışık\tçok\t120"
            )
        )
        assertEquals(190, tableTr.bigramScore("ışık", "istanbul"))
        assertEquals(190, tableTr.bigramScore("IŞIK", "İSTANBUL"))
        assertEquals(120, tableTr.bigramScore("ışık", "çok"))
        assertEquals("istanbul", tableTr.nextWordScores("IŞIK", limit = 1).single().nextWord)
    }

    @Test
    fun lruCacheEvictsOldestLoadedTableAndMissingLocalesDoNotEvictActiveTables() {
        val fakeData = mapOf(
            "ngrams/de.tsv.gz" to gzipBytes("ich\thabe\t250\n"),
            "ngrams/en.tsv.gz" to gzipBytes("i\thave\t250\n"),
            "ngrams/fr.tsv.gz" to gzipBytes("je\tsuis\t250\n")
        )
        val store = StaticNgramStore(
            assetOpener = { path -> fakeData[path]?.let { ByteArrayInputStream(it) } },
            ioDispatcher = Dispatchers.Unconfined,
            maxLoadedTables = StaticNgramStore.MAX_LOADED_TABLES
        )

        assertEquals(2, StaticNgramStore.MAX_LOADED_TABLES)

        store.loadSync("de")
        store.loadSync("en")
        assertEquals(listOf("de", "en"), store.loadedLocales())

        // Missing locale must not evict DE or EN.
        assertTrue(store.loadSync("xx").isEmpty)
        assertEquals(listOf("de", "en"), store.loadedLocales())

        // Touch DE so EN becomes the least-recently-used entry.
        assertTrue(store.containsPair("de", "ich", "habe"))
        assertEquals(listOf("en", "de"), store.loadedLocales())

        // Loading FR should evict EN while keeping DE.
        store.loadSync("fr")
        assertEquals(listOf("de", "fr"), store.loadedLocales())
        assertTrue(store.containsPair("de", "ich", "habe"))
        assertTrue(store.containsPair("fr", "je", "suis"))
        assertFalse(store.containsPair("en", "i", "have"))
    }
}
