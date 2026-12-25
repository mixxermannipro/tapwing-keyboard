// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.tapwing.keyboard.stt.SttPipelineMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LegacyVoicePrefsMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun migrateVoiceProcessingModeCoversAllLegacyAxes() {
        // Explicit valid value always wins
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = "offline_only",
                voiceEngine = VoiceEngineMode.CLOUD,
                voiceEngineTier = VoiceEngineTierPreference.CLOUD,
                cleanupProvider = AiProviderType.GEMINI_API,
                voiceAiPolish = true,
                sttPipelineMode = SttPipelineMode.RAMBLER_DIRECT_AUDIO
            )
        )

        // Invalid explicit string falls back to deriving from legacy axes
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = "LEGACY_UNKNOWN_VALUE",
                voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
                voiceEngineTier = VoiceEngineTierPreference.AUTO,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceAiPolish = true,
                sttPipelineMode = SttPipelineMode.LOCAL_ONLY
            )
        )

        // sttPipelineMode LOCAL_ONLY enforces OFFLINE_ONLY even if legacy cloud axes were stale
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.CLOUD,
                voiceEngineTier = VoiceEngineTierPreference.CLOUD,
                cleanupProvider = AiProviderType.GROQ_API,
                voiceAiPolish = true,
                sttPipelineMode = SttPipelineMode.LOCAL_ONLY
            )
        )

        // RAMBLER_DIRECT_AUDIO and CUSTOM_BYOK map to BEST_QUALITY
        assertEquals(
            VoiceProcessingMode.BEST_QUALITY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
                voiceEngineTier = VoiceEngineTierPreference.AUTO,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceAiPolish = false,
                sttPipelineMode = SttPipelineMode.RAMBLER_DIRECT_AUDIO
            )
        )
        assertEquals(
            VoiceProcessingMode.BEST_QUALITY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
                voiceEngineTier = VoiceEngineTierPreference.AUTO,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                voiceAiPolish = false,
                sttPipelineMode = SttPipelineMode.CUSTOM_BYOK
            )
        )

        // Hybrid local STT + cloud cleanup stays AUTOMATIC
        assertEquals(
            VoiceProcessingMode.AUTOMATIC,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_PLUS,
                cleanupProvider = AiProviderType.GROQ_API,
                voiceAiPolish = true,
                sttPipelineMode = SttPipelineMode.TURBO_FREE_CASCADE
            )
        )

        // Local STT with cloud cleanup disabled stays OFFLINE_ONLY
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_PLUS,
                cleanupProvider = AiProviderType.GROQ_API,
                voiceAiPolish = false,
                sttPipelineMode = SttPipelineMode.TURBO_FREE_CASCADE
            )
        )

        // Local audio LLM tier with local cleanup maps to OFFLINE_ONLY
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            TapwingPreferencesRepository.migrateVoiceProcessingMode(
                explicitRaw = null,
                voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
                voiceEngineTier = VoiceEngineTierPreference.LOCAL_AUDIO_LLM,
                cleanupProvider = AiProviderType.LOCAL_LLM,
                voiceAiPolish = true
            )
        )
    }

    @Test
    fun legacyProviderAndModelHelpersPreserveUserChoicesAndMigrateDeprecatedIds() {
        assertEquals(
            AiProviderType.GEMINI_API,
            TapwingPreferencesRepository.resolveLegacyDictationProvider(null, AiProviderType.GEMINI_API)
        )
        assertEquals(
            AiProviderType.OPENAI_COMPATIBLE,
            TapwingPreferencesRepository.resolveLegacyDictationProvider(null, AiProviderType.OPENAI_COMPATIBLE)
        )
        assertEquals(
            AiProviderType.GROQ_API,
            TapwingPreferencesRepository.resolveLegacyDictationProvider(null, AiProviderType.LOCAL_RULES)
        )
        assertEquals(
            AiProviderType.OPENROUTER_API,
            TapwingPreferencesRepository.resolveLegacyDictationProvider("openrouter_api", AiProviderType.GEMINI_API)
        )
        assertEquals(
            AiProviderType.GEMINI_API,
            TapwingPreferencesRepository.resolveLegacyCleanupProvider(null, AiProviderType.GEMINI_API)
        )
        assertEquals(
            "gemini-3.8-flash",
            TapwingPreferencesRepository.resolveLegacyCleanupModel(null, "gemini-2.5-flash", AiProviderType.GEMINI_API)
        )
        assertEquals(
            "my-custom-vllm-model",
            TapwingPreferencesRepository.resolveLegacyCleanupModel(
                explicitModel = "my-custom-vllm-model",
                aiModel = "gemini-2.5-flash",
                cleanupProvider = AiProviderType.OPENAI_COMPATIBLE
            )
        )
        assertEquals(
            "",
            TapwingPreferencesRepository.resolveLegacyCleanupModel(
                explicitModel = "",
                aiModel = "gemini-2.5-flash",
                cleanupProvider = AiProviderType.GEMINI_API
            )
        )
    }

    @Test
    fun oneTimeDataStoreMigrationIsIdempotentAndPreservesPrivacyFlags() = runTest {
        val repo = createTestRepository("voice_migration_idempotent.preferences_pb")
        val dataStore = repoDataStoreFor("voice_migration_idempotent.preferences_pb")

        dataStore.edit { mutable ->
            mutable[TapwingPreferencesRepository.Keys.VOICE_MODE] = "STANDARD"
            mutable[TapwingPreferencesRepository.Keys.VOICE_TWO_PASS_PIPELINE_ENABLED] = false
            mutable[TapwingPreferencesRepository.Keys.VOICE_ENGINE] = VoiceEngineMode.LOCAL_WHISPER.name
            mutable[TapwingPreferencesRepository.Keys.VOICE_ENGINE_TIER] = VoiceEngineTierPreference.LOCAL_PLUS.name
            mutable[TapwingPreferencesRepository.Keys.STT_PIPELINE_MODE] = SttPipelineMode.LOCAL_ONLY.name
            mutable[TapwingPreferencesRepository.Keys.VOICE_SILENCE_AUTO_STOP] = SilenceAutoStop.SECONDS_10.name
            mutable[TapwingPreferencesRepository.Keys.AI_PROVIDER] = AiProviderType.GEMINI_API.name
            mutable[TapwingPreferencesRepository.Keys.AI_MODEL] = "gemini-2.5-flash"
            mutable[TapwingPreferencesRepository.Keys.DICTATION_MODEL] = "whisper-1"
            mutable[TapwingPreferencesRepository.Keys.INCOGNITO_MODE] = true
            mutable[TapwingPreferencesRepository.Keys.CLOUD_CONSENTED_PROVIDERS] = "GEMINI_API,GROQ_API"
            mutable[TapwingPreferencesRepository.Keys.VOICE_CLOUD_SEND_CONTEXT] = true
            mutable[TapwingPreferencesRepository.Keys.VOICE_CLOUD_SEND_VOCABULARY] = true
            mutable[TapwingPreferencesRepository.Keys.BACKUP_SETTINGS_ONLY] = true
            mutable[TapwingPreferencesRepository.Keys.AI_CUSTOM_ENDPOINT] = "https://local.example/v1"
        }

        val migratedPrefs = repo.prefsFlow.first()
        assertEquals(VoiceDictationMode.VERBATIM, migratedPrefs.voiceMode)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, migratedPrefs.voiceProcessingMode)
        assertTrue(migratedPrefs.voiceTwoPassPipelineEnabled)
        assertEquals(VoiceEngineMode.LOCAL_WHISPER, migratedPrefs.voiceEngine)
        assertEquals(VoiceEngineTierPreference.LOCAL_PLUS, migratedPrefs.voiceEngineTier)
        assertEquals(SttPipelineMode.LOCAL_ONLY, migratedPrefs.sttPipelineMode)
        assertEquals(SilenceAutoStop.SECONDS_10, migratedPrefs.voiceSilenceAutoStop)
        assertEquals(AiProviderType.GEMINI_API, migratedPrefs.dictationProvider)
        assertEquals(AiProviderType.GEMINI_API, migratedPrefs.cleanupProvider)
        assertEquals("gemini-3.8-flash", migratedPrefs.aiModel)
        assertEquals("gemini-3.8-flash", migratedPrefs.cleanupModel)
        assertEquals("gemini-3.5-transcribe", migratedPrefs.dictationModel)
        assertEquals("https://local.example/v1", migratedPrefs.aiCustomEndpoint)

        // Privacy flags and consents remain untouched
        assertTrue(migratedPrefs.incognitoMode)
        assertEquals(setOf("GEMINI_API", "GROQ_API"), migratedPrefs.consentedCloudProviders)
        assertTrue(migratedPrefs.voiceCloudSendContext)
        assertTrue(migratedPrefs.voiceCloudSendVocabulary)
        assertTrue(migratedPrefs.backupSettingsOnly)

        // Wait until the onEach DataStore migration edit commits
        val persistedAfterFirst = dataStore.data.first {
            (it[TapwingPreferencesRepository.Keys.VOICE_PREFS_MIGRATION_VERSION] ?: 0) >=
                TapwingPreferencesRepository.CURRENT_VOICE_PREFS_MIGRATION_VERSION
        }
        assertEquals(
            TapwingPreferencesRepository.CURRENT_VOICE_PREFS_MIGRATION_VERSION,
            persistedAfterFirst[TapwingPreferencesRepository.Keys.VOICE_PREFS_MIGRATION_VERSION]
        )
        assertEquals("VERBATIM", persistedAfterFirst[TapwingPreferencesRepository.Keys.VOICE_MODE])
        assertEquals("OFFLINE_ONLY", persistedAfterFirst[TapwingPreferencesRepository.Keys.VOICE_PROCESSING_MODE])
        assertEquals(true, persistedAfterFirst[TapwingPreferencesRepository.Keys.VOICE_TWO_PASS_PIPELINE_ENABLED])
        assertEquals("GEMINI_API", persistedAfterFirst[TapwingPreferencesRepository.Keys.DICTATION_PROVIDER])
        assertEquals("GEMINI_API", persistedAfterFirst[TapwingPreferencesRepository.Keys.CLEANUP_PROVIDER])
        assertEquals("gemini-3.8-flash", persistedAfterFirst[TapwingPreferencesRepository.Keys.CLEANUP_MODEL])
        assertEquals("gemini-3.8-flash", persistedAfterFirst[TapwingPreferencesRepository.Keys.AI_MODEL])

        // Second run MUST be a no-op (idempotent)
        var secondRunChanged = true
        dataStore.edit { mutable ->
            secondRunChanged = repo.migrateLegacyVoicePreferences(mutable)
        }
        assertFalse(secondRunChanged)
        assertEquals(persistedAfterFirst.asMap(), dataStore.data.first().asMap())

        // Subsequent user updates are never overwritten by migration
        repo.update { it.copy(voiceProcessingMode = VoiceProcessingMode.AUTOMATIC) }
        assertEquals(VoiceProcessingMode.AUTOMATIC, repo.prefsFlow.first().voiceProcessingMode)
        assertEquals(
            "AUTOMATIC",
            dataStore.data.first()[TapwingPreferencesRepository.Keys.VOICE_PROCESSING_MODE]
        )
    }

    @Test
    fun updateBeforeFirstFlowReadRunsOneTimeMigrationAndRespectsUserTransform() = runTest {
        val file = File(tempFolder.root, "update_first.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { file }
        )
        val repo = TapwingPreferencesRepository(
            dataStore = dataStore,
            profileStorage = PersonalProfileStorage(
                isUnlocked = { false },
                kvStore = EmptyKvStore(),
                cipherBackend = NoOpCipherBackend()
            ),
            isUserUnlockedProvider = { false }
        )

        dataStore.edit { mutable ->
            mutable[TapwingPreferencesRepository.Keys.STT_PIPELINE_MODE] = SttPipelineMode.RAMBLER_DIRECT_AUDIO.name
            mutable[TapwingPreferencesRepository.Keys.VOICE_MODE] = "STANDARD"
            mutable[TapwingPreferencesRepository.Keys.AI_PROVIDER] = AiProviderType.OPENAI_COMPATIBLE.name
            mutable[TapwingPreferencesRepository.Keys.AI_MODEL] = "my-local-model"
        }

        repo.update { it.copy(hapticFeedback = false) }
        val persisted = dataStore.data.first()
        assertEquals(
            TapwingPreferencesRepository.CURRENT_VOICE_PREFS_MIGRATION_VERSION,
            persisted[TapwingPreferencesRepository.Keys.VOICE_PREFS_MIGRATION_VERSION]
        )
        assertEquals("BEST_QUALITY", persisted[TapwingPreferencesRepository.Keys.VOICE_PROCESSING_MODE])
        assertEquals("VERBATIM", persisted[TapwingPreferencesRepository.Keys.VOICE_MODE])
        assertEquals("OPENAI_COMPATIBLE", persisted[TapwingPreferencesRepository.Keys.DICTATION_PROVIDER])
        assertEquals("my-local-model", persisted[TapwingPreferencesRepository.Keys.CLEANUP_MODEL])
        assertEquals(false, persisted[TapwingPreferencesRepository.Keys.HAPTIC_FEEDBACK])
    }

    @Test
    fun backupRoundTripV29ToV211PreservesAllVoiceValuesWithoutDataLoss() {
        val v211Prefs = TapwingPrefs(
            voiceMode = VoiceDictationMode.CONCISE,
            voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
            voiceTwoPassPipelineEnabled = true,
            voiceEngine = VoiceEngineMode.LOCAL_WHISPER,
            voiceEngineTier = VoiceEngineTierPreference.LOCAL_PLUS,
            selectedWhisperModelId = "sherpa-canary-180m-flash-int8",
            selectedAudioLlmModelId = "gemma-4-e4b-it-litertlm",
            voiceCleanupPrompt = "Keep technical terms exact",
            voiceCleanupUseSystemLanguage = false,
            voiceRemoveFillers = false,
            voiceAutoPunctuate = true,
            voiceAutoBulletLists = false,
            voiceMultilingualCodeSwitching = false,
            voiceStrictLanguageLock = true,
            voiceCloudSendContext = false,
            voiceCloudSendVocabulary = true,
            backupSettingsOnly = true,
            voiceMinimizeButton = false,
            voiceRotationGraceMs = 3000L,
            voiceAiPolish = false,
            voiceSilenceAutoStop = SilenceAutoStop.SECONDS_6,
            voiceOnboardingSeen = true,
            sttPipelineMode = SttPipelineMode.LOCAL_ONLY,
            dialectProfile = DialectProfile.AUSTRIAN,
            bavarianTypingEnabled = true,
            aiWritingToolsEnabled = true,
            selectedLlmModelId = "llm-qwen3.5-2b-q4km",
            aiProvider = AiProviderType.LOCAL_LLM,
            aiModel = "qwen3.5-2b",
            aiCustomEndpoint = "https://my-host.local/v1",
            aiFallbackProvider = AiProviderType.LOCAL_RULES,
            aiFallbackModel = "rules-fallback",
            dictationProvider = AiProviderType.OPENAI_COMPATIBLE,
            dictationModel = "custom-asr-v1",
            dictationFallbackProvider = AiProviderType.LOCAL_LLM,
            dictationFallbackModel = "fallback-asr",
            cleanupProvider = AiProviderType.LOCAL_LLM,
            cleanupModel = "custom-cleanup-v1",
            cleanupFallbackProvider = AiProviderType.LOCAL_RULES,
            cleanupFallbackModel = "cleanup-rules",
            consentedCloudProviders = setOf("GEMINI_API")
        )

        val exportedOnce = SettingsBackupCodec.exportProfileToJson(v211Prefs, "v2.11", appVersion = "2.11.1")
        val restoredOnce = SettingsBackupCodec.importFromJson(exportedOnce, TapwingPrefs(consentedCloudProviders = setOf("LOCAL_ONLY")))
        val exportedTwice = SettingsBackupCodec.exportProfileToJson(restoredOnce, "v2.11", appVersion = "2.11.1")
        val restoredTwice = SettingsBackupCodec.importFromJson(exportedTwice, TapwingPrefs(consentedCloudProviders = setOf("LOCAL_ONLY")))

        assertEquals(SilenceAutoStop.SECONDS_6, restoredOnce.voiceSilenceAutoStop)
        assertEquals(v211Prefs.voiceMode, restoredOnce.voiceMode)
        assertEquals(v211Prefs.voiceProcessingMode, restoredOnce.voiceProcessingMode)
        assertEquals(v211Prefs.voiceTwoPassPipelineEnabled, restoredOnce.voiceTwoPassPipelineEnabled)
        assertEquals(v211Prefs.voiceEngine, restoredOnce.voiceEngine)
        assertEquals(v211Prefs.voiceEngineTier, restoredOnce.voiceEngineTier)
        assertEquals(v211Prefs.selectedWhisperModelId, restoredOnce.selectedWhisperModelId)
        assertEquals(v211Prefs.selectedAudioLlmModelId, restoredOnce.selectedAudioLlmModelId)
        assertEquals(v211Prefs.voiceCleanupPrompt, restoredOnce.voiceCleanupPrompt)
        assertEquals(v211Prefs.voiceCleanupUseSystemLanguage, restoredOnce.voiceCleanupUseSystemLanguage)
        assertEquals(v211Prefs.voiceRemoveFillers, restoredOnce.voiceRemoveFillers)
        assertEquals(v211Prefs.voiceAutoPunctuate, restoredOnce.voiceAutoPunctuate)
        assertEquals(v211Prefs.voiceAutoBulletLists, restoredOnce.voiceAutoBulletLists)
        assertEquals(v211Prefs.voiceMultilingualCodeSwitching, restoredOnce.voiceMultilingualCodeSwitching)
        assertEquals(v211Prefs.voiceStrictLanguageLock, restoredOnce.voiceStrictLanguageLock)
        assertEquals(v211Prefs.voiceCloudSendContext, restoredOnce.voiceCloudSendContext)
        assertEquals(v211Prefs.voiceCloudSendVocabulary, restoredOnce.voiceCloudSendVocabulary)
        assertEquals(v211Prefs.backupSettingsOnly, restoredOnce.backupSettingsOnly)
        assertEquals(v211Prefs.voiceMinimizeButton, restoredOnce.voiceMinimizeButton)
        assertEquals(v211Prefs.voiceRotationGraceMs, restoredOnce.voiceRotationGraceMs)
        assertEquals(v211Prefs.voiceAiPolish, restoredOnce.voiceAiPolish)
        assertEquals(v211Prefs.voiceOnboardingSeen, restoredOnce.voiceOnboardingSeen)
        assertEquals(v211Prefs.sttPipelineMode, restoredOnce.sttPipelineMode)
        assertEquals(v211Prefs.dialectProfile, restoredOnce.dialectProfile)
        assertEquals(v211Prefs.bavarianTypingEnabled, restoredOnce.bavarianTypingEnabled)
        assertEquals(v211Prefs.dictationProvider, restoredOnce.dictationProvider)
        assertEquals(v211Prefs.dictationModel, restoredOnce.dictationModel)
        assertEquals(v211Prefs.dictationFallbackProvider, restoredOnce.dictationFallbackProvider)
        assertEquals(v211Prefs.dictationFallbackModel, restoredOnce.dictationFallbackModel)
        assertEquals(v211Prefs.cleanupProvider, restoredOnce.cleanupProvider)
        assertEquals(v211Prefs.cleanupModel, restoredOnce.cleanupModel)
        assertEquals(v211Prefs.cleanupFallbackProvider, restoredOnce.cleanupFallbackProvider)
        assertEquals(v211Prefs.cleanupFallbackModel, restoredOnce.cleanupFallbackModel)
        assertEquals(setOf("LOCAL_ONLY"), restoredOnce.consentedCloudProviders)
        assertEquals(restoredOnce, restoredTwice)
    }

    @Test
    fun legacyV29AndV210BackupsMigrateProvidersModelsAndModesCleanly() {
        val v29Json = """
            {
              "schemaVersion": 1,
              "appVersion": "2.9.0",
              "voiceMode": "STANDARD",
              "aiProvider": "GEMINI_API",
              "aiModel": "gemini-2.5-flash",
              "dictationModel": "whisper-1",
              "voiceAiPolish": true
            }
        """.trimIndent()
        val restoredV29 = SettingsBackupCodec.importFromJson(v29Json)
        assertEquals(VoiceDictationMode.VERBATIM, restoredV29.voiceMode)
        assertEquals(AiProviderType.GEMINI_API, restoredV29.dictationProvider)
        assertEquals(AiProviderType.GEMINI_API, restoredV29.cleanupProvider)
        assertEquals("gemini-3.8-flash", restoredV29.aiModel)
        assertEquals("gemini-3.8-flash", restoredV29.cleanupModel)
        assertEquals("gemini-3.5-transcribe", restoredV29.dictationModel)
        assertTrue(restoredV29.consentedCloudProviders.isEmpty())

        val v210OfflineJson = """
            {
              "schemaVersion": 2,
              "appVersion": "2.10.0",
              "settings": {
                "sttPipelineMode": "LOCAL_ONLY",
                "voiceEngine": "AUTO_LOCAL_FIRST",
                "voiceEngineTier": "AUTO",
                "aiModel": "my-custom-vllm-model"
              }
            }
        """.trimIndent()
        val restoredV210Offline = SettingsBackupCodec.importFromJson(v210OfflineJson)
        assertEquals(VoiceProcessingMode.OFFLINE_ONLY, restoredV210Offline.voiceProcessingMode)
        assertEquals(SttPipelineMode.LOCAL_ONLY, restoredV210Offline.sttPipelineMode)
        assertEquals("my-custom-vllm-model", restoredV210Offline.aiModel)
        assertEquals("my-custom-vllm-model", restoredV210Offline.cleanupModel)

        val v210DirectAudioJson = """
            {
              "schemaVersion": 2,
              "appVersion": "2.10.0",
              "settings": {
                "sttPipelineMode": "RAMBLER_DIRECT_AUDIO",
                "voiceEngine": "AUTO_LOCAL_FIRST",
                "voiceEngineTier": "AUTO"
              }
            }
        """.trimIndent()
        val restoredV210Direct = SettingsBackupCodec.importFromJson(v210DirectAudioJson)
        assertEquals(VoiceProcessingMode.BEST_QUALITY, restoredV210Direct.voiceProcessingMode)
        assertEquals(SttPipelineMode.RAMBLER_DIRECT_AUDIO, restoredV210Direct.sttPipelineMode)
    }

    @Test
    fun freshDataStoreWithNullVoicePrefsMigratesWithoutError() = runTest {
        val file = File(tempFolder.root, "fresh.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { file }
        )
        val repo = TapwingPreferencesRepository(
            dataStore = dataStore,
            profileStorage = PersonalProfileStorage(
                isUnlocked = { false },
                kvStore = EmptyKvStore(),
                cipherBackend = NoOpCipherBackend()
            ),
            isUserUnlockedProvider = { false }
        )

        val prefs = repo.prefsFlow.first()
        assertEquals(VoiceProcessingMode.AUTOMATIC, prefs.voiceProcessingMode)
        assertTrue(prefs.voiceTwoPassPipelineEnabled)
        assertEquals(emptyPreferences().asMap().size, 0)

        val persisted = dataStore.data.first {
            it[TapwingPreferencesRepository.Keys.VOICE_PREFS_MIGRATION_VERSION] ==
                TapwingPreferencesRepository.CURRENT_VOICE_PREFS_MIGRATION_VERSION
        }
        assertNull(persisted[TapwingPreferencesRepository.Keys.DICTATION_PROVIDER])
        assertNull(persisted[TapwingPreferencesRepository.Keys.CLEANUP_PROVIDER])
        assertNull(persisted[TapwingPreferencesRepository.Keys.CLEANUP_MODEL])
    }

    private val dataStores = mutableMapOf<String, androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>>()

    private fun kotlinx.coroutines.test.TestScope.createTestRepository(fileName: String): TapwingPreferencesRepository {
        val file = File(tempFolder.root, fileName)
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { file }
        )
        dataStores[fileName] = dataStore
        return TapwingPreferencesRepository(
            dataStore = dataStore,
            profileStorage = PersonalProfileStorage(
                isUnlocked = { true },
                kvStore = EmptyKvStore(),
                cipherBackend = NoOpCipherBackend()
            ),
            isUserUnlockedProvider = { true }
        )
    }

    private fun repoDataStoreFor(fileName: String) =
        requireNotNull(dataStores[fileName]) { "Missing test datastore $fileName" }

    private class EmptyKvStore : PersonalProfileStorage.KvStore {
        override fun getString(key: String): String? = null
        override fun getBoolean(key: String, default: Boolean): Boolean = default
        override fun putValues(strings: Map<String, String?>, booleans: Map<String, Boolean>) = Unit
        override fun clearAll() = Unit
    }

    private class NoOpCipherBackend : PersonalProfileStorage.CipherBackend {
        override fun encrypt(plainText: String): Pair<String, String> = plainText to "iv"
        override fun decrypt(cipherB64: String, ivB64: String): String = cipherB64
    }
}
