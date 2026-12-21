// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.debug

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout

/**
 * Debug-only empty text field host used by instrumented tests to verify real
 * `TapwingInputMethodService` / `InputConnection` insertion without touching any user app or data.
 */
class DebugImeTestActivity : Activity() {
    lateinit var editText: EditText
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        editText = EditText(this).apply {
            id = EDIT_TEXT_ID
            hint = "Tapwing debug empty test field"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4
            setText("")
        }
        container.addView(editText)
        setContentView(container)
    }

    companion object {
        const val EDIT_TEXT_ID = 0x7A91_0001
    }
}
