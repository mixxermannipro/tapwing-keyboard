// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.tapwing.keyboard.data.TapwingPrefs

/**
 * Executes [RichHapticsEngine] plans on a [View]. Composition primitives are
 * used only when the device motor supports all of them; otherwise the classic
 * `performHapticFeedback` constant is used. Never throws.
 */
object RichHapticsPlayer {

    fun play(view: View, kind: RichHapticsEngine.Kind, prefs: TapwingPrefs) {
        if (!prefs.hapticFeedback) return
        val plan = RichHapticsEngine.decide(
            kind = kind,
            intensityPercent = prefs.hapticIntensityPercent,
            apiLevel = Build.VERSION.SDK_INT,
            primitivesSupported = supportsAllPrimitives(view.context)
        )
        if (plan.useComposition) {
            playComposition(view.context, plan)
        } else {
            val constant = when (plan.fallbackConstant) {
                RichHapticsEngine.FALLBACK_CONFIRM ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM
                    else HapticFeedbackConstants.KEYBOARD_TAP
                RichHapticsEngine.FALLBACK_CLOCK_TICK -> HapticFeedbackConstants.CLOCK_TICK
                else -> HapticFeedbackConstants.KEYBOARD_TAP
            }
            runCatching { view.performHapticFeedback(constant) }
        }
    }

    private fun supportsAllPrimitives(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.hasVibrator() == true && vibrator.areAllPrimitivesSupported()
    }.getOrDefault(false)

    private fun playComposition(context: Context, plan: RichHapticsEngine.Plan) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return
        runCatching {
            val primitive = when (plan.primitive) {
                RichHapticsEngine.PRIMITIVE_CLICK -> VibrationEffect.Composition.PRIMITIVE_CLICK
                RichHapticsEngine.PRIMITIVE_THUD -> VibrationEffect.Composition.PRIMITIVE_THUD
                RichHapticsEngine.PRIMITIVE_TICK -> VibrationEffect.Composition.PRIMITIVE_TICK
                else -> VibrationEffect.Composition.PRIMITIVE_LOW_TICK
            }
            val effect = VibrationEffect.startComposition()
                .addPrimitive(primitive, plan.amplitudePercent / 100f)
                .compose()
            vibrator.vibrate(effect)
        }
    }
}
