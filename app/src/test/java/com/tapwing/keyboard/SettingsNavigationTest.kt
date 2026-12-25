// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationTest {

    @Test
    fun everyDetailRouteBelongsToExactlyOneGboardSection() {
        val routes = SettingsSection.entries.flatMap { it.routes }
        val expected = SettingsRoute.entries.filterNot { it == SettingsRoute.HOME }.toSet()
        assertEquals(expected, routes.toSet())
        assertEquals(routes.size, routes.distinct().size)
        assertNull(SettingsSection.forRoute(SettingsRoute.HOME))
        assertEquals(SettingsSection.BASICS, SettingsSection.forRoute(SettingsRoute.LANGUAGES))
        assertEquals(SettingsSection.BASICS, SettingsSection.forRoute(SettingsRoute.PREFERENCES))
        assertEquals(SettingsSection.BASICS, SettingsSection.forRoute(SettingsRoute.APPEARANCE))
        assertEquals(SettingsSection.TYPING, SettingsSection.forRoute(SettingsRoute.CORRECTIONS))
        assertEquals(SettingsSection.TYPING, SettingsSection.forRoute(SettingsRoute.GLIDE_TYPING))
        assertEquals(SettingsSection.TYPING, SettingsSection.forRoute(SettingsRoute.VOICE))
        assertEquals(SettingsSection.TYPING, SettingsSection.forRoute(SettingsRoute.DICTIONARY))
        assertEquals(SettingsSection.CONTENT, SettingsSection.forRoute(SettingsRoute.AUTOFILL))
    }

    @Test
    fun beginnerHomeShowsThreeCalmPrimarySectionsWhileSearchFindsAdvancedRoutes() {
        assertEquals(3, SettingsSection.primarySections.size)
        assertEquals(2, SettingsSection.moreSections.size)
        assertEquals(
            listOf(SettingsSection.BASICS, SettingsSection.TYPING, SettingsSection.CONTENT),
            SettingsSection.primarySections
        )
        assertEquals(
            listOf(SettingsSection.SMART_AI, SettingsSection.SYSTEM),
            SettingsSection.moreSections
        )
        val labels: (SettingsRoute) -> String = { it.name.lowercase().replace('_', ' ') }
        assertTrue(SettingsRoute.PRIVACY in SettingsCatalog.search("datenschutz", labels))
        assertTrue(SettingsRoute.PRIVACY in SettingsCatalog.search("backup", labels))
        assertTrue(SettingsRoute.WRITING_TOOLS in SettingsCatalog.search("assistent", labels))
    }

    @Test
    fun topLevelSectionsFollowGboardFamiliarOrder() {
        val ordered = SettingsCatalog.allRoutes
        assertEquals(
            listOf(
                SettingsRoute.LANGUAGES,
                SettingsRoute.PREFERENCES,
                SettingsRoute.APPEARANCE,
                SettingsRoute.CORRECTIONS,
                SettingsRoute.GLIDE_TYPING,
                SettingsRoute.VOICE,
                SettingsRoute.DICTIONARY
            ),
            ordered.take(7)
        )
    }

    @Test
    fun bilingualMultiTokenSearchFindsSubSettingsAccurately() {
        val labels: (SettingsRoute) -> String = { it.name.lowercase().replace('_', ' ') }

        // Blank query returns full catalog
        assertEquals(SettingsCatalog.allRoutes, SettingsCatalog.search("   ", labels))

        // German & English sub-setting keyword queries
        assertTrue(SettingsRoute.PREFERENCES in SettingsCatalog.search("haptik", labels))
        assertTrue(SettingsRoute.PREFERENCES in SettingsCatalog.search("keyboard height", labels))
        assertTrue(SettingsRoute.APPEARANCE in SettingsCatalog.search("amoled dark", labels))
        assertTrue(SettingsRoute.APPEARANCE in SettingsCatalog.search("glass mode", labels))
        assertTrue(SettingsRoute.PRIVACY in SettingsCatalog.search("privacy", labels))
        assertTrue(SettingsRoute.LICENSES in SettingsCatalog.search("licenses", labels))
        assertTrue(SettingsRoute.GLIDE_TYPING in SettingsCatalog.search("cursor trackpad", labels))
        assertTrue(SettingsRoute.GLIDE_TYPING in SettingsCatalog.search("leertaste", labels))
        assertTrue(SettingsRoute.VOICE in SettingsCatalog.search("whisper offline", labels))
        assertTrue(SettingsRoute.AUTOFILL in SettingsCatalog.search("bitwarden", labels))
        assertTrue(SettingsRoute.CLIPBOARD in SettingsCatalog.search("screenshot ocr", labels))
        assertTrue(SettingsRoute.WRITING_TOOLS in SettingsCatalog.search("proofread", labels))

        // Unmatched query returns empty
        assertTrue(SettingsCatalog.search("zzznonexistentfeature", labels).isEmpty())
    }

    @Test
    fun expressiveItemShapeUsesOuterRadiusOnEdgesAndInnerBetweenItems() {
        val single = expressiveItemShape(index = 0, count = 1)
        assertEquals(single.topStart, single.bottomEnd)

        val first = expressiveItemShape(index = 0, count = 3)
        val middle = expressiveItemShape(index = 1, count = 3)
        val last = expressiveItemShape(index = 2, count = 3)

        assertEquals(first.topStart, last.bottomStart)
        assertEquals(first.bottomStart, middle.topStart)
        assertEquals(middle.bottomEnd, last.topEnd)
    }

    @Test
    fun searchFindsSnippetsUmlautNumberRowAndOllama() {
        val labels: (SettingsRoute) -> String = { it.name.lowercase().replace('_', ' ') }
        assertTrue(SettingsRoute.DICTIONARY in SettingsCatalog.search("snippets", labels))
        assertTrue(SettingsRoute.LANGUAGES in SettingsCatalog.search("umlaut", labels))
        assertTrue(SettingsRoute.PREFERENCES in SettingsCatalog.search("zahlenreihe", labels))
        assertTrue(SettingsRoute.WRITING_TOOLS in SettingsCatalog.search("ollama", labels))
        assertTrue(SettingsRoute.PRIVACY in SettingsCatalog.search("backup", labels))
    }

    @Test
    fun settingsBackupRoundTripRestoresPrefsWithoutSecrets() {
        val original = com.tapwing.keyboard.data.TapwingPrefs(
            activeLocale = "fr",
            enabledLocales = listOf("fr", "en"),
            showNumberRow = false,
            keyboardScalePercent = 112,
            highContrastKeys = true,
            themeMode = com.tapwing.keyboard.data.ThemeMode.COBALT,
            consentedCloudProviders = setOf("OPENROUTER_API")
        )
        val json = com.tapwing.keyboard.data.SettingsBackupCodec.exportToJson(original)
        assertTrue(
            "Export must never contain API keys or cloud consents",
            !json.contains("consentedCloudProviders") && !json.contains("OPENROUTER_API") && !json.contains("apiKey")
        )

        val restored = com.tapwing.keyboard.data.SettingsBackupCodec.importFromJson(json)
        assertEquals("fr", restored.activeLocale)
        assertEquals(listOf("fr", "en"), restored.enabledLocales)
        assertEquals(false, restored.showNumberRow)
        assertEquals(112, restored.keyboardScalePercent)
        assertEquals(true, restored.highContrastKeys)
        assertEquals(com.tapwing.keyboard.data.ThemeMode.COBALT, restored.themeMode)
        assertTrue("Restored prefs must not silently re-enable cloud consents", restored.consentedCloudProviders.isEmpty())
    }

    @Test
    fun settingsBelow600dpStaySinglePane() {
        // Fake window widths below the Material 3 medium breakpoint.
        listOf(0, 320, 411, 599).forEach { widthDp ->
            assertEquals(SettingsWindowSizeClass.COMPACT, settingsWindowSizeClassForWidthDp(widthDp))
            assertEquals(false, isTwoPaneSettingsLayout(widthDp))
        }
    }

    @Test
    fun settingsAt600dpAndAboveUseTwoPane() {
        // Fake window widths from sw >= 600dp (medium) upwards.
        listOf(600, 839).forEach { widthDp ->
            assertEquals(SettingsWindowSizeClass.MEDIUM, settingsWindowSizeClassForWidthDp(widthDp))
            assertEquals(true, isTwoPaneSettingsLayout(widthDp))
        }
        listOf(840, 1280).forEach { widthDp ->
            assertEquals(SettingsWindowSizeClass.EXPANDED, settingsWindowSizeClassForWidthDp(widthDp))
            assertEquals(true, isTwoPaneSettingsLayout(widthDp))
        }
    }

    @Test
    fun defaultActiveLocaleFollowsSupportedSystemLanguage() {
        assertEquals("fr", com.tapwing.keyboard.data.defaultActiveLocale("fr"))
        assertEquals("es", com.tapwing.keyboard.data.defaultActiveLocale("es"))
        assertEquals("de", com.tapwing.keyboard.data.defaultActiveLocale("de"))
        assertEquals("en", com.tapwing.keyboard.data.defaultActiveLocale("ja"))
    }
}
