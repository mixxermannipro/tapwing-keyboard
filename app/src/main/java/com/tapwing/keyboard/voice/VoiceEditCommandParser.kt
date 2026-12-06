// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.emoji.EmojiCatalog

internal sealed interface VoiceEditCommand {
    data class ReplaceText(val target: String, val replacement: String) : VoiceEditCommand
    data class AppendEmojis(val emojis: String) : VoiceEditCommand
    data class Rewrite(val action: WritingAction) : VoiceEditCommand
}

/**
 * Parses free-form Rambler-style voice editing commands in German and English:
 * - targeted replacements ("ändere blau zu grün", "ersetze Samstag durch Sonntag", "change blue to green")
 * - style/tone rewrites ("mach das professioneller", "kürzer und direkter", "make it more formal")
 * - spoken emoji additions ("füge ein Sushi-Emoji hinzu", "füge ein paar Emojis hinzu", "add a thumbs up emoji")
 */
internal object VoiceEditCommandParser {

    private val deReplaceRegex = Regex(
        """^(?:bitte\s+)?(?:ändere|aendere)\s+(.+?)\s+(?:zu|in)\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val deSubstituteRegex = Regex(
        """^(?:bitte\s+)?(?:ersetze|tausche)\s+(.+?)\s+(?:durch|gegen|mit)\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enReplaceRegex = Regex(
        """^(?:please\s+)?(?:change|replace)\s+(.+?)\s+(?:to|with|for)\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )

    private val deEmojiMultiRegex = Regex(
        """^(?:bitte\s+)?(?:füge|fuege|mach|setze)\s+(?:noch\s+)?(?:ein\s+paar|mehrere|einige|2|zwei|3|drei)\s+emojis?(?:\s+(?:hinzu|dazu|ein|rein))?[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enEmojiMultiRegex = Regex(
        """^(?:please\s+)?(?:add|insert|put)\s+(?:a\s+few|some|multiple|several)\s+emojis?[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val deEmojiSingleRegex = Regex(
        """^(?:bitte\s+)?(?:füge|fuege|mach|setze)\s+(?:noch\s+)?(?:ein|eine|einen)?\s*(.+?)[-\s]*emoji(?:\s+(?:hinzu|dazu|ein|rein))?[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enEmojiSingleRegex = Regex(
        """^(?:please\s+)?(?:add|insert|put)\s+(?:an?|the)?\s*(.+?)[-\s]*emoji[.!?]*$""",
        RegexOption.IGNORE_CASE
    )

    private val punctuationTrimChars = charArrayOf('"', '\'', '„', '“', '”', '«', '»', '.', '!', '?')

    fun parse(rawTranscript: String): VoiceEditCommand? {
        val clean = rawTranscript.trim()
        if (clean.isEmpty()) return null

        // 1. Targeted word/phrase replacement
        for (regex in listOf(deReplaceRegex, deSubstituteRegex, enReplaceRegex)) {
            val match = regex.matchEntire(clean) ?: continue
            val target = match.groupValues[1].trim(*punctuationTrimChars).trim()
            val replacement = match.groupValues[2].trim(*punctuationTrimChars).trim()
            if (target.isNotEmpty() && replacement.isNotEmpty() && !target.equals(replacement, ignoreCase = false)) {
                return VoiceEditCommand.ReplaceText(target = target, replacement = replacement)
            }
        }

        // 2. Spoken emoji addition
        if (deEmojiMultiRegex.matches(clean) || enEmojiMultiRegex.matches(clean)) {
            return VoiceEditCommand.AppendEmojis("😊✨")
        }
        val singleEmojiMatch = deEmojiSingleRegex.matchEntire(clean) ?: enEmojiSingleRegex.matchEntire(clean)
        if (singleEmojiMatch != null) {
            val query = singleEmojiMatch.groupValues[1].trim(*punctuationTrimChars).trim()
            val resolved = resolveEmojiByKeyword(query)
            if (resolved != null) {
                return VoiceEditCommand.AppendEmojis(resolved)
            }
        }

        // 3. Free-form style/tone/format rewrite (guarded to short directive utterances)
        val wordCount = clean.split(' ').count { it.isNotBlank() }
        if (wordCount <= 12) {
            val lower = clean.lowercase().trimEnd('.', '!', '?')
            val isDirective = lower.contains("klingt") ||
                lower.contains("formulier") ||
                lower.contains("mach") ||
                lower.contains("schreib") ||
                lower.contains("kürzer") ||
                lower.contains("direkter") ||
                lower.contains("professioneller") ||
                lower.contains("formell") ||
                lower.contains("lockerer") ||
                lower.contains("freundlicher") ||
                lower.contains("stichpunkt") ||
                lower.contains("zusammenfass") ||
                lower.contains("korrigier") ||
                lower.contains("übersetz") ||
                lower.contains("make it") ||
                lower.contains("sound more") ||
                lower.contains("more professional") ||
                lower.contains("more formal") ||
                lower.contains("shorter") ||
                lower.contains("concise") ||
                lower.contains("more direct") ||
                lower.contains("more casual") ||
                lower.contains("friendlier") ||
                lower.contains("bullet") ||
                lower.contains("summarize") ||
                lower.contains("proofread") ||
                lower.contains("rephrase") ||
                lower.contains("translate")
            if (isDirective) {
                val action = when {
                    "professionell" in lower || "formell" in lower || "seriös" in lower ||
                        "professional" in lower || "formal" in lower -> WritingAction.PROFESSIONAL
                    "kürzer" in lower || "direkter" in lower || "knapp" in lower ||
                        "shorter" in lower || "concise" in lower || "direct" in lower -> WritingAction.CONCISE
                    "freundlicher" in lower || "locker" in lower || "casual" in lower ||
                        "friendly" in lower || "friendlier" in lower -> WritingAction.CASUAL
                    "herzlicher" in lower || "wärmer" in lower || "emotive" in lower ||
                        "warmer" in lower -> WritingAction.EMOTIVE
                    "stichpunkt" in lower || "liste" in lower || "bullet" in lower -> WritingAction.BULLET_LIST
                    "zusammenfass" in lower || "summarize" in lower -> WritingAction.SUMMARIZE
                    "korrigier" in lower || "proofread" in lower || "grammar" in lower -> WritingAction.PROOFREAD
                    "übersetz" in lower || "translate" in lower -> WritingAction.TRANSLATE
                    "umformulier" in lower || "rephrase" in lower -> WritingAction.REPHRASE
                    else -> null
                }
                if (action != null) {
                    return VoiceEditCommand.Rewrite(action)
                }
            }
        }

        return null
    }

    internal fun resolveEmojiByKeyword(rawQuery: String): String? {
        val query = rawQuery.lowercase().trim()
        if (query.isEmpty()) return null
        val aliasMap = mapOf(
            "sushi" to "🍣",
            "pizza" to "🍕",
            "kaffee" to "☕",
            "coffee" to "☕",
            "bier" to "🍺",
            "beer" to "🍺",
            "daumen hoch" to "👍",
            "thumbs up" to "👍",
            "herz" to "❤️",
            "heart" to "❤️",
            "feuer" to "🔥",
            "fire" to "🔥",
            "rakete" to "🚀",
            "rocket" to "🚀",
            "häkle" to "✅",
            "häkchen" to "✅",
            "check" to "✅",
            "stern" to "⭐",
            "star" to "⭐",
            "danke" to "🙏",
            "pray" to "🙏",
            "party" to "🎉",
            "feier" to "🎉",
            "lächel" to "😊",
            "smile" to "😊",
            "lachen" to "😂",
            "laugh" to "😂"
        )
        aliasMap[query]?.let { return it }

        val tokens = query.split(' ', '-').filter { it.length >= 2 }
        var partialMatch: String? = null
        for (cat in EmojiCatalog.categories) {
            for ((emoji, keywords) in cat.emojis) {
                val kwWords = keywords.lowercase().split(' ')
                if (query in kwWords) return emoji
                if (partialMatch == null && tokens.isNotEmpty() && tokens.all { t -> kwWords.any { it.contains(t) } }) {
                    partialMatch = emoji
                }
            }
        }
        return partialMatch
    }

    /**
     * Replaces the last occurrence of [target] in [existingText] with [replacement],
     * matching case-insensitively when needed and preserving leading uppercase.
     */
    fun applyReplacement(existingText: String, target: String, replacement: String): String? {
        if (existingText.isEmpty() || target.isEmpty()) return null
        var idx = existingText.lastIndexOf(target, ignoreCase = false)
        if (idx < 0) {
            idx = existingText.lastIndexOf(target, ignoreCase = true)
        }
        if (idx < 0) return null
        val originalSlice = existingText.substring(idx, idx + target.length)
        val adjustedReplacement = if (
            originalSlice.firstOrNull()?.isUpperCase() == true &&
            replacement.firstOrNull()?.isLowerCase() == true
        ) {
            replacement.replaceFirstChar { it.uppercaseChar() }
        } else {
            replacement
        }
        return buildString(existingText.length - target.length + adjustedReplacement.length) {
            append(existingText, 0, idx)
            append(adjustedReplacement)
            append(existingText, idx + target.length, existingText.length)
        }
    }
}
