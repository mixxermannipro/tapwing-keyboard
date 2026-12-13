// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Exports and imports non-secret [TapwingPrefs] as JSON for device migration/backup.
 * Explicitly excludes API keys, cloud consent flags, and personal profile PII.
 */
object SettingsBackupCodec {

    private const val BACKUP_SCHEMA_VERSION = 1

    fun exportToJson(prefs: TapwingPrefs): String {
        val root = JSONObject().apply {
            put("schemaVersion", BACKUP_SCHEMA_VERSION)
            put("activeLocale", prefs.activeLocale)
            put("enabledLocales", JSONArray(prefs.enabledLocales))
            put("appUiLocale", prefs.appUiLocale)
            put("multilingualPredictions", prefs.multilingualPredictions)
            put("showNumberRow", prefs.showNumberRow)
            put("showGermanUmlautKeys", prefs.showGermanUmlautKeys)
            put("showSpacebarLanguageLabel", prefs.showSpacebarLanguageLabel)
            put("enterKeyAlwaysNewline", prefs.enterKeyAlwaysNewline)
            put("roundedExpressiveKeys", prefs.roundedExpressiveKeys)
            put("showKeyBorders", prefs.showKeyBorders)
            put("showKeyPopupPreview", prefs.showKeyPopupPreview)
            put("keyboardHeight", prefs.keyboardHeight.name)
            put("keyboardScalePercent", prefs.keyboardScalePercent)
            put("keyboardBottomLiftDp", prefs.keyboardBottomLiftDp)
            put("showBottomNavBar", prefs.showBottomNavBar)
            put("longPressDelayMs", prefs.longPressDelayMs)
            put("oneHandedMode", prefs.oneHandedMode.name)
            put("splitKeyboardMode", prefs.splitKeyboardMode.name)
            put("hapticFeedback", prefs.hapticFeedback)
            put("soundOnKeypress", prefs.soundOnKeypress)
            put("themeMode", prefs.themeMode.name)
            put("darkMode", prefs.darkMode.name)
            put("appleModeEnabled", prefs.appleModeEnabled)
            put("customBackgroundDimPercent", prefs.customBackgroundDimPercent)
            put("initialOnboardingCompleted", prefs.initialOnboardingCompleted)
            put("highContrastKeys", prefs.highContrastKeys)
            put("largeKeyLabels", prefs.largeKeyLabels)
            put("autoCorrect", prefs.autoCorrect)
            put("autoCapitalize", prefs.autoCapitalize)
            put("blockOffensiveWords", prefs.blockOffensiveWords)
            put("spellGrammarChips", prefs.spellGrammarChips)
            put("doubleSpacePeriod", prefs.doubleSpacePeriod)
            put("smartBackspaceUndo", prefs.smartBackspaceUndo)
            put("proactiveUndo", prefs.proactiveUndo)
            put("glideTypingEnabled", prefs.glideTypingEnabled)
            put("swipeBackspaceDeleteWord", prefs.swipeBackspaceDeleteWord)
            put("inlineMathEnabled", prefs.inlineMathEnabled)
            put("learningEnabled", prefs.learningEnabled)
            put("perAppLearningEnabled", prefs.perAppLearningEnabled)
            put("clipboardEnabled", prefs.clipboardEnabled)
            put("clipboardRetention", prefs.clipboardRetention.name)
            put("clipboardMaxItems", prefs.clipboardMaxItems)
            put("screenshotSuggestionChip", prefs.screenshotSuggestionChip)
            put("emojiScale", prefs.emojiScale)
            put("candidateEmojiSuggestions", prefs.candidateEmojiSuggestions)
            put("dialectProfile", prefs.dialectProfile.name)
            put("bavarianTypingEnabled", prefs.bavarianTypingEnabled)
            put("voiceMode", prefs.voiceMode.name)
            put("voiceProcessingMode", prefs.voiceProcessingMode.name)
            put("voiceEngineTier", prefs.voiceEngineTier.name)
            put("voiceCloudSendContext", prefs.voiceCloudSendContext)
            put("voiceCloudSendVocabulary", prefs.voiceCloudSendVocabulary)
            put("backupSettingsOnly", prefs.backupSettingsOnly)
            put("quickSearchEngineChosen", prefs.quickSearchEngineChosen)
            put("selectedAudioLlmModelId", prefs.selectedAudioLlmModelId)
            put("quickBarActions", JSONArray(prefs.quickBarActions.map { it.name }))
        }
        return root.toString(2)
    }

    fun importFromJson(rawJson: String, base: TapwingPrefs = TapwingPrefs()): TapwingPrefs {
        val obj = JSONObject(rawJson)
        val localesArray = obj.optJSONArray("enabledLocales")
        val enabledLocales = if (localesArray != null && localesArray.length() > 0) {
            buildList {
                for (i in 0 until localesArray.length()) {
                    val code = localesArray.optString(i).trim()
                    if (code.isNotEmpty()) add(KeyboardLocales.normalizeLocaleCode(code))
                }
            }.distinct().ifEmpty { base.enabledLocales }
        } else base.enabledLocales

        val quickBarArray = obj.optJSONArray("quickBarActions")
        val quickBarActions = if (quickBarArray != null && quickBarArray.length() > 0) {
            buildList {
                for (i in 0 until quickBarArray.length()) {
                    runCatching { QuickBarAction.valueOf(quickBarArray.optString(i)) }
                        .getOrNull()?.let(::add)
                }
            }.distinct().ifEmpty { base.quickBarActions }
        } else base.quickBarActions

        val activeLocale = obj.optString("activeLocale", base.activeLocale)
            .takeIf { it.isNotBlank() }
            ?.let(KeyboardLocales::normalizeLocaleCode)
            ?: base.activeLocale

        return base.copy(
            activeLocale = activeLocale,
            enabledLocales = if (activeLocale in enabledLocales) enabledLocales else listOf(activeLocale) + enabledLocales,
            appUiLocale = obj.optString("appUiLocale", base.appUiLocale),
            multilingualPredictions = obj.optBoolean("multilingualPredictions", base.multilingualPredictions),
            showNumberRow = obj.optBoolean("showNumberRow", base.showNumberRow),
            showGermanUmlautKeys = obj.optBoolean("showGermanUmlautKeys", base.showGermanUmlautKeys),
            showSpacebarLanguageLabel = obj.optBoolean("showSpacebarLanguageLabel", base.showSpacebarLanguageLabel),
            enterKeyAlwaysNewline = obj.optBoolean("enterKeyAlwaysNewline", base.enterKeyAlwaysNewline),
            roundedExpressiveKeys = obj.optBoolean("roundedExpressiveKeys", base.roundedExpressiveKeys),
            showKeyBorders = obj.optBoolean("showKeyBorders", base.showKeyBorders),
            showKeyPopupPreview = obj.optBoolean("showKeyPopupPreview", base.showKeyPopupPreview),
            keyboardHeight = parseEnum(obj.optString("keyboardHeight"), base.keyboardHeight),
            keyboardScalePercent = obj.optInt("keyboardScalePercent", base.keyboardScalePercent).coerceIn(75, 135),
            keyboardBottomLiftDp = obj.optInt("keyboardBottomLiftDp", base.keyboardBottomLiftDp).coerceIn(0, 48),
            showBottomNavBar = obj.optBoolean("showBottomNavBar", base.showBottomNavBar),
            longPressDelayMs = obj.optInt("longPressDelayMs", base.longPressDelayMs).coerceIn(150, 500),
            oneHandedMode = parseEnum(obj.optString("oneHandedMode"), base.oneHandedMode),
            splitKeyboardMode = parseEnum(obj.optString("splitKeyboardMode"), base.splitKeyboardMode),
            hapticFeedback = obj.optBoolean("hapticFeedback", base.hapticFeedback),
            soundOnKeypress = obj.optBoolean("soundOnKeypress", base.soundOnKeypress),
            themeMode = parseEnum(obj.optString("themeMode"), base.themeMode),
            darkMode = parseEnum(obj.optString("darkMode"), base.darkMode),
            appleModeEnabled = obj.optBoolean("appleModeEnabled", base.appleModeEnabled),
            customBackgroundDimPercent = obj.optInt("customBackgroundDimPercent", base.customBackgroundDimPercent).coerceIn(30, 85),
            initialOnboardingCompleted = obj.optBoolean("initialOnboardingCompleted", base.initialOnboardingCompleted),
            highContrastKeys = obj.optBoolean("highContrastKeys", base.highContrastKeys),
            largeKeyLabels = obj.optBoolean("largeKeyLabels", base.largeKeyLabels),
            autoCorrect = obj.optBoolean("autoCorrect", base.autoCorrect),
            autoCapitalize = obj.optBoolean("autoCapitalize", base.autoCapitalize),
            blockOffensiveWords = obj.optBoolean("blockOffensiveWords", base.blockOffensiveWords),
            spellGrammarChips = obj.optBoolean("spellGrammarChips", base.spellGrammarChips),
            doubleSpacePeriod = obj.optBoolean("doubleSpacePeriod", base.doubleSpacePeriod),
            smartBackspaceUndo = obj.optBoolean("smartBackspaceUndo", base.smartBackspaceUndo),
            proactiveUndo = obj.optBoolean("proactiveUndo", base.proactiveUndo),
            glideTypingEnabled = obj.optBoolean("glideTypingEnabled", base.glideTypingEnabled),
            swipeBackspaceDeleteWord = obj.optBoolean("swipeBackspaceDeleteWord", base.swipeBackspaceDeleteWord),
            inlineMathEnabled = obj.optBoolean("inlineMathEnabled", base.inlineMathEnabled),
            learningEnabled = obj.optBoolean("learningEnabled", base.learningEnabled),
            perAppLearningEnabled = obj.optBoolean("perAppLearningEnabled", base.perAppLearningEnabled),
            clipboardEnabled = obj.optBoolean("clipboardEnabled", base.clipboardEnabled),
            clipboardRetention = parseEnum(obj.optString("clipboardRetention"), base.clipboardRetention),
            clipboardMaxItems = obj.optInt("clipboardMaxItems", base.clipboardMaxItems).coerceIn(20, 200),
            screenshotSuggestionChip = obj.optBoolean("screenshotSuggestionChip", base.screenshotSuggestionChip),
            emojiScale = obj.optInt("emojiScale", base.emojiScale).coerceIn(20, 34),
            candidateEmojiSuggestions = obj.optBoolean("candidateEmojiSuggestions", base.candidateEmojiSuggestions),
            dialectProfile = parseEnum(obj.optString("dialectProfile"), base.dialectProfile),
            bavarianTypingEnabled = obj.optBoolean("bavarianTypingEnabled", base.bavarianTypingEnabled),
            voiceMode = if (obj.has("voiceMode")) TapwingPreferencesRepository.parseVoiceDictationMode(obj.optString("voiceMode")) else base.voiceMode,
            voiceProcessingMode = TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = if (obj.has("voiceProcessingMode")) obj.optString("voiceProcessingMode") else null,
                voiceEngine = parseEnum(obj.optString("voiceEngine"), base.voiceEngine),
                voiceEngineTier = parseEnum(obj.optString("voiceEngineTier"), base.voiceEngineTier),
                cleanupProvider = base.cleanupProvider,
                voiceAiPolish = base.voiceAiPolish
            ),
            voiceEngineTier = parseEnum(obj.optString("voiceEngineTier"), base.voiceEngineTier),
            voiceCloudSendContext = obj.optBoolean("voiceCloudSendContext", base.voiceCloudSendContext),
            voiceCloudSendVocabulary = obj.optBoolean("voiceCloudSendVocabulary", base.voiceCloudSendVocabulary),
            backupSettingsOnly = obj.optBoolean("backupSettingsOnly", base.backupSettingsOnly),
            quickSearchEngineChosen = obj.optBoolean("quickSearchEngineChosen", base.quickSearchEngineChosen),
            selectedAudioLlmModelId = obj.optString("selectedAudioLlmModelId", base.selectedAudioLlmModelId).ifBlank { base.selectedAudioLlmModelId },
            quickBarActions = quickBarActions
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }
}
