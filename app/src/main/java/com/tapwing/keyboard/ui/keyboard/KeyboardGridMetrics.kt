// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.SplitKeyboardMode

internal data class ShiftGlyphVisual(
    val filled: Boolean,
    val showCapsLockBar: Boolean
)

internal fun resolveShiftGlyphVisual(shiftState: ShiftState): ShiftGlyphVisual = when (shiftState) {
    ShiftState.OFF -> ShiftGlyphVisual(filled = false, showCapsLockBar = false)
    ShiftState.ONCE -> ShiftGlyphVisual(filled = true, showCapsLockBar = false)
    ShiftState.CAPS_LOCK -> ShiftGlyphVisual(filled = true, showCapsLockBar = true)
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
    // Keep total height identical when switching from 5-row LETTERS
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

internal fun computeKeyCornerRadiusDp(
    pressed: Boolean,
    isNumpadKey: Boolean,
    roundedExpressiveKeys: Boolean,
    appleLiquidGlass: Boolean
): Float = when {
    appleLiquidGlass -> if (pressed) 12f else 22f
    // Material 3 Expressive: every key is a full stadium/pill at rest,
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
    // Every row has the same height, including the
    // number row (no shrunken first row).
    return rowHeightDp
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
    // (the number row is a full row).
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

internal enum class FoldPosture {
    /** No folding feature detected (standard phone, tablet, or cover display). */
    NONE,
    /** Foldable unfolded flat with a horizontal hinge (e.g. flip-style phone in portrait). */
    FLAT_HORIZONTAL,
    /** Book-style foldable unfolded flat with a vertical hinge. */
    UNFOLDED_VERTICAL,
    /** Foldable half-opened with a vertical hinge (book posture). */
    BOOK,
    /** Foldable half-opened with a horizontal hinge (tabletop posture). */
    TABLETOP
}

internal enum class FoldHingeOrientation {
    VERTICAL,
    HORIZONTAL
}

internal enum class FoldHingeState {
    FLAT,
    HALF_OPENED
}

/**
 * Pure, Android-free representation of a foldable hinge/fold feature so posture
 * classification can be unit-tested on the JVM without Jetpack Window fakes.
 */
internal data class FoldFeatureSnapshot(
    val orientation: FoldHingeOrientation,
    val state: FoldHingeState,
    val isSeparating: Boolean = false
)

internal fun classifyFoldPosture(features: List<FoldFeatureSnapshot>): FoldPosture {
    if (features.isEmpty()) return FoldPosture.NONE
    return when {
        features.any { it.state == FoldHingeState.HALF_OPENED && it.orientation == FoldHingeOrientation.HORIZONTAL } ->
            FoldPosture.TABLETOP
        features.any { it.state == FoldHingeState.HALF_OPENED && it.orientation == FoldHingeOrientation.VERTICAL } ->
            FoldPosture.BOOK
        features.any { it.state == FoldHingeState.FLAT && it.orientation == FoldHingeOrientation.VERTICAL } ->
            FoldPosture.UNFOLDED_VERTICAL
        features.any { it.state == FoldHingeState.FLAT && it.orientation == FoldHingeOrientation.HORIZONTAL } ->
            FoldPosture.FLAT_HORIZONTAL
        else -> FoldPosture.NONE
    }
}

internal fun shouldUseSplitKeyboard(
    mode: SplitKeyboardMode,
    smallestScreenWidthDp: Int,
    isOneHanded: Boolean,
    isNumpad: Boolean,
    foldPosture: FoldPosture = FoldPosture.NONE
): Boolean {
    if (isNumpad || isOneHanded) return false
    return when (mode) {
        SplitKeyboardMode.OFF -> false
        SplitKeyboardMode.ALWAYS -> true
        SplitKeyboardMode.AUTO -> when (foldPosture) {
            FoldPosture.UNFOLDED_VERTICAL,
            FoldPosture.BOOK,
            FoldPosture.TABLETOP -> true
            FoldPosture.NONE,
            FoldPosture.FLAT_HORIZONTAL -> smallestScreenWidthDp >= 600
        }
    }
}

internal fun resolveEffectiveSplitKeyboardMode(
    mode: SplitKeyboardMode,
    smallestScreenWidthDp: Int,
    foldPosture: FoldPosture
): SplitKeyboardMode = when (mode) {
    SplitKeyboardMode.OFF,
    SplitKeyboardMode.ALWAYS -> mode
    SplitKeyboardMode.AUTO -> if (
        shouldUseSplitKeyboard(
            mode = SplitKeyboardMode.AUTO,
            smallestScreenWidthDp = smallestScreenWidthDp,
            isOneHanded = false,
            isNumpad = false,
            foldPosture = foldPosture
        )
    ) {
        SplitKeyboardMode.ALWAYS
    } else {
        SplitKeyboardMode.OFF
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
    // Preserve URL/domain/abbreviation multi-char alternates (e.g. ".de", ".com", "www.", "https://", "Fr.")
    if (raw.length > 1 && raw.any { !it.isLetter() }) return raw
    val javaLocale = java.util.Locale.forLanguageTag(KeyboardLocales.specFor(locale).bcp47Tag)
    return raw.uppercase(javaLocale)
}

internal fun shouldShowKeyPreview(showKeyPopupPreviewPref: Boolean, isPasswordField: Boolean): Boolean =
    showKeyPopupPreviewPref && !isPasswordField

internal const val FLOATING_WIDTH_MIN_PERCENT: Int = 55
internal const val FLOATING_WIDTH_MAX_PERCENT: Int = 100
internal const val FLOATING_WIDTH_DEFAULT_PERCENT: Int = 80
internal const val FLOATING_WIDTH_STEP_PERCENT: Int = 5
internal const val FLOATING_MIN_WIDTH_DP: Float = 240f
internal const val FLOATING_EDGE_MARGIN_DP: Float = 8f
internal const val FLOATING_OFFSET_X_ABS_MAX_DP: Int = 600
internal const val FLOATING_OFFSET_Y_MAX_DP: Int = 480
internal const val FLOATING_HANDLE_HEIGHT_DP: Float = 28f

internal data class FloatingKeyboardBounds(
    val widthDp: Float,
    val widthPercent: Int,
    val offsetXDp: Float,
    val offsetYDp: Float,
    val maxOffsetXDp: Float,
    val maxOffsetYDp: Float
)

internal fun clampFloatingWidthPercent(percent: Int): Int =
    percent.coerceIn(FLOATING_WIDTH_MIN_PERCENT, FLOATING_WIDTH_MAX_PERCENT)

internal fun clampFloatingOffsetXDp(offsetXDp: Int): Int =
    offsetXDp.coerceIn(-FLOATING_OFFSET_X_ABS_MAX_DP, FLOATING_OFFSET_X_ABS_MAX_DP)

internal fun clampFloatingOffsetYDp(offsetYDp: Int): Int =
    offsetYDp.coerceIn(0, FLOATING_OFFSET_Y_MAX_DP)

internal fun computeFloatingKeyboardBounds(
    screenWidthDp: Float,
    screenHeightDp: Float,
    keyboardHeightDp: Float,
    widthPercent: Int,
    offsetXDp: Float,
    offsetYDp: Float,
    edgeMarginDp: Float = FLOATING_EDGE_MARGIN_DP
): FloatingKeyboardBounds {
    val safeScreenW = screenWidthDp.coerceAtLeast(1f)
    val safeScreenH = screenHeightDp.coerceAtLeast(1f)
    val safeMargin = edgeMarginDp.coerceAtLeast(0f)
    val availableWidth = (safeScreenW - 2f * safeMargin).coerceAtLeast(1f)
    val clampedPercent = clampFloatingWidthPercent(widthPercent)
    val minAllowedWidth = minOf(FLOATING_MIN_WIDTH_DP, availableWidth)
    val rawWidth = safeScreenW * (clampedPercent / 100f)
    val clampedWidth = rawWidth.coerceIn(minAllowedWidth, availableWidth)

    // Horizontal offset is relative to screen center (0f = centered).
    val maxOffsetX = ((availableWidth - clampedWidth) / 2f).coerceAtLeast(0f)
    val clampedX = offsetXDp.coerceIn(-maxOffsetX, maxOffsetX)

    // Vertical offset lifts the floating keyboard upward from the bottom anchor.
    val safeKbHeight = keyboardHeightDp.coerceAtLeast(0f)
    val maxOffsetY = (safeScreenH - safeKbHeight - safeMargin)
        .coerceIn(0f, FLOATING_OFFSET_Y_MAX_DP.toFloat())
    val clampedY = offsetYDp.coerceIn(0f, maxOffsetY)

    return FloatingKeyboardBounds(
        widthDp = clampedWidth,
        widthPercent = clampedPercent,
        offsetXDp = clampedX,
        offsetYDp = clampedY,
        maxOffsetXDp = maxOffsetX,
        maxOffsetYDp = maxOffsetY
    )
}

internal fun applyFloatingDragDelta(
    currentOffsetXDp: Float,
    currentOffsetYDp: Float,
    dragDeltaXDp: Float,
    dragDeltaYDp: Float,
    screenWidthDp: Float,
    screenHeightDp: Float,
    keyboardHeightDp: Float,
    widthPercent: Int,
    edgeMarginDp: Float = FLOATING_EDGE_MARGIN_DP
): FloatingKeyboardBounds = computeFloatingKeyboardBounds(
    screenWidthDp = screenWidthDp,
    screenHeightDp = screenHeightDp,
    keyboardHeightDp = keyboardHeightDp,
    widthPercent = widthPercent,
    offsetXDp = currentOffsetXDp + dragDeltaXDp,
    // Screen Y grows downward while offsetYDp measures upward lift from the bottom.
    offsetYDp = currentOffsetYDp - dragDeltaYDp,
    edgeMarginDp = edgeMarginDp
)

internal fun adjustFloatingWidthPercent(
    currentPercent: Int,
    deltaDp: Float,
    screenWidthDp: Float
): Int {
    val safeScreenW = screenWidthDp.coerceAtLeast(1f)
    val deltaPercent = (deltaDp / safeScreenW) * 100f
    return clampFloatingWidthPercent(kotlin.math.round(currentPercent + deltaPercent).toInt())
}
