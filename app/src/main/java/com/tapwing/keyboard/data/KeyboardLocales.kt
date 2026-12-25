// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

data class KeyboardLocaleSpec(
    val code: String,
    val baseLanguage: String,
    val bcp47Tag: String,
    val nativeLabel: String,
    val layoutLabel: String,
    val currencySymbol: String,
    val datePattern: String,
    val usesCommaDecimal: Boolean,
    val isRtl: Boolean = false
)

data class AppUiLanguageSpec(
    val code: String,
    val nativeLabel: String
)

object KeyboardLocales {

    val allTypingLocales: List<KeyboardLocaleSpec> = listOf(
        KeyboardLocaleSpec(
            code = "de",
            baseLanguage = "de",
            bcp47Tag = "de-DE",
            nativeLabel = "Deutsch (DE/AT)",
            layoutLabel = "QWERTZ",
            currencySymbol = "€",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "de_CH",
            baseLanguage = "de",
            bcp47Tag = "de-CH",
            nativeLabel = "Deutsch (Schweiz)",
            layoutLabel = "QWERTZ CH",
            currencySymbol = "CHF",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = false
        ),
        KeyboardLocaleSpec(
            code = "en",
            baseLanguage = "en",
            bcp47Tag = "en-US",
            nativeLabel = "English (US)",
            layoutLabel = "QWERTY",
            currencySymbol = "$",
            datePattern = "yyyy-MM-dd",
            usesCommaDecimal = false
        ),
        KeyboardLocaleSpec(
            code = "en_GB",
            baseLanguage = "en",
            bcp47Tag = "en-GB",
            nativeLabel = "English (UK)",
            layoutLabel = "QWERTY UK",
            currencySymbol = "£",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = false
        ),
        KeyboardLocaleSpec(
            code = "fr",
            baseLanguage = "fr",
            bcp47Tag = "fr-FR",
            nativeLabel = "Français",
            layoutLabel = "AZERTY",
            currencySymbol = "€",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "es",
            baseLanguage = "es",
            bcp47Tag = "es-ES",
            nativeLabel = "Español",
            layoutLabel = "QWERTY",
            currencySymbol = "€",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "it",
            baseLanguage = "it",
            bcp47Tag = "it-IT",
            nativeLabel = "Italiano",
            layoutLabel = "QWERTY",
            currencySymbol = "€",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "pt",
            baseLanguage = "pt",
            bcp47Tag = "pt-PT",
            nativeLabel = "Português",
            layoutLabel = "QWERTY",
            currencySymbol = "€",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "nl",
            baseLanguage = "nl",
            bcp47Tag = "nl-NL",
            nativeLabel = "Nederlands",
            layoutLabel = "QWERTY",
            currencySymbol = "€",
            datePattern = "dd-MM-yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "pl",
            baseLanguage = "pl",
            bcp47Tag = "pl-PL",
            nativeLabel = "Polski",
            layoutLabel = "QWERTY",
            currencySymbol = "zł",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "tr",
            baseLanguage = "tr",
            bcp47Tag = "tr-TR",
            nativeLabel = "Türkçe",
            layoutLabel = "Türkçe Q",
            currencySymbol = "₺",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "ru",
            baseLanguage = "ru",
            bcp47Tag = "ru-RU",
            nativeLabel = "Русский",
            layoutLabel = "ЙЦУКЕН",
            currencySymbol = "₽",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "uk",
            baseLanguage = "uk",
            bcp47Tag = "uk-UA",
            nativeLabel = "Українська",
            layoutLabel = "ЙЦУКЕН UA",
            currencySymbol = "₴",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "ar",
            baseLanguage = "ar",
            bcp47Tag = "ar-SA",
            nativeLabel = "العربية",
            layoutLabel = "العربية",
            currencySymbol = "ر.س",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = false,
            isRtl = true
        ),
        KeyboardLocaleSpec(
            code = "el",
            baseLanguage = "el",
            bcp47Tag = "el-GR",
            nativeLabel = "Ελληνικά",
            layoutLabel = "Ελληνικά",
            currencySymbol = "€",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        )
    )

    /**
     * JSON-only layouts added in #308 and #309 (assets/layouts/<code>.json).
     * These are intentionally not part of [allTypingLocales]: that list carries
     * the bundled dictionaries, phrase predictions and localized undo labels,
     * which these locales/layouts do not provide in full yet. Promotion into
     * [allTypingLocales] needs that dictionary/undo support first; until then
     * [findSpec] still resolves these codes (so currency/RTL lookups and the
     * JSON registry work), while settings/enabled-locale handling stays with
     * the 15 established typing locales.
     */
    val additionalLayoutLocales: List<KeyboardLocaleSpec> = listOf(
        KeyboardLocaleSpec(
            code = "cs",
            baseLanguage = "cs",
            bcp47Tag = "cs-CZ",
            nativeLabel = "Čeština",
            layoutLabel = "QWERTZ",
            currencySymbol = "Kč",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "sk",
            baseLanguage = "sk",
            bcp47Tag = "sk-SK",
            nativeLabel = "Slovenčina",
            layoutLabel = "QWERTZ",
            currencySymbol = "€",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "hu",
            baseLanguage = "hu",
            bcp47Tag = "hu-HU",
            nativeLabel = "Magyar",
            layoutLabel = "QWERTZ",
            currencySymbol = "Ft",
            datePattern = "yyyy.MM.dd",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "ro",
            baseLanguage = "ro",
            bcp47Tag = "ro-RO",
            nativeLabel = "Română",
            layoutLabel = "QWERTY",
            currencySymbol = "lei",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "hr",
            baseLanguage = "hr",
            bcp47Tag = "hr-HR",
            nativeLabel = "Hrvatski",
            layoutLabel = "QWERTY",
            currencySymbol = "€",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "sr_Latn",
            baseLanguage = "sr",
            bcp47Tag = "sr-Latn-RS",
            nativeLabel = "Srpski (latinica)",
            layoutLabel = "QWERTY",
            currencySymbol = "din.",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "sv",
            baseLanguage = "sv",
            bcp47Tag = "sv-SE",
            nativeLabel = "Svenska",
            layoutLabel = "QWERTY",
            currencySymbol = "kr",
            datePattern = "yyyy-MM-dd",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "nb",
            baseLanguage = "nb",
            bcp47Tag = "nb-NO",
            nativeLabel = "Norsk (bokmål)",
            layoutLabel = "QWERTY",
            currencySymbol = "kr",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "da",
            baseLanguage = "da",
            bcp47Tag = "da-DK",
            nativeLabel = "Dansk",
            layoutLabel = "QWERTY",
            currencySymbol = "kr",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "fi",
            baseLanguage = "fi",
            bcp47Tag = "fi-FI",
            nativeLabel = "Suomi",
            layoutLabel = "QWERTY",
            currencySymbol = "€",
            datePattern = "dd.MM.yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "colemak",
            baseLanguage = "en",
            bcp47Tag = "en-US",
            nativeLabel = "Colemak",
            layoutLabel = "Colemak",
            currencySymbol = "$",
            datePattern = "yyyy-MM-dd",
            usesCommaDecimal = false
        ),
        KeyboardLocaleSpec(
            code = "dvorak",
            baseLanguage = "en",
            bcp47Tag = "en-US",
            nativeLabel = "Dvorak",
            layoutLabel = "Dvorak",
            currencySymbol = "$",
            datePattern = "yyyy-MM-dd",
            usesCommaDecimal = false
        ),
        KeyboardLocaleSpec(
            code = "he",
            baseLanguage = "he",
            bcp47Tag = "he-IL",
            nativeLabel = "עברית",
            layoutLabel = "עברית",
            currencySymbol = "₪",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = false,
            isRtl = true
        ),
        KeyboardLocaleSpec(
            code = "fa",
            baseLanguage = "fa",
            bcp47Tag = "fa-IR",
            nativeLabel = "فارسی",
            layoutLabel = "فارسی",
            currencySymbol = "﷼",
            datePattern = "yyyy/MM/dd",
            usesCommaDecimal = false,
            isRtl = true
        ),
        KeyboardLocaleSpec(
            code = "vi",
            baseLanguage = "vi",
            bcp47Tag = "vi-VN",
            nativeLabel = "Tiếng Việt",
            layoutLabel = "QWERTY",
            currencySymbol = "₫",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        ),
        KeyboardLocaleSpec(
            code = "id",
            baseLanguage = "id",
            bcp47Tag = "id-ID",
            nativeLabel = "Bahasa Indonesia",
            layoutLabel = "QWERTY",
            currencySymbol = "Rp",
            datePattern = "dd/MM/yyyy",
            usesCommaDecimal = true
        )
    )

    private val additionalByCode = additionalLayoutLocales.associateBy { it.code }
    private val additionalByNormalizedCode = additionalLayoutLocales.associateBy { it.code.lowercase() }

    val appUiLanguages: List<AppUiLanguageSpec> = listOf(
        AppUiLanguageSpec("system", "System"),
        AppUiLanguageSpec("de", "Deutsch"),
        AppUiLanguageSpec("en", "English"),
        AppUiLanguageSpec("fr", "Français"),
        AppUiLanguageSpec("es", "Español"),
        AppUiLanguageSpec("it", "Italiano"),
        AppUiLanguageSpec("pt", "Português"),
        AppUiLanguageSpec("nl", "Nederlands"),
        AppUiLanguageSpec("pl", "Polski"),
        AppUiLanguageSpec("tr", "Türkçe")
    )

    val knownRtlBaseLanguages: Set<String> = setOf("ar", "he", "fa", "ur")

    private val byCode = allTypingLocales.associateBy { it.code }
    private val byNormalizedCode = allTypingLocales.associateBy { it.code.lowercase() }

    fun normalizeLocaleCode(raw: String): String = specFor(raw).code

    fun isKnownRtlLanguage(code: String): Boolean = baseLang(code) in knownRtlBaseLanguages

    fun findSpec(code: String): KeyboardLocaleSpec? {
        byCode[code]?.let { return it }
        additionalByCode[code]?.let { return it }
        val normalized = code.trim().replace('-', '_').lowercase()
        byNormalizedCode[normalized]?.let { return it }
        additionalByNormalizedCode[normalized]?.let { return it }
        val base = baseLang(normalized)
        return allTypingLocales.firstOrNull { it.baseLanguage == base }
            ?: additionalLayoutLocales.firstOrNull { it.baseLanguage == base }
    }

    fun specFor(code: String): KeyboardLocaleSpec =
        findSpec(code) ?: allTypingLocales.first()

    fun baseLang(code: String): String {
        val clean = code.trim().lowercase().replace('-', '_')
        return clean.substringBefore('_').ifEmpty { "en" }
    }

    fun nextEnabledLocale(current: String, enabled: List<String>): String {
        val pool = enabled.filter { byCode.containsKey(it) }.ifEmpty { listOf("de", "en") }
        val idx = pool.indexOf(current)
        return if (idx == -1) pool.first() else pool[(idx + 1) % pool.size]
    }

    fun parseEnabledLocales(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return listOf("de", "en")
        val parsed = raw.split(',').map { it.trim() }.filter { byCode.containsKey(it) }.distinct()
        return parsed.ifEmpty { listOf("de", "en") }
    }

    fun serializeEnabledLocales(list: List<String>): String {
        return list.filter { byCode.containsKey(it) }.distinct().ifEmpty { listOf("de", "en") }.joinToString(",")
    }

    fun systemLanguageTag(): String {
        val loc = Locale.getDefault()
        return loc.toLanguageTag().ifBlank { "en-US" }
    }

    fun systemLanguageDisplayName(): String {
        val loc = Locale.getDefault()
        val eng = loc.getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
        val native = loc.getDisplayLanguage(loc).ifBlank { eng }
        return if (eng.equals(native, ignoreCase = true)) eng else "$native ($eng)"
    }

    fun localizedContext(base: Context, uiLocalePref: String): Context {
        if (uiLocalePref == "system" || uiLocalePref.isBlank()) return base
        val locale = Locale.forLanguageTag(uiLocalePref.replace('_', '-'))
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
