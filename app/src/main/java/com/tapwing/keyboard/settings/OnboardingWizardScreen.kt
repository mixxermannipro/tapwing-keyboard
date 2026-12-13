// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.app.ActivityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ui.theme.pixelCanvasColor
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.voice.DictationSetupAdvisor

private const val TOTAL_WIZARD_STEPS = 4

@OptIn(ExperimentalLayoutApi::class)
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
    val context = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    var testDraft by remember { mutableStateOf("") }
    val modelStates by modelManager.states.collectAsState()
    val totalRamGb = remember(context) {
        runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(info)
            ((info.totalMem + (512L * 1024L * 1024L)) / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(2)
        }.getOrDefault(4)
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
                    text = stringResource(R.string.onboarding_step_fmt, step + 1, TOTAL_WIZARD_STEPS),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onFinish) {
                    Text(stringResource(R.string.onboarding_skip_all))
                }
            }

            LinearProgressIndicator(
                progress = { (step + 1) / TOTAL_WIZARD_STEPS.toFloat() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                strokeCap = StrokeCap.Round
            )

            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                label = "onboardingStep"
            ) { currentStep ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    when (currentStep) {
                        0 -> WizardEnableStep(
                            imeEnabled = imeEnabled,
                            imeSelected = imeSelected,
                            onOpenImeSystemSettings = onOpenImeSystemSettings,
                            onShowImePicker = onShowImePicker
                        )
                        1 -> WizardLanguagesStep(
                            prefs = prefs,
                            onUpdatePrefs = onUpdatePrefs
                        )
                        2 -> WizardDictationStep(
                            prefs = prefs,
                            totalRamGb = totalRamGb,
                            modelStates = modelStates,
                            modelManager = modelManager,
                            onUpdatePrefs = onUpdatePrefs
                        )
                        else -> WizardPrivacyAndTestStep(
                            prefs = prefs,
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
                if (step < TOTAL_WIZARD_STEPS - 1) {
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
private fun WizardEnableStep(
    imeEnabled: Boolean,
    imeSelected: Boolean,
    onOpenImeSystemSettings: () -> Unit,
    onShowImePicker: () -> Unit
) {
    WizardHeaderBlock(
        icon = Icons.Rounded.Keyboard,
        title = stringResource(R.string.onboarding_step1_title),
        subtitle = stringResource(R.string.onboarding_step1_desc)
    )
    AppleGroupedSurface {
        MinimalActionRow(
            title = if (imeEnabled) {
                stringResource(R.string.onboarding_ime_enabled_done)
            } else {
                stringResource(R.string.setup_enable_tapwing)
            },
            textColor = if (imeEnabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
            onClick = onOpenImeSystemSettings
        )
        AppleHairlineDivider(startIndent = 16.dp)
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
    AppleSectionFooter(stringResource(R.string.onboarding_step1_privacy_note))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardLanguagesStep(
    prefs: TapwingPrefs,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    WizardHeaderBlock(
        icon = Icons.Rounded.Language,
        title = stringResource(R.string.onboarding_step2_title),
        subtitle = stringResource(R.string.onboarding_step2_desc)
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        KeyboardLocales.allTypingLocales.forEach { spec ->
            val selected = spec.code in prefs.enabledLocales
            FilterChip(
                selected = selected,
                onClick = {
                    onUpdatePrefs { current ->
                        val next = if (selected) {
                            if (current.enabledLocales.size <= 1) current.enabledLocales
                            else current.enabledLocales - spec.code
                        } else {
                            current.enabledLocales + spec.code
                        }
                        val nextActive = if (current.activeLocale in next) current.activeLocale else next.first()
                        current.copy(enabledLocales = next, activeLocale = nextActive)
                    }
                },
                label = {
                    Text("${spec.nativeLabel} (${spec.layoutLabel})", fontSize = 13.sp)
                },
                shape = RoundedCornerShape(999.dp)
            )
        }
    }
}

@Composable
private fun WizardDictationStep(
    prefs: TapwingPrefs,
    totalRamGb: Int,
    modelStates: Map<String, ModelInstallState>,
    modelManager: LocalModelManager,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val recommended = remember(prefs.activeLocale, prefs.voiceMultilingualCodeSwitching, totalRamGb) {
        DictationSetupAdvisor.recommendedLocalStt(
            locale = prefs.activeLocale,
            multilingual = prefs.voiceMultilingualCodeSwitching,
            totalRamGb = totalRamGb
        )
    }
    val state = modelStates[recommended.id] ?: ModelInstallState.NotInstalled
    val isDe = KeyboardLocales.baseLang(prefs.appUiLocale.takeUnless { it == "system" } ?: prefs.activeLocale) == "de"

    WizardHeaderBlock(
        icon = Icons.Rounded.Mic,
        title = stringResource(R.string.onboarding_step3_title),
        subtitle = stringResource(R.string.onboarding_step3_desc)
    )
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
                text = recommended.displayName,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp
            )
            Text(
                text = if (isDe) recommended.summaryDe else recommended.summaryEn,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "~${recommended.approxSizeMb} MB · Offline / On-Device",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            when (state) {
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
                        progress = { state.progress.coerceIn(0f, 1f) },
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
                        progress = { state.progress.coerceIn(0f, 1f) },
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
                        text = state.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = {
                            onUpdatePrefs { it.copy(selectedWhisperModelId = recommended.id) }
                            modelManager.startDownload(recommended)
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.onboarding_model_download_fmt, recommended.approxSizeMb))
                    }
                }
                ModelInstallState.NotInstalled -> {
                    Button(
                        onClick = {
                            onUpdatePrefs { it.copy(selectedWhisperModelId = recommended.id) }
                            modelManager.startDownload(recommended)
                        },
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
    AppleSectionFooter(stringResource(R.string.onboarding_step3_skip_note))
}

@Composable
private fun WizardPrivacyAndTestStep(
    prefs: TapwingPrefs,
    testDraft: String,
    onTestDraftChange: (String) -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    WizardHeaderBlock(
        icon = Icons.Rounded.Lock,
        title = stringResource(R.string.onboarding_step4_title),
        subtitle = stringResource(R.string.onboarding_step4_desc)
    )
    AppleGroupedSurface {
        MinimalToggleRow(
            title = stringResource(R.string.onboarding_offline_dictation_only),
            checked = prefs.voiceProcessingMode == VoiceProcessingMode.OFFLINE_ONLY
        ) { offlineOnly ->
            val mode = if (offlineOnly) VoiceProcessingMode.OFFLINE_ONLY else VoiceProcessingMode.AUTOMATIC
            onUpdatePrefs { TapwingPreferencesRepository.applyConsumerProcessingMode(it, mode) }
        }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalToggleRow(
            title = stringResource(R.string.privacy_learning_toggle),
            checked = prefs.learningEnabled
        ) { v -> onUpdatePrefs { it.copy(learningEnabled = v) } }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalToggleRow(
            title = stringResource(R.string.onboarding_clipboard_toggle),
            checked = prefs.clipboardEnabled
        ) { v -> onUpdatePrefs { it.copy(clipboardEnabled = v) } }
    }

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

    OutlinedTextField(
        value = testDraft,
        onValueChange = onTestDraftChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.onboarding_test_field_label)) },
        placeholder = { Text(stringResource(R.string.onboarding_test_field_hint)) },
        shape = RoundedCornerShape(16.dp)
    )
}
