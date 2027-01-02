// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.ui.keyboard

/**
 * Pure decision logic for keypress haptics and optional LRA rich micro-haptics (Issue #267, A21).
 *
 * By default (`preferRichComposition = false`), keypresses use Android's standard
 * `View.performHapticFeedback` constants for maximum compatibility across OEM ROMs
 * (including Honor MagicOS). When the user explicitly opts in to rich composition on
 * API 31+ AND the exact requested primitive is supported by the motor, a
 * `VibrationEffect.Composition` is selected; otherwise the plan falls back to the
 * matching system haptic constant.
 */
object RichHapticsEngine {

    enum class Kind { LETTER, MODIFIER, DELETE, CONFIRM, SOFT, TRACKPAD_TICK }

    // Mirror of VibrationEffect.PRIMITIVE_* values (kept as plain Ints so the
    // decision stays JVM-testable without Android classes).
    const val PRIMITIVE_LOW_TICK = 1
    const val PRIMITIVE_CLICK = 2
    const val PRIMITIVE_THUD = 3
    const val PRIMITIVE_TICK = 9

    const val FALLBACK_KEYBOARD_TAP = 1
    const val FALLBACK_CLOCK_TICK = 2
    const val FALLBACK_CONFIRM = 3
    const val FALLBACK_LONG_PRESS = 4

    data class Plan(
        val useComposition: Boolean,
        val primitive: Int,
        val amplitudePercent: Int,
        val fallbackConstant: Int
    )

    fun primitiveFor(kind: Kind): Int = when (kind) {
        Kind.LETTER -> PRIMITIVE_LOW_TICK
        Kind.MODIFIER -> PRIMITIVE_TICK
        Kind.DELETE -> PRIMITIVE_THUD
        Kind.CONFIRM -> PRIMITIVE_CLICK
        Kind.SOFT -> PRIMITIVE_THUD
        Kind.TRACKPAD_TICK -> PRIMITIVE_TICK
    }

    fun fallbackFor(kind: Kind): Int = when (kind) {
        Kind.CONFIRM -> FALLBACK_CONFIRM
        Kind.MODIFIER -> FALLBACK_CLOCK_TICK
        Kind.DELETE -> FALLBACK_LONG_PRESS
        Kind.SOFT -> FALLBACK_LONG_PRESS
        Kind.TRACKPAD_TICK -> FALLBACK_CLOCK_TICK
        Kind.LETTER -> FALLBACK_KEYBOARD_TAP
    }

    fun decide(
        kind: Kind,
        intensityPercent: Int,
        apiLevel: Int,
        primitivesSupported: Boolean,
        preferRichComposition: Boolean = false
    ): Plan {
        val intensity = intensityPercent.coerceIn(10, 100)
        return Plan(
            useComposition = apiLevel >= 31 && preferRichComposition && primitivesSupported,
            primitive = primitiveFor(kind),
            amplitudePercent = intensity,
            fallbackConstant = fallbackFor(kind)
        )
    }

    /**
     * Gate for real-time hardware Liquid Glass blur (RenderEffect /
     * window background blur): only on API 31+, and suppressed in power-save
     * or high-contrast modes where blur hurts readability/battery.
     */
    fun shouldUseHardwareBlur(
        apiLevel: Int,
        powerSaveMode: Boolean,
        highContrast: Boolean
    ): Boolean = apiLevel >= 31 && !powerSaveMode && !highContrast
}
