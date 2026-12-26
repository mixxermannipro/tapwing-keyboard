// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import com.tapwing.keyboard.ime.attachViewTreeOwners
import com.tapwing.keyboard.ime.isDarkThemeForNavBar
import com.tapwing.keyboard.settings.SettingsActivity
import com.tapwing.keyboard.settings.SettingsRoute
import com.tapwing.keyboard.ui.theme.TapwingTheme
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class VoiceImeUiState(
    val isListening: Boolean = false,
    val status: String = "",
    val level: Int = 10
) {
    val levelFraction: Float = level.coerceIn(0, 100) / 100f
}

internal fun voiceImeMicLabelRes(isListening: Boolean): Int =
    if (isListening) R.string.voice_ime_stop_btn else R.string.voice_ime_start_btn

internal fun scaledVoiceLevel(db: Float): Int =
    (((db + 2f) / 14f) * 100f).toInt().coerceIn(8, 100)

internal fun voiceCommitText(text: String?): String? =
    if (text.isNullOrBlank()) null else "$text "

/**
 * Standalone auxiliary Voice Input Method ("Tapwing Voice Typing" / "Tapwing Spracheingabe")
 * selectable independently in Android's system keyboard list — even while another main keyboard
 * is active, matching the system "Voice typing" slot UX cleanly without eager model warming.
 */
class TapwingVoiceInputMethodService :
    InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val voiceUiState = MutableStateFlow(VoiceImeUiState())
    private lateinit var runner: ExternalVoiceSessionRunner
    private lateinit var prefsRepo: TapwingPreferencesRepository
    private var screenOffReceiver: BroadcastReceiver? = null

    private var activeJob: Job? = null
    private var isListening = false

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        runner = ExternalVoiceSessionRunner(applicationContext)
        prefsRepo = TapwingPreferencesRepository.getInstance(applicationContext)
        registerScreenOffReceiver()
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_SCREEN_OFF) return
                stopAndCancelCapture()
                if (::runner.isInitialized) {
                    runner.releaseNativeEngines()
                }
            }
        }
        screenOffReceiver = receiver
        runCatching {
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun unregisterScreenOffReceiver() {
        val receiver = screenOffReceiver ?: return
        screenOffReceiver = null
        runCatching { unregisterReceiver(receiver) }
    }

    override fun onCreateInputView(): View {
        attachViewTreeOwners(window?.window?.decorView, this, this, this)
        if (voiceUiState.value.status.isEmpty()) {
            voiceUiState.value = VoiceImeUiState(status = getString(R.string.voice_ime_tap_to_speak))
        }
        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            attachViewTreeOwners(this, this@TapwingVoiceInputMethodService, this@TapwingVoiceInputMethodService, this@TapwingVoiceInputMethodService)
            setContent {
                val state by voiceUiState.collectAsState()
                val prefs by prefsRepo.prefsFlow.collectAsState(initial = TapwingPrefs())
                val baseCtx = LocalContext.current
                val systemNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                val isDark = isDarkThemeForNavBar(prefs, systemNight)
                LaunchedEffect(isDark) {
                    window?.window?.let { win ->
                        WindowInsetsControllerCompat(win, win.decorView).isAppearanceLightNavigationBars = !isDark
                    }
                }
                val localizedCtx = remember(baseCtx, prefs.appUiLocale) {
                    KeyboardLocales.localizedContext(baseCtx, prefs.appUiLocale)
                }
                CompositionLocalProvider(LocalContext provides localizedCtx) {
                    VoiceImeContent(
                        state = state,
                        prefs = prefs,
                        onToggleCapture = { toggleCapture() },
                        onSwitchKeyboard = { switchBackToKeyboard() },
                        onBackspace = { currentInputConnection?.deleteSurroundingText(1, 0) },
                        onOpenSettings = { openVoiceSettings() }
                    )
                }
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        updateUi(listening = false, label = getString(R.string.voice_ime_tap_to_speak), level = 10)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopAndCancelCapture()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            stopAndCancelCapture()
            if (::runner.isInitialized) {
                runner.releaseNativeEngines()
            }
        } else if (!isListening && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            if (::runner.isInitialized) {
                runner.releaseNativeEngines()
            }
        }
    }

    override fun onDestroy() {
        unregisterScreenOffReceiver()
        stopAndCancelCapture()
        if (::runner.isInitialized) {
            runner.releaseNativeEngines()
        }
        serviceScope.cancel()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
        super.onDestroy()
    }

    private fun toggleCapture() {
        if (isListening) {
            finishCaptureAndCommit()
        } else {
            startCapture()
        }
    }

    private fun startCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            updateUi(listening = false, label = getString(R.string.voice_service_perm_needed), level = 10)
            openVoiceSettings()
            return
        }

        activeJob?.cancel()
        runner.cancel()
        isListening = true
        updateUi(listening = true, label = getString(R.string.voice_service_listening), level = 20)

        activeJob = serviceScope.launch {
            runCatchingCancellable {
                val editorInfo = currentInputEditorInfo
                val isSensitiveEditor = SensitiveEditorGuard.isSensitiveEditor(editorInfo)
                val noPersonalizedLearning =
                    ((editorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
                val incognito = runCatchingCancellable { prefsRepo.prefsFlow.first().incognitoMode }
                    .getOrDefault(true)
                val started = runner.startListening(
                    languageHint = null,
                    preferOffline = incognito,
                    onReady = {
                        updateUi(listening = true, label = getString(R.string.voice_service_listening), level = 24)
                    },
                    onRmsDb = { db ->
                        voiceUiState.update { it.copy(level = scaledVoiceLevel(db)) }
                    },
                    onError = { msg ->
                        isListening = false
                        updateUi(listening = false, label = msg, level = 10)
                    },
                    isSensitiveEditor = isSensitiveEditor,
                    noPersonalizedLearning = noPersonalizedLearning
                )
                if (!started) {
                    isListening = false
                    updateUi(listening = false, label = getString(R.string.voice_service_error_generic), level = 10)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                isListening = false
                val msg = if (err is ExternalVoiceNoModelException) {
                    formatNoModelNotice(err)
                } else {
                    getString(R.string.voice_service_error_generic)
                }
                updateUi(listening = false, label = msg, level = 10)
            }
        }
    }

    private fun finishCaptureAndCommit() {
        isListening = false
        updateUi(listening = false, label = getString(R.string.voice_service_processing), level = 45)
        activeJob?.cancel()
        activeJob = serviceScope.launch {
            val result = runner.stopAndTranscribe()
            result.onSuccess { text ->
                val committed = voiceCommitText(text)
                if (committed != null) {
                    currentInputConnection?.commitText(committed, 1)
                    updateUi(listening = false, label = getString(R.string.voice_ime_tap_to_speak), level = 10)
                } else {
                    updateUi(listening = false, label = getString(R.string.voice_ime_nothing_heard), level = 10)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = if (err is ExternalVoiceNoModelException) {
                    formatNoModelNotice(err)
                } else {
                    getString(R.string.voice_service_error_generic)
                }
                updateUi(listening = false, label = msg, level = 10)
            }
        }
    }

    private fun formatNoModelNotice(err: ExternalVoiceNoModelException): String {
        val base = getString(R.string.voice_service_no_model)
        return if (err.blockedByPrivacy) {
            "${getString(R.string.voice_consumer_processing_footer)} $base"
        } else {
            base
        }
    }

    private fun stopAndCancelCapture() {
        isListening = false
        activeJob?.cancel()
        activeJob = null
        runner.cancel()
    }

    private fun updateUi(listening: Boolean, label: String, level: Int) {
        voiceUiState.value = VoiceImeUiState(isListening = listening, status = label, level = level)
    }

    private fun switchBackToKeyboard() {
        stopAndCancelCapture()
        val switched = runCatching { switchToPreviousInputMethod() }.getOrDefault(false)
        if (!switched) {
            runCatching {
                getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
            }
        }
    }

    private fun openVoiceSettings() {
        stopAndCancelCapture()
        runCatching {
            val intent = Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_INITIAL_ROUTE, SettingsRoute.VOICE.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    }
}

@Composable
private fun VoiceImeContent(
    state: VoiceImeUiState,
    prefs: TapwingPrefs,
    onToggleCapture: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onBackspace: () -> Unit,
    onOpenSettings: () -> Unit
) {
    TapwingTheme(
        themeMode = prefs.themeMode,
        darkModePreference = prefs.darkMode,
        appleModeEnabled = prefs.appleModeEnabled,
        highContrast = prefs.highContrastKeys
    ) {
        val animatedLevel by animateFloatAsState(
            targetValue = state.levelFraction,
            animationSpec = tween(durationMillis = 120),
            label = "voiceLevel"
        )
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 20.dp + navBarBottom)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 14.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = state.status,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onSwitchKeyboard) {
                                Text(stringResource(R.string.voice_ime_switch_keyboard))
                            }
                        }
                        LinearProgressIndicator(
                            progress = { animatedLevel },
                            drawStopIndicator = {},
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 12.dp)
                                .height(8.dp)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = onToggleCapture,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text(stringResource(voiceImeMicLabelRes(state.isListening)))
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            IconButton(onClick = onBackspace) {
                                Text(text = "⌫", style = MaterialTheme.typography.titleMedium)
                            }
                            IconButton(onClick = onOpenSettings) {
                                Text(text = "⚙", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}
