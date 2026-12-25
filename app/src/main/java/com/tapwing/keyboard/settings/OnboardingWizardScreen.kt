// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * Pure JVM-testable 3-step beginner setup state machine:
 * 1) Enable Tapwing (with pre-warning privacy explainer before system settings)
 * -> 2) Select Tapwing -> 3) Ready + optional 1-click offline voice model.
 */
internal object OnboardingFlow {
    const val TOTAL_STEPS: Int = 3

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

    fun recommendedBeginnerVoiceModel(locale: String): LocalModelSpec =
        LocalModelCatalog.curatedPrimarySpeechModels(locale).firstOrNull()
            ?: LocalModelCatalog.recommendedSherpa()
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
    var testDraft by remember { mutableStateOf("") }
    val modelStates by modelManager.states.collectAsState()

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
                            testDraft = testDraft,
                            onTestDraftChange = { testDraft = it },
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
                    TextButton(onClick = { step++ }) {
                        Text(stringResource(R.string.onboarding_skip_step))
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
    AppleSectionFooter(stringResource(R.string.onboarding_step1_privacy_note))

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

@Composable
private fun WizardReadyStep(
    prefs: TapwingPrefs,
    modelStates: Map<String, ModelInstallState>,
    modelManager: LocalModelManager,
    testDraft: String,
    onTestDraftChange: (String) -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val recommended = remember(prefs.activeLocale) {
        OnboardingFlow.recommendedBeginnerVoiceModel(prefs.activeLocale)
    }
    val modelState = modelStates[recommended.id] ?: ModelInstallState.NotInstalled
    val isDe = KeyboardLocales.baseLang(prefs.appUiLocale.takeUnless { it == "system" } ?: prefs.activeLocale) == "de"

    WizardHeaderBlock(
        icon = Icons.Rounded.Mic,
        title = stringResource(R.string.onboarding_ready_title),
        subtitle = stringResource(R.string.onboarding_step3_desc)
    )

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
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = recommended.displayName.substringBefore(" ("),
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp
            )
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

    OutlinedTextField(
        value = testDraft,
        onValueChange = onTestDraftChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.onboarding_test_field_label)) },
        placeholder = { Text(stringResource(R.string.onboarding_test_field_hint)) },
        shape = RoundedCornerShape(16.dp)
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
