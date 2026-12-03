// SPDX-License-Identifier: GPL-3.0-or-later
package com.tapwing.keyboard.voice

/**
 * Verifies that AI/LLM dictation post-processing (VOICE_CLEANUP) preserves all recognized
 * words and proper names rather than substituting similar-sounding words (e.g. "Manuel" -> "Mandel").
 * Also provides standard word-error-rate (WER) and proper-noun hit-rate metrics for regression tests.
 */
object DictationFidelityGuard {

    private val SPLIT_TOKEN_REGEX = Regex("""[^\p{L}\p{N}]+""")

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

    private val SELF_CORRECTION_HINTS = listOf(
        "nein", "warte", "nee", "sorry", "entschuldigung", "meine", "besser",
        "eigentlich", "vergiss", "streich", "zurück", "wait", "actually",
        "scratch", "nevermind", "never mind", "forget", "disregard"
    )

    private val META_EDIT_HINTS = listOf(
        "professionell", "kürzer", "zusammenfass", "stichpunkte", "formeller",
        "freundlicher", "lockerer", "umformulieren", "korrigiere", "übersetze",
        "professional", "shorter", "concise", "summarize", "bullet points",
        "formal", "casual", "rephrase", "proofread", "translate"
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

        val rawLower = rawTrimmed.lowercase()
        val hasMetaCommand = META_EDIT_HINTS.any { rawLower.endsWith(it) || rawLower.contains(" $it") }
        if (hasMetaCommand) return true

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
            return false
        }

        // 2) Recall guard when no spoken self-correction occurred: preserve content words.
        val hasSelfCorrection = SELF_CORRECTION_HINTS.any { rawLower.contains(it) }
        if (!hasSelfCorrection) {
            val candFoldedSet = candTokens.mapTo(hashSetOf(), ::foldUmlauts)
            val candSet = candTokens.toHashSet()
            val activeCustomInCand = customVocabTokens.filter { it in candSet }
            val substantiveRaw = rawTokens.filter { it.length >= 3 && it !in ALLOWED_FILLERS_AND_STOPWORDS }
            if (substantiveRaw.isNotEmpty()) {
                val missing = substantiveRaw.count { tok ->
                    val matchedLiterally = tok in candSet || foldUmlauts(tok) in candFoldedSet
                    val matchedAsNumber = tok in NUMBER_WORD_TOKENS && candTokens.any { it.all(Char::isDigit) }
                    val matchedJoined = isJoinedOrSplitMatch(tok, candTokens)
                    val matchedCustomFix = activeCustomInCand.any { cust -> isNearSpelling(tok, cust) }
                    !(matchedLiterally || matchedAsNumber || matchedJoined || matchedCustomFix)
                }
                if (missing > 0) {
                    return false
                }
            }
        }
        return true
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

    /**
     * Picks [aiCandidate] only when it passes [isFaithfulCleanup]; otherwise falls back cleanly to [ruleCleaned].
     */
    fun selectSafeCleanup(
        rawTranscript: String,
        ruleCleaned: String,
        aiCandidate: String,
        customVocabulary: Set<String> = emptySet()
    ): String {
        val safeRule = ruleCleaned.trim().ifEmpty { rawTranscript.trim() }
        val trimmedAi = aiCandidate.trim()
        if (trimmedAi.isEmpty()) return safeRule
        return if (isFaithfulCleanup(rawTranscript, trimmedAi, customVocabulary)) trimmedAi else safeRule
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
