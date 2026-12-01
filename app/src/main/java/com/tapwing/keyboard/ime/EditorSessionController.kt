// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel

data class EditorSessionSnapshot(
    val generation: Long = 0L,
    val packageName: String = "",
    val inputType: Int = InputType.TYPE_NULL,
    val imeOptions: Int = 0,
    val privateEditor: Boolean = true,
    val isEmailField: Boolean = false,
    val isUrlField: Boolean = false,
    val smartFieldType: SmartFieldType = SmartFieldType.NONE,
    val imeActionLabel: KeyActionLabel = KeyActionLabel.ENTER,
    val languageToolsAllowed: Boolean = false,
    val interactiveTypingAllowed: Boolean = false
)

/**
 * Pure controller encapsulating editor session lifecycle, field privacy/type classification,
 * and editor generation tracking so `onStartInput` / `onStartInputView` share one source of truth.
 */
class EditorSessionController {

    var snapshot: EditorSessionSnapshot = EditorSessionSnapshot()
        private set

    internal var resolvedImeAction: ResolvedImeAction =
        ResolvedImeAction(KeyActionLabel.ENTER, insertNewlineDirectly = true)
        private set

    internal var editorField: EditorField = EditorField.UNKNOWN
        private set

    private var lastFingerprint: String? = null

    fun onStartEditor(
        info: EditorInfo?,
        enterKeyAlwaysNewline: Boolean = false,
        restarting: Boolean = false
    ): Boolean {
        val inputType = info?.inputType ?: InputType.TYPE_NULL
        val imeOptions = info?.imeOptions ?: 0
        val packageName = info?.packageName.orEmpty()
        val fieldId = info?.fieldId ?: 0
        val hintText = info?.hintText?.toString().orEmpty()
        val fingerprint = "$packageName|$fieldId|$inputType|$imeOptions|$hintText"
        val isNewEditor = !restarting || fingerprint != lastFingerprint
        lastFingerprint = fingerprint

        return updateFromRaw(
            packageName = packageName,
            inputType = inputType,
            imeOptions = imeOptions,
            hintText = hintText,
            enterKeyAlwaysNewline = enterKeyAlwaysNewline,
            incrementGeneration = isNewEditor
        )
    }

    /** Pure JVM-friendly overload without Android [EditorInfo] dependency. */
    fun updateFromRaw(
        packageName: String,
        inputType: Int,
        imeOptions: Int,
        hintText: String = "",
        fieldName: String = "",
        label: String? = null,
        autofillHints: Array<String>? = null,
        enterKeyAlwaysNewline: Boolean = false,
        incrementGeneration: Boolean = true
    ): Boolean {
        val field = EditorField.detect(
            inputType = inputType,
            fieldName = fieldName.takeIf { it.isNotEmpty() },
            hint = hintText.takeIf { it.isNotEmpty() },
            label = label,
            autofillHints = autofillHints
        )
        editorField = field
        val isPrivate = field.isPrivate(imeOptions)
        val smartType = if (isPrivate) SmartFieldType.NONE else SmartFieldDetector.detectField(
            inputType = inputType,
            fieldName = fieldName.takeIf { it.isNotEmpty() },
            hint = hintText.takeIf { it.isNotEmpty() },
            label = label,
            autofillHints = autofillHints
        )
        val resolved = ImeActionResolver.resolve(
            imeOptions = imeOptions,
            inputType = inputType,
            alwaysNewline = enterKeyAlwaysNewline,
            packageName = packageName
        )
        resolvedImeAction = resolved
        val langAllowed = field.allowsLearning(imeOptions)
        val isUrl = field == EditorField.URL
        val isEmail = field == EditorField.EMAIL || smartType == SmartFieldType.EMAIL
        val nextGen = if (incrementGeneration) snapshot.generation + 1L else snapshot.generation

        snapshot = EditorSessionSnapshot(
            generation = nextGen,
            packageName = packageName,
            inputType = inputType,
            imeOptions = imeOptions,
            privateEditor = isPrivate,
            isEmailField = isEmail,
            isUrlField = isUrl,
            smartFieldType = smartType,
            imeActionLabel = resolved.label,
            languageToolsAllowed = langAllowed,
            interactiveTypingAllowed = !isPrivate && (langAllowed || isUrl)
        )
        return incrementGeneration
    }

    fun reset() {
        lastFingerprint = null
        editorField = EditorField.UNKNOWN
        resolvedImeAction = ResolvedImeAction(KeyActionLabel.ENTER, insertNewlineDirectly = true)
        snapshot = EditorSessionSnapshot(generation = snapshot.generation + 1L)
    }
}
