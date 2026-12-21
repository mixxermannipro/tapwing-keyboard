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
    // Preserve URL/domain/abbreviation multi-char alternates (e.g. ".de", ".com", "www.", "https://", "Fr.")
    if (raw.length > 1 && raw.any { !it.isLetter() }) return raw
    val javaLocale = java.util.Locale.forLanguageTag(KeyboardLocales.specFor(locale).bcp47Tag)
    return raw.uppercase(javaLocale)
}

internal fun shouldShowKeyPreview(showKeyPopupPreviewPref: Boolean, isPasswordField: Boolean): Boolean =
    showKeyPopupPreviewPref && !isPasswordField
