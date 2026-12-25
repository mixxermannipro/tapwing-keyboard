// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.data.KeyboardLocales
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class KeyboardLayoutsTest {

    @Test
    fun allElevenMethodXmlSubtypesResolveToDistinctExpectedLayouts() {
        val subtypes = listOf(
            "de_DE" to "Deutsch",
            "de_CH" to "Deutsch (CH)",
            "en_US" to "English",
            "en_GB" to "English (UK)",
            "fr_FR" to "Français",
            "es_ES" to "Español",
            "it_IT" to "Italiano",
            "pt_PT" to "Português",
            "nl_NL" to "Nederlands",
            "pl_PL" to "Polski",
            "tr_TR" to "Türkçe"
        )

        for ((locale, expectedSpaceLabel) in subtypes) {
            val rows = KeyboardLayouts.rowsFor(
                page = KeyboardLayoutPage.LETTERS,
                locale = locale,
                showGermanUmlauts = false,
                showNumberRow = false
            )
            assertEquals("Expected 4 rows for $locale", 4, rows.size)
            val spaceKey = rows.last().first { it.type == KeyActionType.SPACE }
            assertEquals("Space label mismatch for $locale", expectedSpaceLabel, spaceKey.label)
        }
    }

    @Test
    fun turkishQHasDedicatedKeysAndLocaleAwareShiftEvenUnderEnglishDeviceLocale() {
        val prevDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val turkishRows = KeyboardLayouts.rowsFor(
                page = KeyboardLayoutPage.LETTERS,
                locale = "tr_TR",
                showGermanUmlauts = false,
                showNumberRow = false
            )
            val labels = turkishRows.flatten().map { it.label }.toSet()
            for (expected in listOf("ğ", "ü", "ş", "i", "ö", "ç", "ı")) {
                assertTrue("Missing Turkish-Q key '$expected'", expected in labels)
            }
            assertEquals("İ", applyShiftCase("i", ShiftState.ONCE, "tr_TR"))
            assertEquals("I", applyShiftCase("ı", ShiftState.ONCE, "tr_TR"))
            assertEquals("I", applyShiftCase("i", ShiftState.ONCE, "en_US"))
            assertEquals("ẞ", applyShiftCase("ß", ShiftState.ONCE, "de_DE"))
        } finally {
            Locale.setDefault(prevDefault)
        }
    }

    @Test
    fun noDuplicateCurrencyAlternatesAndSwissGermanUsesChfWithoutEszettFirst() {
        for (locale in listOf("en_US", "en_GB", "de_CH", "pl_PL", "tr_TR", "de_DE")) {
            val rows = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, locale, false, false)
            val dKey = rows.flatten().first { it.label == "d" }
            assertEquals("Duplicate alternates on 'd' for $locale", dKey.alternates.distinct(), dKey.alternates)
        }

        val chNoUmlauts = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "de_CH", showGermanUmlauts = false, showNumberRow = false)
        val chD = chNoUmlauts.flatten().first { it.label == "d" }
        assertEquals("CHF", chD.hint)
        assertTrue("Fr." in chD.alternates)
        val chS = chNoUmlauts.flatten().first { it.label == "s" }
        assertFalse("de_CH 's' must not put ß as first alternate", chS.alternates.firstOrNull() == "ß")
        assertTrue("ß" !in chS.alternates)

        val chWithUmlauts = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "de_CH", showGermanUmlauts = true, showNumberRow = false)
        val chUmlautLabels = chWithUmlauts.flatten().map { it.label }.toSet()
        assertTrue("ü" in chUmlautLabels && "ö" in chUmlautLabels && "ä" in chUmlautLabels)
    }

    @Test
    fun germanLongPressAlternatesContainUmlautsAndEszettForBaseKeys() {
        // ä/ö/ü/ß must be reachable by long-pressing a/o/u/s in the German
        // layout — with and without the direct-umlaut row, with and without
        // the number row (compact mode merges digit hints into alternates).
        val expected = mapOf("a" to "ä", "o" to "ö", "u" to "ü", "s" to "ß")
        for (directUmlauts in listOf(false, true)) {
            for (numberRow in listOf(false, true)) {
                val rows = KeyboardLayouts.rowsFor(
                    KeyboardLayoutPage.LETTERS, "de_DE",
                    showGermanUmlauts = directUmlauts, showNumberRow = numberRow,
                )
                for ((baseLabel, umlaut) in expected) {
                    val key = rows.flatten().first { it.label == baseLabel }
                    assertTrue(
                        "de_DE key '$baseLabel' must offer '$umlaut' via long-press " +
                            "(directUmlauts=$directUmlauts, numberRow=$numberRow); alternates=${key.alternates}",
                        umlaut in key.alternates,
                    )
                }
            }
        }
        // With the number row visible (no digit-hint merging), the umlaut is
        // the first long-press alternate on each base key.
        val rows = KeyboardLayouts.rowsFor(
            KeyboardLayoutPage.LETTERS, "de_DE",
            showGermanUmlauts = false, showNumberRow = true,
        )
        for ((baseLabel, umlaut) in expected) {
            val key = rows.flatten().first { it.label == baseLabel }
            assertEquals(
                "de_DE key '$baseLabel' first alternate (number row on)",
                umlaut, key.alternates.firstOrNull(),
            )
        }
    }

    @Test
    fun localizedSymbolsAndLocaleSpecificAccentsArePresent() {
        val usSym = KeyboardLayouts.rowsFor(KeyboardLayoutPage.SYMBOLS, "en_US", false, false).flatten()
        assertTrue(usSym.any { it.label == "$" })
        val ukSym = KeyboardLayouts.rowsFor(KeyboardLayoutPage.SYMBOLS, "en_GB", false, false).flatten()
        assertTrue(ukSym.any { it.label == "£" })
        val trSym = KeyboardLayouts.rowsFor(KeyboardLayoutPage.SYMBOLS, "tr_TR", false, false).flatten()
        assertTrue(trSym.any { it.label == "₺" })
        val chSym = KeyboardLayouts.rowsFor(KeyboardLayoutPage.SYMBOLS, "de_CH", false, false).flatten()
        assertTrue(chSym.any { it.label == "CHF" })

        val frA = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "fr_FR", false, false).flatten().first { it.label == "a" }
        assertTrue("æ" in frA.alternates)

        val nlI = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "nl_NL", false, false).flatten().first { it.label == "i" }
        assertTrue("ĳ" in nlI.alternates)

        val ptU = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "pt_PT", false, false).flatten().first { it.label == "u" }
        assertTrue(ptU.alternates.indexOf("ú") in 0 until ptU.alternates.indexOf("ü"))

        val esA = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "es_ES", false, false).flatten().first { it.label == "a" }
        assertTrue("ª" in esA.alternates)
    }

    @Test
    fun numpadContainsColonAndCentersZeroDirectlyUnderEight() {
        val numpad = KeyboardLayouts.rowsFor(KeyboardLayoutPage.NUMPAD, "de_DE", false, false)
        val labels = numpad.flatten().map { it.label }.toSet()
        assertTrue("NUMPAD must include ':' for datetime fields", ":" in labels)

        val rowEight = numpad[2]
        val rowZero = numpad[3]
        fun centerOffset(row: List<KeySpec>, targetLabel: String): Float {
            var acc = 0f
            for (k in row) {
                if (k.label == targetLabel) return acc + k.weight / 2f
                acc += k.weight
            }
            error("Key $targetLabel not found")
        }
        assertEquals(centerOffset(rowEight, "8"), centerOffset(rowZero, "0"), 0.001f)

        val phonePad = KeyboardLayouts.rowsFor(KeyboardLayoutPage.PHONE_PAD, "de_DE", false, false)
        assertEquals(centerOffset(phonePad[2], "8"), centerOffset(phonePad[3], "0"), 0.001f)
    }

    private fun resolveLayoutsDir(): File {
        val candidates = listOf(
            File("src/main/assets/layouts"),
            File("app/src/main/assets/layouts")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate assets/layouts directory from ${File(".").absolutePath}")
    }

    @Test
    fun allJsonLayoutAssetsParseValidateAndMatchBuiltInSpecs() {
        val dir = resolveLayoutsDir()
        val files = dir.listFiles { f -> f.isFile && f.extension == "json" }?.sortedBy { it.name }.orEmpty()
        assertTrue("Expected JSON layout assets in ${dir.path}", files.isNotEmpty())

        val results = LayoutJsonLoader.loadFromDirectory(dir)
        try {
            assertEquals(files.size, results.size)
            val parsedSpecs = mutableListOf<JsonLayoutSpec>()
            for ((fileName, result) in results) {
                assertTrue(
                    "Asset $fileName failed validation: ${(result as? LayoutLoadResult.Failure)?.errors}",
                    result is LayoutLoadResult.Success
                )
                val spec = (result as LayoutLoadResult.Success).spec
                assertEquals("File name should match layout code", "${spec.code}.json", fileName)
                assertEquals(LayoutJsonLoader.SUPPORTED_SCHEMA_VERSION, spec.schemaVersion)
                assertTrue("Variant must not be blank for $fileName", spec.variant.isNotBlank())
                assertTrue("Currency must not be blank for $fileName", spec.currency.isNotBlank())

                val allKeys = spec.rows.flatten() + spec.extendedRows.orEmpty().flatten() + spec.bottomRow
                assertTrue("Empty label in $fileName", allKeys.all { it.label.isNotBlank() })
                assertTrue(
                    "Invalid alternates in $fileName",
                    allKeys.all { k -> k.alternates.all { it.isNotBlank() } && k.alternates.distinct().size == k.alternates.size }
                )

                val localeSpec = KeyboardLocales.findSpec(spec.code)
                if (localeSpec != null) {
                    assertEquals("RTL flag mismatch for $fileName", localeSpec.isRtl, spec.rtl)
                    assertEquals("Currency mismatch for $fileName", localeSpec.currencySymbol, spec.currency)
                }
                parsedSpecs.add(spec)
            }

            // Compare JSON-loaded rows against built-in Kotlin rows with registry cleared.
            // Only the original 15 layouts have a built-in Kotlin twin; the
            // #308 layouts (cs/sk/hu/ro/hr/sr_Latn/sv/nb/da/fi/colemak/dvorak)
            // are JSON-only assets validated in KeyboardLocalesTest.
            val legacyBuiltInCodes = setOf(
                "de", "de_CH", "en", "en_GB", "fr", "es", "it", "pt",
                "nl", "pl", "tr", "ru", "uk", "ar", "el"
            )
            LayoutJsonLoader.clearRegistry()
            for (spec in parsedSpecs) {
                if (spec.code !in legacyBuiltInCodes) continue
                val jsonCompact = LayoutJsonLoader.toLetterRows(spec, showExtendedRows = false)
                val jsonExtended = LayoutJsonLoader.toLetterRows(spec, showExtendedRows = true)
                val builtInCompact = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, spec.code, showGermanUmlauts = false, showNumberRow = true).drop(1)
                val builtInExtended = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, spec.code, showGermanUmlauts = true, showNumberRow = true).drop(1)
                assertEquals("Compact rows drifted from built-in for ${spec.code}.json", builtInCompact, jsonCompact)
                assertEquals("Extended rows drifted from built-in for ${spec.code}.json", builtInExtended, jsonExtended)
            }

            // Re-register all validated specs and verify full coverage + field context overrides
            for (spec in parsedSpecs) {
                assertEquals(emptyList<String>(), LayoutJsonLoader.register(spec))
            }
            for (locale in KeyboardLocales.allTypingLocales) {
                assertNotNull(
                    "Missing JSON layout asset for locale '${locale.code}'",
                    LayoutJsonLoader.getRegistered(locale.code)
                )
            }

            val deEmailBottom = KeyboardLayouts.rowsFor(
                page = KeyboardLayoutPage.LETTERS,
                locale = "de",
                showGermanUmlauts = false,
                showNumberRow = false,
                fieldContext = KeyboardFieldContext.EMAIL
            ).last()
            assertTrue(deEmailBottom.any { it.label == "@" && ".de" in it.alternates })
        } finally {
            LayoutJsonLoader.clearRegistry()
        }
    }

    @Test
    fun corruptAndInvalidJsonLayoutsFailValidationAndFallbackToBuiltInDeOrEn() {
        val dir = resolveLayoutsDir()
        val deRaw = File(dir, "de.json").readText(Charsets.UTF_8)
        val arRaw = File(dir, "ar.json").readText(Charsets.UTF_8)

        // Blank, null, and broken syntax fall back to DE or EN depending on locale
        for (bad in listOf(null, "", "   ", "{not valid json")) {
            val deRes = LayoutJsonLoader.resolveOrFallback(bad, "de_AT")
            assertTrue(deRes.usedFallback)
            assertEquals("de", deRes.spec.code)
            assertEquals("qwertz", deRes.spec.variant)

            val enRes = LayoutJsonLoader.resolveOrFallback(bad, "fr")
            assertTrue(enRes.usedFallback)
            assertEquals("en", enRes.spec.code)
            assertEquals("qwerty", enRes.spec.variant)
        }

        // Wrong schema version
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")) is LayoutLoadResult.Failure)

        // Unknown root field
        assertTrue(LayoutJsonLoader.parse(deRaw.replaceFirst("{", "{\"unknownField\": true,")) is LayoutLoadResult.Failure)

        // Empty label
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"label\": \"q\"", "\"label\": \"\"")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"label\": \"q\"", "\"label\": \"   \"")) is LayoutLoadResult.Failure)

        // Blank hint
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"label\": \"q\"", "\"label\": \"q\", \"hint\": \" \"")) is LayoutLoadResult.Failure)

        // Invalid key weight and unbalanced row weight
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"label\": \"q\"", "\"label\": \"q\", \"weight\": 0")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"label\": \"q\"", "\"label\": \"q\", \"weight\": 9.5")) is LayoutLoadResult.Failure)

        // Missing required action keys
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"SHIFT\"", "\"type\": \"CHAR\"")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"BACKSPACE\"", "\"type\": \"CHAR\"")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"SPACE\"", "\"type\": \"CHAR\"")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"ENTER\"", "\"type\": \"CHAR\"")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"SYMBOLS_TOGGLE\"", "\"type\": \"CHAR\"")) is LayoutLoadResult.Failure)
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"PERIOD\"", "\"type\": \"CHAR\"")) is LayoutLoadResult.Failure)

        // Invalid KeyActionType
        assertTrue(LayoutJsonLoader.parse(deRaw.replace("\"type\": \"SHIFT\"", "\"type\": \"NON_EXISTENT\"")) is LayoutLoadResult.Failure)

        // Duplicate and blank alternates
        val dupAltJson = deRaw.replaceFirst(
            Regex("\"alternates\"\\s*:\\s*\\[\\s*\"ř\"\\s*]"),
            "\"alternates\": [\"ř\", \"ř\"]"
        )
        assertTrue("Duplicate alternate mutation did not apply", dupAltJson != deRaw)
        assertTrue(LayoutJsonLoader.parse(dupAltJson) is LayoutLoadResult.Failure)

        val blankAltJson = deRaw.replaceFirst(
            Regex("\"alternates\"\\s*:\\s*\\[\\s*\"ř\"\\s*]"),
            "\"alternates\": [\" \"]"
        )
        assertTrue("Blank alternate mutation did not apply", blankAltJson != deRaw)
        assertTrue(LayoutJsonLoader.parse(blankAltJson) is LayoutLoadResult.Failure)

        // RTL type error and mismatch
        assertTrue(LayoutJsonLoader.parse(arRaw.replace("\"rtl\": true", "\"rtl\": \"yes\"")) is LayoutLoadResult.Failure)
        val badArRtl = LayoutJsonLoader.resolveOrFallback(arRaw.replace("\"rtl\": true", "\"rtl\": false"), "ar")
        assertTrue(badArRtl.usedFallback)
        assertEquals("en", badArRtl.spec.code)
        assertTrue(badArRtl.errors.any { it.contains("RTL", ignoreCase = true) })

        val badDeRtl = LayoutJsonLoader.resolveOrFallback(deRaw.replace("\"rtl\": false", "\"rtl\": true"), "de")
        assertTrue(badDeRtl.usedFallback)
        assertEquals("de", badDeRtl.spec.code)
        assertTrue(badDeRtl.errors.any { it.contains("RTL", ignoreCase = true) })
    }

    @Test
    fun loadFromAssetReaderRegistersValidAssetsAndResolvesCustomLocaleCodes() {
        val dir = resolveLayoutsDir()
        val customJson = File(dir, "en.json").readText(Charsets.UTF_8)
            .replace("\"code\": \"en\"", "\"code\": \"zz_custom\"")
            .replace("\"variant\": \"qwerty\"", "\"variant\": \"custom-qwerty\"")
            .replace("\"label\": \"English\"", "\"label\": \"Custom\"")
            .replace("\"spaceLabel\": \"English\"", "\"spaceLabel\": \"Custom\"")

        try {
            val assets = mapOf(
                "layouts/zz_custom.json" to customJson,
                "layouts/corrupt.json" to "{broken"
            )
            val results = LayoutJsonLoader.loadFromAssetReader(
                assetNames = listOf("zz_custom.json", "missing.json", "corrupt.json", "README.txt"),
                readAsset = { path -> assets[path] }
            )
            assertEquals(setOf("zz_custom.json", "missing.json", "corrupt.json"), results.keys)
            assertTrue(results["zz_custom.json"] is LayoutLoadResult.Success)
            assertTrue(results["missing.json"] is LayoutLoadResult.Failure)
            assertTrue(results["corrupt.json"] is LayoutLoadResult.Failure)

            val rows = KeyboardLayouts.rowsFor(
                page = KeyboardLayoutPage.LETTERS,
                locale = "zz_custom",
                showGermanUmlauts = false,
                showNumberRow = false
            )
            assertEquals("Custom", rows.last().first { it.type == KeyActionType.SPACE }.label)
        } finally {
            LayoutJsonLoader.clearRegistry()
        }
    }
}
