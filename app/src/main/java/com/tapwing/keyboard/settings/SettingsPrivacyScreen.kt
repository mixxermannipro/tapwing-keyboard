// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.CloudTransparencyLog
import com.tapwing.keyboard.data.LocalDataWiper
import com.tapwing.keyboard.data.PassphraseStrength
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.data.FullBackupArchiveCodec
import com.tapwing.keyboard.data.FullBackupPinnedClip
import com.tapwing.keyboard.data.FullBackupSnippet
import com.tapwing.keyboard.data.ProfileEncryptionCodec
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStatsStore
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

internal const val ONLINE_PRIVACY_URL = "https://tapwing.pages.dev/privacy"

@Composable
internal fun PrivacySettingsScreen(
    prefs: TapwingPrefs,
    secureKeyStorage: SecureKeyStorage,
    dictionaryStore: AdaptiveDictionaryStore? = null,
    statsStore: TypingStatsStore? = null,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit,
    onOpenDictionary: () -> Unit,
    onOpenLicenses: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var backupStatus by remember { mutableStateOf<String?>(null) }
    var wipeStatus by remember { mutableStateOf<String?>(null) }
    var showWipeConfirmDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val snapshotPrefs = prefs
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val payload = SettingsBackupCodec.exportToJson(snapshotPrefs).toByteArray(Charsets.UTF_8)
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload)
                        } ?: return@runCatching false
                        true
                    }.getOrDefault(false)
                }
                backupStatus = if (ok) {
                    resources.getString(R.string.privacy_export_ok)
                } else {
                    resources.getString(R.string.privacy_export_failed)
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val basePrefs = prefs
            scope.launch {
                val restored = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        if (!raw.isNullOrBlank()) SettingsBackupCodec.importFromJson(raw, basePrefs) else null
                    }.getOrNull()
                }
                if (restored != null) {
                    onUpdatePrefs { restored }
                    backupStatus = resources.getString(R.string.privacy_restore_ok)
                } else {
                    backupStatus = resources.getString(R.string.privacy_restore_invalid)
                }
            }
        }
    }
    var pendingEncryptedBackup by remember { mutableStateOf<String?>(null) }
    var fullBackupPassphrase by remember { mutableStateOf("") }

    fun applyFullBackup(raw: String, passphrase: String?) {
        val basePrefs = prefs
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching { FullBackupArchiveCodec.importArchive(raw, passphrase).getOrThrow() }.getOrNull()
            }
            if (imported == null) {
                backupStatus = resources.getString(R.string.privacy_restore_invalid)
                return@launch
            }
            val restoredPrefs = runCatching {
                SettingsBackupCodec.importFromJson(imported.settingsJson, basePrefs)
            }.getOrNull()
            val store = dictionaryStore
            withContext(Dispatchers.IO) {
                runCatching {
                    imported.dictionaryJson?.let { store?.restoreFromExportJson(it) }
                    imported.snippets.forEach { s ->
                        store?.addOrUpdateSnippet(s.trigger, s.title, s.body, existingId = s.id)
                    }
                    val clipStore = ClipboardStore.createForContext(context)
                    imported.pinnedClips.forEach { clipStore.addManualClip(it.text, pinned = true) }
                }
            }
            if (restoredPrefs != null) onUpdatePrefs { restoredPrefs }
            backupStatus = resources.getString(R.string.privacy_full_backup_restored)
        }
    }


    val fullExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val snapshotPrefs = prefs
            val store = dictionaryStore
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val pinned = ClipboardStore.createForContext(context).items.value
                            .filter { it.pinned && !it.isImage }
                            .map { FullBackupPinnedClip(it.text, it.timestampMs) }
                        val result = FullBackupArchiveCodec.exportArchive(
                            prefs = snapshotPrefs,
                            dictionaryJson = store?.exportJson(),
                            snippets = store?.listSnippets().orEmpty().map {
                                FullBackupSnippet(it.id, it.trigger, it.title, it.body)
                            },
                            pinnedClips = pinned
                        ).getOrThrow()
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(result.toByteArray(Charsets.UTF_8))
                        } ?: return@runCatching false
                        true
                    }.getOrDefault(false)
                }
                backupStatus = if (ok) {
                    resources.getString(R.string.privacy_full_backup_ok)
                } else {
                    resources.getString(R.string.privacy_export_failed)
                }
            }
        }
    }
    val fullImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }.getOrNull()
                }
                if (raw.isNullOrBlank()) {
                    backupStatus = resources.getString(R.string.privacy_restore_invalid)
                } else if (ProfileEncryptionCodec.isEncryptedProfile(raw)) {
                    pendingEncryptedBackup = raw
                    fullBackupPassphrase = ""
                } else {
                    applyFullBackup(raw, null)
                }
            }
        }
    }

    if (pendingEncryptedBackup != null) {
        AlertDialog(
            onDismissRequest = { pendingEncryptedBackup = null },
            title = { Text(stringResource(R.string.privacy_full_backup_passphrase_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.privacy_full_backup_passphrase_body))
                    AppleInlineField(
                        value = fullBackupPassphrase,
                        onValueChange = { fullBackupPassphrase = it },
                        placeholder = stringResource(R.string.privacy_full_backup_passphrase_label),
                        isPassword = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val raw = pendingEncryptedBackup
                    pendingEncryptedBackup = null
                    if (raw != null) applyFullBackup(raw, fullBackupPassphrase)
                }) { Text(stringResource(R.string.btn_done)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingEncryptedBackup = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    val consentedList = prefs.consentedCloudProviders
        .mapNotNull { runCatching { AiProviderType.valueOf(it) }.getOrNull() }
        .filter { CloudProviderPolicy.isCloudProvider(it) }

    var escrowPassphrase by remember { mutableStateOf("") }
    var escrowConfigured by remember(secureKeyStorage) {
        mutableStateOf(secureKeyStorage.isBackupEscrowConfigured())
    }
    var escrowStatus by remember { mutableStateOf<String?>(null) }
    var showCloudLog by remember { mutableStateOf(false) }
    var logEntries by remember {
        mutableStateOf(CloudTransparencyLog.instanceOrNull()?.entries().orEmpty())
    }

    if (showWipeConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showWipeConfirmDialog = false },
            title = { Text(stringResource(R.string.privacy_wipe_confirm_title)) },
            text = { Text(stringResource(R.string.privacy_wipe_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showWipeConfirmDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                LocalDataWiper.wipeAllLocalData(
                                    context = context,
                                    dictionaryStore = dictionaryStore,
                                    statsStore = statsStore,
                                    secureKeyStorage = secureKeyStorage,
                                    onUpdatePrefs = onUpdatePrefs
                                )
                            }
                            escrowConfigured = secureKeyStorage.isBackupEscrowConfigured()
                            logEntries = CloudTransparencyLog.instanceOrNull()?.entries().orEmpty()
                            wipeStatus = resources.getString(R.string.privacy_wipe_done)
                        }
                    }
                ) {
                    Text(stringResource(R.string.cd_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirmDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_protection_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.privacy_incognito_toggle),
                        checked = prefs.incognitoMode
                    ) { v -> onUpdatePrefs { it.copy(incognitoMode = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.privacy_learning_toggle),
                        checked = prefs.learningEnabled
                    ) { v -> onUpdatePrefs { it.copy(learningEnabled = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.privacy_per_app_learning_toggle),
                        checked = prefs.perAppLearningEnabled
                    ) { v -> onUpdatePrefs { it.copy(perAppLearningEnabled = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.privacy_clipboard_toggle),
                        checked = prefs.clipboardEnabled
                    ) { v -> onUpdatePrefs { it.copy(clipboardEnabled = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalNavRow(
                        icon = Icons.Rounded.Book,
                        badgeColor = MaterialTheme.colorScheme.tertiary,
                        title = stringResource(R.string.privacy_learning_nav),
                        value = stringResource(if (prefs.learningEnabled) R.string.privacy_status_on else R.string.basics_off),
                        onClick = onOpenDictionary
                    )
                }
                AppleSectionFooter(stringResource(R.string.privacy_protection_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_backup_header))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_export_json),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        exportLauncher.launch("tapwing-settings-backup.json")
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_import_json),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_full_backup_export),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        fullExportLauncher.launch("tapwing-full-backup.json")
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_full_backup_import),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        fullImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.backup_settings_only_toggle),
                        checked = prefs.backupSettingsOnly
                    ) { v -> onUpdatePrefs { it.copy(backupSettingsOnly = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.backup_open_android_settings),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        val started = runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_PRIVACY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            true
                        }.getOrDefault(false)
                        if (!started) {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    }
                }
                AppleSectionFooter(backupStatus ?: stringResource(R.string.privacy_backup_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.backup_escrow_header))
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.backup_escrow_hint),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        AppleInlineField(
                            value = escrowPassphrase,
                            onValueChange = { escrowPassphrase = it },
                            placeholder = stringResource(R.string.backup_escrow_pass_label),
                            isPassword = true
                        )
                        if (escrowPassphrase.isNotEmpty()) {
                            val strength = SecureKeyStorage.evaluatePassphraseStrength(escrowPassphrase)
                            val strengthRes = when (strength) {
                                PassphraseStrength.TOO_SHORT -> R.string.backup_escrow_strength_too_short
                                PassphraseStrength.WEAK -> R.string.backup_escrow_strength_weak
                                PassphraseStrength.FAIR -> R.string.backup_escrow_strength_fair
                                PassphraseStrength.STRONG -> R.string.backup_escrow_strength_strong
                            }
                            val strengthColor = if (
                                strength == PassphraseStrength.TOO_SHORT || strength == PassphraseStrength.WEAK
                            ) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                            Text(
                                text = stringResource(strengthRes),
                                fontSize = 12.sp,
                                color = strengthColor
                            )
                        }
                        TextButton(
                            onClick = {
                                val pass = escrowPassphrase
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching { secureKeyStorage.setBackupPassphrase(pass) }
                                            .getOrDefault(false)
                                    }
                                    escrowConfigured = secureKeyStorage.isBackupEscrowConfigured()
                                    escrowStatus = resources.getString(
                                        when {
                                            !ok && pass.trim().length < SecureKeyStorage.MIN_BACKUP_PASSPHRASE_LENGTH ->
                                                R.string.backup_escrow_too_short
                                            ok -> R.string.backup_escrow_set_ok
                                            else -> R.string.backup_escrow_failed
                                        }
                                    )
                                    if (ok) escrowPassphrase = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.backup_escrow_set_btn))
                        }
                        if (escrowConfigured) {
                            TextButton(
                                onClick = {
                                    secureKeyStorage.clearBackupEscrow()
                                    escrowConfigured = false
                                    escrowStatus = resources.getString(R.string.backup_escrow_cleared)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    stringResource(R.string.backup_escrow_clear_btn),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
                AppleSectionFooter(
                    escrowStatus ?: stringResource(
                        if (escrowConfigured) R.string.backup_escrow_active else R.string.backup_escrow_inactive
                    )
                )
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_consents_header))
                if (consentedList.isEmpty()) {
                    AppleGroupedSurface {
                        MinimalValueRow(
                            title = stringResource(R.string.privacy_active_permissions),
                            value = stringResource(R.string.privacy_none_offline)
                        )
                    }
                } else {
                    AppleGroupedSurface {
                        consentedList.forEachIndexed { index, provider ->
                            if (index > 0) AppleHairlineDivider(startIndent = 16.dp)
                            val disclosure = CloudProviderPolicy.disclosureFor(provider)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = disclosure?.displayName ?: provider.name,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = stringResource(R.string.privacy_consented_use),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = {
                                    onUpdatePrefs { current ->
                                        current.copy(consentedCloudProviders = current.consentedCloudProviders - provider.name)
                                    }
                                }) {
                                    Text(stringResource(R.string.privacy_revoke), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = stringResource(R.string.privacy_revoke_all),
                            textColor = MaterialTheme.colorScheme.error
                        ) {
                            onUpdatePrefs { it.copy(consentedCloudProviders = emptySet()) }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.privacy_consents_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_cloud_log_header))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = if (showCloudLog) {
                            stringResource(R.string.privacy_cloud_log_hide)
                        } else {
                            stringResource(R.string.privacy_cloud_log_show, logEntries.size)
                        },
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        logEntries = CloudTransparencyLog.instanceOrNull()?.entries().orEmpty()
                        showCloudLog = !showCloudLog
                    }
                    if (showCloudLog) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        if (logEntries.isEmpty()) {
                            Text(
                                text = stringResource(R.string.privacy_cloud_log_empty),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        } else {
                            val dateFmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
                            logEntries.forEachIndexed { idx, entry ->
                                if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                                MinimalValueRow(
                                    title = "${entry.providerLabel} · ${entry.requestKind}",
                                    value = dateFmt.format(Date(entry.timestampMs))
                                )
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            MinimalActionRow(
                                title = stringResource(R.string.privacy_cloud_log_clear),
                                textColor = MaterialTheme.colorScheme.error
                            ) {
                                CloudTransparencyLog.instanceOrNull()?.clear()
                                logEntries = emptyList()
                            }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.privacy_cloud_log_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_wipe_header))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_wipe_all_btn),
                        textColor = MaterialTheme.colorScheme.error
                    ) {
                        showWipeConfirmDialog = true
                    }
                }
                AppleSectionFooter(wipeStatus ?: stringResource(R.string.privacy_wipe_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_docs_header))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_open_online),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        context.openSettingsLink(ONLINE_PRIVACY_URL)
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_view_licenses),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenLicenses
                    )
                }
            }
        }
    }
}
