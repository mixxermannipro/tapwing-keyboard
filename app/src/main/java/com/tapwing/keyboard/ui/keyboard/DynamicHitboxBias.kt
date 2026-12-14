// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.dictionary.SuggestionChip
import com.tapwing.keyboard.dictionary.SuggestionEngine

/**
 * Pure JVM-testable probability weights for LM/N-gram-guided dynamic key hitboxes.
 * Strictly disabled in password, URL, email, and incognito fields.
 */
internal fun isHitboxBiasAllowed(
    isPasswordField: Boolean,
    fieldContext: KeyboardFieldContext,
    incognitoMode: Boolean
): Boolean = !isPasswordField &&
    fieldContext != KeyboardFieldContext.URL &&
    fieldContext != KeyboardFieldContext.EMAIL &&
    !incognitoMode

/**
 * Computes normalized `[0f..1f]` next-letter weights from active suggestion chips and
 * local vocabulary prefix continuations. Returns an empty map whenever field or privacy
 * rules disallow hitbox biasing.
 */
internal fun computeNextCharWeights(
    suggestions: List<SuggestionChip>,
    isPasswordField: Boolean,
    fieldContext: KeyboardFieldContext = KeyboardFieldContext.DEFAULT,
    incognitoMode: Boolean = false,
    locale: String = "de"
): Map<Char, Float> {
    if (!isHitboxBiasAllowed(isPasswordField, fieldContext, incognitoMode)) {
        return emptyMap()
    }
    if (suggestions.isEmpty()) return emptyMap()

    val weights = HashMap<Char, Float>(8)
    var activePrefix: String? = null

    suggestions.take(5).forEachIndexed { idx, chip ->
        if (chip.isEmoji || chip.isMath) return@forEachIndexed
        val pos = chip.replaceCharCount
        if (pos > 0 && chip.text.length > pos) {
            if (activePrefix == null) {
                activePrefix = chip.text.substring(0, pos)
            }
            val ch = chip.text[pos].lowercaseChar()
            if (ch.isLetter()) {
                val rankW = when (idx) {
                    0 -> 1.0f
                    1 -> 0.72f
                    2 -> 0.50f
                    3 -> 0.35f
                    else -> 0.24f
                }
                val prev = weights[ch] ?: 0f
                if (rankW > prev) weights[ch] = rankW
            }
        } else if (pos == 0 && chip.text.isNotEmpty()) {
            // Next-word N-gram/bigram prediction right after space: bias initial letters.
            val ch = chip.text[0].lowercaseChar()
            if (ch.isLetter()) {
                val rankW = when (idx) {
                    0 -> 0.85f
                    1 -> 0.58f
                    2 -> 0.38f
                    3 -> 0.25f
                    else -> 0.16f
                }
                val prev = weights[ch] ?: 0f
                if (rankW > prev) weights[ch] = rankW
            }
        }
    }

    val prefix = activePrefix
    if (!prefix.isNullOrEmpty()) {
        val dictWeights = SuggestionEngine.prefixNextCharWeights(prefix, locale)
        for ((ch, dw) in dictWeights) {
            val prev = weights[ch] ?: 0f
            if (dw > prev) weights[ch] = dw
        }
    }

    return weights
}
