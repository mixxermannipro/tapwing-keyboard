// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.ui.keyboard.LayoutJsonLoader
import com.tapwing.keyboard.ui.keyboard.LayoutLoadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KeyboardLocalesTest {

    @Test
    fun allCountriesHaveValidLayoutsAndNextLocaleCyclesCleanly() {
        KeyboardLocales.allTypingLocales.forEach { spec ->
            val rows = KeyboardLayouts.rowsFor(
                page = KeyboardLayoutPage.LETTERS,
                locale = spec.code,
                showGermanUmlauts = false,
                showNumberRow = true
            )
            assertEquals("Expected 5 rows with number row for ${spec.code}", 5, rows.size)
        }

        val enabled = listOf("de", "fr", "es")
        assertEquals("fr", KeyboardLocales.nextEnabledLocale("de", enabled))
        assertEquals("es", KeyboardLocales.nextEnabledLocale("fr", enabled))
        assertEquals("de", KeyboardLocales.nextEnabledLocale("es", enabled))
        assertEquals("de_CH", KeyboardLocales.normalizeLocaleCode("de-CH"))
        assertEquals("en_GB", KeyboardLocales.normalizeLocaleCode("en-GB"))
        assertEquals("fr", KeyboardLocales.normalizeLocaleCode("fr_FR"))
        assertEquals("tr", KeyboardLocales.normalizeLocaleCode("tr_TR"))
    }

    @Test
    fun modelCatalogHasRecommendedSpeechAndWhisperModelsWithHttpsUrls() {
        assertTrue(LocalModelCatalog.recommendedWhisper().downloadUrl.startsWith("https://"))
        assertTrue(LocalModelCatalog.recommendedSherpa().downloadUrl.startsWith("https://"))
        assertTrue(LocalModelCatalog.sherpaModels.size >= 6)
        assertTrue(LocalModelCatalog.whisperModels.size >= 3)
        assertTrue(LocalModelCatalog.llmModels.size >= 6)
        assertTrue(LocalModelCatalog.speechModels.all { it.kind.isSpeechModel && it.downloadUrl.startsWith("https://") })
        assertTrue(LocalModelCatalog.llmModels.all { it.kind.isLlm && it.downloadUrl.startsWith("https://") })
        assertEquals("sherpa-fastconformer-de-pc-int8", LocalModelCatalog.recommendedForLocale("de-DE").id)
        assertEquals("sherpa-nemotron-3.5-streaming-multilingual-int8", LocalModelCatalog.recommendedForLocale("de-DE", multilingual = true).id)
        assertEquals("sherpa-canary-180m-flash-int8", LocalModelCatalog.recommendedForLocale("en-US").id)
        assertEquals("sherpa-canary-180m-flash-int8", LocalModelCatalog.recommendedForLocale("fr-FR").id)
        assertEquals("sherpa-parakeet-ultra-0.6b-int8", LocalModelCatalog.recommendedForLocale("pl-PL").id)
        assertEquals("whisper-base-q5_1", LocalModelCatalog.recommendedForLocale("zh-CN").id)
    }

    @Test
    fun findSpecAndKnownRtlLanguageHelpersHandleKnownAndFutureLocales() {
        assertNotNull(KeyboardLocales.findSpec("de"))
        assertEquals("de_CH", KeyboardLocales.findSpec("de-CH")?.code)
        assertEquals("he", KeyboardLocales.findSpec("he")?.code)
        assertTrue(KeyboardLocales.findSpec("he-IL")?.isRtl == true)
        assertEquals("fa", KeyboardLocales.findSpec("fa")?.code)
        assertTrue(KeyboardLocales.findSpec("fa-IR")?.isRtl == true)
        assertNull(KeyboardLocales.findSpec("ur"))

        assertTrue(KeyboardLocales.isKnownRtlLanguage("ar"))
        assertTrue(KeyboardLocales.isKnownRtlLanguage("he-IL"))
        assertTrue(KeyboardLocales.isKnownRtlLanguage("fa"))
        assertTrue(KeyboardLocales.isKnownRtlLanguage("ur"))
        assertFalse(KeyboardLocales.isKnownRtlLanguage("de"))
        assertFalse(KeyboardLocales.isKnownRtlLanguage("en"))
        assertFalse(KeyboardLocales.isKnownRtlLanguage("el"))

        val layoutsDir = listOf(
            File("src/main/assets/layouts"),
            File("app/src/main/assets/layouts")
        ).firstOrNull { it.isDirectory }
        assertNotNull("Expected assets/layouts directory", layoutsDir)

        for (spec in KeyboardLocales.allTypingLocales) {
            val asset = File(layoutsDir, "${spec.code}.json")
            assertTrue("Missing JSON layout asset for ${spec.code}: ${asset.path}", asset.isFile)
            val parsed = LayoutJsonLoader.parse(asset.readText(Charsets.UTF_8))
            assertTrue(
                "Invalid JSON layout asset for ${spec.code}: ${(parsed as? LayoutLoadResult.Failure)?.errors}",
                parsed is LayoutLoadResult.Success
            )
            val jsonSpec = (parsed as LayoutLoadResult.Success).spec
            assertEquals("RTL mismatch for ${spec.code}", spec.isRtl, jsonSpec.rtl)
            assertEquals("Currency mismatch for ${spec.code}", spec.currencySymbol, jsonSpec.currency)
            assertEquals("BCP-47 mismatch for ${spec.code}", spec.bcp47Tag, jsonSpec.bcp47Tag)
        }
    }

    @Test
    fun additionalJsonLayoutsExistParseAndContainRequiredDiacritics() {
        val layoutsDir = listOf(
            File("src/main/assets/layouts"),
            File("app/src/main/assets/layouts")
        ).firstOrNull { it.isDirectory }
        assertNotNull("Expected assets/layouts directory", layoutsDir)

        // Every #308/#309 layout must be registered here; no JSON layout asset
        // may exist without a spec in KeyboardLocales.additionalLayoutLocales.
        assertEquals(
            setOf(
                "cs", "sk", "hu", "ro", "hr", "sr_Latn", "sv", "nb", "da", "fi",
                "colemak", "dvorak", "he", "fa", "vi", "id"
            ),
            KeyboardLocales.additionalLayoutLocales.map { it.code }.toSet()
        )

        // Mandatory diacritics per locale (lowercase): each must be a key
        // label or a long-press alternate in the layout's rows/extended rows.
        val requiredDiacritics = mapOf(
            "cs" to listOf('á', 'č', 'ď', 'é', 'ě', 'í', 'ň', 'ó', 'ř', 'š', 'ť', 'ú', 'ů', 'ý', 'ž'),
            "sk" to listOf('á', 'ä', 'č', 'ď', 'é', 'í', 'ľ', 'ň', 'ó', 'ô', 'ŕ', 'š', 'ť', 'ú', 'ý', 'ž'),
            "hu" to listOf('á', 'é', 'í', 'ó', 'ö', 'ő', 'ú', 'ü', 'ű'),
            "ro" to listOf('ă', 'â', 'î', 'ș', 'ț'),
            "hr" to listOf('č', 'ć', 'ž', 'š', 'đ'),
            "sr_Latn" to listOf('č', 'ć', 'ž', 'š', 'đ'),
            "sv" to listOf('å', 'ä', 'ö'),
            "nb" to listOf('æ', 'ø', 'å'),
            "da" to listOf('æ', 'ø', 'å'),
            "fi" to listOf('å', 'ä', 'ö'),
            "vi" to listOf(
                'đ',
                'à', 'á', 'ả', 'ã', 'ạ',
                'ă', 'ằ', 'ắ', 'ẳ', 'ẵ', 'ặ',
                'â', 'ầ', 'ấ', 'ẩ', 'ẫ', 'ậ',
                'è', 'é', 'ẻ', 'ẽ', 'ẹ',
                'ê', 'ề', 'ế', 'ể', 'ễ', 'ệ',
                'ì', 'í', 'ỉ', 'ĩ', 'ị',
                'ò', 'ó', 'ỏ', 'õ', 'ọ',
                'ô', 'ồ', 'ố', 'ổ', 'ỗ', 'ộ',
                'ơ', 'ờ', 'ớ', 'ở', 'ỡ', 'ợ',
                'ù', 'ú', 'ủ', 'ũ', 'ụ',
                'ư', 'ừ', 'ứ', 'ử', 'ữ', 'ự',
                'ỳ', 'ý', 'ỷ', 'ỹ', 'ỵ'
            )
        )

        try {
            for (spec in KeyboardLocales.additionalLayoutLocales) {
                val asset = File(layoutsDir, "${spec.code}.json")
                assertTrue("Missing JSON layout asset for ${spec.code}: ${asset.path}", asset.isFile)
                val parsed = LayoutJsonLoader.parse(asset.readText(Charsets.UTF_8))
                assertTrue(
                    "Invalid JSON layout asset for ${spec.code}: ${(parsed as? LayoutLoadResult.Failure)?.errors}",
                    parsed is LayoutLoadResult.Success
                )
                val jsonSpec = (parsed as LayoutLoadResult.Success).spec
                assertEquals("Code mismatch for ${spec.code}", spec.code, jsonSpec.code)
                assertEquals("RTL mismatch for ${spec.code}", spec.isRtl, jsonSpec.rtl)
                assertEquals("Currency mismatch for ${spec.code}", spec.currencySymbol, jsonSpec.currency)
                assertEquals("BCP-47 mismatch for ${spec.code}", spec.bcp47Tag, jsonSpec.bcp47Tag)
                assertEquals("spaceLabel mismatch for ${spec.code}", spec.nativeLabel.substringBefore(" ("), jsonSpec.spaceLabel)

                val reachableChars = mutableSetOf<Char>()
                (jsonSpec.rows.flatten() + jsonSpec.extendedRows.orEmpty().flatten()).forEach { key ->
                    (listOf(key.label) + key.alternates).forEach { text ->
                        text.lowercase().forEach { reachableChars.add(it) }
                    }
                }
                for (required in requiredDiacritics[spec.code].orEmpty()) {
                    assertTrue(
                        "Layout ${spec.code} is missing required diacritic '$required'",
                        required in reachableChars
                    )
                }

                // Registered JSON layouts must resolve through rowsFor().
                assertEquals(emptyList<String>(), LayoutJsonLoader.register(jsonSpec))
                assertEquals(spec.code, KeyboardLocales.findSpec(spec.code)?.code)
                val rows = KeyboardLayouts.rowsFor(
                    page = KeyboardLayoutPage.LETTERS,
                    locale = spec.code,
                    showGermanUmlauts = false,
                    showNumberRow = true
                )
                assertEquals("Expected 5 rows with number row for ${spec.code}", 5, rows.size)
                val rowChars = mutableSetOf<Char>()
                rows.flatten().forEach { key ->
                    (listOf(key.label) + key.alternates).forEach { text ->
                        text.lowercase().forEach { rowChars.add(it) }
                    }
                }
                for (required in requiredDiacritics[spec.code].orEmpty()) {
                    assertTrue(
                        "rowsFor(${spec.code}) is missing required diacritic '$required'",
                        required in rowChars
                    )
                }
            }
        } finally {
            LayoutJsonLoader.clearRegistry()
        }
    }

    @Test
    fun powerUserLayoutsHaveColemakAndDvorakKeyOrder() {
        val layoutsDir = listOf(
            File("src/main/assets/layouts"),
            File("app/src/main/assets/layouts")
        ).firstOrNull { it.isDirectory }
        assertNotNull("Expected assets/layouts directory", layoutsDir)

        fun firstRowLabels(code: String, rowIndex: Int): List<String> {
            val parsed = LayoutJsonLoader.parse(File(layoutsDir, "$code.json").readText(Charsets.UTF_8))
            assertTrue("$code.json must parse", parsed is LayoutLoadResult.Success)
            return (parsed as LayoutLoadResult.Success).spec.rows[rowIndex].map { it.label }
        }

        // Colemak: top row Q W F P G J L U Y ; — home row A R S T D H N E I O '
        assertEquals("colemak", "qwfpgjluy;", firstRowLabels("colemak", 0).joinToString(""))
        assertEquals("colemak", "arstdhneio'", firstRowLabels("colemak", 1).joinToString(""))
        // Dvorak: top row ' , . P Y F G C R L — home row A O E U I D H T N S
        assertEquals("dvorak", "',.pyfgcrl", firstRowLabels("dvorak", 0).joinToString(""))
        assertEquals("dvorak", "aoeuidhtns", firstRowLabels("dvorak", 1).joinToString(""))
        // Both must differ from plain QWERTY order.
        assertFalse(firstRowLabels("colemak", 0) == firstRowLabels("colemak", 0).sorted())
        assertFalse(firstRowLabels("dvorak", 0).joinToString("") == "qwertyuiop")
    }

    @Test
    fun rtlAndGlobalJsonLayoutsLoadValidateAndHaveExpectedCharacters() {
        val layoutsDir = listOf(
            File("src/main/assets/layouts"),
            File("app/src/main/assets/layouts")
        ).firstOrNull { it.isDirectory }
            ?: error("Expected assets/layouts directory")

        val dirResults = LayoutJsonLoader.loadFromDirectory(layoutsDir)
        try {
            assertTrue("Expected at least 31 JSON layout assets", dirResults.size >= 31)
            for ((fileName, result) in dirResults) {
                assertTrue(
                    "Schema validation failed for $fileName: ${(result as? LayoutLoadResult.Failure)?.errors}",
                    result is LayoutLoadResult.Success
                )
            }

            val heSpec = (dirResults["he.json"] as LayoutLoadResult.Success).spec
            assertTrue("he.json must have rtl=true", heSpec.rtl)
            assertEquals("he-IL", heSpec.bcp47Tag)
            assertEquals("₪", heSpec.currency)
            val heChars = heSpec.rows.flatten().map { it.label }.toSet()
            val requiredHebrew = listOf(
                "א", "ב", "ג", "ד", "ה", "ו", "ז", "ח", "ט", "י",
                "כ", "ך", "ל", "מ", "ם", "נ", "ן", "ס", "ע", "פ",
                "ף", "צ", "ץ", "ק", "ר", "ש", "ת"
            )
            for (ch in requiredHebrew) {
                assertTrue("he.json missing Hebrew letter $ch", ch in heChars)
            }

            val faSpec = (dirResults["fa.json"] as LayoutLoadResult.Success).spec
            assertTrue("fa.json must have rtl=true", faSpec.rtl)
            assertEquals("fa-IR", faSpec.bcp47Tag)
            assertEquals("﷼", faSpec.currency)
            val faChars = faSpec.rows.flatten().map { it.label }.toSet()
            val requiredPersian = listOf(
                "ا", "ب", "پ", "ت", "ث", "ج", "چ", "ح", "خ", "د",
                "ذ", "ر", "ز", "ژ", "س", "ش", "ص", "ض", "ط", "ظ",
                "ع", "غ", "ف", "ق", "ک", "گ", "ل", "م", "ن", "و",
                "ه", "ی"
            )
            for (ch in requiredPersian) {
                assertTrue("fa.json missing Persian letter $ch", ch in faChars)
            }

            val viSpec = (dirResults["vi.json"] as LayoutLoadResult.Success).spec
            assertFalse("vi.json must have rtl=false", viSpec.rtl)
            assertEquals("vi-VN", viSpec.bcp47Tag)
            assertEquals("₫", viSpec.currency)

            val idSpec = (dirResults["id.json"] as LayoutLoadResult.Success).spec
            assertFalse("id.json must have rtl=false", idSpec.rtl)
            assertEquals("id-ID", idSpec.bcp47Tag)
            assertEquals("Rp", idSpec.currency)
        } finally {
            LayoutJsonLoader.clearRegistry()
        }
    }
}
