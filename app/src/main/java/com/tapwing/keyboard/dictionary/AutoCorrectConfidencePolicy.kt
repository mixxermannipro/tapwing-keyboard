// SPDX-License-Identifier: MIT

package com.tapwing.keyboard.dictionary

data class RetroactiveGrammarChip(
    val originalPhrase: String,
    val suggestedPhrase: String,
    val replaceCharCount: Int
)

/**
 * Pure JVM confidence & trust policy for autocorrect and adaptive learning:
 * - protects `@handles`, `#hashtags`, URLs, `camelCase`, `snake_case`, numeric/code tokens,
 *   and mid-sentence proper nouns from silent auto-replacement,
 * - maintains session-scoped Backspace-Undo soft suppression for rejected `(typed -> corrected)` pairs,
 * - blocks immediately undone tokens and obvious gibberish from being learned,
 * - surfaces clickable (never silent) 2-word retroactive grammar fix chips for DACH/EN confusions.
 */
object AutoCorrectConfidencePolicy {

    private val URL_HINT_REGEX = Regex("""^(?:https?://|www\.)|\.[a-z]{2,6}(?:/|$)""", RegexOption.IGNORE_CASE)
    private val VOWELS_REGEX = Regex("""[aeiouyäöüAEIOUYÄÖÜ]""")

    private val RETROACTIVE_FIXES_DE: List<Pair<Regex, String>> = listOf(
        Regex("""\bseid\s+(gestern|heute|morgen|einem|einer|zwei|drei|vier|fünf|langem|kurzem|wochen|tagen|monaten|jahren)\b""", RegexOption.IGNORE_CASE) to "seit",
        Regex("""\bwie\s+lange\s+seid\b""", RegexOption.IGNORE_CASE) to "wie lange seit"
    )

    private val RETROACTIVE_FIXES_EN: List<Pair<Regex, String>> = listOf(
        Regex("""\byour\s+welcome\b""", RegexOption.IGNORE_CASE) to "you're welcome",
        Regex("""\bshould\s+of\b""", RegexOption.IGNORE_CASE) to "should have",
        Regex("""\bwould\s+of\b""", RegexOption.IGNORE_CASE) to "would have",
        Regex("""\bcould\s+of\b""", RegexOption.IGNORE_CASE) to "could have"
    )

    /**
     * Returns true when [word] looks like an identifier, handle, hashtag, URL, number/code,
     * or mid-sentence proper noun that must not be silently replaced by autocorrect.
     */
    fun isProtectedFromAutoCorrect(
        word: String,
        atSentenceStart: Boolean,
        isKnownCommonLowercaseWord: Boolean = false
    ): Boolean {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.startsWith("@") || trimmed.startsWith("#")) return true
        if ('_' in trimmed || '/' in trimmed || '\\' in trimmed || ':' in trimmed) return true
        if (trimmed.any { it.isDigit() }) return true
        if (URL_HINT_REGEX.containsMatchIn(trimmed)) return true
        // camelCase / PascalCase / ACRONYMs (at least one uppercase after index 0)
        if (trimmed.length >= 2 && trimmed.drop(1).any { it.isUpperCase() } && trimmed.any { it.isLowerCase() }) {
            return true
        }
        if (trimmed.length >= 2 && trimmed.all { !it.isLetter() || it.isUpperCase() }) {
            return true
        }
        // Mid-sentence capitalized unknown token is likely a proper noun (person/brand/place).
        if (!atSentenceStart && trimmed.first().isUpperCase() && !isKnownCommonLowercaseWord) {
            return true
        }
        return false
    }

    /**
     * Determines whether a `(typed -> corrected)` pair may be silently auto-corrected given
     * session Backspace-Undo soft suppressions and token protection rules.
     */
    fun shouldAllowSilentAutoCorrect(
        typed: String,
        candidate: String,
        atSentenceStart: Boolean,
        rejectedPairs: Set<Pair<String, String>>,
        isKnownCommonLowercaseWord: Boolean = false
    ): Boolean {
        if (typed.equals(candidate, ignoreCase = false)) return false
        if ((typed.lowercase() to candidate.lowercase()) in rejectedPairs) return false
        if (isProtectedFromAutoCorrect(typed, atSentenceStart, isKnownCommonLowercaseWord)) return false
        return true
    }

    /**
     * Zero-typo learning guard: prevents learning tokens that were immediately undone or look
     * like repeated-character keyboard mash / vowel-less gibberish.
     */
    fun shouldLearnWord(
        word: String,
        wasRecentlyUndone: Boolean
    ): Boolean {
        if (wasRecentlyUndone) return false
        val trimmed = word.trim()
        if (trimmed.length < 2 || trimmed.length > 40) return false
        if (trimmed.any { it.isDigit() || it == '_' || it == '@' || it == '#' }) return false
        if (trimmed.none { it.isLetter() }) return false
        // Reject 4+ identical consecutive characters (e.g. "haaaallo" / "zzzz").
        if (Regex("""(.)\1{3,}""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) return false
        // Reject long pure-consonant mash (length >= 6 with zero vowels).
        if (trimmed.length >= 6 && !VOWELS_REGEX.containsMatchIn(trimmed)) return false
        return true
    }

    /**
     * Returns a clickable (never silently applied) 2-word retroactive grammar fix chip when the
     * trailing text matches a high-confidence DACH/EN confusion pattern.
     */
    fun detectRetroactiveGrammarChip(
        textBeforeCursor: String,
        baseLang: String
    ): RetroactiveGrammarChip? {
        val trimmed = textBeforeCursor.trimEnd()
        if (trimmed.length < 6) return null
        val tail = if (trimmed.length > 48) trimmed.takeLast(48) else trimmed

        if (baseLang == "de") {
            val match = RETROACTIVE_FIXES_DE[0].first.find(tail)
            if (match != null && match.range.last == tail.lastIndex) {
                val orig = match.value
                val firstWord = orig.substringBefore(' ')
                val fixedFirst = if (firstWord.first().isUpperCase()) "Seit" else "seit"
                val fixed = fixedFirst + orig.substring(firstWord.length)
                return RetroactiveGrammarChip(
                    originalPhrase = orig,
                    suggestedPhrase = fixed,
                    replaceCharCount = orig.length + (textBeforeCursor.length - trimmed.length)
                )
            }
            return null
        }

        if (baseLang == "en") {
            for ((regex, replacement) in RETROACTIVE_FIXES_EN) {
                val match = regex.find(tail) ?: continue
                if (match.range.last == tail.lastIndex) {
                    val orig = match.value
                    val fixed = if (orig.first().isUpperCase()) {
                        replacement.replaceFirstChar { it.uppercaseChar() }
                    } else {
                        replacement
                    }
                    return RetroactiveGrammarChip(
                        originalPhrase = orig,
                        suggestedPhrase = fixed,
                        replaceCharCount = orig.length + (textBeforeCursor.length - trimmed.length)
                    )
                }
            }
        }
        return null
    }
}
