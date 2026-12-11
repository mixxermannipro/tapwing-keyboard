// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts user-supplied AI API keys per provider with AES-256-GCM backed by Android Keystore.
 * Credential-encrypted storage is only accessed after UserManager.isUserUnlocked() is true.
 *
 * Backup escrow (opt-in): AndroidKeyStore keys are deleted on uninstall, so the
 * primary ciphertext cannot survive a reinstall. If the user sets a backup
 * passphrase, keys are additionally stored in a separate prefs file encrypted
 * with a PBKDF2-derived AES-GCM key. That file is part of Android Auto Backup
 * (see data_extraction_rules.xml); after a reinstall the user re-enters the
 * passphrase once ([unlockBackupEscrow]) and the keys are restored into the
 * Keystore-encrypted primary store. The passphrase itself is never persisted.
 * PBKDF2 runs on the caller's thread — call from IO.
 */
class SecureKeyStorage internal constructor(
    private val isUnlocked: () -> Boolean,
    private val kvStore: KvStore,
    private val cipherBackend: CipherBackend,
    private val escrowStore: KvStore? = null
) {
    internal interface KvStore {
        fun getAll(): Map<String, *>
        fun getString(key: String): String?
        fun putStrings(values: Map<String, String?>)
    }

    internal interface CipherBackend {
        fun encrypt(plainText: String): Pair<String, String>
        fun decrypt(cipherB64: String, ivB64: String): String
        fun resetKey() {}
    }

    constructor(context: Context) : this(
        isUnlocked = { TapwingPreferencesRepository.isUserUnlocked(context.applicationContext) },
        kvStore = SharedPrefsKvStore(context.applicationContext),
        cipherBackend = AndroidKeyStoreCipherBackend(),
        escrowStore = SharedPrefsKvStore(context.applicationContext, ESCROW_PREFS_NAME)
    )

    private val keyCache = java.util.concurrent.ConcurrentHashMap<AiProviderType, String>()

    @Volatile
    private var backupPassphrase: String? = null

    fun saveKey(provider: AiProviderType, rawKey: String): Boolean {
        if (!isUnlocked()) return false
        val trimmed = rawKey.trim()
        val cipherField = "cipher_${provider.name}"
        val ivField = "iv_${provider.name}"
        if (trimmed.isEmpty()) {
            val removals = mutableMapOf<String, String?>(
                cipherField to null,
                ivField to null
            )
            if (legacyMatchesProvider(kvStore.getString(DICTATION_PROVIDER), provider)) {
                removals[KEY_CIPHER] = null
                removals[KEY_IV] = null
                removals[DICTATION_PROVIDER] = null
            }
            kvStore.putStrings(removals)
            keyCache.remove(provider)
            removeEscrowEntry(provider)
            return true
        }
        val (cipherB64, ivB64) = encryptWithRecovery(trimmed).getOrNull() ?: return false
        kvStore.putStrings(
            mapOf(
                cipherField to cipherB64,
                ivField to ivB64
            )
        )
        keyCache[provider] = trimmed
        escrowProviderKey(provider, trimmed)
        return true
    }

    fun deleteKey(provider: AiProviderType) {
        saveKey(provider, "")
    }

    fun readKey(provider: AiProviderType): String {
        if (!isUnlocked()) return ""
        keyCache[provider]?.let { return it }
        val entries = kvStore.getAll()
        val cipherB64 = entries["cipher_${provider.name}"] as? String
        val ivB64 = entries["iv_${provider.name}"] as? String
        val decrypted: Result<String> = if (!cipherB64.isNullOrBlank() && !ivB64.isNullOrBlank()) {
            decryptSafe(cipherB64, ivB64)
        } else {
            // Fallback to legacy single-key slot strictly when DICTATION_PROVIDER matches this provider.
            val legacyProv = entries[DICTATION_PROVIDER] as? String
            if (!legacyProv.isNullOrBlank() && legacyMatchesProvider(legacyProv, provider)) {
                val legCipher = entries[KEY_CIPHER] as? String
                val legIv = entries[KEY_IV] as? String
                if (!legCipher.isNullOrBlank() && !legIv.isNullOrBlank()) {
                    decryptSafe(legCipher, legIv)
                } else {
                    Result.success("")
                }
            } else {
                Result.success("")
            }
        }
        val resolved = decrypted.getOrNull() ?: return ""
        if (resolved.isNotBlank()) {
            keyCache[provider] = resolved
        }
        return resolved
    }

    fun hasKey(provider: AiProviderType): Boolean = readKey(provider).isNotBlank()

    fun maskedPreview(provider: AiProviderType): String {
        val raw = readKey(provider)
        if (raw.isBlank()) return ""
        return if (raw.length <= 8) "••••••••" else "${raw.take(4)}••••${raw.takeLast(4)}"
    }

    fun configuredCloudProviders(): List<AiProviderType> =
        CLOUD_PROVIDERS.filter { hasKey(it) }

    fun saveApiKey(rawKey: String, dictationProvider: String? = null): Boolean {
        if (!isUnlocked()) return false
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            kvStore.putStrings(
                mapOf(
                    KEY_CIPHER to null,
                    KEY_IV to null,
                    DICTATION_PROVIDER to null
                )
            )
            keyCache.clear()
            return true
        }
        val (cipherB64, ivB64) = encryptWithRecovery(trimmed).getOrNull() ?: return false
        kvStore.putStrings(
            mapOf(
                KEY_CIPHER to cipherB64,
                KEY_IV to ivB64,
                DICTATION_PROVIDER to dictationProvider
            )
        )
        keyCache.clear()
        providerFromLegacyName(dictationProvider)?.let { mapped ->
            return saveKey(mapped, trimmed)
        }
        return true
    }

    fun readApiKey(): String = readLegacyKey()

    fun readDictationKey(provider: String): String {
        providerFromLegacyName(provider)?.let { mapped ->
            val slotKey = readKey(mapped)
            if (slotKey.isNotBlank()) return slotKey
        }
        return readLegacyKey(provider)
    }

    private fun readLegacyKey(dictationProvider: String? = null): String {
        if (!isUnlocked()) return ""
        val entries = kvStore.getAll()
        if (dictationProvider != null && entries[DICTATION_PROVIDER] != dictationProvider) return ""
        val cipherB64 = entries[KEY_CIPHER] as? String ?: return ""
        val ivB64 = entries[KEY_IV] as? String ?: return ""
        return decryptSafe(cipherB64, ivB64).getOrDefault("")
    }

    fun hasApiKey(): Boolean = readApiKey().isNotBlank() || CLOUD_PROVIDERS.any { hasKey(it) }

    fun maskedPreview(): String {
        val raw = readApiKey().ifBlank {
            CLOUD_PROVIDERS.firstNotNullOfOrNull { p -> readKey(p).takeIf { it.isNotBlank() } }.orEmpty()
        }
        if (raw.isBlank()) return ""
        return if (raw.length <= 8) "••••••••" else "${raw.take(4)}••••${raw.takeLast(4)}"
    }

    fun clearApiKey() {
        saveApiKey("")
    }

    private fun encryptWithRecovery(plainText: String): Result<Pair<String, String>> {
        val firstAttempt = runCatching { cipherBackend.encrypt(plainText) }
        if (firstAttempt.isSuccess) return firstAttempt
        val err = firstAttempt.exceptionOrNull()
        if (isRecoverableKeyStoreError(err)) {
            runCatching { cipherBackend.resetKey() }
            return runCatching { cipherBackend.encrypt(plainText) }
        }
        return firstAttempt
    }

    private fun decryptSafe(cipherB64: String, ivB64: String): Result<String> =
        runCatching { cipherBackend.decrypt(cipherB64, ivB64) }

    // --- Backup escrow (passphrase-encrypted copies for reinstall restore) ---

    fun hasBackupEscrow(): Boolean {
        val store = escrowStore ?: return false
        if (store.getString(ESCROW_SALT).isNullOrBlank()) return false
        return CLOUD_PROVIDERS.any { !store.getString(escrowCipherKey(it)).isNullOrBlank() }
    }

    fun isBackupEscrowConfigured(): Boolean =
        !escrowStore?.getString(ESCROW_SALT).isNullOrBlank()

    /** Sets (or replaces) the backup passphrase and escrows all configured keys. Call from IO. */
    fun setBackupPassphrase(passphrase: String): Boolean {
        val store = escrowStore ?: return false
        if (!isUnlocked()) return false
        val trimmed = passphrase.trim()
        if (trimmed.length < 8) return false
        val salt = ByteArray(ESCROW_SALT_BYTES).also { java.security.SecureRandom().nextBytes(it) }
        val key = deriveEscrowKey(trimmed, salt)
        val (verifierCipher, verifierIv) = escrowEncrypt(key, ESCROW_VERIFIER)
        store.putStrings(
            mapOf(
                ESCROW_SALT to java.util.Base64.getEncoder().encodeToString(salt),
                ESCROW_VERIFIER_CIPHER to verifierCipher,
                ESCROW_VERIFIER_IV to verifierIv
            )
        )
        backupPassphrase = trimmed
        CLOUD_PROVIDERS.forEach { provider ->
            val existing = readKey(provider)
            if (existing.isNotBlank()) {
                escrowProviderKey(provider, existing)
            } else {
                removeEscrowEntry(provider)
            }
        }
        return true
    }

    fun clearBackupEscrow() {
        val store = escrowStore ?: return
        val removals = mutableMapOf<String, String?>(
            ESCROW_SALT to null,
            ESCROW_VERIFIER_CIPHER to null,
            ESCROW_VERIFIER_IV to null
        )
        CLOUD_PROVIDERS.forEach { provider ->
            removals[escrowCipherKey(provider)] = null
            removals[escrowIvKey(provider)] = null
        }
        store.putStrings(removals)
        backupPassphrase = null
    }

    /**
     * Verifies [passphrase] against the escrow verifier and restores every
     * escrowed key into the primary store. Returns the number of restored
     * keys, or -1 when no escrow is configured or the passphrase is wrong.
     * Call from IO (PBKDF2).
     */
    fun unlockBackupEscrow(passphrase: String): Int {
        val store = escrowStore ?: return -1
        if (!isUnlocked()) return -1
        val saltB64 = store.getString(ESCROW_SALT)?.takeIf { it.isNotBlank() } ?: return -1
        val verifierCipher = store.getString(ESCROW_VERIFIER_CIPHER) ?: return -1
        val verifierIv = store.getString(ESCROW_VERIFIER_IV) ?: return -1
        val salt = runCatching { java.util.Base64.getDecoder().decode(saltB64) }.getOrNull() ?: return -1
        val key = deriveEscrowKey(passphrase.trim(), salt)
        val verified = runCatching { escrowDecrypt(key, verifierCipher, verifierIv) }
            .getOrNull() == ESCROW_VERIFIER
        if (!verified) return -1
        backupPassphrase = passphrase.trim()
        var restored = 0
        CLOUD_PROVIDERS.forEach { provider ->
            val cipherB64 = store.getString(escrowCipherKey(provider))?.takeIf { it.isNotBlank() } ?: return@forEach
            val ivB64 = store.getString(escrowIvKey(provider)) ?: return@forEach
            val plain = runCatching { escrowDecrypt(key, cipherB64, ivB64) }.getOrNull()
            if (!plain.isNullOrBlank() && saveKey(provider, plain)) {
                restored++
            }
        }
        return restored
    }

    private fun escrowProviderKey(provider: AiProviderType, plainKey: String) {
        val store = escrowStore ?: return
        val passphrase = backupPassphrase ?: return
        val saltB64 = store.getString(ESCROW_SALT)?.takeIf { it.isNotBlank() } ?: return
        val salt = runCatching { java.util.Base64.getDecoder().decode(saltB64) }.getOrNull() ?: return
        val key = deriveEscrowKey(passphrase, salt)
        val (cipherB64, ivB64) = escrowEncrypt(key, plainKey)
        store.putStrings(
            mapOf(
                escrowCipherKey(provider) to cipherB64,
                escrowIvKey(provider) to ivB64
            )
        )
    }

    private fun removeEscrowEntry(provider: AiProviderType) {
        escrowStore?.putStrings(
            mapOf(
                escrowCipherKey(provider) to null,
                escrowIvKey(provider) to null
            )
        )
    }

    private fun escrowCipherKey(provider: AiProviderType): String = "escrow_cipher_${provider.name}"

    private fun escrowIvKey(provider: AiProviderType): String = "escrow_iv_${provider.name}"

    private fun deriveEscrowKey(passphrase: String, salt: ByteArray): javax.crypto.SecretKey {
        val factory = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = javax.crypto.spec.PBEKeySpec(passphrase.toCharArray(), salt, ESCROW_PBKDF2_ITERATIONS, 256)
        return javax.crypto.spec.SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun escrowEncrypt(key: javax.crypto.SecretKey, plain: String): Pair<String, String> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        return java.util.Base64.getEncoder().encodeToString(encrypted) to
            java.util.Base64.getEncoder().encodeToString(cipher.iv)
    }

    private fun escrowDecrypt(key: javax.crypto.SecretKey, cipherB64: String, ivB64: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, java.util.Base64.getDecoder().decode(ivB64))
        )
        val decoded = cipher.doFinal(java.util.Base64.getDecoder().decode(cipherB64))
        return String(decoded, StandardCharsets.UTF_8)
    }

    private class SharedPrefsKvStore(
        private val appContext: Context,
        private val prefsName: String = PREFS_NAME
    ) : KvStore {
        private val prefs by lazy {
            appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        }

        override fun getAll(): Map<String, *> = prefs.all

        override fun getString(key: String): String? = prefs.getString(key, null)

        override fun putStrings(values: Map<String, String?>) {
            val editor = prefs.edit()
            values.forEach { (k, v) ->
                if (v == null) editor.remove(k) else editor.putString(k, v)
            }
            editor.apply()
        }
    }

    private class AndroidKeyStoreCipherBackend : CipherBackend {
        override fun encrypt(plainText: String): Pair<String, String> {
            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val iv = cipher.iv
            return Base64.encodeToString(encrypted, Base64.NO_WRAP) to Base64.encodeToString(iv, Base64.NO_WRAP)
        }

        override fun decrypt(cipherB64: String, ivB64: String): String {
            val secretKey = synchronized(keyStoreLock) {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            } ?: return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = java.util.Base64.getDecoder().decode(ivB64)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val decoded = cipher.doFinal(java.util.Base64.getDecoder().decode(cipherB64))
            return String(decoded, StandardCharsets.UTF_8)
        }

        override fun resetKey() {
            synchronized(keyStoreLock) {
                runCatching {
                    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                    if (keyStore.containsAlias(KEY_ALIAS)) {
                        keyStore.deleteEntry(KEY_ALIAS)
                    }
                }
            }
        }

        private fun getOrCreateKey(): SecretKey = synchronized(keyStoreLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return@synchronized existing

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        }
    }

    companion object {
        @Volatile
        private var instance: SecureKeyStorage? = null

        fun getInstance(context: Context): SecureKeyStorage {
            val appCtx = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: SecureKeyStorage(appCtx).also { instance = it }
            }
        }

        val CLOUD_PROVIDERS = listOf(
            AiProviderType.GEMINI_API,
            AiProviderType.GROQ_API,
            AiProviderType.OPENROUTER_API,
            AiProviderType.XAI_API,
            AiProviderType.OPENAI_COMPATIBLE
        )

        private fun isRecoverableKeyStoreError(err: Throwable?): Boolean =
            err is KeyPermanentlyInvalidatedException ||
                err is UnrecoverableKeyException ||
                err is KeyStoreException ||
                err is ProviderException

        private fun providerFromLegacyName(name: String?): AiProviderType? = when (name?.uppercase()) {
            "GEMINI" -> AiProviderType.GEMINI_API
            "GROQ" -> AiProviderType.GROQ_API
            "OPENAI" -> AiProviderType.OPENAI_COMPATIBLE
            else -> null
        }

        private fun legacyMatchesProvider(legacyName: String?, provider: AiProviderType): Boolean =
            providerFromLegacyName(legacyName) == provider

        internal fun isValidApiKey(raw: String): Boolean {
            val value = raw.trim()
            return value.isNotEmpty() && value.all { it in '!'..'~' }
        }

        private val keyStoreLock = Any()
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "tapwing_ai_api_key_v1"
        private const val PREFS_NAME = "tapwing_secure_keys"
        private const val ESCROW_PREFS_NAME = "tapwing_key_escrow"
        private const val ESCROW_SALT = "escrow_salt"
        private const val ESCROW_VERIFIER_CIPHER = "escrow_verifier_cipher"
        private const val ESCROW_VERIFIER_IV = "escrow_verifier_iv"
        private const val ESCROW_VERIFIER = "tapwing-backup-escrow-v1"
        private const val ESCROW_SALT_BYTES = 16
        private const val ESCROW_PBKDF2_ITERATIONS = 210_000
        private const val KEY_CIPHER = "api_key_ciphertext"
        private const val KEY_IV = "api_key_iv"
        private const val DICTATION_PROVIDER = "dictation_provider"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
