// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.QuickBarAction
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.settings.springPressScale
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.TapwingMotion

private data class ToolTileSpec(
    val label: String,
    val icon: ImageVector,
    val active: Boolean = false,
    val onClick: () -> Unit
)

internal fun <T> partitionToolsIntoPages(items: List<T>, pageSize: Int = 8): List<List<T>> {
    if (items.isEmpty() || pageSize <= 0) return emptyList()
    return items.chunked(pageSize)
}

/**
 * Material 3 Expressive Horizontally Paged 2-column stadium-pill Tools Hub:
 * - Top bar: Circular tonal Close (`✕`), pinned quick-bar icons evenly spaced, Mic button.
 * - Body: HorizontalPager with 2 pages of 2×4 stadium-pill tiles (#1F212B, leading icon + label + `>`).
 * - Footer: Centered page indicator dots (`● ○`) + end-aligned outlined capsule Edit (`✎`) pill.
 */
@Composable
fun ToolsHubPanel(
    prefs: TapwingPrefs,
    onClose: () -> Unit,
    onOpenCustomizeBar: () -> Unit,
    onQuickAction: (QuickBarAction) -> Unit = {},
    onOpenWritingTools: () -> Unit,
    onOpenTranslate: () -> Unit = {},
    onOpenClipboard: () -> Unit,
    onOpenSnippets: () -> Unit = {},
    onOpenResize: () -> Unit,
    onOpenTextEdit: () -> Unit,
    onOpenScanText: () -> Unit,
    onStartVoice: () -> Unit,
    onOpenEmoji: () -> Unit,
    onCycleOneHanded: () -> Unit,
    onToggleIncognito: () -> Unit,
    onOpenQuickSearch: () -> Unit,
    onToggleAppleMode: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchLanguage: () -> Unit,
    onEditorUndo: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val oneHandedLabel = when (prefs.oneHandedMode) {
        OneHandedMode.OFF -> stringResource(R.string.qb_short_one_hand)
        OneHandedMode.RIGHT -> stringResource(R.string.qb_short_right)
        OneHandedMode.LEFT -> stringResource(R.string.qb_short_left)
    }

    val items = listOf(
        // Page 1 (8 primary tools matching M3 Expressive Tools Hub)
        ToolTileSpec(stringResource(R.string.qb_short_translate), Icons.Rounded.Translate, onClick = onOpenTranslate),
        ToolTileSpec(stringResource(R.string.qb_short_settings), Icons.Rounded.Settings, onClick = onOpenSettings),
        ToolTileSpec(oneHandedLabel, Icons.Rounded.PhoneAndroid, active = prefs.oneHandedMode != OneHandedMode.OFF, onClick = onCycleOneHanded),
        ToolTileSpec(stringResource(R.string.qb_short_text_edit), Icons.Rounded.OpenWith, onClick = onOpenTextEdit),
        ToolTileSpec(stringResource(R.string.qb_short_writing), Icons.Rounded.AutoAwesome, onClick = onOpenWritingTools),
        ToolTileSpec(stringResource(R.string.qb_short_clipboard), Icons.Rounded.ContentPaste, onClick = onOpenClipboard),
        ToolTileSpec(stringResource(R.string.qb_short_resize), Icons.Rounded.Height, onClick = onOpenResize),
        ToolTileSpec(stringResource(R.string.qb_short_incognito), Icons.Rounded.VisibilityOff, active = prefs.incognitoMode, onClick = onToggleIncognito),
        // Page 2 (extended Tapwing power tools)
        ToolTileSpec(stringResource(R.string.qb_short_snippets), Icons.Rounded.Description, onClick = onOpenSnippets),
        ToolTileSpec(stringResource(R.string.qb_short_scan_ocr), Icons.Rounded.DocumentScanner, onClick = onOpenScanText),
        ToolTileSpec(stringResource(R.string.qb_short_search), Icons.Rounded.Search, onClick = onOpenQuickSearch),
        ToolTileSpec(stringResource(R.string.tools_short_voice), Icons.Rounded.Mic, onClick = onStartVoice),
        ToolTileSpec("Emoji", Icons.Rounded.EmojiEmotions, onClick = onOpenEmoji),
        ToolTileSpec(stringResource(R.string.qb_short_glass), Icons.Rounded.Smartphone, active = prefs.appleModeEnabled, onClick = onToggleAppleMode),
        ToolTileSpec(stringResource(R.string.tools_short_lang, prefs.activeLocale.uppercase()), Icons.Rounded.Language, onClick = onSwitchLanguage),
        ToolTileSpec(stringResource(R.string.btn_undo), Icons.AutoMirrored.Rounded.Undo, onClick = onEditorUndo)
    )
    val pages = remember(items) { partitionToolsIntoPages(items, pageSize = 8) }
    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
    ) {
        // Top toolbar: Circular tonal Close (✕) | pinned quick-bar icons | Mic
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val closeInteraction = remember { MutableInteractionSource() }
            Surface(
                shape = CircleShape,
                color = kbColors.modifierSurface,
                modifier = Modifier
                    .size(34.dp)
                    .springPressScale(closeInteraction, pressedScale = 0.90f)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = closeInteraction,
                        indication = ripple(bounded = true)
                    ) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onClose()
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = kbColors.modifierText,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                prefs.quickBarActions.take(5).forEach { action ->
                    val highlighted = action.isHighlighted(prefs)
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .springPressScale(interaction, pressedScale = 0.90f)
                            .clip(CircleShape)
                            .background(
                                if (highlighted) kbColors.actionSurface.copy(alpha = 0.24f) else Color.Transparent
                            )
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(bounded = true)
                            ) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onQuickAction(action)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = action.icon(),
                            contentDescription = action.title(),
                            tint = if (highlighted) kbColors.actionSurface else kbColors.modifierText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            val micInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .springPressScale(micInteraction, pressedScale = 0.90f)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = micInteraction,
                        indication = ripple(bounded = true)
                    ) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onStartVoice()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = stringResource(R.string.cd_voice_mic),
                    tint = kbColors.modifierText,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        // Horizontally paged 2-column × 4-row stadium-pill grid
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { pageIndex ->
            val pageTiles = pages.getOrElse(pageIndex) { emptyList() }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(pageTiles) { tile ->
                    val interactionSource = remember { MutableInteractionSource() }
                    val tileBg by animateColorAsState(
                        targetValue = if (tile.active) kbColors.actionSurface.copy(alpha = 0.24f) else kbColors.toolsTileSurface,
                        animationSpec = TapwingMotion.fastEffects(),
                        label = "toolPillBg"
                    )
                    Surface(
                        shape = RoundedCornerShape(percent = 50),
                        color = tileBg,
                        border = if (tile.active) BorderStroke(1.dp, kbColors.actionSurface.copy(alpha = 0.8f)) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .springPressScale(interactionSource, pressedScale = 0.96f)
                            .clip(RoundedCornerShape(percent = 50))
                            .clickable(
                                interactionSource = interactionSource,
                                indication = ripple()
                            ) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                tile.onClick()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = tile.icon,
                                contentDescription = null,
                                tint = if (tile.active) kbColors.actionSurface else kbColors.keyText,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = tile.label,
                                color = kbColors.keyText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = kbColors.keyHintText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // Footer: Centered page dots (● ○) + end-aligned outlined capsule Edit pill (✎)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            if (pages.size > 1) {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    pages.indices.forEach { idx ->
                        val isCurrent = pagerState.currentPage == idx
                        Box(
                            modifier = Modifier
                                .size(if (isCurrent) 8.dp else 6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isCurrent) kbColors.actionSurface else kbColors.keyHintText.copy(alpha = 0.42f)
                                )
                                .clickable {
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    scope.launch { pagerState.animateScrollToPage(idx) }
                                }
                        )
                    }
                }
            }

            val editInteraction = remember { MutableInteractionSource() }
            Surface(
                shape = RoundedCornerShape(percent = 50),
                color = Color.Transparent,
                border = BorderStroke(1.dp, kbColors.keyHintText.copy(alpha = 0.45f)),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(52.dp)
                    .height(34.dp)
                    .springPressScale(editInteraction, pressedScale = 0.92f)
                    .clip(RoundedCornerShape(percent = 50))
                    .clickable(
                        interactionSource = editInteraction,
                        indication = ripple()
                    ) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onOpenCustomizeBar()
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = stringResource(R.string.tools_edit_bar),
                        tint = kbColors.keyText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Quick-Bar customizer:
 * - Top bar: Primary circular checkmark (`✓`) button, dashed oval drop slots for pinned actions, Mic icon.
 * - Centered helper caption + compact reorder/reset controls when a slot is selected.
 * - Rounded outlined tray housing a 2-column stadium-pill grid of all available actions.
 */
@Composable
fun QuickBarCustomizePanel(
    prefs: TapwingPrefs,
    onUpdateQuickBar: (List<QuickBarAction>) -> Unit,
    onResetQuickBar: () -> Unit,
    onDone: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val density = LocalDensity.current
    val swapStepPx = remember(density) { with(density) { 42.dp.toPx() } }

    val actions = prefs.quickBarActions
    val currentActions by rememberUpdatedState(actions)
    var selectedAction by remember { mutableStateOf<QuickBarAction?>(null) }

    LaunchedEffect(actions) {
        if (selectedAction != null && selectedAction !in actions) {
            selectedAction = actions.firstOrNull()
        }
    }

    val activeSelected = selectedAction?.takeIf { it in actions }
    val selectedIdx = activeSelected?.let { actions.indexOf(it) } ?: -1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Top bar: primary checkmark button | dashed oval slots | muted mic
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val doneInteraction = remember { MutableInteractionSource() }
            Surface(
                shape = CircleShape,
                color = kbColors.actionSurface,
                modifier = Modifier
                    .size(38.dp)
                    .springPressScale(doneInteraction, pressedScale = 0.90f)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = doneInteraction,
                        indication = ripple()
                    ) {
                        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onDone()
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.btn_done),
                        tint = kbColors.actionText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 5 dashed oval drop slots across the strip
            val slotCount = QuickBarAction.MAX_PINNED_ACTIONS.coerceAtLeast(4).coerceAtMost(5)
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (slotIdx in 0 until slotCount) {
                    val slotAction = actions.getOrNull(slotIdx)
                    val isSelected = slotAction != null && slotAction == activeSelected
                    DashedSlotPill(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                        borderColor = if (isSelected) kbColors.actionSurface else kbColors.keyHintText.copy(alpha = 0.45f),
                        fillColor = when {
                            isSelected -> kbColors.actionSurface.copy(alpha = 0.26f)
                            slotAction != null -> kbColors.cardSurface
                            else -> Color.Transparent
                        },
                        action = slotAction,
                        iconTint = if (isSelected) kbColors.actionSurface else kbColors.keyText,
                        onTap = {
                            if (slotAction != null) {
                                selectedAction = if (isSelected) null else slotAction
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            }
                        },
                        onDragStep = { deltaDir ->
                            if (slotAction != null) {
                                val list = currentActions
                                val curIdx = list.indexOf(slotAction)
                                val nextIdx = curIdx + deltaDir
                                if (curIdx >= 0 && nextIdx in list.indices) {
                                    onUpdateQuickBar(QuickBarAction.move(list, curIdx, nextIdx))
                                    if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        },
                        swapStepPx = swapStepPx
                    )
                }
            }

            Box(
                modifier = Modifier.size(34.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = null,
                    tint = kbColors.keyHintText.copy(alpha = 0.55f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Helper caption or compact reorder toolbar for the selected slot
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (activeSelected != null && selectedIdx >= 0) {
                Text(
                    text = "${selectedIdx + 1}. ${activeSelected.shortLabel(prefs)}",
                    color = kbColors.keyText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = CircleShape,
                    color = kbColors.keySurface,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable(enabled = selectedIdx > 0) {
                            onUpdateQuickBar(QuickBarAction.move(actions, selectedIdx, selectedIdx - 1))
                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.cd_move_left),
                            tint = if (selectedIdx > 0) kbColors.keyText else kbColors.keyHintText.copy(alpha = 0.35f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = kbColors.keySurface,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable(enabled = selectedIdx < actions.lastIndex) {
                            onUpdateQuickBar(QuickBarAction.move(actions, selectedIdx, selectedIdx + 1))
                            if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.cd_move_right),
                            tint = if (selectedIdx < actions.lastIndex) kbColors.keyText else kbColors.keyHintText.copy(alpha = 0.35f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = kbColors.modifierSurface,
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable {
                            val next = QuickBarAction.remove(actions, activeSelected)
                            selectedAction = null
                            onUpdateQuickBar(next)
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_remove),
                            tint = kbColors.modifierText,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.tools_hold_drag_customize),
                    color = kbColors.keyHintText,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onResetQuickBar,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Text(
                        text = stringResource(R.string.basics_reset),
                        fontSize = 11.5.sp,
                        color = kbColors.actionSurface
                    )
                }
            }
        }

        // Rounded outlined tray with 2-column stadium-pill actions
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, kbColors.keyHintText.copy(alpha = 0.28f)),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(QuickBarAction.entries) { action ->
                    val pinnedIdx = actions.indexOf(action)
                    val isPinned = pinnedIdx >= 0
                    val isSelected = action == activeSelected
                    val canAddMore = isPinned || actions.size < QuickBarAction.MAX_PINNED_ACTIONS
                    val interaction = remember { MutableInteractionSource() }
                    val pillBg by animateColorAsState(
                        targetValue = when {
                            isSelected -> kbColors.actionSurface.copy(alpha = 0.28f)
                            isPinned -> kbColors.modifierSurface
                            else -> kbColors.keySurface
                        },
                        animationSpec = TapwingMotion.fastEffects(),
                        label = "customPillBg"
                    )
                    Surface(
                        shape = RoundedCornerShape(percent = 50),
                        color = pillBg,
                        border = if (isPinned) BorderStroke(1.dp, kbColors.actionSurface.copy(alpha = 0.65f)) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .springPressScale(interaction, pressedScale = 0.96f)
                            .clip(RoundedCornerShape(percent = 50))
                            .clickable(
                                enabled = canAddMore,
                                interactionSource = interaction,
                                indication = ripple()
                            ) {
                                if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                if (isPinned) {
                                    if (isSelected) {
                                        onUpdateQuickBar(QuickBarAction.remove(actions, action))
                                        selectedAction = null
                                    } else {
                                        selectedAction = action
                                    }
                                } else {
                                    onUpdateQuickBar(QuickBarAction.add(actions, action))
                                    selectedAction = action
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = action.icon(),
                                contentDescription = null,
                                tint = if (isPinned) kbColors.actionSurface else kbColors.keyText,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = action.shortLabel(prefs),
                                color = if (canAddMore) kbColors.keyText else kbColors.keyHintText.copy(alpha = 0.5f),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isPinned) {
                                Text(
                                    text = "${pinnedIdx + 1}",
                                    color = kbColors.actionSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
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
private fun DashedSlotPill(
    modifier: Modifier,
    borderColor: Color,
    fillColor: Color,
    action: QuickBarAction?,
    iconTint: Color,
    onTap: () -> Unit,
    onDragStep: (Int) -> Unit,
    swapStepPx: Float
) {
    val currentOnDragStep by rememberUpdatedState(onDragStep)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(fillColor)
            .clickable(enabled = action != null, onClick = onTap)
            .pointerInput(action, swapStepPx) {
                if (action == null) return@pointerInput
                var dragAccum = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        dragAccum += dragAmount
                        if (dragAccum >= swapStepPx) {
                            currentOnDragStep(1)
                            dragAccum -= swapStepPx
                        } else if (dragAccum <= -swapStepPx) {
                            currentOnDragStep(-1)
                            dragAccum += swapStepPx
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 1.25.dp.toPx()
            val inset = strokePx / 2f
            val corner = size.height / 2f
            drawRoundRect(
                color = borderColor,
                topLeft = Offset(inset, inset),
                size = Size(size.width - strokePx, size.height - strokePx),
                cornerRadius = CornerRadius(corner, corner),
                style = Stroke(
                    width = strokePx,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
            )
        }
        if (action != null) {
            Icon(
                imageVector = action.icon(),
                contentDescription = action.title(),
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
