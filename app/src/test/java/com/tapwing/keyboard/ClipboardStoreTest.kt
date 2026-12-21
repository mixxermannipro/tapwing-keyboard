// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.clipboard

import com.tapwing.keyboard.data.ClipboardRetention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class ClipboardStoreTest {

    @Test
    fun copyingTheSameTextKeepsItsIdAndExactWhitespace() {
        var now = 50_000L
        val store = ClipboardStore(null) { now }
        store.addClip("  First line\nSecond line  ")
        val original = store.items.value.single()
        now++
        store.addClip(original.text)

        assertEquals("  First line\nSecond line  ", original.text)
        assertEquals(original.copy(timestampMs = now), store.items.value.single())
    }

    @Test
    fun sameImageAtAnotherPathKeepsPinAndOcrAcrossRestart() {
        val folder = kotlin.io.path.createTempDirectory("tapwing-clips").toFile()
        try {
            val history = File(folder, "history.json")
            val screenshot = File(folder, "screenshot.png").apply { writeText("same image bytes") }
            val copy = File(folder, "copied.png").apply { writeText("same image bytes") }
            val different = File(folder, "other.png").apply { writeText("different bytes") }
            val store = ClipboardStore(history)
            val original = requireNotNull(store.addImageClip(screenshot.path, ocrText = "Recognized"))
            store.togglePin(original.id, ClipboardRetention.NEVER, 100)

            val reloaded = ClipboardStore(history)
            assertEquals(original.id, reloaded.addImageClip(copy.path)?.id)
            reloaded.addImageClip(different.path)
            assertEquals(2, reloaded.items.value.size)
            assertEquals("Recognized", reloaded.items.value.first().ocrText)
            assertTrue(reloaded.items.value.first().pinned)
            assertTrue(screenshot.isFile)
            assertTrue(!copy.exists())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun rejectsSensitiveSecretsButStoresNormalTextUrlsAndMultiline() {
        val tempFile = File.createTempFile("tapwing_clip_test", ".json")
        tempFile.deleteOnExit()
        val store = ClipboardStore(storageFile = tempFile)
        val aizaKey = "AIza" + "x".repeat(35)
        val skKey = "sk-proj-" + "x".repeat(40)
        val skLive = "sk_live_" + "a".repeat(24)
        val ghpKey = "ghp_" + "A".repeat(36)
        val xoxbKey = "xoxb-1234567890-1234567890-abcdef"
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.signature12345"
        val card = "4111 1111 1111 1111"
        val iban = "DE89 3704 0044 0532 0130 00"
        val url = "https://example.com/path?q=1"
        val multiline = "Zeile 1\nZeile 2"

        store.addClip(aizaKey)
        store.addClip(skKey)
        store.addClip(skLive)
        store.addClip(ghpKey)
        store.addClip(xoxbKey)
        store.addClip(jwt)
        store.addClip(card)
        store.addClip(iban)
        store.addClip(url)
        store.addClip(multiline)
        store.addClip("A normal sentence")

        val texts = store.items.value.map { it.text }
        assertFalse(texts.contains(aizaKey))
        assertFalse(texts.contains(skKey))
        assertFalse(texts.contains(skLive))
        assertFalse(texts.contains(ghpKey))
        assertFalse(texts.contains(xoxbKey))
        assertFalse(texts.contains(jwt))
        assertFalse(texts.contains(card))
        assertFalse(texts.contains(iban))
        assertTrue(texts.contains(url))
        assertTrue(texts.contains(multiline))
        assertTrue(texts.contains("A normal sentence"))

        val reloaded = ClipboardStore(storageFile = tempFile)
        assertEquals(texts.toSet(), reloaded.items.value.map { it.text }.toSet())
    }

    @Test
    fun truncatesOversizedTextClipsAndCapsPinnedItems() {
        var now = 10_000L
        val store = ClipboardStore(storageFile = null, clockMs = { now })

        val huge = "a".repeat(ClipboardStore.MAX_CLIP_CHARS + 500)
        store.addClip(huge)
        assertEquals(ClipboardStore.MAX_CLIP_CHARS, store.items.value.single().text.length)

        store.clearAll()
        for (i in 1..(ClipboardStore.MAX_PINNED_ITEMS + 10)) {
            now += 10L
            store.addClip("pinned-$i", ClipboardRetention.DAYS_7, 100)
            val id = store.items.value.first { it.text == "pinned-$i" }.id
            store.togglePin(id, ClipboardRetention.DAYS_7, 100)
        }
        assertEquals(ClipboardStore.MAX_PINNED_ITEMS, store.items.value.count { it.pinned })
        assertTrue(store.items.value.any { it.text == "pinned-${ClipboardStore.MAX_PINNED_ITEMS + 10}" })
        assertTrue(store.items.value.none { it.text == "pinned-1" })
    }

    @Test
    fun sweepsOrphanImagesOnLoadAndEnforcesImageQuota() {
        val folder = kotlin.io.path.createTempDirectory("tapwing-quota").toFile()
        try {
            val history = File(folder, "tapwing_clipboard_history.json")
            val imagesDir = File(folder, ClipboardStore.IMAGES_DIR_NAME).apply { mkdirs() }
            var now = 1_000L
            val store = ClipboardStore(history, clockMs = { now })
            val active = File(imagesDir, "active.webp").apply { writeBytes(ByteArray(1024)) }
            val orphan = File(imagesDir, "orphan.webp").apply { writeBytes(ByteArray(1024)) }
            store.addImageClip(active.absolutePath, mimeType = "image/webp")
            assertTrue(active.isFile)
            assertTrue(orphan.isFile)

            // Reload triggers orphan sweep inside clipboard_images/
            ClipboardStore(history, clockMs = { now })
            assertTrue(active.isFile)
            assertFalse(orphan.exists())

            // Enforce 50 MB quota by adding 3 large unpinned files (20 MB each)
            val reload = ClipboardStore(history, clockMs = { now })
            val big1 = File(imagesDir, "big1.webp").apply {
                RandomAccessFile(this, "rw").use { it.setLength(20L * 1024L * 1024L) }
            }
            val big2 = File(imagesDir, "big2.webp").apply {
                RandomAccessFile(this, "rw").use { it.setLength(20L * 1024L * 1024L) }
            }
            val big3 = File(imagesDir, "big3.webp").apply {
                RandomAccessFile(this, "rw").use { it.setLength(20L * 1024L * 1024L) }
            }
            now += 100L
            reload.addImageClip(big1.absolutePath, mimeType = "image/webp", imageDigest = "d1")
            now += 100L
            reload.addImageClip(big2.absolutePath, mimeType = "image/webp", imageDigest = "d2")
            now += 100L
            reload.addImageClip(big3.absolutePath, mimeType = "image/webp", imageDigest = "d3")

            val totalBytes = reload.items.value.mapNotNull { it.imagePath }.sumOf { File(it).length() }
            assertTrue("Expected total <= 50 MB, got $totalBytes", totalBytes <= ClipboardStore.MAX_IMAGE_CACHE_BYTES)
            assertFalse(big1.exists())
            assertTrue(big3.isFile)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun enforcesMax100UnpinnedAndPreservesPinned() {
        var now = 1_000_000L
        val store = ClipboardStore(storageFile = null, clockMs = { now })

        store.addClip("PINNED_KEEP", ClipboardRetention.DAYS_7, maxUnpinnedItems = 100)
        val pinnedId = store.items.value.first().id
        store.togglePin(pinnedId, ClipboardRetention.DAYS_7, maxUnpinnedItems = 100)

        for (i in 1..120) {
            now += 10L
            store.addClip("clip-$i", ClipboardRetention.DAYS_7, maxUnpinnedItems = 100)
        }

        val items = store.items.value
        assertEquals(101, items.size)
        assertTrue(items.any { it.text == "PINNED_KEEP" && it.pinned })
        assertEquals(100, items.count { !it.pinned })
        assertTrue(items.any { it.text == "clip-120" })
        assertTrue(items.none { it.text == "clip-1" })
    }

    @Test
    fun prunesExpiredUnpinnedByRetentionDuration() {
        var now = 10_000L
        val store = ClipboardStore(storageFile = null, clockMs = { now })

        store.addClip("old-clip", ClipboardRetention.HOUR_1, maxUnpinnedItems = 100)
        now += ClipboardRetention.HOUR_1.durationMs + 5_000L
        store.addClip("fresh-clip", ClipboardRetention.HOUR_1, maxUnpinnedItems = 100)

        val items = store.items.value
        assertEquals(1, items.size)
        assertEquals("fresh-clip", items.first().text)
    }

    @Test
    fun storesImageClipsAndUpdatesOcrMetadata() {
        val store = ClipboardStore(storageFile = null, clockMs = { 50_000L })
        val clip = store.addImageClip(
            imagePath = "/tmp/fake_shot.webp",
            mimeType = "image/webp",
            displayLabel = "Screenshot_1.webp"
        )
        assertTrue(clip != null && clip.isImage)
        store.updateClipOcrText(clip!!.id, "Rechnung 42 EUR", ClipboardRetention.DAYS_7, 100)
        val stored = store.items.value.first()
        assertEquals("Rechnung 42 EUR", stored.ocrText)
    }

    @Test
    fun rejectsOtpsAndSecretsAcrossAddEditRestoreAndPreservesUnicodeOnTruncate() {
        val store = ClipboardStore(storageFile = null, clockMs = { 10_000L })
        store.addClip("482910")
        store.addClip("Dein Code ist 918273")
        store.addManualClip("1234 5678")
        assertTrue("OTPs must never persist in ClipboardStore", store.items.value.isEmpty())

        // Plain 4-digit year and 5-digit German postal code must still be allowed
        store.addClip("2026")
        store.addClip("10115")
        assertEquals(2, store.items.value.size)

        // Editing a clip to an OTP must be rejected
        val id = store.items.value.first().id
        assertTrue(!store.editClip(id, "654321"))

        // Truncating long emoji text must never leave lone UTF-16 surrogates
        val longEmoji = "😀".repeat(ClipboardStore.MAX_CLIP_CHARS)
        store.addClip(longEmoji)
        val saved = store.items.value.first { it.text.startsWith("😀") }.text
        assertTrue(saved.length <= ClipboardStore.MAX_CLIP_CHARS)
        assertTrue(!saved.last().isHighSurrogate())
    }

    @Test
    fun clearAllPreventsStaleAsyncSaveResurrection() {
        val tmp = java.io.File.createTempFile("tapwing_clip_race_", ".json")
        tmp.deleteOnExit()
        val store = ClipboardStore(storageFile = tmp, synchronousPersistence = false, clockMs = { 10_000L })
        store.addClip("first-clip")
        store.clearAll()
        Thread.sleep(950L)
        val reloaded = ClipboardStore(storageFile = tmp, synchronousPersistence = true, clockMs = { 11_000L })
        assertTrue("Cleared history must never resurrect after debounce", reloaded.items.value.isEmpty())
    }

    @Test
    fun restoreClipsDeduplicatesByContent() {
        val store = ClipboardStore(storageFile = null, clockMs = { 10_000L })
        store.addClip("Alpha")
        val deleted = store.deleteClip(store.items.value.first().id, ClipboardRetention.DAYS_7, 100)!!
        store.addClip("Alpha")
        store.restoreClips(listOf(deleted), ClipboardRetention.DAYS_7, 100)
        assertEquals(1, store.items.value.count { it.text == "Alpha" })
    }
}
