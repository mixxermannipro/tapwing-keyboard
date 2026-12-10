// SPDX-License-Identifier: GPL-3.0-or-later
package com.tapwing.keyboard.voice

import com.tapwing.keyboard.data.VoiceDictationMode

/**
 * Verifies that AI/LLM dictation post-processing (VOICE_CLEANUP) preserves all recognized
 * words, entities, and proper names rather than substituting similar-sounding words (e.g. "Manuel" -> "Mandel").
 * Also provides mode-aware fidelity verification (Verbatim / Clean / Concise), entity preservation,
 * hallucination rate, WER, and proper-noun hit-rate metrics.
 */
object DictationFidelityGuard {

    private val SPLIT_TOKEN_REGEX = Regex("""[^\p{L}\p{N}]+""")
    private val URL_REGEX = Regex("""https?://[^\s<>\[\]()\"']+""", RegexOption.IGNORE_CASE)
    private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val DATE_OR_NUMBER_REGEX = Regex("""\b\d+(?:[.,:/-]\d+)*(?:\s?(?:€|\$|%))?\b""")
    private val VERSION_REGEX = Regex("""\bv?\d+\.\d+(?:\.\d+)+(?:-[A-Za-z0-9.]+)?\b""", RegexOption.IGNORE_CASE)
    private val CODE_OR_ID_REGEX = Regex("""(?<!\p{L})(?:#\d{2,}|[A-Za-z]{2,8}[-_]\d{2,}[A-Za-z0-9-]*|[A-Z]{2}\d{2}[A-Z0-9]{8,28})\b""")
    private val NUMBER_WITH_UNIT_REGEX = Regex(
        """\b(\d+(?:[.,]\d+)?)\s?(kg|g|mg|km|cm|mm|m|ml|l|gb|mb|kb|tb|hz|khz|mhz|ghz|ms|min|sek|sec|std|h|km/h|°c|°f|chf|usd|eur)\b""",
        RegexOption.IGNORE_CASE
    )
    private val NEGATION_REGEX = Regex(
        """\b(?:nicht|kein(?:e|en|em|er|es)?|nie|niemals|ohne|not|never|no|without|none|neither|nor|cannot|don't|can't|won't|didn't|doesn't|isn't|aren't|wasn't|weren't|couldn't|wouldn't|shouldn't|hasn't|haven't|dont|cant|wont|didnt|doesnt|isnt|arent|wasnt|werent|couldnt|wouldnt|shouldnt|hasnt|havent)\b""",
        RegexOption.IGNORE_CASE
    )
    private val PROMPT_LEAK_MARKERS = listOf("<USER_SPEECH>", "</USER_SPEECH>", "<FIELD_DATA>", "</FIELD_DATA>", "<<<")
    private val INTENTIONAL_EMPHATIC_REPEATS = setOf(
        "sehr", "ganz", "wirklich", "viel", "lang", "weit", "tief",
        "really", "very", "so", "far", "long", "much", "many"
    )
    private val CAPITALIZED_WORD_REGEX = Regex("""(?<!^)\b(\p{Lu}\p{L}{1,})\b""")
    private val SENTENCE_INITIAL_STOPWORDS = setOf(
        "ich", "du", "er", "sie", "es", "wir", "ihr", "der", "die", "das", "ein", "eine",
        "und", "oder", "aber", "bitte", "hallo", "guten", "morgen", "heute", "morgen",
        "the", "this", "that", "please", "hello", "dear", "hey", "hi", "we", "they", "it"
    )

    private val ALLOWED_FILLERS_AND_STOPWORDS = setOf(
        // Fillers
        "äh", "ääh", "ähm", "ähhm", "öhm", "öh", "hm", "hmm", "mhm", "ähhh", "uhm",
        "um", "umm", "uh", "uhh", "erm", "er", "ah", "euh", "euhh", "sozusagen",
        // Common articles/conjunctions/pronouns that cleanup may adjust for grammar or bulleting
        "der", "die", "das", "ein", "eine", "einen", "einem", "einer", "und", "oder",
        "the", "a", "an", "and", "or", "uhr", "am", "pm",
        // Spoken punctuation / formatting commands stripped during cleanup
        "komma", "punkt", "fragezeichen", "ausrufezeichen", "doppelpunkt", "semikolon",
        "gedankenstrich", "bindestrich", "schrägstrich", "anführungszeichen",
        "klammer", "auf", "zu", "neue", "zeile", "neuer", "absatz", "stichpunkt",
        "aufzählungspunkt", "spiegelstrich", "nächster", "stichpunkte", "liste",
        "aufzählung", "als", "emoji", "daumen", "hoch", "herz", "feuer", "feier",
        "häkchen", "rakete", "stern", "danke", "lächelndes", "lachendes", "zwinkerndes",
        "comma", "period", "question", "mark", "exclamation", "full", "stop", "colon",
        "semicolon", "dash", "hyphen", "slash", "forward", "new", "line", "paragraph",
        "bullet", "bullets", "points", "point", "at", "dot"
    )

    // Discourse particles that AI cleanup may drop for cleaner prose without causing false recall rejections.
    private val ALLOWED_REMOVABLE_DISCOURSE_FILLERS = setOf(
        "halt", "quasi", "irgendwie", "eigentlich", "sozusagen", "eben", "mal",
        "basically", "literally", "actually", "like", "just", "well"
    )

    private val SELF_CORRECTION_HINTS = listOf(
        "nein", "warte", "nee", "sorry", "entschuldigung", "meine", "besser",
        "eigentlich", "vergiss", "streich", "zurück", "wait", "actually",
        "scratch", "nevermind", "never mind", "forget", "disregard"
    )

    private val SAFE_GRAMMAR_EQUIVALENTS: Map<String, Set<String>> = mapOf(
        "das" to setOf("dass"),
        "dass" to setOf("das"),
        "seid" to setOf("seit"),
        "seit" to setOf("seid"),
        "den" to setOf("denn"),
        "denn" to setOf("den"),
        "wen" to setOf("wenn"),
        "wenn" to setOf("wen"),
        "im" to setOf("i", "m"),
        "dont" to setOf("don", "do", "not"),
        "cant" to setOf("can", "cannot", "not"),
        "wont" to setOf("won", "will", "not"),
        "its" to setOf("it"),
        "youre" to setOf("you", "re", "are"),
        "were" to setOf("we", "re", "are"),
        "theyre" to setOf("they", "re", "are"),
        "ive" to setOf("i", "ve", "have"),
        "didnt" to setOf("didn", "did", "not"),
        "doesnt" to setOf("doesn", "does", "not"),
        "isnt" to setOf("isn", "is", "not"),
        "arent" to setOf("aren", "are", "not"),
        "wasnt" to setOf("wasn", "was", "not"),
        "werent" to setOf("weren", "were", "not"),
        "couldnt" to setOf("couldn", "could", "not"),
        "wouldnt" to setOf("wouldn", "would", "not"),
        "shouldnt" to setOf("shouldn", "should", "not"),
        "hasnt" to setOf("hasn", "has", "not"),
        "havent" to setOf("haven", "have", "not")
    )

    private val CONTRACTION_PARTS = setOf("don", "can", "won", "didn", "doesn", "isn", "aren", "wasn", "weren", "couldn", "wouldn", "shouldn", "hasn", "haven", "re", "ve", "ll")

    private val SYMBOL_WORD_MAP = mapOf(
        "euro" to '€',
        "eur" to '€',
        "dollar" to '$',
        "dollars" to '$',
        "prozent" to '%',
        "percent" to '%'
    )

    private val NUMBER_WORD_TOKENS = setOf(
        "null", "eins", "ein", "eine", "zwei", "zwo", "drei", "vier", "fünf", "sechs",
        "sieben", "acht", "neun", "zehn", "elf", "zwölf", "dreizehn", "vierzehn",
        "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn", "zwanzig",
        "einundzwanzig", "dreißig", "vierzig", "fünfzig", "sechzig", "siebzig",
        "achtzig", "neunzig", "hundert", "tausend",
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
        "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen",
        "sixteen", "seventeen", "eighteen", "nineteen", "twenty", "thirty",
        "forty", "fifty", "sixty", "seventy", "eighty", "ninety", "hundred", "thousand"
    )

    /**
     * Returns true when [candidate] is a faithful cleanup of [rawTranscript] without
     * substituting unknown/similar-sounding words or dropping content outside self-corrections.
     */
    fun isFaithfulCleanup(
        rawTranscript: String,
        candidate: String,
        customVocabulary: Set<String> = emptySet()
    ): Boolean {
        val rawTrimmed = rawTranscript.trim()
        val candTrimmed = candidate.trim()
        if (rawTrimmed.isEmpty()) return candTrimmed.isEmpty()
        if (candTrimmed.isEmpty()) return false
        if (hasPromptLeakOrRunawayExpansion(rawTrimmed, candTrimmed)) return false

        val rawLower = rawTrimmed.lowercase()
        val rawProperEntities = extractCriticalEntities(rawTrimmed, customVocabulary)
        val parsedMetaPlan = VoiceEditCommandParser.parsePlan(rawTrimmed)
        if (parsedMetaPlan is VoicePlan.Edit || parsedMetaPlan is VoicePlan.DictateAndEdit) {
            // Even for explicit voice edit directives, verify critical numbers/URLs/emails weren't dropped unless replaced.
            val candLower = candTrimmed.lowercase()
            val hasReplace = when (parsedMetaPlan) {
                is VoicePlan.Edit -> parsedMetaPlan.ops.any { it is VoiceEditOp.Replace || it is VoiceEditOp.Delete }
                is VoicePlan.DictateAndEdit -> parsedMetaPlan.ops.any { it is VoiceEditOp.Replace || it is VoiceEditOp.Delete }
            }
            if (!hasReplace) {
                val criticalUrlsAndEmails = rawProperEntities.filter { '@' in it || it.startsWith("http") }
                if (criticalUrlsAndEmails.any { it !in candLower }) return false
            }
            return true
        }

        val rawTokens = tokenizeNormalized(rawTrimmed)
        val candTokens = tokenizeNormalized(candTrimmed)
        if (candTokens.isEmpty()) return false

        val rawTokenSet = rawTokens.toHashSet()
        val rawFoldedSet = rawTokens.mapTo(hashSetOf(), ::foldUmlauts)
        val rawHasNumberWords = rawTokens.any { it in NUMBER_WORD_TOKENS }

        val customVocabTokens = customVocabulary
            .flatMap { tokenizeNormalized(it) }
            .toHashSet()

        // 1) Precision guard: reject any new unexplained non-stopword token introduced by AI cleanup.
        for (token in candTokens) {
            if (token.length < 2) continue
            if (token in rawTokenSet) continue
            if (foldUmlauts(token) in rawFoldedSet) continue
            if (token in ALLOWED_FILLERS_AND_STOPWORDS) continue
            if (token in customVocabTokens) continue
            if (rawHasNumberWords && token.all(Char::isDigit)) continue
            if (isJoinedOrSplitMatch(token, rawTokens)) continue
            if (isSafeGrammarEquivalent(token, rawTokenSet)) continue
            if (isSafeInflectionMatch(token, rawTokens, rawProperEntities)) continue
            return false
        }

        // 2) Recall guard when no spoken self-correction occurred: preserve content words, negations, units/codes, and emphatic repeats.
        val hasSelfCorrection = SELF_CORRECTION_HINTS.any { rawLower.contains(it) }
        if (!hasSelfCorrection) {
            if (!preservesNegationPolarity(rawTrimmed, candTrimmed)) return false
            if (!preservesUnitsAndCodes(rawTrimmed, candTrimmed)) return false
            if (!preservesIntentionalRepeats(rawTokens, candTokens)) return false
            val candFoldedSet = candTokens.mapTo(hashSetOf(), ::foldUmlauts)
            val candSet = candTokens.toHashSet()
            val activeCustomInCand = customVocabTokens.filter { it in candSet }
            val substantiveRaw = rawTokens.filter {
                it.length >= 3 &&
                    it !in ALLOWED_FILLERS_AND_STOPWORDS &&
                    it !in ALLOWED_REMOVABLE_DISCOURSE_FILLERS
            }
            if (substantiveRaw.isNotEmpty()) {
                val missing = substantiveRaw.count { tok ->
                    val matchedLiterally = tok in candSet || foldUmlauts(tok) in candFoldedSet
                    val matchedAsNumber = tok in NUMBER_WORD_TOKENS && candTokens.any { it.all(Char::isDigit) }
                    val matchedAsSymbol = SYMBOL_WORD_MAP[tok]?.let { sym -> candTrimmed.contains(sym) } == true
                    val matchedJoined = isJoinedOrSplitMatch(tok, candTokens)
                    val matchedGrammar = isSafeGrammarEquivalent(tok, candSet)
                    val matchedInflection = tok !in rawProperEntities &&
                        isSafeInflectionMatch(tok, candTokens, emptySet())
                    val matchedCustomFix = activeCustomInCand.any { cust -> isNearSpelling(tok, cust) }
                    !(matchedLiterally || matchedAsNumber || matchedAsSymbol || matchedJoined ||
                        matchedGrammar || matchedInflection || matchedCustomFix)
                }
                if (missing > 0) {
                    return false
                }
            }
        }
        return true
    }

    private val CONTRACTION_EQUIVALENTS: List<Pair<Set<String>, Set<String>>> = listOf(
        setOf("don", "dont") to setOf("do", "not"),
        setOf("can", "cant") to setOf("cannot", "not"),
        setOf("won", "wont") to setOf("will", "not"),
        setOf("didn", "didnt") to setOf("did", "not"),
        setOf("doesn", "doesnt") to setOf("does", "not"),
        setOf("isn", "isnt") to setOf("is", "not"),
        setOf("aren", "arent") to setOf("are", "not"),
        setOf("wasn", "wasnt") to setOf("was", "not"),
        setOf("weren", "werent") to setOf("were", "not"),
        setOf("couldn", "couldnt") to setOf("could", "not"),
        setOf("wouldn", "wouldnt") to setOf("would", "not"),
        setOf("shouldn", "shouldnt") to setOf("should", "not"),
        setOf("hasn", "hasnt") to setOf("has", "not"),
        setOf("haven", "havent") to setOf("have", "not")
    )

    private fun isSafeGrammarEquivalent(token: String, otherSet: Set<String>): Boolean {
        val direct = SAFE_GRAMMAR_EQUIVALENTS[token]
        if (direct != null && direct.any { it in otherSet }) return true
        if (token in CONTRACTION_PARTS) {
            if (SAFE_GRAMMAR_EQUIVALENTS.any { (rawForm, parts) -> token in parts && rawForm in otherSet }) {
                return true
            }
        }
        return CONTRACTION_EQUIVALENTS.any { (contracted, expanded) ->
            (token in contracted && expanded.any { it in otherSet }) ||
                (token in expanded && contracted.any { it in otherSet })
        }
    }

    private fun isSafeInflectionMatch(
        token: String,
        otherTokens: List<String>,
        protectedProperEntities: Set<String>
    ): Boolean {
        if (token.length < 5 || token in protectedProperEntities) return false
        return otherTokens.any { other ->
            other.length >= 5 &&
                other !in protectedProperEntities &&
                kotlin.math.abs(other.length - token.length) <= 3 &&
                commonPrefixLength(token, other) >= 5
        }
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val max = minOf(a.length, b.length)
        var i = 0
        while (i < max && a[i] == b[i]) i++
        return i
    }

    private fun isNearSpelling(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 2) return false
        if (a[0] == b[0] && kotlin.math.abs(a.length - b.length) <= 2) {
            // Simple bounded edit distance <= 2 for custom-dictionary spelling fixes (e.g. Tapwig->Tapwing, Maier->Meyer)
            val n = a.length
            val m = b.length
            var prev = IntArray(m + 1) { it }
            var curr = IntArray(m + 1)
            for (i in 1..n) {
                curr[0] = i
                for (j in 1..m) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[m] <= 2
        }
        return false
    }

    fun selectSafeCleanup(
        rawTranscript: String,
        ruleCleaned: String,
        aiCandidate: String,
        customVocabulary: Set<String> = emptySet()
    ): String = selectSafeCleanupForMode(
        rawTranscript = rawTranscript,
        ruleCleaned = ruleCleaned,
        aiCandidate = aiCandidate,
        mode = VoiceDictationMode.NATURAL_CLEANUP,
        customVocabulary = customVocabulary
    )

    fun extractCriticalEntities(text: String, customVocabulary: Set<String> = emptySet()): Set<String> {
        val entities = LinkedHashSet<String>()
        URL_REGEX.findAll(text).forEach { entities += it.value.trimEnd('.', ',', ';', '!', '?').lowercase() }
        EMAIL_REGEX.findAll(text).forEach { entities += it.value.lowercase() }
        VERSION_REGEX.findAll(text).forEach { entities += it.value.lowercase() }
        CODE_OR_ID_REGEX.findAll(text).forEach { entities += it.value.lowercase() }
        DATE_OR_NUMBER_REGEX.findAll(text).forEach { match ->
            val digits = match.value.filter { it.isDigit() || it in setOf('.', ',', ':', '-', '/') }
                .trimEnd('.', ',', ':', '-', '/')
            if (digits.isNotEmpty()) entities += digits
        }
        CAPITALIZED_WORD_REGEX.findAll(text).forEach { match ->
            val w = match.groupValues[1]
            if (w.lowercase() !in SENTENCE_INITIAL_STOPWORDS) {
                entities += w.lowercase()
            }
        }
        val textLower = text.lowercase()
        for (term in customVocabulary) {
            val clean = term.trim().lowercase()
            if (clean.length >= 2 && clean in textLower) {
                entities += clean
            }
        }
        return entities
    }

    private fun hasPromptLeakOrRunawayExpansion(raw: String, candidate: String): Boolean {
        for (marker in PROMPT_LEAK_MARKERS) {
            if (candidate.contains(marker, ignoreCase = true) && !raw.contains(marker, ignoreCase = true)) {
                return true
            }
        }
        return candidate.length > (raw.length * 2 + 40)
    }

    private fun preservesNegationPolarity(raw: String, candidate: String): Boolean {
        val rawNeg = NEGATION_REGEX.findAll(raw).count()
        val candNeg = NEGATION_REGEX.findAll(candidate).count()
        if (rawNeg > 0 && candNeg < rawNeg) return false
        if (rawNeg == 0 && candNeg > 0) return false
        return true
    }

    private fun preservesUnitsAndCodes(raw: String, candidate: String): Boolean {
        val candLower = candidate.lowercase()
        for (match in VERSION_REGEX.findAll(raw)) {
            if (!candLower.contains(match.value.lowercase())) return false
        }
        for (match in CODE_OR_ID_REGEX.findAll(raw)) {
            if (!candLower.contains(match.value.lowercase())) return false
        }
        for (match in NUMBER_WITH_UNIT_REGEX.findAll(raw)) {
            val number = match.groupValues[1].lowercase()
            val unit = match.groupValues[2].lowercase()
            if (!candLower.contains(number)) return false
            val unitMatched = candLower.contains(unit) ||
                (unit == "eur" && candidate.contains('€')) ||
                (unit == "usd" && candidate.contains('$'))
            if (!unitMatched) return false
        }
        return true
    }

    private fun preservesIntentionalRepeats(rawTokens: List<String>, candTokens: List<String>): Boolean {
        if (rawTokens.size < 2) return true
        for (i in 0 until rawTokens.size - 1) {
            val word = rawTokens[i]
            if (word == rawTokens[i + 1] && word in INTENTIONAL_EMPHATIC_REPEATS) {
                var preserved = false
                for (j in 0 until candTokens.size - 1) {
                    if (candTokens[j] == word && candTokens[j + 1] == word) {
                        preserved = true
                        break
                    }
                }
                if (!preserved) return false
            }
        }
        return true
    }

    fun isFaithfulForMode(
        rawTranscript: String,
        candidate: String,
        mode: VoiceDictationMode,
        customVocabulary: Set<String> = emptySet()
    ): Boolean {
        return when (mode) {
            VoiceDictationMode.VERBATIM -> {
                val rawToks = tokenizeNormalized(rawTranscript)
                val candToks = tokenizeNormalized(candidate)
                rawToks == candToks
            }
            VoiceDictationMode.NATURAL_CLEANUP ->
                isFaithfulCleanup(rawTranscript, candidate, customVocabulary)
            VoiceDictationMode.CONCISE ->
                isFaithfulConcise(rawTranscript, candidate, customVocabulary)
        }
    }

    private fun isFaithfulConcise(
        rawTranscript: String,
        candidate: String,
        customVocabulary: Set<String>
    ): Boolean {
        val rawTrimmed = rawTranscript.trim()
        val candTrimmed = candidate.trim()
        if (rawTrimmed.isEmpty()) return candTrimmed.isEmpty()
        if (candTrimmed.isEmpty()) return false
        if (hasPromptLeakOrRunawayExpansion(rawTrimmed, candTrimmed)) return false

        val rawTokens = tokenizeNormalized(rawTrimmed)
        val candTokens = tokenizeNormalized(candTrimmed)
        if (candTokens.isEmpty()) return false

        val rawSet = rawTokens.toHashSet()
        val rawFolded = rawTokens.mapTo(hashSetOf(), ::foldUmlauts)
        val rawHasNumbers = rawTokens.any { it in NUMBER_WORD_TOKENS }
        val customTokens = customVocabulary.flatMap { tokenizeNormalized(it) }.toHashSet()
        val rawProperEntities = extractCriticalEntities(rawTrimmed, customVocabulary)

        // 1) Precision: do not hallucinate new entities or translate DE/EN terms in concise mode.
        for (tok in candTokens) {
            if (tok.length < 3) continue
            if (tok in rawSet || foldUmlauts(tok) in rawFolded) continue
            if (tok in ALLOWED_FILLERS_AND_STOPWORDS || tok in customTokens) continue
            if (rawHasNumbers && tok.all(Char::isDigit)) continue
            if (isJoinedOrSplitMatch(tok, rawTokens)) continue
            if (isSafeGrammarEquivalent(tok, rawSet)) continue
            if (isSafeInflectionMatch(tok, rawTokens, rawProperEntities)) continue
            return false
        }

        // 2) Entity, negation, and unit/code recall unless a self-correction discarded an earlier phrase.
        val rawLower = rawTrimmed.lowercase()
        val hasSelfCorrection = SELF_CORRECTION_HINTS.any { rawLower.contains(it) }
        if (!hasSelfCorrection) {
            if (!preservesNegationPolarity(rawTrimmed, candTrimmed)) return false
            if (!preservesUnitsAndCodes(rawTrimmed, candTrimmed)) return false
            val candLower = candTrimmed.lowercase()
            for (entity in rawProperEntities) {
                if (!candLower.contains(entity)) return false
            }
        }
        return true
    }

    fun selectSafeCleanupForMode(
        rawTranscript: String,
        ruleCleaned: String,
        aiCandidate: String,
        mode: VoiceDictationMode,
        customVocabulary: Set<String> = emptySet()
    ): String {
        val safeRule = ruleCleaned.trim().ifEmpty { rawTranscript.trim() }
        val trimmedAi = aiCandidate.trim()
        if (trimmedAi.isEmpty()) return safeRule
        return if (isFaithfulForMode(rawTranscript, trimmedAi, mode, customVocabulary)) trimmedAi else safeRule
    }

    /**
     * Computes standard token-level Word Error Rate (Levenshtein edit distance / reference tokens).
     */
    fun wordErrorRate(reference: String, hypothesis: String): Double {
        val ref = tokenizeNormalized(reference)
        val hyp = tokenizeNormalized(hypothesis)
        if (ref.isEmpty()) return if (hyp.isEmpty()) 0.0 else 1.0
        var prev = IntArray(hyp.size + 1) { it }
        var curr = IntArray(hyp.size + 1)
        for (i in 1..ref.size) {
            curr[0] = i
            for (j in 1..hyp.size) {
                val cost = if (ref[i - 1] == hyp[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[hyp.size].toDouble() / ref.size.toDouble()
    }

    /**
     * Computes fraction of required proper nouns/terms preserved in [hypotheses] (case-insensitive token/substring match).
     */
    fun properNounHitRate(hypothesesAndExpectedNouns: List<Pair<String, List<String>>>): Double {
        var total = 0
        var hits = 0
        for ((hypothesis, required) in hypothesesAndExpectedNouns) {
            val hypLower = hypothesis.lowercase()
            val hypTokens = tokenizeNormalized(hypothesis).toHashSet()
            for (noun in required) {
                val nounTokens = tokenizeNormalized(noun)
                if (nounTokens.isEmpty()) continue
                total++
                val matched = if (nounTokens.size == 1) {
                    nounTokens[0] in hypTokens || hypLower.contains(noun.lowercase())
                } else {
                    hypLower.contains(noun.lowercase()) || nounTokens.all { it in hypTokens }
                }
                if (matched) hits++
            }
        }
        return if (total == 0) 1.0 else hits.toDouble() / total.toDouble()
    }

    private fun tokenizeNormalized(text: String): List<String> =
        text.lowercase()
            .split(SPLIT_TOKEN_REGEX)
            .filter { it.isNotEmpty() }

    private fun foldUmlauts(token: String): String =
        token.replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")

    private fun isJoinedOrSplitMatch(token: String, otherTokens: List<String>): Boolean {
        if (otherTokens.size < 2) return false
        for (i in 0 until otherTokens.size - 1) {
            if (otherTokens[i] + otherTokens[i + 1] == token) return true
        }
        return false
    }
}
