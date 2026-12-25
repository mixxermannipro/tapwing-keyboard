// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key as composeKey
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapwing.keyboard.data.OneHandedMode
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.TapwingKeyboardColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.hypot

/**
 * Renders the interactive key grid and isolated touch/preview overlays.
 *
 * Stability contract (audited under Kotlin 2.5 Strong Skipping Mode, Issue #363):
 * - No `@Immutable`/`@Stable` types are declared in this file.
 * - `rows` is cached via `remember` on scalar/enum keys so each `KeySpec` (`@Immutable`,
 *   small bounded `alternates: List<String>`) keeps instance identity across recompositions
 *   and short-circuits `data class.equals()` at `this === other`.
 * - `nextCharWeightsProvider` is read only on pointer down, and `swipeTrail` /
 *   `activePreviews` are snapshot collections read inside isolated overlay scopes.
 * - `TapwingPrefs` is `@Immutable` externally (bounded collections); do not pass larger
 *   unbounded collections via `@Immutable` wrappers here.
 */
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
    onSwipeBackspaceCancel: (() -> Unit)? = null,
    onHoldBackspaceChar: (() -> Boolean)? = null,
    editorGeneration: Long = 0L,
    onAltPopupVisibilityChanged: (Boolean) -> Unit = {},
    nextCharWeightsProvider: () -> Map<Char, Float> = { emptyMap() },
    @Suppress("UNUSED_PARAMETER") onSwitchLanguage: () -> Unit,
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
    // Keep trackpad state inside State holders so sliding the spacebar or toggling
    // cursor mode never recomposes the 45-key grid (Issue #360).
    val trackpadModeActiveState = remember { mutableStateOf(false) }
    val trackpadLastDirXState = remember { mutableIntStateOf(0) }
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
    val currentOnKeyPress by rememberUpdatedState(onKeyPress)
    val currentRawLayoutPage by rememberUpdatedState(layoutPage)
    val currentOnAltPopupVisibilityChanged by rememberUpdatedState(onAltPopupVisibilityChanged)
    val lastSwipePreviewMsHolder = remember { longArrayOf(0L) }

    // Observe visibility transitions via snapshotFlow so dragging across alternate
    // characters never recomposes the entire KeyboardGrid (Issue #360).
    LaunchedEffect(altPopupState) {
        snapshotFlow { altPopupState.value != null }
            .distinctUntilChanged()
            .collect { visible -> currentOnAltPopupVisibilityChanged(visible) }
    }

    val isNumpadPage = effectiveLayoutPage == KeyboardLayoutPage.NUMPAD || effectiveLayoutPage == KeyboardLayoutPage.PHONE_PAD
    val currentIsNumpadPage by rememberUpdatedState(isNumpadPage)

    // Single stable provider shared by every key: reads the latest
    // password/layout state and the non-snapshot weights holder, so the
    // grid does not invalidate when suggestion weights change.
    val stableNextCharWeightsProvider: () -> Map<Char, Float> = remember {
        {
            if (currentIsPasswordField || currentLayoutPage != KeyboardLayoutPage.LETTERS) {
                emptyMap()
            } else {
                nextCharWeightsProvider()
            }
        }
    }

    // Hoisted out of rows.forEachIndexed: one remembered handler for all
    // keys instead of a fresh lambda per row on every recomposition. It only
    // captures rememberUpdatedState holders and State objects, so it stays
    // stable for the lifetime of this grid.
    val dispatchActions: (List<BoardTouchAction>) -> Unit = remember {
        { actions ->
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
                        currentOnKeyPress(action.key, output)
                    }
                    is BoardTouchAction.ModifierChordStarted -> {
                        when (action.key.type) {
                            KeyActionType.SHIFT -> shiftChordActive = true
                            KeyActionType.SYMBOLS_TOGGLE -> {
                                if (currentRawLayoutPage == KeyboardLayoutPage.LETTERS) {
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
                        if (action.key.type == KeyActionType.CHAR && !currentIsNumpadPage &&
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
    }

    val config = LocalConfiguration.current

    LaunchedEffect(
        layoutPage,
        prefs.activeLocale,
        prefs.showNumberRow,
        prefs.showGermanUmlautKeys,
        isPasswordField,
        editorGeneration,
        config.orientation
    ) {
        activePreviews.clear()
        altPopupState.value = null
        touchCoordinator.reset()
        shiftChordActive = false
        symbolsChordActive = false
        trackpadModeActiveState.value = false
        trackpadLastDirXState.intValue = 0
        isSwipingActiveState.value = false
        swipeTrail.clear()
        keyCenterMap.clear()
    }
    val gridMetrics = computeKeyboardGridMetrics(
        presetRowHeightDp = prefs.keyboardHeight.rowHeightDp,
        scalePercent = prefs.keyboardScalePercent,
        showNumberRow = prefs.showNumberRow,
        roundedExpressiveKeys = prefs.roundedExpressiveKeys,
        activeRowCount = rows.size,
        screenWidthDp = config.screenWidthDp,
        screenHeightDp = config.screenHeightDp
    )

    val isSplitActive = shouldUseSplitKeyboard(
        mode = prefs.splitKeyboardMode,
        smallestScreenWidthDp = config.smallestScreenWidthDp,
        isOneHanded = prefs.oneHandedMode != OneHandedMode.OFF,
        isNumpad = isNumpadPage
    )
    val splitCenterGap = if (config.screenWidthDp >= 720) 108.dp else 72.dp

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (prefs.oneHandedMode == OneHandedMode.RIGHT) {
            OneHandedSideRail(onSwapSide = onToggleOneHandedSide, onExpand = onExitOneHanded)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .onGloballyPositioned {
                    val pos = it.positionInRoot()
                    val width = it.size.width.toFloat()
                    if (gridGeometry.leftRoot != pos.x) gridGeometry.leftRoot = pos.x
                    if (gridGeometry.topRoot != pos.y) gridGeometry.topRoot = pos.y
                    if (gridGeometry.widthPx != width) gridGeometry.widthPx = width
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 3.dp, vertical = 2.dp)
            ) {
                rows.forEachIndexed { rowIndex, row ->
                    composeKey(keyboardRowIdentity(rowIndex, rows.size)) {
                    val isNumberRow = rowIndex == 0 && prefs.showNumberRow && effectiveLayoutPage == KeyboardLayoutPage.LETTERS
                    val isIndentedAlphaRow = !isSplitActive && !isNumpadPage && row.size == 9 && row.first().type == KeyActionType.CHAR
                    val renderRowKeys = remember(row, isSplitActive) {
                        if (isSplitActive) splitKeyboardRow(row) else listOf(row)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                                    val keyIdentity = keyboardKeyIdentity(
                                        effectiveLayoutPage = effectiveLayoutPage,
                                        rowIndex = rowIndex,
                                        totalRows = rows.size,
                                        halfIdx = halfIdx,
                                        keyIdx = keyIdx,
                                        keySpec = keySpec
                                    )
                                    val isLeftIndentedEdge = isIndentedAlphaRow && halfIdx == 0 && keyIdx == 0
                                    val isRightIndentedEdge = isIndentedAlphaRow &&
                                        halfIdx == renderRowKeys.lastIndex &&
                                        keyIdx == halfKeys.lastIndex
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
                                                    val localX = cx - gridGeometry.leftRoot
                                                    val localY = cy - gridGeometry.topRoot
                                                    val prev = keyCenterMap[keySpec.label]
                                                    if (prev == null || prev.x != localX || prev.y != localY) {
                                                        keyCenterMap[keySpec.label] = KeyCenter(
                                                            char = keySpec.label[0],
                                                            x = localX,
                                                            y = localY
                                                        )
                                                    }
                                                }
                                            },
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
                                                    val gridPopup = buildAlternatePopupGrid(
                                                        alternates = keySpec.alternates,
                                                        hint = keySpec.hint,
                                                        isRightHalf = relX > 0.55f,
                                                        isLeftEdge = relX < 0.16f,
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
                                                val p = altPopupState.value ?: return@ExpressiveKeyCap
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
                                            },
                                            onAlternateRelease = {
                                                val p = altPopupState.value
                                                altPopupState.value = null
                                                val chosen = p?.selectedChar()
                                                if (p != null && chosen != null) {
                                                    onKeyPress(
                                                        p.origin,
                                                        applyShiftCase(chosen, currentShiftState, currentPrefs.activeLocale)
                                                    )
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
                                                        timestampMs = SystemClock.uptimeMillis()
                                                    )
                                                )
                                            },
                                            onSwipeMove = { rx, ry ->
                                                val now = SystemClock.uptimeMillis()
                                                val lx = rx - gridGeometry.leftRoot
                                                val ly = ry - gridGeometry.topRoot
                                                val last = swipeTrail.lastOrNull()
                                                if (last == null || hypot(lx - last.x, ly - last.y) >= 6f || now - last.timestampMs >= 50L) {
                                                    swipeTrail.add(SwipePoint(lx, ly, now))
                                                }
                                                val previewCb = currentOnSwipePreview
                                                if (previewCb != null && swipeTrail.size >= 3 && now - lastSwipePreviewMsHolder[0] >= 75L) {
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
                                                if (trackpadModeActiveState.value && dx != 0) {
                                                    trackpadLastDirXState.intValue = dx
                                                }
                                                onCursorMove(dx, 0)
                                            },
                                            onTrackpadModeChanged = { active ->
                                                trackpadModeActiveState.value = active
                                                if (!active) trackpadLastDirXState.intValue = 0
                                                if (active) {
                                                    activePreviews.clear()
                                                    altPopupState.value = null
                                                }
                                            },
                                            onSwipeBackspaceWord = onDeletePreviousWord,
                                            onSwipeBackspaceEnd = onSwipeBackspaceEnd,
                                            onSwipeBackspaceSelectDelta = onSwipeBackspaceSelectDelta,
                                            onSwipeBackspaceCommit = onSwipeBackspaceCommit,
                                            onSwipeBackspaceCancel = onSwipeBackspaceCancel,
                                            onHoldBackspaceChar = onHoldBackspaceChar,
                                            nextCharWeightsProvider = stableNextCharWeightsProvider
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }

            SpacebarCursorOverlayPill(
                visibleProvider = { trackpadModeActiveState.value },
                dirXProvider = { trackpadLastDirXState.intValue },
                kbColors = kbColors,
                modifier = Modifier.align(Alignment.Center)
            )

            // Isolated smooth Bezier Glide/Swipe trail overlay (never recomposes keys!)
            SwipeTrailOverlay(
                swipeTrail = swipeTrail,
                trailColor = kbColors.actionSurface,
                modifier = Modifier.matchParentSize()
            )

            // Isolated sibling overlays: reading popup/preview state inside these scopes
            // ensures pressing or releasing a key NEVER recomposes the key caps.
            AlternatePopupOverlay(
                altPopupProvider = { altPopupState.value },
                gridGeometry = gridGeometry,
                shiftState = effectiveShiftState,
                activeLocale = prefs.activeLocale,
                kbColors = kbColors
            )

            // KeyboardOverlays.kt is owned by #361; fold trackpadModeActiveState into
            // isSwipingProvider so KeyPreviewOverlay reads it inside its own scope without
            // recomposing KeyboardGrid (same `!isSwiping && !trackpadModeActive` check).
            KeyPreviewOverlay(
                previewProvider = { activePreviews.values.lastOrNull() },
                altPopupProvider = { altPopupState.value },
                isSwipingProvider = { isSwipingActiveState.value || trackpadModeActiveState.value },
                trackpadModeActive = false,
                showKeyPopupPreview = prefs.showKeyPopupPreview,
                isPasswordField = isPasswordField,
                gridGeometry = gridGeometry,
                kbColors = kbColors
            )
        }

        if (prefs.oneHandedMode == OneHandedMode.LEFT) {
            OneHandedSideRail(onSwapSide = onToggleOneHandedSide, onExpand = onExitOneHanded)
        }
    }
}

@Composable
private fun SpacebarCursorOverlayPill(
    visibleProvider: () -> Boolean,
    dirXProvider: () -> Int,
    kbColors: TapwingKeyboardColors,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visibleProvider(),
        enter = fadeIn(tween(100)) + scaleIn(
            initialScale = 0.92f,
            animationSpec = spring(dampingRatio = 0.74f, stiffness = 700f)
        ),
        exit = fadeOut(tween(90)),
        modifier = modifier
    ) {
        val dirX = dirXProvider()
        Surface(
            shape = CircleShape,
            color = kbColors.cardAltSurface.copy(alpha = 0.96f),
            shadowElevation = 8.dp
        ) {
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
}

internal fun keyboardRowIdentity(rowIndex: Int, totalRows: Int): String =
    "ROW_FROM_BOTTOM_${totalRows - 1 - rowIndex}"

internal fun keyboardKeyIdentity(
    effectiveLayoutPage: KeyboardLayoutPage,
    rowIndex: Int,
    totalRows: Int,
    halfIdx: Int,
    keyIdx: Int,
    keySpec: KeySpec
): String = if (keySpec.type == KeyActionType.SYMBOLS_TOGGLE) {
    "KEY_SYMBOLS_TOGGLE_${totalRows - 1 - rowIndex}_${halfIdx}_${keyIdx}"
} else {
    "${effectiveLayoutPage.name}_${rowIndex}_${halfIdx}_${keyIdx}_${keySpec.type.name}_${keySpec.label}"
}
