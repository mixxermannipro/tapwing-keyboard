// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.os.Looper
import android.util.Log
import com.llamatik.library.platform.LlamaBridge
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.util.runCatchingCancellable
import com.tapwing.keyboard.voice.DictationFieldCategory
import com.tapwing.keyboard.voice.PromptInjectionGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe, mobile-tuned on-device GGUF LLM inference engine backed by Llamatik (llama.cpp).
 * Optimized for sub-2-second smartphone rewriting & dictation cleanup with LFM2.5, Qwen 3.5, and Gemma 3.
 */
object LocalLlmEngine {

    private const val TAG = "TapwingLocalLLM"
    internal const val CONTEXT_LENGTH = 3072
    private const val BATCH_SIZE = 256
    private const val INFER_TIMEOUT_MS = 28_000L
    private const val IDLE_UNLOAD_MS = 60_000L
    private const val CONTEXT_SAFETY_TOKENS = 64
    private const val CHARS_PER_TOKEN_ESTIMATE = 3

    private val llmMutex = Mutex()
    private val watchdogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingUnload = AtomicBoolean(false)
    private var idleUnloadJob: Job? = null

    @Volatile
    private var loadedModelPath: String? = null

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = watchdogScope.launch {
            delay(IDLE_UNLOAD_MS)
            unloadAll()
        }
    }

    private fun cancelIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
    }

    private fun ensureOffMainThread() {
        val onMain = runCatching { Looper.myLooper() != null && Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(false)
        check(!onMain) { "Local LLM model must never be loaded on the main UI thread" }
    }

    private fun optimalThreads(): Int =
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

    private suspend fun evictOtherHeavyModelsIfNeeded(modelFile: File) {
        if (loadedModelPath == modelFile.absolutePath) return
        if (!NativeModelMemoryGuard.canCoexistLightSpeechAndLlm()) {
            SherpaOnnxEngine.unloadAllBlocking()
        }
        LocalInferenceEngine.unloadWhisperBlocking()
        LocalAudioLlmEngine.unloadAllBlocking()
    }

    suspend fun warmModel(modelFile: File, spec: LocalModelSpec? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            if (spec != null) {
                NativeModelMemoryGuard.requireSufficientRam(spec)
            }
            evictOtherHeavyModelsIfNeeded(modelFile)
            llmMutex.withLock {
                cancelIdleUnload()
                try {
                    ensureLoadedLocked(modelFile)
                } finally {
                    if (pendingUnload.getAndSet(false)) {
                        releaseLocked()
                    } else if (loadedModelPath != null) {
                        scheduleIdleUnload()
                    }
                }
            }
        }
    }

    suspend fun processText(
        text: String,
        action: WritingAction,
        locale: String,
        spec: LocalModelSpec,
        modelFile: File,
        customCleanupPrompt: String = "",
        useSystemLanguageForCleanup: Boolean = true,
        customVocabulary: Set<String> = emptySet(),
        autoBulletLists: Boolean = true,
        dialectProfile: DialectProfile = DialectProfile.STANDARD,
        voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
        fieldCategory: DictationFieldCategory = DictationFieldCategory.GENERAL
    ): Result<String> = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext Result.success("")
        runCatchingCancellable {
            NativeModelMemoryGuard.requireSufficientRam(spec)
            evictOtherHeavyModelsIfNeeded(modelFile)
            llmMutex.withLock {
                cancelIdleUnload()
                try {
                    ensureLoadedLocked(modelFile)

                    val fastDeterministic = action == WritingAction.VOICE_CLEANUP || action == WritingAction.PROOFREAD
                    val maxTokens = computeMaxTokens(text, action)
                    LlamaBridge.updateGenerateParams(
                        if (fastDeterministic) 0.10f else 0.25f,
                        maxTokens,
                        0.90f,
                        40,
                        1.08f,
                        CONTEXT_LENGTH,
                        optimalThreads(),
                        true,
                        true,
                        BATCH_SIZE,
                        0
                    )

                    val systemPrompt = CleanupPromptBuilder.buildWritingActionSystemPrompt(
                        action = action,
                        locale = locale,
                        customCleanupPrompt = customCleanupPrompt,
                        useSystemLanguageForCleanup = useSystemLanguageForCleanup,
                        customVocabulary = customVocabulary,
                        autoBulletLists = autoBulletLists,
                        dialectProfile = dialectProfile,
                        mode = voiceMode,
                        fieldCategory = fieldCategory
                    )
                    val budgetedText = clampTextForContextBudget(
                        text = text,
                        systemPromptLength = systemPrompt.length,
                        reservedOutputTokens = maxTokens
                    )
                    val userPrompt = buildUserMessage(
                        text = budgetedText,
                        action = action,
                        disableThinking = spec.supportsNoThinkTag
                    )
                    val formattedPrompt = formatPrompt(systemPrompt, userPrompt)

                    val t0 = System.currentTimeMillis()
                    val completed = AtomicBoolean(false)
                    val timedOut = AtomicBoolean(false)
                    val timeoutWatcher = watchdogScope.launch {
                        delay(INFER_TIMEOUT_MS)
                        if (completed.compareAndSet(false, true)) {
                            timedOut.set(true)
                            runCatching { LlamaBridge.nativeCancelGenerate() }
                        }
                    }
                    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                        if (cause != null && completed.compareAndSet(false, true)) {
                            runCatching { LlamaBridge.nativeCancelGenerate() }
                        }
                    }
                    val raw = try {
                        LlamaBridge.generate(formattedPrompt)
                    } finally {
                        completed.set(true)
                        timeoutWatcher.cancel()
                        cancelHandle?.dispose()
                    }

                    currentCoroutineContext().ensureActive()
                    if (timedOut.get()) {
                        error("Local LLM timeout after ${INFER_TIMEOUT_MS}ms")
                    }

                    val cleaned = CleanupPromptBuilder.sanitizeModelOutput(raw)
                    val elapsed = System.currentTimeMillis() - t0
                    Log.i(TAG, "LocalLLM(${spec.id}, $action) finished in $elapsed ms (in=${budgetedText.length}c, out=${cleaned.length}c)")
                    check(cleaned.isNotBlank()) { "Local LLM returned empty response" }
                    cleaned
                } catch (ce: CancellationException) {
                    runCatching { LlamaBridge.nativeCancelGenerate() }
                    throw ce
                } finally {
                    if (pendingUnload.getAndSet(false)) {
                        releaseLocked()
                    } else if (loadedModelPath != null) {
                        scheduleIdleUnload()
                    }
                }
            }
        }
    }

    private val WHITESPACE_REGEX = Regex("""\s+""")

    internal fun clampTextForContextBudget(
        text: String,
        systemPromptLength: Int,
        reservedOutputTokens: Int,
        contextLength: Int = CONTEXT_LENGTH
    ): String {
        val trimmed = text.trim()
        val availablePromptTokens = (contextLength - reservedOutputTokens - CONTEXT_SAFETY_TOKENS).coerceAtLeast(256)
        val maxTotalPromptChars = availablePromptTokens * CHARS_PER_TOKEN_ESTIMATE
        val maxUserChars = (maxTotalPromptChars - systemPromptLength).coerceAtLeast(256)
        return if (trimmed.length <= maxUserChars) trimmed else trimmed.take(maxUserChars).trimEnd()
    }

    internal fun computeMaxTokens(input: String, action: WritingAction): Int {
        val approxWords = input.trim().split(WHITESPACE_REGEX).count { it.isNotBlank() }.coerceAtLeast(1)
        val multiplier = when (action) {
            WritingAction.CONCISE, WritingAction.SUMMARIZE -> 1.4
            WritingAction.VOICE_CLEANUP, WritingAction.PROOFREAD -> 1.8
            else -> 2.2
        }
        return ((approxWords * multiplier).toInt() + 64).coerceIn(96, 1280)
    }

    internal fun buildUserMessage(text: String, action: WritingAction, disableThinking: Boolean): String {
        val noThinkSuffix = if (disableThinking) "\n/no_think" else ""
        val sanitized = CleanupPromptBuilder.sanitizeUserInput(text.trim())
        val body = if (action == WritingAction.VOICE_CLEANUP) {
            PromptInjectionGuard.wrapUserSpeech(sanitized)
        } else {
            "Text:\n$sanitized"
        }
        return "$body$noThinkSuffix"
    }

    internal fun buildChatMlFallback(systemPrompt: String, userPrompt: String): String {
        val safeSystem = CleanupPromptBuilder.sanitizeUserInput(systemPrompt)
        val safeUser = CleanupPromptBuilder.sanitizeUserInput(userPrompt)
        return "<|im_start|>system\n$safeSystem<|im_end|>\n" +
            "<|im_start|>user\n$safeUser<|im_end|>\n" +
            "<|im_start|>assistant\n"
    }

    private fun formatPrompt(systemPrompt: String, userPrompt: String): String {
        val templated = runCatching {
            LlamaBridge.applyChatTemplate(
                listOf("system" to systemPrompt, "user" to userPrompt),
                true
            )
        }.getOrNull()
        return if (!templated.isNullOrBlank()) templated else buildChatMlFallback(systemPrompt, userPrompt)
    }

    private fun ensureLoadedLocked(modelFile: File) {
        ensureOffMainThread()
        if (loadedModelPath == modelFile.absolutePath) return
        check(modelFile.isFile && modelFile.length() > 1_000_000L) { "Local LLM model file missing or incomplete" }
        val t0 = System.nanoTime()
        releaseLocked()
        LlamaBridge.updateGenerateParams(
            0.15f,
            256,
            0.90f,
            40,
            1.08f,
            CONTEXT_LENGTH,
            optimalThreads(),
            true,
            true,
            BATCH_SIZE,
            0
        )
        check(LlamaBridge.initGenerateModel(modelFile.absolutePath)) {
            "Could not load local GGUF model ${modelFile.name}"
        }
        loadedModelPath = modelFile.absolutePath
        Log.i(TAG, "Loaded local LLM ${modelFile.name} in ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    private fun releaseLocked() {
        if (loadedModelPath == null) return
        runCatching { LlamaBridge.shutdown() }
        loadedModelPath = null
    }

    fun unloadIfModel(path: String) {
        if (!llmMutex.tryLock()) {
            if (loadedModelPath == path) {
                pendingUnload.set(true)
            }
            return
        }
        try {
            if (loadedModelPath == path) {
                cancelIdleUnload()
                releaseLocked()
            }
        } finally {
            llmMutex.unlock()
        }
    }

    suspend fun unloadIfModelBlocking(path: String) {
        cancelIdleUnload()
        if (loadedModelPath == path) {
            pendingUnload.set(true)
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
        llmMutex.withLock {
            if (loadedModelPath == path) {
                releaseLocked()
            }
            pendingUnload.set(false)
        }
    }

    fun unloadAll() {
        if (!llmMutex.tryLock()) {
            if (loadedModelPath != null) {
                pendingUnload.set(true)
            }
            return
        }
        try {
            cancelIdleUnload()
            releaseLocked()
        } finally {
            llmMutex.unlock()
        }
    }

    suspend fun unloadAllBlocking() {
        cancelIdleUnload()
        if (loadedModelPath != null) {
            pendingUnload.set(true)
            runCatching { LlamaBridge.nativeCancelGenerate() }
        }
        llmMutex.withLock {
            releaseLocked()
            pendingUnload.set(false)
        }
    }
}
