// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * System-wide Android [RecognitionService] backed by Tapwing's private local/consented voice pipeline.
 * Allows users to select Tapwing as their system Voice Recognition provider in Android settings.
 */
class TapwingRecognitionService : RecognitionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var runner: ExternalVoiceSessionRunner
    private lateinit var prefsRepo: TapwingPreferencesRepository
    private var screenOffReceiver: BroadcastReceiver? = null
    private var activeJob: Job? = null
    private val speechStarted = AtomicBoolean(false)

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
                activeJob?.cancel()
                activeJob = null
                speechStarted.set(false)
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

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        val cb = listener ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            runCatching { cb.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }
            return
        }

        activeJob?.cancel()
        runner.cancel()
        speechStarted.set(false)

        val languageHint = recognizerIntent?.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
        val preferOffline = recognizerIntent?.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false) ?: false

        activeJob = serviceScope.launch {
            runCatchingCancellable {
                val incognito = runCatchingCancellable { prefsRepo.prefsFlow.first().incognitoMode }
                    .getOrDefault(true)
                val started = runner.startListening(
                    languageHint = languageHint,
                    preferOffline = preferOffline || incognito,
                    onReady = {
                        runCatching { cb.readyForSpeech(Bundle()) }
                    },
                    onRmsDb = { rms ->
                        if (speechStarted.compareAndSet(false, true)) {
                            runCatching { cb.beginningOfSpeech() }
                        }
                        runCatching { cb.rmsChanged(rms) }
                    },
                    onError = {
                        runCatching { cb.error(SpeechRecognizer.ERROR_AUDIO) }
                    }
                )
                if (!started) {
                    runCatching { cb.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val code = if (err is ExternalVoiceNoModelException) {
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                } else {
                    SpeechRecognizer.ERROR_CLIENT
                }
                withContext(Dispatchers.Main.immediate) {
                    runCatching { cb.error(code) }
                }
            }
        }
    }

    override fun onStopListening(listener: Callback?) {
        val cb = listener ?: return
        activeJob?.cancel()
        activeJob = serviceScope.launch {
            runCatching { cb.endOfSpeech() }
            val result = runner.stopAndTranscribe()
            result.onSuccess { transcript ->
                if (transcript.isBlank()) {
                    runCatching { cb.error(SpeechRecognizer.ERROR_NO_MATCH) }
                } else {
                    val bundle = Bundle().apply {
                        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(transcript))
                    }
                    runCatching { cb.results(bundle) }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val code = if (err is ExternalVoiceNoModelException) {
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                } else {
                    SpeechRecognizer.ERROR_CLIENT
                }
                runCatching { cb.error(code) }
            }
        }
    }

    override fun onCancel(listener: Callback?) {
        activeJob?.cancel()
        activeJob = null
        runner.cancel()
        listener?.let { cb -> runCatching { cb.endOfSpeech() } }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            activeJob?.cancel()
            activeJob = null
            speechStarted.set(false)
            if (::runner.isInitialized) {
                runner.releaseNativeEngines()
            }
        } else if (activeJob?.isActive != true && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            if (::runner.isInitialized) {
                runner.releaseNativeEngines()
            }
        }
    }

    override fun onDestroy() {
        unregisterScreenOffReceiver()
        activeJob?.cancel()
        activeJob = null
        if (::runner.isInitialized) {
            runner.releaseNativeEngines()
        }
        serviceScope.cancel()
        super.onDestroy()
    }
}
