// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.view.inputmethod.InputConnection
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.ai.WritingToolsEngine
import com.tapwing.keyboard.ai.WritingToolsOutput
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.ui.keyboard.KeyboardPanelMode
import com.tapwing.keyboard.undo.UndoReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class WritingSessionState(
    val sourceText: String = "",
    val output: WritingToolsOutput? = null,
    val isLoading: Boolean = false,
    val activeAction: WritingAction? = null,
    val activeCloudLabel: String? = null
)

/**
 * Pure state coordinator for AI Writing Tools sessions (request generation guarding,
 * cloud-processing badge, privacy provider sanitization, and clean reset/cancellation).
 */
class WritingToolsCoordinator {

    var state: WritingSessionState = WritingSessionState()
        private set

    private var requestGeneration: Long = 0L
    private var writingJob: Job? = null
    private var writingTarget: WritingTarget? = null

    fun beginSession(sourceText: String): WritingSessionState {
        requestGeneration++
        state = WritingSessionState(sourceText = sourceText)
        return state
    }

    fun startAction(action: WritingAction, cloudLabel: String? = null): Long {
        val gen = ++requestGeneration
        state = state.copy(
            isLoading = true,
            activeAction = action,
            activeCloudLabel = cloudLabel
        )
        return gen
    }

    fun updateCloudBadge(generation: Long, cloudLabel: String?) {
        if (generation == requestGeneration) {
            state = state.copy(activeCloudLabel = cloudLabel)
        }
    }

    fun completeAction(generation: Long, result: WritingToolsOutput): Boolean {
        if (generation != requestGeneration) return false
        state = state.copy(
            output = result,
            isLoading = false,
            activeCloudLabel = null
        )
        return true
    }

    fun failAction(generation: Long): Boolean {
        if (generation != requestGeneration) return false
        state = state.copy(
            isLoading = false,
            activeCloudLabel = null
        )
        return true
    }

    fun reset() {
        writingJob?.cancel()
        writingJob = null
        writingTarget = null
        requestGeneration++
        state = WritingSessionState()
    }

    fun openWritingTools(
        prefs: TapwingPrefs,
        languageToolsAllowed: Boolean,
        connectionProvider: () -> InputConnection?,
        onPanelChange: (KeyboardPanelMode) -> Unit,
        onStateSync: () -> Unit
    ) {
        if (!languageToolsAllowed || !prefs.aiWritingToolsEnabled) return
        if (!prefs.aiOnboardingSeen) {
            onPanelChange(KeyboardPanelMode.WRITING_ONBOARDING)
        } else {
            openWritingToolsScreen(languageToolsAllowed, connectionProvider, onPanelChange, onStateSync)
        }
    }

    fun openWritingToolsScreen(
        languageToolsAllowed: Boolean,
        connectionProvider: () -> InputConnection?,
        onPanelChange: (KeyboardPanelMode) -> Unit,
        onStateSync: () -> Unit
    ) {
        if (!languageToolsAllowed) return
        reset()
        val sourceText = connectionProvider()?.readWritingTarget()?.text.orEmpty()
        beginSession(sourceText)
        onStateSync()
        onPanelChange(KeyboardPanelMode.WRITING_TOOLS)
    }

    fun runWritingAction(
        action: WritingAction,
        prefs: TapwingPrefs,
        editorSnapshot: EditorSessionSnapshot,
        scope: CoroutineScope,
        writingToolsEngine: WritingToolsEngine,
        dictionaryStore: AdaptiveDictionaryStore,
        connectionProvider: () -> InputConnection?,
        editorGenerationProvider: () -> Long,
        onStateSync: () -> Unit
    ) {
        if (editorSnapshot.privateEditor || !editorSnapshot.languageToolsAllowed) return
        val target = connectionProvider()?.readWritingTarget() ?: return
        if (target.text.isBlank()) return
        reset()
        writingTarget = target
        beginSession(target.text)

        val capturedEditorGen = editorGenerationProvider()
        val appPkg = if (prefs.perAppLearningEnabled) editorSnapshot.packageName else null
        val processingPrefs = prefs.copy(
            aiProvider = sanitizeProviderForPrivacy(prefs.aiProvider, prefs, editorSnapshot.privateEditor),
            aiFallbackProvider = sanitizeProviderForPrivacy(prefs.aiFallbackProvider, prefs, editorSnapshot.privateEditor)
        )
        val initialCloud = CloudProviderPolicy.badgeLabelFor(processingPrefs.aiProvider)
            .takeIf { CloudProviderPolicy.isCloudProvider(processingPrefs.aiProvider) }
        val actionGen = startAction(action, initialCloud)
        onStateSync()

        if (prefs.perAppLearningEnabled) {
            dictionaryStore.recordAppWritingAction(
                editorSnapshot.packageName,
                action,
                prefs.learningEnabled,
                prefs.incognitoMode
            )
        }
        writingJob = scope.launch {
            try {
                val out = writingToolsEngine.runAction(
                    sourceText = target.text,
                    action = action,
                    prefs = processingPrefs,
                    appPackage = appPkg,
                    onProviderAttempt = { activeProvider ->
                        if (writingTarget === target) {
                            val badge = CloudProviderPolicy.badgeLabelFor(activeProvider)
                                .takeIf { CloudProviderPolicy.isCloudProvider(activeProvider) }
                            updateCloudBadge(actionGen, badge)
                            onStateSync()
                        }
                    }
                )
                if (capturedEditorGen == editorGenerationProvider() && writingTarget === target &&
                    connectionProvider()?.readWritingTarget() == target
                ) {
                    completeAction(actionGen, out)
                } else {
                    failAction(actionGen)
                }
            } catch (ex: Exception) {
                failAction(actionGen)
                throw ex
            } finally {
                if (state.isLoading && writingTarget === target) {
                    failAction(actionGen)
                }
                onStateSync()
            }
        }
    }

    fun applyResult(
        rewritten: String,
        prefs: TapwingPrefs,
        languageToolsAllowed: Boolean,
        connectionProvider: () -> InputConnection?,
        onRecordUndo: (before: String, after: String, reason: UndoReason, label: String) -> Unit,
        onPanelChange: (KeyboardPanelMode) -> Unit,
        onStateSync: () -> Unit,
        onRefreshContext: () -> Unit
    ) {
        if (!languageToolsAllowed || state.output?.rewrittenText != rewritten) return
        val connection = connectionProvider() ?: return
        val target = writingTarget ?: return
        if (!target.replace(connection, rewritten)) {
            openWritingToolsScreen(languageToolsAllowed, connectionProvider, onPanelChange, onStateSync)
            return
        }
        val de = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
        onRecordUndo(
            target.text,
            rewritten,
            UndoReason.AI_REWRITE,
            if (de) "Schreibhilfe rückgängig" else "Undo rewrite"
        )
        reset()
        onStateSync()
        onPanelChange(KeyboardPanelMode.KEYS)
        onRefreshContext()
    }

    companion object {
        fun sanitizeProviderForPrivacy(
            provider: AiProviderType,
            prefs: TapwingPrefs,
            privateEditor: Boolean
        ): AiProviderType {
            if (prefs.incognitoMode || privateEditor) {
                return provider.takeUnless { it in WritingToolsEngine.CLOUD_PROVIDERS } ?: AiProviderType.LOCAL_RULES
            }
            if (CloudProviderPolicy.isCloudProvider(provider) &&
                !CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, provider)
            ) {
                return AiProviderType.LOCAL_RULES
            }
            return provider
        }
    }
}
