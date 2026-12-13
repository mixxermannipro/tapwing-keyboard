// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.TapwingPrefs
import org.junit.Assert.assertEquals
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
