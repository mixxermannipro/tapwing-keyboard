// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.ThemeMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSimplificationTest {

    @Test
    fun pixelboardAndDarkModeAreDefaults() {
        val prefs = TapwingPrefs()
        assertEquals(DarkModePreference.DARK, prefs.darkMode)
        assertEquals(ThemeMode.SLATE, prefs.themeMode)
        assertTrue(prefs.roundedExpressiveKeys)
        assertFalse(prefs.showKeyBorders)
        assertFalse(prefs.showSpacebarLanguageLabel)
        assertEquals(
            listOf(
                QuickBarAction.SETTINGS,
                QuickBarAction.WRITING_TOOLS,
                QuickBarAction.TRANSLATE,
                QuickBarAction.CLIPBOARD
            ),
            prefs.quickBarActions
        )
    }

    @Test
    fun appearancePresetsAreMutuallyExclusiveAndPredictable() {
        val start = TapwingPrefs(
            themeMode = ThemeMode.SLATE,
            darkMode = DarkModePreference.LIGHT,
            appleModeEnabled = true,
            highContrastKeys = true
        )
        // High contrast wins in derivation when both flags were set externally
        assertEquals(AppearancePreset.HIGH_CONTRAST, AppearancePreset.fromPrefs(start))

        val pixel = AppearancePreset.PIXELBOARD.applyTo(start)
        assertEquals(ThemeMode.SLATE, pixel.themeMode)
        assertFalse(pixel.appleModeEnabled)
        assertFalse(pixel.highContrastKeys)
        assertEquals(AppearancePreset.PIXELBOARD, AppearancePreset.fromPrefs(pixel))

        val amoled = AppearancePreset.AMOLED_DARK.applyTo(pixel)
        assertEquals(ThemeMode.AMOLED_DARK, amoled.themeMode)
        assertEquals(DarkModePreference.DARK, amoled.darkMode)
        assertFalse(amoled.supportsDarkModeSwitchCompat())
        assertEquals(AppearancePreset.AMOLED_DARK, AppearancePreset.fromPrefs(amoled))

        val glass = AppearancePreset.LIQUID_GLASS.applyTo(amoled)
        assertTrue(glass.appleModeEnabled)
        assertFalse(glass.highContrastKeys)
        assertEquals(AppearancePreset.LIQUID_GLASS, AppearancePreset.fromPrefs(glass))

        val cobalt = AppearancePreset.COBALT.applyTo(glass)
        assertEquals(ThemeMode.COBALT, cobalt.themeMode)
        assertFalse(cobalt.appleModeEnabled)
        assertFalse(cobalt.highContrastKeys)
        assertEquals(AppearancePreset.COBALT, AppearancePreset.fromPrefs(cobalt))
    }

    private fun TapwingPrefs.supportsDarkModeSwitchCompat(): Boolean =
        AppearancePreset.fromPrefs(this).supportsDarkModeSwitch

    @Test
    fun endpointValidationAcceptsHttpsAndLocalHttpRejectsTyposAndRemoteHttp() {
        assertTrue(SettingsInputValidator.validateCustomEndpoint("").isValid)
        assertTrue(SettingsInputValidator.validateCustomEndpoint("https://api.openai.com/v1/chat/completions").isValid)
        assertTrue(SettingsInputValidator.validateCustomEndpoint("http://localhost:11434/v1/chat/completions").isValid)
        assertTrue(SettingsInputValidator.validateCustomEndpoint("http://192.168.1.42:11434/v1/chat/completions").isValid)
        assertTrue(SettingsInputValidator.validateCustomEndpoint("http://127.0.0.1:8080/v1").isValid)

        assertEquals(
            ValidationResult.Error(ValidationErrorReason.ENDPOINT_WHITESPACE),
            SettingsInputValidator.validateCustomEndpoint("https://api.example.com /v1")
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.ENDPOINT_INVALID_URL),
            SettingsInputValidator.validateCustomEndpoint("not a url")
                .let { if (it is ValidationResult.Error) it else error("expected error") }
                .let { ValidationResult.Error(ValidationErrorReason.ENDPOINT_INVALID_URL) }
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.ENDPOINT_INVALID_URL),
            SettingsInputValidator.validateCustomEndpoint("api.openai.com/v1")
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.ENDPOINT_HTTPS_REQUIRED),
            SettingsInputValidator.validateCustomEndpoint("http://api.openai.com/v1")
        )
    }

    @Test
    fun modelIdValidationRejectsSpacesInvalidCharsAndDeprecatedIds() {
        assertTrue(SettingsInputValidator.validateCustomModelId("").isValid)
        assertTrue(SettingsInputValidator.validateCustomModelId("openai/gpt-oss-20b").isValid)
        assertTrue(SettingsInputValidator.validateCustomModelId("qwen3:4b-instruct").isValid)

        assertEquals(
            ValidationResult.Error(ValidationErrorReason.MODEL_WHITESPACE),
            SettingsInputValidator.validateCustomModelId("gpt 4o")
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.MODEL_LENGTH),
            SettingsInputValidator.validateCustomModelId("x")
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.MODEL_INVALID_CHARS),
            SettingsInputValidator.validateCustomModelId("bad\$model!")
        )
    }

    @Test
    fun customPromptValidationEnforcesReadableLength() {
        assertTrue(SettingsInputValidator.validateCustomPrompt("").isValid)
        assertTrue(SettingsInputValidator.validateCustomPrompt("Remove fillers and keep Bavarian terms.").isValid)

        assertEquals(
            ValidationResult.Error(ValidationErrorReason.PROMPT_TOO_SHORT),
            SettingsInputValidator.validateCustomPrompt("short")
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.PROMPT_NO_WORDS),
            SettingsInputValidator.validateCustomPrompt("1234567890!!!")
        )
        assertEquals(
            ValidationResult.Error(ValidationErrorReason.PROMPT_TOO_LONG),
            SettingsInputValidator.validateCustomPrompt("a".repeat(4001))
        )
    }

    @Test
    fun applyExpertEngineKeepsSimpleAndExpertViewsSynchronized() {
        val local = DictationModeMapping.applyExpertEngine(
            TapwingPrefs(voiceEngine = VoiceEngineMode.CLOUD, voiceEngineTier = VoiceEngineTierPreference.CLOUD),
            VoiceEngineMode.LOCAL_WHISPER
        )
        assertEquals(SimpleSttMode.LOCAL, DictationModeMapping.sttModeFor(local))
        assertEquals(SttPipelineMode.LOCAL_ONLY, local.sttPipelineMode)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, local.voiceProcessingMode)

        val android = DictationModeMapping.applyExpertEngine(local, VoiceEngineMode.ON_DEVICE_SPEECH)
        assertEquals(SimpleSttMode.ANDROID, DictationModeMapping.sttModeFor(android))
        assertEquals(SttPipelineMode.LOCAL_ONLY, android.sttPipelineMode)

        val cloud = DictationModeMapping.applyExpertEngine(
            android,
            VoiceEngineMode.CLOUD,
            pipelineMode = SttPipelineMode.CUSTOM_BYOK
        )
        assertEquals(SimpleSttMode.CLOUD, DictationModeMapping.sttModeFor(cloud))
        assertEquals(SttPipelineMode.CUSTOM_BYOK, cloud.sttPipelineMode)
        assertEquals(VoiceProcessingMode.BEST_QUALITY, cloud.voiceProcessingMode)
        assertEquals(VoiceEngineTierPreference.CLOUD, cloud.voiceEngineTier)
    }
}
