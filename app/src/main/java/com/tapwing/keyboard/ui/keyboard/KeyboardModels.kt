// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import androidx.compose.runtime.Immutable
import com.tapwing.keyboard.data.KeyboardLocales

enum class KeyboardLayoutPage {
    LETTERS,
    SYMBOLS,
    SYMBOLS_EXT,
    NUMPAD,
    PHONE_PAD
}

enum class KeyboardFieldContext {
    DEFAULT,
    EMAIL,
    URL
}

enum class ShiftState {
    OFF,
    ONCE,
    CAPS_LOCK
}

enum class KeyboardPanelMode {
    KEYS,
    TOOLS_HUB,
    CUSTOMIZE_BAR,
    WRITING_TOOLS,
    WRITING_ONBOARDING,
    VOICE_ONBOARDING,
    CLIPBOARD,
    EMOJI,
    RESIZE,
    TEXT_EDIT,
    SNIPPETS,
    TRANSLATE
}

enum class KeyActionType {
    CHAR,
    SHIFT,
    BACKSPACE,
    SYMBOLS_TOGGLE,
    SYMBOLS_EXT_TOGGLE,
    NUMPAD_TOGGLE,
    COMMA,
    EMOJI_PANEL,
    SPACE,
    PERIOD,
    ENTER,
    LANGUAGE_SWITCH
}

@Immutable
data class KeySpec(
    val label: String,
    val output: String = label,
    val hint: String? = null,
    val weight: Float = 1f,
    val type: KeyActionType = KeyActionType.CHAR,
    val alternates: List<String> = emptyList()
)

object KeyboardLayouts {

    private val germanPixelRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q"),
            KeySpec("w"),
            KeySpec("e", alternates = listOf("é", "è", "ê", "ë", "ē", "ė", "ę", "€")),
            KeySpec("r", alternates = listOf("ř")),
            KeySpec("t", alternates = listOf("ť", "ṭ")),
            KeySpec("z", alternates = listOf("ž", "ź", "ż", "ẓ")),
            KeySpec("u", alternates = listOf("ü", "ú", "û", "ù", "ū")),
            KeySpec("i", alternates = listOf("í", "ì", "î", "ï", "ī", "į", "ı", "İ")),
            KeySpec("o", alternates = listOf("ö", "ó", "ô", "ò", "õ", "œ", "ø", "ō")),
            KeySpec("p")
        ),
        listOf(
            KeySpec("a", alternates = listOf("ä", "á", "à", "â", "æ", "ã", "å", "ā")),
            KeySpec("s", alternates = listOf("ß", "ś", "š", "ş", "ṣ")),
            KeySpec("d", alternates = listOf("€", "$", "£", "đ", "ď", "ḍ")),
            KeySpec("f"),
            KeySpec("g", alternates = listOf("ğ")),
            KeySpec("h", alternates = listOf("ḥ")),
            KeySpec("j"),
            KeySpec("k"),
            KeySpec("l", alternates = listOf("ł"))
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, type = KeyActionType.SHIFT),
            KeySpec("y", alternates = listOf("ÿ")),
            KeySpec("x", alternates = listOf("„", "“", "«", "»")),
            KeySpec("c", alternates = listOf("ç", "ć", "č")),
            KeySpec("v"),
            KeySpec("b"),
            KeySpec("n", alternates = listOf("ñ", "ń")),
            KeySpec("m"),
            KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Deutsch", locale = "de")
    )

    private val germanRowsWithDirectUmlauts: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q"),
            KeySpec("w"),
            KeySpec("e", alternates = listOf("é", "è", "ê", "ë", "ē", "ė", "ę", "€")),
            KeySpec("r", alternates = listOf("ř")),
            KeySpec("t", alternates = listOf("ť", "ṭ")),
            KeySpec("z", alternates = listOf("ž", "ź", "ż", "ẓ")),
            KeySpec("u", alternates = listOf("ü", "ú", "û", "ù", "ū")),
            KeySpec("i", alternates = listOf("í", "ì", "î", "ï", "ī", "į", "ı", "İ")),
            KeySpec("o", alternates = listOf("ö", "ó", "ô", "ò", "õ", "œ", "ø", "ō")),
            KeySpec("p"),
            KeySpec("ü", alternates = listOf("u", "ú", "û", "ù", "ū"))
        ),
        listOf(
            KeySpec("a", alternates = listOf("ä", "á", "à", "â", "æ", "ã", "å", "ā")),
            KeySpec("s", alternates = listOf("ß", "ś", "š", "ş", "ṣ")),
            KeySpec("d", alternates = listOf("€", "$", "£", "đ", "ď", "ḍ")),
            KeySpec("f"),
            KeySpec("g", alternates = listOf("ğ")),
            KeySpec("h", alternates = listOf("ḥ")),
            KeySpec("j"),
            KeySpec("k"),
            KeySpec("l", alternates = listOf("ł")),
            KeySpec("ö", alternates = listOf("o", "ó", "ô", "ò", "õ", "œ", "ø", "ō")),
            KeySpec("ä", alternates = listOf("a", "á", "à", "â", "æ", "ã", "å", "ā"))
        ),
        germanPixelRows[2],
        germanPixelRows[3]
    )

    private val swissGermanRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q"),
            KeySpec("w"),
            KeySpec("e", alternates = listOf("é", "è", "ê", "ë", "€")),
            KeySpec("r"),
            KeySpec("t"),
            KeySpec("z", alternates = listOf("ž", "ź", "ż")),
            KeySpec("u", alternates = listOf("ü", "ù", "ú", "û")),
            KeySpec("i", alternates = listOf("î", "ï", "í", "ì")),
            KeySpec("o", alternates = listOf("ö", "ô", "ò", "ó", "œ")),
            KeySpec("p")
        ),
        listOf(
            KeySpec("a", alternates = listOf("ä", "à", "â", "á", "æ")),
            KeySpec("s", alternates = listOf("ś", "š")),
            KeySpec("d", hint = "CHF", alternates = listOf("CHF", "Fr.", "€", "$")),
            KeySpec("f"),
            KeySpec("g"),
            KeySpec("h"),
            KeySpec("j"),
            KeySpec("k"),
            KeySpec("l")
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, type = KeyActionType.SHIFT),
            KeySpec("y", alternates = listOf("ÿ")),
            KeySpec("x", alternates = listOf("«", "»", "„", "“")),
            KeySpec("c", alternates = listOf("ç", "ć", "č")),
            KeySpec("v"),
            KeySpec("b"),
            KeySpec("n", alternates = listOf("ñ", "ń")),
            KeySpec("m"),
            KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Deutsch (CH)", locale = "de_CH")
    )

    private val swissGermanRowsWithDirectUmlauts: List<List<KeySpec>> = listOf(
        swissGermanRows[0] + KeySpec("ü", alternates = listOf("u", "ù", "ú")),
        swissGermanRows[1] + listOf(
            KeySpec("ö", alternates = listOf("o", "ô", "ò")),
            KeySpec("ä", alternates = listOf("a", "à", "â", "á"))
        ),
        swissGermanRows[2],
        swissGermanRows[3]
    )

    private fun qwertyRows(
        spaceLabel: String,
        currencyHint: String = "$",
        aAlts: List<String> = listOf("@", "ä", "á", "à", "â", "ã", "ā"),
        eAlts: List<String> = listOf("|", "é", "è", "ê", "ë", "ě", "€", "3"),
        iAlts: List<String> = listOf(">", "í", "ì", "î", "ï", "ı", "İ", "ī", "8"),
        oAlts: List<String> = listOf("{", "ö", "ó", "ò", "ô", "õ", "9"),
        uAlts: List<String> = listOf("<", "ü", "ú", "ù", "û", "ū", "ů", "7"),
        sAlts: List<String> = listOf("#", "ß", "ś", "ş", "š", "ṣ"),
        cAlts: List<String> = listOf("'", "ç", "ć", "č"),
        nAlts: List<String> = listOf("!", "ñ", "ń", "ň"),
        zAlts: List<String> = listOf("*", "ž", "ż", "ź", "ẓ"),
        lAlts: List<String> = listOf(")", "ł"),
        gAlts: List<String> = listOf("&", "ğ"),
        rAlts: List<String> = listOf("=", "ř", "4"),
        tAlts: List<String> = listOf("[", "ṭ", "ť", "5"),
        dAlts: List<String> = listOf(currencyHint, "$", "€", "£", "đ", "ď", "ḍ"),
        hAlts: List<String> = listOf("-", "ḥ")
    ): List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q", hint = "%", alternates = listOf("%", "1")),
            KeySpec("w", hint = "\\", alternates = listOf("\\", "2")),
            KeySpec("e", hint = "|", alternates = eAlts),
            KeySpec("r", hint = "=", alternates = rAlts),
            KeySpec("t", hint = "[", alternates = tAlts),
            KeySpec("y", hint = "]", alternates = listOf("]", "6")),
            KeySpec("u", hint = "<", alternates = uAlts),
            KeySpec("i", hint = ">", alternates = iAlts),
            KeySpec("o", hint = "{", alternates = oAlts),
            KeySpec("p", hint = "}", alternates = listOf("}", "0"))
        ),
        listOf(
            KeySpec("a", hint = "@", alternates = aAlts),
            KeySpec("s", hint = "#", alternates = sAlts),
            KeySpec("d", hint = currencyHint, alternates = dAlts.distinct()),
            KeySpec("f", hint = "_", alternates = listOf("_")),
            KeySpec("g", hint = "&", alternates = gAlts),
            KeySpec("h", hint = "-", alternates = hAlts),
            KeySpec("j", hint = "+", alternates = listOf("+")),
            KeySpec("k", hint = "(", alternates = listOf("(")),
            KeySpec("l", hint = ")", alternates = lAlts)
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, type = KeyActionType.SHIFT),
            KeySpec("z", hint = "*", alternates = zAlts),
            KeySpec("x", hint = "\"", alternates = listOf("\"")),
            KeySpec("c", hint = "'", alternates = cAlts),
            KeySpec("v", hint = ":", alternates = listOf(":")),
            KeySpec("b", hint = ";", alternates = listOf(";")),
            KeySpec("n", hint = "!", alternates = nAlts),
            KeySpec("m", hint = "?", alternates = listOf("?")),
            KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow(spaceLabel)
    )

    private val frenchAzertyRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("a", hint = "%", alternates = listOf("%", "à", "â", "æ", "á", "1")),
            KeySpec("z", hint = "\\", alternates = listOf("\\", "2")),
            KeySpec("e", hint = "|", alternates = listOf("|", "é", "è", "ê", "ë", "€", "3")),
            KeySpec("r", hint = "=", alternates = listOf("=", "4")),
            KeySpec("t", hint = "[", alternates = listOf("[", "5")),
            KeySpec("y", hint = "]", alternates = listOf("]", "ÿ", "6")),
            KeySpec("u", hint = "<", alternates = listOf("<", "ù", "û", "ü", "7")),
            KeySpec("i", hint = ">", alternates = listOf(">", "î", "ï", "8")),
            KeySpec("o", hint = "{", alternates = listOf("{", "ô", "œ", "ö", "9")),
            KeySpec("p", hint = "}", alternates = listOf("}", "0"))
        ),
        listOf(
            KeySpec("q", hint = "@", alternates = listOf("@")),
            KeySpec("s", hint = "#", alternates = listOf("#")),
            KeySpec("d", hint = "€", alternates = listOf("€", "$", "£")),
            KeySpec("f", hint = "_", alternates = listOf("_")),
            KeySpec("g", hint = "&", alternates = listOf("&")),
            KeySpec("h", hint = "-", alternates = listOf("-")),
            KeySpec("j", hint = "+", alternates = listOf("+")),
            KeySpec("k", hint = "(", alternates = listOf("(")),
            KeySpec("l", hint = ")", alternates = listOf(")")),
            KeySpec("m", hint = "?", alternates = listOf("?"))
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, type = KeyActionType.SHIFT),
            KeySpec("w", hint = "*", alternates = listOf("*")),
            KeySpec("x", hint = "\"", alternates = listOf("\"", "«", "»")),
            KeySpec("c", hint = "'", alternates = listOf("'", "ç")),
            KeySpec("v", hint = ":", alternates = listOf(":")),
            KeySpec("b", hint = ";", alternates = listOf(";")),
            KeySpec("n", hint = "!", alternates = listOf("!", "ñ")),
            KeySpec("'", hint = "«", alternates = listOf("«", "»")),
            KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Français")
    )

    private val spanishRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q", hint = "%", alternates = listOf("%", "1")),
            KeySpec("w", hint = "\\", alternates = listOf("\\", "2")),
            KeySpec("e", hint = "|", alternates = listOf("|", "é", "è", "€", "3")),
            KeySpec("r", hint = "=", alternates = listOf("=", "4")),
            KeySpec("t", hint = "[", alternates = listOf("[", "5")),
            KeySpec("y", hint = "]", alternates = listOf("]", "6")),
            KeySpec("u", hint = "<", alternates = listOf("<", "ú", "ü", "7")),
            KeySpec("i", hint = ">", alternates = listOf(">", "í", "ï", "8")),
            KeySpec("o", hint = "{", alternates = listOf("{", "ó", "ö", "º", "9")),
            KeySpec("p", hint = "}", alternates = listOf("}", "0"))
        ),
        listOf(
            KeySpec("a", hint = "@", alternates = listOf("@", "á", "à", "ª")),
            KeySpec("s", hint = "#", alternates = listOf("#")),
            KeySpec("d", hint = "€", alternates = listOf("€", "$", "£")),
            KeySpec("f", hint = "_", alternates = listOf("_")),
            KeySpec("g", hint = "&", alternates = listOf("&")),
            KeySpec("h", hint = "-", alternates = listOf("-")),
            KeySpec("j", hint = "+", alternates = listOf("+")),
            KeySpec("k", hint = "(", alternates = listOf("(")),
            KeySpec("l", hint = ")", alternates = listOf(")")),
            KeySpec("ñ", alternates = listOf("n", "~"))
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, type = KeyActionType.SHIFT),
            KeySpec("z", hint = "*", alternates = listOf("*")),
            KeySpec("x", hint = "\"", alternates = listOf("\"")),
            KeySpec("c", hint = "'", alternates = listOf("'", "ç")),
            KeySpec("v", hint = ":", alternates = listOf(":")),
            KeySpec("b", hint = ";", alternates = listOf(";")),
            KeySpec("n", hint = "!", alternates = listOf("!", "¡", "ñ")),
            KeySpec("m", hint = "?", alternates = listOf("?", "¿")),
            KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Español")
    )

    private val turkishRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("q", hint = "%", alternates = listOf("%", "1")),
            KeySpec("w", hint = "\\", alternates = listOf("\\", "2")),
            KeySpec("e", hint = "|", alternates = listOf("|", "€", "3")),
            KeySpec("r", hint = "=", alternates = listOf("=", "4")),
            KeySpec("t", hint = "[", alternates = listOf("[", "5")),
            KeySpec("y", hint = "]", alternates = listOf("]", "6")),
            KeySpec("u", hint = "<", alternates = listOf("<", "û", "ü", "7")),
            KeySpec("ı", hint = ">", alternates = listOf(">", "i", "î", "8")),
            KeySpec("o", hint = "{", alternates = listOf("{", "ö", "ô", "9")),
            KeySpec("p", hint = "}", alternates = listOf("}", "0")),
            KeySpec("ğ", alternates = listOf("g")),
            KeySpec("ü", alternates = listOf("u", "û"))
        ),
        listOf(
            KeySpec("a", hint = "@", alternates = listOf("@", "â")),
            KeySpec("s", hint = "#", alternates = listOf("#", "ş", "ß")),
            KeySpec("d", hint = "₺", alternates = listOf("₺", "$", "€", "£")),
            KeySpec("f", hint = "_", alternates = listOf("_")),
            KeySpec("g", hint = "&", alternates = listOf("&", "ğ")),
            KeySpec("h", hint = "-", alternates = listOf("-")),
            KeySpec("j", hint = "+", alternates = listOf("+")),
            KeySpec("k", hint = "(", alternates = listOf("(")),
            KeySpec("l", hint = ")", alternates = listOf(")")),
            KeySpec("ş", alternates = listOf("s")),
            KeySpec("i", alternates = listOf("î", "ı"))
        ),
        listOf(
            KeySpec("⇧", weight = 1.35f, type = KeyActionType.SHIFT),
            KeySpec("z", hint = "*", alternates = listOf("*")),
            KeySpec("x", hint = "\"", alternates = listOf("\"")),
            KeySpec("c", hint = "'", alternates = listOf("'", "ç")),
            KeySpec("v", hint = ":", alternates = listOf(":")),
            KeySpec("b", hint = ";", alternates = listOf(";")),
            KeySpec("n", hint = "!", alternates = listOf("!")),
            KeySpec("m", hint = "?", alternates = listOf("?")),
            KeySpec("ö", alternates = listOf("o")),
            KeySpec("ç", alternates = listOf("c")),
            KeySpec("⌫", weight = 1.35f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Türkçe")
    )

    private val russianRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("й", hint = "1", alternates = listOf("1")),
            KeySpec("ц", hint = "2", alternates = listOf("2")),
            KeySpec("у", hint = "3", alternates = listOf("3")),
            KeySpec("к", hint = "4", alternates = listOf("4")),
            KeySpec("е", hint = "5", alternates = listOf("ё", "5")),
            KeySpec("н", hint = "6", alternates = listOf("6")),
            KeySpec("г", hint = "7", alternates = listOf("7")),
            KeySpec("ш", hint = "8", alternates = listOf("8")),
            KeySpec("щ", hint = "9", alternates = listOf("9")),
            KeySpec("з", hint = "0", alternates = listOf("0")),
            KeySpec("х", alternates = listOf("ъ"))
        ),
        listOf(
            KeySpec("ф"),
            KeySpec("ы"),
            KeySpec("в"),
            KeySpec("а"),
            KeySpec("п"),
            KeySpec("р"),
            KeySpec("о"),
            KeySpec("л"),
            KeySpec("д"),
            KeySpec("ж"),
            KeySpec("э")
        ),
        listOf(
            KeySpec("⇧", weight = 1.4f, type = KeyActionType.SHIFT),
            KeySpec("я"),
            KeySpec("ч"),
            KeySpec("с"),
            KeySpec("м"),
            KeySpec("и"),
            KeySpec("т"),
            KeySpec("ь", alternates = listOf("ъ")),
            KeySpec("б"),
            KeySpec("ю"),
            KeySpec("⌫", weight = 1.4f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Русский", locale = "ru")
    )

    private val ukrainianRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("й", hint = "1", alternates = listOf("1")),
            KeySpec("ц", hint = "2", alternates = listOf("2")),
            KeySpec("у", hint = "3", alternates = listOf("3")),
            KeySpec("к", hint = "4", alternates = listOf("4")),
            KeySpec("е", hint = "5", alternates = listOf("5")),
            KeySpec("н", hint = "6", alternates = listOf("6")),
            KeySpec("г", hint = "7", alternates = listOf("ґ", "7")),
            KeySpec("ш", hint = "8", alternates = listOf("8")),
            KeySpec("щ", hint = "9", alternates = listOf("9")),
            KeySpec("з", hint = "0", alternates = listOf("0")),
            KeySpec("х", alternates = listOf("ґ"))
        ),
        listOf(
            KeySpec("ф"),
            KeySpec("і", alternates = listOf("ї")),
            KeySpec("в"),
            KeySpec("а"),
            KeySpec("п"),
            KeySpec("р"),
            KeySpec("о"),
            KeySpec("л"),
            KeySpec("д"),
            KeySpec("ж"),
            KeySpec("є")
        ),
        listOf(
            KeySpec("⇧", weight = 1.4f, type = KeyActionType.SHIFT),
            KeySpec("я"),
            KeySpec("ч"),
            KeySpec("с"),
            KeySpec("м"),
            KeySpec("и"),
            KeySpec("т"),
            KeySpec("ь", alternates = listOf("'")),
            KeySpec("б"),
            KeySpec("ю"),
            KeySpec("⌫", weight = 1.4f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Українська", locale = "uk")
    )

    private val arabicRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("ض", hint = "1", alternates = listOf("1")),
            KeySpec("ص", hint = "2", alternates = listOf("2")),
            KeySpec("ث", hint = "3", alternates = listOf("3")),
            KeySpec("ق", hint = "4", alternates = listOf("4")),
            KeySpec("ف", hint = "5", alternates = listOf("5")),
            KeySpec("غ", hint = "6", alternates = listOf("6")),
            KeySpec("ع", hint = "7", alternates = listOf("7")),
            KeySpec("ه", hint = "8", alternates = listOf("8")),
            KeySpec("خ", hint = "9", alternates = listOf("9")),
            KeySpec("ح", hint = "0", alternates = listOf("0")),
            KeySpec("ج"),
            KeySpec("د")
        ),
        listOf(
            KeySpec("ش"),
            KeySpec("س"),
            KeySpec("ي", alternates = listOf("ى", "ئ")),
            KeySpec("ب"),
            KeySpec("ل", alternates = listOf("لا", "لأ", "لإ")),
            KeySpec("ا", alternates = listOf("أ", "إ", "آ", "ء")),
            KeySpec("ت", alternates = listOf("ة")),
            KeySpec("ن"),
            KeySpec("م"),
            KeySpec("ك"),
            KeySpec("ط")
        ),
        listOf(
            KeySpec("⇧", weight = 1.35f, type = KeyActionType.SHIFT),
            KeySpec("ذ"),
            KeySpec("ئ"),
            KeySpec("ء"),
            KeySpec("ؤ"),
            KeySpec("ر"),
            KeySpec("ى"),
            KeySpec("ة"),
            KeySpec("و"),
            KeySpec("ز"),
            KeySpec("ظ"),
            KeySpec("⌫", weight = 1.35f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("العربية", locale = "ar")
    )

    private val greekRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec(";", hint = "1", alternates = listOf("1", ";", "·")),
            KeySpec("ς", hint = "2", alternates = listOf("2", "σ")),
            KeySpec("ε", hint = "3", alternates = listOf("έ", "3", "€")),
            KeySpec("ρ", hint = "4", alternates = listOf("4")),
            KeySpec("τ", hint = "5", alternates = listOf("5")),
            KeySpec("υ", hint = "6", alternates = listOf("ύ", "ϋ", "ΰ", "6")),
            KeySpec("θ", hint = "7", alternates = listOf("7")),
            KeySpec("ι", hint = "8", alternates = listOf("ί", "ϊ", "ΐ", "8")),
            KeySpec("ο", hint = "9", alternates = listOf("ό", "9")),
            KeySpec("π", hint = "0", alternates = listOf("0"))
        ),
        listOf(
            KeySpec("α", alternates = listOf("ά")),
            KeySpec("σ", alternates = listOf("ς")),
            KeySpec("δ"),
            KeySpec("φ"),
            KeySpec("γ"),
            KeySpec("η", alternates = listOf("ή")),
            KeySpec("ξ"),
            KeySpec("κ"),
            KeySpec("λ")
        ),
        listOf(
            KeySpec("⇧", weight = 1.45f, type = KeyActionType.SHIFT),
            KeySpec("ζ"),
            KeySpec("χ"),
            KeySpec("ψ"),
            KeySpec("ω", alternates = listOf("ώ")),
            KeySpec("β"),
            KeySpec("ν"),
            KeySpec("μ"),
            KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
        ),
        bottomRow("Ελληνικά", locale = "el")
    )

    private fun domainAlternatesFor(baseLang: String): List<String> = when (baseLang) {
        "de" -> listOf(".de", ".com", ".net", ".org", ".at", ".ch", ".eu")
        "fr" -> listOf(".fr", ".com", ".net", ".org", ".eu")
        "es" -> listOf(".es", ".com", ".net", ".org", ".eu")
        "it" -> listOf(".it", ".com", ".net", ".org", ".eu")
        "nl" -> listOf(".nl", ".com", ".net", ".org", ".eu")
        "pl" -> listOf(".pl", ".com", ".net", ".org", ".eu")
        "pt" -> listOf(".pt", ".com", ".br", ".net", ".org")
        "tr" -> listOf(".com.tr", ".tr", ".com", ".net", ".org")
        "ru" -> listOf(".ru", ".com", ".net", ".org")
        "uk" -> listOf(".ua", ".com", ".net", ".org")
        "ar" -> listOf(".com", ".net", ".org")
        "el" -> listOf(".gr", ".eu", ".com", ".org")
        else -> listOf(".com", ".de", ".net", ".org", ".co.uk", ".io", ".eu")
    }

    private fun periodAlternatesFor(baseLang: String): List<String> = if (baseLang == "ar") {
        listOf("؟", "!", "،", ":", ";", "-", "'")
    } else {
        listOf("?", "!", ",", ":", ";", "-", "'")
    }

    private fun bottomRow(
        spaceLabel: String,
        locale: String = "en",
        fieldContext: KeyboardFieldContext = KeyboardFieldContext.DEFAULT,
        domainAlternatesOverride: List<String>? = null,
        commaKeyOverride: String? = null,
        periodAlternatesOverride: List<String>? = null
    ): List<KeySpec> {
        val baseLang = KeyboardLocales.baseLang(locale)
        val domainAlts = domainAlternatesOverride?.takeIf { it.isNotEmpty() }
            ?: domainAlternatesFor(baseLang)
        val secondKey = when (fieldContext) {
            KeyboardFieldContext.EMAIL -> KeySpec(
                "@",
                output = "@",
                hint = domainAlts.first(),
                weight = 0.95f,
                type = KeyActionType.CHAR,
                alternates = domainAlts
            )
            KeyboardFieldContext.URL -> KeySpec(
                "/",
                output = "/",
                hint = "www.",
                weight = 0.95f,
                type = KeyActionType.CHAR,
                alternates = listOf("https://", "www.") + domainAlts
            )
            KeyboardFieldContext.DEFAULT -> {
                val comma = commaKeyOverride ?: if (baseLang == "ar") "،" else ","
                KeySpec(comma, output = comma, weight = 0.95f, type = KeyActionType.COMMA)
            }
        }
        val periodKey = when (fieldContext) {
            KeyboardFieldContext.EMAIL -> KeySpec(
                ".",
                weight = 0.95f,
                type = KeyActionType.PERIOD,
                alternates = domainAlts + listOf("_", "-")
            )
            KeyboardFieldContext.URL -> KeySpec(
                ".",
                weight = 0.95f,
                type = KeyActionType.PERIOD,
                alternates = domainAlts + listOf(".io", ".dev", "www.", "https://")
            )
            KeyboardFieldContext.DEFAULT -> KeySpec(
                ".",
                weight = 0.95f,
                type = KeyActionType.PERIOD,
                alternates = periodAlternatesOverride?.takeIf { it.isNotEmpty() }
                    ?: periodAlternatesFor(baseLang)
            )
        }
        return listOf(
            KeySpec("?123", weight = 1.42f, type = KeyActionType.SYMBOLS_TOGGLE),
            secondKey,
            KeySpec("☺", weight = 0.95f, type = KeyActionType.EMOJI_PANEL),
            KeySpec(spaceLabel, output = " ", weight = 4.18f, type = KeyActionType.SPACE),
            periodKey,
            KeySpec("↵", weight = 1.55f, type = KeyActionType.ENTER)
        )
    }

    val numberRow: List<KeySpec> = (1..9).map { KeySpec(it.toString()) } + KeySpec("0")

    private fun symbolRowsFor(locale: String): List<List<KeySpec>> {
        val primaryCurrency = KeyboardLocales.specFor(locale).currencySymbol
        val currencyAlts = listOf(primaryCurrency, "€", "$", "£", "₺", "¥", "CHF").distinct()
        return listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { KeySpec(it) },
            listOf(
                KeySpec("@"),
                KeySpec("#"),
                KeySpec(primaryCurrency, alternates = currencyAlts),
                KeySpec("_"),
                KeySpec("&"),
                KeySpec("-", alternates = listOf("-", "—", "–")),
                KeySpec("+"),
                KeySpec("("),
                KeySpec(")"),
                KeySpec("/")
            ),
            listOf(
                KeySpec("=\\<", weight = 1.45f, type = KeyActionType.SYMBOLS_EXT_TOGGLE),
                KeySpec("*"),
                KeySpec("\"", alternates = listOf("\"", "„", "“", "«", "»")),
                KeySpec("'"),
                KeySpec(":"),
                KeySpec(";"),
                KeySpec("!", alternates = listOf("!", "¡")),
                KeySpec("?", alternates = listOf("?", "¿")),
                KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
            ),
            listOf(
                KeySpec("ABC", weight = 1.42f, type = KeyActionType.SYMBOLS_TOGGLE),
                KeySpec(",", weight = 0.95f, type = KeyActionType.COMMA),
                KeySpec("12\n34", weight = 0.95f, type = KeyActionType.NUMPAD_TOGGLE),
                KeySpec(" ", weight = 4.18f, type = KeyActionType.SPACE),
                KeySpec(".", weight = 0.95f, type = KeyActionType.PERIOD, alternates = listOf(".", "…")),
                KeySpec("↵", weight = 1.55f, type = KeyActionType.ENTER)
            )
        )
    }

    private fun symbolExtRowsFor(locale: String): List<List<KeySpec>> {
        val primaryCurrency = KeyboardLocales.specFor(locale).currencySymbol
        val altCurrencies = listOf("£", "₺", "$", "€", "¥", "¢", "CHF")
            .filter { it != primaryCurrency }
            .take(4)
        return listOf(
            listOf("~", "`", "|", "•", "√", "π", "÷", "×", "§", "Δ").map { KeySpec(it) },
            listOf(
                KeySpec(altCurrencies.getOrElse(0) { "£" }),
                KeySpec(altCurrencies.getOrElse(1) { "₺" }),
                KeySpec(altCurrencies.getOrElse(2) { "$" }),
                KeySpec(altCurrencies.getOrElse(3) { "¥" }),
                KeySpec("^"),
                KeySpec("°"),
                KeySpec("="),
                KeySpec("{", alternates = listOf("{", "«", "„")),
                KeySpec("}", alternates = listOf("}", "»", "“")),
                KeySpec("\\")
            ),
            listOf(
                KeySpec("?123", weight = 1.45f, type = KeyActionType.SYMBOLS_EXT_TOGGLE),
                KeySpec("%"),
                KeySpec("©", alternates = listOf("©", "—")),
                KeySpec("®", alternates = listOf("®", "…")),
                KeySpec("™", alternates = listOf("™", "¡")),
                KeySpec("✓", alternates = listOf("✓", "¿")),
                KeySpec("["),
                KeySpec("]"),
                KeySpec("⌫", weight = 1.45f, type = KeyActionType.BACKSPACE)
            ),
            listOf(
                KeySpec("ABC", weight = 1.42f, type = KeyActionType.SYMBOLS_TOGGLE),
                KeySpec("<", weight = 0.95f),
                KeySpec(">", weight = 0.95f),
                KeySpec(" ", weight = 4.18f, type = KeyActionType.SPACE),
                KeySpec(".", weight = 0.95f, type = KeyActionType.PERIOD, alternates = listOf(".", "…")),
                KeySpec("↵", weight = 1.55f, type = KeyActionType.ENTER)
            )
        )
    }

    // Column weights match across rows: col0=1.25, col1(2/5/8/0)=1.25, col2+col3=1.25+0.95=2.20
    private val numpadRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("1", weight = 1.25f),
            KeySpec("2", weight = 1.25f),
            KeySpec("3", weight = 1.25f),
            KeySpec("-", weight = 0.95f, alternates = listOf("+", "_", "/"))
        ),
        listOf(
            KeySpec("4", weight = 1.25f),
            KeySpec("5", weight = 1.25f),
            KeySpec("6", weight = 1.25f),
            KeySpec("␣", output = " ", weight = 0.95f, type = KeyActionType.SPACE)
        ),
        listOf(
            KeySpec("7", weight = 1.25f),
            KeySpec("8", weight = 1.25f),
            KeySpec("9", weight = 1.25f),
            KeySpec("⌫", weight = 0.95f, type = KeyActionType.BACKSPACE)
        ),
        listOf(
            KeySpec("ABC", weight = 0.70f, type = KeyActionType.SYMBOLS_TOGGLE),
            KeySpec(":", weight = 0.55f),
            KeySpec("0", weight = 1.25f, alternates = listOf("+")),
            KeySpec(",", weight = 0.60f, type = KeyActionType.COMMA),
            KeySpec(".", weight = 0.65f, type = KeyActionType.PERIOD),
            KeySpec("↵", weight = 0.95f, type = KeyActionType.ENTER)
        )
    )

    private val phonePadRows: List<List<KeySpec>> = listOf(
        listOf(
            KeySpec("1", weight = 1.25f),
            KeySpec("2", weight = 1.25f),
            KeySpec("3", weight = 1.25f),
            KeySpec("-", weight = 0.95f, alternates = listOf("(", ")", "/"))
        ),
        listOf(
            KeySpec("4", weight = 1.25f),
            KeySpec("5", weight = 1.25f),
            KeySpec("6", weight = 1.25f),
            KeySpec("␣", output = " ", weight = 0.95f, type = KeyActionType.SPACE)
        ),
        listOf(
            KeySpec("7", weight = 1.25f),
            KeySpec("8", weight = 1.25f),
            KeySpec("9", weight = 1.25f),
            KeySpec("⌫", weight = 0.95f, type = KeyActionType.BACKSPACE)
        ),
        listOf(
            KeySpec("*", weight = 1.25f, alternates = listOf("(", ")")),
            KeySpec("0", hint = "+", weight = 1.25f, alternates = listOf("+")),
            KeySpec("#", weight = 1.25f, alternates = listOf(",", ";")),
            KeySpec("↵", weight = 0.95f, type = KeyActionType.ENTER)
        )
    )

    /**
     * Built-in DE/EN fallback layout specs used when a JSON layout asset is
     * missing or fails schema validation.
     */
    fun builtInFallbackSpec(locale: String): JsonLayoutSpec {
        val baseLang = KeyboardLocales.baseLang(locale)
        return if (baseLang == "de") {
            JsonLayoutSpec(
                schemaVersion = LayoutJsonLoader.SUPPORTED_SCHEMA_VERSION,
                code = "de",
                variant = "qwertz",
                spaceLabel = "Deutsch",
                currency = "€",
                rtl = false,
                bcp47Tag = "de-DE",
                nativeLabel = "Deutsch (DE/AT)",
                layoutLabel = "QWERTZ",
                datePattern = "dd.MM.yyyy",
                usesCommaDecimal = true,
                domainAlternates = domainAlternatesFor("de"),
                commaKey = ",",
                periodAlternates = periodAlternatesFor("de"),
                rows = germanPixelRows.dropLast(1),
                extendedRows = germanRowsWithDirectUmlauts.dropLast(1),
                bottomRow = germanPixelRows.last()
            )
        } else {
            val englishRows = qwertyRows(spaceLabel = "English", currencyHint = "$")
            JsonLayoutSpec(
                schemaVersion = LayoutJsonLoader.SUPPORTED_SCHEMA_VERSION,
                code = "en",
                variant = "qwerty",
                spaceLabel = "English",
                currency = "$",
                rtl = false,
                bcp47Tag = "en-US",
                nativeLabel = "English (US)",
                layoutLabel = "QWERTY",
                datePattern = "yyyy-MM-dd",
                usesCommaDecimal = false,
                domainAlternates = domainAlternatesFor("en"),
                commaKey = ",",
                periodAlternates = periodAlternatesFor("en"),
                rows = englishRows.dropLast(1),
                bottomRow = englishRows.last()
            )
        }
    }

    fun rowsFor(
        page: KeyboardLayoutPage,
        locale: String,
        showGermanUmlauts: Boolean,
        showNumberRow: Boolean,
        fieldContext: KeyboardFieldContext = KeyboardFieldContext.DEFAULT
    ): List<List<KeySpec>> {
        val normalizedLocale = KeyboardLocales.normalizeLocaleCode(locale)
        return when (page) {
            KeyboardLayoutPage.LETTERS -> {
                val registeredSpec = LayoutJsonLoader.getRegistered(locale)
                    ?: LayoutJsonLoader.getRegistered(normalizedLocale)
                val baseRaw = if (registeredSpec != null) {
                    LayoutJsonLoader.toLetterRows(registeredSpec, showExtendedRows = showGermanUmlauts)
                } else {
                    when (normalizedLocale) {
                        "de_CH" -> if (showGermanUmlauts) swissGermanRowsWithDirectUmlauts else swissGermanRows
                        "en_GB" -> qwertyRows(spaceLabel = "English (UK)", currencyHint = "£")
                        "fr" -> frenchAzertyRows
                        "es" -> spanishRows
                        "it" -> qwertyRows(
                            spaceLabel = "Italiano",
                            currencyHint = "€",
                            aAlts = listOf("@", "à", "á"),
                            eAlts = listOf("|", "è", "é", "€", "3"),
                            iAlts = listOf(">", "ì", "í", "8"),
                            oAlts = listOf("{", "ò", "ó", "9"),
                            uAlts = listOf("<", "ù", "ú", "7")
                        )
                        "pt" -> qwertyRows(
                            spaceLabel = "Português",
                            currencyHint = "€",
                            aAlts = listOf("@", "á", "à", "â", "ã"),
                            eAlts = listOf("|", "é", "ê", "€", "3"),
                            iAlts = listOf(">", "í", "8"),
                            oAlts = listOf("{", "ó", "ô", "õ", "9"),
                            uAlts = listOf("<", "ú", "ü", "ù", "û", "7"),
                            cAlts = listOf("'", "ç")
                        )
                        "nl" -> qwertyRows(
                            spaceLabel = "Nederlands",
                            currencyHint = "€",
                            aAlts = listOf("@", "á", "à", "ä", "â"),
                            eAlts = listOf("|", "é", "ë", "è", "ê", "€", "3"),
                            iAlts = listOf(">", "ĳ", "ï", "í", "8"),
                            oAlts = listOf("{", "ö", "ó", "9"),
                            uAlts = listOf("<", "ü", "ú", "7")
                        )
                        "pl" -> qwertyRows(
                            spaceLabel = "Polski",
                            currencyHint = "zł",
                            aAlts = listOf("@", "ą", "á"),
                            eAlts = listOf("|", "ę", "é", "€", "3"),
                            oAlts = listOf("{", "ó", "9"),
                            sAlts = listOf("#", "ś"),
                            cAlts = listOf("'", "ć"),
                            nAlts = listOf("!", "ń"),
                            zAlts = listOf("*", "ż", "ź"),
                            lAlts = listOf(")", "ł")
                        )
                        "tr" -> turkishRows
                        "ru" -> russianRows
                        "uk" -> ukrainianRows
                        "ar" -> arabicRows
                        "el" -> greekRows
                        "de" -> if (showGermanUmlauts) germanRowsWithDirectUmlauts else germanPixelRows
                        else -> qwertyRows(spaceLabel = "English", currencyHint = "$")
                    }
                }
                val base = if (fieldContext == KeyboardFieldContext.DEFAULT || baseRaw.isEmpty()) {
                    baseRaw
                } else {
                    val spaceLabel = baseRaw.last().firstOrNull { it.type == KeyActionType.SPACE }?.label ?: " "
                    val contextLocale = registeredSpec?.code ?: normalizedLocale
                    baseRaw.dropLast(1) + listOf(
                        bottomRow(
                            spaceLabel = spaceLabel,
                            locale = contextLocale,
                            fieldContext = fieldContext,
                            domainAlternatesOverride = registeredSpec?.domainAlternates,
                            commaKeyOverride = registeredSpec?.commaKey,
                            periodAlternatesOverride = registeredSpec?.periodAlternates
                        )
                    )
                }
                val rowsWithTopHints = if (showNumberRow) {
                    base
                } else {
                    val isDeCompact = KeyboardLocales.baseLang(normalizedLocale) == "de" && !showGermanUmlauts
                    val topRow = base.firstOrNull().orEmpty().mapIndexed { idx, spec ->
                        if (idx < 10) {
                            val digitHint = ((idx + 1) % 10).toString()
                            val preferredUmlaut = if (isDeCompact) {
                                when (spec.label.lowercase()) {
                                    "o" -> "ö"
                                    "u" -> "ü"
                                    else -> null
                                }
                            } else null
                            if (preferredUmlaut != null && preferredUmlaut in spec.alternates) {
                                val mergedAlts = (listOf(preferredUmlaut) + spec.alternates + digitHint).distinct()
                                spec.copy(hint = preferredUmlaut, alternates = mergedAlts)
                            } else {
                                val mergedAlts = (listOf(digitHint) + spec.alternates).distinct()
                                spec.copy(hint = digitHint, alternates = mergedAlts)
                            }
                        } else {
                            spec
                        }
                    }
                    listOf(topRow) + base.drop(1)
                }
                if (showNumberRow) listOf(numberRow) + rowsWithTopHints else rowsWithTopHints
            }
            KeyboardLayoutPage.SYMBOLS -> symbolRowsFor(normalizedLocale)
            KeyboardLayoutPage.SYMBOLS_EXT -> symbolExtRowsFor(normalizedLocale)
            KeyboardLayoutPage.NUMPAD -> numpadRows
            KeyboardLayoutPage.PHONE_PAD -> phonePadRows
        }
    }
}

/** Pure RTL helpers (Arabic, Hebrew, Persian, Urdu) shared by cursor-swipe handling. */
object RtlBehavior {
    private val rtlBaseLanguages = setOf("ar", "he", "iw", "fa", "ur")

    fun isRtlLocale(locale: String): Boolean =
        KeyboardLocales.baseLang(locale) in rtlBaseLanguages

    /**
     * Converts a physical horizontal swipe delta (positive = finger moves right) into a logical
     * cursor delta (positive = toward end of text). In RTL text the end lies to the left, so the
     * direction is inverted.
     */
    fun cursorDeltaForSwipe(locale: String, physicalDx: Int): Int =
        if (isRtlLocale(locale)) -physicalDx else physicalDx
}
