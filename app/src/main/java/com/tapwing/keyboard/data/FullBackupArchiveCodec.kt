// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import com.tapwing.keyboard.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

data class FullBackupSnippet(
    val id: String,
    val trigger: String,
    val title: String,
    val body: String
)

data class FullBackupPinnedClip(
    val text: String,
    val timestampMs: Long
)

/**
 * Unified one-file full backup (Issue #250): non-secret settings
 * ([SettingsBackupCodec]), the custom dictionary export, snippets and pinned
 * text clips in a single versioned `.tapwing-backup` JSON document.
 *
 * Privacy rules, enforced by construction:
 * - Settings are exported through [SettingsBackupCodec], which never writes
 *   API keys, cloud consents or personal PII.
 * - Only pinned text clips are included (never unpinned history, never
 *   sensitive/OTP clips — those are filtered again on restore).
 * - Personal PII (personal profile, snippet name/email) is included only
 *   when the caller explicitly opts in AND the archive is passphrase
 *   encrypted. Plain exports never contain it.
 * - With a passphrase, the whole archive is encrypted with
 *   [ProfileEncryptionCodec] (PBKDF2 + AES-256-GCM).
 */
object FullBackupArchiveCodec {

    const val FORMAT_ID = "tapwing-full-backup-v1"
    const val SCHEMA_VERSION = 1

    private const val MAX_SNIPPETS = 500
    private const val MAX_PINNED_CLIPS = 200
    private const val MAX_TEXT_LENGTH = 4096

    data class ImportedArchive(
        val settingsJson: String,
        val dictionaryJson: String?,
        val snippets: List<FullBackupSnippet>,
        val pinnedClips: List<FullBackupPinnedClip>,
        /** Personal PII, present only for encrypted opt-in archives. */
        val personalPiiJson: String?
    )

    fun exportArchive(
        prefs: TapwingPrefs,
        dictionaryJson: String? = null,
        snippets: List<FullBackupSnippet> = emptyList(),
        pinnedClips: List<FullBackupPinnedClip> = emptyList(),
        appVersion: String = BuildConfig.VERSION_NAME,
        exportedAtEpochMs: Long = System.currentTimeMillis(),
        passphrase: String? = null,
        includePersonalPii: Boolean = false
    ): Result<String> = runCatching {
        val encrypted = !passphrase.isNullOrBlank()
        require(!encrypted || passphrase.trim().length >= 8) {
            "Passphrase must be at least 8 characters"
        }
        val root = JSONObject().apply {
            put("format", FORMAT_ID)
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAtEpochMs", exportedAtEpochMs)
            put("appVersion", appVersion.trim().ifEmpty { BuildConfig.VERSION_NAME })
            put("settings", SettingsBackupCodec.exportSettingsJson(prefs))
            if (!dictionaryJson.isNullOrBlank()) put("dictionaryJson", dictionaryJson)
            put("snippets", JSONArray().apply {
                snippets
                    .filter { it.trigger.isNotBlank() && it.body.isNotBlank() }
                    .take(MAX_SNIPPETS)
                    .forEach { s ->
                        put(JSONObject().apply {
                            put("id", s.id)
                            put("trigger", s.trigger.take(MAX_TEXT_LENGTH))
                            put("title", s.title.take(MAX_TEXT_LENGTH))
                            put("body", s.body.take(MAX_TEXT_LENGTH))
                        })
                    }
            })
            put("pinnedClips", JSONArray().apply {
                pinnedClips
                    .filter { it.text.isNotBlank() }
                    .distinctBy { it.text }
                    .take(MAX_PINNED_CLIPS)
                    .forEach { c ->
                        put(JSONObject().apply {
                            put("text", c.text.take(MAX_TEXT_LENGTH))
                            put("timestampMs", c.timestampMs)
                        })
                    }
            })
            if (encrypted && includePersonalPii) {
                put("personal", JSONObject().apply {
                    put("personalProfile", JSONObject(prefs.personalProfile.toJson()))
                    put("snippetUserName", prefs.snippetUserName)
                    put("snippetUserEmail", prefs.snippetUserEmail)
                })
            }
        }
        val plain = root.toString(2)
        if (encrypted) {
            ProfileEncryptionCodec.encryptProfileJson(plain, passphrase, "Tapwing full backup")
                .getOrThrow()
        } else {
            plain
        }
    }

    fun importArchive(raw: String, passphrase: String? = null): Result<ImportedArchive> = runCatching {
        val plain = if (ProfileEncryptionCodec.isEncryptedProfile(raw)) {
            require(!passphrase.isNullOrBlank()) { "Passphrase required for encrypted backup" }
            ProfileEncryptionCodec.decryptProfileJson(raw, passphrase).getOrThrow()
        } else {
            raw
        }
        val root = JSONObject(plain)
        require(root.optString("format") == FORMAT_ID) { "Unsupported full backup format" }
        require(root.optInt("schemaVersion", SCHEMA_VERSION) in 1..SCHEMA_VERSION) {
            "Unsupported full backup schema version"
        }
        val settingsObj = root.getJSONObject("settings")
        val snippets = buildList {
            val arr = root.optJSONArray("snippets") ?: return@buildList
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val trigger = o.optString("trigger").trim()
                val body = o.optString("body")
                if (trigger.isNotEmpty() && body.isNotBlank()) {
                    add(
                        FullBackupSnippet(
                            id = o.optString("id").ifBlank { "snippet-$i" },
                            trigger = trigger,
                            title = o.optString("title"),
                            body = body
                        )
                    )
                }
            }
        }.take(MAX_SNIPPETS)
        val clips = buildList {
            val arr = root.optJSONArray("pinnedClips") ?: return@buildList
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text")
                if (text.isNotBlank()) add(FullBackupPinnedClip(text, o.optLong("timestampMs", 0L)))
            }
        }.distinctBy { it.text }.take(MAX_PINNED_CLIPS)
        ImportedArchive(
            settingsJson = settingsObj.toString(),
            dictionaryJson = root.optString("dictionaryJson").takeIf { it.isNotBlank() },
            snippets = snippets,
            pinnedClips = clips,
            personalPiiJson = root.optJSONObject("personal")?.toString()
        )
    }
}
