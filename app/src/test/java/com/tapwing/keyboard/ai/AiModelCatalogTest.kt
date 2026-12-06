// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.PersonalProfileStorage
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.voice.CloudDictation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AiModelCatalogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun catalogAndDefaultsContainNoKnownDeprecatedModelIds() {
        val deprecatedLower = AiModelCatalog.KNOWN_DEPRECATED_MODEL_IDS.map { it.lowercase() }.toSet()

        AiModelCatalog.allModels.forEach { (provider, presets) ->
            presets.forEach { preset ->
                assertFalse(
                    "Deprecated model '${preset.id}' must not appear in catalog for $provider",
                    preset.id.lowercase() in deprecatedLower
                )
            }
        }

        AiProviderType.entries.forEach { provider ->
            val defaultText = AiModelCatalog.defaultTextModelFor(provider)
            val defaultAudio = AiModelCatalog.defaultAudioModelFor(provider)
            assertFalse(
                "Deprecated default text model '$defaultText' for $provider",
                defaultText.lowercase() in deprecatedLower
            )
            assertFalse(
                "Deprecated default audio model '$defaultAudio' for $provider",
                defaultAudio.lowercase() in deprecatedLower
            )
        }

        assertFalse(CloudDictation.GEMINI_MODEL.lowercase() in deprecatedLower)
        assertFalse(CloudDictation.GROQ_MODEL.lowercase() in deprecatedLower)
        assertFalse(CloudDictation.OPENAI_MODEL.lowercase() in deprecatedLower)
        assertFalse(CloudAiClient.DEFAULT_GROQ_MODEL.lowercase() in deprecatedLower)
    }

    @Test
    fun migrateDeprecatedModelIdReplacesRetiredIdsAndPreservesCustomIds() {
        assertEquals(
            "gpt-5.4-mini",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "gpt-4.1-mini", isAudio = false)
        )
        assertEquals(
            "gpt-5.4-mini",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "gpt-4.1-nano", isAudio = false)
        )
        assertEquals(
            "gpt-5.4-mini",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "gpt-4o-mini", isAudio = false)
        )
        assertEquals(
            "gpt-transcribe",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "whisper-1", isAudio = true)
        )
        assertEquals(
            "gpt-transcribe",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "gpt-4o-mini-transcribe", isAudio = true)
        )
        assertEquals(
            "gemini-3.8-flash",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.GEMINI_API, "gemini-2.5-flash", isAudio = false)
        )
        assertEquals(
            "gemini-3.5-flash-lite",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.GEMINI_API, "gemini-2.5-flash", isAudio = true)
        )
        assertEquals(
            "grok-4.20",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.XAI_API, "grok-3-mini", isAudio = false)
        )
        assertEquals(
            "openrouter/free",
            AiModelCatalog.migrateDeprecatedModelId(
                AiProviderType.OPENROUTER_API,
                "meta-llama/llama-3.3-70b-instruct:free",
                isAudio = false
            )
        )

        // Custom user-entered IDs and blank values must never be altered
        assertEquals(
            "my-custom-vllm-model",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "my-custom-vllm-model", isAudio = false)
        )
        assertEquals(
            "",
            AiModelCatalog.migrateDeprecatedModelId(AiProviderType.OPENAI_COMPATIBLE, "", isAudio = false)
        )
    }

    @Test
    fun preferencesRepositoryMigratesDeprecatedModelsAndPreservesConsentAndCustomIds() = runTest {
        val dataStoreFile = File(tempFolder.root, "model_migration_test.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { dataStoreFile }
        )
        val profileStorage = PersonalProfileStorage(
            isUnlocked = { false },
            kvStore = object : PersonalProfileStorage.KvStore {
                override fun getString(key: String): String? = null
                override fun getBoolean(key: String, default: Boolean): Boolean = default
                override fun putValues(strings: Map<String, String?>, booleans: Map<String, Boolean>) = Unit
                override fun clearAll() = Unit
            },
            cipherBackend = object : PersonalProfileStorage.CipherBackend {
                override fun encrypt(plainText: String): Pair<String, String> = plainText to ""
                override fun decrypt(cipherB64: String, ivB64: String): String = cipherB64
            }
        )

        dataStore.edit { mutable ->
            mutable[TapwingPreferencesRepository.Keys.AI_PROVIDER] = AiProviderType.OPENAI_COMPATIBLE.name
            mutable[TapwingPreferencesRepository.Keys.AI_MODEL] = "gpt-4.1-mini"
            mutable[TapwingPreferencesRepository.Keys.AI_FALLBACK_PROVIDER] = AiProviderType.OPENAI_COMPATIBLE.name
            mutable[TapwingPreferencesRepository.Keys.AI_FALLBACK_MODEL] = "my-custom-ollama-model"
            mutable[TapwingPreferencesRepository.Keys.DICTATION_PROVIDER] = AiProviderType.OPENAI_COMPATIBLE.name
            mutable[TapwingPreferencesRepository.Keys.DICTATION_MODEL] = "gpt-4o-mini-transcribe"
            mutable[TapwingPreferencesRepository.Keys.CLEANUP_PROVIDER] = AiProviderType.XAI_API.name
            mutable[TapwingPreferencesRepository.Keys.CLEANUP_MODEL] = "grok-3-mini"
            mutable[TapwingPreferencesRepository.Keys.CLOUD_CONSENTED_PROVIDERS] =
                "${AiProviderType.OPENAI_COMPATIBLE.name},${AiProviderType.XAI_API.name}"
        }

        val repo = TapwingPreferencesRepository(
            dataStore = dataStore,
            profileStorage = profileStorage,
            isUserUnlockedProvider = { false }
        )

        val migrated = repo.prefsFlow.first()
        assertEquals("gpt-5.4-mini", migrated.aiModel)
        assertEquals("my-custom-ollama-model", migrated.aiFallbackModel)
        assertEquals("gpt-transcribe", migrated.dictationModel)
        assertEquals("grok-4.20", migrated.cleanupModel)
        assertTrue(AiProviderType.OPENAI_COMPATIBLE.name in migrated.consentedCloudProviders)
        assertTrue(AiProviderType.XAI_API.name in migrated.consentedCloudProviders)

        // Verify persisted back to DataStore
        val stored = dataStore.data.first()
        assertEquals("gpt-5.4-mini", stored[TapwingPreferencesRepository.Keys.AI_MODEL])
        assertEquals("my-custom-ollama-model", stored[TapwingPreferencesRepository.Keys.AI_FALLBACK_MODEL])
        assertEquals("gpt-transcribe", stored[TapwingPreferencesRepository.Keys.DICTATION_MODEL])
        assertEquals("grok-4.20", stored[TapwingPreferencesRepository.Keys.CLEANUP_MODEL])
    }
}
