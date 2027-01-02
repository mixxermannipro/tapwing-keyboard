// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.data.KeyboardLocales

/**
 * Resolves subtle corner umlaut hints (`ä`, `ö`, `ü`, `ß`) shown on German QWERTZ keys
 * when the dedicated German umlaut row/columns setting is turned off.
 */
internal fun resolveGermanUmlautCornerHint(
    label: String,
    locale: String,
    showGermanUmlautKeys: Boolean
): String? {
    if (showGermanUmlautKeys || KeyboardLocales.baseLang(locale) != "de") return null
    return when (label.lowercase()) {
        "a" -> "ä"
        "o" -> "ö"
        "u" -> "ü"
        "s" -> "ß"
        else -> null
    }
}
