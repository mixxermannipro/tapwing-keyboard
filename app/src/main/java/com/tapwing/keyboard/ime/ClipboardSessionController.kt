// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import com.tapwing.keyboard.R
import com.tapwing.keyboard.clipboard.ClipboardClip
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.clipboard.RecentScreenshot
import com.tapwing.keyboard.clipboard.SENSITIVE_CLIP_EXTRA
import com.tapwing.keyboard.clipboard.ScreenshotMonitor
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.undo.UndoReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private const val SCREENSHOT_LIFETIME_SEC = 180L
private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")

/**
 * Coordinates both pure clipboard paste-chip TTL logic (JVM-testable) and Android system
 * clipboard sync, screenshot caching, image commit, and OCR paste operations.
 */
class ClipboardSessionController(
    private val normalChipLifetimeMs: Long = 20_000L,
    private val verificationCodeLifetimeMs: Long = 90_000L
) {
    data class PasteChip(
        val text: String,
        val timestampMs: Long,
        val isVerificationCode: Boolean
    )

    var activeChip: PasteChip? = null
        private set

    private var dismissedTimestampMs: Long = -1L

    @Volatile
    var clipboardStoreRef: ClipboardStore = ClipboardStore(storageFile = null)
        private set
    var clipboardStore by mutableStateOf(clipboardStoreRef)
        private set
    var clipboardReady: Boolean = false
        private set

    var recentScreenshot by mutableStateOf<RecentScreenshot?>(null)
    var pasteSuggestion by mutableStateOf<PasteChip?>(null)
        private set

    private var lastSyncedClipKey: String? = null
    private var pasteExpiryJob: Job? = null

    fun onClipboardText(
        text: String,
        timestampMs: Long,
        nowMs: Long,
        isVerificationCode: Boolean
    ): PasteChip? {
        if (text.isBlank() || timestampMs <= dismissedTimestampMs) return activeChip
        val lifetime = if (isVerificationCode) verificationCodeLifetimeMs else normalChipLifetimeMs
        if ((nowMs - timestampMs) > lifetime) {
            activeChip = null
            return null
        }
        val chip = PasteChip(text = text, timestampMs = timestampMs, isVerificationCode = isVerificationCode)
        activeChip = chip
        return chip
    }

    fun dismiss(timestampMs: Long) {
        dismissedTimestampMs = maxOf(dismissedTimestampMs, timestampMs)
        if (activeChip?.timestampMs == timestampMs) {
            activeChip = null
        }
        if (pasteSuggestion?.timestampMs == timestampMs) {
            pasteExpiryJob?.cancel()
            pasteSuggestion = null
        }
    }

    fun onKeyPressedDismissRegular() {
        val current = activeChip
        if (current != null && !current.isVerificationCode) {
            dismiss(current.timestampMs)
        }
        val shown = pasteSuggestion
        if (shown != null && !shown.isVerificationCode) {
            dismiss(shown.timestampMs)
        }
    }

    fun expireIfNeeded(nowMs: Long): Boolean {
        val current = activeChip ?: return false
        val lifetime = if (current.isVerificationCode) verificationCodeLifetimeMs else normalChipLifetimeMs
        if ((nowMs - current.timestampMs) > lifetime) {
            activeChip = null
            return true
        }
        return false
    }

    fun attachStore(store: ClipboardStore, prefsLoaded: Boolean, prefs: TapwingPrefs) {
        clipboardStoreRef = store
        clipboardStore = store
        clipboardReady = true
        if (prefsLoaded) {
            store.prune(prefs.clipboardRetention, prefs.clipboardMaxItems)
        }
    }

    fun isAllowed(prefsLoaded: Boolean, prefs: TapwingPrefs, privateEditor: Boolean): Boolean =
        clipboardReady && prefsLoaded && prefs.clipboardEnabled && !prefs.incognitoMode && !privateEditor

    fun previewText(): String? =
        pasteSuggestion?.text?.take(160)?.replace(WHITESPACE_COLLAPSE_REGEX, " ")

    fun clearTransientOnViewFinish() {
        pasteExpiryJob?.cancel()
        pasteExpiryJob = null
        pasteSuggestion = null
    }

    fun flushIfReady() {
        if (clipboardReady) clipboardStore.flush()
    }

    fun pruneIfReady(prefs: TapwingPrefs) {
        if (clipboardReady) {
            clipboardStore.prune(prefs.clipboardRetention, prefs.clipboardMaxItems)
        }
    }

    private fun ClipDescription.isSensitive(): Boolean =
        extras?.getBoolean(SENSITIVE_CLIP_EXTRA) == true

    fun syncSystemClipboard(
        context: Context,
        scope: CoroutineScope,
        inputViewActive: Boolean,
        prefsLoaded: Boolean,
        prefs: TapwingPrefs,
        privateEditor: Boolean,
        editorGeneration: Long,
        isCurrentEditor: (Long) -> Boolean,
        updateStrip: Boolean = true
    ) {
        if (!inputViewActive || !clipboardReady || !prefsLoaded) return
        val allowed = isAllowed(prefsLoaded, prefs, privateEditor)
        val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        if (updateStrip) {
            updatePasteSuggestion(context, scope, inputViewActive, allowed, clip)
        }
        if (clip == null || clip.itemCount == 0) return
        val first = clip.getItemAt(0)
        val key = "${clip.description.timestamp}_${clip.itemCount}_${first.uri ?: first.text?.hashCode()}"
        if (key == lastSyncedClipKey) return
        lastSyncedClipKey = key
        if (!allowed || clip.description.isSensitive()) {
            dismissedTimestampMs = maxOf(dismissedTimestampMs, clip.description.timestamp)
            return
        }

        val uri = first.uri
        if (uri != null && clip.description.hasMimeType("image/*")) {
            if (ScreenshotMonitor.isSelfCopiedEvent(uri)) return
            scope.launch {
                val image = ScreenshotMonitor.cacheImageLocally(context, uri) ?: return@launch
                if (!isCurrentEditor(editorGeneration) || !allowed) {
                    image.file.delete()
                    if (lastSyncedClipKey == key) lastSyncedClipKey = null
                    return@launch
                }
                val saved = saveClipboardImage(image, context.getString(R.string.clipboard_copied_image), prefs)
                    ?: return@launch
                val ageSec = (System.currentTimeMillis() - clip.description.timestamp) / 1000L
                if (key == lastSyncedClipKey && prefs.screenshotSuggestionChip &&
                    ageSec in 0..SCREENSHOT_LIFETIME_SEC
                ) {
                    val file = File(requireNotNull(saved.imagePath))
                    recentScreenshot = RecentScreenshot(
                        uri = ScreenshotMonitor.fileProviderUri(context, file),
                        displayName = saved.text,
                        dateAddedSec = clip.description.timestamp / 1000L,
                        localImagePath = file.absolutePath,
                        ocrText = saved.ocrText
                    )
                }
            }
            return
        }

        val parts = (0 until clip.itemCount).mapNotNull { idx -> clip.getItemAt(idx).text?.toString() }
        val text = parts.joinToString("\n")
        if (text.isNotBlank()) {
            val isVerificationCode = SuggestionEngine.extractOtpFromClipboard(text) != null
            if (SensitiveEditorGuard.shouldPersistClipboardEntry(
                    isMarkedSensitive = clip.description.isSensitive(),
                    isVerificationCode = isVerificationCode,
                    text = text
                )
            ) {
                clipboardStore.addClip(text, prefs.clipboardRetention, prefs.clipboardMaxItems)
            }
        }
    }

    private fun saveClipboardImage(
        image: ScreenshotMonitor.CachedImage,
        label: String,
        prefs: TapwingPrefs
    ): ClipboardClip? {
        val mime = if (image.file.extension.equals("webp", ignoreCase = true)) "image/webp" else "image/png"
        val saved = clipboardStore.addImageClip(
            imagePath = image.file.path,
            mimeType = mime,
            displayLabel = label,
            retention = prefs.clipboardRetention,
            maxUnpinnedItems = prefs.clipboardMaxItems,
            imageDigest = image.digest
        )
        if (saved == null) image.file.delete()
        return saved
    }

    fun updatePasteSuggestion(
        context: Context,
        scope: CoroutineScope,
        inputViewActive: Boolean,
        allowed: Boolean,
        explicitClip: ClipData? = if (allowed) {
            runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
        } else null
    ) {
        pasteExpiryJob?.cancel()
        pasteExpiryJob = null
        val clip = explicitClip
        val next = if (allowed && inputViewActive && clip != null &&
            clip.itemCount > 0 && !clip.description.isSensitive() && !clip.description.hasMimeType("image/*") &&
            clip.description.timestamp != dismissedTimestampMs
        ) {
            val timestamp = clip.description.timestamp
            val rawText = clip.getItemAt(0).text?.toString()
            rawText?.takeIf { it.isNotBlank() }?.let { text ->
                val code = SuggestionEngine.extractOtpFromClipboard(text)
                val now = System.currentTimeMillis()
                when {
                    code == null && now - timestamp in 0 until normalChipLifetimeMs ->
                        PasteChip(text, timestamp, isVerificationCode = false)
                    code != null && now - timestamp in 0 until verificationCodeLifetimeMs ->
                        PasteChip(code, timestamp, isVerificationCode = true)
                    else -> null
                }
            }
        } else null
        pasteSuggestion = next
        if (next != null) {
            val lifetime = if (next.isVerificationCode) verificationCodeLifetimeMs else normalChipLifetimeMs
            pasteExpiryJob = scope.launch {
                delay((next.timestampMs + lifetime - System.currentTimeMillis()).coerceAtLeast(0))
                if (pasteSuggestion == next) pasteSuggestion = null
            }
        }
    }

    fun pasteFromSuggestion(
        timestamp: Long,
        context: Context,
        scope: CoroutineScope,
        inputViewActive: Boolean,
        allowed: Boolean,
        commitText: (String) -> Boolean
    ) {
        val shown = pasteSuggestion?.takeIf { it.timestampMs == timestamp } ?: return
        updatePasteSuggestion(context, scope, inputViewActive, allowed)
        if (shown != pasteSuggestion) return
        if (commitText(shown.text)) dismiss(timestamp)
    }

    fun handleScreenshotPasteImage(
        context: Context,
        scope: CoroutineScope,
        shot: RecentScreenshot,
        ic: InputConnection?,
        info: EditorInfo?,
        privateEditor: Boolean,
        prefs: TapwingPrefs,
        editorGeneration: Long,
        isCurrentEditor: (Long) -> Boolean,
        commitOcr: (String) -> Unit
    ) {
        if (privateEditor || prefs.incognitoMode) return
        val mime = when {
            shot.localImagePath?.endsWith(".webp", ignoreCase = true) == true -> "image/webp"
            shot.localImagePath != null -> "image/png"
            else -> context.contentResolver.getType(shot.uri) ?: "image/webp"
        }
        if (commitImageToEditor(context, ic, info, shot.localImagePath, shot.uri, mime)) {
            if (recentScreenshot == shot) recentScreenshot = null
        } else {
            handleScreenshotPasteOcr(context, scope, shot, privateEditor, prefs, editorGeneration, isCurrentEditor, commitOcr)
        }
    }

    fun handleScreenshotPasteOcr(
        context: Context,
        scope: CoroutineScope,
        shot: RecentScreenshot,
        privateEditor: Boolean,
        prefs: TapwingPrefs,
        editorGeneration: Long,
        isCurrentEditor: (Long) -> Boolean,
        commitOcr: (String) -> Unit
    ) {
        if (privateEditor || prefs.incognitoMode) return
        scope.launch {
            val ocr = shot.ocrText ?: ScreenshotMonitor.extractTextFromImageUri(context, shot.uri)
            if (isCurrentEditor(editorGeneration) && !privateEditor && !prefs.incognitoMode && ocr.isNotBlank()) {
                commitOcr(ocr)
                if (recentScreenshot == shot) recentScreenshot = null
            }
        }
    }

    fun pasteImageClip(
        context: Context,
        clip: ClipboardClip,
        ic: InputConnection?,
        info: EditorInfo?,
        allowed: Boolean,
        commitOcr: (String) -> Unit
    ) {
        if (!allowed) return
        val path = clip.imagePath ?: return
        val file = File(path)
        if (!file.isFile) return
        val uri = ScreenshotMonitor.fileProviderUri(context, file)
        if (!commitImageToEditor(context, ic, info, path, uri, clip.mimeType ?: "image/png")) {
            ScreenshotMonitor.copyImageToSystemClipboard(context, file)
            if (!clip.ocrText.isNullOrBlank()) commitOcr(clip.ocrText)
        }
    }

    fun handleClipOcrPaste(
        context: Context,
        scope: CoroutineScope,
        clip: ClipboardClip,
        allowed: Boolean,
        prefs: TapwingPrefs,
        editorGeneration: Long,
        isCurrentEditor: (Long) -> Boolean,
        commitOcr: (String, UndoReason) -> Unit
    ) {
        if (!allowed) return
        val cachedOcr = clip.ocrText
        if (!cachedOcr.isNullOrBlank()) {
            commitOcr(cachedOcr, UndoReason.OCR_INSERT)
            return
        }
        val path = clip.imagePath ?: return
        scope.launch {
            val ocr = ScreenshotMonitor.extractTextFromFile(context, File(path))
            if (isCurrentEditor(editorGeneration) && allowed && ocr.isNotBlank()) {
                clipboardStore.updateClipOcrText(
                    id = clip.id,
                    ocrText = ocr,
                    retention = prefs.clipboardRetention,
                    maxUnpinnedItems = prefs.clipboardMaxItems
                )
                commitOcr(ocr, UndoReason.OCR_INSERT)
            }
        }
    }

    fun commitImageToEditor(
        context: Context,
        ic: InputConnection?,
        info: EditorInfo?,
        localPath: String?,
        contentUri: Uri,
        mimeType: String
    ): Boolean {
        if (ic == null || info == null) return false
        val mimes = EditorInfoCompat.getContentMimeTypes(info)
        val supportsImages = mimes.any { ClipDescription.compareMimeTypes(mimeType, it) }
        val targetUri = if (!localPath.isNullOrBlank() && File(localPath).isFile) {
            ScreenshotMonitor.fileProviderUri(context, File(localPath))
        } else {
            contentUri
        }
        if (!supportsImages) return false

        val desc = ClipDescription("Tapwing Screenshot", arrayOf(mimeType))
        val contentInfo = InputContentInfoCompat(targetUri, desc, null)
        return runCatching {
            InputConnectionCompat.commitContent(
                ic,
                info,
                contentInfo,
                InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null
            )
        }.getOrDefault(false)
    }
}
