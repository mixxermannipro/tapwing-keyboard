// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.clipboard.ClipboardStore
import com.tapwing.keyboard.clipboard.ScreenshotMonitor
import com.tapwing.keyboard.data.ClipboardRetention
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ocr.ScanTextActivity
import com.tapwing.keyboard.ui.theme.TapwingMotion
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun ClipboardSettingsScreen(
    prefs: TapwingPrefs,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var ocrResultNotice by remember { mutableStateOf<String?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    val photoOcrLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val text = ScreenshotMonitor.extractTextFromImageUri(context, uri)
                if (text.isNotBlank()) {
                    context.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("Tapwing OCR", text))
                    ocrResultNotice = resources.getString(R.string.clip_copied_notice, text.take(64))
                } else {
                    ocrResultNotice = resources.getString(R.string.clip_no_text_found)
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            AppleGroupedSurface {
                MinimalToggleRow(stringResource(R.string.clip_history_toggle), prefs.clipboardEnabled) { v ->
                    onUpdatePrefs { it.copy(clipboardEnabled = v) }
                }
                AppleHairlineDivider(startIndent = 16.dp)
                MinimalToggleRow(
                    title = stringResource(R.string.clip_image_chip_toggle),
                    checked = prefs.screenshotSuggestionChip,
                    enabled = prefs.clipboardEnabled
                ) { v ->
                    onUpdatePrefs { it.copy(screenshotSuggestionChip = v) }
                }
            }
            AppleSectionFooter(stringResource(R.string.clip_strip_footer))
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.clip_retention_header))
                AppleGroupedSurface {
                    val retentionOptions = listOf(
                        DropdownOption(ClipboardRetention.HOUR_1, stringResource(R.string.clip_ret_1h)),
                        DropdownOption(ClipboardRetention.HOURS_24, stringResource(R.string.clip_ret_24h)),
                        DropdownOption(ClipboardRetention.DAYS_7, stringResource(R.string.clip_ret_7d)),
                        DropdownOption(ClipboardRetention.DAYS_30, stringResource(R.string.clip_ret_30d)),
                        DropdownOption(ClipboardRetention.NEVER, stringResource(R.string.clip_ret_never))
                    )
                    MinimalDropdownRow(
                        title = stringResource(R.string.clip_auto_delete),
                        selectedValue = prefs.clipboardRetention,
                        options = retentionOptions,
                        onSelect = { ret -> onUpdatePrefs { it.copy(clipboardRetention = ret) } }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.clip_scan_photo),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        photoOcrLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.clip_open_camera_ocr),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        context.startActivity(Intent(context, ScanTextActivity::class.java))
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.clip_clear_now),
                        textColor = MaterialTheme.colorScheme.error
                    ) {
                        showClearDialog = true
                    }
                    if (ocrResultNotice != null) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        Text(
                            text = ocrResultNotice!!,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
                AppleSectionFooter(stringResource(R.string.clip_picker_footer))
            }
        }

        item {
            AppleGroupedSurface {
                SettingsDisclosure(
                    title = stringResource(R.string.settings_advanced),
                    expanded = advancedExpanded
                ) {
                    advancedExpanded = !advancedExpanded
                }
                AnimatedVisibility(
                    visible = advancedExpanded,
                    enter = expandVertically(TapwingMotion.defaultSpatial()) +
                        fadeIn(TapwingMotion.fastEffects()),
                    exit = shrinkVertically(TapwingMotion.fastSpatial()) +
                        fadeOut(TapwingMotion.fastEffects())
                ) {
                    Column {
                        AppleHairlineDivider(startIndent = 16.dp)
                        var maxItemsSlider by remember(prefs.clipboardMaxItems) {
                            mutableFloatStateOf(prefs.clipboardMaxItems.toFloat())
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.clip_max_clips),
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (prefs.clipboardEnabled) 1f else 0.42f)
                                )
                                Text(
                                    text = "${maxItemsSlider.roundToInt()}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (prefs.clipboardEnabled) 1f else 0.42f),
                                    fontSize = 15.sp
                                )
                            }
                            Slider(
                                value = maxItemsSlider,
                                onValueChange = { maxItemsSlider = it },
                                onValueChangeFinished = {
                                    val next = maxItemsSlider.roundToInt()
                                    if (next != prefs.clipboardMaxItems) {
                                        onUpdatePrefs { it.copy(clipboardMaxItems = next) }
                                    }
                                },
                                enabled = prefs.clipboardEnabled,
                                valueRange = 20f..200f
                            )
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            title = stringResource(R.string.clip_sensitive_masked_toggle),
                            checked = prefs.clipboardSensitiveMaskedChip,
                            enabled = prefs.clipboardEnabled
                        ) { v ->
                            onUpdatePrefs { it.copy(clipboardSensitiveMaskedChip = v) }
                        }
                        if (prefs.clipboardSensitiveMaskedChip) {
                            AppleHairlineDivider(startIndent = 16.dp)
                            MinimalToggleRow(
                                title = stringResource(R.string.clip_autoclear_system_toggle),
                                checked = prefs.clipboardAutoClearSystemSensitive,
                                enabled = prefs.clipboardEnabled
                            ) { v ->
                                onUpdatePrefs { it.copy(clipboardAutoClearSystemSensitive = v) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = {
                Text(stringResource(R.string.clip_clear_dialog_title))
            },
            text = {
                Text(stringResource(R.string.clip_clear_dialog_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        ClipboardStore.clearPersistedHistory(context)
                        runCatching {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                cm?.clearPrimaryClip()
                            } else {
                                cm?.setPrimaryClip(ClipData.newPlainText("", ""))
                            }
                        }
                        ocrResultNotice = resources.getString(R.string.clip_cleared_notice)
                    }
                ) {
                    Text(
                        stringResource(R.string.clipboard_clear),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}
