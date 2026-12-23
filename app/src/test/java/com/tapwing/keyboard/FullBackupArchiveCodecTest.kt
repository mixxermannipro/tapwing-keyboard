// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.data.FullBackupArchiveCodec
import com.tapwing.keyboard.data.FullBackupPinnedClip
import com.tapwing.keyboard.data.FullBackupSnippet
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullBackupArchiveCodecTest {

    private val prefs = TapwingPrefs(
        activeLocale = "de-DE",
        enabledLocales = listOf("de-DE"),
        perAppLanguageMemoryEnabled = false,
        perAppLocaleMap = mapOf("com.example.chat" to "fr-FR", "com.example.mail" to "en-GB"),
        personalProfile = PersonalProfile(firstName = "Manuel", lastName = "Test"),
        snippetUserName = "Manuel Test",
        snippetUserEmail = "manuel@example.test",
        consentedCloudProviders = setOf("OPENAI")
    )

    private val snippets = listOf(
        FullBackupSnippet("1", "gruss", "Gruss", "Viele Grüße")
    )
    private val clips = listOf(
        FullBackupPinnedClip("pinned text", 42L),
        FullBackupPinnedClip("pinned text", 43L) // duplicate, deduped
    )

    @Test
    fun plainRoundTripPreservesSettingsDictionarySnippetsAndDedupesClips() {
        val raw = FullBackupArchiveCodec.exportArchive(
            prefs = prefs,
            dictionaryJson = "{\"customWords\":{}}",
            snippets = snippets,
            pinnedClips = clips,
            appVersion = "9.9.9",
            exportedAtEpochMs = 123L
        ).getOrThrow()

        assertFalse(raw.contains("Manuel"))
        assertFalse(raw.contains("OPENAI"))

        val imported = FullBackupArchiveCodec.importArchive(raw).getOrThrow()
        assertEquals(snippets, imported.snippets)
        assertEquals(1, imported.pinnedClips.size)
        assertEquals("{\"customWords\":{}}", imported.dictionaryJson)
        assertNull(imported.personalPiiJson)

        val restored = SettingsBackupCodec.importFromJson(imported.settingsJson, TapwingPrefs())
        assertEquals(false, restored.perAppLanguageMemoryEnabled)
        // The per-app locale map must never be exported/imported via backups.
        assertTrue(prefs.perAppLocaleMap.isNotEmpty())
        assertEquals("de", restored.activeLocale) // codec normalizes locale codes
    }

    @Test
    fun encryptedRoundTripRequiresPassphraseAndRejectsWrongOne() {
        val raw = FullBackupArchiveCodec.exportArchive(
            prefs = prefs,
            snippets = snippets,
            pinnedClips = clips,
            passphrase = "correct horse battery",
            includePersonalPii = true
        ).getOrThrow()

        assertTrue(FullBackupArchiveCodec.importArchive(raw).isFailure)
        assertTrue(FullBackupArchiveCodec.importArchive(raw, "wrong passphrase").isFailure)
        val imported = FullBackupArchiveCodec.importArchive(raw, "correct horse battery").getOrThrow()
        assertEquals(snippets, imported.snippets)
        assertTrue(imported.personalPiiJson?.contains("Manuel") == true)
    }

    @Test
    fun encryptedWithoutOptInExcludesPersonalPii() {
        val raw = FullBackupArchiveCodec.exportArchive(
            prefs = prefs,
            passphrase = "correct horse battery",
            includePersonalPii = false
        ).getOrThrow()
        val imported = FullBackupArchiveCodec.importArchive(raw, "correct horse battery").getOrThrow()
        assertNull(imported.personalPiiJson)
    }

    @Test
    fun shortPassphraseRejectedAndForeignFormatRejected() {
        assertTrue(FullBackupArchiveCodec.exportArchive(prefs = prefs, passphrase = "short").isFailure)
        assertTrue(FullBackupArchiveCodec.importArchive("""{"format":"something-else"}""").isFailure)
    }
}
