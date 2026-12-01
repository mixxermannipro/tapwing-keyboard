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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.SettingsBackupCodec
import com.tapwing.keyboard.data.TapwingPrefs

private const val ONLINE_PRIVACY_URL = "https://github.com/mixxermannipro/tapwing-keyboard/blob/main/PRIVACY.md"

@Composable
internal fun PrivacySettingsScreen(
    prefs: TapwingPrefs,
    de: Boolean,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit,
    onOpenLicenses: () -> Unit
) {
    val context = LocalContext.current
    var backupStatus by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(SettingsBackupCodec.exportToJson(prefs).toByteArray(Charsets.UTF_8))
                }
                true
            }.getOrDefault(false)
            backupStatus = if (ok) {
                if (de) "Einstellungen ohne API-Schlüssel exportiert." else "Settings exported (API keys excluded)."
            } else {
                if (de) "Export fehlgeschlagen." else "Export failed."
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val restored = runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                if (!raw.isNullOrBlank()) SettingsBackupCodec.importFromJson(raw, prefs) else null
            }.getOrNull()
            if (restored != null) {
                onUpdatePrefs { restored }
                backupStatus = if (de) "Einstellungen erfolgreich wiederhergestellt." else "Settings restored successfully."
            } else {
                backupStatus = if (de) "Ungültige Backup-Datei." else "Invalid backup file."
            }
        }
    }
    val consentedList = prefs.consentedCloudProviders
        .mapNotNull { runCatching { AiProviderType.valueOf(it) }.getOrNull() }
        .filter { CloudProviderPolicy.isCloudProvider(it) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column {
                AppleSectionHeader(if (de) "Schutz & Lernmodus" else "Protection & Learning")
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = if (de) "Inkognito-Modus (kein Lernen, keine Zwischenablage)" else "Incognito mode (no learning, no clipboard)",
                        checked = prefs.incognitoMode
                    ) { v -> onUpdatePrefs { it.copy(incognitoMode = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = if (de) "Wortvorschläge lokal lernen" else "Learn word suggestions locally",
                        checked = prefs.learningEnabled
                    ) { v -> onUpdatePrefs { it.copy(learningEnabled = v) } }
                }
                AppleSectionFooter(
                    if (de) {
                        "Passwort-, Kreditkarten-, OTP-/TAN- und Als-Privat-markierte Felder (No Personalized Learning) werden automatisch ignoriert. Persönliche Profildaten, Zwischenablage und adaptive Wörterbücher liegen ausschließlich im benutzer-entsperrten Gerätespeicher (CE-Storage); API-Schlüssel werden zusätzlich über den Android Keystore verschlüsselt."
                    } else {
                        "Password, credit card, OTP/PIN, and No-Personalized-Learning fields are always ignored. Personal profile data, clipboard history, adaptive dictionaries, and API keys are stored only in user-unlocked Credential-Encrypted (CE) storage."
                    }
                )
            }
        }

        item {
            Column {
                AppleSectionHeader(if (de) "Einstellungen sichern & übertragen" else "Backup & Restore Settings")
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = if (de) "Einstellungen als JSON exportieren" else "Export settings as JSON",
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        exportLauncher.launch("tapwing-settings-backup.json")
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = if (de) "Einstellungen aus JSON importieren" else "Import settings from JSON",
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                }
                AppleSectionFooter(
                    backupStatus ?: if (de) {
                        "Sichert Layout-, Design-, Schnellleisten- und Tipp-Einstellungen lokal als JSON. API-Schlüssel und Profildaten werden niemals exportiert."
                    } else {
                        "Backs up layout, theme, quick bar, and typing preferences locally as JSON. API keys and personal profile data are never exported."
                    }
                )
            }
        }

        item {
            Column {
                AppleSectionHeader(if (de) "Cloud-KI Einwilligungen" else "Cloud AI Consents")
                if (consentedList.isEmpty()) {
                    AppleGroupedSurface {
                        MinimalValueRow(
                            title = if (de) "Aktive Cloud-Freigaben" else "Active cloud permissions",
                            value = if (de) "Keine (100 % Offline)" else "None (100% offline)"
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
                                        text = if (de) "Cloud-Übertragung bei aktivem Abruf erlaubt" else "Cloud transmission consented on explicit use",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = {
                                    onUpdatePrefs { current ->
                                        current.copy(consentedCloudProviders = current.consentedCloudProviders - provider.name)
                                    }
                                }) {
                                    Text(if (de) "Widerrufen" else "Revoke", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = if (de) "Alle Cloud-Einwilligungen widerrufen" else "Revoke all cloud consents",
                            textColor = MaterialTheme.colorScheme.error
                        ) {
                            onUpdatePrefs { it.copy(consentedCloudProviders = emptySet()) }
                        }
                    }
                }
                AppleSectionFooter(
                    if (de) {
                        "Cloud-Diktat und Cloud-Schreibhilfe bleiben gesperrt, bis du dem jeweiligen Anbieter ausdrücklich zustimmst. Ein Widerruf wirkt sofort."
                    } else {
                        "Cloud dictation and Cloud writing tools stay blocked until you explicitly consent per provider. Revocation takes effect immediately."
                    }
                )
            }
        }

        item {
            Column {
                AppleSectionHeader(if (de) "Dokumentation" else "Documentation")
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = if (de) "Datenschutzerklärung online öffnen" else "Open Privacy Policy online",
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        context.openSettingsLink(ONLINE_PRIVACY_URL)
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = if (de) "Open-Source- & Modell-Lizenzen anzeigen" else "View Open-Source & Model Licenses",
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenLicenses
                    )
                }
            }
        }
    }
}
