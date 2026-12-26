// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import com.tapwing.keyboard.ai.DistributionCapabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.stt.SttPipelineMode
import com.tapwing.keyboard.voice.CloudSpeechProvider
import com.tapwing.keyboard.voice.GeminiLiveDictation

/**
 * Status card, optional BYOK cloud card, and cloud consent dialogs used by [VoiceSettingsScreen].
 */
@Composable
internal fun VoiceReadinessCard(
    dictationReady: Boolean,
    micGranted: Boolean,
    cloudNeedsKey: Boolean,
    usesCloudAudio: Boolean,
    bestInstalledSpec: LocalModelSpec?,
    recommendedForLocale: LocalModelSpec,
    onAllowMic: () -> Unit,
    onDownloadRecommended: () -> Unit
) {
    AppleGroupedSurface {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val missingLocalModel = micGranted && !cloudNeedsKey && bestInstalledSpec == null && !usesCloudAudio
            val showGreenReady = dictationReady && !missingLocalModel
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        if (showGreenReady) Color(0xFF34C759).copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when {
                        showGreenReady -> Icons.Rounded.Check
                        missingLocalModel -> Icons.Rounded.Download
                        else -> Icons.Rounded.Mic
                    },
                    contentDescription = null,
                    tint = if (showGreenReady) Color(0xFF34C759) else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = when {
                        !micGranted -> stringResource(R.string.voice_status_allow_mic)
                        cloudNeedsKey -> stringResource(R.string.voice_status_cloud_key)
                        bestInstalledSpec == null && !usesCloudAudio ->
                            stringResource(R.string.voice_missing_model_title_fmt, recommendedForLocale.displayName)
                        else -> stringResource(R.string.voice_status_ready)
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when {
                        !micGranted -> stringResource(R.string.voice_sub_allow_mic)
                        cloudNeedsKey -> stringResource(R.string.voice_sub_cloud_key)
                        bestInstalledSpec != null -> {
                            val name = bestInstalledSpec.displayName.substringBefore(" (")
                            val speed = bestInstalledSpec.localizedSpeedBadge()
                            if (speed.isNotEmpty()) "$name · $speed" else name
                        }
                        else -> stringResource(R.string.voice_missing_model_desc_fmt, recommendedForLocale.approxSizeMb)
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!micGranted) {
            AppleHairlineDivider(startIndent = 16.dp)
            MinimalActionRow(stringResource(R.string.voice_allow_mic_now), MaterialTheme.colorScheme.primary, onClick = onAllowMic)
        } else if (bestInstalledSpec == null && !usesCloudAudio) {
            AppleHairlineDivider(startIndent = 16.dp)
            MinimalActionRow(
                stringResource(R.string.voice_download_recommended_fmt, recommendedForLocale.approxSizeMb),
                MaterialTheme.colorScheme.primary,
                onClick = onDownloadRecommended
            )
        }
    }
}

@Composable
internal fun VoiceCloudSetupCard(
    prefs: TapwingPrefs,
    useLiveCloud: Boolean,
    activeDictProviderType: AiProviderType,
    dictationProvider: CloudSpeechProvider?,
    keySaved: Boolean,
    onSelectPipelineVariant: (SttPipelineMode) -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenWritingTools: () -> Unit
) {
    AppleGroupedSurface {
        MinimalValueRow(
            stringResource(R.string.voice_dictation_provider),
            if (useLiveCloud) "Gemini Live" else prefs.dictationProvider.localizedLabel()
        )
        val cloudModel = if (useLiveCloud) GeminiLiveDictation.MODEL
        else prefs.dictationModel.ifBlank { AiModelCatalog.defaultAudioModelFor(activeDictProviderType) }
        AiModelReference(activeDictProviderType, cloudModel)
        AppleHairlineDivider(startIndent = 16.dp)
        val pipelineVariantOptions = listOf(
            DropdownOption(SttPipelineMode.TURBO_FREE_CASCADE, stringResource(R.string.stt_mode_turbo_title), stringResource(R.string.stt_mode_turbo_desc)),
            DropdownOption(SttPipelineMode.RAMBLER_DIRECT_AUDIO, stringResource(R.string.stt_mode_direct_title), stringResource(R.string.stt_mode_direct_desc)),
            DropdownOption(SttPipelineMode.CUSTOM_BYOK, stringResource(R.string.stt_mode_custom_title), stringResource(R.string.stt_mode_custom_desc))
        )
        MinimalDropdownRow(
            title = stringResource(R.string.stt_mode_title),
            selectedValue = prefs.sttPipelineMode,
            options = pipelineVariantOptions,
            onSelect = onSelectPipelineVariant
        )
        if (DistributionCapabilities.CLOUD_ENABLED) {
            AppleHairlineDivider(startIndent = 16.dp)
            MinimalActionRow(stringResource(R.string.voice_open_vault), MaterialTheme.colorScheme.primary, onClick = onOpenApiKeys)
        }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalActionRow(stringResource(R.string.voice_choose_models), MaterialTheme.colorScheme.primary, onClick = onOpenWritingTools)
        Text(
            text = stringResource(
                if (!keySaved || dictationProvider == null) R.string.voice_cloud_no_key_footer
                else R.string.voice_cloud_fallback_footer
            ),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
    }
}

@Composable
internal fun VoiceConsentDialogs(
    pendingCloudVoiceConsent: Pair<AiProviderType, VoiceEngineMode>?,
    pendingFallbackCloudConsent: Pair<AiProviderType, (AiProviderType) -> Unit>?,
    pendingCleanupCloudConsent: Pair<AiProviderType, String>?,
    pendingPipelineConsent: Pair<AiProviderType, SttPipelineMode>?,
    localAndroidAvailable: Boolean,
    onDismissCloudVoice: () -> Unit,
    onDismissFallbackCloud: () -> Unit,
    onDismissCleanupCloud: () -> Unit,
    onDismissPipeline: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    pendingCloudVoiceConsent?.let { (targetProv, targetMode) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = onOpenUrl,
                onConfirm = {
                    onDismissCloudVoice()
                    onUpdatePrefs { current ->
                        val withConsent = current.copy(consentedCloudProviders = current.consentedCloudProviders + targetProv.name)
                        if (targetMode == VoiceEngineMode.CLOUD) {
                            DictationModeMapping.applySttMode(withConsent, SimpleSttMode.CLOUD, localAndroidAvailable)
                        } else {
                            DictationModeMapping.applyExpertEngine(withConsent, targetMode)
                        }
                    }
                },
                onDismiss = onDismissCloudVoice
            )
        }
    }
    pendingFallbackCloudConsent?.let { (targetProv, onConfirmed) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = onOpenUrl,
                onConfirm = {
                    onDismissFallbackCloud()
                    onConfirmed(targetProv)
                },
                onDismiss = onDismissFallbackCloud
            )
        }
    }
    pendingCleanupCloudConsent?.let { (targetProv, targetModel) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = onOpenUrl,
                onConfirm = {
                    onDismissCleanupCloud()
                    onUpdatePrefs { current ->
                        DictationModeMapping.applyCleanupMode(
                            prefs = current.copy(consentedCloudProviders = current.consentedCloudProviders + targetProv.name),
                            mode = SimpleCleanupMode.CLOUD,
                            cloudProvider = targetProv,
                            cloudModel = targetModel
                        )
                    }
                },
                onDismiss = onDismissCleanupCloud
            )
        }
    }
    pendingPipelineConsent?.let { (targetProv, targetPipeline) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = onOpenUrl,
                onConfirm = {
                    onDismissPipeline()
                    onUpdatePrefs { current ->
                        DictationModeMapping.applyExpertEngine(
                            prefs = current.copy(consentedCloudProviders = current.consentedCloudProviders + targetProv.name),
                            engine = if (current.voiceEngine.usesCloudAudio) current.voiceEngine else VoiceEngineMode.CLOUD,
                            pipelineMode = targetPipeline
                        )
                    }
                },
                onDismiss = onDismissPipeline
            )
        }
    }
}
