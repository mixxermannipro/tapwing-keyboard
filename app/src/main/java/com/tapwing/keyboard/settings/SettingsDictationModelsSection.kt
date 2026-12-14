// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.ui.theme.TapwingMotion

/**
 * Curated offline Sherpa-ONNX model chooser for [activeLocale] with a collapsed disclosure
 * for additional Sherpa-ONNX and Whisper models.
 */
@Composable
internal fun DictationLocalModelsSection(
    activeLocale: String,
    selectedSpeechModelId: String,
    bestInstalledSpeechModel: LocalModelSpec?,
    installedSpeechModels: List<LocalModelSpec>,
    modelStates: Map<String, ModelInstallState>,
    onSelectModelId: (String) -> Unit,
    onDownloadModel: (LocalModelSpec, selectImmediately: Boolean) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onImportModel: (LocalModelSpec) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    var moreModelsExpanded by rememberSaveable { mutableStateOf(false) }
    val curatedModels = remember(activeLocale) {
        LocalModelCatalog.curatedPrimarySpeechModels(activeLocale)
    }
    val extraOfflineModels = remember(curatedModels) {
        val curatedIds = curatedModels.map { it.id }.toSet()
        LocalModelCatalog.sherpaModels.filter { it.id !in curatedIds } + LocalModelCatalog.whisperModels
    }
    val activeSelectedId = bestInstalledSpeechModel?.id ?: selectedSpeechModelId

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (installedSpeechModels.size >= 2) {
            AppleGroupedSurface {
                MinimalDropdownRow(
                    title = stringResource(R.string.voice_active_speech_model),
                    selectedValue = activeSelectedId,
                    options = installedSpeechModels.map { spec ->
                        DropdownOption(
                            value = spec.id,
                            label = spec.displayName.substringBefore(" ("),
                            subtitle = spec.localizedSpeedBadge()
                        )
                    },
                    onSelect = onSelectModelId
                )
            }
        }

        LocalModelCatalogSection(
            title = stringResource(R.string.voice_sherpa_title),
            recommendationNote = stringResource(R.string.voice_sherpa_curated_note),
            models = curatedModels,
            selectedModelId = activeSelectedId,
            states = modelStates,
            onSelectModel = { spec -> onSelectModelId(spec.id) },
            onDownloadModel = { spec -> onDownloadModel(spec, true) },
            onCancelDownload = { spec -> onCancelDownload(spec.id) },
            onDeleteModel = { spec -> onDeleteModel(spec.id) },
            onImportModel = onImportModel,
            onOpenUrl = onOpenUrl,
            showTechnicalDetails = false
        )

        AppleGroupedSurface {
            SettingsDisclosure(
                title = stringResource(R.string.voice_more_offline_models),
                expanded = moreModelsExpanded
            ) {
                moreModelsExpanded = !moreModelsExpanded
            }
            AnimatedVisibility(
                visible = moreModelsExpanded,
                enter = fadeIn(TapwingMotion.fastEffects()) + expandVertically(TapwingMotion.defaultSpatial()),
                exit = fadeOut(TapwingMotion.fastEffects()) + shrinkVertically(TapwingMotion.fastSpatial())
            ) {
                Column {
                    AppleHairlineDivider(startIndent = 16.dp)
                    LocalModelCatalogListContent(
                        models = extraOfflineModels,
                        selectedModelId = activeSelectedId,
                        states = modelStates,
                        onSelectModel = { spec -> onSelectModelId(spec.id) },
                        onDownloadModel = { spec ->
                            onDownloadModel(spec, bestInstalledSpeechModel == null)
                        },
                        onCancelDownload = { spec -> onCancelDownload(spec.id) },
                        onDeleteModel = { spec -> onDeleteModel(spec.id) },
                        onImportModel = onImportModel,
                        onOpenUrl = onOpenUrl,
                        showTechnicalDetails = false
                    )
                }
            }
        }
    }
}
