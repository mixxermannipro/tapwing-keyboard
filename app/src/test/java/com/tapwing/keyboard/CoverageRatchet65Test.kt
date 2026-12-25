// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.clipboard.ClipboardCategory
import com.tapwing.keyboard.clipboard.ClipboardClassifier
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.ClipboardPanelFilter
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.data.ClipboardRetention
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.AutoCorrectAndGrammarRules
import com.tapwing.keyboard.dictionary.BavarianVocabulary
import com.tapwing.keyboard.dictionary.BundledDictionaryLoader
import com.tapwing.keyboard.dictionary.CandidateRanker
import com.tapwing.keyboard.dictionary.CustomDictionaryParser
import com.tapwing.keyboard.dictionary.DictionaryIndex
import com.tapwing.keyboard.dictionary.DictionaryPersistenceCodec
import com.tapwing.keyboard.dictionary.DictionaryPersistenceState
import com.tapwing.keyboard.dictionary.InlineMathEvaluator
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.NaturalShortcuts
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.dictionary.PackInstallState
import com.tapwing.keyboard.dictionary.ProfileLearningStore
import com.tapwing.keyboard.dictionary.SnippetPlaceholderResolver
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.dictionary.SwipeGestureDecoder
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.dictionary.TextSnippet
import com.tapwing.keyboard.dictionary.trimOuterMap
import com.tapwing.keyboard.dictionary.trimSubMap
import com.tapwing.keyboard.emoji.EmojiCatalog
import com.tapwing.keyboard.emoji.StickerCatalog
import com.tapwing.keyboard.undo.UndoAnchor
import com.tapwing.keyboard.undo.UndoManager
import com.tapwing.keyboard.undo.UndoReason
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Date
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM boundary and edge-case tests targeting the lowest-coverage classes in
 * `dictionary`, `clipboard`, `undo`, and `emoji` for the Issue #372 Kover ratchet (60% -> 65%).
 */
class CoverageRatchet65Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // -------------------------------------------------------------------------
    // undo/UndoManager.kt
    // -------------------------------------------------------------------------

    @Test
    fun undoManager_overflowsBothStacksAndAttachesRawTranscript() {
        val manager = UndoManager(maxHistory = 2)

        assertFalse(manager.attachRawTranscript("ignored on empty"))
        assertFalse(manager.attachRawTranscript("   "))
        assertNull(manager.popUndo())
        assertNull(manager.popRedo())

        val anchor1 = UndoAnchor(before = "a", selected = "", after = "b", offset = 1)
        manager.record("a", "b", UndoReason.VOICE_INSERT, "v1", timestampMs = 1L, anchor = anchor1)
        assertTrue(manager.attachRawTranscript("raw one"))
        assertTrue(manager.attachRawTranscript("raw one")) // idempotent
        assertEquals("raw one", manager.activeBanner()?.rawTranscript)

        // Attach when banner was dismissed updates the stack top without resurrecting banner
        manager.dismissBanner()
        assertNull(manager.activeBanner())
        assertTrue(manager.attachRawTranscript("raw one updated"))
        assertNull(manager.activeBanner())

        // Unrelated typing while no banner active is a no-op
        manager.notifyUnrelatedTyping()

        // Overflow undo history (maxHistory = 2)
        manager.record("b", "c", UndoReason.AUTOCORRECT, "v2", timestampMs = 2L)
        manager.record("c", "d", UndoReason.INSERT, "v3", timestampMs = 3L)
        assertNull(manager.matchingUndo(UndoAnchor("", "", "", null)))

        val popped1 = manager.popUndo()
        assertEquals("d", popped1?.afterText)
        val popped2 = manager.popUndo()
        assertEquals("c", popped2?.afterText)
        assertFalse(manager.canUndo())
        assertTrue(manager.canRedo())

        // Redo back and exceed maxHistory on stack
        val redone1 = manager.popRedo()
        assertEquals("c", redone1?.afterText)
        assertTrue(manager.canUndo())
        val redone2 = manager.popRedo()
        assertEquals("d", redone2?.afterText)
        assertFalse(manager.canRedo())

        // Trigger redoStack eviction branch when popping with smaller maxHistory
        val small = UndoManager(maxHistory = 1)
        small.record("x", "y", UndoReason.INSERT, "1")
        assertNotNull(small.popUndo())
        small.record("y", "z", UndoReason.INSERT, "2")
        assertNotNull(small.popUndo())
        assertTrue(small.canRedo())
        small.clear()
        assertFalse(small.canUndo())
        assertFalse(small.canRedo())
    }

    // -------------------------------------------------------------------------
    // clipboard/ClipboardClassifier.kt
    // -------------------------------------------------------------------------

    @Test
    fun clipboardClassifier_coversFiltersAgeMaskingAndPhoneEntityExtraction() {
        val emailClip = ClipboardClip("1", "alice@example.org", 10L)
        val phoneClip = ClipboardClip("2", "+49 170 1234567", 10L)
        val addrClip = ClipboardClip("3", "Musterstraße 12, 80331 München", 10L)
        val imgClip = ClipboardClip("4", "Screenshot", 10L, imagePath = "/tmp/fake.webp")

        assertTrue(ClipboardClassifier.matchesFilter(emailClip, ClipboardPanelFilter.CONTACTS_ADDRESS))
        assertTrue(ClipboardClassifier.matchesFilter(phoneClip, ClipboardPanelFilter.CONTACTS_ADDRESS))
        assertTrue(ClipboardClassifier.matchesFilter(addrClip, ClipboardPanelFilter.CONTACTS_ADDRESS))
        assertFalse(ClipboardClassifier.matchesFilter(imgClip, ClipboardPanelFilter.CONTACTS_ADDRESS))
        assertFalse(ClipboardClassifier.matchesFilter(imgClip, ClipboardPanelFilter.LINKS))
        assertFalse(ClipboardClassifier.matchesFilter(imgClip, ClipboardPanelFilter.CODES))
        assertFalse(ClipboardClassifier.matchesFilter(imgClip, ClipboardPanelFilter.TEXT))
        assertTrue(ClipboardClassifier.matchesFilter(imgClip, ClipboardPanelFilter.IMAGES))

        assertEquals("••••", ClipboardClassifier.maskSensitivePreview("123", isVerificationCode = true))
        assertEquals("••••••••", ClipboardClassifier.maskSensitivePreview("1234567890", isVerificationCode = true))
        assertEquals("••••••••", ClipboardClassifier.maskSensitivePreview("supersecretpassword", isVerificationCode = false))

        assertEquals("", ClipboardClassifier.formatCompactAge(0L, 10_000L, german = true))
        assertEquals("Jetzt", ClipboardClassifier.formatCompactAge(10_000L, 15_000L, german = true))
        assertEquals("Now", ClipboardClassifier.formatCompactAge(10_000L, 15_000L, german = false))
        assertEquals("5m", ClipboardClassifier.formatCompactAge(0L.coerceAtLeast(1_000L), 301_000L, german = false))
        assertEquals("2h", ClipboardClassifier.formatCompactAge(1_000L, 7_201_000L, german = true))
        assertEquals("3d", ClipboardClassifier.formatCompactAge(1_000L, 259_201_000L, german = false))

        val block = "Kontakt: max@example.de\nWeb: https://tapwing.org.\nTel: +49 170 5556677\nDein Verifizierungscode ist 482910"
        val entities = ClipboardClassifier.extractEntities(block, maxEntities = 4)
        assertTrue(entities.any { it.category == ClipboardCategory.EMAIL })
        assertTrue(entities.any { it.category == ClipboardCategory.URL && it.value == "https://tapwing.org" })
        assertTrue(entities.any { it.category == ClipboardCategory.CODE && it.value == "482910" })
        val phoneBlock = "Erreichbar unter +49 170 5556677 oder im Büro"
        val phoneEntities = ClipboardClassifier.extractEntities(phoneBlock, maxEntities = 3)
        assertTrue(phoneEntities.any { it.category == ClipboardCategory.PHONE })
    }

    // -------------------------------------------------------------------------
    // clipboard/ClipboardStore.kt
    // -------------------------------------------------------------------------

    @Test
    fun clipboardStore_coversEditingMergeSoftDeleteRestoreFlushAndQuota() {
        var now = 1_000_000L
        val dir = tempFolder.newFolder("clip_store")
        val file = File(dir, "clipboard.json")
        val store = ClipboardStore(storageFile = file, synchronousPersistence = true, clockMs = { now })

        // Edit merge branch: editing clip1 to match clip2 merges pinned state
        store.addManualClip("alpha", pinned = true)
        now += 100
        store.addManualClip("beta", pinned = false)
        val betaId = store.items.value.first { it.text == "beta" }.id
        now += 100
        assertTrue(store.editClip(betaId, "alpha"))
        assertEquals(1, store.items.value.size)
        assertTrue(store.items.value.first().pinned)

        // Truncate fallback with high surrogate at maxChars boundary
        val emojiLead = "\uD83D\uDE00".repeat(3000)
        store.addClip(emojiLead)
        assertTrue(store.items.value.first().text.length <= 5000)

        // Image clip soft-delete, restore, and commitPendingDeletions
        val imgFile1 = File(dir, "img1.webp").apply { writeBytes(ByteArray(128) { 1 }) }
        val imgFile2 = File(dir, "img2.webp").apply { writeBytes(ByteArray(128) { 2 }) }
        val clip1 = store.addImageClip(imgFile1.absolutePath, displayLabel = "Shot 1")!!
        now += 10
        val clip2 = store.addImageClip(imgFile2.absolutePath, displayLabel = "Shot 2")!!

        // deleteClip queues image deletion without removing immediately
        val deleted1 = store.deleteClip(clip1.id, ClipboardRetention.DAYS_7, 100)
        assertNotNull(deleted1)
        assertTrue(imgFile1.exists())

        // Restoring cancels pending deletion
        store.restoreClips(listOf(clip1), ClipboardRetention.DAYS_7, 100)
        assertTrue(store.items.value.any { it.id == clip1.id })

        // deleteClips + clearUnpinned + prune flush pending image deletions
        store.deleteClips(setOf(clip1.id), ClipboardRetention.DAYS_7, 100)
        val removedUnpinned = store.clearUnpinned(ClipboardRetention.DAYS_7, 100)
        assertTrue(removedUnpinned.any { it.id == clip2.id })
        assertFalse(imgFile1.exists()) // flushed by clearUnpinned
        assertTrue(imgFile2.exists())  // still pending

        store.restoreClips(removedUnpinned, ClipboardRetention.DAYS_7, 100)
        assertTrue(store.items.value.any { it.id == clip2.id })
        store.deleteClip(clip2.id, ClipboardRetention.DAYS_7, 100)
        store.commitPendingDeletions()
        assertFalse(imgFile2.exists())

        // Clear remaining unpinned text clip, then clearUnpinned on empty/pinned-only store returns emptyList
        assertFalse(store.clearUnpinned(ClipboardRetention.DAYS_7, 100).isEmpty())
        assertTrue(store.clearUnpinned(ClipboardRetention.DAYS_7, 100).isEmpty())

        // prune & syncIfClearedExternally
        store.prune(ClipboardRetention.DAYS_7, 100)
        assertFalse(store.syncIfClearedExternally())

        // Async persistence + flush()
        val asyncFile = File(dir, "async_clip.json")
        val asyncStore = ClipboardStore(storageFile = asyncFile, synchronousPersistence = false, clockMs = { now })
        asyncStore.flush() // dirty == false branch
        asyncStore.addClip("hello async clip")
        asyncStore.flush()
        assertTrue(asyncFile.isFile)
        asyncStore.addClip("second async clip")
        Thread.sleep(1_100L) // allow 800 ms scheduled debounced flush to run
        val reloadedAsync = ClipboardStore(storageFile = asyncFile, synchronousPersistence = true)
        assertTrue(reloadedAsync.items.value.any { it.text == "second async clip" })

        // Legacy plaintext file with blocked OTP triggers migration cleanup
        val migFile = File(dir, "mig_clip.json")
        val migImg = File(dir, "mig.webp").apply { writeBytes(ByteArray(64) { 3 }) }
        val legacyArr = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "otp1")
                put("text", "123456")
                put("ts", now)
                put("pinned", false)
            })
            put(JSONObject().apply {
                put("id", "ok1")
                put("text", "keep me")
                put("ts", now)
                put("pinned", false)
            })
            put(JSONObject().apply {
                put("id", "im1")
                put("text", "img")
                put("ts", now)
                put("pinned", false)
                put("imagePath", migImg.absolutePath)
            })
            put(JSONObject().apply {
                put("id", "im2")
                put("text", "img dup")
                put("ts", now + 5)
                put("pinned", false)
                put("imagePath", migImg.absolutePath)
            })
        }
        migFile.writeText(legacyArr.toString(), StandardCharsets.UTF_8)
        val migrated = ClipboardStore(storageFile = migFile, synchronousPersistence = true)
        assertEquals(2, migrated.items.value.size)
        assertTrue(migrated.items.value.none { it.text == "123456" })
    }

    @Test
    fun clipboardStore_evictsOldestPinnedImagesWhenOverQuota() {
        val dir = tempFolder.newFolder("clip_quota")
        val file = File(dir, "clipboard.json")
        val big1 = File(dir, "big1.webp")
        val big2 = File(dir, "big2.webp")
        val big3 = File(dir, "big3.webp")
        java.io.RandomAccessFile(big1, "rw").use { it.setLength(20L * 1024L * 1024L) }
        java.io.RandomAccessFile(big2, "rw").use { it.setLength(20L * 1024L * 1024L) }
        java.io.RandomAccessFile(big3, "rw").use { it.setLength(20L * 1024L * 1024L) }

        val arr = JSONArray().apply {
            listOf(
                Triple("p1", big1, 10_000L),
                Triple("p2", big2, 10_100L),
                Triple("p3", big3, 10_200L)
            ).forEach { (id, f, ts) ->
                put(JSONObject().apply {
                    put("id", id)
                    put("text", id)
                    put("ts", ts)
                    put("pinned", true)
                    put("imagePath", f.absolutePath)
                    put("imageDigest", "digest_$id")
                })
            }
        }
        file.writeText(arr.toString(), StandardCharsets.UTF_8)
        val store = ClipboardStore(storageFile = file, synchronousPersistence = true, clockMs = { 10_300L })

        // Total 60 MB > 50 MB quota across pinned images -> oldest pinned image (p1) must be evicted
        assertFalse(store.items.value.any { it.id == "p1" })
        assertTrue(store.items.value.any { it.id == "p2" })
        assertTrue(store.items.value.any { it.id == "p3" })
        assertFalse(big1.exists())
    }

    // -------------------------------------------------------------------------
    // dictionary/ProfileLearningStore.kt
    // -------------------------------------------------------------------------

    @Test
    fun profileLearningStore_coversEvictionAllFieldTypesAndJsonRoundTrip() {
        val smallSub = linkedMapOf("a" to 5, "b" to 1, "c" to 3)
        trimSubMap(smallSub, 2)
        assertFalse(smallSub.containsKey("b"))
        trimSubMap(smallSub, 5) // no-op when size <= maxSize

        val nestedOuter = linkedMapOf(
            "low" to linkedMapOf("x" to 1),
            "high" to linkedMapOf("y" to 10)
        )
        trimOuterMap(nestedOuter, 1)
        assertFalse(nestedOuter.containsKey("low"))

        val deepOuter = linkedMapOf(
            "pkg1" to linkedMapOf("hi" to linkedMapOf("a" to 1)),
            "pkg2" to linkedMapOf("hi" to linkedMapOf("b" to 9))
        )
        trimOuterMap(deepOuter, 1)
        assertFalse(deepOuter.containsKey("pkg1"))

        val stringOuter = linkedMapOf("first" to "v1", "second" to "v2")
        trimOuterMap(stringOuter, 1)
        assertEquals(setOf("second"), stringOuter.keys)

        val store = ProfileLearningStore(maxValuesPerType = 2, maxAppProfiles = 2)
        assertFalse(store.clear())
        assertFalse(store.recordLearnedValue(SmartFieldType.NONE, "anything", "pkg"))
        assertFalse(store.recordLearnedValue(SmartFieldType.EMAIL, "not-an-email", "pkg"))
        assertFalse(store.recordSelection(SmartFieldType.NONE, "val", "pkg"))
        assertFalse(store.recordSelection(SmartFieldType.EMAIL, "   ", "pkg"))
        assertFalse(store.recordSelection(SmartFieldType.EMAIL, "a@b.de", null))

        // Full name learning also extracts first/last name parts and tracks app choice
        assertTrue(store.recordLearnedValue(SmartFieldType.FULL_NAME, "Anna Schmidt", "com.mail.one"))
        assertTrue(store.recordLearnedValue(SmartFieldType.FULL_NAME, "Anna Schmidt", "com.mail.two"))
        assertTrue(store.recordSelection(SmartFieldType.EMAIL, "work@example.org", "com.mail.three"))

        val profile = PersonalProfile(
            firstName = "Max",
            lastName = "Mustermann",
            emails = listOf("max@example.org"),
            phones = listOf("+49 170 9876543"),
            street = "Hauptstraße 5",
            postalCode = "80331",
            city = "München",
            country = "Deutschland",
            birthDate = "1990-05-15",
            company = "Tapwing GmbH",
            website = "https://tapwing.org"
        )

        assertTrue(store.suggestValues(SmartFieldType.NONE, profile, "de-DE", "", null, 3).isEmpty())
        assertTrue(store.suggestValues(SmartFieldType.FIRST_NAME, profile, "de-DE", "", null, 0).isEmpty())
        assertTrue(store.suggestValues(SmartFieldType.FIRST_NAME, profile, "de-DE", "", null, 5).contains("Max"))
        assertTrue(store.suggestValues(SmartFieldType.LAST_NAME, profile, "de-DE", "", null, 5).contains("Mustermann"))
        assertTrue(store.suggestValues(SmartFieldType.FULL_NAME, profile, "de-DE", "", null, 5).contains("Max Mustermann"))
        assertEquals(
            "work@example.org",
            store.suggestValues(SmartFieldType.EMAIL, profile, "de-DE", "", "com.mail.three", 5).first()
        )
        assertTrue(store.suggestValues(SmartFieldType.PHONE, profile, "de-DE", "9876", null, 5).isNotEmpty())
        assertTrue(store.suggestValues(SmartFieldType.PHONE, profile, "de-DE", "+49 170 9876543", null, 5).isEmpty())
        assertTrue(store.suggestValues(SmartFieldType.STREET_ADDRESS, profile, "de-DE", "", null, 5).isNotEmpty())
        assertEquals(listOf("80331"), store.suggestValues(SmartFieldType.POSTAL_CODE, profile, "de-DE", "", null, 5))
        assertEquals(listOf("München"), store.suggestValues(SmartFieldType.CITY, profile, "de-DE", "", null, 5))
        assertEquals(listOf("Deutschland"), store.suggestValues(SmartFieldType.COUNTRY, profile, "de-DE", "", null, 5))
        assertTrue(store.suggestValues(SmartFieldType.BIRTHDATE, profile, "de-DE", "", null, 5).isNotEmpty())
        assertTrue(store.suggestValues(SmartFieldType.AGE, profile, "de-DE", "", null, 5).isNotEmpty())
        assertEquals(listOf("Tapwing GmbH"), store.suggestValues(SmartFieldType.COMPANY, profile, "de-DE", "", null, 5))
        assertEquals(listOf("https://tapwing.org"), store.suggestValues(SmartFieldType.WEBSITE, profile, "de-DE", "", null, 5))

        // Prefix filter matching
        assertTrue(store.suggestValues(SmartFieldType.CITY, profile, "de-DE", "Mün", null, 5).contains("München"))
        assertTrue(store.suggestValues(SmartFieldType.CITY, profile, "de-DE", "Ber", null, 5).isEmpty())

        // JSON write/read round-trip including unknown enum key resilience
        val root = JSONObject()
        store.writeToJson(root)
        root.getJSONObject("learnedProfileFields").put("UNKNOWN_FUTURE_FIELD", JSONObject().put("x", 1))
        val reloaded = ProfileLearningStore()
        reloaded.readFromJson(root)
        val listed = reloaded.listLearnedValues()
        assertTrue(listed.containsKey(SmartFieldType.FULL_NAME))
        assertTrue(reloaded.removeLearnedValue(SmartFieldType.FULL_NAME, "Anna Schmidt"))
        assertFalse(reloaded.removeLearnedValue(SmartFieldType.CITY, "missing"))
        assertTrue(reloaded.clear())
    }

    // -------------------------------------------------------------------------
    // dictionary/OfflineDictionaryPackManager.kt (pure JVM parts)
    // -------------------------------------------------------------------------

    @Test
    fun loadedDictionaryPack_coversPrefixFoldedAndSymSpellAndInstallStates() {
        val states = listOf(
            PackInstallState.NotInstalled,
            PackInstallState.Downloading(0.5f),
            PackInstallState.Installed(wordCount = 100, sizeBytes = 2048L),
            PackInstallState.Error("boom")
        )
        assertEquals(4, states.size)

        val pack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf(
                "# comment",
                "",
                "a 999",
                "-bad 50",
                "bad- 50",
                "n't 50",
                "1234 50",
                "hallo 500",
                "hallowelt 400",
                "häuser 300",
                "häufig 250",
                "häuser 100" // duplicate skipped
            )
        )
        assertTrue(pack.contains("hallo"))
        assertFalse(pack.contains("1234"))
        assertTrue(pack.prefixMatches("").isEmpty())
        assertTrue(pack.prefixMatches("h", limit = 2).contains("hallo"))
        assertTrue(pack.prefixMatches("hal", limit = 3).contains("hallowelt"))
        assertTrue(pack.prefixMatches("zz").isEmpty())

        // Without wordsByPrefix3 falls back to wordsByPrefix2
        val noP3 = LoadedDictionaryPack(
            langCode = "de",
            wordFreq = pack.wordFreq,
            wordsByPrefix2 = pack.wordsByPrefix2,
            topSwipePool = pack.topSwipePool,
            foldedPrefix2 = pack.foldedPrefix2,
            symSpell1Deletes = pack.symSpell1Deletes
        )
        assertTrue(noP3.prefixMatches("hal", limit = 3).contains("hallowelt"))

        assertTrue(pack.foldedPrefixMatches("h").isEmpty())
        assertTrue(pack.foldedPrefixMatches("zz").isEmpty())
        val folded = pack.foldedPrefixMatches("hae", limit = 1)
        assertEquals(1, folded.size)

        assertTrue(pack.symSpellCandidates("ab").isEmpty())
        val sym = pack.symSpellCandidates("hllo", limit = 5)
        assertTrue(sym.contains("hallo"))
    }

    // -------------------------------------------------------------------------
    // dictionary/AdaptiveDictionaryStore.kt
    // -------------------------------------------------------------------------

    @Test
    fun adaptiveDictionaryStore_coversCrudSnippetsEmojisExportAndReload() {
        val dir = tempFolder.newFolder("dict_store")
        val file = File(dir, "dict.json")
        val store = AdaptiveDictionaryStore(storageFile = file, synchronousPersistence = true)

        store.addCustomWord("Tapwing", weight = 50)
        assertTrue(store.isKnownWord("tapwing"))
        store.removeCustomWord("Tapwing")
        assertFalse(store.isKnownWord("tapwing"))

        store.addShortcut("mfg", "Mit freundlichen Grüßen")
        assertEquals(listOf("mfg" to "Mit freundlichen Grüßen"), store.listShortcuts().filter { it.first == "mfg" })
        assertNotNull(store.lookupShortcut("/datum", "de-DE"))
        assertNotNull(store.lookupShortcut("/zeit", "de-DE"))
        assertNotNull(store.lookupShortcut("/monat", "de-DE"))
        assertNotNull(store.lookupShortcut("/jahr", "de-DE"))
        assertNotNull(store.lookupShortcut("/woche", "en-US"))
        store.removeShortcut("mfg")
        assertNull(store.lookupShortcut("mfg", "de-DE"))

        // Snippets CRUD
        store.addOrUpdateSnippet(trigger = "/gruss", title = "Gruß", body = "Hallo Welt")
        val addedSnippet = store.listSnippets().first { it.trigger == "/gruss" }
        store.addOrUpdateSnippet(trigger = "/gruss", title = "Gruß", body = "Servus Welt", existingId = addedSnippet.id)
        assertEquals("Servus Welt", store.listSnippets().first { it.id == addedSnippet.id }.body)
        store.deleteSnippet(addedSnippet.id)
        assertFalse(store.listSnippets().any { it.id == addedSnippet.id })

        // Emoji learning & recent overflow
        store.recordEmojiAfterWord("kaffee", "☕", learningEnabled = false, incognito = false)
        store.recordEmojiAfterWord("kaffee", "☕", learningEnabled = true, incognito = true)
        store.recordEmojiAfterWord("a", "☕", learningEnabled = true, incognito = false)
        store.recordEmojiAfterWord("kaffee", "☕", learningEnabled = true, incognito = false)
        for (i in 0..35) {
            store.recordRecentEmoji("😀$i", learningEnabled = true, incognito = false)
        }
        store.recordRecentEmoji("👍🏽", learningEnabled = true, incognito = false)

        // Language affinity
        assertNull(store.wordLanguageAffinity("unknownword", "de"))
        store.recordTypedWord("projekt", previousWord = null, learningEnabled = true, incognito = false, locale = "de-DE")
        store.recordTypedWord("projekt", previousWord = null, learningEnabled = true, incognito = false, locale = "de-DE")
        store.recordTypedWord("projekt", previousWord = null, learningEnabled = true, incognito = false, locale = "en-US")
        val affinityDe = store.wordLanguageAffinity("projekt", "de")
        assertNotNull(affinityDe)
        assertTrue((affinityDe ?: 0.0) > 0.5)

        // Blocked word & unblockWord
        store.removeLearnedWord("nervigeswort")
        assertTrue(store.isBlockedWord("nervigeswort"))
        store.unblockWord("nervigeswort")
        assertFalse(store.isBlockedWord("nervigeswort"))

        // Profile learning wrappers
        store.recordLearnedProfileValue(SmartFieldType.EMAIL, "test@example.org", "com.example.mail")
        store.recordProfileSelection(SmartFieldType.EMAIL, "test@example.org", "com.example.mail")
        assertTrue(store.listLearnedProfileValues().containsKey(SmartFieldType.EMAIL))
        store.removeLearnedProfileValue(SmartFieldType.EMAIL, "test@example.org")
        store.clearAllLearnedProfileValues()

        // Default writing action for office/slack/linkedin vs unknown
        assertNotNull(store.preferredToneForApp("com.microsoft.teams"))
        assertNotNull(store.preferredToneForApp("com.slack"))
        assertNotNull(store.preferredToneForApp("com.linkedin.android"))
        assertNull(store.preferredToneForApp("com.example.unknown"))

        // Export JSON / TSV and restoreFromExportJson
        store.addCustomWord("Quantennetz", weight = 20)
        val exportedJson = store.exportJson()
        assertTrue(exportedJson.contains("Quantennetz"))
        val tsv = store.exportGboardTsv("de-DE")
        assertTrue(tsv.contains("Quantennetz"))
        assertFalse(store.restoreFromExportJson("{not json"))
        assertTrue(store.restoreFromExportJson(exportedJson))

        // External file modification triggers reloadIfModifiedOnDisk
        val updatedJson = JSONObject(file.readText(StandardCharsets.UTF_8)).apply {
            getJSONObject("customWords").put("ExternesWort", 33)
        }.toString()
        file.writeText(updatedJson, StandardCharsets.UTF_8)
        file.setLastModified(System.currentTimeMillis() + 5_000L)
        store.reloadIfModifiedOnDisk()
        assertTrue(store.isKnownWord("externeswort"))

        store.clearCustomWords()
        assertFalse(store.isKnownWord("externeswort"))

        // Trigram ranking + prediction
        store.recordTypedWord("bereit", previousWord = "bin", previousTwoWord = "ich", learningEnabled = true, incognito = false, locale = "de-DE")
        store.recordTypedWord("bereit", previousWord = "bin", previousTwoWord = "ich", learningEnabled = true, incognito = false, locale = "de-DE")
        assertTrue(store.rankedPrefixCandidates("ber", previousWord = "bin", previousTwoWord = "ich", locale = "de-DE").isNotEmpty())
        assertTrue(store.predictNextWords("bin", previousTwoWord = "ich", locale = "de-DE").isNotEmpty())

        // Record mid-sentence uppercase promotion, sentence-start lowercase, and phonetic correction votes
        repeat(3) {
            store.recordTypedWord("TapDesk", previousWord = "das", learningEnabled = true, incognito = false, wasSentenceStart = false, locale = "de-DE")
        }
        store.recordTypedWord("und", previousWord = "hallo", learningEnabled = true, incognito = false, wasSentenceStart = true, locale = "de-DE")
        store.recordTypedWord("Und", previousWord = null, learningEnabled = true, incognito = false, wasSentenceStart = true, locale = "de-DE")
        store.recordTypedWord("Hallo", previousWord = "sagen", learningEnabled = true, incognito = false, wasSentenceStart = true, locale = "de-DE", appPackage = "com.test.app")
        store.recordTypedWord("Projektplan", previousWord = "mein", learningEnabled = true, incognito = false, wasSentenceStart = false, locale = "de-DE")
        store.recordTypedWord("projektplan", previousWord = "ein", learningEnabled = true, incognito = false, wasSentenceStart = false, locale = "de-DE")
        assertTrue(store.allKnownVocabularyWords().contains("TapDesk"))

        // Phonetic fuzzy custom matches (c/k/z, f/v/p, v/f/w, w/v, s/z, z/s/c; words >= 8 chars)
        store.addCustomWord("Kaffeemaschine", weight = 30)
        store.addCustomWord("Vaterland", weight = 30)
        store.addCustomWord("Wasserfall", weight = 30)
        store.addCustomWord("Sonnenbrand", weight = 30)
        store.addCustomWord("Zebrastreifen", weight = 30)
        assertEquals("Kaffeemaschine", store.bestFuzzyCustomMatch("caffeemaschine", "de-DE"))
        assertEquals("Vaterland", store.bestFuzzyCustomMatch("faterland", "de-DE"))
        assertEquals("Wasserfall", store.bestFuzzyCustomMatch("vasserfall", "de-DE"))
        assertNull(store.bestFuzzyCustomMatch("weterlage", "de-DE"))
        assertEquals("Sonnenbrand", store.bestFuzzyCustomMatch("zonnenbrand", "de-DE"))
        assertEquals("Zebrastreifen", store.bestFuzzyCustomMatch("sebrastreifen", "de-DE"))

        // Voice correction eviction + emoji skin tone eviction + learned correction eviction
        val storeEvict = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        for (i in 0..55) {
            storeEvict.recordEmojiSkinTone("\uD83D\uDC4D\uD83C\uDFFB", incognito = false)
        }
        for (i in 0..405) {
            storeEvict.recordChosenCorrection("typx$i", "fixx$i", learningEnabled = true, incognito = false)
            storeEvict.recordVoiceCorrection("vrong$i", "vright$i", learningEnabled = true, incognito = false)
        }
        assertTrue(storeEvict.stats().voiceCorrectionCount <= 400)

        // recordTypedWord + removeLearnedWord cleans perAppSentenceStarts and learnedCorrections
        storeEvict.recordTypedWord("Alpha", previousWord = null, learningEnabled = true, incognito = false, wasSentenceStart = true, locale = "de-DE", appPackage = "com.app.clean")
        storeEvict.recordChosenCorrection("alpa", "Alpha", learningEnabled = true, incognito = false)
        storeEvict.removeLearnedWord("Alpha")
        assertTrue(storeEvict.isBlockedWord("alpha"))

        // Language affinity penalty branch (share == 0.0 && total >= 2)
        store.recordTypedWord("onlyfrench", previousWord = "bon", learningEnabled = true, incognito = false, locale = "fr-FR")
        store.recordTypedWord("onlyfrench", previousWord = "bon", learningEnabled = true, incognito = false, locale = "fr-FR")
        store.recordTypedWord("onlyfrench", previousWord = "bon", learningEnabled = true, incognito = false, locale = "fr-FR")
        store.rankedPrefixCandidates("only", previousWord = "bon", locale = "de-DE")
        store.predictNextWords("bon", locale = "de-DE")

        // Mixed-language (en + de) affinity branch (0 < share < 0.5)
        store.recordTypedWord("mixedword", previousWord = "der", learningEnabled = true, incognito = false, locale = "en-US")
        store.recordTypedWord("mixedword", previousWord = "der", learningEnabled = true, incognito = false, locale = "en-US")
        store.recordTypedWord("mixedword", previousWord = "der", learningEnabled = true, incognito = false, locale = "de-DE")
        store.rankedPrefixCandidates("mixe", previousWord = "der", locale = "de-DE")
        store.predictNextWords("der", locale = "de-DE")

        // Evict learnedUnigrams past MAX_UNIGRAMS (8,000) and flush async dictionary persistence
        val asyncDictFile = File(dir, "async_dict.json")
        val asyncDict = AdaptiveDictionaryStore(storageFile = asyncDictFile, synchronousPersistence = false)
        asyncDict.addCustomWord("AsyncKeep", weight = 10)
        Thread.sleep(1_700L) // allow 1,500 ms scheduled debounced write
        assertTrue(asyncDictFile.isFile)
        val reloadAsyncDict = AdaptiveDictionaryStore(storageFile = asyncDictFile, synchronousPersistence = true)
        assertTrue(reloadAsyncDict.isKnownWord("asynckeep"))

        val bulkStore = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        bulkStore.recordTypedWord("captest", previousWord = "ein", learningEnabled = true, incognito = false, wasSentenceStart = false, locale = "de-DE")
        repeat(4) {
            bulkStore.recordTypedWord("Captest", previousWord = "das", learningEnabled = true, incognito = false, wasSentenceStart = false, locale = "de-DE")
        }
        for (i in 0..8_010) {
            bulkStore.recordTypedWord("uword$i", previousWord = null, learningEnabled = true, incognito = false, locale = "en-US")
        }
        assertTrue(bulkStore.stats().learnedWordCount <= 8_000)

        // Distinct emoji skin-tone bases to trigger emojiSkinTones LRU eviction (>60 entries)
        val distinctBases = listOf("👍", "👏", "🙌", "👋", "🤚", "✋", "👌", "🤌", "🤏", "✌", "🤞", "🤟", "🤘", "🤙", "👈", "👉", "👆", "👇", "☝", "✊", "👊", "🤛", "🤜", "🙏", "💪", "🦵", "🦶", "👂", "🦻", "👃", "👶", "🧒", "👦", "👧", "🧑", "👨", "👩", "🧓", "👴", "👵", "👮", "🕵", "💂", "👷", "🤴", "👸", "👳", "👲", "🧕", "🤵", "👰", "🤰", "🤱", "👼", "🎅", "🤶", "🦸", "🦹", "🧙", "🧚", "🧛", "🧜", "🧝")
        distinctBases.forEach { base ->
            bulkStore.recordEmojiSkinTone("$base\uD83C\uDFFB", incognito = false)
        }
    }

    // -------------------------------------------------------------------------
    // dictionary/CustomDictionaryParser.kt
    // -------------------------------------------------------------------------

    @Test
    fun customDictionaryParser_coversTsvSemicolonJsonZipAndLimits() {
        val text = listOf(
            "\tNurWort\tde-DE",
            "Fachwort\t42",
            "AlleinWort\t\tde-DE",
            "brb\tbe right back\ten-US",
            "Quanten;77",
            "hi;Hallo zusammen",
            "NurLinks;"
        ).joinToString("\n")
        val parsed = CustomDictionaryParser.parse(text)
        assertEquals(10, parsed.words["NurWort"])
        assertEquals(42, parsed.words["Fachwort"])
        assertEquals(10, parsed.words["AlleinWort"])
        assertEquals("be right back", parsed.shortcuts["brb"])
        assertEquals(77, parsed.words["Quanten"])
        assertEquals("Hallo zusammen", parsed.shortcuts["hi"])
        assertEquals(10, parsed.words["NurLinks"])

        val json = """
            {
              "words": {"WortA": 5},
              "shortcuts": {"sc": "Shortcut"},
              "learnedUnigrams": {"WortB": 8, "WortA": 12},
              "entryLocales": {"worta": "de-DE"}
            }
        """.trimIndent()
        val parsedJson = CustomDictionaryParser.parse(json)
        assertEquals(12, parsedJson.words["WortA"])
        assertEquals(8, parsedJson.words["WortB"])
        assertEquals("de-DE", parsedJson.locales["worta"])

        val empty = CustomDictionaryParser.parse("   \n")
        assertTrue(empty.words.isEmpty())

        val outZip = ByteArrayOutputStream()
        val count = CustomDictionaryParser.exportToGboardZip(
            outputStream = outZip,
            words = mapOf("Hallo" to 10),
            shortcuts = mapOf("mfg" to "Mit freundlichen Grüßen"),
            learnedUnigrams = mapOf("Tapwing" to 3, "Einmal" to 1),
            defaultLocaleTag = "de-DE",
            entryLocales = mapOf("hallo" to "de-AT")
        )
        assertTrue(count >= 3)

        // TSV shortcut with single-word phrase adds both shortcut & word
        val withWord = CustomDictionaryParser.parse("brb\tHallo\ten-US")
        assertEquals(10, withWord.words["Hallo"])
        assertEquals("en-US", withWord.locales["hallo"])

        // parseStream round-trip & size limit exception
        val parsedFromStream = CustomDictionaryParser.parseStream(ByteArrayInputStream(outZip.toByteArray()))
        assertTrue(parsedFromStream.words.containsKey("Hallo"))
        val oversized = ByteArray(16) { 'a'.code.toByte() }
        val rejected = runCatching {
            CustomDictionaryParser.parseStream(ByteArrayInputStream(oversized), maxCompressedBytes = 4)
        }
        assertTrue(rejected.isFailure)
    }

    // -------------------------------------------------------------------------
    // dictionary/BundledDictionaryLoader.kt
    // -------------------------------------------------------------------------

    @Test
    fun bundledDictionaryLoader_coversAssetPathValidationRoundTripAndLimit() {
        assertEquals("dictionaries/de.tsv.gz", BundledDictionaryLoader.defaultAssetPath("de-DE"))
        assertFalse(BundledDictionaryLoader.isValidWord("123"))

        val parsed = BundledDictionaryLoader.parseTsvLines(
            "de",
            sequenceOf("Hallo\t10", "hallo\t50", "Welt\t5")
        )
        assertEquals(50, parsed.frequencyOf("hallo"))
        assertEquals("hallo", parsed.canonicalOf("Hallo"))

        val gzOut = ByteArrayOutputStream()
        BundledDictionaryLoader.writeGzip(parsed, gzOut, comments = listOf("Tapwing test"))
        val reloaded = BundledDictionaryLoader.loadGzip("de", ByteArrayInputStream(gzOut.toByteArray()))
        assertEquals(50, reloaded.frequencyOf("hallo"))
        assertEquals(5, reloaded.frequencyOf("welt"))
        assertTrue(BundledDictionaryLoader.loadGzip("de", ByteArrayInputStream(byteArrayOf(1, 2, 3))).isEmpty)
    }

    // -------------------------------------------------------------------------
    // dictionary/TextSnippet.kt & NaturalShortcuts.kt & InlineMathEvaluator.kt
    // -------------------------------------------------------------------------

    @Test
    fun snippetPlaceholderResolver_andNaturalShortcuts_andInlineMath_coverRemainingBranches() {
        val profile = PersonalProfile(
            firstName = "Lisa",
            lastName = "Berger",
            emails = listOf("lisa@example.org"),
            phones = listOf("+43 664 123456"),
            street = "Ring 1",
            postalCode = "1010",
            city = "Wien",
            birthDate = "1995-03-20"
        )
        val template = "{WOCHE}|{MONAT}|{JAHR}|{WOCHENTAG}|{ADRESSE}|{GEBURTSDATUM}|{ALTER}"
        val resolvedDe = SnippetPlaceholderResolver.resolve(template, "de-DE", now = Date(1_700_000_000_000L), profile = profile)
        assertTrue(resolvedDe.startsWith("KW "))
        assertTrue(resolvedDe.contains("Ring 1"))
        val resolvedEn = SnippetPlaceholderResolver.resolve("{WEEK}", "en-US", now = Date(1_700_000_000_000L))
        assertTrue(resolvedEn.startsWith("Week "))

        val enAddr = NaturalShortcuts.resolve(
            token = "addr",
            locale = "en-US",
            profile = profile,
            zoneId = TimeZone.getTimeZone("UTC").toZoneId()
        )
        assertEquals(1, enAddr.size)
        val enTime = NaturalShortcuts.resolve(
            token = "time",
            locale = "en-US",
            nowMillis = 1_700_000_000_000L,
            zoneId = TimeZone.getTimeZone("UTC").toZoneId()
        )
        assertEquals(1, enTime.size)

        // InlineMathEvaluator edge cases: dot-decimal thousands comma, unary +, unclosed paren, spaces before '='
        assertEquals("1001.5", InlineMathEvaluator.evaluateTrailingExpression("1,000.5 + 1", "en-US")?.formattedResult)
        assertEquals("5", InlineMathEvaluator.evaluateTrailingExpression("+5 + 0", "en-US")?.formattedResult)
        assertNull(InlineMathEvaluator.evaluateTrailingExpression("(2 + 3", "en-US"))
        assertEquals("12", InlineMathEvaluator.evaluateTrailingExpression("3*4   =", "en-US")?.formattedResult)
    }

    // -------------------------------------------------------------------------
    // dictionary/BavarianVocabulary.kt
    // -------------------------------------------------------------------------

    @Test
    fun bavarianVocabulary_coversPrefixFuzzyHotwordsAndSwissNormalize() {
        assertEquals("Servus", BavarianVocabulary.canonicalForm("servus"))
        assertTrue(BavarianVocabulary.prefixMatches("ser", limit = 3).isNotEmpty())
        assertTrue(BavarianVocabulary.prefixMatches("", limit = 3).isEmpty())
        assertNotNull(BavarianVocabulary.fuzzyCorrection("Servas"))

        assertTrue(BavarianVocabulary.dialectHotwordsFor(DialectProfile.AUSTRIAN).contains("Jause"))
        assertTrue(BavarianVocabulary.dialectHotwordsFor(DialectProfile.SWISS_GERMAN).contains("Grüezi"))
        assertTrue(BavarianVocabulary.dialectHotwordsFor(DialectProfile.SWABIAN).contains("Spätzle"))
        assertTrue(BavarianVocabulary.dialectHotwordsFor(DialectProfile.FRANCONIAN).contains("Seidla"))

        assertEquals(
            "das ist nicht gut",
            BavarianVocabulary.cautiousPhoneticNormalize("das isch ned gut", DialectProfile.SWISS_GERMAN)
        )
    }

    // -------------------------------------------------------------------------
    // dictionary/CandidateRanker.kt & SwipeGestureDecoder.kt
    // -------------------------------------------------------------------------

    @Test
    fun candidateRanker_andSwipeGestureDecoder_coverTurkishLayoutLiveCentersAndDwell() {
        val prev = CandidateRanker.extractPreviousWord("Hallo   Welt   ")
        assertEquals("Welt", prev)
        assertEquals("", CandidateRanker.extractPreviousWord("   "))

        val trTable = CandidateRanker.keyGridCoordTable("tr-TR")
        assertTrue(trTable.isNotEmpty())
        assertTrue(CandidateRanker.normalizeForUmlautMatch("grüße", "de") == "gruesse")

        val centers = listOf(
            KeyCenter('h', 100f, 100f), KeyCenter('e', 200f, 100f), KeyCenter('l', 300f, 100f),
            KeyCenter('o', 400f, 100f), KeyCenter('a', 150f, 200f), KeyCenter('s', 250f, 200f),
            KeyCenter('d', 350f, 200f), KeyCenter('f', 450f, 200f), KeyCenter('n', 200f, 300f),
            KeyCenter('m', 300f, 300f), KeyCenter('t', 500f, 100f)
        )
        val liveTable = CandidateRanker.buildLiveKeyCoordTable(centers)
        assertTrue(liveTable.any { !it.isNaN() })
        val dist = CandidateRanker.weightedKeyboardDistance(
            a = "helo",
            b = "hello",
            locale = "en-US",
            liveKeyCenters = centers
        )
        assertTrue(dist > 0.0 && dist < 5.0)

        // Swipe fallback pool without swipeBuckets + dwell on 'l'
        val packWithoutBuckets = LoadedDictionaryPack(
            langCode = "en",
            wordFreq = mapOf("hello" to 5000, "hallo" to 300),
            wordsByPrefix2 = emptyMap(),
            topSwipePool = listOf("hello", "hallo")
        )
        val pts = listOf(
            SwipePoint(100f, 100f, 0L),
            SwipePoint(200f, 100f, 40L),
            SwipePoint(300f, 100f, 80L),
            SwipePoint(301f, 101f, 170L), // dwell >= 65ms on 'l'
            SwipePoint(400f, 100f, 240L)
        )
        val decoded = SwipeGestureDecoder.decodeSwipe(
            points = pts,
            keyCenters = centers,
            locale = "en-US",
            offlinePack = packWithoutBuckets,
            previousWord = "say"
        )
        assertTrue(decoded.isNotEmpty())

        // With dictionaryStore passing previousWord + previousTwoWord + appPackage
        val swipeStore = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        swipeStore.addCustomWord("hello", weight = 50)
        val decodedWithStore = SwipeGestureDecoder.decodeSwipe(
            points = pts,
            keyCenters = centers,
            locale = "en-US",
            dictionaryStore = swipeStore,
            previousWord = "say",
            previousTwoWord = "please",
            appPackage = "com.example.chat"
        )
        assertTrue(decodedWithStore.isNotEmpty())
    }

    // -------------------------------------------------------------------------
    // dictionary/AutoCorrectAndGrammarRules.kt & SuggestionEngine.kt
    // -------------------------------------------------------------------------

    @Test
    fun autoCorrectGrammarAndSuggestionEngine_coverRemainingHintBranches() {
        val capHint = AutoCorrectAndGrammarRules.detectGrammarHint("Hallo welt", "en-US")
        assertNull(capHint)
        val sentCap = AutoCorrectAndGrammarRules.detectGrammarHint("Hello. world", "en-US")
        assertNotNull(sentCap)
        assertEquals(". World", sentCap?.replacement)

        val spacePunct = AutoCorrectAndGrammarRules.detectGrammarHint("Hallo ,", "de-DE")
        assertNotNull(spacePunct)
        assertEquals("Hallo,", spacePunct?.replacement)

        val commaSpace = AutoCorrectAndGrammarRules.detectGrammarHint("Hallo,Welt", "de-DE")
        assertNotNull(commaSpace)
        assertEquals("Hallo, Welt", commaSpace?.replacement)

        val dass = AutoCorrectAndGrammarRules.detectGrammarHint("Ich glaube, das er", "de-DE")
        assertEquals(", dass er", dass?.replacement)

        val useA = AutoCorrectAndGrammarRules.detectGrammarHint("I have an book", "en-US")
        assertEquals("a book", useA?.replacement)

        val profile = PersonalProfile(
            firstName = "Eva",
            lastName = "Lang",
            emails = listOf("eva@example.org"),
            phones = listOf("+49 160 123456"),
            street = "Markt 3",
            postalCode = "80331",
            city = "München",
            country = "Deutschland",
            birthDate = "1992-07-07",
            company = "Tapwing",
            website = "https://tapwing.org"
        )
        listOf(
            SmartFieldType.FULL_NAME,
            SmartFieldType.STREET_ADDRESS,
            SmartFieldType.POSTAL_CODE,
            SmartFieldType.CITY,
            SmartFieldType.COUNTRY,
            SmartFieldType.BIRTHDATE,
            SmartFieldType.AGE,
            SmartFieldType.COMPANY,
            SmartFieldType.WEBSITE
        ).forEach { ft ->
            val chips = SuggestionEngine.suggestionsFor(
                textBeforeCursor = "",
                locale = "de-DE",
                smartFieldType = ft,
                personalProfile = profile
            )
            assertTrue("Expected smart fill for $ft", chips.isNotEmpty())
        }
        assertTrue(
            SuggestionEngine.suggestionsFor(
                textBeforeCursor = "",
                locale = "de-DE",
                smartFieldType = SmartFieldType.NONE,
                personalProfile = profile
            ).all { it.text.isNotBlank() }
        )

        assertFalse(SuggestionEngine.shouldSkipAutoCorrectToken("hallo", "de-DE"))
        assertEquals("Welt", SuggestionEngine.extractPreviousWord("Hallo Welt "))
        assertEquals("gruesse", SuggestionEngine.normalizeForUmlautMatch("grüße", "de"))

        val index = DictionaryIndex()
        index.indexWord("Hallo")
        assertTrue(index.prefixBucket("ha")?.contains("Hallo") == true)

        // Personal correction + offline pack + double-letter collapse + secondary typo in SuggestionEngine
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.recordChosenCorrection("htelo", "Hotel", learningEnabled = true, incognito = false)
        store.recordChosenCorrection("htelo", "Hotel", learningEnabled = true, incognito = false)
        val offlineDe = LoadedDictionaryPack(
            langCode = "de",
            wordFreq = mapOf("hallo" to 5000, "hallowelt" to 2000, "supermarkt" to 1000),
            wordsByPrefix2 = mapOf("ha" to listOf("hallo" to 5000, "hallowelt" to 2000)),
            topSwipePool = listOf("hallo", "hallowelt", "supermarkt"),
            symSpell1Deletes = mapOf("hllo" to listOf("hallo"), "suprmarkt" to listOf("supermarkt"))
        )
        val personalSug = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "htelo",
            locale = "de-DE",
            dictionaryStore = store,
            offlinePack = offlineDe
        )
        assertTrue(personalSug.any { it.text.equals("Hotel", ignoreCase = true) })

        val collapsedSug = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "hallllo",
            locale = "de-DE",
            offlinePack = offlineDe
        )
        assertTrue(collapsedSug.any { it.text.equals("Hallo", ignoreCase = true) })

        val capSuggestions = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "im bahnhof",
            locale = "de-DE",
            offlinePack = offlineDe
        )
        assertTrue(capSuggestions.isNotEmpty())

        val emptyPhoneField = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "123",
            locale = "de-DE",
            smartFieldType = SmartFieldType.PHONE,
            personalProfile = null
        )
        assertTrue(emptyPhoneField.isEmpty())

        // Secondary-language typo + AutoCorrect null for gibberish & folded diacritic lookup
        val secondarySuggestions = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "teh",
            locale = "de-DE",
            secondaryLocales = listOf("en-US")
        )
        assertTrue(secondarySuggestions.isNotEmpty())
        assertNull(AutoCorrectAndGrammarRules.autoCorrectionFor("qzxvbn", "en-US"))

        // SuggestionEngine smart-fill path backed by dictionaryStore
        val sfStore = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        sfStore.recordLearnedProfileValue(SmartFieldType.EMAIL, "stored@example.org", "com.mail")
        val sfChips = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "",
            locale = "de-DE",
            dictionaryStore = sfStore,
            smartFieldType = SmartFieldType.EMAIL,
            personalProfile = profile,
            appPackage = "com.mail"
        )
        assertTrue(sfChips.any { it.text == "stored@example.org" })

        // Offline pack symSpell hit in SuggestionEngine
        val symSug = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "suprmarkt",
            locale = "de-DE",
            offlinePack = offlineDe
        )
        assertTrue(symSug.isNotEmpty())

        // Long string DP scratch overflow fallback in CandidateRanker
        val longA = "a".repeat(80)
        val longB = "a".repeat(79) + "b"
        assertTrue(CandidateRanker.weightedKeyboardDistance(longA, longB, "en-US") > 0.0)

        // AutoCorrect with liveKeyCenters + German noun mid-sentence cap + French diacritic folding
        val liveCenters = listOf(
            KeyCenter('t', 100f, 100f), KeyCenter('e', 200f, 100f), KeyCenter('s', 300f, 100f),
            KeyCenter('a', 150f, 200f), KeyCenter('d', 250f, 200f), KeyCenter('f', 350f, 200f),
            KeyCenter('h', 450f, 200f), KeyCenter('l', 550f, 200f), KeyCenter('o', 500f, 100f),
            KeyCenter('n', 300f, 300f), KeyCenter('r', 300f, 100f)
        )
        AutoCorrectAndGrammarRules.autoCorrectionFor("hllo", "en-US", liveKeyCenters = liveCenters)
        AutoCorrectAndGrammarRules.autoCorrectionFor("problem", "de-DE")
        AutoCorrectAndGrammarRules.autoCorrectionFor("cafe", "fr-FR")
    }

    // -------------------------------------------------------------------------
    // dictionary/DictionaryPersistenceCodec.kt
    // -------------------------------------------------------------------------

    @Test
    fun dictionaryPersistenceCodec_coversGboardExportAndMergedNestedMaps() {
        val state = DictionaryPersistenceState(
            customWords = linkedMapOf("Tapwing" to 10),
            customWordsLower = linkedMapOf("tapwing" to "Tapwing"),
            shortcuts = linkedMapOf("mfg" to "Mit freundlichen Grüßen"),
            entryLocales = linkedMapOf("tapwing" to "de-DE"),
            learnedUnigrams = linkedMapOf("Hallo" to 5),
            learnedUnigramsLower = linkedMapOf("hallo" to "Hallo"),
            midSentenceCaseCounts = linkedMapOf(),
            wordRecency = linkedMapOf("hallo" to 2L),
            learnedBigrams = linkedMapOf("hallo" to linkedMapOf("welt" to 3)),
            learnedTrigrams = linkedMapOf(),
            sentenceStartWords = linkedMapOf("Hallo" to 2),
            perAppSentenceStarts = linkedMapOf(),
            learnedWordLocales = linkedMapOf("hallo" to linkedMapOf("de" to 2)),
            learnedEmojis = linkedMapOf(),
            perAppUnigrams = linkedMapOf("pkg" to linkedMapOf("hallo" to 1)),
            perAppBigrams = linkedMapOf(),
            perAppTones = linkedMapOf("pkg" to "casual"),
            emojiSkinTones = linkedMapOf(),
            learnedCorrections = linkedMapOf(),
            learnedCorrectionVotes = linkedMapOf(),
            voiceCorrections = linkedMapOf(),
            recentEmojis = mutableListOf(),
            snippets = mutableListOf(),
            rejectedCorrections = linkedSetOf(),
            rejectedCorrectionPairs = linkedSetOf(),
            blockedWords = linkedSetOf(),
            profileLearningStore = ProfileLearningStore()
        )
        val tsv = DictionaryPersistenceCodec.exportGboardTsv(state, "de-DE")
        assertTrue(tsv.contains("Tapwing"))

        val serialized = JSONObject(DictionaryPersistenceCodec.serializeState(state, recencyClock = 2L))
        DictionaryPersistenceCodec.loadFromJson(
            root = serialized,
            state = state,
            mergeWithExisting = true,
            seedDefaultShortcuts = {},
            seedDefaultSnippets = {}
        )
        assertEquals(4, state.sentenceStartWords["Hallo"])
        assertEquals(6, state.learnedBigrams["hallo"]?.get("welt"))
        assertEquals("casual", state.perAppTones["pkg"])
        assertEquals("de-DE", state.entryLocales["tapwing"])
    }

    // -------------------------------------------------------------------------
    // emoji/EmojiCatalog.kt & StickerCatalog.kt
    // -------------------------------------------------------------------------

    @Test
    fun emojiAndStickerCatalogs_coverDefaultArgsAndSearch() {
        assertTrue(EmojiCatalog.search("smile", listOf("en-US")).isNotEmpty())
        assertTrue(StickerCatalog.allStickers().isNotEmpty())
    }
}
