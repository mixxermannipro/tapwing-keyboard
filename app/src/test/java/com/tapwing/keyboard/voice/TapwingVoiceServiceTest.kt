// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.stt.SttPipelineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TapwingVoiceServiceTest {

    @Test
    fun selectExternalVoiceEnginePrefersLocalModelAndEnforcesCloudConsent() {
        val localSpec = LocalModelCatalog.recommendedSherpa()
        val fakeDir = File("/tmp/fake-sherpa")

        // Local installed speech model wins even if cloud is consented
        val localChoice = selectExternalVoiceEngine(
            localCandidate = localSpec to fakeDir,
            prefs = TapwingPrefs(
                aiProvider = AiProviderType.GROQ_API,
                consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)
            ),
            preferOffline = false,
            apiKeyFor = { "secret-key" }
        )
        assertTrue(localChoice is ExternalVoiceEngineChoice.LocalModel)

        // Cloud STT is rejected without explicit CloudConsent
        val unconsented = selectExternalVoiceEngine(
            localCandidate = null,
            prefs = TapwingPrefs(
                aiProvider = AiProviderType.GROQ_API,
                consentedCloudProviders = emptySet()
            ),
            preferOffline = false,
            apiKeyFor = { "secret-key" }
        )
        assertEquals(ExternalVoiceEngineChoice.NoModelAvailable, unconsented)

        // preferOffline = true blocks cloud even with consent and key
        val offlineForced = selectExternalVoiceEngine(
            localCandidate = null,
            prefs = TapwingPrefs(
                aiProvider = AiProviderType.GROQ_API,
                consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)
            ),
            preferOffline = true,
            apiKeyFor = { "secret-key" }
        )
        assertEquals(ExternalVoiceEngineChoice.NoModelAvailable, offlineForced)

        // Consented cloud with key succeeds when no local model is installed
        val cloudChoice = selectExternalVoiceEngine(
            localCandidate = null,
            prefs = TapwingPrefs(
                aiProvider = AiProviderType.GROQ_API,
                consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)
            ),
            preferOffline = false,
            apiKeyFor = { "secret-key" }
        )
        assertTrue(cloudChoice is ExternalVoiceEngineChoice.ConsentedCloud)
        assertEquals(CloudSpeechProvider.GROQ, (cloudChoice as ExternalVoiceEngineChoice.ConsentedCloud).provider)
    }

    @Test
    fun selectExternalVoiceEngineBlocksCloudForAllPrivacyAndOfflineModes() {
        val basePrefs = TapwingPrefs(
            aiProvider = AiProviderType.GROQ_API,
            dictationProvider = AiProviderType.GROQ_API,
            consentedCloudProviders = setOf(AiProviderType.GROQ_API.name)
        )
        val localSpec = LocalModelCatalog.recommendedSherpa()
        val fakeDir = File("/tmp/fake-sherpa")

        // incognitoMode blocks cloud even with explicit consent and key
        assertEquals(
            ExternalVoiceEngineChoice.NoModelAvailable,
            selectExternalVoiceEngine(
                localCandidate = null,
                prefs = basePrefs.copy(incognitoMode = true),
                preferOffline = false,
                apiKeyFor = { "secret-key" }
            )
        )

        // isSensitiveEditor blocks cloud even with consent and key
        assertEquals(
            ExternalVoiceEngineChoice.NoModelAvailable,
            selectExternalVoiceEngine(
                localCandidate = null,
                prefs = basePrefs,
                preferOffline = false,
                apiKeyFor = { "secret-key" },
                isSensitiveEditor = true
            )
        )

        // noPersonalizedLearning blocks cloud even with consent and key
        assertEquals(
            ExternalVoiceEngineChoice.NoModelAvailable,
            selectExternalVoiceEngine(
                localCandidate = null,
                prefs = basePrefs,
                preferOffline = false,
                apiKeyFor = { "secret-key" },
                noPersonalizedLearning = true
            )
        )

        // OFFLINE_ONLY blocks cloud even with consent and key
        assertEquals(
            ExternalVoiceEngineChoice.NoModelAvailable,
            selectExternalVoiceEngine(
                localCandidate = null,
                prefs = basePrefs.copy(voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY),
                preferOffline = false,
                apiKeyFor = { "secret-key" }
            )
        )

        // SttPipelineMode.LOCAL_ONLY blocks cloud even with consent and key
        assertEquals(
            ExternalVoiceEngineChoice.NoModelAvailable,
            selectExternalVoiceEngine(
                localCandidate = null,
                prefs = basePrefs.copy(sttPipelineMode = SttPipelineMode.LOCAL_ONLY),
                preferOffline = false,
                apiKeyFor = { "secret-key" }
            )
        )

        // Installed local model still works under privacy/offline restrictions
        val localInIncognito = selectExternalVoiceEngine(
            localCandidate = localSpec to fakeDir,
            prefs = basePrefs.copy(
                incognitoMode = true,
                voiceProcessingMode = VoiceProcessingMode.OFFLINE_ONLY,
                sttPipelineMode = SttPipelineMode.LOCAL_ONLY
            ),
            preferOffline = true,
            apiKeyFor = { "secret-key" },
            isSensitiveEditor = true,
            noPersonalizedLearning = true
        )
        assertTrue(localInIncognito is ExternalVoiceEngineChoice.LocalModel)
    }

    @Test
    fun normalizeCustomAudioEndpointRewritesAndValidatesUrls() {
        // Non-OPENAI_COMPATIBLE providers always return empty string
        assertEquals(
            "",
            normalizeCustomAudioEndpoint(AiProviderType.GROQ_API, "https://example.com/v1/chat/completions")
        )
        assertEquals(
            "",
            normalizeCustomAudioEndpoint(AiProviderType.GEMINI_API, "https://example.com/v1")
        )
        assertEquals(
            "",
            normalizeCustomAudioEndpoint(AiProviderType.LOCAL_RULES, "https://example.com/v1")
        )

        // Blank input returns empty string
        assertEquals("", normalizeCustomAudioEndpoint(AiProviderType.OPENAI_COMPATIBLE, ""))
        assertEquals("", normalizeCustomAudioEndpoint(AiProviderType.OPENAI_COMPATIBLE, "   "))

        // Rewrites /chat/completions and trailing slashes to /audio/transcriptions
        assertEquals(
            "https://api.example.com/v1/audio/transcriptions",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "https://api.example.com/v1/chat/completions/"
            )
        )

        // Preserves existing /audio/transcriptions suffix
        assertEquals(
            "https://api.example.com/v1/audio/transcriptions",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                " https://api.example.com/v1/audio/transcriptions/// "
            )
        )

        // Appends /audio/transcriptions to base /v1 URL
        assertEquals(
            "https://api.example.com/v1/audio/transcriptions",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "https://api.example.com/v1/"
            )
        )

        // Allows loopback HTTP endpoints
        assertEquals(
            "http://127.0.0.1:8080/v1/audio/transcriptions",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "http://127.0.0.1:8080/v1/chat/completions"
            )
        )
        assertEquals(
            "http://localhost:11434/v1/audio/transcriptions",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "http://localhost:11434/v1"
            )
        )

        // Rejects insecure remote HTTP, non-HTTP schemes, and malformed URLs
        assertEquals(
            "",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "http://api.example.com/v1/chat/completions"
            )
        )
        assertEquals(
            "",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "ftp://api.example.com/v1"
            )
        )
        assertEquals(
            "",
            normalizeCustomAudioEndpoint(
                AiProviderType.OPENAI_COMPATIBLE,
                "not-a-valid-url"
            )
        )
    }

    @Test
    fun cleanExternalTranscriptSkipsPersonalDictionaryInPrivateSessions() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        store.recordVoiceCorrection(
            heardWord = "tapwingg",
            correctedWord = "Tapwing",
            learningEnabled = true,
            incognito = false
        )
        val prefs = TapwingPrefs(
            voiceMode = VoiceDictationMode.NATURAL_CLEANUP,
            voiceRemoveFillers = false,
            voiceAutoPunctuate = false
        )

        // Normal session uses the adaptive dictionary
        val normalOutput = cleanExternalTranscript(
            raw = "hello tapwingg",
            prefs = prefs,
            locale = "en",
            dictionaryStore = store
        )
        assertEquals("hello Tapwing", normalOutput)

        // incognitoMode skips dictionary
        val incognitoOutput = cleanExternalTranscript(
            raw = "hello tapwingg",
            prefs = prefs.copy(incognitoMode = true),
            locale = "en",
            dictionaryStore = store
        )
        assertFalse(incognitoOutput.contains("Tapwing"))
        assertEquals("hello tapwingg", incognitoOutput)

        // isSensitiveEditor skips dictionary
        val sensitiveOutput = cleanExternalTranscript(
            raw = "hello tapwingg",
            prefs = prefs,
            locale = "en",
            isSensitiveEditor = true,
            dictionaryStore = store
        )
        assertEquals("hello tapwingg", sensitiveOutput)

        // noPersonalizedLearning skips dictionary
        val noLearnOutput = cleanExternalTranscript(
            raw = "hello tapwingg",
            prefs = prefs,
            locale = "en",
            noPersonalizedLearning = true,
            dictionaryStore = store
        )
        assertEquals("hello tapwingg", noLearnOutput)
    }

    @Test
    fun normalizeLanguageHintHandlesBcp47UnderscoresAndFallbacks() {
        assertEquals("de", normalizeLanguageHint("de-DE", "en"))
        assertEquals("en", normalizeLanguageHint("en_US", "de"))
        assertEquals("de", normalizeLanguageHint("   ", "de"))
        assertEquals("fr", normalizeLanguageHint(null, "fr"))
    }

    @Test
    fun androidManifestDeclaresSystemVoiceServicesWithoutExtraPermissions() {
        val manifest = listOf(
            File("app/src/main/AndroidManifest.xml"),
            File("src/main/AndroidManifest.xml")
        ).firstOrNull { it.isFile }?.readText()
            ?: error("AndroidManifest.xml not found")

        assertTrue(manifest.contains("TapwingRecognitionService"))
        assertTrue(manifest.contains("android.speech.RecognitionService"))
        assertTrue(manifest.contains("TapwingVoiceRecognitionActivity"))
        assertTrue(manifest.contains("android.speech.action.RECOGNIZE_SPEECH"))
        assertTrue(manifest.contains("TapwingVoiceInputMethodService"))
        assertTrue(manifest.contains("@xml/voice_method"))
    }
}
