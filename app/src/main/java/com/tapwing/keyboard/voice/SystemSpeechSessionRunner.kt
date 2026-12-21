// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.tapwing.keyboard.data.KeyboardLocales

/**
 * Owns Android [SpeechRecognizer] session lifecycle, segment restarts, offline support probing,
 * and accumulated partial/final segment stitching for system-speech fallback paths.
 */
internal class SystemSpeechSessionRunner(
    private val context: Context,
    private val mainHandler: Handler,
    private val isCurrentGeneration: (Int) -> Boolean,
    private val isSessionActive: () -> Boolean,
    private val isStopRequested: () -> Boolean,
    private val isFormattingEnabled: () -> Boolean,
    private val onElapsedSeconds: (Int) -> Unit,
    private val onMaxDurationReached: () -> Unit,
    private val onStateReady: (isListening: Boolean, isProcessing: Boolean, activeLocaleTag: String) -> Unit,
    private val onRmsChanged: (Float) -> Unit,
    private val onEndOfSpeechWhileStopping: () -> Unit,
    private val onPartialJoined: (String) -> Unit,
    private val onSegmentRestartUi: (partialText: String) -> Unit,
    private val onCommitText: (String) -> Unit,
    private val onFatalSessionError: (wasStopping: Boolean, restartableError: Boolean, message: String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null
    private var supportRecognizer: SpeechRecognizer? = null
    private var checkedLanguageTag: String? = null
    private var checkedLanguageAt: Long = 0L
    var readyLanguageTag: String? = null
        private set

    private var useOfflineAndroidSession: Boolean = false
    private var systemSpeechStartedAtMs: Long = 0L
    private var consecutiveSegmentErrors: Int = 0
    private var segmentSpeechEnded: Boolean = false
    private var lastPartialChangedAt: Long = 0L
    private val accumulated = StringBuilder()
    private var segmentPartial: String = ""

    fun prepareOfflineSpeech(locale: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !isOnDeviceSpeechAvailable(context)) return
        val tag = KeyboardLocales.specFor(locale).bcp47Tag
        val now = SystemClock.elapsedRealtime()
        if (checkedLanguageTag == tag && now - checkedLanguageAt < 60_000L) return
        checkedLanguageTag = tag
        checkedLanguageAt = now
        supportRecognizer?.destroy()
        supportRecognizer = null
        val checker = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull() ?: return
        supportRecognizer = checker
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        fun finish(installed: Boolean) {
            if (supportRecognizer !== checker) return
            supportRecognizer = null
            readyLanguageTag = tag.takeIf { installed }
            checker.destroy()
        }
        runCatching {
            checker.checkRecognitionSupport(
                intent,
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        finish(
                            support.installedOnDeviceLanguages.any {
                                it.replace('_', '-').equals(tag, ignoreCase = true)
                            }
                        )
                    }

                    override fun onError(error: Int) = finish(installed = false)
                }
            )
        }.onFailure { finish(installed = false) }
    }

    fun startSession(
        generation: Int,
        locale: String,
        strictLanguageLock: Boolean,
        onDevice: Boolean
    ) {
        useOfflineAndroidSession = onDevice
        accumulated.setLength(0)
        segmentPartial = ""
        consecutiveSegmentErrors = 0
        systemSpeechStartedAtMs = SystemClock.elapsedRealtime()
        scheduleTimer(generation)
        startSegment(generation, locale, strictLanguageLock)
    }

    fun finishAndCommit(generation: Int) {
        val sr = recognizer
        if (sr == null) {
            appendSegment(segmentPartial)
            val text = takeAccumulatedTrimmed()
            onCommitText(text)
            return
        }
        val speechHadEnded = segmentSpeechEnded
        runCatching { sr.stopListening() }
        val waitMs = when {
            segmentPartial.isBlank() -> 2_200L
            speechHadEnded && SystemClock.elapsedRealtime() - lastPartialChangedAt >= 220L -> 650L
            else -> 1_200L
        }
        mainHandler.postDelayed({
            if (isCurrentGeneration(generation) && isSessionActive()) {
                appendSegment(segmentPartial)
                val text = takeAccumulatedTrimmed()
                onCommitText(text)
            }
        }, waitMs)
    }

    fun resetSegmentBuffers() {
        accumulated.setLength(0)
        segmentPartial = ""
        destroyRecognizer()
    }

    fun destroy() {
        resetSegmentBuffers()
        supportRecognizer?.destroy()
        supportRecognizer = null
    }

    private fun scheduleTimer(generation: Int) {
        mainHandler.postDelayed({
            if (isCurrentGeneration(generation) && isSessionActive() && !isStopRequested()) {
                val secs = ((SystemClock.elapsedRealtime() - systemSpeechStartedAtMs) / 1000L).toInt()
                onElapsedSeconds(secs)
                if (secs >= MAX_RECORDING_SECONDS) {
                    onMaxDurationReached()
                } else {
                    scheduleTimer(generation)
                }
            }
        }, 1_000L)
    }

    private fun startSegment(generation: Int, locale: String, strictLanguageLock: Boolean) {
        destroyRecognizer()
        val languageTag = KeyboardLocales.specFor(locale).bcp47Tag
        val localRecognizer = useOfflineAndroidSession
        val sr = runCatching {
            if (localRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            }
        }.getOrElse {
            onFatalSessionError(false, false, mapSpeechError(SpeechRecognizer.ERROR_CLIENT, locale))
            return
        }
        recognizer = sr
        segmentPartial = ""
        segmentSpeechEnded = false

        fun isCurrent() = isCurrentGeneration(generation) && isSessionActive() && recognizer === sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!isCurrent()) return
                onStateReady(!isStopRequested(), isStopRequested(), languageTag)
            }

            override fun onBeginningOfSpeech() {
                if (isCurrent()) {
                    segmentSpeechEnded = false
                    consecutiveSegmentErrors = 0
                }
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isCurrent()) return
                onRmsChanged(rmsdB.coerceIn(-2f, 12f))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (!isCurrent()) return
                segmentSpeechEnded = true
                if (isStopRequested()) {
                    onEndOfSpeechWhileStopping()
                }
            }

            override fun onError(error: Int) {
                if (!isCurrent()) return
                val stopRequested = isStopRequested()
                if (shouldRestartSpeechSegment(stopRequested, error, consecutiveSegmentErrors)) {
                    appendSegment(segmentPartial)
                    consecutiveSegmentErrors++
                    val backoffMs = when {
                        consecutiveSegmentErrors <= 1 -> 150L
                        consecutiveSegmentErrors == 2 -> 300L
                        else -> 500L
                    }
                    scheduleNextSegment(generation, locale, strictLanguageLock, delayMs = backoffMs)
                    return
                }
                appendSegment(segmentPartial)
                val message = mapSpeechError(error, locale)
                val text = accumulated.toString().trim()
                if (text.isNotEmpty()) {
                    accumulated.setLength(0)
                    onCommitText(text)
                } else {
                    onFatalSessionError(stopRequested, error in RESTARTABLE_ERRORS, message)
                }
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent()) return
                consecutiveSegmentErrors = 0
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                appendSegment(if (best.isNotEmpty()) best else segmentPartial)
                if (isStopRequested()) {
                    onCommitText(takeAccumulatedTrimmed())
                } else {
                    scheduleNextSegment(generation, locale, strictLanguageLock, delayMs = 40L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent()) return
                consecutiveSegmentErrors = 0
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = matches?.firstOrNull().orEmpty()
                if (text.isNotEmpty()) {
                    if (segmentPartial != text) lastPartialChangedAt = SystemClock.elapsedRealtime()
                    segmentPartial = text
                    onPartialJoined(IncrementalWhisper.joinTranscriptSegments(accumulated.toString(), text))
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isFormattingEnabled()) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_LATENCY)
                putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, true)
            }
            if (localRecognizer) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (strictLanguageLock) putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 20_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 20_000L)
            if (strictLanguageLock) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            }
        }
        try {
            sr.startListening(intent)
        } catch (_: RuntimeException) {
            onFatalSessionError(false, false, mapSpeechError(SpeechRecognizer.ERROR_CLIENT, locale))
        }
    }

    private fun scheduleNextSegment(
        generation: Int,
        locale: String,
        strictLanguageLock: Boolean,
        delayMs: Long
    ) {
        destroyRecognizer()
        segmentPartial = ""
        onSegmentRestartUi(accumulated.toString().trim())
        mainHandler.postDelayed({
            if (isCurrentGeneration(generation) && isSessionActive() && !isStopRequested()) {
                startSegment(generation, locale, strictLanguageLock)
            }
        }, delayMs)
    }

    private fun appendSegment(text: String) {
        val clean = text.trim()
        segmentPartial = ""
        if (clean.isEmpty()) return
        val joined = joinContinuationSegment(accumulated.toString(), clean)
        accumulated.setLength(0)
        accumulated.append(joined)
    }

    private fun takeAccumulatedTrimmed(): String {
        val text = accumulated.toString().trim()
        accumulated.setLength(0)
        return text
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    companion object {
        private const val MAX_RECORDING_SECONDS = 3600
        internal const val MAX_CONSECUTIVE_SPEECH_ERRORS = 5

        private val RESTARTABLE_ERRORS = setOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        )

        fun isOnDeviceSpeechAvailable(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        internal fun shouldRestartSpeechSegment(
            stopRequested: Boolean,
            error: Int,
            consecutiveErrors: Int
        ): Boolean = !stopRequested && error in RESTARTABLE_ERRORS && consecutiveErrors < MAX_CONSECUTIVE_SPEECH_ERRORS

        private val LOWERCASE_CONTINUATION_WORDS = setOf(
            "dass", "weil", "wenn", "obwohl", "damit", "sodass", "sobald", "falls", "nachdem", "bevor", "während",
            "und", "oder", "aber", "denn", "sondern", "um", "zu", "in", "mit", "für", "auf", "bei", "von",
            "that", "because", "when", "if", "although", "since", "while", "before", "after", "unless", "until",
            "and", "or", "but", "so", "for", "with", "to", "in", "on", "at", "from", "by", "as",
            // fr, es, it, pt, nl, pl, tr, ru, uk, el (unambiguous mid-clause continuations)
            "que", "qui", "parce", "mais", "donc", "quand", "pendant", "avant", "après",
            "porque", "pero", "aunque", "cuando", "mientras", "antes", "después", "sino",
            "che", "perché", "però", "quando", "mentre", "dopo",
            "mas", "embora", "enquanto", "depois",
            "omdat", "hoewel", "zodat", "wanneer", "terwijl", "voordat", "nadat", "maar",
            "że", "ponieważ", "chociaż", "żeby", "kiedy", "ale", "lecz", "oraz", "albo",
            "çünkü", "ama", "fakat", "ancak", "eğer", "veya",
            "что", "чтобы", "потому", "хотя", "если", "когда", "но", "или",
            "що", "щоб", "тому", "хоча", "якщо", "коли", "але", "або",
            "ότι", "επειδή", "αλλά", "όταν", "και", "γιατί"
        )

        /**
         * Joins a restarted speech recognizer segment onto [accumulated] without turning a
         * technical pause boundary into a false sentence break when [accumulated] ended mid-clause
         * and [next] opens with a conjunction/preposition accidentally capitalized by the recognizer.
         */
        internal fun joinContinuationSegment(accumulated: String, next: String): String {
            val left = accumulated.trim()
            val right = next.trim()
            if (left.isEmpty()) return right
            if (right.isEmpty()) return left
            val lastChar = left.last()
            val endsSentence = lastChar == '.' || lastChar == '!' || lastChar == '?' || lastChar == '\n'
            val normalizedRight = if (!endsSentence && right[0].isUpperCase()) {
                val firstWord = right.substringBefore(' ').trimEnd(',', '.', '!', '?', ':', ';')
                if (firstWord.lowercase() in LOWERCASE_CONTINUATION_WORDS) {
                    right[0].lowercaseChar() + right.substring(1)
                } else {
                    right
                }
            } else {
                right
            }
            return IncrementalWhisper.joinTranscriptSegments(
                left,
                normalizedRight,
                stitchMidClausePeriodContinuation = !endsSentence
            )
        }

        internal fun mapSpeechError(code: Int, locale: String): String {
            val de = KeyboardLocales.baseLang(locale) == "de"
            return when (code) {
                SpeechRecognizer.ERROR_AUDIO -> if (de) "Mikrofonfehler" else "Audio recording error"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    if (de) "Mikrofonberechtigung fehlt" else "Microphone permission required"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    if (de) "Netzwerk-Timeout bei Spracherkennung" else "Speech network timeout"
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    if (de) "Android-Sprachpaket fehlt. Prüfe die Spracheinstellungen." else "Android language pack missing. Check language settings."
                SpeechRecognizer.ERROR_NO_MATCH ->
                    if (de) "Keine Sprache erkannt" else "No speech matched"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    if (de) "Spracherkennung beschäftigt" else "Speech recognizer busy"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    if (de) "Keine Eingabe gehört" else "No speech input"
                else -> if (de) "Spracherkennung fehlgeschlagen ($code)" else "Speech recognition error ($code)"
            }
        }
    }
}
