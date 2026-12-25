// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.clipboard

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tapwing.keyboard.util.runCatchingCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** `play` flavor: on-device Google ML Kit text recognition. */
internal object ScreenshotTextRecognizer {
    suspend fun recognize(context: Context, uri: Uri): String = runCatchingCancellable {
        val image = InputImage.fromFilePath(context, uri)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        suspendCancellableCoroutine<String> { cont ->
            recognizer.process(image)
                .addOnSuccessListener { result -> cont.resume(result.text.trim()) }
                .addOnFailureListener { cont.resume("") }
                .addOnCanceledListener { if (cont.isActive) cont.resume("") }
                .addOnCompleteListener { recognizer.close() }
        }
    }.getOrDefault("")
}
