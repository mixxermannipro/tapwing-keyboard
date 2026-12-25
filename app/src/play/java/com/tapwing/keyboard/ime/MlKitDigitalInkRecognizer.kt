// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * `play` flavor: lazy, on-device Google ML Kit Digital Ink Recognition adapter.
 *
 * Privacy & battery contract (Issue #367, LICENSE-EXCEPTION.md):
 * - Construction performs zero ML Kit initialization, zero downloads, and zero network calls.
 * - Never auto-downloads models; returns [StylusInkAvailability.DOWNLOADABLE] /
 *   [StylusInkRecognitionResult.Unavailable] when the requested language model is not yet local.
 * - Zero telemetry or network access during typing/recognition.
 */
internal object MlKitDigitalInkRecognizer {
    fun create(): StylusInkRecognizer = LazyMlKitDigitalInkRecognizer()
}

private class LazyMlKitDigitalInkRecognizer : StylusInkRecognizer {
    private val recognizers = ConcurrentHashMap<String, DigitalInkRecognizer>()
    @Volatile
    private var closed: Boolean = false

    override suspend fun checkAvailability(languageTag: String): StylusInkAvailability {
        if (closed) return StylusInkAvailability.UNSUPPORTED
        val model = resolveModel(languageTag) ?: return StylusInkAvailability.UNSUPPORTED
        return isModelDownloaded(model)
    }

    override suspend fun recognize(
        strokes: List<StylusStroke>,
        languageTag: String
    ): StylusInkRecognitionResult {
        if (closed) return StylusInkRecognitionResult.Unsupported
        if (strokes.isEmpty()) return StylusInkRecognitionResult.Empty

        val model = resolveModel(languageTag) ?: return StylusInkRecognitionResult.Unsupported
        val availability = isModelDownloaded(model)
        if (availability == StylusInkAvailability.DOWNLOADABLE) {
            return StylusInkRecognitionResult.Unavailable
        }
        if (availability != StylusInkAvailability.AVAILABLE) {
            return StylusInkRecognitionResult.Error("Ink model availability check failed")
        }

        val ink = buildInk(strokes) ?: return StylusInkRecognitionResult.Empty
        val recognizer = getOrCreateRecognizer(languageTag, model)
            ?: return StylusInkRecognitionResult.Error("Could not initialize ink recognizer")

        return runCatchingCancellable {
            suspendCancellableCoroutine<StylusInkRecognitionResult> { cont ->
                recognizer.recognize(ink)
                    .addOnSuccessListener { result ->
                        if (!cont.isActive) return@addOnSuccessListener
                        val candidates = result.candidates
                            .mapNotNull { it.text.trim().takeIf(String::isNotEmpty) }
                        val best = candidates.firstOrNull()
                        if (best != null) {
                            cont.resume(StylusInkRecognitionResult.Recognized(best, candidates))
                        } else {
                            cont.resume(StylusInkRecognitionResult.Empty)
                        }
                    }
                    .addOnFailureListener { error ->
                        if (!cont.isActive) return@addOnFailureListener
                        cont.resume(
                            StylusInkRecognitionResult.Error(
                                error.message?.takeIf { it.isNotBlank() } ?: "Ink recognition failed"
                            )
                        )
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.resume(StylusInkRecognitionResult.Empty)
                    }
            }
        }.getOrElse { error ->
            StylusInkRecognitionResult.Error(
                error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName.orEmpty()
            )
        }
    }

    override fun close() {
        closed = true
        val snapshot = recognizers.values.toList()
        recognizers.clear()
        snapshot.forEach(::closeQuietly)
    }

    private fun closeQuietly(recognizer: DigitalInkRecognizer) {
        try {
            recognizer.close()
        } catch (_: Exception) {
            // Best-effort native resource cleanup on close.
        }
    }

    private fun resolveModel(languageTag: String): DigitalInkRecognitionModel? = runCatching {
        val normalizedTag = languageTag.trim().ifEmpty { return@runCatching null }
        val identifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag(normalizedTag)
            ?: return@runCatching null
        DigitalInkRecognitionModel.builder(identifier).build()
    }.getOrNull()

    private suspend fun isModelDownloaded(
        model: DigitalInkRecognitionModel
    ): StylusInkAvailability = runCatchingCancellable {
        suspendCancellableCoroutine<StylusInkAvailability> { cont ->
            RemoteModelManager.getInstance()
                .isModelDownloaded(model)
                .addOnSuccessListener { downloaded ->
                    if (!cont.isActive) return@addOnSuccessListener
                    cont.resume(
                        if (downloaded == true) {
                            StylusInkAvailability.AVAILABLE
                        } else {
                            StylusInkAvailability.DOWNLOADABLE
                        }
                    )
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(StylusInkAvailability.FAILED)
                }
                .addOnCanceledListener {
                    if (cont.isActive) cont.resume(StylusInkAvailability.FAILED)
                }
        }
    }.getOrDefault(StylusInkAvailability.FAILED)

    private fun getOrCreateRecognizer(
        languageTag: String,
        model: DigitalInkRecognitionModel
    ): DigitalInkRecognizer? {
        if (closed) return null
        val key = languageTag.trim()
        recognizers[key]?.let { return it }
        val created = runCatching {
            val options = DigitalInkRecognizerOptions.builder(model).build()
            DigitalInkRecognition.getClient(options)
        }.getOrNull() ?: return null
        val existing = recognizers.putIfAbsent(key, created)
        if (existing != null) {
            closeQuietly(created)
            return existing
        }
        if (closed) {
            recognizers.remove(key, created)
            closeQuietly(created)
            return null
        }
        return created
    }

    private fun buildInk(strokes: List<StylusStroke>): Ink? {
        val inkBuilder = Ink.builder()
        for (stroke in strokes) {
            if (stroke.isEmpty) continue
            val strokeBuilder = Ink.Stroke.builder()
            for (point in stroke.points) {
                strokeBuilder.addPoint(Ink.Point.create(point.x, point.y, point.eventTimeMs))
            }
            inkBuilder.addStroke(strokeBuilder.build())
        }
        return if (inkBuilder.isEmpty) null else inkBuilder.build()
    }
}
