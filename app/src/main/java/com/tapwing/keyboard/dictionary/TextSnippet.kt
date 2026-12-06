// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.PersonalProfile
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TextSnippet(
    val id: String,
    val trigger: String,
    val title: String,
    val body: String
)

/**
 * Resolves multi-line snippet templates with dynamic placeholders:
 * {DATUM}/{DATE}, {ZEIT}/{TIME}, {WOCHE}/{WEEK}, {MONAT}/{MONTH}, {JAHR}/{YEAR},
 * {WOCHENTAG}/{WEEKDAY}, {ZWISCHENABLAGE}/{CLIPBOARD}, {NAME}, {VORNAME}/{FIRSTNAME},
 * {NACHNAME}/{LASTNAME}, {EMAIL}, {TELEFON}/{PHONE}, {ADRESSE}/{ADDRESS},
 * {PLZ}/{ZIP}, {STADT}/{CITY}, {GEBURTSDATUM}/{BIRTHDATE}, {ALTER}/{AGE}.
 */
object SnippetPlaceholderResolver {

    private val PLACEHOLDER_REGEX = Regex("""\{([A-Za-z_]+)\}""")

    fun resolve(
        template: String,
        locale: String,
        latestClipboardText: String = "",
        userName: String = "",
        userEmail: String = "",
        now: Date = Date(),
        profile: PersonalProfile? = null
    ): String {
        if ('{' !in template) return template
        val spec = KeyboardLocales.specFor(locale)
        val javaLocale by lazy(LazyThreadSafetyMode.NONE) { Locale.forLanguageTag(spec.bcp47Tag) }
        val cal by lazy(LazyThreadSafetyMode.NONE) { Calendar.getInstance(javaLocale).apply { time = now } }

        val dateStr by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat(spec.datePattern, javaLocale).format(now) }
        val timeStr by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("HH:mm", javaLocale).format(now) }
        val weekStr by lazy(LazyThreadSafetyMode.NONE) {
            if (spec.baseLanguage == "de") "KW ${cal.get(Calendar.WEEK_OF_YEAR)}" else "Week ${cal.get(Calendar.WEEK_OF_YEAR)}"
        }
        val monthStr by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("MMMM", javaLocale).format(now) }
        val yearStr by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("yyyy", javaLocale).format(now) }
        val weekdayStr by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("EEEE", javaLocale).format(now) }

        val effectiveFullName by lazy(LazyThreadSafetyMode.NONE) { userName.trim().ifEmpty { profile?.fullName.orEmpty() } }
        val effectiveEmail by lazy(LazyThreadSafetyMode.NONE) { userEmail.trim().ifEmpty { profile?.primaryEmail.orEmpty() } }
        val effectiveFirst by lazy(LazyThreadSafetyMode.NONE) {
            profile?.firstName?.trim().orEmpty().ifEmpty { effectiveFullName.substringBefore(' ') }
        }
        val effectiveLast by lazy(LazyThreadSafetyMode.NONE) {
            profile?.lastName?.trim().orEmpty().ifEmpty { effectiveFullName.substringAfter(' ', "") }
        }
        val effectivePhone by lazy(LazyThreadSafetyMode.NONE) { profile?.primaryPhone.orEmpty() }
        val effectiveAddress by lazy(LazyThreadSafetyMode.NONE) { profile?.fullAddress.orEmpty() }
        val effectivePostal by lazy(LazyThreadSafetyMode.NONE) { profile?.postalCode?.trim().orEmpty() }
        val effectiveCity by lazy(LazyThreadSafetyMode.NONE) { profile?.city?.trim().orEmpty() }
        val effectiveBirthDate by lazy(LazyThreadSafetyMode.NONE) { profile?.formattedBirthDate(locale).orEmpty() }
        val effectiveAge by lazy(LazyThreadSafetyMode.NONE) { profile?.computedAgeYears(cal)?.toString().orEmpty() }

        // Single-pass replacement guarantees inserted values (especially {CLIPBOARD}) are never re-expanded.
        return PLACEHOLDER_REGEX.replace(template) { match ->
            when (match.groupValues[1].uppercase(Locale.ROOT)) {
                "DATUM", "DATE" -> dateStr
                "ZEIT", "TIME" -> timeStr
                "WOCHE", "WEEK" -> weekStr
                "MONAT", "MONTH" -> monthStr
                "JAHR", "YEAR" -> yearStr
                "WOCHENTAG", "WEEKDAY" -> weekdayStr
                "ZWISCHENABLAGE", "CLIPBOARD" -> latestClipboardText.trim()
                "NAME" -> effectiveFullName
                "VORNAME", "FIRSTNAME" -> effectiveFirst
                "NACHNAME", "LASTNAME" -> effectiveLast
                "EMAIL" -> effectiveEmail
                "TELEFON", "PHONE" -> effectivePhone
                "ADRESSE", "ADDRESS" -> effectiveAddress
                "PLZ", "ZIP" -> effectivePostal
                "STADT", "ORT", "CITY" -> effectiveCity
                "GEBURTSDATUM", "BIRTHDATE" -> effectiveBirthDate
                "ALTER", "AGE" -> effectiveAge
                else -> match.value
            }
        }
    }
}
