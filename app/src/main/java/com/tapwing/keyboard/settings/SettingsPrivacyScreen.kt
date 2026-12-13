// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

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
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ONLINE_PRIVACY_URL = "https://github.com/mixxermannipro/tapwing-keyboard/blob/main/PRIVACY_POLICY.md"

@Composable
internal fun PrivacySettingsScreen(
    prefs: TapwingPrefs,
    secureKeyStorage: com.tapwing.keyboard.data.SecureKeyStorage,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit,
    onOpenProfilesSync: () -> Unit = {},
    onOpenLicenses: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var backupStatus by remember { mutableStateOf<String?>(null) }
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
    val consentedList = prefs.consentedCloudProviders
        .mapNotNull { runCatching { AiProviderType.valueOf(it) }.getOrNull() }
        .filter { CloudProviderPolicy.isCloudProvider(it) }

    var escrowPassphrase by remember { mutableStateOf("") }
    var escrowConfigured by remember(secureKeyStorage) {
        mutableStateOf(secureKeyStorage.isBackupEscrowConfigured())
    }
    var escrowStatus by remember { mutableStateOf<String?>(null) }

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
                        title = stringResource(R.string.privacy_open_profiles_sync),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenProfilesSync
                    )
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
                                            !ok && pass.trim().length < 8 -> R.string.backup_escrow_too_short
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
