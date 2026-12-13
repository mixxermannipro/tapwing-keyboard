// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class SavedSettingsProfile(
    val id: String,
    val name: String,
    val updatedAtEpochMs: Long,
    val appVersion: String,
    val profileJson: String
)

/**
 * Local storage of named settings profiles (e.g. "Work", "Private", "Tablet").
 * Lives in credential-encrypted app storage after unlock and reuses [SettingsBackupCodec] JSON.
 */
class SettingsProfileStore private constructor(
    private val storageFile: File,
    private val isUnlocked: () -> Boolean
) {

    constructor(context: Context) : this(
        storageFile = File(context.applicationContext.filesDir, FILE_NAME),
        isUnlocked = { TapwingPreferencesRepository.isUserUnlocked(context.applicationContext) }
    )

    internal constructor(file: File) : this(
        storageFile = file,
        isUnlocked = { true }
    )

    private val lock = Any()

    fun listProfiles(): List<SavedSettingsProfile> = synchronized(lock) {
        if (!isUnlocked() || !storageFile.isFile) return emptyList()
        runCatching {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    val profileJson = obj.optString("profileJson")
                    if (id.isNotEmpty() && name.isNotEmpty() && profileJson.isNotBlank()) {
                        add(
                            SavedSettingsProfile(
                                id = id,
                                name = name,
                                updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
                                appVersion = obj.optString("appVersion", ""),
                                profileJson = profileJson
                            )
                        )
                    }
                }
            }.sortedByDescending { it.updatedAtEpochMs }
        }.getOrDefault(emptyList())
    }

    fun saveProfile(
        name: String,
        prefs: TapwingPrefs,
        appVersion: String,
        nowMs: Long = System.currentTimeMillis()
    ): SavedSettingsProfile? = synchronized(lock) {
        if (!isUnlocked()) return null
        val cleanName = name.trim().ifEmpty { return null }
        val json = SettingsBackupCodec.exportProfileToJson(
            prefs = prefs,
            profileName = cleanName,
            appVersion = appVersion,
            exportedAtEpochMs = nowMs
        )
        val entry = SavedSettingsProfile(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            updatedAtEpochMs = nowMs,
            appVersion = appVersion,
            profileJson = json
        )
        val updated = listProfiles().filterNot { it.name.equals(cleanName, ignoreCase = true) } + entry
        writeLocked(updated)
        entry
    }

    fun renameProfile(id: String, newName: String): Boolean = synchronized(lock) {
        if (!isUnlocked()) return false
        val cleanName = newName.trim().ifEmpty { return false }
        val existing = listProfiles().toMutableList()
        val idx = existing.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val old = existing[idx]
        val updatedJson = runCatching {
            JSONObject(old.profileJson).apply { put("profileName", cleanName) }.toString(2)
        }.getOrDefault(old.profileJson)
        existing[idx] = old.copy(name = cleanName, updatedAtEpochMs = System.currentTimeMillis(), profileJson = updatedJson)
        writeLocked(existing)
        true
    }

    fun deleteProfile(id: String): Boolean = synchronized(lock) {
        if (!isUnlocked()) return false
        val existing = listProfiles()
        val next = existing.filterNot { it.id == id }
        if (next.size == existing.size) return false
        writeLocked(next)
        true
    }

    private fun writeLocked(profiles: List<SavedSettingsProfile>) {
        val arr = JSONArray()
        profiles.sortedByDescending { it.updatedAtEpochMs }.forEach { profile ->
            arr.put(
                JSONObject().apply {
                    put("id", profile.id)
                    put("name", profile.name)
                    put("updatedAtEpochMs", profile.updatedAtEpochMs)
                    put("appVersion", profile.appVersion)
                    put("profileJson", profile.profileJson)
                }
            )
        }
        storageFile.parentFile?.mkdirs()
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(arr.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        private const val FILE_NAME = "tapwing_saved_profiles.json"
    }
}
