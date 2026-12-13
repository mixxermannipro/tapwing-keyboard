// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.AiModelCatalog
import com.tapwing.keyboard.ai.CloudAiClient
import com.tapwing.keyboard.ai.CloudAiResult
import com.tapwing.keyboard.ai.CloudProviderPolicy
import com.tapwing.keyboard.clipboard.SENSITIVE_CLIP_EXTRA
import com.tapwing.keyboard.data.AiProviderType
import com.tapwing.keyboard.data.SecureKeyStorage
import com.tapwing.keyboard.data.TapwingPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ApiKeysVaultScreen(
    prefs: TapwingPrefs,
    secureKeyStorage: SecureKeyStorage,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var globalNotice by remember { mutableStateOf<String?>(null) }
    var escrowRestoreTick by remember { mutableStateOf(0) }
    var escrowPassphrase by remember { mutableStateOf("") }
    var pendingTestConsent by remember { mutableStateOf<Pair<AiProviderType, () -> Unit>?>(null) }
    var pendingDeleteAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var pendingEndpointConfirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    pendingEndpointConfirm?.let { (endpointUrl, onConfirmEndpoint) ->
        AlertDialog(
            onDismissRequest = { pendingEndpointConfirm = null },
            title = { Text(stringResource(R.string.apikeys_endpoint_warn_title)) },
            text = { Text(stringResource(R.string.apikeys_endpoint_warn_body, endpointUrl)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingEndpointConfirm = null
                        onConfirmEndpoint()
                    }
                ) {
                    Text(stringResource(R.string.btn_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingEndpointConfirm = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    pendingDeleteAction?.let { (providerLabel, onConfirmDelete) ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAction = null },
            title = { Text(stringResource(R.string.apikeys_delete_dialog_title)) },
            text = { Text(stringResource(R.string.apikeys_delete_dialog_body, providerLabel)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteAction = null
                        onConfirmDelete()
                    }
                ) {
                    Text(stringResource(R.string.cd_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAction = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    pendingTestConsent?.let { (prov, onConfirmed) ->
        CloudProviderPolicy.disclosureFor(prov)?.let { disclosure ->
            CloudConsentDialog(
                disclosure = disclosure,
                onOpenPrivacyUrl = { url -> context.openSettingsLink(url) },
                onConfirm = {
                    pendingTestConsent = null
                    onUpdatePrefs { it.copy(consentedCloudProviders = it.consentedCloudProviders + prov.name) }
                    onConfirmed()
                },
                onDismiss = { pendingTestConsent = null }
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        globalNotice?.let { noticeText ->
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = noticeText,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        item {
            AppleSectionFooter(stringResource(R.string.apikeys_footer))
        }

        if (secureKeyStorage.hasBackupEscrow() && secureKeyStorage.configuredCloudProviders().isEmpty()) {
            item {
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.apikeys_escrow_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.apikeys_escrow_body),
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
                                    val restored = withContext(Dispatchers.IO) {
                                        runCatching { secureKeyStorage.unlockBackupEscrow(pass) }
                                            .getOrDefault(-1)
                                    }
                                    globalNotice = if (restored >= 0) {
                                        escrowRestoreTick++
                                        escrowPassphrase = ""
                                        resources.getString(R.string.apikeys_escrow_ok_fmt, restored)
                                    } else {
                                        resources.getString(R.string.apikeys_escrow_wrong)
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.apikeys_escrow_restore_btn))
                        }
                    }
                }
            }
        }

        SecureKeyStorage.CLOUD_PROVIDERS.forEach { provider ->
            item(key = provider.name) {
                var savedKey by remember(provider, escrowRestoreTick) {
                    mutableStateOf(secureKeyStorage.readKey(provider))
                }
                var keyInput by remember(provider) { mutableStateOf("") }
                var revealKey by remember(provider) { mutableStateOf(false) }
                var testing by remember(provider) { mutableStateOf(false) }
                var testResult by remember(provider) { mutableStateOf<String?>(null) }

                val isFreeProvider = provider in setOf(
                    AiProviderType.GEMINI_API,
                    AiProviderType.GROQ_API,
                    AiProviderType.OPENROUTER_API
                )
                val signupUrl = AiModelCatalog.signupUrl(provider)
                val providerLabel = provider.localizedLabel()

                Column {
                    AppleSectionHeader(
                        text = providerLabel,
                        trailingActionText = if (signupUrl.isNotEmpty()) stringResource(R.string.apikeys_get_key) else null,
                        onTrailingAction = if (signupUrl.isNotEmpty()) {
                            { context.openSettingsLink(signupUrl) }
                        } else null
                    )
                    AppleGroupedSurface {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AiModelReference(provider)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (savedKey.isNotBlank()) {
                                        stringResource(R.string.apikeys_saved)
                                    } else {
                                        stringResource(R.string.apikeys_not_configured)
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (savedKey.isNotBlank()) Color(0xFF34C759)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isFreeProvider) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = "Free Tier",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }

                            Text(
                                text = provider.localizedFreeTierSummary(),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (savedKey.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = if (revealKey) savedKey else secureKeyStorage.maskedPreview(provider),
                                            fontSize = 13.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { revealKey = !revealKey },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (revealKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = stringResource(R.string.apikeys_reveal),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                val clip = ClipData.newPlainText("Tapwing API Key", savedKey).apply {
                                                    description.extras = PersistableBundle().apply {
                                                        putBoolean(SENSITIVE_CLIP_EXTRA, true)
                                                    }
                                                }
                                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                                                globalNotice = resources.getString(R.string.apikeys_copied_notice, providerLabel)
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = stringResource(R.string.edit_copy),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                pendingDeleteAction = providerLabel to {
                                                    secureKeyStorage.deleteKey(provider)
                                                    savedKey = ""
                                                    revealKey = false
                                                    testResult = resources.getString(R.string.apikeys_removed)
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = stringResource(R.string.cd_delete),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (provider == AiProviderType.OPENAI_COMPATIBLE) {
                                var endpointDraft by remember(prefs.aiCustomEndpoint) { mutableStateOf(prefs.aiCustomEndpoint) }
                                var endpointNotice by remember { mutableStateOf<String?>(null) }
                                val endpointValidation = SettingsInputValidator.validateCustomEndpoint(endpointDraft)
                                AppleInlineField(
                                    value = endpointDraft,
                                    onValueChange = {
                                        endpointDraft = it
                                        endpointNotice = null
                                    },
                                    placeholder = "https://api.openai.com/v1/chat/completions"
                                )
                                val currentEndpointNotice = endpointNotice
                                if (endpointValidation is ValidationResult.Error) {
                                    Text(
                                        text = endpointValidation.reason.localizedMessage(),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                } else if (currentEndpointNotice != null) {
                                    Text(
                                        text = currentEndpointNotice,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                val trimmedDraft = endpointDraft.trim()
                                if (trimmedDraft != prefs.aiCustomEndpoint.trim()) {
                                    FilledTonalButton(
                                        onClick = {
                                            if (trimmedDraft.isEmpty()) {
                                                onUpdatePrefs { it.copy(aiCustomEndpoint = "") }
                                                endpointNotice = resources.getString(R.string.settings_saved_short)
                                            } else {
                                                pendingEndpointConfirm = trimmedDraft to {
                                                    onUpdatePrefs { it.copy(aiCustomEndpoint = trimmedDraft) }
                                                    endpointNotice = resources.getString(R.string.apikeys_endpoint_saved)
                                                    testResult = resources.getString(R.string.apikeys_endpoint_saved)
                                                }
                                            }
                                        },
                                        enabled = endpointValidation.isValid,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(stringResource(R.string.apikeys_save_endpoint), fontSize = 13.sp)
                                    }
                                }
                            }

                            AppleInlineField(
                                value = keyInput,
                                onValueChange = { keyInput = it },
                                placeholder = if (savedKey.isNotBlank()) {
                                    stringResource(R.string.apikeys_paste_replace)
                                } else {
                                    stringResource(R.string.apikeys_paste_new)
                                },
                                isPassword = true
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (!SecureKeyStorage.isValidApiKey(keyInput)) {
                                            testResult = resources.getString(R.string.apikeys_invalid)
                                        } else {
                                            secureKeyStorage.saveKey(provider, keyInput)
                                            savedKey = secureKeyStorage.readKey(provider)
                                            keyInput = ""
                                            testResult = resources.getString(R.string.apikeys_saved_vault)
                                        }
                                    },
                                    enabled = keyInput.isNotBlank(),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.btn_save), fontSize = 13.sp)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        val keyToTest = savedKey
                                        if (keyToTest.isBlank()) return@FilledTonalButton
                                        val runConnectionTest = { consentedSet: Set<String> ->
                                            val consent = CloudProviderPolicy.consentOrNull(consentedSet, provider)
                                            if (consent == null) {
                                                testResult = "✗ Cloud consent required"
                                            } else {
                                                testing = true
                                                testResult = null
                                                scope.launch {
                                                    val modelToTest = when (provider) {
                                                        prefs.aiProvider -> prefs.aiModel
                                                        prefs.cleanupProvider -> prefs.cleanupModel
                                                        else -> AiModelCatalog.defaultTextModelFor(provider)
                                                    }.ifBlank { AiModelCatalog.defaultTextModelFor(provider) }
                                                    val res = CloudAiClient.testConnection(
                                                        provider = provider,
                                                        apiKey = keyToTest,
                                                        model = modelToTest,
                                                        customEndpoint = prefs.aiCustomEndpoint,
                                                        locale = prefs.activeLocale,
                                                        consent = consent
                                                    )
                                                    testing = false
                                                    testResult = when (res) {
                                                        is CloudAiResult.Success -> "✓ ${res.providerLabel}: ${res.text}"
                                                        is CloudAiResult.Failure -> "✗ ${res.message}"
                                                    }
                                                }
                                            }
                                        }
                                        if (CloudProviderPolicy.hasConsent(prefs.consentedCloudProviders, provider)) {
                                            runConnectionTest(prefs.consentedCloudProviders)
                                        } else {
                                            pendingTestConsent = provider to {
                                                runConnectionTest(prefs.consentedCloudProviders + provider.name)
                                            }
                                        }
                                    },
                                    enabled = savedKey.isNotBlank() && !testing,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (testing) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text(stringResource(R.string.btn_test), fontSize = 13.sp)
                                    }
                                }
                            }

                            testResult?.let { resultText ->
                                Text(
                                    text = resultText,
                                    fontSize = 12.sp,
                                    color = if (resultText.startsWith("✗")) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
