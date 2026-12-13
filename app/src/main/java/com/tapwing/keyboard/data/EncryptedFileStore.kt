// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface TextEncryptionCodec {
    fun encrypt(plaintext: String): String
    fun decrypt(raw: String): String?
    fun needsMigration(raw: String): Boolean = false
}

object PlaintextPassThroughCodec : TextEncryptionCodec {
    override fun encrypt(plaintext: String): String = plaintext
    override fun decrypt(raw: String): String = raw
    override fun needsMigration(raw: String): Boolean = false
}

data class DecryptedFileResult(
    val plaintext: String,
    val wasLegacyPlaintext: Boolean
)

/**
 * Helpers for atomic, authenticated-encrypted text storage with seamless migration
 * of legacy plaintext JSON files.
 */
object EncryptedFileStore {
    fun readDecrypted(file: File, codec: TextEncryptionCodec): DecryptedFileResult? {
        if (!file.isFile) return null
        val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return null
        if (raw.isEmpty()) return null
        val decrypted = runCatching { codec.decrypt(raw) }.getOrNull() ?: return null
        val needsMig = runCatching { codec.needsMigration(raw) }.getOrDefault(false)
        return DecryptedFileResult(plaintext = decrypted, wasLegacyPlaintext = needsMig)
    }

    fun writeEncryptedAtomically(
        file: File,
        plaintext: String,
        codec: TextEncryptionCodec,
        tempPrefix: String
    ): Boolean {
        val payload = runCatching { codec.encrypt(plaintext) }.getOrNull() ?: return false
        return AtomicFileWriter.writeTextAtomically(
            target = file,
            content = payload,
            tempPrefix = tempPrefix
        )
    }
}

/**
 * Shared StrongBox-first Keystore AES-256-GCM key provisioning helper with automatic fallback
 * to TEE-backed keys when StrongBox hardware is unavailable.
 */
internal object AndroidKeyStoreKeyHelper {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private val keyStoreLock = Any()

    fun getOrCreateAesGcmKey(alias: String): SecretKey = synchronized(keyStoreLock) {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return@synchronized existing

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return@synchronized generateKey(alias, useStrongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                // Device lacks StrongBox; fall back to standard TEE Keystore below.
            } catch (_: ProviderException) {
                // Vendor KeyMint/StrongBox provider rejected request; fall back to TEE.
            } catch (_: Exception) {
                // Any other hardware-backed StrongBox init error; fall back to TEE.
            }
        }
        generateKey(alias, useStrongBox = false)
    }

    fun getExistingKey(alias: String): SecretKey? = synchronized(keyStoreLock) {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            ks.getKey(alias, null) as? SecretKey
        }.getOrNull()
    }

    fun deleteKey(alias: String) = synchronized(keyStoreLock) {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
        }
    }

    fun isRecoverableError(err: Throwable?): Boolean =
        err is KeyPermanentlyInvalidatedException ||
            err is UnrecoverableKeyException ||
            err is KeyStoreException ||
            err is ProviderException

    private fun generateKey(alias: String, useStrongBox: Boolean): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        generator.init(builder.build())
        return generator.generateKey()
    }
}

/**
 * AES-256-GCM codec backed by AndroidKeyStore (StrongBox when available, TEE fallback).
 * Format: `TWENC1:<base64-iv>:<base64-ciphertext>`.
 * Reads unprefixed legacy plaintext inputs cleanly so stores can re-encrypt them on next write.
 */
class AndroidKeyStoreFileCodec(private val keyAlias: String) : TextEncryptionCodec {

    override fun needsMigration(raw: String): Boolean =
        raw.isNotBlank() && !raw.startsWith(PREFIX)

    override fun encrypt(plaintext: String): String {
        val first = runCatching { encryptOnce(plaintext) }
        if (first.isSuccess) return first.getOrThrow()
        val err = first.exceptionOrNull()
        if (AndroidKeyStoreKeyHelper.isRecoverableError(err)) {
            AndroidKeyStoreKeyHelper.deleteKey(keyAlias)
            return encryptOnce(plaintext)
        }
        throw err ?: IllegalStateException("Encryption failed for $keyAlias")
    }

    override fun decrypt(raw: String): String? {
        if (raw.isBlank()) return null
        if (!raw.startsWith(PREFIX)) {
            // Legacy plaintext JSON — caller can re-encrypt after load.
            return raw
        }
        val body = raw.removePrefix(PREFIX)
        val sep = body.indexOf(':')
        if (sep <= 0 || sep >= body.lastIndex) return null
        val ivB64 = body.substring(0, sep)
        val cipherB64 = body.substring(sep + 1)
        return try {
            val secretKey = AndroidKeyStoreKeyHelper.getExistingKey(keyAlias) ?: return null
            val iv = Base64.getDecoder().decode(ivB64)
            val cipherBytes = Base64.getDecoder().decode(cipherB64)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: ProviderException) {
            null
        }
    }

    private fun encryptOnce(plaintext: String): String {
        val secretKey = AndroidKeyStoreKeyHelper.getOrCreateAesGcmKey(keyAlias)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val ivB64 = Base64.getEncoder().encodeToString(cipher.iv)
        val ctB64 = Base64.getEncoder().encodeToString(
            cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        )
        return "$PREFIX$ivB64:$ctB64"
    }

    companion object {
        internal const val PREFIX = "TWENC1:"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
