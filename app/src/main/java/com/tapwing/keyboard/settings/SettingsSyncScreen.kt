// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tapwing.keyboard.BuildConfig
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.ProfileEncryptionCodec
import com.tapwing.keyboard.data.ProfileMetadata
import com.tapwing.keyboard.data.ProfileSettingChange
import com.tapwing.keyboard.data.SavedSettingsProfile
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.SettingsProfileStore
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.sync.LanSyncManager
import com.tapwing.keyboard.sync.LanSyncStateKind
import com.tapwing.keyboard.sync.QrCodeCodec
import com.tapwing.keyboard.sync.SyncQrScannerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private data class PendingImportPreview(
    val metadata: ProfileMetadata?,
    val restoredPrefs: TapwingPrefs,
    val changes: List<ProfileSettingChange>
)

@Composable
internal fun ProfilesAndSyncSettingsScreen(
    prefs: TapwingPrefs,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val profileStore = remember(context) { SettingsProfileStore(context) }
    val lanSyncManager = remember(context) { LanSyncManager.getInstance(context) }
    val syncStatus by lanSyncManager.status.collectAsState()

    var savedProfiles by remember { mutableStateOf<List<SavedSettingsProfile>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    // Named profile save & rename dialogs
    var newProfileName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<SavedSettingsProfile?>(null) }
    var renameText by remember { mutableStateOf("") }

    // File export/import state
    var encryptExports by remember { mutableStateOf(false) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var exportPassphrasePromptJson by remember { mutableStateOf<String?>(null) }
    var exportPassphrase by remember { mutableStateOf("") }
    var encryptedImportRaw by remember { mutableStateOf<String?>(null) }
    var importPassphrase by remember { mutableStateOf("") }
    var importPassphraseError by remember { mutableStateOf<String?>(null) }
    var pendingPreview by remember { mutableStateOf<PendingImportPreview?>(null) }

    // QR Pairing state
    var showQrDialog by remember { mutableStateOf(false) }
    var showManualUriDialog by remember { mutableStateOf(false) }
    var manualPairingUri by remember { mutableStateOf("") }
    var confirmUnpairAll by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun reloadProfiles() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { profileStore.listProfiles() }
            savedProfiles = loaded
        }
    }

    LaunchedEffect(Unit) {
        reloadProfiles()
        lanSyncManager.refreshStatusFromDisk()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    lanSyncManager.onSyncScreenResumed()
                    reloadProfiles()
                }
                Lifecycle.Event.ON_PAUSE -> lanSyncManager.onSyncScreenPaused()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            lanSyncManager.onSyncScreenPaused()
        }
    }

    LaunchedEffect(showQrDialog, syncStatus.activePairingPayload) {
        while (showQrDialog && syncStatus.activePairingPayload != null) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    fun prepareImportPreview(plainJson: String) {
        val meta = SettingsBackupCodec.parseMetadata(plainJson)
        val parsed = runCatching { SettingsBackupCodec.importFromJson(plainJson, prefs) }.getOrNull()
        if (parsed == null) {
            statusMessage = resources.getString(R.string.privacy_restore_invalid)
            return
        }
        val diff = SettingsBackupCodec.diffSettings(prefs, parsed)
        pendingPreview = PendingImportPreview(
            metadata = meta,
            restoredPrefs = parsed,
            changes = diff
        )
    }

    val createJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingExportJson
        pendingExportJson = null
        if (uri != null && payload != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        } ?: return@runCatching false
                        true
                    }.getOrDefault(false)
                }
                statusMessage = resources.getString(
                    if (ok) R.string.privacy_export_ok else R.string.privacy_export_failed
                )
            }
        }
    }

    val openJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText()
                        }
                    }.getOrNull()
                }
                if (raw.isNullOrBlank()) {
                    statusMessage = resources.getString(R.string.privacy_restore_invalid)
                } else if (ProfileEncryptionCodec.isEncryptedProfile(raw)) {
                    importPassphrase = ""
                    importPassphraseError = null
                    encryptedImportRaw = raw
                } else {
                    prepareImportPreview(raw)
                }
            }
        }
    }

    val qrScannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val scannedUri = res.data?.getStringExtra(SyncQrScannerActivity.EXTRA_PAIRING_URI)
            if (!scannedUri.isNullOrBlank()) {
                lanSyncManager.pairFromUri(scannedUri) { result ->
                    statusMessage = result.fold(
                        onSuccess = { name -> resources.getString(R.string.sync_paired_ok_fmt, name) },
                        onFailure = { err -> err.message ?: resources.getString(R.string.sync_pair_failed) }
                    )
                }
            }
        }
    }

    fun launchExportFlow(plainJson: String, fileName: String) {
        if (encryptExports) {
            exportPassphrase = ""
            exportPassphrasePromptJson = plainJson
        } else {
            pendingExportJson = plainJson
            createJsonLauncher.launch(fileName)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (!statusMessage.isNullOrBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage.orEmpty(),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        // Section 1: Cloud-free LAN Sync (QR pairing)
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.sync_section_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.sync_enable_toggle),
                        checked = syncStatus.syncEnabled
                    ) { enabled ->
                        lanSyncManager.setSyncEnabled(enabled)
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        title = stringResource(R.string.sync_status_label),
                        value = when (syncStatus.stateKind) {
                            LanSyncStateKind.DISABLED -> stringResource(R.string.sync_status_disabled)
                            LanSyncStateKind.IDLE -> stringResource(R.string.sync_status_idle)
                            LanSyncStateKind.NO_LOCAL_NETWORK -> stringResource(R.string.sync_status_no_wifi)
                            LanSyncStateKind.LISTENING -> stringResource(R.string.sync_status_listening)
                            LanSyncStateKind.SYNCING -> stringResource(R.string.sync_status_syncing)
                            LanSyncStateKind.SYNCED -> stringResource(R.string.sync_status_synced)
                            LanSyncStateKind.PEER_UNREACHABLE -> stringResource(R.string.sync_status_unreachable)
                        }
                    )
                    if (syncStatus.lastSyncEpochMs > 0L) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalValueRow(
                            title = stringResource(R.string.sync_last_synced_label),
                            value = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(Date(syncStatus.lastSyncEpochMs))
                        )
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.sync_show_qr_btn),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        lanSyncManager.generateQrPairingOffer()
                        showQrDialog = true
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.sync_scan_qr_btn),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        qrScannerLauncher.launch(Intent(context, SyncQrScannerActivity::class.java))
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.sync_manual_code_btn),
                        textColor = MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        manualPairingUri = ""
                        showManualUriDialog = true
                    }
                    if (syncStatus.peers.isNotEmpty()) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = stringResource(R.string.sync_now_btn),
                            textColor = MaterialTheme.colorScheme.primary
                        ) {
                            lanSyncManager.syncNow()
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.sync_section_footer))
            }
        }

        // Section 2: Paired Devices
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.sync_devices_header))
                AppleGroupedSurface {
                    if (syncStatus.peers.isEmpty()) {
                        MinimalValueRow(
                            title = stringResource(R.string.sync_devices_label),
                            value = stringResource(R.string.sync_devices_none)
                        )
                    } else {
                        syncStatus.peers.forEachIndexed { idx, peer ->
                            if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = peer.deviceName,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    val timeStr = if (peer.lastSyncMs > 0L) {
                                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                            .format(Date(peer.lastSyncMs))
                                    } else {
                                        stringResource(R.string.sync_peer_never_synced)
                                    }
                                    Text(
                                        text = timeStr,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { lanSyncManager.unpairPeer(peer.deviceId) }) {
                                    Text(
                                        text = stringResource(R.string.sync_unpair_one),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = stringResource(R.string.sync_unpair_all),
                            textColor = MaterialTheme.colorScheme.error
                        ) {
                            confirmUnpairAll = true
                        }
                    }
                }
            }
        }

        // Section 3: Named Profiles (Work, Private, Family, etc.)
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.profiles_saved_header))
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AppleInlineField(
                            value = newProfileName,
                            onValueChange = { newProfileName = it },
                            placeholder = stringResource(R.string.profiles_name_hint)
                        )
                        Button(
                            onClick = {
                                val name = newProfileName.trim()
                                if (name.isNotEmpty()) {
                                    scope.launch {
                                        val saved = withContext(Dispatchers.IO) {
                                            profileStore.saveProfile(name, prefs, BuildConfig.VERSION_NAME)
                                        }
                                        if (saved != null) {
                                            newProfileName = ""
                                            reloadProfiles()
                                            statusMessage = resources.getString(R.string.profiles_saved_ok_fmt, saved.name)
                                        }
                                    }
                                }
                            },
                            enabled = newProfileName.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.profiles_save_current_btn))
                        }
                    }
                    savedProfiles.forEach { profile ->
                        AppleHairlineDivider(startIndent = 16.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = profile.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(profile.updatedAtEpochMs))} · v${profile.appVersion.ifBlank { BuildConfig.VERSION_NAME }}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                TextButton(onClick = { prepareImportPreview(profile.profileJson) }) {
                                    Text(stringResource(R.string.profiles_apply_btn))
                                }
                                TextButton(onClick = {
                                    val safeFile = profile.name.lowercase().replace(Regex("[^a-z0-9_-]"), "-")
                                    launchExportFlow(profile.profileJson, "tapwing-profile-$safeFile.json")
                                }) {
                                    Text(stringResource(R.string.profiles_export_btn))
                                }
                                TextButton(onClick = {
                                    renameTarget = profile
                                    renameText = profile.name
                                }) {
                                    Text(stringResource(R.string.profiles_rename_btn))
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { profileStore.deleteProfile(profile.id) }
                                        reloadProfiles()
                                    }
                                }) {
                                    Text(
                                        text = stringResource(R.string.profiles_delete_btn),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.profiles_saved_footer))
            }
        }

        // Section 4: File Export / Import (Plain or Passphrase Encrypted)
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.privacy_backup_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.profiles_encrypt_toggle),
                        checked = encryptExports
                    ) { encryptExports = it }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_export_json),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        val plain = SettingsBackupCodec.exportProfileToJson(
                            prefs = prefs,
                            profileName = "Tapwing",
                            appVersion = BuildConfig.VERSION_NAME
                        )
                        launchExportFlow(plain, "tapwing-profile.json")
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.privacy_import_json),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        openJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                }
                AppleSectionFooter(stringResource(R.string.profiles_file_footer))
            }
        }
    }

    // Dialog 1: Show QR code for pairing
    if (showQrDialog) {
        val payload = syncStatus.activePairingPayload
        AlertDialog(
            onDismissRequest = { showQrDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = null)
                    Text(stringResource(R.string.sync_qr_show_title))
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (payload == null) {
                        Text(
                            text = if (syncStatus.stateKind == LanSyncStateKind.NO_LOCAL_NETWORK) {
                                stringResource(R.string.sync_qr_need_wifi)
                            } else {
                                stringResource(R.string.sync_qr_generating)
                            }
                        )
                    } else {
                        val qrBitmap = remember(payload.oneTimeToken, payload.host, payload.port) {
                            QrCodeCodec.renderQrBitmap(payload.toUriString(), 480).asImageBitmap()
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(12.dp)
                        ) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = stringResource(R.string.sync_qr_show_title),
                                modifier = Modifier.size(210.dp)
                            )
                        }
                        val secLeft = ((payload.expiresAtEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
                        Text(
                            text = stringResource(
                                R.string.sync_qr_valid_fmt,
                                payload.host,
                                payload.port,
                                secLeft
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.sync_qr_show_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrDialog = false }) {
                    Text(stringResource(R.string.btn_done))
                }
            },
            dismissButton = {
                TextButton(onClick = { lanSyncManager.generateQrPairingOffer() }) {
                    Text(stringResource(R.string.sync_qr_refresh))
                }
            }
        )
    }

    // Dialog 2: Manual Pairing URI fallback
    if (showManualUriDialog) {
        AlertDialog(
            onDismissRequest = { showManualUriDialog = false },
            title = { Text(stringResource(R.string.sync_manual_code_btn)) },
            text = {
                AppleInlineField(
                    value = manualPairingUri,
                    onValueChange = { manualPairingUri = it },
                    placeholder = "tapwing-sync://v1?..."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val raw = manualPairingUri.trim()
                        showManualUriDialog = false
                        lanSyncManager.pairFromUri(raw) { result ->
                            statusMessage = result.fold(
                                onSuccess = { name -> resources.getString(R.string.sync_paired_ok_fmt, name) },
                                onFailure = { err -> err.message ?: resources.getString(R.string.sync_pair_failed) }
                            )
                        }
                    },
                    enabled = manualPairingUri.isNotBlank()
                ) {
                    Text(stringResource(R.string.sync_pair_connect_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualUriDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Dialog 3: Encrypt export passphrase
    if (exportPassphrasePromptJson != null) {
        AlertDialog(
            onDismissRequest = { exportPassphrasePromptJson = null },
            title = { Text(stringResource(R.string.profiles_encrypt_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.profiles_encrypt_desc),
                        style = MaterialTheme.typography.bodySmall
                    )
                    AppleInlineField(
                        value = exportPassphrase,
                        onValueChange = { exportPassphrase = it },
                        placeholder = stringResource(R.string.backup_escrow_pass_label),
                        isPassword = true
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val raw = exportPassphrasePromptJson ?: return@TextButton
                        val pass = exportPassphrase
                        val encrypted = ProfileEncryptionCodec.encryptProfileJson(raw, pass)
                        encrypted.fold(
                            onSuccess = { cipherJson ->
                                exportPassphrasePromptJson = null
                                pendingExportJson = cipherJson
                                createJsonLauncher.launch("tapwing-profile-encrypted.json")
                            },
                            onFailure = {
                                statusMessage = resources.getString(R.string.backup_escrow_too_short)
                            }
                        )
                    },
                    enabled = exportPassphrase.trim().length >= 8
                ) {
                    Text(stringResource(R.string.profiles_export_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { exportPassphrasePromptJson = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Dialog 4: Decrypt imported profile passphrase
    if (encryptedImportRaw != null) {
        AlertDialog(
            onDismissRequest = { encryptedImportRaw = null },
            title = { Text(stringResource(R.string.profiles_decrypt_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.profiles_decrypt_desc),
                        style = MaterialTheme.typography.bodySmall
                    )
                    AppleInlineField(
                        value = importPassphrase,
                        onValueChange = {
                            importPassphrase = it
                            importPassphraseError = null
                        },
                        placeholder = stringResource(R.string.backup_escrow_pass_label),
                        isPassword = true
                    )
                    if (!importPassphraseError.isNullOrBlank()) {
                        Text(
                            text = importPassphraseError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val raw = encryptedImportRaw ?: return@TextButton
                        ProfileEncryptionCodec.decryptProfileJson(raw, importPassphrase).fold(
                            onSuccess = { plain ->
                                encryptedImportRaw = null
                                prepareImportPreview(plain)
                            },
                            onFailure = {
                                importPassphraseError = resources.getString(R.string.profiles_decrypt_wrong)
                            }
                        )
                    },
                    enabled = importPassphrase.trim().length >= 8
                ) {
                    Text(stringResource(R.string.profiles_decrypt_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { encryptedImportRaw = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Dialog 5: Safe Import Preview ("What changes?")
    pendingPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { pendingPreview = null },
            title = { Text(stringResource(R.string.profiles_preview_title)) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val nameLabel = preview.metadata?.profileName ?: "Tapwing"
                    Text(
                        text = stringResource(
                            R.string.profiles_preview_summary_fmt,
                            nameLabel,
                            preview.changes.size
                        ),
                        fontWeight = FontWeight.Medium
                    )
                    if (preview.changes.isEmpty()) {
                        Text(
                            text = stringResource(R.string.profiles_preview_no_changes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        preview.changes.take(25).forEach { change ->
                            Text(
                                text = "• ${change.key}: ${change.oldValue} → ${change.newValue}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (preview.changes.size > 25) {
                            Text(
                                text = stringResource(R.string.profiles_preview_more_fmt, preview.changes.size - 25),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.profiles_preview_security_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val applied = preview.restoredPrefs
                    pendingPreview = null
                    onUpdatePrefs { applied }
                    statusMessage = resources.getString(R.string.privacy_restore_ok)
                }) {
                    Text(stringResource(R.string.profiles_apply_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPreview = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Dialog 6: Rename profile
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.profiles_rename_btn)) },
            text = {
                AppleInlineField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    placeholder = stringResource(R.string.profiles_name_hint)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val nextName = renameText.trim()
                        if (nextName.isNotEmpty()) {
                            scope.launch {
                                withContext(Dispatchers.IO) { profileStore.renameProfile(target.id, nextName) }
                                reloadProfiles()
                            }
                        }
                        renameTarget = null
                    },
                    enabled = renameText.isNotBlank()
                ) {
                    Text(stringResource(R.string.btn_done))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    // Dialog 7: Confirm unpair all
    if (confirmUnpairAll) {
        AlertDialog(
            onDismissRequest = { confirmUnpairAll = false },
            title = { Text(stringResource(R.string.sync_unpair_all)) },
            text = { Text(stringResource(R.string.sync_unpair_all_desc)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpairAll = false
                    lanSyncManager.unpairAll()
                }) {
                    Text(
                        text = stringResource(R.string.sync_unpair_all),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpairAll = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}
