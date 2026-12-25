// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.KeyboardLocales
import kotlin.math.abs

/**
 * Autocorrect, missing-space word splitting, URL input guards, grammar hints, and OTP extraction
 * rules delegated from [SuggestionEngine].
 */
internal object AutoCorrectAndGrammarRules {

    private val dupWordRegex = Regex("""\b(\p{L}{2,})\s+\1$""", RegexOption.IGNORE_CASE)
    private val missingSentenceCapRegex = Regex("""([.!?]\s+)(\p{Ll}\p{L}*)$""")
    private val spaceBeforePunctRegex = Regex("""(\p{L}+)\s+([,.!?])$""")
    private val missingSpaceAfterCommaRegex = Regex("""(\p{L}{2,}),(\p{L}{2,})$""")
    private val germanDassPronounRegex = Regex("""(,\s+)das(\s+(?:ich|du|er|sie|es|wir|ihr|man|nicht|alles))\s*$""", RegexOption.IGNORE_CASE)
    private val germanVerbDasRegex = Regex("""\b(glaube|hoffe|denke|weiß|weiss|finde|schade|gut|toll|super)\s+das\s*$""", RegexOption.IGNORE_CASE)
    private val englishArticleRegex = Regex("""\b(a|an)\s+(\p{L}{2,})\s*$""", RegexOption.IGNORE_CASE)
    private val trailingBigramThreeRegex = Regex("""(?<![\p{L}'’-])(\p{L}[\p{L}'’-]*)[ \t]+(\p{L}[\p{L}'’-]*)[ \t]+(\p{L}[\p{L}'’-]*)[ \t]*$""")
    private val trailingBigramTwoRegex = Regex("""(?<![\p{L}'’-])(\p{L}[\p{L}'’-]*)[ \t]+(\p{L}[\p{L}'’-]*)[ \t]*$""")

    private val ENGLISH_AN_EXCEPTIONS = setOf("hour", "hours", "honest", "honor", "honour", "heir", "herb")
    private val ENGLISH_A_EXCEPTIONS = setOf(
        "university", "user", "users", "unique", "unit", "units", "united", "uniform",
        "universal", "use", "useful", "useless", "usual", "euro", "europe", "european", "one", "once"
    )

    internal val englishSentenceCues = setOf(
        "and", "but", "because", "when", "that", "think", "thought", "hope", "know",
        "said", "told", "asked", "wish", "believe", "mean", "guess", "yes", "well",
        "actually", "really", "sure", "maybe", "today", "tomorrow", "yesterday", "what", "why", "how",
        "the", "you", "your", "are", "have", "can", "would", "could", "should", "let", "thank", "thanks", "please", "see", "looking"
    )

    internal val englishContractionFixes = mapOf(
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "didnt" to "didn't",
        "doesnt" to "doesn't",
        "isnt" to "isn't",
        "arent" to "aren't",
        "wasnt" to "wasn't",
        "werent" to "weren't",
        "hasnt" to "hasn't",
        "havent" to "haven't",
        "hadnt" to "hadn't",
        "wouldnt" to "wouldn't",
        "couldnt" to "couldn't",
        "shouldnt" to "shouldn't",
        "youre" to "you're",
        "theyre" to "they're",
        "thats" to "that's",
        "whats" to "what's",
        "whos" to "who's",
        "heres" to "here's",
        "theres" to "there's",
        "ive" to "I've",
        "im" to "I'm"
    )

    private val EXTENDED_NAME_DIACRITICS: Set<Char> = setOf(
        'ç', 'Ç', 'ğ', 'Ğ', 'ı', 'İ', 'ş', 'Ş',
        'č', 'Č', 'ć', 'Ć', 'đ', 'Đ', 'ď', 'Ď', 'ě', 'Ě', 'ł', 'Ł',
        'ń', 'Ń', 'ň', 'Ň', 'ř', 'Ř', 'š', 'Š', 'ś', 'Ś', 'ť', 'Ť',
        'ž', 'Ž', 'ź', 'Ź', 'ż', 'Ż', 'ů', 'Ů',
        'ā', 'Ā', 'ī', 'Ī', 'ū', 'Ū', 'ḥ', 'Ḥ', 'ṣ', 'Ṣ', 'ṭ', 'Ṭ', 'ḍ', 'Ḍ', 'ẓ', 'Ẓ'
    )

    private val TURKISH_NATIVE_DIACRITICS: Set<Char> = setOf('ç', 'Ç', 'ğ', 'Ğ', 'ı', 'İ', 'ş', 'Ş')
    private val POLISH_NATIVE_DIACRITICS: Set<Char> = setOf(
        'ć', 'Ć', 'ł', 'Ł', 'ń', 'Ń', 'ś', 'Ś', 'ź', 'Ź', 'ż', 'Ż'
    )
    private val CEDILLA_NATIVE_DIACRITICS: Set<Char> = setOf('ç', 'Ç')
    private val LATIN_FOLD_RESTORE_LOCALES: Set<String> = setOf("fr", "es", "it", "pt", "nl", "pl", "tr")
    private val ELISION_PREFIXES: Set<String> = setOf("l'", "d'", "j'", "qu'", "un'", "m'", "t'", "s'", "n'", "c'")

    // Lowercase letters of every supported locale's script, used to generate
    // 1-edit neighbors in [primaryIndexNeighborCandidates] without scanning
    // the vocabulary (Issue #300). Missing a letter only loses that single
    // substitution/insertion candidate; scoring is unchanged.
    private const val NEIGHBOR_ALPHABET =
        "abcdefghijklmnopqrstuvwxyzäöüßéèêëàáâãçíìîïóòôõúùûñšžćčďľŕśşźżąćęńłøå" +
        "αβγδεζηθικλμνξοπρστυφχψωабвгдежзийклмнопрстуфхцчшщъыьэюяіїєґ"

    private fun nativeExtendedDiacriticsFor(baseLang: String): Set<Char> = when (baseLang) {
        "tr" -> TURKISH_NATIVE_DIACRITICS
        "pl" -> POLISH_NATIVE_DIACRITICS
        "fr", "pt" -> CEDILLA_NATIVE_DIACRITICS
        else -> emptySet()
    }

    private val verificationLabel = Regex(
        """(?<![\p{L}\d])(?:bestätigungs-?code|verifizierungs-?code|sicherheits-?code|einmal-?(?:code|passwort)|anmelde-?code|prüf-?code|tan|otp|2fa|mfa|totp|pin|(?:dein|your)\s+code\s+(?:ist|is)|(?:verification|security|authentication|sign[- ]in|login|one[- ]time)\s+(?:code|password|pin)|passcode|2fa code|code de (?:vérification|confirmation|sécurité|connexion)|code à usage unique|código de (?:verificación|confirmación|seguridad|acceso|inicio)|codice di (?:verifica|conferma|sicurezza|accesso)|código de (?:verificação|confirmação|segurança|acesso)|verificatiecode|bevestigingscode|beveiligingscode|eenmalige code|kod (?:weryfikacyjny|potwierdzający|bezpieczeństwa|jednorazowy)|doğrulama kodu|onay kodu|güvenlik kodu|tek kullanımlık (?:şifre|kod)|код (?:подтверждения|проверки|безопасности|доступа)|одноразовый (?:код|пароль)|код (?:підтвердження|перевірки|безпеки|доступу)|одноразовий (?:код|пароль)|رمز (?:التحقق|التأكيد|الأمان|الدخول)|كود (?:التحقق|التأكيد)|κωδικός (?:επαλήθευσης|επιβεβαίωσης|ασφαλείας|πρόσβασης))(?![\p{L}\d])""",
        RegexOption.IGNORE_CASE
    )
    private val verificationDigits = Regex("""(?<![\p{L}\d/@])(?:[0-9]{3}[- ][0-9]{3}|[0-9]{4}[- ][0-9]{4}|[0-9]{4,8})(?![\p{L}\d/@])""")

    fun isExplicitUrlInput(textBeforeCursor: String, trailingToken: String): Boolean {
        val candidate = trailingToken.ifEmpty { CandidateRanker.extractTrailingToken(textBeforeCursor) }
        if (candidate.isEmpty()) return false
        return candidate.contains("://") ||
            candidate.startsWith("www.", ignoreCase = true) ||
            candidate.contains('.')
    }

    fun isLikelyValidGermanCompoundOrInflection(
        lower: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean {
        if (lower.length < 6) return false
        fun isKnownStem(stem: String): Boolean {
            if (stem.length < 3) return false
            return primaryIndex.lowerToCanonical.containsKey(stem) ||
                offlinePack?.contains(stem) == true ||
                dictionaryStore?.isKnownWord(stem) == true
        }

        val suffixes = arrayOf(
            "ungen", "heiten", "keiten", "schaften", "lichen", "licher", "liches",
            "baren", "barer", "bares", "eten", "eren", "eres", "erem", "enen",
            "ung", "heit", "keit", "schaft", "lich", "bar", "sam", "ete", "tet",
            "ten", "ern", "ers", "te", "en", "er", "es", "em"
        )
        for (suffix in suffixes) {
            if (lower.endsWith(suffix) && lower.length - suffix.length >= 4) {
                val stem = lower.substring(0, lower.length - suffix.length)
                if (isKnownStem(stem) || isKnownStem("${stem}e") || isKnownStem("${stem}en")) {
                    return true
                }
            }
        }

        if (lower.length < 7) return false
        val maxSplit = lower.length - 3
        for (i in 3..maxSplit) {
            val left = lower.substring(0, i)
            val right = lower.substring(i)
            if (right in LanguageVocabularies.germanNeverAutoCapMidSentence) continue
            if (!isKnownStem(right)) continue
            val rightIsNoun = primaryIndex.lowerToCanonical[right]?.firstOrNull()?.isUpperCase() == true ||
                right in LanguageVocabularies.germanCapitalNouns
            val baseLeftValid = rightIsNoun || (left !in LanguageVocabularies.germanNeverAutoCapMidSentence && right.length >= 4)
            if (!baseLeftValid) continue
            if (isKnownStem(left)) return true
            for (fuge in arrayOf("s", "n", "en", "es", "er")) {
                if (left.endsWith(fuge) && left.length - fuge.length >= 3 &&
                    isKnownStem(left.substring(0, left.length - fuge.length))
                ) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Language-aware compound/inflection guard (Issue #243): Dutch compounds
     * and Turkish agglutinative suffix chains are treated like German
     * compounds, so valid long words are never split or autocorrected away.
     * Conservative: a stem must be a known word (stock index, offline pack
     * or learned dictionary) and the suffix must be a productive one.
     */
    fun isLikelyValidCompoundOrInflection(
        lower: String,
        locale: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null
    ): Boolean {
        return when (KeyboardLocales.baseLang(locale)) {
            "de" -> isLikelyValidGermanCompoundOrInflection(lower, primaryIndex, offlinePack, dictionaryStore)
            "nl" -> isLikelyValidDutchCompound(lower, primaryIndex, offlinePack, dictionaryStore)
            "tr" -> isLikelyValidTurkishInflection(lower, primaryIndex, offlinePack, dictionaryStore)
            "sv", "no", "nb", "nn", "da" -> isLikelyValidScandinavianCompound(
                lower, KeyboardLocales.baseLang(locale), primaryIndex, offlinePack, dictionaryStore
            )
            "fi" -> isLikelyValidFinnishInflection(lower, primaryIndex, offlinePack, dictionaryStore)
            else -> false
        }
    }

    private fun isKnownStem(
        stem: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean = stem.length >= 3 && (
        primaryIndex.lowerToCanonical.containsKey(stem) ||
            offlinePack?.contains(stem) == true ||
            dictionaryStore?.isKnownWord(stem) == true
    )

    private fun isLikelyValidDutchCompound(
        lower: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean {
        if (lower.length < 7) return false
        val suffixes = arrayOf(
            "ingen", "heden", "heden", "ingen", "lich", "baar", "zaam", "ig", "ing",
            "heid", "en", "er", "es", "te", "t"
        )
        for (suffix in suffixes) {
            if (lower.endsWith(suffix) && lower.length - suffix.length >= 4 &&
                isKnownStem(lower.substring(0, lower.length - suffix.length), primaryIndex, offlinePack, dictionaryStore)
            ) {
                return true
            }
        }
        // Compound of two known words, with an optional Dutch linking
        // element (fiets + en + drager, huis + s + tuin).
        for (i in 3..lower.length - 3) {
            if (isKnownStem(lower.substring(0, i), primaryIndex, offlinePack, dictionaryStore) &&
                isKnownStem(lower.substring(i), primaryIndex, offlinePack, dictionaryStore)
            ) {
                return true
            }
            for (linker in arrayOf("en", "e", "s")) {
                val rest = lower.substring(i)
                if (rest.startsWith(linker) && rest.length - linker.length >= 3 &&
                    isKnownStem(rest.substring(linker.length), primaryIndex, offlinePack, dictionaryStore)
                ) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Swedish / Norwegian / Danish compounds (Issue #311): two known words,
     * optionally joined by a linking element (s, e, a/u/o), or a known stem
     * plus a productive inflection suffix. Locale-specific, no global list.
     */
    private fun isLikelyValidScandinavianCompound(
        lower: String,
        baseLang: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean {
        if (lower.length < 7) return false
        val suffixes = when (baseLang) {
            "sv" -> arrayOf("arna", "erna", "orna", "ande", "ning", "het", "are", "ar", "er", "or", "en", "et", "na", "de", "te")
            "da" -> arrayOf("erne", "ende", "ning", "hed", "ere", "er", "en", "et", "ne", "de", "te")
            else -> arrayOf("ene", "ende", "ning", "het", "ere", "er", "en", "et", "ne", "de", "te")
        }
        for (suffix in suffixes) {
            if (lower.endsWith(suffix) && lower.length - suffix.length >= 4 &&
                isKnownStem(lower.substring(0, lower.length - suffix.length), primaryIndex, offlinePack, dictionaryStore)
            ) {
                return true
            }
        }
        val linkers = arrayOf("", "s", "e", "a", "u", "o")
        for (i in 3..lower.length - 3) {
            val right = lower.substring(i)
            if (!isKnownStem(right, primaryIndex, offlinePack, dictionaryStore)) continue
            val left = lower.substring(0, i)
            for (linker in linkers) {
                if (left.endsWith(linker) && left.length - linker.length >= 3 &&
                    isKnownStem(left.substring(0, left.length - linker.length), primaryIndex, offlinePack, dictionaryStore)
                ) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Finnish case/possessive suffix chains (Issue #311): strip up to two
     * productive suffixes and require a known remaining stem.
     */
    private fun isLikelyValidFinnishInflection(
        lower: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean {
        if (lower.length < 6) return false
        val suffixes = arrayOf(
            "ssa", "ssä", "sta", "stä", "lla", "llä", "lta", "ltä", "lle", "ksi",
            "nsa", "nsä", "mme", "nne", "ineen", "iden", "itä", "ita", "illa", "illä",
            "ien", "jen", "den", "ten", "na", "nä", "an", "än", "en", "in", "ia", "iä",
            "a", "ä", "n", "t", "s"
        ).sortedByDescending { it.length }
        var remainder = lower
        repeat(2) {
            val stripped = suffixes.firstOrNull { suffix ->
                remainder.endsWith(suffix) && remainder.length - suffix.length >= 3
            }
            if (stripped != null) {
                remainder = remainder.substring(0, remainder.length - stripped.length)
                if (isKnownStem(remainder, primaryIndex, offlinePack, dictionaryStore)) return true
            }
        }
        // Finnish compounds are plain concatenations of known words.
        for (i in 3..lower.length - 3) {
            if (isKnownStem(lower.substring(0, i), primaryIndex, offlinePack, dictionaryStore) &&
                isKnownStem(lower.substring(i), primaryIndex, offlinePack, dictionaryStore)
            ) {
                return true
            }
        }
        return false
    }

    private fun isLikelyValidTurkishInflection(
        lower: String,
        primaryIndex: LanguageVocabularies.VocabIndex,
        offlinePack: LoadedDictionaryPack?,
        dictionaryStore: AdaptiveDictionaryStore?
    ): Boolean {
        if (lower.length < 6) return false
        // Turkish stems can be 2 letters ("ev", "su"), so use a local check
        // instead of the >= 3 stem rule.
        fun knownStem(stem: String): Boolean = stem.length >= 2 && (
            primaryIndex.lowerToCanonical.containsKey(stem) ||
                offlinePack?.contains(stem) == true ||
                dictionaryStore?.isKnownWord(stem) == true
        )
        val suffixes = arrayOf(
            "lar", "ler", "lara", "lere", "lari", "leri", "lardan", "lerden",
            "imiz", "ımız", "umuz", "ümüz", "iniz", "ınız", "unuz", "ünüz",
            "lik", "lık", "luk", "lük", "cilik", "cılık", "culuk", "cülük",
            "daki", "deki", "dan", "den", "da", "de",
            "in", "ın", "un", "ün", "im", "ım", "um", "üm",
            "ya", "ye", "na", "ne"
        )
        // Turkish words stack suffixes (ev + imiz + de), so strip up to two
        // productive suffixes before testing the remaining stem.
        var remainder = lower
        repeat(2) {
            val stripped = suffixes.firstOrNull { suffix ->
                remainder.endsWith(suffix) && remainder.length - suffix.length >= 2
            } ?: return false
            remainder = remainder.substring(0, remainder.length - stripped.length)
            if (knownStem(remainder)) return true
        }
        return knownStem(remainder)
    }

    fun findWordSplitCorrection(
        lower: String,
        locale: String,
        primaryIndex: LanguageVocabularies.VocabIndex = LanguageVocabularies.indexFor(locale),
        offlinePack: LoadedDictionaryPack? = null,
        dictionaryStore: AdaptiveDictionaryStore? = null
    ): String? {
        if (lower.length !in 4..22) return null
        // Technical tokens (e-mail, URL, @handle, path, camelCase already
        // lowercased here) never get split (Issue #313).
        if (lower.any { it == '_' || it == '/' || it == '@' || it == ':' || it == '#' || it == '+' || it.isDigit() }) {
            return null
        }
        if (primaryIndex.lowerToCanonical.containsKey(lower)) return null
        if (LanguageVocabularies.isKnownBilingualLoanword(lower)) return null
        if (offlinePack?.contains(lower) == true) return null
        if (dictionaryStore?.isKnownWord(lower) == true) return null

        val baseLang = KeyboardLocales.baseLang(locale)
        if (isLikelyValidCompoundOrInflection(lower, locale, primaryIndex, offlinePack, dictionaryStore)) {
            return null
        }

        var bestSplit: String? = null
        var bestScore = Double.NEGATIVE_INFINITY

        for (i in 1 until lower.length) {
            val left = lower.substring(0, i)
            val right = lower.substring(i)
            if (left.length == 1 && !(baseLang == "en" && (left == "i" || left == "a"))) continue
            if (right.length < 2) continue

            val leftCanon = primaryIndex.lowerToCanonical[left]
            val rightCanon = primaryIndex.lowerToCanonical[right]
            val leftRank = primaryIndex.frequencyRank[left]
            val rightRank = primaryIndex.frequencyRank[right]

            if (leftCanon == null || rightCanon == null || leftRank == null || rightRank == null) continue
            val nextWords = LanguageVocabularies.commonNextWords(locale, left)
            val isCommonBigram = nextWords.any { it.equals(right, ignoreCase = true) }
            if (lower.length <= 4 && !isCommonBigram) continue
            if (!isCommonBigram && (leftRank > 160 || rightRank > 160)) continue
            if (!isCommonBigram && (leftRank >= 350 || rightRank >= 350)) continue

            if (baseLang == "de" && leftCanon[0].isUpperCase() && rightCanon[0].isUpperCase()) continue

            val freqScore = (400 - leftRank) + (400 - rightRank) + (if (isCommonBigram) 500 else 0)
            if (freqScore > bestScore) {
                bestScore = freqScore.toDouble()
                val leftOut = if (baseLang == "en" && left == "i") "I" else leftCanon
                val shouldCapGermanNoun = baseLang == "de" && (
                    (left in LanguageVocabularies.germanGreetingPrecursors &&
                        right in LanguageVocabularies.germanGreetingTimeNouns) ||
                        (left in LanguageVocabularies.germanNounPrecursors &&
                            (right in LanguageVocabularies.germanCapitalNouns || rightCanon[0].isUpperCase()))
                    )
                val rightOut = if (shouldCapGermanNoun) {
                    rightCanon.replaceFirstChar { it.uppercaseChar() }
                } else {
                    rightCanon
                }
                bestSplit = "$leftOut $rightOut"
            }
        }
        return bestSplit
    }

    fun collapseRepeatedLetters(s: String): String {
        if (s.length < 3) return s
        var hasTriple = false
        for (i in 2 until s.length) {
            if (s[i] == s[i - 1] && s[i] == s[i - 2]) {
                hasTriple = true
                break
            }
        }
        if (!hasTriple) return s
        val sb = StringBuilder(s.length)
        var run = 1
        sb.append(s[0])
        for (i in 1 until s.length) {
            if (s[i] == s[i - 1]) {
                run++
                if (run <= 2) sb.append(s[i])
            } else {
                run = 1
                sb.append(s[i])
            }
        }
        return sb.toString()
    }

    /**
     * O(1)-hash neighbor lookup replacing the former linear scan over
     * `primaryIndex.words` for words up to 6 characters (Issue #300).
     * Generates every 1-edit neighbor (deletion, substitution, insertion,
     * transposition) and every 2-deletion variant of [lower] and resolves
     * each through `lowerToCanonical` / `symSpell1Deletes` hash lookups,
     * so cost is O(alphabet * length) instead of O(vocabulary size).
     * Downstream scoring in [autoCorrectionFor] still decides the winner,
     * so this only proposes candidates, it never accepts one directly.
     */
    internal fun primaryIndexNeighborCandidates(
        lower: String,
        primaryIndex: LanguageVocabularies.VocabIndex
    ): Set<String> {
        if (lower.length < 2) return emptySet()
        val out = LinkedHashSet<String>(64)
        fun addLookup(key: String) {
            primaryIndex.lowerToCanonical[key]?.let { out += it }
        }
        fun addDeleteBucket(key: String) {
            primaryIndex.symSpell1Deletes[key]?.let { out.addAll(it) }
        }
        // 1-deletions (also covers pure deletions from the typed word).
        for (i in lower.indices) {
            addLookup(lower.removeRange(i, i + 1))
        }
        // Transpositions of adjacent characters.
        for (i in 0 until lower.length - 1) {
            val chars = lower.toCharArray()
            val tmp = chars[i]
            chars[i] = chars[i + 1]
            chars[i + 1] = tmp
            addLookup(String(chars))
        }
        // Substitutions and insertions over the supported-locale alphabet.
        for (pos in lower.indices) {
            for (ch in NEIGHBOR_ALPHABET) {
                if (ch != lower[pos]) {
                    addLookup(lower.replaceRange(pos, pos + 1, ch.toString()))
                }
            }
        }
        for (pos in 0..lower.length) {
            for (ch in NEIGHBOR_ALPHABET) {
                addLookup(lower.substring(0, pos) + ch + lower.substring(pos))
            }
        }
        // 2-deletions: exact lookups plus SymSpell 1-delete buckets, so
        // two-edit neighbors (e.g. two substitutions sharing a delete key)
        // are proposed without scanning the vocabulary.
        for (i in lower.indices) {
            for (j in i + 1 until lower.length) {
                val twoDeleted = lower.removeRange(i, i + 1).removeRange(j - 1, j)
                addLookup(twoDeleted)
                addDeleteBucket(twoDeleted)
            }
        }
        return out
    }

    fun shouldSkipAutoCorrectToken(word: String, locale: String = ""): Boolean {
        if (word.length < 2) return true
        for (i in word.indices) {
            val ch = word[i]
            if (ch == '_' || ch == '/' || ch == '@' || ch == ':' || ch == '#' || ch == '+' || ch.isDigit()) return true
            if (ch == '.' && i > 0 && i < word.lastIndex) return true
        }
        if (word.length >= 2 && word.all { !it.isLetter() || it.isUpperCase() } && word.any { it.isLetter() }) {
            return true
        }
        for (i in 1 until word.length) {
            if (word[i].isUpperCase()) return true
        }
        val nativeAllowed = if (locale.isNotEmpty()) {
            nativeExtendedDiacriticsFor(KeyboardLocales.baseLang(locale))
        } else {
            emptySet()
        }
        for (ch in word) {
            if (ch in EXTENDED_NAME_DIACRITICS && ch !in nativeAllowed) return true
        }
        return false
    }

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
        val baseLocale = KeyboardLocales.baseLang(locale)
        val hasEnglishSecondary = secondaryLocales.any { KeyboardLocales.baseLang(it) == "en" }
        val hasGermanLocale = baseLocale == "de" || secondaryLocales.any { KeyboardLocales.baseLang(it) == "de" }
        val prevLower = previousWord?.trim()?.lowercase().orEmpty()
        val prev2Lower = previousTwoWord?.trim()?.lowercase().orEmpty()

        fun finalizeCandidate(raw: String?): String? {
            val cand = raw?.takeIf { it.isNotEmpty() } ?: return null
            if (dictionaryStore?.isBlockedWord(cand) == true) return null
            if (blockOffensiveWords && LanguageVocabularies.isOffensiveWord(cand)) return null
            val localized = LanguageVocabularies.applySwissGermanOrthography(cand, locale)
            return if (localized == word) null else localized
        }

        if (word == "i" && (baseLocale == "en" ||
                (hasEnglishSecondary && (prevLower in englishSentenceCues || prev2Lower in englishSentenceCues)))
        ) {
            return "I"
        }
        if (word.length < 2) return null
        // FR/IT elision (l'homme, j'ai, d'accord, l'amico): autocorrect only
        // the part after the apostrophe, preserving the clitic prefix.
        if (baseLocale == "fr" || baseLocale == "it") {
            val apostropheIdx = maxOf(word.lastIndexOf('\''), word.lastIndexOf('’'))
            if (apostropheIdx > 0 && apostropheIdx < word.lastIndex) {
                val prefix = word.substring(0, apostropheIdx + 1)
                val remainder = word.substring(apostropheIdx + 1)
                if (prefix.lowercase().replace('’', '\'') in ELISION_PREFIXES && remainder.length >= 2) {
                    val fixedRemainder = autoCorrectionFor(
                        word = remainder,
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
                    if (fixedRemainder != null && fixedRemainder != remainder) {
                        return finalizeCandidate(prefix + fixedRemainder)
                    }
                }
            }
        }
        if (shouldSkipAutoCorrectToken(word, locale)) return null
        if (dictionaryStore?.isKnownWord(word) == true) {
            return null
        }
        val lower = word.lowercase()

        val canonical = dictionaryStore?.canonicalMidSentenceCasingFor(word, locale)
        if (canonical != null && canonical != word) {
            return finalizeCandidate(canonical)
        }

        val personalCorrection = dictionaryStore?.preferredCorrectionFor(word)
        if (personalCorrection != null && personalCorrection != word) {
            val guarded = if (!atSentenceStart &&
                hasGermanLocale &&
                LanguageVocabularies.isNeverAutoCapitalizeMidSentence(personalCorrection, "de")
            ) {
                personalCorrection.lowercase()
            } else {
                CandidateRanker.preserveLeadingCase(word, personalCorrection)
            }
            if (guarded != word) {
                return finalizeCandidate(guarded)
            }
        }

        val primaryIndex = LanguageVocabularies.indexFor(locale)
        val bavarianExactValid = bavarianEnabled && baseLocale == "de" && BavarianVocabulary.contains(word)
        if (bavarianExactValid) {
            return null
        }
        if (bavarianEnabled && baseLocale == "de") {
            BavarianVocabulary.fuzzyCorrection(word)?.let { bavFix ->
                return finalizeCandidate(CandidateRanker.preserveLeadingCase(word, bavFix))
            }
        }
        val primaryExactValid = primaryIndex.lowerToCanonical.containsKey(lower) ||
            offlinePack?.contains(word) == true ||
            isLikelyValidCompoundOrInflection(lower, locale, primaryIndex, offlinePack, dictionaryStore)

        val activeSentenceBase = KeyboardLocales.baseLang(
            CandidateRanker.detectSentenceLocale(
                primaryLocale = locale,
                secondaryLocales = secondaryLocales,
                prevWord = prevLower,
                prevTwoWord = prev2Lower,
                currentWord = lower,
                dictionaryStore = dictionaryStore
            )
        )
        val staticTableMatchesSentence = staticNgramTable != null &&
            !staticNgramTable.isEmpty &&
            KeyboardLocales.baseLang(staticNgramTable.langCode) == activeSentenceBase
        if (activeSentenceBase == "en") {
            val contraction = englishContractionFixes[lower]
            if (contraction != null && !(lower == "im" && baseLocale != "en")) {
                val cased = if (contraction.startsWith("I'")) contraction else CandidateRanker.preserveLeadingCase(word, contraction)
                return finalizeCandidate(cased)
            }
        }

        val secondaryExactValid = secondaryLocales.any { sec ->
            val secBase = KeyboardLocales.baseLang(sec)
            if (secBase == baseLocale) return@any false
            val secIndex = LanguageVocabularies.indexFor(sec)
            secIndex.lowerToCanonical.containsKey(lower) ||
                (secBase == "en" && LanguageVocabularies.isKnownBilingualLoanword(lower)) ||
                secondaryOfflinePacks[secBase]?.contains(word) == true ||
                secondaryOfflinePacks[sec]?.contains(word) == true
        }
        if (secondaryExactValid) {
            return if (LanguageVocabularies.isSwissGerman(locale) && word.contains('ß')) {
                finalizeCandidate(word)
            } else {
                null
            }
        }

        val typoMap = LanguageVocabularies.typoMapFor(locale)
        val mapped = typoMap[lower]
        if (mapped != null && !(lower == "im" && (baseLocale != "en" || activeSentenceBase != "en"))) {
            return finalizeCandidate(CandidateRanker.preserveLeadingCase(word, mapped))
        }

        if (baseLocale == "de" &&
            !LanguageVocabularies.isNeverAutoCapitalizeMidSentence(lower, locale) &&
            word.first().isLowerCase() &&
            (lower in LanguageVocabularies.germanCapitalNouns || LanguageVocabularies.isLikelyGermanNounBySuffix(lower))
        ) {
            return finalizeCandidate(word.replaceFirstChar { it.uppercaseChar() })
        }

        if (baseLocale == "de" &&
            prevLower in LanguageVocabularies.germanGreetingPrecursors &&
            lower in LanguageVocabularies.germanGreetingTimeNouns &&
            word.first().isLowerCase()
        ) {
            return finalizeCandidate(word.replaceFirstChar { it.uppercaseChar() })
        }

        if (baseLocale == "de" &&
            prevLower in LanguageVocabularies.germanNounPrecursors &&
            word.first().isLowerCase() &&
            !LanguageVocabularies.isNeverAutoCapitalizeMidSentence(lower, locale)
        ) {
            val capitalNoun = primaryIndex.lowerToCanonical[lower]?.takeIf { it.firstOrNull()?.isUpperCase() == true }
                ?: if (lower in LanguageVocabularies.germanCapitalNouns) {
                    word.replaceFirstChar { it.uppercaseChar() }
                } else {
                    dictionaryStore?.canonicalMidSentenceCasingFor(lower, locale)
                        ?.takeIf { it.firstOrNull()?.isUpperCase() == true }
                }
            if (capitalNoun != null) {
                return finalizeCandidate(capitalNoun)
            }
        }

        if (CandidateRanker.realWordConfusionPartner(word, activeSentenceBase) != null) {
            if (staticTableMatchesSentence && (prevLower.isNotEmpty() || !nextWord.isNullOrBlank())) {
                val realWordFix = CandidateRanker.resolveRealWordConfusion(
                    word = word,
                    locale = activeSentenceBase,
                    staticNgramTable = staticNgramTable,
                    previousWord = prevLower.takeIf { it.isNotEmpty() },
                    nextWord = nextWord
                )
                if (realWordFix != null) {
                    return finalizeCandidate(CandidateRanker.preserveLeadingCase(word, realWordFix))
                }
            }
            // Real-word confusion tokens (e.g. DE "seid"/"seit", EN "its"/"it's") must never
            // be force-corrected by edit-distance fallback when context is absent or ambiguous.
            return if (LanguageVocabularies.isSwissGerman(locale) && word.contains('ß')) {
                finalizeCandidate(word)
            } else {
                null
            }
        }

        if (primaryExactValid) {
            return if (LanguageVocabularies.isSwissGerman(locale) && word.contains('ß')) {
                finalizeCandidate(word)
            } else {
                null
            }
        }

        for (sec in secondaryLocales) {
            if (KeyboardLocales.baseLang(sec) == baseLocale) continue
            val secMapped = LanguageVocabularies.typoMapFor(sec)[lower]
            if (secMapped != null && !(hasGermanLocale && lower == "im")) {
                return finalizeCandidate(CandidateRanker.preserveLeadingCase(word, secMapped))
            }
        }

        if (baseLocale == "de" && lower.length >= 4 &&
            (lower.contains("ae") || lower.contains("oe") || lower.contains("ue"))
        ) {
            val foldedMatch = primaryIndex.foldedPrefix2[lower.substring(0, 2)]
                ?.firstOrNull { LanguageVocabularies.foldDiacritics(it, isGerman = true) == lower }
                ?: offlinePack?.foldedPrefixMatches(lower, limit = 4)
                    ?.firstOrNull { LanguageVocabularies.foldDiacritics(it, isGerman = true) == lower }
            if (foldedMatch != null && !foldedMatch.equals(word, ignoreCase = true)) {
                return finalizeCandidate(CandidateRanker.adjustCandidateCase(word, foldedMatch, locale, atSentenceStart, dictionaryStore))
            }
        }

        if (baseLocale in LATIN_FOLD_RESTORE_LOCALES && lower.length >= 4 &&
            !LanguageVocabularies.hasSpecialDiacritic(lower)
        ) {
            val stockMatches = primaryIndex.foldedExact[lower]
            val foldedMatch = when {
                stockMatches != null -> stockMatches.singleOrNull()
                offlinePack != null -> offlinePack.foldedPrefixMatches(lower, limit = 4)
                    .filter { LanguageVocabularies.foldDiacritics(it, isGerman = false) == lower }
                    .singleOrNull()
                else -> null
            }
            if (foldedMatch != null && !foldedMatch.equals(word, ignoreCase = true)) {
                return finalizeCandidate(CandidateRanker.adjustCandidateCase(word, foldedMatch, locale, atSentenceStart, dictionaryStore))
            }
        }

        if (lower.length in 5..20) {
            val split = findWordSplitCorrection(lower, locale, primaryIndex, offlinePack, dictionaryStore)
            if (split != null) {
                return finalizeCandidate(CandidateRanker.preserveLeadingCase(word, split))
            }
        }

        val contextNext = HashSet<String>(12)
        if (prevLower.isNotEmpty()) {
            dictionaryStore?.predictNextWords(
                previousWord = prevLower,
                limit = 8,
                previousTwoWord = prev2Lower.takeIf { it.isNotEmpty() },
                appPackage = appPackage,
                locale = activeSentenceBase
            )?.forEach { contextNext += it.lowercase() }
            LanguageVocabularies.commonNextWords(activeSentenceBase, prevLower, prev2Lower)
                .forEach { contextNext += it.lowercase() }
        }

        val coordTable = if (liveKeyCenters.size >= 10) {
            CandidateRanker.buildLiveKeyCoordTable(liveKeyCenters)
        } else {
            CandidateRanker.keyGridCoordTable(locale)
        }

        if (word.length >= 4 && dictionaryStore != null) {
            var bestLearned: String? = null
            var bestDist = 99.0
            var secondDist = 99.0
            val candidates = dictionaryStore.symSpellCandidates(lower, limit = 32)
            for (cand in candidates) {
                if (abs(cand.length - word.length) > 1) continue
                // Never let a 1-time unconfirmed typo become an autocorrect target via recency boost.
                if (!dictionaryStore.isKnownWord(cand)) continue
                val rawDist = CandidateRanker.weightedKeyboardDistance(
                    lower,
                    cand.lowercase(),
                    locale,
                    maxDistance = 0.85,
                    liveKeyCenters = liveKeyCenters,
                    precomputedCoordTable = coordTable
                )
                if (rawDist <= 0.0) continue
                val ctxDiscount = if (cand.lowercase() in contextNext) 0.18 else 0.0
                val score = (rawDist - ctxDiscount).coerceAtLeast(0.01)
                if (score <= 0.85) {
                    if (score < bestDist) {
                        secondDist = bestDist
                        bestDist = score
                        bestLearned = cand
                    } else if (score < secondDist) {
                        secondDist = score
                    }
                }
            }
            if (bestLearned != null &&
                (secondDist - bestDist) >= 0.12 &&
                !bestLearned.equals(word, ignoreCase = true)
            ) {
                return finalizeCandidate(CandidateRanker.adjustCandidateCase(word, bestLearned, locale, atSentenceStart, dictionaryStore))
            }
        }

        if (word.length >= 3) {
            var bestWord: String? = null
            var bestScore = 99.0
            var secondScore = 99.0
            val maxAllowed = when {
                word.length == 3 -> 0.50
                word.length == 4 -> 0.68
                else -> 0.78
            }
            val minMargin = if (word.length >= 5) 0.12 else 0.18
            val candidates = LinkedHashSet<String>(96).apply {
                addAll(primaryIndex.symSpellCandidates(lower))
                dictionaryStore?.symSpellCandidates(lower, limit = 24)
                    ?.filter { dictionaryStore.isKnownWord(it) }
                    ?.let { addAll(it) }
                offlinePack?.symSpellCandidates(lower, limit = 32)?.let { addAll(it) }
                for (sec in secondaryLocales) {
                    val secBase = KeyboardLocales.baseLang(sec)
                    if (secBase == baseLocale) continue
                    (secondaryOfflinePacks[secBase] ?: secondaryOfflinePacks[sec])
                        ?.symSpellCandidates(lower, limit = 16)
                        ?.let { addAll(it) }
                }
                val collapsed = collapseRepeatedLetters(lower)
                if (collapsed != lower) {
                    primaryIndex.lowerToCanonical[collapsed]?.let { add(it) }
                    if (offlinePack?.contains(collapsed) == true) add(collapsed)
                }
                // O(1)-hash neighbor lookup (Issue #300): 1-edit and
                // 2-deletion neighbors via hash lookups instead of a
                // linear scan over every vocabulary word.
                if (word.length <= 6) {
                    addAll(primaryIndexNeighborCandidates(lower, primaryIndex))
                }
            }
            val maxRawDist = if (word.length >= 4) 1.05 else 0.95
            for (cand in candidates) {
                if (abs(cand.length - word.length) > 1) continue
                val cl = cand.lowercase()
                if (dictionaryStore?.isBlockedWord(cl) == true) continue
                if (blockOffensiveWords && LanguageVocabularies.isOffensiveWord(cl)) continue
                val inContext = cl in contextNext
                val stockRank = primaryIndex.frequencyRank[cl]
                val rawDist = CandidateRanker.weightedKeyboardDistance(
                    lower,
                    cl,
                    locale,
                    maxDistance = maxRawDist,
                    liveKeyCenters = liveKeyCenters,
                    precomputedCoordTable = coordTable
                )
                if (rawDist <= 0.0 || rawDist > maxRawDist) continue
                val personalScore = dictionaryStore?.wordScore(cand) ?: 0
                val highConfidenceShortWord = word.length == 3 && rawDist <= 0.65 && (
                    (stockRank != null && stockRank < 120) || personalScore >= 25
                )
                if (word.length == 3 && !inContext && !highConfidenceShortWord) continue
                val packFreq = offlinePack?.wordFreq?.get(cl) ?: 0
                val freqBonus = when {
                    (stockRank != null && stockRank < 450) || packFreq >= 500 || personalScore >= 30 -> 0.28
                    (stockRank != null && stockRank < 1_500) || packFreq >= 100 || personalScore >= 15 -> 0.16
                    else -> 0.0
                }
                val bigramBonus = if (staticTableMatchesSentence) {
                    CandidateRanker.bigramContextBonus(prevLower, cl, staticNgramTable)
                } else {
                    0.0
                }
                val ctxBonus = if (inContext) 0.22 + (bigramBonus * 0.5) else bigramBonus
                val effectiveScore = (rawDist - ctxBonus - freqBonus).coerceAtLeast(0.01)
                if (effectiveScore < bestScore) {
                    secondScore = bestScore
                    bestScore = effectiveScore
                    bestWord = cand
                } else if (effectiveScore < secondScore) {
                    secondScore = effectiveScore
                }
            }
            if (bestWord != null && bestScore <= maxAllowed && (secondScore - bestScore) >= minMargin) {
                return finalizeCandidate(CandidateRanker.adjustCandidateCase(word, bestWord, locale, atSentenceStart, dictionaryStore))
            }
        }

        return null
    }

    fun detectGrammarHint(
        textBeforeCursor: String,
        locale: String,
        staticNgramTable: StaticNgramTable? = null
    ): GrammarHint? {
        if (textBeforeCursor.length < 3) return null
        val base = KeyboardLocales.baseLang(locale)
        val window = if (textBeforeCursor.length > 64) textBeforeCursor.substring(textBeforeCursor.length - 64) else textBeforeCursor

        val dupMatch = dupWordRegex.find(window)
        if (dupMatch != null) {
            val word = dupMatch.groupValues[1]
            return GrammarHint(
                description = if (base == "de") "Doppeltes Wort entfernen" else "Remove duplicate word",
                replaceCharCount = dupMatch.value.length,
                replacement = word
            )
        }

        val capMatch = missingSentenceCapRegex.find(window)
        if (capMatch != null) {
            val sep = capMatch.groupValues[1]
            val word = capMatch.groupValues[2]
            if (word.length >= 2 && CandidateRanker.isAtSentenceStart(window, word)) {
                val fixed = word.replaceFirstChar { it.uppercaseChar() }
                return GrammarHint(
                    description = if (base == "de") "Satzanfang groß" else "Capitalize sentence start",
                    replaceCharCount = capMatch.value.length,
                    replacement = "$sep$fixed"
                )
            }
        }

        val spacePunctMatch = spaceBeforePunctRegex.find(window)
        if (spacePunctMatch != null) {
            val word = spacePunctMatch.groupValues[1]
            val punct = spacePunctMatch.groupValues[2]
            return GrammarHint(
                description = if (base == "de") "Leerzeichen vor Satzzeichen" else "Fix spacing",
                replaceCharCount = spacePunctMatch.value.length,
                replacement = "$word$punct"
            )
        }

        val commaSpaceMatch = missingSpaceAfterCommaRegex.find(window)
        if (commaSpaceMatch != null) {
            val left = commaSpaceMatch.groupValues[1]
            val right = commaSpaceMatch.groupValues[2]
            return GrammarHint(
                description = if (base == "de") "Leerzeichen nach Komma" else "Add space after comma",
                replaceCharCount = commaSpaceMatch.value.length,
                replacement = "$left, $right"
            )
        }

        if (base == "de") {
            val dassPronoun = germanDassPronounRegex.find(window)
            if (dassPronoun != null) {
                return GrammarHint(
                    description = "„dass“ statt „das“",
                    replaceCharCount = dassPronoun.value.length,
                    replacement = "${dassPronoun.groupValues[1]}dass${dassPronoun.groupValues[2]}"
                )
            }
            val verbDas = germanVerbDasRegex.find(window)
            if (verbDas != null) {
                return GrammarHint(
                    description = "„, dass“",
                    replaceCharCount = verbDas.value.length,
                    replacement = "${verbDas.groupValues[1]}, dass"
                )
            }
        }

        if (base == "en") {
            val artMatch = englishArticleRegex.find(window)
            if (artMatch != null) {
                val art = artMatch.groupValues[1]
                val nextW = artMatch.groupValues[2]
                val nextLower = nextW.lowercase()
                val needsAn = (nextLower[0] in "aeiou" && nextLower !in ENGLISH_A_EXCEPTIONS) ||
                    nextLower in ENGLISH_AN_EXCEPTIONS
                val artLower = art.lowercase()
                if (artLower == "a" && needsAn) {
                    val fixedArt = if (art[0].isUpperCase()) "An" else "an"
                    return GrammarHint(
                        description = "Use 'an'",
                        replaceCharCount = artMatch.value.length,
                        replacement = "$fixedArt $nextW"
                    )
                } else if (artLower == "an" && !needsAn) {
                    val fixedArt = if (art[0].isUpperCase()) "A" else "a"
                    return GrammarHint(
                        description = "Use 'a'",
                        replaceCharCount = artMatch.value.length,
                        replacement = "$fixedArt $nextW"
                    )
                }
            }
        }

        if (staticNgramTable != null &&
            !staticNgramTable.isEmpty &&
            KeyboardLocales.baseLang(staticNgramTable.langCode) == base
        ) {
            detectRealWordBigramHint(window, base, staticNgramTable)?.let { return it }
        }

        return null
    }

    private fun detectRealWordBigramHint(
        window: String,
        base: String,
        staticNgramTable: StaticNgramTable
    ): GrammarHint? {
        fun buildHint(group: MatchGroup, replacementWord: String): GrammarHint {
            val cased = CandidateRanker.preserveLeadingCase(group.value, replacementWord)
            val suffix = window.substring(group.range.last + 1)
            return GrammarHint(
                description = if (base == "de") {
                    "„${cased.lowercase()}“ statt „${group.value.lowercase()}“"
                } else {
                    "Use '$cased'"
                },
                replaceCharCount = window.length - group.range.first,
                replacement = cased + suffix
            )
        }

        val threeMatch = trailingBigramThreeRegex.find(window)
        if (threeMatch != null) {
            val prev = threeMatch.groups[1]
            val middle = threeMatch.groups[2]
            val next = threeMatch.groups[3]
            if (prev != null && middle != null && next != null) {
                val fixed = CandidateRanker.resolveRealWordConfusion(
                    word = middle.value,
                    locale = base,
                    staticNgramTable = staticNgramTable,
                    previousWord = prev.value,
                    nextWord = next.value
                )
                if (fixed != null) {
                    return buildHint(middle, fixed)
                }
            }
        }

        val twoMatch = trailingBigramTwoRegex.find(window)
        if (twoMatch != null) {
            val first = twoMatch.groups[1]
            val second = twoMatch.groups[2]
            if (first != null && second != null) {
                val fixedSecond = CandidateRanker.resolveRealWordConfusion(
                    word = second.value,
                    locale = base,
                    staticNgramTable = staticNgramTable,
                    previousWord = first.value,
                    nextWord = null
                )
                if (fixedSecond != null) {
                    return buildHint(second, fixedSecond)
                }
                val fixedFirst = CandidateRanker.resolveRealWordConfusion(
                    word = first.value,
                    locale = base,
                    staticNgramTable = staticNgramTable,
                    previousWord = null,
                    nextWord = second.value
                )
                if (fixedFirst != null) {
                    return buildHint(first, fixedFirst)
                }
            }
        }

        return null
    }

    fun extractOtpFromClipboard(clipText: String): String? {
        val clean = clipText.trim()
        if (clean.length !in 4..500) return null
        // Require 6..8 digits for unlabeled standalone strings so years ("2026") and
        // 5-digit postal codes ("10115") are not falsely masked/auto-cleared as OTPs.
        if (verificationDigits.matches(clean)) {
            val digits = clean.filter(Char::isDigit)
            if (digits.length >= 6) return digits
        }
        val labels = verificationLabel.findAll(clean).toList()
        if (labels.isEmpty()) return null
        val candidates = verificationDigits.findAll(clean).mapNotNull { digits ->
            val distance = labels.minOf { label ->
                when {
                    digits.range.first > label.range.last -> digits.range.first - label.range.last
                    digits.range.last < label.range.first -> label.range.first - digits.range.last
                    else -> Int.MAX_VALUE
                }
            }
            if (distance <= 32) digits.value.filter(Char::isDigit) to distance else null
        }.sortedBy { it.second }.toList()
        val first = candidates.firstOrNull() ?: return null
        return first.first.takeUnless {
            candidates.getOrNull(1)?.let { other -> other.second == first.second && other.first != first.first } == true
        }
    }
}
