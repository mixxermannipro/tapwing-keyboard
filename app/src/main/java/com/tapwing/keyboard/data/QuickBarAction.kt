// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.data

/**
 * Available shortcuts that the user can pin to and freely reorder in the top keyboard strip.
 */
enum class QuickBarAction {
    WRITING_TOOLS,
    CLIPBOARD,
    TEXT_EDIT,
    SETTINGS,
    RESIZE,
    EMOJI,
    ONE_HANDED,
    INCOGNITO,
    APPLE_MODE,
    LANGUAGE,
    UNDO,
    SNIPPETS,
    TRANSLATE;

    companion object {
        val DEFAULT_ACTIONS: List<QuickBarAction> = listOf(
            SETTINGS,
            WRITING_TOOLS,
            TRANSLATE,
            CLIPBOARD
        )

        /**
         * Core quick actions always exposed alongside suggestions, autofill chips,
         * and the voice microphone in the slim 44 dp hardware-keyboard companion bar.
         */
        val COMPANION_BAR_ACTIONS: List<QuickBarAction> = listOf(
            CLIPBOARD,
            EMOJI
        )

        const val MAX_PINNED_ACTIONS: Int = 8
        private const val EMPTY_SENTINEL: String = "__EMPTY__"

        fun serialize(actions: List<QuickBarAction>): String {
            val cleaned = actions.distinct().take(MAX_PINNED_ACTIONS)
            return if (cleaned.isEmpty()) {
                EMPTY_SENTINEL
            } else {
                cleaned.joinToString(separator = ",") { it.name }
            }
        }

        fun parse(raw: String?): List<QuickBarAction> {
            if (raw == null) return DEFAULT_ACTIONS
            val trimmed = raw.trim()
            if (trimmed == EMPTY_SENTINEL) return emptyList()
            if (trimmed.isEmpty()) return DEFAULT_ACTIONS

            val parsed = trimmed.split(',')
                .mapNotNull { token ->
                    val name = token.trim()
                    if (name.isEmpty()) null else runCatching { valueOf(name) }.getOrNull()
                }
                .distinct()
                .take(MAX_PINNED_ACTIONS)

            return parsed.ifEmpty { DEFAULT_ACTIONS }
        }

        fun fromLegacyToggles(
            showWritingTools: Boolean,
            showClipboard: Boolean,
            @Suppress("UNUSED_PARAMETER") showScanText: Boolean
        ): List<QuickBarAction> = DEFAULT_ACTIONS.filter { action ->
            when (action) {
                WRITING_TOOLS -> showWritingTools
                CLIPBOARD -> showClipboard
                else -> true
            }
        }

        fun move(
            list: List<QuickBarAction>,
            fromIndex: Int,
            toIndex: Int
        ): List<QuickBarAction> {
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
                return list
            }
            val mutable = list.toMutableList()
            val item = mutable.removeAt(fromIndex)
            mutable.add(toIndex, item)
            return mutable.toList()
        }

        fun add(
            list: List<QuickBarAction>,
            action: QuickBarAction
        ): List<QuickBarAction> {
            if (action in list || list.size >= MAX_PINNED_ACTIONS) return list
            return list + action
        }

        fun remove(
            list: List<QuickBarAction>,
            action: QuickBarAction
        ): List<QuickBarAction> = list.filterNot { it == action }
    }
}

/**
 * Pure compact-mode state for rendering a slim 44 dp companion bar instead of
 * soft keys when a physical/hardware keyboard is active.
 */
data class HardwareKeyboardCompactState(
    val hardwareKeyboardActive: Boolean,
    val softKeysExpanded: Boolean = false,
    val showImeWithHardKeyboard: Boolean = false
) {
    val showCompanionBar: Boolean
        get() = hardwareKeyboardActive && !softKeysExpanded && !showImeWithHardKeyboard

    val showSoftKeys: Boolean
        get() = !hardwareKeyboardActive || softKeysExpanded || showImeWithHardKeyboard

    companion object {
        const val COMPANION_BAR_HEIGHT_DP: Int = 44

        // Mirrors android.content.res.Configuration constants so state logic stays pure JVM testable.
        const val HARD_KEYBOARD_HIDDEN_UNDEFINED: Int = 0
        const val HARD_KEYBOARD_HIDDEN_NO: Int = 1
        const val HARD_KEYBOARD_HIDDEN_YES: Int = 2
        const val KEYBOARD_UNDEFINED: Int = 0
        const val KEYBOARD_NO_KEYS: Int = 1
        const val KEYBOARD_QWERTY: Int = 2
        const val KEYBOARD_12KEY: Int = 3

        /**
         * Returns true when the device configuration reports an attached, unhidden physical keyboard.
         */
        fun isHardwareKeyboardActive(
            hardKeyboardHidden: Int,
            keyboardType: Int
        ): Boolean =
            hardKeyboardHidden == HARD_KEYBOARD_HIDDEN_NO &&
                keyboardType != KEYBOARD_UNDEFINED &&
                keyboardType != KEYBOARD_NO_KEYS

        /**
         * Resolves whether the slim companion bar or the full soft keyboard should be rendered.
         */
        fun resolve(
            hardKeyboardHidden: Int,
            keyboardType: Int,
            softKeysExpanded: Boolean = false,
            panelOpen: Boolean = false,
            showImeWithHardKeyboard: Boolean = false
        ): HardwareKeyboardCompactState = HardwareKeyboardCompactState(
            hardwareKeyboardActive = isHardwareKeyboardActive(hardKeyboardHidden, keyboardType),
            softKeysExpanded = softKeysExpanded || panelOpen,
            showImeWithHardKeyboard = showImeWithHardKeyboard
        )

        /**
         * Keeps the IME input view visible when a hardware keyboard is active so the
         * companion bar can render even if the system would otherwise hide soft keys.
         */
        fun shouldEvaluateInputViewShown(
            systemWantsInputView: Boolean,
            hardwareKeyboardActive: Boolean
        ): Boolean = systemWantsInputView || hardwareKeyboardActive
    }
}
