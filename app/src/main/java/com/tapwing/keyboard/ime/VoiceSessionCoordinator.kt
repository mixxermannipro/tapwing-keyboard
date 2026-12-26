// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.content.Context
import android.view.inputmethod.InputConnection
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CleanupPromptBuilder
import com.tapwing.keyboard.ai.CloudConsent
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.GeminiNanoClient
import com.tapwing.keyboard.ai.LocalLlmEngine
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.NanoAvailability
import com.tapwing.keyboard.ai.ConnectionPreWarmer
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceEngineTierPreference
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.BavarianVocabulary
import com.tapwing.keyboard.stt.AppStyleProfiles
import com.tapwing.keyboard.stt.SttAction
import com.tapwing.keyboard.stt.SttAudioPreparer
import com.tapwing.keyboard.stt.SttGesture
import com.tapwing.keyboard.stt.SttPipelineMode
import com.tapwing.keyboard.stt.SttVocabularySelector
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.undo.UndoReason
import com.tapwing.keyboard.voice.AtomicVoiceCommitFormatter
import com.tapwing.keyboard.voice.CloudDictation
import com.tapwing.keyboard.voice.CloudSpeechProvider
import com.tapwing.keyboard.voice.DictationContextPolicy
import com.tapwing.keyboard.voice.DictationFidelityGuard
import com.tapwing.keyboard.voice.GeminiLiveConfig
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.ResolvedVoiceTier
import com.tapwing.keyboard.voice.TapwingVoiceController
import com.tapwing.keyboard.voice.VoiceCleanupEngine
import com.tapwing.keyboard.voice.VoiceCommandResult
import com.tapwing.keyboard.voice.VoiceEditExecutor
import com.tapwing.keyboard.voice.VoiceEditOp
import com.tapwing.keyboard.voice.VoiceEditScope
import com.tapwing.keyboard.voice.VoiceEngineTierSelector
import com.tapwing.keyboard.voice.VoicePipelinePolicy
import com.tapwing.keyboard.voice.VoicePlan
import com.tapwing.keyboard.voice.VoicePolicyInput
import com.tapwing.keyboard.voice.VoiceSessionPlan
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

internal enum class SpeechTranslationRoute {
    REFUSED_PRIVACY,
    PASSTHROUGH_SAME_LANGUAGE,
    LOCAL_MLKIT_GENAI_SPEECH_TRANSLATION,
    LOCAL_WHISPER_DIRECT_ENGLISH,
    LOCAL_ASR_PLUS_GEMINI_NANO,
    LOCAL_ASR_PLUS_LOCAL_LLM,
    CLOUD_CONSENTED_TRANSLATION,
    UNAVAILABLE
}

internal enum class SpeechTranslationBlockReason {
    PRIVATE_EDITOR,
    INCOGNITO_MODE,
    NON_INTERACTIVE_EDITOR,
    NO_PERSONALIZED_LEARNING,
    SENSITIVE_FIELD,
    OFFLINE_ONLY,
    MISSING_CLOUD_CONSENT,
    MISSING_API_KEY,
    NO_NETWORK,
    NO_LOCAL_ENGINE
}

internal data class SpeechTranslationRoutingInput(
    val sourceLanguage: String,
    val targetLanguage: String,
    val isPrivateEditor: Boolean = false,
    val isIncognitoMode: Boolean = false,
    val interactiveTypingAllowed: Boolean = true,
    val languageToolsAllowed: Boolean = true,
    val isSensitiveContextField: Boolean = false,
    val processingMode: VoiceProcessingMode = VoiceProcessingMode.AUTOMATIC,
    val sttPipelineMode: SttPipelineMode = SttPipelineMode.TURBO_FREE_CASCADE,
    val hasValidatedNetwork: Boolean = false,
    val hasInstalledWhisperModel: Boolean = false,
    val hasInstalledAnyLocalAsr: Boolean = false,
    val hasInstalledLocalLlm: Boolean = false,
    val mlKitGenAiSpeechTranslationAvailable: Boolean = false,
    val geminiNanoAvailable: Boolean = false,
    val geminiNanoCoolingDown: Boolean = false,
    val cloudProvider: AiProviderType = AiProviderType.LOCAL_RULES,
    val consentedCloudProviders: Set<String> = emptySet(),
    val hasCloudApiKey: Boolean = false,
    val allowSurroundingContext: Boolean = false
)

internal data class SpeechTranslationRoutePlan(
    val route: SpeechTranslationRoute,
    val isLocal: Boolean,
    val allowCloudNetwork: Boolean,
    val allowSurroundingContext: Boolean,
    val allowCustomVocabulary: Boolean,
    val cloudProvider: AiProviderType? = null,
    val cloudConsent: CloudConsent? = null,
    val blockReason: SpeechTranslationBlockReason? = null,
    val fallbackRoutes: List<SpeechTranslationRoute> = emptyList()
)

internal data class SpeechTranslationExecutionResult(
    val translatedText: String,
    val usedRoute: SpeechTranslationRoute,
    val isLocal: Boolean,
    val usedCloudProvider: AiProviderType? = null,
    val fallbackUsed: Boolean = false
)

internal class SpeechTranslationUnavailableException(
    val plan: SpeechTranslationRoutePlan,
    message: String
) : IllegalStateException(message)

internal enum class SpeechTranslationSessionPhase {
    IDLE,
    RECORDING,
    TRANSLATING,
    PREVIEW_READY,
    COMMITTED,
    CANCELLED
}

internal data class SpeechTranslationCommitSnapshot(
    val sourceText: String,
    val translatedText: String,
    val priorEditorText: String,
    val usedRoute: SpeechTranslationRoute,
    val isLocal: Boolean,
    val usedCloudProvider: AiProviderType? = null,
    val undoLabel: String = ""
)

internal data class SpeechTranslationSessionState(
    val phase: SpeechTranslationSessionPhase = SpeechTranslationSessionPhase.IDLE,
    val sourceText: String = "",
    val translatedText: String = "",
    val usedRoute: SpeechTranslationRoute? = null,
    val isLocal: Boolean = true,
    val usedCloudProvider: AiProviderType? = null,
    val fallbackUsed: Boolean = false,
    val pendingCommit: SpeechTranslationCommitSnapshot? = null,
    val lastCommitSnapshot: SpeechTranslationCommitSnapshot? = null,
    val errorMessage: String? = null
) {
    val hasPendingPreview: Boolean
        get() = phase == SpeechTranslationSessionPhase.PREVIEW_READY &&
            translatedText.isNotBlank()
    val canUndo: Boolean
        get() = lastCommitSnapshot != null
}

/**
 * Pure-JVM state machine for previewing, committing, cancelling, and undoing
 * speech-translated text (Issue #352).
 *
 * Guarantees:
 * - A preview always carries the source text alongside the translated output before commit.
 * - Committing records the exact prior text snapshot so 1-tap Undo restores it verbatim.
 * - Cancelling inserts nothing and clears every pending preview field cleanly.
 */
internal object SpeechTranslationCommitStateMachine {

    fun beginRecording(
        current: SpeechTranslationSessionState = SpeechTranslationSessionState()
    ): SpeechTranslationSessionState = SpeechTranslationSessionState(
        phase = SpeechTranslationSessionPhase.RECORDING,
        lastCommitSnapshot = current.lastCommitSnapshot
    )

    fun updateSourceTranscript(
        current: SpeechTranslationSessionState,
        transcript: String
    ): SpeechTranslationSessionState {
        val clean = transcript.trim()
        return current.copy(
            sourceText = clean,
            translatedText = "",
            pendingCommit = null,
            errorMessage = null
        )
    }

    fun beginTranslating(
        current: SpeechTranslationSessionState,
        sourceText: String = current.sourceText
    ): SpeechTranslationSessionState {
        val clean = sourceText.trim()
        if (clean.isEmpty()) {
            return cancel(current)
        }
        return current.copy(
            phase = SpeechTranslationSessionPhase.TRANSLATING,
            sourceText = clean,
            translatedText = "",
            pendingCommit = null,
            errorMessage = null
        )
    }

    fun onTranslationResult(
        current: SpeechTranslationSessionState,
        sourceText: String,
        result: SpeechTranslationExecutionResult,
        priorEditorText: String,
        de: Boolean = true
    ): SpeechTranslationSessionState {
        val cleanSource = sourceText.trim()
        val cleanTranslated = result.translatedText.trim()
        if (cleanTranslated.isEmpty()) {
            return current.copy(
                phase = SpeechTranslationSessionPhase.IDLE,
                sourceText = cleanSource,
                translatedText = "",
                pendingCommit = null,
                usedRoute = result.usedRoute,
                isLocal = result.isLocal,
                usedCloudProvider = result.usedCloudProvider,
                fallbackUsed = result.fallbackUsed
            )
        }
        val undoLabel = if (de) "Übersetzung rückgängig" else "Undo translation"
        val snapshot = SpeechTranslationCommitSnapshot(
            sourceText = cleanSource,
            translatedText = cleanTranslated,
            priorEditorText = priorEditorText,
            usedRoute = result.usedRoute,
            isLocal = result.isLocal,
            usedCloudProvider = result.usedCloudProvider,
            undoLabel = undoLabel
        )
        return current.copy(
            phase = SpeechTranslationSessionPhase.PREVIEW_READY,
            sourceText = cleanSource,
            translatedText = cleanTranslated,
            usedRoute = result.usedRoute,
            isLocal = result.isLocal,
            usedCloudProvider = result.usedCloudProvider,
            fallbackUsed = result.fallbackUsed,
            pendingCommit = snapshot,
            errorMessage = null
        )
    }

    fun onTranslationError(
        current: SpeechTranslationSessionState,
        message: String
    ): SpeechTranslationSessionState = current.copy(
        phase = SpeechTranslationSessionPhase.IDLE,
        translatedText = "",
        pendingCommit = null,
        errorMessage = message
    )

    fun commit(
        current: SpeechTranslationSessionState,
        priorEditorTextOverride: String? = null
    ): Pair<SpeechTranslationSessionState, SpeechTranslationCommitSnapshot?> {
        val pending = current.pendingCommit
        val translated = pending?.translatedText?.trim().orEmpty()
        if (pending == null || current.phase != SpeechTranslationSessionPhase.PREVIEW_READY || translated.isEmpty()) {
            return current to null
        }
        val finalSnapshot = if (priorEditorTextOverride != null) {
            pending.copy(priorEditorText = priorEditorTextOverride)
        } else {
            pending
        }
        val next = SpeechTranslationSessionState(
            phase = SpeechTranslationSessionPhase.COMMITTED,
            sourceText = finalSnapshot.sourceText,
            translatedText = finalSnapshot.translatedText,
            usedRoute = finalSnapshot.usedRoute,
            isLocal = finalSnapshot.isLocal,
            usedCloudProvider = finalSnapshot.usedCloudProvider,
            fallbackUsed = current.fallbackUsed,
            pendingCommit = null,
            lastCommitSnapshot = finalSnapshot
        )
        return next to finalSnapshot
    }

    fun undo(
        current: SpeechTranslationSessionState
    ): Pair<SpeechTranslationSessionState, String?> {
        val committed = current.lastCommitSnapshot ?: return current to null
        val next = SpeechTranslationSessionState(
            phase = SpeechTranslationSessionPhase.IDLE,
            sourceText = "",
            translatedText = "",
            pendingCommit = null,
            lastCommitSnapshot = null
        )
        return next to committed.priorEditorText
    }

    fun cancel(
        current: SpeechTranslationSessionState
    ): SpeechTranslationSessionState = SpeechTranslationSessionState(
        phase = SpeechTranslationSessionPhase.CANCELLED,
        sourceText = "",
        translatedText = "",
        usedRoute = null,
        isLocal = true,
        usedCloudProvider = null,
        fallbackUsed = false,
        pendingCommit = null,
        lastCommitSnapshot = current.lastCommitSnapshot,
        errorMessage = null
    )
}

/**
 * Pure-JVM local-first routing and execution policy for Speech-to-Text translation (Issue #351).
 *
 * Enforces:
 * - Hard privacy refusal in `privateEditor`, `incognitoMode`, or non-interactive editors.
 * - Zero surrounding context / custom vocabulary / cloud egress when `IME_FLAG_NO_PERSONALIZED_LEARNING`
 *   (`languageToolsAllowed == false`) or `isSensitiveContextField` is set.
 * - Local-first execution: ML Kit GenAI Speech Translation (play when available) -> Whisper direct
 *   to English -> Local ASR + Gemini Nano -> Local ASR + Local LLM.
 * - Cloud translation ONLY when explicitly permitted by per-provider [CloudConsent], validated network,
 *   API key, and non-offline mode.
 */
internal object SpeechTranslationRouter {

    private fun normalizeLang(raw: String): String {
        val cleaned = raw.trim().lowercase()
        if (cleaned.isEmpty() || cleaned == "auto") return ""
        return KeyboardLocales.baseLang(cleaned)
    }

    fun resolvePlan(input: SpeechTranslationRoutingInput): SpeechTranslationRoutePlan {
        // Hard privacy refusal gates (zero local/cloud context, zero network)
        if (input.isPrivateEditor) {
            return SpeechTranslationRoutePlan(
                route = SpeechTranslationRoute.REFUSED_PRIVACY,
                isLocal = true,
                allowCloudNetwork = false,
                allowSurroundingContext = false,
                allowCustomVocabulary = false,
                blockReason = SpeechTranslationBlockReason.PRIVATE_EDITOR
            )
        }
        if (input.isIncognitoMode) {
            return SpeechTranslationRoutePlan(
                route = SpeechTranslationRoute.REFUSED_PRIVACY,
                isLocal = true,
                allowCloudNetwork = false,
                allowSurroundingContext = false,
                allowCustomVocabulary = false,
                blockReason = SpeechTranslationBlockReason.INCOGNITO_MODE
            )
        }
        if (!input.interactiveTypingAllowed) {
            return SpeechTranslationRoutePlan(
                route = SpeechTranslationRoute.REFUSED_PRIVACY,
                isLocal = true,
                allowCloudNetwork = false,
                allowSurroundingContext = false,
                allowCustomVocabulary = false,
                blockReason = SpeechTranslationBlockReason.NON_INTERACTIVE_EDITOR
            )
        }

        val srcBase = normalizeLang(input.sourceLanguage)
        val tgtBase = normalizeLang(input.targetLanguage)
        val contextBlocked = !input.languageToolsAllowed || input.isSensitiveContextField
        val allowContext = !contextBlocked && input.allowSurroundingContext
        val allowVocab = !contextBlocked

        if (srcBase.isNotEmpty() && srcBase == tgtBase) {
            return SpeechTranslationRoutePlan(
                route = SpeechTranslationRoute.PASSTHROUGH_SAME_LANGUAGE,
                isLocal = true,
                allowCloudNetwork = false,
                allowSurroundingContext = allowContext,
                allowCustomVocabulary = allowVocab
            )
        }

        val isOfflineOnly = input.processingMode == VoiceProcessingMode.OFFLINE_ONLY ||
            input.sttPipelineMode == SttPipelineMode.LOCAL_ONLY
        val isCloudCandidate = CloudProviderPolicy.isCloudProvider(input.cloudProvider)
        val consent = if (isCloudCandidate) {
            CloudProviderPolicy.consentOrNull(input.consentedCloudProviders, input.cloudProvider)
        } else {
            null
        }
        val cloudBlockReason: SpeechTranslationBlockReason? = when {
            isOfflineOnly -> SpeechTranslationBlockReason.OFFLINE_ONLY
            !input.languageToolsAllowed -> SpeechTranslationBlockReason.NO_PERSONALIZED_LEARNING
            input.isSensitiveContextField -> SpeechTranslationBlockReason.SENSITIVE_FIELD
            !isCloudCandidate -> SpeechTranslationBlockReason.NO_LOCAL_ENGINE
            consent == null -> SpeechTranslationBlockReason.MISSING_CLOUD_CONSENT
            !input.hasCloudApiKey -> SpeechTranslationBlockReason.MISSING_API_KEY
            !input.hasValidatedNetwork -> SpeechTranslationBlockReason.NO_NETWORK
            else -> null
        }
        val cloudAllowed = cloudBlockReason == null && consent != null

        val localRoutes = mutableListOf<SpeechTranslationRoute>()
        val hasAnyLocalAsr = input.hasInstalledAnyLocalAsr || input.hasInstalledWhisperModel

        if (input.mlKitGenAiSpeechTranslationAvailable) {
            localRoutes += SpeechTranslationRoute.LOCAL_MLKIT_GENAI_SPEECH_TRANSLATION
        }
        if (tgtBase == "en" && input.hasInstalledWhisperModel) {
            localRoutes += SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH
        }
        if (hasAnyLocalAsr && input.geminiNanoAvailable && !input.geminiNanoCoolingDown) {
            localRoutes += SpeechTranslationRoute.LOCAL_ASR_PLUS_GEMINI_NANO
        }
        if (hasAnyLocalAsr && input.hasInstalledLocalLlm) {
            localRoutes += SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM
        }

        if (localRoutes.isNotEmpty()) {
            val primary = localRoutes.first()
            val fallbacks = localRoutes.drop(1).toMutableList()
            if (cloudAllowed) {
                fallbacks += SpeechTranslationRoute.CLOUD_CONSENTED_TRANSLATION
            }
            return SpeechTranslationRoutePlan(
                route = primary,
                isLocal = true,
                allowCloudNetwork = cloudAllowed,
                allowSurroundingContext = allowContext,
                allowCustomVocabulary = allowVocab,
                cloudProvider = if (cloudAllowed) input.cloudProvider else null,
                cloudConsent = if (cloudAllowed) consent else null,
                fallbackRoutes = fallbacks
            )
        }

        if (cloudAllowed) {
            return SpeechTranslationRoutePlan(
                route = SpeechTranslationRoute.CLOUD_CONSENTED_TRANSLATION,
                isLocal = false,
                allowCloudNetwork = true,
                allowSurroundingContext = allowContext,
                allowCustomVocabulary = allowVocab,
                cloudProvider = input.cloudProvider,
                cloudConsent = consent
            )
        }

        return SpeechTranslationRoutePlan(
            route = SpeechTranslationRoute.UNAVAILABLE,
            isLocal = true,
            allowCloudNetwork = false,
            allowSurroundingContext = allowContext,
            allowCustomVocabulary = allowVocab,
            blockReason = cloudBlockReason ?: SpeechTranslationBlockReason.NO_LOCAL_ENGINE
        )
    }

    /**
     * Executes the resolved [plan] with strict privacy and consent gating.
     * Cloud callbacks are never invoked when [SpeechTranslationRoutePlan.allowCloudNetwork] is false
     * or [SpeechTranslationRoutePlan.cloudConsent] is missing.
     */
    suspend fun execute(
        plan: SpeechTranslationRoutePlan,
        onPassthrough: suspend () -> Result<String> = { Result.success("") },
        onMlKitGenAi: (suspend () -> Result<String>)? = null,
        onWhisperDirectEnglish: (suspend () -> Result<String>)? = null,
        onGeminiNano: (suspend () -> Result<String>)? = null,
        onLocalLlm: (suspend () -> Result<String>)? = null,
        onCloud: (suspend (AiProviderType, CloudConsent) -> Result<String>)? = null
    ): Result<SpeechTranslationExecutionResult> {
        if (plan.route == SpeechTranslationRoute.REFUSED_PRIVACY ||
            plan.route == SpeechTranslationRoute.UNAVAILABLE
        ) {
            return Result.failure(
                SpeechTranslationUnavailableException(
                    plan = plan,
                    message = "Speech translation blocked (${plan.route.name}: ${plan.blockReason?.name ?: "UNKNOWN"})"
                )
            )
        }

        if (plan.route == SpeechTranslationRoute.PASSTHROUGH_SAME_LANGUAGE) {
            return runCatchingCancellable {
                val text = onPassthrough().getOrThrow()
                SpeechTranslationExecutionResult(
                    translatedText = text,
                    usedRoute = SpeechTranslationRoute.PASSTHROUGH_SAME_LANGUAGE,
                    isLocal = true
                )
            }
        }

        val candidates = listOf(plan.route) + plan.fallbackRoutes
        var lastError: Throwable? = null
        for ((index, candidate) in candidates.withIndex()) {
            val result: Result<String>? = when (candidate) {
                SpeechTranslationRoute.LOCAL_MLKIT_GENAI_SPEECH_TRANSLATION -> onMlKitGenAi?.invoke()
                SpeechTranslationRoute.LOCAL_WHISPER_DIRECT_ENGLISH -> onWhisperDirectEnglish?.invoke()
                SpeechTranslationRoute.LOCAL_ASR_PLUS_GEMINI_NANO -> onGeminiNano?.invoke()
                SpeechTranslationRoute.LOCAL_ASR_PLUS_LOCAL_LLM -> onLocalLlm?.invoke()
                SpeechTranslationRoute.CLOUD_CONSENTED_TRANSLATION -> {
                    val provider = plan.cloudProvider
                    val consent = plan.cloudConsent
                    if (plan.allowCloudNetwork &&
                        provider != null &&
                        consent != null &&
                        CloudProviderPolicy.isConsentValid(consent, provider)
                    ) {
                        onCloud?.invoke(provider, consent)
                    } else {
                        null
                    }
                }
                SpeechTranslationRoute.REFUSED_PRIVACY,
                SpeechTranslationRoute.PASSTHROUGH_SAME_LANGUAGE,
                SpeechTranslationRoute.UNAVAILABLE -> null
            }
            if (result == null) continue
            val value = result.getOrNull()
            if (result.isSuccess && value != null) {
                return Result.success(
                    SpeechTranslationExecutionResult(
                        translatedText = value,
                        usedRoute = candidate,
                        isLocal = candidate != SpeechTranslationRoute.CLOUD_CONSENTED_TRANSLATION,
                        usedCloudProvider = if (candidate == SpeechTranslationRoute.CLOUD_CONSENTED_TRANSLATION) plan.cloudProvider else null,
                        fallbackUsed = index > 0
                    )
                )
            }
            lastError = result.exceptionOrNull()
        }

        return Result.failure(
            lastError ?: SpeechTranslationUnavailableException(
                plan = plan,
                message = "No speech translation route succeeded (${plan.route.name})"
            )
        )
    }
}

private val VOICE_WORD_REGEX = Regex("""[\p{L}]{2,}""")

internal data class DirectAudioSessionContext(
    val editorGeneration: Long,
    val capturedSelection: String,
    val cloudContextAllowed: Boolean
)

internal sealed interface DirectAudioEditPlan {
    data class Insert(val text: String, val rawTranscript: String) : DirectAudioEditPlan
    data class ReplaceSelection(val originalSelection: String, val replacement: String) : DirectAudioEditPlan
    data class EditBeforeCursor(val originalSuffix: String, val replacementSuffix: String, val target: String, val replacement: String) : DirectAudioEditPlan
    data class Reject(val messageKey: RejectReason) : DirectAudioEditPlan

    enum class RejectReason {
        STALE_TARGET,
        SELECTION_MISMATCH,
        BEFORE_CURSOR_NOT_FOUND
    }
}

internal fun resolveDirectAudioEditPlan(
    direct: com.tapwing.keyboard.stt.DirectTranscription,
    sessionCtx: DirectAudioSessionContext?,
    currentGeneration: Long,
    currentBeforeCursor: String,
    currentSelection: String
): DirectAudioEditPlan {
    if (sessionCtx != null && currentGeneration != sessionCtx.editorGeneration) {
        return DirectAudioEditPlan.Reject(DirectAudioEditPlan.RejectReason.STALE_TARGET)
    }
    return when (direct.action) {
        SttAction.INSERT -> DirectAudioEditPlan.Insert(
            text = direct.text.trim(),
            rawTranscript = direct.rawTranscript
        )
        SttAction.REPLACE_SELECTION -> {
            val captured = sessionCtx?.capturedSelection.orEmpty()
            val expectedTarget = direct.target.trim()
            if (captured.isEmpty() || currentSelection != captured) {
                return DirectAudioEditPlan.Reject(DirectAudioEditPlan.RejectReason.SELECTION_MISMATCH)
            }
            if (expectedTarget.isNotEmpty() && expectedTarget != currentSelection) {
                return DirectAudioEditPlan.Reject(DirectAudioEditPlan.RejectReason.SELECTION_MISMATCH)
            }
            DirectAudioEditPlan.ReplaceSelection(
                originalSelection = currentSelection,
                replacement = direct.text
            )
        }
        SttAction.EDIT_BEFORE_CURSOR -> {
            val targetText = direct.target.trim()
            if (targetText.isEmpty() || currentSelection.isNotEmpty()) {
                return DirectAudioEditPlan.Reject(DirectAudioEditPlan.RejectReason.BEFORE_CURSOR_NOT_FOUND)
            }
            val idx = currentBeforeCursor.lastIndexOf(targetText)
            if (idx < 0) {
                return DirectAudioEditPlan.Reject(DirectAudioEditPlan.RejectReason.BEFORE_CURSOR_NOT_FOUND)
            }
            val originalSuffix = currentBeforeCursor.substring(idx)
            val replacementSuffix = direct.text + currentBeforeCursor.substring(idx + targetText.length)
            DirectAudioEditPlan.EditBeforeCursor(
                originalSuffix = originalSuffix,
                replacementSuffix = replacementSuffix,
                target = targetText,
                replacement = direct.text
            )
        }
    }
}

/**
 * Tracks an in-flight push-to-talk hold gesture so release finishes the session
 * exactly once and only when the hold actually started dictation (not onboarding or a blocked editor).
 */
internal class VoiceHoldGestureTracker {
    var active: Boolean = false
        private set

    fun onHoldStart(canStart: Boolean, started: Boolean): Boolean {
        val engaged = canStart && started
        active = engaged
        return engaged
    }

    fun consumeRelease(isListening: Boolean): Boolean {
        if (!active) return false
        active = false
        return isListening
    }

    fun cancel() {
        active = false
    }
}

enum class VoiceCommitDiffReason {
    EDIT_BOUNDARY,
    MANUAL_EDIT,
    EDITOR_CHANGE,
    NEW_VOICE_COMMIT,
    CURSOR_JUMP,
    EXPLICIT_FLUSH
}

internal data class VoiceCommitSnapshot(
    val committedText: String,
    val editorGeneration: Long,
    val anchorStartOffset: Int?,
    val anchorEndOffset: Int?
)

data class VoiceCommitDiffEvent(
    val committedText: String,
    val editedText: String,
    val reason: VoiceCommitDiffReason,
    val editorGeneration: Long
)

/**
 * Pure-JVM, strictly in-memory snapshot and diff-trigger tracker for post-dictation
 * manual edits (Issue #318). Never persists raw dictated text to disk and never
 * makes network calls. Any privacy gate violation clears the snapshot immediately.
 */
internal class VoiceCommitDiffTracker {
    private var snapshot: VoiceCommitSnapshot? = null
    private var lastObservedEditedText: String? = null
    private var dirty: Boolean = false

    fun currentSnapshot(): VoiceCommitSnapshot? = snapshot

    fun hasSnapshot(): Boolean = snapshot != null

    fun isDirty(): Boolean = dirty

    fun clear() {
        snapshot = null
        lastObservedEditedText = null
        dirty = false
    }

    fun capture(
        committedText: String,
        editorGeneration: Long,
        anchorStartOffset: Int?,
        anchorEndOffset: Int?,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ): Boolean {
        if (!VoiceCoordinatorCore.shouldLearnFromEditedBlock(
                committed = committedText,
                learningEnabled = learningEnabled,
                incognitoMode = incognitoMode,
                privateEditor = privateEditor,
                languageToolsAllowed = languageToolsAllowed
            )
        ) {
            clear()
            return false
        }
        val clean = committedText.trim()
        if (clean.isEmpty()) {
            clear()
            return false
        }
        snapshot = VoiceCommitSnapshot(
            committedText = clean,
            editorGeneration = editorGeneration,
            anchorStartOffset = anchorStartOffset,
            anchorEndOffset = anchorEndOffset
        )
        lastObservedEditedText = null
        dirty = false
        return true
    }

    fun enforcePrivacyAndGeneration(
        editorGeneration: Long,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ): Boolean {
        val current = snapshot ?: return false
        if (!learningEnabled || incognitoMode || privateEditor || !languageToolsAllowed ||
            current.editorGeneration != editorGeneration
        ) {
            clear()
            return false
        }
        return true
    }

    fun updateCommittedText(
        expectedOriginal: String,
        updatedText: String,
        editorGeneration: Long,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ) {
        if (!enforcePrivacyAndGeneration(
                editorGeneration,
                learningEnabled,
                incognitoMode,
                privateEditor,
                languageToolsAllowed
            )
        ) {
            return
        }
        val current = snapshot ?: return
        if (current.committedText != expectedOriginal.trim()) return
        val cleanUpdated = updatedText.trim()
        if (cleanUpdated.isEmpty()) {
            clear()
            return
        }
        val newEnd = current.anchorStartOffset?.let { it + cleanUpdated.length }
        snapshot = current.copy(
            committedText = cleanUpdated,
            anchorEndOffset = newEnd ?: current.anchorEndOffset
        )
        lastObservedEditedText = null
        dirty = false
    }

    fun markManualEdit(
        observedText: String?,
        editorGeneration: Long,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ): Boolean {
        if (!enforcePrivacyAndGeneration(
                editorGeneration,
                learningEnabled,
                incognitoMode,
                privateEditor,
                languageToolsAllowed
            )
        ) {
            return false
        }
        dirty = true
        if (!observedText.isNullOrBlank()) {
            lastObservedEditedText = observedText.trim()
        }
        return true
    }

    fun observeEditedText(
        observedText: String?,
        editorGeneration: Long,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ) {
        if (!enforcePrivacyAndGeneration(
                editorGeneration,
                learningEnabled,
                incognitoMode,
                privateEditor,
                languageToolsAllowed
            )
        ) {
            return
        }
        if (dirty && !observedText.isNullOrBlank()) {
            lastObservedEditedText = observedText.trim()
        }
    }

    fun onSelectionChanged(
        newSelStart: Int,
        newSelEnd: Int,
        editorGeneration: Long,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ): VoiceCommitDiffEvent? {
        if (!enforcePrivacyAndGeneration(
                editorGeneration,
                learningEnabled,
                incognitoMode,
                privateEditor,
                languageToolsAllowed
            )
        ) {
            return null
        }
        val current = snapshot ?: return null
        if (!isCursorOutsideSnapshot(current, newSelStart, newSelEnd)) {
            return null
        }
        return flushObserved(
            reason = VoiceCommitDiffReason.CURSOR_JUMP,
            learningEnabled = learningEnabled,
            incognitoMode = incognitoMode,
            privateEditor = privateEditor,
            languageToolsAllowed = languageToolsAllowed
        )
    }

    fun flushObserved(
        reason: VoiceCommitDiffReason,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ): VoiceCommitDiffEvent? {
        val current = snapshot
        val observed = lastObservedEditedText
        val wasDirty = dirty
        clear()
        if (current == null || !wasDirty || observed.isNullOrBlank()) return null
        if (!learningEnabled || incognitoMode || privateEditor || !languageToolsAllowed) return null
        val trimmedCommitted = current.committedText.trim()
        val trimmedObserved = observed.trim()
        if (trimmedObserved.isEmpty() ||
            trimmedObserved == trimmedCommitted ||
            trimmedObserved.endsWith(trimmedCommitted)
        ) {
            return null
        }
        return VoiceCommitDiffEvent(
            committedText = trimmedCommitted,
            editedText = trimmedObserved,
            reason = reason,
            editorGeneration = current.editorGeneration
        )
    }

    fun triggerDiffIfChanged(
        editedText: String,
        reason: VoiceCommitDiffReason,
        editorGeneration: Long,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean,
        requireDirty: Boolean = false,
        clearAfterEmit: Boolean = true
    ): VoiceCommitDiffEvent? {
        if (!enforcePrivacyAndGeneration(
                editorGeneration,
                learningEnabled,
                incognitoMode,
                privateEditor,
                languageToolsAllowed
            )
        ) {
            return null
        }
        val current = snapshot ?: return null
        if (requireDirty && !dirty) {
            return null
        }
        val trimmedCommitted = current.committedText.trim()
        val candidate = editedText.trim().ifEmpty { lastObservedEditedText.orEmpty().trim() }
        if (clearAfterEmit) {
            clear()
        }
        if (candidate.isEmpty() ||
            candidate == trimmedCommitted ||
            candidate.endsWith(trimmedCommitted)
        ) {
            return null
        }
        return VoiceCommitDiffEvent(
            committedText = trimmedCommitted,
            editedText = candidate,
            reason = reason,
            editorGeneration = current.editorGeneration
        )
    }

    companion object {
        internal fun isCursorOutsideSnapshot(
            snapshot: VoiceCommitSnapshot,
            selStart: Int,
            selEnd: Int
        ): Boolean {
            val start = snapshot.anchorStartOffset ?: return false
            val end = snapshot.anchorEndOffset ?: return false
            if (selStart < 0 || selEnd < 0) return false
            val minAllowed = (start - 2).coerceAtLeast(0)
            val slack = maxOf(16, snapshot.committedText.length / 2)
            val maxAllowed = end + slack
            return selStart < minAllowed || selEnd < minAllowed || selStart > maxAllowed || selEnd > maxAllowed
        }

        internal fun extractEditedBlockCandidate(
            snapshot: VoiceCommitSnapshot,
            beforeCursor: String,
            afterCursor: String,
            currentSelStart: Int?
        ): String {
            if (afterCursor.isEmpty()) return beforeCursor
            val combined = beforeCursor + afterCursor
            if (combined.isBlank()) return ""
            val anchorStart = snapshot.anchorStartOffset
            if (anchorStart == null || currentSelStart == null) {
                return combined
            }
            val fieldStartOfBefore = currentSelStart - beforeCursor.length
            val blockStart = (anchorStart - fieldStartOfBefore).coerceIn(0, combined.length)
            val committedTokenCount = snapshot.committedText.trim()
                .split(Regex("""\s+"""))
                .count { it.isNotEmpty() }
            if (committedTokenCount <= 0) return combined.substring(blockStart)
            val tail = combined.substring(blockStart)
            val tokens = tail.trimStart().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            return if (tokens.size > committedTokenCount) {
                tokens.take(committedTokenCount).joinToString(" ")
            } else {
                tail
            }
        }
    }
}

/**
 * Pure-JVM policy/decision helpers for [VoiceSessionCoordinator] so routing,
 * privacy gates, labels, and text boundary logic can be unit-tested without Android.
 */
internal object VoiceCoordinatorCore {
    enum class MicAction { FINISH_AND_COMMIT, OPEN_ONBOARDING, START_LISTENING, BLOCKED }
    enum class MultilingualRestartKind { NONE, FINISH_THEN_RESTART, CANCEL_THEN_RESTART }

    fun shouldUpdateLiveComposingText(
        hasConnection: Boolean,
        inputViewActive: Boolean,
        privateEditor: Boolean,
        incognitoMode: Boolean,
        interactiveTypingAllowed: Boolean,
        isSensitiveContextField: Boolean
    ): Boolean = hasConnection &&
        inputViewActive &&
        !privateEditor &&
        !incognitoMode &&
        interactiveTypingAllowed &&
        !isSensitiveContextField

    fun resolveMicClickAction(
        isListening: Boolean,
        isProcessing: Boolean,
        voiceOnboardingSeen: Boolean,
        voiceMode: VoiceDictationMode
    ): MicAction = when {
        isListening || isProcessing -> MicAction.FINISH_AND_COMMIT
        !voiceOnboardingSeen && voiceMode == VoiceDictationMode.NATURAL_CLEANUP -> MicAction.OPEN_ONBOARDING
        else -> MicAction.START_LISTENING
    }

    fun resolveMicHoldStartAction(
        isListening: Boolean,
        isProcessing: Boolean,
        voiceOnboardingSeen: Boolean,
        voiceMode: VoiceDictationMode
    ): MicAction = when {
        isListening || isProcessing -> MicAction.BLOCKED
        !voiceOnboardingSeen && voiceMode == VoiceDictationMode.NATURAL_CLEANUP -> MicAction.OPEN_ONBOARDING
        else -> MicAction.START_LISTENING
    }

    fun resolveMultilingualLanguages(prefs: TapwingPrefs): Pair<List<String>, String?> {
        if (!prefs.voiceMultilingualCodeSwitching) return emptyList<String>() to null
        val primarySpec = KeyboardLocales.specFor(prefs.activeLocale)
        val primaryBase = primarySpec.baseLanguage
        val tags = mutableListOf(primarySpec.bcp47Tag)
        val shortCodes = mutableListOf(primaryBase.uppercase())
        prefs.enabledLocales
            .map { KeyboardLocales.specFor(it) }
            .firstOrNull { it.baseLanguage != primaryBase }
            ?.let { sec ->
                tags += sec.bcp47Tag
                shortCodes += sec.baseLanguage.uppercase()
            }
        if (tags.size < 2) {
            val sec = KeyboardLocales.specFor(if (primaryBase == "en") "de" else "en")
            tags += sec.bcp47Tag
            shortCodes += sec.baseLanguage.uppercase()
        }
        return tags to shortCodes.distinct().take(2).joinToString("+")
    }

    fun resolveMultilingualToggleRestart(
        isListening: Boolean,
        partialText: String
    ): Pair<MultilingualRestartKind, Long> = when {
        !isListening -> MultilingualRestartKind.NONE to 0L
        partialText.trim().isNotEmpty() -> MultilingualRestartKind.FINISH_THEN_RESTART to 260L
        else -> MultilingualRestartKind.CANCEL_THEN_RESTART to 90L
    }

    fun canRunQuickPolish(
        privateEditor: Boolean,
        languageToolsAllowed: Boolean,
        aiWritingToolsEnabled: Boolean
    ): Boolean = !privateEditor && languageToolsAllowed && aiWritingToolsEnabled

    fun canStartVoice(privateEditor: Boolean, interactiveTypingAllowed: Boolean): Boolean =
        !privateEditor && interactiveTypingAllowed

    fun sanitizePrefsForPrivacy(
        prefs: TapwingPrefs,
        privateEditor: Boolean,
        includeCleanup: Boolean
    ): TapwingPrefs {
        val ai = WritingToolsCoordinator.sanitizeProviderForPrivacy(prefs.aiProvider, prefs, privateEditor)
        val aiFb = WritingToolsCoordinator.sanitizeProviderForPrivacy(prefs.aiFallbackProvider, prefs, privateEditor)
        if (!includeCleanup) return prefs.copy(aiProvider = ai, aiFallbackProvider = aiFb)
        return prefs.copy(
            aiProvider = ai,
            aiFallbackProvider = aiFb,
            cleanupProvider = WritingToolsCoordinator.sanitizeProviderForPrivacy(prefs.cleanupProvider, prefs, privateEditor),
            cleanupFallbackProvider = WritingToolsCoordinator.sanitizeProviderForPrivacy(prefs.cleanupFallbackProvider, prefs, privateEditor)
        )
    }

    fun resolveProviderBadge(provider: AiProviderType): String? =
        CloudProviderPolicy.badgeLabelFor(provider).takeIf { CloudProviderPolicy.isCloudProvider(provider) }

    fun resolveQuickPolishLabel(action: WritingAction, de: Boolean): String = when (action) {
        WritingAction.BULLET_LIST -> if (de) "Erstelle Stichpunkte …" else "Formatting bullets…"
        WritingAction.CONCISE -> if (de) "Kürze Text …" else "Shortening…"
        WritingAction.PROFESSIONAL -> if (de) "Formuliere formell …" else "Polishing tone…"
        else -> if (de) "Überarbeite Text …" else "Rewriting…"
    }

    fun resolveEffectiveProcessingMode(
        sttMode: SttPipelineMode,
        processingMode: VoiceProcessingMode
    ): VoiceProcessingMode =
        if (sttMode == SttPipelineMode.LOCAL_ONLY) VoiceProcessingMode.OFFLINE_ONLY else processingMode

    fun resolveCustomAudioUrl(providerType: AiProviderType, aiCustomEndpoint: String): String {
        if (providerType != AiProviderType.OPENAI_COMPATIBLE) return ""
        val endpoint = aiCustomEndpoint.trim().trimEnd('/')
        return when {
            endpoint.isEmpty() -> ""
            endpoint.endsWith("/chat/completions") ->
                endpoint.removeSuffix("/chat/completions") + "/audio/transcriptions"
            endpoint.endsWith("/audio/transcriptions") -> endpoint
            else -> "$endpoint/audio/transcriptions"
        }
    }

    fun resolveCloudUploadTarget(
        sessionPlan: VoiceSessionPlan
    ): Triple<AiProviderType, String, Boolean>? {
        if (!sessionPlan.privacyPolicy.cloudAudioAllowed) return null
        val prov = sessionPlan.preferredCloudAudioProvider ?: return null
        return Triple(prov, sessionPlan.preferredCloudAudioModel.orEmpty(), sessionPlan.directAudioEnabled)
    }

    fun resolveAllowLiveInit(
        sessionPlan: VoiceSessionPlan,
        sttMode: SttPipelineMode
    ): Boolean = sessionPlan.previewEngine == com.tapwing.keyboard.voice.VoicePreviewEngine.GEMINI_LIVE_STREAM &&
        sessionPlan.privacyPolicy.cloudAudioAllowed &&
        sttMode == SttPipelineMode.TURBO_FREE_CASCADE

    fun resolveCloudPreWarmProvider(
        sessionPlan: VoiceSessionPlan,
        effectivePrimaryCloudProvider: AiProviderType,
        hasCloud: Boolean,
        hasFallbackCloud: Boolean,
        dictationFallbackProvider: AiProviderType
    ): AiProviderType? = when {
        hasCloud -> sessionPlan.preferredCloudAudioProvider ?: effectivePrimaryCloudProvider
        hasFallbackCloud -> dictationFallbackProvider
        else -> null
    }

    fun resolveSelectedAudioLlmId(
        sessionPlan: VoiceSessionPlan
    ): String? = sessionPlan.preferredAudioLlmModelId

    fun shouldWarmGeminiNano(
        tier: VoiceEngineTierPreference,
        privateEditor: Boolean,
        incognitoMode: Boolean,
        isPowerSaveMode: Boolean
    ): Boolean = (tier == VoiceEngineTierPreference.GEMINI_NANO || tier == VoiceEngineTierPreference.AUTO) &&
        !privateEditor && !incognitoMode && !isPowerSaveMode

    fun resolveStartCloudBadge(
        sessionPlan: VoiceSessionPlan,
        hasLive: Boolean
    ): String? = when {
        sessionPlan.privacyPolicy.cloudAudioAllowed &&
            sessionPlan.previewEngine == com.tapwing.keyboard.voice.VoicePreviewEngine.GEMINI_LIVE_STREAM &&
            hasLive ->
            CloudProviderPolicy.badgeLabelFor(AiProviderType.GEMINI_API, isLive = true)
        sessionPlan.privacyPolicy.cloudAudioAllowed &&
            (sessionPlan.finalEngine == com.tapwing.keyboard.voice.VoiceFinalEngine.CLOUD_GEMINI_TRANSCRIBE ||
                sessionPlan.finalEngine == com.tapwing.keyboard.voice.VoiceFinalEngine.CLOUD_STT_HTTP) ->
            sessionPlan.preferredCloudAudioProvider?.let { CloudProviderPolicy.badgeLabelFor(it) }
        else -> null
    }

    fun resolveOfflineOnlyFlag(
        incognitoMode: Boolean,
        processingMode: VoiceProcessingMode,
        sttMode: SttPipelineMode
    ): Boolean = incognitoMode ||
        processingMode == VoiceProcessingMode.OFFLINE_ONLY ||
        sttMode == SttPipelineMode.LOCAL_ONLY

    fun resolveAllowRetryArtifact(
        privateEditor: Boolean,
        incognitoMode: Boolean,
        isSensitiveContextField: Boolean
    ): Boolean = !privateEditor && !incognitoMode && !isSensitiveContextField

    fun resolveCloudCursorSelection(cloudCursorContextAllowed: Boolean, capturedSelection: String): String =
        if (cloudCursorContextAllowed) {
            capturedSelection.take(com.tapwing.keyboard.stt.DirectAudioProtocol.MAX_SELECTION_CHARS)
        } else ""

    fun resolveRecoverableDraftAllowed(
        plan: VoiceSessionPlan?,
        privateEditor: Boolean,
        incognitoMode: Boolean
    ): Boolean = plan?.privacyPolicy?.recoverableDraftAllowed ?: (!privateEditor && !incognitoMode)

    fun resolveTwoPassCleanupPrefs(
        baseProcessingPrefs: TapwingPrefs,
        plan: VoiceSessionPlan?,
        hasInstalledLocalLlm: Boolean
    ): TapwingPrefs {
        if (plan == null) return baseProcessingPrefs
        val llmOrRules = if (hasInstalledLocalLlm) AiProviderType.LOCAL_LLM else AiProviderType.LOCAL_RULES
        return when (plan.cleanupEngine) {
            VoiceCleanupEngine.NONE_VERBATIM,
            VoiceCleanupEngine.LOCAL_RULES_ONLY -> baseProcessingPrefs.copy(
                voiceAiPolish = false,
                cleanupProvider = AiProviderType.LOCAL_RULES,
                cleanupFallbackProvider = AiProviderType.LOCAL_RULES
            )
            VoiceCleanupEngine.GEMINI_NANO -> baseProcessingPrefs.copy(
                voiceAiPolish = true,
                cleanupProvider = AiProviderType.GEMINI_NANO,
                cleanupFallbackProvider = llmOrRules
            )
            VoiceCleanupEngine.LOCAL_LLM -> baseProcessingPrefs.copy(
                voiceAiPolish = true,
                cleanupProvider = AiProviderType.LOCAL_LLM,
                cleanupFallbackProvider = AiProviderType.LOCAL_RULES
            )
            VoiceCleanupEngine.CLOUD_LLM -> baseProcessingPrefs.copy(
                voiceAiPolish = true,
                cleanupProvider = plan.preferredCloudCleanupProvider ?: baseProcessingPrefs.cleanupProvider,
                cleanupModel = plan.preferredCloudCleanupModel ?: baseProcessingPrefs.cleanupModel,
                cleanupFallbackProvider = llmOrRules
            )
        }
    }

    fun resolveSendActionAllowed(
        before: String,
        after: String,
        selected: String,
        suppressAutoFormatting: Boolean
    ): Boolean = (before.isNotBlank() || after.isNotBlank() || selected.isNotBlank()) && !suppressAutoFormatting

    fun resolveAppendEmojiPrefix(beforeFull: String): String =
        if (beforeFull.isNotEmpty() && !beforeFull.last().isWhitespace()) " " else ""

    fun shouldRunAiCleanup(
        processingPrefs: TapwingPrefs,
        alreadyFormatted: Boolean,
        voiceMode: VoiceDictationMode,
        raw: String,
        ruleCleaned: String
    ): Boolean {
        val noAiCleanup = processingPrefs.cleanupProvider == AiProviderType.LOCAL_RULES &&
            processingPrefs.cleanupFallbackProvider == AiProviderType.LOCAL_RULES
        val needsConciseAi = voiceMode == VoiceDictationMode.CONCISE && !noAiCleanup
        return processingPrefs.voiceAiPolish &&
            !noAiCleanup &&
            (!alreadyFormatted || voiceMode == VoiceDictationMode.CONCISE) &&
            (needsConciseAi || !WritingToolsEngine.shouldSkipCloudPolish(raw, ruleCleaned, processingPrefs.dialectProfile, voiceMode))
    }

    fun resolveCleanupProcessingLabel(isLocalLlm: Boolean, de: Boolean): String = when {
        isLocalLlm && de -> "Lokale KI bereinigt …"
        isLocalLlm -> "Local AI polishing…"
        de -> "Glätte Text …"
        else -> "Polishing text…"
    }

    fun isExactSelectionTarget(
        selected: String,
        beforeLength: Int,
        afterLength: Int,
        targetText: String,
        expectedSelection: String
    ): Boolean = selected.isNotEmpty() && beforeLength == 0 && afterLength == 0 && targetText == expectedSelection

    fun resolveDirectAudioSelectionErrorMessage(de: Boolean): String =
        if (de) "Auswahl wurde geändert – Änderung abgebrochen."
        else "Selection changed — edit cancelled."

    fun resolveDirectAudioRejectMessage(reason: DirectAudioEditPlan.RejectReason, de: Boolean): String = when (reason) {
        DirectAudioEditPlan.RejectReason.STALE_TARGET ->
            if (de) "Textfeld gewechselt – Änderung abgebrochen." else "Text field changed — edit cancelled."
        DirectAudioEditPlan.RejectReason.SELECTION_MISMATCH -> resolveDirectAudioSelectionErrorMessage(de)
        DirectAudioEditPlan.RejectReason.BEFORE_CURSOR_NOT_FOUND ->
            if (de) "Textstelle vor dem Cursor nicht gefunden." else "Target passage before the cursor not found."
    }

    fun formatVoiceUndoLabel(
        summary: String,
        de: Boolean,
        fallbackDe: String,
        fallbackEn: String
    ): String = summary.takeIf { it.isNotBlank() }
        ?.let { if (de) "$it · Rückgängig" else "$it · Undo" }
        ?: if (de) fallbackDe else fallbackEn

    fun resolveVoiceNotFoundMessage(target: String, de: Boolean): String =
        if (de) "„$target“ nicht im Text gefunden." else "\"$target\" not found in text."

    fun shouldUseVoiceAiRewrite(hasRestyle: Boolean, processingPrefs: TapwingPrefs): Boolean =
        hasRestyle && !(processingPrefs.aiProvider == AiProviderType.LOCAL_RULES &&
            processingPrefs.aiFallbackProvider == AiProviderType.LOCAL_RULES)

    fun shouldLearnFromEditedBlock(
        committed: String,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean
    ): Boolean = committed.isNotBlank() && learningEnabled && !incognitoMode && !privateEditor && languageToolsAllowed

    /**
     * Pure-JVM handler linking [VoiceCommitDiffEvent] (Issue #318) through
     * [com.tapwing.keyboard.stt.AutoDiffLearner] into [AdaptiveDictionaryStore.recordVoiceCorrection]
     * (Issue #319). Strictly fail-closed when privacy gates forbid learning or when the event
     * comes from a stale editor generation.
     */
    fun learnFromVoiceCommitDiff(
        event: VoiceCommitDiffEvent,
        dictionaryStore: AdaptiveDictionaryStore,
        learningEnabled: Boolean,
        incognitoMode: Boolean,
        privateEditor: Boolean,
        languageToolsAllowed: Boolean,
        currentEditorGeneration: Long
    ): Int {
        if (!shouldLearnFromEditedBlock(
                committed = event.committedText,
                learningEnabled = learningEnabled,
                incognitoMode = incognitoMode,
                privateEditor = privateEditor,
                languageToolsAllowed = languageToolsAllowed
            )
        ) {
            return 0
        }
        if (event.reason != VoiceCommitDiffReason.EDITOR_CHANGE &&
            event.editorGeneration != currentEditorGeneration
        ) {
            return 0
        }
        val corrections = com.tapwing.keyboard.stt.AutoDiffLearner.correctionsFromEditedBlock(
            committedBlock = event.committedText,
            currentBeforeCursor = event.editedText
        )
        if (corrections.isEmpty()) return 0
        corrections.forEach { correction ->
            val previousWord = com.tapwing.keyboard.stt.AutoDiffLearner.precedingTokenForCorrection(
                committedText = event.committedText,
                editedText = event.editedText,
                correction = correction
            )
            dictionaryStore.recordVoiceCorrection(
                heardWord = correction.heardWord,
                correctedWord = correction.correctedWord,
                learningEnabled = learningEnabled,
                incognito = incognitoMode,
                previousWord = previousWord
            )
        }
        return corrections.size
    }

    fun resolveRawTranscriptToAttach(rawTranscript: String?, committedText: String): String? =
        rawTranscript?.trim()?.takeIf { it.isNotEmpty() && it != committedText }

    fun extractVoiceInsertedWords(committedText: String): Set<String> =
        VOICE_WORD_REGEX.findAll(committedText).map { it.value.lowercase() }.toSet()

    fun findPreviousSentenceDeleteText(before: String, selected: String): String? {
        if (selected.isNotEmpty() || before.isBlank()) return null
        val trimmedEnd = before.trimEnd()
        if (trimmedEnd.isEmpty()) return null
        var cutIdx = -1
        for (i in (trimmedEnd.length - 1).coerceAtLeast(0) downTo 0) {
            val ch = trimmedEnd[i]
            if (ch == '\n' || (ch in ".!?" && i < trimmedEnd.lastIndex && trimmedEnd[i + 1].isWhitespace())) {
                cutIdx = i + 1
                break
            }
        }
        return before.substring(if (cutIdx >= 0) cutIdx else 0).takeIf { it.isNotEmpty() }
    }
}

/**
 * Pure-JVM session tracker for detached (non-composing) dictation capture used by inline panels
 * such as `TranslatePanel`. Ensures partial and final transcripts never leak into the host editor,
 * are delivered at most once, and are dropped immediately on editor switch, privacy lock, or cancel.
 */
internal class DetachedDictationSession {
    data class Target(
        val editorGeneration: Long,
        val onTranscript: (String) -> Unit,
        val onError: (String?) -> Unit
    )

    @Volatile
    private var activeTarget: Target? = null

    val isActive: Boolean
        get() = activeTarget != null

    fun start(
        editorGeneration: Long,
        onTranscript: (String) -> Unit,
        onError: (String?) -> Unit
    ) {
        activeTarget = Target(
            editorGeneration = editorGeneration,
            onTranscript = onTranscript,
            onError = onError
        )
    }

    fun deliverPartial(
        partial: String,
        currentEditorGeneration: Long,
        privateEditor: Boolean,
        interactiveTypingAllowed: Boolean
    ): Boolean {
        val target = activeTarget ?: return false
        if (privateEditor || !interactiveTypingAllowed || target.editorGeneration != currentEditorGeneration) {
            activeTarget = null
            return false
        }
        val clean = partial.trim()
        if (clean.isNotEmpty()) {
            target.onTranscript(clean)
        }
        return true
    }

    fun consumeFinal(
        raw: String,
        currentEditorGeneration: Long,
        privateEditor: Boolean,
        interactiveTypingAllowed: Boolean
    ): Boolean {
        val target = activeTarget ?: return false
        activeTarget = null
        if (privateEditor || !interactiveTypingAllowed || target.editorGeneration != currentEditorGeneration) {
            return true // Consumed and dropped so it never leaks to the host editor.
        }
        val clean = raw.trim()
        if (clean.isNotEmpty()) {
            target.onTranscript(clean)
        }
        return true
    }

    fun consumeError(message: String?): Boolean {
        val target = activeTarget ?: return false
        activeTarget = null
        target.onError(message?.takeIf { it.isNotBlank() })
        return true
    }

    fun clear() {
        activeTarget = null
    }
}

/**
 * Coordinates voice dictation lifecycle, cloud/local provider setup, multilingual switching,
 * voice commands, and quick AI voice polish actions.
 */
internal class VoiceSessionCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val modelManager: LocalModelManager,
    private val secureKeyStorage: SecureKeyStorage,
    private val writingToolsEngine: WritingToolsEngine,
    private val dictionaryStoreProvider: () -> AdaptiveDictionaryStore,
    private val statsStoreProvider: () -> TypingStatsStore,
    private val prefsProvider: () -> TapwingPrefs,
    private val editorSnapshotProvider: () -> EditorSessionSnapshot,
    private val inputViewActiveProvider: () -> Boolean,
    private val connectionProvider: () -> InputConnection?,
    private val updatePref: ((TapwingPrefs) -> TapwingPrefs) -> Unit,
    private val onPanelChange: (KeyboardPanelMode) -> Unit,
    private val onCloudBadgeChange: (String?) -> Unit,
    private val onCommitTextWithUndo: (String, UndoReason, String) -> Boolean,
    private val onRecordEditorUndo: (String, String, UndoReason, String) -> Unit,
    private val onDeletePreviousWord: () -> Unit,
    private val onPerformUndo: () -> Boolean,
    private val onPerformEnter: (TextTarget) -> Unit,
    private val onRefreshContext: () -> Unit,
    private val onSavePendingVoiceDraft: (String?) -> Unit = {},
    private val onAttachRawTranscript: (String) -> Unit = {},
    private val onVoiceCommitDiff: (VoiceCommitDiffEvent) -> Unit = {},
    onTranscriptReady: (String, Boolean) -> Unit
) {
    private var streamingComposingActive: Boolean = false
    private var activeComposingText: String = ""
    private var activeSessionPlan: VoiceSessionPlan? = null
    private var activeSessionId: Long = 0L
    private var activeCustomVocabForSession: Set<String> = emptySet()
    private var activeDirectAudioContext: DirectAudioSessionContext? = null
    private val holdGestureTracker = VoiceHoldGestureTracker()

    val voiceController: TapwingVoiceController = TapwingVoiceController(
        context = context,
        modelManager = modelManager,
        onTranscriptReady = onTranscriptReady,
        onNeedAudioPermission = { PermissionBridgeActivity.requestRecordAudio(context) },
        onPartialTextChanged = { partial -> updateLiveComposingText(partial) },
        onDirectAudioReady = { direct -> handleDirectAudio(direct) }
    )

    var lastVoiceInsertedWords: Set<String> = emptySet()
        private set

    var lastDictatedBlockText: String = ""
        private set

    internal val voiceCommitDiffTracker = VoiceCommitDiffTracker()
    internal val detachedDictation = DetachedDictationSession()
    private var detachedErrorJob: Job? = null

    private var lastRawTranscriptForUndo: String = ""
    private var speechTranslationState: SpeechTranslationSessionState = SpeechTranslationSessionState()

    private var voicePrefs: TapwingPrefs? = null
    private var voiceTierChain: List<ResolvedVoiceTier> = listOf(ResolvedVoiceTier.LOCAL_BASIC)
    private var voiceEditJob: Job? = null
    private var voiceEditGeneration = 0
    @Volatile
    private var cachedNanoPromptAvailable: Boolean = false

    private fun updateLiveComposingText(partial: String) {
        val snapshot = editorSnapshotProvider()
        val prefs = prefsProvider()
        if (detachedDictation.isActive) {
            if (partial.isNotEmpty()) {
                detachedDictation.deliverPartial(
                    partial = partial,
                    currentEditorGeneration = snapshot.generation,
                    privateEditor = snapshot.privateEditor,
                    interactiveTypingAllowed = snapshot.interactiveTypingAllowed
                )
            }
            return
        }
        val ic = connectionProvider() ?: run {
            streamingComposingActive = false
            activeComposingText = ""
            return
        }
        if (partial.isEmpty()) {
            clearLiveComposingText()
            return
        }
        if (!VoiceCoordinatorCore.shouldUpdateLiveComposingText(
                hasConnection = true,
                inputViewActive = inputViewActiveProvider(),
                privateEditor = snapshot.privateEditor,
                incognitoMode = prefs.incognitoMode,
                interactiveTypingAllowed = snapshot.interactiveTypingAllowed,
                isSensitiveContextField = DictationContextPolicy.isSensitiveContextField(snapshot)
            )
        ) {
            return
        }
        runCatching {
            ic.setComposingText(partial, 1)
            streamingComposingActive = true
            activeComposingText = partial
        }
    }

    private fun clearLiveComposingText() {
        if (!streamingComposingActive) return
        streamingComposingActive = false
        activeComposingText = ""
        val ic = connectionProvider() ?: return
        runCatching {
            ic.setComposingText("", 1)
            ic.finishComposingText()
        }
    }

    fun clearLastInsertedWords() {
        lastVoiceInsertedWords = emptySet()
        lastDictatedBlockText = ""
        voiceCommitDiffTracker.clear()
    }

    fun handleMicClicked() {
        val vs = voiceController.state.value
        val prefs = prefsProvider()
        when (VoiceCoordinatorCore.resolveMicClickAction(vs.isListening, vs.isProcessing, prefs.voiceOnboardingSeen, prefs.voiceMode)) {
            VoiceCoordinatorCore.MicAction.FINISH_AND_COMMIT -> {
                holdGestureTracker.cancel()
                voiceController.finishAndCommit()
            }
            VoiceCoordinatorCore.MicAction.OPEN_ONBOARDING -> onPanelChange(KeyboardPanelMode.VOICE_ONBOARDING)
            VoiceCoordinatorCore.MicAction.START_LISTENING,
            VoiceCoordinatorCore.MicAction.BLOCKED -> {
                onPanelChange(KeyboardPanelMode.KEYS)
                startVoice(gesture = SttGesture.TAP)
            }
        }
    }

    fun handleMicHoldStart(): Boolean {
        val vs = voiceController.state.value
        val prefs = prefsProvider()
        return when (VoiceCoordinatorCore.resolveMicHoldStartAction(vs.isListening, vs.isProcessing, prefs.voiceOnboardingSeen, prefs.voiceMode)) {
            VoiceCoordinatorCore.MicAction.BLOCKED -> holdGestureTracker.onHoldStart(canStart = false, started = false)
            VoiceCoordinatorCore.MicAction.OPEN_ONBOARDING -> {
                onPanelChange(KeyboardPanelMode.VOICE_ONBOARDING)
                holdGestureTracker.onHoldStart(canStart = false, started = false)
            }
            VoiceCoordinatorCore.MicAction.START_LISTENING,
            VoiceCoordinatorCore.MicAction.FINISH_AND_COMMIT -> {
                onPanelChange(KeyboardPanelMode.KEYS)
                startVoice(gesture = SttGesture.HOLD)
                holdGestureTracker.onHoldStart(canStart = true, started = voiceController.state.value.isListening)
            }
        }
    }

    fun handleMicHoldRelease() {
        val isListening = voiceController.state.value.isListening
        if (holdGestureTracker.consumeRelease(isListening)) {
            voiceController.finishAndCommit()
        }
    }

    fun resolveMultilingualLanguages(prefs: TapwingPrefs): Pair<List<String>, String?> =
        VoiceCoordinatorCore.resolveMultilingualLanguages(prefs)

    /**
     * Resolves the local-first Speech-to-Text translation route plan for the current editor and
     * privacy state (Issue #351). Never enables surrounding context or cloud calls in
     * `privateEditor`, `incognitoMode`, or `IME_FLAG_NO_PERSONALIZED_LEARNING`.
     */
    fun resolveSpeechTranslationPlan(
        sourceLanguage: String,
        targetLanguage: String,
        mlKitGenAiSpeechTranslationAvailable: Boolean = false,
        forWavAudio: Boolean = true
    ): SpeechTranslationRoutePlan {
        val prefs = prefsProvider()
        val snapshot = editorSnapshotProvider()
        val isSensitive = DictationContextPolicy.isSensitiveContextField(snapshot)
        val cloudProvider = prefs.aiProvider.takeIf(CloudProviderPolicy::isCloudProvider)
            ?: prefs.aiFallbackProvider.takeIf(CloudProviderPolicy::isCloudProvider)
            ?: AiProviderType.LOCAL_RULES
        val hasCloudKey = CloudProviderPolicy.isCloudProvider(cloudProvider) &&
            SecureKeyStorage.isValidApiKey(secureKeyStorage.readKey(cloudProvider))
        val installedWhisper = if (forWavAudio) {
            modelManager.firstInstalledModel(
                kind = com.tapwing.keyboard.ai.LocalModelKind.WHISPER_STT,
                preferredId = prefs.selectedWhisperModelId
            ) != null
        } else {
            false
        }
        val hasInstalledAnyLocalAsr = installedWhisper || modelManager.bestInstalledSpeechModel(
            preferredId = prefs.selectedWhisperModelId,
            locale = sourceLanguage.ifBlank { prefs.activeLocale },
            preferMultilingual = true
        ) != null
        val hasInstalledLocalLlm = modelManager.bestInstalledLlmModel(prefs.selectedLlmModelId) != null
        return SpeechTranslationRouter.resolvePlan(
            SpeechTranslationRoutingInput(
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                isPrivateEditor = snapshot.privateEditor,
                isIncognitoMode = prefs.incognitoMode,
                interactiveTypingAllowed = snapshot.interactiveTypingAllowed,
                languageToolsAllowed = snapshot.languageToolsAllowed,
                isSensitiveContextField = isSensitive,
                processingMode = VoiceCoordinatorCore.resolveEffectiveProcessingMode(
                    prefs.sttPipelineMode,
                    prefs.voiceProcessingMode
                ),
                sttPipelineMode = prefs.sttPipelineMode,
                hasValidatedNetwork = VoicePipelinePolicy.hasValidatedNetwork(context),
                hasInstalledWhisperModel = installedWhisper,
                hasInstalledAnyLocalAsr = hasInstalledAnyLocalAsr,
                hasInstalledLocalLlm = hasInstalledLocalLlm,
                mlKitGenAiSpeechTranslationAvailable = mlKitGenAiSpeechTranslationAvailable,
                geminiNanoAvailable = cachedNanoPromptAvailable,
                cloudProvider = cloudProvider,
                consentedCloudProviders = prefs.consentedCloudProviders,
                hasCloudApiKey = hasCloudKey,
                allowSurroundingContext = false
            )
        )
    }

    /**
     * Translates an already-transcribed speech utterance using local-first routing (Issue #351).
     * Uses only `GeminiNanoClient.runPrompt(...)` (foss-compatible; Play handles BUSY/quota
     * instant fallback inside `GeminiNanoClient`), `LocalLlmEngine.translateText(...)`, and
     * cloud translation strictly gated by explicit per-provider [CloudConsent].
     */
    suspend fun translateSpeechTranscript(
        transcript: String,
        sourceLanguage: String,
        targetLanguage: String,
        mlKitGenAiSpeechTranslationAvailable: Boolean = false,
        onMlKitGenAi: (suspend () -> Result<String>)? = null
    ): Result<SpeechTranslationExecutionResult> {
        val cleanInput = transcript.trim()
        val plan = resolveSpeechTranslationPlan(
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            mlKitGenAiSpeechTranslationAvailable = mlKitGenAiSpeechTranslationAvailable,
            forWavAudio = false
        )
        if (plan.route == SpeechTranslationRoute.REFUSED_PRIVACY) {
            return Result.failure(
                SpeechTranslationUnavailableException(
                    plan = plan,
                    message = "Speech translation refused by privacy policy (${plan.blockReason?.name})"
                )
            )
        }
        if (cleanInput.isEmpty()) {
            return Result.success(
                SpeechTranslationExecutionResult(
                    translatedText = "",
                    usedRoute = plan.route,
                    isLocal = plan.isLocal
                )
            )
        }
        val prefs = prefsProvider()
        val snapshot = editorSnapshotProvider()
        val customVocab = if (plan.allowCustomVocabulary) {
            buildCustomVoiceVocabulary(
                prefs = prefs,
                privateEditor = snapshot.privateEditor,
                dictionaryStore = dictionaryStoreProvider(),
                appPackage = if (prefs.perAppLearningEnabled) snapshot.packageName else null
            )
        } else {
            emptySet()
        }
        return SpeechTranslationRouter.execute(
            plan = plan,
            onPassthrough = { Result.success(cleanInput) },
            onMlKitGenAi = onMlKitGenAi,
            onGeminiNano = {
                val prompt = LocalLlmEngine.buildTranslationSystemPrompt(
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                    customVocabulary = customVocab
                ) + "\n\n" + com.tapwing.keyboard.voice.PromptInjectionGuard.wrapUserSpeech(
                    CleanupPromptBuilder.sanitizeUserInput(cleanInput)
                )
                GeminiNanoClient.runPrompt(prompt).map(CleanupPromptBuilder::sanitizeModelOutput)
            },
            onLocalLlm = {
                val installed = modelManager.bestInstalledLlmModel(prefs.selectedLlmModelId)
                    ?: return@execute Result.failure(IllegalStateException("No local LLM installed"))
                LocalLlmEngine.translateText(
                    text = cleanInput,
                    sourceLanguage = sourceLanguage,
                    targetLanguage = targetLanguage,
                    spec = installed.first,
                    modelFile = installed.second,
                    customVocabulary = customVocab
                )
            },
            onCloud = { provider, _ ->
                onCloudBadgeChange(CloudProviderPolicy.badgeLabelFor(provider))
                try {
                    val cloudPrefs = prefs.copy(
                        activeLocale = targetLanguage,
                        aiProvider = provider,
                        aiFallbackProvider = AiProviderType.LOCAL_RULES
                    )
                    val out = writingToolsEngine.runAction(
                        sourceText = cleanInput,
                        action = WritingAction.TRANSLATE,
                        prefs = cloudPrefs,
                        appPackage = null
                    )
                    if (out.rewrittenText.isNotBlank()) {
                        Result.success(out.rewrittenText)
                    } else {
                        Result.failure(IllegalStateException(out.fallbackNote ?: "Cloud translation returned empty text"))
                    }
                } finally {
                    onCloudBadgeChange(null)
                }
            }
        )
    }

    fun currentSpeechTranslationState(): SpeechTranslationSessionState = speechTranslationState

    /**
     * Produces a pending speech-translation preview carrying both the source utterance
     * and the translated text before anything is inserted into the editor (Issue #352).
     * Never reads surrounding text in `privateEditor`, `incognitoMode`, or
     * `IME_FLAG_NO_PERSONALIZED_LEARNING` fields.
     */
    suspend fun previewSpeechTranslation(
        transcript: String,
        sourceLanguage: String,
        targetLanguage: String,
        mlKitGenAiSpeechTranslationAvailable: Boolean = false,
        onMlKitGenAi: (suspend () -> Result<String>)? = null
    ): Result<SpeechTranslationSessionState> {
        val prefs = prefsProvider()
        val snapshot = editorSnapshotProvider()
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        val cleanSource = transcript.trim()
        speechTranslationState = SpeechTranslationCommitStateMachine.beginTranslating(
            current = speechTranslationState,
            sourceText = cleanSource
        )
        if (cleanSource.isEmpty()) {
            return Result.success(speechTranslationState)
        }
        val priorEditorText = if (!snapshot.privateEditor && !prefs.incognitoMode && snapshot.languageToolsAllowed) {
            connectionProvider()?.safeGetSurroundingSnapshot(beforeChars = 500, afterChars = 500)?.let {
                it.before + it.selected + it.after
            }.orEmpty()
        } else {
            ""
        }
        val result = translateSpeechTranscript(
            transcript = cleanSource,
            sourceLanguage = sourceLanguage,
            targetLanguage = targetLanguage,
            mlKitGenAiSpeechTranslationAvailable = mlKitGenAiSpeechTranslationAvailable,
            onMlKitGenAi = onMlKitGenAi
        )
        return result.fold(
            onSuccess = { execution ->
                speechTranslationState = SpeechTranslationCommitStateMachine.onTranslationResult(
                    current = speechTranslationState,
                    sourceText = cleanSource,
                    result = execution,
                    priorEditorText = priorEditorText,
                    de = de
                )
                Result.success(speechTranslationState)
            },
            onFailure = { error ->
                speechTranslationState = SpeechTranslationCommitStateMachine.onTranslationError(
                    current = speechTranslationState,
                    message = error.message ?: "Speech translation failed"
                )
                Result.failure(error)
            }
        )
    }

    /**
     * Commits the pending translated preview into the editor with an undo snapshot
     * and preserves the source utterance as the raw transcript (Issue #352).
     */
    fun commitPendingSpeechTranslation(): Boolean {
        val snapshot = editorSnapshotProvider()
        if (snapshot.privateEditor || !snapshot.interactiveTypingAllowed) {
            return false
        }
        val (next, commitSnapshot) = SpeechTranslationCommitStateMachine.commit(speechTranslationState)
        if (commitSnapshot == null) return false
        val committed = onCommitTextWithUndo(
            commitSnapshot.translatedText,
            UndoReason.VOICE_INSERT,
            commitSnapshot.undoLabel
        )
        if (!committed) return false
        speechTranslationState = next
        lastDictatedBlockText = commitSnapshot.translatedText
        captureVoiceCommitSnapshot(commitSnapshot.translatedText, prefsProvider(), snapshot)
        val rawToAttach = VoiceCoordinatorCore.resolveRawTranscriptToAttach(
            rawTranscript = commitSnapshot.sourceText,
            committedText = commitSnapshot.translatedText
        )
        if (rawToAttach != null) {
            lastRawTranscriptForUndo = rawToAttach
            onAttachRawTranscript(rawToAttach)
        }
        onRefreshContext()
        return true
    }

    /**
     * Discards any pending speech-translation preview cleanly without inserting text (Issue #352).
     */
    fun cancelPendingSpeechTranslation() {
        speechTranslationState = SpeechTranslationCommitStateMachine.cancel(speechTranslationState)
    }

    /**
     * Performs 1-tap Undo of the most recently committed speech translation (Issue #352).
     */
    fun undoLastSpeechTranslation(): Boolean {
        val (next, restoredSnapshot) = SpeechTranslationCommitStateMachine.undo(speechTranslationState)
        if (restoredSnapshot == null) return false
        val undone = onPerformUndo()
        if (undone) {
            speechTranslationState = next
            lastDictatedBlockText = ""
            lastRawTranscriptForUndo = ""
            voiceCommitDiffTracker.clear()
            onRefreshContext()
        }
        return undone
    }

    fun toggleMultilingual() {
        val next = !prefsProvider().voiceMultilingualCodeSwitching
        updatePref {
            it.copy(
                voiceMultilingualCodeSwitching = next,
                voiceStrictLanguageLock = if (next) false else it.voiceStrictLanguageLock
            )
        }
        val currentState = voiceController.state.value
        val (restartKind, restartDelayMs) = VoiceCoordinatorCore.resolveMultilingualToggleRestart(
            currentState.isListening,
            currentState.partialText
        )
        when (restartKind) {
            VoiceCoordinatorCore.MultilingualRestartKind.NONE -> Unit
            VoiceCoordinatorCore.MultilingualRestartKind.FINISH_THEN_RESTART -> {
                // Commit already spoken text cleanly instead of discarding it on language toggle.
                voiceController.finishAndCommit()
                scope.launch {
                    delay(restartDelayMs)
                    if (inputViewActiveProvider() && !voiceController.state.value.isListening && !voiceController.state.value.isProcessing) {
                        startVoice()
                    }
                }
            }
            VoiceCoordinatorCore.MultilingualRestartKind.CANCEL_THEN_RESTART -> {
                cancel()
                scope.launch {
                    delay(restartDelayMs)
                    if (inputViewActiveProvider()) startVoice()
                }
            }
        }
    }

    fun runQuickVoicePolish(action: WritingAction) {
        val snapshot = editorSnapshotProvider()
        val prefs = prefsProvider()
        if (!VoiceCoordinatorCore.canRunQuickPolish(snapshot.privateEditor, snapshot.languageToolsAllowed, prefs.aiWritingToolsEnabled)) return
        val target = connectionProvider()?.readWritingTarget() ?: return
        val fieldText = target.text
        if (fieldText.isBlank()) return
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        val processingPrefs = VoiceCoordinatorCore.sanitizePrefsForPrivacy(prefs, snapshot.privateEditor, includeCleanup = false)
        voiceEditGeneration++
        val generation = voiceEditGeneration
        voiceEditJob?.cancel()
        onCloudBadgeChange(VoiceCoordinatorCore.resolveProviderBadge(processingPrefs.aiProvider))
        voiceController.beginExternalProcessing(VoiceCoordinatorCore.resolveQuickPolishLabel(action, de))
        voiceEditJob = scope.launch {
            try {
                val appPkg = if (prefs.perAppLearningEnabled) snapshot.packageName else null
                val out = writingToolsEngine.runAction(
                    sourceText = fieldText,
                    action = action,
                    prefs = processingPrefs,
                    appPackage = appPkg,
                    onProviderAttempt = { activeProvider ->
                        if (generation == voiceEditGeneration) {
                            onCloudBadgeChange(VoiceCoordinatorCore.resolveProviderBadge(activeProvider))
                        }
                    }
                )
                val connection = connectionProvider()
                if (generation == voiceEditGeneration && inputViewActiveProvider() && connection != null &&
                    out.rewrittenText.isNotBlank() && target.replace(connection, out.rewrittenText)
                ) {
                    onRecordEditorUndo(
                        fieldText,
                        out.rewrittenText,
                        UndoReason.AI_REWRITE,
                        if (de) "KI rückgängig" else "Undo AI edit"
                    )
                    onRefreshContext()
                }
            } finally {
                if (generation == voiceEditGeneration) {
                    onCloudBadgeChange(null)
                    voiceController.finishExternalProcessing()
                }
            }
        }
    }

    fun startDetachedDictation(
        onTranscript: (String) -> Unit,
        onError: (String?) -> Unit
    ): Boolean {
        val snapshot = editorSnapshotProvider()
        if (!VoiceCoordinatorCore.canStartVoice(snapshot.privateEditor, snapshot.interactiveTypingAllowed)) {
            onError(null)
            return false
        }
        holdGestureTracker.cancel()
        clearLiveComposingText()
        detachedErrorJob?.cancel()
        voiceController.clearError()
        detachedDictation.start(
            editorGeneration = snapshot.generation,
            onTranscript = onTranscript,
            onError = onError
        )
        detachedErrorJob = scope.launch {
            voiceController.state.collect { state ->
                val error = state.errorMessage
                if (!error.isNullOrBlank() && detachedDictation.consumeError(error)) {
                    detachedErrorJob?.cancel()
                    detachedErrorJob = null
                }
            }
        }
        startVoice(gesture = SttGesture.TAP, detached = true)
        return true
    }

    fun stopDetachedDictation() {
        if (!detachedDictation.isActive) return
        holdGestureTracker.cancel()
        voiceController.finishAndCommit()
    }

    fun cancelDetachedDictation() {
        val wasActive = detachedDictation.isActive
        detachedErrorJob?.cancel()
        detachedErrorJob = null
        detachedDictation.clear()
        if (wasActive) {
            cancel()
        }
    }

    fun dispatchDetachedTranscript(raw: String): Boolean {
        if (!detachedDictation.isActive) return false
        val sessionId = activeSessionId
        if (sessionId > 0L && !voiceController.tryMarkSessionCommitted(sessionId)) {
            return true
        }
        val snapshot = editorSnapshotProvider()
        onCloudBadgeChange(null)
        detachedErrorJob?.cancel()
        detachedErrorJob = null
        activeDirectAudioContext = null
        activeSessionPlan = null
        activeSessionId = 0L
        voicePrefs = null
        return detachedDictation.consumeFinal(
            raw = raw,
            currentEditorGeneration = snapshot.generation,
            privateEditor = snapshot.privateEditor,
            interactiveTypingAllowed = snapshot.interactiveTypingAllowed
        )
    }

    fun startVoice(gesture: SttGesture = SttGesture.TAP, detached: Boolean = false) {
        val snapshot = editorSnapshotProvider()
        if (!VoiceCoordinatorCore.canStartVoice(snapshot.privateEditor, snapshot.interactiveTypingAllowed)) return
        val prefs = prefsProvider()
        voicePrefs = prefs
        val sttMode = prefs.sttPipelineMode
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"

        val (multilingualTags, multilingualBadge) = resolveMultilingualLanguages(prefs)
        val isMultilingual = prefs.voiceMultilingualCodeSwitching && multilingualTags.size >= 2
        val isSensitiveContextField = DictationContextPolicy.isSensitiveContextField(snapshot)

        fun hasKeyFor(providerType: AiProviderType): Boolean {
            if (!CloudProviderPolicy.isCloudProvider(providerType)) return false
            val speechProv = CloudSpeechProvider.from(providerType, prefs.aiCustomEndpoint) ?: return false
            val mainKey = secureKeyStorage.readKey(providerType)
            val dictKey = secureKeyStorage.readDictationKey(speechProv.name)
            return SecureKeyStorage.isValidApiKey(mainKey) || SecureKeyStorage.isValidApiKey(dictKey)
        }

        val effectivePrimaryCloudProvider = when (sttMode) {
            SttPipelineMode.RAMBLER_DIRECT_AUDIO -> AiProviderType.GEMINI_API
            SttPipelineMode.CUSTOM_BYOK -> AiProviderType.OPENAI_COMPATIBLE
            else -> prefs.dictationProvider
        }
        val effectivePrimaryCloudModel = when (sttMode) {
            SttPipelineMode.RAMBLER_DIRECT_AUDIO -> prefs.dictationModel.trim()
                .takeIf { it.startsWith("gemini-", ignoreCase = true) }
                ?: AiModelCatalog.defaultAudioModelFor(AiProviderType.GEMINI_API)
            else -> prefs.dictationModel
        }

        val sessionPlan = VoicePipelinePolicy.createPlan(
            VoicePolicyInput(
                processingMode = VoiceCoordinatorCore.resolveEffectiveProcessingMode(sttMode, prefs.voiceProcessingMode),
                writingMode = prefs.voiceMode,
                sttPipelineMode = sttMode,
                legacyEngineMode = prefs.voiceEngine,
                activeLocale = prefs.activeLocale,
                multilingualCodeSwitching = isMultilingual,
                isPrivateEditor = snapshot.privateEditor,
                isIncognitoMode = prefs.incognitoMode,
                isSensitiveContextField = isSensitiveContextField,
                languageToolsAllowed = snapshot.languageToolsAllowed,
                voiceCloudSendContext = prefs.voiceCloudSendContext,
                voiceAiPolish = prefs.voiceAiPolish,
                silenceAutoStopMs = prefs.voiceSilenceAutoStop.timeoutMs,
                hasValidatedNetwork = VoicePipelinePolicy.hasValidatedNetwork(context),
                isPowerSaveMode = VoicePipelinePolicy.queryPowerSaveMode(context),
                thermalState = VoicePipelinePolicy.queryThermalState(context),
                totalRamGb = VoicePipelinePolicy.queryTotalRamGb(context),
                installedModels = VoicePipelinePolicy.resolveInstalledVoiceModels(modelManager, prefs),
                androidOnDeviceAvailable = TapwingVoiceController.isOnDeviceSpeechAvailable(context),
                androidSystemSpeechAvailable = android.speech.SpeechRecognizer.isRecognitionAvailable(context),
                geminiNanoAvailable = cachedNanoPromptAvailable,
                consentedCloudProviders = prefs.consentedCloudProviders,
                primaryCloudAudioProvider = effectivePrimaryCloudProvider,
                primaryCloudAudioModel = effectivePrimaryCloudModel,
                hasPrimaryCloudAudioKey = hasKeyFor(effectivePrimaryCloudProvider),
                fallbackCloudAudioProvider = prefs.dictationFallbackProvider,
                fallbackCloudAudioModel = prefs.dictationFallbackModel,
                hasFallbackCloudAudioKey = hasKeyFor(prefs.dictationFallbackProvider),
                hasGeminiApiKey = hasKeyFor(AiProviderType.GEMINI_API),
                cleanupProvider = prefs.cleanupProvider,
                cleanupModel = prefs.cleanupModel,
                hasCleanupCloudKey = hasKeyFor(prefs.cleanupProvider),
                sessionEngineFailures = voiceController.engineFailureSnapshot()
            )
        )
        activeSessionPlan = sessionPlan

        val natural = prefs.voiceMode != VoiceDictationMode.VERBATIM
        val appPkg = if (prefs.perAppLearningEnabled) snapshot.packageName else null
        val customVocab = if (sessionPlan.privacyPolicy.customVocabularyAllowed) {
            buildCustomVoiceVocabulary(
                prefs = prefs,
                privateEditor = snapshot.privateEditor,
                dictionaryStore = dictionaryStoreProvider(),
                appPackage = appPkg
            )
        } else {
            emptySet()
        }
        val surroundingSnapshot = if (!detached && !snapshot.privateEditor && !prefs.incognitoMode && snapshot.languageToolsAllowed) {
            connectionProvider()?.safeGetSurroundingSnapshot(beforeChars = 240, afterChars = 0)
        } else {
            null
        }
        val rawBeforeCursor = if (!detached && sessionPlan.privacyPolicy.localCursorContextAllowed) {
            surroundingSnapshot?.before.orEmpty()
        } else {
            ""
        }
        val cloudCursorContextAllowed = !detached && sessionPlan.privacyPolicy.cloudCursorContextAllowed
        val capturedSelection = surroundingSnapshot?.selected.orEmpty()
        val selectedTextForCloud = VoiceCoordinatorCore.resolveCloudCursorSelection(cloudCursorContextAllowed, capturedSelection)
        activeDirectAudioContext = if (detached) {
            null
        } else {
            DirectAudioSessionContext(
                editorGeneration = snapshot.generation,
                capturedSelection = capturedSelection,
                cloudContextAllowed = cloudCursorContextAllowed
            )
        }
        val contextBundle = DictationContextPolicy.buildContextBundle(
            snapshot = snapshot,
            prefs = prefs,
            rawSurroundingBefore = rawBeforeCursor,
            customVocabulary = customVocab
        )
        val cloudCursorBefore = if (cloudCursorContextAllowed) contextBundle.surroundingBeforeForCloud else ""
        activeCustomVocabForSession = contextBundle.customVocabulary
        // Top-N relevant terms only (cursor-context hits first): bounds the
        // Whisper prompt / LLM token budget per spec §2.5.
        val selectedVocabTerms = SttVocabularySelector.selectRelevant(
            terms = contextBundle.customVocabulary,
            contextText = rawBeforeCursor
        )
        val vocabHint = selectedVocabTerms
            .joinToString(", ")
            .takeIf { it.isNotEmpty() }
        val collectedCloudVocab = CloudDictation.collectCustomVocabularyTerms(
            customVocabulary = contextBundle.customVocabularyForCloud,
            dialectProfile = prefs.dialectProfile
        )
        val selectedCloudVocabTerms = SttVocabularySelector.selectRelevant(
            terms = contextBundle.customVocabularyForCloud,
            contextText = contextBundle.surroundingBeforeForCloud
        )
        val conciseMode = prefs.voiceMode == VoiceDictationMode.CONCISE

        fun buildCloudDictation(
            providerType: AiProviderType,
            modelId: String,
            directAudio: Boolean = false
        ): CloudDictation? {
            val consent = CloudProviderPolicy.consentOrNull(prefs.consentedCloudProviders, providerType) ?: return null
            val speechProv = CloudSpeechProvider.from(providerType, prefs.aiCustomEndpoint) ?: return null
            val key = secureKeyStorage.readKey(providerType).ifBlank {
                secureKeyStorage.readDictationKey(speechProv.name)
            }
            if (key.isBlank()) return null
            val effectiveModel = modelId.trim().ifEmpty { AiModelCatalog.defaultAudioModelFor(providerType) }
            val customAudioUrl = VoiceCoordinatorCore.resolveCustomAudioUrl(providerType, prefs.aiCustomEndpoint)
            val uploadWorkDir = File(context.cacheDir, "stt_upload")
            return CloudDictation(
                provider = speechProv,
                apiKey = key,
                natural = natural,
                removeFillers = prefs.voiceRemoveFillers,
                autoPunctuate = prefs.voiceAutoPunctuate,
                customVocabulary = selectedCloudVocabTerms.toSet(),
                model = effectiveModel,
                multilingualLanguages = if (isMultilingual) multilingualTags else emptyList(),
                autoBulletLists = prefs.voiceAutoBulletLists,
                consent = consent,
                dialectProfile = prefs.dialectProfile,
                concise = conciseMode,
                compressForUpload = sttMode != SttPipelineMode.LOCAL_ONLY,
                audioPreparer = { input ->
                    SttAudioPreparer.prepare(input, uploadWorkDir, compress = true)
                },
                directAudioEnabled = directAudio,
                customAudioUrl = customAudioUrl,
                cursorContextForCloud = cloudCursorBefore,
                selectedTextForCloud = selectedTextForCloud,
                styleProfile = AppStyleProfiles.fromCategory(contextBundle.fieldCategory.name)
            )
        }

        val cloud = VoiceCoordinatorCore.resolveCloudUploadTarget(sessionPlan)
            ?.let { (prov, model, direct) -> buildCloudDictation(prov, model, directAudio = direct) }

        val geminiConsent = CloudProviderPolicy.consentOrNull(prefs.consentedCloudProviders, AiProviderType.GEMINI_API)
        val allowLiveInit = VoiceCoordinatorCore.resolveAllowLiveInit(sessionPlan, sttMode)
        val geminiKey = if (allowLiveInit && geminiConsent != null) {
            secureKeyStorage.readKey(AiProviderType.GEMINI_API)
                .ifBlank { secureKeyStorage.readDictationKey(CloudSpeechProvider.GEMINI.name) }
                .takeIf(SecureKeyStorage::isValidApiKey)
        } else null
        val live = if (geminiKey != null && geminiConsent != null) {
            GeminiLiveConfig(
                apiKey = geminiKey,
                smartFormatting = natural && prefs.voiceRemoveFillers && prefs.voiceAutoPunctuate,
                languageCode = KeyboardLocales.specFor(prefs.activeLocale).bcp47Tag.takeIf {
                    prefs.voiceStrictLanguageLock && !isMultilingual
                },
                languageCodes = if (isMultilingual) multilingualTags else emptyList(),
                consent = geminiConsent,
                dialectProfile = prefs.dialectProfile,
                customVocabulary = collectedCloudVocab
            )
        } else null
        val explicitFallbackCloud = if (sttMode != SttPipelineMode.LOCAL_ONLY &&
            sessionPlan.privacyPolicy.cloudAudioAllowed
        ) {
            buildCloudDictation(prefs.dictationFallbackProvider, prefs.dictationFallbackModel)
        } else null
        val fallbackCloud = explicitFallbackCloud ?: if (live != null && geminiKey != null && geminiConsent != null) {
            val fallbackWorkDir = File(context.cacheDir, "stt_upload")
            CloudDictation(
                provider = CloudSpeechProvider.GEMINI,
                apiKey = geminiKey,
                natural = natural,
                removeFillers = prefs.voiceRemoveFillers,
                autoPunctuate = prefs.voiceAutoPunctuate,
                customVocabulary = selectedCloudVocabTerms.toSet(),
                model = prefs.dictationModel.trim().takeIf {
                    prefs.dictationProvider == AiProviderType.GEMINI_API && it.isNotEmpty()
                } ?: CloudDictation.GEMINI_MODEL,
                multilingualLanguages = if (isMultilingual) multilingualTags else emptyList(),
                autoBulletLists = prefs.voiceAutoBulletLists,
                consent = geminiConsent,
                dialectProfile = prefs.dialectProfile,
                concise = conciseMode,
                compressForUpload = true,
                audioPreparer = { input ->
                    SttAudioPreparer.prepare(input, fallbackWorkDir, compress = true)
                },
                cursorContextForCloud = contextBundle.surroundingBeforeForCloud,
                styleProfile = AppStyleProfiles.fromCategory(contextBundle.fieldCategory.name)
            )
        } else null

        // Warm the TLS connection to the primary cloud host now that the
        // user actually started dictating (never on keyboard open).
        VoiceCoordinatorCore.resolveCloudPreWarmProvider(
            sessionPlan = sessionPlan,
            effectivePrimaryCloudProvider = effectivePrimaryCloudProvider,
            hasCloud = cloud != null,
            hasFallbackCloud = fallbackCloud != null,
            dictationFallbackProvider = prefs.dictationFallbackProvider
        )?.let { provider ->
            ConnectionPreWarmer.warmForProvider(provider = provider, customEndpoint = prefs.aiCustomEndpoint)
        }

        val caps = VoiceEngineTierSelector.queryCapabilities(
            context = context,
            prefs = prefs,
            modelManager = modelManager,
            hasConsentedCloudKey = (cloud != null || live != null || fallbackCloud != null),
            isPrivateOrIncognito = snapshot.privateEditor || prefs.incognitoMode,
            hasGeminiNanoPrompt = cachedNanoPromptAvailable
        )
        val tierChain = VoiceEngineTierSelector.resolveFallbackChain(
            preference = prefs.voiceEngineTier,
            caps = caps,
            preferCloudWhenAuto = VoiceEngineTierSelector.shouldUseCloudAuto(prefs.voiceEngine)
        )
        voiceTierChain = tierChain
        val selectedAudioLlm = VoiceCoordinatorCore.resolveSelectedAudioLlmId(sessionPlan)
            ?.let { modelManager.bestInstalledAudioLlmModel(it) }
        if (VoiceCoordinatorCore.shouldWarmGeminiNano(
                tier = prefs.voiceEngineTier,
                privateEditor = snapshot.privateEditor,
                incognitoMode = prefs.incognitoMode,
                isPowerSaveMode = caps.isPowerSaveMode
            )
        ) {
            scope.launch {
                val available = GeminiNanoClient.checkPromptAvailability() == NanoAvailability.AVAILABLE
                cachedNanoPromptAvailable = available
                if (available) {
                    GeminiNanoClient.warmupPrompt()
                }
            }
        }
        onCloudBadgeChange(
            VoiceCoordinatorCore.resolveStartCloudBadge(
                sessionPlan = sessionPlan,
                hasLive = live != null
            )
        )
        val recommendedStt = com.tapwing.keyboard.voice.DictationSetupAdvisor.recommendedLocalStt(
            locale = prefs.activeLocale,
            multilingual = isMultilingual,
            totalRamGb = VoicePipelinePolicy.queryTotalRamGb(context)
        )
        val hasInstalledSpeech = modelManager.bestInstalledSpeechModel(
            preferredId = prefs.selectedWhisperModelId,
            locale = prefs.activeLocale,
            preferMultilingual = isMultilingual
        ) != null
        val hasInstalledLocalModel = hasInstalledSpeech ||
            selectedAudioLlm != null ||
            modelManager.bestInstalledAudioLlmModel(prefs.selectedAudioLlmModelId) != null
        val honestyStatus = com.tapwing.keyboard.voice.DictationHonestyPolicy.evaluate(
            isLocalModelActive = false,
            isAndroidOffline = false,
            isExplicitCloud = cloud != null || live != null,
            isSystemSpeechFallback = true,
            prefs = prefs,
            recommendedModel = recommendedStt,
            hasInstalledLocalModel = hasInstalledLocalModel
        )
        voiceController.startListening(
            locale = prefs.activeLocale,
            strictLanguageLock = prefs.voiceStrictLanguageLock && !isMultilingual,
            engineMode = prefs.voiceEngine,
            offlineOnly = VoiceCoordinatorCore.resolveOfflineOnlyFlag(prefs.incognitoMode, prefs.voiceProcessingMode, sttMode),
            whisperModelId = prefs.selectedWhisperModelId,
            formatText = natural && prefs.voiceAutoPunctuate,
            cloud = cloud,
            live = live,
            fallbackCloud = fallbackCloud,
            vocabularyHint = vocabHint,
            multilingual = isMultilingual,
            multilingualLabel = multilingualBadge,
            audioLlmModel = selectedAudioLlm,
            voiceMode = prefs.voiceMode,
            dialectProfile = prefs.dialectProfile,
            customVocabulary = contextBundle.customVocabulary,
            cursorContextForLocal = contextBundle.surroundingBeforeForLocal,
            sessionPlan = sessionPlan,
            missingModelNotice = honestyStatus.missingModelNotice,
            gesture = gesture,
            allowRetryArtifact = !detached && VoiceCoordinatorCore.resolveAllowRetryArtifact(
                privateEditor = snapshot.privateEditor,
                incognitoMode = prefs.incognitoMode,
                isSensitiveContextField = isSensitiveContextField
            )
        )
        activeSessionId = voiceController.currentSessionId()
    }

    fun retryLastVoice() {
        if (!voiceController.retryLastFailedCloud()) {
            startVoice()
        } else {
            activeSessionId = voiceController.currentSessionId()
        }
    }

    fun clearPendingRetryAudio() {
        voiceController.clearPendingRetryAudio()
    }

    fun cancel(keepRotationResume: Boolean = false) {
        holdGestureTracker.cancel()
        lastRawTranscriptForUndo = ""
        clearLiveComposingText()
        detachedErrorJob?.cancel()
        detachedErrorJob = null
        detachedDictation.clear()
        voiceEditGeneration++
        voiceEditJob?.cancel()
        voiceEditJob = null
        onCloudBadgeChange(null)
        if (!keepRotationResume) {
            voicePrefs = null
            activeSessionPlan = null
            activeSessionId = 0L
            activeDirectAudioContext = null
            voiceCommitDiffTracker.clear()
        }
        voiceController.cancel(keepRotationResume)
    }

    fun handleTranscript(raw: String, alreadyFormatted: Boolean) {
        val prefs = voicePrefs ?: return
        val sessionId = activeSessionId
        if (sessionId > 0L && !voiceController.tryMarkSessionCommitted(sessionId)) {
            return
        }
        val plan = activeSessionPlan
        onCloudBadgeChange(null)
        val snapshot = editorSnapshotProvider()
        val fieldCategory = DictationContextPolicy.classifyField(snapshot)
        if (!inputViewActiveProvider()) {
            streamingComposingActive = false
            activeComposingText = ""
            // Preserve dictated speech as a recoverable draft chip if keyboard closed mid-transcription.
            if (VoiceCoordinatorCore.resolveRecoverableDraftAllowed(plan, snapshot.privateEditor, prefs.incognitoMode) &&
                raw.isNotBlank()
            ) {
                val recovered = if (alreadyFormatted || prefs.voiceMode == VoiceDictationMode.VERBATIM) {
                    raw.trim()
                } else {
                    NaturalVoiceCleaner.cleanForMode(
                        rawTranscript = raw,
                        locale = prefs.activeLocale,
                        mode = prefs.voiceMode,
                        fieldCategory = fieldCategory,
                        removeFillers = prefs.voiceRemoveFillers,
                        autoPunctuate = prefs.voiceAutoPunctuate,
                        dictionaryStore = dictionaryStoreProvider(),
                        multilingual = prefs.voiceMultilingualCodeSwitching,
                        autoBulletLists = prefs.voiceAutoBulletLists,
                        dialectProfile = prefs.dialectProfile
                    )
                }
                if (recovered.isNotBlank()) {
                    onSavePendingVoiceDraft(recovered)
                }
            }
            return
        }
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        if (prefs.voiceMode == VoiceDictationMode.VERBATIM) {
            insertVoiceText(raw.trim(), prefs)
            return
        }
        val dictionaryStore = dictionaryStoreProvider()
        val effectivePunctuate = prefs.voiceAutoPunctuate && !fieldCategory.suppressAutoFormatting
        val effectiveBullets = prefs.voiceAutoBulletLists && !fieldCategory.suppressAutoFormatting
        val parsed = NaturalVoiceCleaner.parseCommandOrClean(
            rawTranscript = raw,
            locale = prefs.activeLocale,
            removeFillers = prefs.voiceRemoveFillers,
            autoPunctuate = effectivePunctuate,
            dictionaryStore = dictionaryStore.takeUnless { prefs.incognitoMode },
            multilingual = prefs.voiceMultilingualCodeSwitching,
            autoBulletLists = effectiveBullets,
            dialectProfile = prefs.dialectProfile
        )
        val generation = voiceEditGeneration
        val appPkg = if (prefs.perAppLearningEnabled) snapshot.packageName else null
        val sanitizedPrefs = VoiceCoordinatorCore.sanitizePrefsForPrivacy(prefs, snapshot.privateEditor, includeCleanup = true)
        val hasInstalledLocalLlm = modelManager.bestInstalledLlmModel(prefs.selectedLlmModelId) != null
        val baseProcessingPrefs = applyVoiceTierToCleanupPrefs(
            prefs = sanitizedPrefs,
            tierChain = voiceTierChain,
            hasInstalledLocalLlm = hasInstalledLocalLlm
        )
        val processingPrefs = VoiceCoordinatorCore.resolveTwoPassCleanupPrefs(baseProcessingPrefs, plan, hasInstalledLocalLlm)

        if (parsed !is VoiceCommandResult.Text) {
            clearLiveComposingText()
        }

        when (parsed) {
            VoiceCommandResult.DeleteLastWord -> onDeletePreviousWord()
            VoiceCommandResult.DeleteLastSentence -> deletePreviousSentence(de)
            VoiceCommandResult.ClearAll -> clearWholeFieldWithUndo(de)
            VoiceCommandResult.UndoLast -> { onPerformUndo() }
            VoiceCommandResult.SelectAll -> {
                connectionProvider()?.safePerformContextMenuAction(android.R.id.selectAll)
            }
            VoiceCommandResult.CopyAll -> {
                connectionProvider()?.let { ic ->
                    ic.safePerformContextMenuAction(android.R.id.selectAll)
                    ic.safePerformContextMenuAction(android.R.id.copy)
                }
            }
            VoiceCommandResult.PasteClipboard -> {
                connectionProvider()?.safePerformContextMenuAction(android.R.id.paste)
                onRefreshContext()
            }
            VoiceCommandResult.SendAction -> {
                val ic = connectionProvider() ?: return
                val existing = ic.safeGetSurroundingSnapshot(beforeChars = 200, afterChars = 40)
                if (!VoiceCoordinatorCore.resolveSendActionAllowed(existing.before, existing.after, existing.selected, fieldCategory.suppressAutoFormatting)) {
                    // Never accidentally submit an empty field or search/code box on a stray "senden"/"send".
                    return
                }
                onPerformEnter(InputConnectionTextTarget(ic))
                onRefreshContext()
            }
            is VoiceCommandResult.ReplaceText -> {
                applyVoiceTextReplacement(parsed.target, parsed.replacement, de)
            }
            is VoiceCommandResult.AppendEmojis -> {
                val ic = connectionProvider() ?: return
                val beforeFull = ic.safeGetSurroundingSnapshot(beforeChars = 240, afterChars = 0).before
                val emojis = if (parsed.isContextual) {
                    com.tapwing.keyboard.voice.VoiceEditCommandParser.selectContextualEmojis(
                        lastDictatedBlockText.ifBlank { beforeFull },
                        parsed.count
                    )
                } else {
                    parsed.emojis
                }
                insertVoiceText("${VoiceCoordinatorCore.resolveAppendEmojiPrefix(beforeFull)}$emojis", prefs)
            }
            is VoiceCommandResult.RewriteAction -> {
                val target = resolveEditTarget(useLastBlockFirst = true) ?: return
                val fieldText = target.text
                if (fieldText.isBlank()) return
                voiceController.beginExternalProcessing(if (de) "Überarbeite Text …" else "Rewriting text…")
                voiceEditJob = scope.launch {
                    try {
                        val out = writingToolsEngine.runAction(fieldText, parsed.action, processingPrefs, appPackage = appPkg)
                        val connection = connectionProvider()
                        if (generation == voiceEditGeneration && inputViewActiveProvider() && connection != null &&
                            out.rewrittenText.isNotBlank() && target.replace(connection, out.rewrittenText)
                        ) {
                            lastDictatedBlockText = out.rewrittenText
                            onRecordEditorUndo(
                                fieldText,
                                out.rewrittenText,
                                UndoReason.AI_REWRITE,
                                if (de) "KI rückgängig" else "Undo AI edit"
                            )
                        }
                    } finally {
                        if (generation == voiceEditGeneration) voiceController.finishExternalProcessing()
                    }
                }
            }
            is VoiceCommandResult.Plan -> {
                executeVoicePlan(
                    plan = parsed.plan,
                    prefs = prefs,
                    processingPrefs = processingPrefs,
                    dictionaryStore = dictionaryStore.takeUnless { prefs.incognitoMode },
                    appPkg = appPkg,
                    de = de
                )
            }
            is VoiceCommandResult.Text -> {
                // Cleanup stage 2: deterministic local rules
                val ruleCleaned = if (alreadyFormatted) {
                    DictationFidelityGuard.selectSafeCleanupForMode(
                        rawTranscript = raw,
                        ruleCleaned = parsed.cleanedText,
                        aiCandidate = raw,
                        mode = prefs.voiceMode,
                        customVocabulary = activeCustomVocabForSession
                    )
                } else {
                    if (prefs.voiceMode == VoiceDictationMode.CONCISE) {
                        NaturalVoiceCleaner.condenseConciseRules(parsed.cleanedText, KeyboardLocales.baseLang(prefs.activeLocale))
                    } else {
                        parsed.cleanedText
                    }
                }
                if (!VoiceCoordinatorCore.shouldRunAiCleanup(processingPrefs, alreadyFormatted, prefs.voiceMode, raw, ruleCleaned)) {
                    insertVoiceText(ruleCleaned, prefs, rawTranscript = raw)
                    return
                }
                // Cleanup stage 3 & 4: optional local/cloud model -> Fidelity Guard -> single atomic commit
                voiceController.beginExternalProcessing(
                    VoiceCoordinatorCore.resolveCleanupProcessingLabel(processingPrefs.cleanupProvider == AiProviderType.LOCAL_LLM, de)
                )
                voiceEditJob = scope.launch {
                    try {
                        val text = writingToolsEngine.cleanupVoiceTranscript(
                            rawTranscript = raw,
                            prefs = processingPrefs,
                            ruleCleaned = ruleCleaned,
                            appPackage = appPkg,
                            fieldCategory = fieldCategory
                        )
                        val safeFinal = DictationFidelityGuard.selectSafeCleanupForMode(
                            rawTranscript = raw,
                            ruleCleaned = ruleCleaned,
                            aiCandidate = text.rewrittenText,
                            mode = prefs.voiceMode,
                            customVocabulary = activeCustomVocabForSession
                        )
                        if (generation == voiceEditGeneration) {
                            if (inputViewActiveProvider()) {
                                insertVoiceText(safeFinal, prefs, rawTranscript = raw)
                            } else if (VoiceCoordinatorCore.resolveRecoverableDraftAllowed(plan, snapshot.privateEditor, prefs.incognitoMode) &&
                                safeFinal.isNotBlank()
                            ) {
                                streamingComposingActive = false
                                activeComposingText = ""
                                onSavePendingVoiceDraft(safeFinal)
                            }
                        }
                    } finally {
                        if (generation == voiceEditGeneration) voiceController.finishExternalProcessing()
                    }
                }
            }
        }
    }

    /**
     * Entry point for the Gemini direct-audio 1-hop mode: the model already
     * decided the action, so INSERT commits directly (no second cleanup
     * pass), edits go through the existing deterministic replacement path.
     */
    fun handleDirectAudio(direct: com.tapwing.keyboard.stt.DirectTranscription) {
        if (detachedDictation.isActive) {
            dispatchDetachedTranscript(direct.text)
            return
        }
        val prefs = voicePrefs ?: return
        val sessionId = activeSessionId
        if (sessionId > 0L && !voiceController.tryMarkSessionCommitted(sessionId)) {
            return
        }
        val sessionCtx = activeDirectAudioContext
        activeDirectAudioContext = null
        onCloudBadgeChange(null)
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        val snapshot = editorSnapshotProvider()
        if (!inputViewActiveProvider() || snapshot.privateEditor) {
            return
        }
        val connection = connectionProvider() ?: return
        val liveSurrounding = connection.safeGetSurroundingSnapshot(beforeChars = 500, afterChars = 0)
        val plan = resolveDirectAudioEditPlan(
            direct = direct,
            sessionCtx = sessionCtx,
            currentGeneration = snapshot.generation,
            currentBeforeCursor = liveSurrounding.before,
            currentSelection = liveSurrounding.selected
        )
        when (plan) {
            is DirectAudioEditPlan.Insert -> insertVoiceText(
                plan.text, prefs, rawTranscript = plan.rawTranscript
            )
            is DirectAudioEditPlan.ReplaceSelection -> {
                val target = connection.readWritingTarget(useSelection = true)
                val isSelectionTarget = target != null && VoiceCoordinatorCore.isExactSelectionTarget(
                    selected = target.anchor.selected,
                    beforeLength = target.beforeLength,
                    afterLength = target.afterLength,
                    targetText = target.text,
                    expectedSelection = plan.originalSelection
                )
                if (target == null || !isSelectionTarget) {
                    voiceController.finishExternalProcessing(
                        VoiceCoordinatorCore.resolveDirectAudioSelectionErrorMessage(de)
                    )
                    return
                }
                if (target.replace(connection, plan.replacement)) {
                    onRecordEditorUndo(
                        target.text,
                        plan.replacement,
                        UndoReason.AI_REWRITE,
                        if (de) "Auswahl ersetzen · Rückgängig" else "Replace selection · Undo"
                    )
                    onRefreshContext()
                }
            }
            is DirectAudioEditPlan.EditBeforeCursor -> {
                if (connection.replaceEditorText(
                        beforeLength = plan.originalSuffix.length,
                        afterLength = 0,
                        original = plan.originalSuffix,
                        replacement = plan.replacementSuffix
                    )
                ) {
                    if (lastDictatedBlockText == plan.originalSuffix) {
                        lastDictatedBlockText = plan.replacementSuffix
                    }
                    voiceCommitDiffTracker.updateCommittedText(
                        expectedOriginal = plan.originalSuffix,
                        updatedText = plan.replacementSuffix,
                        editorGeneration = snapshot.generation,
                        learningEnabled = prefs.learningEnabled,
                        incognitoMode = prefs.incognitoMode,
                        privateEditor = snapshot.privateEditor,
                        languageToolsAllowed = snapshot.languageToolsAllowed
                    )
                    onRecordEditorUndo(
                        plan.originalSuffix,
                        plan.replacementSuffix,
                        UndoReason.AI_REWRITE,
                        if (de) "${plan.target} → ${plan.replacement} · Rückgängig"
                        else "${plan.target} → ${plan.replacement} · Undo"
                    )
                    onRefreshContext()
                }
            }
            is DirectAudioEditPlan.Reject -> {
                voiceController.finishExternalProcessing(
                    VoiceCoordinatorCore.resolveDirectAudioRejectMessage(plan.messageKey, de)
                )
            }
        }
    }

    /**
     * Post-commit raw swap: replaces the just-inserted cleaned block with
     * its raw transcript — only while the block is still untouched
     * ([com.tapwing.keyboard.stt.RawSwapPolicy]). The swap itself is undoable.
     */
    fun applyRawTranscriptSwap() {
        val raw = lastRawTranscriptForUndo.trim()
        if (raw.isEmpty() || lastDictatedBlockText.isBlank()) return
        val connection = connectionProvider() ?: return
        val target = resolveEditTarget(useLastBlockFirst = true) ?: return
        if (!com.tapwing.keyboard.stt.RawSwapPolicy.shouldSwap(lastDictatedBlockText, target.text, raw)) {
            return
        }
        val de = voicePrefs?.let { KeyboardLocales.baseLang(it.activeLocale) == "de" } ?: true
        if (target.replace(connection, raw)) {
            val previous = target.text
            lastDictatedBlockText = raw
            lastRawTranscriptForUndo = ""
            val prefs = voicePrefs ?: prefsProvider()
            val snapshot = editorSnapshotProvider()
            voiceCommitDiffTracker.updateCommittedText(
                expectedOriginal = previous,
                updatedText = raw,
                editorGeneration = snapshot.generation,
                learningEnabled = prefs.learningEnabled,
                incognitoMode = prefs.incognitoMode,
                privateEditor = snapshot.privateEditor,
                languageToolsAllowed = snapshot.languageToolsAllowed
            )
            onRecordEditorUndo(
                previous,
                raw,
                UndoReason.VOICE_INSERT,
                if (de) "Rohtranskript" else "Raw transcript"
            )
            onRefreshContext()
        }
    }

    private fun resolveEditTarget(useLastBlockFirst: Boolean, useSelection: Boolean = true): WritingTarget? {
        val connection = connectionProvider() ?: return null
        if (useSelection) {
            connection.readWritingTarget(useSelection = true)?.let { target ->
                if (target.beforeLength == 0 && target.afterLength == 0) return target
            }
        }
        if (useLastBlockFirst && lastDictatedBlockText.isNotEmpty()) {
            connection.readLastBlockTarget(lastDictatedBlockText)?.let { return it }
        }
        return connection.readWritingTarget(useSelection = useSelection)
    }

    private fun executeVoicePlan(
        plan: VoicePlan,
        prefs: TapwingPrefs,
        processingPrefs: TapwingPrefs,
        dictionaryStore: AdaptiveDictionaryStore?,
        appPkg: String?,
        de: Boolean
    ) {
        when (plan) {
            is VoicePlan.Dictate -> {
                val cleaned = NaturalVoiceCleaner.cleanForMode(
                    rawTranscript = plan.text,
                    locale = prefs.activeLocale,
                    mode = prefs.voiceMode,
                    fieldCategory = DictationContextPolicy.classifyField(editorSnapshotProvider()),
                    removeFillers = prefs.voiceRemoveFillers,
                    autoPunctuate = prefs.voiceAutoPunctuate,
                    dictionaryStore = dictionaryStore,
                    multilingual = prefs.voiceMultilingualCodeSwitching,
                    autoBulletLists = prefs.voiceAutoBulletLists,
                    dialectProfile = prefs.dialectProfile
                )
                insertVoiceText(cleaned, prefs)
            }
            is VoicePlan.DictateAndEdit -> {
                val baseDictated = NaturalVoiceCleaner.cleanForMode(
                    rawTranscript = plan.text,
                    locale = prefs.activeLocale,
                    mode = prefs.voiceMode,
                    fieldCategory = DictationContextPolicy.classifyField(editorSnapshotProvider()),
                    removeFillers = prefs.voiceRemoveFillers,
                    autoPunctuate = prefs.voiceAutoPunctuate,
                    dictionaryStore = dictionaryStore,
                    multilingual = prefs.voiceMultilingualCodeSwitching,
                    autoBulletLists = prefs.voiceAutoBulletLists,
                    dialectProfile = prefs.dialectProfile
                )
                val exec = VoiceEditExecutor.applyOps(
                    initialText = baseDictated,
                    ops = plan.ops,
                    locale = prefs.activeLocale,
                    dictionaryStore = dictionaryStore
                )
                if (exec.updatedText.isNotBlank()) {
                    insertVoiceText(
                        exec.updatedText,
                        prefs,
                        customUndoLabel = exec.changeSummary.takeIf { it.isNotBlank() }?.let {
                            VoiceCoordinatorCore.formatVoiceUndoLabel(it, de, "", "")
                        }
                    )
                }
            }
            is VoicePlan.Edit -> {
                val hasRestyle = plan.ops.any { it is VoiceEditOp.Restyle }
                val target = resolveEditTarget(useLastBlockFirst = true) ?: return
                val originalText = target.text
                if (originalText.isBlank()) return
                val connection = connectionProvider() ?: return

                if (!VoiceCoordinatorCore.shouldUseVoiceAiRewrite(hasRestyle, processingPrefs)) {
                    val exec = VoiceEditExecutor.applyOps(
                        initialText = originalText,
                        ops = plan.ops,
                        locale = prefs.activeLocale,
                        dictionaryStore = dictionaryStore
                    )
                    val failedTarget = exec.failedTarget
                    if (failedTarget != null && exec.appliedOps == 0) {
                        voiceController.finishExternalProcessing(
                            VoiceCoordinatorCore.resolveVoiceNotFoundMessage(failedTarget, de)
                        )
                        return
                    }
                    if (exec.updatedText != originalText && target.replace(connection, exec.updatedText)) {
                        if (lastDictatedBlockText == originalText) {
                            lastDictatedBlockText = exec.updatedText
                        }
                        val label = VoiceCoordinatorCore.formatVoiceUndoLabel(
                            exec.changeSummary,
                            de,
                            "Bearbeitung rückgängig",
                            "Undo edit"
                        )
                        onRecordEditorUndo(originalText, exec.updatedText, UndoReason.AI_REWRITE, label)
                        onRefreshContext()
                    }
                    return
                }

                val generation = voiceEditGeneration
                voiceController.beginExternalProcessing(if (de) "Bearbeite per Sprache …" else "Applying voice edit…")
                voiceEditJob = scope.launch {
                    try {
                        var current = originalText
                        val summaries = ArrayList<String>(plan.ops.size)
                        for (op in plan.ops) {
                            if (op is VoiceEditOp.Restyle) {
                                val out = writingToolsEngine.runAction(current, op.style.toWritingAction(), processingPrefs, appPackage = appPkg)
                                if (out.rewrittenText.isNotBlank()) {
                                    current = out.rewrittenText
                                    summaries += op.style.name.lowercase()
                                }
                            } else {
                                val step = VoiceEditExecutor.applyOps(current, listOf(op), prefs.activeLocale, dictionaryStore)
                                val stepFailedTarget = step.failedTarget
                                if (stepFailedTarget != null && step.appliedOps == 0) {
                                    voiceController.finishExternalProcessing(
                                        VoiceCoordinatorCore.resolveVoiceNotFoundMessage(stepFailedTarget, de)
                                    )
                                    return@launch
                                }
                                current = step.updatedText
                                if (step.changeSummary.isNotBlank()) summaries += step.changeSummary
                            }
                        }
                        val activeConn = connectionProvider()
                        if (generation == voiceEditGeneration && inputViewActiveProvider() && activeConn != null &&
                            current != originalText && target.replace(activeConn, current)
                        ) {
                            if (lastDictatedBlockText == originalText) {
                                lastDictatedBlockText = current
                            }
                            val label = VoiceCoordinatorCore.formatVoiceUndoLabel(
                                summaries.joinToString(" · "),
                                de,
                                "KI rückgängig",
                                "Undo AI edit"
                            )
                            onRecordEditorUndo(originalText, current, UndoReason.AI_REWRITE, label)
                            onRefreshContext()
                        }
                    } finally {
                        if (generation == voiceEditGeneration) voiceController.finishExternalProcessing()
                    }
                }
            }
        }
    }

    private fun captureVoiceCommitSnapshot(
        committedText: String,
        prefs: TapwingPrefs,
        snapshot: EditorSessionSnapshot
    ) {
        voiceCommitDiffTracker.capture(
            committedText = committedText,
            editorGeneration = snapshot.generation,
            anchorStartOffset = null,
            anchorEndOffset = null,
            learningEnabled = prefs.learningEnabled,
            incognitoMode = prefs.incognitoMode,
            privateEditor = snapshot.privateEditor,
            languageToolsAllowed = snapshot.languageToolsAllowed
        )
    }

    /**
     * Issue #246 / #319: consumes an external [VoiceCommitDiffEvent] (e.g. from
     * [TextInputCoordinator]) and learns high-confidence near-spelling fixes via
     * [AdaptiveDictionaryStore.recordVoiceCorrection]. Fail-closed in private,
     * incognito, no-personalized-learning, and learning-disabled modes.
     */
    internal fun handleVoiceCommitDiff(event: VoiceCommitDiffEvent): Int {
        val prefs = prefsProvider()
        val snapshot = editorSnapshotProvider()
        return VoiceCoordinatorCore.learnFromVoiceCommitDiff(
            event = event,
            dictionaryStore = dictionaryStoreProvider(),
            learningEnabled = prefs.learningEnabled,
            incognitoMode = prefs.incognitoMode,
            privateEditor = snapshot.privateEditor,
            languageToolsAllowed = snapshot.languageToolsAllowed,
            currentEditorGeneration = snapshot.generation
        )
    }

    /**
     * Issue #246 / #318 / #319: if the user edited the previous dictation block
     * (e.g. ASR heard "Maier", user fixed it to "Meyer"), emit a
     * [VoiceCommitDiffEvent] and feed high-confidence near-spelling corrections
     * into [AdaptiveDictionaryStore.recordVoiceCorrection]. Strictly guarded:
     * learning must be enabled, and privateEditor / incognito / fields that
     * disallow language tools never trigger learning and always clear the snapshot.
     */
    private fun maybeLearnFromEditedVoiceBlock(prefs: TapwingPrefs) {
        val snapshot = editorSnapshotProvider()
        val committed = voiceCommitDiffTracker.currentSnapshot()?.committedText ?: lastDictatedBlockText
        if (!VoiceCoordinatorCore.shouldLearnFromEditedBlock(
                committed = committed,
                learningEnabled = prefs.learningEnabled,
                incognitoMode = prefs.incognitoMode,
                privateEditor = snapshot.privateEditor,
                languageToolsAllowed = snapshot.languageToolsAllowed
            )
        ) {
            voiceCommitDiffTracker.clear()
            return
        }
        val connection = connectionProvider() ?: run {
            voiceCommitDiffTracker.clear()
            return
        }
        val before = connection.safeGetSurroundingSnapshot(beforeChars = 600, afterChars = 0).before
        val diffEvent = voiceCommitDiffTracker.triggerDiffIfChanged(
            editedText = before,
            reason = VoiceCommitDiffReason.NEW_VOICE_COMMIT,
            editorGeneration = snapshot.generation,
            learningEnabled = prefs.learningEnabled,
            incognitoMode = prefs.incognitoMode,
            privateEditor = snapshot.privateEditor,
            languageToolsAllowed = snapshot.languageToolsAllowed,
            clearAfterEmit = true
        ) ?: return
        VoiceCoordinatorCore.learnFromVoiceCommitDiff(
            event = diffEvent,
            dictionaryStore = dictionaryStoreProvider(),
            learningEnabled = prefs.learningEnabled,
            incognitoMode = prefs.incognitoMode,
            privateEditor = snapshot.privateEditor,
            languageToolsAllowed = snapshot.languageToolsAllowed,
            currentEditorGeneration = snapshot.generation
        )
        onVoiceCommitDiff(diffEvent)
    }

    private fun insertVoiceText(
        text: String,
        prefs: TapwingPrefs,
        customUndoLabel: String? = null,
        rawTranscript: String? = null
    ) {
        if (text.isBlank()) {
            clearLiveComposingText()
            return
        }
        // Learn from edits the user made to the previously committed block.
        maybeLearnFromEditedVoiceBlock(prefs)
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        val undoLabel = customUndoLabel ?: if (de) "Diktat rückgängig" else "Undo dictation"
        val committedText: String = if (streamingComposingActive) {
            val ic = connectionProvider()
            val composing = activeComposingText
            streamingComposingActive = false
            activeComposingText = ""
            if (ic != null) {
                val beforeRaw = ic.safeGetSurroundingSnapshot(beforeChars = 120, afterChars = 0).before
                val beforeWithoutComposing = AtomicVoiceCommitFormatter.stripTrailingComposing(beforeRaw, composing)
                val formatted = AtomicVoiceCommitFormatter.formatForInsertion(text, beforeWithoutComposing)
                val replaced = runCatching {
                    ic.beginBatchEdit()
                    try {
                        ic.commitText(formatted, 1)
                    } finally {
                        ic.endBatchEdit()
                    }
                }.getOrDefault(false)
                if (!replaced) {
                    if (!onCommitTextWithUndo(text, UndoReason.VOICE_INSERT, undoLabel)) return
                    text
                } else {
                    onRecordEditorUndo("", formatted, UndoReason.VOICE_INSERT, undoLabel)
                    onRefreshContext()
                    formatted.trim()
                }
            } else {
                if (!onCommitTextWithUndo(text, UndoReason.VOICE_INSERT, undoLabel)) return
                text
            }
        } else {
            if (!onCommitTextWithUndo(text, UndoReason.VOICE_INSERT, undoLabel)) return
            text
        }
        lastDictatedBlockText = committedText
        val rawToAttach = VoiceCoordinatorCore.resolveRawTranscriptToAttach(rawTranscript, committedText)
        if (rawToAttach != null) {
            lastRawTranscriptForUndo = rawToAttach
            onAttachRawTranscript(rawToAttach)
        } else {
            lastRawTranscriptForUndo = ""
        }
        voiceController.recordInsertionTiming()
        val snapshot = editorSnapshotProvider()
        captureVoiceCommitSnapshot(committedText, prefs, snapshot)
        statsStoreProvider().recordVoiceDictation(committedText.length, snapshot.privateEditor || prefs.incognitoMode)
        lastVoiceInsertedWords = VoiceCoordinatorCore.extractVoiceInsertedWords(committedText)
        if (snapshot.languageToolsAllowed) {
            dictionaryStoreProvider().recordTextBatch(
                text = committedText,
                learningEnabled = prefs.learningEnabled,
                incognito = prefs.incognitoMode,
                locale = prefs.activeLocale,
                appPackage = if (prefs.perAppLearningEnabled) snapshot.packageName else null
            )
        }
    }

    private fun deletePreviousSentence(de: Boolean) {
        val ic = connectionProvider() ?: return
        val snapshot = ic.safeGetSurroundingSnapshot(beforeChars = 600, afterChars = 0)
        val deleted = VoiceCoordinatorCore.findPreviousSentenceDeleteText(snapshot.before, snapshot.selected) ?: return
        if (!ic.safeDeleteBeforeText(deleted)) return
        onRecordEditorUndo(
            deleted,
            "",
            UndoReason.BULK_DELETE,
            if (de) "Satz wiederherstellen" else "Restore sentence"
        )
        onRefreshContext()
    }

    private fun applyVoiceTextReplacement(targetText: String, replacementText: String, de: Boolean) {
        val connection = connectionProvider() ?: return
        val target = resolveEditTarget(useLastBlockFirst = true, useSelection = false) ?: return
        val updated = com.tapwing.keyboard.voice.VoiceEditCommandParser.applyReplacement(
            existingText = target.text,
            target = targetText,
            replacement = replacementText
        )
        if (updated == null) {
            voiceController.finishExternalProcessing(VoiceCoordinatorCore.resolveVoiceNotFoundMessage(targetText, de))
            return
        }
        if (target.replace(connection, updated)) {
            if (lastDictatedBlockText == target.text) {
                lastDictatedBlockText = updated
            }
            val prefs = voicePrefs ?: prefsProvider()
            val snapshot = editorSnapshotProvider()
            voiceCommitDiffTracker.updateCommittedText(
                expectedOriginal = target.text,
                updatedText = updated,
                editorGeneration = snapshot.generation,
                learningEnabled = prefs.learningEnabled,
                incognitoMode = prefs.incognitoMode,
                privateEditor = snapshot.privateEditor,
                languageToolsAllowed = snapshot.languageToolsAllowed
            )
            onRecordEditorUndo(
                target.text,
                updated,
                UndoReason.AI_REWRITE,
                if (de) "$targetText → $replacementText · Rückgängig" else "$targetText → $replacementText · Undo"
            )
            onRefreshContext()
        }
    }

    private fun clearWholeFieldWithUndo(de: Boolean) {
        val connection = connectionProvider() ?: return
        val target = connection.readWritingTarget(useSelection = false) ?: return
        if (target.text.isEmpty() || !target.replace(connection, "")) return
        lastDictatedBlockText = ""
        voiceCommitDiffTracker.clear()
        onRecordEditorUndo(
            target.text,
            "",
            UndoReason.BULK_DELETE,
            if (de) "Text wiederherstellen" else "Restore text"
        )
        onRefreshContext()
    }

    companion object {
        /**
         * Collects non-sensitive custom vocabulary terms from [AdaptiveDictionaryStore] and
         * non-sensitive [PersonalProfile] fields (first/last name, company, city) when not
         * in incognito or private editor mode. Never exposes passwords, OTPs, emails, phones, or addresses.
         */
        internal fun buildCustomVoiceVocabulary(
            prefs: TapwingPrefs,
            privateEditor: Boolean,
            dictionaryStore: AdaptiveDictionaryStore,
            appPackage: String?
        ): Set<String> {
            if (prefs.incognitoMode || privateEditor) return emptySet()
            val out = LinkedHashSet<String>(36)
            val seenLower = HashSet<String>(36)
            fun addUnique(raw: String) {
                val clean = raw.trim()
                if (clean.length in 2..36 && clean.any(Char::isLetter) && seenLower.add(clean.lowercase())) {
                    out += clean
                }
            }
            // Personal profile names and explicit custom hotwords always rank strictly ahead of generic learned words.
            val profile = prefs.personalProfile
            listOf(profile.firstName, profile.lastName, profile.company, profile.city).forEach(::addUnique)
            dictionaryStore.topCustomHotwordsForVoice(limit = 24).forEach(::addUnique)
            dictionaryStore.topVocabularyForVoice(appPackage = appPackage, limit = 24).forEach(::addUnique)
            return out
        }

        /**
         * Aligns cleanup provider routing with the resolved [VoiceEngineTierSelector] tier chain:
         * - LOCAL_BASIC forces pure rule-only cleanup (no LLM or cloud calls)
         * - LOCAL_PLUS / GEMINI_NANO enables on-device AI cleanup when selected
         * - Offline/unconsented cloud cleanup downgrades directly to local LLM or rules without network wait
         */
        internal fun applyVoiceTierToCleanupPrefs(
            prefs: TapwingPrefs,
            tierChain: List<ResolvedVoiceTier>,
            hasInstalledLocalLlm: Boolean
        ): TapwingPrefs {
            if (prefs.voiceEngineTier == VoiceEngineTierPreference.LOCAL_BASIC) {
                return prefs.copy(
                    voiceAiPolish = false,
                    cleanupProvider = AiProviderType.LOCAL_RULES,
                    cleanupFallbackProvider = AiProviderType.LOCAL_RULES
                )
            }
            val topTier = tierChain.firstOrNull() ?: ResolvedVoiceTier.LOCAL_BASIC
            var resolved = prefs

            if (resolved.cleanupProvider in WritingToolsEngine.CLOUD_PROVIDERS &&
                ResolvedVoiceTier.CLOUD !in tierChain
            ) {
                val localFallback = if (hasInstalledLocalLlm && ResolvedVoiceTier.LOCAL_PLUS in tierChain) {
                    AiProviderType.LOCAL_LLM
                } else if (ResolvedVoiceTier.GEMINI_NANO in tierChain) {
                    AiProviderType.GEMINI_NANO
                } else {
                    AiProviderType.LOCAL_RULES
                }
                resolved = resolved.copy(
                    cleanupProvider = localFallback,
                    cleanupFallbackProvider = AiProviderType.LOCAL_RULES
                )
            } else if (resolved.voiceAiPolish && resolved.cleanupProvider == AiProviderType.LOCAL_RULES) {
                when (topTier) {
                    ResolvedVoiceTier.LOCAL_PLUS -> if (hasInstalledLocalLlm) {
                        resolved = resolved.copy(
                            cleanupProvider = AiProviderType.LOCAL_LLM,
                            cleanupFallbackProvider = AiProviderType.LOCAL_RULES
                        )
                    }
                    ResolvedVoiceTier.GEMINI_NANO -> {
                        resolved = resolved.copy(
                            cleanupProvider = AiProviderType.GEMINI_NANO,
                            cleanupFallbackProvider = if (hasInstalledLocalLlm) AiProviderType.LOCAL_LLM else AiProviderType.LOCAL_RULES
                        )
                    }
                    else -> Unit
                }
            }
            return resolved
        }
    }
}
