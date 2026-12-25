// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.UserManager
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudProviderPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import java.io.IOException

enum class KeyboardHeightMode(val rowHeightDp: Int, val defaultScalePercent: Int) {
    COMPACT(44, 88),
    NORMAL(48, 100),
    TALL(56, 116)
}

enum class ThemeMode {
    SLATE,
    EXPRESSIVE_LAVENDER,
    DYNAMIC,
    COBALT,
    AMOLED_DARK
}

enum class DarkModePreference {
    SYSTEM,
    LIGHT,
    DARK
}

enum class OneHandedMode {
    OFF,
    LEFT,
    RIGHT
}

enum class SplitKeyboardMode {
    OFF,
    AUTO,
    ALWAYS
}

enum class VoiceDictationMode {
    VERBATIM,
    NATURAL_CLEANUP,
    CONCISE
}

/** Silence auto-stop for hands-free dictation (Issue #321). OFF never stops. */
enum class SilenceAutoStop(val timeoutMs: Long) {
    OFF(0L),
    SECONDS_3(3_000L),
    SECONDS_6(6_000L),
    SECONDS_10(10_000L)
}

/**
 * Simplified consumer-facing processing mode for voice dictation.
 * Legacy technical keys ([VoiceEngineMode], [VoiceEngineTierPreference], [AiProviderType])
 * remain intact for backward compatibility and instant rollback.
 */
enum class VoiceProcessingMode {
    AUTOMATIC,
    OFFLINE_ONLY,
    BEST_QUALITY
}

enum class VoiceEngineTierPreference {
    AUTO,
    LOCAL_BASIC,
    LOCAL_PLUS,
    LOCAL_AUDIO_LLM,
    GEMINI_NANO,
    CLOUD
}

enum class DialectProfile(val promptLabel: String) {
    STANDARD("Standard"),
    BAVARIAN("Bavarian (Bairisch)"),
    AUSTRIAN("Austrian German"),
    SWISS_GERMAN("Swiss German (Schweizerdeutsch)"),
    SWABIAN("Swabian (Schwäbisch)"),
    FRANCONIAN("Franconian (Fränkisch)")
}

enum class VoiceEngineMode {
    AUTO_LOCAL_FIRST,
    LOCAL_WHISPER,
    ON_DEVICE_SPEECH,
    CLOUD,
    GEMINI_LIVE,
    SYSTEM_SPEECH;

    val usesCloudAudio: Boolean get() = this == CLOUD || this == GEMINI_LIVE
}

enum class AiProviderType {
    LOCAL_RULES,
    LOCAL_LLM,
    GEMINI_NANO,
    GROQ_API,
    GEMINI_API,
    OPENROUTER_API,
    XAI_API,
    OPENAI_COMPATIBLE
}

enum class ClipboardRetention(val durationMs: Long) {
    HOUR_1(60L * 60L * 1000L),
    HOURS_24(24L * 60L * 60L * 1000L),
    DAYS_7(7L * 24L * 60L * 60L * 1000L),
    DAYS_30(30L * 24L * 60L * 60L * 1000L),
    NEVER(-1L)
}

fun defaultActiveLocale(systemLanguage: String = java.util.Locale.getDefault().language): String {
    val lang = systemLanguage.lowercase(java.util.Locale.ROOT).trim()
    val supported = KeyboardLocales.allTypingLocales.firstOrNull { it.baseLanguage == lang || it.code == lang }
    return supported?.code ?: "en"
}

fun defaultEnabledLocales(primaryLocale: String = defaultActiveLocale()): List<String> {
    val secondary = if (KeyboardLocales.baseLang(primaryLocale) == "en") "de" else "en"
    return listOf(primaryLocale, secondary).distinct()
}

@Immutable
data class TapwingPrefs(
    val activeLocale: String = defaultActiveLocale(),
    val enabledLocales: List<String> = defaultEnabledLocales(activeLocale),
    val appUiLocale: String = "system",
    val multilingualPredictions: Boolean = true,
    val showNumberRow: Boolean = true,
    val showGermanUmlautKeys: Boolean = false,
    val showSpacebarLanguageLabel: Boolean = false,
    val enterKeyAlwaysNewline: Boolean = false,
    val roundedExpressiveKeys: Boolean = true,
    val showKeyBorders: Boolean = false,
    val showKeyPopupPreview: Boolean = true,
    val keyboardHeight: KeyboardHeightMode = KeyboardHeightMode.NORMAL,
    val keyboardScalePercent: Int = 100,
    val keyboardBottomLiftDp: Int = 0,
    val showBottomNavBar: Boolean = true,
    val longPressDelayMs: Int = 280,
    val oneHandedMode: OneHandedMode = OneHandedMode.OFF,
    val splitKeyboardMode: SplitKeyboardMode = SplitKeyboardMode.AUTO,
    val floatingKeyboardEnabled: Boolean = false,
    val floatingKeyboardWidthPercent: Int = 80,
    val floatingKeyboardOffsetXDp: Int = 0,
    val floatingKeyboardOffsetYDp: Int = 0,
    val hapticFeedback: Boolean = true,
    val hapticIntensityPercent: Int = 100,
    val soundOnKeypress: Boolean = false,

    val themeMode: ThemeMode = ThemeMode.SLATE,
    val darkMode: DarkModePreference = DarkModePreference.DARK,
    val appleModeEnabled: Boolean = false,
    val customBackgroundImagePath: String = "",
    val customBackgroundDimPercent: Int = 55,
    val initialOnboardingCompleted: Boolean = false,

    val autoCorrect: Boolean = true,
    val autoCapitalize: Boolean = true,
    val blockOffensiveWords: Boolean = true,
    val spellGrammarChips: Boolean = true,
    val proactiveUndo: Boolean = true,
    val smartBackspaceUndo: Boolean = true,
    val glideTypingEnabled: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val learningEnabled: Boolean = true,
    val perAppLearningEnabled: Boolean = true,
    val perAppLanguageMemoryEnabled: Boolean = true,
    val perAppLocaleMap: Map<String, String> = emptyMap(),
    val inlineAutofillEnabled: Boolean = true,
    val smartFillEnabled: Boolean = true,
    val smartProfileAutoLearn: Boolean = false,
    val profileAutoLearnNoticeSeen: Boolean = false,
    val personalProfile: PersonalProfile = PersonalProfile(),
    val incognitoMode: Boolean = false,
    val snippetUserName: String = "",
    val snippetUserEmail: String = "",
    val inlineMathEnabled: Boolean = true,
    val naturalShortcutsEnabled: Boolean = true,
    val swipeBackspaceDeleteWord: Boolean = true,
    val quickBarActions: List<QuickBarAction> = QuickBarAction.DEFAULT_ACTIONS,

    val voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
    val voiceProcessingMode: VoiceProcessingMode = VoiceProcessingMode.AUTOMATIC,
    val voiceTwoPassPipelineEnabled: Boolean = com.tapwing.keyboard.voice.VoicePipelineFeatureFlags.DEFAULT_TWO_PASS_PIPELINE_ENABLED,
    val voiceEngine: VoiceEngineMode = VoiceEngineMode.AUTO_LOCAL_FIRST,
    val voiceEngineTier: VoiceEngineTierPreference = VoiceEngineTierPreference.AUTO,
    val selectedWhisperModelId: String = "sherpa-fastconformer-de-pc-int8",
    val selectedAudioLlmModelId: String = "gemma-4-e2b-it-litertlm",
    val voiceCleanupPrompt: String = "",
    val voiceCleanupUseSystemLanguage: Boolean = true,
    val voiceRemoveFillers: Boolean = true,
    val voiceAutoPunctuate: Boolean = true,
    val voiceAutoBulletLists: Boolean = true,
    val voiceMultilingualCodeSwitching: Boolean = true,
    val voiceStrictLanguageLock: Boolean = false,
    val voiceCloudSendContext: Boolean = false,
    val voiceCloudSendVocabulary: Boolean = false,
    val backupSettingsOnly: Boolean = false,
    val voiceMinimizeButton: Boolean = true,
    val voiceRotationGraceMs: Long = 1500L,
    val voiceAiPolish: Boolean = true,
    val voiceSilenceAutoStop: SilenceAutoStop = SilenceAutoStop.OFF,
    val voiceOnboardingSeen: Boolean = false,
    val sttPipelineMode: com.tapwing.keyboard.stt.SttPipelineMode =
        com.tapwing.keyboard.stt.SttPipelineMode.TURBO_FREE_CASCADE,
    val dialectProfile: DialectProfile = DialectProfile.STANDARD,
    val bavarianTypingEnabled: Boolean = false,

    val aiWritingToolsEnabled: Boolean = true,
    val selectedLlmModelId: String = "llm-lfm2.5-1.2b-q4km",
    val aiProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val aiModel: String = "gemini-3.8-flash",
    val aiCustomEndpoint: String = "",
    val aiFallbackProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val aiFallbackModel: String = "",
    val dictationProvider: AiProviderType = AiProviderType.GROQ_API,
    val dictationModel: String = "whisper-large-v3-turbo",
    val dictationFallbackProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val dictationFallbackModel: String = "",
    val cleanupProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val cleanupModel: String = "",
    val cleanupFallbackProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val cleanupFallbackModel: String = "",
    val consentedCloudProviders: Set<String> = emptySet(),
    val aiOnboardingSeen: Boolean = false,

    val clipboardEnabled: Boolean = true,
    val clipboardRetention: ClipboardRetention = ClipboardRetention.DAYS_7,
    val clipboardMaxItems: Int = 100,
    val screenshotSuggestionChip: Boolean = true,
    val clipboardSensitiveMaskedChip: Boolean = true,
    val clipboardAutoClearSystemSensitive: Boolean = false,

    val emojiScale: Int = 26,
    val candidateEmojiSuggestions: Boolean = true,

    val highContrastKeys: Boolean = false,
    val largeKeyLabels: Boolean = false
)

private val Context.tapwingDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tapwing_preferences"
)

class TapwingPreferencesRepository private constructor(
    private val dataStore: DataStore<Preferences>,
    private val profileStorage: PersonalProfileStorage,
    private val isUserUnlockedProvider: () -> Boolean,
    private val onBackupPolicyChanged: (Boolean) -> Unit = {}
) {

    constructor(context: Context) : this(
        dataStore = (ContextCompat.createDeviceProtectedStorageContext(context.applicationContext)
            ?: context.applicationContext).tapwingDataStore,
        profileStorage = PersonalProfileStorage.getInstance(context.applicationContext),
        isUserUnlockedProvider = { isUserUnlocked(context.applicationContext) },
        onBackupPolicyChanged = { settingsOnly ->
            TapwingBackupAgent.setSettingsOnlyMode(context.applicationContext, settingsOnly)
        }
    )

    internal constructor(
        dataStore: DataStore<Preferences>,
        profileStorage: PersonalProfileStorage,
        isUserUnlockedProvider: () -> Boolean,
        @Suppress("UNUSED_PARAMETER") forTesting: Unit = Unit
    ) : this(dataStore, profileStorage, isUserUnlockedProvider, onBackupPolicyChanged = {})

    @Volatile
    private var legacyDeCleanedUp = false

    internal object Keys {
        val ACTIVE_LOCALE = stringPreferencesKey("active_locale")
        val ENABLED_LOCALES = stringPreferencesKey("enabled_locales")
        val APP_UI_LOCALE = stringPreferencesKey("app_ui_locale")
        val MULTILINGUAL_PREDICTIONS = booleanPreferencesKey("multilingual_predictions")
        val SHOW_NUMBER_ROW = booleanPreferencesKey("show_number_row")
        val SHOW_GERMAN_UMLAUTS = booleanPreferencesKey("show_german_umlauts")
        val SHOW_SPACEBAR_LABEL = booleanPreferencesKey("show_spacebar_label")
        val ENTER_KEY_ALWAYS_NEWLINE = booleanPreferencesKey("enter_key_always_newline")
        val ROUNDED_EXPRESSIVE_KEYS = booleanPreferencesKey("rounded_expressive_keys")
        val SHOW_KEY_BORDERS = booleanPreferencesKey("show_key_borders")
        val SHOW_KEY_POPUP_PREVIEW = booleanPreferencesKey("show_key_popup_preview")
        val KEYBOARD_HEIGHT = stringPreferencesKey("keyboard_height")
        val KEYBOARD_SCALE_PERCENT = intPreferencesKey("keyboard_scale_percent")
        val KEYBOARD_BOTTOM_LIFT_DP = intPreferencesKey("keyboard_bottom_lift_dp")
        val SHOW_BOTTOM_NAV_BAR = booleanPreferencesKey("show_bottom_nav_bar")
        val LONG_PRESS_DELAY_MS = intPreferencesKey("long_press_delay_ms")
        val ONE_HANDED_MODE = stringPreferencesKey("one_handed_mode")
        val SPLIT_KEYBOARD_MODE = stringPreferencesKey("split_keyboard_mode")
        val FLOATING_KEYBOARD_ENABLED = booleanPreferencesKey("floating_keyboard_enabled")
        val FLOATING_KEYBOARD_WIDTH_PERCENT = intPreferencesKey("floating_keyboard_width_percent")
        val FLOATING_KEYBOARD_OFFSET_X_DP = intPreferencesKey("floating_keyboard_offset_x_dp")
        val FLOATING_KEYBOARD_OFFSET_Y_DP = intPreferencesKey("floating_keyboard_offset_y_dp")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val HAPTIC_INTENSITY_PERCENT = intPreferencesKey("haptic_intensity_percent")
        val SOUND_ON_KEYPRESS = booleanPreferencesKey("sound_on_keypress")

        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DARK_MODE = stringPreferencesKey("dark_mode")
        val APPLE_MODE_ENABLED = booleanPreferencesKey("apple_mode_enabled")
        val CUSTOM_BACKGROUND_IMAGE_PATH = stringPreferencesKey("custom_background_image_path")
        val CUSTOM_BACKGROUND_DIM_PERCENT = intPreferencesKey("custom_background_dim_percent")
        val INITIAL_ONBOARDING_COMPLETED = booleanPreferencesKey("initial_onboarding_completed")
        val HIGH_CONTRAST_KEYS = booleanPreferencesKey("high_contrast_keys")
        val LARGE_KEY_LABELS = booleanPreferencesKey("large_key_labels")

        val AUTO_CORRECT = booleanPreferencesKey("auto_correct")
        val AUTO_CAPITALIZE = booleanPreferencesKey("auto_capitalize")
        val BLOCK_OFFENSIVE_WORDS = booleanPreferencesKey("block_offensive_words")
        val SPELL_GRAMMAR_CHIPS = booleanPreferencesKey("spell_grammar_chips")
        val PROACTIVE_UNDO = booleanPreferencesKey("proactive_undo")
        val SMART_BACKSPACE_UNDO = booleanPreferencesKey("smart_backspace_undo")
        val GLIDE_TYPING_ENABLED = booleanPreferencesKey("glide_typing_enabled")
        val DOUBLE_SPACE_PERIOD = booleanPreferencesKey("double_space_period")
        val LEARNING_ENABLED = booleanPreferencesKey("learning_enabled")
        val PER_APP_LEARNING_ENABLED = booleanPreferencesKey("per_app_learning_enabled")
        val PER_APP_LANGUAGE_MEMORY_ENABLED = booleanPreferencesKey("per_app_language_memory_enabled")
        val PER_APP_LOCALE_MAP = stringPreferencesKey("per_app_locale_map")
        val INLINE_AUTOFILL_ENABLED = booleanPreferencesKey("inline_autofill_enabled")
        val SMART_FILL_ENABLED = booleanPreferencesKey("smart_fill_enabled")
        val SMART_PROFILE_AUTO_LEARN = booleanPreferencesKey("smart_profile_auto_learn")
        val PROFILE_AUTO_LEARN_NOTICE_SEEN = booleanPreferencesKey("profile_auto_learn_notice_seen")
        val PERSONAL_PROFILE_JSON = stringPreferencesKey("personal_profile_json")
        val INCOGNITO_MODE = booleanPreferencesKey("incognito_mode")
        val SNIPPET_USER_NAME = stringPreferencesKey("snippet_user_name")
        val SNIPPET_USER_EMAIL = stringPreferencesKey("snippet_user_email")
        val INLINE_MATH_ENABLED = booleanPreferencesKey("inline_math_enabled")
        val NATURAL_SHORTCUTS_ENABLED = booleanPreferencesKey("natural_shortcuts_enabled")
        val SWIPE_BACKSPACE_WORD = booleanPreferencesKey("swipe_backspace_word")
        val SHOW_WRITING_TOOLS_ICON = booleanPreferencesKey("show_writing_tools_icon")
        val SHOW_CLIPBOARD_ICON = booleanPreferencesKey("show_clipboard_icon")
        val SHOW_SCAN_TEXT_ICON = booleanPreferencesKey("show_scan_text_icon")
        val QUICK_BAR_ACTIONS = stringPreferencesKey("quick_bar_actions")

        val VOICE_MODE = stringPreferencesKey("voice_mode")
        val VOICE_PROCESSING_MODE = stringPreferencesKey("voice_processing_mode")
        val VOICE_TWO_PASS_PIPELINE_ENABLED = booleanPreferencesKey("voice_two_pass_pipeline_enabled")
        val VOICE_PREFS_MIGRATION_VERSION = intPreferencesKey("voice_prefs_migration_version")
        val VOICE_ENGINE = stringPreferencesKey("voice_engine")
        val VOICE_ENGINE_TIER = stringPreferencesKey("voice_engine_tier")
        val SELECTED_WHISPER_MODEL_ID = stringPreferencesKey("selected_whisper_model_id")
        val SELECTED_AUDIO_LLM_MODEL_ID = stringPreferencesKey("selected_audio_llm_model_id")
        val VOICE_CLEANUP_PROMPT = stringPreferencesKey("voice_cleanup_prompt")
        val VOICE_CLEANUP_USE_SYSTEM_LANG = booleanPreferencesKey("voice_cleanup_use_system_lang")
        val VOICE_REMOVE_FILLERS = booleanPreferencesKey("voice_remove_fillers")
        val VOICE_AUTO_PUNCTUATE = booleanPreferencesKey("voice_auto_punctuate")
        val VOICE_AUTO_BULLET_LISTS = booleanPreferencesKey("voice_auto_bullet_lists")
        val VOICE_MULTILINGUAL_CODE_SWITCHING = booleanPreferencesKey("voice_multilingual_code_switching")
        val VOICE_STRICT_LANGUAGE_LOCK = booleanPreferencesKey("voice_strict_language_lock")
        val VOICE_CLOUD_SEND_CONTEXT = booleanPreferencesKey("voice_cloud_send_context")
        val VOICE_CLOUD_SEND_VOCABULARY = booleanPreferencesKey("voice_cloud_send_vocabulary")
        val BACKUP_SETTINGS_ONLY = booleanPreferencesKey("backup_settings_only")
        val VOICE_MINIMIZE_BUTTON = booleanPreferencesKey("voice_minimize_button")
        val VOICE_ROTATION_GRACE_MS = longPreferencesKey("voice_rotation_grace_ms")
        val VOICE_AI_POLISH = booleanPreferencesKey("voice_ai_polish")
        val VOICE_SILENCE_AUTO_STOP = stringPreferencesKey("voice_silence_auto_stop")
        val VOICE_ONBOARDING_SEEN = booleanPreferencesKey("voice_onboarding_seen")
        val STT_PIPELINE_MODE = stringPreferencesKey("stt_pipeline_mode")
        val DIALECT_PROFILE = stringPreferencesKey("dialect_profile")
        val BAVARIAN_TYPING_ENABLED = booleanPreferencesKey("bavarian_typing_enabled")

        val AI_WRITING_TOOLS_ENABLED = booleanPreferencesKey("ai_writing_tools_enabled")
        val SELECTED_LLM_MODEL_ID = stringPreferencesKey("selected_llm_model_id")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val AI_MODEL = stringPreferencesKey("ai_model")
        val AI_CUSTOM_ENDPOINT = stringPreferencesKey("ai_custom_endpoint")
        val AI_FALLBACK_PROVIDER = stringPreferencesKey("ai_fallback_provider")
        val AI_FALLBACK_MODEL = stringPreferencesKey("ai_fallback_model")
        val DICTATION_PROVIDER = stringPreferencesKey("dictation_provider")
        val DICTATION_MODEL = stringPreferencesKey("dictation_model")
        val DICTATION_FALLBACK_PROVIDER = stringPreferencesKey("dictation_fallback_provider")
        val DICTATION_FALLBACK_MODEL = stringPreferencesKey("dictation_fallback_model")
        val CLEANUP_PROVIDER = stringPreferencesKey("cleanup_provider")
        val CLEANUP_MODEL = stringPreferencesKey("cleanup_model")
        val CLEANUP_FALLBACK_PROVIDER = stringPreferencesKey("cleanup_fallback_provider")
        val CLEANUP_FALLBACK_MODEL = stringPreferencesKey("cleanup_fallback_model")
        val CLOUD_CONSENTED_PROVIDERS = stringPreferencesKey("cloud_consented_providers")
        val AI_ONBOARDING_SEEN = booleanPreferencesKey("ai_onboarding_seen")

        val CLIPBOARD_ENABLED = booleanPreferencesKey("clipboard_enabled")
        val CLIPBOARD_RETENTION = stringPreferencesKey("clipboard_retention")
        val CLIPBOARD_MAX_ITEMS = intPreferencesKey("clipboard_max_items")
        val SCREENSHOT_SUGGESTION_CHIP = booleanPreferencesKey("screenshot_suggestion_chip")
        val CLIPBOARD_SENSITIVE_MASKED_CHIP = booleanPreferencesKey("clipboard_sensitive_masked_chip")
        val CLIPBOARD_AUTO_CLEAR_SYSTEM_SENSITIVE = booleanPreferencesKey("clipboard_auto_clear_system_sensitive")

        val EMOJI_SCALE = intPreferencesKey("emoji_scale")
        val CANDIDATE_EMOJI_SUGGESTIONS = booleanPreferencesKey("candidate_emoji_suggestions")
    }

    fun reloadAfterUnlock() {
        profileStorage.reloadAfterUnlock()
    }

    val prefsFlow: Flow<TapwingPrefs> = combine(
        dataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .onEach { p ->
                val needsPersonalMigration = !legacyDeCleanedUp && isUserUnlockedProvider() && hasLegacyPersonalKeys(p)
                val needsVoiceMigration = needsVoicePrefsMigration(p)
                val needsModelMigration = hasDeprecatedModels(p)
                if (needsPersonalMigration || needsVoiceMigration || needsModelMigration) {
                    dataStore.edit { mutable ->
                        if (needsPersonalMigration) {
                            migrateAndStripLegacyPersonalKeys(mutable)
                        }
                        if (needsVoiceMigration) {
                            migrateLegacyVoicePreferences(mutable)
                        } else if (needsModelMigration) {
                            migrateDeprecatedModels(mutable)
                        }
                    }
                    if (needsPersonalMigration) {
                        legacyDeCleanedUp = true
                    }
                }
            },
        profileStorage.profileFlow
    ) { prefs, ceProfile ->
        val resolvedProfile = if (isUserUnlockedProvider()) ceProfile else PersonalProfile()
        fromPreferences(prefs, resolvedProfile)
    }

    suspend fun update(transform: (TapwingPrefs) -> TapwingPrefs) {
        dataStore.edit { mutable ->
            val unlocked = isUserUnlockedProvider()
            if (unlocked) {
                migrateAndStripLegacyPersonalKeys(mutable)
            }
            migrateLegacyVoicePreferences(mutable)
            val activeProfile = if (unlocked) profileStorage.load() else PersonalProfile()
            val current = fromPreferences(mutable, activeProfile)
            val next = transform(current)
            if (unlocked && next.personalProfile != activeProfile) {
                profileStorage.save(next.personalProfile)
            }
            writePreferences(mutable, next, stripLegacyPersonalKeys = unlocked)
            onBackupPolicyChanged(next.backupSettingsOnly)
        }
    }

    private fun hasLegacyPersonalKeys(p: Preferences): Boolean =
        p.contains(Keys.PERSONAL_PROFILE_JSON) ||
            p.contains(Keys.SNIPPET_USER_NAME) ||
            p.contains(Keys.SNIPPET_USER_EMAIL)

    private fun needsVoicePrefsMigration(p: Preferences): Boolean =
        (p[Keys.VOICE_PREFS_MIGRATION_VERSION] ?: 0) < CURRENT_VOICE_PREFS_MIGRATION_VERSION

    private fun hasDeprecatedModels(p: Preferences): Boolean =
        listOf(
            p[Keys.AI_MODEL],
            p[Keys.AI_FALLBACK_MODEL],
            p[Keys.DICTATION_MODEL],
            p[Keys.DICTATION_FALLBACK_MODEL],
            p[Keys.CLEANUP_MODEL],
            p[Keys.CLEANUP_FALLBACK_MODEL]
        ).any { !it.isNullOrBlank() && AiModelCatalog.isDeprecatedModelId(it) }

    internal fun migrateLegacyVoicePreferences(mutable: MutablePreferences): Boolean {
        if (!needsVoicePrefsMigration(mutable)) return false

        val rawVoiceMode = mutable[Keys.VOICE_MODE]
        if (!rawVoiceMode.isNullOrBlank()) {
            val normalizedMode = parseVoiceDictationMode(rawVoiceMode)
            if (rawVoiceMode != normalizedMode.name) {
                mutable[Keys.VOICE_MODE] = normalizedMode.name
            }
        }

        val hasExplicitAiProvider = mutable.contains(Keys.AI_PROVIDER)
        val aiProvider = parseEnum(mutable[Keys.AI_PROVIDER], AiProviderType.LOCAL_RULES)
        val voiceEngine = parseEnum(mutable[Keys.VOICE_ENGINE], VoiceEngineMode.AUTO_LOCAL_FIRST)
        val voiceEngineTier = parseEnum(mutable[Keys.VOICE_ENGINE_TIER], VoiceEngineTierPreference.AUTO)
        val explicitSttPipelineMode = mutable[Keys.STT_PIPELINE_MODE]?.let {
            parseEnumOrNull<com.tapwing.keyboard.stt.SttPipelineMode>(it)
        }
        val voiceAiPolish = mutable[Keys.VOICE_AI_POLISH] ?: true

        val hasExplicitDictationProvider = mutable.contains(Keys.DICTATION_PROVIDER)
        if (!hasExplicitDictationProvider && hasExplicitAiProvider) {
            mutable[Keys.DICTATION_PROVIDER] = resolveLegacyDictationProvider(null, aiProvider).name
        }

        val hasExplicitCleanupProvider = mutable.contains(Keys.CLEANUP_PROVIDER)
        val resolvedCleanupProvider = if (hasExplicitCleanupProvider) {
            resolveLegacyCleanupProvider(mutable[Keys.CLEANUP_PROVIDER], aiProvider)
        } else {
            resolveLegacyCleanupProvider(null, aiProvider)
        }
        if (!hasExplicitCleanupProvider && hasExplicitAiProvider) {
            mutable[Keys.CLEANUP_PROVIDER] = resolvedCleanupProvider.name
        }

        if (!mutable.contains(Keys.CLEANUP_MODEL)) {
            val legacyAiModel = mutable[Keys.AI_MODEL]
            if (!legacyAiModel.isNullOrBlank()) {
                mutable[Keys.CLEANUP_MODEL] = resolveLegacyCleanupModel(
                    explicitModel = null,
                    aiModel = legacyAiModel,
                    cleanupProvider = resolvedCleanupProvider
                )
            }
        }

        val resolvedProcessingMode = migrateVoiceProcessingMode(
            explicitRaw = mutable[Keys.VOICE_PROCESSING_MODE],
            voiceEngine = voiceEngine,
            voiceEngineTier = voiceEngineTier,
            cleanupProvider = resolvedCleanupProvider,
            voiceAiPolish = voiceAiPolish,
            sttPipelineMode = explicitSttPipelineMode
        )
        mutable[Keys.VOICE_PROCESSING_MODE] = resolvedProcessingMode.name
        // Two-Pass is the single canonical pipeline (#314).
        mutable[Keys.VOICE_TWO_PASS_PIPELINE_ENABLED] = true

        migrateDeprecatedModels(mutable)
        mutable[Keys.VOICE_PREFS_MIGRATION_VERSION] = CURRENT_VOICE_PREFS_MIGRATION_VERSION
        return true
    }

    private fun migrateDeprecatedModels(mutable: MutablePreferences) {
        val aiProv = parseEnum(mutable[Keys.AI_PROVIDER], AiProviderType.LOCAL_RULES)
        val aiFallbackProv = parseEnum(mutable[Keys.AI_FALLBACK_PROVIDER], AiProviderType.LOCAL_RULES)
        val dictProv = resolveLegacyDictationProvider(mutable[Keys.DICTATION_PROVIDER], aiProv)
        val dictFallbackProv = parseEnum(mutable[Keys.DICTATION_FALLBACK_PROVIDER], AiProviderType.LOCAL_RULES)
        val cleanupProv = resolveLegacyCleanupProvider(mutable[Keys.CLEANUP_PROVIDER], aiProv)
        val cleanupFallbackProv = parseEnum(mutable[Keys.CLEANUP_FALLBACK_PROVIDER], AiProviderType.LOCAL_RULES)

        fun migrateKey(key: Preferences.Key<String>, prov: AiProviderType, isAudio: Boolean) {
            val current = mutable[key] ?: return
            val migrated = AiModelCatalog.migrateDeprecatedModelId(prov, current, isAudio)
            if (migrated != current) {
                mutable[key] = migrated
            }
        }
        migrateKey(Keys.AI_MODEL, aiProv, isAudio = false)
        migrateKey(Keys.AI_FALLBACK_MODEL, aiFallbackProv, isAudio = false)
        migrateKey(Keys.DICTATION_MODEL, dictProv, isAudio = true)
        migrateKey(Keys.DICTATION_FALLBACK_MODEL, dictFallbackProv, isAudio = true)
        migrateKey(Keys.CLEANUP_MODEL, cleanupProv, isAudio = false)
        migrateKey(Keys.CLEANUP_FALLBACK_MODEL, cleanupFallbackProv, isAudio = false)
    }

    private fun migrateAndStripLegacyPersonalKeys(mutable: MutablePreferences) {
        val legacyJson = mutable[Keys.PERSONAL_PROFILE_JSON]
        val legacyName = mutable[Keys.SNIPPET_USER_NAME].orEmpty()
        val legacyEmail = mutable[Keys.SNIPPET_USER_EMAIL].orEmpty()
        profileStorage.migrateFromLegacyIfNeeded(
            legacyProfileJson = legacyJson,
            legacyUserName = legacyName,
            legacyUserEmail = legacyEmail
        )
        mutable.remove(Keys.PERSONAL_PROFILE_JSON)
        mutable.remove(Keys.SNIPPET_USER_NAME)
        mutable.remove(Keys.SNIPPET_USER_EMAIL)
    }

    private fun fromPreferences(p: Preferences, profile: PersonalProfile): TapwingPrefs {
        val showWritingLegacy = p[Keys.SHOW_WRITING_TOOLS_ICON] ?: true
        val showClipboardLegacy = p[Keys.SHOW_CLIPBOARD_ICON] ?: true
        val showScanLegacy = p[Keys.SHOW_SCAN_TEXT_ICON] ?: true
        val resolvedQuickBar = p[Keys.QUICK_BAR_ACTIONS]?.let { QuickBarAction.parse(it) }
            ?: QuickBarAction.fromLegacyToggles(
                showWritingTools = showWritingLegacy,
                showClipboard = showClipboardLegacy,
                showScanText = showScanLegacy
            )
        val rawEnabled = p[Keys.ENABLED_LOCALES]
        val enabledLocales = if (rawEnabled.isNullOrBlank()) {
            defaultEnabledLocales()
        } else {
            KeyboardLocales.parseEnabledLocales(rawEnabled)
        }
        val activeLocale = (p[Keys.ACTIVE_LOCALE] ?: enabledLocales.first()).let { loc ->
            if (loc in enabledLocales) loc else enabledLocales.first()
        }
        val voiceEngine = parseEnum(p[Keys.VOICE_ENGINE], VoiceEngineMode.AUTO_LOCAL_FIRST)
        val voiceEngineTier = parseEnum(p[Keys.VOICE_ENGINE_TIER], VoiceEngineTierPreference.AUTO)
        val voiceAiPolish = p[Keys.VOICE_AI_POLISH] ?: true
        val explicitSttPipelineMode = p[Keys.STT_PIPELINE_MODE]?.let {
            parseEnumOrNull<com.tapwing.keyboard.stt.SttPipelineMode>(it)
        }
        val aiProvider = parseEnum(p[Keys.AI_PROVIDER], AiProviderType.LOCAL_RULES)
        val aiFallbackProvider = parseEnum(p[Keys.AI_FALLBACK_PROVIDER], AiProviderType.LOCAL_RULES)
        val dictationProvider = resolveLegacyDictationProvider(p[Keys.DICTATION_PROVIDER], aiProvider)
        val dictationFallbackProvider = parseEnum(p[Keys.DICTATION_FALLBACK_PROVIDER], AiProviderType.LOCAL_RULES)
        val cleanupProvider = resolveLegacyCleanupProvider(p[Keys.CLEANUP_PROVIDER], aiProvider)
        val cleanupFallbackProvider = parseEnum(p[Keys.CLEANUP_FALLBACK_PROVIDER], AiProviderType.LOCAL_RULES)

        return TapwingPrefs(
            activeLocale = activeLocale,
            enabledLocales = enabledLocales,
            appUiLocale = p[Keys.APP_UI_LOCALE] ?: "system",
            multilingualPredictions = p[Keys.MULTILINGUAL_PREDICTIONS] ?: true,
            showNumberRow = p[Keys.SHOW_NUMBER_ROW] ?: true,
            showGermanUmlautKeys = p[Keys.SHOW_GERMAN_UMLAUTS] ?: false,
            showSpacebarLanguageLabel = p[Keys.SHOW_SPACEBAR_LABEL] ?: false,
            enterKeyAlwaysNewline = p[Keys.ENTER_KEY_ALWAYS_NEWLINE] ?: false,
            roundedExpressiveKeys = p[Keys.ROUNDED_EXPRESSIVE_KEYS] ?: true,
            showKeyBorders = p[Keys.SHOW_KEY_BORDERS] ?: false,
            showKeyPopupPreview = p[Keys.SHOW_KEY_POPUP_PREVIEW] ?: true,
            keyboardHeight = parseEnum(p[Keys.KEYBOARD_HEIGHT], KeyboardHeightMode.NORMAL),
            keyboardScalePercent = (p[Keys.KEYBOARD_SCALE_PERCENT] ?: 100).coerceIn(75, 135),
            keyboardBottomLiftDp = (p[Keys.KEYBOARD_BOTTOM_LIFT_DP] ?: 0).coerceIn(0, 48),
            showBottomNavBar = p[Keys.SHOW_BOTTOM_NAV_BAR] ?: true,
            longPressDelayMs = (p[Keys.LONG_PRESS_DELAY_MS] ?: 280).coerceIn(150, 500),
            oneHandedMode = parseEnum(p[Keys.ONE_HANDED_MODE], OneHandedMode.OFF),
            splitKeyboardMode = parseEnum(p[Keys.SPLIT_KEYBOARD_MODE], SplitKeyboardMode.AUTO),
            floatingKeyboardEnabled = p[Keys.FLOATING_KEYBOARD_ENABLED] ?: false,
            floatingKeyboardWidthPercent = (p[Keys.FLOATING_KEYBOARD_WIDTH_PERCENT] ?: 80).coerceIn(55, 100),
            floatingKeyboardOffsetXDp = (p[Keys.FLOATING_KEYBOARD_OFFSET_X_DP] ?: 0).coerceIn(-600, 600),
            floatingKeyboardOffsetYDp = (p[Keys.FLOATING_KEYBOARD_OFFSET_Y_DP] ?: 0).coerceIn(0, 480),
            hapticFeedback = p[Keys.HAPTIC_FEEDBACK] ?: true,
            hapticIntensityPercent = (p[Keys.HAPTIC_INTENSITY_PERCENT] ?: 100).coerceIn(10, 100),
            soundOnKeypress = p[Keys.SOUND_ON_KEYPRESS] ?: false,

            themeMode = parseThemeMode(p[Keys.THEME_MODE]),
            darkMode = parseEnum(p[Keys.DARK_MODE], DarkModePreference.DARK),
            appleModeEnabled = p[Keys.APPLE_MODE_ENABLED] ?: false,
            customBackgroundImagePath = p[Keys.CUSTOM_BACKGROUND_IMAGE_PATH].orEmpty(),
            customBackgroundDimPercent = (p[Keys.CUSTOM_BACKGROUND_DIM_PERCENT] ?: 55).coerceIn(30, 85),
            initialOnboardingCompleted = p[Keys.INITIAL_ONBOARDING_COMPLETED] ?: false,

            autoCorrect = p[Keys.AUTO_CORRECT] ?: true,
            autoCapitalize = p[Keys.AUTO_CAPITALIZE] ?: true,
            blockOffensiveWords = p[Keys.BLOCK_OFFENSIVE_WORDS] ?: true,
            spellGrammarChips = p[Keys.SPELL_GRAMMAR_CHIPS] ?: true,
            proactiveUndo = p[Keys.PROACTIVE_UNDO] ?: true,
            smartBackspaceUndo = p[Keys.SMART_BACKSPACE_UNDO] ?: true,
            glideTypingEnabled = p[Keys.GLIDE_TYPING_ENABLED] ?: true,
            doubleSpacePeriod = p[Keys.DOUBLE_SPACE_PERIOD] ?: true,
            learningEnabled = p[Keys.LEARNING_ENABLED] ?: true,
            perAppLearningEnabled = p[Keys.PER_APP_LEARNING_ENABLED] ?: true,
            perAppLanguageMemoryEnabled = p[Keys.PER_APP_LANGUAGE_MEMORY_ENABLED] ?: true,
            perAppLocaleMap = AppLocaleMemory.decode(p[Keys.PER_APP_LOCALE_MAP]),
            inlineAutofillEnabled = p[Keys.INLINE_AUTOFILL_ENABLED] ?: true,
            smartFillEnabled = p[Keys.SMART_FILL_ENABLED] ?: true,
            smartProfileAutoLearn = p[Keys.SMART_PROFILE_AUTO_LEARN] ?: false,
            profileAutoLearnNoticeSeen = p[Keys.PROFILE_AUTO_LEARN_NOTICE_SEEN] ?: false,
            personalProfile = profile,
            incognitoMode = p[Keys.INCOGNITO_MODE] ?: false,
            snippetUserName = profile.fullName,
            snippetUserEmail = profile.primaryEmail,
            inlineMathEnabled = p[Keys.INLINE_MATH_ENABLED] ?: true,
            naturalShortcutsEnabled = p[Keys.NATURAL_SHORTCUTS_ENABLED] ?: true,
            swipeBackspaceDeleteWord = p[Keys.SWIPE_BACKSPACE_WORD] ?: true,
            quickBarActions = resolvedQuickBar,

            voiceMode = parseVoiceDictationMode(p[Keys.VOICE_MODE]),
            voiceProcessingMode = migrateVoiceProcessingMode(
                explicitRaw = p[Keys.VOICE_PROCESSING_MODE],
                voiceEngine = voiceEngine,
                voiceEngineTier = voiceEngineTier,
                cleanupProvider = cleanupProvider,
                voiceAiPolish = voiceAiPolish,
                sttPipelineMode = explicitSttPipelineMode
            ),
            // Retained on TapwingPrefs for backup codec compatibility (#315); Two-Pass is now canonical.
            voiceTwoPassPipelineEnabled = true,
            voiceEngine = voiceEngine,
            voiceEngineTier = voiceEngineTier,
            selectedWhisperModelId = p[Keys.SELECTED_WHISPER_MODEL_ID] ?: "sherpa-fastconformer-de-pc-int8",
            selectedAudioLlmModelId = p[Keys.SELECTED_AUDIO_LLM_MODEL_ID] ?: "gemma-4-e2b-it-litertlm",
            voiceCleanupPrompt = p[Keys.VOICE_CLEANUP_PROMPT] ?: "",
            voiceCleanupUseSystemLanguage = p[Keys.VOICE_CLEANUP_USE_SYSTEM_LANG] ?: true,
            voiceRemoveFillers = p[Keys.VOICE_REMOVE_FILLERS] ?: true,
            voiceAutoPunctuate = p[Keys.VOICE_AUTO_PUNCTUATE] ?: true,
            voiceAutoBulletLists = p[Keys.VOICE_AUTO_BULLET_LISTS] ?: true,
            voiceMultilingualCodeSwitching = p[Keys.VOICE_MULTILINGUAL_CODE_SWITCHING] ?: true,
            voiceStrictLanguageLock = p[Keys.VOICE_STRICT_LANGUAGE_LOCK] ?: false,
            voiceCloudSendContext = p[Keys.VOICE_CLOUD_SEND_CONTEXT] ?: false,
            voiceCloudSendVocabulary = p[Keys.VOICE_CLOUD_SEND_VOCABULARY] ?: false,
            backupSettingsOnly = p[Keys.BACKUP_SETTINGS_ONLY] ?: false,
            voiceMinimizeButton = p[Keys.VOICE_MINIMIZE_BUTTON] ?: true,
            voiceRotationGraceMs = (p[Keys.VOICE_ROTATION_GRACE_MS] ?: 1500L).coerceIn(500L, 4000L),
            voiceAiPolish = p[Keys.VOICE_AI_POLISH] ?: true,
            voiceSilenceAutoStop = parseEnum(p[Keys.VOICE_SILENCE_AUTO_STOP], SilenceAutoStop.OFF),
            voiceOnboardingSeen = p[Keys.VOICE_ONBOARDING_SEEN] ?: false,
            sttPipelineMode = parseEnum(
                p[Keys.STT_PIPELINE_MODE],
                com.tapwing.keyboard.stt.SttPipelineMode.TURBO_FREE_CASCADE
            ),
            dialectProfile = parseEnum(p[Keys.DIALECT_PROFILE], DialectProfile.STANDARD),
            bavarianTypingEnabled = p[Keys.BAVARIAN_TYPING_ENABLED] ?: false,

            aiWritingToolsEnabled = p[Keys.AI_WRITING_TOOLS_ENABLED] ?: true,
            selectedLlmModelId = p[Keys.SELECTED_LLM_MODEL_ID] ?: "llm-lfm2.5-1.2b-q4km",
            aiProvider = aiProvider,
            aiModel = AiModelCatalog.migrateDeprecatedModelId(
                aiProvider,
                p[Keys.AI_MODEL] ?: "gemini-3.8-flash",
                isAudio = false
            ),
            aiCustomEndpoint = p[Keys.AI_CUSTOM_ENDPOINT] ?: "",
            aiFallbackProvider = aiFallbackProvider,
            aiFallbackModel = AiModelCatalog.migrateDeprecatedModelId(
                aiFallbackProvider,
                p[Keys.AI_FALLBACK_MODEL] ?: "",
                isAudio = false
            ),
            dictationProvider = dictationProvider,
            dictationModel = AiModelCatalog.migrateDeprecatedModelId(
                dictationProvider,
                p[Keys.DICTATION_MODEL] ?: "whisper-large-v3-turbo",
                isAudio = true
            ),
            dictationFallbackProvider = dictationFallbackProvider,
            dictationFallbackModel = AiModelCatalog.migrateDeprecatedModelId(
                dictationFallbackProvider,
                p[Keys.DICTATION_FALLBACK_MODEL] ?: "",
                isAudio = true
            ),
            cleanupProvider = cleanupProvider,
            cleanupModel = resolveLegacyCleanupModel(
                explicitModel = p[Keys.CLEANUP_MODEL],
                aiModel = p[Keys.AI_MODEL],
                cleanupProvider = cleanupProvider
            ),
            cleanupFallbackProvider = cleanupFallbackProvider,
            cleanupFallbackModel = AiModelCatalog.migrateDeprecatedModelId(
                cleanupFallbackProvider,
                p[Keys.CLEANUP_FALLBACK_MODEL] ?: "",
                isAudio = false
            ),
            consentedCloudProviders = parseStringSet(p[Keys.CLOUD_CONSENTED_PROVIDERS]),
            aiOnboardingSeen = p[Keys.AI_ONBOARDING_SEEN] ?: false,

            clipboardEnabled = p[Keys.CLIPBOARD_ENABLED] ?: true,
            clipboardRetention = parseEnum(p[Keys.CLIPBOARD_RETENTION], ClipboardRetention.DAYS_7),
            clipboardMaxItems = (p[Keys.CLIPBOARD_MAX_ITEMS] ?: 100).coerceIn(20, 200),
            screenshotSuggestionChip = p[Keys.SCREENSHOT_SUGGESTION_CHIP] ?: true,
            clipboardSensitiveMaskedChip = p[Keys.CLIPBOARD_SENSITIVE_MASKED_CHIP] ?: true,
            clipboardAutoClearSystemSensitive = p[Keys.CLIPBOARD_AUTO_CLEAR_SYSTEM_SENSITIVE] ?: false,

            emojiScale = (p[Keys.EMOJI_SCALE] ?: 26).coerceIn(20, 34),
            candidateEmojiSuggestions = p[Keys.CANDIDATE_EMOJI_SUGGESTIONS] ?: true,

            highContrastKeys = p[Keys.HIGH_CONTRAST_KEYS] ?: false,
            largeKeyLabels = p[Keys.LARGE_KEY_LABELS] ?: false
        )
    }

    private fun writePreferences(
        mutable: MutablePreferences,
        next: TapwingPrefs,
        stripLegacyPersonalKeys: Boolean
    ) {
        val cleanEnabled = KeyboardLocales.serializeEnabledLocales(next.enabledLocales)
        val enabledList = KeyboardLocales.parseEnabledLocales(cleanEnabled)
        val cleanActive = if (next.activeLocale in enabledList) next.activeLocale else enabledList.first()

        mutable[Keys.ACTIVE_LOCALE] = cleanActive
        mutable[Keys.ENABLED_LOCALES] = cleanEnabled
        mutable[Keys.APP_UI_LOCALE] = next.appUiLocale
        mutable[Keys.MULTILINGUAL_PREDICTIONS] = next.multilingualPredictions
        mutable[Keys.SHOW_NUMBER_ROW] = next.showNumberRow
        mutable[Keys.SHOW_GERMAN_UMLAUTS] = next.showGermanUmlautKeys
        mutable[Keys.SHOW_SPACEBAR_LABEL] = next.showSpacebarLanguageLabel
        mutable[Keys.ENTER_KEY_ALWAYS_NEWLINE] = next.enterKeyAlwaysNewline
        mutable[Keys.ROUNDED_EXPRESSIVE_KEYS] = next.roundedExpressiveKeys
        mutable[Keys.SHOW_KEY_BORDERS] = next.showKeyBorders
        mutable[Keys.SHOW_KEY_POPUP_PREVIEW] = next.showKeyPopupPreview
        mutable[Keys.KEYBOARD_HEIGHT] = next.keyboardHeight.name
        mutable[Keys.KEYBOARD_SCALE_PERCENT] = next.keyboardScalePercent.coerceIn(75, 135)
        mutable[Keys.KEYBOARD_BOTTOM_LIFT_DP] = next.keyboardBottomLiftDp.coerceIn(0, 48)
        mutable[Keys.SHOW_BOTTOM_NAV_BAR] = next.showBottomNavBar
        mutable[Keys.LONG_PRESS_DELAY_MS] = next.longPressDelayMs.coerceIn(150, 500)
        mutable[Keys.ONE_HANDED_MODE] = next.oneHandedMode.name
        mutable[Keys.SPLIT_KEYBOARD_MODE] = next.splitKeyboardMode.name
        mutable[Keys.FLOATING_KEYBOARD_ENABLED] = next.floatingKeyboardEnabled
        mutable[Keys.FLOATING_KEYBOARD_WIDTH_PERCENT] = next.floatingKeyboardWidthPercent.coerceIn(55, 100)
        mutable[Keys.FLOATING_KEYBOARD_OFFSET_X_DP] = next.floatingKeyboardOffsetXDp.coerceIn(-600, 600)
        mutable[Keys.FLOATING_KEYBOARD_OFFSET_Y_DP] = next.floatingKeyboardOffsetYDp.coerceIn(0, 480)
        mutable[Keys.HAPTIC_FEEDBACK] = next.hapticFeedback
        mutable[Keys.HAPTIC_INTENSITY_PERCENT] = next.hapticIntensityPercent.coerceIn(10, 100)
        mutable[Keys.SOUND_ON_KEYPRESS] = next.soundOnKeypress
        mutable[Keys.THEME_MODE] = next.themeMode.name
        mutable[Keys.DARK_MODE] = next.darkMode.name
        mutable[Keys.APPLE_MODE_ENABLED] = next.appleModeEnabled
        mutable[Keys.CUSTOM_BACKGROUND_IMAGE_PATH] = next.customBackgroundImagePath
        mutable[Keys.CUSTOM_BACKGROUND_DIM_PERCENT] = next.customBackgroundDimPercent.coerceIn(30, 85)
        mutable[Keys.INITIAL_ONBOARDING_COMPLETED] = next.initialOnboardingCompleted
        mutable[Keys.HIGH_CONTRAST_KEYS] = next.highContrastKeys
        mutable[Keys.LARGE_KEY_LABELS] = next.largeKeyLabels
        mutable[Keys.AUTO_CORRECT] = next.autoCorrect
        mutable[Keys.AUTO_CAPITALIZE] = next.autoCapitalize
        mutable[Keys.BLOCK_OFFENSIVE_WORDS] = next.blockOffensiveWords
        mutable[Keys.SPELL_GRAMMAR_CHIPS] = next.spellGrammarChips
        mutable[Keys.PROACTIVE_UNDO] = next.proactiveUndo
        mutable[Keys.SMART_BACKSPACE_UNDO] = next.smartBackspaceUndo
        mutable[Keys.GLIDE_TYPING_ENABLED] = next.glideTypingEnabled
        mutable[Keys.DOUBLE_SPACE_PERIOD] = next.doubleSpacePeriod
        mutable[Keys.LEARNING_ENABLED] = next.learningEnabled
        mutable[Keys.PER_APP_LEARNING_ENABLED] = next.perAppLearningEnabled
        mutable[Keys.PER_APP_LANGUAGE_MEMORY_ENABLED] = next.perAppLanguageMemoryEnabled
        mutable[Keys.PER_APP_LOCALE_MAP] = AppLocaleMemory.encode(next.perAppLocaleMap)
        mutable[Keys.INLINE_AUTOFILL_ENABLED] = next.inlineAutofillEnabled
        mutable[Keys.SMART_FILL_ENABLED] = next.smartFillEnabled
        mutable[Keys.SMART_PROFILE_AUTO_LEARN] = next.smartProfileAutoLearn
        mutable[Keys.PROFILE_AUTO_LEARN_NOTICE_SEEN] = next.profileAutoLearnNoticeSeen
        mutable[Keys.INCOGNITO_MODE] = next.incognitoMode
        if (stripLegacyPersonalKeys) {
            mutable.remove(Keys.PERSONAL_PROFILE_JSON)
            mutable.remove(Keys.SNIPPET_USER_NAME)
            mutable.remove(Keys.SNIPPET_USER_EMAIL)
        }
        mutable[Keys.INLINE_MATH_ENABLED] = next.inlineMathEnabled
        mutable[Keys.NATURAL_SHORTCUTS_ENABLED] = next.naturalShortcutsEnabled
        mutable[Keys.SWIPE_BACKSPACE_WORD] = next.swipeBackspaceDeleteWord
        mutable[Keys.QUICK_BAR_ACTIONS] = QuickBarAction.serialize(next.quickBarActions)
        mutable.remove(Keys.SHOW_WRITING_TOOLS_ICON)
        mutable.remove(Keys.SHOW_CLIPBOARD_ICON)
        mutable.remove(Keys.SHOW_SCAN_TEXT_ICON)
        mutable[Keys.VOICE_MODE] = next.voiceMode.name
        mutable[Keys.VOICE_PROCESSING_MODE] = next.voiceProcessingMode.name
        mutable[Keys.VOICE_TWO_PASS_PIPELINE_ENABLED] = next.voiceTwoPassPipelineEnabled
        mutable[Keys.VOICE_ENGINE] = next.voiceEngine.name
        mutable[Keys.VOICE_ENGINE_TIER] = next.voiceEngineTier.name
        mutable[Keys.SELECTED_WHISPER_MODEL_ID] = next.selectedWhisperModelId
        mutable[Keys.SELECTED_AUDIO_LLM_MODEL_ID] = next.selectedAudioLlmModelId
        mutable[Keys.VOICE_CLEANUP_PROMPT] = next.voiceCleanupPrompt
        mutable[Keys.VOICE_CLEANUP_USE_SYSTEM_LANG] = next.voiceCleanupUseSystemLanguage
        mutable[Keys.VOICE_REMOVE_FILLERS] = next.voiceRemoveFillers
        mutable[Keys.VOICE_AUTO_PUNCTUATE] = next.voiceAutoPunctuate
        mutable[Keys.VOICE_AUTO_BULLET_LISTS] = next.voiceAutoBulletLists
        mutable[Keys.VOICE_MULTILINGUAL_CODE_SWITCHING] = next.voiceMultilingualCodeSwitching
        mutable[Keys.VOICE_STRICT_LANGUAGE_LOCK] = next.voiceStrictLanguageLock
        mutable[Keys.VOICE_CLOUD_SEND_CONTEXT] = next.voiceCloudSendContext
        mutable[Keys.VOICE_CLOUD_SEND_VOCABULARY] = next.voiceCloudSendVocabulary
        mutable[Keys.BACKUP_SETTINGS_ONLY] = next.backupSettingsOnly
        mutable[Keys.VOICE_MINIMIZE_BUTTON] = next.voiceMinimizeButton
        mutable[Keys.VOICE_ROTATION_GRACE_MS] = next.voiceRotationGraceMs.coerceIn(500L, 4000L)
        mutable[Keys.VOICE_AI_POLISH] = next.voiceAiPolish
        mutable[Keys.VOICE_SILENCE_AUTO_STOP] = next.voiceSilenceAutoStop.name
        mutable[Keys.VOICE_ONBOARDING_SEEN] = next.voiceOnboardingSeen
        mutable[Keys.STT_PIPELINE_MODE] = next.sttPipelineMode.name
        mutable[Keys.DIALECT_PROFILE] = next.dialectProfile.name
        mutable[Keys.BAVARIAN_TYPING_ENABLED] = next.bavarianTypingEnabled
        mutable[Keys.AI_WRITING_TOOLS_ENABLED] = next.aiWritingToolsEnabled
        mutable.remove(booleanPreferencesKey("ai_support_all_keyboards"))
        mutable[Keys.SELECTED_LLM_MODEL_ID] = next.selectedLlmModelId
        mutable[Keys.AI_PROVIDER] = next.aiProvider.name
        mutable[Keys.AI_MODEL] = next.aiModel
        mutable[Keys.AI_CUSTOM_ENDPOINT] = next.aiCustomEndpoint
        mutable[Keys.AI_FALLBACK_PROVIDER] = next.aiFallbackProvider.name
        mutable[Keys.AI_FALLBACK_MODEL] = next.aiFallbackModel
        mutable[Keys.DICTATION_PROVIDER] = next.dictationProvider.name
        mutable[Keys.DICTATION_MODEL] = next.dictationModel
        mutable[Keys.DICTATION_FALLBACK_PROVIDER] = next.dictationFallbackProvider.name
        mutable[Keys.DICTATION_FALLBACK_MODEL] = next.dictationFallbackModel
        mutable[Keys.CLEANUP_PROVIDER] = next.cleanupProvider.name
        mutable[Keys.CLEANUP_MODEL] = next.cleanupModel
        mutable[Keys.CLEANUP_FALLBACK_PROVIDER] = next.cleanupFallbackProvider.name
        mutable[Keys.CLEANUP_FALLBACK_MODEL] = next.cleanupFallbackModel
        mutable[Keys.CLOUD_CONSENTED_PROVIDERS] = next.consentedCloudProviders
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString(",")
        mutable[Keys.AI_ONBOARDING_SEEN] = next.aiOnboardingSeen
        mutable[Keys.CLIPBOARD_ENABLED] = next.clipboardEnabled
        mutable[Keys.CLIPBOARD_RETENTION] = next.clipboardRetention.name
        mutable[Keys.CLIPBOARD_MAX_ITEMS] = next.clipboardMaxItems.coerceIn(20, 200)
        mutable[Keys.SCREENSHOT_SUGGESTION_CHIP] = next.screenshotSuggestionChip
        mutable[Keys.CLIPBOARD_SENSITIVE_MASKED_CHIP] = next.clipboardSensitiveMaskedChip
        mutable[Keys.CLIPBOARD_AUTO_CLEAR_SYSTEM_SENSITIVE] = next.clipboardAutoClearSystemSensitive
        mutable.remove(booleanPreferencesKey("auto_copy_screenshots"))
        mutable[Keys.EMOJI_SCALE] = next.emojiScale.coerceIn(20, 34)
        mutable[Keys.CANDIDATE_EMOJI_SUGGESTIONS] = next.candidateEmojiSuggestions
    }

    companion object {
        internal const val CURRENT_VOICE_PREFS_MIGRATION_VERSION = 1

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: TapwingPreferencesRepository? = null

        fun getInstance(context: Context): TapwingPreferencesRepository {
            val appCtx = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: TapwingPreferencesRepository(appCtx).also { instance = it }
            }
        }

        fun isUserUnlocked(context: Context): Boolean {
            val um = context.getSystemService(UserManager::class.java)
            return um?.isUserUnlocked ?: false
        }

        internal fun parseVoiceDictationMode(raw: String?): VoiceDictationMode = when (raw?.trim()?.uppercase()) {
            null, "" -> VoiceDictationMode.NATURAL_CLEANUP
            "STANDARD", "VERBATIM" -> VoiceDictationMode.VERBATIM
            "CONCISE" -> VoiceDictationMode.CONCISE
            "NATURAL_CLEANUP" -> VoiceDictationMode.NATURAL_CLEANUP
            else -> parseEnum(raw, VoiceDictationMode.NATURAL_CLEANUP)
        }

        internal fun resolveLegacyDictationProvider(
            explicitRaw: String?,
            aiProvider: AiProviderType
        ): AiProviderType {
            parseEnumOrNull<AiProviderType>(explicitRaw?.trim()?.uppercase())?.let { return it }
            return if (aiProvider == AiProviderType.GEMINI_API || aiProvider == AiProviderType.OPENAI_COMPATIBLE) {
                aiProvider
            } else {
                AiProviderType.GROQ_API
            }
        }

        internal fun resolveLegacyCleanupProvider(
            explicitRaw: String?,
            aiProvider: AiProviderType
        ): AiProviderType =
            parseEnumOrNull<AiProviderType>(explicitRaw?.trim()?.uppercase()) ?: aiProvider

        internal fun resolveLegacyCleanupModel(
            explicitModel: String?,
            aiModel: String?,
            cleanupProvider: AiProviderType
        ): String = AiModelCatalog.migrateDeprecatedModelId(
            provider = cleanupProvider,
            modelId = explicitModel ?: aiModel.orEmpty(),
            isAudio = false
        )

        internal fun migrateVoiceProcessingMode(
            explicitRaw: String?,
            voiceEngine: VoiceEngineMode,
            voiceEngineTier: VoiceEngineTierPreference,
            cleanupProvider: AiProviderType,
            voiceAiPolish: Boolean,
            sttPipelineMode: com.tapwing.keyboard.stt.SttPipelineMode? = null
        ): VoiceProcessingMode {
            if (!explicitRaw.isNullOrBlank()) {
                parseEnumOrNull<VoiceProcessingMode>(explicitRaw.trim().uppercase())?.let { return it }
            }
            if (sttPipelineMode == com.tapwing.keyboard.stt.SttPipelineMode.LOCAL_ONLY) {
                return VoiceProcessingMode.OFFLINE_ONLY
            }
            if (voiceEngine == VoiceEngineMode.CLOUD ||
                voiceEngine == VoiceEngineMode.GEMINI_LIVE ||
                voiceEngineTier == VoiceEngineTierPreference.CLOUD ||
                sttPipelineMode == com.tapwing.keyboard.stt.SttPipelineMode.RAMBLER_DIRECT_AUDIO ||
                sttPipelineMode == com.tapwing.keyboard.stt.SttPipelineMode.CUSTOM_BYOK
            ) {
                return VoiceProcessingMode.BEST_QUALITY
            }
            val usesCloudCleanup = voiceAiPolish && CloudProviderPolicy.isCloudProvider(cleanupProvider)
            if (!usesCloudCleanup && (
                    voiceEngine == VoiceEngineMode.LOCAL_WHISPER ||
                        voiceEngine == VoiceEngineMode.ON_DEVICE_SPEECH ||
                        voiceEngineTier == VoiceEngineTierPreference.LOCAL_BASIC ||
                        voiceEngineTier == VoiceEngineTierPreference.LOCAL_PLUS ||
                        voiceEngineTier == VoiceEngineTierPreference.LOCAL_AUDIO_LLM
                    )
            ) {
                return VoiceProcessingMode.OFFLINE_ONLY
            }
            return VoiceProcessingMode.AUTOMATIC
        }

        fun applyConsumerProcessingMode(
            prefs: TapwingPrefs,
            mode: VoiceProcessingMode
        ): TapwingPrefs = when (mode) {
            VoiceProcessingMode.AUTOMATIC -> prefs.copy(
                voiceProcessingMode = VoiceProcessingMode.AUTOMATIC,
                voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
                voiceEngineTier = VoiceEngineTierPreference.AUTO
            )
            VoiceProcessingMode.OFFLINE_ONLY -> prefs.copy(
                voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                voiceEngineTier = if (prefs.voiceEngineTier == VoiceEngineTierPreference.CLOUD) {
                    VoiceEngineTierPreference.AUTO
                } else {
                    prefs.voiceEngineTier
                }
            )
            VoiceProcessingMode.BEST_QUALITY -> prefs.copy(
                voiceProcessingMode = VoiceProcessingMode.BEST_QUALITY,
                voiceEngine = VoiceEngineMode.CLOUD,
                voiceEngineTier = VoiceEngineTierPreference.CLOUD
            )
        }

        internal fun parseThemeMode(raw: String?): ThemeMode = when (raw?.trim()) {
            null, "" -> ThemeMode.SLATE
            "PIXEL_SLATE" -> ThemeMode.SLATE
            "PIXEL_BLUE" -> ThemeMode.COBALT
            else -> parseEnum(raw, ThemeMode.SLATE)
        }

        internal fun parseStringSet(raw: String?): Set<String> =
            raw.orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()

        private inline fun <reified T : Enum<T>> parseEnumOrNull(raw: String?): T? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim()
            return enumValues<T>().firstOrNull { it.name == normalized }
        }

        private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T =
            parseEnumOrNull<T>(raw) ?: default
    }
}
