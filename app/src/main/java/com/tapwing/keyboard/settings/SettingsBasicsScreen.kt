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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.tapwing.keyboard.emoji.CustomStickerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.KeyboardHeightMode
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.SplitKeyboardMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.TapwingMotion
import kotlin.math.roundToInt

@Composable
internal fun PreferencesScreen(
    prefs: TapwingPrefs,
    onOpenQuickBar: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Gboard Preferences → Layout section
        item {
            Column {
                AppleSectionHeader(text = stringResource(R.string.basics_layout))
                val heightOptions = listOf(
                    KeyboardHeightMode.COMPACT to stringResource(R.string.basics_height_compact),
                    KeyboardHeightMode.NORMAL to stringResource(R.string.basics_height_normal),
                    KeyboardHeightMode.TALL to stringResource(R.string.basics_height_tall)
                )
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    heightOptions.forEachIndexed { index, (mode, label) ->
                        val selected = prefs.keyboardHeight == mode
                        SegmentedButton(
                            selected = selected,
                            onClick = {
                                onUpdatePrefs {
                                    it.copy(
                                        keyboardHeight = mode,
                                        keyboardScalePercent = mode.defaultScalePercent
                                    )
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = heightOptions.size),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            icon = {}
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.lang_number_row),
                        checked = prefs.showNumberRow
                    ) { v -> onUpdatePrefs { it.copy(showNumberRow = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.basics_show_bottom_bar),
                        checked = prefs.showBottomNavBar
                    ) { v -> onUpdatePrefs { it.copy(showBottomNavBar = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.basics_always_newline),
                        checked = prefs.enterKeyAlwaysNewline
                    ) { v -> onUpdatePrefs { it.copy(enterKeyAlwaysNewline = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalNavRow(
                        icon = Icons.Rounded.DashboardCustomize,
                        badgeColor = MaterialTheme.colorScheme.primary,
                        title = stringResource(R.string.basics_customize_quickbar),
                        value = "${prefs.quickBarActions.size}",
                        onClick = onOpenQuickBar
                    )
                }
                AppleSectionFooter(stringResource(R.string.basics_bottom_bar_footer))
                AppleSectionFooter(stringResource(R.string.basics_enter_footer))
            }
        }

        // Gboard Preferences → Key press section
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.basics_keypress_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.basics_haptic),
                        checked = prefs.hapticFeedback
                    ) { v -> onUpdatePrefs { it.copy(hapticFeedback = v) } }
                    if (prefs.hapticFeedback) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        var intensitySlider by remember(prefs.hapticIntensityPercent) {
                            mutableFloatStateOf(prefs.hapticIntensityPercent.toFloat())
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.basics_haptic_intensity), fontSize = 15.sp)
                                Text("${intensitySlider.roundToInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            }
                            Slider(
                                value = intensitySlider,
                                onValueChange = { intensitySlider = it.coerceIn(10f, 100f) },
                                onValueChangeFinished = {
                                    val next = intensitySlider.roundToInt().coerceIn(10, 100)
                                    if (next != prefs.hapticIntensityPercent) {
                                        onUpdatePrefs { it.copy(hapticIntensityPercent = next) }
                                    }
                                },
                                valueRange = 10f..100f
                            )
                        }
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.basics_sound),
                        checked = prefs.soundOnKeypress
                    ) { v -> onUpdatePrefs { it.copy(soundOnKeypress = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.basics_popup),
                        checked = prefs.showKeyPopupPreview
                    ) { v -> onUpdatePrefs { it.copy(showKeyPopupPreview = v) } }
                }
            }
        }

        // Ergonomics: One-handed & Split keyboard dropdowns
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.basics_ergonomics_header))
                AppleGroupedSurface {
                    val oneHandedOptions = OneHandedMode.entries.map { mode ->
                        val label = when (mode) {
                            OneHandedMode.OFF -> stringResource(R.string.basics_off)
                            OneHandedMode.RIGHT -> stringResource(R.string.basics_right_handed)
                            OneHandedMode.LEFT -> stringResource(R.string.basics_left_handed)
                        }
                        DropdownOption(mode, label)
                    }
                    MinimalDropdownRow(
                        title = stringResource(R.string.basics_one_handed),
                        selectedValue = prefs.oneHandedMode,
                        options = oneHandedOptions,
                        onSelect = { mode -> onUpdatePrefs { it.copy(oneHandedMode = mode) } }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    val splitOptions = SplitKeyboardMode.entries.map { mode ->
                        val (label, sub) = when (mode) {
                            SplitKeyboardMode.OFF -> stringResource(R.string.basics_off) to null
                            SplitKeyboardMode.AUTO -> stringResource(R.string.basics_split_auto) to
                                stringResource(R.string.basics_split_tablet)
                            SplitKeyboardMode.ALWAYS -> stringResource(R.string.basics_split_always) to null
                        }
                        DropdownOption(mode, label, sub)
                    }
                    MinimalDropdownRow(
                        title = stringResource(R.string.basics_split_keyboard),
                        selectedValue = prefs.splitKeyboardMode,
                        options = splitOptions,
                        onSelect = { mode -> onUpdatePrefs { it.copy(splitKeyboardMode = mode) } }
                    )
                }
                AppleSectionFooter(stringResource(R.string.basics_split_footer))
            }
        }

        // Hidden fine-tuning sliders (Advanced)
        item {
            AppleGroupedSurface {
                SettingsDisclosure(
                    title = stringResource(R.string.settings_advanced_finetuning),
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
                        var scaleSlider by remember(prefs.keyboardScalePercent) {
                            mutableFloatStateOf(prefs.keyboardScalePercent.toFloat())
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.basics_keyboard_height), fontSize = 15.sp)
                                Text("${scaleSlider.roundToInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            }
                            Slider(
                                value = scaleSlider,
                                onValueChange = { scaleSlider = it },
                                onValueChangeFinished = {
                                    val next = scaleSlider.roundToInt()
                                    if (next != prefs.keyboardScalePercent) {
                                        onUpdatePrefs {
                                            it.copy(
                                                keyboardHeight = KeyboardHeightMode.NORMAL,
                                                keyboardScalePercent = next
                                            )
                                        }
                                    }
                                },
                                valueRange = 75f..135f
                            )
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        var liftSlider by remember(prefs.keyboardBottomLiftDp) {
                            mutableFloatStateOf(prefs.keyboardBottomLiftDp.toFloat())
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.basics_bottom_offset), fontSize = 15.sp)
                                Text("${liftSlider.roundToInt()} dp", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            }
                            Slider(
                                value = liftSlider,
                                onValueChange = { liftSlider = it },
                                onValueChangeFinished = {
                                    val next = liftSlider.roundToInt()
                                    if (next != prefs.keyboardBottomLiftDp) {
                                        onUpdatePrefs { it.copy(keyboardBottomLiftDp = next) }
                                    }
                                },
                                valueRange = 0f..48f
                            )
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        var longPressSlider by remember(prefs.longPressDelayMs) {
                            mutableFloatStateOf(prefs.longPressDelayMs.toFloat())
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(R.string.basics_longpress_delay), fontSize = 15.sp)
                                Text("${longPressSlider.roundToInt()} ms", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                            }
                            Slider(
                                value = longPressSlider,
                                onValueChange = { longPressSlider = it },
                                onValueChangeFinished = {
                                    val next = longPressSlider.roundToInt()
                                    if (next != prefs.longPressDelayMs) {
                                        onUpdatePrefs { it.copy(longPressDelayMs = next) }
                                    }
                                },
                                valueRange = 150f..500f
                            )
                        }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalActionRow(
                            title = stringResource(R.string.basics_reset),
                            textColor = MaterialTheme.colorScheme.primary
                        ) {
                            onUpdatePrefs {
                                it.copy(
                                    keyboardHeight = KeyboardHeightMode.NORMAL,
                                    keyboardScalePercent = 100,
                                    keyboardBottomLiftDp = 0,
                                    longPressDelayMs = 280
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable
internal fun LanguagesScreen(
    prefs: TapwingPrefs,
    onOpenImeSystemSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    var showAllLanguages by rememberSaveable { mutableStateOf(false) }
    var showMoreOptions by rememberSaveable { mutableStateOf(false) }
    val primaryLocales = remember(prefs.enabledLocales) {
        KeyboardLocales.allTypingLocales.filter { it.code in prefs.enabledLocales || it.code == "de" || it.code == "en" }
    }
    val secondaryLocales = remember(prefs.enabledLocales) {
        KeyboardLocales.allTypingLocales.filterNot { it.code in prefs.enabledLocales || it.code == "de" || it.code == "en" }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.lang_active_header))
                AppleGroupedSurface {
                    val activeCandidates = KeyboardLocales.allTypingLocales.filter { it.code in prefs.enabledLocales }
                        .ifEmpty { listOf(KeyboardLocales.allTypingLocales.first()) }
                    MinimalDropdownRow(
                        title = stringResource(R.string.lang_active_keyboard),
                        selectedValue = prefs.activeLocale,
                        options = activeCandidates.map { spec ->
                            DropdownOption(
                                value = spec.code,
                                label = spec.nativeLabel,
                                subtitle = spec.layoutLabel
                            )
                        },
                        onSelect = { code -> onUpdatePrefs { it.copy(activeLocale = code) } }
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    val appUiOptions = KeyboardLocales.appUiLanguages.map { lang ->
                        val label = if (lang.code == "system") {
                            stringResource(R.string.lang_system_fmt, KeyboardLocales.systemLanguageDisplayName())
                        } else {
                            lang.nativeLabel
                        }
                        DropdownOption(lang.code, label)
                    }
                    MinimalDropdownRow(
                        title = stringResource(R.string.lang_app_ui),
                        selectedValue = prefs.appUiLocale,
                        options = appUiOptions,
                        onSelect = { code -> onUpdatePrefs { it.copy(appUiLocale = code) } }
                    )
                }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.lang_enabled_header))
                AppleGroupedSurface {
                    val visibleLocales = if (showAllLanguages) {
                        primaryLocales + secondaryLocales
                    } else {
                        primaryLocales
                    }
                    visibleLocales.forEachIndexed { idx, spec ->
                        val enabled = spec.code in prefs.enabledLocales
                        MinimalToggleRow(
                            title = "${spec.nativeLabel} · ${spec.layoutLabel}",
                            checked = enabled
                        ) { checked ->
                            onUpdatePrefs { current ->
                                val next = if (checked) {
                                    (current.enabledLocales + spec.code).distinct()
                                } else {
                                    val filtered = current.enabledLocales.filterNot { it == spec.code }
                                    if (filtered.isEmpty()) current.enabledLocales else filtered
                                }
                                val nextActive = if (current.activeLocale in next) current.activeLocale else next.first()
                                current.copy(enabledLocales = next, activeLocale = nextActive)
                            }
                        }
                        if (idx < visibleLocales.lastIndex || secondaryLocales.isNotEmpty()) {
                            AppleHairlineDivider(startIndent = 16.dp)
                        }
                    }
                    if (secondaryLocales.isNotEmpty()) {
                        MinimalActionRow(
                            title = if (showAllLanguages) {
                                stringResource(R.string.settings_collapse)
                            } else {
                                stringResource(R.string.lang_more_languages, secondaryLocales.size)
                            },
                            textColor = MaterialTheme.colorScheme.primary,
                            onClick = { showAllLanguages = !showAllLanguages }
                        )
                    }
                }
                AppleSectionFooter(stringResource(R.string.lang_enabled_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.lang_layout_header))
                AppleGroupedSurface {
                    MinimalToggleRow(
                        title = stringResource(R.string.lang_multilingual_predictions),
                        checked = prefs.multilingualPredictions
                    ) { v -> onUpdatePrefs { it.copy(multilingualPredictions = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalToggleRow(
                        title = stringResource(R.string.lang_direct_umlauts),
                        checked = prefs.showGermanUmlautKeys
                    ) { v -> onUpdatePrefs { it.copy(showGermanUmlautKeys = v) } }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = if (showMoreOptions) {
                            stringResource(R.string.settings_collapse)
                        } else {
                            stringResource(R.string.lang_more_options)
                        },
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = { showMoreOptions = !showMoreOptions }
                    )
                    if (showMoreOptions) {
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            title = stringResource(R.string.lang_bavarian_typing),
                            checked = prefs.bavarianTypingEnabled
                        ) { v -> onUpdatePrefs { it.copy(bavarianTypingEnabled = v) } }
                        AppleHairlineDivider(startIndent = 16.dp)
                        MinimalToggleRow(
                            title = stringResource(R.string.lang_spacebar_label),
                            checked = prefs.showSpacebarLanguageLabel
                        ) { v -> onUpdatePrefs { it.copy(showSpacebarLanguageLabel = v) } }
                    }
                }
                AppleSectionFooter(stringResource(R.string.lang_multilingual_footer))
            }
        }

        item {
            Column {
                AppleSectionHeader("System")
                AppleGroupedSurface {
                    MinimalActionRow(
                        title = stringResource(R.string.lang_android_settings),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenImeSystemSettings
                    )
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.lang_choose_ime),
                        textColor = MaterialTheme.colorScheme.primary,
                        onClick = onShowImePicker
                    )
                }
            }
        }
    }
}
@Composable
internal fun EmojiSettingsScreen(
    prefs: TapwingPrefs,
    onUpdatePrefs: ((TapwingPrefs) -> TapwingPrefs) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stickerTagInput by remember { mutableStateOf("") }
    var stickerRevision by remember { mutableIntStateOf(0) }
    val customStickers = remember(stickerRevision) { CustomStickerStore.listCustomStickers(context) }
    val stickerPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val tagsSnapshot = stickerTagInput
            scope.launch {
                val imported = withContext(Dispatchers.IO) {
                    CustomStickerStore.importSticker(context, uri, tagsSnapshot)
                }
                if (imported != null) {
                    stickerTagInput = ""
                    stickerRevision++
                }
            }
        }
    }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            AppleGroupedSurface {
                MinimalToggleRow(
                    title = stringResource(R.string.emoji_suggestions_toggle),
                    checked = prefs.candidateEmojiSuggestions
                ) { v -> onUpdatePrefs { it.copy(candidateEmojiSuggestions = v) } }
            }
        }

        item {
            Column {
                AppleSectionHeader(stringResource(R.string.emoji_size_header))
                val sizePresets = listOf(
                    22 to stringResource(R.string.basics_height_compact),
                    26 to stringResource(R.string.basics_height_normal),
                    32 to stringResource(R.string.basics_height_tall)
                )
                val activePresetSp = when {
                    prefs.emojiScale <= 23 -> 22
                    prefs.emojiScale >= 30 -> 32
                    else -> 26
                }
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    sizePresets.forEachIndexed { index, (sizeSp, label) ->
                        val selected = activePresetSp == sizeSp
                        SegmentedButton(
                            selected = selected,
                            onClick = { onUpdatePrefs { it.copy(emojiScale = sizeSp) } },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = sizePresets.size),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            icon = {}
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item {
            AppleGroupedSurface {
                SettingsDisclosure(
                    title = stringResource(R.string.settings_advanced_finetuning),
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
                    var emojiScaleSlider by remember(prefs.emojiScale) {
                        mutableFloatStateOf(prefs.emojiScale.toFloat())
                    }
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.emoji_size_label), fontSize = 15.sp)
                            Text("${emojiScaleSlider.roundToInt()} sp", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                        }
                        Text(
                            text = "😀  🔥  ✨  🙏  🚀",
                            fontSize = emojiScaleSlider.roundToInt().sp,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                        Slider(
                            value = emojiScaleSlider,
                            onValueChange = { emojiScaleSlider = it },
                            onValueChangeFinished = {
                                val next = emojiScaleSlider.roundToInt()
                                if (next != prefs.emojiScale) {
                                    onUpdatePrefs { it.copy(emojiScale = next) }
                                }
                            },
                            valueRange = 20f..34f
                        )
                    }
                }
            }
        }
        item {
            Column {
                AppleSectionHeader(stringResource(R.string.sticker_custom_header))
                AppleGroupedSurface {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppleInlineField(
                            value = stickerTagInput,
                            onValueChange = { stickerTagInput = it },
                            placeholder = stringResource(R.string.sticker_custom_tag_hint)
                        )
                    }
                    AppleHairlineDivider(startIndent = 16.dp)
                    MinimalActionRow(
                        title = stringResource(R.string.sticker_custom_add_btn),
                        textColor = MaterialTheme.colorScheme.primary
                    ) {
                        stickerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    customStickers.forEach { stk ->
                        AppleHairlineDivider(startIndent = 16.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${stk.titleDe} (${stk.keywords.joinToString(", ")})",
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = {
                                    CustomStickerStore.deleteCustomSticker(context, stk.id)
                                    stickerRevision++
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
                AppleSectionFooter(stringResource(R.string.sticker_custom_footer))
            }
        }
    }
}
