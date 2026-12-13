// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.PersonalProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NaturalShortcutsTest {

    private val berlinZone = ZoneId.of("Europe/Berlin")
    private val fixedInstantMillis = LocalDateTime.of(2026, 12, 13, 14, 35)
        .atZone(berlinZone)
        .toInstant()
        .toEpochMilli()

    @Test
    fun germanEverydayAndTimeShortcutsResolveWithoutSlash() {
        assertEquals(
            "Mit freundlichen Grüßen",
            NaturalShortcuts.resolve("mfg", "de", nowMillis = fixedInstantMillis, zoneId = berlinZone).firstOrNull()?.expansion
        )
        assertEquals(
            "Liebe Grüße",
            NaturalShortcuts.resolve("LG", "de-DE", nowMillis = fixedInstantMillis, zoneId = berlinZone).firstOrNull()?.expansion
        )
        assertEquals(
            "13.12.2026",
            NaturalShortcuts.resolve("datum", "de", nowMillis = fixedInstantMillis, zoneId = berlinZone).firstOrNull()?.expansion
        )
        assertEquals(
            "14:35",
            NaturalShortcuts.resolve("uhrzeit", "de", nowMillis = fixedInstantMillis, zoneId = berlinZone).firstOrNull()?.expansion
        )
        assertTrue(NaturalShortcuts.resolve("/mfg", "de").isEmpty())
    }

    @Test
    fun englishShortcutsAndProfileFieldsGateCleanlyWhenEmpty() {
        assertEquals(
            "On my way!",
            NaturalShortcuts.resolve("omw", "en", nowMillis = fixedInstantMillis, zoneId = berlinZone).firstOrNull()?.expansion
        )
        assertEquals(
            "2026-12-13",
            NaturalShortcuts.resolve("date", "en-US", nowMillis = fixedInstantMillis, zoneId = berlinZone).firstOrNull()?.expansion
        )

        // Blank profile never emits empty shortcut chips
        assertTrue(NaturalShortcuts.resolve("mail", "de", PersonalProfile()).isEmpty())
        assertTrue(NaturalShortcuts.resolve("tel", "de", PersonalProfile()).isEmpty())
        assertTrue(NaturalShortcuts.resolve("adr", "de", PersonalProfile()).isEmpty())

        val filled = PersonalProfile(
            firstName = "Max",
            lastName = "Muster",
            emails = listOf("max@example.org"),
            phones = listOf("+49 170 123456"),
            street = "Hauptstr. 1",
            postalCode = "10115",
            city = "Berlin"
        )
        assertEquals("max@example.org", NaturalShortcuts.resolve("mail", "de", filled).firstOrNull()?.expansion)
        assertEquals("+49 170 123456", NaturalShortcuts.resolve("tel", "de", filled).firstOrNull()?.expansion)
        assertEquals("Hauptstr. 1, 10115 Berlin", NaturalShortcuts.resolve("adr", "de", filled).firstOrNull()?.expansion)
        assertEquals("Max Muster", NaturalShortcuts.resolve("name", "en", filled).firstOrNull()?.expansion)
    }

    @Test
    fun suggestionEngineSurfacesNaturalShortcutsAsOneTapChipsAndRespectsPrivacyToggle() {
        val enabledChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Hallo mfg",
            locale = "de",
            includeMath = false,
            includeNaturalShortcuts = true
        )
        val chip = enabledChips.firstOrNull { it.isShortcut }
        assertEquals("Mit freundlichen Grüßen", chip?.text)
        assertFalse(chip?.isCorrection == true)
        assertEquals(3, chip?.replaceCharCount)

        // Private/incognito or disabled setting suppresses built-in natural shortcuts
        val disabledChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "Hallo mfg",
            locale = "de",
            includeMath = false,
            includeNaturalShortcuts = false
        )
        assertTrue(disabledChips.none { it.isShortcut })
    }
}
