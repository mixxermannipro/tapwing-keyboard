// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.settings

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.DarkModePreference
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.CustomBackgroundStore
import com.tapwing.keyboard.ui.theme.TapwingMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun AppearanceScreen(
    prefs: TapwingPrefs,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val bgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val path = withContext(Dispatchers.IO) {
                    CustomBackgroundStore.saveBackgroundFromUri(context, uri)
                }
                if (!path.isNullOrBlank()) {
                    onUpdatePrefs { it.copy(customBackgroundImagePath = path) }
                }
            }
        }
    }
    val activePreset = AppearancePreset.fromPrefs(prefs)
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    val presetTiles = listOf(
        AppearancePreset.PIXELBOARD to Triple(Color(0xFF18191E), Color(0xFF292C33), Color(0xFF353B4B)),
        AppearancePreset.MATERIAL_YOU to Triple(scheme.surfaceContainerLowest, scheme.surfaceContainerHigh, scheme.primary),
        AppearancePreset.COBALT to Triple(Color(0xFF11151C), Color(0xFF232934), Color(0xFF8AB4F8)),
        AppearancePreset.LAVENDER to Triple(Color(0xFF1E1A26), Color(0xFF302A3C), Color(0xFFD0BCFF)),
        AppearancePreset.AMOLED_DARK to Triple(Color(0xFF000000), Color(0xFF18181D), Color(0xFFD0BCFF)),
        AppearancePreset.LIQUID_GLASS to Triple(Color(0xFF151822), Color(0xFF323644), Color(0xFF0A84FF)),
        AppearancePreset.HIGH_CONTRAST to Triple(Color(0xFF000000), Color(0xFF171717), Color(0xFF4DA3FF))
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.appearance_colors))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    presetTiles.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { (preset, palette) ->
                                ExpressiveThemeTile(
                                    title = stringResource(preset.labelRes()),
                                    boardColor = palette.first,
                                    keyColor = palette.second,
                                    accentColor = palette.third,
                                    selected = activePreset == preset,
                                    onClick = { onUpdatePrefs { preset.applyTo(it) } },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        if (activePreset.supportsDarkModeSwitch) {
            item {
                Column {
                    AppleSectionHeader(stringResource(R.string.appearance_header))
                    val darkOptions = listOf(
                        DarkModePreference.DARK to stringResource(R.string.appearance_dark_dark),
                        DarkModePreference.SYSTEM to stringResource(R.string.appearance_dark_system),
                        DarkModePreference.LIGHT to stringResource(R.string.appearance_dark_light)
                    )
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        darkOptions.forEachIndexed { index, (mode, label) ->
                            val isSelected = prefs.darkMode == mode
                            SegmentedButton(
                                selected = isSelected,
                                onClick = { onUpdatePrefs { it.copy(darkMode = mode) } },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = darkOptions.size),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                icon = {}
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Column {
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
                            MinimalToggleRow(
                                title = stringResource(R.string.appearance_pill_keys),
                                checked = prefs.roundedExpressiveKeys
                            ) { v -> onUpdatePrefs { it.copy(roundedExpressiveKeys = v) } }
                            if (activePreset.supportsKeyBordersToggle) {
                                AppleHairlineDivider(startIndent = 16.dp)
                                MinimalToggleRow(
                                    title = stringResource(R.string.appearance_key_borders),
                                    checked = prefs.showKeyBorders
                                ) { v -> onUpdatePrefs { it.copy(showKeyBorders = v) } }
                            }
                            AppleHairlineDivider(startIndent = 16.dp)
                            MinimalToggleRow(
                                title = stringResource(R.string.appearance_large_labels),
                                checked = prefs.largeKeyLabels
                            ) { v -> onUpdatePrefs { it.copy(largeKeyLabels = v) } }
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.appearance_footer))
            }
        }

        // Custom Background Photo Theme (zero storage permissions via PickVisualMedia)
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.appearance_custom_bg_header))
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.appearance_custom_bg_pick),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        bgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    if (prefs.customBackgroundImagePath.isNotBlank()) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        var dimSlider by remember(prefs.customBackgroundDimPercent) {
                            mutableFloatStateOf(prefs.customBackgroundDimPercent.toFloat())
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.appearance_custom_bg_dim), fontSize = 15.sp)
                                Text(
                                    text = "${dimSlider.roundToInt()}%",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 14.sp
                                )
                            }
                            Slider(
                                value = dimSlider,
                                onValueChange = { dimSlider = it },
                                onValueChangeFinished = {
                                    val next = dimSlider.roundToInt().coerceIn(30, 85)
                                    onUpdatePrefs { it.copy(customBackgroundDimPercent = next) }
                                },
                                valueRange = 30f..85f
                            )
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = stringResource(R.string.appearance_custom_bg_clear),
                            textColor = MaterialTheme.colorScheme.error
                        ) {
                            val oldPath = prefs.customBackgroundImagePath
                            onUpdatePrefs { it.copy(customBackgroundImagePath = "") }
                            CustomBackgroundStore.clearBackground(oldPath)
                        }
                    }
                }
                AppleSectionFooter(stringResource(R.string.appearance_custom_bg_footer))
            }
        }
    }
}
