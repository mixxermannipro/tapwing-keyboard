// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Custom [BackupAgent] supporting Tapwing's in-app "settings-only backup" switch.
 * When settings-only mode is active, only the DataStore preferences file is backed up to
 * Android Auto-Backup, omitting dictionary, stats, profile, and key-escrow files.
 * Otherwise, standard `@xml/data_extraction_rules` and `@xml/backup_rules` apply.
 */
class TapwingBackupAgent : BackupAgent() {

    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?
    ) {
        // Key-value backup is unused; full backup handles Tapwing's allowlist.
    }

    override fun onRestore(
        data: BackupDataInput?,
        appVersionCode: Int,
        newState: ParcelFileDescriptor?
    ) {
        // Key-value restore is unused; full backup handles Tapwing's allowlist.
    }

    override fun onFullBackup(data: FullBackupDataOutput?) {
        if (data == null) return
        if (!isSettingsOnlyMode(this)) {
            super.onFullBackup(data)
            return
        }
        val candidates = buildList {
            val deCtx = ContextCompat.createDeviceProtectedStorageContext(this@TapwingBackupAgent)
            if (deCtx != null) {
                add(File(deCtx.filesDir, SETTINGS_DATASTORE_REL_PATH))
            }
            add(File(filesDir, SETTINGS_DATASTORE_REL_PATH))
        }.distinctBy { it.absolutePath }

        for (file in candidates) {
            if (file.isFile) {
                fullBackupFile(file, data)
            }
        }
    }

    companion object {
        private const val POLICY_PREFS_NAME = "tapwing_backup_policy"
        private const val KEY_SETTINGS_ONLY = "settings_only"
        private const val SETTINGS_DATASTORE_REL_PATH = "datastore/tapwing_preferences.preferences_pb"

        fun setSettingsOnlyMode(context: Context, enabled: Boolean) {
            runCatching {
                val appCtx = context.applicationContext
                val targetCtx = ContextCompat.createDeviceProtectedStorageContext(appCtx) ?: appCtx
                targetCtx.getSharedPreferences(POLICY_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_SETTINGS_ONLY, enabled)
                    .apply()
            }
        }

        fun isSettingsOnlyMode(context: Context): Boolean = runCatching {
            val appCtx = context.applicationContext
            val targetCtx = ContextCompat.createDeviceProtectedStorageContext(appCtx) ?: appCtx
            targetCtx.getSharedPreferences(POLICY_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SETTINGS_ONLY, false)
        }.getOrDefault(false)
    }
}
