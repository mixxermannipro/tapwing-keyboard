// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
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
import com.tapwing.keyboard.ui.theme.TapwingMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

enum class KeyActionLabel {
    ENTER,
    SEARCH,
    SEND,
    DONE,
    NEXT,
    PREVIOUS,
    GO
}

internal val MODIFIER_KEY_TYPES = setOf(
    KeyActionType.SHIFT,
    KeyActionType.BACKSPACE,
    KeyActionType.SYMBOLS_TOGGLE,
    KeyActionType.SYMBOLS_EXT_TOGGLE,
    KeyActionType.COMMA,
    KeyActionType.PERIOD
)

internal class KeyBounds(
    var leftRoot: Float = 0f,
    var topRoot: Float = 0f,
    var widthPx: Float = 0f,
    var heightPx: Float = 0f
)

/**
 * Holds lazily allocated press/release animation state for one key identity.
 * Reads happen strictly in Layout/Draw lambdas (`graphicsLayer {}`, `drawBehind {}`),
 * so tapping or animating a key never recomposes `ExpressiveKeyCap` (Issue #360).
 * Resting keys never allocate `Animatable` instances until their first press (Issue #235).
 */
private class KeyPressAnimState(
    private val scope: CoroutineScope
) {
    val pressed = androidx.compose.runtime.mutableStateOf(false)
    private var morphProgressAnim: Animatable<Float, AnimationVector1D>? = null
    private var bgProgressAnim: Animatable<Float, AnimationVector1D>? = null
    private var animJob: Job? = null

    fun onPressedChanged(isPressed: Boolean, reduceAnimations: Boolean) {
        if (pressed.value == isPressed) return
        // Allocate Animatables BEFORE flipping pressed so Draw/Layer scopes that only
        // subscribed to `pressed` on resting keys immediately observe the Animatables
        // on the very first press (Issue #235 + Issue #360).
        val morphAnim = morphProgressAnim ?: Animatable(0f).also { morphProgressAnim = it }
        val bgAnim = bgProgressAnim ?: Animatable(0f).also { bgProgressAnim = it }
        pressed.value = isPressed
        val target = if (isPressed) 1f else 0f
        animJob?.cancel()
        animJob = scope.launch {
            if (reduceAnimations) {
                morphAnim.snapTo(target)
                bgAnim.snapTo(target)
            } else {
                val morphSpec = TapwingMotion.keyPress<Float>()
                val bgSpec = spring<Float>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessHigh
                )
                launch { morphAnim.animateTo(target, morphSpec) }
                launch { bgAnim.animateTo(target, bgSpec) }
            }
        }
    }

    /** Draw/Layer-phase read only. Always reads `pressed` so the first press subscribes. */
    fun readMorphProgress(): Float {
        pressed.value
        return morphProgressAnim?.value ?: 0f
    }

    /** Draw-phase read only. Always reads `pressed` so the first press subscribes. */
    fun readBgProgress(): Float {
        pressed.value
        return bgProgressAnim?.value ?: 0f
    }

    fun cancel() {
        animJob?.cancel()
        animJob = null
    }
}

@Composable
internal fun OneHandedSideRail(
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

@Composable
internal fun ShiftArrowGlyph(
    shiftState: ShiftState,
    tint: Color,
    size: Dp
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
        appleLiquidGlass = kbColors.appleLiquidGlass
    )
    val pressedCornerRadiusDp = computeKeyCornerRadiusDp(
        pressed = true,
        isNumpadKey = isNumpadKey,
        roundedExpressiveKeys = prefs.roundedExpressiveKeys,
        appleLiquidGlass = kbColors.appleLiquidGlass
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
            keyIdentity = keyIdentity,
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

@Composable
private fun KeyCapContent(
    key: KeySpec,
    displayText: String,
    shiftState: ShiftState,
    imeActionLabel: KeyActionLabel,
    fgColor: Color,
    hintTextColor: Color,
    showSpacebarLanguageLabel: Boolean,
    isNumpadKey: Boolean,
    isNumberRowKey: Boolean,
    largeLabels: Boolean,
    iconSize: Dp
) {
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
            if (showSpacebarLanguageLabel || key.label == "␣") {
                Text(
                    text = displayText,
                    color = hintTextColor,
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

private fun resolveKeyAccessibilityLabel(
    key: KeySpec,
    displayText: String,
    imeActionLabel: KeyActionLabel,
    isDeLocale: Boolean
): String = when (key.type) {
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

private fun Modifier.spacebarTouchModifier(
    keyIdentity: String,
    cursorStepXPx: Float,
    cursorStepYPx: Float,
    cursorSlopPx: Float,
    view: View,
    touchCoordinator: BoardTouchCoordinator,
    currentPrefs: State<TapwingPrefs>,
    currentOnCoordinatorActions: State<(List<BoardTouchAction>) -> Unit>,
    currentOnKeySound: State<() -> Unit>,
    currentOnCursorMove: State<(Int, Int) -> Unit>,
    currentOnTrackpadModeChanged: State<(Boolean) -> Unit>,
    currentOnPress: State<(String) -> Unit>,
    onPressedChanged: (Boolean) -> Unit
): Modifier = pointerInput(keyIdentity) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val pid: PointerId = down.id
        onPressedChanged(true)
        currentOnCoordinatorActions.value(touchCoordinator.flushPendingRollover(markExternalChord = true))
        RichHapticsPlayer.play(view, RichHapticsEngine.Kind.CONFIRM, currentPrefs.value)
        currentOnKeySound.value()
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
        var cancelled = false

        // Holding the spacebar never switches language (that only happens in Settings / via
        // the globe key). Sliding left/right moves the cursor; a plain tap inserts a space.
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pid }
                if (change == null) {
                    cancelled = true
                    break
                }
                if (change.isConsumed && !tracker.isQuickHorizontalSwiping) {
                    cancelled = true
                    break
                }
                if (!change.pressed) break
                val dx = change.position.x - lastX
                val dy = change.position.y - lastY
                val dtMs = (change.uptimeMillis - lastTimeMs).coerceAtLeast(1L)
                lastX = change.position.x
                lastY = change.position.y
                lastTimeMs = change.uptimeMillis

                if (!tracker.isQuickHorizontalSwiping && abs(change.position.y - down.position.y) > cursorStepYPx * 2.5f) {
                    cancelled = true
                    break
                }

                val step = tracker.onDragDelta(dx, dy, dtMs = dtMs)
                if (tracker.isQuickHorizontalSwiping && !announcedCursorMode) {
                    announcedCursorMode = true
                    currentOnTrackpadModeChanged.value(true)
                }
                if (step.hasMovement) {
                    currentOnCursorMove.value(step.dx, 0)
                    RichHapticsPlayer.play(view, RichHapticsEngine.Kind.TRACKPAD_TICK, currentPrefs.value)
                }
                if (tracker.isQuickHorizontalSwiping) {
                    change.consume()
                }
            }
            if (!cancelled && !tracker.isQuickHorizontalSwiping) {
                currentOnPress.value(" ")
            }
        } finally {
            if (announcedCursorMode) {
                currentOnTrackpadModeChanged.value(false)
            }
            tracker.reset()
            onPressedChanged(false)
        }
    }
}

private fun Modifier.backspaceTouchModifier(
    keyIdentity: String,
    scope: CoroutineScope,
    backspaceSwipeStartPx: Float,
    backspaceSwipeWordPx: Float,
    view: View,
    touchCoordinator: BoardTouchCoordinator,
    currentPrefs: State<TapwingPrefs>,
    currentOnCoordinatorActions: State<(List<BoardTouchAction>) -> Unit>,
    currentOnKeySound: State<() -> Unit>,
    currentOnPress: State<(String) -> Unit>,
    currentOnSwipeBackspaceWord: State<() -> Unit>,
    currentOnSwipeBackspaceEnd: State<() -> Unit>,
    currentOnSwipeBackspaceSelectDelta: State<((Int) -> Unit)?>,
    currentOnSwipeBackspaceCommit: State<(() -> Unit)?>,
    currentOnSwipeBackspaceCancel: State<(() -> Unit)?>,
    currentOnHoldBackspaceChar: State<(() -> Boolean)?>,
    onPressedChanged: (Boolean) -> Unit
): Modifier = pointerInput(keyIdentity) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val pid: PointerId = down.id
        onPressedChanged(true)
        currentOnCoordinatorActions.value(touchCoordinator.flushPendingRollover(markExternalChord = true))
        RichHapticsPlayer.play(view, RichHapticsEngine.Kind.SOFT, currentPrefs.value)
        currentOnKeySound.value()
        var triggeredRepeatOrSwipe = false
        var isHoldRepeating = false
        var usedWordSwipe = false
        var usedSelectionSwipe = false
        var completedCleanly = false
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
                    currentOnSwipeBackspaceWord.value()
                } else {
                    val holdHandler = currentOnHoldBackspaceChar.value
                    if (holdHandler != null) {
                        val progressed = holdHandler()
                        if (!progressed) break
                        usedWordSwipe = true
                    } else {
                        currentOnPress.value("")
                    }
                }
                RichHapticsPlayer.play(view, RichHapticsEngine.Kind.TRACKPAD_TICK, currentPrefs.value)
                repeats++
                delay(if (repeats >= 15) 95L else if (repeats > 10) 34L else 55L)
            }
        }
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pid } ?: break
                if (change.isConsumed && !usedWordSwipe && !usedSelectionSwipe) break
                if (!change.pressed) {
                    completedCleanly = true
                    break
                }
                if (currentPrefs.value.swipeBackspaceDeleteWord && !isHoldRepeating) {
                    val selectDeltaCb = currentOnSwipeBackspaceSelectDelta.value
                    if (!usedWordSwipe && !usedSelectionSwipe) {
                        val totalDx = change.position.x - startX
                        val totalDy = change.position.y - startY
                        if (totalDx <= -backspaceSwipeStartPx && abs(totalDx) >= abs(totalDy) * 1.4f) {
                            holdJob.cancel()
                            triggeredRepeatOrSwipe = true
                            anchorX = change.position.x
                            RichHapticsPlayer.play(view, RichHapticsEngine.Kind.TRACKPAD_TICK, currentPrefs.value)
                            if (selectDeltaCb != null) {
                                usedSelectionSwipe = true
                                selectDeltaCb(-1)
                            } else {
                                usedWordSwipe = true
                                currentOnSwipeBackspaceWord.value()
                            }
                            change.consume()
                        }
                    } else if (usedSelectionSwipe && selectDeltaCb != null) {
                        val dx = change.position.x - anchorX
                        if (dx <= -backspaceSwipeWordPx) {
                            anchorX = change.position.x
                            RichHapticsPlayer.play(view, RichHapticsEngine.Kind.TRACKPAD_TICK, currentPrefs.value)
                            selectDeltaCb(-1)
                            change.consume()
                        } else if (dx >= backspaceSwipeWordPx) {
                            anchorX = change.position.x
                            RichHapticsPlayer.play(view, RichHapticsEngine.Kind.TRACKPAD_TICK, currentPrefs.value)
                            selectDeltaCb(+1)
                            change.consume()
                        }
                    } else if (usedWordSwipe) {
                        val dx = change.position.x - anchorX
                        if (dx <= -backspaceSwipeWordPx) {
                            anchorX = change.position.x
                            RichHapticsPlayer.play(view, RichHapticsEngine.Kind.TRACKPAD_TICK, currentPrefs.value)
                            currentOnSwipeBackspaceWord.value()
                            change.consume()
                        }
                    }
                }
            }
            if (completedCleanly && !triggeredRepeatOrSwipe) {
                currentOnPress.value("")
            }
        } finally {
            holdJob.cancel()
            if (usedSelectionSwipe) {
                if (completedCleanly) {
                    currentOnSwipeBackspaceCommit.value?.invoke()
                } else {
                    currentOnSwipeBackspaceCancel.value?.invoke()
                }
            } else if (usedWordSwipe) {
                currentOnSwipeBackspaceEnd.value()
            }
            onPressedChanged(false)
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
