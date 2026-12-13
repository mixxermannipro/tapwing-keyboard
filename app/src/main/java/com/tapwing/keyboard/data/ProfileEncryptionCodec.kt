// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional passphrase encryption wrapper for exported JSON settings profiles.
 * Uses PBKDF2WithHmacSHA256 (120,000 iterations) + AES-256-GCM matching [SecureKeyStorage].
 */
object ProfileEncryptionCodec {

    private const val ENCRYPTED_FORMAT_ID = "tapwing-encrypted-profile-v1"
    private const val KDF_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MIN_PASSPHRASE_LENGTH = 8

    fun isEncryptedProfile(raw: String): Boolean = runCatching {
        val obj = JSONObject(raw)
        obj.optString("format") == ENCRYPTED_FORMAT_ID && obj.has("ciphertext") && obj.has("salt") && obj.has("iv")
    }.getOrDefault(false)

    fun encryptProfileJson(
        plainProfileJson: String,
        passphrase: String,
        profileName: String = "Tapwing"
    ): Result<String> = runCatching {
        val cleanPass = passphrase.trim()
        require(cleanPass.length >= MIN_PASSPHRASE_LENGTH) {
            "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val iv = ByteArray(IV_BYTES).also(rng::nextBytes)
        val key = deriveKey(cleanPass, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(ENCRYPTED_FORMAT_ID.toByteArray(StandardCharsets.UTF_8))
        val ciphertext = cipher.doFinal(plainProfileJson.toByteArray(StandardCharsets.UTF_8))

        val encoder = Base64.getEncoder()
        JSONObject().apply {
            put("format", ENCRYPTED_FORMAT_ID)
            put("kdf", "PBKDF2WithHmacSHA256")
            put("iterations", KDF_ITERATIONS)
            put("profileName", profileName.trim().ifEmpty { "Tapwing" })
            put("salt", encoder.encodeToString(salt))
            put("iv", encoder.encodeToString(iv))
            put("ciphertext", encoder.encodeToString(ciphertext))
        }.toString(2)
    }

    fun decryptProfileJson(encryptedJson: String, passphrase: String): Result<String> = runCatching {
        val cleanPass = passphrase.trim()
        require(cleanPass.length >= MIN_PASSPHRASE_LENGTH) {
            "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        val obj = JSONObject(encryptedJson)
        require(obj.optString("format") == ENCRYPTED_FORMAT_ID) {
            "Unsupported encrypted profile format"
        }
        val decoder = Base64.getDecoder()
        val salt = decoder.decode(obj.getString("salt"))
        val iv = decoder.decode(obj.getString("iv"))
        val ciphertext = decoder.decode(obj.getString("ciphertext"))
        val iterations = obj.optInt("iterations", KDF_ITERATIONS).coerceIn(10_000, 600_000)

        val key = deriveKey(cleanPass, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(ENCRYPTED_FORMAT_ID.toByteArray(StandardCharsets.UTF_8))
        val plain = cipher.doFinal(ciphertext)
        String(plain, StandardCharsets.UTF_8)
    }

    private fun deriveKey(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = KDF_ITERATIONS
    ): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }
}
