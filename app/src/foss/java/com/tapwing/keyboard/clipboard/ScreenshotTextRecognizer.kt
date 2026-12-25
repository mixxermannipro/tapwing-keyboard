// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.clipboard

import android.content.Context
import android.net.Uri

/** `foss` flavor: no Google ML Kit, so image OCR is a no-op (empty text). */
internal object ScreenshotTextRecognizer {
    @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
    suspend fun recognize(context: Context, uri: Uri): String = ""
}
