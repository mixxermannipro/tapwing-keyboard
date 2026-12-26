// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.graphics.BitmapFactory
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EmojiFoodBeverage
import androidx.compose.material.icons.outlined.EmojiPeople
import androidx.compose.material.icons.outlined.EmojiSymbols
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.OutlinedFlag
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.outlined.SportsBasketball
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.emoji.CustomStickerStore
import com.tapwing.keyboard.emoji.EmojiCatalog
import com.tapwing.keyboard.emoji.EmojiCategory
import com.tapwing.keyboard.emoji.KaomojiCatalog
import com.tapwing.keyboard.emoji.LocalSticker
import com.tapwing.keyboard.emoji.StickerCatalog
import com.tapwing.keyboard.emoji.StickerPackCategory
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_EMOJI_QUERY_LENGTH = 64
private val trailingEmojiSearchWord = Regex("""\s*\S+\s*$""")

enum class EmojiPanelTab {
    EMOJI,
    STICKERS,
    KAOMOJI,
    COMBOS,
    SYMBOLS
}

internal sealed interface EmojiGridItem {
    val key: String
    val categoryId: String

    data class Header(
        override val categoryId: String,
        val titleDe: String,
        val titleEn: String
    ) : EmojiGridItem {
        override val key: String = "hdr_$categoryId"
    }

    data class EmptyRecent(
        override val categoryId: String = "recent"
    ) : EmojiGridItem {
        override val key: String = "empty_recent"
    }

    data class EmojiCell(
        override val categoryId: String,
        val emoji: String,
        val ordinal: Int
    ) : EmojiGridItem {
        override val key: String = "em_${categoryId}_${ordinal}_$emoji"
    }
}

internal data class ContinuousEmojiGridModel(
    val items: List<EmojiGridItem>,
    val categoryHeaderIndex: Map<String, Int>,
    val categoryIds: List<String>
)

internal fun buildEmojiGridItems(
    recentEmojis: List<String>,
    categories: List<EmojiCategory> = EmojiCatalog.categories
): ContinuousEmojiGridModel {
    val items = ArrayList<EmojiGridItem>(2048)
    val headerIndex = LinkedHashMap<String, Int>(categories.size + 1)
    val catIds = ArrayList<String>(categories.size + 1)

    headerIndex["recent"] = items.size
    catIds.add("recent")
    items.add(EmojiGridItem.Header("recent", "HÄUFIG VERWENDET", "FREQUENTLY USED"))
    val distinctRecent = recentEmojis.distinct().take(32)
    if (distinctRecent.isEmpty()) {
        items.add(EmojiGridItem.EmptyRecent())
    } else {
        distinctRecent.forEachIndexed { idx, emoji ->
            items.add(EmojiGridItem.EmojiCell("recent", emoji, idx))
        }
    }

    categories.forEach { cat ->
        headerIndex[cat.id] = items.size
        catIds.add(cat.id)
        items.add(EmojiGridItem.Header(cat.id, cat.titleDe, cat.titleEn))
        cat.emojis.forEachIndexed { idx, (emoji, _) ->
            items.add(EmojiGridItem.EmojiCell(cat.id, emoji, idx))
        }
    }

    return ContinuousEmojiGridModel(
        items = items,
        categoryHeaderIndex = headerIndex,
        categoryIds = catIds
    )
}

/**
 * Results for the inline emoji search. Non-empty queries go through
 * [EmojiCatalog.search] with the user's enabled locales (plus the active
 * locale) so CLDR keywords for fr/ru/ar and the other localized languages
 * match; an empty query keeps the previous recent + first-category fallback.
 * Skin-tone preferences are applied and results are de-duplicated, exactly
 * as before the locale wiring.
 */
internal fun emojiSearchResults(
    query: String,
    recentEmojis: List<String>,
    emojiSkinTones: Map<String, String>,
    activeLocales: List<String>
): List<String> {
    val q = query.trim()
    val raw = if (q.isEmpty()) {
        (recentEmojis + EmojiCatalog.categories.first().emojis.take(32).map { it.first }).distinct().take(40)
    } else {
        EmojiCatalog.search(q, activeLocales).take(80)
    }
    return raw.map { EmojiCatalog.applyPreferredSkinTone(it, emojiSkinTones) }.distinct()
}

internal fun resolveActiveCategoryForScrollIndex(
    firstVisibleIndex: Int,
    model: ContinuousEmojiGridModel
): String {
    if (model.items.isEmpty()) return "smileys"
    val clamped = firstVisibleIndex.coerceIn(0, model.items.lastIndex)
    return model.items[clamped].categoryId
}

private fun emojiCategoryIcon(catId: String): ImageVector = when (catId) {
    "recent" -> Icons.Outlined.Schedule
    "smileys" -> Icons.Outlined.SentimentSatisfied
    "people" -> Icons.Outlined.EmojiPeople
    "animals" -> Icons.Outlined.Pets
    "food" -> Icons.Outlined.EmojiFoodBeverage
    "travel" -> Icons.Outlined.DirectionsCar
    "activities" -> Icons.Outlined.SportsBasketball
    "objects" -> Icons.Outlined.Lightbulb
    "symbols" -> Icons.Outlined.EmojiSymbols
    "flags" -> Icons.Outlined.OutlinedFlag
    else -> Icons.Outlined.SentimentSatisfied
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EmojiPanel(
    prefs: TapwingPrefs,
    recentEmojis: List<String> = emptyList(),
    emojiSkinTones: Map<String, String> = emptyMap(),
    panelHeight: Dp = 270.dp,
    onBack: () -> Unit,
    onInsertEmoji: (String) -> Unit,
    onInsertSticker: (LocalSticker) -> Unit = {},
    onBackspace: () -> Unit,
    onSwitchLanguage: () -> Unit = {}
) {
    val context = LocalContext.current
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val isDe = KeyboardLocales.baseLang(
        if (prefs.appUiLocale.isBlank() || prefs.appUiLocale == "system") {
            androidx.compose.ui.platform.LocalLocale.current.platformLocale.language
        } else {
            prefs.appUiLocale
        }
    ) == "de"

    var activeTab by remember { mutableStateOf(EmojiPanelTab.EMOJI) }
    var selectedStickerPack by remember { mutableStateOf<StickerPackCategory?>(null) }
    val customStickers by produceState<List<LocalSticker>>(initialValue = emptyList(), key1 = context) {
        value = withContext(Dispatchers.IO) { CustomStickerStore.listCustomStickers(context) }
    }
    var searchMode by remember { mutableStateOf(false) }
    var searchField by remember { mutableStateOf(TextFieldValue("")) }
    val searchQuery = searchField.text
    var searchPage by remember { mutableStateOf(KeyboardLayoutPage.LETTERS) }
    var searchShift by remember { mutableStateOf(ShiftState.OFF) }
    val lastShiftTapMsHolder = remember { longArrayOf(0L) }
    var skinTonePickerTarget by remember { mutableStateOf<List<String>?>(null) }
    var selectedKaomojiCatId by remember { mutableStateOf(KaomojiCatalog.categories.first().id) }

    val gridModel = remember(recentEmojis) { buildEmojiGridItems(recentEmojis) }
    val emojiGridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = if (recentEmojis.isNotEmpty()) 0 else (gridModel.categoryHeaderIndex["smileys"] ?: 0)
    )
    val activeCategoryId by remember(gridModel) {
        derivedStateOf {
            resolveActiveCategoryForScrollIndex(emojiGridState.firstVisibleItemIndex, gridModel)
        }
    }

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

    val activeLocales = remember(prefs) {
        (listOf(prefs.activeLocale) + prefs.enabledLocales).distinct()
    }
    val searchResults = remember(searchQuery, recentEmojis, emojiSkinTones, activeLocales) {
        emojiSearchResults(searchQuery, recentEmojis, emojiSkinTones, activeLocales)
    }
    val stickerSearchResults = remember(searchQuery, customStickers) {
        StickerCatalog.search(searchQuery, customStickers, packFilter = null)
    }
    val browseStickers = remember(customStickers, selectedStickerPack) {
        StickerCatalog.search("", customStickers, packFilter = selectedStickerPack)
    }
    val currentOnBackspace by rememberUpdatedState(onBackspace)
    val currentHaptic by rememberUpdatedState(prefs.hapticFeedback)

    if (searchMode) {
        // Dedicated Inline Emoji Search View matching video 00:55–01:05
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(kbColors.boardBackground)
                .padding(top = 4.dp)
        ) {
            // Header: <- Emoji suchen
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        searchMode = false
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = kbColors.keyText
                    )
                }
                Text(
                    text = stringResource(
                        if (activeTab == EmojiPanelTab.STICKERS) R.string.sticker_search_title
                        else R.string.emoji_search_title
                    ),
                    color = kbColors.keyText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
            }

            // Rounded 2-row horizontally scrollable results card (#1E202B)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF1E202B) else kbColors.cardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .height(104.dp)
            ) {
                if (activeTab == EmojiPanelTab.STICKERS) {
                    if (stickerSearchResults.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.sticker_no_results),
                                color = kbColors.keyHintText,
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        LazyHorizontalGrid(
                            rows = GridCells.Fixed(1),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(stickerSearchResults, key = { "stk_sr_${it.id}" }) { sticker ->
                                StickerTileCard(
                                    sticker = sticker,
                                    isDe = isDe,
                                    compact = true,
                                    onClick = {
                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        onInsertSticker(sticker)
                                    }
                                )
                            }
                        }
                    }
                } else if (searchResults.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.emoji_no_results),
                            color = kbColors.keyHintText,
                            fontSize = 13.sp
                        )
                    }
                } else {
                    LazyHorizontalGrid(
                        rows = GridCells.Fixed(2),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(searchResults, key = { "sr_$it" }) { emoji ->
                            val variants = remember(emoji) { EmojiCatalog.skinToneVariantsFor(emoji) }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(
                                        onClick = {
                                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                            onInsertEmoji(emoji)
                                        },
                                        onLongClick = {
                                            if (variants.isNotEmpty()) {
                                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                skinTonePickerTarget = variants
                                            }
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = emoji, fontSize = 28.sp)
                            }
                        }
                    }
                }
            }

            val activeTones = skinTonePickerTarget
            if (activeTones != null && activeTones.isNotEmpty()) {
                SkinTonePickerBar(
                    variants = activeTones,
                    emojiScale = prefs.emojiScale,
                    hapticEnabled = prefs.hapticFeedback,
                    onPick = { variant ->
                        onInsertEmoji(variant)
                        skinTonePickerTarget = null
                    },
                    onDismiss = { skinTonePickerTarget = null }
                )
            }

            // Dark search input pill
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF0E1016) else kbColors.cardAltSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .height(40.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = kbColors.keyHintText,
                        modifier = Modifier.size(18.dp)
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.emoji_search_placeholder),
                                color = kbColors.keyHintText,
                                fontSize = 14.sp,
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
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
                            textStyle = TextStyle(color = kbColors.keyText, fontSize = 15.sp),
                            cursorBrush = SolidColor(kbColors.actionSurface),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    setSearchText("")
                                },
                            contentAlignment = Alignment.Center
                        ) {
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

            // Embedded QWERTZ/QWERTY search keyboard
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
                        KeyActionType.ENTER -> {
                            searchResults.firstOrNull()?.let { onInsertEmoji(it) }
                        }
                        KeyActionType.SPACE -> replaceSearchSelection(" ")
                        KeyActionType.EMOJI_PANEL -> searchMode = false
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
        }
        return
    }

    // Main Browse View (video 00:12–00:23)
    val effectivePanelHeight = panelHeight.coerceAtLeast(288.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(effectivePanelHeight)
            .background(kbColors.emojiPanelBackground)
    ) {
        // Top Header Bar
        when (activeTab) {
            EmojiPanelTab.EMOJI -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = kbColors.keyText
                        )
                    }

                    // Compact "Suchen" stadium pill (#1C1D26)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF1C1D26) else kbColors.cardSurface,
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(role = Role.Button) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                searchMode = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.emoji_search_button),
                                color = kbColors.keyHintText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }

                    // Horizontal category icon strip with bright circular active indicator
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        gridModel.categoryIds.forEach { catId ->
                            val selected = catId == activeCategoryId
                            val tabTitle = categoryDisplayName(catId)
                            val circleBg by animateColorAsState(
                                targetValue = if (selected) kbColors.actionSurface else Color.Transparent,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                label = "emojiCatCircle"
                            )
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(circleBg)
                                    .semantics(mergeDescendants = true) {
                                        role = Role.Tab
                                        contentDescription = tabTitle
                                        semSelected = selected
                                    }
                                    .clickable(onClickLabel = tabTitle) {
                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        skinTonePickerTarget = null
                                        val targetIndex = gridModel.categoryHeaderIndex[catId] ?: 0
                                        scope.launch {
                                            emojiGridState.scrollToItem(targetIndex)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = emojiCategoryIcon(catId),
                                    contentDescription = null,
                                    tint = if (selected) kbColors.actionText else kbColors.keyHintText,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }

            EmojiPanelTab.STICKERS -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = kbColors.keyText
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF1C1D26) else kbColors.cardSurface,
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable(role = Role.Button) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                searchMode = true
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.emoji_search_button),
                                color = kbColors.keyHintText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val allSelected = selectedStickerPack == null
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (allSelected) kbColors.actionSurface else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .clickable(role = Role.Tab) {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    selectedStickerPack = null
                                }
                        ) {
                            Text(
                                text = stringResource(R.string.sticker_pack_all),
                                color = if (allSelected) kbColors.actionText else kbColors.keyHintText,
                                fontSize = 13.sp,
                                fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                            )
                        }
                        StickerPackCategory.entries.forEach { pack ->
                            if (pack == StickerPackCategory.CUSTOM && customStickers.isEmpty()) return@forEach
                            val selected = selectedStickerPack == pack
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = if (selected) kbColors.actionSurface else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable(role = Role.Tab) {
                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        selectedStickerPack = pack
                                    }
                            ) {
                                Text(
                                    text = if (isDe) pack.titleDe else pack.titleEn,
                                    color = if (selected) kbColors.actionText else kbColors.keyHintText,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            EmojiPanelTab.KAOMOJI -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = kbColors.keyText
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        KaomojiCatalog.categories.forEach { cat ->
                            val selected = cat.id == selectedKaomojiCatId
                            val label = if (isDe) cat.titleDe else cat.titleEn
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = if (selected) kbColors.actionSurface else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable(role = Role.Tab) {
                                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                        selectedKaomojiCatId = cat.id
                                    }
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) kbColors.actionText else kbColors.keyHintText,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            EmojiPanelTab.COMBOS, EmojiPanelTab.SYMBOLS -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = kbColors.keyText
                        )
                    }
                    Text(
                        text = if (activeTab == EmojiPanelTab.COMBOS) {
                            stringResource(R.string.emoji_tab_combos)
                        } else {
                            stringResource(R.string.emoji_tab_symbols)
                        },
                        color = kbColors.keyText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Inline skin-tone selector popup bar
        val activeTones = skinTonePickerTarget
        if (activeTab == EmojiPanelTab.EMOJI && activeTones != null && activeTones.isNotEmpty()) {
            SkinTonePickerBar(
                variants = activeTones,
                emojiScale = prefs.emojiScale,
                hapticEnabled = prefs.hapticFeedback,
                onPick = { variant ->
                    onInsertEmoji(variant)
                    skinTonePickerTarget = null
                },
                onDismiss = { skinTonePickerTarget = null }
            )
        }

        // Main Content Area
        when (activeTab) {
            EmojiPanelTab.EMOJI -> {
                LazyVerticalGrid(
                    state = emojiGridState,
                    columns = GridCells.Fixed(8),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    items(
                        items = gridModel.items,
                        key = { it.key },
                        span = { item ->
                            when (item) {
                                is EmojiGridItem.Header, is EmojiGridItem.EmptyRecent -> GridItemSpan(maxLineSpan)
                                is EmojiGridItem.EmojiCell -> GridItemSpan(1)
                            }
                        }
                    ) { item ->
                        when (item) {
                            is EmojiGridItem.Header -> {
                                Text(
                                    text = if (isDe) item.titleDe else item.titleEn,
                                    color = kbColors.keyHintText,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.4.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 6.dp, top = 8.dp, bottom = 4.dp)
                                )
                            }
                            is EmojiGridItem.EmptyRecent -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp, horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.emoji_recent_empty),
                                        color = kbColors.keyHintText.copy(alpha = 0.8f),
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            is EmojiGridItem.EmojiCell -> {
                                val displayEmoji = remember(item.emoji, item.key, emojiSkinTones) {
                                    if (item.key.startsWith("rec_")) item.emoji
                                    else EmojiCatalog.applyPreferredSkinTone(item.emoji, emojiSkinTones)
                                }
                                val variants = remember(displayEmoji) { EmojiCatalog.skinToneVariantsFor(displayEmoji) }
                                Box(
                                    modifier = Modifier
                                        .height(40.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                                skinTonePickerTarget = null
                                                onInsertEmoji(displayEmoji)
                                            },
                                            onLongClick = {
                                                if (variants.isNotEmpty()) {
                                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    skinTonePickerTarget = variants
                                                }
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = displayEmoji,
                                        fontSize = prefs.emojiScale.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            EmojiPanelTab.STICKERS -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    items(browseStickers, key = { "stk_${it.id}" }) { sticker ->
                        StickerTileCard(
                            sticker = sticker,
                            isDe = isDe,
                            compact = false,
                            onClick = {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onInsertSticker(sticker)
                            }
                        )
                    }
                }
            }

            EmojiPanelTab.KAOMOJI -> {
                val activeKaomojiCat = remember(selectedKaomojiCatId) {
                    KaomojiCatalog.categories.firstOrNull { it.id == selectedKaomojiCatId }
                        ?: KaomojiCatalog.categories.first()
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    items(activeKaomojiCat.items, key = { "kao_${activeKaomojiCat.id}_$it" }) { kaomoji ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = kbColors.toolsTileSurface,
                            modifier = Modifier
                                .height(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onInsertEmoji(kaomoji)
                                }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = kaomoji,
                                    color = kbColors.keyText,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            EmojiPanelTab.COMBOS -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    items(KaomojiCatalog.emojiCombos, key = { "combo_${it.id}" }) { combo ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = kbColors.toolsTileSurface,
                            modifier = Modifier
                                .height(50.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(role = Role.Button) {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onInsertEmoji(combo.text)
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(text = combo.text, fontSize = 22.sp)
                            }
                        }
                    }
                }
            }

            EmojiPanelTab.SYMBOLS -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(8),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    items(KaomojiCatalog.quickSymbols, key = { "sym_$it" }) { symbol ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = kbColors.toolsTileSurface,
                            modifier = Modifier
                                .height(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onInsertEmoji(symbol)
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = symbol,
                                    color = kbColors.keyText,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bottom Mode Switcher Bar: ABC | [Emoji] [:-)] [✨] [★] | Backspace
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(kbColors.boardBackground)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // ABC return to keyboard
            Box(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.cd_back)) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onBack()
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "ABC",
                    color = kbColors.keyText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Center Mode Selector Pills
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ModePillButton(
                    selected = activeTab == EmojiPanelTab.EMOJI,
                    contentDescription = stringResource(R.string.qb_title_emoji),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        activeTab = EmojiPanelTab.EMOJI
                    }
                ) { tint ->
                    Icon(
                        imageVector = Icons.Outlined.SentimentSatisfied,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(20.dp)
                    )
                }

                ModePillButton(
                    selected = activeTab == EmojiPanelTab.STICKERS,
                    contentDescription = stringResource(R.string.sticker_tab_label),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        activeTab = EmojiPanelTab.STICKERS
                    }
                ) { tint ->
                    Text(
                        text = "GIF",
                        color = tint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                ModePillButton(
                    selected = activeTab == EmojiPanelTab.KAOMOJI,
                    contentDescription = stringResource(R.string.emoji_tab_kaomoji),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        activeTab = EmojiPanelTab.KAOMOJI
                    }
                ) { tint ->
                    Text(
                        text = ":-)",
                        color = tint,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                ModePillButton(
                    selected = activeTab == EmojiPanelTab.COMBOS,
                    contentDescription = stringResource(R.string.emoji_tab_combos),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        activeTab = EmojiPanelTab.COMBOS
                    }
                ) { tint ->
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(19.dp)
                    )
                }

                ModePillButton(
                    selected = activeTab == EmojiPanelTab.SYMBOLS,
                    contentDescription = stringResource(R.string.emoji_tab_symbols),
                    onClick = {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        activeTab = EmojiPanelTab.SYMBOLS
                    }
                ) { tint ->
                    Text(
                        text = "★",
                        color = tint,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Hold-to-repeat Backspace
            val backspaceCd = stringResource(R.string.cd_backspace)
            Box(
                modifier = Modifier
                    .size(40.dp)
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
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                    contentDescription = backspaceCd,
                    tint = kbColors.keyText,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    }
}

@Composable
private fun ModePillButton(
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable (Color) -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val bg by animateColorAsState(
        targetValue = if (selected) kbColors.actionSurface else Color.Transparent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "emojiModeBg"
    )
    val tint = if (selected) kbColors.actionText else kbColors.keyHintText
    Box(
        modifier = Modifier
            .width(if (selected) 54.dp else 44.dp)
            .height(32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                this.contentDescription = contentDescription
                semSelected = selected
            }
            .clickable(onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content(tint)
    }
}

@Composable
private fun SkinTonePickerBar(
    variants: List<String>,
    emojiScale: Int,
    hapticEnabled: Boolean,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = kbColors.cardAltSurface,
        border = BorderStroke(1.dp, kbColors.actionSurface.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            variants.forEach { variant ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            if (hapticEnabled) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onPick(variant)
                        }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = variant, fontSize = emojiScale.sp)
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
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

@Composable
private fun categoryDisplayName(catId: String): String = stringResource(
    when (catId) {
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

@Composable
private fun StickerTileCard(
    sticker: LocalSticker,
    isDe: Boolean,
    compact: Boolean,
    onClick: () -> Unit
) {
    val customBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = sticker.customImagePath) {
        value = sticker.customImagePath?.let { path ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(path, opts)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    val cardHeight = if (compact) 84.dp else 94.dp
    val cardWidth = if (compact) Modifier.width(104.dp).height(cardHeight) else Modifier.fillMaxWidth().height(cardHeight)
    val accent = Color(sticker.accentHex)
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        color = Color.Transparent,
        modifier = cardWidth
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(sticker.bgStartHex), Color(sticker.bgEndHex))
                )
            )
            .clickable(role = Role.Button, onClickLabel = if (isDe) sticker.titleDe else sticker.titleEn) {
                onClick()
            }
    ) {
        val loadedCustomBitmap = customBitmap
        if (loadedCustomBitmap != null) {
            Box {
                Image(
                    bitmap = loadedCustomBitmap,
                    contentDescription = if (isDe) sticker.titleDe else sticker.titleEn,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(cardHeight)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(4.dp)
                ) {
                    Text(
                        text = sticker.localizedBadge(isDe),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(cardHeight)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = sticker.artwork,
                    fontSize = if (compact) 28.sp else 32.sp
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accent
                ) {
                    Text(
                        text = sticker.localizedBadge(isDe),
                        color = Color(0xFF14151B),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
