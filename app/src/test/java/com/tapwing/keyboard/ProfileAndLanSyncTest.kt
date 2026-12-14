// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.ClipboardRetention
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardHeightMode
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.ProfileEncryptionCodec
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.SettingsProfileStore
import com.tapwing.keyboard.data.SplitKeyboardMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.ThemeMode
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileAndLanSyncTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun v2ExportImportPreservesAllNonSecretFieldsAndStrictlyExcludesSecretsAndPii() {
        val original = TapwingPrefs(
            activeLocale = "fr",
            enabledLocales = listOf("fr", "de", "en"),
            appUiLocale = "fr",
            multilingualPredictions = false,
            showNumberRow = false,
            showGermanUmlautKeys = true,
            showSpacebarLanguageLabel = true,
            enterKeyAlwaysNewline = true,
            roundedExpressiveKeys = false,
            showKeyBorders = true,
            showKeyPopupPreview = false,
            keyboardHeight = KeyboardHeightMode.TALL,
            keyboardScalePercent = 122,
            keyboardBottomLiftDp = 16,
            showBottomNavBar = false,
            longPressDelayMs = 340,
            oneHandedMode = OneHandedMode.LEFT,
            splitKeyboardMode = SplitKeyboardMode.ALWAYS,
            hapticFeedback = false,
            soundOnKeypress = true,
            themeMode = ThemeMode.AMOLED_DARK,
            darkMode = DarkModePreference.DARK,
            appleModeEnabled = true,
            highContrastKeys = true,
            largeKeyLabels = true,
            autoCorrect = false,
            autoCapitalize = false,
            blockOffensiveWords = false,
            spellGrammarChips = false,
            proactiveUndo = false,
            smartBackspaceUndo = false,
            glideTypingEnabled = false,
            doubleSpacePeriod = false,
            learningEnabled = false,
            perAppLearningEnabled = false,
            inlineAutofillEnabled = false,
            smartFillEnabled = false,
            smartProfileAutoLearn = true,
            profileAutoLearnNoticeSeen = true,
            personalProfile = PersonalProfile(firstName = "Max", lastName = "Mustermann", emails = listOf("max@example.org")),
            incognitoMode = true,
            snippetUserName = "Max Mustermann",
            snippetUserEmail = "max@example.org",
            inlineMathEnabled = false,
            swipeBackspaceDeleteWord = false,
            quickBarActions = listOf(QuickBarAction.CLIPBOARD, QuickBarAction.EMOJI),

            voiceMode = VoiceDictationMode.CONCISE,
            voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
            voiceTwoPassPipelineEnabled = false,
            voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
            voiceEngineTier = VoiceEngineTierPreference.LOCAL_PLUS,
            selectedWhisperModelId = "whisper-small-q5_1",
            selectedAudioLlmModelId = "gemma-4-e4b-it-litertlm",
            voiceCleanupPrompt = "Clean concise style",
            voiceCleanupUseSystemLanguage = false,
            voiceRemoveFillers = false,
            voiceAutoPunctuate = false,
            voiceAutoBulletLists = false,
            voiceMultilingualCodeSwitching = false,
            voiceStrictLanguageLock = true,
            voiceCloudSendContext = true,
            voiceMinimizeButton = false,
            voiceRotationGraceMs = 2400L,
            voiceAiPolish = false,
            voiceOnboardingSeen = true,
            sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
            dialectProfile = DialectProfile.BAVARIAN,
            bavarianTypingEnabled = true,
            aiWritingToolsEnabled = false,
            selectedLlmModelId = "llm-qwen3.5-2b-q4km",
            aiProvider = AiProviderType.LOCAL_LLM,
            aiModel = "qwen3.5-2b",
            aiCustomEndpoint = "https://ollama.local/v1",
            aiFallbackProvider = AiProviderType.LOCAL_RULES,
            aiFallbackModel = "rules-v1",
            dictationProvider = AiProviderType.OPENROUTER_API,
            dictationModel = "custom-dictation",
            dictationFallbackProvider = AiProviderType.LOCAL_LLM,
            dictationFallbackModel = "fallback-stt",
            cleanupProvider = AiProviderType.LOCAL_LLM,
            cleanupModel = "clean-local",
            cleanupFallbackProvider = AiProviderType.LOCAL_RULES,
            cleanupFallbackModel = "clean-rules",
            consentedCloudProviders = setOf("GEMINI_API", "GROQ_API"),
            aiOnboardingSeen = true,
            clipboardEnabled = false,
            clipboardRetention = ClipboardRetention.HOURS_24,
            clipboardMaxItems = 45,
            screenshotSuggestionChip = false,
            clipboardSensitiveMaskedChip = false,
            clipboardAutoClearSystemSensitive = true,
            emojiScale = 30,
            candidateEmojiSuggestions = false
        )

        val json = SettingsBackupCodec.exportProfileToJson(original, profileName = "Work", appVersion = "2.9.9", exportedAtEpochMs = 123456L)
        val meta = SettingsBackupCodec.parseMetadata(json)
        assertNotNull(meta)
        assertEquals(2, meta!!.schemaVersion)
        assertEquals("Work", meta.profileName)
        assertEquals("2.9.9", meta.appVersion)

        assertFalse(json.contains("Mustermann"))
        assertFalse(json.contains("max@example.org"))
        assertFalse(json.contains("consentedCloudProviders"))
        assertFalse(json.contains("GEMINI_API"))

        val baseWithLocalSecrets = TapwingPrefs(
            personalProfile = PersonalProfile(firstName = "LocalOnly"),
            snippetUserName = "LocalOnly",
            snippetUserEmail = "local@device",
            consentedCloudProviders = setOf("LOCAL_CONSENT_TEST")
        )
        val restored = SettingsBackupCodec.importFromJson(json, base = baseWithLocalSecrets)

        // All newly covered fields match original
        assertEquals(original.voiceTwoPassPipelineEnabled, restored.voiceTwoPassPipelineEnabled)
        assertEquals(original.voiceEngine, restored.voiceEngine)
        assertEquals(original.selectedWhisperModelId, restored.selectedWhisperModelId)
        assertEquals(original.voiceCleanupPrompt, restored.voiceCleanupPrompt)
        assertEquals(original.voiceRemoveFillers, restored.voiceRemoveFillers)
        assertEquals(original.voiceAutoPunctuate, restored.voiceAutoPunctuate)
        assertEquals(original.voiceAutoBulletLists, restored.voiceAutoBulletLists)
        assertEquals(original.voiceMultilingualCodeSwitching, restored.voiceMultilingualCodeSwitching)
        assertEquals(original.voiceStrictLanguageLock, restored.voiceStrictLanguageLock)
        assertEquals(original.voiceMinimizeButton, restored.voiceMinimizeButton)
        assertEquals(original.voiceRotationGraceMs, restored.voiceRotationGraceMs)
        assertEquals(original.voiceAiPolish, restored.voiceAiPolish)
        assertEquals(original.sttPipelineMode, restored.sttPipelineMode)
        assertEquals(original.aiWritingToolsEnabled, restored.aiWritingToolsEnabled)
        assertEquals(original.selectedLlmModelId, restored.selectedLlmModelId)
        assertEquals(original.aiProvider, restored.aiProvider)
        assertEquals(original.aiModel, restored.aiModel)
        assertEquals(original.aiCustomEndpoint, restored.aiCustomEndpoint)
        assertEquals(original.aiFallbackProvider, restored.aiFallbackProvider)
        assertEquals(original.aiFallbackModel, restored.aiFallbackModel)
        assertEquals(original.dictationProvider, restored.dictationProvider)
        assertEquals(original.dictationModel, restored.dictationModel)
        assertEquals(original.cleanupProvider, restored.cleanupProvider)
        assertEquals(original.cleanupModel, restored.cleanupModel)
        assertEquals(original.inlineAutofillEnabled, restored.inlineAutofillEnabled)
        assertEquals(original.smartFillEnabled, restored.smartFillEnabled)
        assertEquals(original.smartProfileAutoLearn, restored.smartProfileAutoLearn)
        assertEquals(original.clipboardSensitiveMaskedChip, restored.clipboardSensitiveMaskedChip)
        assertEquals(original.clipboardAutoClearSystemSensitive, restored.clipboardAutoClearSystemSensitive)
        assertEquals(original.quickBarActions, restored.quickBarActions)

        // Strict exclusion check: base device consents and PII stay untouched
        assertEquals("LocalOnly", restored.personalProfile.firstName)
        assertEquals("LocalOnly", restored.snippetUserName)
        assertEquals("local@device", restored.snippetUserEmail)
        assertEquals(setOf("LOCAL_CONSENT_TEST"), restored.consentedCloudProviders)
    }

    @Test
    fun legacySchemaV1UnknownFieldsAndOutOfRangeValuesHandledCleanly() {
        val v1Json = """
            {
              "schemaVersion": 1,
              "activeLocale": "de",
              "enabledLocales": ["de", "en"],
              "keyboardScalePercent": 999,
              "emojiScale": 2,
              "unknownFutureSetting": true,
              "quickSearchEngine": "DUCKDUCKGO",
              "quickSearchEngineChosen": true,
              "themeMode": "COBALT"
            }
        """.trimIndent()
        val imported = SettingsBackupCodec.importFromJson(v1Json)
        assertEquals("de", imported.activeLocale)
        assertEquals(135, imported.keyboardScalePercent)
        assertEquals(20, imported.emojiScale)
        assertEquals(ThemeMode.COBALT, imported.themeMode)

        assertNull(SettingsBackupCodec.parseMetadata("{not valid json"))
        assertTrue(runCatching { SettingsBackupCodec.importFromJson("{not valid json") }.isFailure)
    }

    @Test
    fun profileEncryptionCodecProtectsJsonAndRejectsBadPassphrase() {
        val plain = SettingsBackupCodec.exportProfileToJson(TapwingPrefs(activeLocale = "es"), "Travel")
        assertFalse(ProfileEncryptionCodec.isEncryptedProfile(plain))

        assertTrue(ProfileEncryptionCodec.encryptProfileJson(plain, "short").isFailure)

        val encrypted = ProfileEncryptionCodec.encryptProfileJson(plain, "CorrectHorseBattery", "Travel").getOrThrow()
        assertTrue(ProfileEncryptionCodec.isEncryptedProfile(encrypted))
        assertFalse(encrypted.contains("activeLocale"))

        assertTrue(ProfileEncryptionCodec.decryptProfileJson(encrypted, "WrongPassphrase99").isFailure)

        val decrypted = ProfileEncryptionCodec.decryptProfileJson(encrypted, "CorrectHorseBattery").getOrThrow()
        assertEquals("es", SettingsBackupCodec.importFromJson(decrypted).activeLocale)
    }

    @Test
    fun namedProfileStoreAndDiffPreviewWorkAccurately() {
        val store = SettingsProfileStore(File(tempFolder.root, "profiles.json"))
        val p1 = TapwingPrefs(activeLocale = "en", themeMode = ThemeMode.SLATE, hapticFeedback = true)
        val p2 = TapwingPrefs(activeLocale = "de", themeMode = ThemeMode.AMOLED_DARK, hapticFeedback = false)

        val diff = SettingsBackupCodec.diffSettings(p1, p2)
        assertTrue(diff.any { it.key == "activeLocale" && it.oldValue == "en" && it.newValue == "de" })
        assertTrue(diff.any { it.key == "themeMode" })
        assertTrue(diff.any { it.key == "hapticFeedback" })

        val saved = store.saveProfile("Arbeit", p2, "2.9.9", nowMs = 1000L)
        assertNotNull(saved)
        assertEquals(1, store.listProfiles().size)
        assertTrue(store.renameProfile(saved!!.id, "Büro"))
        assertEquals("Büro", store.listProfiles().first().name)
        assertTrue(store.deleteProfile(saved.id))
        assertTrue(store.listProfiles().isEmpty())
    }
}
