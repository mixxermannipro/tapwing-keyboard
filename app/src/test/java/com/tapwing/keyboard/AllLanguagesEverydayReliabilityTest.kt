// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.text.InputType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.AutoCorrectAndGrammarRules
import com.tapwing.keyboard.dictionary.CandidateRanker
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import com.tapwing.keyboard.ime.UndoLabelKind
import com.tapwing.keyboard.ime.UndoLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class AllLanguagesEverydayReliabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun allFifteenLocalesHaveNextWordAndPhrasePredictions() {
        val sampleOneWord = mapOf(
            "de" to "ich",
            "de_CH" to "ich",
            "en" to "i",
            "en_GB" to "i",
            "fr" to "je",
            "es" to "hola",
            "it" to "ciao",
            "pt" to "olá",
            "nl" to "ik",
            "pl" to "cześć",
            "tr" to "merhaba",
            "ru" to "привет",
            "uk" to "привіт",
            "ar" to "مرحبا",
            "el" to "γεια"
        )
        val samplePhrase = mapOf(
            "de" to ("ich" to "bin"),
            "de_CH" to ("ich" to "bin"),
            "en" to ("i" to "am"),
            "en_GB" to ("i" to "am"),
            "fr" to ("merci" to "beaucoup"),
            "es" to ("por" to "favor"),
            "it" to ("va" to "bene"),
            "pt" to ("tudo" to "bem"),
            "nl" to ("geen" to "probleem"),
            "pl" to ("dzień" to "dobry"),
            "tr" to ("iyi" to "günler"),
            "ru" to ("как" to "дела"),
            "uk" to ("як" to "справи"),
            "ar" to ("صباح" to "الخير"),
            "el" to ("τι" to "κάνεις")
        )

        for (spec in KeyboardLocales.allTypingLocales) {
            val prev = sampleOneWord.getValue(spec.code)
            val next = LanguageVocabularies.commonNextWords(spec.code, prev)
            assertTrue("Expected 1-word next-word predictions for ${spec.code} after '$prev'", next.isNotEmpty())

            val (p2, p1) = samplePhrase.getValue(spec.code)
            assertTrue(
                "Expected phrase match for ${spec.code} after '$p2 $p1'",
                LanguageVocabularies.hasPhraseNextWords(spec.code, p1, p2)
            )
            assertTrue(
                "Expected phrase next words for ${spec.code} after '$p2 $p1'",
                LanguageVocabularies.commonNextWords(spec.code, p1, p2).isNotEmpty()
            )
        }
    }

    @Test
    fun nativeDiacriticsAllowedForActiveLanguageButForeignNamesProtected() {
        assertFalse(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("teşekkür", "tr"))
        assertFalse(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("dziękuję", "pl"))
        assertFalse(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("français", "fr"))
        assertFalse(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("coração", "pt"))

        // Foreign extended diacritics remain protected in DE/EN (and default 1-arg calls).
        assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("Çağla", "de"))
        assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("Łukasz", "en"))
        assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("teşekkür"))

        // Technical tokens stay skipped in every typing locale.
        for (spec in KeyboardLocales.allTypingLocales) {
            assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("https://example.com", spec.code))
            assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("user@example.com", spec.code))
            assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("snake_case", spec.code))
            assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("API", spec.code))
            assertTrue(AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken("iPhone", spec.code))
        }
    }

    @Test
    fun multilingualTyposAndFoldedDiacriticsRestoreSafely() {
        val expectedFixes = listOf(
            Triple("fr", "francais", "français"),
            Triple("fr", "bonjor", "bonjour"),
            Triple("es", "manana", "mañana"),
            Triple("es", "gracais", "gracias"),
            Triple("it", "perche", "perché"),
            Triple("it", "buongiono", "buongiorno"),
            Triple("pt", "nao", "não"),
            Triple("pt", "reuniao", "reunião"),
            Triple("nl", "mischien", "misschien"),
            Triple("pl", "dziekuje", "dziękuję"),
            Triple("pl", "wiadomosc", "wiadomość"),
            Triple("tr", "tesekkurler", "teşekkürler"),
            Triple("tr", "guzel", "güzel"),
            Triple("ru", "севодня", "сегодня"),
            Triple("uk", "привт", "привіт"),
            Triple("el", "ευχαριστω", "ευχαριστώ"),
            Triple("ar", "شكرن", "شكرا")
        )
        for ((locale, typed, expected) in expectedFixes) {
            assertEquals(
                "Expected '$typed' -> '$expected' in $locale",
                expected,
                SuggestionEngine.autoCorrectionFor(typed, locale)
            )
        }

        // Valid short words must never be mangled by folded diacritic restoration.
        assertNull(SuggestionEngine.autoCorrectionFor("si", "es"))
        assertNull(SuggestionEngine.autoCorrectionFor("el", "es"))
        assertNull(SuggestionEngine.autoCorrectionFor("ou", "fr"))
        assertNull(SuggestionEngine.autoCorrectionFor("la", "fr"))
    }

    @Test
    fun multilingualAbbreviationsAndArabicQuestionMarkSentenceStart() {
        assertFalse(CandidateRanker.isAtSentenceStart("M. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("Mme. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("Sr. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("dott. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("bijv. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("np. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("vb. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("ул. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("вул. ", ""))
        assertFalse(CandidateRanker.isAtSentenceStart("π.χ. ", ""))

        assertTrue(CandidateRanker.isAtSentenceStart("كيف حالك؟ ", ""))
        val prevTwo = CandidateRanker.extractPreviousTwoWords("كيف حالك؟ صباح")
        assertEquals("صباح" to "", prevTwo)
    }

    @Test
    fun shiftSlipsDoNotLockWrongCasingAcrossNonDeEnLocales() {
        val store = AdaptiveDictionaryStore(tempFolder.newFile("multilingual_shift.json"))
        val cases = listOf(
            "fr" to ("bonjour" to "bOnjour"),
            "es" to ("gracias" to "gRacias"),
            "tr" to ("merhaba" to "mErhaba"),
            "pl" to ("dobrze" to "dObrze"),
            "ru" to ("привет" to "пРивет")
        )
        for ((locale, pair) in cases) {
            val (stockLower, shiftSlip) = pair
            store.recordTypedWord(
                word = shiftSlip,
                previousWord = "test",
                learningEnabled = true,
                incognito = false,
                wasSentenceStart = false,
                locale = locale
            )
            assertNull(
                "1-time Shift slip '$shiftSlip' should not dominate in $locale",
                store.canonicalMidSentenceCasingFor(stockLower, locale)
            )
        }
        // Genuine mixed-case brand still promotes on 1 observation.
        store.recordTypedWord(
            word = "GitHub",
            previousWord = "on",
            learningEnabled = true,
            incognito = false,
            wasSentenceStart = false,
            locale = "fr"
        )
        assertEquals("GitHub", store.canonicalMidSentenceCasingFor("github", "fr"))
    }

    @Test
    fun multilingualOtpDetectionCoversAllLanguagesAndRejectsNonOtpNumbers() {
        val samples = listOf(
            "Votre code de vérification est 482910." to "482910",
            "Tu código de verificación: 593012" to "593012",
            "Codice di verifica 741852" to "741852",
            "Seu código de verificação é 852963" to "852963",
            "Je verificatiecode is 194726" to "194726",
            "Twój kod weryfikacyjny to 629401" to "629401",
            "Doğrulama kodu: 384756" to "384756",
            "Ваш код подтверждения: 918273" to "918273",
            "Ваш код підтвердження: 465738" to "465738",
            "رمز التحقق الخاص بك هو 204918" to "204918",
            "Ο κωδικός επαλήθευσης είναι 617283" to "617283"
        )
        for ((clip, expectedOtp) in samples) {
            assertEquals("Expected OTP '$expectedOtp' from '$clip'", expectedOtp, SuggestionEngine.extractOtpFromClipboard(clip))
        }
        assertNull(SuggestionEngine.extractOtpFromClipboard("2026"))
        assertNull(SuggestionEngine.extractOtpFromClipboard("10115"))
    }

    @Test
    fun sensitiveEditorGuardCoversAllFifteenLanguageSecretHints() {
        val sensitiveClipboardSamples = listOf(
            "mot de passe: secret1234",
            "contraseña=miClave99",
            "senha: segredo42",
            "wachtwoord=geheim123",
            "hasło: tajne1234",
            "şifre: gizli1234",
            "пароль: мойсекрет1",
            "كلمة المرور: سري12345",
            "κωδικός: μυστικο12"
        )
        for (sample in sensitiveClipboardSamples) {
            assertTrue("Expected sensitive clipboard detection for '$sample'", SensitiveEditorGuard.isSensitiveClipboardText(sample))
        }

        val sensitiveHints = listOf(
            "Code de vérification",
            "Código de verificación",
            "Codice di verifica",
            "Verificatiecode",
            "Kod weryfikacyjny",
            "Güvenlik kodu",
            "Код подтверждения",
            "Код підтвердження",
            "كلمة المرور",
            "Κωδικός πρόσβασης"
        )
        for (hint in sensitiveHints) {
            assertTrue(
                "Expected sensitive editor detection for hint '$hint'",
                SensitiveEditorGuard.isSensitiveEditor(
                    inputType = InputType.TYPE_CLASS_TEXT,
                    imeOptions = 0,
                    hint = hint
                )
            )
        }
    }

    @Test
    fun undoLabelsCoverAllFifteenLocalesAndPreserveDeEnStrings() {
        assertEquals("Auswahl wiederherstellen", UndoLabels.format("de", UndoLabelKind.RESTORE_SELECTION))
        assertEquals("Restore selection", UndoLabels.format("en", UndoLabelKind.RESTORE_SELECTION))
        assertEquals("Wischwort wiederherstellen", UndoLabels.format("de_CH", UndoLabelKind.RESTORE_SWIPED_WORD))
        assertEquals("Restore swiped word", UndoLabels.format("en_GB", UndoLabelKind.RESTORE_SWIPED_WORD))
        assertEquals("Wischwort rückgängig", UndoLabels.format("de", UndoLabelKind.UNDO_SWIPE))
        assertEquals("Undo swipe", UndoLabels.format("en", UndoLabelKind.UNDO_SWIPE))
        assertEquals("Vorschlag rückgängig", UndoLabels.format("de", UndoLabelKind.UNDO_SUGGESTION))
        assertEquals("Undo suggestion", UndoLabels.format("en", UndoLabelKind.UNDO_SUGGESTION))
        assertEquals("Rückgängig: teh", UndoLabels.format("de", UndoLabelKind.UNDO_AUTOCORRECT, detail = "teh"))
        assertEquals("Undo: teh", UndoLabels.format("en", UndoLabelKind.UNDO_AUTOCORRECT, detail = "teh"))
        assertEquals("Zeichen wiederherstellen", UndoLabels.format("de", UndoLabelKind.RESTORE_CHARS, count = 1))
        assertEquals("3 Zeichen wiederherstellen", UndoLabels.format("de", UndoLabelKind.RESTORE_CHARS, count = 3))
        assertEquals("Restore character", UndoLabels.format("en", UndoLabelKind.RESTORE_CHARS, count = 1))
        assertEquals("Restore 3 characters", UndoLabels.format("en", UndoLabelKind.RESTORE_CHARS, count = 3))
        assertEquals("Wort wiederherstellen", UndoLabels.format("de", UndoLabelKind.RESTORE_WORDS, count = 1))
        assertEquals("2 Wörter wiederherstellen", UndoLabels.format("de", UndoLabelKind.RESTORE_WORDS, count = 2))
        assertEquals("Restore word", UndoLabels.format("en", UndoLabelKind.RESTORE_WORDS, count = 1))
        assertEquals("Restore 2 words", UndoLabels.format("en", UndoLabelKind.RESTORE_WORDS, count = 2))

        for (spec in KeyboardLocales.allTypingLocales) {
            for (kind in UndoLabelKind.entries) {
                val label = UndoLabels.format(spec.code, kind, count = 2, detail = "abc")
                assertTrue("Empty undo label for ${spec.code}/$kind", label.isNotBlank())
                if (spec.baseLanguage != "en") {
                    assertNotEquals(
                        "Expected localized undo label for ${spec.code}/$kind",
                        UndoLabels.format("en", kind, count = 2, detail = "abc"),
                        label
                    )
                }
            }
        }
    }

    @Test
    fun autofillStringsExistWithIdenticalKeysInAllNineUiLocales() {
        val locales = listOf("values", "values-de", "values-es", "values-fr", "values-it", "values-nl", "values-pl", "values-pt", "values-tr")
        val resDir = listOf(File("app/src/main/res"), File("src/main/res")).first { it.isDirectory }
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()

        fun readKeys(dirName: String): Map<String, String> {
            val file = File(resDir, "$dirName/strings_autofill.xml")
            assertTrue("Missing ${file.path}", file.isFile)
            val doc = parser.parse(file)
            val nodes = doc.getElementsByTagName("string")
            val out = linkedMapOf<String, String>()
            for (i in 0 until nodes.length) {
                val item = nodes.item(i)
                val name = item.attributes?.getNamedItem("name")?.nodeValue
                assertNotNull(name)
                out[name.orEmpty()] = item.textContent.orEmpty()
            }
            return out
        }

        val defaultEntries = readKeys("values")
        assertTrue(defaultEntries.isNotEmpty())
        for (dirName in locales) {
            val localized = readKeys(dirName)
            assertEquals("Key mismatch in $dirName/strings_autofill.xml", defaultEntries.keys, localized.keys)
            val readyTitle = localized.getValue("autofill_hero_ready_title")
            assertTrue("Missing %1\$s in $dirName autofill_hero_ready_title", readyTitle.contains("%1\$s"))
        }
    }
}
