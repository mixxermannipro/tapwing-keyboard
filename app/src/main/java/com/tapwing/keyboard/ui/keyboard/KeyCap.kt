// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.ui.keyboard

import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

@Composable
internal fun ExpressiveKeyCap(
    modifier: Modifier,
    innerPaddingHorizontal: Dp,
    innerPaddingVertical: Dp,
    extraStartPadding: Dp = 0.dp,
    extraEndPadding: Dp = 0.dp,
    gestureScope: CoroutineScope,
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
    onSwipeBackspaceCancel: (() -> Unit)? = null,
    onHoldBackspaceChar: (() -> Boolean)? = null,
    nextCharWeightsProvider: () -> Map<Char, Float> = { emptyMap() }
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val view = LocalView.current
    val animState = remember(keyIdentity, gestureScope) { KeyPressAnimState(gestureScope) }
    val bounds = remember(keyIdentity) { KeyBounds() }

    // Keep fresh lambdas & state inside rememberUpdatedState so pointerInput NEVER restarts mid-touch!
    val currentKeyState = rememberUpdatedState(key)
    val currentPrefsState = rememberUpdatedState(prefs)
    val currentShiftState = rememberUpdatedState(shiftState)
    val currentCanSwipeState = rememberUpdatedState(canSwipeFromKey)
    val currentReduceAnimationsState = rememberUpdatedState(reduceAnimations)
    val currentOnCoordinatorActionsState = rememberUpdatedState(onCoordinatorActions)
    val currentOnPressState = rememberUpdatedState(onPress)
    val currentOnLongPressState = rememberUpdatedState(onLongPress)
    val currentOnAltDragState = rememberUpdatedState(onAlternateDrag)
    val currentOnAltReleaseState = rememberUpdatedState(onAlternateRelease)
    val currentOnKeySoundState = rememberUpdatedState(onKeySound)
    val currentOnSwipeStartState = rememberUpdatedState(onSwipeStart)
    val currentOnSwipeMoveState = rememberUpdatedState(onSwipeMove)
    val currentOnSwipeFinishState = rememberUpdatedState(onSwipeFinish)
    val currentOnSwipeCancelState = rememberUpdatedState(onSwipeCancel)
    val currentOnCursorMoveState = rememberUpdatedState(onCursorMove)
    val currentOnTrackpadModeChangedState = rememberUpdatedState(onTrackpadModeChanged)
    val currentOnSwipeBackspaceWordState = rememberUpdatedState(onSwipeBackspaceWord)
    val currentOnSwipeBackspaceEndState = rememberUpdatedState(onSwipeBackspaceEnd)
    val currentOnSwipeBackspaceSelectDeltaState = rememberUpdatedState(onSwipeBackspaceSelectDelta)
    val currentOnSwipeBackspaceCommitState = rememberUpdatedState(onSwipeBackspaceCommit)
    val currentOnSwipeBackspaceCancelState = rememberUpdatedState(onSwipeBackspaceCancel)
    val currentOnHoldBackspaceCharState = rememberUpdatedState(onHoldBackspaceChar)
    val currentNextCharWeightsProviderState = rememberUpdatedState(nextCharWeightsProvider)

    val isActionKey = key.type == KeyActionType.ENTER
    val isModifierKey = key.type in MODIFIER_KEY_TYPES

    // Resting/pressed targets depend only on non-frame-rate props; pressed and animated
    // progress are read strictly inside graphicsLayer {} and drawBehind {} below.
    val pressedScale = if (kbColors.appleLiquidGlass) 0.945f else 0.972f
    val restingCornerRadiusDp = computeKeyCornerRadiusDp(
        pressed = false,
        isNumpadKey = isNumpadKey,
        roundedExpressiveKeys = prefs.roundedExpressiveKeys,
        appleLiquidGlass = kbColors.appleLiquidGlass,
        classicRectKeys = prefs.classicRectKeys
    )
    val pressedCornerRadiusDp = computeKeyCornerRadiusDp(
        pressed = true,
        isNumpadKey = isNumpadKey,
        roundedExpressiveKeys = prefs.roundedExpressiveKeys,
        appleLiquidGlass = kbColors.appleLiquidGlass,
        classicRectKeys = prefs.classicRectKeys
    )
    val restingBgColor = when {
        isActionKey -> kbColors.enterKeySurface
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.CAPS_LOCK -> kbColors.actionSurface
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.ONCE -> kbColors.modifierSurface
        key.type == KeyActionType.SPACE -> kbColors.spacebarSurface
        isModifierKey -> kbColors.modifierSurface
        else -> kbColors.keySurface
    }
    val pressedBgColor = when {
        isActionKey -> kbColors.keyPressed
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.CAPS_LOCK -> kbColors.actionSurface
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.ONCE -> kbColors.modifierSurface
        else -> kbColors.keyPressed
    }
    val onPressedChanged: (Boolean) -> Unit = remember(animState) {
        { isPressed ->
            animState.onPressedChanged(
                isPressed = isPressed,
                reduceAnimations = currentReduceAnimationsState.value
            )
        }
    }

    val fgColor = when {
        isActionKey -> kbColors.enterKeyText
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.CAPS_LOCK -> kbColors.actionText
        key.type == KeyActionType.SHIFT && shiftState == ShiftState.ONCE ->
            if (kbColors.isDark) Color(0xFFF0F3FC) else kbColors.actionSurface
        isModifierKey -> kbColors.modifierText
        else -> kbColors.keyText
    }

    val border: BorderStroke? = remember(
        prefs.highContrastKeys,
        kbColors.appleLiquidGlass,
        kbColors.keyGlassHighlight,
        kbColors.keyBorder,
        kbColors.isDark,
        prefs.showKeyBorders,
        isActionKey
    ) {
        when {
            prefs.highContrastKeys -> BorderStroke(1.25.dp, kbColors.keyBorder)
            kbColors.appleLiquidGlass -> BorderStroke(
                width = 0.75.dp,
                brush = Brush.verticalGradient(listOf(kbColors.keyGlassHighlight, kbColors.keyBorder))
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
    val a11yDescription = resolveKeyAccessibilityLabel(key, displayText, imeActionLabel, isDeLocale)
    val a11yStateDescription = if (key.type == KeyActionType.SHIFT) {
        when (shiftState) {
            ShiftState.CAPS_LOCK -> if (isDeLocale) "Feststelltaste aktiv" else "Caps Lock on"
            ShiftState.ONCE -> if (isDeLocale) "Aktiv" else "On"
            ShiftState.OFF -> null
        }
    } else null

    val touchModifier = when (key.type) {
        KeyActionType.SPACE -> Modifier.spacebarTouchModifier(
            keyIdentity = keyIdentity, scope = gestureScope,
            cursorStepXPx = cursorStepXPx,
            cursorStepYPx = cursorStepYPx,
            cursorSlopPx = cursorSlopPx,
            view = view,
            touchCoordinator = touchCoordinator,
            currentPrefs = currentPrefsState,
            currentOnCoordinatorActions = currentOnCoordinatorActionsState,
            currentOnKeySound = currentOnKeySoundState,
            currentOnCursorMove = currentOnCursorMoveState,
            currentOnTrackpadModeChanged = currentOnTrackpadModeChangedState,
            currentOnPress = currentOnPressState,
            onPressedChanged = onPressedChanged
        )
        KeyActionType.BACKSPACE -> Modifier.backspaceTouchModifier(
            keyIdentity = keyIdentity,
            scope = gestureScope,
            backspaceSwipeStartPx = backspaceSwipeStartPx,
            backspaceSwipeWordPx = backspaceSwipeWordPx,
            view = view,
            touchCoordinator = touchCoordinator,
            currentPrefs = currentPrefsState,
            currentOnCoordinatorActions = currentOnCoordinatorActionsState,
            currentOnKeySound = currentOnKeySoundState,
            currentOnPress = currentOnPressState,
            currentOnSwipeBackspaceWord = currentOnSwipeBackspaceWordState,
            currentOnSwipeBackspaceEnd = currentOnSwipeBackspaceEndState,
            currentOnSwipeBackspaceSelectDelta = currentOnSwipeBackspaceSelectDeltaState,
            currentOnSwipeBackspaceCommit = currentOnSwipeBackspaceCommitState,
            currentOnSwipeBackspaceCancel = currentOnSwipeBackspaceCancelState,
            currentOnHoldBackspaceChar = currentOnHoldBackspaceCharState,
            onPressedChanged = onPressedChanged
        )
        else -> Modifier.standardKeyTouchModifier(
            keyIdentity = keyIdentity,
            scope = gestureScope,
            bounds = bounds,
            swipeSlopPx = swipeSlopPx,
            view = view,
            touchCoordinator = touchCoordinator,
            currentKey = currentKeyState,
            currentPrefs = currentPrefsState,
            currentCanSwipe = currentCanSwipeState,
            currentOnCoordinatorActions = currentOnCoordinatorActionsState,
            currentOnKeySound = currentOnKeySoundState,
            currentOnLongPress = currentOnLongPressState,
            currentOnAltDrag = currentOnAltDragState,
            currentOnAltRelease = currentOnAltReleaseState,
            currentOnSwipeStart = currentOnSwipeStartState,
            currentOnSwipeMove = currentOnSwipeMoveState,
            currentOnSwipeFinish = currentOnSwipeFinishState,
            currentOnSwipeCancel = currentOnSwipeCancelState,
            currentNextCharWeightsProvider = currentNextCharWeightsProviderState,
            onPressedChanged = onPressedChanged
        )
    }

    val drawBevel = kbColors.appleLiquidGlass || (!kbColors.isDark && !isModifierKey && !isActionKey)

    val largeLabels = prefs.largeKeyLabels
    val iconSize = if (largeLabels) 23.dp else 20.dp

    // Gapless hitbox wrapper: pointerInput covers the full cell including spacing so fast taps between keys never miss!
    androidx.compose.runtime.DisposableEffect(keyIdentity, touchCoordinator, animState) {
        onDispose {
            animState.cancel()
            touchCoordinator.removeHitbox(keyIdentity)
        }
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = a11yDescription
                if (a11yStateDescription != null) {
                    stateDescription = a11yStateDescription
                }
                onClick(label = a11yDescription) {
                    RichHapticsPlayer.play(
                        view,
                        if (key.type == KeyActionType.ENTER) RichHapticsEngine.Kind.CONFIRM
                        else RichHapticsEngine.Kind.LETTER,
                        currentPrefsState.value
                    )
                    currentOnKeySoundState.value()
                    val k = currentKeyState.value
                    val output = if (k.type == KeyActionType.CHAR) {
                        applyShiftCase(k.output, currentShiftState.value, currentPrefsState.value.activeLocale)
                    } else {
                        k.output
                    }
                    currentOnPressState.value(output)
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
                        key = currentKeyState.value,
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = lerp(1f, pressedScale, animState.readMorphProgress())
                    scaleX = scale
                    scaleY = scale
                }
                .drawBehind {
                    val morphProgress = animState.readMorphProgress()
                    val bgProgress = animState.readBgProgress()
                    val isPressed = animState.pressed.value
                    val radiusDp = lerp(restingCornerRadiusDp, pressedCornerRadiusDp, morphProgress)
                        .coerceAtLeast(0f)
                    val maxRadiusPx = minOf(size.width, size.height) * 0.5f
                    val radiusPx = radiusDp.dp.toPx().coerceAtMost(maxRadiusPx)
                    val cornerRadius = CornerRadius(radiusPx, radiusPx)
                    if (drawBevel) {
                        val bevelAlpha = when {
                            kbColors.appleLiquidGlass && isPressed -> 0.14f
                            kbColors.appleLiquidGlass -> 0.24f
                            else -> 0.14f
                        }
                        val bevelOffsetDp = if (kbColors.appleLiquidGlass && !isPressed) 1.5.dp else 1.dp
                        drawRoundRect(
                            color = Color.Black.copy(alpha = bevelAlpha),
                            topLeft = Offset(0f, bevelOffsetDp.toPx()),
                            size = size,
                            cornerRadius = cornerRadius
                        )
                    }
                    val bgColor = if (restingBgColor == pressedBgColor) {
                        restingBgColor
                    } else {
                        lerp(restingBgColor, pressedBgColor, bgProgress.coerceIn(0f, 1f))
                    }
                    drawRoundRect(
                        color = bgColor,
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = cornerRadius
                    )
                    if (glassOverlayBrush != null) {
                        drawRoundRect(
                            brush = glassOverlayBrush,
                            topLeft = Offset.Zero,
                            size = size,
                            cornerRadius = cornerRadius
                        )
                    }
                    if (border != null) {
                        val strokeWidthPx = border.width.toPx()
                        val halfStroke = strokeWidthPx * 0.5f
                        val innerRadius = (radiusPx - halfStroke).coerceAtLeast(0f)
                        drawRoundRect(
                            brush = border.brush,
                            topLeft = Offset(halfStroke, halfStroke),
                            size = Size(
                                (size.width - strokeWidthPx).coerceAtLeast(0f),
                                (size.height - strokeWidthPx).coerceAtLeast(0f)
                            ),
                            cornerRadius = CornerRadius(innerRadius, innerRadius),
                            style = Stroke(width = strokeWidthPx)
                        )
                    }
                }
                .padding(horizontal = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            val cornerHint = if (key.type == KeyActionType.CHAR) key.hint ?: resolveGermanUmlautCornerHint(key.label, prefs.activeLocale, prefs.showGermanUmlautKeys) else null
            if (cornerHint != null) {
                Text(
                    text = cornerHint,
                    color = kbColors.keyHintText,
                    fontSize = computeClampedKeyFontSizeSp(if (largeLabels) 10.5f else 9f, LocalDensity.current.fontScale).sp,
                    lineHeight = computeClampedKeyFontSizeSp(if (largeLabels) 11f else 10f, LocalDensity.current.fontScale).sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(if (key.hint != null) Alignment.TopCenter else Alignment.TopEnd).padding(top = 2.dp, end = if (key.hint != null) 0.dp else 3.dp)
                )
            }

            KeyCapContent(
                key = key,
                displayText = displayText,
                shiftState = shiftState,
                imeActionLabel = imeActionLabel,
                fgColor = fgColor,
                hintTextColor = kbColors.keyHintText,
                showSpacebarLanguageLabel = prefs.showSpacebarLanguageLabel,
                isNumpadKey = isNumpadKey,
                isNumberRowKey = isNumberRowKey,
                largeLabels = largeLabels,
                iconSize = iconSize
            )
        }
    }
}


private fun Modifier.standardKeyTouchModifier(
    keyIdentity: String,
    scope: CoroutineScope,
    bounds: KeyBounds,
    swipeSlopPx: Float,
    view: View,
    touchCoordinator: BoardTouchCoordinator,
    currentKey: State<KeySpec>,
    currentPrefs: State<TapwingPrefs>,
    currentCanSwipe: State<Boolean>,
    currentOnCoordinatorActions: State<(List<BoardTouchAction>) -> Unit>,
    currentOnKeySound: State<() -> Unit>,
    currentOnLongPress: State<(Float, Float, Float, Float) -> Unit>,
    currentOnAltDrag: State<(Float, Float) -> Unit>,
    currentOnAltRelease: State<() -> Unit>,
    currentOnSwipeStart: State<(Float, Float) -> Unit>,
    currentOnSwipeMove: State<(Float, Float) -> Unit>,
    currentOnSwipeFinish: State<() -> Unit>,
    currentOnSwipeCancel: State<() -> Unit>,
    currentNextCharWeightsProvider: State<() -> Map<Char, Float>>,
    onPressedChanged: (Boolean) -> Unit
): Modifier = pointerInput(keyIdentity) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val pid: PointerId = down.id
        val startRootX = bounds.leftRoot + down.position.x
        val startRootY = bounds.topRoot + down.position.y
        var lastRootX = startRootX
        var lastRootY = startRootY
        onPressedChanged(true)
        // Dynamic LM hitbox bias for ambiguous rim taps on letter keys (disabled on password/non-letter)
        val keySnapshot = currentKey.value
        val resolvedBox = if (keySnapshot.type == KeyActionType.CHAR && keySnapshot.label.length == 1) {
            val weights = currentNextCharWeightsProvider.value()
            if (weights.isNotEmpty()) touchCoordinator.hitTestBiased(startRootX, startRootY, weights) else null
        } else null
        val effectiveKeyId = resolvedBox?.keyId ?: keyIdentity
        val effectiveKey = resolvedBox?.key ?: keySnapshot
        currentOnCoordinatorActions.value(
            touchCoordinator.onPointerDown(pid.value, effectiveKeyId, effectiveKey, startRootX, startRootY)
        )
        RichHapticsPlayer.play(
            view,
            if (effectiveKey.type == KeyActionType.ENTER || effectiveKey.type == KeyActionType.SPACE)
                RichHapticsEngine.Kind.CONFIRM else RichHapticsEngine.Kind.LETTER,
            currentPrefs.value
        )
        currentOnKeySound.value()

        var triggeredLong = false
        var isSwiping = false
        var swipeFinished = false
        var upHandled = false
        val holdJob: Job = scope.launch {
            if (currentKey.value.alternates.isNotEmpty()) {
                delay(currentPrefs.value.longPressDelayMs.toLong())
                if (!isSwiping && !touchCoordinator.isPointerCommittedOrCancelled(pid.value)) {
                    triggeredLong = true
                    touchCoordinator.markPointerAltPopup(pid.value)
                    currentOnCoordinatorActions.value(listOf(BoardTouchAction.HidePreview(pid.value)))
                    RichHapticsPlayer.play(view, RichHapticsEngine.Kind.SOFT, currentPrefs.value)
                    currentOnLongPress.value(
                        bounds.leftRoot + bounds.widthPx / 2f,
                        bounds.topRoot,
                        lastRootX,
                        lastRootY
                    )
                }
            }
        }
        try {
            var completedCleanly = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pid } ?: break
                if (change.isConsumed && !isSwiping && !triggeredLong) break
                val curRootX = bounds.leftRoot + change.position.x
                val curRootY = bounds.topRoot + change.position.y
                lastRootX = curRootX
                lastRootY = curRootY
                if (!change.pressed) {
                    completedCleanly = true
                    break
                }

                if (triggeredLong) {
                    currentOnAltDrag.value(curRootX, curRootY)
                    change.consume()
                } else if (currentCanSwipe.value && !touchCoordinator.isPointerCommittedOrCancelled(pid.value)) {
                    val dist = hypot(curRootX - startRootX, curRootY - startRootY)
                    if (!isSwiping && dist > swipeSlopPx) {
                        isSwiping = true
                        holdJob.cancel()
                        touchCoordinator.markPointerSwiping(pid.value)
                        currentOnCoordinatorActions.value(listOf(BoardTouchAction.HidePreview(pid.value)))
                        currentOnSwipeStart.value(startRootX, startRootY)
                    }
                    if (isSwiping) {
                        currentOnSwipeMove.value(curRootX, curRootY)
                        change.consume()
                    }
                } else {
                    currentOnCoordinatorActions.value(
                        touchCoordinator.onPointerMove(pid.value, curRootX, curRootY, canSwipe = false)
                    )
                }
            }
            if (completedCleanly) {
                upHandled = true
                when {
                    isSwiping -> {
                        swipeFinished = true
                        touchCoordinator.onPointerUp(pid.value, lastRootX, lastRootY)
                        currentOnSwipeFinish.value()
                    }
                    triggeredLong -> {
                        touchCoordinator.onPointerUp(pid.value, lastRootX, lastRootY)
                        currentOnAltRelease.value()
                    }
                    else -> {
                        currentOnCoordinatorActions.value(
                            touchCoordinator.onPointerUp(pid.value, lastRootX, lastRootY)
                        )
                    }
                }
            }
        } finally {
            holdJob.cancel()
            onPressedChanged(false)
            if (!upHandled) {
                currentOnCoordinatorActions.value(touchCoordinator.onPointerCancel(pid.value))
            }
            if (isSwiping && !swipeFinished) {
                currentOnSwipeCancel.value()
            }
        }
    }
}
