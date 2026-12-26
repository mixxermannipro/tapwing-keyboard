// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.dictionary.SwipePoint
import com.tapwing.keyboard.ui.theme.TapwingKeyboardColors
import com.tapwing.keyboard.ui.theme.liquidGlassBlurLayer
import com.tapwing.keyboard.ui.theme.resolveLiquidGlassBlurState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Non-snapshot geometry holder updated from `onGloballyPositioned` so layout
 * callbacks never trigger backward snapshot writes or cascading recompositions.
 * [coords] is retained for signature compatibility and intentionally left unset.
 */
internal class GridGeometry(
    var coords: LayoutCoordinates? = null,
    var leftRoot: Float = 0f,
    var topRoot: Float = 0f,
    var widthPx: Float = 0f
)

internal data class AlternatePopup(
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

internal data class KeyPreviewBubble(
    val keyId: String,
    val char: String,
    val centerXRoot: Float,
    val topYRoot: Float
)

@Composable
private fun LiquidGlassPopupSurface(
    shape: Shape,
    fallbackColor: Color,
    shadowElevation: Dp,
    kbColors: TapwingKeyboardColors,
    content: @Composable () -> Unit
) {
    val blurState = remember(
        kbColors.appleLiquidGlass,
        kbColors.hardwareBlurEnabled,
        kbColors.windowBlurRadiusDp
    ) {
        resolveLiquidGlassBlurState(
            appleLiquidGlass = kbColors.appleLiquidGlass,
            apiLevel = Build.VERSION.SDK_INT,
            powerSaveMode = !kbColors.hardwareBlurEnabled,
            highContrast = false,
            crossWindowBlurEnabled = kbColors.windowBlurRadiusDp > 0f
        )
    }
    val popupSurfaceColor = fallbackColor.copy(alpha = maxOf(fallbackColor.alpha, 0.97f))
    Surface(
        shape = shape,
        color = if (blurState.hardwareBlurEnabled) Color.Transparent else popupSurfaceColor,
        shadowElevation = shadowElevation,
        border = if (blurState.hardwareBlurEnabled) BorderStroke(0.8.dp, kbColors.keyBorder) else null
    ) {
        if (blurState.hardwareBlurEnabled) {
            Box {
                // Blur only the translucent glass backdrop layer so glyphs remain sharp.
                // Keep high opacity because a Popup layer cannot blur underlying keyboard keys.
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .liquidGlassBlurLayer(blurState)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    popupSurfaceColor.copy(alpha = 0.96f),
                                    popupSurfaceColor
                                )
                            )
                        )
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    kbColors.keyGlassHighlight.copy(
                                        alpha = (kbColors.keyGlassHighlight.alpha * 0.45f).coerceIn(0f, 1f)
                                    ),
                                    Color.Transparent
                                )
                            )
                        )
                )
                content()
            }
        } else {
            content()
        }
    }
}

private class LastValueRef<T>(var value: T? = null)

@Composable
internal fun AlternatePopupOverlay(
    altPopupProvider: () -> AlternatePopup?,
    gridGeometry: GridGeometry,
    shiftState: ShiftState,
    activeLocale: String,
    kbColors: TapwingKeyboardColors
) {
    val altPopup = altPopupProvider()
    val lastAltPopupRef = remember { LastValueRef<AlternatePopup>() }
    if (altPopup != null) lastAltPopupRef.value = altPopup

    val altTransitionState = remember { MutableTransitionState(false) }
    altTransitionState.targetState = altPopup != null
    if (altTransitionState.currentState || altTransitionState.targetState) {
        lastAltPopupRef.value?.let { pop ->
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
                    exit = fadeOut(tween(70)) + scaleOut(
                        targetScale = 0.94f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f)
                    )
                ) {
                    LiquidGlassPopupSurface(
                        shape = RoundedCornerShape(22.dp),
                        fallbackColor = kbColors.cardAltSurface,
                        shadowElevation = 12.dp,
                        kbColors = kbColors
                    ) {
                        Column(
                            modifier = Modifier.padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            pop.rows.forEachIndexed { rIdx, rowItems ->
                                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                    rowItems.forEachIndexed { cIdx, alt ->
                                        val sel = rIdx == pop.selectedRow && cIdx == pop.selectedCol
                                        val bgState = animateColorAsState(
                                            if (sel) kbColors.actionSurface else Color.Transparent,
                                            animationSpec = spring(dampingRatio = 1f, stiffness = 2400f),
                                            label = "altItemBg"
                                        )
                                        val cellScaleState = animateFloatAsState(
                                            targetValue = if (sel) 1.04f else 1f,
                                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 900f),
                                            label = "altItemScale"
                                        )
                                        Box(
                                            modifier = Modifier
                                                .width(46.dp)
                                                .height(44.dp)
                                                .graphicsLayer {
                                                    val s = cellScaleState.value
                                                    scaleX = s
                                                    scaleY = s
                                                }
                                                .clip(CircleShape)
                                                .drawBehind {
                                                    drawRect(bgState.value)
                                                },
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
internal fun KeyPreviewOverlay(
    previewProvider: () -> KeyPreviewBubble?,
    altPopupProvider: () -> AlternatePopup?,
    isSwipingProvider: () -> Boolean,
    trackpadModeActive: Boolean,
    showKeyPopupPreview: Boolean,
    isPasswordField: Boolean,
    gridGeometry: GridGeometry,
    kbColors: TapwingKeyboardColors
) {
    val activePreview = previewProvider()
    val lastPreviewRef = remember { LastValueRef<KeyPreviewBubble>() }
    if (activePreview != null) lastPreviewRef.value = activePreview

    val showPreview = activePreview != null &&
        altPopupProvider() == null &&
        !isSwipingProvider() &&
        !trackpadModeActive &&
        shouldShowKeyPreview(showKeyPopupPreview, isPasswordField)
    val previewTransitionState = remember { MutableTransitionState(false) }
    previewTransitionState.targetState = showPreview
    if (previewTransitionState.currentState || previewTransitionState.targetState) {
        val density = LocalDensity.current
        lastPreviewRef.value?.let { preview ->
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
                    exit = fadeOut(tween(60)) + scaleOut(
                        targetScale = 0.92f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f)
                    )
                ) {
                    LiquidGlassPopupSurface(
                        shape = RoundedCornerShape(18.dp),
                        fallbackColor = if (kbColors.isDark && !kbColors.appleLiquidGlass) Color(0xFF3E455C) else kbColors.cardAltSurface,
                        shadowElevation = 10.dp,
                        kbColors = kbColors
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
internal fun SwipeTrailOverlay(
    swipeTrail: List<SwipePoint>,
    trailColor: Color,
    modifier: Modifier = Modifier
) {
    val currentTrailColor by rememberUpdatedState(trailColor)
    Spacer(
        modifier = modifier.drawWithCache {
            val glowStroke = Stroke(
                width = 11.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
            val minW = 2.5.dp.toPx()
            val maxW = 7.5.dp.toPx()
            val reusablePath = Path()
            onDrawBehind {
                val count = swipeTrail.size
                if (count < 2) return@onDrawBehind
                // Draw tapered comet ribbon using quadratic Bezier midpoints for buttery Gboard-grade glide feel
                val tailStart = (count - 22).coerceAtLeast(0)
                val visibleCount = count - tailStart
                if (visibleCount < 2) return@onDrawBehind

                val color = currentTrailColor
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
                    color = color.copy(alpha = 0.25f),
                    style = glowStroke
                )

                // Tapered segments from thin tail to bold tip
                for (i in tailStart until count - 1) {
                    val t = (i - tailStart + 1).toFloat() / visibleCount.toFloat()
                    val strokeW = minW + (maxW - minW) * t
                    val alpha = (0.25f + 0.65f * t).coerceIn(0.25f, 0.9f)
                    drawLine(
                        color = color.copy(alpha = alpha),
                        start = Offset(swipeTrail[i].x, swipeTrail[i].y),
                        end = Offset(swipeTrail[i + 1].x, swipeTrail[i + 1].y),
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    )
}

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
    val inDeadZone = abs(xRoot - startXRoot) < deadZonePx
    if (inDeadZone) {
        return defaultIndex to hasLeftDeadZone
    }
    val contentX = xRoot - (leftRootPx + containerPaddingPx)
    val idx = (contentX / itemWidthPx).toInt().coerceIn(0, itemCount - 1)
    return idx to true
}
