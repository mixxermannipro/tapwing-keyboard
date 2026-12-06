// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

internal enum class EditorField {
    TEXT, PASSWORD, USERNAME, EMAIL, URL, STRUCTURED, UNKNOWN;

    fun isPrivate(imeOptions: Int): Boolean =
        this == PASSWORD || this == USERNAME || this == UNKNOWN ||
            imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0

    fun allowsLearning(imeOptions: Int): Boolean = this == TEXT && !isPrivate(imeOptions)

    companion object {
        private val camelCase = Regex("([a-z])([A-Z])")
        private val separators = Regex("[^\\p{L}\\p{N}]+")
        private val usernames = setOf("username", "benutzername", "nutzername")
        private val emailHints = setOf(
            "email", "email address", "email adresse", "e mail", "e mail address",
            "e mail adresse", "email or username", "username or email",
            "username or email address", "email or username address",
            "e mail oder benutzername", "benutzername oder e mail",
            "benutzername oder e mail adresse", "e mail adresse oder benutzername"
        )

        private fun words(value: String?): String = value.orEmpty()
            .replace(camelCase, "$1 $2").lowercase().replace(separators, " ").trim()

        fun detect(
            inputType: Int,
            fieldName: String? = null,
            hint: String? = null,
            label: String? = null,
            autofillHints: Array<String>? = null
        ): EditorField {
            if (SensitiveEditorGuard.isSensitiveEditor(
                    inputType = inputType,
                    imeOptions = 0,
                    fieldName = fieldName,
                    hint = hint,
                    autofillHints = autofillHints,
                    label = label
                )
            ) return PASSWORD
            if (inputType == InputType.TYPE_NULL) return UNKNOWN
            val type = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (type != InputType.TYPE_CLASS_TEXT) return STRUCTURED

            val field = words(fieldName)
            val normalizedHint = words(hint)
            val normalizedLabel = words(label)
            val nameTokens = if (field.isEmpty()) emptyList() else field.split(' ')
            val hintTokens = if (normalizedHint.isEmpty()) emptyList() else normalizedHint.split(' ')

            if (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                nameTokens.contains("email") ||
                normalizedHint in emailHints ||
                normalizedLabel in emailHints ||
                (hintTokens.size <= 4 && hintTokens.contains("email"))
            ) return EMAIL
            if (nameTokens.any { it in usernames } || "user name" in field ||
                normalizedHint in usernames || normalizedHint == "user name" ||
                normalizedLabel in usernames || normalizedLabel == "user name"
            ) return USERNAME
            if (variation == InputType.TYPE_TEXT_VARIATION_URI) return URL
            return TEXT
        }
    }
}
