// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.CloudTransparencyLog
import com.tapwing.keyboard.data.EncryptedFileStore
import com.tapwing.keyboard.data.LocalDataWiper
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.PersonalProfileStorage
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TextEncryptionCodec
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.voice.DictationContextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

class PrivacyHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class TestEnvelopeCodec : TextEncryptionCodec {
        override fun needsMigration(raw: String): Boolean =
            raw.isNotBlank() && !raw.startsWith("TESTENC:")

        override fun encrypt(plaintext: String): String {
            val encoded = Base64.getEncoder().encodeToString(plaintext.toByteArray(StandardCharsets.UTF_8))
            return "TESTENC:$encoded"
        }

        override fun decrypt(raw: String): String? {
            if (!raw.startsWith("TESTENC:")) return raw
            return runCatching {
                String(Base64.getDecoder().decode(raw.removePrefix("TESTENC:")), StandardCharsets.UTF_8)
            }.getOrNull()
        }
    }

    @Test
    fun encryptedFileStoreRoundTripsAndMigratesLegacyPlaintext() {
        val file = File(tempFolder.root, "legacy.json")
        file.writeText("""{"secret":"hello"}""")
        val codec = TestEnvelopeCodec()

        val firstRead = EncryptedFileStore.readDecrypted(file, codec)!!
        assertEquals("""{"secret":"hello"}""", firstRead.plaintext)
        assertTrue(firstRead.wasLegacyPlaintext)

        assertTrue(EncryptedFileStore.writeEncryptedAtomically(file, """{"secret":"hello"}""", codec, "test-"))
        assertFalse(file.readText().contains("hello"))
        assertTrue(file.readText().startsWith("TESTENC:"))

        val secondRead = EncryptedFileStore.readDecrypted(file, codec)!!
        assertEquals("""{"secret":"hello"}""", secondRead.plaintext)
        assertFalse(secondRead.wasLegacyPlaintext)
    }

    @Test
    fun sensitiveStoresEncryptOnDiskAndMigratePlaintext() {
        val codec = TestEnvelopeCodec()

        // 1. ClipboardStore
        val clipFile = File(tempFolder.root, "clips.json")
        val clipStore = ClipboardStore(storageFile = clipFile, synchronousPersistence = true, codec = codec)
        clipStore.addClip("Private clipboard note")
        assertTrue(clipFile.readText().startsWith("TESTENC:"))
        assertFalse(clipFile.readText().contains("Private clipboard note"))
        val reloadedClips = ClipboardStore(storageFile = clipFile, synchronousPersistence = true, codec = codec)
        assertEquals("Private clipboard note", reloadedClips.items.value.single().text)

        // 2. AdaptiveDictionaryStore (legacy plaintext -> encrypted on load)
        val dictFile = File(tempFolder.root, "dict.json")
        dictFile.writeText("""{"customWords":{"TapwingCustomWord":10},"learnedUnigrams":{"LearnedTopSecretWord":5}}""")
        val dictStore = AdaptiveDictionaryStore(storageFile = dictFile, synchronousPersistence = true, codec = codec)
        assertTrue(dictStore.listCustomWords().any { it.first == "TapwingCustomWord" })
        assertTrue(dictFile.readText().startsWith("TESTENC:"))
        assertFalse(dictFile.readText().contains("LearnedTopSecretWord"))

        // 3. TypingStatsStore
        val statsFile = File(tempFolder.root, "stats.json")
        val statsStore = TypingStatsStore(storageFile = statsFile, synchronousPersistence = true, codec = codec)
        statsStore.recordKeystroke(42, incognito = false)
        assertTrue(statsFile.readText().startsWith("TESTENC:"))
        assertFalse(statsFile.readText().contains("charactersTyped"))
        val reloadedStats = TypingStatsStore(storageFile = statsFile, synchronousPersistence = true, codec = codec)
        assertEquals(42L, reloadedStats.stats.value.charactersTyped)
    }

    @Test
    fun cloudDictationVocabularyIsStrictlyOptIn() {
        val normalSnap = EditorSessionSnapshot(
            packageName = "org.thoughtcrime.securesms",
            privateEditor = false,
            languageToolsAllowed = true
        )
        val vocab = setOf("TapwingSpecial", "Blasaditsch")

        // Default off: local gets vocab, cloud gets emptySet()
        val offBundle = DictationContextPolicy.buildContextBundle(
            snapshot = normalSnap,
            prefs = TapwingPrefs(voiceCloudSendContext = false, voiceCloudSendVocabulary = false),
            rawSurroundingBefore = "Hallo ",
            customVocabulary = vocab
        )
        assertEquals(vocab, offBundle.customVocabulary)
        assertTrue(offBundle.customVocabularyForCloud.isEmpty())

        // Opt-in on: cloud gets vocab unless incognito/private
        val onBundle = DictationContextPolicy.buildContextBundle(
            snapshot = normalSnap,
            prefs = TapwingPrefs(voiceCloudSendContext = false, voiceCloudSendVocabulary = true),
            rawSurroundingBefore = "Hallo ",
            customVocabulary = vocab
        )
        assertEquals(vocab, onBundle.customVocabularyForCloud)
        assertEquals("", onBundle.surroundingBeforeForCloud)

        // Incognito blocks both local & cloud vocab even if opt-in enabled
        val incognitoBundle = DictationContextPolicy.buildContextBundle(
            snapshot = normalSnap,
            prefs = TapwingPrefs(incognitoMode = true, voiceCloudSendVocabulary = true),
            rawSurroundingBefore = "Hallo ",
            customVocabulary = vocab
        )
        assertTrue(incognitoBundle.customVocabulary.isEmpty())
        assertTrue(incognitoBundle.customVocabularyForCloud.isEmpty())
    }

    @Test
    fun cloudTransparencyLogEnforcesRingCapEncryptionAndSanitization() {
        val logFile = File(tempFolder.root, "cloud_log.json")
        var now = 1_000L
        val log = CloudTransparencyLog(
            storageFile = logFile,
            codec = TestEnvelopeCodec(),
            maxEntries = 50,
            clockMs = { ++now },
            synchronousPersistence = true
        )

        repeat(55) { i ->
            log.record("Groq\n$i", "cloud_dictation")
        }
        val entries = log.entries()
        assertEquals(50, entries.size)
        assertEquals("Groq 54", entries.first().providerLabel)
        assertEquals("Groq 5", entries.last().providerLabel)
        assertTrue(logFile.readText().startsWith("TESTENC:"))

        val reloaded = CloudTransparencyLog(
            storageFile = logFile,
            codec = TestEnvelopeCodec(),
            maxEntries = 50,
            synchronousPersistence = true
        )
        assertEquals(50, reloaded.entries().size)

        log.clear()
        assertTrue(log.entries().isEmpty())
        assertFalse(logFile.exists())
    }

    @Test
    fun localDataWiperErasesAllStoresAndConsents() {
        val codec = TestEnvelopeCodec()
        val profileKv = object : PersonalProfileStorage.KvStore {
            val map = mutableMapOf<String, String?>()
            val bools = mutableMapOf<String, Boolean>()
            override fun getString(key: String) = map[key]
            override fun getBoolean(key: String, default: Boolean) = bools[key] ?: default
            override fun putValues(strings: Map<String, String?>, booleans: Map<String, Boolean>) {
                strings.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                bools.putAll(booleans)
            }
            override fun clearAll() {
                map.clear()
                bools.clear()
            }
        }
        val profileBackend = object : PersonalProfileStorage.CipherBackend {
            override fun encrypt(plainText: String) = plainText to "iv"
            override fun decrypt(cipherB64: String, ivB64: String) = cipherB64
        }
        val profileStorage = PersonalProfileStorage({ true }, profileKv, profileBackend)
        profileStorage.save(PersonalProfile(firstName = "Ada", lastName = "Lovelace"))

        val dictFile = File(tempFolder.root, "wipe_dict.json")
        val dictStore = AdaptiveDictionaryStore(dictFile, synchronousPersistence = true, codec = codec)
        dictStore.addCustomWord("SecretWord")
        dictStore.recordTypedWord("SecretLearned", null, learningEnabled = true, incognito = false)

        val clipFile = File(tempFolder.root, "wipe_clip.json")
        val clipStore = ClipboardStore(clipFile, synchronousPersistence = true, codec = codec)
        clipStore.addClip("Clip to delete")

        val statsFile = File(tempFolder.root, "wipe_stats.json")
        val statsStore = TypingStatsStore(statsFile, synchronousPersistence = true, codec = codec)
        statsStore.recordKeystroke(15, incognito = false)

        val keyKv = object : SecureKeyStorage.KvStore {
            val map = linkedMapOf<String, String>()
            override fun getAll(): Map<String, *> = map.toMap()
            override fun getString(key: String): String? = map[key]
            override fun putStrings(values: Map<String, String?>) {
                values.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
        val keyBackend = object : SecureKeyStorage.CipherBackend {
            override fun encrypt(plainText: String) = plainText to "iv"
            override fun decrypt(cipherB64: String, ivB64: String) = cipherB64
        }
        val secureKeys = SecureKeyStorage({ true }, keyKv, keyBackend)
        secureKeys.saveKey(AiProviderType.GROQ_API, "gsk-secret-key-9999")

        val log = CloudTransparencyLog(File(tempFolder.root, "wipe_log.json"), codec = codec, synchronousPersistence = true)
        log.record("Groq", "cloud_dictation")

        var currentPrefs = TapwingPrefs(
            personalProfile = PersonalProfile(firstName = "Ada"),
            consentedCloudProviders = setOf(AiProviderType.GROQ_API.name),
            aiCustomEndpoint = "https://custom.example.com/v1",
            quickSearchEngineChosen = true
        )

        LocalDataWiper.wipeStores(
            profileStorage = profileStorage,
            dictionaryStore = dictStore,
            clearClipboard = { clipStore.clearAll() },
            statsStore = statsStore,
            secureKeyStorage = secureKeys,
            transparencyLog = log,
            onUpdatePrefs = { transform -> currentPrefs = transform(currentPrefs) }
        )

        assertEquals("", profileStorage.load().fullName)
        assertFalse(dictStore.listCustomWords().any { it.first == "SecretWord" })
        assertEquals(0, dictStore.stats().customWordCount)
        assertEquals(0, dictStore.stats().learnedWordCount)
        assertEquals(0, dictStore.stats().shortcutCount)
        assertTrue(clipStore.items.value.isEmpty())
        assertEquals(0L, statsStore.stats.value.charactersTyped)
        assertFalse(secureKeys.hasKey(AiProviderType.GROQ_API))
        assertTrue(log.entries().isEmpty())
        assertTrue(currentPrefs.consentedCloudProviders.isEmpty())
        assertEquals("", currentPrefs.aiCustomEndpoint)
        assertFalse(currentPrefs.quickSearchEngineChosen)
    }

    @Test
    fun backupCodecPreservesNewPrivacyAndSearchFlags() {
        val original = TapwingPrefs(
            voiceCloudSendVocabulary = true,
            backupSettingsOnly = true,
            quickSearchEngineChosen = true
        )
        val restored = SettingsBackupCodec.importFromJson(SettingsBackupCodec.exportToJson(original))
        assertTrue(restored.voiceCloudSendVocabulary)
        assertTrue(restored.backupSettingsOnly)
        assertTrue(restored.quickSearchEngineChosen)
    }
}
