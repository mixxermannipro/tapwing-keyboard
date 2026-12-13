// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

data class CloudRequestLogEntry(
    val timestampMs: Long,
    val providerLabel: String,
    val requestKind: String
)

/**
 * Local-only ring buffer logging outgoing cloud request metadata (timestamp, provider, request type).
 * Never logs prompt contents, transcribed text, audio data, endpoints, or API keys.
 */
class CloudTransparencyLog(
    private val storageFile: File?,
    private val codec: TextEncryptionCodec = PlaintextPassThroughCodec,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val synchronousPersistence: Boolean = true
) {
    private val lock = Any()
    private val buffer = ArrayList<CloudRequestLogEntry>(maxEntries)

    init {
        loadFromDisk()
    }

    fun record(providerLabel: String, requestKind: String) {
        val cleanProvider = sanitizeLabel(providerLabel).ifEmpty { "Cloud" }
        val cleanKind = sanitizeLabel(requestKind).ifEmpty { "request" }
        val entry = CloudRequestLogEntry(
            timestampMs = clockMs(),
            providerLabel = cleanProvider,
            requestKind = cleanKind
        )
        val snapshot = synchronized(lock) {
            buffer.add(0, entry)
            while (buffer.size > maxEntries) {
                buffer.removeAt(buffer.lastIndex)
            }
            buffer.toList()
        }
        persistSnapshot(snapshot)
    }

    fun entries(): List<CloudRequestLogEntry> = synchronized(lock) { buffer.toList() }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
        val file = storageFile ?: return
        val writeEmpty = {
            if (file.exists()) {
                StorageMigration.secureDelete(file)
            } else {
                Unit
            }
        }
        if (synchronousPersistence) {
            writeEmpty()
        } else {
            ioExecutor.execute { writeEmpty() }
        }
    }

    private fun persistSnapshot(snapshot: List<CloudRequestLogEntry>) {
        val file = storageFile ?: return
        if (synchronousPersistence) {
            writeToDisk(file, snapshot)
        } else {
            ioExecutor.execute { writeToDisk(file, snapshot) }
        }
    }

    private fun writeToDisk(file: File, snapshot: List<CloudRequestLogEntry>) {
        runCatching {
            val arr = JSONArray()
            snapshot.forEach { e ->
                arr.put(
                    JSONObject().apply {
                        put("ts", e.timestampMs)
                        put("p", e.providerLabel)
                        put("k", e.requestKind)
                    }
                )
            }
            EncryptedFileStore.writeEncryptedAtomically(
                file = file,
                plaintext = arr.toString(),
                codec = codec,
                tempPrefix = "cloud-log-"
            )
        }
    }

    private fun loadFromDisk() {
        val file = storageFile ?: return
        if (!file.isFile) return
        val decoded = EncryptedFileStore.readDecrypted(file, codec) ?: return
        val arr = runCatching { JSONArray(decoded.plaintext) }.getOrNull() ?: return
        synchronized(lock) {
            buffer.clear()
            for (i in 0 until minOf(arr.length(), maxEntries)) {
                val obj = arr.optJSONObject(i) ?: continue
                val ts = obj.optLong("ts", 0L)
                val p = sanitizeLabel(obj.optString("p"))
                val k = sanitizeLabel(obj.optString("k"))
                if (ts > 0L && p.isNotEmpty() && k.isNotEmpty()) {
                    buffer += CloudRequestLogEntry(timestampMs = ts, providerLabel = p, requestKind = k)
                }
            }
        }
        if (decoded.wasLegacyPlaintext) {
            persistSnapshot(entries())
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 50
        private const val LOG_FILE_NAME = "tapwing_cloud_transparency_log.json"
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "tapwing-cloud-log").apply { isDaemon = true }
        }

        @Volatile
        private var shared: CloudTransparencyLog? = null

        fun init(context: Context): CloudTransparencyLog? {
            val appCtx = context.applicationContext
            if (!TapwingPreferencesRepository.isUserUnlocked(appCtx)) {
                return null
            }
            return shared ?: synchronized(this) {
                shared ?: CloudTransparencyLog(
                    storageFile = File(appCtx.filesDir, LOG_FILE_NAME),
                    codec = AndroidKeyStoreFileCodec("tapwing_cloud_log_v1"),
                    synchronousPersistence = false
                ).also { shared = it }
            }
        }

        fun instanceOrNull(): CloudTransparencyLog? = shared

        fun recordGlobal(providerLabel: String, requestKind: String) {
            shared?.record(providerLabel, requestKind)
        }

        private fun sanitizeLabel(raw: String): String =
            raw.replace('\n', ' ')
                .replace('\r', ' ')
                .trim()
                .take(64)
    }
}
