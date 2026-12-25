// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import androidx.compose.runtime.Immutable
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.PersonalProfile
import com.tapwing.keyboard.data.SmartFieldType
import com.tapwing.keyboard.data.SmartFillKind
import com.tapwing.keyboard.ime.SmartFieldDetector
import kotlin.math.abs

@Immutable
data class SuggestionChip(
    val text: String,
    val isCorrection: Boolean = false,
    val isGrammarFix: Boolean = false,
    val isEmoji: Boolean = false,
    val isShortcut: Boolean = false,
    val isMath: Boolean = false,
    val isOtp: Boolean = false,
    val isNextWord: Boolean = false,
    val replaceCharCount: Int = 0,
    val appendSpace: Boolean = true,
    val isSmartFill: Boolean = false,
    val smartFillKind: SmartFillKind? = null,
    val smartFieldType: SmartFieldType? = null
)

data class GrammarHint(
    val description: String,
    val replaceCharCount: Int,
    val replacement: String
)

object SuggestionEngine {
    private val emailDomainsDe = listOf("gmail.com", "gmx.de", "web.de", "icloud.com", "outlook.com", "t-online.de", "proton.me", "yahoo.com")
    private val emailDomainsDefault = listOf("gmail.com", "outlook.com", "icloud.com", "yahoo.com", "proton.me", "gmx.de", "web.de")

    internal fun isExplicitUrlInput(textBeforeCursor: String, trailingToken: String): Boolean =
        AutoCorrectAndGrammarRules.isExplicitUrlInput(textBeforeCursor, trailingToken)

    fun suggestionsFor(
        textBeforeCursor: String,
        locale: String,
        includeEmoji: Boolean = true,
        includeGrammarChips: Boolean = true,
        includeMath: Boolean = true,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        secondaryLocales: List<String> = emptyList(),
        isEmailField: Boolean = false,
        isUrlField: Boolean = false,
        offlinePack: LoadedDictionaryPack? = null,
        appPackage: String? = null,
        latestClipboardText: String = "",
        userName: String = "",
        userEmail: String = "",
        smartFieldType: SmartFieldType = SmartFieldType.NONE,
        personalProfile: PersonalProfile? = null,
        smartFillEnabled: Boolean = true,
        blockOffensiveWords: Boolean = true,
        bavarianEnabled: Boolean = false,
        includeNaturalShortcuts: Boolean = true,
        secondaryOfflinePacks: Map<String, LoadedDictionaryPack> = emptyMap(),
        staticNgramTable: StaticNgramTable? = null,
        staticNgramProvider: ((String) -> StaticNgramTable?)? = null,
        microReranker: MicroNeuralReranker? = null,
        privateEditor: Boolean = false,
        incognitoMode: Boolean = false,
        isPasswordField: Boolean = false,
        noPersonalizedLearning: Boolean = false,
        isPowerSaveMode: Boolean = false
    ): List<SuggestionChip> {
        val results = ArrayList<SuggestionChip>(4)
        val baseLocale = KeyboardLocales.baseLang(locale)
        val trailingToken = extractTrailingToken(textBeforeCursor)
        val effectiveField = when {
            smartFieldType != SmartFieldType.NONE -> smartFieldType
            isEmailField -> SmartFieldType.EMAIL
            else -> SmartFieldType.NONE
        }

        // 0. Dedicated Email Field: personal email addresses before '@', domain completions after '@'
        if (isEmailField || effectiveField == SmartFieldType.EMAIL) {
            if ('@' in trailingToken) {
                if (trailingToken.count { it == '@' } != 1) return emptyList()
                val domain = trailingToken.substringAfter('@')
                val domains = if (baseLocale == "de") emailDomainsDe else emailDomainsDefault
                return domains
                    .filter { it.startsWith(domain, ignoreCase = true) && !it.equals(domain, ignoreCase = true) }
                    .take(3)
                    .map { SuggestionChip(it, replaceCharCount = domain.length, appendSpace = false) }
            }
            if (smartFillEnabled) {
                val emailMatches = resolveSmartProfileSuggestions(
                    fieldType = SmartFieldType.EMAIL,
                    profile = personalProfile,
                    dictionaryStore = dictionaryStore,
                    locale = locale,
                    prefix = trailingToken,
                    appPackage = appPackage,
                    limit = 3
                )
                if (emailMatches.isNotEmpty()) {
                    return emailMatches.map { email ->
                        SuggestionChip(
                            text = email,
                            replaceCharCount = trailingToken.length,
                            appendSpace = false,
                            isSmartFill = true,
                            smartFillKind = SmartFillKind.EMAIL,
                            smartFieldType = SmartFieldType.EMAIL
                        )
                    }
                }
            }
            return emptyList()
        }

        // 0b. Browser Omnibox / URL field: ONLY show URL TLD/slash chips when user actually types a URL!
        // Normal searches ("wetter heute", "tapwing tastatur", "rezept") fall through to full Gboard-level intelligence.
        if (isUrlField && isExplicitUrlInput(textBeforeCursor, trailingToken)) {
            val tlds = if (baseLocale == "de") listOf(".de", ".com", ".org") else listOf(".com", ".org", ".net")
            val hostPart = trailingToken.substringAfter("://").substringBefore('/')
            val hasSlashAfterHost = trailingToken.substringAfter("://").contains('/')
            return when {
                hasSlashAfterHost -> emptyList()
                hostPart.endsWith(".") -> tlds.map { tld ->
                    SuggestionChip(tld.removePrefix("."), replaceCharCount = 0, appendSpace = false)
                }
                '.' !in hostPart && hostPart.length >= 2 -> tlds.map { tld ->
                    SuggestionChip(tld, replaceCharCount = 0, appendSpace = false)
                }
                else -> {
                    val afterDot = "." + hostPart.substringAfterLast('.')
                    val matchingTlds = tlds.filter { it.startsWith(afterDot, ignoreCase = true) && !it.equals(afterDot, ignoreCase = true) }
                    if (matchingTlds.isNotEmpty()) {
                        matchingTlds.map { tld ->
                            SuggestionChip(tld, replaceCharCount = afterDot.length, appendSpace = false)
                        }
                    } else {
                        listOf(SuggestionChip("/", replaceCharCount = 0, appendSpace = false))
                    }
                }
            }
        }

        // 0c. Dedicated Form Fields (Vorname, Nachname, Name, Telefon, Straße, PLZ, Ort, Geburtsdatum, Alter, Firma)
        if (smartFillEnabled && effectiveField != SmartFieldType.NONE) {
            val fieldPrefix = textBeforeCursor.trimStart()
            val matches = resolveSmartProfileSuggestions(
                fieldType = effectiveField,
                profile = personalProfile,
                dictionaryStore = dictionaryStore,
                locale = locale,
                prefix = fieldPrefix,
                appPackage = appPackage,
                limit = 3
            )
            if (matches.isNotEmpty()) {
                val fillKind = effectiveField.fillKind()
                for (value in matches) {
                    if (results.size >= 3) break
                    results += SuggestionChip(
                        text = value,
                        replaceCharCount = fieldPrefix.length,
                        appendSpace = false,
                        isSmartFill = true,
                        smartFillKind = fillKind,
                        smartFieldType = effectiveField
                    )
                }
                // For structured-only fields (phone, postal code, birthdate, age), return exclusively smart fill chips
                if (effectiveField in setOf(
                        SmartFieldType.PHONE,
                        SmartFieldType.POSTAL_CODE,
                        SmartFieldType.BIRTHDATE,
                        SmartFieldType.AGE
                    ) || fieldPrefix.isEmpty()
                ) {
                    return results
                }
            } else if (effectiveField in setOf(SmartFieldType.PHONE, SmartFieldType.POSTAL_CODE, SmartFieldType.BIRTHDATE, SmartFieldType.AGE)) {
                return emptyList()
            }
        }

        // 0d. Conversational Smart-Fill Intent Detection in Free Text (WhatsApp, Email, SMS, Notes)
        if (smartFillEnabled && effectiveField == SmartFieldType.NONE) {
            val intent = SmartFieldDetector.detectConversationalIntent(textBeforeCursor)
            if (intent != null) {
                val matches = resolveSmartProfileSuggestions(
                    fieldType = intent.fieldType,
                    profile = personalProfile,
                    dictionaryStore = dictionaryStore,
                    locale = locale,
                    prefix = intent.partialTyped,
                    appPackage = appPackage,
                    limit = 3
                )
                if (matches.isNotEmpty()) {
                    val fillKind = intent.fieldType.fillKind()
                    val appendSpaceAfter = intent.fieldType !in setOf(SmartFieldType.EMAIL, SmartFieldType.PHONE, SmartFieldType.WEBSITE)
                    for (value in matches) {
                        if (results.size >= 3) break
                        results += SuggestionChip(
                            text = value,
                            replaceCharCount = intent.partialTyped.length,
                            appendSpace = appendSpaceAfter,
                            isSmartFill = true,
                            smartFillKind = fillKind,
                            smartFieldType = intent.fieldType
                        )
                    }
                    if (intent.partialTyped.isEmpty() || results.size >= 2) {
                        return results.take(3)
                    }
                }
            }
        }

        // 1. Text shortcuts & Multi-line Snippets with Placeholders (e.g. "mfg", "/sig", "/termin")
        if (trailingToken.isNotEmpty() && dictionaryStore != null) {
            val snippet = dictionaryStore.lookupSnippet(trailingToken)
            if (snippet != null) {
                val resolved = SnippetPlaceholderResolver.resolve(
                    template = snippet.body,
                    locale = locale,
                    latestClipboardText = latestClipboardText,
                    userName = userName,
                    userEmail = userEmail,
                    profile = personalProfile
                )
                results += SuggestionChip(
                    text = resolved,
                    isShortcut = true,
                    replaceCharCount = trailingToken.length
                )
            } else {
                val expansion = dictionaryStore.lookupShortcut(trailingToken, locale)
                if (!expansion.isNullOrBlank()) {
                    results += SuggestionChip(
                        text = expansion,
                        isShortcut = true,
                        replaceCharCount = trailingToken.length
                    )
                }
            }
        }

        // 1b. Built-in everyday natural shortcuts without '/' prefix (never overrides user-defined shortcuts)
        if (includeNaturalShortcuts && trailingToken.isNotEmpty() && results.none { it.isShortcut }) {
            NaturalShortcuts.resolve(
                token = trailingToken,
                locale = locale,
                profile = personalProfile ?: PersonalProfile(),
                userName = userName,
                userEmail = userEmail
            ).forEach { match ->
                results += SuggestionChip(
                    text = match.expansion,
                    isShortcut = true,
                    replaceCharCount = trailingToken.length
                )
            }
        }

        // 2. Inline Math Evaluator (e.g. "24*7=" -> "168", "150+19%=" -> "178,5")
        if (includeMath) {
            val math = InlineMathEvaluator.evaluateTrailingExpression(textBeforeCursor, locale)
            if (math != null) {
                val chipText = if (math.appendEqualsPrefix) "=${math.formattedResult}" else math.formattedResult
                val replaceCount = if (math.appendEqualsPrefix) 0 else math.replaceCharCount
                results += SuggestionChip(
                    text = chipText,
                    isMath = true,
                    replaceCharCount = replaceCount
                )
            }
        }

        if (includeGrammarChips && results.size < 3) {
            val activeGrammarTable = resolveStaticNgramTable(
                language = locale,
                staticNgramTable = staticNgramTable,
                staticNgramProvider = staticNgramProvider
            )
            val grammar = detectGrammarHint(textBeforeCursor, locale, activeGrammarTable)
            if (grammar != null) {
                results += SuggestionChip(
                    text = grammar.replacement,
                    isGrammarFix = true,
                    replaceCharCount = grammar.replaceCharCount
                )
            }
        }

        if (trailingToken.isNotEmpty() && CandidateRanker.isNonWordOrTechnicalToken(trailingToken)) {
            return results
        }

        val currentWord = extractTrailingWord(textBeforeCursor)
        val atSentenceStart = isAtSentenceStart(textBeforeCursor, currentWord)
        val prefixEndIdx = textBeforeCursor.length - currentWord.length
        val (prevWord, prevTwoWord) = CandidateRanker.extractPreviousTwoWordsRange(textBeforeCursor, prefixEndIdx)
        val rerankerGuard = RerankerGuardContext(
            privateEditor = privateEditor,
            incognitoMode = incognitoMode,
            isPasswordField = isPasswordField,
            isUrlField = isUrlField || effectiveField == SmartFieldType.WEBSITE,
            isEmailField = isEmailField || effectiveField == SmartFieldType.EMAIL,
            noPersonalizedLearning = noPersonalizedLearning,
            isPowerSaveMode = isPowerSaveMode
        )
        val effectiveReranker = if (rerankerGuard.allowsReranking && microReranker != null && microReranker.isActive) {
            microReranker
        } else {
            null
        }
        val rerankContextWords = if (effectiveReranker != null) {
            CandidateRanker.extractPrecedingContextWords(textBeforeCursor, prefixEndIdx)
        } else {
            emptyList()
        }
        val rerankActive = effectiveReranker != null &&
            rerankContextWords.size >= CandidateRanker.MIN_RERANK_CONTEXT_WORDS
        val candidateLimit = if (rerankActive) CandidateRanker.MAX_RERANK_CANDIDATES else 3

        // Dynamic bilingual language detection for the current sentence (including current prefix & learned word language)
        val activeLangOrder = CandidateRanker.resolveActiveLocaleOrder(
            primaryLocale = locale,
            secondaryLocales = secondaryLocales,
            prevWord = prevWord,
            prevTwoWord = prevTwoWord,
            currentWord = currentWord,
            dictionaryStore = dictionaryStore
        )
        val primaryLang = activeLangOrder.first()
        val primaryBase = KeyboardLocales.baseLang(primaryLang)
        val primaryIndex = LanguageVocabularies.indexFor(primaryLang)
        val activeOfflinePack = if (primaryBase == baseLocale) {
            offlinePack
        } else {
            secondaryOfflinePacks[primaryBase] ?: secondaryOfflinePacks[primaryLang]
        }

        if (currentWord.isBlank()) {
            // In URL/browser search bar when completely empty, keep toolbar uncluttered (no forced "Hallo/Danke/Okay")
            if (isUrlField && textBeforeCursor.isBlank()) return results
            val nextWord = textBeforeCursor.lastOrNull()?.isWhitespace() == true && prevWord.isNotEmpty() && !atSentenceStart
            val candidates = when {
                nextWord -> {
                    val learnedScored = dictionaryStore?.predictNextWordsScored(
                        previousWord = prevWord,
                        limit = 6,
                        previousTwoWord = prevTwoWord,
                        appPackage = appPackage,
                        locale = primaryLang
                    ).orEmpty()
                    val contextual = activeLangOrder.firstNotNullOfOrNull { language ->
                        LanguageVocabularies.commonNextWords(language, prevWord, prevTwoWord).takeIf { it.isNotEmpty() }
                    }.orEmpty()
                    val bavarianNext = if (bavarianEnabled && primaryBase == "de") {
                        BavarianVocabulary.commonNextWords(prevWord)
                    } else emptyList()
                    val combinedContextual = if (bavarianNext.isEmpty()) {
                        contextual
                    } else {
                        (bavarianNext + contextual).distinctBy { it.lowercase() }
                    }
                    val staticBigrams = resolveStaticBigramScores(
                        langOrder = activeLangOrder,
                        prevWord = prevWord,
                        staticNgramTable = staticNgramTable,
                        staticNgramProvider = staticNgramProvider
                    )
                    // AdaptiveDictionaryStore does not expose per-pair bigram counts directly;
                    // use isKnownWord (custom word or learnedUnigrams >= 2) as the confirmation gate
                    // when blending with static bigrams so 1-time observations stay below Day-1 static context.
                    val confirmedPersonalKeys = if (dictionaryStore != null && staticBigrams.isNotEmpty() && learnedScored.isNotEmpty()) {
                        learnedScored.mapNotNullTo(HashSet(learnedScored.size)) { (word, _) ->
                            word.lowercase().takeIf { dictionaryStore.isKnownWord(word) }
                        }
                    } else {
                        null
                    }
                    CandidateRanker.blendNextWordCandidates(
                        learnedScored = learnedScored,
                        contextual = combinedContextual,
                        staticBigrams = staticBigrams,
                        confirmedPersonalKeys = confirmedPersonalKeys,
                        microReranker = effectiveReranker,
                        precedingWords = rerankContextWords,
                        locale = primaryLang,
                        atSentenceStart = atSentenceStart
                    )
                }
                atSentenceStart -> {
                    val learnedStarts = if (textBeforeCursor.isNotBlank()) {
                        dictionaryStore?.predictSentenceStartWords(
                            limit = 3,
                            appPackage = appPackage,
                            locale = primaryLang
                        ).orEmpty()
                    } else emptyList()
                    (learnedStarts + LanguageVocabularies.defaultEmptyChipsFor(primaryLang))
                        .distinctBy { it.lowercase() }
                }
                else -> emptyList()
            }
            for (word in candidates) {
                if (results.size >= 3) break
                val cased = CandidateRanker.enforceMidSentenceCasingRule(word, primaryLang, atSentenceStart, dictionaryStore)
                if (dictionaryStore?.isBlockedWord(cased) == true) continue
                if (blockOffensiveWords && LanguageVocabularies.isOffensiveWord(cased)) continue
                val localized = LanguageVocabularies.applySwissGermanOrthography(cased, locale)
                if (results.none { it.text.equals(localized, ignoreCase = true) }) {
                    results += SuggestionChip(text = localized, isNextWord = nextWord)
                }
            }
            return results
        }

        val lower = currentWord.lowercase()
        val knownBavarian = bavarianEnabled && primaryBase == "de" && BavarianVocabulary.contains(currentWord)
        val knownByUser = dictionaryStore?.isKnownWord(currentWord) == true || knownBavarian
        val originByText = if (rerankActive) HashMap<String, RerankCandidateOrigin>(candidateLimit * 2) else null
        fun recordOrigin(text: String, origin: RerankCandidateOrigin) {
            originByText?.putIfAbsent(text, origin)
        }
        val personalFix = dictionaryStore?.preferredCorrectionFor(currentWord)
        if (personalFix != null && personalFix != currentWord && results.size < candidateLimit) {
            val cased = CandidateRanker.preserveLeadingCase(currentWord, personalFix)
            results += SuggestionChip(
                text = cased,
                isCorrection = true,
                replaceCharCount = currentWord.length
            )
            recordOrigin(cased, RerankCandidateOrigin.PERSONAL_HISTORY)
        }
        val typoMap = LanguageVocabularies.typoMapFor(primaryLang)
        val exactTypo = if (knownByUser) null else typoMap[lower]
        if (exactTypo != null && exactTypo != currentWord && results.size < candidateLimit &&
            results.none { it.text.equals(exactTypo, ignoreCase = false) }
        ) {
            val cased = CandidateRanker.preserveLeadingCase(currentWord, exactTypo)
            results += SuggestionChip(
                text = cased,
                isCorrection = true,
                replaceCharCount = currentWord.length
            )
            recordOrigin(cased, RerankCandidateOrigin.AUTOCORRECT)
        }

        // Real-word bigram context correction (e.g. das/dass, seid/seit, their/there, its/it's)
        if (!knownByUser &&
            prevWord.isNotEmpty() &&
            results.size < candidateLimit &&
            results.none { it.isGrammarFix } &&
            CandidateRanker.realWordConfusionPartner(currentWord, primaryBase) != null
        ) {
            val activeStaticTable = resolveStaticNgramTable(
                language = primaryLang,
                staticNgramTable = staticNgramTable,
                staticNgramProvider = staticNgramProvider
            )
            if (activeStaticTable != null) {
                val contextFix = autoCorrectionFor(
                    word = currentWord,
                    locale = primaryLang,
                    dictionaryStore = dictionaryStore,
                    atSentenceStart = atSentenceStart,
                    secondaryLocales = secondaryLocales,
                    offlinePack = activeOfflinePack,
                    previousWord = prevWord,
                    previousTwoWord = prevTwoWord.takeIf { it.isNotEmpty() },
                    appPackage = appPackage,
                    secondaryOfflinePacks = secondaryOfflinePacks,
                    blockOffensiveWords = blockOffensiveWords,
                    bavarianEnabled = bavarianEnabled,
                    staticNgramTable = activeStaticTable
                )
                if (contextFix != null && contextFix != currentWord &&
                    results.none { it.text.equals(contextFix, ignoreCase = false) }
                ) {
                    results += SuggestionChip(
                        text = contextFix,
                        isCorrection = true,
                        replaceCharCount = currentWord.length
                    )
                    recordOrigin(contextFix, RerankCandidateOrigin.AUTOCORRECT)
                }
            }
        }

        // German noun capitalization (stock nouns + morphological suffix nouns like -ung, -heit, -keit, -schaft, -tion)
        if (!knownByUser && primaryBase == "de" &&
            currentWord.first().isLowerCase() &&
            !LanguageVocabularies.isNeverAutoCapitalizeMidSentence(lower, primaryLang) &&
            (lower in LanguageVocabularies.germanCapitalNouns || LanguageVocabularies.isLikelyGermanNounBySuffix(lower))
        ) {
            val capitalized = currentWord.replaceFirstChar { it.uppercaseChar() }
            if (results.size < candidateLimit && results.none { it.text == capitalized }) {
                results += SuggestionChip(
                    text = capitalized,
                    isCorrection = true,
                    replaceCharCount = currentWord.length
                )
                recordOrigin(capitalized, RerankCandidateOrigin.AUTOCORRECT)
            }
        }

        // Canonical casing from case-preserving offline pack (e.g. DE "fenster" -> "Fenster", EN "monday" -> "Monday")
        if (!knownByUser &&
            results.size < candidateLimit &&
            currentWord.first().isLowerCase() &&
            activeOfflinePack != null &&
            activeOfflinePack.lowerToCanonical.isNotEmpty() &&
            !LanguageVocabularies.isNeverAutoCapitalizeMidSentence(lower, primaryLang)
        ) {
            val packCanonical = activeOfflinePack.canonicalOf(currentWord)
            if (packCanonical != currentWord && results.none { it.text == packCanonical }) {
                results += SuggestionChip(
                    text = packCanonical,
                    isCorrection = true,
                    replaceCharCount = currentWord.length
                )
                recordOrigin(packCanonical, RerankCandidateOrigin.AUTOCORRECT)
            }
        }

        if (includeEmoji && results.size < candidateLimit) {
            val learnedEmoji = dictionaryStore?.preferredEmojiFor(lower)
            val emoji = learnedEmoji ?: LanguageVocabularies.emojiTriggers[lower]
            if (emoji != null) {
                results += SuggestionChip(
                    text = emoji,
                    isEmoji = true,
                    replaceCharCount = 0
                )
            }
        }

        // Session topic context: words already typed earlier in this message get immediate prefix completion!
        val sessionWords = CandidateRanker.extractSessionContextWords(textBeforeCursor, prefixEndIdx)
        if (results.size < candidateLimit && lower.length >= 2 && sessionWords.isNotEmpty()) {
            for (sw in sessionWords) {
                if (results.size >= candidateLimit) break
                if (sw.length > lower.length && sw.startsWith(lower, ignoreCase = true) && !sw.equals(currentWord, ignoreCase = true)) {
                    val adjusted = CandidateRanker.adjustCandidateCase(currentWord, sw, primaryLang, atSentenceStart, dictionaryStore)
                    if (results.none { it.text == adjusted }) {
                        results += SuggestionChip(text = adjusted, replaceCharCount = currentWord.length)
                        recordOrigin(adjusted, RerankCandidateOrigin.PERSONAL_HISTORY)
                    }
                }
            }
        }

        // Prioritize context-aware learned vocabulary, per-app words & custom dictionary (O(1) bucket lookup!)
        if (dictionaryStore != null && results.size < candidateLimit) {
            dictionaryStore.rankedPrefixCandidates(
                prefix = currentWord,
                limit = if (rerankActive) candidateLimit else 4,
                previousWord = prevWord.takeIf { it.isNotEmpty() },
                previousTwoWord = prevTwoWord.takeIf { it.isNotEmpty() },
                atSentenceStart = atSentenceStart,
                appPackage = appPackage,
                locale = primaryLang
            ).forEach { match ->
                val adjusted = CandidateRanker.adjustCandidateCase(currentWord, match, primaryLang, atSentenceStart, dictionaryStore)
                if (results.size < candidateLimit && adjusted != currentWord && results.none { it.text == adjusted }) {
                    results += SuggestionChip(
                        text = adjusted,
                        isCorrection = false,
                        replaceCharCount = currentWord.length
                    )
                    recordOrigin(adjusted, RerankCandidateOrigin.PERSONAL_HISTORY)
                }
            }
        }

        // O(1) indexed prefix completions + diacritic-insensitive matches across active vocab & 50k offline pack
        val contextualBoostWords = if (prevWord.isNotEmpty()) {
            val boosts = HashSet<String>(16)
            LanguageVocabularies.commonNextWords(primaryLang, prevWord, prevTwoWord)
                .forEach { boosts += it.lowercase() }
            resolveStaticBigramScores(
                langOrder = activeLangOrder,
                prevWord = prevWord,
                staticNgramTable = staticNgramTable,
                staticNgramProvider = staticNgramProvider
            ).forEach { boosts += it.nextWord.lowercase() }
            boosts
        } else emptySet()

        val prefixFetchLimit = if (rerankActive) candidateLimit else 6
        val vocabPrefixMatches = primaryIndex.prefixMatches(lower, limit = prefixFetchLimit)
        val bavarianPrefixMatches = if (bavarianEnabled && primaryBase == "de") {
            val typo = BavarianVocabulary.typoFixes[lower]?.takeIf { !it.equals(currentWord, ignoreCase = true) }
            val prefixes = BavarianVocabulary.prefixMatches(lower, limit = 4)
            listOfNotNull(typo) + prefixes
        } else emptyList()
        val packPrefixes = activeOfflinePack?.prefixMatches(lower, limit = prefixFetchLimit).orEmpty()

        // O(1) diacritic/umlaut restoration across ALL 9 languages (e.g. "uber"->"über", "francais"->"français", "manana"->"mañana")
        val diacriticMatches = if (lower.length >= 2) {
            val isGerman = primaryBase == "de"
            val normLower = LanguageVocabularies.foldDiacritics(lower, isGerman)
            val found = ArrayList<String>(4)
            primaryIndex.foldedExact[normLower]?.forEach { cand ->
                if (!cand.equals(currentWord, ignoreCase = true) && found.size < 4 && cand !in found) found += cand
            }
            if (found.size < 4 && normLower.length >= 2) {
                primaryIndex.foldedPrefix2[normLower.substring(0, 2)]?.forEach { cand ->
                    if (found.size < 4 &&
                        !cand.equals(currentWord, ignoreCase = true) &&
                        LanguageVocabularies.foldDiacritics(cand, isGerman).startsWith(normLower) &&
                        cand !in found
                    ) {
                        found += cand
                    }
                }
            }
            if (found.size < 4 && activeOfflinePack != null && normLower.length >= 3) {
                activeOfflinePack.foldedPrefixMatches(normLower, limit = 4).forEach { cand ->
                    if (found.size < 4 && !cand.equals(currentWord, ignoreCase = true) && cand !in found) found += cand
                }
            }
            found
        } else emptyList()

        val prefixMatches = LinkedHashSet<String>(16).apply {
            addAll(bavarianPrefixMatches)
            addAll(vocabPrefixMatches)
            addAll(packPrefixes)
            addAll(diacriticMatches)
        }.let { set ->
            if (contextualBoostWords.isEmpty()) set.toList()
            else set.sortedByDescending { if (it.lowercase() in contextualBoostWords) 1 else 0 }
        }

        for (match in prefixMatches) {
            if (results.size >= candidateLimit) break
            val adjusted = CandidateRanker.adjustCandidateCase(currentWord, match, primaryLang, atSentenceStart, dictionaryStore)
            if (adjusted != currentWord && results.none { it.text == adjusted }) {
                results += SuggestionChip(
                    text = adjusted,
                    isCorrection = false,
                    replaceCharCount = currentWord.length
                )
                val origin = if (match.lowercase() in contextualBoostWords) {
                    RerankCandidateOrigin.NGRAM_BIGRAM
                } else {
                    RerankCandidateOrigin.TRIE_PREFIX
                }
                recordOrigin(adjusted, origin)
            }
        }

        // Secondary enabled languages for seamless bilingual typing without switching layouts
        if (results.size < candidateLimit && activeLangOrder.size > 1) {
            for (i in 1 until activeLangOrder.size) {
                val sec = activeLangOrder[i]
                val secTypo = if (knownByUser) null else LanguageVocabularies.typoMapFor(sec)[lower]
                if (secTypo != null && secTypo != currentWord && results.size < candidateLimit) {
                    val adjusted = CandidateRanker.preserveLeadingCase(currentWord, secTypo)
                    if (results.none { it.text == adjusted }) {
                        results += SuggestionChip(
                            text = adjusted,
                            isCorrection = true,
                            replaceCharCount = currentWord.length
                        )
                        recordOrigin(adjusted, RerankCandidateOrigin.AUTOCORRECT)
                    }
                }
                val secIndex = LanguageVocabularies.indexFor(sec)
                for (match in secIndex.prefixMatches(lower, limit = 4)) {
                    if (results.size >= candidateLimit) break
                    val adjusted = CandidateRanker.adjustCandidateCase(currentWord, match, sec, atSentenceStart, dictionaryStore)
                    if (adjusted != currentWord && results.none { it.text == adjusted }) {
                        results += SuggestionChip(
                            text = adjusted,
                            isCorrection = false,
                            replaceCharCount = currentWord.length
                        )
                        recordOrigin(adjusted, RerankCandidateOrigin.TRIE_PREFIX)
                    }
                }
            }
        }

        // Algorithmic Missing-Space Word Split (Gboard-grade: "ichbin" -> "ich bin", "thankyou" -> "thank you")
        val isKnownInVocab = knownByUser ||
            primaryIndex.lowerToCanonical.containsKey(lower) ||
            activeOfflinePack?.contains(lower) == true ||
            (primaryBase == "de" && isLikelyValidGermanCompoundOrInflection(lower, primaryIndex, activeOfflinePack, dictionaryStore))
        if (results.size < candidateLimit && lower.length in 4..22 && !isKnownInVocab) {
            val splitFix = findWordSplitCorrection(
                lower = lower,
                locale = primaryLang,
                primaryIndex = primaryIndex,
                offlinePack = activeOfflinePack,
                dictionaryStore = dictionaryStore
            )
            if (splitFix != null) {
                val cased = CandidateRanker.preserveLeadingCase(currentWord, splitFix)
                if (results.none { it.text.equals(cased, ignoreCase = true) }) {
                    results += SuggestionChip(
                        text = cased,
                        isCorrection = true,
                        replaceCharCount = currentWord.length
                    )
                    recordOrigin(cased, RerankCandidateOrigin.AUTOCORRECT)
                }
            }
        }

        // Ultra-fast SymSpell 1-delete + Keyboard-Proximity weighted Damerau-Levenshtein fuzzy matching
        if (results.size < candidateLimit && lower.length >= 3 && !isKnownInVocab) {
            val seen = HashSet<String>(128)
            val fuzzy = ArrayList<Triple<String, Double, Int>>(24)
            val maxDist = 2.15

            fun considerCandidate(word: String, rankBonus: Int) {
                if (abs(word.length - lower.length) > 2) return
                if (word == currentWord) return
                val wl = word.lowercase()
                if (!seen.add(wl)) return
                val dist = weightedKeyboardDistance(lower, wl, primaryLang, maxDistance = maxDist)
                if (dist > 0.0 && dist <= maxDist) {
                    val contextBonus = if (wl in contextualBoostWords) 95 else 0
                    val personalBoost = (dictionaryStore?.wordScore(word) ?: 0) + contextBonus + rankBonus
                    fuzzy += Triple(word, dist, personalBoost)
                }
            }

            // 1. O(1) SymSpell candidates from primary vocab + 50k pack
            for (cand in primaryIndex.symSpellCandidates(lower)) {
                val rank = primaryIndex.frequencyRank[cand.lowercase()] ?: 500
                considerCandidate(cand, (40 - rank / 20).coerceAtLeast(0))
            }
            if (activeOfflinePack != null) {
                for (cand in activeOfflinePack.symSpellCandidates(lower, limit = 48)) {
                    val freq = activeOfflinePack.frequencyOf(cand).coerceAtLeast(1)
                    considerCandidate(cand, (kotlin.math.ln1p(freq.toDouble()) * 3.0).toInt())
                }
            }
            // 2. Repeated-letter collapsed query lookup (e.g. "hallllo" -> "hallo", "hellooo" -> "hello")
            val collapsed = AutoCorrectAndGrammarRules.collapseRepeatedLetters(lower)
            if (collapsed != lower && collapsed.length >= 2) {
                primaryIndex.lowerToCanonical[collapsed]?.let { considerCandidate(it, 55) }
                if (activeOfflinePack?.contains(collapsed) == true) {
                    considerCandidate(activeOfflinePack.canonicalOf(collapsed), 45)
                }
                for (cand in primaryIndex.symSpellCandidates(collapsed)) {
                    considerCandidate(cand, 25)
                }
            }
            // 3. User's learned vocabulary via O(1) SymSpell 1-delete index (no 8,000-word set copy)
            dictionaryStore?.symSpellCandidates(lower, limit = 32)
                ?.filter { dictionaryStore.isKnownWord(it) }
                ?.forEach { w ->
                    considerCandidate(w, 30)
                }
            // 4. Primary built-in vocab fallback for distance ~2 typos not caught by 1-delete SymSpell
            for (w in primaryIndex.words) {
                considerCandidate(w, 10)
            }
            // 5. Secondary languages SymSpell
            for (i in 1 until activeLangOrder.size) {
                val secIndex = LanguageVocabularies.indexFor(activeLangOrder[i])
                for (cand in secIndex.symSpellCandidates(lower)) {
                    considerCandidate(cand, 8)
                }
            }

            fuzzy.sortWith(compareBy<Triple<String, Double, Int>> { it.second }.thenByDescending { it.third })

            for ((word, _, _) in fuzzy) {
                if (results.size >= candidateLimit) break
                val adjusted = CandidateRanker.adjustCandidateCase(currentWord, word, primaryLang, atSentenceStart, dictionaryStore)
                if (adjusted != currentWord && results.none { it.text == adjusted }) {
                    results += SuggestionChip(
                        text = adjusted,
                        isCorrection = true,
                        replaceCharCount = currentWord.length
                    )
                    recordOrigin(adjusted, RerankCandidateOrigin.AUTOCORRECT)
                }
            }
        }

        val sanitized = results
            .asSequence()
            .filter { chip ->
                if (chip.isSmartFill || chip.isEmoji || chip.isMath || chip.isOtp || chip.isShortcut) return@filter true
                if (dictionaryStore?.isBlockedWord(chip.text) == true) return@filter false
                if (blockOffensiveWords && LanguageVocabularies.isOffensiveWord(chip.text)) return@filter false
                true
            }
            .map { chip ->
                if (chip.isSmartFill || chip.isEmoji || chip.isMath || chip.isOtp || chip.isShortcut) {
                    chip
                } else {
                    val localized = LanguageVocabularies.applySwissGermanOrthography(chip.text, locale)
                    if (localized != chip.text) {
                        originByText?.get(chip.text)?.let { originByText.putIfAbsent(localized, it) }
                        chip.copy(text = localized)
                    } else chip
                }
            }
            .distinctBy { it.text }
            .toList()

        if (!rerankActive || sanitized.size <= 1) {
            return sanitized.take(3)
        }

        val reranked = rerankSuggestionChips(
            chips = sanitized,
            originByText = originByText.orEmpty(),
            precedingWords = rerankContextWords,
            locale = primaryLang,
            currentPrefix = currentWord,
            atSentenceStart = atSentenceStart,
            microReranker = effectiveReranker
        )
        return reranked.take(3)
    }

    private fun rerankSuggestionChips(
        chips: List<SuggestionChip>,
        originByText: Map<String, RerankCandidateOrigin>,
        precedingWords: List<String>,
        locale: String,
        currentPrefix: String,
        atSentenceStart: Boolean,
        microReranker: MicroNeuralReranker?
    ): List<SuggestionChip> {
        val wordIndices = ArrayList<Int>(chips.size)
        val rerankInputs = ArrayList<RerankCandidate>(chips.size)
        val chipByText = HashMap<String, SuggestionChip>(chips.size)
        for (i in chips.indices) {
            val chip = chips[i]
            val isPinned = chip.isSmartFill || chip.isEmoji || chip.isMath ||
                chip.isOtp || chip.isShortcut || chip.isGrammarFix
            if (!isPinned) {
                wordIndices += i
                chipByText[chip.text] = chip
                val origin = originByText[chip.text]
                    ?: if (chip.isCorrection) RerankCandidateOrigin.AUTOCORRECT
                    else if (chip.isNextWord) RerankCandidateOrigin.NGRAM_BIGRAM
                    else RerankCandidateOrigin.TRIE_PREFIX
                rerankInputs += RerankCandidate(
                    text = chip.text,
                    baseScore = (chips.size - i).toDouble(),
                    origin = origin
                )
            }
        }
        if (rerankInputs.size <= 1) return chips
        val reranked = CandidateRanker.rerankTopCandidates(
            candidates = rerankInputs,
            precedingWords = precedingWords,
            locale = locale,
            microReranker = microReranker,
            currentPrefix = currentPrefix,
            atSentenceStart = atSentenceStart
        )
        if (reranked === rerankInputs) return chips
        val merged = ArrayList<SuggestionChip>(chips)
        for (pos in wordIndices.indices) {
            val targetIdx = wordIndices[pos]
            val candidateText = reranked.getOrNull(pos)?.text
            if (candidateText != null) {
                chipByText[candidateText]?.let { merged[targetIdx] = it }
            }
        }
        return merged
    }

    private fun resolveStaticNgramTable(
        language: String,
        staticNgramTable: StaticNgramTable?,
        staticNgramProvider: ((String) -> StaticNgramTable?)?
    ): StaticNgramTable? {
        if (staticNgramTable == null && staticNgramProvider == null) return null
        val targetBase = KeyboardLocales.baseLang(language)
        return staticNgramTable?.takeIf {
            !it.isEmpty && KeyboardLocales.baseLang(it.langCode) == targetBase
        } ?: staticNgramProvider?.invoke(language)?.takeIf {
            !it.isEmpty && KeyboardLocales.baseLang(it.langCode) == targetBase
        }
    }

    private fun resolveStaticBigramScores(
        langOrder: List<String>,
        prevWord: String,
        staticNgramTable: StaticNgramTable?,
        staticNgramProvider: ((String) -> StaticNgramTable?)?
    ): List<BigramScore> {
        if (prevWord.isEmpty() || (staticNgramTable == null && staticNgramProvider == null)) {
            return emptyList()
        }
        return langOrder.firstNotNullOfOrNull { language ->
            resolveStaticNgramTable(
                language = language,
                staticNgramTable = staticNgramTable,
                staticNgramProvider = staticNgramProvider
            )?.nextWordScores(prevWord, limit = StaticNgramStore.DEFAULT_NEXT_WORD_LIMIT)
                ?.takeIf { it.isNotEmpty() }
        }.orEmpty()
    }

    private fun resolveSmartProfileSuggestions(
        fieldType: SmartFieldType,
        profile: PersonalProfile?,
        dictionaryStore: AdaptiveDictionaryStore?,
        locale: String,
        prefix: String,
        appPackage: String?,
        limit: Int
    ): List<String> {
        if (dictionaryStore != null) {
            return dictionaryStore.suggestProfileValues(
                fieldType = fieldType,
                profile = profile,
                locale = locale,
                prefix = prefix,
                appPackage = appPackage,
                limit = limit
            )
        }
        if (profile == null || profile.isEmpty) return emptyList()
        val raw = when (fieldType) {
            SmartFieldType.FIRST_NAME -> listOfNotNull(
                profile.firstName.takeIf { it.isNotBlank() },
                profile.fullName.takeIf { it.isNotBlank() && it != profile.firstName }
            )
            SmartFieldType.LAST_NAME -> listOfNotNull(profile.lastName.takeIf { it.isNotBlank() })
            SmartFieldType.FULL_NAME -> listOfNotNull(
                profile.fullName.takeIf { it.isNotBlank() },
                profile.firstName.takeIf { it.isNotBlank() && it != profile.fullName }
            )
            SmartFieldType.EMAIL -> profile.emails.filter { it.isNotBlank() }
            SmartFieldType.PHONE -> profile.phones.filter { it.isNotBlank() }
            SmartFieldType.STREET_ADDRESS -> listOfNotNull(
                profile.fullAddress.takeIf { it.isNotBlank() && it != profile.street },
                profile.street.takeIf { it.isNotBlank() }
            )
            SmartFieldType.POSTAL_CODE -> listOfNotNull(profile.postalCode.takeIf { it.isNotBlank() })
            SmartFieldType.CITY -> listOfNotNull(profile.city.takeIf { it.isNotBlank() })
            SmartFieldType.COUNTRY -> listOfNotNull(profile.country.takeIf { it.isNotBlank() })
            SmartFieldType.BIRTHDATE -> listOfNotNull(profile.formattedBirthDate(locale).takeIf { it.isNotBlank() })
            SmartFieldType.AGE -> listOfNotNull(profile.computedAgeYears()?.toString())
            SmartFieldType.COMPANY -> listOfNotNull(profile.company.takeIf { it.isNotBlank() })
            SmartFieldType.WEBSITE -> listOfNotNull(profile.website.takeIf { it.isNotBlank() })
            SmartFieldType.NONE -> emptyList()
        }
        val cleanPrefix = prefix.trim()
        val filtered = if (cleanPrefix.isEmpty()) raw else {
            val digitsPrefix = if (fieldType == SmartFieldType.PHONE) cleanPrefix.filter(Char::isDigit) else ""
            raw.filter { cand ->
                !cand.equals(cleanPrefix, ignoreCase = true) && (
                    cand.startsWith(cleanPrefix, ignoreCase = true) ||
                        (fieldType == SmartFieldType.PHONE && digitsPrefix.isNotEmpty() && cand.filter(Char::isDigit).contains(digitsPrefix))
                    )
            }
        }
        return filtered.distinctBy { it.lowercase() }.take(limit)
    }

    internal fun detectSentenceLocale(
        primaryLocale: String,
        secondaryLocales: List<String>,
        prevWord: String = "",
        prevTwoWord: String = "",
        currentWord: String = "",
        dictionaryStore: AdaptiveDictionaryStore? = null
    ): String = CandidateRanker.detectSentenceLocale(
        primaryLocale = primaryLocale,
        secondaryLocales = secondaryLocales,
        prevWord = prevWord,
        prevTwoWord = prevTwoWord,
        currentWord = currentWord,
        dictionaryStore = dictionaryStore
    )

    internal fun isLikelyValidGermanCompoundOrInflection(
        lower: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean = AutoCorrectAndGrammarRules.isLikelyValidGermanCompoundOrInflection(
        lower = lower,
        primaryIndex = primaryIndex,
        offlinePack = offlinePack,
        dictionaryStore = dictionaryStore
    )

    internal fun findWordSplitCorrection(
        lower: String,
        locale: String,
        primaryIndex: LanguageVocabularies.VocabIndex = LanguageVocabularies.indexFor(locale),
        offlinePack: LoadedDictionaryPack? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null
    ): String? = AutoCorrectAndGrammarRules.findWordSplitCorrection(
        lower = lower,
        locale = locale,
        primaryIndex = primaryIndex,
        offlinePack = offlinePack,
        dictionaryStore = dictionaryStore
    )

    internal fun shouldSkipAutoCorrectToken(word: String, locale: String = ""): Boolean =
        AutoCorrectAndGrammarRules.shouldSkipAutoCorrectToken(word, locale)

    fun autoCorrectionFor(
        word: String,
        locale: String,
        dictionaryStore: AdaptiveDictionaryStore? = null,
        atSentenceStart: Boolean = false,
        secondaryLocales: List<String> = emptyList(),
        offlinePack: LoadedDictionaryPack? = null,
        previousWord: String? = null,
        previousTwoWord: String? = null,
        appPackage: String? = null,
        secondaryOfflinePacks: Map<String, LoadedDictionaryPack> = emptyMap(),
        blockOffensiveWords: Boolean = true,
        liveKeyCenters: List<KeyCenter> = emptyList(),
        bavarianEnabled: Boolean = false,
        staticNgramTable: StaticNgramTable? = null,
        nextWord: String? = null
    ): String? {
        val baseResult = AutoCorrectAndGrammarRules.autoCorrectionFor(
            word = word,
            locale = locale,
            dictionaryStore = dictionaryStore,
            atSentenceStart = atSentenceStart,
            secondaryLocales = secondaryLocales,
            offlinePack = offlinePack,
            previousWord = previousWord,
            previousTwoWord = previousTwoWord,
            appPackage = appPackage,
            secondaryOfflinePacks = secondaryOfflinePacks,
            blockOffensiveWords = blockOffensiveWords,
            liveKeyCenters = liveKeyCenters,
            bavarianEnabled = bavarianEnabled,
            staticNgramTable = staticNgramTable,
            nextWord = nextWord
        )
        if (baseResult != null) return baseResult
        return canonicalPackAutoCorrection(
            word = word,
            locale = locale,
            dictionaryStore = dictionaryStore,
            secondaryLocales = secondaryLocales,
            offlinePack = offlinePack,
            secondaryOfflinePacks = secondaryOfflinePacks,
            blockOffensiveWords = blockOffensiveWords,
            bavarianEnabled = bavarianEnabled
        )
    }

    private fun canonicalPackAutoCorrection(
        word: String,
        locale: String,
        dictionaryStore: AdaptiveDictionaryStore?,
        secondaryLocales: List<String>,
        offlinePack: LoadedDictionaryPack?,
        secondaryOfflinePacks: Map<String, LoadedDictionaryPack>,
        blockOffensiveWords: Boolean,
        bavarianEnabled: Boolean
    ): String? {
        if (offlinePack == null || offlinePack.lowerToCanonical.isEmpty()) return null
        if (word.length < 2 || !word.first().isLowerCase()) return null
        if (shouldSkipAutoCorrectToken(word, locale)) return null
        if (dictionaryStore?.isKnownWord(word) == true) return null
        if (dictionaryStore?.canonicalMidSentenceCasingFor(word, locale) != null) return null
        val baseLocale = KeyboardLocales.baseLang(locale)
        if (bavarianEnabled && baseLocale == "de" && BavarianVocabulary.contains(word)) return null
        val lower = BundledDictionaryLoader.normalizeKey(word, baseLocale)
        if (LanguageVocabularies.isNeverAutoCapitalizeMidSentence(lower, locale)) return null
        val validLowerInSecondary = secondaryLocales.any { sec ->
            val secBase = KeyboardLocales.baseLang(sec)
            if (secBase == baseLocale) return@any false
            val secIdx = LanguageVocabularies.indexFor(sec)
            val secCanon = secIdx.lowerToCanonical[lower]
            (secCanon != null && secCanon.first().isLowerCase()) ||
                (secondaryOfflinePacks[secBase]?.let {
                    it.contains(lower) && it.canonicalOf(lower).first().isLowerCase()
                } == true)
        }
        if (validLowerInSecondary) return null
        val canonical = offlinePack.canonicalOf(word)
        if (canonical == word) return null
        if (dictionaryStore?.isBlockedWord(canonical) == true) return null
        if (blockOffensiveWords && LanguageVocabularies.isOffensiveWord(canonical)) return null
        val localized = LanguageVocabularies.applySwissGermanOrthography(canonical, locale)
        return if (localized == word) null else localized
    }

    fun detectGrammarHint(
        textBeforeCursor: String,
        locale: String,
        staticNgramTable: StaticNgramTable? = null
    ): GrammarHint? =
        AutoCorrectAndGrammarRules.detectGrammarHint(textBeforeCursor, locale, staticNgramTable)

    fun extractOtpFromClipboard(clipText: String): String? =
        AutoCorrectAndGrammarRules.extractOtpFromClipboard(clipText)

    fun isAtSentenceStart(textBeforeCursor: String, currentWord: String = extractTrailingWord(textBeforeCursor)): Boolean =
        CandidateRanker.isAtSentenceStart(textBeforeCursor, currentWord)

    fun extractTrailingWord(textBeforeCursor: String): String =
        CandidateRanker.extractTrailingWord(textBeforeCursor)

    fun extractTrailingToken(textBeforeCursor: String): String =
        CandidateRanker.extractTrailingToken(textBeforeCursor)

    fun extractPreviousWord(textBeforeCursor: String): String =
        CandidateRanker.extractPreviousWord(textBeforeCursor)

    fun extractPreviousTwoWords(textBeforeCurrentWord: String): Pair<String, String> =
        CandidateRanker.extractPreviousTwoWords(textBeforeCurrentWord)

    fun normalizeForUmlautMatch(raw: String, baseLocale: String): String =
        CandidateRanker.normalizeForUmlautMatch(raw, baseLocale)

    fun weightedKeyboardDistance(
        a: String,
        b: String,
        locale: String = "de",
        maxDistance: Double = Double.MAX_VALUE,
        liveKeyCenters: List<KeyCenter> = emptyList(),
        precomputedCoordTable: FloatArray? = null
    ): Double = CandidateRanker.weightedKeyboardDistance(
        a = a,
        b = b,
        locale = locale,
        maxDistance = maxDistance,
        liveKeyCenters = liveKeyCenters,
        precomputedCoordTable = precomputedCoordTable
    )

    fun damerauLevenshtein(a: String, b: String): Int =
        CandidateRanker.damerauLevenshtein(a, b)

    /**
     * Computes normalized `[0f..0.75f]` probability weights for likely next characters
     * following [prefix] in [locale] using the bundled local vocabulary index.
     */
    internal fun prefixNextCharWeights(
        prefix: String,
        locale: String,
        limit: Int = 12
    ): Map<Char, Float> {
        val clean = prefix.trim().lowercase()
        if (clean.isEmpty() || clean.length > 24) return emptyMap()
        val index = LanguageVocabularies.indexFor(locale)
        val matches = index.prefixMatches(clean, limit = limit)
        if (matches.isEmpty()) return emptyMap()
        val rawScores = HashMap<Char, Float>(8)
        matches.forEachIndexed { idx, word ->
            if (word.length > clean.length) {
                val nextCh = word[clean.length].lowercaseChar()
                if (nextCh.isLetter()) {
                    val freqRank = index.frequencyRank[word.lowercase()] ?: 300
                    val score = (1f / (idx + 1.5f)) * (1f / (1f + freqRank / 120f))
                    rawScores[nextCh] = (rawScores[nextCh] ?: 0f) + score
                }
            }
        }
        val maxScore = rawScores.values.maxOrNull() ?: return emptyMap()
        if (maxScore <= 0f) return emptyMap()
        return rawScores.mapValues { (_, v) -> ((v / maxScore) * 0.75f).coerceIn(0f, 0.75f) }
    }
}
