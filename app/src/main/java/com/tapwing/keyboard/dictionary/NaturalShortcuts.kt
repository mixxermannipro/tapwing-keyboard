// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.PersonalProfile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class NaturalShortcutMatch(
    val trigger: String,
    val expansion: String
)

/**
 * Built-in everyday text shortcuts triggered naturally without a leading slash (e.g. "mfg", "datum", "omw").
 * Surfaced strictly as 1-tap suggestion chips (never auto-committed on Space).
 */
object NaturalShortcuts {

    private val GERMAN_STATIC: Map<String, String> = mapOf(
        "mfg" to "Mit freundlichen Grüßen",
        "lg" to "Liebe Grüße",
        "vg" to "Viele Grüße",
        "bg" to "Beste Grüße",
        "ggf" to "gegebenenfalls",
        "bzw" to "beziehungsweise"
    )

    private val ENGLISH_STATIC: Map<String, String> = mapOf(
        "omw" to "On my way!",
        "brb" to "Be right back",
        "ty" to "Thank you!",
        "tysm" to "Thank you so much!",
        "fyi" to "For your information"
    )

    private val DE_DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN)
    private val ISO_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun resolve(
        token: String,
        locale: String,
        profile: PersonalProfile = PersonalProfile(),
        userName: String = "",
        userEmail: String = "",
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<NaturalShortcutMatch> {
        val key = token.trim().lowercase(Locale.ROOT)
        if (key.length < 2 || key.startsWith("/")) return emptyList()

        val isGerman = KeyboardLocales.baseLang(locale) == "de"
        val zoned by lazy { Instant.ofEpochMilli(nowMillis).atZone(zoneId) }

        val expansion: String? = when (key) {
            "mail" -> profile.primaryEmail.ifBlank { userEmail }.trim()
            "tel" -> profile.primaryPhone.trim()
            "adr" -> if (isGerman) profile.fullAddress.trim() else null
            "addr" -> if (!isGerman) profile.fullAddress.trim() else null
            "name" -> profile.fullName.ifBlank { userName }.trim()
            "datum" -> if (isGerman) DE_DATE_FMT.format(zoned) else null
            "uhrzeit" -> if (isGerman) TIME_FMT.format(zoned) else null
            "date" -> if (!isGerman) ISO_DATE_FMT.format(zoned) else null
            "time" -> if (!isGerman) TIME_FMT.format(zoned) else null
            else -> if (isGerman) {
                GERMAN_STATIC[key] ?: ENGLISH_STATIC[key]
            } else {
                ENGLISH_STATIC[key]
            }
        }

        val clean = expansion?.trim().orEmpty()
        if (clean.isEmpty()) return emptyList()
        return listOf(NaturalShortcutMatch(trigger = key, expansion = clean))
    }
}
