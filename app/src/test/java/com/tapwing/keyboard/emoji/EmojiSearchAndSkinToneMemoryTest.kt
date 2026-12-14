// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EmojiSearchAndSkinToneMemoryTest {

    @Test
    fun bilingualSynonymsReturnRelevantEmojisImmediately() {
        assertTrue("🍻" in EmojiCatalog.search("prost"))
        assertTrue("🔥" in EmojiCatalog.search("geil"))
        assertTrue("👏" in EmojiCatalog.search("applaus"))
        assertTrue("😴" in EmojiCatalog.search("müde"))
        assertTrue("🏖️" in EmojiCatalog.search("urlaub") || "✈️" in EmojiCatalog.search("urlaub"))
        assertTrue("👍" in EmojiCatalog.search("daumen"))
        assertTrue("☕" in EmojiCatalog.search("kaffee"))
        assertTrue("☕" in EmojiCatalog.search("coffee"))
        assertTrue("😂" in EmojiCatalog.search("laugh"))
        assertTrue("❤️" in EmojiCatalog.search("herz"))
    }

    @Test
    fun fuzzyOfflineSearchHandlesCommonSingleCharTyposAndTranspositions() {
        assertTrue("😂" in EmojiCatalog.search("lahcen"))
        assertTrue("☕" in EmojiCatalog.search("kaffe"))
        assertTrue("☕" in EmojiCatalog.search("coffe"))
        assertTrue("👍" in EmojiCatalog.search("daumn"))
        assertTrue("❤️" in EmojiCatalog.search("herzz"))
    }

    @Test
    fun skinToneHelpersNormalizeAndApplyPreferredTonesCorrectly() {
        val mediumThumb = "👍\uD83C\uDFFD"
        assertEquals("👍", EmojiCatalog.stripSkinTone(mediumThumb))
        assertEquals(mediumThumb, EmojiCatalog.applyPreferredSkinTone("👍", mapOf("👍" to mediumThumb)))
        assertEquals("👍", EmojiCatalog.applyPreferredSkinTone("👍", emptyMap()))
        assertEquals(6, EmojiCatalog.skinToneVariantsFor(mediumThumb).size)
    }

    @Test
    fun skinTonePreferencePersistsAcrossStoreRestartAndRespectsIncognito() {
        val tmpFile = File.createTempFile("tapwing_emoji_tones_", ".json")
        try {
            val mediumThumb = "👍\uD83C\uDFFD"
            val darkWave = "👋\uD83C\uDFFF"
            val store1 = AdaptiveDictionaryStore(tmpFile, synchronousPersistence = true)
            store1.recordEmojiSkinTone(mediumThumb, incognito = false)
            // Incognito writes must never be stored or persisted.
            store1.recordEmojiSkinTone(darkWave, incognito = true)
            assertEquals(mediumThumb, store1.listEmojiSkinTones()["👍"])
            assertFalse(store1.listEmojiSkinTones().containsKey("👋"))

            // Reload into a brand-new AdaptiveDictionaryStore instance -> preference persists.
            val store2 = AdaptiveDictionaryStore(tmpFile, synchronousPersistence = true)
            assertEquals(mediumThumb, store2.listEmojiSkinTones()["👍"])
            assertFalse(store2.listEmojiSkinTones().containsKey("👋"))

            // Selecting neutral base emoji resets the remembered override cleanly.
            store2.recordEmojiSkinTone("👍", incognito = false)
            assertFalse(store2.listEmojiSkinTones().containsKey("👍"))
        } finally {
            tmpFile.delete()
        }
    }
}
