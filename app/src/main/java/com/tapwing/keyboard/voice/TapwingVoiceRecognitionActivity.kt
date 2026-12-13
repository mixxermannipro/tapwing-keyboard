// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.R
import com.tapwing.keyboard.settings.SettingsActivity
import com.tapwing.keyboard.settings.SettingsRoute
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.launch

private enum class VoiceActivityPhase {
    PERMISSION_REQUIRED,
    LISTENING,
    PROCESSING,
    NO_MODEL,
    ERROR
}

/**
 * Handles `RecognizerIntent.ACTION_RECOGNIZE_SPEECH` launched by browsers (Brave, Firefox)
 * and Android search bars when Tapwing is chosen as the voice input provider.
 */
class TapwingVoiceRecognitionActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val languageHint = intent?.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
        val preferOffline = intent?.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false) ?: false
        val prompt = intent?.getStringExtra(RecognizerIntent.EXTRA_PROMPT).orEmpty()

        setContent {
            TapwingTheme {
                VoiceRecognitionSheet(
                    prompt = prompt,
                    languageHint = languageHint,
                    preferOffline = preferOffline,
                    onResult = { text ->
                        setResult(
                            RESULT_OK,
                            Intent().putStringArrayListExtra(
                                RecognizerIntent.EXTRA_RESULTS,
                                arrayListOf(text)
                            )
                        )
                        finish()
                    },
                    onCancel = {
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onOpenVoiceSettings = {
                        startActivity(
                            Intent(this, SettingsActivity::class.java)
                                .putExtra(SettingsActivity.EXTRA_INITIAL_ROUTE, SettingsRoute.VOICE.name)
                        )
                        setResult(RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
private fun VoiceRecognitionSheet(
    prompt: String,
    languageHint: String?,
    preferOffline: Boolean,
    onResult: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenVoiceSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runner = remember(context) { ExternalVoiceSessionRunner(context) }

    var phase by remember {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        mutableStateOf(if (granted) VoiceActivityPhase.LISTENING else VoiceActivityPhase.PERMISSION_REQUIRED)
    }
    var rmsLevel by remember { mutableFloatStateOf(0f) }
    var errorDetail by remember { mutableStateOf("") }

    suspend fun beginCapture() {
        phase = VoiceActivityPhase.LISTENING
        runCatchingCancellable {
            val started = runner.startListening(
                languageHint = languageHint,
                preferOffline = preferOffline,
                onReady = {},
                onRmsDb = { db ->
                    rmsLevel = ((db + 2f) / 14f).coerceIn(0.08f, 1f)
                },
                onError = { msg ->
                    errorDetail = msg
                    phase = VoiceActivityPhase.ERROR
                }
            )
            if (!started) {
                phase = VoiceActivityPhase.ERROR
            }
        }.onFailure { err ->
            if (err is ExternalVoiceNoModelException) {
                phase = VoiceActivityPhase.NO_MODEL
            } else {
                errorDetail = err.localizedMessage.orEmpty()
                phase = VoiceActivityPhase.ERROR
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        phase = if (granted) VoiceActivityPhase.LISTENING else VoiceActivityPhase.PERMISSION_REQUIRED
    }

    LaunchedEffect(phase) {
        if (phase == VoiceActivityPhase.LISTENING) {
            beginCapture()
        }
    }

    DisposableEffect(runner) {
        onDispose { runner.cancel() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        when (phase) {
                            VoiceActivityPhase.PROCESSING -> CircularProgressIndicator(modifier = Modifier.size(26.dp))
                            VoiceActivityPhase.LISTENING -> Icon(
                                Icons.Rounded.Mic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(28.dp)
                            )
                            else -> Icon(
                                Icons.Rounded.Stop,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }

                Text(
                    text = prompt.ifBlank { stringResource(R.string.voice_recognition_activity_label) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                val subtitle = when (phase) {
                    VoiceActivityPhase.PERMISSION_REQUIRED -> stringResource(R.string.voice_service_perm_needed)
                    VoiceActivityPhase.LISTENING -> stringResource(R.string.voice_service_listening)
                    VoiceActivityPhase.PROCESSING -> stringResource(R.string.voice_service_processing)
                    VoiceActivityPhase.NO_MODEL -> stringResource(R.string.voice_service_no_model)
                    VoiceActivityPhase.ERROR -> errorDetail.ifBlank { stringResource(R.string.voice_service_error_generic) }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (phase == VoiceActivityPhase.LISTENING) {
                    LinearProgressIndicator(
                        progress = { rmsLevel },
                        modifier = Modifier.fillMaxWidth(),
                        strokeCap = StrokeCap.Round
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = {
                        runner.cancel()
                        onCancel()
                    }) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    when (phase) {
                        VoiceActivityPhase.PERMISSION_REQUIRED -> {
                            Button(onClick = { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                                Text(stringResource(R.string.voice_service_grant_mic))
                            }
                        }
                        VoiceActivityPhase.LISTENING -> {
                            Button(onClick = {
                                scope.launch {
                                    phase = VoiceActivityPhase.PROCESSING
                                    runner.stopAndTranscribe()
                                        .onSuccess { text ->
                                            if (text.isBlank()) {
                                                phase = VoiceActivityPhase.ERROR
                                            } else {
                                                onResult(text)
                                            }
                                        }
                                        .onFailure { err ->
                                            errorDetail = err.localizedMessage.orEmpty()
                                            phase = if (err is ExternalVoiceNoModelException) {
                                                VoiceActivityPhase.NO_MODEL
                                            } else {
                                                VoiceActivityPhase.ERROR
                                            }
                                        }
                                }
                            }) {
                                Text(stringResource(R.string.voice_service_stop_insert))
                            }
                        }
                        VoiceActivityPhase.NO_MODEL -> {
                            Button(onClick = onOpenVoiceSettings) {
                                Text(stringResource(R.string.voice_service_open_models))
                            }
                        }
                        VoiceActivityPhase.ERROR -> {
                            OutlinedButton(onClick = { scope.launch { beginCapture() } }) {
                                Text(stringResource(R.string.voice_service_retry))
                            }
                        }
                        VoiceActivityPhase.PROCESSING -> Unit
                    }
                }
            }
        }
    }
}
