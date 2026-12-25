// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.ime.PowerEfficiencyPolicy
import com.tapwing.keyboard.voice.DictationFieldCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure lifecycle decisions for [IsolatedAiService].
 */
internal object IsolatedAiLifecyclePolicy {
    fun shouldUnloadForTrimMemory(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND

    fun idleUnloadDelayMs(isPowerSaveMode: Boolean): Long =
        PowerEfficiencyPolicy.idleUnloadTimeoutMs(isPowerSaveMode)
}

/**
 * Non-exported bound service running in the dedicated `:ai` OS process.
 *
 * Executes heavy native inference (Llamatik GGUF, LiteRT-LM Audio-LLM, and
 * Sherpa-ONNX / Whisper models) isolated from [com.tapwing.keyboard.ime.TapwingInputMethodService]
 * so out-of-memory kills by Android's lmkd cannot crash the keyboard.
 *
 * Lifecycle invariants:
 * - Never warms or loads any model in [onCreate] or [onBind].
 * - Performs no network I/O, telemetry, or direct reads of editor text/vocabulary/preferences.
 * - Cancels active jobs and unloads all native engines immediately on `ACTION_SCREEN_OFF`,
 *   [onLowMemory], severe [onTrimMemory], [onUnbind], and [onDestroy].
 * - Schedules bounded idle unload after every inference call completes.
 */
class IsolatedAiService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs: MutableSet<Job> = ConcurrentHashMap.newKeySet()
    private val activeCallCount = AtomicInteger(0)

    @Volatile
    private var idleUnloadJob: Job? = null

    private var screenOffReceiver: BroadcastReceiver? = null

    private val binder = object : IAiInferenceService.Stub() {
        override fun ping(): Boolean = true

        override fun warmModel(
            modelId: String?,
            modelPath: String?,
            languageCode: String?,
            hotwords: Array<String>?
        ): Boolean = executeBlocking {
            val spec = resolveModelSpec(modelId)
            val modelFile = resolveModelFile(modelPath)
            val lang = languageCode?.trim()?.takeIf { it.isNotEmpty() }
            val safeHotwords = hotwords?.filterNotNull()?.toSet().orEmpty()
            LocalInferenceEngine.warmSpeechModel(
                spec = spec,
                modelPath = modelFile,
                languageCode = lang,
                hotwords = safeHotwords
            ).getOrThrow()
            true
        }

        override fun transcribeWav(
            wavPath: String?,
            modelId: String?,
            modelPath: String?,
            languageCode: String?,
            initialPrompt: String?,
            translateToEnglish: Boolean,
            hotwords: Array<String>?
        ): String = executeBlocking {
            val safeWavPath = requireNonBlank(wavPath, "wavPath")
            val spec = resolveModelSpec(modelId)
            val modelFile = resolveModelFile(modelPath)
            val lang = languageCode?.trim()?.takeIf { it.isNotEmpty() }
            val prompt = initialPrompt?.takeIf { it.isNotEmpty() }
            val safeHotwords = hotwords?.filterNotNull()?.toSet().orEmpty()
            LocalInferenceEngine.transcribeWav(
                wavPath = safeWavPath,
                spec = spec,
                modelPath = modelFile,
                languageCode = lang,
                initialPrompt = prompt,
                translateToEnglish = translateToEnglish,
                hotwords = safeHotwords
            ).getOrThrow()
        }

        override fun transcribeAudioLlm(
            wavPath: String?,
            modelId: String?,
            modelPath: String?,
            voiceModeName: String?,
            languageCode: String?,
            multilingualLanguages: Array<String>?,
            customVocabulary: Array<String>?,
            dialectProfileName: String?,
            cursorContext: String?
        ): String = executeBlocking {
            val safeWavPath = requireNonBlank(wavPath, "wavPath")
            val spec = resolveModelSpec(modelId)
            require(spec.kind.isAudioLlm) { "Model ${spec.id} is not an Audio-LLM model" }
            val modelFile = resolveModelFile(modelPath)
            val mode = VoiceDictationMode.entries.firstOrNull { it.name == voiceModeName }
                ?: VoiceDictationMode.NATURAL_CLEANUP
            val lang = languageCode?.trim()?.takeIf { it.isNotEmpty() }
            val multiLangs = multilingualLanguages?.filterNotNull().orEmpty()
            val vocab = customVocabulary?.filterNotNull()?.toSet().orEmpty()
            val dialect = DialectProfile.entries.firstOrNull { it.name == dialectProfileName }
                ?: DialectProfile.STANDARD
            LocalAudioLlmEngine.transcribeAudio(
                wavPath = safeWavPath,
                modelFile = modelFile,
                spec = spec,
                mode = mode,
                languageCode = lang,
                multilingualLanguages = multiLangs,
                customVocabulary = vocab,
                dialectProfile = dialect,
                cursorContext = cursorContext.orEmpty(),
                onPartialToken = null
            ).getOrThrow()
        }

        override fun processText(
            text: String?,
            actionName: String?,
            locale: String?,
            modelId: String?,
            modelPath: String?,
            customCleanupPrompt: String?,
            useSystemLanguageForCleanup: Boolean,
            customVocabulary: Array<String>?,
            autoBulletLists: Boolean,
            dialectProfileName: String?,
            voiceModeName: String?,
            fieldCategoryName: String?
        ): String = executeBlocking {
            val safeText = text.orEmpty()
            if (safeText.isBlank()) return@executeBlocking ""
            val action = WritingAction.entries.firstOrNull { it.name == actionName }
                ?: throw IllegalArgumentException("Unknown writing action: ${actionName.orEmpty()}")
            val spec = resolveModelSpec(modelId)
            require(spec.kind.isLlm) { "Model ${spec.id} is not a local LLM model" }
            val modelFile = resolveModelFile(modelPath)
            val vocab = customVocabulary?.filterNotNull()?.toSet().orEmpty()
            val dialect = DialectProfile.entries.firstOrNull { it.name == dialectProfileName }
                ?: DialectProfile.STANDARD
            val mode = VoiceDictationMode.entries.firstOrNull { it.name == voiceModeName }
                ?: VoiceDictationMode.NATURAL_CLEANUP
            val category = DictationFieldCategory.entries.firstOrNull { it.name == fieldCategoryName }
                ?: DictationFieldCategory.GENERAL
            LocalLlmEngine.processText(
                text = safeText,
                action = action,
                locale = locale.orEmpty(),
                spec = spec,
                modelFile = modelFile,
                customCleanupPrompt = customCleanupPrompt.orEmpty(),
                useSystemLanguageForCleanup = useSystemLanguageForCleanup,
                customVocabulary = vocab,
                autoBulletLists = autoBulletLists,
                dialectProfile = dialect,
                voiceMode = mode,
                fieldCategory = category
            ).getOrThrow()
        }

        override fun unloadModel(modelPathOrId: String?) {
            val target = modelPathOrId?.trim().orEmpty()
            if (target.isEmpty()) return
            LocalInferenceEngine.unloadIfModel(target)
            SherpaOnnxEngine.unloadIfModel(target)
            LocalLlmEngine.unloadIfModel(target)
            serviceScope.launch {
                LocalAudioLlmEngine.unloadIfModelBlocking(target)
            }
        }

        override fun unloadAll() {
            cancelActiveWorkAndUnload()
        }
    }

    override fun onCreate() {
        super.onCreate()
        NativeModelMemoryGuard.init(applicationContext)
        registerScreenOffReceiver()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        cancelActiveWorkAndUnload()
        return false
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (IsolatedAiLifecyclePolicy.shouldUnloadForTrimMemory(level)) {
            cancelActiveWorkAndUnload()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        cancelActiveWorkAndUnload()
    }

    override fun onDestroy() {
        unregisterScreenOffReceiver()
        cancelActiveWorkAndUnload()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_SCREEN_OFF) return
                cancelActiveWorkAndUnload()
            }
        }
        screenOffReceiver = receiver
        runCatching {
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun unregisterScreenOffReceiver() {
        val receiver = screenOffReceiver ?: return
        screenOffReceiver = null
        runCatching { unregisterReceiver(receiver) }
    }

    private fun cancelActiveWorkAndUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        activeJobs.forEach { it.cancel() }
        LocalInferenceEngine.unloadAll()
    }

    private fun scheduleIdleUnloadIfInactive() {
        if (activeCallCount.get() > 0) return
        val delayMs = IsolatedAiLifecyclePolicy.idleUnloadDelayMs(isPowerSaveMode())
        idleUnloadJob?.cancel()
        idleUnloadJob = serviceScope.launch {
            delay(delayMs)
            if (activeCallCount.get() <= 0) {
                LocalInferenceEngine.unloadAll()
            }
        }
    }

    private fun isPowerSaveMode(): Boolean = runCatching {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode == true
    }.getOrDefault(false)

    private fun <T> executeBlocking(block: suspend () -> T): T {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        activeCallCount.incrementAndGet()
        val deferred = serviceScope.async { block() }
        activeJobs.add(deferred)
        return try {
            runBlocking { deferred.await() }
        } catch (cancelled: CancellationException) {
            throw IllegalStateException(cancelled.message ?: "AI inference cancelled")
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: IllegalStateException) {
            throw error
        } catch (error: Throwable) {
            throw IllegalStateException(error.message ?: "AI inference failed")
        } finally {
            activeJobs.remove(deferred)
            if (activeCallCount.decrementAndGet() <= 0) {
                scheduleIdleUnloadIfInactive()
            }
        }
    }

    private fun resolveModelSpec(modelId: String?): LocalModelSpec {
        val safeId = requireNonBlank(modelId, "modelId")
        return LocalModelCatalog.findById(safeId)
            ?: throw IllegalArgumentException("Unknown model id: $safeId")
    }

    private fun resolveModelFile(modelPath: String?): File =
        File(requireNonBlank(modelPath, "modelPath"))

    private fun requireNonBlank(value: String?, name: String): String {
        val trimmed = value?.trim().orEmpty()
        require(trimmed.isNotEmpty()) { "$name must not be blank" }
        return trimmed
    }
}
