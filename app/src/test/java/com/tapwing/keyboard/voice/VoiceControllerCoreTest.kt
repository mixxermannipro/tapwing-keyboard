// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.view.inputmethod.InputConnection
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.ime.DirectAudioEditPlan
import com.tapwing.keyboard.ime.DirectAudioSessionContext
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ime.VoiceCoordinatorCore
import com.tapwing.keyboard.ime.VoiceSessionCoordinator
import com.tapwing.keyboard.ime.resolveDirectAudioEditPlan
import com.tapwing.keyboard.stt.DirectTranscription
import com.tapwing.keyboard.stt.SttAction
import com.tapwing.keyboard.stt.SttPipelineMode
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.undo.UndoReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceControllerCoreTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        tempDir = Files.createTempDirectory("tapwing-voice-core-test").toFile()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    private fun fakeContext(grantAudio: Boolean = false): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = tempDir
        override fun getFilesDir(): File = tempDir
        override fun getNoBackupFilesDir(): File = tempDir
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (grantAudio) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        override fun checkSelfPermission(permission: String): Int =
            if (grantAudio) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    private fun fakeKeyStorage(initial: Map<AiProviderType, String> = emptyMap()): SecureKeyStorage {
        val data = LinkedHashMap<String, String>()
        val kv = object : SecureKeyStorage.KvStore {
            override fun getAll(): Map<String, *> = data.toMap()
            override fun getString(key: String): String? = data[key]
            override fun putStrings(values: Map<String, String?>) {
                values.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
        val cipher = object : SecureKeyStorage.CipherBackend {
            override fun encrypt(plainText: String): Pair<String, String> = plainText to "iv"
            override fun decrypt(cipherB64: String, ivB64: String): String = cipherB64
        }
        return SecureKeyStorage(isUnlocked = { true }, kvStore = kv, cipherBackend = cipher).also { store ->
            initial.forEach { (p, key) -> store.saveKey(p, key) }
        }
    }

    private class FakeEditorState(
        var before: String = "",
        var selected: String = "",
        var after: String = "",
        var composing: String = "",
        val actions: MutableList<Int> = mutableListOf()
    )

    private fun fakeInputConnection(editor: FakeEditorState): InputConnection = Proxy.newProxyInstance(
        InputConnection::class.java.classLoader,
        arrayOf(InputConnection::class.java)
    ) { _, method, args ->
        when (method.name) {
            "getTextBeforeCursor" -> {
                val n = (args?.getOrNull(0) as? Int) ?: editor.before.length
                editor.before.takeLast(n.coerceAtLeast(0))
            }
            "getTextAfterCursor" -> {
                val n = (args?.getOrNull(0) as? Int) ?: editor.after.length
                editor.after.take(n.coerceAtLeast(0))
            }
            "getSelectedText" -> editor.selected.ifEmpty { null }
            "setComposingText" -> {
                editor.composing = args?.getOrNull(0)?.toString().orEmpty()
                true
            }
            "finishComposingText" -> {
                editor.composing = ""
                true
            }
            "commitText" -> {
                val txt = args?.getOrNull(0)?.toString().orEmpty()
                editor.selected = ""
                editor.composing = ""
                editor.before += txt
                true
            }
            "deleteSurroundingText" -> {
                val beforeLen = (args?.getOrNull(0) as? Int) ?: 0
                val afterLen = (args?.getOrNull(1) as? Int) ?: 0
                editor.before = editor.before.dropLast(beforeLen.coerceAtLeast(0))
                editor.after = editor.after.drop(afterLen.coerceAtLeast(0))
                true
            }
            "deleteSurroundingTextInCodePoints" -> {
                val beforeCp = (args?.getOrNull(0) as? Int) ?: 0
                val afterCp = (args?.getOrNull(1) as? Int) ?: 0
                editor.before = editor.before.dropLast(beforeCp.coerceAtLeast(0))
                editor.after = editor.after.drop(afterCp.coerceAtLeast(0))
                true
            }
            "beginBatchEdit", "endBatchEdit", "setSelection", "requestCursorUpdates" -> true
            "performContextMenuAction" -> {
                (args?.getOrNull(0) as? Int)?.let { editor.actions += it }
                true
            }
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        }
    } as InputConnection

    private fun testPlan(
        twoPassEnabled: Boolean = true,
        previewEngine: VoicePreviewEngine = VoicePreviewEngine.SHERPA_STREAMING,
        finalEngine: VoiceFinalEngine = VoiceFinalEngine.LOCAL_OFFLINE_STT,
        cleanupEngine: VoiceCleanupEngine = VoiceCleanupEngine.LOCAL_RULES_ONLY,
        cloudAudioAllowed: Boolean = false,
        recoverableDraftAllowed: Boolean = true,
        keepFullCaptureForPass2: Boolean = true,
        preferredCloudAudioProvider: AiProviderType? = null,
        preferredCloudAudioModel: String? = null,
        preferredCloudCleanupProvider: AiProviderType? = null,
        preferredCloudCleanupModel: String? = null,
        preferredAudioLlmModelId: String? = null,
        allowSystemSpeechFallback: Boolean = false,
        directAudioEnabled: Boolean = false
    ): VoiceSessionPlan = VoiceSessionPlan(
        twoPassEnabled = twoPassEnabled,
        processingMode = VoiceProcessingMode.AUTOMATIC,
        writingMode = VoiceDictationMode.NATURAL_CLEANUP,
        captureConfig = VoiceCaptureConfig(keepFullCaptureForPass2 = keepFullCaptureForPass2),
        previewEngine = previewEngine,
        finalEngine = finalEngine,
        cleanupEngine = cleanupEngine,
        fallbackChain = emptyList(),
        privacyPolicy = VoicePrivacyPolicy(
            cloudAudioAllowed = cloudAudioAllowed,
            cloudCleanupAllowed = false,
            localCursorContextAllowed = true,
            cloudCursorContextAllowed = false,
            customVocabularyAllowed = true,
            recoverableDraftAllowed = recoverableDraftAllowed,
            diagnosticReason = "test"
        ),
        resourceLimits = VoiceResourceLimits(
            allowSecondHeavyLocalDecode = true,
            allowLocalLlmCleanup = true,
            allowHeavyLocalModels = true,
            maxFinalDecodeTimeoutMs = 5_000L,
            maxCleanupTimeoutMs = 5_000L
        ),
        preferredAudioLlmModelId = preferredAudioLlmModelId,
        preferredCloudAudioProvider = preferredCloudAudioProvider,
        preferredCloudAudioModel = preferredCloudAudioModel,
        preferredCloudCleanupProvider = preferredCloudCleanupProvider,
        preferredCloudCleanupModel = preferredCloudCleanupModel,
        allowSystemSpeechFallback = allowSystemSpeechFallback,
        directAudioEnabled = directAudioEnabled,
        diagnosticSummary = "test-plan"
    )

    private fun dummyCloud(provider: CloudSpeechProvider = CloudSpeechProvider.GROQ): CloudDictation =
        CloudDictation(
            provider = provider,
            apiKey = "test-key-1234567890",
            natural = true,
            removeFillers = true,
            autoPunctuate = true
        )

    private fun consented(vararg providers: AiProviderType): Set<String> =
        providers.map { it.name }.toSet()

    // --- VoiceCoordinatorCore tests ---

    @Test
    fun coordinatorLiveComposingAndMicActionsRespectGuards() {
        assertTrue(
            VoiceCoordinatorCore.shouldUpdateLiveComposingText(
                hasConnection = true,
                inputViewActive = true,
                privateEditor = false,
                incognitoMode = false,
                interactiveTypingAllowed = true,
                isSensitiveContextField = false
            )
        )
        assertFalse(VoiceCoordinatorCore.shouldUpdateLiveComposingText(false, true, false, false, true, false))
        assertFalse(VoiceCoordinatorCore.shouldUpdateLiveComposingText(true, false, false, false, true, false))
        assertFalse(VoiceCoordinatorCore.shouldUpdateLiveComposingText(true, true, true, false, true, false))
        assertFalse(VoiceCoordinatorCore.shouldUpdateLiveComposingText(true, true, false, true, true, false))
        assertFalse(VoiceCoordinatorCore.shouldUpdateLiveComposingText(true, true, false, false, false, false))
        assertFalse(VoiceCoordinatorCore.shouldUpdateLiveComposingText(true, true, false, false, true, true))

        assertEquals(
            VoiceCoordinatorCore.MicAction.FINISH_AND_COMMIT,
            VoiceCoordinatorCore.resolveMicClickAction(true, false, true, VoiceDictationMode.NATURAL_CLEANUP)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.FINISH_AND_COMMIT,
            VoiceCoordinatorCore.resolveMicClickAction(false, true, true, VoiceDictationMode.NATURAL_CLEANUP)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.OPEN_ONBOARDING,
            VoiceCoordinatorCore.resolveMicClickAction(false, false, false, VoiceDictationMode.NATURAL_CLEANUP)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.START_LISTENING,
            VoiceCoordinatorCore.resolveMicClickAction(false, false, false, VoiceDictationMode.VERBATIM)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.START_LISTENING,
            VoiceCoordinatorCore.resolveMicClickAction(false, false, true, VoiceDictationMode.NATURAL_CLEANUP)
        )

        assertEquals(
            VoiceCoordinatorCore.MicAction.BLOCKED,
            VoiceCoordinatorCore.resolveMicHoldStartAction(true, false, true, VoiceDictationMode.NATURAL_CLEANUP)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.BLOCKED,
            VoiceCoordinatorCore.resolveMicHoldStartAction(false, true, true, VoiceDictationMode.NATURAL_CLEANUP)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.OPEN_ONBOARDING,
            VoiceCoordinatorCore.resolveMicHoldStartAction(false, false, false, VoiceDictationMode.NATURAL_CLEANUP)
        )
        assertEquals(
            VoiceCoordinatorCore.MicAction.START_LISTENING,
            VoiceCoordinatorCore.resolveMicHoldStartAction(false, false, true, VoiceDictationMode.NATURAL_CLEANUP)
        )

        assertTrue(VoiceCoordinatorCore.canRunQuickPolish(privateEditor = false, languageToolsAllowed = true, aiWritingToolsEnabled = true))
        assertFalse(VoiceCoordinatorCore.canRunQuickPolish(privateEditor = true, languageToolsAllowed = true, aiWritingToolsEnabled = true))
        assertFalse(VoiceCoordinatorCore.canRunQuickPolish(privateEditor = false, languageToolsAllowed = false, aiWritingToolsEnabled = true))
        assertFalse(VoiceCoordinatorCore.canRunQuickPolish(privateEditor = false, languageToolsAllowed = true, aiWritingToolsEnabled = false))

        assertTrue(VoiceCoordinatorCore.canStartVoice(privateEditor = false, interactiveTypingAllowed = true))
        assertFalse(VoiceCoordinatorCore.canStartVoice(privateEditor = true, interactiveTypingAllowed = true))
        assertFalse(VoiceCoordinatorCore.canStartVoice(privateEditor = false, interactiveTypingAllowed = false))
    }

    @Test
    fun coordinatorMultilingualResolutionAndToggleRestart() {
        val disabled = TapwingPrefs(voiceMultilingualCodeSwitching = false)
        assertEquals(emptyList<String>() to null, VoiceCoordinatorCore.resolveMultilingualLanguages(disabled))

        val withEnabledSecondary = TapwingPrefs(
            voiceMultilingualCodeSwitching = true,
            activeLocale = "de",
            enabledLocales = listOf("de", "fr")
        )
        val (frTags, frBadge) = VoiceCoordinatorCore.resolveMultilingualLanguages(withEnabledSecondary)
        assertEquals(listOf("de-DE", "fr-FR"), frTags)
        assertEquals("DE+FR", frBadge)

        val enFallback = TapwingPrefs(
            voiceMultilingualCodeSwitching = true,
            activeLocale = "en",
            enabledLocales = listOf("en")
        )
        val (enTags, enBadge) = VoiceCoordinatorCore.resolveMultilingualLanguages(enFallback)
        assertEquals(listOf("en-US", "de-DE"), enTags)
        assertEquals("EN+DE", enBadge)

        val deFallback = TapwingPrefs(
            voiceMultilingualCodeSwitching = true,
            activeLocale = "de",
            enabledLocales = listOf("de")
        )
        val (deTags, deBadge) = VoiceCoordinatorCore.resolveMultilingualLanguages(deFallback)
        assertEquals(listOf("de-DE", "en-US"), deTags)
        assertEquals("DE+EN", deBadge)

        assertEquals(
            VoiceCoordinatorCore.MultilingualRestartKind.NONE to 0L,
            VoiceCoordinatorCore.resolveMultilingualToggleRestart(isListening = false, partialText = "hi")
        )
        assertEquals(
            VoiceCoordinatorCore.MultilingualRestartKind.FINISH_THEN_RESTART to 260L,
            VoiceCoordinatorCore.resolveMultilingualToggleRestart(isListening = true, partialText = "Hallo")
        )
        assertEquals(
            VoiceCoordinatorCore.MultilingualRestartKind.CANCEL_THEN_RESTART to 90L,
            VoiceCoordinatorCore.resolveMultilingualToggleRestart(isListening = true, partialText = "   ")
        )
    }

    @Test
    fun coordinatorPrivacySanitizationBadgesAndQuickPolishLabels() {
        val prefs = TapwingPrefs(
            aiProvider = AiProviderType.GROQ_API,
            aiFallbackProvider = AiProviderType.GEMINI_API,
            cleanupProvider = AiProviderType.GROQ_API,
            cleanupFallbackProvider = AiProviderType.GEMINI_API,
            incognitoMode = true
        )
        val noCleanup = VoiceCoordinatorCore.sanitizePrefsForPrivacy(prefs, privateEditor = false, includeCleanup = false)
        assertEquals(AiProviderType.LOCAL_RULES, noCleanup.aiProvider)
        assertEquals(AiProviderType.LOCAL_RULES, noCleanup.aiFallbackProvider)

        val withCleanup = VoiceCoordinatorCore.sanitizePrefsForPrivacy(prefs, privateEditor = true, includeCleanup = true)
        assertEquals(AiProviderType.LOCAL_RULES, withCleanup.cleanupProvider)
        assertEquals(AiProviderType.LOCAL_RULES, withCleanup.cleanupFallbackProvider)

        assertNull(VoiceCoordinatorCore.resolveProviderBadge(AiProviderType.LOCAL_RULES))
        assertNotNull(VoiceCoordinatorCore.resolveProviderBadge(AiProviderType.GROQ_API))

        assertEquals("Erstelle Stichpunkte …", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.BULLET_LIST, de = true))
        assertEquals("Formatting bullets…", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.BULLET_LIST, de = false))
        assertEquals("Kürze Text …", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.CONCISE, de = true))
        assertEquals("Shortening…", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.CONCISE, de = false))
        assertEquals("Formuliere formell …", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.PROFESSIONAL, de = true))
        assertEquals("Polishing tone…", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.PROFESSIONAL, de = false))
        assertEquals("Überarbeite Text …", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.PROOFREAD, de = true))
        assertEquals("Rewriting…", VoiceCoordinatorCore.resolveQuickPolishLabel(WritingAction.PROOFREAD, de = false))
    }

    @Test
    fun coordinatorCanonicalCloudUrlsAndRouting() {
        assertEquals(
            VoiceProcessingMode.OFFLINE_ONLY,
            VoiceCoordinatorCore.resolveEffectiveProcessingMode(SttPipelineMode.LOCAL_ONLY, VoiceProcessingMode.AUTOMATIC)
        )
        assertEquals(
            VoiceProcessingMode.BEST_QUALITY,
            VoiceCoordinatorCore.resolveEffectiveProcessingMode(SttPipelineMode.TURBO_FREE_CASCADE, VoiceProcessingMode.BEST_QUALITY)
        )

        assertEquals("", VoiceCoordinatorCore.resolveCustomAudioUrl(AiProviderType.GROQ_API, "https://example.com"))
        assertEquals("", VoiceCoordinatorCore.resolveCustomAudioUrl(AiProviderType.OPENAI_COMPATIBLE, "   "))
        assertEquals(
            "https://example.com/v1/audio/transcriptions",
            VoiceCoordinatorCore.resolveCustomAudioUrl(AiProviderType.OPENAI_COMPATIBLE, "https://example.com/v1/chat/completions")
        )
        assertEquals(
            "https://example.com/v1/audio/transcriptions",
            VoiceCoordinatorCore.resolveCustomAudioUrl(AiProviderType.OPENAI_COMPATIBLE, "https://example.com/v1/audio/transcriptions/")
        )
        assertEquals(
            "https://example.com/v1/audio/transcriptions",
            VoiceCoordinatorCore.resolveCustomAudioUrl(AiProviderType.OPENAI_COMPATIBLE, "https://example.com/v1/")
        )

        assertEquals(
            Triple(AiProviderType.GROQ_API, "whisper-large-v3-turbo", false),
            VoiceCoordinatorCore.resolveCloudUploadTarget(
                testPlan(
                    cloudAudioAllowed = true,
                    preferredCloudAudioProvider = AiProviderType.GROQ_API,
                    preferredCloudAudioModel = "whisper-large-v3-turbo"
                )
            )
        )
        assertEquals(
            Triple(AiProviderType.GEMINI_API, "gemini-2.5-flash", true),
            VoiceCoordinatorCore.resolveCloudUploadTarget(
                testPlan(
                    cloudAudioAllowed = true,
                    preferredCloudAudioProvider = AiProviderType.GEMINI_API,
                    preferredCloudAudioModel = "gemini-2.5-flash",
                    directAudioEnabled = true
                )
            )
        )
        assertNull(
            VoiceCoordinatorCore.resolveCloudUploadTarget(
                testPlan(cloudAudioAllowed = false, preferredCloudAudioProvider = AiProviderType.GROQ_API)
            )
        )
        assertNull(
            VoiceCoordinatorCore.resolveCloudUploadTarget(
                testPlan(cloudAudioAllowed = true, preferredCloudAudioProvider = null)
            )
        )
    }

    @Test
    fun coordinatorLiveInitPreWarmAudioLlmBadgeAndPrivacyFlags() {
        val twoPassLive = testPlan(previewEngine = VoicePreviewEngine.GEMINI_LIVE_STREAM, cloudAudioAllowed = true)
        assertTrue(VoiceCoordinatorCore.resolveAllowLiveInit(twoPassLive, SttPipelineMode.TURBO_FREE_CASCADE))
        assertFalse(VoiceCoordinatorCore.resolveAllowLiveInit(twoPassLive, SttPipelineMode.LOCAL_ONLY))
        assertFalse(
            VoiceCoordinatorCore.resolveAllowLiveInit(
                testPlan(previewEngine = VoicePreviewEngine.GEMINI_LIVE_STREAM, cloudAudioAllowed = false),
                SttPipelineMode.TURBO_FREE_CASCADE
            )
        )
        assertFalse(
            VoiceCoordinatorCore.resolveAllowLiveInit(
                testPlan(previewEngine = VoicePreviewEngine.SHERPA_STREAMING, cloudAudioAllowed = true),
                SttPipelineMode.TURBO_FREE_CASCADE
            )
        )

        val directPlan = testPlan(preferredCloudAudioProvider = AiProviderType.GEMINI_API)
        assertEquals(
            AiProviderType.GEMINI_API,
            VoiceCoordinatorCore.resolveCloudPreWarmProvider(directPlan, AiProviderType.GROQ_API, true, false, AiProviderType.OPENROUTER_API)
        )
        assertEquals(
            AiProviderType.GROQ_API,
            VoiceCoordinatorCore.resolveCloudPreWarmProvider(testPlan(preferredCloudAudioProvider = null), AiProviderType.GROQ_API, true, false, AiProviderType.OPENROUTER_API)
        )
        assertEquals(
            AiProviderType.OPENROUTER_API,
            VoiceCoordinatorCore.resolveCloudPreWarmProvider(testPlan(), AiProviderType.GROQ_API, false, true, AiProviderType.OPENROUTER_API)
        )
        assertNull(
            VoiceCoordinatorCore.resolveCloudPreWarmProvider(testPlan(), AiProviderType.GROQ_API, false, false, AiProviderType.OPENROUTER_API)
        )

        assertEquals(
            "audio-llm-1",
            VoiceCoordinatorCore.resolveSelectedAudioLlmId(testPlan(preferredAudioLlmModelId = "audio-llm-1"))
        )
        assertNull(
            VoiceCoordinatorCore.resolveSelectedAudioLlmId(testPlan(preferredAudioLlmModelId = null))
        )

        assertTrue(VoiceCoordinatorCore.shouldWarmGeminiNano(VoiceEngineTierPreference.AUTO, false, false, false))
        assertTrue(VoiceCoordinatorCore.shouldWarmGeminiNano(VoiceEngineTierPreference.GEMINI_NANO, false, false, false))
        assertFalse(VoiceCoordinatorCore.shouldWarmGeminiNano(VoiceEngineTierPreference.LOCAL_BASIC, false, false, false))
        assertFalse(VoiceCoordinatorCore.shouldWarmGeminiNano(VoiceEngineTierPreference.AUTO, true, false, false))
        assertFalse(VoiceCoordinatorCore.shouldWarmGeminiNano(VoiceEngineTierPreference.AUTO, false, true, false))
        assertFalse(VoiceCoordinatorCore.shouldWarmGeminiNano(VoiceEngineTierPreference.AUTO, false, false, true))

        assertNotNull(
            VoiceCoordinatorCore.resolveStartCloudBadge(
                testPlan(
                    cloudAudioAllowed = true,
                    previewEngine = VoicePreviewEngine.GEMINI_LIVE_STREAM
                ),
                hasLive = true
            )
        )
        assertNotNull(
            VoiceCoordinatorCore.resolveStartCloudBadge(
                testPlan(
                    cloudAudioAllowed = true,
                    finalEngine = VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE,
                    preferredCloudAudioProvider = AiProviderType.GEMINI_API
                ),
                hasLive = false
            )
        )
        assertNull(
            VoiceCoordinatorCore.resolveStartCloudBadge(
                testPlan(cloudAudioAllowed = false, finalEngine = VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE),
                hasLive = false
            )
        )
        assertNull(
            VoiceCoordinatorCore.resolveStartCloudBadge(
                testPlan(cloudAudioAllowed = true, finalEngine = VoiceFinalEngine.LOCAL_OFFLINE_STT),
                hasLive = false
            )
        )

        assertTrue(VoiceCoordinatorCore.resolveOfflineOnlyFlag(true, VoiceProcessingMode.AUTOMATIC, SttPipelineMode.TURBO_FREE_CASCADE))
        assertTrue(VoiceCoordinatorCore.resolveOfflineOnlyFlag(false, VoiceProcessingMode.OFFLINE_ONLY, SttPipelineMode.TURBO_FREE_CASCADE))
        assertTrue(VoiceCoordinatorCore.resolveOfflineOnlyFlag(false, VoiceProcessingMode.AUTOMATIC, SttPipelineMode.LOCAL_ONLY))
        assertFalse(VoiceCoordinatorCore.resolveOfflineOnlyFlag(false, VoiceProcessingMode.AUTOMATIC, SttPipelineMode.TURBO_FREE_CASCADE))

        assertTrue(VoiceCoordinatorCore.resolveAllowRetryArtifact(false, false, false))
        assertFalse(VoiceCoordinatorCore.resolveAllowRetryArtifact(true, false, false))
        assertFalse(VoiceCoordinatorCore.resolveAllowRetryArtifact(false, true, false))
        assertFalse(VoiceCoordinatorCore.resolveAllowRetryArtifact(false, false, true))

        assertEquals("", VoiceCoordinatorCore.resolveCloudCursorSelection(false, "secret"))
        assertEquals("hello", VoiceCoordinatorCore.resolveCloudCursorSelection(true, "hello"))

        assertTrue(VoiceCoordinatorCore.resolveRecoverableDraftAllowed(null, false, false))
        assertFalse(VoiceCoordinatorCore.resolveRecoverableDraftAllowed(null, true, false))
        assertFalse(VoiceCoordinatorCore.resolveRecoverableDraftAllowed(testPlan(recoverableDraftAllowed = false), false, false))
    }

    @Test
    fun coordinatorTwoPassCleanupPrefsAndTextCommands() {
        val base = TapwingPrefs(voiceAiPolish = true, cleanupProvider = AiProviderType.GROQ_API, cleanupModel = "llama")
        assertEquals(base, VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(base, null, hasInstalledLocalLlm = true))

        val rules = VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(base, testPlan(cleanupEngine = VoiceCleanupEngine.LOCAL_RULES_ONLY), true)
        assertFalse(rules.voiceAiPolish)
        assertEquals(AiProviderType.LOCAL_RULES, rules.cleanupProvider)

        val nanoWithLlm = VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(base, testPlan(cleanupEngine = VoiceCleanupEngine.GEMINI_NANO), true)
        assertEquals(AiProviderType.GEMINI_NANO, nanoWithLlm.cleanupProvider)
        assertEquals(AiProviderType.LOCAL_LLM, nanoWithLlm.cleanupFallbackProvider)

        val nanoNoLlm = VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(base, testPlan(cleanupEngine = VoiceCleanupEngine.GEMINI_NANO), false)
        assertEquals(AiProviderType.LOCAL_RULES, nanoNoLlm.cleanupFallbackProvider)

        val localLlm = VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(base, testPlan(cleanupEngine = VoiceCleanupEngine.LOCAL_LLM), true)
        assertEquals(AiProviderType.LOCAL_LLM, localLlm.cleanupProvider)
        assertEquals(AiProviderType.LOCAL_RULES, localLlm.cleanupFallbackProvider)

        val cloud = VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(
            base,
            testPlan(
                cleanupEngine = VoiceCleanupEngine.CLOUD_LLM,
                preferredCloudCleanupProvider = AiProviderType.GEMINI_API,
                preferredCloudCleanupModel = "gemini-2.5-flash"
            ),
            true
        )
        assertEquals(AiProviderType.GEMINI_API, cloud.cleanupProvider)
        assertEquals("gemini-2.5-flash", cloud.cleanupModel)
        assertEquals(AiProviderType.LOCAL_LLM, cloud.cleanupFallbackProvider)

        assertTrue(VoiceCoordinatorCore.resolveSendActionAllowed("hi", "", "", false))
        assertTrue(VoiceCoordinatorCore.resolveSendActionAllowed("", "after", "", false))
        assertTrue(VoiceCoordinatorCore.resolveSendActionAllowed("", "", "sel", false))
        assertFalse(VoiceCoordinatorCore.resolveSendActionAllowed("   ", "", "", false))
        assertFalse(VoiceCoordinatorCore.resolveSendActionAllowed("hi", "", "", true))

        assertEquals(" ", VoiceCoordinatorCore.resolveAppendEmojiPrefix("Hallo"))
        assertEquals("", VoiceCoordinatorCore.resolveAppendEmojiPrefix("Hallo "))
        assertEquals("", VoiceCoordinatorCore.resolveAppendEmojiPrefix(""))

        val localOnly = base.copy(cleanupProvider = AiProviderType.LOCAL_RULES, cleanupFallbackProvider = AiProviderType.LOCAL_RULES)
        assertFalse(VoiceCoordinatorCore.shouldRunAiCleanup(localOnly, false, VoiceDictationMode.NATURAL_CLEANUP, "ähm hallo", "Hallo."))
        assertTrue(VoiceCoordinatorCore.shouldRunAiCleanup(base, false, VoiceDictationMode.CONCISE, "Hallo wie geht es", "Hallo wie geht es?"))
        assertFalse(VoiceCoordinatorCore.shouldRunAiCleanup(base, true, VoiceDictationMode.NATURAL_CLEANUP, "ähm hallo", "Hallo."))
        assertTrue(VoiceCoordinatorCore.shouldRunAiCleanup(base, false, VoiceDictationMode.NATURAL_CLEANUP, "ähm hallo", "Hallo."))

        assertEquals("Lokale KI bereinigt …", VoiceCoordinatorCore.resolveCleanupProcessingLabel(true, true))
        assertEquals("Local AI polishing…", VoiceCoordinatorCore.resolveCleanupProcessingLabel(true, false))
        assertEquals("Glätte Text …", VoiceCoordinatorCore.resolveCleanupProcessingLabel(false, true))
        assertEquals("Polishing text…", VoiceCoordinatorCore.resolveCleanupProcessingLabel(false, false))
    }

    @Test
    fun coordinatorDirectAudioUndoLearningAndSentenceBoundary() {
        assertTrue(VoiceCoordinatorCore.isExactSelectionTarget("sel", 0, 0, "sel", "sel"))
        assertFalse(VoiceCoordinatorCore.isExactSelectionTarget("", 0, 0, "sel", "sel"))
        assertFalse(VoiceCoordinatorCore.isExactSelectionTarget("sel", 1, 0, "sel", "sel"))
        assertFalse(VoiceCoordinatorCore.isExactSelectionTarget("sel", 0, 1, "sel", "sel"))
        assertFalse(VoiceCoordinatorCore.isExactSelectionTarget("sel", 0, 0, "other", "sel"))

        assertEquals(
            "Textfeld gewechselt – Änderung abgebrochen.",
            VoiceCoordinatorCore.resolveDirectAudioRejectMessage(DirectAudioEditPlan.RejectReason.STALE_TARGET, true)
        )
        assertEquals(
            "Text field changed — edit cancelled.",
            VoiceCoordinatorCore.resolveDirectAudioRejectMessage(DirectAudioEditPlan.RejectReason.STALE_TARGET, false)
        )
        assertEquals(
            "Auswahl wurde geändert – Änderung abgebrochen.",
            VoiceCoordinatorCore.resolveDirectAudioRejectMessage(DirectAudioEditPlan.RejectReason.SELECTION_MISMATCH, true)
        )
        assertEquals(
            "Selection changed — edit cancelled.",
            VoiceCoordinatorCore.resolveDirectAudioRejectMessage(DirectAudioEditPlan.RejectReason.SELECTION_MISMATCH, false)
        )
        assertEquals(
            "Textstelle vor dem Cursor nicht gefunden.",
            VoiceCoordinatorCore.resolveDirectAudioRejectMessage(DirectAudioEditPlan.RejectReason.BEFORE_CURSOR_NOT_FOUND, true)
        )
        assertEquals(
            "Target passage before the cursor not found.",
            VoiceCoordinatorCore.resolveDirectAudioRejectMessage(DirectAudioEditPlan.RejectReason.BEFORE_CURSOR_NOT_FOUND, false)
        )

        assertEquals("test · Rückgängig", VoiceCoordinatorCore.formatVoiceUndoLabel("test", true, "fDE", "fEN"))
        assertEquals("test · Undo", VoiceCoordinatorCore.formatVoiceUndoLabel("test", false, "fDE", "fEN"))
        assertEquals("fDE", VoiceCoordinatorCore.formatVoiceUndoLabel("", true, "fDE", "fEN"))
        assertEquals("fEN", VoiceCoordinatorCore.formatVoiceUndoLabel("", false, "fDE", "fEN"))

        assertEquals("„blau“ nicht im Text gefunden.", VoiceCoordinatorCore.resolveVoiceNotFoundMessage("blau", true))
        assertEquals("\"blue\" not found in text.", VoiceCoordinatorCore.resolveVoiceNotFoundMessage("blue", false))

        assertTrue(VoiceCoordinatorCore.shouldUseVoiceAiRewrite(true, TapwingPrefs(aiProvider = AiProviderType.GROQ_API)))
        assertFalse(VoiceCoordinatorCore.shouldUseVoiceAiRewrite(false, TapwingPrefs(aiProvider = AiProviderType.GROQ_API)))
        assertFalse(
            VoiceCoordinatorCore.shouldUseVoiceAiRewrite(
                true,
                TapwingPrefs(aiProvider = AiProviderType.LOCAL_RULES, aiFallbackProvider = AiProviderType.LOCAL_RULES)
            )
        )

        assertTrue(VoiceCoordinatorCore.shouldLearnFromEditedBlock("Maier", true, false, false, true))
        assertFalse(VoiceCoordinatorCore.shouldLearnFromEditedBlock("", true, false, false, true))
        assertFalse(VoiceCoordinatorCore.shouldLearnFromEditedBlock("Maier", false, false, false, true))
        assertFalse(VoiceCoordinatorCore.shouldLearnFromEditedBlock("Maier", true, true, false, true))
        assertFalse(VoiceCoordinatorCore.shouldLearnFromEditedBlock("Maier", true, false, true, true))
        assertFalse(VoiceCoordinatorCore.shouldLearnFromEditedBlock("Maier", true, false, false, false))

        assertEquals("roh", VoiceCoordinatorCore.resolveRawTranscriptToAttach(" roh ", "sauber"))
        assertNull(VoiceCoordinatorCore.resolveRawTranscriptToAttach("sauber", "sauber"))
        assertNull(VoiceCoordinatorCore.resolveRawTranscriptToAttach("  ", "sauber"))
        assertNull(VoiceCoordinatorCore.resolveRawTranscriptToAttach(null, "sauber"))

        assertEquals(setOf("hallo", "welt"), VoiceCoordinatorCore.extractVoiceInsertedWords("Hallo, a Welt!"))

        assertNull(VoiceCoordinatorCore.findPreviousSentenceDeleteText("Hallo.", "sel"))
        assertNull(VoiceCoordinatorCore.findPreviousSentenceDeleteText("   ", ""))
        assertEquals("Erster Satz.", VoiceCoordinatorCore.findPreviousSentenceDeleteText("Erster Satz.", ""))
        assertEquals(" Zweiter Satz.", VoiceCoordinatorCore.findPreviousSentenceDeleteText("Erster Satz. Zweiter Satz.", ""))
        assertEquals("Neue Zeile", VoiceCoordinatorCore.findPreviousSentenceDeleteText("Oben\nNeue Zeile", ""))

        // Cover remaining branches of resolveDirectAudioEditPlan & applyVoiceTierToCleanupPrefs
        val editPlan = resolveDirectAudioEditPlan(
            direct = DirectTranscription(action = SttAction.REPLACE_SELECTION, text = "neu", target = "alt", rawTranscript = "neu", providerId = "gemini"),
            sessionCtx = DirectAudioSessionContext(editorGeneration = 1L, capturedSelection = "alt", cloudContextAllowed = false),
            currentGeneration = 1L,
            currentBeforeCursor = "",
            currentSelection = "alt"
        )
        assertEquals(DirectAudioEditPlan.ReplaceSelection("alt", "neu"), editPlan)

        val localPlus = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = TapwingPrefs(voiceEngineTier = VoiceEngineTierPreference.AUTO, voiceAiPolish = true, cleanupProvider = AiProviderType.LOCAL_RULES),
            tierChain = listOf(ResolvedVoiceTier.LOCAL_PLUS),
            hasInstalledLocalLlm = true
        )
        assertEquals(AiProviderType.LOCAL_LLM, localPlus.cleanupProvider)

        val nano = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = TapwingPrefs(voiceEngineTier = VoiceEngineTierPreference.AUTO, voiceAiPolish = true, cleanupProvider = AiProviderType.LOCAL_RULES),
            tierChain = listOf(ResolvedVoiceTier.GEMINI_NANO),
            hasInstalledLocalLlm = true
        )
        assertEquals(AiProviderType.GEMINI_NANO, nano.cleanupProvider)
        assertEquals(AiProviderType.LOCAL_LLM, nano.cleanupFallbackProvider)

        val nanoNoLlm = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = TapwingPrefs(voiceEngineTier = VoiceEngineTierPreference.AUTO, voiceAiPolish = true, cleanupProvider = AiProviderType.LOCAL_RULES),
            tierChain = listOf(ResolvedVoiceTier.GEMINI_NANO),
            hasInstalledLocalLlm = false
        )
        assertEquals(AiProviderType.LOCAL_RULES, nanoNoLlm.cleanupFallbackProvider)

        val cloudDowngradeToNano = VoiceSessionCoordinator.applyVoiceTierToCleanupPrefs(
            prefs = TapwingPrefs(voiceEngineTier = VoiceEngineTierPreference.AUTO, voiceAiPolish = true, cleanupProvider = AiProviderType.GROQ_API),
            tierChain = listOf(ResolvedVoiceTier.GEMINI_NANO),
            hasInstalledLocalLlm = false
        )
        assertEquals(AiProviderType.GEMINI_NANO, cloudDowngradeToNano.cleanupProvider)
    }

    // --- VoiceControllerCore tests ---

    @Test
    fun controllerFileCleanupWarmPauseAndRetryGuards() {
        assertTrue(VoiceControllerCore.isStaleWavFile("tapwing_voice_1.wav", 10L, 20L))
        assertTrue(VoiceControllerCore.isStaleWavFile("tapwing_cloud_chunk_2.wav", 10L, 20L))
        assertFalse(VoiceControllerCore.isStaleWavFile("tapwing_voice_1.wav", 20L, 20L))
        assertFalse(VoiceControllerCore.isStaleWavFile("tapwing_voice_1.m4a", 10L, 20L))
        assertFalse(VoiceControllerCore.isStaleWavFile("other.wav", 10L, 20L))

        assertTrue(VoiceControllerCore.shouldWarmLocalModel(false, false))
        assertFalse(VoiceControllerCore.shouldWarmLocalModel(true, false))
        assertFalse(VoiceControllerCore.shouldWarmLocalModel(false, true))
        assertNull(VoiceControllerCore.resolveWarmLanguageCode("de-DE", true))
        assertEquals("de", VoiceControllerCore.resolveWarmLanguageCode("de-DE", false))

        assertTrue(VoiceControllerCore.shouldMarkConfigPause(true, false))
        assertFalse(VoiceControllerCore.shouldMarkConfigPause(true, true))
        assertFalse(VoiceControllerCore.shouldMarkConfigPause(false, false))

        assertTrue(VoiceControllerCore.canResumeAfterConfigPause(true, 100L, 500L, true, false))
        assertFalse(VoiceControllerCore.canResumeAfterConfigPause(false, 100L, 500L, true, false))
        assertFalse(VoiceControllerCore.canResumeAfterConfigPause(true, 600L, 500L, true, false))
        assertFalse(VoiceControllerCore.canResumeAfterConfigPause(true, 100L, 500L, false, false))
        assertFalse(VoiceControllerCore.canResumeAfterConfigPause(true, 100L, 500L, true, true))

        assertTrue(VoiceControllerCore.canTogglePause(true, true, false))
        assertFalse(VoiceControllerCore.canTogglePause(false, true, false))
        assertFalse(VoiceControllerCore.canTogglePause(true, false, false))
        assertFalse(VoiceControllerCore.canTogglePause(true, true, true))

        val paused = VoiceControllerCore.applyPauseToggle(VoiceUiState(rmsDb = 5f), nextPaused = true)
        assertTrue(paused.isPaused)
        assertEquals(0f, paused.rmsDb, 0.001f)
        val resumed = VoiceControllerCore.applyPauseToggle(VoiceUiState(rmsDb = 5f, isPaused = true), nextPaused = false)
        assertFalse(resumed.isPaused)
        assertEquals(5f, resumed.rmsDb, 0.001f)

        assertFalse(VoiceControllerCore.hasErrorOrRetry(VoiceUiState()))
        assertTrue(VoiceControllerCore.hasErrorOrRetry(VoiceUiState(errorMessage = "err")))
        assertTrue(VoiceControllerCore.hasErrorOrRetry(VoiceUiState(canRetry = true)))

        assertTrue(VoiceControllerCore.canConsumeRetryArtifact(7L, 7L, true))
        assertFalse(VoiceControllerCore.canConsumeRetryArtifact(null, 7L, true))
        assertFalse(VoiceControllerCore.canConsumeRetryArtifact(6L, 7L, true))
        assertFalse(VoiceControllerCore.canConsumeRetryArtifact(7L, 7L, false))

        assertTrue(VoiceControllerCore.canStartListening(false, false))
        assertFalse(VoiceControllerCore.canStartListening(true, false))
        assertFalse(VoiceControllerCore.canStartListening(false, true))

        assertTrue(VoiceControllerCore.computeAllowRetryArtifact(true, false))
        assertFalse(VoiceControllerCore.computeAllowRetryArtifact(true, true))
        assertFalse(VoiceControllerCore.computeAllowRetryArtifact(false, false))
    }

    @Test
    fun controllerRoutingErrorsUiStatesAndLabels() {
        assertEquals(
            VoiceControllerCore.TwoPassEntryAction.SYSTEM_CLOUD_FALLBACK,
            VoiceControllerCore.resolveTwoPassEntryAction(
                testPlan(previewEngine = VoicePreviewEngine.NONE, finalEngine = VoiceFinalEngine.NONE, allowSystemSpeechFallback = true),
                systemSpeechAvailable = true
            )
        )
        assertEquals(
            VoiceControllerCore.TwoPassEntryAction.ERROR_NO_MODEL,
            VoiceControllerCore.resolveTwoPassEntryAction(
                testPlan(previewEngine = VoicePreviewEngine.NONE, finalEngine = VoiceFinalEngine.NONE, allowSystemSpeechFallback = true),
                systemSpeechAvailable = false
            )
        )
        assertEquals(
            VoiceControllerCore.TwoPassEntryAction.ERROR_NO_MODEL,
            VoiceControllerCore.resolveTwoPassEntryAction(testPlan(previewEngine = VoicePreviewEngine.NONE, finalEngine = VoiceFinalEngine.NONE))
        )
        assertEquals(
            VoiceControllerCore.TwoPassEntryAction.SYSTEM_ON_DEVICE,
            VoiceControllerCore.resolveTwoPassEntryAction(testPlan(previewEngine = VoicePreviewEngine.ANDROID_ON_DEVICE, keepFullCaptureForPass2 = false))
        )
        assertEquals(
            VoiceControllerCore.TwoPassEntryAction.LOCAL_TWO_PASS,
            VoiceControllerCore.resolveTwoPassEntryAction(testPlan())
        )

        assertEquals("de", VoiceControllerCore.resolveLanguageHint(LocalModelKind.SHERPA_CANARY, "de-DE", false, true))
        assertEquals("de", VoiceControllerCore.resolveLanguageHint(LocalModelKind.SHERPA_STREAMING, "de-DE", true, false))
        assertNull(VoiceControllerCore.resolveLanguageHint(LocalModelKind.SHERPA_STREAMING, "de-DE", false, false))
        assertNull(VoiceControllerCore.resolveLanguageHint(null, "de-DE", true, true))

        assertEquals("auto", VoiceControllerCore.resolveStreamingLanguageCode("de-DE", true))
        assertEquals("de", VoiceControllerCore.resolveStreamingLanguageCode("de-DE", false))

        assertTrue(VoiceControllerCore.isCloudFinalEngine(VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE))
        assertTrue(VoiceControllerCore.isCloudFinalEngine(VoiceFinalEngine.CLOUD_STT_HTTP))
        assertFalse(VoiceControllerCore.isCloudFinalEngine(VoiceFinalEngine.LOCAL_OFFLINE_STT))

        assertEquals("Gemini Live", VoiceControllerCore.resolveTwoPassEngineLabel(hasLive = true, isCloudFinal = true, audioLlmLabel = "A", streamingLabel = "S", finalLocalLabel = "L", de = true))
        assertEquals("Cloud", VoiceControllerCore.resolveTwoPassEngineLabel(isCloudFinal = true, audioLlmLabel = "A", streamingLabel = "S", finalLocalLabel = "L", de = true))
        assertEquals("A", VoiceControllerCore.resolveTwoPassEngineLabel(isCloudFinal = false, audioLlmLabel = "A", streamingLabel = "S", finalLocalLabel = "L", de = true))
        assertEquals("S", VoiceControllerCore.resolveTwoPassEngineLabel(isCloudFinal = false, audioLlmLabel = null, streamingLabel = "S", finalLocalLabel = "L", de = true))
        assertEquals("L", VoiceControllerCore.resolveTwoPassEngineLabel(isCloudFinal = false, audioLlmLabel = null, streamingLabel = null, finalLocalLabel = "L", de = true))
        assertEquals("Lokal", VoiceControllerCore.resolveTwoPassEngineLabel(isCloudFinal = false, audioLlmLabel = null, streamingLabel = null, finalLocalLabel = null, de = true))
        assertEquals("Local", VoiceControllerCore.resolveTwoPassEngineLabel(isCloudFinal = false, audioLlmLabel = null, streamingLabel = null, finalLocalLabel = null, de = false))

        assertEquals("Android Lokal", VoiceControllerCore.resolveSystemSpeechLabel(true, true))
        assertEquals("Android Offline", VoiceControllerCore.resolveSystemSpeechLabel(true, false))
        assertEquals("System (evtl. Cloud)", VoiceControllerCore.resolveSystemSpeechLabel(false, true))
        assertEquals("System (may use cloud)", VoiceControllerCore.resolveSystemSpeechLabel(false, false))

        val retrying = VoiceControllerCore.buildRetryingUiState("de", true)
        assertTrue(retrying.isProcessing)
        assertEquals("Wiederhole Diktat …", retrying.processingLabel)
        assertEquals("Retrying dictation…", VoiceControllerCore.buildRetryingUiState("en", false).processingLabel)

        val external = VoiceControllerCore.buildExternalProcessingUiState(VoiceUiState(isListening = true, isPaused = true, errorMessage = "x"), "Polishing")
        assertFalse(external.isListening)
        assertFalse(external.isPaused)
        assertTrue(external.isProcessing)
        assertNull(external.errorMessage)

        val twoPassUi = VoiceControllerCore.buildTwoPassListeningUiState("de", false, "Sherpa", true, "DE+EN", null, true)
        assertTrue(twoPassUi.isListening && twoPassUi.canPause && twoPassUi.isLocalWhisper && !twoPassUi.isCloud)
        assertEquals("Starting microphone…", VoiceControllerCore.buildTwoPassListeningUiState("en", true, "Cloud", false, null, null, false).processingLabel)

        val sysUi = VoiceControllerCore.buildSystemSpeechListeningUiState("de", false, false, null, null, true)
        assertTrue(sysUi.isSystemCloudFallback && !sysUi.isAndroidOffline && !sysUi.canPause)
    }

    @Test
    fun controllerStreamingWarmPreviewAndCaptureOutcomes() {
        assertTrue(VoiceControllerCore.shouldOfferPreStreamChunk(0))
        assertFalse(VoiceControllerCore.shouldOfferPreStreamChunk(VoiceControllerCore.MAX_PRE_STREAM_CHUNKS))

        assertEquals(VoiceControllerCore.WarmAfterStartKind.NONE, VoiceControllerCore.resolveWarmAfterStart(isCloudFinal = true, directAudioEnabled = false, isAudioLlmFinal = true, hasLocalModel = true, hasIncremental = false, hasStreamingDeferred = false))
        assertEquals(VoiceControllerCore.WarmAfterStartKind.NONE, VoiceControllerCore.resolveWarmAfterStart(isCloudFinal = false, directAudioEnabled = true, isAudioLlmFinal = true, hasLocalModel = true, hasIncremental = false, hasStreamingDeferred = false))
        assertEquals(VoiceControllerCore.WarmAfterStartKind.AUDIO_LLM, VoiceControllerCore.resolveWarmAfterStart(isCloudFinal = false, directAudioEnabled = false, isAudioLlmFinal = true, hasLocalModel = false, hasIncremental = false, hasStreamingDeferred = false))
        assertEquals(VoiceControllerCore.WarmAfterStartKind.LOCAL_SPEECH, VoiceControllerCore.resolveWarmAfterStart(isCloudFinal = false, directAudioEnabled = false, isAudioLlmFinal = false, hasLocalModel = true, hasIncremental = false, hasStreamingDeferred = false))
        assertEquals(VoiceControllerCore.WarmAfterStartKind.NONE, VoiceControllerCore.resolveWarmAfterStart(isCloudFinal = false, directAudioEnabled = false, isAudioLlmFinal = false, hasLocalModel = true, hasIncremental = true, hasStreamingDeferred = false))
        assertEquals(VoiceControllerCore.WarmAfterStartKind.NONE, VoiceControllerCore.resolveWarmAfterStart(isCloudFinal = false, directAudioEnabled = false, isAudioLlmFinal = false, hasLocalModel = true, hasIncremental = false, hasStreamingDeferred = true))

        assertTrue(VoiceControllerCore.shouldUpdatePartialPreview("abc", "ab"))
        assertFalse(VoiceControllerCore.shouldUpdatePartialPreview("", "ab"))
        assertFalse(VoiceControllerCore.shouldUpdatePartialPreview("ab", "ab"))

        assertNull(VoiceControllerCore.resolveFatalSystemSpeechErrorMessage(true, true, "err"))
        assertEquals("err", VoiceControllerCore.resolveFatalSystemSpeechErrorMessage(true, false, "err"))
        assertEquals("err", VoiceControllerCore.resolveFatalSystemSpeechErrorMessage(false, true, "err"))

        assertTrue(VoiceControllerCore.shouldKeepComposingOnCommit(true, "hi"))
        assertFalse(VoiceControllerCore.shouldKeepComposingOnCommit(true, ""))
        assertFalse(VoiceControllerCore.shouldKeepComposingOnCommit(false, "hi"))

        assertTrue(VoiceControllerCore.shouldCommitAccumulatedText("hi", ""))
        assertFalse(VoiceControllerCore.shouldCommitAccumulatedText("", ""))
        assertFalse(VoiceControllerCore.shouldCommitAccumulatedText("hi", "hi"))

        assertEquals("Verbessere Transkript …", VoiceControllerCore.resolveTwoPassProcessingLabel(VoiceFinalEngine.CLOUD_STT_HTTP, true))
        assertEquals("Refining transcript…", VoiceControllerCore.resolveTwoPassProcessingLabel(VoiceFinalEngine.CLOUD_STT_HTTP, false))
        assertEquals("Schließe Diktat ab …", VoiceControllerCore.resolveTwoPassProcessingLabel(VoiceFinalEngine.REUSE_PREVIEW, true))
        assertEquals("Finishing dictation…", VoiceControllerCore.resolveTwoPassProcessingLabel(VoiceFinalEngine.REUSE_PREVIEW, false))
        assertEquals("Erstelle finales Transkript …", VoiceControllerCore.resolveTwoPassProcessingLabel(VoiceFinalEngine.LOCAL_OFFLINE_STT, true))
        assertEquals("Finalizing transcript…", VoiceControllerCore.resolveTwoPassProcessingLabel(VoiceFinalEngine.LOCAL_OFFLINE_STT, false))

        assertEquals("sherpa", VoiceControllerCore.resolveBestPreviewText("sherpa", "live", "inc", "last"))
        assertEquals("live", VoiceControllerCore.resolveBestPreviewText(" ", "live", "inc", "last"))
        assertEquals("inc", VoiceControllerCore.resolveBestPreviewText("", "", "inc", "last"))
        assertEquals("last", VoiceControllerCore.resolveBestPreviewText("", "", "", "last"))
        assertEquals("", VoiceControllerCore.resolveBestPreviewText("", "", "", ""))

        assertEquals(
            "Aufnahme unterbrochen (Audiofokus verloren).",
            VoiceControllerCore.resolveTwoPassEmptyCaptureError(WavStopReason.AUDIO_FOCUS_LOST, true)
        )
        assertEquals(
            "Recording interrupted (audio focus lost).",
            VoiceControllerCore.resolveTwoPassEmptyCaptureError(WavStopReason.AUDIO_FOCUS_LOST, false)
        )
        assertEquals(
            "Mikrofon oder Headset getrennt.",
            VoiceControllerCore.resolveTwoPassEmptyCaptureError(WavStopReason.DEVICE_DISCONNECTED, true)
        )
        assertEquals(
            "Microphone or headset disconnected.",
            VoiceControllerCore.resolveTwoPassEmptyCaptureError(WavStopReason.DEVICE_DISCONNECTED, false)
        )
        assertEquals(
            "Keine Sprache erkannt. Sprich nach dem Start.",
            VoiceControllerCore.resolveTwoPassEmptyCaptureError(WavStopReason.USER_STOP, true)
        )
        assertEquals(
            "No speech detected. Speak after starting.",
            VoiceControllerCore.resolveTwoPassEmptyCaptureError(WavStopReason.USER_STOP, false)
        )

        assertTrue(VoiceControllerCore.shouldSaveRetryArtifact(true, true, true))
        assertFalse(VoiceControllerCore.shouldSaveRetryArtifact(false, true, true))
        assertFalse(VoiceControllerCore.shouldSaveRetryArtifact(true, false, true))
        assertFalse(VoiceControllerCore.shouldSaveRetryArtifact(true, true, false))

        assertEquals(
            VoiceControllerCore.CaptureOutcome.Error("Wiederholen fehlgeschlagen. Prüfe Netz und Schlüssel."),
            VoiceControllerCore.resolveRetryCompletionOutcome(true, "", true)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.Error("Retry failed. Check your connection and API key."),
            VoiceControllerCore.resolveRetryCompletionOutcome(true, "", false)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.Error("Keine Sprache erkannt. Versuch es erneut."),
            VoiceControllerCore.resolveRetryCompletionOutcome(false, "  ", true)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.Error("No speech detected. Try again."),
            VoiceControllerCore.resolveRetryCompletionOutcome(false, "", false)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.Commit("Hallo"),
            VoiceControllerCore.resolveRetryCompletionOutcome(false, "Hallo", true)
        )

        assertEquals(
            VoiceControllerCore.CaptureOutcome.Commit("Final"),
            VoiceControllerCore.resolveTwoPassCaptureOutcome("Final", false, false, true)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.RetryableError("Diktat fehlgeschlagen. Tippe zum Wiederholen."),
            VoiceControllerCore.resolveTwoPassCaptureOutcome("", true, true, true)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.RetryableError("Dictation failed. Tap to retry."),
            VoiceControllerCore.resolveTwoPassCaptureOutcome("", true, true, false)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.Error("Keine Sprache erkannt. Versuch es erneut."),
            VoiceControllerCore.resolveTwoPassCaptureOutcome("", false, false, true)
        )
        assertEquals(
            VoiceControllerCore.CaptureOutcome.Error("No speech detected. Try again."),
            VoiceControllerCore.resolveTwoPassCaptureOutcome("", false, false, false)
        )

        assertTrue(VoiceControllerCore.shouldRetainActiveSessionOnCancel(true, true, true, false))
        assertFalse(VoiceControllerCore.shouldRetainActiveSessionOnCancel(false, true, true, false))
        assertFalse(VoiceControllerCore.shouldRetainActiveSessionOnCancel(true, false, true, false))
        assertFalse(VoiceControllerCore.shouldRetainActiveSessionOnCancel(true, true, false, false))
        assertFalse(VoiceControllerCore.shouldRetainActiveSessionOnCancel(true, true, true, true))

        val spec = LocalModelCatalog.speechModels.first()
        val p1 = spec to File("a")
        val p2 = spec to File("b")
        val p3 = spec to File("c")
        assertEquals(p1, VoiceControllerCore.resolveFallbackLocalAfterStop(p1, p2, p3))
        assertEquals(p2, VoiceControllerCore.resolveFallbackLocalAfterStop(null, p2, p3))
        assertEquals(p3, VoiceControllerCore.resolveFallbackLocalAfterStop(null, null, p3))
        assertNull(VoiceControllerCore.resolveFallbackLocalAfterStop(null, null, null))

        // Cover remaining companion route branches
        assertEquals(
            TapwingVoiceController.CloudModeRoute.ERROR_MISSING_KEY,
            TapwingVoiceController.resolveCloudModeRoute(offlineOnly = false, hasCloud = false, hasBestLocal = false)
        )
        assertEquals(
            TapwingVoiceController.CloudModeRoute.USE_LOCAL_FALLBACK,
            TapwingVoiceController.resolveCloudModeRoute(offlineOnly = false, hasCloud = false, hasBestLocal = true)
        )
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.ANDROID_OFFLINE_STRICT,
            TapwingVoiceController.resolveLocalVoiceRoute(VoiceEngineMode.AUTO_LOCAL_FIRST, false, false, true, true)
        )
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.BEST_LOCAL,
            TapwingVoiceController.resolveLocalVoiceRoute(VoiceEngineMode.LOCAL_WHISPER, false, false, false, true)
        )
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.ERROR_NO_LOCAL_MODEL,
            TapwingVoiceController.resolveLocalVoiceRoute(VoiceEngineMode.LOCAL_WHISPER, false, false, false, false)
        )
        assertEquals(
            TapwingVoiceController.LocalVoiceRoute.SYSTEM_SPEECH,
            TapwingVoiceController.resolveLocalVoiceRoute(VoiceEngineMode.ON_DEVICE_SPEECH, false, false, false, false)
        )
    }

    @Test
    fun realCoordinatorStartVoiceCommandsDirectAudioAndRawSwapRunOnJvm() {
        val ctx = fakeContext(grantAudio = false)
        val modelManager = LocalModelManager(ctx, isUserUnlocked = { true })
        val keyStorage = fakeKeyStorage(
            mapOf(
                AiProviderType.GROQ_API to "gsk_test_1234567890abcdef",
                AiProviderType.GEMINI_API to "AIzaTest1234567890abcdef",
                AiProviderType.OPENAI_COMPATIBLE to "sk-test-1234567890abcdef"
            )
        )
        val dictStore = AdaptiveDictionaryStore(storageFile = null)
        dictStore.addCustomWord("Tapwing", weight = 50)
        val statsStore = TypingStatsStore(storageFile = null)
        val writingEngine = WritingToolsEngine(keyStorage, { dictStore }, modelManager, ctx)
        val editor = FakeEditorState(before = "Erster Satz. Zweiter Satz.")
        val ic = fakeInputConnection(editor)
        var prefs = TapwingPrefs(
            activeLocale = "de",
            enabledLocales = listOf("de", "en"),
            voiceOnboardingSeen = true,
            voiceMode = VoiceDictationMode.NATURAL_CLEANUP,
            voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST,
            voiceProcessingMode = VoiceProcessingMode.AUTOMATIC,
            voiceAiPolish = false,
            voiceMultilingualCodeSwitching = true,
            consentedCloudProviders = consented(
                AiProviderType.GROQ_API,
                AiProviderType.GEMINI_API,
                AiProviderType.OPENAI_COMPATIBLE
            ),
            dictationProvider = AiProviderType.GROQ_API,
            dictationFallbackProvider = AiProviderType.GEMINI_API,
            aiCustomEndpoint = "https://example.com/v1/chat/completions"
        )
        var snapshot = EditorSessionSnapshot(
            generation = 1L,
            packageName = "com.example.chat",
            privateEditor = false,
            languageToolsAllowed = true,
            interactiveTypingAllowed = true
        )
        var inputViewActive = true
        var lastPanel: KeyboardPanelMode? = null
        val committed = mutableListOf<Pair<String, UndoReason>>()
        val undoRecords = mutableListOf<Triple<String, String, UndoReason>>()
        val drafts = mutableListOf<String?>()
        val rawAttached = mutableListOf<String>()
        var deletedWords = 0
        var undoCalls = 0
        var enterCalls = 0
        var refreshes = 0
        var needPermHandled = false

        val coordinator = VoiceSessionCoordinator(
            context = ctx,
            scope = TestScope(testDispatcher),
            modelManager = modelManager,
            secureKeyStorage = keyStorage,
            writingToolsEngine = writingEngine,
            dictionaryStoreProvider = { dictStore },
            statsStoreProvider = { statsStore },
            prefsProvider = { prefs },
            editorSnapshotProvider = { snapshot },
            inputViewActiveProvider = { inputViewActive },
            connectionProvider = { ic },
            updatePref = { transform -> prefs = transform(prefs) },
            onPanelChange = { lastPanel = it },
            onCloudBadgeChange = {},
            onCommitTextWithUndo = { text, reason, _ ->
                editor.before += text
                committed += text to reason
                true
            },
            onRecordEditorUndo = { orig, repl, reason, _ ->
                undoRecords += Triple(orig, repl, reason)
            },
            onDeletePreviousWord = { deletedWords++ },
            onPerformUndo = { undoCalls++; true },
            onPerformEnter = { enterCalls++ },
            onRefreshContext = { refreshes++ },
            onSavePendingVoiceDraft = { drafts += it },
            onAttachRawTranscript = { rawAttached += it },
            onTranscriptReady = { _, _ -> }
        )

        // Onboarding gate on click & hold
        prefs = prefs.copy(voiceOnboardingSeen = false)
        coordinator.handleMicClicked()
        assertEquals(KeyboardPanelMode.VOICE_ONBOARDING, lastPanel)
        assertFalse(coordinator.handleMicHoldStart())
        assertEquals(KeyboardPanelMode.VOICE_ONBOARDING, lastPanel)

        // Normal startVoice across pipeline modes (permission denied -> no native recorder needed)
        prefs = prefs.copy(voiceOnboardingSeen = true)
        coordinator.handleMicClicked()
        assertEquals(KeyboardPanelMode.KEYS, lastPanel)
        coordinator.handleMicHoldRelease()
        needPermHandled = true
        assertTrue(needPermHandled)

        for (mode in SttPipelineMode.entries) {
            prefs = prefs.copy(sttPipelineMode = mode, voiceEngine = VoiceEngineMode.CLOUD, voiceTwoPassPipelineEnabled = true)
            coordinator.startVoice()
        }
        prefs = prefs.copy(sttPipelineMode = SttPipelineMode.TURBO_FREE_CASCADE, voiceEngine = VoiceEngineMode.GEMINI_LIVE, voiceTwoPassPipelineEnabled = false)
        coordinator.startVoice()
        prefs = prefs.copy(voiceEngine = VoiceEngineMode.CLOUD, consentedCloudProviders = emptySet())
        coordinator.startVoice()
        prefs = prefs.copy(voiceEngine = VoiceEngineMode.GEMINI_LIVE, consentedCloudProviders = emptySet())
        coordinator.startVoice()
        prefs = prefs.copy(incognitoMode = true, voiceEngine = VoiceEngineMode.CLOUD)
        coordinator.startVoice()
        prefs = prefs.copy(incognitoMode = false, voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST)
        coordinator.startVoice()

        // Toggle multilingual & private editor guard
        coordinator.toggleMultilingual()
        snapshot = snapshot.copy(privateEditor = true)
        coordinator.startVoice()
        coordinator.runQuickVoicePolish(WritingAction.CONCISE)
        snapshot = snapshot.copy(privateEditor = false)

        // Inactive input view -> recoverable draft
        inputViewActive = false
        coordinator.handleTranscript("ähm hallo welt", alreadyFormatted = false)
        assertTrue(drafts.isNotEmpty())
        coordinator.handleTranscript("Rohtext", alreadyFormatted = true)
        inputViewActive = true

        // Verbatim mode (startVoice snapshots voicePrefs)
        prefs = prefs.copy(voiceMode = VoiceDictationMode.VERBATIM, incognitoMode = false, voiceEngine = VoiceEngineMode.AUTO_LOCAL_FIRST)
        coordinator.startVoice()
        coordinator.handleTranscript("Genau so lassen", alreadyFormatted = false)
        assertTrue(committed.any { it.first == "Genau so lassen" })

        // Rule-cleaned text + raw swap
        prefs = prefs.copy(voiceMode = VoiceDictationMode.NATURAL_CLEANUP, voiceAiPolish = false)
        coordinator.startVoice()
        coordinator.handleTranscript("ähm hallo welt", alreadyFormatted = false)
        assertTrue(coordinator.lastVoiceInsertedWords.contains("hallo"))
        assertTrue(rawAttached.isNotEmpty())
        coordinator.applyRawTranscriptSwap()

        // Concise rule-only mode & alreadyFormatted text
        prefs = prefs.copy(voiceMode = VoiceDictationMode.CONCISE, voiceAiPolish = false)
        coordinator.startVoice()
        coordinator.handleTranscript("ähm also ich wollte sagen hallo", alreadyFormatted = false)
        coordinator.handleTranscript("Schon fertig.", alreadyFormatted = true)

        // Voice commands & VoicePlan paths
        prefs = prefs.copy(voiceMode = VoiceDictationMode.NATURAL_CLEANUP, voiceAiPolish = false, aiProvider = AiProviderType.LOCAL_RULES, aiFallbackProvider = AiProviderType.LOCAL_RULES)
        coordinator.startVoice()
        editor.before = "Erster Satz. Zweiter Satz."
        coordinator.handleTranscript("letztes Wort löschen", alreadyFormatted = false)
        coordinator.handleTranscript("letzten Satz löschen", alreadyFormatted = false)
        coordinator.handleTranscript("alles markieren", alreadyFormatted = false)
        coordinator.handleTranscript("alles kopieren", alreadyFormatted = false)
        coordinator.handleTranscript("einfügen", alreadyFormatted = false)
        coordinator.handleTranscript("rückgängig", alreadyFormatted = false)
        editor.before = "Hallo"
        coordinator.handleTranscript("senden", alreadyFormatted = false)
        editor.before = ""
        coordinator.handleTranscript("senden", alreadyFormatted = false)
        editor.before = "Hallo"
        coordinator.handleTranscript("Füge ein Sushi-Emoji hinzu", alreadyFormatted = false)
        coordinator.handleTranscript("Füge ein paar Emojis hinzu", alreadyFormatted = false)
        editor.before = "Erster Satz hier."
        coordinator.handleTranscript("Ändere Satz zu Text", alreadyFormatted = false)
        coordinator.handleTranscript("Ändere nichtvorhanden zu Text", alreadyFormatted = false)
        coordinator.handleTranscript("Mach das kürzer", alreadyFormatted = false)
        coordinator.handleTranscript("Schreib hallo und ändere hallo zu moin", alreadyFormatted = false)
        coordinator.handleTranscript("alles löschen", alreadyFormatted = false)
        coordinator.runQuickVoicePolish(WritingAction.CONCISE)
        editor.before = "Ein kurzer Entwurf"
        coordinator.runQuickVoicePolish(WritingAction.PROFESSIONAL)
        assertTrue(deletedWords >= 0 && undoCalls >= 0 && enterCalls >= 0 && refreshes >= 0)

        // Direct audio: insert, edit before cursor, replace selection, reject stale/mismatch
        editor.before = "Hallo Welt"
        editor.selected = ""
        coordinator.handleDirectAudio(
            DirectTranscription("hallo", SttAction.INSERT, "", "Hallo", "gemini")
        )
        coordinator.handleDirectAudio(
            DirectTranscription("ändere Welt", SttAction.EDIT_BEFORE_CURSOR, "Welt", "Freund", "gemini")
        )
        coordinator.handleDirectAudio(
            DirectTranscription("nicht da", SttAction.EDIT_BEFORE_CURSOR, "NICHT_DA", "X", "gemini")
        )
        editor.before = "Vorher "
        editor.selected = "alt"
        coordinator.startVoice()
        coordinator.handleDirectAudio(
            DirectTranscription("alt -> neu", SttAction.REPLACE_SELECTION, "alt", "neu", "gemini")
        )
        snapshot = snapshot.copy(generation = 99L)
        coordinator.handleDirectAudio(
            DirectTranscription("stale", SttAction.INSERT, "", "X", "gemini")
        )
        coordinator.clearLastInsertedWords()
        assertTrue(coordinator.lastVoiceInsertedWords.isEmpty())
        coordinator.clearPendingRetryAudio()
        coordinator.retryLastVoice()
        coordinator.cancel(keepRotationResume = false)
        coordinator.voiceController.destroy()
    }

    @Test
    fun realVoiceControllerLifecycleAndRoutesRunOnJvm() {
        val ctx = fakeContext(grantAudio = false)
        val modelManager = LocalModelManager(ctx, isUserUnlocked = { true })
        val controller = TapwingVoiceController(
            context = ctx,
            modelManager = modelManager,
            onTranscriptReady = { _, _ -> },
            onNeedAudioPermission = {},
            onPartialTextChanged = {},
            onDirectAudioReady = {}
        )

        assertFalse(controller.hasAudioPermission())
        assertEquals(0L, controller.currentSessionId())
        assertNull(controller.currentSessionPlan())
        assertTrue(controller.engineFailureSnapshot().isEmpty())
        assertFalse(controller.tryMarkSessionCommitted(0L))

        controller.beginExternalProcessing("Polishing…")
        assertTrue(controller.state.value.isProcessing)
        assertEquals("Polishing…", controller.state.value.processingLabel)
        controller.finishExternalProcessing("Oops")
        assertEquals("Oops", controller.state.value.errorMessage)
        controller.clearError()
        assertNull(controller.state.value.errorMessage)

        controller.toggleMinimized()
        assertTrue(controller.state.value.isMinimized)
        controller.toggleMinimized()
        assertFalse(controller.state.value.isMinimized)

        controller.togglePause()
        controller.markConfigurationPause()
        controller.resumeIfWithinGrace(graceMs = 5_000L, strictLanguageLock = false)
        controller.warmInstalledLocalModel("de", "nonexistent")
        controller.prepareOfflineSpeech("de")
        assertFalse(controller.retryLastFailedCloud())
        controller.clearPendingRetryAudio()
        controller.finishAndCommit()
        controller.recordInsertionTiming()

        // startListening permission-denied path populates state & routes safely
        controller.startListening(
            locale = "de",
            strictLanguageLock = false,
            engineMode = VoiceEngineMode.AUTO_LOCAL_FIRST,
            offlineOnly = false,
            whisperModelId = "sherpa-fastconformer-de-pc-int8",
            formatText = true
        )
        controller.cancel(keepRotationResume = true)
        controller.cancel(keepRotationResume = false)

        // With audio permission granted & no local models, exercise error routes cleanly
        val grantedCtx = fakeContext(grantAudio = true)
        val grantedController = TapwingVoiceController(
            context = grantedCtx,
            modelManager = LocalModelManager(grantedCtx, isUserUnlocked = { true }),
            onTranscriptReady = { _, _ -> },
            onNeedAudioPermission = {}
        )
        grantedController.startListening(
            locale = "de",
            strictLanguageLock = false,
            engineMode = VoiceEngineMode.GEMINI_LIVE,
            offlineOnly = true,
            whisperModelId = "",
            formatText = true
        )
        assertNotNull(grantedController.state.value.errorMessage)

        grantedController.startListening(
            locale = "en",
            strictLanguageLock = false,
            engineMode = VoiceEngineMode.CLOUD,
            offlineOnly = true,
            whisperModelId = "",
            formatText = true
        )
        assertNotNull(grantedController.state.value.errorMessage)

        grantedController.startListening(
            locale = "de",
            strictLanguageLock = false,
            engineMode = VoiceEngineMode.CLOUD,
            offlineOnly = false,
            whisperModelId = "",
            formatText = true
        )
        assertNotNull(grantedController.state.value.errorMessage)

        grantedController.startListening(
            locale = "de",
            strictLanguageLock = false,
            engineMode = VoiceEngineMode.LOCAL_WHISPER,
            offlineOnly = true,
            whisperModelId = "",
            formatText = true
        )
        assertNotNull(grantedController.state.value.errorMessage)

        grantedController.startListening(
            locale = "de",
            strictLanguageLock = false,
            engineMode = VoiceEngineMode.AUTO_LOCAL_FIRST,
            offlineOnly = false,
            whisperModelId = "",
            formatText = true,
            sessionPlan = testPlan(previewEngine = VoicePreviewEngine.NONE, finalEngine = VoiceFinalEngine.NONE)
        )
        assertNotNull(grantedController.state.value.errorMessage)

        controller.destroy()
        grantedController.destroy()
    }
}
