// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream

/**
 * Stores an optional user-selected keyboard background photo (imported via zero-permission
 * PickVisualMedia) in Device-Protected app filesDir so it loads reliably even on Direct Boot.
 */
object CustomBackgroundStore {
    private const val BG_FILE_NAME = "custom_keyboard_bg.jpg"
    private const val MAX_DIM_PX = 1080

    fun saveBackgroundFromUri(context: Context, uri: Uri): String? {
        val appCtx = context.applicationContext
        val resolver = appCtx.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
        }.getOrNull() ?: return null

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sample = 1
        while (maxOf(srcW / sample, srcH / sample) > MAX_DIM_PX * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        }.getOrNull() ?: return null

        val scaled = scaleDownIfNeeded(decoded)
        val targetDir = (ContextCompat.createDeviceProtectedStorageContext(appCtx) ?: appCtx).filesDir
        val outFile = File(targetDir, BG_FILE_NAME)
        val tempFile = File(targetDir, "$BG_FILE_NAME.tmp")
        val saved = runCatching {
            FileOutputStream(tempFile).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            if (!tempFile.renameTo(outFile)) {
                tempFile.copyTo(outFile, overwrite = true)
                tempFile.delete()
            }
            outFile.isFile
        }.getOrDefault(false)

        if (scaled != decoded) decoded.recycle()
        scaled.recycle()
        return if (saved) outFile.absolutePath else null
    }

    fun clearBackground(path: String) {
        if (path.isBlank()) return
        runCatching { File(path).delete() }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val maxSide = maxOf(w, h)
        if (maxSide <= MAX_DIM_PX) return bitmap
        val ratio = MAX_DIM_PX.toFloat() / maxSide.toFloat()
        val newW = (w * ratio).toInt().coerceAtLeast(1)
        val newH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }
}
