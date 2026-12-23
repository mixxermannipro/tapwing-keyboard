// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

/**
 * Pure decision logic for LRA rich micro-haptics (Issue #267).
 *
 * On API 31+ devices whose motor supports all primitives, key presses use a
 * `VibrationEffect.Composition` with a kind-specific primitive; everywhere
 * else the plan falls back to the classic `performHapticFeedback` constant.
 * The intensity slider (10–100 %) scales the composition amplitude.
 */
object RichHapticsEngine {

    enum class Kind { LETTER, CONFIRM, SOFT, TRACKPAD_TICK }

    // Mirror of VibrationEffect.PRIMITIVE_* values (kept as plain Ints so the
    // decision stays JVM-testable without Android classes).
    const val PRIMITIVE_LOW_TICK = 1
    const val PRIMITIVE_CLICK = 2
    const val PRIMITIVE_THUD = 3
    const val PRIMITIVE_TICK = 9

    const val FALLBACK_KEYBOARD_TAP = 1
    const val FALLBACK_CLOCK_TICK = 2
    const val FALLBACK_CONFIRM = 3

    data class Plan(
        val useComposition: Boolean,
        val primitive: Int,
        val amplitudePercent: Int,
        val fallbackConstant: Int
    )

    fun decide(
        kind: Kind,
        intensityPercent: Int,
        apiLevel: Int,
        primitivesSupported: Boolean
    ): Plan {
        val intensity = intensityPercent.coerceIn(10, 100)
        val fallback = when (kind) {
            Kind.CONFIRM -> FALLBACK_CONFIRM
            Kind.TRACKPAD_TICK -> FALLBACK_CLOCK_TICK
            else -> FALLBACK_KEYBOARD_TAP
        }
        val primitive = when (kind) {
            Kind.LETTER -> PRIMITIVE_LOW_TICK
            Kind.CONFIRM -> PRIMITIVE_CLICK
            Kind.SOFT -> PRIMITIVE_THUD
            Kind.TRACKPAD_TICK -> PRIMITIVE_TICK
        }
        return Plan(
            useComposition = apiLevel >= 31 && primitivesSupported,
            primitive = primitive,
            amplitudePercent = intensity,
            fallbackConstant = fallback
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
