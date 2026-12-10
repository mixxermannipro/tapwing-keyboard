// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** True for password variations (text + numeric PIN fields). Pure constant check. */
fun isPasswordInputType(inputType: Int): Boolean {
    val inputClass = inputType and InputType.TYPE_MASK_CLASS
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    return when {
        inputClass == InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        inputClass == InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
}

/**
 * Immutable snapshot of the editor context at dictation start (spec §2.2):
 * package, input type, IME options, selected text, and bounded surrounding
 * text (500 chars before / 200 chars after the cursor).
 *
 * Hard privacy gate: password fields and `IME_FLAG_NO_PERSONALIZED_LEARNING`
 * set [mayUseCloud] to false; callers must not read/send context or history
 * in that case. The full sensitive-field guard (field names, hints, OTP
 * phrases) stays in `ime/SensitiveEditorGuard` and is passed in via
 * [capture]'s `sensitiveOverride`.
 */
data class EditorContextSnapshot(
    val packageName: String,
    val inputType: Int,
    val imeOptions: Int,
    val selectedText: String = "",
    val textBeforeCursor: String = "",
    val textAfterCursor: String = "",
    val isPasswordField: Boolean = false,
    val noPersonalizedLearning: Boolean = false
) {
    /** Cloud requests are allowed only outside password / no-learning fields. */
    val mayUseCloud: Boolean
        get() = !isPasswordField && !noPersonalizedLearning

    companion object {
        const val MAX_BEFORE_CURSOR_CHARS = 500
        const val MAX_AFTER_CURSOR_CHARS = 200
        const val MAX_SELECTED_CHARS = 1_000

        fun capture(
            packageName: String,
            inputType: Int,
            imeOptions: Int,
            selectedText: String = "",
            textBeforeCursor: String = "",
            textAfterCursor: String = "",
            sensitiveOverride: Boolean = false
        ): EditorContextSnapshot = EditorContextSnapshot(
            packageName = packageName,
            inputType = inputType,
            imeOptions = imeOptions,
            selectedText = selectedText.take(MAX_SELECTED_CHARS),
            textBeforeCursor = textBeforeCursor.takeLast(MAX_BEFORE_CURSOR_CHARS),
            textAfterCursor = textAfterCursor.take(MAX_AFTER_CURSOR_CHARS),
            isPasswordField = sensitiveOverride || isPasswordInputType(inputType),
            noPersonalizedLearning =
                (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        )
    }
}
