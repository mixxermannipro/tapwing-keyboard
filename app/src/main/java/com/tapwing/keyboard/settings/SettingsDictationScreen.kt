// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.Manifest
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ui.theme.TapwingMotion
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CleanupPromptBuilder
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.ModelInstallState
import com.tapwing.keyboard.voice.DictationSetupAdvisor
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.VoiceSelfTest
import com.tapwing.keyboard.voice.GeminiLiveDictation
import com.tapwing.keyboard.voice.CloudSpeechProvider
import com.tapwing.keyboard.voice.TapwingVoiceController
import com.tapwing.keyboard.voice.WavAudioRecorder
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.data.VoiceEngineMode
import com.tapwing.keyboard.data.VoiceProcessingMode
import com.tapwing.keyboard.stt.SttPipelineMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun VoiceSettingsScreen(
    prefs: TapwingPrefs,
    modelManager: LocalModelManager,
    secureKeyStorage: SecureKeyStorage,
    onOpenWritingTools: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpenLanguages: () -> Unit = {},
    onOpenDictionary: () -> Unit = {},
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val modelStates by modelManager.states.collectAsState()
    var pendingImportSpec by remember { mutableStateOf<LocalModelSpec?>(null) }

    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasGroqKey by remember { mutableStateOf(secureKeyStorage.hasKey(AiProviderType.GROQ_API)) }
    var hasGeminiKey by remember { mutableStateOf(secureKeyStorage.hasKey(AiProviderType.GEMINI_API)) }
    var hasOpenRouterKey by remember { mutableStateOf(secureKeyStorage.hasKey(AiProviderType.OPENROUTER_API)) }

    DisposableEffect(lifecycleOwner, context, secureKeyStorage) {
        fun refreshPermissionAndKeys() {
            micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            hasGroqKey = secureKeyStorage.hasKey(AiProviderType.GROQ_API)
            hasGeminiKey = secureKeyStorage.hasKey(AiProviderType.GEMINI_API)
            hasOpenRouterKey = secureKeyStorage.hasKey(AiProviderType.OPENROUTER_API)
        }
        refreshPermissionAndKeys()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissionAndKeys()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        micGranted = it
    }
    val importModelLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetSpec = pendingImportSpec
        pendingImportSpec = null
        if (uri != null && targetSpec != null) {
            scope.launch {
                val ok = modelManager.importModelFromUri(targetSpec, uri)
                if (ok) {
                    onUpdatePrefs { it.copy(selectedWhisperModelId = targetSpec.id) }
                }
            }
        }
    }

    var advanced by rememberSaveable { mutableStateOf(false) }
    var whisperModelsExpanded by rememberSaveable { mutableStateOf(false) }
    var diagRunning by remember { mutableStateOf(false) }
    var diagReport by remember { mutableStateOf<String?>(null) }
    var pendingCloudVoiceConsent by remember { mutableStateOf<Pair<AiProviderType, VoiceEngineMode>?>(null) }
    var pendingCleanupCloudConsent by remember { mutableStateOf<Pair<AiProviderType, String>?>(null) }
    var pendingPipelineConsent by remember { mutableStateOf<Pair<AiProviderType, SttPipelineMode>?>(null) }
    var pendingFallbackCloudConsent by remember { mutableStateOf<Pair<AiProviderType, (AiProviderType) -> Unit>?>(null) }

    val totalRamGb = remember(context) {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        if (am != null) {
            am.getMemoryInfo(memInfo)
            ((memInfo.totalMem + 512L * 1024L * 1024L) / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(1)
        } else {
            4
        }
    }
    val bestLocalLlmInstalled = remember(modelStates, prefs.selectedLlmModelId) {
        modelManager.bestInstalledLlmModel(prefs.selectedLlmModelId)
    }
    val bestAudioLlmInstalled = remember(modelStates, prefs.selectedAudioLlmModelId) {
        modelManager.bestInstalledAudioLlmModel(prefs.selectedAudioLlmModelId)
    }
    val setupRecommendation = remember(
        totalRamGb,
        prefs.activeLocale,
        prefs.voiceMultilingualCodeSwitching,
        hasGroqKey,
        hasGeminiKey,
        hasOpenRouterKey,
        bestLocalLlmInstalled,
        bestAudioLlmInstalled
    ) {
        DictationSetupAdvisor.recommend(
            totalRamGb = totalRamGb,
            locale = prefs.activeLocale,
            multilingual = prefs.voiceMultilingualCodeSwitching,
            hasGroqKey = hasGroqKey,
            hasGeminiKey = hasGeminiKey,
            hasOpenRouterKey = hasOpenRouterKey,
            hasInstalledLocalLlm = bestLocalLlmInstalled != null,
            hasInstalledAudioLlm = bestAudioLlmInstalled != null
        )
    }
    val localAndroidAvailable = remember(context) { TapwingVoiceController.isOnDeviceSpeechAvailable(context) }

    pendingCloudVoiceConsent?.let { (targetProv, targetMode) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = { url -> context.openSettingsLink(url) },
                onConfirm = {
                    pendingCloudVoiceConsent = null
                    onUpdatePrefs { current ->
                        val withConsent = current.copy(
                            consentedCloudProviders = current.consentedCloudProviders + targetProv.name
                        )
                        if (targetMode == VoiceEngineMode.CLOUD) {
                            DictationModeMapping.applySttMode(
                                withConsent,
                                SimpleSttMode.CLOUD,
                                androidOnDeviceAvailable = localAndroidAvailable
                            )
                        } else {
                            DictationModeMapping.applyExpertEngine(withConsent, targetMode)
                        }
                    }
                },
                onDismiss = { pendingCloudVoiceConsent = null }
            )
        }
    }

    pendingFallbackCloudConsent?.let { (targetProv, onConfirmed) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = { url -> context.openSettingsLink(url) },
                onConfirm = {
                    pendingFallbackCloudConsent = null
                    onConfirmed(targetProv)
                },
                onDismiss = { pendingFallbackCloudConsent = null }
            )
        }
    }

    pendingCleanupCloudConsent?.let { (targetProv, targetModel) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = { url -> context.openSettingsLink(url) },
                onConfirm = {
                    pendingCleanupCloudConsent = null
                    onUpdatePrefs { current ->
                        DictationModeMapping.applyCleanupMode(
                            prefs = current.copy(
                                consentedCloudProviders = current.consentedCloudProviders + targetProv.name
                            ),
                            mode = SimpleCleanupMode.CLOUD,
                            cloudProvider = targetProv,
                            cloudModel = targetModel
                        )
                    }
                },
                onDismiss = { pendingCleanupCloudConsent = null }
            )
        }
    }

    pendingPipelineConsent?.let { (targetProv, targetPipeline) ->
        CloudProviderPolicy.disclosureFor(targetProv)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = { url -> context.openSettingsLink(url) },
                onConfirm = {
                    pendingPipelineConsent = null
                    onUpdatePrefs { current ->
                        DictationModeMapping.applyExpertEngine(
                            prefs = current.copy(consentedCloudProviders = current.consentedCloudProviders + targetProv.name),
                            engine = if (current.voiceEngine.usesCloudAudio) current.voiceEngine else VoiceEngineMode.CLOUD,
                            pipelineMode = targetPipeline
                        )
                    }
                },
                onDismiss = { pendingPipelineConsent = null }
            )
        }
    }

    val useLiveCloud = prefs.voiceEngine == VoiceEngineMode.GEMINI_LIVE
    val activeDictProviderType = if (useLiveCloud) AiProviderType.GEMINI_API else prefs.dictationProvider
    val dictationProvider = CloudSpeechProvider.from(activeDictProviderType, prefs.aiCustomEndpoint)
    val keySaved = remember(activeDictProviderType) {
        secureKeyStorage.hasKey(activeDictProviderType) ||
            (dictationProvider != null && secureKeyStorage.readDictationKey(dictationProvider.name).isNotBlank())
    }
    val bestInstalled = remember(
        modelStates,
        prefs.selectedWhisperModelId,
        prefs.activeLocale,
        prefs.voiceMultilingualCodeSwitching
    ) {
        modelManager.bestInstalledSpeechModel(
            preferredId = prefs.selectedWhisperModelId,
            locale = prefs.activeLocale,
            preferMultilingual = prefs.voiceMultilingualCodeSwitching
        )
    }
    val recommendedForLocale = remember(prefs.activeLocale, prefs.voiceMultilingualCodeSwitching, totalRamGb) {
        DictationSetupAdvisor.recommendedLocalStt(
            locale = prefs.activeLocale,
            multilingual = prefs.voiceMultilingualCodeSwitching,
            totalRamGb = totalRamGb
        )
    }
    val cloudNeedsKey = prefs.voiceEngine.usesCloudAudio && (dictationProvider == null || !keySaved)
    val offlineReady = bestInstalled != null || localAndroidAvailable ||
        (!prefs.voiceEngine.usesCloudAudio && android.speech.SpeechRecognizer.isRecognitionAvailable(context))
    val dictationReady = micGranted && !cloudNeedsKey && (prefs.voiceEngine.usesCloudAudio || offlineReady)

    val defaultPromptPreview = remember(prefs.voiceCleanupUseSystemLanguage, prefs.activeLocale) {
        CleanupPromptBuilder.buildDefaultPrompt(
            activeKeyboardLocale = prefs.activeLocale,
            useSystemLanguage = prefs.voiceCleanupUseSystemLanguage
        )
    }
    var promptDraft by remember(prefs.voiceCleanupPrompt) {
        mutableStateOf(prefs.voiceCleanupPrompt)
    }

    // Simple OpenWhispr-style choices mapped onto the existing pipeline prefs.
    val simpleSttMode = DictationModeMapping.sttModeFor(prefs)
    val simpleCleanupMode = DictationModeMapping.cleanupModeFor(prefs)
    val installedSpeechModels = remember(modelStates) {
        LocalModelCatalog.speechModels.filter { modelStates[it.id] is ModelInstallState.Installed }
    }
    val installedLlmModels = remember(modelStates) {
        LocalModelCatalog.llmModels.filter { modelStates[it.id] is ModelInstallState.Installed }
    }
    val cleanupCloudProviders = remember {
        listOf(
            AiProviderType.GEMINI_API,
            AiProviderType.GROQ_API,
            AiProviderType.OPENROUTER_API,
            AiProviderType.XAI_API,
            AiProviderType.OPENAI_COMPATIBLE
        )
    }

    fun selectSimpleStt(mode: SimpleSttMode) {
        if (mode == simpleSttMode) return
        if (mode == SimpleSttMode.CLOUD) {
            val targetProv = when (prefs.sttPipelineMode) {
                SttPipelineMode.RAMBLER_DIRECT_AUDIO -> AiProviderType.GEMINI_API
                SttPipelineMode.CUSTOM_BYOK -> AiProviderType.OPENAI_COMPATIBLE
                else -> prefs.dictationProvider
            }
            if (CloudProviderPolicy.isCloudProvider(targetProv) &&
                !CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, targetProv)
            ) {
                pendingCloudVoiceConsent = targetProv to VoiceEngineMode.CLOUD
            } else {
                onUpdatePrefs { current ->
                    DictationModeMapping.applySttMode(current, mode, localAndroidAvailable)
                }
            }
        } else {
            onUpdatePrefs { current ->
                DictationModeMapping.applySttMode(current, mode, localAndroidAvailable)
            }
        }
    }

    fun selectSimpleCleanup(mode: SimpleCleanupMode) {
        if (mode == simpleCleanupMode) return
        when (mode) {
            SimpleCleanupMode.OFF -> onUpdatePrefs { current ->
                DictationModeMapping.applyCleanupMode(current, mode)
            }
            SimpleCleanupMode.LOCAL -> onUpdatePrefs { current ->
                DictationModeMapping.applyCleanupMode(
                    prefs = current,
                    mode = mode,
                    localLlmModelId = bestLocalLlmInstalled?.first?.id ?: current.selectedLlmModelId
                )
            }
            SimpleCleanupMode.CLOUD -> {
                val targetProv = when {
                    CloudProviderPolicy.isCloudProvider(prefs.cleanupProvider) -> prefs.cleanupProvider
                    hasGeminiKey -> AiProviderType.GEMINI_API
                    CloudProviderPolicy.isCloudProvider(prefs.dictationProvider) -> prefs.dictationProvider
                    else -> setupRecommendation.recommendedCloudProvider
                }
                val targetModel = if (targetProv == prefs.cleanupProvider && prefs.cleanupModel.isNotBlank()) {
                    prefs.cleanupModel
                } else {
                    AiModelCatalog.defaultTextModelFor(targetProv)
                }
                if (!CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, targetProv)) {
                    pendingCleanupCloudConsent = targetProv to targetModel
                } else {
                    onUpdatePrefs { current ->
                        DictationModeMapping.applyCleanupMode(
                            prefs = current,
                            mode = mode,
                            cloudProvider = targetProv,
                            cloudModel = targetModel
                        )
                    }
                }
            }
        }
    }

    fun selectCleanupCloudProvider(provider: AiProviderType) {
        val defModel = if (provider == prefs.cleanupProvider && prefs.cleanupModel.isNotBlank()) {
            prefs.cleanupModel
        } else {
            AiModelCatalog.defaultTextModelFor(provider)
        }
        if (CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, provider)) {
            onUpdatePrefs { current ->
                DictationModeMapping.applyCleanupMode(
                    prefs = current,
                    mode = SimpleCleanupMode.CLOUD,
                    cloudProvider = provider,
                    cloudModel = defModel
                )
            }
        } else {
            pendingCleanupCloudConsent = provider to defModel
        }
    }

    fun selectSttPipelineVariant(variant: SttPipelineMode) {
        val requiredConsent = when (variant) {
            SttPipelineMode.RAMBLER_DIRECT_AUDIO -> AiProviderType.GEMINI_API
            SttPipelineMode.CUSTOM_BYOK -> AiProviderType.OPENAI_COMPATIBLE
            else -> null
        }
        if (requiredConsent != null &&
            !CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, requiredConsent)
        ) {
            pendingPipelineConsent = requiredConsent to variant
        } else {
            onUpdatePrefs { current ->
                DictationModeMapping.applyExpertEngine(
                    prefs = current,
                    engine = if (current.voiceEngine.usesCloudAudio) current.voiceEngine else VoiceEngineMode.CLOUD,
                    pipelineMode = variant
                )
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            AppleGroupedSurface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                if (dictationReady) Color(0xFF34C759).copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (dictationReady) Icons.Rounded.Check else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = if (dictationReady) Color(0xFF34C759) else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = when {
                                !micGranted -> stringResource(R.string.voice_status_allow_mic)
                                cloudNeedsKey -> stringResource(R.string.voice_status_cloud_key)
                                bestInstalled == null && !prefs.voiceEngine.usesCloudAudio ->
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
                                bestInstalled != null -> {
                                    val name = bestInstalled.first.displayName.substringBefore(" (")
                                    val speed = bestInstalled.first.localizedSpeedBadge()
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
                    MinimalActionRow(
                        stringResource(R.string.voice_allow_mic_now),
                        MaterialTheme.colorScheme.primary
                    ) { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                } else if (bestInstalled == null) {
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        stringResource(R.string.voice_download_recommended_fmt, recommendedForLocale.approxSizeMb),
                        MaterialTheme.colorScheme.primary
                    ) {
                        onUpdatePrefs { it.copy(selectedWhisperModelId = recommendedForLocale.id) }
                        modelManager.startDownload(recommendedForLocale)
                    }
                }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.voice_mode_title))
                AppleGroupedSurface {
                    val modeRows = listOf(
                        Triple(
                            VoiceDictationMode.NATURAL_CLEANUP,
                            R.string.voice_mode_natural_title,
                            R.string.voice_mode_natural_desc
                        ),
                        Triple(
                            VoiceDictationMode.VERBATIM,
                            R.string.voice_mode_verbatim_title,
                            R.string.voice_mode_verbatim_desc
                        ),
                        Triple(
                            VoiceDictationMode.CONCISE,
                            R.string.voice_mode_concise_title,
                            R.string.voice_mode_concise_desc
                        )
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
                }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.voice_stt_simple_header))
                AppleGroupedSurface {
                    SimpleModeRow(
                        title = stringResource(R.string.voice_eng_local_title),
                        subtitle = if (bestInstalled != null) {
                            val name = bestInstalled.first.displayName.substringBefore(" (")
                            val speed = bestInstalled.first.localizedSpeedBadge()
                            if (speed.isNotEmpty()) "$name · $speed" else name
                        } else {
                            "${recommendedForLocale.displayName.substringBefore(" (")} · ${recommendedForLocale.approxSizeMb} MB"
                        },
                        selected = simpleSttMode == SimpleSttMode.LOCAL,
                        onClick = { selectSimpleStt(SimpleSttMode.LOCAL) }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    SimpleModeRow(
                        title = stringResource(R.string.voice_eng_system_title),
                        subtitle = stringResource(R.string.voice_eng_system_desc),
                        selected = simpleSttMode == SimpleSttMode.ANDROID,
                        onClick = { selectSimpleStt(SimpleSttMode.ANDROID) }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    SimpleModeRow(
                        title = stringResource(R.string.voice_stt_cloud_title),
                        subtitle = if (useLiveCloud) "Gemini Live" else prefs.dictationProvider.localizedLabel(),
                        selected = simpleSttMode == SimpleSttMode.CLOUD,
                        onClick = { selectSimpleStt(SimpleSttMode.CLOUD) }
                    )
                }
            }
        }

        if (simpleSttMode == SimpleSttMode.ANDROID) {
            item {
                AppleSectionFooter(stringResource(R.string.voice_stt_local_footer))
            }
        }

        if (simpleSttMode == SimpleSttMode.LOCAL) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (installedSpeechModels.size >= 2) {
                        AppleGroupedSurface {
                            MinimalDropdownRow(
                                title = stringResource(R.string.voice_active_speech_model),
                                selectedValue = bestInstalled?.first?.id ?: prefs.selectedWhisperModelId,
                                options = installedSpeechModels.map { spec ->
                                    DropdownOption(
                                        value = spec.id,
                                        label = spec.displayName.substringBefore(" ("),
                                        subtitle = spec.localizedSpeedBadge()
                                    )
                                },
                                onSelect = { id -> onUpdatePrefs { it.copy(selectedWhisperModelId = id) } }
                            )
                        }
                    }
                    LocalModelCatalogSection(
                        title = stringResource(R.string.voice_sherpa_title),
                        recommendationNote = stringResource(R.string.voice_sherpa_note),
                        models = LocalModelCatalog.sherpaModels,
                        selectedModelId = bestInstalled?.first?.id ?: prefs.selectedWhisperModelId,
                        states = modelStates,
                        onSelectModel = { spec -> onUpdatePrefs { it.copy(selectedWhisperModelId = spec.id) } },
                        onDownloadModel = { spec ->
                            onUpdatePrefs { it.copy(selectedWhisperModelId = spec.id) }
                            modelManager.startDownload(spec)
                        },
                        onCancelDownload = { spec -> modelManager.cancelDownload(spec.id) },
                        onDeleteModel = { spec -> modelManager.deleteModel(spec.id) },
                        onImportModel = { spec ->
                            pendingImportSpec = spec
                            importModelLauncher.launch(arrayOf("application/octet-stream", "application/x-bzip2", "*/*"))
                        },
                        onOpenUrl = { url -> context.openSettingsLink(url) },
                        showTechnicalDetails = false
                    )
                    AppleGroupedSurface {
                        SettingsDisclosure(
                            title = stringResource(R.string.voice_more_whisper),
                            expanded = whisperModelsExpanded
                        ) {
                            whisperModelsExpanded = !whisperModelsExpanded
                        }
                        AnimatedVisibility(
                            visible = whisperModelsExpanded,
                            enter = fadeIn(TapwingMotion.fastEffects()) + expandVertically(TapwingMotion.defaultSpatial()),
                            exit = fadeOut(TapwingMotion.fastEffects()) + shrinkVertically(TapwingMotion.fastSpatial())
                        ) {
                            Column {
                                AppleHairlineDivider(startIndent = 16.dp)
                                LocalModelCatalogListContent(
                                    models = LocalModelCatalog.whisperModels,
                                    selectedModelId = bestInstalled?.first?.id ?: prefs.selectedWhisperModelId,
                                    states = modelStates,
                                    onSelectModel = { spec -> onUpdatePrefs { it.copy(selectedWhisperModelId = spec.id) } },
                                    onDownloadModel = { spec ->
                                        if (bestInstalled == null) onUpdatePrefs { it.copy(selectedWhisperModelId = spec.id) }
                                        modelManager.startDownload(spec)
                                    },
                                    onCancelDownload = { spec -> modelManager.cancelDownload(spec.id) },
                                    onDeleteModel = { spec -> modelManager.deleteModel(spec.id) },
                                    onImportModel = { spec ->
                                        pendingImportSpec = spec
                                        importModelLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                    },
                                    onOpenUrl = { url -> context.openSettingsLink(url) },
                                    showTechnicalDetails = false
                                )
                            }
                        }
                    }
                }
            }
            item {
                AppleSectionFooter(stringResource(R.string.voice_stt_local_footer))
            }
        }

        if (simpleSttMode == SimpleSttMode.CLOUD) {
            item {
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
                        DropdownOption(
                            value = SttPipelineMode.TURBO_FREE_CASCADE,
                            label = stringResource(R.string.stt_mode_turbo_title),
                            subtitle = stringResource(R.string.stt_mode_turbo_desc)
                        ),
                        DropdownOption(
                            value = SttPipelineMode.RAMBLER_DIRECT_AUDIO,
                            label = stringResource(R.string.stt_mode_direct_title),
                            subtitle = stringResource(R.string.stt_mode_direct_desc)
                        ),
                        DropdownOption(
                            value = SttPipelineMode.CUSTOM_BYOK,
                            label = stringResource(R.string.stt_mode_custom_title),
                            subtitle = stringResource(R.string.stt_mode_custom_desc)
                        )
                    )
                    MinimalDropdownRow(
                        title = stringResource(R.string.stt_mode_title),
                        selectedValue = prefs.sttPipelineMode,
                        options = pipelineVariantOptions,
                        onSelect = { variant -> selectSttPipelineVariant(variant) }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        stringResource(R.string.voice_open_vault),
                        MaterialTheme.colorScheme.primary,
                        onClick = onOpenApiKeys
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        stringResource(R.string.voice_choose_models),
                        MaterialTheme.colorScheme.primary,
                        onClick = onOpenWritingTools
                    )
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
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.voice_consumer_lang_dict_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        stringResource(R.string.voice_multilingual_dictation),
                        prefs.voiceMultilingualCodeSwitching
                    ) { enabled ->
                        onUpdatePrefs {
                            it.copy(
                                voiceMultilingualCodeSwitching = enabled,
                                voiceStrictLanguageLock = if (enabled) false else it.voiceStrictLanguageLock
                            )
                        }
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        stringResource(R.string.voice_auto_bullets),
                        prefs.voiceAutoBulletLists
                    ) { enabled ->
                        onUpdatePrefs { it.copy(voiceAutoBulletLists = enabled) }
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
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.nav_languages_short),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenLanguages
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.nav_dictionary_short),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenDictionary
                    )
                }
                AppleSectionFooter(stringResource(R.string.voice_dialect_text_only_note))
            }
        }

        item {
            AppleGroupedSurface {
                SettingsDisclosure(stringResource(R.string.voice_advanced_settings), advanced) {
                    advanced = !advanced
                }
                AnimatedVisibility(
                    visible = advanced,
                    enter = fadeIn(TapwingMotion.fastEffects()) + expandVertically(TapwingMotion.defaultSpatial()),
                    exit = fadeOut(TapwingMotion.fastEffects()) + shrinkVertically(TapwingMotion.fastSpatial())
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        Column {
                            AppleSectionHeader(stringResource(R.string.voice_cleanup_simple_header))
                            SimpleModeRow(
                                title = stringResource(R.string.voice_cleanup_off_title),
                                subtitle = stringResource(R.string.voice_cleanup_off_desc),
                                selected = simpleCleanupMode == SimpleCleanupMode.OFF,
                                onClick = { selectSimpleCleanup(SimpleCleanupMode.OFF) }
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
                                onClick = { selectSimpleCleanup(SimpleCleanupMode.LOCAL) }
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
                                onClick = { selectSimpleCleanup(SimpleCleanupMode.CLOUD) }
                            )
                        }

                        if (simpleCleanupMode == SimpleCleanupMode.LOCAL) {
                            AppleHairlineDivider(startIndent = 16.dp)
                            Column {
                                if (prefs.cleanupProvider == AiProviderType.GEMINI_NANO) {
                                    MinimalValueRow(
                                        stringResource(R.string.wa_local_model),
                                        "Gemini Nano"
                                    )
                                } else if (installedLlmModels.size >= 2) {
                                    MinimalDropdownRow(
                                        title = stringResource(R.string.wa_local_model),
                                        selectedValue = bestLocalLlmInstalled?.first?.id ?: prefs.selectedLlmModelId,
                                        options = installedLlmModels.map { spec ->
                                            DropdownOption(
                                                value = spec.id,
                                                label = spec.shortEngineLabel,
                                                subtitle = spec.localizedSpeedBadge()
                                            )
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
                                        title = stringResource(
                                            R.string.voice_profile_download_llm_fmt,
                                            recLlm.shortEngineLabel,
                                            recLlm.approxSizeMb
                                        ),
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
                                MinimalActionRow(
                                    stringResource(R.string.voice_choose_models),
                                    MaterialTheme.colorScheme.primary,
                                    onClick = onOpenWritingTools
                                )
                            }
                        }

                        if (simpleCleanupMode == SimpleCleanupMode.CLOUD) {
                            AppleHairlineDivider(startIndent = 16.dp)
                            Column {
                                MinimalDropdownRow(
                                    title = stringResource(R.string.wa_provider),
                                    selectedValue = prefs.cleanupProvider,
                                    options = cleanupCloudProviders.map { prov ->
                                        val hasKey = secureKeyStorage.hasKey(prov)
                                        val label = prov.localizedLabel()
                                        DropdownOption(
                                            value = prov,
                                            label = if (hasKey) label else "$label · 🔑"
                                        )
                                    },
                                    onSelect = { prov -> selectCleanupCloudProvider(prov) }
                                )
                                val cleanupPresets = AiModelCatalog.textModelsFor(prefs.cleanupProvider)
                                if (cleanupPresets.isNotEmpty()) {
                                    AppleHairlineDivider(startIndent = 16.dp)
                                    val currentCleanupModel = prefs.cleanupModel.trim().ifBlank { cleanupPresets.first().id }
                                    val cleanupModelOptions = cleanupPresets.map { spec ->
                                        val tag = if (spec.isFreeTier) "FREE · " else ""
                                        DropdownOption(spec.id, "$tag${spec.label}")
                                    }.let { list ->
                                        if (list.any { it.value == currentCleanupModel }) {
                                            list
                                        } else {
                                            list + DropdownOption(currentCleanupModel, currentCleanupModel)
                                        }
                                    }
                                    MinimalDropdownRow(
                                        title = stringResource(R.string.wa_model),
                                        selectedValue = currentCleanupModel,
                                        options = cleanupModelOptions,
                                        onSelect = { id -> onUpdatePrefs { it.copy(cleanupModel = id) } }
                                    )
                                }
                                AppleHairlineDivider(startIndent = 16.dp)
                                MinimalActionRow(
                                    stringResource(R.string.voice_open_vault),
                                    MaterialTheme.colorScheme.primary,
                                    onClick = onOpenApiKeys
                                )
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
                                        promptDraft = it
                                        promptSavedNotice = false
                                    },
                                    isError = promptValidation is ValidationResult.Error,
                                    label = {
                                        Text(
                                            stringResource(R.string.voice_custom_prompt_label),
                                            fontSize = 12.sp
                                        )
                                    },
                                    placeholder = {
                                        Text(defaultPromptPreview.take(140) + "…", fontSize = 12.sp)
                                    },
                                    minLines = 3,
                                    maxLines = 6,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (promptValidation is ValidationResult.Error) {
                                    Text(
                                        text = promptValidation.reason.localizedMessage(),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                } else if (promptSavedNotice) {
                                    Text(
                                        text = stringResource(R.string.settings_saved_short),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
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
                                    ) {
                                        Text(stringResource(R.string.voice_save_prompt), fontSize = 13.sp)
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            promptDraft = ""
                                            promptSavedNotice = false
                                            onUpdatePrefs { it.copy(voiceCleanupPrompt = "") }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(stringResource(R.string.voice_default_btn), fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        AppleHairlineDivider(startIndent = 16.dp)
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
                                            onUpdatePrefs { current ->
                                                DictationModeMapping.applyExpertEngine(current, mode)
                                            }
                                        } else {
                                            pendingCloudVoiceConsent = targetProv to mode
                                        }
                                    } else {
                                        onUpdatePrefs { current ->
                                            DictationModeMapping.applyExpertEngine(current, mode)
                                        }
                                    }
                                }
                            )
                            val fallbackProviderOptions = listOf(
                                DropdownOption(AiProviderType.LOCAL_RULES, stringResource(R.string.wa_mode_instant)),
                                DropdownOption(AiProviderType.LOCAL_LLM, stringResource(R.string.wa_mode_local_ai))
                            ) + cleanupCloudProviders.filter { secureKeyStorage.hasKey(it) || it == prefs.dictationFallbackProvider || it == prefs.cleanupFallbackProvider }.map {
                                DropdownOption(it, it.localizedLabel())
                            }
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
                                        pendingFallbackCloudConsent = prov to applyFallback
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
                                        pendingFallbackCloudConsent = prov to applyFallback
                                    }
                                }
                            )
                        }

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
                                onImportModel = { spec ->
                                    pendingImportSpec = spec
                                    importModelLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                                },
                                onOpenUrl = { url -> context.openSettingsLink(url) },
                                showTechnicalDetails = true
                            )
                        }

                        AppleHairlineDivider(startIndent = 16.dp)
                        Column {
                            AppleSectionHeader(stringResource(R.string.voice_diag_header))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        if (diagRunning) return@FilledTonalButton
                                        if (!micGranted) {
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            return@FilledTonalButton
                                        }
                                        val target = bestInstalled
                                        if (target == null) {
                                            diagReport = resources.getString(R.string.voice_diag_download_first)
                                            return@FilledTonalButton
                                        }
                                        diagRunning = true
                                        diagReport = resources.getString(R.string.voice_diag_recording)
                                        scope.launch {
                                            val wav = File(context.cacheDir, "tapwing_diag_voice.wav")
                                            val rec = WavAudioRecorder()
                                            val started = rec.start(wav, {}, {}, { err ->
                                                diagReport = resources.getString(R.string.voice_diag_mic_error_fmt, err)
                                            })
                                            if (!started) {
                                                diagRunning = false
                                                return@launch
                                            }
                                            delay(3000L)
                                            val result = rec.stopAndGetResult()
                                            if (result == null) {
                                                diagRunning = false
                                                diagReport = resources.getString(R.string.voice_diag_no_audio)
                                                return@launch
                                            }
                                            diagReport = resources.getString(R.string.voice_diag_recognizing)
                                            val t0 = System.currentTimeMillis()
                                            val tr = LocalInferenceEngine.transcribeWav(
                                                wavPath = result.file.absolutePath,
                                                spec = target.first,
                                                modelPath = target.second,
                                                languageCode = if (prefs.voiceMultilingualCodeSwitching) null else KeyboardLocales.baseLang(prefs.activeLocale)
                                            )
                                            val ms = System.currentTimeMillis() - t0
                                            result.file.delete()
                                            diagRunning = false
                                            diagReport = tr.fold(
                                                onSuccess = { rawTxt ->
                                                    if (rawTxt.isBlank()) {
                                                        resources.getString(R.string.voice_diag_no_speech_fmt, result.peakSampleAbs)
                                                    } else {
                                                        val cleaned = NaturalVoiceCleaner.clean(
                                                            rawTranscript = rawTxt,
                                                            locale = prefs.activeLocale,
                                                            removeFillers = prefs.voiceRemoveFillers,
                                                            autoPunctuate = prefs.voiceAutoPunctuate,
                                                            multilingual = prefs.voiceMultilingualCodeSwitching,
                                                            autoBulletLists = prefs.voiceAutoBulletLists
                                                        )
                                                        "${target.first.shortEngineLabel} · ${ms} ms → „$cleaned“"
                                                    }
                                                },
                                                onFailure = { err ->
                                                    resources.getString(R.string.voice_error_ms_fmt, ms, err.localizedMessage.orEmpty())
                                                }
                                            )
                                        }
                                    },
                                    enabled = !diagRunning,
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.voice_mic_test_btn), fontSize = 13.sp, maxLines = 1)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        if (diagRunning) return@FilledTonalButton
                                        val target = bestInstalled
                                        if (target == null) {
                                            diagReport = resources.getString(R.string.voice_diag_download_first)
                                            return@FilledTonalButton
                                        }
                                        diagRunning = true
                                        diagReport = resources.getString(R.string.voice_tts_running)
                                        scope.launch {
                                            val wav = File(context.cacheDir, "tapwing_tts_16k.wav")
                                            val synth = VoiceSelfTest.synthesizeGermanWav16k(
                                                context = context,
                                                text = "Hallo, treffen wir uns morgen um fünfzehn Uhr im Büro?",
                                                dest16kWav = wav
                                            )
                                            if (synth.isFailure) {
                                                diagRunning = false
                                                diagReport = resources.getString(
                                                    R.string.voice_tts_error_fmt,
                                                    synth.exceptionOrNull()?.localizedMessage.orEmpty()
                                                )
                                                return@launch
                                            }
                                            val (file, wavInfo) = synth.getOrThrow()
                                            val t0 = System.currentTimeMillis()
                                            val tr = LocalInferenceEngine.transcribeWav(
                                                wavPath = file.absolutePath,
                                                spec = target.first,
                                                modelPath = target.second,
                                                languageCode = KeyboardLocales.baseLang(prefs.activeLocale)
                                            )
                                            val ms = System.currentTimeMillis() - t0
                                            file.delete()
                                            diagRunning = false
                                            diagReport = tr.fold(
                                                onSuccess = { rawTxt ->
                                                    val cleaned = NaturalVoiceCleaner.clean(
                                                        rawTranscript = rawTxt,
                                                        locale = prefs.activeLocale,
                                                        removeFillers = prefs.voiceRemoveFillers,
                                                        autoPunctuate = prefs.voiceAutoPunctuate
                                                    )
                                                    val preview = cleaned.ifBlank { resources.getString(R.string.voice_empty_marker) }
                                                    "${target.first.shortEngineLabel} ($wavInfo) · ${ms} ms → „$preview“"
                                                },
                                                onFailure = { err ->
                                                    resources.getString(R.string.voice_error_ms_fmt, ms, err.localizedMessage.orEmpty())
                                                }
                                            )
                                        }
                                    },
                                    enabled = !diagRunning,
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.voice_tts_btn), fontSize = 13.sp, maxLines = 1)
                                }
                            }
                            val reportText = diagReport
                            if (!reportText.isNullOrBlank()) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                Text(
                                    text = reportText,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                        }

                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(stringResource(R.string.voice_remove_fillers), prefs.voiceRemoveFillers) { v ->
                            onUpdatePrefs { it.copy(voiceRemoveFillers = v) }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(stringResource(R.string.voice_auto_punctuate), prefs.voiceAutoPunctuate) { v ->
                            onUpdatePrefs { it.copy(voiceAutoPunctuate = v) }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(stringResource(R.string.voice_prefer_kb_lang), prefs.voiceStrictLanguageLock) { v ->
                            onUpdatePrefs { it.copy(voiceStrictLanguageLock = v) }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(stringResource(R.string.voice_minimize_button), prefs.voiceMinimizeButton) { v ->
                            onUpdatePrefs { it.copy(voiceMinimizeButton = v) }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            stringResource(R.string.voice_cloud_send_context),
                            prefs.voiceCloudSendContext
                        ) { v -> onUpdatePrefs { it.copy(voiceCloudSendContext = v) } }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            stringResource(R.string.voice_cloud_send_vocab),
                            prefs.voiceCloudSendVocabulary
                        ) { v -> onUpdatePrefs { it.copy(voiceCloudSendVocabulary = v) } }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            stringResource(R.string.voice_ai_polish),
                            prefs.voiceAiPolish
                        ) { v -> onUpdatePrefs { it.copy(voiceAiPolish = v) } }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            stringResource(R.string.voice_lang_system_fmt, KeyboardLocales.systemLanguageDisplayName()),
                            prefs.voiceCleanupUseSystemLanguage
                        ) { v -> onUpdatePrefs { it.copy(voiceCleanupUseSystemLanguage = v) } }
                        AppleHairlineDivider(startIndent = 16.dp)
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.voice_resume_rotation), fontSize = 15.sp)
                                Text("${prefs.voiceRotationGraceMs} ms", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            }
                            Slider(
                                value = prefs.voiceRotationGraceMs.toFloat(),
                                onValueChange = { value ->
                                    onUpdatePrefs { it.copy(voiceRotationGraceMs = value.roundToInt().toLong()) }
                                },
                                valueRange = 500f..3500f
                            )
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalValueRow(
                            stringResource(R.string.voice_active_model),
                            bestInstalled?.first?.displayName ?: stringResource(R.string.voice_active_model_none)
                        )
                    }
                }
            }
        }
    }
}

/** One selectable row of the simple speech-recognition / cleanup choosers. */
@Composable
private fun SimpleModeRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
