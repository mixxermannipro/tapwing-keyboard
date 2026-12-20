// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.clipboard

import android.content.Context
import androidx.core.content.ContextCompat
import com.tapwing.keyboard.data.ClipboardRetention
import com.tapwing.keyboard.dictionary.SuggestionEngine
import com.tapwing.keyboard.ime.SensitiveEditorGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.BreakIterator
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal const val SENSITIVE_CLIP_EXTRA = "android.content.extra.IS_SENSITIVE"

data class ClipboardClip(
    val id: String,
    val text: String,
    val timestampMs: Long,
    val pinned: Boolean = false,
    val imagePath: String? = null,
    val mimeType: String? = null,
    val ocrText: String? = null,
    val imageDigest: String? = null
) {
    val isImage: Boolean get() = !imagePath.isNullOrBlank()
}

/**
 * Pure Kotlin / JSON-backed clipboard store supporting text clips, image/screenshot clips,
 * OCR metadata, pinned items, configurable retention, sensitive-content filtering,
 * and bounded text/pinned/image quotas.
 */
class ClipboardStore(
    private val storageFile: File?,
    private val synchronousPersistence: Boolean = true,
    private val codec: com.tapwing.keyboard.data.TextEncryptionCodec = com.tapwing.keyboard.data.PlaintextPassThroughCodec,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val _items = MutableStateFlow<List<ClipboardClip>>(emptyList())
    val items: StateFlow<List<ClipboardClip>> = _items.asStateFlow()

    @Volatile
    private var dirty: Boolean = false
    private var pendingSnapshot: List<ClipboardClip>? = null
    private var pendingFlush: java.util.concurrent.ScheduledFuture<*>? = null
    private var seenClearGeneration: Long = clearGeneration.get()
    private val pendingDeletedImagePaths = LinkedHashSet<String>()
    private val diskWriteLock = Any()
    private val writeGeneration = AtomicLong(0L)

    init {
        loadFromDisk()
    }

    private fun isBlockedSecretOrOtp(text: String): Boolean =
        SensitiveEditorGuard.isSensitiveClipboardText(text) ||
            SuggestionEngine.extractOtpFromClipboard(text) != null

    private fun truncateByGrapheme(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        var lastSafe = 0
        var next = iterator.next()
        while (next != BreakIterator.DONE && next <= maxChars) {
            lastSafe = next
            next = iterator.next()
        }
        return if (lastSafe > 0) {
            text.substring(0, lastSafe)
        } else {
            val end = if (maxChars > 0 && text[maxChars - 1].isHighSurrogate()) maxChars - 1 else maxChars
            text.substring(0, end.coerceAtLeast(0))
        }
    }

    @Synchronized
    fun addClip(
        rawText: String,
        retention: ClipboardRetention = ClipboardRetention.DAYS_7,
        maxUnpinnedItems: Int = 100
    ) {
        syncClearGenerationIfNeeded()
        if (rawText.isBlank()) return
        if (isBlockedSecretOrOtp(rawText)) return
        val boundedText = truncateByGrapheme(rawText, MAX_CLIP_CHARS)
        val now = clockMs()
        val existing = _items.value.firstOrNull { !it.isImage && it.text == boundedText }
        val clip = existing?.copy(timestampMs = now) ?: ClipboardClip(
            id = UUID.randomUUID().toString(),
            text = boundedText,
            timestampMs = now
        )
        applyAndSave(
            listOf(clip) + _items.value.filterNot { it.id == clip.id },
            retention,
            maxUnpinnedItems,
            now
        )
    }

    @Synchronized
    fun addImageClip(
        imagePath: String,
        mimeType: String = "image/webp",
        displayLabel: String = "Screenshot",
        ocrText: String? = null,
        retention: ClipboardRetention = ClipboardRetention.DAYS_7,
        maxUnpinnedItems: Int = 100,
        imageDigest: String? = null
    ): ClipboardClip? {
        syncClearGenerationIfNeeded()
        if (imagePath.isBlank()) return null
        val now = clockMs()
        val digest = imageDigest ?: fingerprint(File(imagePath))
        val existing = _items.value.firstOrNull {
            it.imagePath == imagePath || (digest != null && it.imageDigest == digest)
        }
        val existingPathValid = existing?.imagePath?.let { File(it).isFile } == true
        val recognized = ocrText?.trim()?.takeIf { it.isNotEmpty() }
        val clip = if (existing != null) {
            existing.copy(
                timestampMs = now,
                imagePath = if (existingPathValid) existing.imagePath else imagePath,
                ocrText = existing.ocrText ?: recognized
            )
        } else {
            ClipboardClip(
                id = UUID.randomUUID().toString(),
                text = displayLabel,
                timestampMs = now,
                imagePath = imagePath,
                mimeType = mimeType,
                ocrText = recognized,
                imageDigest = digest
            )
        }
        val saved = applyAndSave(
            listOf(clip) + _items.value.filterNot { it.id == clip.id },
            retention,
            maxUnpinnedItems,
            now
        )
        if (!saved) return null
        if (clip.imagePath != imagePath) File(imagePath).delete()
        return if (_items.value.any { it.id == clip.id }) clip else null
    }

    @Synchronized
    fun updateClipOcrText(
        id: String,
        ocrText: String,
        retention: ClipboardRetention,
        maxUnpinnedItems: Int
    ) {
        syncClearGenerationIfNeeded()
        val clean = ocrText.trim()
        if (clean.isEmpty()) return
        val updated = _items.value.map { clip ->
            if (clip.id == id) clip.copy(ocrText = clean) else clip
        }
        applyAndSave(updated, retention, maxUnpinnedItems, clockMs())
    }

    @Synchronized
    fun addManualClip(
        rawText: String,
        pinned: Boolean = true,
        retention: ClipboardRetention = ClipboardRetention.DAYS_7,
        maxUnpinnedItems: Int = 100
    ): ClipboardClip? {
        syncClearGenerationIfNeeded()
        if (rawText.isBlank()) return null
        if (isBlockedSecretOrOtp(rawText)) return null
        val boundedText = truncateByGrapheme(rawText, MAX_CLIP_CHARS)
        val now = clockMs()
        val existing = _items.value.firstOrNull { !it.isImage && it.text == boundedText }
        val clip = existing?.copy(timestampMs = now, pinned = existing.pinned || pinned) ?: ClipboardClip(
            id = UUID.randomUUID().toString(),
            text = boundedText,
            timestampMs = now,
            pinned = pinned
        )
        val saved = applyAndSave(
            listOf(clip) + _items.value.filterNot { it.id == clip.id },
            retention,
            maxUnpinnedItems,
            now
        )
        return if (saved) _items.value.firstOrNull { it.id == clip.id } else null
    }

    @Synchronized
    fun editClip(
        id: String,
        rawText: String,
        retention: ClipboardRetention = ClipboardRetention.DAYS_7,
        maxUnpinnedItems: Int = 100
    ): Boolean {
        syncClearGenerationIfNeeded()
        if (rawText.isBlank()) return false
        if (isBlockedSecretOrOtp(rawText)) return false
        val target = _items.value.firstOrNull { it.id == id && !it.isImage } ?: return false
        val boundedText = truncateByGrapheme(rawText, MAX_CLIP_CHARS)
        if (target.text == boundedText) return true
        val now = clockMs()
        // Merge cleanly if an identical text clip already exists
        val duplicate = _items.value.firstOrNull { it.id != id && !it.isImage && it.text == boundedText }
        val updated = if (duplicate != null) {
            val merged = duplicate.copy(
                pinned = duplicate.pinned || target.pinned,
                timestampMs = now
            )
            listOf(merged) + _items.value.filterNot { it.id == id || it.id == duplicate.id }
        } else {
            _items.value.map { clip ->
                if (clip.id == id) clip.copy(text = boundedText, timestampMs = now) else clip
            }
        }
        return applyAndSave(updated, retention, maxUnpinnedItems, now)
    }

    @Synchronized
    fun togglePin(id: String, retention: ClipboardRetention, maxUnpinnedItems: Int) {
        syncClearGenerationIfNeeded()
        val now = clockMs()
        val updated = _items.value.map { clip ->
            if (clip.id == id) {
                val nextPinned = !clip.pinned
                // Keep original timestamp when unpinning so age/order stays faithful;
                // refresh timestamp when pinning so newest pins stay protected by MAX_PINNED_ITEMS.
                clip.copy(
                    pinned = nextPinned,
                    timestampMs = if (nextPinned) maxOf(clip.timestampMs, now) else clip.timestampMs
                )
            } else clip
        }
        applyAndSave(updated, retention, maxUnpinnedItems, now)
    }

    @Synchronized
    fun setPinnedForClips(
        ids: Set<String>,
        pinned: Boolean,
        retention: ClipboardRetention,
        maxUnpinnedItems: Int
    ) {
        syncClearGenerationIfNeeded()
        if (ids.isEmpty()) return
        val now = clockMs()
        val updated = _items.value.map { clip ->
            if (clip.id in ids) {
                clip.copy(
                    pinned = pinned,
                    timestampMs = if (pinned) maxOf(clip.timestampMs, now) else clip.timestampMs
                )
            } else clip
        }
        applyAndSave(updated, retention, maxUnpinnedItems, now)
    }

    private fun flushPendingDeletedImages(activeClips: List<ClipboardClip>) {
        if (pendingDeletedImagePaths.isEmpty()) return
        val activePaths = activeClips.mapNotNull { it.imagePath }.toSet()
        for (path in pendingDeletedImagePaths) {
            if (path !in activePaths) {
                runCatching { File(path).delete() }
            }
        }
        pendingDeletedImagePaths.clear()
    }

    @Synchronized
    fun deleteClip(id: String, retention: ClipboardRetention, maxUnpinnedItems: Int): ClipboardClip? {
        syncClearGenerationIfNeeded()
        val now = clockMs()
        val target = _items.value.firstOrNull { it.id == id } ?: return null
        val updated = _items.value.filterNot { it.id == id }
        flushPendingDeletedImages(updated)
        if (!applyAndSave(updated, retention, maxUnpinnedItems, now)) return null
        target.imagePath?.let { path ->
            if (updated.none { it.imagePath == path }) {
                pendingDeletedImagePaths.add(path)
            }
        }
        return target
    }

    @Synchronized
    fun deleteClips(
        ids: Set<String>,
        retention: ClipboardRetention,
        maxUnpinnedItems: Int
    ): List<ClipboardClip> {
        syncClearGenerationIfNeeded()
        if (ids.isEmpty()) return emptyList()
        val now = clockMs()
        val removed = _items.value.filter { it.id in ids }
        if (removed.isEmpty()) return emptyList()
        val updated = _items.value.filterNot { it.id in ids }
        flushPendingDeletedImages(updated)
        if (!applyAndSave(updated, retention, maxUnpinnedItems, now)) return emptyList()
        val keptPaths = updated.mapNotNull { it.imagePath }.toSet()
        removed.mapNotNull { it.imagePath }.filter { it !in keptPaths }.forEach { path ->
            pendingDeletedImagePaths.add(path)
        }
        return removed
    }

    @Synchronized
    fun clearUnpinned(retention: ClipboardRetention, maxUnpinnedItems: Int): List<ClipboardClip> {
        syncClearGenerationIfNeeded()
        val now = clockMs()
        val kept = _items.value.filter { it.pinned }
        val removed = _items.value.filter { !it.pinned }
        if (removed.isEmpty()) return emptyList()
        flushPendingDeletedImages(kept)
        if (!applyAndSave(kept, retention, maxUnpinnedItems, now)) return emptyList()
        val keptPaths = kept.mapNotNull { it.imagePath }.toSet()
        removed.mapNotNull { it.imagePath }.filter { it !in keptPaths }.forEach { path ->
            pendingDeletedImagePaths.add(path)
        }
        return removed
    }

    /**
     * Restores previously deleted/cleared text and image clips for immediate Undo inside the clipboard panel.
     * Soft-deleted image files are retained until the next destructive action or prune so Undo works seamlessly.
     */
    @Synchronized
    fun restoreClips(
        clipsToRestore: List<ClipboardClip>,
        retention: ClipboardRetention,
        maxUnpinnedItems: Int
    ) {
        syncClearGenerationIfNeeded()
        if (clipsToRestore.isEmpty()) return
        val restorable = clipsToRestore.filter { clip ->
            if (clip.isImage) {
                clip.imagePath?.let { path ->
                    pendingDeletedImagePaths.remove(path)
                    File(path).isFile
                } == true
            } else {
                clip.text.isNotBlank() && !isBlockedSecretOrOtp(clip.text)
            }
        }
        if (restorable.isEmpty()) return
        val existingIds = _items.value.map { it.id }.toSet()
        val existingContentKeys = _items.value.map { it.isImage to (it.imageDigest ?: it.text) }.toSet()
        val merged = _items.value + restorable.filterNot {
            it.id in existingIds || (it.isImage to (it.imageDigest ?: it.text)) in existingContentKeys
        }
        applyAndSave(merged, retention, maxUnpinnedItems, clockMs())
    }

    @Synchronized
    fun commitPendingDeletions() {
        flushPendingDeletedImages(_items.value)
    }

    @Synchronized
    fun clearAll() {
        pendingFlush?.cancel(false)
        pendingFlush = null
        dirty = false
        pendingSnapshot = null
        val removedPaths = _items.value.mapNotNull { it.imagePath }.toSet() + pendingDeletedImagePaths
        pendingDeletedImagePaths.clear()
        _items.value = emptyList()
        seenClearGeneration = clearGeneration.get()
        val clearGen = writeGeneration.incrementAndGet()
        saveToDisk(emptyList(), clearGen)
        removedPaths.forEach { path -> runCatching { File(path).delete() } }
        sweepOrphanImages(emptyList())
    }

    @Synchronized
    fun prune(retention: ClipboardRetention, maxUnpinnedItems: Int) {
        if (syncClearGenerationIfNeeded()) return
        flushPendingDeletedImages(_items.value)
        applyAndSave(_items.value, retention, maxUnpinnedItems, clockMs())
    }

    @Synchronized
    fun syncIfClearedExternally(): Boolean = syncClearGenerationIfNeeded()

    private fun syncClearGenerationIfNeeded(): Boolean {
        val currentGen = clearGeneration.get()
        if (seenClearGeneration == currentGen) return false
        seenClearGeneration = currentGen
        pendingFlush?.cancel(false)
        pendingFlush = null
        dirty = false
        pendingSnapshot = null
        _items.value = emptyList()
        return true
    }

    private fun applyAndSave(
        rawList: List<ClipboardClip>,
        retention: ClipboardRetention,
        maxUnpinnedItems: Int,
        nowMs: Long
    ): Boolean {
        val limit = maxUnpinnedItems.coerceIn(1, 200)
        val pinned = rawList
            .filter { it.pinned }
            .sortedByDescending { it.timestampMs }
            .take(MAX_PINNED_ITEMS)

        val unpinned = rawList
            .filter { !it.pinned }
            .filter { clip ->
                if (retention.durationMs <= 0L) true
                else (nowMs - clip.timestampMs) <= retention.durationMs
            }
            .sortedByDescending { it.timestampMs }
            .take(limit)

        val merged = enforceImageQuota(pinned + unpinned)
        if (_items.value != merged) {
            if (synchronousPersistence) {
                if (!saveToDisk(merged)) return false
            } else {
                scheduleSave(merged)
            }
        }
        val keptPaths = merged.mapNotNull { it.imagePath }.toSet()
        rawList.mapNotNull { it.imagePath }.filter { it !in keptPaths }.forEach { path ->
            runCatching { File(path).delete() }
        }

        _items.value = merged
        return true
    }

    private fun enforceImageQuota(clips: List<ClipboardClip>): List<ClipboardClip> {
        val sizeById = HashMap<String, Long>()
        var totalBytes = 0L
        for (clip in clips) {
            val path = clip.imagePath ?: continue
            val size = runCatching {
                val f = File(path)
                if (f.isFile) f.length() else 0L
            }.getOrDefault(0L)
            sizeById[clip.id] = size
            totalBytes += size
        }
        if (totalBytes <= MAX_IMAGE_CACHE_BYTES) return clips

        val mutable = clips.toMutableList()
        // Delete oldest unpinned image clips first
        val unpinnedOldestFirst = mutable
            .filter { !it.pinned && it.isImage }
            .sortedBy { it.timestampMs }
        for (victim in unpinnedOldestFirst) {
            if (totalBytes <= MAX_IMAGE_CACHE_BYTES) break
            val freed = sizeById[victim.id] ?: 0L
            if (freed > 0L && mutable.removeAll { it.id == victim.id }) {
                totalBytes -= freed
            }
        }
        // If pinned images alone exceed quota, drop oldest pinned image clips
        if (totalBytes > MAX_IMAGE_CACHE_BYTES) {
            val pinnedOldestFirst = mutable
                .filter { it.pinned && it.isImage }
                .sortedBy { it.timestampMs }
            for (victim in pinnedOldestFirst) {
                if (totalBytes <= MAX_IMAGE_CACHE_BYTES) break
                val freed = sizeById[victim.id] ?: 0L
                if (freed > 0L && mutable.removeAll { it.id == victim.id }) {
                    totalBytes -= freed
                }
            }
        }
        return mutable
    }

    fun flush() {
        val snapshot: List<ClipboardClip>?
        val targetGen: Long
        synchronized(this) {
            pendingFlush?.cancel(false)
            pendingFlush = null
            if (!dirty) return
            snapshot = pendingSnapshot ?: _items.value
            dirty = false
            pendingSnapshot = null
            targetGen = writeGeneration.incrementAndGet()
        }
        if (snapshot != null) {
            saveToDisk(snapshot, targetGen)
        }
    }

    private fun scheduleSave(list: List<ClipboardClip>) {
        if (storageFile == null) return
        val gen = writeGeneration.incrementAndGet()
        dirty = true
        pendingSnapshot = list
        pendingFlush?.cancel(false)
        pendingFlush = ioExecutor.schedule({
            val snapshot: List<ClipboardClip>
            synchronized(this) {
                if (!dirty || writeGeneration.get() != gen) return@schedule
                dirty = false
                snapshot = pendingSnapshot ?: _items.value
                pendingSnapshot = null
            }
            saveToDisk(snapshot, gen)
        }, PERSIST_DEBOUNCE_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun loadFromDisk() {
        val file = storageFile ?: return
        if (!file.isFile) {
            sweepOrphanImages(emptyList())
            return
        }
        runCatching {
            val decoded = com.tapwing.keyboard.data.EncryptedFileStore.readDecrypted(file, codec)
            if (decoded == null) {
                // Transient Keystore failure: preserve cached images on disk instead of wiping them.
                return
            }
            val arr = JSONArray(decoded.plaintext)
            val list = ArrayList<ClipboardClip>(arr.length())
            var needsMigration = decoded.wasLegacyPlaintext
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: continue
                val imgPath = obj.optString("imagePath", "").takeIf { it.isNotBlank() }
                if (imgPath != null && !File(imgPath).isFile) continue
                val text = obj.optString("text")
                if (imgPath == null && isBlockedSecretOrOtp(text)) {
                    needsMigration = true
                    continue
                }
                if (imgPath != null && !obj.has("imageDigest")) needsMigration = true
                if (text.isBlank() && imgPath == null) continue
                list += ClipboardClip(
                    id = id,
                    text = text,
                    timestampMs = obj.optLong("ts"),
                    pinned = obj.optBoolean("pinned", false),
                    imagePath = imgPath,
                    mimeType = obj.optString("mimeType", "").takeIf { it.isNotBlank() },
                    ocrText = obj.optString("ocrText", "").takeIf { it.isNotBlank() },
                    imageDigest = obj.optString("imageDigest", "").takeIf { it.isNotBlank() }
                        ?: imgPath?.let { fingerprint(File(it)) }
                )
            }
            val merged = enforceImageQuota(
                list.groupBy { clip ->
                    clip.isImage to (clip.imageDigest ?: clip.imagePath ?: clip.text)
                }.values.map { copies ->
                    val primary = copies.maxWith(compareBy<ClipboardClip> { it.pinned }.thenBy { it.timestampMs })
                    primary.copy(
                        timestampMs = copies.maxOf { it.timestampMs },
                        ocrText = primary.ocrText ?: copies.firstNotNullOfOrNull { it.ocrText }
                    )
                }.sortedWith(compareByDescending<ClipboardClip> { it.pinned }.thenByDescending { it.timestampMs })
            )
            _items.value = merged
            if ((merged.size != list.size || needsMigration) && saveToDisk(merged)) {
                val retainedPaths = merged.mapNotNull { it.imagePath }.toSet()
                list.mapNotNull { it.imagePath }.distinct().filterNot { it in retainedPaths }.forEach {
                    runCatching { File(it).delete() }
                }
            }
            sweepOrphanImages(merged)
        }
    }

    private fun sweepOrphanImages(activeClips: List<ClipboardClip>) {
        val parent = storageFile?.parentFile ?: return
        val imagesDir = File(parent, IMAGES_DIR_NAME)
        if (!imagesDir.isDirectory) return
        val activePaths = activeClips.mapNotNull { it.imagePath }.flatMap { path ->
            val file = File(path)
            listOfNotNull(file.absolutePath, runCatching { file.canonicalPath }.getOrNull())
        }.toSet()
        imagesDir.listFiles()?.forEach { child ->
            if (!child.isFile) return@forEach
            val canonical = runCatching { child.canonicalPath }.getOrNull()
            if (child.absolutePath !in activePaths && (canonical == null || canonical !in activePaths)) {
                runCatching { child.delete() }
            }
        }
    }

    private fun saveToDisk(list: List<ClipboardClip>, gen: Long = writeGeneration.incrementAndGet()): Boolean {
        val file = storageFile ?: return true
        return synchronized(diskWriteLock) {
            if (gen < writeGeneration.get()) return@synchronized true
            runCatching {
                file.parentFile?.mkdirs()
                val arr = JSONArray()
                for (clip in list) {
                    arr.put(
                        JSONObject().apply {
                            put("id", clip.id)
                            put("text", clip.text)
                            put("ts", clip.timestampMs)
                            put("pinned", clip.pinned)
                            clip.imagePath?.let { put("imagePath", it) }
                            clip.mimeType?.let { put("mimeType", it) }
                            clip.ocrText?.let { put("ocrText", it) }
                            clip.imageDigest?.let { put("imageDigest", it) }
                        }
                    )
                }
                com.tapwing.keyboard.data.EncryptedFileStore.writeEncryptedAtomically(
                    file = file,
                    plaintext = arr.toString(),
                    codec = codec,
                    tempPrefix = "clipboard-"
                )
            }.getOrDefault(false)
        }
    }

    companion object {
        const val MAX_CLIP_CHARS = 16_384
        const val MAX_PINNED_ITEMS = 50
        const val MAX_IMAGE_CACHE_BYTES = 50L * 1024L * 1024L
        internal const val IMAGES_DIR_NAME = "clipboard_images"
        private const val CLIPBOARD_FILE_NAME = "tapwing_clipboard_history.json"
        private const val PERSIST_DEBOUNCE_MS = 800L
        private val clearGeneration = AtomicLong(0L)
        private val ioExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "tapwing-clipboard-io").apply { isDaemon = true }
        }

        fun clearPersistedHistory(context: Context) {
            val appCtx = context.applicationContext
            clearGeneration.incrementAndGet()
            if (!com.tapwing.keyboard.data.TapwingPreferencesRepository.isUserUnlocked(appCtx)) {
                return
            }
            runCatching {
                val ceFile = File(appCtx.filesDir, CLIPBOARD_FILE_NAME)
                if (ceFile.exists()) {
                    com.tapwing.keyboard.data.StorageMigration.secureDelete(ceFile)
                }
                val imagesDir = File(appCtx.filesDir, IMAGES_DIR_NAME)
                if (imagesDir.isDirectory) {
                    imagesDir.listFiles()?.forEach { child ->
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
        }

        internal fun fingerprint(file: File): String? = runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    val length = stream.read(buffer)
                    if (length < 0) break
                    digest.update(buffer, 0, length)
                }
            }
            digest.digest().toHexString()
        }.getOrNull()

        fun createForContext(context: Context): ClipboardStore {
            val appCtx = context.applicationContext
            // Clipboard history contains sensitive user text/images and MUST live in Credential-Encrypted
            // storage (inaccessible before device unlock / Direct Boot).
            if (!com.tapwing.keyboard.data.TapwingPreferencesRepository.isUserUnlocked(appCtx)) {
                return ClipboardStore(storageFile = null)
            }
            val ceFile = File(appCtx.filesDir, CLIPBOARD_FILE_NAME)
            // Seamless one-time migration from legacy Device-Protected storage -> Credential-Encrypted storage
            runCatching {
                val deCtx = ContextCompat.createDeviceProtectedStorageContext(appCtx)
                if (deCtx != null && deCtx.filesDir != appCtx.filesDir) {
                    val legacyDeFile = File(deCtx.filesDir, CLIPBOARD_FILE_NAME)
                    if (legacyDeFile.isFile) {
                        com.tapwing.keyboard.data.StorageMigration.migrateDeFileToCe(legacyDeFile, ceFile)
                    }
                }
            }
            return ClipboardStore(
                storageFile = ceFile,
                synchronousPersistence = false,
                codec = com.tapwing.keyboard.data.AndroidKeyStoreFileCodec("tapwing_clipboard_v1")
            )
        }
    }
}

internal fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
