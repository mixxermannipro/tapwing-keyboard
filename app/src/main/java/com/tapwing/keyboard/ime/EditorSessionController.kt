// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel
import com.tapwing.keyboard.ui.keyboard.KeyboardFieldContext

data class EditorSessionSnapshot(
    val generation: Long = 0L,
    val packageName: String = "",
    val inputType: Int = InputType.TYPE_NULL,
    val imeOptions: Int = 0,
    val privateEditor: Boolean = true,
    val isPasswordField: Boolean = false,
    val isEmailField: Boolean = false,
    val isUrlField: Boolean = false,
    val smartFieldType: SmartFieldType = SmartFieldType.NONE,
    val imeActionLabel: KeyActionLabel = KeyActionLabel.ENTER,
    val languageToolsAllowed: Boolean = false,
    val interactiveTypingAllowed: Boolean = false
) {
    val hasSmartField: Boolean
        get() = !privateEditor && smartFieldType != SmartFieldType.NONE

    val fieldContext: KeyboardFieldContext
        get() = when {
            isEmailField -> KeyboardFieldContext.EMAIL
            isUrlField -> KeyboardFieldContext.URL
            else -> KeyboardFieldContext.DEFAULT
        }
}

/**
 * Pure controller encapsulating editor session lifecycle, field privacy/type classification,
 * and editor generation tracking so `onStartInput` / `onStartInputView` share one source of truth.
 */
class EditorSessionController {

    var snapshot: EditorSessionSnapshot = EditorSessionSnapshot()
        private set

    var currentEditorInfo: EditorInfo? = null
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
        restarting: Boolean = false,
        fromInputViewStart: Boolean = false
    ): Boolean {
        currentEditorInfo = info
        val inputType = info?.inputType ?: InputType.TYPE_NULL
        val imeOptions = info?.imeOptions ?: 0
        val packageName = info?.packageName.orEmpty()
        val fieldId = info?.fieldId ?: 0
        val hintText = info?.hintText?.toString().orEmpty()
        val initialSelStart = info?.initialSelStart ?: -1
        val initialSelEnd = info?.initialSelEnd ?: -1
        val extraHints = info?.extras?.getStringArray("autofillHints")
            ?: info?.extras?.getString("autofillHints")?.let { arrayOf(it) }
        val sensitive = SensitiveEditorGuard.isSensitiveEditor(info)
        val field = EditorField.detect(
            inputType = inputType,
            fieldName = info?.fieldName,
            hint = hintText.takeIf { it.isNotEmpty() },
            label = info?.label?.toString(),
            autofillHints = extraHints
        )
        val nextPrivate = sensitive || field.isPrivate(imeOptions)
        val fieldName = info?.fieldName.orEmpty()
        val label = info?.label?.toString().orEmpty()
        val fingerprint = "$packageName|$fieldId|$fieldName|$label|$inputType|$imeOptions|$hintText|$initialSelStart|$initialSelEnd"
        val isNewEditor = if (fromInputViewStart) {
            fingerprint != lastFingerprint || snapshot.privateEditor != nextPrivate
        } else {
            !restarting || fingerprint != lastFingerprint || snapshot.privateEditor != nextPrivate
        }
        lastFingerprint = fingerprint

        return updateFromRaw(
            packageName = packageName,
            inputType = inputType,
            imeOptions = imeOptions,
            hintText = hintText,
            fieldName = fieldName,
            label = label.takeIf { it.isNotEmpty() },
            autofillHints = extraHints,
            enterKeyAlwaysNewline = enterKeyAlwaysNewline,
            incrementGeneration = isNewEditor,
            sensitiveEditor = sensitive
        )
    }

    /** Refreshes IME action resolution when preferences change while an editor is active. */
    fun refreshImeAction(enterKeyAlwaysNewline: Boolean) {
        val info = currentEditorInfo
        val resolved = ImeActionResolver.resolve(
            imeOptions = info?.imeOptions ?: 0,
            inputType = info?.inputType ?: 0,
            alwaysNewline = enterKeyAlwaysNewline,
            packageName = info?.packageName.orEmpty()
        )
        resolvedImeAction = resolved
        snapshot = snapshot.copy(imeActionLabel = resolved.label)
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
        incrementGeneration: Boolean = true,
        sensitiveEditor: Boolean = false
    ): Boolean {
        val field = EditorField.detect(
            inputType = inputType,
            fieldName = fieldName.takeIf { it.isNotEmpty() },
            hint = hintText.takeIf { it.isNotEmpty() },
            label = label,
            autofillHints = autofillHints
        )
        editorField = field
        val isPrivate = sensitiveEditor || field.isPrivate(imeOptions)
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
        val langAllowed = !isPrivate && field.allowsLearning(imeOptions)
        val isUrl = field == EditorField.URL
        val isEmail = field == EditorField.EMAIL || smartType == SmartFieldType.EMAIL
        val nextGen = if (incrementGeneration) snapshot.generation + 1L else snapshot.generation

        snapshot = EditorSessionSnapshot(
            generation = nextGen,
            packageName = packageName,
            inputType = inputType,
            imeOptions = imeOptions,
            privateEditor = isPrivate,
            isPasswordField = field == EditorField.PASSWORD,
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
        currentEditorInfo = null
        editorField = EditorField.UNKNOWN
        resolvedImeAction = ResolvedImeAction(KeyActionLabel.ENTER, insertNewlineDirectly = true)
        snapshot = EditorSessionSnapshot(generation = snapshot.generation + 1L)
    }
}
