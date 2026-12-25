// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionEngineTest {

    @Test
    fun offlineNextWordsUseThePhraseAndSecondaryLanguage() {
        assertEquals("verstanden", SuggestionEngine.suggestionsFor("Ich habe ", "de").first().text)
        assertEquals("vereinbart", SuggestionEngine.suggestionsFor("Wir haben ", "de").first().text)
        assertEquals("ready", SuggestionEngine.suggestionsFor("I am ", "de", secondaryLocales = listOf("en")).first().text)
        assertTrue(SuggestionEngine.suggestionsFor("Quarzstein ", "de").isEmpty())
        assertEquals("heute" to "", SuggestionEngine.extractPreviousTwoWords("Hallo.\nHeute ".lowercase()))
    }

    @Test
    fun addressSuggestionsAreExclusiveAndDoNotAddSpaces() {
        val suggestions = SuggestionEngine.suggestionsFor("test@gmx.", "de", isEmailField = true)
        assertEquals("gmx.de", suggestions.single().text)
        assertEquals(4, suggestions.single().replaceCharCount)
        assertTrue(!suggestions.single().appendSpace)
        assertTrue(SuggestionEngine.suggestionsFor("hallo", "de", isEmailField = true).isEmpty())
    }

    @Test
    fun suggestsTypoCorrectionAndCapitalizesGermanNouns() {
        assertEquals("nicht", SuggestionEngine.autoCorrectionFor("nciht", "de"))
        assertEquals("Zeit", SuggestionEngine.autoCorrectionFor("zeit", "de"))
        assertEquals("the", SuggestionEngine.autoCorrectionFor("teh", "en"))
    }

    @Test
    fun detectsDuplicateWordsAndEmojiCandidates() {
        val grammar = SuggestionEngine.detectGrammarHint("Hallo der der", "de")
        assertNotNull(grammar)
        assertEquals("der", grammar?.replacement)

        val chips = SuggestionEngine.suggestionsFor("danke", "de", includeEmoji = true)
        assertTrue(chips.any { it.isEmoji && it.text == "🙏" })
    }

    @Test
    fun providesPrefixSuggestions() {
        val chips = SuggestionEngine.suggestionsFor("morg", "de", includeEmoji = false)
        assertTrue(chips.any { it.text.equals("morgen", ignoreCase = true) })
    }

    @Test
    fun supportsMultilingualTypingAndOtpExtraction() {
        // Bilingual typing: typing English "teh" while active layout is German still corrects cleanly
        val corr = SuggestionEngine.autoCorrectionFor("teh", "de", secondaryLocales = listOf("en"))
        assertEquals("the", corr)

        // Valid English word on German keyboard is not mangled
        assertNull(SuggestionEngine.autoCorrectionFor("tomorrow", "de", secondaryLocales = listOf("en")))

        // 2FA OTP code extraction
        assertEquals("482910", SuggestionEngine.extractOtpFromClipboard("Dein Bestätigungscode lautet 482910."))
        assertNull(SuggestionEngine.extractOtpFromClipboard("Heute ist der 2026 Tag."))
    }

    @Test
    fun supportsEmailDomainChips() {
        val chips = SuggestionEngine.suggestionsFor("max@gm", "de", isEmailField = true)
        assertTrue(chips.any { it.text == "gmail.com" })
    }

    @Test
    fun recognisesCopiedCodesWithoutPickingUnrelatedNumbers() {
        assertEquals("482910", SuggestionEngine.extractOtpFromClipboard("Bestätigungscode: 482-910"))
        assertEquals("763241", SuggestionEngine.extractOtpFromClipboard("Order 2026. Your verification code is 763241."))
        assertEquals("987654", SuggestionEngine.extractOtpFromClipboard("987 654 is your sign-in code"))
        assertNull(SuggestionEngine.extractOtpFromClipboard("Source code for issue 123456"))
        assertNull(SuggestionEngine.extractOtpFromClipboard("Your verification code is https://example.com/123456"))
    }

    @Test
    fun continuesWithContextAfterRepeatedSuggestionTaps() {
        val afterIch = SuggestionEngine.suggestionsFor("Ich ", "de")
        assertEquals("bin", afterIch.first().text)
        assertTrue(afterIch.all { it.isNextWord && it.replaceCharCount == 0 })
        val afterBin = SuggestionEngine.suggestionsFor("Ich bin ", "de")
        assertEquals("gleich", afterBin.first().text)
        assertTrue(SuggestionEngine.suggestionsFor("Ich bin gleich ", "de").any { it.text == "da" })
    }

    @Test
    fun keepsNextWordsOutOfAddressesAndPartialWordCompletions() {
        assertTrue(SuggestionEngine.suggestionsFor("mail ", "en", isEmailField = true).none { it.isNextWord })
        assertTrue(SuggestionEngine.suggestionsFor("https://example.com ", "en", isUrlField = true).none { it.isNextWord })
        assertTrue(SuggestionEngine.suggestionsFor("Ich bi", "de").none { it.isNextWord })
        assertTrue(SuggestionEngine.suggestionsFor("Ich bin. ", "de").none { it.text == "gleich" })
    }

    @Test
    fun keyboardProximityRanksAdjacentKeyTyposHigherThanDistantTypos() {
        val adjDist = SuggestionEngine.weightedKeyboardDistance("hsllo", "hallo", "de")
        val farDist = SuggestionEngine.weightedKeyboardDistance("hpllo", "hallo", "de")
        assertTrue("Expected adjacent s<->a distance ($adjDist) < distant p<->a ($farDist)", adjDist < farDist)

        val chips = SuggestionEngine.suggestionsFor("hsllo", "de", includeEmoji = false)
        assertTrue(chips.any { it.text.equals("hallo", ignoreCase = true) })
    }

    @Test
    fun matchesGermanUmlautWordsFromAsciiTyping() {
        val uberChips = SuggestionEngine.suggestionsFor("uber", "de", includeEmoji = false)
        assertTrue(uberChips.any { it.text == "über" })

        val fuerChips = SuggestionEngine.suggestionsFor("fuer", "de", includeEmoji = false)
        assertTrue(fuerChips.any { it.text == "für" })
    }

    @Test
    fun doesNotMangleValidGermanWordsLikeSchonOrKonnte() {
        assertNull(SuggestionEngine.autoCorrectionFor("schon", "de"))
        assertNull(SuggestionEngine.autoCorrectionFor("konnte", "de"))
        assertEquals("schön", SuggestionEngine.autoCorrectionFor("schoen", "de"))
        assertEquals("wäre", SuggestionEngine.autoCorrectionFor("waere", "de"))
        assertEquals("hätte", SuggestionEngine.autoCorrectionFor("haette", "de"))
    }

    @Test
    fun autoCapitalizesStandaloneEnglishIAndContractions() {
        assertEquals("I", SuggestionEngine.autoCorrectionFor("i", "en"))
        assertNull(SuggestionEngine.autoCorrectionFor("i", "de"))
        assertEquals("doesn't", SuggestionEngine.autoCorrectionFor("doesnt", "en"))
        assertEquals("that's", SuggestionEngine.autoCorrectionFor("thats", "en"))
    }

    @Test
    fun highConfidenceFuzzyAutocorrectFixesClearTranspositions() {
        assertEquals("heute", SuggestionEngine.autoCorrectionFor("huete", "de"))
        assertEquals("hallo", SuggestionEngine.autoCorrectionFor("hsllo", "de"))
    }

    @Test
    fun earlyAbortDistanceMatchesFullDistanceForCloseWords() {
        val full = SuggestionEngine.weightedKeyboardDistance("hsllo", "hallo", "de")
        val pruned = SuggestionEngine.weightedKeyboardDistance("hsllo", "hallo", "de", maxDistance = 2.15)
        assertEquals(full, pruned, 0.0001)

        val far = SuggestionEngine.weightedKeyboardDistance("zzzzzz", "hallo", "de", maxDistance = 1.5)
        assertTrue("Expected early-abort far distance >= 99.0, got $far", far >= 99.0)
    }

    @Test
    fun contextAwareAutocorrectDisambiguatesShortWordsAndBilingualEnglishI() {
        // 3-letter typo disambiguated by German sentence context "Ich bkn" -> "bin"
        assertEquals(
            "bin",
            SuggestionEngine.autoCorrectionFor("bkn", "de", previousWord = "Ich")
        )
        // Bilingual English sentence on German keyboard auto-capitalizes standalone "i"
        assertEquals(
            "I",
            SuggestionEngine.autoCorrectionFor(
                word = "i",
                locale = "de",
                secondaryLocales = listOf("en"),
                previousWord = "think"
            )
        )
        // German article triggers capitalization of known German nouns in vocab
        assertEquals(
            "Weg",
            SuggestionEngine.autoCorrectionFor("weg", "de", previousWord = "der")
        )
    }

    @Test
    fun urlFieldOffersContextualTldAndSlashChipsOnlyForExplicitUrls() {
        // Normal browser search bar queries must NOT spam https://, www., .de, or .com!
        val initial = SuggestionEngine.suggestionsFor("", "de", isUrlField = true)
        assertTrue("Initial omnibox must not spam https:// or www.: $initial", initial.none { it.text in setOf("https://", "www.", ".de", ".com") })

        val normalSearchWord = SuggestionEngine.suggestionsFor("wett", "de", isUrlField = true)
        assertTrue("Normal search word must not spam .de/.com: $normalSearchWord", normalSearchWord.none { it.text in setOf(".de", ".com", "www.", "https://") })
        assertTrue("Normal search word should still get regular completions: $normalSearchWord", normalSearchWord.any { it.text.equals("Wetter", ignoreCase = true) })

        val multiWordSearch = SuggestionEngine.suggestionsFor("bestes wetter mor", "de", isUrlField = true)
        assertTrue("Multi-word browser search must not suggest TLDs: $multiWordSearch", multiWordSearch.none { it.text in setOf(".de", ".com", ".org", "www.") })
        assertTrue("Multi-word browser search should suggest normal words: $multiWordSearch", multiWordSearch.any { it.text.equals("morgen", ignoreCase = true) })

        // Explicit URL input (dot, www., or ://) DOES offer contextual TLD and '/' chips
        val hostWithDot = SuggestionEngine.suggestionsFor("tapwing.", "de", isUrlField = true)
        assertTrue("Expected 'de' TLD completion after dot in $hostWithDot", hostWithDot.any { it.text == "de" && !it.appendSpace })
        assertTrue("Expected 'com' TLD completion after dot in $hostWithDot", hostWithDot.any { it.text == "com" && !it.appendSpace })

        val partialTld = SuggestionEngine.suggestionsFor("tapwing.d", "de", isUrlField = true)
        assertEquals(".de", partialTld.single().text)
        assertEquals(2, partialTld.single().replaceCharCount)

        val fullHost = SuggestionEngine.suggestionsFor("tapwing.de", "de", isUrlField = true)
        assertEquals("/", fullHost.single().text)

        val explicitScheme = SuggestionEngine.suggestionsFor("https://tapwing", "de", isUrlField = true)
        assertTrue("Expected .de TLD for https:// host in $explicitScheme", explicitScheme.any { it.text == ".de" && !it.appendSpace })
    }

    @Test
    fun singleOmissionAndInsertionAutocorrectWorksWithFrequencyDominance() {
        val morge = SuggestionEngine.autoCorrectionFor("morge", "de", atSentenceStart = false)
        assertEquals("morgen", morge)

        val becaus = SuggestionEngine.autoCorrectionFor("becaus", "en", atSentenceStart = false)
        assertEquals("because", becaus)

        val hallop = SuggestionEngine.autoCorrectionFor("hallop", "de", atSentenceStart = false)
        assertEquals("hallo", hallop)
    }

    @Test
    fun germanSuffixExceptionsBilingualProtectionAndGuardsWork() {
        // "klein" and "allein" must stay lowercase mid-sentence
        assertEquals(null, SuggestionEngine.autoCorrectionFor("klein", "de", atSentenceStart = false))
        assertEquals(null, SuggestionEngine.autoCorrectionFor("allein", "de", atSentenceStart = false))

        // Valid English words remain untouched in DE+EN bilingual mode
        assertEquals(null, SuggestionEngine.autoCorrectionFor("function", "de", secondaryLocales = listOf("en")))
        assertEquals(null, SuggestionEngine.autoCorrectionFor("comment", "de", secondaryLocales = listOf("en")))
        assertEquals(null, SuggestionEngine.autoCorrectionFor("im", "de", secondaryLocales = listOf("en")))

        // Code identifiers, ALL-CAPS, and camelCase/brand names must never be corrupted
        assertEquals(null, SuggestionEngine.autoCorrectionFor("user_id", "en"))
        assertEquals(null, SuggestionEngine.autoCorrectionFor("IM", "en"))
        assertEquals(null, SuggestionEngine.autoCorrectionFor("iPhone", "en"))

        // Safe German umlaut & E-Mail restoration
        assertEquals("E-Mail", SuggestionEngine.autoCorrectionFor("e-mail", "de"))
        assertEquals("München", SuggestionEngine.autoCorrectionFor("muenchen", "de"))
        assertEquals("Frühstück", SuggestionEngine.autoCorrectionFor("fruehstueck", "de"))
    }

    @Test
    fun swissGermanNeverCorrectsToEszettAndConvertsSuggestionsToSs() {
        val strasse = SuggestionEngine.autoCorrectionFor("strasse", "de_CH")
        assertEquals("Strasse", strasse)
        assertEquals(null, SuggestionEngine.autoCorrectionFor("Strasse", "de_CH"))

        val groesser = SuggestionEngine.autoCorrectionFor("groesser", "de_CH")
        assertEquals("grösser", groesser)

        val gruesse = SuggestionEngine.autoCorrectionFor("gruesse", "de_CH")
        assertEquals("Grüsse", gruesse)

        val chips = SuggestionEngine.suggestionsFor("stra", "de_CH")
        assertTrue("de_CH suggestions must never contain ß: $chips", chips.none { it.text.contains('ß') })
    }

    @Test
    fun offensiveWordsAreSuppressedFromSuggestionsWhenBlocked() {
        val pack = com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager.parseFrequencyWordList(
            "en",
            sequenceOf("fucking 9000", "funny 8000", "n't 5000", "--- 4000")
        )
        assertTrue("Junk tokens must be filtered out", !pack.contains("n't") && !pack.contains("---"))

        val blocked = SuggestionEngine.suggestionsFor("fuc", "en", offlinePack = pack, blockOffensiveWords = true)
        assertTrue("Profanity must be suppressed when blockOffensiveWords=true: $blocked", blocked.none { it.text.equals("fucking", ignoreCase = true) })
    }

    @Test
    fun sentenceStartDetectionRequiresWhitespaceAndSkipsAbbreviations() {
        assertTrue(SuggestionEngine.isAtSentenceStart(""))
        assertTrue(SuggestionEngine.isAtSentenceStart("Hallo. "))
        assertTrue(SuggestionEngine.isAtSentenceStart("Wirklich?! "))
        assertTrue(SuggestionEngine.isAtSentenceStart("Zeile 1\n"))
        assertEquals(false, SuggestionEngine.isAtSentenceStart("foo."))
        assertEquals(false, SuggestionEngine.isAtSentenceStart("v2.0"))
        assertEquals(false, SuggestionEngine.isAtSentenceStart("Dr. "))
        assertEquals(false, SuggestionEngine.isAtSentenceStart("z.B. "))
        assertEquals(false, SuggestionEngine.isAtSentenceStart("e.g. "))
    }

    @Test
    fun canonicalCasingFromOfflinePackHandlesGermanNounsAndFoldedPrefixes() {
        val dePack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf(
                "Fenster\t13233",
                "Schlüssel\t17425",
                "hallo\t128561",
                "ich\t5890279"
            )
        )

        val fensterChips = SuggestionEngine.suggestionsFor("ich putze das fenster", "de", offlinePack = dePack)
        assertTrue("Expected Fenster chip in $fensterChips", fensterChips.any { it.text == "Fenster" })
        assertEquals("Fenster", SuggestionEngine.autoCorrectionFor("fenster", "de", offlinePack = dePack))
        assertEquals("Fenster", SuggestionEngine.autoCorrectionFor("fensetr", "de", offlinePack = dePack))

        val schlueChips = SuggestionEngine.suggestionsFor("wo ist der schlue", "de", offlinePack = dePack)
        assertTrue("Expected Schlüssel completion for schlue in $schlueChips", schlueChips.any { it.text == "Schlüssel" })
        assertEquals("Schlüssel", SuggestionEngine.autoCorrectionFor("schluessel", "de", offlinePack = dePack))
    }

    @Test
    fun canonicalCasingFromOfflinePackPreservesEnglishProperNounsAndRespectsLowercaseInput() {
        val enPack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "en",
            lines = sequenceOf(
                "Monday\t20923",
                "London\t42880",
                "I'm\t2228863",
                "table\t67702",
                "hello\t405534"
            )
        )

        val mondayChips = SuggestionEngine.suggestionsFor("see you on mond", "en", offlinePack = enPack)
        assertTrue("Expected Monday chip in $mondayChips", mondayChips.any { it.text == "Monday" })
        assertEquals("Monday", SuggestionEngine.autoCorrectionFor("monday", "en", offlinePack = enPack))
        assertEquals("London", SuggestionEngine.autoCorrectionFor("london", "en", offlinePack = enPack))
        assertEquals("I'm", SuggestionEngine.autoCorrectionFor("i'm", "en", offlinePack = enPack))
        assertNull(SuggestionEngine.autoCorrectionFor("table", "en", offlinePack = enPack))
        assertNull(SuggestionEngine.autoCorrectionFor("hello", "en", offlinePack = enPack))

        // User-known lowercase word is never forcefully overwritten
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.addCustomWord("fenster", weight = 50)
        val dePack = OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf("Fenster\t13233", "ich\t5890279")
        )
        assertNull(SuggestionEngine.autoCorrectionFor("fenster", "de", dictionaryStore = store, offlinePack = dePack))
        val userLowerChips = SuggestionEngine.suggestionsFor("fenster", "de", dictionaryStore = store, offlinePack = dePack)
        assertTrue("User-known lowercase token must not get forced capitalization chip: $userLowerChips", userLowerChips.none { it.text == "Fenster" })

        // Never corrupt ALL-CAPS or words from packs without lowerToCanonical
        assertNull(SuggestionEngine.autoCorrectionFor("FENSTER", "de", offlinePack = dePack))
        val legacyPack = LoadedDictionaryPack(
            langCode = "de",
            wordFreq = mapOf("fenster" to 13233),
            wordsByPrefix2 = mapOf("fe" to listOf("fenster" to 13233)),
            topSwipePool = listOf("fenster")
        )
        assertNull(SuggestionEngine.autoCorrectionFor("fenster", "de", offlinePack = legacyPack))

        // Swipe candidates from case-preserving packs keep canonical case
        val keyCenters = listOf(
            KeyCenter('f', 30f, 10f), KeyCenter('e', 20f, 0f), KeyCenter('n', 50f, 20f),
            KeyCenter('s', 10f, 10f), KeyCenter('t', 40f, 0f), KeyCenter('r', 30f, 0f)
        )
        val swipePoints = listOf(
            SwipePoint(30f, 10f, 0L), SwipePoint(20f, 0f, 40L), SwipePoint(50f, 20f, 80L),
            SwipePoint(10f, 10f, 120L), SwipePoint(40f, 0f, 160L), SwipePoint(20f, 0f, 200L),
            SwipePoint(30f, 0f, 240L)
        )
        val swiped = SwipeGestureDecoder.decodeSwipe(
            points = swipePoints,
            keyCenters = keyCenters,
            locale = "de",
            atSentenceStart = false,
            offlinePack = dePack
        )
        assertTrue("Expected canonical Fenster in swipe candidates: $swiped", swiped.contains("Fenster"))
    }

    @Test
    fun staticBigramsProvideDayOneNextWordsAndWinWhenPersonalCountBelowTwo() {
        val staticTable = StaticNgramStore.parseLines(
            langCode = "de",
            lines = sequenceOf(
                "guten\ttag\t80",
                "guten\tmorgen\t68",
                "guten\tabend\t34"
            )
        )

        // Day-1 / private mode (dictionaryStore = null): read-only static bigrams drive next-word ranking
        val dayOne = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "guten ",
            locale = "de",
            dictionaryStore = null,
            staticNgramTable = staticTable
        )
        assertEquals(listOf("tag", "morgen", "abend"), dayOne.map { it.text })
        assertTrue(dayOne.all { it.isNextWord })

        // Personal count = 1 (even for a word already in static table with lower score, or a standard word):
        // static bigram ranking MUST still win.
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.recordTypedWord(
            word = "abend",
            previousWord = "guten",
            learningEnabled = true,
            incognito = false,
            locale = "de"
        )
        val afterOne = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "guten ",
            locale = "de",
            dictionaryStore = store,
            staticNgramTable = staticTable
        )
        assertEquals(
            "With personal count < 2, highest static bigram must still win: $afterOne",
            listOf("tag", "morgen", "abend"),
            afterOne.map { it.text }
        )

        // Personal count = 2: personal history deterministically takes priority over static bigrams
        store.recordTypedWord(
            word = "abend",
            previousWord = "guten",
            learningEnabled = true,
            incognito = false,
            locale = "de"
        )
        val afterTwo = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "guten ",
            locale = "de",
            dictionaryStore = store,
            staticNgramTable = staticTable
        )
        assertEquals(
            "With personal count >= 2, personal history must win deterministically: $afterTwo",
            listOf("abend", "tag", "morgen"),
            afterTwo.map { it.text }
        )
    }

    @Test
    fun staticBigramProviderSupportsBilingualFallbackPrivacyAndSwissOrthography() {
        val deTable = StaticNgramStore.parseLines(
            langCode = "de",
            lines = sequenceOf(
                "große\tstraße\t255",
                "guten\tmorgen\t180"
            )
        )
        val enTable = StaticNgramStore.parseLines(
            langCode = "en",
            lines = sequenceOf(
                "thank\tyou\t240",
                "thank\tgod\t90"
            )
        )
        val provider: (String) -> StaticNgramTable? = { lang ->
            when (lang.substringBefore('_').lowercase()) {
                "de" -> deTable
                "en" -> enTable
                else -> null
            }
        }

        // Bilingual EN sentence on DE primary keyboard resolves EN static table via provider
        val enNext = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "thank ",
            locale = "de",
            secondaryLocales = listOf("en"),
            dictionaryStore = null,
            staticNgramProvider = provider
        )
        assertEquals("you", enNext.first().text)

        // Swiss German orthography normalizes eszett from static bigram tables
        val chNext = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "große ",
            locale = "de_CH",
            dictionaryStore = null,
            staticNgramProvider = provider
        )
        assertEquals("strasse", chNext.first().text)

        // Blocked user words are suppressed from static next-word suggestions
        val store = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        store.removeLearnedWord("you")
        val filteredEn = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "thank ",
            locale = "en",
            dictionaryStore = store,
            staticNgramProvider = provider
        )
        assertTrue("Blocked word must not appear in next-word chips: $filteredEn", filteredEn.none { it.text.equals("you", ignoreCase = true) })
        assertEquals("god", filteredEn.first().text)

        // Incognito recording does not override static Day-1 ranking
        val incognitoStore = AdaptiveDictionaryStore(storageFile = null, synchronousPersistence = true)
        repeat(3) {
            incognitoStore.recordTypedWord(
                word = "god",
                previousWord = "thank",
                learningEnabled = true,
                incognito = true,
                locale = "en"
            )
        }
        val afterIncognito = SuggestionEngine.suggestionsFor(
            textBeforeCursor = "thank ",
            locale = "en",
            dictionaryStore = incognitoStore,
            staticNgramProvider = provider
        )
        assertEquals("you", afterIncognito.first().text)
    }

    @Test
    fun candidateRankerBlendsPersonalCountsDeterministicallyWithStaticBigrams() {
        val staticBigrams = listOf(
            BigramScore("alpha", score = 200),
            BigramScore("beta", score = 199),
            BigramScore("gamma", score = 1)
        )

        // Count = 1 (even with huge learned score and minimum static score 1) stays behind static bigrams
        val tentative = CandidateRanker.blendNextWordCandidates(
            learnedScored = listOf("custom" to 0.99, "beta" to 0.99),
            contextual = listOf("fallback"),
            staticBigrams = staticBigrams,
            personalCounts = mapOf("custom" to 1, "beta" to 1)
        )
        assertEquals(
            "Static bigrams (including score=1) must beat count < 2 and distinct scores must never invert",
            listOf("alpha", "beta", "gamma", "fallback", "custom"),
            tentative
        )

        // Count = 2 deterministically wins over static bigram with score 255
        val confirmed = CandidateRanker.blendNextWordCandidates(
            learnedScored = listOf("custom" to 0.10),
            contextual = listOf("fallback"),
            staticBigrams = listOf(BigramScore("staticmax", score = 255)),
            personalCounts = mapOf("custom" to 2)
        )
        assertEquals(listOf("custom", "staticmax", "fallback"), confirmed)

        // Equal static scores use tentative personal observation as tie-breaker
        val tieBroken = CandidateRanker.blendNextWordCandidates(
            learnedScored = listOf("second" to 0.5),
            contextual = emptyList(),
            staticBigrams = listOf(BigramScore("first", score = 150), BigramScore("second", score = 150)),
            personalCounts = mapOf("second" to 1)
        )
        assertEquals(listOf("second", "first"), tieBroken)

        // Legacy 2-argument call remains backwards-compatible
        val legacy = CandidateRanker.blendNextWordCandidates(
            learnedScored = listOf("personal" to 0.2),
            contextual = listOf("ctx1", "ctx2")
        )
        assertEquals(listOf("personal", "ctx1", "ctx2"), legacy)
    }
}
