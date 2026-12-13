// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LocalSyncIdentity(
    val deviceId: String,
    val deviceName: String,
    val publicKeyB64: String,
    val privateKeyB64: String
)

data class PairedSyncPeer(
    val deviceId: String,
    val deviceName: String,
    val publicKeyB64: String,
    val sharedKey: ByteArray,
    val pairedAtMs: Long,
    val lastSeenMs: Long,
    val lastSyncMs: Long,
    val lastHost: String = "",
    val lastPort: Int = 0
)

/**
 * Credential-encrypted local store for LAN sync identity, paired peers, and LWW field timestamps.
 * Private EC keys and shared peer secrets are additionally encrypted via AndroidKeyStore AES-256-GCM
 * and never stored in plaintext or backed up to Google Auto Backup.
 */
class SyncPeerStore internal constructor(
    private val storageFile: File,
    private val isUnlocked: () -> Boolean,
    private val cipherBackend: SecretBackend,
    private val defaultDeviceNameProvider: () -> String = {
        Build.MODEL?.takeIf { it.isNotBlank() } ?: "Tapwing Device"
    }
) {

    internal interface SecretBackend {
        fun encrypt(plainText: String): Pair<String, String>
        fun decrypt(cipherB64: String, ivB64: String): String
    }

    constructor(context: Context) : this(
        storageFile = File(context.applicationContext.filesDir, FILE_NAME),
        isUnlocked = { TapwingPreferencesRepository.isUserUnlocked(context.applicationContext) },
        cipherBackend = KeystoreSecretBackend()
    )

    private val lock = Any()

    data class Snapshot(
        val syncEnabled: Boolean,
        val identity: LocalSyncIdentity,
        val peers: List<PairedSyncPeer>,
        val fieldStates: Map<String, SyncFieldState>
    )

    fun loadSnapshot(): Snapshot? = synchronized(lock) {
        if (!isUnlocked()) return null
        return loadOrInitializeLocked()
    }

    fun isSyncEnabled(): Boolean = synchronized(lock) {
        loadSnapshot()?.syncEnabled ?: false
    }

    fun setSyncEnabled(enabled: Boolean): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val next = current.copy(syncEnabled = enabled)
        writeSnapshotLocked(next)
        next
    }

    fun listPeers(): List<PairedSyncPeer> = synchronized(lock) {
        loadSnapshot()?.peers.orEmpty()
    }

    fun findPeer(deviceId: String): PairedSyncPeer? = synchronized(lock) {
        loadSnapshot()?.peers?.firstOrNull { it.deviceId == deviceId }
    }

    fun upsertPeer(peer: PairedSyncPeer): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val filtered = current.peers.filterNot { it.deviceId == peer.deviceId }
        val next = current.copy(peers = (filtered + peer).sortedBy { it.deviceName.lowercase() })
        writeSnapshotLocked(next)
        next
    }

    fun updatePeerEndpoint(deviceId: String, host: String, port: Int, lastSeenMs: Long): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val updated = current.peers.map { peer ->
            if (peer.deviceId == deviceId) {
                peer.copy(
                    lastHost = host.ifBlank { peer.lastHost },
                    lastPort = if (port in 1..65535) port else peer.lastPort,
                    lastSeenMs = maxOf(peer.lastSeenMs, lastSeenMs)
                )
            } else peer
        }
        val next = current.copy(peers = updated)
        writeSnapshotLocked(next)
        next
    }

    fun markPeerSynced(deviceId: String, host: String, port: Int, syncedAtMs: Long): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val updated = current.peers.map { peer ->
            if (peer.deviceId == deviceId) {
                peer.copy(
                    lastHost = host.ifBlank { peer.lastHost },
                    lastPort = if (port in 1..65535) port else peer.lastPort,
                    lastSeenMs = maxOf(peer.lastSeenMs, syncedAtMs),
                    lastSyncMs = maxOf(peer.lastSyncMs, syncedAtMs)
                )
            } else peer
        }
        val next = current.copy(peers = updated)
        writeSnapshotLocked(next)
        next
    }

    fun removePeer(deviceId: String): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val next = current.copy(peers = current.peers.filterNot { it.deviceId == deviceId })
        writeSnapshotLocked(next)
        next
    }

    fun clearAllPeers(): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val next = current.copy(peers = emptyList())
        writeSnapshotLocked(next)
        next
    }

    fun updateFieldStates(fieldStates: Map<String, SyncFieldState>): Snapshot? = synchronized(lock) {
        val current = loadOrInitializeLocked() ?: return null
        val next = current.copy(fieldStates = fieldStates)
        writeSnapshotLocked(next)
        next
    }

    private fun loadOrInitializeLocked(): Snapshot? {
        if (!isUnlocked()) return null
        if (storageFile.isFile) {
            val parsed = runCatching {
                val root = JSONObject(storageFile.readText(Charsets.UTF_8))
                val syncEnabled = root.optBoolean("syncEnabled", false)
                val deviceId = root.optString("deviceId").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val deviceName = root.optString("deviceName").takeIf { it.isNotBlank() } ?: defaultDeviceNameProvider()
                val pubB64 = root.optString("publicKeyB64")
                val privCipher = root.optString("privateKeyCipher")
                val privIv = root.optString("privateKeyIv")
                val privB64 = if (pubB64.isNotBlank() && privCipher.isNotBlank() && privIv.isNotBlank()) {
                    cipherBackend.decrypt(privCipher, privIv)
                } else {
                    ""
                }
                val identity = if (pubB64.isNotBlank() && privB64.isNotBlank()) {
                    LocalSyncIdentity(deviceId, deviceName, pubB64, privB64)
                } else {
                    val fresh = SyncCrypto.generateEcKeyPair()
                    LocalSyncIdentity(deviceId, deviceName, fresh.publicKeyB64, fresh.privateKeyB64)
                }
                val peersArr = root.optJSONArray("peers") ?: JSONArray()
                val peers = buildList {
                    for (i in 0 until peersArr.length()) {
                        val p = peersArr.optJSONObject(i) ?: continue
                        val pId = p.optString("deviceId").takeIf { it.isNotBlank() } ?: continue
                        val pPub = p.optString("publicKeyB64").takeIf { it.isNotBlank() } ?: continue
                        val keyCipher = p.optString("sharedKeyCipher")
                        val keyIv = p.optString("sharedKeyIv")
                        if (keyCipher.isBlank() || keyIv.isBlank()) continue
                        val sharedB64 = runCatching { cipherBackend.decrypt(keyCipher, keyIv) }.getOrNull() ?: continue
                        val sharedKey = runCatching { SyncCrypto.decodeBase64Url(sharedB64) }.getOrNull() ?: continue
                        add(
                            PairedSyncPeer(
                                deviceId = pId,
                                deviceName = p.optString("deviceName", "Tapwing Device"),
                                publicKeyB64 = pPub,
                                sharedKey = sharedKey,
                                pairedAtMs = p.optLong("pairedAtMs", 0L),
                                lastSeenMs = p.optLong("lastSeenMs", 0L),
                                lastSyncMs = p.optLong("lastSyncMs", 0L),
                                lastHost = p.optString("lastHost", ""),
                                lastPort = p.optInt("lastPort", 0)
                            )
                        )
                    }
                }
                val fieldsObj = root.optJSONObject("fieldStates") ?: JSONObject()
                val fieldStates = SyncStateEngine.decodeStateJson(fieldsObj)
                Snapshot(
                    syncEnabled = syncEnabled,
                    identity = identity,
                    peers = peers,
                    fieldStates = fieldStates
                )
            }.getOrNull()
            if (parsed != null) return parsed
        }
        val freshKeys = SyncCrypto.generateEcKeyPair()
        val initial = Snapshot(
            syncEnabled = false,
            identity = LocalSyncIdentity(
                deviceId = UUID.randomUUID().toString(),
                deviceName = defaultDeviceNameProvider(),
                publicKeyB64 = freshKeys.publicKeyB64,
                privateKeyB64 = freshKeys.privateKeyB64
            ),
            peers = emptyList(),
            fieldStates = emptyMap()
        )
        writeSnapshotLocked(initial)
        return initial
    }

    private fun writeSnapshotLocked(snapshot: Snapshot) {
        val (privCipher, privIv) = cipherBackend.encrypt(snapshot.identity.privateKeyB64)
        val peersArr = JSONArray()
        snapshot.peers.forEach { peer ->
            val (sharedCipher, sharedIv) = cipherBackend.encrypt(SyncCrypto.encodeBase64Url(peer.sharedKey))
            peersArr.put(
                JSONObject().apply {
                    put("deviceId", peer.deviceId)
                    put("deviceName", peer.deviceName)
                    put("publicKeyB64", peer.publicKeyB64)
                    put("sharedKeyCipher", sharedCipher)
                    put("sharedKeyIv", sharedIv)
                    put("pairedAtMs", peer.pairedAtMs)
                    put("lastSeenMs", peer.lastSeenMs)
                    put("lastSyncMs", peer.lastSyncMs)
                    put("lastHost", peer.lastHost)
                    put("lastPort", peer.lastPort)
                }
            )
        }
        val root = JSONObject().apply {
            put("syncEnabled", snapshot.syncEnabled)
            put("deviceId", snapshot.identity.deviceId)
            put("deviceName", snapshot.identity.deviceName)
            put("publicKeyB64", snapshot.identity.publicKeyB64)
            put("privateKeyCipher", privCipher)
            put("privateKeyIv", privIv)
            put("peers", peersArr)
            put("fieldStates", SyncStateEngine.encodeStateJson(snapshot.fieldStates))
        }
        storageFile.parentFile?.mkdirs()
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(root.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private class KeystoreSecretBackend : SecretBackend {
        override fun encrypt(plainText: String): Pair<String, String> {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            return Base64.encodeToString(encrypted, Base64.NO_WRAP) to
                Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        }

        override fun decrypt(cipherB64: String, ivB64: String): String {
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val data = Base64.decode(cipherB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            return String(cipher.doFinal(data), StandardCharsets.UTF_8)
        }

        private fun getOrCreateKey(): SecretKey {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return gen.generateKey()
        }
    }

    companion object {
        private const val FILE_NAME = "tapwing_lan_sync_peers.json"
        private const val KEY_ALIAS = "tapwing_lan_sync_master_key_v1"
    }
}
