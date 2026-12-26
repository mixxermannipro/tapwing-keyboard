// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.BuildConfig
import com.tapwing.keyboard.R
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.OpenSourceLicensesCatalog
import com.tapwing.keyboard.ai.OpenSourceNotice
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.data.TypingStats
import com.tapwing.keyboard.data.ZeroPiiDiagnosticReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AboutSettingsScreen(
    onOpenImeSystemSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onRestartOnboarding: () -> Unit = {},
    onOpenPrivacy: () -> Unit,
    onOpenLicenses: () -> Unit
) {
    val context = LocalContext.current
    val prefs by TapwingPreferencesRepository.getInstance(context.applicationContext)
        .prefsFlow
        .collectAsState(initial = TapwingPrefs())
    // Installed model IDs are catalog codes only (file checks on IO); they
    // feed the Zero-PII report below and never include paths or user data.
    var installedModelIds by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(Unit) {
        installedModelIds = withContext(Dispatchers.IO) {
            val manager = LocalModelManager(context.applicationContext)
            LocalModelCatalog.allModels
                .filter { manager.installedModelFile(it.id) != null }
                .map { it.id }
        }
    }
    fun buildDiagnosticReport(): String = ZeroPiiDiagnosticReport.render(
        ZeroPiiDiagnosticReport.collect(context, prefs, installedModelIds)
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Keyboard, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Text("Tapwing", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text(
                    "Version ${BuildConfig.VERSION_NAME} • Free and open-source software (GPL-3.0-or-later)",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
            }
        }

        item {
            Column {
                AppleSectionHeader("Details")
                AppleGroupedSurface {
                    MinimalValueRow(stringResource(R.string.about_package), BuildConfig.APPLICATION_ID)
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(stringResource(R.string.about_processing), stringResource(R.string.about_on_device))
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.about_license),
                        "GPL-3.0-or-later"
                    )
                }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.about_legal_privacy))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.nav_privacy),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenPrivacy
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.nav_licenses),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenLicenses
                    )
                }
            }
        }

        item {
            Column {
                AppleSectionHeader("System")
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.about_enable_system),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenImeSystemSettings
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.about_choose_ime),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onShowImePicker
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.about_restart_onboarding),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onRestartOnboarding
                    )
                }
            }
        }

        item {
            val issueTitle = stringResource(R.string.about_diagnostics_issue_title)
            Column {
                AppleSectionHeader(stringResource(R.string.about_diagnostics_section))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.about_diagnostics_copy),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = {
                            val report = buildDiagnosticReport()
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Tapwing diagnostics", report))
                            Toast.makeText(
                                context,
                                R.string.about_diagnostics_copied,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.about_diagnostics_report),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = {
                            val report = buildDiagnosticReport()
                            val body = "```text\n$report\n```\n"
                            val url = "https://github.com/mixxermannipro/tapwing-keyboard/issues/new" +
                                "?title=" + Uri.encode(issueTitle) +
                                "&body=" + Uri.encode(body)
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (ignored: Exception) {
                                // No browser/activity available — the copy
                                // action above remains as the fallback.
                            }
                        }
                    )
                }
                AppleSectionFooter(stringResource(R.string.about_diagnostics_privacy_note))
            }
        }
    }
}

@Composable
internal fun LicensesScreen() {
    val context = LocalContext.current
    val tapwingNotice = OpenSourceNotice(
        name = stringResource(R.string.license_tapwing_name),
        license = stringResource(R.string.license_tapwing_license),
        copyrightOrAuthor = stringResource(R.string.license_tapwing_copyright),
        url = stringResource(R.string.license_tapwing_url),
        note = stringResource(R.string.license_tapwing_note) + "\n" +
            stringResource(R.string.license_tapwing_trademark_note)
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            LicenseNoticeSection(
                title = stringResource(R.string.license_tapwing_section),
                notices = listOf(tapwingNotice),
                onOpenUrl = { context.openSettingsLink(it) }
            )
        }
        item {
            LicenseNoticeSection(
                title = stringResource(R.string.licenses_bundled_libs),
                notices = OpenSourceLicensesCatalog.libraries,
                onOpenUrl = { context.openSettingsLink(it) }
            )
        }
        item {
            LicenseNoticeSection(
                title = stringResource(R.string.licenses_downloadable_models),
                notices = OpenSourceLicensesCatalog.downloadableModels,
                onOpenUrl = { context.openSettingsLink(it) }
            )
        }
        item {
            LicenseNoticeSection(
                title = stringResource(R.string.licenses_dictionary_packs),
                notices = OpenSourceLicensesCatalog.dictionaryPacks,
                onOpenUrl = { context.openSettingsLink(it) }
            )
        }
    }
}

@Composable
private fun LicenseNoticeSection(
    title: String,
    notices: List<OpenSourceNotice>,
    onOpenUrl: (String) -> Unit
) {
    Column {
        AppleSectionHeader(title)
        AppleGroupedSurface {
            notices.forEachIndexed { idx, notice ->
                if (idx > 0) AppleHairlineDivider(startIndent = 16.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(notice.name, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "${notice.license} · ${notice.copyrightOrAuthor}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (notice.note.isNotBlank()) {
                        Text(
                            text = notice.note,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (notice.url.isNotBlank()) {
                        MinimalActionRow(
                            title = notice.url,
                            textColor = MaterialTheme.colorScheme.primary,
                            onClick = { onOpenUrl(notice.url) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TypingStatsScreen(
    stats: TypingStats,
    onReset: () -> Unit
) {
    var showResetDialog by remember { mutableStateOf(false) }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.stats_reset_dialog_title)) },
            text = { Text(stringResource(R.string.stats_reset_dialog_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onReset()
                    }
                ) {
                    Text(stringResource(R.string.stats_reset), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.stats_section_speed))
                AppleGroupedSurface {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatBadge(stringResource(R.string.stats_speed), if (stats.estimatedWpm > 0) "${stats.estimatedWpm} WPM" else "—")
                        StatBadge(stringResource(R.string.stats_words), stats.wordsTyped.toString())
                        StatBadge(stringResource(R.string.stats_saved), "${stats.charactersSaved}")
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.stats_chars_typed),
                        stats.charactersTyped.toString()
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.stats_suggestions_accepted),
                        stats.suggestionsAccepted.toString()
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.stats_autocorrections),
                        stats.autocorrectionsApplied.toString()
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.stats_swipes),
                        stats.swipesDecoded.toString()
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.stats_voice),
                        stats.voiceDictations.toString()
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalValueRow(
                        stringResource(R.string.stats_snippets),
                        stats.snippetsInserted.toString()
                    )
                }
                AppleSectionFooter(stringResource(R.string.stats_footer))
            }
        }

        item {
            val hasAnyStats = stats.charactersTyped > 0L ||
                stats.wordsTyped > 0L ||
                stats.suggestionsAccepted > 0L ||
                stats.autocorrectionsApplied > 0L ||
                stats.swipesDecoded > 0L ||
                stats.voiceDictations > 0L ||
                stats.snippetsInserted > 0L
            AppleGroupedSurface {
                MinimalActionRow(
                    title = stringResource(R.string.stats_reset),
                    textColor = if (hasAnyStats) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    },
                    onClick = { if (hasAnyStats) showResetDialog = true }
                )
            }
        }
    }
}
