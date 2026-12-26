// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.delay
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.ui.theme.pixelCanvasColor

internal enum class OnboardingStep {
    ENABLE_KEYBOARD,
    SELECT_KEYBOARD,
    READY
}

internal enum class EnableKeyboardExplainerState {
    NOT_SHOWN,
    VISIBLE,
    CONFIRMED
}

internal enum class EnableKeyboardAction {
    SHOW_PRIVACY_EXPLAINER,
    OPEN_SYSTEM_SETTINGS
}

internal enum class PlaygroundPrompt {
    SWIPE_OR_TYPE,
    DICTATE_SELF_CORRECTION
}

internal enum class PlaygroundStatus {
    IDLE,
    RUNNING,
    COMPLETED
}

internal data class PlaygroundState(
    val status: PlaygroundStatus = PlaygroundStatus.IDLE,
    val activePrompt: PlaygroundPrompt = PlaygroundPrompt.SWIPE_OR_TYPE,
    val completedPrompts: Set<PlaygroundPrompt> = emptySet(),
    val startedAtMs: Long? = null,
    val remainingSeconds: Int = OnboardingPlayground.DURATION_SECONDS,
    val swipeDraft: String = "",
    val dictationDraft: String = "",
    val isReadyToFinish: Boolean = false
) {
    fun draftFor(prompt: PlaygroundPrompt): String = when (prompt) {
        PlaygroundPrompt.SWIPE_OR_TYPE -> swipeDraft
        PlaygroundPrompt.DICTATE_SELF_CORRECTION -> dictationDraft
    }
}

/**
 * Pure JVM-testable 15-second guided playground state and timer model for Step 3 (READY).
 * All transitions accept an explicit monotonic timestamp (`nowMs`) so tests can drive time
 * deterministically with a fake clock.
 */
internal object OnboardingPlayground {
    const val DURATION_SECONDS: Int = 15
    const val DURATION_MS: Long = DURATION_SECONDS * 1_000L

    fun start(state: PlaygroundState, nowMs: Long): PlaygroundState =
        if (state.status == PlaygroundStatus.COMPLETED) {
            PlaygroundState(
                status = PlaygroundStatus.RUNNING,
                activePrompt = PlaygroundPrompt.SWIPE_OR_TYPE,
                startedAtMs = nowMs,
                remainingSeconds = DURATION_SECONDS
            )
        } else {
            state.copy(
                status = PlaygroundStatus.RUNNING,
                startedAtMs = state.startedAtMs ?: nowMs,
                remainingSeconds = if (state.status == PlaygroundStatus.IDLE) {
                    DURATION_SECONDS
                } else {
                    state.remainingSeconds
                },
                isReadyToFinish = false
            )
        }

    fun tick(state: PlaygroundState, nowMs: Long): PlaygroundState {
        if (state.status != PlaygroundStatus.RUNNING) return state
        val startedAt = state.startedAtMs ?: return state
        val elapsedMs = (nowMs - startedAt).coerceAtLeast(0L)
        val remainingMs = (DURATION_MS - elapsedMs).coerceAtLeast(0L)
        val remainingSeconds = ((remainingMs + 999L) / 1_000L).toInt().coerceIn(0, DURATION_SECONDS)
        return if (remainingMs == 0L) {
            state.copy(
                status = PlaygroundStatus.COMPLETED,
                remainingSeconds = 0,
                isReadyToFinish = true
            )
        } else {
            state.copy(remainingSeconds = remainingSeconds)
        }
    }

    fun selectPrompt(
        state: PlaygroundState,
        prompt: PlaygroundPrompt,
        nowMs: Long
    ): PlaygroundState {
        val base = when (state.status) {
            PlaygroundStatus.IDLE -> start(state, nowMs)
            PlaygroundStatus.RUNNING -> tick(state, nowMs)
            PlaygroundStatus.COMPLETED -> state
        }
        return base.copy(activePrompt = prompt)
    }

    fun updateDraft(
        state: PlaygroundState,
        prompt: PlaygroundPrompt,
        text: String,
        nowMs: Long
    ): PlaygroundState {
        val base = when {
            state.status == PlaygroundStatus.IDLE && text.isNotEmpty() -> start(state, nowMs)
            state.status == PlaygroundStatus.RUNNING -> tick(state, nowMs)
            else -> state
        }
        return when (prompt) {
            PlaygroundPrompt.SWIPE_OR_TYPE -> base.copy(swipeDraft = text)
            PlaygroundPrompt.DICTATE_SELF_CORRECTION -> base.copy(dictationDraft = text)
        }
    }

    fun completePrompt(
        state: PlaygroundState,
        prompt: PlaygroundPrompt,
        nowMs: Long
    ): PlaygroundState {
        val base = when (state.status) {
            PlaygroundStatus.IDLE -> start(state, nowMs)
            PlaygroundStatus.RUNNING -> tick(state, nowMs)
            PlaygroundStatus.COMPLETED -> state
        }
        val completed = base.completedPrompts + prompt
        val nextIncomplete = PlaygroundPrompt.entries.firstOrNull { it !in completed }
        return if (nextIncomplete == null) {
            base.copy(
                status = PlaygroundStatus.COMPLETED,
                completedPrompts = completed,
                remainingSeconds = 0,
                isReadyToFinish = true
            )
        } else {
            base.copy(
                completedPrompts = completed,
                activePrompt = nextIncomplete
            )
        }
    }

    fun reset(): PlaygroundState = PlaygroundState()

    fun elapsedProgress(state: PlaygroundState): Float = when (state.status) {
        PlaygroundStatus.IDLE -> 0f
        PlaygroundStatus.COMPLETED -> 1f
        PlaygroundStatus.RUNNING ->
            ((DURATION_SECONDS - state.remainingSeconds).toFloat() / DURATION_SECONDS.toFloat())
                .coerceIn(0f, 1f)
    }
}

/**
 * Pure JVM-testable 3-step beginner setup state machine:
 * 1) Enable Tapwing (with pre-warning privacy explainer before system settings)
 * -> 2) Select Tapwing -> 3) Ready + optional 1-click offline voice model.
 */
internal object OnboardingFlow {
    const val TOTAL_STEPS: Int = 3
    const val DEFAULT_ASSUMED_RAM_GB: Int = 4

    private val RECOMMENDED_SPEECH_MODEL_COMPARATOR: Comparator<LocalModelSpec> =
        compareByDescending<LocalModelSpec> { it.kind.isSherpa }
            .thenByDescending { it.nativePunctuation }
            .thenByDescending { it.minRamGb }
            .thenBy { if (it.supportedLanguages.isEmpty()) Int.MAX_VALUE else it.supportedLanguages.size }
            .thenByDescending { it.isRecommended }
            .thenBy { it.approxSizeMb }
            .thenBy { it.id }

    /**
     * Pure JVM-testable selection of the best local speech model for [totalRamGb] and
     * [languageCode] using only metadata from [models] (e.g. [LocalModelCatalog.speechModels]).
     * Never returns a non-speech model or a model whose `minRamGb` exceeds [totalRamGb].
     */
    fun selectRecommendedSpeechModel(
        models: List<LocalModelSpec>,
        totalRamGb: Int,
        languageCode: String
    ): LocalModelSpec? {
        if (totalRamGb <= 0) return null
        val withinRamBudget = models.filter { it.kind.isSpeechModel && it.minRamGb <= totalRamGb }
        if (withinRamBudget.isEmpty()) return null
        val matchingLocale = withinRamBudget.filter { it.supportsLocale(languageCode) }
        if (matchingLocale.isEmpty()) return null
        return matchingLocale.minWithOrNull(RECOMMENDED_SPEECH_MODEL_COMPARATOR)
    }

    fun resolveInitialStep(imeEnabled: Boolean, imeSelected: Boolean): OnboardingStep = when {
        imeEnabled && imeSelected -> OnboardingStep.READY
        imeEnabled -> OnboardingStep.SELECT_KEYBOARD
        else -> OnboardingStep.ENABLE_KEYBOARD
    }

    fun resolveAutoAdvanceStep(
        current: OnboardingStep,
        imeEnabled: Boolean,
        imeSelected: Boolean
    ): OnboardingStep = when (current) {
        OnboardingStep.ENABLE_KEYBOARD -> when {
            imeEnabled && imeSelected -> OnboardingStep.READY
            imeEnabled -> OnboardingStep.SELECT_KEYBOARD
            else -> OnboardingStep.ENABLE_KEYBOARD
        }
        OnboardingStep.SELECT_KEYBOARD -> if (imeSelected) OnboardingStep.READY else OnboardingStep.SELECT_KEYBOARD
        OnboardingStep.READY -> OnboardingStep.READY
    }

    fun resolveEnableKeyboardClick(
        imeEnabled: Boolean,
        explainerState: EnableKeyboardExplainerState
    ): EnableKeyboardAction = when {
        imeEnabled || explainerState == EnableKeyboardExplainerState.CONFIRMED ->
            EnableKeyboardAction.OPEN_SYSTEM_SETTINGS
        else -> EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER
    }

    fun onEnableKeyboardClick(
        imeEnabled: Boolean,
        explainerState: EnableKeyboardExplainerState
    ): Pair<EnableKeyboardExplainerState, EnableKeyboardAction> =
        when (resolveEnableKeyboardClick(imeEnabled, explainerState)) {
            EnableKeyboardAction.OPEN_SYSTEM_SETTINGS ->
                explainerState to EnableKeyboardAction.OPEN_SYSTEM_SETTINGS
            EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER ->
                EnableKeyboardExplainerState.VISIBLE to EnableKeyboardAction.SHOW_PRIVACY_EXPLAINER
        }

    fun onConfirmPrivacyExplainer(
        explainerState: EnableKeyboardExplainerState
    ): Pair<EnableKeyboardExplainerState, EnableKeyboardAction?> =
        if (explainerState == EnableKeyboardExplainerState.VISIBLE) {
            EnableKeyboardExplainerState.CONFIRMED to EnableKeyboardAction.OPEN_SYSTEM_SETTINGS
        } else {
            explainerState to null
        }

    fun onDismissPrivacyExplainer(): EnableKeyboardExplainerState =
        EnableKeyboardExplainerState.NOT_SHOWN

    fun recommendedBeginnerVoiceModel(
        locale: String,
        totalRamGb: Int = DEFAULT_ASSUMED_RAM_GB
    ): LocalModelSpec =
        selectRecommendedSpeechModel(
            models = LocalModelCatalog.speechModels,
            totalRamGb = totalRamGb,
            languageCode = locale
        ) ?: LocalModelCatalog.recommendedWhisper()
}

@Composable
internal fun OnboardingWizardScreen(
    prefs: TapwingPrefs,
    imeEnabled: Boolean,
    imeSelected: Boolean,
    modelManager: LocalModelManager,
    onOpenImeSystemSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit,
    onFinish: () -> Unit
) {
    var step by rememberSaveable {
        mutableIntStateOf(OnboardingFlow.resolveInitialStep(imeEnabled, imeSelected).ordinal)
    }
    var privacyExplainerOrdinal by rememberSaveable {
        mutableIntStateOf(EnableKeyboardExplainerState.NOT_SHOWN.ordinal)
    }
    val privacyExplainerState = EnableKeyboardExplainerState.entries.getOrElse(privacyExplainerOrdinal) {
        EnableKeyboardExplainerState.NOT_SHOWN
    }
    var playgroundState by remember { mutableStateOf(PlaygroundState()) }
    val modelStates by modelManager.states.collectAsState()
    val monotonicClockMs = remember { { System.nanoTime() / 1_000_000L } }

    LaunchedEffect(imeEnabled, imeSelected) {
        val currentStep = OnboardingStep.entries.getOrElse(step) { OnboardingStep.ENABLE_KEYBOARD }
        val next = OnboardingFlow.resolveAutoAdvanceStep(currentStep, imeEnabled, imeSelected)
        if (next.ordinal != step) {
            step = next.ordinal
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = pixelCanvasColor()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.onboarding_step_fmt, step + 1, OnboardingFlow.TOTAL_STEPS),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onFinish) {
                    Text(stringResource(R.string.onboarding_skip_all))
                }
            }

            LinearProgressIndicator(
                progress = { (step + 1) / OnboardingFlow.TOTAL_STEPS.toFloat() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                strokeCap = StrokeCap.Round
            )

            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                label = "onboardingStep"
            ) { currentIdx ->
                val currentStep = OnboardingStep.entries.getOrElse(currentIdx) { OnboardingStep.ENABLE_KEYBOARD }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (currentStep) {
                        OnboardingStep.ENABLE_KEYBOARD -> WizardEnableKeyboardStep(
                            imeEnabled = imeEnabled,
                            showPrivacyExplainer = !imeEnabled &&
                                privacyExplainerState == EnableKeyboardExplainerState.VISIBLE,
                            onEnableClick = {
                                val (nextState, action) = OnboardingFlow.onEnableKeyboardClick(
                                    imeEnabled = imeEnabled,
                                    explainerState = privacyExplainerState
                                )
                                privacyExplainerOrdinal = nextState.ordinal
                                if (action == EnableKeyboardAction.OPEN_SYSTEM_SETTINGS) {
                                    onOpenImeSystemSettings()
                                }
                            },
                            onConfirmPrivacyExplainer = {
                                val (nextState, action) = OnboardingFlow.onConfirmPrivacyExplainer(
                                    privacyExplainerState
                                )
                                privacyExplainerOrdinal = nextState.ordinal
                                if (action == EnableKeyboardAction.OPEN_SYSTEM_SETTINGS) {
                                    onOpenImeSystemSettings()
                                }
                            },
                            onDismissPrivacyExplainer = {
                                privacyExplainerOrdinal = OnboardingFlow.onDismissPrivacyExplainer().ordinal
                            }
                        )
                        OnboardingStep.SELECT_KEYBOARD -> WizardSelectKeyboardStep(
                            imeSelected = imeSelected,
                            onShowImePicker = onShowImePicker
                        )
                        OnboardingStep.READY -> WizardReadyStep(
                            prefs = prefs,
                            modelStates = modelStates,
                            modelManager = modelManager,
                            playgroundState = playgroundState,
                            monotonicClockMs = monotonicClockMs,
                            onPlaygroundStateChange = { playgroundState = it },
                            onUpdatePrefs = onUpdatePrefs
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { step-- },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(stringResource(R.string.onboarding_back))
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (step < OnboardingFlow.TOTAL_STEPS - 1) {
                    val stepSatisfied = (step == 0 && imeEnabled) || (step == 1 && imeSelected)
                    if (!stepSatisfied) {
                        TextButton(onClick = { step++ }) {
                            Text(stringResource(R.string.onboarding_skip_step))
                        }
                    }
                    Button(
                        onClick = { step++ },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(stringResource(R.string.onboarding_next))
                    }
                } else {
                    Button(
                        onClick = onFinish,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(stringResource(R.string.onboarding_finish))
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardHeaderBlock(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(12.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun WizardEnableKeyboardStep(
    imeEnabled: Boolean,
    showPrivacyExplainer: Boolean,
    onEnableClick: () -> Unit,
    onConfirmPrivacyExplainer: () -> Unit,
    onDismissPrivacyExplainer: () -> Unit
) {
    WizardHeaderBlock(
        icon = Icons.Rounded.Keyboard,
        title = stringResource(R.string.onboarding_step1_title),
        subtitle = stringResource(R.string.onboarding_step1_desc)
    )
    PreWarningPrivacyExplainerCard()
    AppleGroupedSurface {
        MinimalActionRow(
            title = if (imeEnabled) {
                stringResource(R.string.onboarding_ime_enabled_done)
            } else {
                stringResource(R.string.setup_enable_tapwing)
            },
            textColor = if (imeEnabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            onClick = onEnableClick
        )
    }

    if (showPrivacyExplainer) {
        PreWarningPrivacyExplainerDialog(
            onConfirm = onConfirmPrivacyExplainer,
            onDismiss = onDismissPrivacyExplainer
        )
    }
}

@Composable
private fun PreWarningPrivacyExplainerCard() {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.semantics { heading() }
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = stringResource(R.string.onboarding_privacy_card_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            PrivacyExplainerContent()
        }
    }
}

@Composable
private fun PreWarningPrivacyExplainerDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        icon = {
            Icon(
                imageVector = Icons.Rounded.VerifiedUser,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = stringResource(R.string.onboarding_privacy_explainer_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PrivacyExplainerContent()
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.onboarding_privacy_explainer_cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(stringResource(R.string.onboarding_privacy_explainer_continue))
            }
        }
    )
}

@Composable
private fun PrivacyExplainerContent() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.onboarding_privacy_android_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    text = stringResource(R.string.onboarding_privacy_android_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    lineHeight = 18.sp
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.onboarding_privacy_tapwing_title),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() }
        )
        PrivacyContrastRow(
            icon = Icons.Rounded.PhoneAndroid,
            text = stringResource(R.string.onboarding_privacy_point_local)
        )
        PrivacyContrastRow(
            icon = Icons.Rounded.VisibilityOff,
            text = stringResource(R.string.onboarding_privacy_point_tracking)
        )
        PrivacyContrastRow(
            icon = Icons.Rounded.Lock,
            text = stringResource(R.string.onboarding_privacy_point_sensitive)
        )
        PrivacyContrastRow(
            icon = Icons.Rounded.CloudOff,
            text = stringResource(R.string.onboarding_privacy_point_cloud)
        )
    }
}

@Composable
private fun PrivacyContrastRow(
    icon: ImageVector,
    text: String
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp
        )
    }
}

@Composable
private fun WizardSelectKeyboardStep(
    imeSelected: Boolean,
    onShowImePicker: () -> Unit
) {
    WizardHeaderBlock(
        icon = Icons.Rounded.Keyboard,
        title = stringResource(R.string.onboarding_select_title),
        subtitle = stringResource(R.string.setup_select_tapwing)
    )
    AppleGroupedSurface {
        MinimalActionRow(
            title = if (imeSelected) {
                stringResource(R.string.onboarding_ime_selected_done)
            } else {
                stringResource(R.string.setup_select_tapwing)
            },
            textColor = if (imeSelected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            onClick = onShowImePicker
        )
    }
    AppleSectionFooter(stringResource(R.string.onboarding_step4_no_cloud_default))
}

private fun queryDeviceTotalRamGb(context: Context): Int {
    val am = context.getSystemService(ActivityManager::class.java) ?: return OnboardingFlow.DEFAULT_ASSUMED_RAM_GB
    val memInfo = ActivityManager.MemoryInfo()
    am.getMemoryInfo(memInfo)
    if (memInfo.totalMem <= 0L) return OnboardingFlow.DEFAULT_ASSUMED_RAM_GB
    return ((memInfo.totalMem + 512L * 1024L * 1024L) / (1024L * 1024L * 1024L))
        .toInt()
        .coerceAtLeast(1)
}

@Composable
private fun WizardReadyStep(
    prefs: TapwingPrefs,
    modelStates: Map<String, ModelInstallState>,
    modelManager: LocalModelManager,
    playgroundState: PlaygroundState,
    monotonicClockMs: () -> Long,
    onPlaygroundStateChange: (PlaygroundState) -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val totalRamGb = remember(context) { queryDeviceTotalRamGb(context) }
    val recommended = remember(prefs.activeLocale, totalRamGb) {
        OnboardingFlow.selectRecommendedSpeechModel(
            models = LocalModelCatalog.speechModels,
            totalRamGb = totalRamGb,
            languageCode = prefs.activeLocale
        )
    }
    val isDe = KeyboardLocales.baseLang(prefs.appUiLocale.takeUnless { it == "system" } ?: prefs.activeLocale) == "de"

    WizardHeaderBlock(
        icon = Icons.Rounded.Mic,
        title = stringResource(R.string.onboarding_ready_title),
        subtitle = stringResource(R.string.onboarding_step3_desc)
    )

    if (recommended != null) {
        val modelState = modelStates[recommended.id] ?: ModelInstallState.NotInstalled
        val langTag = KeyboardLocales.baseLang(prefs.activeLocale).uppercase(Locale.ROOT)
        val highlightTag = if (isDe) recommended.highlightTagDe else recommended.highlightTagEn
        val reasonLabel = "$langTag · $totalRamGb GB RAM · ~${recommended.approxSizeMb} MB"

        fun startOfflinePackDownload() {
            onUpdatePrefs { current ->
                TapwingPreferencesRepository.applyConsumerProcessingMode(
                    current.copy(selectedWhisperModelId = recommended.id),
                    VoiceProcessingMode.OFFLINE_ONLY
                )
            }
            modelManager.startDownload(recommended)
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = stringResource(R.string.voice_profile_recommended_tag),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = reasonLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = recommended.displayName.substringBefore(" ("),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier.semantics { heading() }
                )
                if (highlightTag.isNotBlank()) {
                    Text(
                        text = highlightTag,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = if (isDe) recommended.summaryDe else recommended.summaryEn,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                when (modelState) {
                    is ModelInstallState.Installed -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = stringResource(R.string.onboarding_model_installed),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    is ModelInstallState.Downloading -> {
                        LinearProgressIndicator(
                            progress = { modelState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            strokeCap = StrokeCap.Round
                        )
                        OutlinedButton(
                            onClick = { modelManager.cancelDownload(recommended.id) },
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(stringResource(R.string.btn_cancel))
                        }
                    }
                    is ModelInstallState.Extracting -> {
                        LinearProgressIndicator(
                            progress = { modelState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            strokeCap = StrokeCap.Round
                        )
                        Text(
                            text = stringResource(R.string.onboarding_model_extracting),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is ModelInstallState.Error -> {
                        Text(
                            text = modelState.message,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(
                            onClick = ::startOfflinePackDownload,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.onboarding_model_download_fmt, recommended.approxSizeMb))
                        }
                    }
                    ModelInstallState.NotInstalled -> {
                        Button(
                            onClick = ::startOfflinePackDownload,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.onboarding_model_download_fmt, recommended.approxSizeMb))
                        }
                    }
                }
            }
        }
    }

    GuidedPlaygroundCard(
        state = playgroundState,
        monotonicClockMs = monotonicClockMs,
        onStateChange = onPlaygroundStateChange
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.CloudOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = stringResource(R.string.onboarding_step4_no_cloud_default),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun GuidedPlaygroundCard(
    state: PlaygroundState,
    monotonicClockMs: () -> Long,
    onStateChange: (PlaygroundState) -> Unit
) {
    val latestState by rememberUpdatedState(state)
    val latestOnStateChange by rememberUpdatedState(onStateChange)

    LaunchedEffect(state.status, state.startedAtMs) {
        if (state.status != PlaygroundStatus.RUNNING) return@LaunchedEffect
        while (true) {
            val current = latestState
            val ticked = OnboardingPlayground.tick(current, monotonicClockMs())
            if (ticked != current) {
                latestOnStateChange(ticked)
            }
            if (ticked.status != PlaygroundStatus.RUNNING) break
            delay(250L)
        }
    }

    val isCompleted = state.status == PlaygroundStatus.COMPLETED
    val timerContentDesc = if (isCompleted) {
        stringResource(R.string.onboarding_playground_done_badge)
    } else {
        pluralStringResource(
            R.plurals.onboarding_playground_timer_cd,
            state.remainingSeconds,
            state.remainingSeconds
        )
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (isCompleted) Icons.Rounded.CheckCircle else Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = if (isCompleted) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.onboarding_playground_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isCompleted) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.semantics { contentDescription = timerContentDesc }
                ) {
                    Text(
                        text = if (isCompleted) {
                            stringResource(R.string.onboarding_playground_done_badge)
                        } else {
                            stringResource(R.string.onboarding_playground_timer_fmt, state.remainingSeconds)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCompleted) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = if (isCompleted) {
                    stringResource(R.string.onboarding_playground_done_subtitle)
                } else {
                    stringResource(R.string.onboarding_playground_subtitle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LinearProgressIndicator(
                progress = { OnboardingPlayground.elapsedProgress(state) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                strokeCap = StrokeCap.Round
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlaygroundPromptChip(
                    label = stringResource(R.string.onboarding_playground_prompt1_tab),
                    icon = Icons.Rounded.Swipe,
                    isSelected = state.activePrompt == PlaygroundPrompt.SWIPE_OR_TYPE,
                    isDone = PlaygroundPrompt.SWIPE_OR_TYPE in state.completedPrompts,
                    onClick = {
                        onStateChange(
                            OnboardingPlayground.selectPrompt(
                                state = state,
                                prompt = PlaygroundPrompt.SWIPE_OR_TYPE,
                                nowMs = monotonicClockMs()
                            )
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                PlaygroundPromptChip(
                    label = stringResource(R.string.onboarding_playground_prompt2_tab),
                    icon = Icons.Rounded.Mic,
                    isSelected = state.activePrompt == PlaygroundPrompt.DICTATE_SELF_CORRECTION,
                    isDone = PlaygroundPrompt.DICTATE_SELF_CORRECTION in state.completedPrompts,
                    onClick = {
                        onStateChange(
                            OnboardingPlayground.selectPrompt(
                                state = state,
                                prompt = PlaygroundPrompt.DICTATE_SELF_CORRECTION,
                                nowMs = monotonicClockMs()
                            )
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            val isSwipePrompt = state.activePrompt == PlaygroundPrompt.SWIPE_OR_TYPE
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isSwipePrompt) {
                            stringResource(R.string.onboarding_playground_prompt1_title)
                        } else {
                            stringResource(R.string.onboarding_playground_prompt2_title)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = if (isSwipePrompt) {
                            stringResource(R.string.onboarding_playground_prompt1_body)
                        } else {
                            stringResource(R.string.onboarding_playground_prompt2_body)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (isSwipePrompt) {
                                stringResource(R.string.onboarding_playground_prompt1_sample)
                            } else {
                                stringResource(R.string.onboarding_playground_prompt2_sample)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = state.draftFor(state.activePrompt),
                onValueChange = { updated ->
                    onStateChange(
                        OnboardingPlayground.updateDraft(
                            state = state,
                            prompt = state.activePrompt,
                            text = updated,
                            nowMs = monotonicClockMs()
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.onboarding_test_field_label)) },
                placeholder = {
                    Text(
                        if (isSwipePrompt) {
                            stringResource(R.string.onboarding_playground_prompt1_hint)
                        } else {
                            stringResource(R.string.onboarding_playground_prompt2_hint)
                        }
                    )
                },
                shape = RoundedCornerShape(16.dp)
            )

            if (isCompleted) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.onboarding_playground_completed_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                text = stringResource(R.string.onboarding_playground_completed_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (state.status) {
                    PlaygroundStatus.IDLE -> TextButton(
                        onClick = {
                            onStateChange(OnboardingPlayground.start(state, monotonicClockMs()))
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.onboarding_playground_start))
                    }
                    PlaygroundStatus.RUNNING, PlaygroundStatus.COMPLETED -> TextButton(
                        onClick = {
                            onStateChange(OnboardingPlayground.reset())
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.onboarding_playground_restart))
                    }
                }

                if (!isCompleted) {
                    FilledTonalButton(
                        onClick = {
                            onStateChange(
                                OnboardingPlayground.completePrompt(
                                    state = state,
                                    prompt = state.activePrompt,
                                    nowMs = monotonicClockMs()
                                )
                            )
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            if (isSwipePrompt) {
                                stringResource(R.string.onboarding_playground_prompt1_next)
                            } else {
                                stringResource(R.string.onboarding_playground_prompt2_done)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaygroundPromptChip(
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    isDone: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = when {
            isSelected -> MaterialTheme.colorScheme.primaryContainer
            isDone -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
            else -> MaterialTheme.colorScheme.surface
        },
        border = if (isSelected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier
            .semantics {
                role = Role.Tab
                selected = isSelected
            }
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (isDone) Icons.Rounded.CheckCircle else icon,
                contentDescription = null,
                tint = when {
                    isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                    isDone -> MaterialTheme.colorScheme.onTertiaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = when {
                    isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                    isDone -> MaterialTheme.colorScheme.onTertiaryContainer
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
