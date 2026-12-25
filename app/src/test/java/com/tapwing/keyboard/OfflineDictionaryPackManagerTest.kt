// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class OfflineDictionaryPackManagerTest {

    @Test
    fun parsesFrequencyWordListIndexesPrefixesAndFiltersNoise() {
        val sample = sequenceOf(
            "# comment line",
            "",
            "a 99999", // single char skipped
            "1234 500", // numbers skipped
            "Hallo 12000",
            "Haus 9500",
            "Hase 4200",
            "Beispiel 8000",
            "Welt 7100"
        )

        val pack = OfflineDictionaryPackManager.parseFrequencyWordList("de", sample)

        assertTrue(pack.contains("Hallo"))
        assertTrue(pack.contains("hallo"))
        assertTrue(pack.contains("beispiel"))
        assertFalse(pack.contains("a"))
        assertFalse(pack.contains("1234"))

        val haMatches = pack.prefixMatches("ha", limit = 5)
        assertEquals(listOf("hallo", "haus", "hase"), haMatches)

        val hSingleCharMatches = pack.prefixMatches("h", limit = 5)
        assertEquals(listOf("hallo", "haus", "hase"), hSingleCharMatches)

        assertEquals(listOf("hallo", "haus", "hase", "beispiel", "welt"), pack.topSwipePool)
    }

    @Test
    fun integrationWithSuggestionEngineProvidesOfflinePackCompletions() {
        val sample = sequenceOf(
            "Programmierung 9000",
            "Projekt 8500",
            "Protokoll 4000"
        )
        val pack = OfflineDictionaryPackManager.parseFrequencyWordList("de", sample)
        val suggestions = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Progr",
            locale = "de",
            offlinePack = pack
        )
        assertTrue(suggestions.any { it.text == "Programmierung" })

        val midSentence = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "ich nutze progr",
            locale = "de",
            offlinePack = pack
        )
        assertTrue(midSentence.any { it.text == "programmierung" })
        assertEquals(9, OfflineDictionaryPackManager.availablePacks.size)
    }

    @Test
    fun prefix3BucketPreventsTruncationOfCommonPrefixesBeyond120Entries() {
        val entries = buildList {
            for (i in 1..250) {
                add("gea${"a".repeat(3)}${i.toString(26).map { ('a'.code + (it.code % 26)).toChar() }.joinToString("")} ${10_000 - i}")
            }
            add("geburtstag 500")
            add("geburt 400")
        }.asSequence()

        val pack = OfflineDictionaryPackManager.parseFrequencyWordList("de", entries)
        val matches = pack.prefixMatches("geb", limit = 5)
        assertTrue("3-char prefix bucket should find geburtstag even after 250 ge- words", matches.contains("geburtstag"))
        assertTrue(matches.contains("geburt"))
    }

    @Test
    fun adaptiveStorePrefix1AndSymSpellCandidatesWorkWithoutFullScan() {
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.addCustomWord("TapwingKeyboard", weight = 50)
        store.recordTypedWord("Projektleiter", previousWord = null, learningEnabled = true, incognito = false)

        val singleChar = store.rankedPrefixCandidates("t", previousWord = null, limit = 5)
        assertTrue(singleChar.contains("TapwingKeyboard"))

        val symSpell = store.symSpellCandidates("tapwingkeyboar", limit = 10)
        assertTrue(symSpell.contains("TapwingKeyboard"))
    }

    @Test
    fun bundledDictionaryLoaderRoundTripsCanonicalCaseViaGzipTsv() {
        val entries = listOf(
            "Fenster" to 12000,
            "fenster" to 400, // duplicate lower key with lower freq must not overwrite canonical
            "München" to 9500,
            "I'm" to 18000,
            "Français" to 6200,
            "Türkçe" to 5400
        )

        val tsv = BundledDictionaryLoader.encodeTsv(
            entries = entries,
            langCode = "de",
            comments = listOf("lang: de", "license: test")
        )
        assertTrue(tsv.contains("Fenster\t12000\n"))
        assertTrue(tsv.contains("München\t9500\n"))
        assertTrue(tsv.contains("I'm\t18000\n"))
        assertTrue(tsv.contains("Français\t6200\n"))
        assertTrue(tsv.contains("Türkçe\t5400\n"))
        assertFalse(tsv.contains("fenster\t400"))

        val out = ByteArrayOutputStream()
        BundledDictionaryLoader.writeGzip(
            entries = entries,
            langCode = "de",
            output = out,
            comments = listOf("lang: de")
        )

        val loaded = BundledDictionaryLoader.loadGzip("de", ByteArrayInputStream(out.toByteArray()))
        assertEquals(5, loaded.size)
        assertEquals("Fenster", loaded.canonicalOf("fenster"))
        assertEquals("Fenster", loaded.canonicalOf("FENSTER"))
        assertEquals(12000, loaded.frequencyOf("fenster"))
        assertEquals("München", loaded.canonicalOf("münchen"))
        assertEquals("I'm", loaded.canonicalOf("i'm"))
        assertEquals("Français", loaded.canonicalOf("français"))
        assertEquals("Türkçe", loaded.canonicalOf("türkçe"))
        assertTrue(loaded.contains("Fenster"))
        assertNull(loaded.canonicalOf("unbekannt"))
    }

    @Test
    fun bundledDictionaryLoaderHandlesTurkishCasingAndCorruptGzipFallback() {
        val trOut = ByteArrayOutputStream()
        BundledDictionaryLoader.writeGzip(
            entries = listOf("İstanbul" to 9000, "Türkçe" to 8000),
            langCode = "tr",
            output = trOut
        )
        val trLoaded = BundledDictionaryLoader.loadGzip("tr", ByteArrayInputStream(trOut.toByteArray()))
        assertEquals("İstanbul", trLoaded.canonicalOf("istanbul"))
        assertEquals("Türkçe", trLoaded.canonicalOf("türkçe"))

        val corrupt = "not a gzip stream at all".toByteArray(Charsets.UTF_8)
        val corruptPack = BundledDictionaryLoader.loadGzip("de", ByteArrayInputStream(corrupt))
        assertTrue(corruptPack.isEmpty)
        assertEquals(0, corruptPack.size)
        assertEquals("de", corruptPack.langCode)

        val validBytes = trOut.toByteArray()
        val truncated = validBytes.copyOf(validBytes.size / 2)
        val truncatedPack = BundledDictionaryLoader.loadGzip("tr", ByteArrayInputStream(truncated))
        assertTrue(truncatedPack.isEmpty)
        assertEquals(0, truncatedPack.size)

        val emptyPack = BundledDictionaryLoader.loadGzip("en", ByteArrayInputStream(ByteArray(0)))
        assertTrue(emptyPack.isEmpty)
        assertEquals("en", emptyPack.langCode)
    }

    @Test
    fun bundledGermanAndEnglishStarterPacksLoadWithinSizeAndWordCountTargets() {
        val deFile = locateRepoFile("app/src/main/assets/dictionaries/de.tsv.gz")
        val enFile = locateRepoFile("app/src/main/assets/dictionaries/en.tsv.gz")

        val combinedBytes = deFile.length() + enFile.length()
        assertTrue(
            "Combined DE+EN bundled dictionaries must be <= 600 KB (was $combinedBytes bytes)",
            combinedBytes <= 600L * 1024L
        )

        val dePack = deFile.inputStream().use { BundledDictionaryLoader.loadGzip("de", it) }
        val enPack = enFile.inputStream().use { BundledDictionaryLoader.loadGzip("en", it) }

        assertTrue("DE pack size ${dePack.size} must be in 30_000..50_000", dePack.size in 30_000..50_000)
        assertTrue("EN pack size ${enPack.size} must be in 30_000..50_000", enPack.size in 30_000..50_000)

        // German nouns & proper nouns preserve capitalization; function words stay lowercase
        assertEquals("Fenster", dePack.canonicalOf("fenster"))
        assertEquals("Schlüssel", dePack.canonicalOf("schlüssel"))
        assertEquals("Tisch", dePack.canonicalOf("tisch"))
        assertEquals("Hund", dePack.canonicalOf("hund"))
        assertEquals("Katze", dePack.canonicalOf("katze"))
        assertEquals("Apfel", dePack.canonicalOf("apfel"))
        assertEquals("Kuchen", dePack.canonicalOf("kuchen"))
        assertEquals("Tasche", dePack.canonicalOf("tasche"))
        assertEquals("München", dePack.canonicalOf("münchen"))
        assertEquals("ich", dePack.canonicalOf("ich"))
        assertEquals("die", dePack.canonicalOf("die"))

        // English contractions & proper nouns preserve capitalization; common nouns stay lowercase
        assertEquals("I'm", enPack.canonicalOf("i'm"))
        assertEquals("don't", enPack.canonicalOf("don't"))
        assertEquals("Monday", enPack.canonicalOf("monday"))
        assertEquals("English", enPack.canonicalOf("english"))
        assertEquals("London", enPack.canonicalOf("london"))
        assertEquals("table", enPack.canonicalOf("table"))
        assertNull(enPack.canonicalOf("didn"))
    }

    @Test
    fun bundledGlobalStarterPacksLoadCleanlyAcrossScriptsAndKeepMemoryCap() {
        val locales = listOf("fr", "es", "it", "pt", "nl", "pl", "tr", "ru", "uk", "ar", "el")
        var totalBytes = 0L
        val loadedByLang = LinkedHashMap<String, BundledDictionaryPack>()

        for (lang in locales) {
            val file = locateRepoFile("app/src/main/assets/dictionaries/$lang.tsv.gz")
            totalBytes += file.length()
            assertTrue(
                "$lang.tsv.gz must stay compact (<= 200 KB, was ${file.length()} bytes)",
                file.length() <= 200L * 1024L
            )
            val pack = file.inputStream().use { BundledDictionaryLoader.loadGzip(lang, it) }
            assertEquals("Expected 20,000 valid entries in $lang.tsv.gz", 20_000, pack.size)
            loadedByLang[lang] = pack
        }

        assertTrue(
            "Combined 11 global starter packs must be <= 1.5 MB (was $totalBytes bytes)",
            totalBytes <= 1_536L * 1024L
        )

        // Spot-check diacritics, truecasing, Turkish dotted/dotless I, Cyrillic, Arabic, Greek
        assertEquals("France", loadedByLang.getValue("fr").canonicalOf("france"))
        assertEquals("Paris", loadedByLang.getValue("fr").canonicalOf("paris"))
        assertEquals("España", loadedByLang.getValue("es").canonicalOf("españa"))
        assertEquals("cómo", loadedByLang.getValue("es").canonicalOf("cómo"))
        assertEquals("Italia", loadedByLang.getValue("it").canonicalOf("italia"))
        assertEquals("Brasil", loadedByLang.getValue("pt").canonicalOf("brasil"))
        assertEquals("Nederland", loadedByLang.getValue("nl").canonicalOf("nederland"))
        assertEquals("poniedziałek", loadedByLang.getValue("pl").canonicalOf("poniedziałek"))
        assertEquals("iyi", loadedByLang.getValue("tr").canonicalOf("İyi"))
        assertEquals("İstanbul", loadedByLang.getValue("tr").canonicalOf("istanbul"))
        assertEquals("Türkiye", loadedByLang.getValue("tr").canonicalOf("türkiye"))
        assertEquals("Türkçe", loadedByLang.getValue("tr").canonicalOf("türkçe"))
        assertEquals("Россия", loadedByLang.getValue("ru").canonicalOf("россия"))
        assertEquals("Москва", loadedByLang.getValue("ru").canonicalOf("москва"))
        assertEquals("понеділок", loadedByLang.getValue("uk").canonicalOf("понеділок"))
        assertEquals("شكرا", loadedByLang.getValue("ar").canonicalOf("شكرا"))
        assertEquals("مرحبا", loadedByLang.getValue("ar").canonicalOf("مرحبا"))
        assertEquals("Ελλάδα", loadedByLang.getValue("el").canonicalOf("ελλάδα"))
        assertEquals("Αθήνα", loadedByLang.getValue("el").canonicalOf("αθήνα"))

        // Verify OfflineDictionaryPackManager memory cap stays bounded at MAX_LOADED_PACKS = 2
        val maxLoadedField = OfflineDictionaryPackManager::class.java.getDeclaredField("MAX_LOADED_PACKS")
        maxLoadedField.isAccessible = true
        assertEquals(2, maxLoadedField.getInt(null))
    }

    private fun locateRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath),
            File("../..", relativePath)
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath (tried ${candidates.map { it.path }})")
    }
}
