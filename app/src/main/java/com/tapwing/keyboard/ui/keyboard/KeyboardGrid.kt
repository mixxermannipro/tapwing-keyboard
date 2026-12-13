// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.content.Context
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key as composeKey
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.SplitKeyboardMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun KeyboardGrid(
    prefs: TapwingPrefs,
    layoutPage: KeyboardLayoutPage,
    shiftState: ShiftState,
    imeActionLabel: KeyActionLabel,
    fieldContext: KeyboardFieldContext = KeyboardFieldContext.DEFAULT,
    isPasswordField: Boolean = false,
    reduceAnimations: Boolean = false,
    onKeyPress: (KeySpec, String) -> Unit,
    onSwipeWord: (List<SwipePoint>, List<KeyCenter>) -> Unit = { _, _ -> },
    onSwipePreview: ((List<SwipePoint>, List<KeyCenter>) -> Unit)? = null,
    onCursorMove: (Int, Int) -> Unit,
    onDeletePreviousWord: () -> Unit,
    onSwipeBackspaceEnd: () -> Unit = {},
    onSwipeBackspaceSelectDelta: ((Int) -> Unit)? = null,
    onSwipeBackspaceCommit: (() -> Unit)? = null,
    onHoldBackspaceChar: (() -> Unit)? = null,
    onAltPopupVisibilityChanged: (Boolean) -> Unit = {},
    nextCharWeights: Map<Char, Float> = emptyMap(),
    onSwitchLanguage: () -> Unit,
    onToggleOneHandedSide: () -> Unit = {},
    onExitOneHanded: () -> Unit = {}
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val gestureScope = rememberCoroutineScope()
    val altPopupState = remember { mutableStateOf<AlternatePopup?>(null) }
    val activePreviews = remember { mutableStateMapOf<Long, KeyPreviewBubble>() }
    val touchCoordinator = remember { BoardTouchCoordinator() }
    var shiftChordActive by remember { mutableStateOf(false) }
    var symbolsChordActive by remember { mutableStateOf(false) }
    var trackpadModeActive by remember { mutableStateOf(false) }
    var trackpadLastDirX by remember { mutableStateOf(0) }
    val isSwipingActiveState = remember { mutableStateOf(false) }
    // Non-snapshot geometry holders so onGloballyPositioned NEVER triggers cascading recompositions
    val gridGeometry = remember { GridGeometry() }
    val keyCenterMap = remember { HashMap<String, KeyCenter>(36) }
    val swipeTrail = remember { mutableStateListOf<SwipePoint>() }

    val effectiveLayoutPage = if (symbolsChordActive && layoutPage == KeyboardLayoutPage.LETTERS) {
        KeyboardLayoutPage.SYMBOLS
    } else {
        layoutPage
    }

    val rows = remember(effectiveLayoutPage, prefs.activeLocale, prefs.showGermanUmlautKeys, prefs.showNumberRow, fieldContext) {
        KeyboardLayouts.rowsFor(
            page = effectiveLayoutPage,
            locale = prefs.activeLocale,
            showGermanUmlauts = prefs.showGermanUmlautKeys,
            showNumberRow = prefs.showNumberRow,
            fieldContext = fieldContext
        )
    }

    val view = LocalView.current
    val density = LocalDensity.current
    val itemWidthPx = with(density) { 46.dp.toPx() }
    val itemHeightPx = with(density) { 44.dp.toPx() }
    val containerPaddingPx = with(density) { 6.dp.toPx() }
    val popupGapPx = with(density) { 6.dp.toPx() }
    val edgePx = with(density) { 6.dp.toPx() }
    val deadZonePx = with(density) { 14.dp.toPx() }
    val swipeSlopPx = with(density) { 38.dp.toPx() }
    val cursorStepXPx = with(density) { 12.dp.toPx() }
    val cursorStepYPx = with(density) { 22.dp.toPx() }
    val cursorSlopPx = with(density) { 13.dp.toPx() }
    val backspaceSwipeStartPx = with(density) { 36.dp.toPx() }
    val backspaceSwipeWordPx = with(density) { 30.dp.toPx() }

    val effectiveShiftState = if (shiftChordActive && shiftState == ShiftState.OFF) ShiftState.ONCE else shiftState
    val currentLayoutPage by rememberUpdatedState(effectiveLayoutPage)
    val currentShiftState by rememberUpdatedState(effectiveShiftState)
    val currentPrefs by rememberUpdatedState(prefs)
    val currentIsPasswordField by rememberUpdatedState(isPasswordField)
    val currentOnSwipeWord by rememberUpdatedState(onSwipeWord)
    val currentOnSwipePreview by rememberUpdatedState(onSwipePreview)
    val currentNextCharWeights by rememberUpdatedState(nextCharWeights)
    val lastSwipePreviewMsHolder = remember { longArrayOf(0L) }

    LaunchedEffect(altPopupState.value != null) {
        onAltPopupVisibilityChanged(altPopupState.value != null)
    }

    // Clear stale hitboxes when chording ?123 -> SYMBOLS without wiping activePointers/symbolsChordActive!
    LaunchedEffect(effectiveLayoutPage) {
        touchCoordinator.clearHitboxes()
    }

    LaunchedEffect(layoutPage, prefs.activeLocale, prefs.showNumberRow, prefs.showGermanUmlautKeys, isPasswordField) {
        activePreviews.clear()
        altPopupState.value = null
        touchCoordinator.reset()
        touchCoordinator.clearHitboxes()
        shiftChordActive = false
        symbolsChordActive = false
        trackpadModeActive = false
        trackpadLastDirX = 0
        isSwipingActiveState.value = false
        swipeTrail.clear()
        keyCenterMap.clear()
    }

    val isNumpadPage = effectiveLayoutPage == KeyboardLayoutPage.NUMPAD || effectiveLayoutPage == KeyboardLayoutPage.PHONE_PAD
    val config = LocalConfiguration.current
    val screenWidthDp = config.screenWidthDp
    val screenHeightDp = config.screenHeightDp
    val smallestScreenWidthDp = config.smallestScreenWidthDp
    val gridMetrics = computeKeyboardGridMetrics(
        presetRowHeightDp = prefs.keyboardHeight.rowHeightDp,
        scalePercent = prefs.keyboardScalePercent,
        showNumberRow = prefs.showNumberRow,
        roundedExpressiveKeys = prefs.roundedExpressiveKeys,
        activeRowCount = rows.size,
        screenWidthDp = screenWidthDp,
        screenHeightDp = screenHeightDp
    )

    val isSplitActive = shouldUseSplitKeyboard(
        mode = prefs.splitKeyboardMode,
        smallestScreenWidthDp = smallestScreenWidthDp,
        isOneHanded = prefs.oneHandedMode != OneHandedMode.OFF,
        isNumpad = isNumpadPage
    )
    val splitCenterGap = if (screenWidthDp >= 720) 108.dp else 72.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (prefs.oneHandedMode == OneHandedMode.RIGHT) {
            OneHandedSideRail(
                onSwapSide = onToggleOneHandedSide,
                onExpand = onExitOneHanded
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .onGloballyPositioned {
                    gridGeometry.coords = it
                    val pos = it.positionInRoot()
                    gridGeometry.leftRoot = pos.x
                    gridGeometry.topRoot = pos.y
                    gridGeometry.widthPx = it.size.width.toFloat()
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 3.dp, vertical = 2.dp)
            ) {
                rows.forEachIndexed { rowIndex, row ->
                    val isNumberRow = rowIndex == 0 && prefs.showNumberRow && effectiveLayoutPage == KeyboardLayoutPage.LETTERS
                    val isIndentedAlphaRow = !isSplitActive && !isNumpadPage && row.size == 9 && row.first().type == KeyActionType.CHAR
                    val renderRowKeys = remember(row, isSplitActive) {
                        if (isSplitActive) splitKeyboardRow(row) else listOf(row)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dispatchActions: (List<BoardTouchAction>) -> Unit = { actions ->
                            for (action in actions) {
                                when (action) {
                                    is BoardTouchAction.CommitKey -> {
                                        val commitShift = if (action.forceShifted) ShiftState.ONCE else currentShiftState
                                        val output = if (action.key.type == KeyActionType.CHAR) {
                                            applyShiftCase(action.key.output, commitShift, currentPrefs.activeLocale)
                                        } else {
                                            action.key.output
                                        }
                                        altPopupState.value = null
                                        onKeyPress(action.key, output)
                                    }
                                    is BoardTouchAction.ModifierChordStarted -> {
                                        when (action.key.type) {
                                            KeyActionType.SHIFT -> shiftChordActive = true
                                            KeyActionType.SYMBOLS_TOGGLE -> {
                                                if (layoutPage == KeyboardLayoutPage.LETTERS) {
                                                    symbolsChordActive = true
                                                }
                                            }
                                            else -> Unit
                                        }
                                    }
                                    is BoardTouchAction.ModifierChordEnded -> {
                                        when (action.key.type) {
                                            KeyActionType.SHIFT -> shiftChordActive = false
                                            KeyActionType.SYMBOLS_TOGGLE -> symbolsChordActive = false
                                            else -> Unit
                                        }
                                    }
                                    is BoardTouchAction.ShowPreview -> {
                                        if (action.key.type == KeyActionType.CHAR && !isNumpadPage &&
                                            shouldShowKeyPreview(currentPrefs.showKeyPopupPreview, currentIsPasswordField)
                                        ) {
                                            activePreviews[action.pointerId] = KeyPreviewBubble(
                                                keyId = action.keyId,
                                                char = applyShiftCase(action.key.label, currentShiftState, currentPrefs.activeLocale),
                                                centerXRoot = action.centerX,
                                                topYRoot = action.topY
                                            )
                                        }
                                    }
                                    is BoardTouchAction.HidePreview -> {
                                        activePreviews.remove(action.pointerId)
                                    }
                                }
                            }
                        }
                        renderRowKeys.forEachIndexed { halfIdx, halfKeys ->
                            if (halfIdx > 0) {
                                Spacer(Modifier.width(splitCenterGap))
                            }
                            val halfWeight = remember(halfKeys) {
                                halfKeys.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1f)
                            }
                            Row(
                                modifier = if (isSplitActive) Modifier.weight(halfWeight) else Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                halfKeys.forEachIndexed { keyIdx, keySpec ->
                                    val isLetterCharKey = currentLayoutPage == KeyboardLayoutPage.LETTERS &&
                                        keySpec.type == KeyActionType.CHAR &&
                                        keySpec.label.length == 1 &&
                                        keySpec.label[0].isLetter()
                                    val keyIdentity = if (keySpec.type == KeyActionType.SYMBOLS_TOGGLE) {
                                        "KEY_SYMBOLS_TOGGLE_${rowIndex}_${halfIdx}_${keyIdx}"
                                    } else {
                                        "${effectiveLayoutPage.name}_${rowIndex}_${halfIdx}_${keyIdx}_${keySpec.type.name}_${keySpec.label}"
                                    }
                                    val isLeftIndentedEdge = isIndentedAlphaRow && halfIdx == 0 && keyIdx == 0
                                    val isRightIndentedEdge = isIndentedAlphaRow && halfIdx == renderRowKeys.lastIndex && keyIdx == halfKeys.lastIndex
                                    val effectiveKeyWeight = keySpec.weight +
                                        (if (isLeftIndentedEdge) 0.45f else 0f) +
                                        (if (isRightIndentedEdge) 0.45f else 0f)

                                    composeKey(keyIdentity) {
                                    ExpressiveKeyCap(
                                        modifier = Modifier
                                            .weight(effectiveKeyWeight)
                                            .height(gridMetrics.rowSlotHeightDp.dp),
                                        innerPaddingHorizontal = 2.dp,
                                        innerPaddingVertical = gridMetrics.keyInnerPaddingVerticalDp.dp,
                                        extraStartPadding = if (isLeftIndentedEdge) 16.dp else 0.dp,
                                        extraEndPadding = if (isRightIndentedEdge) 16.dp else 0.dp,
                                        gestureScope = gestureScope,
                                        touchCoordinator = touchCoordinator,
                                        onCoordinatorActions = dispatchActions,
                                        keyIdentity = keyIdentity,
                                        key = keySpec,
                                        prefs = prefs,
                                        shiftState = effectiveShiftState,
                                        imeActionLabel = imeActionLabel,
                                        canSwipeFromKey = isLetterCharKey && prefs.glideTypingEnabled,
                                        swipeSlopPx = swipeSlopPx,
                                        cursorStepXPx = cursorStepXPx,
                                        cursorStepYPx = cursorStepYPx,
                                        cursorSlopPx = cursorSlopPx,
                                        backspaceSwipeStartPx = backspaceSwipeStartPx,
                                        backspaceSwipeWordPx = backspaceSwipeWordPx,
                                        isNumpadKey = isNumpadPage,
                                        isNumberRowKey = isNumberRow,
                                        reduceAnimations = reduceAnimations,
                                        onCenterMeasured = { cx, cy ->
                                            if (isLetterCharKey) {
                                                keyCenterMap[keySpec.label] = KeyCenter(
                                                    char = keySpec.label[0],
                                                    x = cx - gridGeometry.leftRoot,
                                                    y = cy - gridGeometry.topRoot
                                                )
                                            }
                                        },
                                        onPressStateChanged = { _, _, _ -> },
                                        onKeySound = {
                                            if (currentPrefs.soundOnKeypress) {
                                                audioManager?.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, -1f)
                                            }
                                        },
                                        onPress = { resolvedOutput ->
                                            altPopupState.value = null
                                            onKeyPress(keySpec, resolvedOutput)
                                        },
                                        onLongPress = { centerX, topY, fingerX, fingerY ->
                                            if (keySpec.alternates.isNotEmpty()) {
                                                val relX = if (gridGeometry.widthPx > 0f) {
                                                    (centerX - gridGeometry.leftRoot) / gridGeometry.widthPx
                                                } else 0.5f
                                                val isRightHalf = relX > 0.55f
                                                val isLeftEdge = relX < 0.16f
                                                val gridPopup = buildAlternatePopupGrid(
                                                    alternates = keySpec.alternates,
                                                    hint = keySpec.hint,
                                                    isRightHalf = isRightHalf,
                                                    isLeftEdge = isLeftEdge,
                                                    preferredFirst = germanLongPressDefault(
                                                        label = keySpec.label,
                                                        locale = currentPrefs.activeLocale
                                                    )
                                                )
                                                val (left, popupTop) = computeAlternatePopupGridPosition(
                                                    centerXRoot = centerX,
                                                    topYRoot = topY,
                                                    gridLeftRoot = gridGeometry.leftRoot,
                                                    gridWidthPx = gridGeometry.widthPx,
                                                    rowCount = gridPopup.rows.size,
                                                    colCount = gridPopup.cols,
                                                    defaultCol = gridPopup.defaultCol,
                                                    itemWidthPx = itemWidthPx,
                                                    itemHeightPx = itemHeightPx,
                                                    containerPaddingPx = containerPaddingPx,
                                                    gapPx = popupGapPx,
                                                    edgePx = edgePx
                                                )
                                                altPopupState.value = AlternatePopup(
                                                    rows = gridPopup.rows,
                                                    origin = keySpec,
                                                    selectedRow = gridPopup.defaultRow,
                                                    selectedCol = gridPopup.defaultCol,
                                                    defaultRow = gridPopup.defaultRow,
                                                    defaultCol = gridPopup.defaultCol,
                                                    leftRootPx = left,
                                                    topYRootPx = popupTop,
                                                    startXPx = fingerX,
                                                    startYPx = fingerY,
                                                    hasLeftDeadZone = false
                                                )
                                            }
                                        },
                                        onAlternateDrag = { x, y ->
                                            val p = altPopupState.value
                                            if (p != null) {
                                                val (rowSel, colSel, leftDeadZone) = resolveAlternateDrag2D(
                                                    xRoot = x,
                                                    yRoot = y,
                                                    startXRoot = p.startXPx,
                                                    startYRoot = p.startYPx,
                                                    leftRootPx = p.leftRootPx,
                                                    topRootPx = p.topYRootPx,
                                                    rows = p.rows,
                                                    itemWidthPx = itemWidthPx,
                                                    itemHeightPx = itemHeightPx,
                                                    containerPaddingPx = containerPaddingPx,
                                                    deadZonePx = deadZonePx,
                                                    defaultRow = p.defaultRow,
                                                    defaultCol = p.defaultCol,
                                                    hasLeftDeadZone = p.hasLeftDeadZone
                                                )
                                                if (rowSel != p.selectedRow || colSel != p.selectedCol || leftDeadZone != p.hasLeftDeadZone) {
                                                    if ((rowSel != p.selectedRow || colSel != p.selectedCol) && currentPrefs.hapticFeedback) {
                                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                    }
                                                    altPopupState.value = p.copy(
                                                        selectedRow = rowSel,
                                                        selectedCol = colSel,
                                                        hasLeftDeadZone = leftDeadZone
                                                    )
                                                }
                                            }
                                        },
                                        onAlternateRelease = {
                                            val p = altPopupState.value
                                            altPopupState.value = null
                                            if (p != null) {
                                                val chosen = p.selectedChar()
                                                if (chosen != null) {
                                                    onKeyPress(
                                                        p.origin,
                                                        applyShiftCase(
                                                            chosen,
                                                            currentShiftState,
                                                            currentPrefs.activeLocale
                                                        )
                                                    )
                                                }
                                            }
                                        },
                                        onSwipeStart = { rx, ry ->
                                            activePreviews.clear()
                                            isSwipingActiveState.value = true
                                            lastSwipePreviewMsHolder[0] = 0L
                                            swipeTrail.clear()
                                            swipeTrail.add(
                                                SwipePoint(
                                                    x = rx - gridGeometry.leftRoot,
                                                    y = ry - gridGeometry.topRoot,
                                                    timestampMs = android.os.SystemClock.uptimeMillis()
                                                )
                                            )
                                        },
                                        onSwipeMove = { rx, ry ->
                                            val now = android.os.SystemClock.uptimeMillis()
                                            val lx = rx - gridGeometry.leftRoot
                                            val ly = ry - gridGeometry.topRoot
                                            val last = swipeTrail.lastOrNull()
                                            if (last == null || hypot(lx - last.x, ly - last.y) >= 6f || now - last.timestampMs >= 50L) {
                                                swipeTrail.add(SwipePoint(lx, ly, now))
                                            }
                                            val previewCb = currentOnSwipePreview
                                            if (previewCb != null && swipeTrail.size >= 3 && now - lastSwipePreviewMsHolder[0] >= 60L) {
                                                lastSwipePreviewMsHolder[0] = now
                                                previewCb(swipeTrail.toList(), keyCenterMap.values.toList())
                                            }
                                        },
                                        onSwipeFinish = {
                                            val pts = swipeTrail.toList()
                                            swipeTrail.clear()
                                            isSwipingActiveState.value = false
                                            if (pts.size >= 2) {
                                                currentOnSwipeWord(pts, keyCenterMap.values.toList())
                                            }
                                        },
                                        onSwipeCancel = {
                                            swipeTrail.clear()
                                            isSwipingActiveState.value = false
                                        },
                                        onCursorMove = { dx, _ ->
                                            if (trackpadModeActive && dx != 0) trackpadLastDirX = dx
                                            onCursorMove(dx, 0)
                                        },
                                        onTrackpadModeChanged = { active ->
                                            trackpadModeActive = active
                                            if (!active) trackpadLastDirX = 0
                                            if (active) {
                                                activePreviews.clear()
                                                altPopupState.value = null
                                            }
                                        },
                                        onSwipeBackspaceWord = onDeletePreviousWord,
                                        onSwipeBackspaceEnd = onSwipeBackspaceEnd,
                                        onSwipeBackspaceSelectDelta = onSwipeBackspaceSelectDelta,
                                        onSwipeBackspaceCommit = onSwipeBackspaceCommit,
                                        onHoldBackspaceChar = onHoldBackspaceChar,
                                        nextCharWeightsProvider = {
                                            if (currentIsPasswordField || currentLayoutPage != KeyboardLayoutPage.LETTERS) {
                                                emptyMap()
                                            } else {
                                                currentNextCharWeights
                                            }
                                        }
                                    )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Horizontal Spacebar Cursor control indicator pill (left / right within line only)
            androidx.compose.animation.AnimatedVisibility(
                visible = trackpadModeActive,
                enter = fadeIn(tween(100)) + scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(dampingRatio = 0.74f, stiffness = 700f)
                ),
                exit = fadeOut(tween(90)),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Surface(
                    shape = CircleShape,
                    color = kbColors.cardAltSurface.copy(alpha = 0.96f),
                    shadowElevation = 8.dp
                ) {
                    val dirX = trackpadLastDirX
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "←",
                            color = if (dirX < 0) kbColors.actionSurface else kbColors.keyHintText,
                            fontSize = if (dirX < 0) 16.sp else 14.sp,
                            fontWeight = if (dirX < 0) FontWeight.Bold else FontWeight.Medium
                        )
                        Text(
                            text = "Cursor",
                            color = kbColors.keyText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "→",
                            color = if (dirX > 0) kbColors.actionSurface else kbColors.keyHintText,
                            fontSize = if (dirX > 0) 16.sp else 14.sp,
                            fontWeight = if (dirX > 0) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            // Isolated smooth Bezier Glide/Swipe trail overlay (never recomposes keys!)
            SwipeTrailOverlay(
                swipeTrail = swipeTrail,
                trailColor = kbColors.actionSurface,
                modifier = Modifier.matchParentSize()
            )

            // Isolated sibling overlays: reading popup/preview state inside these scopes
            // ensures pressing or releasing a key NEVER recomposes the 45 key caps.
            AlternatePopupOverlay(
                altPopupProvider = { altPopupState.value },
                gridGeometry = gridGeometry,
                shiftState = effectiveShiftState,
                activeLocale = prefs.activeLocale,
                kbColors = kbColors
            )

            KeyPreviewOverlay(
                previewProvider = { activePreviews.values.lastOrNull() },
                altPopupProvider = { altPopupState.value },
                isSwipingProvider = { isSwipingActiveState.value },
                trackpadModeActive = trackpadModeActive,
                showKeyPopupPreview = prefs.showKeyPopupPreview,
                isPasswordField = isPasswordField,
                gridGeometry = gridGeometry,
                kbColors = kbColors
            )
        }

        if (prefs.oneHandedMode == OneHandedMode.LEFT) {
            OneHandedSideRail(
                onSwapSide = onToggleOneHandedSide,
                onExpand = onExitOneHanded
            )
        }
    }
}

@Composable
private fun OneHandedSideRail(
    onSwapSide: () -> Unit,
    onExpand: () -> Unit
) {
    val kbColors = LocalTapwingKeyboardColors.current
    Column(
        modifier = Modifier
            .width(76.dp)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = kbColors.modifierSurface,
            modifier = Modifier
                .size(40.dp)
                .clickable(role = Role.Button, onClick = onExpand)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.OpenInFull,
                    contentDescription = "Vollbild-Tastatur / Full-width keyboard",
                    tint = kbColors.modifierText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Surface(
            shape = CircleShape,
            color = kbColors.modifierSurface,
            modifier = Modifier
                .size(40.dp)
                .clickable(role = Role.Button, onClick = onSwapSide)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Rounded.SwapHoriz,
                    contentDescription = "Einhandmodus Seite wechseln / Switch one-handed side",
                    tint = kbColors.modifierText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

enum class KeyActionLabel {
    ENTER,
    SEARCH,
    SEND,
    DONE,
    NEXT,
    PREVIOUS,
    GO
}

private val MODIFIER_KEY_TYPES = setOf(
    KeyActionType.SHIFT,
    KeyActionType.BACKSPACE,
    KeyActionType.SYMBOLS_TOGGLE,
    KeyActionType.SYMBOLS_EXT_TOGGLE,
    KeyActionType.COMMA,
    KeyActionType.PERIOD
)

@Composable
private fun AlternatePopupOverlay(
    altPopupProvider: () -> AlternatePopup?,
    gridGeometry: GridGeometry,
    shiftState: ShiftState,
    activeLocale: String,
    kbColors: com.tapwing.keyboard.ui.theme.TapwingKeyboardColors
) {
    val altPopup = altPopupProvider()
    var lastAltPopup by remember { mutableStateOf<AlternatePopup?>(null) }
    if (altPopup != null) lastAltPopup = altPopup

    val altTransitionState = remember { MutableTransitionState(false) }
    altTransitionState.targetState = altPopup != null
    if (altTransitionState.currentState || altTransitionState.targetState) {
        lastAltPopup?.let { pop ->
            val offsetX = (pop.leftRootPx - gridGeometry.leftRoot).roundToInt()
            val offsetY = (pop.topYRootPx - gridGeometry.topRoot).roundToInt()
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(offsetX, offsetY),
                properties = PopupProperties(focusable = false, clippingEnabled = false)
            ) {
                AnimatedVisibility(
                    visibleState = altTransitionState,
                    enter = fadeIn(tween(80)) + scaleIn(
                        initialScale = 0.85f,
                        animationSpec = spring(dampingRatio = 0.80f, stiffness = 680f)
                    ),
                    exit = fadeOut(tween(70)) + androidx.compose.animation.scaleOut(
                        targetScale = 0.94f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f)
                    )
                ) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = kbColors.cardAltSurface,
                        shadowElevation = 12.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            pop.rows.forEachIndexed { rIdx, rowItems ->
                                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                    rowItems.forEachIndexed { cIdx, alt ->
                                        val sel = rIdx == pop.selectedRow && cIdx == pop.selectedCol
                                        val bg by animateColorAsState(
                                            if (sel) kbColors.actionSurface else Color.Transparent,
                                            animationSpec = spring(dampingRatio = 1f, stiffness = 2400f),
                                            label = "altItemBg"
                                        )
                                        val cellScale by animateFloatAsState(
                                            targetValue = if (sel) 1.04f else 1f,
                                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 900f),
                                            label = "altItemScale"
                                        )
                                        Box(
                                            modifier = Modifier
                                                .width(46.dp)
                                                .height(44.dp)
                                                .graphicsLayer {
                                                    scaleX = cellScale
                                                    scaleY = cellScale
                                                }
                                                .clip(CircleShape)
                                                .background(bg),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = applyShiftCase(alt, shiftState, activeLocale),
                                                color = if (sel) kbColors.actionText else kbColors.keyText,
                                                fontSize = 21.sp,
                                                fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyPreviewOverlay(
    previewProvider: () -> KeyPreviewBubble?,
    altPopupProvider: () -> AlternatePopup?,
    isSwipingProvider: () -> Boolean,
    trackpadModeActive: Boolean,
    showKeyPopupPreview: Boolean,
    isPasswordField: Boolean,
    gridGeometry: GridGeometry,
    kbColors: com.tapwing.keyboard.ui.theme.TapwingKeyboardColors
) {
    val activePreview = previewProvider()
    var lastPreview by remember { mutableStateOf<KeyPreviewBubble?>(null) }
    if (activePreview != null) lastPreview = activePreview

    val showPreview = activePreview != null &&
        altPopupProvider() == null &&
        !isSwipingProvider() &&
        !trackpadModeActive &&
        shouldShowKeyPreview(showKeyPopupPreview, isPasswordField)
    val previewTransitionState = remember { MutableTransitionState(false) }
    previewTransitionState.targetState = showPreview
    if (previewTransitionState.currentState || previewTransitionState.targetState) {
        val density = LocalDensity.current
        lastPreview?.let { preview ->
            val bubbleHalfPx = with(density) { 23.dp.toPx() }
            val bubbleRaisePx = with(density) { 52.dp.toPx() }
            val offsetX = (preview.centerXRoot - gridGeometry.leftRoot - bubbleHalfPx)
                .coerceIn(0f, (gridGeometry.widthPx - bubbleHalfPx * 2f).coerceAtLeast(0f))
                .roundToInt()
            val offsetY = (preview.topYRoot - gridGeometry.topRoot - bubbleRaisePx).roundToInt()
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(offsetX, offsetY),
                properties = PopupProperties(focusable = false, clippingEnabled = false)
            ) {
                AnimatedVisibility(
                    visibleState = previewTransitionState,
                    enter = fadeIn(tween(45)) + scaleIn(
                        initialScale = 0.80f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 700f)
                    ),
                    exit = fadeOut(tween(60)) + androidx.compose.animation.scaleOut(
                        targetScale = 0.92f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f)
                    )
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF3E455C) else kbColors.cardAltSurface,
                        shadowElevation = 10.dp
                    ) {
                        Box(
                            modifier = Modifier.width(48.dp).height(56.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = preview.char,
                                color = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFFF2F4FC) else kbColors.keyText,
                                fontSize = 27.sp,
                                fontWeight = FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeTrailOverlay(
    swipeTrail: List<SwipePoint>,
    trailColor: Color,
    modifier: Modifier = Modifier
) {
    val reusablePath = remember { Path() }
    Canvas(modifier = modifier) {
        val count = swipeTrail.size
        if (count < 2) return@Canvas
        // Draw tapered comet ribbon using quadratic Bezier midpoints for buttery Gboard-grade glide feel
        val tailStart = (count - 22).coerceAtLeast(0)
        val visibleCount = count - tailStart
        if (visibleCount < 2) return@Canvas

        // Soft glow under-stroke
        reusablePath.reset()
        reusablePath.moveTo(swipeTrail[tailStart].x, swipeTrail[tailStart].y)
        for (i in tailStart + 1 until count - 1) {
            val midX = (swipeTrail[i].x + swipeTrail[i + 1].x) * 0.5f
            val midY = (swipeTrail[i].y + swipeTrail[i + 1].y) * 0.5f
            reusablePath.quadraticTo(swipeTrail[i].x, swipeTrail[i].y, midX, midY)
        }
        reusablePath.lineTo(swipeTrail[count - 1].x, swipeTrail[count - 1].y)
        drawPath(
            path = reusablePath,
            color = trailColor.copy(alpha = 0.25f),
            style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Tapered segments from thin tail to bold tip
        val minW = 2.5.dp.toPx()
        val maxW = 7.5.dp.toPx()
        for (i in tailStart until count - 1) {
            val t = (i - tailStart + 1).toFloat() / visibleCount.toFloat()
            val strokeW = minW + (maxW - minW) * t
            val alpha = (0.25f + 0.65f * t).coerceIn(0.25f, 0.9f)
            drawLine(
                color = trailColor.copy(alpha = alpha),
                start = Offset(swipeTrail[i].x, swipeTrail[i].y),
                end = Offset(swipeTrail[i + 1].x, swipeTrail[i + 1].y),
                strokeWidth = strokeW,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun ExpressiveKeyCap(
    modifier: Modifier,
    innerPaddingHorizontal: androidx.compose.ui.unit.Dp,
    innerPaddingVertical: androidx.compose.ui.unit.Dp,
    extraStartPadding: androidx.compose.ui.unit.Dp = 0.dp,
    extraEndPadding: androidx.compose.ui.unit.Dp = 0.dp,
    gestureScope: kotlinx.coroutines.CoroutineScope,
    touchCoordinator: BoardTouchCoordinator,
    onCoordinatorActions: (List<BoardTouchAction>) -> Unit,
    keyIdentity: String,
    key: KeySpec,
    prefs: TapwingPrefs,
    shiftState: ShiftState,
    imeActionLabel: KeyActionLabel,
    canSwipeFromKey: Boolean,
    swipeSlopPx: Float,
    cursorStepXPx: Float,
    cursorStepYPx: Float,
    cursorSlopPx: Float,
    backspaceSwipeStartPx: Float,
    backspaceSwipeWordPx: Float,
    isNumpadKey: Boolean = false,
    isNumberRowKey: Boolean = false,
    reduceAnimations: Boolean = false,
    onCenterMeasured: (Float, Float) -> Unit,
    onPressStateChanged: (Boolean, Float, Float) -> Unit,
    onKeySound: () -> Unit,
    onPress: (String) -> Unit,
    onLongPress: (Float, Float, Float, Float) -> Unit,
    onAlternateDrag: (Float, Float) -> Unit,
    onAlternateRelease: () -> Unit,
    onSwipeStart: (Float, Float) -> Unit,
    onSwipeMove: (Float, Float) -> Unit,
    onSwipeFinish: () -> Unit,
    onSwipeCancel: () -> Unit,
    onCursorMove: (Int, Int) -> Unit,
    onTrackpadModeChanged: (Boolean) -> Unit,
    onSwipeBackspaceWord: () -> Unit,
    onSwipeBackspaceEnd: () -> Unit = {},
    onSwipeBackspaceSelectDelta: ((Int) -> Unit)? = null,
    onSwipeBackspaceCommit: (() -> Unit)? = null,
    onHoldBackspaceChar: (() -> Unit)? = null,
    nextCharWeightsProvider: () -> Map<Char, Float> = { emptyMap() }
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val scope = gestureScope
    var pressed by remember(keyIdentity) { mutableStateOf(false) }
    val bounds = remember(keyIdentity) { KeyBounds() }

    // Keep fresh lambdas & state inside rememberUpdatedState so pointerInput NEVER restarts mid-touch!
    val currentKey by rememberUpdatedState(key)
    val currentPrefs by rememberUpdatedState(prefs)
    val currentShift by rememberUpdatedState(shiftState)
    val currentCanSwipe by rememberUpdatedState(canSwipeFromKey)
    val currentOnCoordinatorActions by rememberUpdatedState(onCoordinatorActions)
    val currentOnPress by rememberUpdatedState(onPress)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnAltDrag by rememberUpdatedState(onAlternateDrag)
    val currentOnAltRelease by rememberUpdatedState(onAlternateRelease)
    val currentOnPressChanged by rememberUpdatedState(onPressStateChanged)
    val currentOnKeySound by rememberUpdatedState(onKeySound)
    val currentOnSwipeStart by rememberUpdatedState(onSwipeStart)
    val currentOnSwipeMove by rememberUpdatedState(onSwipeMove)
    val currentOnSwipeFinish by rememberUpdatedState(onSwipeFinish)
    val currentOnSwipeCancel by rememberUpdatedState(onSwipeCancel)
    val currentOnCursorMove by rememberUpdatedState(onCursorMove)
    val currentOnTrackpadModeChanged by rememberUpdatedState(onTrackpadModeChanged)
    val currentOnSwipeBackspaceWord by rememberUpdatedState(onSwipeBackspaceWord)
    val currentOnSwipeBackspaceEnd by rememberUpdatedState(onSwipeBackspaceEnd)
    val currentOnSwipeBackspaceSelectDelta by rememberUpdatedState(onSwipeBackspaceSelectDelta)
    val currentOnSwipeBackspaceCommit by rememberUpdatedState(onSwipeBackspaceCommit)
    val currentOnHoldBackspaceChar by rememberUpdatedState(onHoldBackspaceChar)
    val currentNextCharWeightsProvider by rememberUpdatedState(nextCharWeightsProvider)

    val pressScale by animateFloatAsState(
        targetValue = if (pressed) (if (kbColors.appleLiquidGlass) 0.945f else 0.972f) else 1f,
        animationSpec = if (reduceAnimations) {
            snap()
        } else {
            com.tapwing.keyboard.ui.theme.TapwingMotion.keyPress<Float>()
        },
        label = "keyPressScale"
    )

    val isActionKey = key.type == KeyActionType.ENTER
    val isModifierKey = key.type in MODIFIER_KEY_TYPES

    val targetCornerRadiusDp = computeKeyCornerRadiusDp(
        pressed = pressed,
        isNumpadKey = isNumpadKey,
        roundedExpressiveKeys = prefs.roundedExpressiveKeys,
        appleLiquidGlass = kbColors.appleLiquidGlass
    ).dp
    val animatedCornerRadius by animateDpAsState(
        targetValue = targetCornerRadiusDp,
        animationSpec = if (reduceAnimations) {
            snap()
        } else {
            com.tapwing.keyboard.ui.theme.TapwingMotion.keyPress<androidx.compose.ui.unit.Dp>()
        },
        label = "keyMorphRadius"
    )
    val cornerShape: Shape = RoundedCornerShape(animatedCornerRadius)

    val bgTarget = when {
        pressed && isActionKey -> kbColors.keyPressed
        isActionKey -> kbColors.enterKeySurface
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.CAPS_LOCK -> kbColors.actionSurface
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.ONCE -> kbColors.modifierSurface
        pressed -> kbColors.keyPressed
        key.type == KeyActionType.SPACE -> kbColors.spacebarSurface
        isModifierKey -> kbColors.modifierSurface
        else -> kbColors.keySurface
    }

    val bgColor by animateColorAsState(
        targetValue = bgTarget,
        animationSpec = if (reduceAnimations) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessHigh
            )
        },
        label = "keyBg"
    )

    val fgColor = when {
        isActionKey -> kbColors.enterKeyText
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.CAPS_LOCK -> kbColors.actionText
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.ONCE -> if (kbColors.isDark) Color(0xFFF0F3FC) else kbColors.actionSurface
        isModifierKey -> kbColors.modifierText
        else -> kbColors.keyText
    }

    val border: BorderStroke? = remember(prefs.highContrastKeys, kbColors.appleLiquidGlass, kbColors.keyGlassHighlight, kbColors.keyBorder, kbColors.isDark, prefs.showKeyBorders, isActionKey) {
        when {
            prefs.highContrastKeys -> BorderStroke(1.25.dp, kbColors.keyBorder)
            kbColors.appleLiquidGlass -> BorderStroke(
                width = 0.75.dp,
                brush = Brush.verticalGradient(
                    listOf(kbColors.keyGlassHighlight, kbColors.keyBorder)
                )
            )
            prefs.showKeyBorders && !isActionKey -> {
                val borderColor = if (kbColors.keyBorder.alpha > 0f) {
                    kbColors.keyBorder
                } else if (kbColors.isDark) {
                    Color(0x1FFFFFFF)
                } else {
                    Color(0x18000000)
                }
                BorderStroke(0.5.dp, borderColor)
            }
            else -> null
        }
    }
    val glassOverlayBrush = remember(kbColors.appleLiquidGlass, kbColors.isDark) {
        if (kbColors.appleLiquidGlass) {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (kbColors.isDark) 0.08f else 0.25f),
                    Color.Transparent
                )
            )
        } else null
    }

    val displayText = if (key.type == KeyActionType.CHAR) {
        applyShiftCase(key.label, shiftState, prefs.activeLocale)
    } else {
        key.label
    }

    val isDeLocale = KeyboardLocales.baseLang(prefs.activeLocale) == "de"
    val a11yDescription = when (key.type) {
        KeyActionType.SPACE -> if (isDeLocale) "Leertaste" else "Space"
        KeyActionType.SHIFT -> if (isDeLocale) "Umschalttaste" else "Shift"
        KeyActionType.BACKSPACE -> if (isDeLocale) "Löschen" else "Backspace"
        KeyActionType.EMOJI_PANEL -> "Emoji"
        KeyActionType.SYMBOLS_TOGGLE, KeyActionType.SYMBOLS_EXT_TOGGLE ->
            if (isDeLocale) "Symbole $displayText" else "Symbols $displayText"
        KeyActionType.NUMPAD_TOGGLE -> if (isDeLocale) "Ziffernblock" else "Number pad"
        KeyActionType.ENTER -> when (imeActionLabel) {
            KeyActionLabel.SEARCH -> if (isDeLocale) "Suchen" else "Search"
            KeyActionLabel.SEND -> if (isDeLocale) "Senden" else "Send"
            KeyActionLabel.DONE -> if (isDeLocale) "Fertig" else "Done"
            KeyActionLabel.NEXT -> if (isDeLocale) "Weiter" else "Next"
            KeyActionLabel.PREVIOUS -> if (isDeLocale) "Zurück" else "Previous"
            KeyActionLabel.GO -> if (isDeLocale) "Los" else "Go"
            KeyActionLabel.ENTER -> if (isDeLocale) "Eingabe" else "Enter"
        }
        KeyActionType.COMMA -> if (isDeLocale) "Komma" else "Comma"
        KeyActionType.PERIOD -> if (isDeLocale) "Punkt" else "Period"
        else -> displayText
    }
    val a11yStateDescription = if (key.type == KeyActionType.SHIFT) {
        when (shiftState) {
            ShiftState.CAPS_LOCK -> if (isDeLocale) "Feststelltaste aktiv" else "Caps Lock on"
            ShiftState.ONCE -> if (isDeLocale) "Aktiv" else "On"
            ShiftState.OFF -> null
        }
    } else null

    // Key pointerInput ONLY on keyIdentity (never on shiftState or prefs!), so taps never get dropped or stuck!
    val touchModifier = when (key.type) {
        KeyActionType.SPACE -> Modifier.pointerInput(keyIdentity) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pid: PointerId = down.id
                pressed = true
                currentOnCoordinatorActions(touchCoordinator.flushPendingRollover())
                if (currentPrefs.hapticFeedback) {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                currentOnKeySound()
                val tracker = SpacebarTrackpadTracker(
                    horizontalStepPx = cursorStepXPx,
                    verticalStepPx = cursorStepYPx,
                    activationSlopPx = cursorSlopPx,
                    requireHorizontalDominance = true
                )
                var lastX = down.position.x
                var lastY = down.position.y
                var lastTimeMs = down.uptimeMillis
                var announcedCursorMode = false

                // Holding the spacebar never switches language (that only
                // happens in Settings / via the globe key). Holding and
                // sliding left/right only moves the cursor; a plain tap
                // inserts a space.
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pid } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - lastX
                        val dy = change.position.y - lastY
                        val dtMs = (change.uptimeMillis - lastTimeMs).coerceAtLeast(1L)
                        lastX = change.position.x
                        lastY = change.position.y
                        lastTimeMs = change.uptimeMillis

                        val step = tracker.onDragDelta(dx, dy, dtMs = dtMs)
                        if (tracker.isQuickHorizontalSwiping) {
                            if (!announcedCursorMode) {
                                announcedCursorMode = true
                                currentOnTrackpadModeChanged(true)
                            }
                        }
                        if (step.hasMovement) {
                            currentOnCursorMove(step.dx, 0)
                            if (currentPrefs.hapticFeedback) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                        if (tracker.isQuickHorizontalSwiping) {
                            change.consume()
                        }
                    }
                    if (!tracker.isQuickHorizontalSwiping) {
                        currentOnPress(" ")
                    }
                } finally {
                    if (announcedCursorMode) {
                        currentOnTrackpadModeChanged(false)
                    }
                    tracker.reset()
                    pressed = false
                }
            }
        }

        KeyActionType.BACKSPACE -> Modifier.pointerInput(keyIdentity) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pid: PointerId = down.id
                pressed = true
                currentOnCoordinatorActions(touchCoordinator.flushPendingRollover())
                if (currentPrefs.hapticFeedback) {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                currentOnKeySound()
                var triggeredRepeatOrSwipe = false
                var isHoldRepeating = false
                var usedWordSwipe = false
                var usedSelectionSwipe = false
                val startX = down.position.x
                val startY = down.position.y
                var anchorX = down.position.x
                val holdJob: Job = scope.launch {
                    delay(320L)
                    triggeredRepeatOrSwipe = true
                    isHoldRepeating = true
                    var repeats = 0
                    while (true) {
                        if (repeats >= 15) {
                            usedWordSwipe = true
                            currentOnSwipeBackspaceWord()
                        } else {
                            val holdHandler = currentOnHoldBackspaceChar
                            if (holdHandler != null) {
                                usedWordSwipe = true
                                holdHandler()
                            } else {
                                currentOnPress("")
                            }
                        }
                        if (currentPrefs.hapticFeedback) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        repeats++
                        delay(if (repeats >= 15) 95L else if (repeats > 10) 34L else 55L)
                    }
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pid } ?: break
                        if (!change.pressed) break
                        if (currentPrefs.swipeBackspaceDeleteWord && !isHoldRepeating) {
                            val selectDeltaCb = currentOnSwipeBackspaceSelectDelta
                            if (!usedWordSwipe && !usedSelectionSwipe) {
                                val totalDx = change.position.x - startX
                                val totalDy = change.position.y - startY
                                if (totalDx <= -backspaceSwipeStartPx &&
                                    kotlin.math.abs(totalDx) >= kotlin.math.abs(totalDy) * 1.4f
                                ) {
                                    holdJob.cancel()
                                    triggeredRepeatOrSwipe = true
                                    anchorX = change.position.x
                                    if (currentPrefs.hapticFeedback) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    if (selectDeltaCb != null) {
                                        usedSelectionSwipe = true
                                        selectDeltaCb(-1)
                                    } else {
                                        usedWordSwipe = true
                                        currentOnSwipeBackspaceWord()
                                    }
                                    change.consume()
                                }
                            } else if (usedSelectionSwipe && selectDeltaCb != null) {
                                val dx = change.position.x - anchorX
                                if (dx <= -backspaceSwipeWordPx) {
                                    anchorX = change.position.x
                                    if (currentPrefs.hapticFeedback) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    selectDeltaCb(-1)
                                    change.consume()
                                } else if (dx >= backspaceSwipeWordPx) {
                                    anchorX = change.position.x
                                    if (currentPrefs.hapticFeedback) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    selectDeltaCb(+1)
                                    change.consume()
                                }
                            } else if (usedWordSwipe) {
                                val dx = change.position.x - anchorX
                                if (dx <= -backspaceSwipeWordPx) {
                                    anchorX = change.position.x
                                    if (currentPrefs.hapticFeedback) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    currentOnSwipeBackspaceWord()
                                    change.consume()
                                }
                            }
                        }
                    }
                    if (!triggeredRepeatOrSwipe) {
                        currentOnPress("")
                    }
                } finally {
                    holdJob.cancel()
                    if (usedSelectionSwipe) {
                        currentOnSwipeBackspaceCommit?.invoke()
                    } else if (usedWordSwipe) {
                        currentOnSwipeBackspaceEnd()
                    }
                    pressed = false
                }
            }
        }

        else -> Modifier.pointerInput(keyIdentity) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val pid: PointerId = down.id
                val startRootX = bounds.leftRoot + down.position.x
                val startRootY = bounds.topRoot + down.position.y
                var lastRootX = startRootX
                var lastRootY = startRootY
                pressed = true
                // Dynamic LM hitbox bias for ambiguous rim taps on letter keys (disabled on password/non-letter)
                val resolvedBox = if (currentKey.type == KeyActionType.CHAR && currentKey.label.length == 1) {
                    val weights = currentNextCharWeightsProvider()
                    if (weights.isNotEmpty()) touchCoordinator.hitTestBiased(startRootX, startRootY, weights) else null
                } else null
                val effectiveKeyId = resolvedBox?.keyId ?: keyIdentity
                val effectiveKey = resolvedBox?.key ?: currentKey
                currentOnCoordinatorActions(
                    touchCoordinator.onPointerDown(pid.value, effectiveKeyId, effectiveKey, startRootX, startRootY)
                )
                if (currentPrefs.hapticFeedback) {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                currentOnKeySound()

                var triggeredLong = false
                var isSwiping = false
                var swipeFinished = false
                var upHandled = false
                val holdJob: Job = scope.launch {
                    if (currentKey.alternates.isNotEmpty()) {
                        delay(currentPrefs.longPressDelayMs.toLong())
                        if (!isSwiping) {
                            triggeredLong = true
                            touchCoordinator.markPointerAltPopup(pid.value)
                            currentOnCoordinatorActions(listOf(BoardTouchAction.HidePreview(pid.value)))
                            if (currentPrefs.hapticFeedback) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            }
                            currentOnLongPress(
                                bounds.leftRoot + bounds.widthPx / 2f,
                                bounds.topRoot,
                                lastRootX,
                                lastRootY
                            )
                        }
                    }
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pid } ?: break
                        val curRootX = bounds.leftRoot + change.position.x
                        val curRootY = bounds.topRoot + change.position.y
                        lastRootX = curRootX
                        lastRootY = curRootY
                        if (!change.pressed) break

                        if (triggeredLong) {
                            currentOnAltDrag(curRootX, curRootY)
                            change.consume()
                        } else if (currentCanSwipe) {
                            val dist = hypot(curRootX - startRootX, curRootY - startRootY)
                            if (!isSwiping && dist > swipeSlopPx) {
                                isSwiping = true
                                holdJob.cancel()
                                touchCoordinator.markPointerSwiping(pid.value)
                                currentOnCoordinatorActions(listOf(BoardTouchAction.HidePreview(pid.value)))
                                currentOnSwipeStart(startRootX, startRootY)
                            }
                            if (isSwiping) {
                                currentOnSwipeMove(curRootX, curRootY)
                                change.consume()
                            }
                        } else {
                            currentOnCoordinatorActions(
                                touchCoordinator.onPointerMove(pid.value, curRootX, curRootY, canSwipe = false)
                            )
                        }
                    }
                    upHandled = true
                    when {
                        isSwiping -> {
                            swipeFinished = true
                            touchCoordinator.onPointerUp(pid.value, lastRootX, lastRootY)
                            currentOnSwipeFinish()
                        }
                        triggeredLong -> {
                            touchCoordinator.onPointerUp(pid.value, lastRootX, lastRootY)
                            currentOnAltRelease()
                        }
                        else -> {
                            currentOnCoordinatorActions(
                                touchCoordinator.onPointerUp(pid.value, lastRootX, lastRootY)
                            )
                        }
                    }
                } finally {
                    holdJob.cancel()
                    pressed = false
                    if (!upHandled) {
                        currentOnCoordinatorActions(touchCoordinator.onPointerCancel(pid.value))
                    }
                    if (isSwiping && !swipeFinished) {
                        currentOnSwipeCancel()
                    }
                }
            }
        }
    }

    val shadowMod = if (kbColors.appleLiquidGlass || (!kbColors.isDark && !isModifierKey && !isActionKey)) {
        val bevelAlpha = when {
            kbColors.appleLiquidGlass && pressed -> 0.14f
            kbColors.appleLiquidGlass -> 0.24f
            else -> 0.14f
        }
        val bevelOffsetDp = if (kbColors.appleLiquidGlass && !pressed) 1.5.dp else 1.dp
        Modifier.drawBehind {
            val radiusPx = animatedCornerRadius.toPx()
            val yOffsetPx = bevelOffsetDp.toPx()
            drawRoundRect(
                color = Color.Black.copy(alpha = bevelAlpha),
                topLeft = Offset(0f, yOffsetPx),
                size = Size(size.width, size.height),
                cornerRadius = CornerRadius(radiusPx, radiusPx)
            )
        }
    } else Modifier

    val largeLabels = prefs.largeKeyLabels
    val iconSize = if (largeLabels) 23.dp else 20.dp

    // Gapless hitbox wrapper: pointerInput covers the full cell including spacing so fast taps between keys never miss!
    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = a11yDescription
                if (a11yStateDescription != null) {
                    stateDescription = a11yStateDescription
                }
                onClick(label = a11yDescription) {
                    if (currentPrefs.hapticFeedback) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    currentOnKeySound()
                    val output = if (currentKey.type == KeyActionType.CHAR) {
                        applyShiftCase(currentKey.output, currentShift, currentPrefs.activeLocale)
                    } else {
                        currentKey.output
                    }
                    currentOnPress(output)
                    true
                }
            }
            .onGloballyPositioned {
                val pos = it.positionInRoot()
                bounds.leftRoot = pos.x
                bounds.topRoot = pos.y
                bounds.widthPx = it.size.width.toFloat()
                bounds.heightPx = it.size.height.toFloat()
                touchCoordinator.registerHitbox(
                    KeyHitbox(
                        keyId = keyIdentity,
                        key = currentKey,
                        left = pos.x,
                        top = pos.y,
                        right = pos.x + it.size.width.toFloat(),
                        bottom = pos.y + it.size.height.toFloat()
                    )
                )
                onCenterMeasured(pos.x + it.size.width / 2f, pos.y + it.size.height / 2f)
            }
            .then(touchModifier)
            .padding(
                start = innerPaddingHorizontal + extraStartPadding,
                end = innerPaddingHorizontal + extraEndPadding,
                top = innerPaddingVertical,
                bottom = innerPaddingVertical
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .then(shadowMod),
            shape = cornerShape,
            color = bgColor,
            border = border
        ) {
            Box(
                modifier = Modifier
                    .then(
                        if (glassOverlayBrush != null) {
                            Modifier.background(glassOverlayBrush)
                        } else Modifier
                    )
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                if (key.hint != null && key.type == KeyActionType.CHAR) {
                    Text(
                        text = key.hint,
                        color = kbColors.keyHintText,
                        fontSize = if (largeLabels) 10.5.sp else 9.sp,
                        lineHeight = if (largeLabels) 11.sp else 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 2.dp)
                    )
                }

                when (key.type) {
                    KeyActionType.SHIFT -> ShiftArrowGlyph(
                        shiftState = shiftState,
                        tint = fgColor,
                        size = if (largeLabels) 22.dp else 19.dp
                    )
                    KeyActionType.BACKSPACE -> Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Backspace,
                        contentDescription = null,
                        tint = fgColor,
                        modifier = Modifier.size(iconSize)
                    )
                    KeyActionType.EMOJI_PANEL -> Icon(
                        imageVector = Icons.Outlined.SentimentSatisfied,
                        contentDescription = null,
                        tint = fgColor,
                        modifier = Modifier.size(if (largeLabels) 23.dp else 21.dp)
                    )
                    KeyActionType.ENTER -> {
                        val icon = when (imeActionLabel) {
                            KeyActionLabel.SEARCH -> Icons.Rounded.Search
                            KeyActionLabel.SEND -> Icons.AutoMirrored.Rounded.Send
                            KeyActionLabel.DONE -> Icons.Rounded.Check
                            KeyActionLabel.NEXT, KeyActionLabel.GO -> Icons.AutoMirrored.Rounded.ArrowForward
                            KeyActionLabel.PREVIOUS -> Icons.AutoMirrored.Rounded.ArrowBack
                            KeyActionLabel.ENTER -> Icons.AutoMirrored.Rounded.KeyboardReturn
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(if (largeLabels) 24.dp else 21.dp)
                        )
                    }
                    KeyActionType.SPACE -> {
                        if (prefs.showSpacebarLanguageLabel || key.label == "␣") {
                            Text(
                                text = displayText,
                                color = kbColors.keyHintText,
                                fontSize = if (largeLabels) 13.5.sp else 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        } else {
                            Spacer(Modifier.size(1.dp))
                        }
                    }
                    KeyActionType.SYMBOLS_TOGGLE, KeyActionType.SYMBOLS_EXT_TOGGLE -> Text(
                        text = displayText,
                        color = fgColor,
                        fontSize = if (largeLabels) 14.5.sp else 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    KeyActionType.NUMPAD_TOGGLE -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "12",
                            color = fgColor,
                            fontSize = if (largeLabels) 11.sp else 10.sp,
                            lineHeight = if (largeLabels) 11.sp else 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "34",
                            color = fgColor,
                            fontSize = if (largeLabels) 11.sp else 10.sp,
                            lineHeight = if (largeLabels) 11.sp else 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    else -> Text(
                        text = displayText,
                        color = fgColor,
                        fontSize = when {
                            isNumpadKey && largeLabels -> 27.sp
                            isNumpadKey -> 24.sp
                            isNumberRowKey && largeLabels -> 22.sp
                            isNumberRowKey -> 20.sp
                            largeLabels -> 24.sp
                            else -> 22.sp
                        },
                        fontWeight = if (isNumpadKey || largeLabels) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.padding(
                            top = if (key.hint != null && key.type == KeyActionType.CHAR) 7.dp else 0.dp
                        )
                    )
                }
            }
        }
    }
}

internal data class ShiftGlyphVisual(
    val filled: Boolean,
    val showCapsLockBar: Boolean
)

internal fun resolveShiftGlyphVisual(shiftState: ShiftState): ShiftGlyphVisual = when (shiftState) {
    ShiftState.OFF -> ShiftGlyphVisual(filled = false, showCapsLockBar = false)
    ShiftState.ONCE -> ShiftGlyphVisual(filled = true, showCapsLockBar = false)
    ShiftState.CAPS_LOCK -> ShiftGlyphVisual(filled = true, showCapsLockBar = true)
}

@Composable
private fun ShiftArrowGlyph(
    shiftState: ShiftState,
    tint: Color,
    size: androidx.compose.ui.unit.Dp
) {
    val visual = resolveShiftGlyphVisual(shiftState)
    val filled = visual.filled
    val capsLock = visual.showCapsLockBar
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val arrowBottom = if (capsLock) h * 0.72f else h * 0.84f
        val arrowTop = if (capsLock) h * 0.08f else h * 0.14f
        val wingY = arrowTop + (arrowBottom - arrowTop) * 0.54f
        val stemHalf = w * 0.19f
        val cx = w * 0.5f

        val path = Path().apply {
            moveTo(cx, arrowTop)
            lineTo(w * 0.88f, wingY)
            lineTo(cx + stemHalf, wingY)
            lineTo(cx + stemHalf, arrowBottom)
            lineTo(cx - stemHalf, arrowBottom)
            lineTo(cx - stemHalf, wingY)
            lineTo(w * 0.12f, wingY)
            close()
        }
        if (filled) {
            drawPath(path = path, color = tint)
        } else {
            drawPath(
                path = path,
                color = tint,
                style = Stroke(
                    width = 1.85.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
        if (capsLock) {
            val barY = h * 0.90f
            drawLine(
                color = tint,
                start = Offset(w * 0.24f, barY),
                end = Offset(w * 0.76f, barY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

internal fun computeKeyCornerRadiusDp(
    pressed: Boolean,
    isNumpadKey: Boolean,
    roundedExpressiveKeys: Boolean,
    appleLiquidGlass: Boolean
): Float = when {
    appleLiquidGlass -> if (pressed) 12f else 22f
    // Pixelboard Material 3 Expressive: every key is a full stadium/pill at rest,
    // easing smoothly to 14dp on press.
    roundedExpressiveKeys -> if (pressed) 14f else 28f
    isNumpadKey -> if (pressed) 7f else 11f
    else -> if (pressed) 3.5f else 6f
}

internal fun computeRowHeightForIndexDp(
    rowHeightDp: Float,
    @Suppress("UNUSED_PARAMETER") rowIndex: Int,
    @Suppress("UNUSED_PARAMETER") showNumberRow: Boolean,
    @Suppress("UNUSED_PARAMETER") layoutPage: KeyboardLayoutPage
): Float {
    // PixelBoard/Gboard-style: every row has the same height, including the
    // number row (no shrunken first row).
    return rowHeightDp
}

internal data class KeyboardGridMetrics(
    val totalGridHeightDp: Float,
    val rowSlotHeightDp: Float,
    val keyInnerPaddingVerticalDp: Float,
    val keyVisualHeightDp: Float
)

internal fun computeKeyboardGridMetrics(
    presetRowHeightDp: Int,
    scalePercent: Int,
    showNumberRow: Boolean,
    roundedExpressiveKeys: Boolean,
    activeRowCount: Int,
    screenWidthDp: Int = 400,
    screenHeightDp: Int = 800
): KeyboardGridMetrics {
    val referenceRowCount = if (showNumberRow) 5 else 4
    val referenceRowGapDp = if (showNumberRow) 5f else 6f
    val referenceRowHeightDp = computeScaledRowHeightDp(
        presetRowHeightDp = presetRowHeightDp,
        scalePercent = scalePercent,
        showNumberRow = showNumberRow,
        isNumpadPage = false,
        screenWidthDp = screenWidthDp,
        screenHeightDp = screenHeightDp,
        rowCount = referenceRowCount,
        rowGapDp = referenceRowGapDp
    )
    val referenceSlotHeightDp = referenceRowHeightDp + referenceRowGapDp
    val totalGridHeightDp = referenceRowCount * referenceSlotHeightDp
    val safeActiveRows = activeRowCount.coerceAtLeast(1)
    val rowSlotHeightDp = totalGridHeightDp / safeActiveRows
    val baseInnerPaddingVerticalDp = if (roundedExpressiveKeys) 2.5f else referenceRowGapDp / 2f
    val extraSlotPerRowDp = (rowSlotHeightDp - referenceSlotHeightDp).coerceAtLeast(0f)
    // Pixelboard-style: keep total height identical when switching from 5-row LETTERS
    // to 4-row ?123 / =\< / NUMPAD by turning ~85% of the extra slot height into
    // larger vertical spacing (Abstände) while keeping key pills balanced and natural.
    val keyInnerPaddingVerticalDp = baseInnerPaddingVerticalDp + (extraSlotPerRowDp * 0.85f) / 2f
    val keyVisualHeightDp = (rowSlotHeightDp - 2f * keyInnerPaddingVerticalDp).coerceAtLeast(24f)
    return KeyboardGridMetrics(
        totalGridHeightDp = totalGridHeightDp,
        rowSlotHeightDp = rowSlotHeightDp,
        keyInnerPaddingVerticalDp = keyInnerPaddingVerticalDp,
        keyVisualHeightDp = keyVisualHeightDp
    )
}

internal fun computeScaledRowHeightDp(
    presetRowHeightDp: Int,
    scalePercent: Int,
    showNumberRow: Boolean,
    isNumpadPage: Boolean,
    screenWidthDp: Int = 400,
    screenHeightDp: Int = 800,
    rowCount: Int = if (showNumberRow && !isNumpadPage) 5 else 4,
    rowGapDp: Float = if (showNumberRow && !isNumpadPage) 5f else 6f
): Float {
    // Same base height with and without the number row: all rows equal,
    // exactly like PixelBoard/Gboard (the number row is a full row).
    val baseDp = when {
        isNumpadPage -> 54f
        else -> 48f
    }
    val scaleFactor = (scalePercent / 100f) * (presetRowHeightDp / 48f)
    var heightDp = (baseDp * scaleFactor).coerceIn(33f, 74f)
    // Landscape cap: keep total keyboard grid compact (<= 46% of screen height) so text field remains visible
    if (screenWidthDp > screenHeightDp && screenHeightDp > 0 && rowCount > 0) {
        val maxGridHeightDp = screenHeightDp * 0.46f
        val maxRowHeight = (maxGridHeightDp / rowCount) - rowGapDp
        if (maxRowHeight > 0f) {
            heightDp = minOf(heightDp, maxRowHeight.coerceAtLeast(30f))
        }
    }
    return heightDp
}

internal fun shouldUseSplitKeyboard(
    mode: SplitKeyboardMode,
    smallestScreenWidthDp: Int,
    isOneHanded: Boolean,
    isNumpad: Boolean
): Boolean {
    if (isNumpad || isOneHanded) return false
    return when (mode) {
        SplitKeyboardMode.OFF -> false
        SplitKeyboardMode.ALWAYS -> true
        SplitKeyboardMode.AUTO -> smallestScreenWidthDp >= 600
    }
}

internal fun splitKeyboardRow(row: List<KeySpec>): List<List<KeySpec>> {
    val spaceIdx = row.indexOfFirst { it.type == KeyActionType.SPACE }
    if (spaceIdx >= 0) {
        val spaceKey = row[spaceIdx]
        val left = row.subList(0, spaceIdx) + spaceKey.copy(weight = 1.95f)
        val right = listOf(spaceKey.copy(weight = 1.95f, label = " ")) + row.subList(spaceIdx + 1, row.size)
        return listOf(left, right)
    }
    val splitAt = when {
        row.size >= 10 -> 5
        row.size == 9 && row.first().type == KeyActionType.SHIFT -> 4
        row.size == 9 -> 5
        else -> row.size / 2
    }
    return listOf(row.subList(0, splitAt), row.subList(splitAt, row.size))
}

internal fun applyShiftCase(raw: String, shiftState: ShiftState, locale: String = "en"): String {
    if (shiftState == ShiftState.OFF) return raw
    if (raw == "ß") return "ẞ"
    val javaLocale = java.util.Locale.forLanguageTag(KeyboardLocales.specFor(locale).bcp47Tag)
    return raw.uppercase(javaLocale)
}

private class GridGeometry(
    var coords: androidx.compose.ui.layout.LayoutCoordinates? = null,
    var leftRoot: Float = 0f,
    var topRoot: Float = 0f,
    var widthPx: Float = 0f
)

private class KeyBounds(
    var leftRoot: Float = 0f,
    var topRoot: Float = 0f,
    var widthPx: Float = 0f,
    var heightPx: Float = 0f
)

private data class AlternatePopup(
    val rows: List<List<String>>,
    val origin: KeySpec,
    val selectedRow: Int,
    val selectedCol: Int,
    val defaultRow: Int,
    val defaultCol: Int,
    val leftRootPx: Float,
    val topYRootPx: Float,
    val startXPx: Float,
    val startYPx: Float,
    val hasLeftDeadZone: Boolean = false
) {
    fun selectedChar(): String? = rows.getOrNull(selectedRow)?.getOrNull(selectedCol)
}

internal data class AlternatePopupGrid(
    val rows: List<List<String>>,
    val defaultRow: Int,
    val defaultCol: Int
) {
    val cols: Int get() = rows.maxOfOrNull { it.size } ?: 0
    val defaultChar: String? get() = rows.getOrNull(defaultRow)?.getOrNull(defaultCol)
}

private data class KeyPreviewBubble(
    val keyId: String,
    val char: String,
    val centerXRoot: Float,
    val topYRoot: Float
)

internal fun shouldShowKeyPreview(showKeyPopupPreviewPref: Boolean, isPasswordField: Boolean): Boolean =
    showKeyPopupPreviewPref && !isPasswordField

/**
 * German long-press default (Issue #139): on a German keyboard, holding
 * `a`/`o`/`u`/`s` must pre-select `ä`/`ö`/`ü`/`ß` directly — no swipe,
 * no hint symbol first. Returns null for other keys / locales.
 */
internal fun germanLongPressDefault(label: String, locale: String): String? {
    if (KeyboardLocales.baseLang(locale) != "de") return null
    return when (label.lowercase()) {
        "a" -> "ä"
        "o" -> "ö"
        "u" -> "ü"
        "s" -> "ß"
        else -> null
    }
}

internal fun orderAlternatesForPopup(
    alternates: List<String>,
    hint: String?,
    isRightHalf: Boolean,
    preferredFirst: String? = null
): Pair<List<String>, Int> {
    if (alternates.isEmpty()) return emptyList<String>() to 0
    val ordered = when {
        !preferredFirst.isNullOrEmpty() && preferredFirst in alternates ->
            listOf(preferredFirst) + alternates.filter { it != preferredFirst }
        !hint.isNullOrEmpty() && hint in alternates ->
            listOf(hint) + alternates.filter { it != hint }
        else -> alternates.sortedBy { alt -> if (alt.firstOrNull()?.isLetter() == true) 0 else 1 }
    }
    val items = if (isRightHalf) ordered.reversed() else ordered
    val defaultIndex = if (isRightHalf) items.lastIndex else 0
    return items to defaultIndex
}

/**
 * Builds a 1-row (<= 5 items) or 2-row (> 5 items) accent popup grid matching modern Material 3
 * keyboard layout:
 * - Default umlaut (`ä`/`ö`/`ü`/`ß`) sits in the bottom row directly above the pressed key.
 * - For 3-item popups not on the left edge (e.g. `s` -> `š [ß] ś`), default sits centered.
 * - For > 5 items (e.g. `o` -> top `ō ø œ õ`, bottom `ò ô ó [ö]`), overflow wraps into a clean 2nd row.
 */
internal fun buildAlternatePopupGrid(
    alternates: List<String>,
    hint: String?,
    isRightHalf: Boolean,
    isLeftEdge: Boolean = false,
    preferredFirst: String? = null
): AlternatePopupGrid {
    if (alternates.isEmpty()) return AlternatePopupGrid(emptyList(), 0, 0)
    val ordered = when {
        !preferredFirst.isNullOrEmpty() && preferredFirst in alternates ->
            listOf(preferredFirst) + alternates.filter { it != preferredFirst }
        !hint.isNullOrEmpty() && hint in alternates ->
            listOf(hint) + alternates.filter { it != hint }
        else -> alternates.sortedBy { alt -> if (alt.firstOrNull()?.isLetter() == true) 0 else 1 }
    }
    if (ordered.size <= 5) {
        if (!isRightHalf && !isLeftEdge && ordered.size == 3) {
            return AlternatePopupGrid(
                rows = listOf(listOf(ordered[2], ordered[0], ordered[1])),
                defaultRow = 0,
                defaultCol = 1
            )
        }
        val row = if (isRightHalf) ordered.reversed() else ordered
        val defaultCol = if (isRightHalf) row.lastIndex else 0
        return AlternatePopupGrid(rows = listOf(row), defaultRow = 0, defaultCol = defaultCol)
    }

    val cols = (ordered.size + 1) / 2
    val bottomOrdered = ordered.take(cols)
    val topOrdered = ordered.drop(cols)
    val bottomRow = if (isRightHalf) bottomOrdered.reversed() else bottomOrdered
    val topRow = if (isRightHalf) topOrdered.reversed() else topOrdered
    val defaultCol = if (isRightHalf) bottomRow.lastIndex else 0
    return AlternatePopupGrid(
        rows = listOf(topRow, bottomRow),
        defaultRow = 1,
        defaultCol = defaultCol
    )
}

internal fun computeAlternatePopupGridPosition(
    centerXRoot: Float,
    topYRoot: Float,
    gridLeftRoot: Float,
    gridWidthPx: Float,
    rowCount: Int,
    colCount: Int,
    defaultCol: Int,
    itemWidthPx: Float,
    itemHeightPx: Float,
    containerPaddingPx: Float,
    gapPx: Float,
    edgePx: Float
): Pair<Float, Float> {
    val totalWidth = colCount * itemWidthPx + containerPaddingPx * 2f
    val totalHeight = rowCount * itemHeightPx + containerPaddingPx * 2f
    val minLeft = gridLeftRoot + edgePx
    val maxLeft = (gridLeftRoot + gridWidthPx - totalWidth - edgePx).coerceAtLeast(minLeft)
    val defaultItemCenterOffset = containerPaddingPx + (defaultCol + 0.5f) * itemWidthPx
    val rawLeft = centerXRoot - defaultItemCenterOffset
    val leftRoot = rawLeft.coerceIn(minLeft, maxLeft)
    val topPopupRoot = topYRoot - totalHeight - gapPx
    return leftRoot to topPopupRoot
}

internal fun resolveAlternateDrag2D(
    xRoot: Float,
    yRoot: Float,
    startXRoot: Float,
    startYRoot: Float,
    leftRootPx: Float,
    topRootPx: Float,
    rows: List<List<String>>,
    itemWidthPx: Float,
    itemHeightPx: Float,
    containerPaddingPx: Float,
    deadZonePx: Float,
    defaultRow: Int,
    defaultCol: Int,
    hasLeftDeadZone: Boolean
): Triple<Int, Int, Boolean> {
    if (rows.isEmpty()) return Triple(0, 0, false)
    val dist = hypot(xRoot - startXRoot, yRoot - startYRoot)
    if (dist < deadZonePx) {
        return Triple(defaultRow, defaultCol, hasLeftDeadZone)
    }
    // Dragging clearly downward past the key cancels the alternate popup cleanly (no accidental commit).
    if (yRoot - startYRoot > itemHeightPx * 1.15f) {
        return Triple(-1, -1, true)
    }
    val rowIdx = if (rows.size == 1) {
        0
    } else {
        val dividerY = topRootPx + containerPaddingPx + itemHeightPx
        val draggedUpEnough = (startYRoot - yRoot) > itemHeightPx * 0.65f
        if (yRoot < dividerY || draggedUpEnough) 0 else 1
    }.coerceIn(0, rows.lastIndex)

    val rowSize = rows[rowIdx].size.coerceAtLeast(1)
    val contentX = xRoot - (leftRootPx + containerPaddingPx)
    val colIdx = (contentX / itemWidthPx).toInt().coerceIn(0, rowSize - 1)
    return Triple(rowIdx, colIdx, true)
}

internal fun computeAlternatePopupPosition(
    centerXRoot: Float,
    topYRoot: Float,
    gridLeftRoot: Float,
    gridWidthPx: Float,
    itemCount: Int,
    itemWidthPx: Float,
    containerPaddingPx: Float,
    popupHeightPx: Float,
    gapPx: Float,
    edgePx: Float,
    isRightHalf: Boolean
): Pair<Float, Float> {
    val totalWidth = itemCount * itemWidthPx + containerPaddingPx * 2f
    val minLeft = gridLeftRoot + edgePx
    val maxLeft = (gridLeftRoot + gridWidthPx - totalWidth - edgePx).coerceAtLeast(minLeft)
    val defaultItemCenterOffset = if (isRightHalf) {
        containerPaddingPx + (itemCount - 0.5f) * itemWidthPx
    } else {
        containerPaddingPx + 0.5f * itemWidthPx
    }
    val rawLeft = centerXRoot - defaultItemCenterOffset
    val leftRoot = rawLeft.coerceIn(minLeft, maxLeft)
    val topPopupRoot = topYRoot - popupHeightPx - gapPx
    return leftRoot to topPopupRoot
}

internal fun resolveAlternateDragIndex(
    xRoot: Float,
    startXRoot: Float,
    leftRootPx: Float,
    itemCount: Int,
    itemWidthPx: Float,
    containerPaddingPx: Float,
    deadZonePx: Float,
    defaultIndex: Int,
    hasLeftDeadZone: Boolean
): Pair<Int, Boolean> {
    if (itemCount <= 0) return 0 to false
    val inDeadZone = kotlin.math.abs(xRoot - startXRoot) < deadZonePx
    if (inDeadZone) {
        return defaultIndex to hasLeftDeadZone
    }
    val contentX = xRoot - (leftRootPx + containerPaddingPx)
    val idx = (contentX / itemWidthPx).toInt().coerceIn(0, itemCount - 1)
    return idx to true
}
