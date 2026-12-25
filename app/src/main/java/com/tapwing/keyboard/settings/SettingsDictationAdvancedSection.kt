// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import com.tapwing.keyboard.ai.DistributionCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CleanupPromptBuilder
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.voice.DictationSetupRecommendation
import java.io.File

/**
 * Expert/advanced dictation configuration (dictation style details, cleanup models/prompts,
 * fallback routing, Audio-LLM catalog, local diagnostics, and fine-grained behavior toggles).
 */
@Composable
internal fun SettingsDictationAdvancedSection(
    prefs: TapwingPrefs,
    modelManager: LocalModelManager,
    modelStates: Map<String, ModelInstallState>,
    secureKeyStorage: SecureKeyStorage,
    micGranted: Boolean,
    localAndroidAvailable: Boolean,
    bestInstalledSpeech: Pair<LocalModelSpec, File>?,
    bestLocalLlmInstalled: Pair<LocalModelSpec, File>?,
    bestAudioLlmInstalled: Pair<LocalModelSpec, File>?,
    installedLlmModels: List<LocalModelSpec>,
    cleanupCloudProviders: List<AiProviderType>,
    setupRecommendation: DictationSetupRecommendation,
    simpleCleanupMode: SimpleCleanupMode,
    onSelectSimpleCleanup: (SimpleCleanupMode) -> Unit,
    onSelectCleanupCloudProvider: (AiProviderType) -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestCloudVoiceConsent: (AiProviderType, VoiceEngineMode) -> Unit,
    onRequestFallbackCloudConsent: (AiProviderType, (AiProviderType) -> Unit) -> Unit,
    onImportModel: (LocalModelSpec) -> Unit,
    onOpenWritingTools: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val defaultPromptPreview = remember(prefs.voiceCleanupUseSystemLanguage, prefs.activeLocale) {
        CleanupPromptBuilder.buildDefaultPrompt(
            activeKeyboardLocale = prefs.activeLocale,
            useSystemLanguage = prefs.voiceCleanupUseSystemLanguage
        )
    }
    var promptDraft by remember(prefs.voiceCleanupPrompt) {
        mutableStateOf(prefs.voiceCleanupPrompt)
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val activeVoiceMode = DictationModeMapping.voiceModeFor(prefs)
        val activeVoiceModeLabel = when (activeVoiceMode) {
            SimpleVoiceMode.FAST_OFFLINE -> stringResource(R.string.voice_profile_no_ai_title)
            SimpleVoiceMode.SMART_OFFLINE_AI -> stringResource(R.string.voice_profile_local_ai_title)
            SimpleVoiceMode.CUSTOM_CLOUD_KEY -> stringResource(R.string.voice_tier_cloud_title)
        }
        val activeProcessingLabel = when (prefs.voiceProcessingMode) {
            VoiceProcessingMode.OFFLINE_ONLY -> stringResource(R.string.voice_proc_offline_title)
            VoiceProcessingMode.AUTOMATIC -> stringResource(R.string.voice_proc_auto_title)
            VoiceProcessingMode.BEST_QUALITY -> stringResource(R.string.voice_proc_best_title)
        }
        AppleHairlineDivider(startIndent = 16.dp)
        Column {
            AppleSectionHeader(stringResource(R.string.voice_processing_header))
            MinimalValueRow(stringResource(R.string.voice_profiles_header), activeVoiceModeLabel)
            AppleHairlineDivider(startIndent = 16.dp)
            MinimalValueRow(stringResource(R.string.voice_tier_title), activeProcessingLabel)
        }
        AppleHairlineDivider(startIndent = 16.dp)
        Column {
            AppleSectionHeader(stringResource(R.string.voice_mode_title))
            val modeRows = listOf(
                Triple(VoiceDictationMode.NATURAL_CLEANUP, R.string.voice_mode_natural_title, R.string.voice_mode_natural_desc),
                Triple(VoiceDictationMode.VERBATIM, R.string.voice_mode_verbatim_title, R.string.voice_mode_verbatim_desc),
                Triple(VoiceDictationMode.CONCISE, R.string.voice_mode_concise_title, R.string.voice_mode_concise_desc)
            )
            modeRows.forEachIndexed { idx, (mode, titleRes, descRes) ->
                if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                SimpleModeRow(
                    title = stringResource(titleRes),
                    subtitle = stringResource(descRes),
                    selected = prefs.voiceMode == mode,
                    onClick = { onUpdatePrefs { it.copy(voiceMode = mode) } }
                )
            }
            AppleHairlineDivider(startIndent = 16.dp)
            val dialectOptions = listOf(
                DropdownOption(DialectProfile.STANDARD, stringResource(R.string.dialect_standard), ""),
                DropdownOption(DialectProfile.BAVARIAN, stringResource(R.string.dialect_bavarian), ""),
                DropdownOption(DialectProfile.AUSTRIAN, stringResource(R.string.dialect_austrian), ""),
                DropdownOption(DialectProfile.SWISS_GERMAN, stringResource(R.string.dialect_swiss), ""),
                DropdownOption(DialectProfile.SWABIAN, stringResource(R.string.dialect_swabian), ""),
                DropdownOption(DialectProfile.FRANCONIAN, stringResource(R.string.dialect_franconian), "")
            )
            MinimalDropdownRow(
                title = stringResource(R.string.voice_dialect_title),
                selectedValue = prefs.dialectProfile,
                options = dialectOptions,
                onSelect = { profile -> onUpdatePrefs { it.copy(dialectProfile = profile) } }
            )
        }

        AppleHairlineDivider(startIndent = 16.dp)
        CleanupConfigurationBlock(
            prefs = prefs,
            modelManager = modelManager,
            secureKeyStorage = secureKeyStorage,
            bestLocalLlmInstalled = bestLocalLlmInstalled,
            installedLlmModels = installedLlmModels,
            cleanupCloudProviders = cleanupCloudProviders,
            setupRecommendation = setupRecommendation,
            simpleCleanupMode = simpleCleanupMode,
            defaultPromptPreview = defaultPromptPreview,
            promptDraft = promptDraft,
            onPromptDraftChange = { promptDraft = it },
            onSelectSimpleCleanup = onSelectSimpleCleanup,
            onSelectCleanupCloudProvider = onSelectCleanupCloudProvider,
            onOpenWritingTools = onOpenWritingTools,
            onOpenApiKeys = onOpenApiKeys,
            onUpdatePrefs = onUpdatePrefs
        )

        AppleHairlineDivider(startIndent = 16.dp)
        ExpertEngineAndFallbackBlock(
            prefs = prefs,
            secureKeyStorage = secureKeyStorage,
            localAndroidAvailable = localAndroidAvailable,
            bestLocalLlmInstalled = bestLocalLlmInstalled,
            cleanupCloudProviders = cleanupCloudProviders,
            onRequestCloudVoiceConsent = onRequestCloudVoiceConsent,
            onRequestFallbackCloudConsent = onRequestFallbackCloudConsent,
            onUpdatePrefs = onUpdatePrefs
        )

        Column(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LocalModelCatalogSection(
                title = stringResource(R.string.voice_audio_llm_title),
                recommendationNote = stringResource(R.string.voice_audio_llm_note),
                models = LocalModelCatalog.audioLlmModels,
                selectedModelId = bestAudioLlmInstalled?.first?.id ?: prefs.selectedAudioLlmModelId,
                states = modelStates,
                onSelectModel = { spec -> onUpdatePrefs { it.copy(selectedAudioLlmModelId = spec.id) } },
                onDownloadModel = { spec ->
                    onUpdatePrefs { it.copy(selectedAudioLlmModelId = spec.id) }
                    modelManager.startDownload(spec)
                },
                onCancelDownload = { spec -> modelManager.cancelDownload(spec.id) },
                onDeleteModel = { spec -> modelManager.deleteModel(spec.id) },
                onImportModel = onImportModel,
                onOpenUrl = { url -> context.openSettingsLink(url) },
                showTechnicalDetails = true
            )
        }

        AppleHairlineDivider(startIndent = 16.dp)
        VoiceDiagnosticsBlock(
            prefs = prefs,
            micGranted = micGranted,
            bestInstalledSpeech = bestInstalledSpeech,
            onRequestMicPermission = onRequestMicPermission
        )

        FineGrainedVoiceTogglesBlock(
            prefs = prefs,
            bestInstalledSpeech = bestInstalledSpeech,
            onUpdatePrefs = onUpdatePrefs
        )
    }
}

@Composable
private fun CleanupConfigurationBlock(
    prefs: TapwingPrefs,
    modelManager: LocalModelManager,
    secureKeyStorage: SecureKeyStorage,
    bestLocalLlmInstalled: Pair<LocalModelSpec, File>?,
    installedLlmModels: List<LocalModelSpec>,
    cleanupCloudProviders: List<AiProviderType>,
    setupRecommendation: DictationSetupRecommendation,
    simpleCleanupMode: SimpleCleanupMode,
    defaultPromptPreview: String,
    promptDraft: String,
    onPromptDraftChange: (String) -> Unit,
    onSelectSimpleCleanup: (SimpleCleanupMode) -> Unit,
    onSelectCleanupCloudProvider: (AiProviderType) -> Unit,
    onOpenWritingTools: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    Column {
        AppleSectionHeader(stringResource(R.string.voice_cleanup_simple_header))
        SimpleModeRow(
            title = stringResource(R.string.voice_cleanup_off_title),
            subtitle = stringResource(R.string.voice_cleanup_off_desc),
            selected = simpleCleanupMode == SimpleCleanupMode.OFF,
            onClick = { onSelectSimpleCleanup(SimpleCleanupMode.OFF) }
        )
        AppleHairlineDivider(startIndent = 16.dp)
        SimpleModeRow(
            title = stringResource(R.string.voice_cleanup_local_title),
            subtitle = when {
                prefs.cleanupProvider == AiProviderType.GEMINI_NANO -> "Gemini Nano"
                bestLocalLlmInstalled != null -> bestLocalLlmInstalled.first.shortEngineLabel
                else -> stringResource(R.string.voice_cleanup_local_desc)
            },
            selected = simpleCleanupMode == SimpleCleanupMode.LOCAL,
            onClick = { onSelectSimpleCleanup(SimpleCleanupMode.LOCAL) }
        )
        AppleHairlineDivider(startIndent = 16.dp)
        SimpleModeRow(
            title = stringResource(R.string.voice_stt_cloud_title),
            subtitle = if (simpleCleanupMode == SimpleCleanupMode.CLOUD) {
                prefs.cleanupProvider.localizedLabel()
            } else {
                stringResource(R.string.voice_cleanup_cloud_desc)
            },
            selected = simpleCleanupMode == SimpleCleanupMode.CLOUD,
            onClick = { onSelectSimpleCleanup(SimpleCleanupMode.CLOUD) }
        )

        if (simpleCleanupMode == SimpleCleanupMode.LOCAL) {
            AppleHairlineDivider(startIndent = 16.dp)
            if (prefs.cleanupProvider == AiProviderType.GEMINI_NANO) {
                MinimalValueRow(stringResource(R.string.wa_local_model), "Gemini Nano")
            } else if (installedLlmModels.size >= 2) {
                MinimalDropdownRow(
                    title = stringResource(R.string.wa_local_model),
                    selectedValue = bestLocalLlmInstalled?.first?.id ?: prefs.selectedLlmModelId,
                    options = installedLlmModels.map { spec ->
                        DropdownOption(spec.id, spec.shortEngineLabel, spec.localizedSpeedBadge())
                    },
                    onSelect = { id ->
                        onUpdatePrefs { current ->
                            DictationModeMapping.applyCleanupMode(
                                prefs = current,
                                mode = SimpleCleanupMode.LOCAL,
                                localLlmModelId = id
                            )
                        }
                    }
                )
            } else if (bestLocalLlmInstalled != null) {
                MinimalValueRow(
                    stringResource(R.string.wa_local_model),
                    bestLocalLlmInstalled.first.displayName.substringBefore(" (")
                )
            } else {
                val recLlm = setupRecommendation.recommendedLocalLlm
                MinimalActionRow(
                    title = stringResource(R.string.voice_profile_download_llm_fmt, recLlm.shortEngineLabel, recLlm.approxSizeMb),
                    textColor = MaterialTheme.colorScheme.primary
                ) {
                    onUpdatePrefs { current ->
                        DictationModeMapping.applyCleanupMode(
                            prefs = current,
                            mode = SimpleCleanupMode.LOCAL,
                            localLlmModelId = recLlm.id
                        )
                    }
                    modelManager.startDownload(recLlm)
                }
            }
            AppleHairlineDivider(startIndent = 16.dp)
            MinimalActionRow(stringResource(R.string.voice_choose_models), MaterialTheme.colorScheme.primary, onClick = onOpenWritingTools)
        }

        if (simpleCleanupMode == SimpleCleanupMode.CLOUD) {
            AppleHairlineDivider(startIndent = 16.dp)
            MinimalDropdownRow(
                title = stringResource(R.string.wa_provider),
                selectedValue = prefs.cleanupProvider,
                options = cleanupCloudProviders.map { prov ->
                    val hasKey = secureKeyStorage.hasKey(prov)
                    val label = prov.localizedLabel()
                    DropdownOption(prov, if (hasKey) label else "$label · 🔑")
                },
                onSelect = onSelectCleanupCloudProvider
            )
            val cleanupPresets = AiModelCatalog.textModelsFor(prefs.cleanupProvider)
            if (cleanupPresets.isNotEmpty()) {
                AppleHairlineDivider(startIndent = 16.dp)
                val currentCleanupModel = prefs.cleanupModel.trim().ifBlank { cleanupPresets.first().id }
                val cleanupModelOptions = cleanupPresets.map { spec ->
                    val tag = if (spec.isFreeTier) "FREE · " else ""
                    DropdownOption(spec.id, "$tag${spec.label}")
                }.let { list ->
                    if (list.any { it.value == currentCleanupModel }) list
                    else list + DropdownOption(currentCleanupModel, currentCleanupModel)
                }
                MinimalDropdownRow(
                    title = stringResource(R.string.wa_model),
                    selectedValue = currentCleanupModel,
                    options = cleanupModelOptions,
                    onSelect = { id -> onUpdatePrefs { it.copy(cleanupModel = id) } }
                )
            }
            if (DistributionCapabilities.CLOUD_ENABLED) {
                AppleHairlineDivider(startIndent = 16.dp)
                MinimalActionRow(stringResource(R.string.voice_open_vault), MaterialTheme.colorScheme.primary, onClick = onOpenApiKeys)
            }
        }

        if (simpleCleanupMode != SimpleCleanupMode.OFF) {
            AppleHairlineDivider(startIndent = 16.dp)
            val promptValidation = SettingsInputValidator.validateCustomPrompt(promptDraft)
            var promptSavedNotice by remember { mutableStateOf(false) }
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.voice_cleanup_prompt_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = promptDraft,
                    onValueChange = {
                        onPromptDraftChange(it)
                        promptSavedNotice = false
                    },
                    isError = promptValidation is ValidationResult.Error,
                    label = { Text(stringResource(R.string.voice_custom_prompt_label), fontSize = 12.sp) },
                    placeholder = { Text(defaultPromptPreview.take(140) + "…", fontSize = 12.sp) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                if (promptValidation is ValidationResult.Error) {
                    Text(promptValidation.reason.localizedMessage(), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                } else if (promptSavedNotice) {
                    Text(stringResource(R.string.settings_saved_short), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onUpdatePrefs { it.copy(voiceCleanupPrompt = promptDraft.trim()) }
                            promptSavedNotice = true
                        },
                        enabled = promptValidation.isValid,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.voice_save_prompt), fontSize = 13.sp) }
                    FilledTonalButton(
                        onClick = {
                            onPromptDraftChange("")
                            promptSavedNotice = false
                            onUpdatePrefs { it.copy(voiceCleanupPrompt = "") }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.voice_default_btn), fontSize = 13.sp) }
                }
            }
        }
    }
}

@Composable
private fun ExpertEngineAndFallbackBlock(
    prefs: TapwingPrefs,
    secureKeyStorage: SecureKeyStorage,
    localAndroidAvailable: Boolean,
    bestLocalLlmInstalled: Pair<LocalModelSpec, File>?,
    cleanupCloudProviders: List<AiProviderType>,
    onRequestCloudVoiceConsent: (AiProviderType, VoiceEngineMode) -> Unit,
    onRequestFallbackCloudConsent: (AiProviderType, (AiProviderType) -> Unit) -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    Column {
        val engineList = buildList {
            add(VoiceEngineMode.LOCAL_WHISPER)
            add(VoiceEngineMode.AUTO_LOCAL_FIRST)
            add(VoiceEngineMode.GEMINI_LIVE)
            if (localAndroidAvailable || prefs.voiceEngine == VoiceEngineMode.ON_DEVICE_SPEECH) {
                add(VoiceEngineMode.ON_DEVICE_SPEECH)
            }
            add(VoiceEngineMode.CLOUD)
            add(VoiceEngineMode.SYSTEM_SPEECH)
        }
        val engineOptions = engineList.map { mode ->
            val (titleRes, descRes) = when (mode) {
                VoiceEngineMode.LOCAL_WHISPER -> R.string.voice_eng_local_title to R.string.voice_eng_local_desc
                VoiceEngineMode.AUTO_LOCAL_FIRST -> R.string.voice_eng_auto_title to R.string.voice_eng_auto_desc
                VoiceEngineMode.GEMINI_LIVE -> R.string.voice_eng_live_title to R.string.voice_eng_live_desc
                VoiceEngineMode.ON_DEVICE_SPEECH -> R.string.voice_eng_android_title to R.string.voice_eng_android_desc
                VoiceEngineMode.CLOUD -> R.string.voice_eng_cloud_title to R.string.voice_eng_cloud_desc
                VoiceEngineMode.SYSTEM_SPEECH -> R.string.voice_eng_system_title to R.string.voice_eng_system_desc
            }
            DropdownOption(mode, stringResource(titleRes), stringResource(descRes))
        }
        MinimalDropdownRow(
            title = stringResource(R.string.voice_speech_engine),
            selectedValue = prefs.voiceEngine,
            options = engineOptions,
            onSelect = { mode ->
                if (mode.usesCloudAudio) {
                    val targetProv = if (mode == VoiceEngineMode.GEMINI_LIVE) {
                        AiProviderType.GEMINI_API
                    } else {
                        prefs.dictationProvider
                    }
                    if (CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, targetProv)) {
                        onUpdatePrefs { current -> DictationModeMapping.applyExpertEngine(current, mode) }
                    } else {
                        onRequestCloudVoiceConsent(targetProv, mode)
                    }
                } else {
                    onUpdatePrefs { current -> DictationModeMapping.applyExpertEngine(current, mode) }
                }
            }
        )
        val fallbackProviderOptions = listOf(
            DropdownOption(AiProviderType.LOCAL_RULES, stringResource(R.string.wa_mode_instant)),
            DropdownOption(AiProviderType.LOCAL_LLM, stringResource(R.string.wa_mode_local_ai))
        ) + cleanupCloudProviders.filter {
            secureKeyStorage.hasKey(it) || it == prefs.dictationFallbackProvider || it == prefs.cleanupFallbackProvider
        }.map { DropdownOption(it, it.localizedLabel()) }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalDropdownRow(
            title = stringResource(R.string.voice_dictation_fallback),
            selectedValue = prefs.dictationFallbackProvider,
            options = fallbackProviderOptions.distinctBy { it.value },
            onSelect = { prov ->
                val defModel = if (CloudProviderPolicy.isCloudProvider(prov)) {
                    AiModelCatalog.defaultAudioModelFor(prov)
                } else ""
                val applyFallback: (AiProviderType) -> Unit = { p ->
                    onUpdatePrefs { current ->
                        val updatedConsent = if (CloudProviderPolicy.isCloudProvider(p)) {
                            current.consentedCloudProviders + p.name
                        } else current.consentedCloudProviders
                        current.copy(
                            dictationFallbackProvider = p,
                            dictationFallbackModel = defModel,
                            consentedCloudProviders = updatedConsent
                        )
                    }
                }
                if (!CloudProviderPolicy.isCloudProvider(prov) ||
                    CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, prov)
                ) {
                    applyFallback(prov)
                } else {
                    onRequestFallbackCloudConsent(prov, applyFallback)
                }
            }
        )
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalDropdownRow(
            title = stringResource(R.string.voice_cleanup_fallback),
            selectedValue = prefs.cleanupFallbackProvider,
            options = fallbackProviderOptions.distinctBy { it.value },
            onSelect = { prov ->
                val defModel = when {
                    prov == AiProviderType.LOCAL_LLM -> bestLocalLlmInstalled?.first?.id ?: prefs.selectedLlmModelId
                    CloudProviderPolicy.isCloudProvider(prov) -> AiModelCatalog.defaultTextModelFor(prov)
                    else -> ""
                }
                val applyFallback: (AiProviderType) -> Unit = { p ->
                    onUpdatePrefs { current ->
                        val updatedConsent = if (CloudProviderPolicy.isCloudProvider(p)) {
                            current.consentedCloudProviders + p.name
                        } else current.consentedCloudProviders
                        current.copy(
                            cleanupFallbackProvider = p,
                            cleanupFallbackModel = defModel,
                            consentedCloudProviders = updatedConsent
                        )
                    }
                }
                if (!CloudProviderPolicy.isCloudProvider(prov) ||
                    CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, prov)
                ) {
                    applyFallback(prov)
                } else {
                    onRequestFallbackCloudConsent(prov, applyFallback)
                }
            }
        )
    }
}
