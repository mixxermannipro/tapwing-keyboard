// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.WritingAction
import com.tapwing.keyboard.emoji.EmojiCatalog
import java.text.Normalizer
import kotlin.math.abs

internal sealed interface VoiceEditCommand {
    data class ReplaceText(val target: String, val replacement: String) : VoiceEditCommand
    data class AppendEmojis(
        val emojis: String,
        val isContextual: Boolean = false,
        val count: Int = 1
    ) : VoiceEditCommand
    data class Rewrite(val action: WritingAction) : VoiceEditCommand
    data class Plan(val plan: VoicePlan) : VoiceEditCommand
}

/**
 * Parses free-form voice editing commands and single-utterance dictation+command mixes:
 * - targeted & fuzzy-tolerant replacements ("ändere Samstach zu Sonntag", "change Friday to Monday")
 * - insert & delete operations ("lösche vielleicht", "füge am Ende Danke hinzu")
 * - style/tone rewrites ("mach das professioneller", "mach es höflicher", "make it bullet points")
 * - targeted & context-aware emoji additions ("füge ein Sushi-Emoji hinzu", "füge passende Emojis hinzu")
 * - combined multi-op commands ("ändere Samstag zu Sonntag und mach es höflicher")
 * - single-utterance dictation + trailing command ("Wir treffen uns Samstag, ändere Samstag zu Sonntag")
 */
internal object VoiceEditCommandParser {

    private val deReplaceRegex = Regex(
        """^(?:bitte\s+)?(?:ändere|aendere)\s+(.+?)\s+(?:zu|in|auf)\s+(.+?)[.!?]*$""",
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
    private val multiLangReplaceRegexes = listOf(
        Regex("""^(?:s'il vous plaît\s+)?(?:remplace|change)\s+(.+?)\s+(?:par|en)\s+(.+?)[.!?]*$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:por favor\s+)?(?:cambia|reemplaza)\s+(.+?)\s+(?:a|por|en)\s+(.+?)[.!?]*$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:per favore\s+)?(?:cambia|sostituisci)\s+(.+?)\s+(?:in|con)\s+(.+?)[.!?]*$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:verander|vervang)\s+(.+?)\s+(?:in|door|naar)\s+(.+?)[.!?]*$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:zmień|zastąp)\s+(.+?)\s+(?:na|przez)\s+(.+?)[.!?]*$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:muda|substitui)\s+(.+?)\s+(?:para|por)\s+(.+?)[.!?]*$""", RegexOption.IGNORE_CASE)
    )

    private val deDeleteRegex = Regex(
        """^(?:bitte\s+)?(?:lösche|loesche|streiche|entferne)(?:\s+das\s+wort)?\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enDeleteRegex = Regex(
        """^(?:please\s+)?(?:delete|remove)(?:\s+the\s+word)?\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val multiLangDeleteRegex = Regex(
        """^(?:supprime|elimina|verwijder|usuń|apaga|sil)\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val reservedGlobalDeletePhrases = setOf(
        "das letzte wort", "letzte wort", "den letzten satz", "letzten satz",
        "alles", "text", "last word", "last sentence", "all", "everything"
    )

    private val deInsertAtRegex = Regex(
        """^(?:bitte\s+)?(?:füge|fuege|setze|schreibe)\s+(?:am\s+)?(ende|anfang)\s+(.+?)(?:\s+(?:hinzu|dazu|ein))?[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val deInsertTailRegex = Regex(
        """^(?:bitte\s+)?(?:füge|fuege|setze|schreibe)\s+(.+?)\s+am\s+(ende|anfang)(?:\s+(?:hinzu|dazu|ein))?[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enInsertAtRegex = Regex(
        """^(?:please\s+)?(?:add|insert|put|append)\s+(.+?)\s+at\s+the\s+(end|beginning|start)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enInsertHeadRegex = Regex(
        """^(?:please\s+)?(?:add|insert|put|append)\s+at\s+the\s+(end|beginning|start)\s+(.+?)[.!?]*$""",
        RegexOption.IGNORE_CASE
    )

    private val deEmojiMultiRegex = Regex(
        """^(?:bitte\s+)?(?:füge|fuege|mach|setze)\s+(?:noch\s+)?(?:ein\s+paar|mehrere|einige|passende|2|zwei|3|drei)\s+emojis?(?:\s+(?:hinzu|dazu|ein|rein))?[.!?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val enEmojiMultiRegex = Regex(
        """^(?:please\s+)?(?:add|insert|put)\s+(?:a\s+few|a\s+couple\s+of|some|multiple|several|matching|relevant)\s+emojis?[.!?]*$""",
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

    private val multiOpSplitRegex = Regex(
        """\s*(?:;\s*|,\s*(?:dann|then)\s+|\s+(?:und|and)\s+(?=(?:bitte\s+|please\s+)?(?:ändere|aendere|ersetze|tausche|change|replace|lösche|loesche|streiche|delete|remove|füge|fuege|add|insert|mach|make|klingt|sound|kürzer|shorter|professionell|höflich|polite)))""",
        RegexOption.IGNORE_CASE
    )

    private val trailingDelimiterRegex = Regex("""[,;.–-]\s+|\s+(?=(?:bitte\s+|please\s+)?(?:ändere|aendere|ersetze|tausche|change|replace|lösche|loesche|streiche|delete|remove|füge|fuege|add|insert|mach\s+(?:das|es)|make\s+it)\b)""", RegexOption.IGNORE_CASE)

    private val punctuationTrimChars = charArrayOf('"', '\'', '„', '“', '”', '«', '»', '.', '!', '?')
    private val wordSpanRegex = Regex("""[\p{L}\p{N}]+(?:['’-][\p{L}\p{N}]+)*""")

    fun parse(rawTranscript: String): VoiceEditCommand? {
        val clean = rawTranscript.trim()
        if (clean.isEmpty()) return null

        val plan = parsePlan(clean) ?: return null
        return when (plan) {
            is VoicePlan.Edit -> {
                if (plan.ops.size == 1) {
                    when (val op = plan.ops.first()) {
                        is VoiceEditOp.Replace -> VoiceEditCommand.ReplaceText(op.target, op.replacement)
                        is VoiceEditOp.Restyle -> VoiceEditCommand.Rewrite(op.style.toWritingAction())
                        is VoiceEditOp.AddEmoji -> if (!op.contextual && op.query != null) {
                            val resolved = resolveEmojiByKeyword(op.query)
                            if (resolved != null) VoiceEditCommand.AppendEmojis(resolved) else VoiceEditCommand.Plan(plan)
                        } else if (op.contextual) {
                            VoiceEditCommand.AppendEmojis(
                                emojis = selectContextualEmojis("", op.count),
                                isContextual = true,
                                count = op.count
                            )
                        } else {
                            VoiceEditCommand.Plan(plan)
                        }
                        else -> VoiceEditCommand.Plan(plan)
                    }
                } else {
                    VoiceEditCommand.Plan(plan)
                }
            }
            is VoicePlan.DictateAndEdit -> VoiceEditCommand.Plan(plan)
            is VoicePlan.Dictate -> null
        }
    }

    fun parsePlan(rawTranscript: String): VoicePlan? {
        val clean = rawTranscript.trim()
        if (clean.isEmpty()) return null

        // 1. Check multi-op command splits FIRST so chained commands don't swallow earlier clauses
        parseMultiOpOnly(clean)?.let { ops ->
            return VoicePlan.Edit(ops)
        }

        // 2. Short critique + restyle phrases (e.g. "Das klingt zu locker, mach das professioneller.")
        //    must stay pure Restyle rather than dictating the critique text.
        val wholeWords = clean.split(' ').count { it.isNotBlank() }
        if (wholeWords <= 12 && (clean.contains("klingt", ignoreCase = true) || clean.contains("sounds", ignoreCase = true))) {
            parseSingleOp(clean)?.let { op ->
                if (op is VoiceEditOp.Restyle) return VoicePlan.Edit(listOf(op))
            }
        }

        // 3. Check single-utterance dictation + trailing edit command before loose restyle match
        val boundaryMatches = trailingDelimiterRegex.findAll(clean).toList()
        for (match in boundaryMatches.asReversed()) {
            val prefix = clean.substring(0, match.range.first).trim().trimEnd(',', ';')
            val suffix = clean.substring(match.range.last + 1).trim()
            if (prefix.isEmpty() || suffix.isEmpty()) continue
            val ops = parseEditOpsOnly(suffix) ?: continue
            val prefixLower = prefix.lowercase()
            val prefixStartsWithEditVerb = listOf(
                "ändere", "aendere", "ersetze", "tausche", "change", "replace",
                "lösche", "loesche", "streiche", "delete", "remove",
                "füge", "fuege", "add", "insert"
            ).any { prefixLower.startsWith(it) }
            if (!prefixStartsWithEditVerb && prefix.split(' ').count { it.isNotBlank() } >= 2) {
                return VoicePlan.DictateAndEdit(text = prefix, ops = ops)
            }
        }

        // 3. Whole utterance is a single edit operation
        parseSingleOp(clean)?.let { op ->
            return VoicePlan.Edit(listOf(op))
        }

        return null
    }

    internal fun parseEditOpsOnly(clause: String): List<VoiceEditOp>? {
        val clean = clause.trim()
        if (clean.isEmpty()) return null
        parseMultiOpOnly(clean)?.let { return it }
        parseSingleOp(clean)?.let { return listOf(it) }
        return null
    }

    private fun parseMultiOpOnly(clean: String): List<VoiceEditOp>? {
        val parts = multiOpSplitRegex.split(clean).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val ops = ArrayList<VoiceEditOp>(parts.size)
        for (part in parts) {
            val op = parseSingleOp(part) ?: return null
            ops += op
        }
        return ops
    }

    internal fun parseSingleOp(rawClause: String): VoiceEditOp? {
        val clean = rawClause.trim()
        if (clean.isEmpty()) return null

        // 1. Targeted word/phrase replacement
        for (regex in listOf(deReplaceRegex, deSubstituteRegex, enReplaceRegex) + multiLangReplaceRegexes) {
            val match = regex.matchEntire(clean) ?: continue
            val target = match.groupValues[1].trim(*punctuationTrimChars).trim()
            val replacement = match.groupValues[2].trim(*punctuationTrimChars).trim()
            if (target.isNotEmpty() && replacement.isNotEmpty() && !target.equals(replacement, ignoreCase = false)) {
                return VoiceEditOp.Replace(target = target, replacement = replacement)
            }
        }

        // 2. Spoken emoji addition (contextual multi or targeted single)
        if (deEmojiMultiRegex.matches(clean) || enEmojiMultiRegex.matches(clean)) {
            return VoiceEditOp.AddEmoji(query = null, count = 2, contextual = true)
        }
        val singleEmojiMatch = deEmojiSingleRegex.matchEntire(clean) ?: enEmojiSingleRegex.matchEntire(clean)
        if (singleEmojiMatch != null) {
            val query = singleEmojiMatch.groupValues[1].trim(*punctuationTrimChars).trim()
            val resolved = resolveEmojiByKeyword(query)
            if (resolved != null) {
                return VoiceEditOp.AddEmoji(query = query, count = 1, contextual = false)
            }
        }

        // 3. Delete word/phrase
        val delMatch = deDeleteRegex.matchEntire(clean)
            ?: enDeleteRegex.matchEntire(clean)
            ?: multiLangDeleteRegex.matchEntire(clean)
        if (delMatch != null) {
            val target = delMatch.groupValues[1].trim(*punctuationTrimChars).trim()
            if (target.isNotEmpty() && target.lowercase() !in reservedGlobalDeletePhrases) {
                return VoiceEditOp.Delete(target = target)
            }
        }

        // 4. Insert at start/end
        deInsertAtRegex.matchEntire(clean)?.let { m ->
            val pos = if (m.groupValues[1].equals("anfang", ignoreCase = true)) InsertPosition.START else InsertPosition.END
            val text = m.groupValues[2].trim(*punctuationTrimChars).trim()
            if (text.isNotEmpty()) return VoiceEditOp.Insert(position = pos, text = text)
        }
        deInsertTailRegex.matchEntire(clean)?.let { m ->
            val text = m.groupValues[1].trim(*punctuationTrimChars).trim()
            val pos = if (m.groupValues[2].equals("anfang", ignoreCase = true)) InsertPosition.START else InsertPosition.END
            if (text.isNotEmpty()) return VoiceEditOp.Insert(position = pos, text = text)
        }
        enInsertAtRegex.matchEntire(clean)?.let { m ->
            val text = m.groupValues[1].trim(*punctuationTrimChars).trim()
            val posRaw = m.groupValues[2].lowercase()
            val pos = if (posRaw == "beginning" || posRaw == "start") InsertPosition.START else InsertPosition.END
            if (text.isNotEmpty()) return VoiceEditOp.Insert(position = pos, text = text)
        }
        enInsertHeadRegex.matchEntire(clean)?.let { m ->
            val posRaw = m.groupValues[1].lowercase()
            val pos = if (posRaw == "beginning" || posRaw == "start") InsertPosition.START else InsertPosition.END
            val text = m.groupValues[2].trim(*punctuationTrimChars).trim()
            if (text.isNotEmpty()) return VoiceEditOp.Insert(position = pos, text = text)
        }

        // 5. Free-form style/tone/format rewrite (guarded to short directive utterances)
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
                lower.contains("höflicher") ||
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
                lower.contains("more polite") ||
                lower.contains("polite") ||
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
                val style = when {
                    "höflich" in lower || "polite" in lower -> VoiceEditStyle.POLITE
                    "professionell" in lower || "formell" in lower || "seriös" in lower ||
                        "professional" in lower || "formal" in lower -> VoiceEditStyle.PROFESSIONAL
                    "kürzer" in lower || "direkter" in lower || "knapp" in lower ||
                        "shorter" in lower || "concise" in lower || "direct" in lower -> VoiceEditStyle.CONCISE
                    "freundlicher" in lower || "lockerer" in lower || "casual" in lower ||
                        "friendly" in lower || "friendlier" in lower -> VoiceEditStyle.CASUAL
                    "herzlicher" in lower || "wärmer" in lower || "emotive" in lower ||
                        "warmer" in lower -> VoiceEditStyle.EMOTIVE
                    "stichpunkt" in lower || "liste" in lower || "bullet" in lower -> VoiceEditStyle.BULLET_LIST
                    "zusammenfass" in lower || "summarize" in lower -> VoiceEditStyle.SUMMARIZE
                    "korrigier" in lower || "proofread" in lower || "grammar" in lower -> VoiceEditStyle.PROOFREAD
                    "umformulier" in lower || "rephrase" in lower -> VoiceEditStyle.REPHRASE
                    else -> null
                }
                if (style != null) {
                    return VoiceEditOp.Restyle(style)
                }
            }
        }
        return null
    }

    internal fun selectContextualEmojis(text: String, count: Int = 2): String {
        val lower = text.lowercase()
        val chosen = LinkedHashSet<String>()
        val topicRules = listOf(
            listOf("pizza") to "🍕",
            listOf("kaffee", "coffee", "espresso", "café") to "☕",
            listOf("sushi") to "🍣",
            listOf("bier", "beer") to "🍺",
            listOf("geburtstag", "birthday", "torte", "kuchen") to "🎂",
            listOf("party", "feier", "celebrat", "congrats", "glückwunsch") to "🎉",
            listOf("flug", "flight", "flieg", "airport", "flughafen", "tokyo", "reise", "travel") to "✈️",
            listOf("zug", "bahn", "train") to "🚆",
            listOf("rakete", "rocket", "launch", "release", "starten") to "🚀",
            listOf("termin", "meeting", "kalender", "calendar", "uhr", "schedule") to "📅",
            listOf("danke", "thank", "merci", "gracias", "bitte") to "🙏",
            listOf("herz", "liebe", "love") to "❤️",
            listOf("sonne", "sun", "sommer", "summer", "urlaub", "vacation") to "☀️",
            listOf("regen", "rain", "wetter", "weather") to "🌧️",
            listOf("code", "software", "programm", "computer", "laptop", "repo") to "💻",
            listOf("musik", "music", "konzert", "concert") to "🎵",
            listOf("super", "toll", "great", "erfolg", "success", "good") to "👍"
        )
        for ((keywords, emoji) in topicRules) {
            if (keywords.any { lower.contains(it) }) {
                chosen += emoji
                if (chosen.size >= count) break
            }
        }
        if (chosen.size < count) {
            // Also check EmojiCatalog keywords for content words
            val tokens = wordSpanRegex.findAll(lower)
                .map { it.value }
                .filter { it.length >= 4 }
                .distinct()
                .toList()
            for (tok in tokens) {
                val match = resolveEmojiByKeyword(tok)
                if (match != null && chosen.add(match) && chosen.size >= count) break
            }
        }
        if (chosen.isEmpty()) {
            chosen += "👍"
            if (count > 1) chosen += "✨"
        }
        return chosen.take(count).joinToString("")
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
            "raketen" to "🚀",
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

    fun applyReplacement(existingText: String, target: String, replacement: String): String? =
        applyTolerantReplacement(existingText, target, replacement)

    /**
     * Replaces the best/last matching occurrence of [target] in [existingText] with [replacement]:
     * 1) exact match (lastIndexOf)
     * 2) case-insensitive match
     * 3) umlaut/diacritic-folded match
     * 4) bounded Levenshtein fuzzy word match (tolerating ASR spelling variations like "Samstach" -> "Samstag")
     */
    fun applyTolerantReplacement(existingText: String, target: String, replacement: String): String? {
        if (existingText.isEmpty() || target.isEmpty()) return null
        var idx = existingText.lastIndexOf(target, ignoreCase = false)
        var matchLen = target.length
        if (idx < 0) {
            idx = existingText.lastIndexOf(target, ignoreCase = true)
        }
        if (idx < 0) {
            val foldedTarget = foldForFuzzyMatch(target)
            val targetWords = foldedTarget.split(' ').filter { it.isNotEmpty() }
            if (targetWords.size == 1 && foldedTarget.length >= 3) {
                val spans = wordSpanRegex.findAll(existingText).toList()
                // Prefer exact folded match first (from right to left)
                val exactFolded = spans.lastOrNull { foldForFuzzyMatch(it.value) == foldedTarget }
                if (exactFolded != null) {
                    idx = exactFolded.range.first
                    matchLen = exactFolded.value.length
                } else if (foldedTarget.length >= 4) {
                    val maxDist = if (foldedTarget.length >= 6) 2 else 1
                    var bestSpan: MatchResult? = null
                    var bestScore = Double.MAX_VALUE
                    val phoneticTarget = foldPhonetic(foldedTarget)
                    for (span in spans.asReversed()) {
                        val cand = foldForFuzzyMatch(span.value)
                        val exactDist = if (abs(cand.length - foldedTarget.length) <= maxDist) {
                            levenshtein(cand, foldedTarget)
                        } else Int.MAX_VALUE
                        val phonCand = foldPhonetic(cand)
                        val phonDist = if (phoneticTarget.length >= 4 && abs(phonCand.length - phoneticTarget.length) <= 1) {
                            levenshtein(phonCand, phoneticTarget)
                        } else Int.MAX_VALUE
                        val effectiveDist = when {
                            exactDist <= maxDist && cand.length >= 4 -> exactDist.toDouble() / maxOf(cand.length, foldedTarget.length)
                            phonDist <= 1 && cand.length >= 4 -> (phonDist.toDouble() + 0.1) / maxOf(phonCand.length, phoneticTarget.length)
                            else -> Double.MAX_VALUE
                        }
                        if (effectiveDist < bestScore && effectiveDist <= 0.36) {
                            bestScore = effectiveDist
                            bestSpan = span
                        }
                    }
                    if (bestSpan != null) {
                        idx = bestSpan.range.first
                        matchLen = bestSpan.value.length
                    }
                }
            }
        }
        if (idx < 0) return null
        val originalSlice = existingText.substring(idx, idx + matchLen)
        val adjustedReplacement = if (
            originalSlice.firstOrNull()?.isUpperCase() == true &&
            replacement.firstOrNull()?.isLowerCase() == true
        ) {
            replacement.replaceFirstChar { it.uppercaseChar() }
        } else {
            replacement
        }
        return buildString(existingText.length - matchLen + adjustedReplacement.length) {
            append(existingText, 0, idx)
            append(adjustedReplacement)
            append(existingText, idx + matchLen, existingText.length)
        }
    }

    private fun foldForFuzzyMatch(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""), "")
        return decomposed
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
            .trim()
    }

    private fun foldPhonetic(raw: String): String =
        raw.replace("ph", "f")
            .replace("ch", "k")
            .replace("ck", "k")
            .replace("qu", "kw")
            .replace("ei", "ai")
            .replace("ey", "ai")
            .replace("ay", "ai")
            .replace("ie", "i")
            .replace("ee", "i")
            .replace("ae", "e")
            .replace("oe", "o")
            .replace("ue", "u")

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }
}
