// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudProviderDisclosure
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.ui.keyboard.icon
import com.tapwing.keyboard.ui.keyboard.title
import com.tapwing.keyboard.ui.theme.TapwingMotion
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun AiProviderType.localizedLabel(): String = when (this) {
    AiProviderType.LOCAL_RULES -> stringResource(R.string.provider_local_rules)
    AiProviderType.LOCAL_LLM -> stringResource(R.string.provider_local_llm)
    AiProviderType.GEMINI_NANO -> "Gemini Nano (AICore)"
    AiProviderType.GEMINI_API -> "Google Gemini"
    AiProviderType.GROQ_API -> "Groq (LPU)"
    AiProviderType.OPENROUTER_API -> "OpenRouter"
    AiProviderType.XAI_API -> "xAI Grok"
    AiProviderType.OPENAI_COMPATIBLE -> stringResource(R.string.provider_openai_custom)
}

@Composable
internal fun AiProviderType.localizedFreeTierSummary(): String = when (this) {
    AiProviderType.GEMINI_API -> stringResource(R.string.freetier_gemini)
    AiProviderType.GROQ_API -> stringResource(R.string.freetier_groq)
    AiProviderType.OPENROUTER_API -> stringResource(R.string.freetier_openrouter)
    AiProviderType.XAI_API -> stringResource(R.string.freetier_xai)
    AiProviderType.OPENAI_COMPATIBLE -> stringResource(R.string.freetier_openai)
    else -> ""
}

@Composable
internal fun CloudProviderDisclosure.localizedSummary(): String = when (provider) {
    AiProviderType.GEMINI_API -> stringResource(R.string.cloud_disc_gemini)
    AiProviderType.GROQ_API -> stringResource(R.string.cloud_disc_groq)
    AiProviderType.OPENROUTER_API -> stringResource(R.string.cloud_disc_openrouter)
    AiProviderType.XAI_API -> stringResource(R.string.cloud_disc_xai)
    AiProviderType.OPENAI_COMPATIBLE -> stringResource(R.string.cloud_disc_openai)
    else -> summaryEn
}

@Composable
internal fun LocalModelSpec.localizedSummary(): String = when (id) {
    "sherpa-fastconformer-de-pc-int8" -> stringResource(R.string.model_sum_fastconformer_de)
    "sherpa-nemotron-3.5-streaming-multilingual-int8" -> stringResource(R.string.model_sum_nemotron)
    "sherpa-streaming-zipformer-de" -> stringResource(R.string.model_sum_zipformer_de)
    "sherpa-parakeet-ultra-0.6b-int8" -> stringResource(R.string.model_sum_parakeet_ultra)
    "sherpa-parakeet-v3-0.6b-int8" -> stringResource(R.string.model_sum_parakeet_v3)
    "sherpa-parakeet-v2-en-int8" -> stringResource(R.string.model_sum_parakeet_en)
    "sherpa-canary-180m-flash-int8" -> stringResource(R.string.model_sum_canary)
    "whisper-base-q5_1" -> stringResource(R.string.model_sum_whisper_base)
    "whisper-tiny-q5_1" -> stringResource(R.string.model_sum_whisper_tiny)
    "whisper-small-q5_1" -> stringResource(R.string.model_sum_whisper_small)
    "whisper-large-v3-turbo-q5_0" -> stringResource(R.string.model_sum_whisper_turbo)
    "llm-lfm2.5-1.2b-q4km" -> stringResource(R.string.model_sum_lfm_12b)
    "llm-qwen3.5-0.8b-q4km" -> stringResource(R.string.model_sum_qwen_08b)
    "llm-qwen3.5-2b-q4km" -> stringResource(R.string.model_sum_qwen_2b)
    "llm-gemma3-1b-q4km" -> stringResource(R.string.model_sum_gemma_1b)
    "llm-lfm2.5-2.6b-q4km" -> stringResource(R.string.model_sum_lfm_26b)
    "llm-qwen3.5-4b-q4km" -> stringResource(R.string.model_sum_qwen_4b)
    "gemma-4-e2b-it-litertlm" -> stringResource(R.string.model_sum_gemma4_e2b)
    "gemma-4-e4b-it-litertlm" -> stringResource(R.string.model_sum_gemma4_e4b)
    else -> summaryEn
}

@Composable
internal fun LocalModelSpec.localizedSpeedBadge(): String = when (id) {
    "sherpa-fastconformer-de-pc-int8" -> stringResource(R.string.model_spd_025s)
    "sherpa-nemotron-3.5-streaming-multilingual-int8" -> stringResource(R.string.model_spd_live_multi)
    "sherpa-streaming-zipformer-de" -> stringResource(R.string.model_spd_live_01s)
    "sherpa-parakeet-ultra-0.6b-int8",
    "sherpa-parakeet-v3-0.6b-int8",
    "sherpa-parakeet-v2-en-int8" -> stringResource(R.string.model_spd_035s)
    "sherpa-canary-180m-flash-int8" -> stringResource(R.string.model_spd_030s)
    "whisper-base-q5_1" -> stringResource(R.string.model_spd_08_15s)
    "whisper-tiny-q5_1" -> stringResource(R.string.model_spd_05_10s)
    "whisper-small-q5_1" -> stringResource(R.string.model_spd_15_30s)
    "whisper-large-v3-turbo-q5_0" -> stringResource(R.string.model_spd_25_50s)
    "llm-lfm2.5-1.2b-q4km" -> stringResource(R.string.model_spd_06_12s)
    "llm-qwen3.5-0.8b-q4km" -> stringResource(R.string.model_spd_04_09s)
    "llm-qwen3.5-2b-q4km" -> stringResource(R.string.model_spd_10_20s)
    "llm-gemma3-1b-q4km" -> stringResource(R.string.model_spd_06_13s)
    "llm-lfm2.5-2.6b-q4km" -> stringResource(R.string.model_spd_12_22s)
    "llm-qwen3.5-4b-q4km" -> stringResource(R.string.model_spd_20_35s)
    "gemma-4-e2b-it-litertlm" -> stringResource(R.string.model_spd_audio_llm_6gb)
    "gemma-4-e4b-it-litertlm" -> stringResource(R.string.model_spd_audio_llm_8gb)
    else -> speedBadgeEn
}

@Composable
internal fun LocalModelSpec.localizedHighlightTag(): String = when (id) {
    "sherpa-fastconformer-de-pc-int8" -> stringResource(R.string.model_tag_fast_de)
    "sherpa-nemotron-3.5-streaming-multilingual-int8" -> stringResource(R.string.model_tag_live_deen)
    "sherpa-streaming-zipformer-de" -> stringResource(R.string.model_tag_realtime_54mb)
    "sherpa-parakeet-ultra-0.6b-int8" -> stringResource(R.string.model_tag_top_25langs)
    "sherpa-parakeet-v3-0.6b-int8" -> stringResource(R.string.model_tag_nvidia_25langs)
    "sherpa-parakeet-v2-en-int8" -> stringResource(R.string.model_tag_best_en)
    "sherpa-canary-180m-flash-int8" -> stringResource(R.string.model_tag_compact_4langs)
    "whisper-base-q5_1" -> stringResource(R.string.model_tag_99langs_60mb)
    "whisper-tiny-q5_1" -> stringResource(R.string.model_tag_ultra_32mb)
    "whisper-small-q5_1" -> stringResource(R.string.model_tag_99langs_190mb)
    "whisper-large-v3-turbo-q5_0" -> stringResource(R.string.model_tag_flagship_574mb)
    "llm-lfm2.5-1.2b-q4km" -> stringResource(R.string.model_tag_rec_ultrafast)
    "llm-qwen3.5-0.8b-q4km" -> stringResource(R.string.model_tag_compact_533mb)
    "llm-qwen3.5-2b-q4km" -> stringResource(R.string.model_tag_best_balance)
    "llm-gemma3-1b-q4km" -> stringResource(R.string.model_tag_google_806mb)
    "llm-lfm2.5-2.6b-q4km" -> stringResource(R.string.model_tag_flagship_fast)
    "llm-qwen3.5-4b-q4km" -> stringResource(R.string.model_tag_max_quality_8gb)
    "gemma-4-e2b-it-litertlm" -> stringResource(R.string.model_tag_rec_audio_llm)
    "gemma-4-e4b-it-litertlm" -> stringResource(R.string.model_tag_max_quality_8gb)
    else -> highlightTagEn
}

internal fun Context.openSettingsLink(url: String) {
    if (runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isFailure) {
        Toast.makeText(this, R.string.settings_link_unavailable, Toast.LENGTH_SHORT).show()
    }
}
@Composable
internal fun LocalModelCatalogSection(
    title: String,
    recommendationNote: String,
    models: List<LocalModelSpec>,
    selectedModelId: String,
    states: Map<String, ModelInstallState>,
    onSelectModel: (LocalModelSpec) -> Unit,
    onDownloadModel: (LocalModelSpec) -> Unit,
    onCancelDownload: (LocalModelSpec) -> Unit,
    onDeleteModel: (LocalModelSpec) -> Unit,
    onImportModel: (LocalModelSpec) -> Unit,
    onOpenUrl: (String) -> Unit,
    showTechnicalDetails: Boolean = true
) {
    Column {
        AppleSectionHeader(title)
        AppleGroupedSurface {
            Text(
                text = recommendationNote,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
            AppleHairlineDivider(startIndent = 16.dp)
            LocalModelCatalogListContent(
                models = models,
                selectedModelId = selectedModelId,
                states = states,
                onSelectModel = onSelectModel,
                onDownloadModel = onDownloadModel,
                onCancelDownload = onCancelDownload,
                onDeleteModel = onDeleteModel,
                onImportModel = onImportModel,
                onOpenUrl = onOpenUrl,
                showTechnicalDetails = showTechnicalDetails
            )
        }
    }
}
@Composable
internal fun LocalModelCatalogListContent(
    models: List<LocalModelSpec>,
    selectedModelId: String,
    states: Map<String, ModelInstallState>,
    onSelectModel: (LocalModelSpec) -> Unit,
    onDownloadModel: (LocalModelSpec) -> Unit,
    onCancelDownload: (LocalModelSpec) -> Unit,
    onDeleteModel: (LocalModelSpec) -> Unit,
    onImportModel: (LocalModelSpec) -> Unit,
    onOpenUrl: (String) -> Unit,
    showTechnicalDetails: Boolean = true
) {
    var pendingDelete by remember { mutableStateOf<Pair<LocalModelSpec, Long>?>(null) }

    pendingDelete?.let { (spec, sizeMb) ->
        ModelDeleteConfirmationDialog(
            spec = spec,
            sizeMb = sizeMb,
            onConfirm = {
                pendingDelete = null
                onDeleteModel(spec)
            },
            onDismiss = { pendingDelete = null }
        )
    }

    models.forEachIndexed { idx, spec ->
        if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
        val state = states[spec.id] ?: ModelInstallState.NotInstalled
        val isSelected = selectedModelId == spec.id
        val interaction = remember { MutableInteractionSource() }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .springPressScale(interaction, enabled = state is ModelInstallState.Installed, pressedScale = 0.986f)
                .clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(),
                    enabled = state is ModelInstallState.Installed
                ) { onSelectModel(spec) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (showTechnicalDetails) spec.displayName else spec.displayName.substringBefore(" ("),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val tag = spec.localizedHighlightTag()
                        if (tag.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (spec.isRecommended) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                }
                            ) {
                                Text(
                                    text = tag,
                                    color = if (spec.isRecommended) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSecondaryContainer,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    val speedBadge = spec.localizedSpeedBadge()
                    val metaText = listOfNotNull(
                        speedBadge.takeIf { it.isNotEmpty() },
                        "${spec.approxSizeMb} MB",
                        "${spec.minRamGb}+ GB RAM".takeIf { showTechnicalDetails },
                        spec.licenseName.takeIf { it.isNotEmpty() }
                    ).joinToString(" · ")
                    Text(
                        text = metaText,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (showTechnicalDetails && (spec.attributionNotice.isNotEmpty() || spec.licenseUrl.isNotEmpty())) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (spec.attributionNotice.isNotEmpty()) {
                                Text(
                                    text = spec.attributionNotice,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                            }
                            if (spec.licenseUrl.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.model_license_link),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable { onOpenUrl(spec.licenseUrl) }
                                )
                            }
                        }
                    }
                }
                AnimatedVisibility(
                    visible = isSelected && state is ModelInstallState.Installed,
                    enter = scaleIn(animationSpec = TapwingMotion.fastSpatial()) +
                        fadeIn(animationSpec = TapwingMotion.fastEffects()),
                    exit = scaleOut(animationSpec = TapwingMotion.fastSpatial()) +
                        fadeOut(animationSpec = TapwingMotion.fastEffects())
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (showTechnicalDetails) {
                Text(
                    text = spec.localizedSummary(),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )
            }

            when (state) {
                is ModelInstallState.Downloading -> {
                    val animatedProgress by animateFloatAsState(
                        targetValue = state.progress,
                        animationSpec = spring(stiffness = Spring.StiffnessLow),
                        label = "modelDlProgress"
                    )
                    val pct = (state.progress * 100f).roundToInt()
                    val dlMb = state.downloadedBytes / 1_000_000L
                    val totMb = (state.totalBytes / 1_000_000L).coerceAtLeast(1L)
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        strokeCap = StrokeCap.Round,
                        gapSize = 4.dp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("$pct% ($dlMb / $totMb MB)", fontSize = 12.sp)
                        TextButton(onClick = { onCancelDownload(spec) }) {
                            Text(stringResource(R.string.btn_cancel), fontSize = 12.sp)
                        }
                    }
                }
                is ModelInstallState.Extracting -> {
                    val animatedProgress by animateFloatAsState(
                        targetValue = state.progress,
                        animationSpec = spring(stiffness = Spring.StiffnessLow),
                        label = "modelExtractProgress"
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        strokeCap = StrokeCap.Round,
                        gapSize = 4.dp
                    )
                    Text(
                        text = stringResource(R.string.model_extracting_onnx),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                is ModelInstallState.Installed -> {
                    val mb = (state.sizeBytes / 1_000_000L).coerceAtLeast(1L)
                    val displayMb = if (state.sizeBytes > 0L) mb else spec.approxSizeMb.toLong()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isSelected && !showTechnicalDetails) {
                            Text(
                                text = stringResource(R.string.model_active_mb, displayMb),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            FilledTonalButton(
                                onClick = { onSelectModel(spec) },
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = if (isSelected) stringResource(R.string.model_active)
                                    else stringResource(R.string.model_use_mb, displayMb),
                                    fontSize = 12.sp
                                )
                            }
                        }
                        IconButton(onClick = { pendingDelete = spec to displayMb }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_delete),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                is ModelInstallState.Error -> {
                    Text(
                        text = state.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onDownloadModel(spec) },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.model_retry), fontSize = 12.sp)
                        }
                        if (showTechnicalDetails) TextButton(onClick = { onOpenUrl(spec.repoUrl) }) {
                            Text("Repo", fontSize = 12.sp)
                        }
                    }
                }
                ModelInstallState.NotInstalled -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onDownloadModel(spec) },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.model_download), fontSize = 12.sp)
                        }
                        if (showTechnicalDetails) FilledTonalButton(
                            onClick = { onImportModel(spec) },
                            shape = CircleShape
                        ) {
                            Text(stringResource(R.string.model_file), fontSize = 12.sp)
                        }
                        if (showTechnicalDetails) TextButton(onClick = { onOpenUrl(spec.repoUrl) }) {
                            Text("Info", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
@Composable
internal fun ModelDeleteConfirmationDialog(
    spec: LocalModelSpec,
    sizeMb: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.model_delete_confirm_title),
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Text(
                text = stringResource(R.string.model_delete_confirm_message, spec.displayName, sizeMb),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.cd_delete),
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Composable
internal fun CloudConsentDialog(
    disclosure: CloudProviderDisclosure,
    onOpenPrivacyUrl: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.consent_dialog_title),
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = disclosure.displayName,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = disclosure.localizedSummary(),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                Text(
                    text = stringResource(R.string.consent_dialog_note),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { onOpenPrivacyUrl(disclosure.privacyPolicyUrl) }
                ) {
                    Text(stringResource(R.string.consent_open_privacy_policy))
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text(stringResource(R.string.consent_agree))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@Composable
internal fun StatBadge(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = MaterialTheme.colorScheme.primary)
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable
internal fun MinimalNavRow(
    icon: ImageVector,
    badgeColor: Color,
    title: String,
    value: String,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressBg by animateColorAsState(
        targetValue = if (pressed) scheme.surfaceContainerHigh else Color.Transparent,
        animationSpec = TapwingMotion.fastEffects(),
        label = "navRowPressBg"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .background(pressBg)
            .springPressScale(interaction, pressedScale = 0.986f)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AppleIconBadge(icon = icon, tintColor = badgeColor)
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (value.isNotEmpty()) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp)
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = scheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(20.dp)
        )
    }
}
@Composable
internal fun MinimalToggleRow(
    title: String,
    checked: Boolean,
    icon: ImageVector? = null,
    badgeColor: Color = Color(0xFF007AFF),
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressBg by animateColorAsState(
        targetValue = if (pressed && enabled) scheme.surfaceContainerHigh else Color.Transparent,
        animationSpec = TapwingMotion.fastEffects(),
        label = "toggleRowPressBg"
    )
    val contentAlpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .background(pressBg)
            .then(if (enabled) Modifier.springPressScale(interaction, pressedScale = 0.988f) else Modifier)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) {
            AppleIconBadge(icon = icon, tintColor = badgeColor.copy(alpha = contentAlpha))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Normal,
            color = scheme.onSurface.copy(alpha = contentAlpha),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        AppleSwitch(checked = checked, pressed = pressed && enabled)
    }
}
@Composable
internal fun SettingsDisclosure(title: String, expanded: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = TapwingMotion.fastSpatial(),
        label = "disclosureChevron"
    )
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressBg by animateColorAsState(
        targetValue = if (pressed) scheme.surfaceContainerHigh else Color.Transparent,
        animationSpec = TapwingMotion.fastEffects(),
        label = "disclosurePressBg"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .background(pressBg)
            .springPressScale(interaction, pressedScale = 0.988f)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                onClickLabel = if (expanded) stringResource(R.string.settings_collapse) else stringResource(R.string.settings_expand),
                role = Role.Button,
                onClick = onToggle
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface
        )
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = null,
            modifier = Modifier.graphicsLayer { rotationZ = rotation },
            tint = scheme.onSurfaceVariant
        )
    }
}
internal data class DropdownOption<T>(
    val value: T,
    val label: String,
    val subtitle: String? = null
)
@Composable
internal fun <T> MinimalDropdownRow(
    title: String,
    selectedValue: T,
    options: List<DropdownOption<T>>,
    subtitle: String? = null,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressBg by animateColorAsState(
        targetValue = if (pressed) scheme.surfaceContainerHigh else Color.Transparent,
        animationSpec = TapwingMotion.fastEffects(),
        label = "dropdownPressBg"
    )
    val selectedOption = options.firstOrNull { it.value == selectedValue }
    val selectedLabel = selectedOption?.label ?: ""
    val displaySubtitle = subtitle ?: selectedOption?.subtitle

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .background(pressBg)
                .springPressScale(interaction, pressedScale = 0.988f)
                .semantics(mergeDescendants = true) {
                    role = Role.DropdownList
                    stateDescription = selectedLabel
                }
                .clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(),
                    onClick = { expanded = true }
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!displaySubtitle.isNullOrBlank()) {
                    Text(
                        text = displaySubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 16.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = scheme.primaryContainer.copy(alpha = 0.72f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = selectedLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 155.dp)
                    )
                    Icon(
                        imageVector = Icons.Rounded.UnfoldMore,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.widthIn(min = 220.dp, max = 330.dp)
        ) {
            options.forEach { option ->
                val isSelected = option.value == selectedValue
                DropdownMenuItem(
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) scheme.primary else scheme.onSurface
                            )
                            if (!option.subtitle.isNullOrBlank()) {
                                Text(
                                    text = option.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    lineHeight = 15.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = scheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        if (option.value != selectedValue) {
                            onSelect(option.value)
                        }
                    }
                )
            }
        }
    }
}
@Composable
internal fun MinimalValueRow(title: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
@Composable
internal fun MinimalActionRow(
    title: String,
    textColor: Color,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressBg by animateColorAsState(
        targetValue = if (pressed) scheme.surfaceContainerHigh else Color.Transparent,
        animationSpec = TapwingMotion.fastEffects(),
        label = "actionRowPressBg"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .background(pressBg)
            .springPressScale(interaction, pressedScale = 0.986f)
            .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title,
            color = textColor,
            style = MaterialTheme.typography.labelLarge,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun ValidationErrorReason.localizedMessage(): String = when (this) {
    ValidationErrorReason.ENDPOINT_WHITESPACE -> stringResource(R.string.err_endpoint_whitespace)
    ValidationErrorReason.ENDPOINT_INVALID_URL -> stringResource(R.string.err_endpoint_invalid_url)
    ValidationErrorReason.ENDPOINT_HTTPS_REQUIRED -> stringResource(R.string.err_endpoint_https_required)
    ValidationErrorReason.MODEL_WHITESPACE -> stringResource(R.string.err_model_whitespace)
    ValidationErrorReason.MODEL_INVALID_CHARS -> stringResource(R.string.err_model_invalid_chars)
    ValidationErrorReason.MODEL_LENGTH -> stringResource(R.string.err_model_length)
    ValidationErrorReason.MODEL_DEPRECATED -> stringResource(R.string.err_model_deprecated)
    ValidationErrorReason.PROMPT_TOO_SHORT -> stringResource(R.string.err_prompt_too_short)
    ValidationErrorReason.PROMPT_TOO_LONG -> stringResource(R.string.err_prompt_too_long)
    ValidationErrorReason.PROMPT_NO_WORDS -> stringResource(R.string.err_prompt_no_words)
}
