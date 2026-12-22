// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import com.tapwing.keyboard.settings.SettingsActivity
import com.tapwing.keyboard.settings.SettingsRoute
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Standalone auxiliary Voice Input Method ("Tapwing Voice Typing" / "Tapwing Spracheingabe")
 * selectable independently in Android's system keyboard list — even while another main keyboard
 * is active, matching the system "Voice typing" slot UX cleanly without eager model warming.
 */
class TapwingVoiceInputMethodService : InputMethodService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var runner: ExternalVoiceSessionRunner
    private lateinit var prefsRepo: TapwingPreferencesRepository
    private var screenOffReceiver: BroadcastReceiver? = null

    private var activeJob: Job? = null
    private var isListening = false
    private var statusView: TextView? = null
    private var levelBar: ProgressBar? = null
    private var micButton: Button? = null

    override fun onCreate() {
        super.onCreate()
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
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val bgColor = if (nightMode) 0xFF1A1C22.toInt() else 0xFFF3F4F8.toInt()
        val cardColor = if (nightMode) 0xFF252832.toInt() else 0xFFFFFFFF.toInt()
        val textColor = if (nightMode) 0xFFEAECEF.toInt() else 0xFF1C1E26.toInt()
        val accentColor = 0xFF2563EB.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            setPadding(dp(16), dp(14), dp(16), dp(20))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(20).toFloat()
            }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val status = TextView(this).apply {
            text = getString(R.string.voice_ime_tap_to_speak)
            textSize = 15f
            setTextColor(textColor)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusView = status

        val switchImeBtn = Button(this).apply {
            text = getString(R.string.voice_ime_switch_keyboard)
            isAllCaps = false
            setOnClickListener { switchBackToKeyboard() }
        }

        topRow.addView(status)
        topRow.addView(switchImeBtn)

        val rms = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 10
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8))
            params.topMargin = dp(10)
            params.bottomMargin = dp(12)
            layoutParams = params
        }
        levelBar = rms

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val mic = Button(this).apply {
            text = getString(R.string.voice_ime_start_btn)
            isAllCaps = false
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                setColor(accentColor)
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { toggleCapture() }
        }
        micButton = mic

        val backspaceBtn = Button(this).apply {
            text = "⌫"
            setOnClickListener {
                currentInputConnection?.deleteSurroundingText(1, 0)
            }
        }

        val settingsBtn = Button(this).apply {
            text = "⚙"
            setOnClickListener { openVoiceSettings() }
        }

        actionRow.addView(mic)
        actionRow.addView(backspaceBtn)
        actionRow.addView(settingsBtn)

        card.addView(topRow)
        card.addView(rms)
        card.addView(actionRow)
        root.addView(card)
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        updateUi(listening = false, label = getString(R.string.voice_ime_tap_to_speak), level = 10)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopAndCancelCapture()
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
                        val scaled = (((db + 2f) / 14f) * 100f).toInt().coerceIn(8, 100)
                        levelBar?.post { levelBar?.progress = scaled }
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
                if (text.isNotBlank()) {
                    currentInputConnection?.commitText("$text ", 1)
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
        statusView?.text = label
        levelBar?.progress = level
        micButton?.text = getString(if (listening) R.string.voice_ime_stop_btn else R.string.voice_ime_start_btn)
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
