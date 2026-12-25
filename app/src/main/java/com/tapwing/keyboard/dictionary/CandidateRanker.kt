// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min

/**
 * Context-aware locale detection, next-word blending, token scanning, casing rules, and
 * keyboard-proximity distance scoring for [SuggestionEngine] and [AutoCorrectAndGrammarRules].
 */
internal object CandidateRanker {

    private val sentenceDotAbbreviations = setOf(
        // DE / EN
        "dr.", "prof.", "hr.", "fr.", "mr.", "mrs.", "ms.", "st.", "ca.", "nr.", "tel.", "str.",
        "z.b.", "d.h.", "u.a.", "bzw.", "usw.", "evtl.", "inkl.", "zzgl.", "max.", "min.", "mio.", "mrd.",
        "vgl.", "ggf.", "abb.", "abs.", "bsp.", "bspw.", "bzgl.", "u.u.", "z.t.", "z.z.", "s.",
        "o.ä.", "i.d.r.", "v.a.", "n.chr.", "v.chr.", "a.", "b.", "d.", "h.", "u.", "z.", "o.",
        "e.g.", "i.e.", "etc.", "vs.", "fig.", "no.", "approx.",
        // FR
        "m.", "mme.", "mlle.", "env.", "ex.", "p.",
        // ES
        "sr.", "sra.", "srta.", "ud.", "uds.", "ej.", "pág.", "núm.",
        // IT
        "sig.", "sig.ra", "dott.", "es.", "pag.", "ecc.",
        // PT
        "obs.",
        // NL
        "dhr.", "mevr.", "bijv.", "enz.", "o.a.", "a.u.b.",
        // PL
        "np.", "itp.", "itd.", "tzn.", "tj.", "ok.", "ul.", "mgr.", "godz.",
        // TR
        "vb.", "ör.", "mah.", "cad.", "sok.", "bkz.",
        // RU / UK
        "т.д.", "т.п.", "т.е.", "г.", "ул.", "д.", "руб.", "см.",
        "т.ін.", "вул.", "м.", "грн.",
        // EL
        "π.χ.", "κ.ά.", "κ.λπ.", "δηλ.", "κ."
    )

    private val germanOrdinalDotRegex = Regex("""^\d{1,3}\.$""")

    /**
     * Returns true when a whitespace-delimited token represents a URL, email, path, numeric value,
     * snake_case identifier, or mixed digit/letter technical token that must not be autocorrected or learned.
     */
    fun isNonWordOrTechnicalToken(rawToken: String): Boolean {
        val token = rawToken.trim().trimEnd(',', ';', '!', '?', ')', ']', '}', '"', '»', '”', '\'')
        if (token.isEmpty()) return false
        if (token.contains("://") || token.startsWith("www.", ignoreCase = true)) return true
        if (token.any { it == '@' || it == '/' || it == '\\' || it == '_' || it == ':' }) return true
        if (token.any { it.isDigit() }) return true
        val dotIdx = token.indexOf('.')
        if (dotIdx > 0 && dotIdx < token.lastIndex) return true
        return false
    }

    fun shouldSkipTrailingToken(textBeforeCursor: String): Boolean {
        val token = extractTrailingToken(textBeforeCursor)
        return isNonWordOrTechnicalToken(token)
    }

    private const val COORD_TABLE_CHARS = 384
    private val coordsTableByLanguage = ConcurrentHashMap<String, FloatArray>()
    private val diacriticBaseTable: CharArray = CharArray(COORD_TABLE_CHARS) { code ->
        LanguageVocabularies.foldCharBase(code.toChar())
    }
    private val dpRowScratch = object : ThreadLocal<Array<DoubleArray>>() {
        override fun initialValue(): Array<DoubleArray> = Array(3) { DoubleArray(64) }
    }

    fun detectSentenceLocale(
        primaryLocale: String,
        secondaryLocales: List<String>,
        prevWord: String = "",
        prevTwoWord: String = "",
        currentWord: String = "",
        dictionaryStore: AdaptiveDictionaryStore? = null
    ): String = resolveActiveLocaleOrder(
        primaryLocale = primaryLocale,
        secondaryLocales = secondaryLocales,
        prevWord = prevWord,
        prevTwoWord = prevTwoWord,
        currentWord = currentWord,
        dictionaryStore = dictionaryStore
    ).first()

    fun resolveActiveLocaleOrder(
        primaryLocale: String,
        secondaryLocales: List<String>,
        prevWord: String,
        prevTwoWord: String,
        currentWord: String = "",
        dictionaryStore: AdaptiveDictionaryStore? = null
    ): List<String> {
        if (secondaryLocales.isEmpty()) return listOf(primaryLocale)
        val primaryBase = KeyboardLocales.baseLang(primaryLocale)
        val filteredSecondary = secondaryLocales.filter { KeyboardLocales.baseLang(it) != primaryBase }
        if (filteredSecondary.isEmpty()) return listOf(primaryLocale)
        if (prevWord.isEmpty() && currentWord.length < 3) return listOf(primaryLocale) + filteredSecondary

        val p1 = prevWord.lowercase()
        val p1Base = p1.substringBefore('\'').substringBefore('’')
        val p2 = prevTwoWord.lowercase()
        val p2Base = p2.substringBefore('\'').substringBefore('’')
        val cur = currentWord.lowercase()

        fun scoreForLocale(loc: String, isSecondary: Boolean): Int {
            val base = KeyboardLocales.baseLang(loc)
            val idx = LanguageVocabularies.indexFor(loc)
            var score = 0
            if (p1.isNotEmpty()) {
                if (idx.lowerToCanonical.containsKey(p1) || (p1Base != p1 && idx.lowerToCanonical.containsKey(p1Base))) {
                    score += 2
                }
                if (dictionaryStore?.dominantLanguageFor(p1) == base) {
                    score += 1
                }
            }
            if (p2.isNotEmpty()) {
                if (idx.lowerToCanonical.containsKey(p2) || (p2Base != p2 && idx.lowerToCanonical.containsKey(p2Base))) {
                    score += 2
                }
                if (dictionaryStore?.dominantLanguageFor(p2) == base) {
                    score += 1
                }
            }
            if (p1.isNotEmpty() && p2.isNotEmpty() && LanguageVocabularies.hasPhraseNextWords(loc, p1, p2)) {
                score += 4
            } else if (p1.isNotEmpty() && LanguageVocabularies.commonNextWords(loc, p1, p2).isNotEmpty()) {
                score += 2
            }
            if (cur.length >= 3) {
                if (idx.lowerToCanonical.containsKey(cur)) {
                    score += 2
                } else if (p1.isEmpty() && idx.prefixMatches(cur, limit = 1).isNotEmpty()) {
                    score += 1
                }
                if (dictionaryStore?.dominantLanguageFor(cur) == base) {
                    score += 1
                }
            }
            return score
        }

        val primaryScore = scoreForLocale(primaryLocale, isSecondary = false)
        var bestSec: String? = null
        var bestSecScore = primaryScore
        for (sec in filteredSecondary) {
            val secScore = scoreForLocale(sec, isSecondary = true)
            if (secScore > bestSecScore) {
                bestSecScore = secScore
                bestSec = sec
            }
        }
        return if (bestSec != null) {
            listOf(bestSec, primaryLocale) + filteredSecondary.filter { it != bestSec }
        } else {
            listOf(primaryLocale) + filteredSecondary
        }
    }

    private const val PERSONAL_PRIORITY_COUNT_THRESHOLD = 2
    private const val LEARNED_SCORE_WEIGHT = 1.4
    private const val HANDWRITTEN_CONTEXT_WEIGHT = 0.14
    private const val CONFIRMED_PERSONAL_TIER = 2.0
    private const val STATIC_BIGRAM_TIER = 1.0
    private const val STATIC_BIGRAM_WEIGHT = 0.28
    private const val TENTATIVE_PERSONAL_WEIGHT = 0.08
    // Strictly below 1/255 * STATIC_BIGRAM_WEIGHT (~0.001098) even combined (0.0007),
    // so tie-breakers never invert two static bigrams with different quantized scores.
    private const val STATIC_TENTATIVE_TIE_BREAK_WEIGHT = 0.0005
    private const val STATIC_CONTEXT_TIE_BREAK_WEIGHT = 0.0002

    // Bigram-assisted autocorrect tie-breaking and real-word confusion thresholds (#303).
    // Matches AutoCorrectAndGrammarRules' existing 0.22 context discount scale.
    private const val BIGRAM_AUTOCORRECT_MAX_BONUS = 0.22
    private const val BIGRAM_REAL_WORD_MIN_WIN_SCORE = 35
    private const val BIGRAM_REAL_WORD_MIN_MARGIN = 25
    private const val BIGRAM_REAL_WORD_MIN_RATIO = 2.0

    internal const val MAX_RERANK_CANDIDATES = MicroRerankerSpec.DEFAULT_MAX_CANDIDATES
    internal const val MIN_RERANK_CONTEXT_WORDS = 8
    internal const val MAX_RERANK_CONTEXT_WORDS = MicroRerankerSpec.DEFAULT_MAX_CONTEXT_WORDS

    private val REAL_WORD_CONFUSION_PARTNERS: Map<String, Map<String, String>> = mapOf(
        "de" to mapOf(
            "das" to "dass",
            "dass" to "das",
            "seid" to "seit",
            "seit" to "seid"
        ),
        "en" to mapOf(
            "their" to "there",
            "there" to "their",
            "its" to "it's",
            "it's" to "its"
        )
    )

    /**
     * Returns the canonical real-word confusion partner for [word] in [locale]
     * (`das`/`dass`, `seid`/`seit`, `their`/`there`, `its`/`it's`), or `null` if [word]
     * is not part of a tracked pair.
     */
    internal fun realWordConfusionPartner(word: String, locale: String): String? {
        val baseLang = KeyboardLocales.baseLang(locale)
        val normalized = StaticNgramStore.normalizeKey(word, baseLang)
        return REAL_WORD_CONFUSION_PARTNERS[baseLang]?.get(normalized)
    }

    /**
     * Returns a normalized autocorrect tie-breaking bonus in `0.0..0.22` derived from
     * [staticNgramTable] for `(previousWord, candidate)`. Always returns `0.0` when the
     * table is absent/empty, [previousWord] is blank, or the bigram is unknown.
     */
    internal fun bigramContextBonus(
        previousWord: String?,
        candidate: String,
        staticNgramTable: StaticNgramTable?
    ): Double {
        if (staticNgramTable == null || staticNgramTable.isEmpty) return 0.0
        val prev = previousWord?.trim().orEmpty()
        if (prev.isEmpty() || candidate.isBlank()) return 0.0
        val rawScore = staticNgramTable.bigramScore(prev, candidate)
        if (rawScore <= 0) return 0.0
        val clamped = rawScore.coerceIn(StaticNgramStore.MIN_SCORE, StaticNgramStore.MAX_SCORE)
        return (clamped.toDouble() / StaticNgramStore.MAX_SCORE) * BIGRAM_AUTOCORRECT_MAX_BONUS
    }

    /**
     * Uses read-only bigram evidence from [staticNgramTable] to decide whether a real-word
     * confusion token ([word]) should be replaced with its partner (`das`/`dass`, `seid`/`seit`,
     * `their`/`there`, `its`/`it's`).
     *
     * Returns `null` whenever context is absent, the table is missing/empty, or the evidence
     * does not decisively favor the partner over the typed word.
     */
    internal fun resolveRealWordConfusion(
        word: String,
        locale: String,
        staticNgramTable: StaticNgramTable?,
        previousWord: String? = null,
        nextWord: String? = null,
        minWinScore: Int = BIGRAM_REAL_WORD_MIN_WIN_SCORE,
        minMargin: Int = BIGRAM_REAL_WORD_MIN_MARGIN,
        minRatio: Double = BIGRAM_REAL_WORD_MIN_RATIO
    ): String? {
        if (staticNgramTable == null || staticNgramTable.isEmpty) return null
        val baseLang = KeyboardLocales.baseLang(locale)
        val typedKey = StaticNgramStore.normalizeKey(word, baseLang)
        val partner = REAL_WORD_CONFUSION_PARTNERS[baseLang]?.get(typedKey) ?: return null

        val prevKey = previousWord
            ?.let { StaticNgramStore.normalizeKey(it, baseLang) }
            ?.takeIf { it.isNotEmpty() }
        val nextKey = nextWord
            ?.let { StaticNgramStore.normalizeKey(it, baseLang) }
            ?.takeIf { it.isNotEmpty() }
        if (prevKey == null && nextKey == null) return null

        val typedLeft = if (prevKey != null) staticNgramTable.bigramScore(prevKey, typedKey) else 0
        val partnerLeft = if (prevKey != null) staticNgramTable.bigramScore(prevKey, partner) else 0
        val typedRight = if (nextKey != null) staticNgramTable.bigramScore(typedKey, nextKey) else 0
        val partnerRight = if (nextKey != null) staticNgramTable.bigramScore(partner, nextKey) else 0

        // Avoid flipping German "das" -> "dass" solely on right-side pronoun frequency when
        // left context is absent (e.g., relative clause after a noun or sentence start).
        if (baseLang == "de" && typedKey == "das" && partner == "dass" &&
            prevKey == null && typedRight > 0
        ) {
            return null
        }

        val typedTotal = typedLeft + typedRight
        val partnerTotal = partnerLeft + partnerRight
        if (partnerTotal < minWinScore) return null
        if (partnerTotal - typedTotal < minMargin) return null
        if (typedTotal > 0 && partnerTotal.toDouble() < typedTotal.toDouble() * minRatio) return null
        return partner
    }

    /**
     * Blends personal learned next-word scores from [AdaptiveDictionaryStore], quantized static
     * bigram scores (`1..255`) from [StaticNgramTable], and handwritten contextual fallbacks.
     *
     * Priority rules (#302):
     * - Confirmed personal history (count >= [PERSONAL_PRIORITY_COUNT_THRESHOLD] in
     *   [personalCounts], or key present in [confirmedPersonalKeys]) deterministically ranks
     *   above static bigrams and handwritten fallbacks.
     * - Tentative personal observations (count < [PERSONAL_PRIORITY_COUNT_THRESHOLD]) never
     *   override static bigrams; they act only as tie-breakers for equal static scores and fill
     *   remaining slots below static bigrams.
     * - Calling with default empty [staticBigrams], empty [personalCounts], and null
     *   [confirmedPersonalKeys] preserves the original blending behavior.
     */
    fun blendNextWordCandidates(
        learnedScored: List<Pair<String, Double>>,
        contextual: List<String>,
        staticBigrams: List<BigramScore> = emptyList(),
        personalCounts: Map<String, Int> = emptyMap(),
        confirmedPersonalKeys: Set<String>? = null,
        microReranker: MicroNeuralReranker? = null,
        precedingWords: List<String> = emptyList(),
        locale: String = "",
        atSentenceStart: Boolean = false
    ): List<String> {
        val rerankEnabled = shouldInvokeReranker(microReranker, precedingWords)
        if (staticBigrams.isEmpty() && personalCounts.isEmpty() && confirmedPersonalKeys == null) {
            if (learnedScored.isEmpty()) {
                return if (!rerankEnabled) contextual else {
                    maybeRerankWordList(
                        words = contextual,
                        scoreByKey = emptyMap(),
                        learnedKeys = emptySet(),
                        staticKeys = emptySet(),
                        precedingWords = precedingWords,
                        locale = locale,
                        atSentenceStart = atSentenceStart,
                        microReranker = microReranker
                    )
                }
            }
            if (contextual.isEmpty()) {
                val words = learnedScored.map { it.first }
                return if (!rerankEnabled) words else {
                    val scores = HashMap<String, Double>(learnedScored.size)
                    for ((word, score) in learnedScored) {
                        val k = word.lowercase()
                        scores[k] = (scores[k] ?: 0.0) + score
                    }
                    maybeRerankWordList(
                        words = words,
                        scoreByKey = scores,
                        learnedKeys = scores.keys,
                        staticKeys = emptySet(),
                        precedingWords = precedingWords,
                        locale = locale,
                        atSentenceStart = atSentenceStart,
                        microReranker = microReranker
                    )
                }
            }
            val combined = linkedMapOf<String, Double>()
            val forms = linkedMapOf<String, String>()
            val learnedKeys = if (rerankEnabled) HashSet<String>(learnedScored.size) else emptySet()
            for ((word, score) in learnedScored) {
                val k = word.lowercase()
                forms.putIfAbsent(k, word)
                combined[k] = (combined[k] ?: 0.0) + score * LEARNED_SCORE_WEIGHT
                if (rerankEnabled) (learnedKeys as HashSet<String>).add(k)
            }
            contextual.forEachIndexed { idx, word ->
                val k = word.lowercase()
                forms.putIfAbsent(k, word)
                val backoffScore = HANDWRITTEN_CONTEXT_WEIGHT / (idx + 1)
                combined[k] = (combined[k] ?: 0.0) + backoffScore
            }
            val ordered = combined.entries
                .sortedByDescending { it.value }
                .map { forms.getValue(it.key) }
            return if (!rerankEnabled) ordered else {
                maybeRerankWordList(
                    words = ordered,
                    scoreByKey = combined,
                    learnedKeys = learnedKeys,
                    staticKeys = emptySet(),
                    precedingWords = precedingWords,
                    locale = locale,
                    atSentenceStart = atSentenceStart,
                    microReranker = microReranker
                )
            }
        }

        val forms = linkedMapOf<String, String>()
        val learnedByKey = linkedMapOf<String, Double>()
        for ((word, score) in learnedScored) {
            val k = word.lowercase()
            forms.putIfAbsent(k, word)
            learnedByKey[k] = (learnedByKey[k] ?: 0.0) + score
        }

        val staticByKey = linkedMapOf<String, Int>()
        for (entry in staticBigrams) {
            if (entry.score <= 0) continue
            val k = entry.nextWord.lowercase()
            forms.putIfAbsent(k, entry.nextWord)
            val clamped = entry.score.coerceIn(StaticNgramStore.MIN_SCORE, StaticNgramStore.MAX_SCORE)
            val existing = staticByKey[k]
            if (existing == null || clamped > existing) {
                staticByKey[k] = clamped
            }
        }

        val contextRankByKey = linkedMapOf<String, Int>()
        contextual.forEachIndexed { idx, word ->
            val k = word.lowercase()
            forms.putIfAbsent(k, word)
            contextRankByKey.putIfAbsent(k, idx)
        }

        if (forms.isEmpty()) return emptyList()

        val normalizedCounts = HashMap<String, Int>(personalCounts.size)
        for ((word, count) in personalCounts) {
            normalizedCounts[word.lowercase()] = count
        }
        val normalizedConfirmed = confirmedPersonalKeys?.mapTo(HashSet(confirmedPersonalKeys.size)) { it.lowercase() }

        fun isConfirmedPersonal(key: String): Boolean {
            val explicitCount = normalizedCounts[key]
            if (explicitCount != null) {
                return explicitCount >= PERSONAL_PRIORITY_COUNT_THRESHOLD
            }
            if (normalizedConfirmed != null) {
                return key in normalizedConfirmed
            }
            return true
        }

        val combined = linkedMapOf<String, Double>()
        for (k in forms.keys) {
            val learnedScore = learnedByKey[k]
            val staticScore = staticByKey[k]
            val contextIdx = contextRankByKey[k]
            val staticNorm = if (staticScore != null) {
                staticScore.toDouble() / StaticNgramStore.MAX_SCORE
            } else {
                0.0
            }

            combined[k] = when {
                learnedScore != null && isConfirmedPersonal(k) -> {
                    val contextBonus = if (contextIdx != null) HANDWRITTEN_CONTEXT_WEIGHT / (contextIdx + 1) else 0.0
                    CONFIRMED_PERSONAL_TIER +
                        learnedScore * LEARNED_SCORE_WEIGHT +
                        staticNorm * STATIC_BIGRAM_WEIGHT +
                        contextBonus
                }
                staticScore != null -> {
                    val tentativeTieBreak = (learnedScore ?: 0.0).coerceIn(0.0, 1.0) * STATIC_TENTATIVE_TIE_BREAK_WEIGHT
                    val contextTieBreak = if (contextIdx != null) {
                        STATIC_CONTEXT_TIE_BREAK_WEIGHT / (contextIdx + 1)
                    } else {
                        0.0
                    }
                    STATIC_BIGRAM_TIER +
                        staticNorm * STATIC_BIGRAM_WEIGHT +
                        tentativeTieBreak +
                        contextTieBreak
                }
                else -> {
                    val tentativeScore = (learnedScore ?: 0.0).coerceIn(0.0, 1.0) * TENTATIVE_PERSONAL_WEIGHT
                    val contextScore = if (contextIdx != null) {
                        HANDWRITTEN_CONTEXT_WEIGHT / (contextIdx + 1)
                    } else {
                        0.0
                    }
                    tentativeScore + contextScore
                }
            }
        }

        val ordered = combined.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Double>> { it.value }
                    .thenBy { it.key }
            )
            .map { forms.getValue(it.key) }
        return if (!rerankEnabled) ordered else {
            maybeRerankWordList(
                words = ordered,
                scoreByKey = combined,
                learnedKeys = learnedByKey.keys,
                staticKeys = staticByKey.keys,
                precedingWords = precedingWords,
                locale = locale,
                atSentenceStart = atSentenceStart,
                microReranker = microReranker
            )
        }
    }

    /**
     * Returns true only when [microReranker] is active and [precedingWords] contains at least
     * [MIN_RERANK_CONTEXT_WORDS] non-blank words.
     */
    internal fun shouldInvokeReranker(
        microReranker: MicroNeuralReranker?,
        precedingWords: List<String>
    ): Boolean {
        if (microReranker == null || !microReranker.isActive) return false
        return countNonBlankWords(precedingWords) >= MIN_RERANK_CONTEXT_WORDS
    }

    /**
     * Reorders ONLY up to the top [MAX_RERANK_CANDIDATES] (8) candidates using [microReranker]
     * when active and at least [MIN_RERANK_CONTEXT_WORDS] (8) non-blank context words exist.
     *
     * Strictly preserves the full candidate set and keeps any tail entries (index >= 8) unchanged.
     * Falls back to returning [candidates] verbatim when disabled, inactive, or under threshold.
     */
    internal fun rerankTopCandidates(
        candidates: List<RerankCandidate>,
        precedingWords: List<String>,
        locale: String,
        microReranker: MicroNeuralReranker?,
        currentPrefix: String = "",
        atSentenceStart: Boolean = false
    ): List<RerankCandidate> {
        if (microReranker == null || !microReranker.isActive || candidates.size <= 1) {
            return candidates
        }
        val nonBlankContext = if (precedingWords.any { it.isBlank() }) {
            precedingWords.filter { it.isNotBlank() }
        } else {
            precedingWords
        }
        if (nonBlankContext.size < MIN_RERANK_CONTEXT_WORDS) {
            return candidates
        }
        val context = RerankContext(
            precedingWords = nonBlankContext,
            locale = locale,
            currentPrefix = currentPrefix,
            atSentenceStart = atSentenceStart
        )
        val topCount = min(candidates.size, MAX_RERANK_CANDIDATES)
        return if (candidates.size > topCount) {
            val head = ArrayList(candidates.subList(0, topCount))
            val reorderedHead = microReranker.rerank(head, context)
            if (reorderedHead === head) {
                candidates
            } else {
                val merged = ArrayList<RerankCandidate>(candidates.size)
                merged.addAll(reorderedHead)
                merged.addAll(candidates.subList(topCount, candidates.size))
                merged
            }
        } else {
            microReranker.rerank(candidates, context)
        }
    }

    private fun countNonBlankWords(words: List<String>): Int {
        var count = 0
        for (word in words) {
            if (word.isNotBlank()) {
                count++
                if (count >= MIN_RERANK_CONTEXT_WORDS) return count
            }
        }
        return count
    }

    private fun maybeRerankWordList(
        words: List<String>,
        scoreByKey: Map<String, Double>,
        learnedKeys: Set<String>,
        staticKeys: Set<String>,
        precedingWords: List<String>,
        locale: String,
        atSentenceStart: Boolean,
        microReranker: MicroNeuralReranker?
    ): List<String> {
        if (words.size <= 1 || microReranker == null || !microReranker.isActive) return words
        val rerankInputs = ArrayList<RerankCandidate>(words.size)
        for (i in words.indices) {
            val word = words[i]
            val key = word.lowercase()
            val baseScore = scoreByKey[key]?.takeIf { it.isFinite() } ?: (words.size - i).toDouble()
            val origin = when {
                key in learnedKeys -> RerankCandidateOrigin.PERSONAL_HISTORY
                key in staticKeys -> RerankCandidateOrigin.NGRAM_BIGRAM
                else -> RerankCandidateOrigin.OTHER
            }
            rerankInputs += RerankCandidate(text = word, baseScore = baseScore, origin = origin)
        }
        val reranked = rerankTopCandidates(
            candidates = rerankInputs,
            precedingWords = precedingWords,
            locale = locale,
            microReranker = microReranker,
            atSentenceStart = atSentenceStart
        )
        if (reranked === rerankInputs) return words
        return reranked.map { it.text }
    }

    fun isAtSentenceStart(textBeforeCursor: String, currentWord: String = extractTrailingWord(textBeforeCursor)): Boolean {
        var i = textBeforeCursor.length - currentWord.length - 1
        var sawWhitespace = false
        while (i >= 0 && textBeforeCursor[i].isWhitespace()) {
            if (textBeforeCursor[i] == '\n' || textBeforeCursor[i] == '\r') return true
            sawWhitespace = true
            i--
        }
        if (i < 0) return true
        val ch = textBeforeCursor[i]
        if (ch != '.' && ch != '!' && ch != '?' && ch != '؟') return false
        if (!sawWhitespace) return false
        if (ch == '.') {
            var tokenStart = i
            while (tokenStart > 0 && !textBeforeCursor[tokenStart - 1].isWhitespace()) {
                tokenStart--
            }
            val token = textBeforeCursor.substring(tokenStart, i + 1).lowercase()
            if (token in sentenceDotAbbreviations || germanOrdinalDotRegex.matches(token)) return false
        }
        return true
    }

    fun extractTrailingWord(textBeforeCursor: String): String {
        if (textBeforeCursor.isEmpty()) return ""
        var i = textBeforeCursor.length - 1
        while (i >= 0 && isWordChar(textBeforeCursor[i])) i--
        return if (i < 0) textBeforeCursor else textBeforeCursor.substring(i + 1)
    }

    fun extractTrailingToken(textBeforeCursor: String): String {
        if (textBeforeCursor.isEmpty()) return ""
        var i = textBeforeCursor.length - 1
        while (i >= 0 && !textBeforeCursor[i].isWhitespace()) i--
        return if (i < 0) textBeforeCursor else textBeforeCursor.substring(i + 1)
    }

    fun extractPreviousWord(textBeforeCursor: String): String {
        var end = textBeforeCursor.length
        while (end > 0 && textBeforeCursor[end - 1].isWhitespace()) end--
        if (end == 0) return ""
        var start = end - 1
        while (start >= 0 && isWordChar(textBeforeCursor[start])) start--
        return textBeforeCursor.substring(start + 1, end)
    }

    fun extractPreviousTwoWords(textBeforeCurrentWord: String): Pair<String, String> =
        extractPreviousTwoWordsRange(textBeforeCurrentWord, textBeforeCurrentWord.length)

    fun extractPreviousTwoWordsRange(text: String, endExclusive: Int): Pair<String, String> {
        var i = endExclusive - 1
        var first = ""
        var second = ""
        var found = 0

        while (i >= 0 && found < 2) {
            val ch = text[i]
            if (ch == '\n' || ch == '\r') break
            if ((ch == '.' || ch == '!' || ch == '?' || ch == '؟') && (i + 1 >= endExclusive || text[i + 1].isWhitespace())) {
                break
            }
            if (isWordChar(ch)) {
                val wordEnd = i + 1
                while (i >= 0 && isWordChar(text[i])) i--
                val wordStart = i + 1
                var cleanStart = wordStart
                while (cleanStart < wordEnd && !text[cleanStart].isLetter()) cleanStart++
                if (cleanStart < wordEnd) {
                    val w = text.substring(cleanStart, wordEnd)
                    if (found == 0) first = w else second = w
                    found++
                }
            } else {
                i--
            }
        }
        return first to second
    }

    fun extractSessionContextWords(text: String, endExclusive: Int): List<String> {
        if (endExclusive < 8) return emptyList()
        val seen = LinkedHashSet<String>(12)
        var i = endExclusive - 1
        while (i >= 0 && seen.size < 12) {
            if (isWordChar(text[i])) {
                val end = i + 1
                while (i >= 0 && isWordChar(text[i])) i--
                val start = i + 1
                if (end - start >= 4 && text[start].isLetter()) {
                    seen += text.substring(start, end)
                }
            } else {
                i--
            }
        }
        return seen.toList()
    }

    /**
     * Extracts up to the last [maxWords] preceding words ending before [endExclusive] in
     * chronological order (oldest first, immediate previous word last) for contextual reranking.
     * Unlike [extractSessionContextWords], short function words are preserved.
     */
    fun extractPrecedingContextWords(
        text: String,
        endExclusive: Int = text.length,
        maxWords: Int = MAX_RERANK_CONTEXT_WORDS
    ): List<String> {
        val boundedEnd = endExclusive.coerceIn(0, text.length)
        if (boundedEnd == 0 || maxWords <= 0) return emptyList()
        val reversed = ArrayList<String>(min(maxWords, MAX_RERANK_CONTEXT_WORDS))
        var i = boundedEnd - 1
        while (i >= 0 && reversed.size < maxWords) {
            if (isWordChar(text[i])) {
                val wordEnd = i + 1
                while (i >= 0 && isWordChar(text[i])) i--
                var cleanStart = i + 1
                while (cleanStart < wordEnd && !text[cleanStart].isLetter()) cleanStart++
                var cleanEnd = wordEnd
                while (cleanEnd > cleanStart && !text[cleanEnd - 1].isLetter()) cleanEnd--
                if (cleanStart < cleanEnd) {
                    reversed += text.substring(cleanStart, cleanEnd)
                }
            } else {
                i--
            }
        }
        reversed.reverse()
        return reversed
    }

    private fun isWordChar(ch: Char): Boolean =
        ch.isLetter() || ch == '\'' || ch == '’' || ch == '-'

    fun enforceMidSentenceCasingRule(
        candidate: String,
        locale: String,
        atSentenceStart: Boolean,
        dictionaryStore: AdaptiveDictionaryStore?
    ): String {
        if (atSentenceStart) {
            return candidate.replaceFirstChar { it.uppercaseChar() }
        }
        if (LanguageVocabularies.isNeverAutoCapitalizeMidSentence(candidate, locale) &&
            dictionaryStore?.canonicalMidSentenceCasingFor(candidate, locale) == null
        ) {
            return candidate.lowercase()
        }
        return candidate
    }

    fun adjustCandidateCase(
        typedWord: String,
        candidate: String,
        locale: String,
        atSentenceStart: Boolean,
        dictionaryStore: AdaptiveDictionaryStore?
    ): String {
        if (typedWord.isEmpty() || candidate.isEmpty()) return candidate
        if (typedWord.first().isUpperCase()) {
            return candidate.replaceFirstChar { it.uppercaseChar() }
        }
        if (!atSentenceStart &&
            LanguageVocabularies.isNeverAutoCapitalizeMidSentence(candidate, locale) &&
            dictionaryStore?.canonicalMidSentenceCasingFor(candidate, locale) == null
        ) {
            return candidate.lowercase()
        }
        return candidate
    }

    fun preserveLeadingCase(source: String, target: String): String {
        if (source.isEmpty() || target.isEmpty()) return target
        return if (source.first().isUpperCase()) {
            target.replaceFirstChar { it.uppercaseChar() }
        } else {
            target
        }
    }

    fun normalizeForUmlautMatch(raw: String, baseLocale: String): String =
        LanguageVocabularies.foldDiacritics(raw, baseLocale == "de")

    fun keyGridCoordTable(locale: String): FloatArray =
        coordsTableByLanguage.getOrPut(KeyboardLocales.baseLang(locale)) {
            buildKeyGridTable(KeyboardLocales.baseLang(locale))
        }

    private fun buildKeyGridTable(baseLang: String): FloatArray {
        val top = when (baseLang) {
            "de" -> "qwertzuiop"
            "fr" -> "azertyuiop"
            "tr" -> "qwertyuıopğü"
            else -> "qwertyuiop"
        }
        val mid = when (baseLang) {
            "fr" -> "qsdfghjklm"
            "es" -> "asdfghjklñ"
            "tr" -> "asdfghjklşi"
            else -> "asdfghjkl"
        }
        val bot = when (baseLang) {
            "de" -> "yxcvbnm"
            "fr" -> "wxcvbn"
            "tr" -> "zxcvbnmöç"
            else -> "zxcvbnm"
        }
        val table = FloatArray(COORD_TABLE_CHARS * 2) { Float.NaN }
        fun put(ch: Char, x: Float, y: Float) {
            val code = ch.code
            if (code in 0 until COORD_TABLE_CHARS) {
                table[code * 2] = x
                table[code * 2 + 1] = y
            }
        }
        fun copyOrPut(ch: Char, ref: Char, fallbackX: Float, fallbackY: Float) {
            val rc = ref.code
            if (rc in 0 until COORD_TABLE_CHARS && !table[rc * 2].isNaN()) {
                put(ch, table[rc * 2], table[rc * 2 + 1])
            } else {
                put(ch, fallbackX, fallbackY)
            }
        }
        fun copyIfMissing(ch: Char, ref: Char) {
            val cc = ch.code
            val rc = ref.code
            if (cc in 0 until COORD_TABLE_CHARS && table[cc * 2].isNaN() &&
                rc in 0 until COORD_TABLE_CHARS && !table[rc * 2].isNaN()
            ) {
                put(ch, table[rc * 2], table[rc * 2 + 1])
            }
        }
        top.forEachIndexed { idx, ch -> put(ch, idx.toFloat(), 0f) }
        mid.forEachIndexed { idx, ch -> put(ch, idx + 0.5f, 1f) }
        bot.forEachIndexed { idx, ch -> put(ch, idx + 1.5f, 2f) }
        copyOrPut('ä', 'a', 0.5f, 1f)
        copyOrPut('ö', 'o', 8f, 0f)
        copyOrPut('ü', 'u', 6f, 0f)
        copyOrPut('ß', 's', 1.5f, 1f)
        for (ch in charArrayOf('à', 'á', 'â', 'ã', 'ą')) copyIfMissing(ch, 'a')
        for (ch in charArrayOf('è', 'é', 'ê', 'ë', 'ę')) copyIfMissing(ch, 'e')
        for (ch in charArrayOf('ì', 'í', 'î', 'ï', 'ı')) copyIfMissing(ch, 'i')
        for (ch in charArrayOf('ò', 'ó', 'ô', 'õ')) copyIfMissing(ch, 'o')
        for (ch in charArrayOf('ù', 'ú', 'û')) copyIfMissing(ch, 'u')
        for (ch in charArrayOf('ç', 'ć')) copyIfMissing(ch, 'c')
        for (ch in charArrayOf('ñ', 'ń')) copyIfMissing(ch, 'n')
        copyIfMissing('ğ', 'g')
        copyIfMissing('ł', 'l')
        for (ch in charArrayOf('ś', 'ş', 'š')) copyIfMissing(ch, 's')
        for (ch in charArrayOf('ź', 'ż')) copyIfMissing(ch, 'z')
        return table
    }

    private fun isDiacriticEquivalent(ca: Char, cb: Char): Boolean {
        val ac = ca.code
        val bc = cb.code
        if (ac >= COORD_TABLE_CHARS || bc >= COORD_TABLE_CHARS) return false
        return diacriticBaseTable[ac] == diacriticBaseTable[bc]
    }

    fun buildLiveKeyCoordTable(liveKeyCenters: List<KeyCenter>): FloatArray {
        val table = FloatArray(COORD_TABLE_CHARS * 2) { Float.NaN }
        val keyW = SwipeGestureDecoder.estimateKeyWidth(liveKeyCenters).coerceAtLeast(20f)
        for (kc in liveKeyCenters) {
            val code = kc.char.lowercaseChar().code
            if (code in 0 until COORD_TABLE_CHARS) {
                table[code * 2] = kc.x / keyW
                table[code * 2 + 1] = kc.y / keyW
            }
        }
        return table
    }

    fun weightedKeyboardDistance(
        a: String,
        b: String,
        locale: String = "de",
        maxDistance: Double = Double.MAX_VALUE,
        liveKeyCenters: List<KeyCenter> = emptyList(),
        precomputedCoordTable: FloatArray? = null
    ): Double {
        if (a == b) return 0.0
        val n = a.length
        val m = b.length
        if (abs(n - m) > 2) return 99.0
        val table = precomputedCoordTable
            ?: if (liveKeyCenters.size >= 10) buildLiveKeyCoordTable(liveKeyCenters) else keyGridCoordTable(locale)
        val scratch = dpRowScratch.get()
        val prev2: DoubleArray
        val prev1: DoubleArray
        val curr: DoubleArray
        if (scratch != null && m + 1 <= scratch[0].size) {
            prev2 = scratch[0]
            prev1 = scratch[1]
            curr = scratch[2]
        } else {
            prev2 = DoubleArray(m + 1)
            prev1 = DoubleArray(m + 1)
            curr = DoubleArray(m + 1)
        }
        return computeWeightedDistanceDp(a, b, n, m, table, maxDistance, prev2, prev1, curr)
    }

    private fun computeWeightedDistanceDp(
        a: String,
        b: String,
        n: Int,
        m: Int,
        table: FloatArray,
        maxDistance: Double,
        initPrev2: DoubleArray,
        initPrev1: DoubleArray,
        initCurr: DoubleArray
    ): Double {
        var prev2 = initPrev2
        var prev1 = initPrev1
        var curr = initCurr
        for (j in 0..m) {
            prev2[j] = 0.0
            prev1[j] = j.toDouble()
        }
        for (i in 1..n) {
            curr[0] = i.toDouble()
            var rowMin = curr[0]
            val ca = a[i - 1]
            val delCost = if (i > 1 && ca == a[i - 2]) 0.42 else 1.0
            val caCode = ca.code
            val ax = if (caCode in 0 until COORD_TABLE_CHARS) table[caCode * 2] else Float.NaN
            val ay = if (!ax.isNaN()) table[caCode * 2 + 1] else Float.NaN
            for (j in 1..m) {
                val cb = b[j - 1]
                val insCost = if (j > 1 && cb == b[j - 2]) 0.55 else 1.0
                val subCost = when {
                    ca == cb -> 0.0
                    isDiacriticEquivalent(ca, cb) -> 0.25
                    else -> {
                        val cbCode = cb.code
                        val bx = if (!ax.isNaN() && cbCode in 0 until COORD_TABLE_CHARS) table[cbCode * 2] else Float.NaN
                        if (!bx.isNaN()) {
                            val dx = ax - bx
                            val dy = ay - table[cbCode * 2 + 1]
                            val distSq = dx * dx + dy * dy
                            when {
                                distSq <= 1.25f -> 0.28 + 0.16 * kotlin.math.sqrt(distSq.toDouble())
                                distSq <= 3.4225f -> 0.38 + 0.20 * kotlin.math.sqrt(distSq.toDouble())
                                else -> 1.15
                            }
                        } else {
                            1.0
                        }
                    }
                }
                var best = prev1[j] + delCost
                val ins = curr[j - 1] + insCost
                if (ins < best) best = ins
                val sub = prev1[j - 1] + subCost
                if (sub < best) best = sub
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    val trans = prev2[j - 2] + 0.65
                    if (trans < best) best = trans
                }
                curr[j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxDistance + 0.65) return 99.0
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return prev1[m]
    }

    fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        val n = a.length
        val m = b.length
        if (abs(n - m) > 2) return 99
        var prev2 = IntArray(m + 1)
        var prev1 = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)
        for (i in 1..n) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..m) {
                val cb = b[j - 1]
                val cost = if (ca == cb) 0 else 1
                var best = min(
                    min(prev1[j] + 1, curr[j - 1] + 1),
                    prev1[j - 1] + cost
                )
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    best = min(best, prev2[j - 2] + cost)
                }
                curr[j] = best
            }
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return prev1[m]
    }
}
