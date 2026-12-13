// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.emoji

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.tapwing.keyboard.data.AtomicFileWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Renders built-in [LocalSticker] entries into crisp transparent-border PNG stickers on disk
 * and manages user-imported local image/GIF stickers inside `filesDir/stickers/`.
 */
object StickerRenderer {
    private const val STICKERS_DIR = "stickers"
    private const val RENDER_VERSION = "v1"
    private const val CANVAS_SIZE = 512

    fun stickersDir(context: Context): File =
        File(context.applicationContext.filesDir, STICKERS_DIR).apply { mkdirs() }

    fun ensureRenderedFile(context: Context, sticker: LocalSticker): Pair<File, String>? {
        val customPath = sticker.customImagePath
        if (!customPath.isNullOrBlank()) {
            val file = File(customPath)
            if (file.isFile) return file to sticker.mimeType
            return null
        }
        val outFile = File(stickersDir(context), "${sticker.id}_$RENDER_VERSION.png")
        if (outFile.isFile && outFile.length() > 0L) {
            return outFile to "image/png"
        }
        return runCatching {
            val bmp = Bitmap.createBitmap(CANVAS_SIZE, CANVAS_SIZE, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bgRect = RectF(20f, 20f, CANVAS_SIZE - 20f, CANVAS_SIZE - 20f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, CANVAS_SIZE.toFloat(), CANVAS_SIZE.toFloat(),
                    sticker.bgStartHex.toInt(),
                    sticker.bgEndHex.toInt(),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(bgRect, 84f, 84f, bgPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 6f
                color = sticker.accentHex.toInt()
                alpha = 180
            }
            canvas.drawRoundRect(bgRect, 84f, 84f, borderPaint)

            val artPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = 205f
            }
            canvas.drawText(sticker.artwork, CANVAS_SIZE / 2f, 275f, artPaint)

            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = sticker.accentHex.toInt()
            }
            val pillRect = RectF(64f, 344f, CANVAS_SIZE - 64f, 444f)
            canvas.drawRoundRect(pillRect, 50f, 50f, pillPaint)

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF14151B.toInt()
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textSize = when {
                    sticker.badgeText.length >= 12 -> 36f
                    sticker.badgeText.length >= 8 -> 44f
                    else -> 52f
                }
            }
            val baselineOffset = (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(
                sticker.badgeText,
                CANVAS_SIZE / 2f,
                pillRect.centerY() - baselineOffset,
                labelPaint
            )

            FileOutputStream(outFile).use { stream ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, stream)
            }
            bmp.recycle()
            outFile to "image/png"
        }.getOrNull()
    }

    fun fileProviderUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context.applicationContext, "${context.applicationContext.packageName}.fileprovider", file)
}

/**
 * Persists user-picked local PNG/WebP/GIF stickers imported via Android's PickVisualMedia (zero permissions).
 */
object CustomStickerStore {
    private const val META_FILE = "custom_stickers.json"
    private const val MAX_CUSTOM_BYTES = 8L * 1024L * 1024L

    fun listCustomStickers(context: Context): List<LocalSticker> {
        val dir = StickerRenderer.stickersDir(context)
        val meta = File(dir, META_FILE)
        if (!meta.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(meta.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val path = o.optString("path").takeIf { it.isNotBlank() && File(it).isFile } ?: continue
                    val title = o.optString("title", "Sticker").ifBlank { "Sticker" }
                    val mime = o.optString("mime", "image/png").ifBlank { "image/png" }
                    val kws = buildList {
                        val ka = o.optJSONArray("keywords")
                        if (ka != null) {
                            for (j in 0 until ka.length()) {
                                ka.optString(j).trim().takeIf { it.isNotEmpty() }?.let(::add)
                            }
                        }
                    }.ifEmpty { listOf(title.lowercase()) }
                    add(
                        LocalSticker(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            pack = StickerPackCategory.CUSTOM,
                            titleDe = title,
                            titleEn = title,
                            badgeText = title.take(14).uppercase(),
                            artwork = if (mime == "image/gif") "GIF" else "🖼",
                            accentHex = 0xFF8AB4F8,
                            bgStartHex = 0xFF1C202B,
                            bgEndHex = 0xFF282E3E,
                            keywords = kws,
                            customImagePath = path,
                            mimeType = mime
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun importSticker(context: Context, uri: Uri, tagInput: String): LocalSticker? {
        val resolver = context.applicationContext.contentResolver
        val detectedMime = resolver.getType(uri)?.lowercase() ?: "image/png"
        val ext = when {
            detectedMime.contains("gif") -> "gif"
            detectedMime.contains("webp") -> "webp"
            detectedMime.contains("jpeg") || detectedMime.contains("jpg") -> "jpg"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(detectedMime)?.takeIf { it.isNotBlank() } ?: "png"
        }
        val normalizedMime = when (ext) {
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "image/png"
        }
        val id = "custom_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val dir = StickerRenderer.stickersDir(context)
        val destFile = File(dir, "$id.$ext")
        val copiedOk = runCatching {
            var total = 0L
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { out ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        total += read
                        if (total > MAX_CUSTOM_BYTES) error("Sticker exceeds 8 MB limit")
                        out.write(buf, 0, read)
                    }
                }
            } ?: return@runCatching false
            total > 0L
        }.getOrDefault(false)
        if (!copiedOk) {
            runCatching { destFile.delete() }
            return null
        }

        val cleanTags = tagInput.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("custom", "sticker") }
        val title = cleanTags.first().replaceFirstChar { it.uppercaseChar() }.take(24)
        val entry = LocalSticker(
            id = id,
            pack = StickerPackCategory.CUSTOM,
            titleDe = title,
            titleEn = title,
            badgeText = title.take(14).uppercase(),
            artwork = if (normalizedMime == "image/gif") "GIF" else "🖼",
            accentHex = 0xFF8AB4F8,
            bgStartHex = 0xFF1C202B,
            bgEndHex = 0xFF282E3E,
            keywords = cleanTags,
            customImagePath = destFile.absolutePath,
            mimeType = normalizedMime
        )
        saveCustomList(dir, listOf(entry) + listCustomStickers(context))
        return entry
    }

    fun deleteCustomSticker(context: Context, stickerId: String) {
        val dir = StickerRenderer.stickersDir(context)
        val current = listCustomStickers(context)
        current.firstOrNull { it.id == stickerId }?.customImagePath?.let { path ->
            runCatching { File(path).delete() }
        }
        saveCustomList(dir, current.filterNot { it.id == stickerId })
    }

    private fun saveCustomList(dir: File, list: List<LocalSticker>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("title", s.titleDe)
                    put("path", s.customImagePath.orEmpty())
                    put("mime", s.mimeType)
                    put("keywords", JSONArray(s.keywords))
                }
            )
        }
        AtomicFileWriter.writeTextAtomically(
            target = File(dir, META_FILE),
            content = arr.toString(),
            tempPrefix = "stickers-"
        )
    }
}
