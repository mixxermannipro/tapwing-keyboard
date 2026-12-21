// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.debug

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Debug-only synthetic test screen for issue #212 device/emulator verification.
 * Provides clearly distinct editors: single-line text, selection/cursor field,
 * multiline editor, second focus-switch editor, incognito/private password field,
 * native login fields with autofillHints, and a local HTML login WebView (JS disabled).
 */
class DebugKeyboardMatrixActivity : Activity() {

    lateinit var singleLineField: EditText
        private set
    lateinit var cursorSelectionField: EditText
        private set
    lateinit var multilineField: EditText
        private set
    lateinit var secondaryField: EditText
        private set
    lateinit var incognitoPasswordField: EditText
        private set
    lateinit var loginUsernameField: EditText
        private set
    lateinit var loginPasswordField: EditText
        private set
    lateinit var loginWebView: WebView
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        fun addLabel(text: String) {
            container.addView(
                TextView(this).apply {
                    this.text = text
                    setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (4 * resources.displayMetrics.density).toInt())
                }
            )
        }

        fun addField(
            idTag: String,
            hint: String,
            inputType: Int = InputType.TYPE_CLASS_TEXT,
            imeOptions: Int = EditorInfo.IME_ACTION_NEXT,
            autofillHint: String? = null
        ): EditText = EditText(this).apply {
            this.hint = hint
            contentDescription = idTag
            this.inputType = inputType
            this.imeOptions = imeOptions
            if (autofillHint != null) {
                setAutofillHints(autofillHint)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }.also { container.addView(it) }

        addLabel("1. Single-Line DE/EN")
        singleLineField = addField("field_single_line", "Single-line text")

        addLabel("2. Cursor / Selection / Grapheme")
        cursorSelectionField = addField("field_cursor_selection", "Cursor and emoji field")

        addLabel("3. Multiline Editor")
        multilineField = addField(
            "field_multiline",
            "Multiline text",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            imeOptions = EditorInfo.IME_ACTION_NONE
        ).apply { minLines = 3 }

        addLabel("4. Secondary Distinct Field")
        secondaryField = addField("field_secondary", "Second field for focus isolation")

        addLabel("5. Incognito Password Field")
        incognitoPasswordField = addField(
            "field_incognito_password",
            "Private password",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        )

        addLabel("6. Native Login (Synthetic Autofill)")
        loginUsernameField = addField(
            "field_login_username",
            "Synthetic username",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            autofillHint = View.AUTOFILL_HINT_USERNAME
        )
        loginPasswordField = addField(
            "field_login_password",
            "Synthetic password",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            imeOptions = EditorInfo.IME_ACTION_DONE,
            autofillHint = View.AUTOFILL_HINT_PASSWORD
        )

        addLabel("7. Local HTML Login WebView (JS off)")
        loginWebView = WebView(this).apply {
            settings.javaScriptEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (140 * resources.displayMetrics.density).toInt()
            )
            loadDataWithBaseURL(
                "https://synthetic.tapwing.test/",
                """
                <!DOCTYPE html>
                <html><body>
                  <form>
                    <input type="email" name="user" autocomplete="username" placeholder="WebView username" /><br/>
                    <input type="password" name="pass" autocomplete="current-password" placeholder="WebView password" />
                  </form>
                </body></html>
                """.trimIndent(),
                "text/html",
                "UTF-8",
                null
            )
        }
        container.addView(loginWebView)

        scroll.addView(container)
        setContentView(scroll)
    }
}
