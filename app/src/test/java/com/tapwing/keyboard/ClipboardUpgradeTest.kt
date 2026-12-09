// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.ClipboardClassifier
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.ClipboardPanelFilter
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.data.ClipboardRetention
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ime.ClipboardSessionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardUpgradeTest {

    @Test
    fun classifierDetectsUrlsEmailsPhonesAddressesCodesAndPlainText() {
        assertEquals(ClipboardCategory.URL, ClipboardClassifier.classify("https://vault.bitwarden.com/#/login"))
        assertEquals(ClipboardCategory.URL, ClipboardClassifier.classify("www.tapwing.de/docs"))
        assertEquals(ClipboardCategory.EMAIL, ClipboardClassifier.classify("max.mustermann@example.de"))
        assertEquals(ClipboardCategory.PHONE, ClipboardClassifier.classify("+49 170 1234567"))
        assertEquals(ClipboardCategory.PHONE, ClipboardClassifier.classify("030-9876543"))
        assertEquals(ClipboardCategory.ADDRESS, ClipboardClassifier.classify("Musterstraße 42, 10115 Berlin"))
        assertEquals(ClipboardCategory.ADDRESS, ClipboardClassifier.classify("742 Evergreen Terrace, 80331 München"))
        assertEquals(ClipboardCategory.CODE, ClipboardClassifier.classify("482910"))
        assertEquals(ClipboardCategory.CODE, ClipboardClassifier.classify("DHL-4829103"))
        assertEquals(ClipboardCategory.TEXT, ClipboardClassifier.classify("Wir treffen uns morgen um 14 Uhr zum Kaffee."))
        assertEquals(ClipboardCategory.IMAGE, ClipboardClassifier.classify("Screenshot", isImage = true))
    }

    @Test
    fun filterAndSearchSupportsSmartCategoriesAndOcrText() {
        val clips = listOf(
            ClipboardClip(id = "1", text = "https://github.com/tapwing", timestampMs = 5000L, pinned = true),
            ClipboardClip(id = "2", text = "Hauptstraße 12, 80331 München", timestampMs = 4000L),
            ClipboardClip(id = "3", text = "AB-99214", timestampMs = 3000L),
            ClipboardClip(id = "4", text = "Screenshot", timestampMs = 2000L, imagePath = "/tmp/shot.webp", ocrText = "Rechnungsnummer 2026-441"),
            ClipboardClip(id = "5", text = "Kurze Notiz für später", timestampMs = 1000L)
        )

        assertEquals(listOf("1"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.LINKS, "").map { it.id })
        assertEquals(listOf("2"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.CONTACTS_ADDRESS, "").map { it.id })
        assertEquals(listOf("3"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.CODES, "").map { it.id })
        assertEquals(listOf("4"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.IMAGES, "").map { it.id })
        assertEquals(listOf("1"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.PINNED, "").map { it.id })

        // Case-insensitive search matches image OCR text as well as regular text
        assertEquals(listOf("4"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.ALL, "rechnungsnummer").map { it.id })
        assertEquals(listOf("2"), ClipboardClassifier.filterAndSearch(clips, ClipboardPanelFilter.ALL, "münchen").map { it.id })
    }

    @Test
    fun maskedPreviewNeverLeaksRawSecretCharacters() {
        val pw = "SuperSecret!99#Vault"
        val maskedPw = ClipboardClassifier.maskSensitivePreview(pw, isVerificationCode = false)
        assertEquals("••••••••", maskedPw)
        assertFalse(maskedPw.contains("Super"))
        assertFalse(maskedPw.contains("99"))

        val otp = "839201"
        val maskedOtp = ClipboardClassifier.maskSensitivePreview(otp, isVerificationCode = true)
        assertEquals("••••••", maskedOtp)
        assertFalse(maskedOtp.contains("8"))
        assertFalse(maskedOtp.contains("1"))
    }

    @Test
    fun sensitiveAndOtpVolatileChipsStayMaskedAndWipeOnScreenOffOrExpiry() {
        val controller = ClipboardSessionController(
            normalChipLifetimeMs = 25_000L,
            sensitiveChipLifetimeMs = 45_000L,
            verificationCodeLifetimeMs = 90_000L
        )
        val prefs = TapwingPrefs(
            clipboardEnabled = true,
            clipboardSensitiveMaskedChip = true,
            incognitoMode = false
        )

        // Private editor blocks persistent history, but STILL allows volatile masked chip for Bitwarden/OTP
        assertFalse(controller.isAllowed(prefsLoaded = true, prefs = prefs, privateEditor = true))
        assertTrue(controller.isSensitiveChipAllowed(prefsLoaded = true, prefs = prefs))

        // Incognito disables both persistent history AND sensitive masked chips
        val incognitoPrefs = prefs.copy(incognitoMode = true)
        assertFalse(controller.isSensitiveChipAllowed(prefsLoaded = true, prefs = incognitoPrefs))

        // Sensitive password chip stays masked and survives normal key press until paste/expiry/wipe
        val sensitiveChip = controller.onClipboardText(
            text = "MyP@ssw0rd!2026",
            timestampMs = 1_000L,
            nowMs = 2_000L,
            isVerificationCode = false,
            isSensitive = true
        )
        assertNotNull(sensitiveChip)
        assertTrue(sensitiveChip!!.isProtected)
        assertEquals("••••••••", sensitiveChip.maskedPreview)

        controller.onKeyPressedDismissRegular()
        assertNotNull(controller.activeChip)

        // Expires strictly after 45s TTL
        assertFalse(controller.expireIfNeeded(45_999L))
        assertTrue(controller.expireIfNeeded(46_001L))
        assertNull(controller.activeChip)

        // Immediate volatile wipe on screen-off / incognito
        val otpChip = controller.onClipboardText(
            text = "482910",
            timestampMs = 50_000L,
            nowMs = 51_000L,
            isVerificationCode = true,
            isSensitive = false
        )
        assertNotNull(otpChip)
        assertEquals("••••••", otpChip!!.maskedPreview)
        controller.clearSensitiveVolatile()
        assertNull(controller.activeChip)
    }

    @Test
    fun clipboardStoreSupportsManualAddEditBatchActionsUndoAndPreservesUnpinTimestamp() {
        var now = 10_000L
        val store = ClipboardStore(storageFile = null, synchronousPersistence = true, clockMs = { now })

        // Manual add rejects sensitive secrets (IBAN / JWT / API key)
        assertNull(store.addManualClip("DE89370400440532013000"))
        val manual = store.addManualClip("Hallo Team, bis gleich!", pinned = true)
        assertNotNull(manual)
        assertTrue(manual!!.pinned)

        now = 20_000L
        store.addClip("https://tapwing.de")
        now = 30_000L
        store.addClip("Max Mustermann, Hauptstraße 5")
        val linkClip = store.items.value.first { it.text == "https://tapwing.de" }
        val addrClip = store.items.value.first { it.text.startsWith("Max Mustermann") }

        // Edit clip updates content and rejects sensitive replacements
        assertFalse(store.editClip(addrClip.id, "sk-1234567890abcdefghijklmnop"))
        now = 35_000L
        assertTrue(store.editClip(addrClip.id, "Max Mustermann, Hauptstraße 9"))
        assertTrue(store.items.value.any { it.id == addrClip.id && it.text == "Max Mustermann, Hauptstraße 9" })

        // Unpinning preserves original timestamp (does not forge a newer timestamp)
        val beforeUnpinTs = manual.timestampMs
        now = 80_000L
        store.togglePin(manual.id, ClipboardRetention.DAYS_7, 100)
        val unpinnedManual = store.items.value.first { it.id == manual.id }
        assertFalse(unpinnedManual.pinned)
        assertEquals(beforeUnpinTs, unpinnedManual.timestampMs)

        // Multi-select batch pin and batch delete + Undo restore
        store.setPinnedForClips(setOf(linkClip.id, addrClip.id), pinned = true, ClipboardRetention.DAYS_7, 100)
        assertTrue(store.items.value.first { it.id == linkClip.id }.pinned)
        assertTrue(store.items.value.first { it.id == addrClip.id }.pinned)

        val removed = store.deleteClips(setOf(linkClip.id, manual.id), ClipboardRetention.DAYS_7, 100)
        assertEquals(2, removed.size)
        assertFalse(store.items.value.any { it.id == linkClip.id || it.id == manual.id })

        store.restoreClips(removed, ClipboardRetention.DAYS_7, 100)
        assertTrue(store.items.value.any { it.id == linkClip.id })
        assertTrue(store.items.value.any { it.id == manual.id })
    }

    @Test
    fun defaultChipTtlIsSixtyMinutesAndEntityExtractionAndPlainPasteWork() {
        val defaultController = ClipboardSessionController()
        val chip = defaultController.onClipboardText(
            text = "Meeting Link: https://tapwing.de/call",
            timestampMs = 1_000L,
            nowMs = 1_000L,
            isVerificationCode = false,
            isSensitive = false
        )
        assertNotNull(chip)
        // Still alive after 30 minutes (Gboard 60-min TTL parity)
        assertFalse(defaultController.expireIfNeeded(1_000L + 30 * 60_000L))
        assertNotNull(defaultController.activeChip)
        // Expires after 60 minutes
        assertTrue(defaultController.expireIfNeeded(1_000L + 60 * 60_000L + 1L))
        assertNull(defaultController.activeChip)

        // Entity extraction pulls URL, Email, and Phone cleanly out of multi-sentence clips
        val entities = ClipboardClassifier.extractEntities(
            "Bitte melde dich bei team@tapwing.de oder unter +49 170 1234567 — Infos auf https://tapwing.de/docs"
        )
        assertTrue(entities.any { it.category == ClipboardCategory.URL && it.value == "https://tapwing.de/docs" })
        assertTrue(entities.any { it.category == ClipboardCategory.EMAIL && it.value == "team@tapwing.de" })
        assertTrue(entities.any { it.category == ClipboardCategory.PHONE && it.value.contains("170") })

        // Plain-text paste normalizes zero-width characters, NBSP, and excessive blank lines
        assertEquals(
            "Hallo Welt\n\nZeile 2",
            ClipboardClassifier.normalizePlainText("Hallo\u00A0\u200BWelt  \r\n\r\n\r\nZeile 2")
        )
    }
}
