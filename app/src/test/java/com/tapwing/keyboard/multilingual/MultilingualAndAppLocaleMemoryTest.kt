// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.multilingual

import com.tapwing.keyboard.data.AppLocaleMemory
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.SuggestionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultilingualAndAppLocaleMemoryTest {

    @Test
    fun englishEverydayAndTechWordsInGermanSentencesAreNotFalselyAutocorrected() {
        val mixedWords = listOf(
            "Update",
            "Meeting",
            "Review",
            "deployen",
            "deployt",
            "mergen",
            "committen",
            "bugfix",
            "workflow",
            "sprint",
            "feedback",
            "ticket",
            "deadline",
            "backup"
        )
        for (word in mixedWords) {
            assertNull(
                "Expected no German overwrite for '$word' in bilingual DE+EN mode",
                SuggestionEngine.autoCorrectionFor(
                    word = word,
                    locale = "de",
                    secondaryLocales = listOf("en"),
                    previousWord = "das"
                )
            )
        }
    }

    @Test
    fun perAppLanguageMemoryRestoresPerPackageAndEncodesSafely() {
        val enabledLocales = listOf("de", "en", "fr")
        var memory = emptyMap<String, String>()

        memory = AppLocaleMemory.recordLocaleForApp(
            existing = memory,
            packageName = "com.whatsapp",
            locale = "de",
            enabled = true,
            incognitoMode = false
        )
        memory = AppLocaleMemory.recordLocaleForApp(
            existing = memory,
            packageName = "com.Slack",
            locale = "en",
            enabled = true,
            incognitoMode = false
        )

        assertEquals(
            "de",
            AppLocaleMemory.resolveLocaleForApp(memory, "com.whatsapp", enabledLocales, enabled = true, incognitoMode = false)
        )
        assertEquals(
            "en",
            AppLocaleMemory.resolveLocaleForApp(memory, "com.Slack", enabledLocales, enabled = true, incognitoMode = false)
        )
        // Disabled locales are never restored.
        assertNull(
            AppLocaleMemory.resolveLocaleForApp(memory, "com.Slack", listOf("de"), enabled = true, incognitoMode = false)
        )

        val encoded = AppLocaleMemory.encode(memory)
        val decoded = AppLocaleMemory.decode(encoded)
        assertEquals(memory, decoded)

        // LRU cap keeps bounded storage.
        var big = emptyMap<String, String>()
        for (i in 1..(AppLocaleMemory.MAX_ENTRIES + 12)) {
            big = AppLocaleMemory.recordLocaleForApp(big, "com.app.$i", "de", enabled = true, incognitoMode = false)
        }
        assertEquals(AppLocaleMemory.MAX_ENTRIES, big.size)
        assertFalse(big.containsKey("com.app.1"))
        assertTrue(big.containsKey("com.app.${AppLocaleMemory.MAX_ENTRIES + 12}"))
    }

    @Test
    fun perAppLanguageMemoryIsStrictlyDisabledInIncognitoAndPrivateEditorsAndNeverCloudSynced() {
        val initial = mapOf("com.whatsapp" to "de")

        val afterIncognito = AppLocaleMemory.recordLocaleForApp(
            existing = initial,
            packageName = "com.secret.app",
            locale = "en",
            enabled = true,
            incognitoMode = true
        )
        assertEquals(initial, afterIncognito)
        assertNull(
            AppLocaleMemory.resolveLocaleForApp(
                existing = initial,
                packageName = "com.whatsapp",
                enabledLocales = listOf("de", "en"),
                enabled = true,
                incognitoMode = true
            )
        )

        val afterPrivateEditor = AppLocaleMemory.recordLocaleForApp(
            existing = initial,
            packageName = "com.bank.app",
            locale = "en",
            enabled = true,
            incognitoMode = false,
            privateEditor = true
        )
        assertEquals(initial, afterPrivateEditor)

        val afterDisabled = AppLocaleMemory.recordLocaleForApp(
            existing = initial,
            packageName = "com.other",
            locale = "en",
            enabled = false,
            incognitoMode = false
        )
        assertEquals(initial, afterDisabled)

        // Per-app package history never leaks into SettingsBackupCodec JSON exports.
        val exportedJson = SettingsBackupCodec.exportToJson(TapwingPrefs(perAppLocaleMap = initial))
        assertFalse(exportedJson.contains("com.whatsapp"))
    }
}
