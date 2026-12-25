// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import com.tapwing.keyboard.BuildConfig
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.stt.SttPipelineMode
import org.json.JSONArray
import org.json.JSONObject

data class ProfileMetadata(
    val schemaVersion: Int,
    val profileName: String,
    val exportedAtEpochMs: Long,
    val appVersion: String
)

data class ProfileSettingChange(
    val key: String,
    val oldValue: String,
    val newValue: String
)

/**
 * Exports and imports all non-secret [TapwingPrefs] as versioned JSON profiles.
 *
 * Explicitly excluded from every export and import (never transmitted or overwritten):
 * - API keys (`SecureKeyStorage`)
 * - Cloud provider consents (`consentedCloudProviders`)
 * - Personal autofill PII (`personalProfile`, `snippetUserName`, `snippetUserEmail`)
 * - Clipboard history, learned dictionaries, and typed text
 */
object SettingsBackupCodec {

    const val BACKUP_SCHEMA_VERSION = 2

    val excludedFieldNames: Set<String> = setOf(
        "personalProfile",
        "snippetUserName",
        "snippetUserEmail",
        "consentedCloudProviders"
    )

    fun exportToJson(prefs: TapwingPrefs): String =
        exportProfileToJson(
            prefs = prefs,
            profileName = "Tapwing",
            appVersion = BuildConfig.VERSION_NAME,
            exportedAtEpochMs = System.currentTimeMillis()
        )

    fun exportProfileToJson(
        prefs: TapwingPrefs,
        profileName: String,
        appVersion: String = BuildConfig.VERSION_NAME,
        exportedAtEpochMs: Long = System.currentTimeMillis()
    ): String {
        val cleanName = profileName.trim().ifEmpty { "Tapwing" }
        val settingsObj = exportSettingsJson(prefs)
        val root = JSONObject().apply {
            put("schemaVersion", BACKUP_SCHEMA_VERSION)
            put("profileName", cleanName)
            put("exportedAtEpochMs", exportedAtEpochMs)
            put("appVersion", appVersion.trim().ifEmpty { BuildConfig.VERSION_NAME })
            put("settings", settingsObj)
        }
        return root.toString(2)
    }

    fun parseMetadata(rawJson: String): ProfileMetadata? = runCatching {
        val obj = JSONObject(rawJson)
        val schemaVersion = obj.optInt("schemaVersion", 1).coerceAtLeast(1)
        val hasSettingsEnvelope = obj.has("settings") || obj.has("activeLocale") || obj.has("themeMode")
        if (!hasSettingsEnvelope) return null
        ProfileMetadata(
            schemaVersion = schemaVersion,
            profileName = obj.optString("profileName", "Tapwing").ifBlank { "Tapwing" },
            exportedAtEpochMs = obj.optLong("exportedAtEpochMs", 0L),
            appVersion = obj.optString("appVersion", "")
        )
    }.getOrNull()

    fun exportSettingsJson(prefs: TapwingPrefs): JSONObject {
        val cleanEnabled = KeyboardLocales.parseEnabledLocales(
            KeyboardLocales.serializeEnabledLocales(prefs.enabledLocales)
        )
        val cleanActive = if (prefs.activeLocale in cleanEnabled) prefs.activeLocale else cleanEnabled.first()
        val quickActions = prefs.quickBarActions.distinct().ifEmpty { QuickBarAction.DEFAULT_ACTIONS }

        return JSONObject().apply {
            put("activeLocale", cleanActive)
            put("enabledLocales", JSONArray(cleanEnabled))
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
            put("keyboardScalePercent", prefs.keyboardScalePercent.coerceIn(75, 135))
            put("keyboardBottomLiftDp", prefs.keyboardBottomLiftDp.coerceIn(0, 48))
            put("showBottomNavBar", prefs.showBottomNavBar)
            put("longPressDelayMs", prefs.longPressDelayMs.coerceIn(150, 500))
            put("oneHandedMode", prefs.oneHandedMode.name)
            put("splitKeyboardMode", prefs.splitKeyboardMode.name)
            put("hapticFeedback", prefs.hapticFeedback)
            put("hapticIntensityPercent", prefs.hapticIntensityPercent.coerceIn(10, 100))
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
            put("proactiveUndo", prefs.proactiveUndo)
            put("smartBackspaceUndo", prefs.smartBackspaceUndo)
            put("glideTypingEnabled", prefs.glideTypingEnabled)
            put("doubleSpacePeriod", prefs.doubleSpacePeriod)
            put("learningEnabled", prefs.learningEnabled)
            put("perAppLearningEnabled", prefs.perAppLearningEnabled)
            // Only the toggle is exported: the per-app locale map itself must
            // never leave the device in backup exports (see MultilingualAndAppLocaleMemoryTest).
            put("perAppLanguageMemoryEnabled", prefs.perAppLanguageMemoryEnabled)
            put("inlineAutofillEnabled", prefs.inlineAutofillEnabled)
            put("smartFillEnabled", prefs.smartFillEnabled)
            put("smartProfileAutoLearn", prefs.smartProfileAutoLearn)
            put("profileAutoLearnNoticeSeen", prefs.profileAutoLearnNoticeSeen)
            put("incognitoMode", prefs.incognitoMode)
            put("inlineMathEnabled", prefs.inlineMathEnabled)
            put("naturalShortcutsEnabled", prefs.naturalShortcutsEnabled)
            put("swipeBackspaceDeleteWord", prefs.swipeBackspaceDeleteWord)
            put("showWritingToolsIcon", QuickBarAction.WRITING_TOOLS in quickActions)
            put("showClipboardIcon", QuickBarAction.CLIPBOARD in quickActions)
            put("quickBarActions", JSONArray(quickActions.map { it.name }))

            put("voiceMode", prefs.voiceMode.name)
            put("voiceProcessingMode", prefs.voiceProcessingMode.name)
            put("voiceTwoPassPipelineEnabled", prefs.voiceTwoPassPipelineEnabled)
            put("voiceEngine", prefs.voiceEngine.name)
            put("voiceEngineTier", prefs.voiceEngineTier.name)
            put("selectedWhisperModelId", prefs.selectedWhisperModelId)
            put("voiceCloudSendVocabulary", prefs.voiceCloudSendVocabulary)
            put("backupSettingsOnly", prefs.backupSettingsOnly)
            put("selectedAudioLlmModelId", prefs.selectedAudioLlmModelId)
            put("voiceCleanupPrompt", prefs.voiceCleanupPrompt)
            put("voiceCleanupUseSystemLanguage", prefs.voiceCleanupUseSystemLanguage)
            put("voiceRemoveFillers", prefs.voiceRemoveFillers)
            put("voiceAutoPunctuate", prefs.voiceAutoPunctuate)
            put("voiceAutoBulletLists", prefs.voiceAutoBulletLists)
            put("voiceMultilingualCodeSwitching", prefs.voiceMultilingualCodeSwitching)
            put("voiceStrictLanguageLock", prefs.voiceStrictLanguageLock)
            put("voiceCloudSendContext", prefs.voiceCloudSendContext)
            put("voiceMinimizeButton", prefs.voiceMinimizeButton)
            put("voiceRotationGraceMs", prefs.voiceRotationGraceMs.coerceIn(500L, 4000L))
            put("voiceAiPolish", prefs.voiceAiPolish)
            put("voiceSilenceAutoStop", prefs.voiceSilenceAutoStop.name)
            put("voiceOnboardingSeen", prefs.voiceOnboardingSeen)
            put("sttPipelineMode", prefs.sttPipelineMode.name)
            put("dialectProfile", prefs.dialectProfile.name)
            put("bavarianTypingEnabled", prefs.bavarianTypingEnabled)

            put("aiWritingToolsEnabled", prefs.aiWritingToolsEnabled)
            put("selectedLlmModelId", prefs.selectedLlmModelId)
            put("aiProvider", prefs.aiProvider.name)
            put("aiModel", prefs.aiModel)
            put("aiCustomEndpoint", prefs.aiCustomEndpoint)
            put("aiFallbackProvider", prefs.aiFallbackProvider.name)
            put("aiFallbackModel", prefs.aiFallbackModel)
            put("dictationProvider", prefs.dictationProvider.name)
            put("dictationModel", prefs.dictationModel)
            put("dictationFallbackProvider", prefs.dictationFallbackProvider.name)
            put("dictationFallbackModel", prefs.dictationFallbackModel)
            put("cleanupProvider", prefs.cleanupProvider.name)
            put("cleanupModel", prefs.cleanupModel)
            put("cleanupFallbackProvider", prefs.cleanupFallbackProvider.name)
            put("cleanupFallbackModel", prefs.cleanupFallbackModel)
            put("aiOnboardingSeen", prefs.aiOnboardingSeen)

            put("clipboardEnabled", prefs.clipboardEnabled)
            put("clipboardRetention", prefs.clipboardRetention.name)
            put("clipboardMaxItems", prefs.clipboardMaxItems.coerceIn(20, 200))
            put("screenshotSuggestionChip", prefs.screenshotSuggestionChip)
            put("clipboardSensitiveMaskedChip", prefs.clipboardSensitiveMaskedChip)
            put("clipboardAutoClearSystemSensitive", prefs.clipboardAutoClearSystemSensitive)

            put("emojiScale", prefs.emojiScale.coerceIn(20, 34))
            put("candidateEmojiSuggestions", prefs.candidateEmojiSuggestions)
        }
    }

    fun exportCanonicalFieldMap(prefs: TapwingPrefs): Map<String, Any> {
        val obj = exportSettingsJson(prefs)
        return buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, obj.get(key))
            }
        }
    }

    fun importFromJson(rawJson: String, base: TapwingPrefs = TapwingPrefs()): TapwingPrefs {
        val root = JSONObject(rawJson)
        val obj = root.optJSONObject("settings") ?: root
        return applySettingsJson(obj, base)
    }

    fun applySettingsJson(obj: JSONObject, base: TapwingPrefs = TapwingPrefs()): TapwingPrefs {
        val localesArray = obj.optJSONArray("enabledLocales")
        val enabledLocales = if (localesArray != null && localesArray.length() > 0) {
            buildList {
                for (i in 0 until localesArray.length()) {
                    val code = localesArray.optString(i).trim()
                    if (code.isNotEmpty()) add(KeyboardLocales.normalizeLocaleCode(code))
                }
            }.distinct().ifEmpty { base.enabledLocales }
        } else base.enabledLocales

        val activeLocale = obj.optString("activeLocale", base.activeLocale)
            .takeIf { it.isNotBlank() }
            ?.let(KeyboardLocales::normalizeLocaleCode)
            ?: base.activeLocale

        val quickBarArray = obj.optJSONArray("quickBarActions")
        val quickBarActions = if (quickBarArray != null && quickBarArray.length() > 0) {
            buildList {
                for (i in 0 until quickBarArray.length()) {
                    runCatching { QuickBarAction.valueOf(quickBarArray.optString(i)) }
                        .getOrNull()?.let(::add)
                }
            }.distinct().ifEmpty { base.quickBarActions }
        } else if (obj.has("showWritingToolsIcon") || obj.has("showClipboardIcon") || obj.has("showScanTextIcon")) {
            QuickBarAction.fromLegacyToggles(
                showWritingTools = obj.optBoolean("showWritingToolsIcon", QuickBarAction.WRITING_TOOLS in base.quickBarActions),
                showClipboard = obj.optBoolean("showClipboardIcon", QuickBarAction.CLIPBOARD in base.quickBarActions),
                showScanText = obj.optBoolean("showScanTextIcon", false)
            )
        } else {
            base.quickBarActions
        }

        val voiceEngine = parseEnum(obj.optString("voiceEngine"), base.voiceEngine)
        val voiceEngineTier = parseEnum(obj.optString("voiceEngineTier"), base.voiceEngineTier)
        val hasExplicitAiProvider = obj.has("aiProvider") && !obj.isNull("aiProvider")
        val aiProvider = parseEnum(obj.optString("aiProvider"), base.aiProvider)
        val aiFallbackProvider = parseEnum(obj.optString("aiFallbackProvider"), base.aiFallbackProvider)
        val dictationProvider = if (obj.has("dictationProvider") && !obj.isNull("dictationProvider")) {
            TapwingPreferencesRepository.resolveLegacyDictationProvider(
                obj.optString("dictationProvider"),
                aiProvider
            )
        } else if (hasExplicitAiProvider) {
            TapwingPreferencesRepository.resolveLegacyDictationProvider(null, aiProvider)
        } else {
            base.dictationProvider
        }
        val dictationFallbackProvider = parseEnum(obj.optString("dictationFallbackProvider"), base.dictationFallbackProvider)
        val cleanupProvider = if (obj.has("cleanupProvider") && !obj.isNull("cleanupProvider")) {
            TapwingPreferencesRepository.resolveLegacyCleanupProvider(
                obj.optString("cleanupProvider"),
                aiProvider
            )
        } else if (hasExplicitAiProvider) {
            TapwingPreferencesRepository.resolveLegacyCleanupProvider(null, aiProvider)
        } else {
            base.cleanupProvider
        }
        val cleanupFallbackProvider = parseEnum(obj.optString("cleanupFallbackProvider"), base.cleanupFallbackProvider)
        val explicitSttPipelineMode = if (obj.has("sttPipelineMode") && !obj.isNull("sttPipelineMode")) {
            parseEnumOrNull<SttPipelineMode>(obj.optString("sttPipelineMode"))
        } else {
            null
        }
        val voiceAiPolish = obj.optBoolean("voiceAiPolish", base.voiceAiPolish)
        val rawAiModel = if (obj.has("aiModel") && !obj.isNull("aiModel")) obj.optString("aiModel", base.aiModel) else base.aiModel
        val rawAiFallbackModel = if (obj.has("aiFallbackModel") && !obj.isNull("aiFallbackModel")) obj.optString("aiFallbackModel", "") else base.aiFallbackModel
        val rawDictationModel = if (obj.has("dictationModel") && !obj.isNull("dictationModel")) obj.optString("dictationModel", base.dictationModel) else base.dictationModel
        val rawDictationFallbackModel = if (obj.has("dictationFallbackModel") && !obj.isNull("dictationFallbackModel")) obj.optString("dictationFallbackModel", "") else base.dictationFallbackModel
        val explicitCleanupModel = if (obj.has("cleanupModel") && !obj.isNull("cleanupModel")) obj.optString("cleanupModel", "") else null
        val explicitAiModelForCleanup = if (obj.has("aiModel") && !obj.isNull("aiModel")) obj.optString("aiModel", "") else null
        val rawCleanupFallbackModel = if (obj.has("cleanupFallbackModel") && !obj.isNull("cleanupFallbackModel")) obj.optString("cleanupFallbackModel", "") else base.cleanupFallbackModel

        return base.copy(
            activeLocale = activeLocale,
            enabledLocales = if (activeLocale in enabledLocales) enabledLocales else listOf(activeLocale) + enabledLocales,
            appUiLocale = obj.optString("appUiLocale", base.appUiLocale).ifBlank { base.appUiLocale },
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
            hapticIntensityPercent = obj.optInt("hapticIntensityPercent", base.hapticIntensityPercent).coerceIn(10, 100),
            soundOnKeypress = obj.optBoolean("soundOnKeypress", base.soundOnKeypress),

            themeMode = if (obj.has("themeMode")) TapwingPreferencesRepository.parseThemeMode(obj.optString("themeMode")) else base.themeMode,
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
            proactiveUndo = obj.optBoolean("proactiveUndo", base.proactiveUndo),
            smartBackspaceUndo = obj.optBoolean("smartBackspaceUndo", base.smartBackspaceUndo),
            glideTypingEnabled = obj.optBoolean("glideTypingEnabled", base.glideTypingEnabled),
            doubleSpacePeriod = obj.optBoolean("doubleSpacePeriod", base.doubleSpacePeriod),
            learningEnabled = obj.optBoolean("learningEnabled", base.learningEnabled),
            perAppLearningEnabled = obj.optBoolean("perAppLearningEnabled", base.perAppLearningEnabled),
            perAppLanguageMemoryEnabled = obj.optBoolean("perAppLanguageMemoryEnabled", base.perAppLanguageMemoryEnabled),
            inlineAutofillEnabled = obj.optBoolean("inlineAutofillEnabled", base.inlineAutofillEnabled),
            smartFillEnabled = obj.optBoolean("smartFillEnabled", base.smartFillEnabled),
            smartProfileAutoLearn = obj.optBoolean("smartProfileAutoLearn", base.smartProfileAutoLearn),
            profileAutoLearnNoticeSeen = obj.optBoolean("profileAutoLearnNoticeSeen", base.profileAutoLearnNoticeSeen),
            // Personal PII stays strictly bound to `base` and is never overwritten from profiles
            personalProfile = base.personalProfile,
            incognitoMode = obj.optBoolean("incognitoMode", base.incognitoMode),
            snippetUserName = base.snippetUserName,
            snippetUserEmail = base.snippetUserEmail,
            inlineMathEnabled = obj.optBoolean("inlineMathEnabled", base.inlineMathEnabled),
            naturalShortcutsEnabled = obj.optBoolean("naturalShortcutsEnabled", base.naturalShortcutsEnabled),
            swipeBackspaceDeleteWord = obj.optBoolean("swipeBackspaceDeleteWord", base.swipeBackspaceDeleteWord),
            quickBarActions = quickBarActions,

            voiceMode = if (obj.has("voiceMode")) TapwingPreferencesRepository.parseVoiceDictationMode(obj.optString("voiceMode")) else base.voiceMode,
            voiceProcessingMode = TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = if (obj.has("voiceProcessingMode") && !obj.isNull("voiceProcessingMode")) obj.optString("voiceProcessingMode") else null,
                voiceEngine = voiceEngine,
                voiceEngineTier = voiceEngineTier,
                cleanupProvider = cleanupProvider,
                voiceAiPolish = voiceAiPolish,
                sttPipelineMode = explicitSttPipelineMode
            ),
            voiceTwoPassPipelineEnabled = obj.optBoolean("voiceTwoPassPipelineEnabled", base.voiceTwoPassPipelineEnabled),
            voiceEngine = voiceEngine,
            voiceEngineTier = voiceEngineTier,
            selectedWhisperModelId = obj.optString("selectedWhisperModelId", base.selectedWhisperModelId).ifBlank { base.selectedWhisperModelId },
            selectedAudioLlmModelId = obj.optString("selectedAudioLlmModelId", base.selectedAudioLlmModelId).ifBlank { base.selectedAudioLlmModelId },
            voiceCleanupPrompt = if (obj.has("voiceCleanupPrompt")) obj.optString("voiceCleanupPrompt", "") else base.voiceCleanupPrompt,
            voiceCleanupUseSystemLanguage = obj.optBoolean("voiceCleanupUseSystemLanguage", base.voiceCleanupUseSystemLanguage),
            voiceRemoveFillers = obj.optBoolean("voiceRemoveFillers", base.voiceRemoveFillers),
            voiceAutoPunctuate = obj.optBoolean("voiceAutoPunctuate", base.voiceAutoPunctuate),
            voiceAutoBulletLists = obj.optBoolean("voiceAutoBulletLists", base.voiceAutoBulletLists),
            voiceMultilingualCodeSwitching = obj.optBoolean("voiceMultilingualCodeSwitching", base.voiceMultilingualCodeSwitching),
            voiceStrictLanguageLock = obj.optBoolean("voiceStrictLanguageLock", base.voiceStrictLanguageLock),
            voiceCloudSendContext = obj.optBoolean("voiceCloudSendContext", base.voiceCloudSendContext),
            voiceMinimizeButton = obj.optBoolean("voiceMinimizeButton", base.voiceMinimizeButton),
            voiceRotationGraceMs = obj.optLong("voiceRotationGraceMs", base.voiceRotationGraceMs).coerceIn(500L, 4000L),
            voiceAiPolish = voiceAiPolish,
            voiceSilenceAutoStop = parseEnum(obj.optString("voiceSilenceAutoStop"), base.voiceSilenceAutoStop),
            voiceOnboardingSeen = obj.optBoolean("voiceOnboardingSeen", base.voiceOnboardingSeen),
            sttPipelineMode = explicitSttPipelineMode ?: base.sttPipelineMode,
            dialectProfile = parseEnum(obj.optString("dialectProfile"), base.dialectProfile),
            bavarianTypingEnabled = obj.optBoolean("bavarianTypingEnabled", base.bavarianTypingEnabled),

            aiWritingToolsEnabled = obj.optBoolean("aiWritingToolsEnabled", base.aiWritingToolsEnabled),
            selectedLlmModelId = obj.optString("selectedLlmModelId", base.selectedLlmModelId).ifBlank { base.selectedLlmModelId },
            aiProvider = aiProvider,
            aiModel = AiModelCatalog.migrateDeprecatedModelId(aiProvider, rawAiModel, isAudio = false),
            aiCustomEndpoint = if (obj.has("aiCustomEndpoint")) obj.optString("aiCustomEndpoint", "") else base.aiCustomEndpoint,
            aiFallbackProvider = aiFallbackProvider,
            aiFallbackModel = AiModelCatalog.migrateDeprecatedModelId(aiFallbackProvider, rawAiFallbackModel, isAudio = false),
            dictationProvider = dictationProvider,
            dictationModel = AiModelCatalog.migrateDeprecatedModelId(dictationProvider, rawDictationModel, isAudio = true),
            dictationFallbackProvider = dictationFallbackProvider,
            dictationFallbackModel = AiModelCatalog.migrateDeprecatedModelId(dictationFallbackProvider, rawDictationFallbackModel, isAudio = true),
            cleanupProvider = cleanupProvider,
            cleanupModel = if (explicitCleanupModel != null || explicitAiModelForCleanup != null) {
                TapwingPreferencesRepository.resolveLegacyCleanupModel(
                    explicitModel = explicitCleanupModel,
                    aiModel = explicitAiModelForCleanup,
                    cleanupProvider = cleanupProvider
                )
            } else {
                base.cleanupModel
            },
            cleanupFallbackProvider = cleanupFallbackProvider,
            cleanupFallbackModel = AiModelCatalog.migrateDeprecatedModelId(cleanupFallbackProvider, rawCleanupFallbackModel, isAudio = false),
            // Cloud consents stay bound to this specific device and never sync/import automatically
            consentedCloudProviders = base.consentedCloudProviders,
            aiOnboardingSeen = obj.optBoolean("aiOnboardingSeen", base.aiOnboardingSeen),

            clipboardEnabled = obj.optBoolean("clipboardEnabled", base.clipboardEnabled),
            clipboardRetention = parseEnum(obj.optString("clipboardRetention"), base.clipboardRetention),
            clipboardMaxItems = obj.optInt("clipboardMaxItems", base.clipboardMaxItems).coerceIn(20, 200),
            screenshotSuggestionChip = obj.optBoolean("screenshotSuggestionChip", base.screenshotSuggestionChip),
            clipboardSensitiveMaskedChip = obj.optBoolean("clipboardSensitiveMaskedChip", base.clipboardSensitiveMaskedChip),
            clipboardAutoClearSystemSensitive = obj.optBoolean("clipboardAutoClearSystemSensitive", base.clipboardAutoClearSystemSensitive),

            emojiScale = obj.optInt("emojiScale", base.emojiScale).coerceIn(20, 34),
            candidateEmojiSuggestions = obj.optBoolean("candidateEmojiSuggestions", base.candidateEmojiSuggestions),
            voiceCloudSendVocabulary = obj.optBoolean("voiceCloudSendVocabulary", base.voiceCloudSendVocabulary),
            backupSettingsOnly = obj.optBoolean("backupSettingsOnly", base.backupSettingsOnly)
        )
    }

    fun applySettingsMap(values: Map<String, Any>, base: TapwingPrefs = TapwingPrefs()): TapwingPrefs {
        val obj = JSONObject()
        values.forEach { (key, value) -> obj.put(key, value) }
        return applySettingsJson(obj, base)
    }

    fun diffSettings(current: TapwingPrefs, incoming: TapwingPrefs): List<ProfileSettingChange> {
        val beforeObj = exportSettingsJson(current)
        val afterObj = exportSettingsJson(incoming)
        val changes = mutableListOf<ProfileSettingChange>()
        val keys = beforeObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val oldVal = formatFieldValue(beforeObj.opt(key))
            val newVal = formatFieldValue(afterObj.opt(key))
            if (oldVal != newVal) {
                changes += ProfileSettingChange(key = key, oldValue = oldVal, newValue = newVal)
            }
        }
        return changes.sortedBy { it.key }
    }

    private fun formatFieldValue(value: Any?): String = when (value) {
        null -> ""
        is JSONArray -> buildList {
            for (i in 0 until value.length()) add(value.optString(i))
        }.joinToString(", ")
        else -> value.toString()
    }

    private inline fun <reified T : Enum<T>> parseEnumOrNull(raw: String?): T? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.trim()
        return enumValues<T>().firstOrNull { it.name == normalized }
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T =
        parseEnumOrNull<T>(raw) ?: fallback
}
