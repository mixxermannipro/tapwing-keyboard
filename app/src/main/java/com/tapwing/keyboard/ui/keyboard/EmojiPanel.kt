// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected as semSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.emoji.EmojiCatalog
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val MAX_EMOJI_QUERY_LENGTH = 64
private val trailingEmojiSearchWord = Regex("""\s*\S+\s*$""")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EmojiPanel(
    prefs: TapwingPrefs,
    recentEmojis: List<String> = emptyList(),
    panelHeight: Dp = 270.dp,
    onBack: () -> Unit,
    onInsertEmoji: (String) -> Unit,
    onBackspace: () -> Unit,
    onSwitchLanguage: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val allCategories = remember(recentEmojis) {
        if (recentEmojis.isNotEmpty()) {
            listOf(
                com.tapwing.keyboard.emoji.EmojiCategory(
                    id = "recent",
                    icon = "🕒",
                    titleDe = "Zuletzt",
                    titleEn = "Recent",
                    emojis = recentEmojis.distinct().map { it to "" }
                )
            ) + EmojiCatalog.categories
        } else {
            EmojiCatalog.categories
        }
    }
    var selectedCategoryId by remember {
        mutableStateOf(if (recentEmojis.isNotEmpty()) "recent" else EmojiCatalog.categories.first().id)
    }
    var searchField by remember { mutableStateOf(TextFieldValue("")) }
    val searchQuery = searchField.text
    var searchKeyboardOpen by remember { mutableStateOf(false) }
    var searchPage by remember { mutableStateOf(KeyboardLayoutPage.LETTERS) }
    var searchShift by remember { mutableStateOf(ShiftState.OFF) }
    val lastShiftTapMsHolder = remember { longArrayOf(0L) }
    var skinTonePickerTarget by remember { mutableStateOf<List<String>?>(null) }

    fun setSearchText(text: String) {
        val clipped = text.take(MAX_EMOJI_QUERY_LENGTH)
        searchField = TextFieldValue(clipped, TextRange(clipped.length))
        skinTonePickerTarget = null
    }

    fun replaceSearchSelection(text: String, start: Int = searchField.selection.min) {
        val safeStart = start.coerceIn(0, searchField.text.length)
        val safeEnd = searchField.selection.max.coerceIn(safeStart, searchField.text.length)
        val result = searchField.text.replaceRange(safeStart, safeEnd, text)
        if (result.length <= MAX_EMOJI_QUERY_LENGTH) {
            searchField = TextFieldValue(result, TextRange(safeStart + text.length))
            skinTonePickerTarget = null
        }
    }

    fun searchBackspace() {
        val cursor = searchField.selection.min.coerceIn(0, searchField.text.length)
        val from = if (searchField.selection.collapsed && cursor > 0) {
            runCatching { searchField.text.offsetByCodePoints(cursor, -1) }.getOrDefault(cursor - 1)
        } else cursor
        replaceSearchSelection("", from)
    }

    val activeCategory = remember(selectedCategoryId, allCategories) {
        allCategories.firstOrNull { it.id == selectedCategoryId } ?: allCategories.first()
    }
    val displayedEmojis = remember(searchQuery, activeCategory) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            activeCategory.emojis.map { it.first }.distinct()
        } else {
            EmojiCatalog.search(q)
        }
    }
    val quickTags = listOf(
        Triple("❤️", stringResource(R.string.emoji_tag_love), "love"),
        Triple("😂", stringResource(R.string.emoji_tag_happy), "happy"),
        Triple("👍", stringResource(R.string.emoji_tag_ok), "ok"),
        Triple("🎉", stringResource(R.string.emoji_tag_party), "party"),
        Triple("🔥", stringResource(R.string.emoji_tag_fire), "fire"),
        Triple("🙏", stringResource(R.string.emoji_tag_thanks), "thanks"),
        Triple("☕", stringResource(R.string.emoji_tag_coffee), "coffee"),
        Triple("✈️", stringResource(R.string.emoji_tag_travel), "travel")
    )
    val currentOnBackspace by rememberUpdatedState(onBackspace)
    val currentHaptic by rememberUpdatedState(prefs.hapticFeedback)

    val containerModifier = if (searchKeyboardOpen) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().height(panelHeight)
    }

    Column(
        modifier = containerModifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.cd_back), tint = kbColors.keyText)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                allCategories.forEach { cat ->
                    val selected = searchQuery.isBlank() && cat.id == activeCategory.id
                    val tabTitle = stringResource(
                        when (cat.id) {
                            "recent" -> R.string.emoji_cat_recent
                            "smileys" -> R.string.emoji_cat_smileys
                            "people" -> R.string.emoji_cat_people
                            "animals" -> R.string.emoji_cat_animals
                            "food" -> R.string.emoji_cat_food
                            "travel" -> R.string.emoji_cat_travel
                            "activities" -> R.string.emoji_cat_activities
                            "objects" -> R.string.emoji_cat_objects
                            "symbols" -> R.string.emoji_cat_symbols
                            "flags" -> R.string.emoji_cat_flags
                            else -> R.string.emoji_cat_smileys
                        }
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) kbColors.actionSurface.copy(alpha = 0.30f) else kbColors.boardBackground,
                        border = if (selected) BorderStroke(1.dp, kbColors.actionSurface.copy(alpha = 0.65f)) else null,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {
                                role = Role.Tab
                                contentDescription = tabTitle
                                semSelected = selected
                            }
                            .clickable(onClickLabel = tabTitle) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                setSearchText("")
                                searchKeyboardOpen = false
                                selectedCategoryId = cat.id
                            }
                    ) {
                        Text(
                            text = cat.icon,
                            fontSize = 18.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
            val backspaceCd = stringResource(R.string.cd_backspace)
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = backspaceCd
                        onClick(label = backspaceCd) {
                            if (currentHaptic) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            currentOnBackspace()
                            true
                        }
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pid = down.id
                            if (currentHaptic) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            currentOnBackspace()
                            val repeatJob = scope.launch {
                                delay(320L)
                                while (true) {
                                    currentOnBackspace()
                                    if (currentHaptic) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    delay(55L)
                                }
                            }
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pid } ?: break
                                    if (!change.pressed) break
                                }
                            } finally {
                                repeatJob.cancel()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = stringResource(R.string.cd_backspace), tint = kbColors.keyText, modifier = Modifier.size(20.dp))
            }
        }

        // Compact live emoji search field + quick filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = kbColors.cardSurface,
                border = if (searchKeyboardOpen || searchQuery.isNotBlank()) BorderStroke(1.dp, kbColors.actionSurface) else null,
                modifier = Modifier
                    .weight(if (searchKeyboardOpen) 1f else 0.45f)
                    .height(32.dp)
                    .clickable {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        searchKeyboardOpen = true
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = if (searchKeyboardOpen) kbColors.actionSurface else kbColors.keyHintText,
                        modifier = Modifier.size(14.dp)
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.emoji_search_placeholder),
                                color = kbColors.keyHintText,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                        BasicTextField(
                            value = searchField,
                            onValueChange = { next ->
                                if (next.text.length <= MAX_EMOJI_QUERY_LENGTH) {
                                    searchField = next
                                    skinTonePickerTarget = null
                                }
                                searchKeyboardOpen = true
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
                            textStyle = TextStyle(color = kbColors.keyText, fontSize = 12.sp),
                            cursorBrush = SolidColor(kbColors.actionSurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { searchKeyboardOpen = true }
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .clickable { setSearchText("") },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_close),
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    if (searchKeyboardOpen) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable { searchKeyboardOpen = false },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardHide,
                                contentDescription = stringResource(R.string.cd_hide_keyboard),
                                tint = kbColors.actionSurface,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
            if (!searchKeyboardOpen) {
                Row(
                    modifier = Modifier
                        .weight(0.55f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    quickTags.forEach { (icon, label, keyword) ->
                        val isSelected = searchQuery.equals(keyword, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) kbColors.actionSurface.copy(alpha = 0.30f) else kbColors.cardSurface,
                            border = if (isSelected) BorderStroke(1.dp, kbColors.actionSurface) else null,
                            modifier = Modifier.clickable {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                setSearchText(if (isSelected) "" else keyword)
                            }
                        ) {
                            Text(
                                text = "$icon $label",
                                color = kbColors.keyText,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Inline skin-tone selector popup bar when user long-presses a skin-toneable emoji
        val activeTones = skinTonePickerTarget
        if (activeTones != null && activeTones.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = kbColors.cardAltSurface,
                border = BorderStroke(1.dp, kbColors.actionSurface.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    activeTones.forEach { variant ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onInsertEmoji(variant)
                                    skinTonePickerTarget = null
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = variant, fontSize = prefs.emojiScale.sp)
                        }
                    }
                    IconButton(onClick = { skinTonePickerTarget = null }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_close),
                            tint = kbColors.keyHintText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (searchKeyboardOpen) {
            // Compact scrollable results strip above the embedded mini keyboard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                displayedEmojis.take(36).forEach { emoji ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onInsertEmoji(emoji)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = emoji, fontSize = prefs.emojiScale.coerceAtMost(26).sp)
                    }
                }
            }

            val searchGridPrefs = remember(prefs) {
                prefs.copy(showNumberRow = false, oneHandedMode = OneHandedMode.OFF, glideTypingEnabled = false)
            }
            KeyboardGrid(
                prefs = searchGridPrefs,
                layoutPage = searchPage,
                shiftState = searchShift,
                imeActionLabel = KeyActionLabel.SEARCH,
                onKeyPress = { key, output ->
                    when (key.type) {
                        KeyActionType.SHIFT -> {
                            val res = resolveShiftTap(
                                currentState = searchShift,
                                activatedByAutoCap = false,
                                lastManualTapUptimeMs = lastShiftTapMsHolder[0],
                                nowUptimeMs = android.os.SystemClock.uptimeMillis()
                            )
                            searchShift = res.nextState
                            lastShiftTapMsHolder[0] = res.lastManualTapUptimeMs
                        }
                        KeyActionType.BACKSPACE -> searchBackspace()
                        KeyActionType.SYMBOLS_TOGGLE -> searchPage = if (searchPage == KeyboardLayoutPage.LETTERS) {
                            KeyboardLayoutPage.SYMBOLS
                        } else KeyboardLayoutPage.LETTERS
                        KeyActionType.SYMBOLS_EXT_TOGGLE -> searchPage = if (searchPage == KeyboardLayoutPage.SYMBOLS_EXT) {
                            KeyboardLayoutPage.SYMBOLS
                        } else KeyboardLayoutPage.SYMBOLS_EXT
                        KeyActionType.NUMPAD_TOGGLE -> searchPage = if (searchPage == KeyboardLayoutPage.NUMPAD) {
                            KeyboardLayoutPage.SYMBOLS
                        } else KeyboardLayoutPage.NUMPAD
                        KeyActionType.LANGUAGE_SWITCH -> onSwitchLanguage()
                        KeyActionType.ENTER -> searchKeyboardOpen = false
                        KeyActionType.SPACE -> replaceSearchSelection(" ")
                        KeyActionType.EMOJI_PANEL -> searchKeyboardOpen = false
                        KeyActionType.CHAR, KeyActionType.COMMA, KeyActionType.PERIOD -> {
                            replaceSearchSelection(output)
                            if (searchShift == ShiftState.ONCE) searchShift = ShiftState.OFF
                        }
                    }
                },
                onSwipeWord = { _, _ -> },
                onCursorMove = { dx, _ ->
                    if (dx != 0 && searchField.text.isNotEmpty()) {
                        val cur = searchField.selection.end.coerceIn(0, searchField.text.length)
                        val target = runCatching {
                            Character.offsetByCodePoints(searchField.text, cur, dx)
                        }.getOrElse {
                            if (dx > 0) searchField.text.length else 0
                        }.coerceIn(0, searchField.text.length)
                        searchField = searchField.copy(selection = TextRange(target))
                    }
                },
                onDeletePreviousWord = {
                    val start = trailingEmojiSearchWord.find(searchField.text.take(searchField.selection.min))?.range?.first
                    if (start == null) searchBackspace() else replaceSearchSelection("", start)
                },
                onSwitchLanguage = onSwitchLanguage,
                onToggleOneHandedSide = {},
                onExitOneHanded = {}
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 44.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(displayedEmojis, key = { it }) { emoji ->
                    val variants = remember(emoji) { EmojiCatalog.skinToneVariantsFor(emoji) }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    skinTonePickerTarget = null
                                    onInsertEmoji(emoji)
                                },
                                onLongClick = {
                                    if (variants.isNotEmpty()) {
                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                        skinTonePickerTarget = variants
                                    }
                                }
                            )
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = emoji,
                            fontSize = prefs.emojiScale.sp
                        )
                    }
                }
            }
        }
    }
}
