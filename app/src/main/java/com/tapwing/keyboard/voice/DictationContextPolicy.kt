// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import android.text.InputType
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ime.EditorSessionSnapshot
import com.tapwing.keyboard.ui.keyboard.KeyActionLabel

enum class DictationFieldCategory {
    EMAIL,
    CHAT,
    SEARCH,
    CODE,
    NOTE,
    GENERAL;

    val suppressAutoFormatting: Boolean
        get() = this == CODE || this == SEARCH

    val promptHint: String
        get() = when (this) {
            EMAIL -> "Email field: clear greeting/closing punctuation and clean paragraphs."
            CHAT -> "Messaging/chat field: natural, concise conversational phrasing."
            SEARCH -> "Search query field: keep concise, preserve exact keywords, avoid adding terminal periods."
            CODE -> "Code/technical field: preserve identifiers, casing, symbols, and formatting verbatim; do not add prose punctuation or bullet lists."
            NOTE -> "Notes/document field: organize enumerations cleanly with paragraphs or bullets."
            GENERAL -> "General text field."
        }
}

internal data class DictationContextBundle(
    val fieldCategory: DictationFieldCategory,
    val surroundingBeforeForLocal: String,
    val surroundingBeforeForCloud: String,
    val customVocabulary: Set<String>,
    val customVocabularyForCloud: Set<String> = emptySet()
)

/**
 * Classifies the active editor by field type & app package and enforces strict privacy boundaries:
 * - Private/incognito/no-personalized-learning editors NEVER expose surrounding text or vocabulary.
 * - Cloud providers NEVER receive cursor context unless `prefs.voiceCloudSendContext` is explicitly ON.
 * - Cloud providers NEVER receive learned words/profile names unless `prefs.voiceCloudSendVocabulary` is ON.
 */
internal object DictationContextPolicy {

    private val EMAIL_PACKAGES = setOf(
        "com.google.android.gm",
        "com.microsoft.office.outlook",
        "com.fsck.k9",
        "net.thunderbird.android",
        "me.proton.android.mail",
        "ch.protonmail.android",
        "de.gmx.mobile.android.mail",
        "de.web.mobile.android.mail"
    )
    private val CHAT_PACKAGES = setOf(
        "com.whatsapp",
        "org.telegram.messenger",
        "org.thoughtcrime.securesms",
        "com.discord",
        "com.Slack",
        "com.facebook.orca",
        "com.viber.voip",
        "com.google.android.apps.messaging"
    )
    private val CODE_PACKAGES = setOf(
        "com.termux",
        "com.github.android",
        "io.spck",
        "com.foxdebug.acode",
        "com.qpython.qpy"
    )
    private val NOTE_PACKAGES = setOf(
        "com.google.android.keep",
        "md.obsidian",
        "notion.id",
        "com.microsoft.office.onenote",
        "net.sourceforge.opencamera"
    )

    /**
     * Returns true for any field where surrounding editor text and custom personal vocabulary
     * MUST NOT be read or sent (passwords, PINs, OTP/numeric codes, phone numbers, URL bars,
     * private editors, or non-interactive fields).
     */
    fun isSensitiveContextField(snapshot: EditorSessionSnapshot): Boolean {
        if (snapshot.privateEditor || snapshot.isPasswordField || (!snapshot.interactiveTypingAllowed && !snapshot.languageToolsAllowed)) {
            return true
        }
        if (snapshot.isUrlField || snapshot.smartFieldType == SmartFieldType.WEBSITE) {
            return true
        }
        if (snapshot.smartFieldType == SmartFieldType.PHONE) {
            return true
        }
        val inputClass = snapshot.inputType and InputType.TYPE_MASK_CLASS
        return inputClass == InputType.TYPE_CLASS_NUMBER || inputClass == InputType.TYPE_CLASS_PHONE
    }

    fun classifyField(snapshot: EditorSessionSnapshot): DictationFieldCategory {
        val pkg = snapshot.packageName.lowercase()
        return when {
            snapshot.isUrlField || snapshot.smartFieldType == SmartFieldType.WEBSITE ||
                snapshot.imeActionLabel == KeyActionLabel.SEARCH ||
                pkg.contains("search") || pkg.contains("browser") || pkg == "com.android.chrome" ->
                DictationFieldCategory.SEARCH
            pkg in CODE_PACKAGES || pkg.contains("terminal") || pkg.contains("code") ->
                DictationFieldCategory.CODE
            snapshot.isEmailField || snapshot.smartFieldType == SmartFieldType.EMAIL ||
                pkg in EMAIL_PACKAGES || pkg.contains("mail") ->
                DictationFieldCategory.EMAIL
            pkg in CHAT_PACKAGES || pkg.contains("messag") || pkg.contains("chat") ->
                DictationFieldCategory.CHAT
            pkg in NOTE_PACKAGES || pkg.contains("note") || pkg.contains("docs") ->
                DictationFieldCategory.NOTE
            else -> DictationFieldCategory.GENERAL
        }
    }

    fun buildContextBundle(
        snapshot: EditorSessionSnapshot,
        prefs: TapwingPrefs,
        rawSurroundingBefore: String,
        customVocabulary: Set<String>
    ): DictationContextBundle {
        val category = classifyField(snapshot)
        if (isSensitiveContextField(snapshot) || prefs.incognitoMode || !snapshot.languageToolsAllowed) {
            return DictationContextBundle(
                fieldCategory = category,
                surroundingBeforeForLocal = "",
                surroundingBeforeForCloud = "",
                customVocabulary = emptySet(),
                customVocabularyForCloud = emptySet()
            )
        }
        val cleanBefore = rawSurroundingBefore.takeLast(240)
        return DictationContextBundle(
            fieldCategory = category,
            surroundingBeforeForLocal = cleanBefore,
            surroundingBeforeForCloud = if (prefs.voiceCloudSendContext) cleanBefore else "",
            customVocabulary = customVocabulary,
            customVocabularyForCloud = if (prefs.voiceCloudSendVocabulary) customVocabulary else emptySet()
        )
    }
}
