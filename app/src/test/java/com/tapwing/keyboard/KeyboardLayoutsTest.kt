// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.data.KeyboardLocales
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
