// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription as semContentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.R
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class TextEditAction {
    LEFT,
    RIGHT,
    UP,
    DOWN,
    LINE_START,
    LINE_END,
    SELECT_ALL,
    COPY,
    CUT,
    PASTE,
    REDO
}

/**
 * Dynamic live keyboard resizer with a draggable top handle, fine slider, and bottom-lift controls.
 */
@Composable
fun KeyboardResizePanel(
    prefs: TapwingPrefs,
    layoutPage: KeyboardLayoutPage,
    shiftState: ShiftState,
    imeActionLabel: KeyActionLabel,
    onScaleChange: (Int) -> Unit,
    onBottomLiftChange: (Int) -> Unit,
    onOneHandedModeChange: (OneHandedMode) -> Unit = {},
    onReset: () -> Unit,
    onDone: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    var dragAccumulator by remember { mutableFloatStateOf(0f) }
    var previewScale by remember(prefs.keyboardScalePercent) {
        mutableIntStateOf(prefs.keyboardScalePercent)
    }
    var previewOneHandedMode by remember(prefs.oneHandedMode) {
        mutableStateOf(prefs.oneHandedMode)
    }

    fun commitScaleIfDirty() {
        if (previewScale != prefs.keyboardScalePercent) {
            onScaleChange(previewScale)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = kbColors.cardSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.resize_keyboard_height, previewScale),
                        color = kbColors.keyText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                previewScale = 100
                                previewOneHandedMode = OneHandedMode.OFF
                                onReset()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) {
                            Text(stringResource(R.string.resize_reset_all), fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                commitScaleIfDirty()
                                onDone()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                            shape = CircleShape
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_done), fontSize = 12.sp)
                        }
                    }
                }

                Slider(
                    value = previewScale.toFloat(),
                    onValueChange = { previewScale = it.roundToInt().coerceIn(75, 135) },
                    onValueChangeFinished = { commitScaleIfDirty() },
                    valueRange = 75f..135f
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.resize_bottom_offset, prefs.keyboardBottomLiftDp),
                        color = kbColors.keyHintText,
                        fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { onBottomLiftChange((prefs.keyboardBottomLiftDp - 6).coerceAtLeast(0)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) { Text("−", fontSize = 14.sp) }
                        OutlinedButton(
                            onClick = { onBottomLiftChange((prefs.keyboardBottomLiftDp + 6).coerceAtMost(48)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) { Text("+", fontSize = 14.sp) }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.basics_one_handed),
                        color = kbColors.keyHintText,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                    listOf(
                        OneHandedMode.OFF to R.string.basics_off,
                        OneHandedMode.LEFT to R.string.qb_short_left,
                        OneHandedMode.RIGHT to R.string.qb_short_right
                    ).forEach { (mode, labelRes) ->
                        FilterChip(
                            selected = previewOneHandedMode == mode,
                            onClick = {
                                previewOneHandedMode = mode
                                onOneHandedModeChange(mode)
                            },
                            label = { Text(stringResource(labelRes), fontSize = 12.sp) }
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = kbColors.boardBackground,
            border = BorderStroke(1.5.dp, kbColors.actionSurface),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val currentScale by rememberUpdatedState(previewScale)
                val currentCommitScale by rememberUpdatedState(::commitScaleIfDirty)
                val resizeStepPx = with(LocalDensity.current) { 5.dp.toPx() }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .pointerInput(resizeStepPx) {
                            detectVerticalDragGestures(
                                onDragStart = { dragAccumulator = 0f },
                                onDragEnd = { currentCommitScale() },
                                onDragCancel = { currentCommitScale() },
                                onVerticalDrag = { _, dragAmount ->
                                    dragAccumulator -= dragAmount
                                    var updated = currentScale
                                    while (dragAccumulator >= resizeStepPx) {
                                        updated = (updated + 1).coerceIn(75, 135)
                                        dragAccumulator -= resizeStepPx
                                    }
                                    while (dragAccumulator <= -resizeStepPx) {
                                        updated = (updated - 1).coerceIn(75, 135)
                                        dragAccumulator += resizeStepPx
                                    }
                                    if (updated != currentScale) {
                                        previewScale = updated
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = null,
                        tint = kbColors.keyText
                    )
                }

                KeyboardGrid(
                    prefs = prefs.copy(
                        keyboardScalePercent = previewScale,
                        oneHandedMode = previewOneHandedMode
                    ),
                    layoutPage = layoutPage,
                    shiftState = shiftState,
                    imeActionLabel = imeActionLabel,
                    onKeyPress = { _, _ -> },
                    onCursorMove = { _, _ -> },
                    onDeletePreviousWord = {},
                    onSwitchLanguage = {}
                )
            }
        }
    }
}

/**
 * Precision Cursor & Selection editing panel with hold-to-repeat D-pad and quick clipboard actions.
 */
@Composable
fun TextEditPanel(
    prefs: TapwingPrefs,
    selectionActive: Boolean,
    onBack: () -> Unit,
    onToggleSelection: () -> Unit,
    onAction: (TextEditAction) -> Unit,
    onUndo: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.cd_back), tint = kbColors.keyText)
            }
            Text(
                text = stringResource(R.string.qb_title_text_edit),
                color = kbColors.keyText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = selectionActive,
                onClick = onToggleSelection,
                label = { Text(stringResource(R.string.edit_select), fontSize = 12.sp) }
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EditPadButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.edit_up), prefs.hapticFeedback) {
                    onAction(TextEditAction.UP)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditPadButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.edit_left), prefs.hapticFeedback) {
                        onAction(TextEditAction.LEFT)
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selectionActive) kbColors.actionSurface else kbColors.cardSurface,
                        modifier = Modifier
                            .size(52.dp)
                            .clickable(onClick = onToggleSelection)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "SEL",
                                color = if (selectionActive) kbColors.actionText else kbColors.keyText,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                    EditPadButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.edit_right), prefs.hapticFeedback) {
                        onAction(TextEditAction.RIGHT)
                    }
                }
                EditPadButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.edit_down), prefs.hapticFeedback) {
                    onAction(TextEditAction.DOWN)
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EditActionTile(Modifier.weight(1f), Icons.Rounded.SelectAll, stringResource(R.string.edit_all)) {
                        onAction(TextEditAction.SELECT_ALL)
                    }
                    EditActionTile(Modifier.weight(1f), Icons.Rounded.ContentCopy, stringResource(R.string.edit_copy)) {
                        onAction(TextEditAction.COPY)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EditActionTile(Modifier.weight(1f), Icons.Rounded.ContentCut, stringResource(R.string.edit_cut)) {
                        onAction(TextEditAction.CUT)
                    }
                    EditActionTile(Modifier.weight(1f), Icons.Rounded.ContentPaste, stringResource(R.string.edit_paste)) {
                        onAction(TextEditAction.PASTE)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    EditActionTile(Modifier.weight(1f), Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.edit_home)) {
                        onAction(TextEditAction.LINE_START)
                    }
                    EditActionTile(Modifier.weight(1f), Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.btn_undo), onClick = onUndo)
                    EditActionTile(Modifier.weight(1f), Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.edit_redo)) {
                        onAction(TextEditAction.REDO)
                    }
                    EditActionTile(Modifier.weight(1f), Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.edit_end)) {
                        onAction(TextEditAction.LINE_END)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditPadButton(
    icon: ImageVector,
    contentDescription: String,
    hapticEnabled: Boolean,
    onStep: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val currentOnStep by rememberUpdatedState(onStep)
    val currentHaptic by rememberUpdatedState(hapticEnabled)
    var pressed by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (pressed) kbColors.keyPressed else kbColors.modifierSurface,
        modifier = Modifier
            .size(52.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                semContentDescription = contentDescription
                onClick(label = contentDescription) {
                    if (currentHaptic) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    currentOnStep()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pid = down.id
                    pressed = true
                    if (currentHaptic) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    currentOnStep()
                    val repeatJob = scope.launch {
                        delay(300L)
                        var ticks = 0
                        while (true) {
                            currentOnStep()
                            if (currentHaptic) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            ticks++
                            delay(if (ticks > 8) 45L else 75L)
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
                        pressed = false
                    }
                }
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = kbColors.modifierText, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun EditActionTile(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = kbColors.cardSurface,
        modifier = modifier
            .height(52.dp)
            .clickable(onClick = onClick)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = kbColors.keyText, modifier = Modifier.size(18.dp))
            Text(label, color = kbColors.keyText, fontSize = 11.sp, maxLines = 1)
        }
    }
}
