// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import com.tapwing.keyboard.emoji.LocalSticker
import com.tapwing.keyboard.emoji.StickerCatalog
import com.tapwing.keyboard.emoji.StickerPackCategory
import com.tapwing.keyboard.ui.keyboard.KeyActionType
import com.tapwing.keyboard.ui.keyboard.KeyboardLayoutPage
import com.tapwing.keyboard.ui.keyboard.KeyboardLayouts
import com.tapwing.keyboard.voice.DictationHonestyPolicy
import com.tapwing.keyboard.voice.DictationPrivacyOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MissingFeaturesTest {

    @Test
    fun nonLatinLocalesHaveLayoutsVocabulariesAndRtlFlags() {
        val codes = listOf("ru", "uk", "ar", "el")
        codes.forEach { code ->
            val spec = KeyboardLocales.specFor(code)
            assertEquals(code, spec.code)
            assertEquals(code == "ar", spec.isRtl)

            val rows = KeyboardLayouts.rowsFor(
                page = KeyboardLayoutPage.LETTERS,
                locale = code,
                showGermanUmlauts = false,
                showNumberRow = false
            )
            assertTrue("Layout for $code should have 4 rows", rows.size == 4)
            val charKeys = rows.flatten().filter { it.type == KeyActionType.CHAR }.map { it.label }
            assertTrue("Char keys for $code should have >= 24 keys", charKeys.size >= 24)

            val vocab = LanguageVocabularies.vocabularyFor(code)
            assertTrue("Vocabulary for $code should be rich", vocab.size >= 80)
            assertEquals(3, LanguageVocabularies.defaultEmptyChipsFor(code).size)
        }

        // Arabic layout uses Arabic comma key and includes question mark alternate on period
        val arBottom = KeyboardLayouts.rowsFor(KeyboardLayoutPage.LETTERS, "ar", false, false).last()
        assertTrue(arBottom.any { it.label == "،" })
        assertTrue(arBottom.first { it.type == KeyActionType.PERIOD }.alternates.contains("؟"))

        // Cyrillic, Greek & Arabic folding normalizes variants for lookup
        assertEquals("е", LanguageVocabularies.foldDiacritics("ё"))
        assertEquals("α", LanguageVocabularies.foldDiacritics("ά"))
        assertEquals("ا", LanguageVocabularies.foldDiacritics("أ"))
        assertTrue(LanguageVocabularies.commonNextWords("ru", "привет").isNotEmpty())
        assertTrue(LanguageVocabularies.commonNextWords("ar", "مرحبا").isNotEmpty())
    }

    @Test
    fun offlineStickerCatalogSupportsPackFiltersSearchAndCustomStickers() {
        val builtIn = StickerCatalog.builtInStickers
        assertEquals(builtIn.size, builtIn.map { it.id }.distinct().size)
        assertTrue(builtIn.size >= 25)

        val reactions = StickerCatalog.search("", packFilter = StickerPackCategory.REACTIONS)
        assertTrue(reactions.isNotEmpty())
        assertTrue(reactions.all { it.pack == StickerPackCategory.REACTIONS })

        val coffeeHits = StickerCatalog.search("kaffee")
        assertTrue(coffeeHits.any { it.id == "stk_daily_coffee" })
        val thxHits = StickerCatalog.search("thanks")
        assertTrue(thxHits.any { it.id == "stk_react_thanks" })

        val custom = LocalSticker(
            id = "custom_1",
            pack = StickerPackCategory.CUSTOM,
            titleDe = "Katze",
            titleEn = "Cat",
            badgeText = "MEOW",
            artwork = "🖼",
            accentHex = 0xFF8AB4F8,
            bgStartHex = 0xFF1C202B,
            bgEndHex = 0xFF282E3E,
            keywords = listOf("katze", "cat", "meow"),
            customImagePath = "/tmp/cat.gif",
            mimeType = "image/gif"
        )
        val merged = StickerCatalog.search("meow", customStickers = listOf(custom))
        assertEquals(listOf(custom), merged)
    }

    @Test
    fun dictationHonestyPolicyDistinguishesLocalSystemCloudAndMissingModel() {
        val recommended = LocalModelCatalog.sherpaModels.first()

        // 1. Local model active -> strictly local, no missing notice
        val local = DictationHonestyPolicy.evaluate(
            isLocalModelActive = true,
            isAndroidOffline = false,
            isExplicitCloud = false,
            isSystemSpeechFallback = false,
            prefs = TapwingPrefs(voiceProcessingMode = VoiceProcessingMode.AUTOMATIC),
            recommendedModel = recommended,
            hasInstalledLocalModel = true
        )
        assertEquals(DictationPrivacyOrigin.LOCAL_MODEL, local.origin)
        assertFalse(local.mayUseCloud)
        assertNull(local.missingModelNotice)

        // 2. Android System fallback without local model -> warns system may use cloud + names missing model & MB size
        val systemFallback = DictationHonestyPolicy.evaluate(
            isLocalModelActive = false,
            isAndroidOffline = false,
            isExplicitCloud = false,
            isSystemSpeechFallback = true,
            prefs = TapwingPrefs(voiceProcessingMode = VoiceProcessingMode.AUTOMATIC),
            recommendedModel = recommended,
            hasInstalledLocalModel = false
        )
        assertEquals(DictationPrivacyOrigin.ANDROID_SYSTEM_MAY_USE_CLOUD, systemFallback.origin)
        assertTrue(systemFallback.mayUseCloud)
        assertNotNull(systemFallback.missingModelNotice)
        assertEquals(recommended.id, systemFallback.missingModelNotice?.modelId)
        assertEquals(recommended.approxSizeMb, systemFallback.missingModelNotice?.approxSizeMb)
        assertTrue(systemFallback.missingModelNotice?.isWeakerFallback == true)

        // 3. Explicit cloud mode -> reports explicit cloud, does not complain about missing local model
        val cloud = DictationHonestyPolicy.evaluate(
            isLocalModelActive = false,
            isAndroidOffline = false,
            isExplicitCloud = true,
            isSystemSpeechFallback = false,
            prefs = TapwingPrefs(voiceProcessingMode = VoiceProcessingMode.BEST_QUALITY),
            recommendedModel = recommended,
            hasInstalledLocalModel = false
        )
        assertEquals(DictationPrivacyOrigin.EXPLICIT_CLOUD, cloud.origin)
        assertTrue(cloud.mayUseCloud)
        assertNull(cloud.missingModelNotice)
    }

    @Test
    fun backupCodecRoundTripsOnboardingAndBackgroundDimWithoutLeakingLocalPath() {
        val original = TapwingPrefs(
            initialOnboardingCompleted = true,
            customBackgroundImagePath = "/data/user/0/com.tapwing.keyboard/files/custom_keyboard_bg.jpg",
            customBackgroundDimPercent = 72
        )
        val json = SettingsBackupCodec.exportToJson(original)
        assertFalse(json.contains("custom_keyboard_bg.jpg"))

        val restored = SettingsBackupCodec.importFromJson(json)
        assertTrue(restored.initialOnboardingCompleted)
        assertEquals(72, restored.customBackgroundDimPercent)
        assertEquals("", restored.customBackgroundImagePath)
    }
}
