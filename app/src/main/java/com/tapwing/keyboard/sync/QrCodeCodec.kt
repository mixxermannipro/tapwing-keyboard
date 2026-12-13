// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

data class QrMatrix(
    val width: Int,
    val height: Int,
    val darkModules: BooleanArray
)

/**
 * Pure local QR code generator and decoder powered by ZXing Core.
 */
object QrCodeCodec {

    fun encodeQrMatrix(content: String, sizePx: Int = 512): QrMatrix {
        val target = sizePx.coerceIn(128, 1024)
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, target, target, hints)
        val width = matrix.width
        val height = matrix.height
        val modules = BooleanArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                modules[rowOffset + x] = matrix[x, y]
            }
        }
        return QrMatrix(width = width, height = height, darkModules = modules)
    }

    fun renderQrBitmap(content: String, sizePx: Int = 512): Bitmap {
        val qr = encodeQrMatrix(content, sizePx)
        val pixels = IntArray(qr.width * qr.height) { idx ->
            if (qr.darkModules[idx]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, qr.width, qr.height, Bitmap.Config.ARGB_8888)
    }

    fun decodeQrFromMatrix(qr: QrMatrix): String? = runCatching {
        val argb = IntArray(qr.width * qr.height) { idx ->
            if (qr.darkModules[idx]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val source = RGBLuminanceSource(qr.width, qr.height, argb)
        decodeFromLuminanceSource(source)
    }.getOrNull()

    fun decodeQrFromLuma(yPlane: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || yPlane.size < width * height) return null
        return runCatching {
            val source = PlanarYUVLuminanceSource(
                yPlane,
                width,
                height,
                0,
                0,
                width,
                height,
                false
            )
            decodeFromLuminanceSource(source)
        }.getOrNull()
    }

    private fun decodeFromLuminanceSource(source: com.google.zxing.LuminanceSource): String? {
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.CHARACTER_SET to "UTF-8"
        )
        return MultiFormatReader().decode(bitmap, hints).text
    }
}
