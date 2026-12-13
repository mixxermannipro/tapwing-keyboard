// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class EcKeyPairB64(
    val publicKeyB64: String,
    val privateKeyB64: String
)

data class EncryptedSyncFrame(
    val ivB64: String,
    val ciphertextB64: String
)

/**
 * Cryptographic primitives for cloud-free LAN sync:
 * - ECDH on NIST P-256 (`secp256r1`)
 * - HKDF-SHA256 for domain-separated shared and per-session keys
 * - HMAC-SHA256 for mutual peer authentication
 * - AES-256-GCM with 12-byte random IVs and AAD binding
 */
object SyncCrypto {

    private const val EC_CURVE = "secp256r1"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val KEY_BYTES = 32
    private val rng = SecureRandom()
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val urlDecoder = Base64.getUrlDecoder()

    fun generateEcKeyPair(): EcKeyPairB64 {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE), rng)
        val kp = kpg.generateKeyPair()
        return EcKeyPairB64(
            publicKeyB64 = urlEncoder.encodeToString(kp.public.encoded),
            privateKeyB64 = urlEncoder.encodeToString(kp.private.encoded)
        )
    }

    fun decodePublicKey(publicKeyB64: String): PublicKey {
        val bytes = urlDecoder.decode(publicKeyB64)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    }

    fun decodePrivateKey(privateKeyB64: String): PrivateKey {
        val bytes = urlDecoder.decode(privateKeyB64)
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    fun deriveSharedKey(localPrivateKeyB64: String, remotePublicKeyB64: String): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(decodePrivateKey(localPrivateKeyB64))
        agreement.doPhase(decodePublicKey(remotePublicKeyB64), true)
        val rawSecret = agreement.generateSecret()
        return hkdfSha256(
            ikm = rawSecret,
            salt = "tapwing-sync-root-v1".toByteArray(StandardCharsets.UTF_8),
            info = "tapwing-lan-sync-v1".toByteArray(StandardCharsets.UTF_8),
            length = KEY_BYTES
        )
    }

    fun deriveSessionKey(
        sharedKey: ByteArray,
        clientNonce: ByteArray,
        serverNonce: ByteArray,
        clientId: String,
        serverId: String
    ): ByteArray {
        val salt = ByteArray(clientNonce.size + serverNonce.size).apply {
            System.arraycopy(clientNonce, 0, this, 0, clientNonce.size)
            System.arraycopy(serverNonce, 0, this, clientNonce.size, serverNonce.size)
        }
        val info = "session|$clientId|$serverId".toByteArray(StandardCharsets.UTF_8)
        return hkdfSha256(sharedKey, salt, info, KEY_BYTES)
    }

    fun generateNonce(bytes: Int = 16): ByteArray = ByteArray(bytes).also(rng::nextBytes)

    fun generateToken(bytes: Int = 16): String = urlEncoder.encodeToString(generateNonce(bytes))

    fun encodeBase64Url(bytes: ByteArray): String = urlEncoder.encodeToString(bytes)

    fun decodeBase64Url(encoded: String): ByteArray = urlDecoder.decode(encoded)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun verifyHmac(key: ByteArray, data: ByteArray, expectedMac: ByteArray): Boolean {
        val actual = hmacSha256(key, data)
        return MessageDigest.isEqual(actual, expectedMac)
    }

    fun encryptFrame(key: ByteArray, plaintext: ByteArray, aad: ByteArray): EncryptedSyncFrame {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val iv = generateNonce(IV_BYTES)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plaintext)
        return EncryptedSyncFrame(
            ivB64 = urlEncoder.encodeToString(iv),
            ciphertextB64 = urlEncoder.encodeToString(encrypted)
        )
    }

    fun decryptFrame(key: ByteArray, frame: EncryptedSyncFrame, aad: ByteArray): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val iv = urlDecoder.decode(frame.ivB64)
        require(iv.size == IV_BYTES) { "Invalid IV size" }
        val ciphertext = urlDecoder.decode(frame.ciphertextB64)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = KEY_BYTES): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(actualSalt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteArray(t.size + info.size + 1)
            System.arraycopy(t, 0, input, 0, t.size)
            System.arraycopy(info, 0, input, t.size, info.size)
            input[t.size + info.size] = counter.toByte()
            t = hmacSha256(prk, input)
            val take = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, take)
            offset += take
            counter++
        }
        return out
    }
}
