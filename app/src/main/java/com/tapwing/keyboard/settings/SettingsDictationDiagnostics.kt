// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.VoiceSelfTest
import com.tapwing.keyboard.voice.WavAudioRecorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/**
 * Local voice self-test diagnostics (3s mic test & TTS benchmark) and fine-grained
 * voice/cleanup toggle controls for the advanced dictation panel.
 */
@Composable
internal fun VoiceDiagnosticsBlock(
    prefs: TapwingPrefs,
    micGranted: Boolean,
    bestInstalledSpeech: Pair<LocalModelSpec, File>?,
    onRequestMicPermission: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var diagRunning by remember { mutableStateOf(false) }
    var diagReport by remember { mutableStateOf<String?>(null) }

    Column {
        AppleSectionHeader(stringResource(R.string.voice_diag_header))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    if (diagRunning) return@FilledTonalButton
                    if (!micGranted) {
                        onRequestMicPermission()
                        return@FilledTonalButton
                    }
                    val target = bestInstalledSpeech ?: run {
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
            ) { Text(stringResource(R.string.voice_mic_test_btn), fontSize = 13.sp, maxLines = 1) }

            FilledTonalButton(
                onClick = {
                    if (diagRunning) return@FilledTonalButton
                    val target = bestInstalledSpeech ?: run {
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
            ) { Text(stringResource(R.string.voice_tts_btn), fontSize = 13.sp, maxLines = 1) }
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
}

@Composable
internal fun FineGrainedVoiceTogglesBlock(
    prefs: TapwingPrefs,
    bestInstalledSpeech: Pair<LocalModelSpec, File>?,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    Column {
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
        MinimalToggleRow(stringResource(R.string.voice_cloud_send_context), prefs.voiceCloudSendContext) { v ->
            onUpdatePrefs { it.copy(voiceCloudSendContext = v) }
        }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalToggleRow(stringResource(R.string.voice_cloud_send_vocab), prefs.voiceCloudSendVocabulary) { v ->
            onUpdatePrefs { it.copy(voiceCloudSendVocabulary = v) }
        }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalToggleRow(stringResource(R.string.voice_ai_polish), prefs.voiceAiPolish) { v ->
            onUpdatePrefs { it.copy(voiceAiPolish = v) }
        }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalToggleRow(
            stringResource(R.string.voice_lang_system_fmt, KeyboardLocales.systemLanguageDisplayName()),
            prefs.voiceCleanupUseSystemLanguage
        ) { v -> onUpdatePrefs { it.copy(voiceCleanupUseSystemLanguage = v) } }
        AppleHairlineDivider(startIndent = 16.dp)
        var graceSlider by remember(prefs.voiceRotationGraceMs) {
            mutableFloatStateOf(prefs.voiceRotationGraceMs.toFloat())
        }
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.voice_resume_rotation), fontSize = 15.sp)
                Text("${graceSlider.roundToInt()} ms", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
            Slider(
                value = graceSlider,
                onValueChange = { graceSlider = it },
                onValueChangeFinished = {
                    val next = graceSlider.roundToInt().toLong()
                    if (next != prefs.voiceRotationGraceMs) {
                        onUpdatePrefs { it.copy(voiceRotationGraceMs = next) }
                    }
                },
                valueRange = 500f..3500f
            )
        }
        AppleHairlineDivider(startIndent = 16.dp)
        MinimalValueRow(
            stringResource(R.string.voice_active_model),
            bestInstalledSpeech?.first?.displayName ?: stringResource(R.string.voice_active_model_none)
        )
    }
}
