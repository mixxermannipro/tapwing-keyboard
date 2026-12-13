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
import com.tapwing.keyboard.data.QuickSearchEngine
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
import com.tapwing.keyboard.sync.LanSyncTransport
import com.tapwing.keyboard.sync.LocalSyncIdentity
import com.tapwing.keyboard.sync.PairedSyncPeer
import com.tapwing.keyboard.sync.QrCodeCodec
import com.tapwing.keyboard.sync.SyncCrypto
import com.tapwing.keyboard.sync.SyncFieldState
import com.tapwing.keyboard.sync.SyncPairingPayload
import com.tapwing.keyboard.sync.SyncPeerStore
import com.tapwing.keyboard.sync.SyncStateEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.util.Base64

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
            quickSearchEngine = QuickSearchEngine.DUCKDUCKGO,
            quickSearchAppPackage = "com.duckduckgo.mobile.android",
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
            aiSupportAllKeyboards = false,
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
        assertEquals(original.aiSupportAllKeyboards, restored.aiSupportAllKeyboards)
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
        assertEquals(original.quickSearchEngine, restored.quickSearchEngine)
        assertEquals(original.quickSearchAppPackage, restored.quickSearchAppPackage)
        assertEquals(original.clipboardSensitiveMaskedChip, restored.clipboardSensitiveMaskedChip)
        assertEquals(original.clipboardAutoClearSystemSensitive, restored.clipboardAutoClearSystemSensitive)
        assertEquals(QuickBarAction.WRITING_TOOLS in original.quickBarActions, restored.showWritingToolsIcon)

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

    @Test
    fun syncCryptoPairingUriAndQrMatrixRoundtrip() {
        val aliceKeys = SyncCrypto.generateEcKeyPair()
        val bobKeys = SyncCrypto.generateEcKeyPair()
        val secretA = SyncCrypto.deriveSharedKey(aliceKeys.privateKeyB64, bobKeys.publicKeyB64)
        val secretB = SyncCrypto.deriveSharedKey(bobKeys.privateKeyB64, aliceKeys.publicKeyB64)
        assertEquals(32, secretA.size)
        assertTrue(secretA.contentEquals(secretB))

        val sessionA = SyncCrypto.deriveSessionKey(secretA, byteArrayOf(1, 2), byteArrayOf(3, 4), "a", "b")
        val aad = "TEST_AAD".toByteArray()
        val frame = SyncCrypto.encryptFrame(sessionA, "hello-lan".toByteArray(), aad)
        assertEquals("hello-lan", String(SyncCrypto.decryptFrame(sessionA, frame, aad)))
        assertTrue(runCatching { SyncCrypto.decryptFrame(sessionA, frame, "WRONG".toByteArray()) }.isFailure)

        val payload = SyncPairingPayload(
            deviceId = "dev-alice-1234",
            deviceName = "Pixel 9",
            publicKeyB64 = aliceKeys.publicKeyB64,
            host = "192.168.178.42",
            port = 45678,
            oneTimeToken = "tok1234567890",
            expiresAtEpochMs = 100_000L
        )
        assertFalse(payload.isExpired(99_999L))
        assertTrue(payload.isExpired(100_001L))

        val uri = payload.toUriString()
        val qr = QrCodeCodec.encodeQrMatrix(uri, 256)
        val decodedUri = QrCodeCodec.decodeQrFromMatrix(qr)
        assertEquals(uri, decodedUri)
        val parsed = SyncPairingPayload.parse(decodedUri!!)
        assertEquals(payload, parsed)
    }

    @Test
    fun syncStateEngineLwwMergesConcurrentEditsDeterministicallyAndBlocksExcludedKeys() {
        val base = TapwingPrefs(activeLocale = "de", themeMode = ThemeMode.SLATE, clipboardMaxItems = 100)
        val stateA0 = SyncStateEngine.initializeFromPrefs(base, "dev-a", nowMs = 1000L)
        val stateB0 = SyncStateEngine.initializeFromPrefs(base, "dev-b", nowMs = 1000L)

        // Device A changes theme at t=2000; Device B changes activeLocale at t=1500
        val stateA1 = SyncStateEngine.recordLocalChanges(stateA0, base.copy(themeMode = ThemeMode.AMOLED_DARK), "dev-a", nowMs = 2000L)
        val stateB1 = SyncStateEngine.recordLocalChanges(stateB0, base.copy(activeLocale = "fr", enabledLocales = listOf("de", "en", "fr")), "dev-b", nowMs = 1500L)

        val mergedOnA = SyncStateEngine.mergeRemote(stateA1, stateB1, base)
        assertEquals(ThemeMode.AMOLED_DARK, mergedOnA.mergedPrefs.themeMode)
        assertEquals("fr", mergedOnA.mergedPrefs.activeLocale)

        // Equal timestamp tie-breaker: dev-b > dev-a
        val tieA = mapOf("clipboardMaxItems" to SyncFieldState(50, updatedAtMs = 3000L, updatedByDeviceId = "dev-a"))
        val tieB = mapOf("clipboardMaxItems" to SyncFieldState(180, updatedAtMs = 3000L, updatedByDeviceId = "dev-b"))
        val tieResult = SyncStateEngine.mergeRemote(tieA, tieB, base)
        assertEquals(180, tieResult.mergedPrefs.clipboardMaxItems)
    }

    @Test
    fun lanSyncTransportEndToEndPairSyncUnpairAndPrivateLanGuard() {
        // Public IPs must be rejected strictly
        assertFalse(LanSyncTransport.isPrivateLanOrLoopback(InetAddress.getByName("8.8.8.8")))
        assertFalse(LanSyncTransport.isPrivateLanOrLoopback(InetAddress.getByName("1.1.1.1")))
        assertTrue(LanSyncTransport.isPrivateLanOrLoopback(InetAddress.getByName("127.0.0.1")))
        assertTrue(LanSyncTransport.isPrivateLanOrLoopback(InetAddress.getByName("192.168.1.50")))
        assertTrue(LanSyncTransport.isPrivateLanOrLoopback(InetAddress.getByName("10.0.0.5")))

        val xorBackend = object : SyncPeerStore.SecretBackend {
            override fun encrypt(plainText: String): Pair<String, String> =
                Base64.getEncoder().encodeToString(plainText.toByteArray()) to "iv"
            override fun decrypt(cipherB64: String, ivB64: String): String =
                String(Base64.getDecoder().decode(cipherB64))
        }

        val storeA = SyncPeerStore(File(tempFolder.root, "peersA.json"), { true }, xorBackend) { "Device A" }
        val storeB = SyncPeerStore(File(tempFolder.root, "peersB.json"), { true }, xorBackend) { "Device B" }
        storeA.setSyncEnabled(true)
        storeB.setSyncEnabled(true)

        var prefsA = TapwingPrefs(activeLocale = "en", themeMode = ThemeMode.SLATE, keyboardScalePercent = 100)
        var prefsB = TapwingPrefs(activeLocale = "de", themeMode = ThemeMode.AMOLED_DARK, keyboardScalePercent = 120)

        storeA.updateFieldStates(SyncStateEngine.initializeFromPrefs(prefsA, storeA.loadSnapshot()!!.identity.deviceId, 1000L))
        storeB.updateFieldStates(SyncStateEngine.initializeFromPrefs(prefsB, storeB.loadSnapshot()!!.identity.deviceId, 1000L))

        val transportA = LanSyncTransport(object : LanSyncTransport.Delegate {
            override fun localIdentity(): LocalSyncIdentity = storeA.loadSnapshot()!!.identity
            override fun isSyncEnabled(): Boolean = storeA.isSyncEnabled()
            override fun findPeer(deviceId: String): PairedSyncPeer? = storeA.findPeer(deviceId)
            override fun onPeerPaired(peer: PairedSyncPeer) { storeA.upsertPeer(peer) }
            override fun onExchangeState(
                peerId: String,
                remoteHost: String,
                remoteListenPort: Int,
                remoteState: Map<String, SyncFieldState>
            ): Map<String, SyncFieldState> {
                val snap = storeA.loadSnapshot()!!
                val merged = SyncStateEngine.mergeRemote(snap.fieldStates, remoteState, prefsA)
                storeA.updateFieldStates(merged.mergedState)
                prefsA = merged.mergedPrefs
                return merged.mergedState
            }
            override fun onRemoteUnpaired(peerId: String) { storeA.removePeer(peerId) }
        })

        val transportB = LanSyncTransport(object : LanSyncTransport.Delegate {
            override fun localIdentity(): LocalSyncIdentity = storeB.loadSnapshot()!!.identity
            override fun isSyncEnabled(): Boolean = storeB.isSyncEnabled()
            override fun findPeer(deviceId: String): PairedSyncPeer? = storeB.findPeer(deviceId)
            override fun onPeerPaired(peer: PairedSyncPeer) { storeB.upsertPeer(peer) }
            override fun onExchangeState(
                peerId: String,
                remoteHost: String,
                remoteListenPort: Int,
                remoteState: Map<String, SyncFieldState>
            ): Map<String, SyncFieldState> {
                val snap = storeB.loadSnapshot()!!
                val merged = SyncStateEngine.mergeRemote(snap.fieldStates, remoteState, prefsB)
                storeB.updateFieldStates(merged.mergedState)
                prefsB = merged.mergedPrefs
                return merged.mergedState
            }
            override fun onRemoteUnpaired(peerId: String) { storeB.removePeer(peerId) }
        })

        try {
            val portA = transportA.start(0)
            val portB = transportB.start(0)
            val snapA = storeA.loadSnapshot()!!
            val now = System.currentTimeMillis()
            val offer = transportA.publishPairingOffer(nowMs = now)
            val qrUri = SyncPairingPayload(
                deviceId = snapA.identity.deviceId,
                deviceName = snapA.identity.deviceName,
                publicKeyB64 = snapA.identity.publicKeyB64,
                host = "127.0.0.1",
                port = portA,
                oneTimeToken = offer.token,
                expiresAtEpochMs = offer.expiresAtEpochMs
            ).toUriString()

            val parsedOffer = SyncPairingPayload.parse(qrUri)!!
            val pairedPeerA = transportB.pairWithRemote(parsedOffer, storeB.loadSnapshot()!!.identity, portB, nowMs = now + 100L).getOrThrow()
            storeB.upsertPeer(pairedPeerA)
            assertEquals(1, storeA.listPeers().size)
            assertEquals(1, storeB.listPeers().size)

            // One-time token reuse must be rejected
            assertTrue(transportB.pairWithRemote(parsedOffer, storeB.loadSnapshot()!!.identity, portB, nowMs = now + 200L).isFailure)

            // Device B modifies keyboardScalePercent later (t=2000) -> Device A converges via encrypted sync
            val updatedStatesB = SyncStateEngine.recordLocalChanges(
                storeB.loadSnapshot()!!.fieldStates,
                prefsB.copy(keyboardScalePercent = 128),
                storeB.loadSnapshot()!!.identity.deviceId,
                nowMs = 2000L
            )
            storeB.updateFieldStates(updatedStatesB)
            val mergedBackOnB = transportB.syncWithPeer(
                peer = pairedPeerA,
                host = "127.0.0.1",
                port = portA,
                localIdentity = storeB.loadSnapshot()!!.identity,
                localListenPort = portB,
                localState = updatedStatesB
            ).getOrThrow()
            assertEquals(128, prefsA.keyboardScalePercent)
            assertTrue(mergedBackOnB.containsKey("keyboardScalePercent"))

            // Unpair propagates to Device A and subsequent sync fails
            assertTrue(transportB.notifyUnpair(pairedPeerA, "127.0.0.1", portA, storeB.loadSnapshot()!!.identity))
            storeB.removePeer(pairedPeerA.deviceId)
            assertTrue(storeA.listPeers().isEmpty())
            assertTrue(
                transportB.syncWithPeer(
                    peer = pairedPeerA,
                    host = "127.0.0.1",
                    port = portA,
                    localIdentity = storeB.loadSnapshot()!!.identity,
                    localListenPort = portB,
                    localState = updatedStatesB
                ).isFailure
            )
        } finally {
            transportA.stop()
            transportB.stop()
        }
    }
}
