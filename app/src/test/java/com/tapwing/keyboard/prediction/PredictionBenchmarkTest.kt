// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.prediction

import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.CandidateRanker
import com.tapwing.keyboard.dictionary.SuggestionEngine
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Self-authored German & English prediction, next-word, autocorrect, personalization,
 * and keystroke-latency benchmark suite (GPL-3.0-or-later, zero private user data).
 */
class PredictionBenchmarkTest {

    data class BenchmarkMetrics(
        val completionTop1: Double,
        val completionTop3: Double,
        val nextWordTop1: Double,
        val nextWordTop3: Double,
        val autocorrectTruePositive: Double,
        val autocorrectFalsePositive: Double,
        val typoPollutionRate: Double,
        val avgLatencyMs: Double,
        val p95LatencyMs: Double
    )

    internal fun runSuite(): BenchmarkMetrics {
        val store = AdaptiveDictionaryStore(storageFile = null)
        // Simulate realistic user training history in two distinct apps
        repeat(4) {
            store.recordTypedWord("Guten", null, true, false, wasSentenceStart = true, locale = "de", appPackage = "com.whatsapp")
            store.recordTypedWord("Morgen", "Guten", true, false, wasSentenceStart = false, locale = "de", appPackage = "com.whatsapp")
            store.recordTypedWord("wie", "Morgen", true, false, previousTwoWord = "Guten", locale = "de", appPackage = "com.whatsapp")
            store.recordTypedWord("geht", "wie", true, false, previousTwoWord = "Morgen", locale = "de", appPackage = "com.whatsapp")
            store.recordTypedWord("es", "geht", true, false, previousTwoWord = "wie", locale = "de", appPackage = "com.whatsapp")

            store.recordTypedWord("Hallo", null, true, false, wasSentenceStart = true, locale = "de", appPackage = "com.google.android.gm")
            store.recordTypedWord("Team", "Hallo", true, false, wasSentenceStart = false, locale = "de", appPackage = "com.google.android.gm")
            store.recordTypedWord("bitte", "Team", true, false, previousTwoWord = "Hallo", locale = "de", appPackage = "com.google.android.gm")
            store.recordTypedWord("prüfen", "bitte", true, false, previousTwoWord = "Team", locale = "de", appPackage = "com.google.android.gm")
        }
        repeat(3) {
            store.recordTypedWord("Projektstatus", null, true, false, wasSentenceStart = false, locale = "de", appPackage = "com.google.android.gm")
            store.recordTypedWord("Kaffeepause", null, true, false, wasSentenceStart = false, locale = "de", appPackage = "com.whatsapp")
            store.recordTypedWord("Meeting", "tomorrow", true, false, previousTwoWord = "our", locale = "en", appPackage = "com.google.android.gm")
        }
        // Simulate a 1-time accidental typo (must NOT pollute suggestions!)
        store.recordTypedWord("Projekttypo", null, true, false, wasSentenceStart = false, locale = "de", appPackage = "com.google.android.gm")

        val latenciesNs = ArrayList<Long>(128)

        fun timedSuggestions(
            text: String,
            locale: String,
            secondary: List<String> = emptyList(),
            dict: AdaptiveDictionaryStore? = store,
            appPkg: String? = null
        ) = run {
            val t0 = System.nanoTime()
            val res = SuggestionEngine.suggestionsFor(
                textBeforeCursor = text,
                locale = locale,
                includeEmoji = false,
                dictionaryStore = dict,
                secondaryLocales = secondary,
                appPackage = appPkg
            )
            latenciesNs += (System.nanoTime() - t0)
            res
        }

        // 1. Word completion (DE + EN + personalized + bilingual)
        val completionCases = listOf(
            Triple("morg", "morgen", "de" to null),
            Triple("arbeit", "arbeiten", "de" to null),
            Triple("wicht", "wichtig", "de" to null),
            Triple("viell", "vielleicht", "de" to null),
            Triple("zusam", "zusammen", "de" to null),
            Triple("nachr", "nachricht", "de" to null),
            Triple("termin", "termin", "de" to null),
            Triple("Proje", "Projektstatus", "de" to "com.google.android.gm"),
            Triple("Kaffe", "Kaffeepause", "de" to "com.whatsapp"),
            Triple("tomor", "tomorrow", "en" to null),
            Triple("meet", "meeting", "en" to null),
            Triple("impor", "important", "en" to null),
            Triple("sched", "schedule", "en" to null),
            Triple("thank", "thanks", "en" to null),
            Triple("Let's meet ", "meeting", "de" to null)
        )
        // Build clean prefix cases (last token is prefix)
        val prefixTests = listOf(
            Triple("morg", "morgen", Triple("de", emptyList<String>(), null as String?)),
            Triple("arbe", "arbeiten", Triple("de", emptyList(), null)),
            Triple("wich", "wichtig", Triple("de", emptyList(), null)),
            Triple("viel", "vielleicht", Triple("de", emptyList(), null)),
            Triple("zusa", "zusammen", Triple("de", emptyList(), null)),
            Triple("nach", "nachricht", Triple("de", emptyList(), null)),
            Triple("freu", "freunde", Triple("de", emptyList(), null)),
            Triple("Proj", "Projektstatus", Triple("de", emptyList(), "com.google.android.gm")),
            Triple("Kaff", "Kaffeepause", Triple("de", emptyList(), "com.whatsapp")),
            Triple("tomo", "tomorrow", Triple("en", emptyList(), null)),
            Triple("meet", "meeting", Triple("en", emptyList(), null)),
            Triple("impo", "important", Triple("en", emptyList(), null)),
            Triple("sche", "schedule", Triple("en", emptyList(), null)),
            Triple("than", "thanks", Triple("en", emptyList(), null)),
            Triple("See you at the me", "meeting", Triple("de", listOf("en"), null))
        )
        var compTop1 = 0
        var compTop3 = 0
        for ((input, expected, cfg) in prefixTests) {
            val chips = timedSuggestions(input, cfg.first, cfg.second, store, cfg.third)
            if (chips.firstOrNull()?.text?.equals(expected, ignoreCase = true) == true) compTop1++
            if (chips.any { it.text.equals(expected, ignoreCase = true) }) compTop3++
        }

        // 2. Next-word prediction (after space, after punctuation, personalized)
        val nextWordCases = listOf(
            Triple("Ich ", "bin", Triple("de", emptyList<String>(), null as String?)),
            Triple("Ich bin ", "gleich", Triple("de", emptyList(), null)),
            Triple("Ich habe ", "verstanden", Triple("de", emptyList(), null)),
            Triple("Wir haben ", "vereinbart", Triple("de", emptyList(), null)),
            Triple("Guten ", "Morgen", Triple("de", emptyList(), "com.whatsapp")),
            Triple("Guten Morgen ", "wie", Triple("de", emptyList(), "com.whatsapp")),
            Triple("Morgen wie ", "geht", Triple("de", emptyList(), "com.whatsapp")),
            Triple("Hallo ", "Team", Triple("de", emptyList(), "com.google.android.gm")),
            Triple("Hallo Team ", "bitte", Triple("de", emptyList(), "com.google.android.gm")),
            Triple("Bis morgen. ", "Hallo", Triple("de", emptyList(), "com.google.android.gm")),
            Triple("Bis bald! ", "Guten", Triple("de", emptyList(), "com.whatsapp")),
            Triple("I am ", "ready", Triple("en", emptyList(), null)),
            Triple("Thank you ", "very", Triple("en", emptyList(), null)),
            Triple("See you ", "tomorrow", Triple("en", emptyList(), null))
        )
        var nextTop1 = 0
        var nextTop3 = 0
        for ((input, expected, cfg) in nextWordCases) {
            val chips = timedSuggestions(input, cfg.first, cfg.second, store, cfg.third)
            if (chips.firstOrNull()?.text?.equals(expected, ignoreCase = true) == true) nextTop1++
            if (chips.any { it.text.equals(expected, ignoreCase = true) }) nextTop3++
        }

        // 3. Autocorrect true positives (adjacent-key typos, transpositions, 3-char common slips, nouns)
        val typoCases = listOf(
            Triple("nciht", "nicht", "de" to emptyList<String>()),
            Triple("huete", "heute", "de" to emptyList()),
            Triple("hsllo", "hallo", "de" to emptyList()),
            Triple("gernw", "gerne", "de" to emptyList()),
            Triple("danek", "danke", "de" to emptyList()),
            Triple("mroegn", "morgen", "de" to emptyList()),
            Triple("udn", "und", "de" to emptyList()),
            Triple("gzu", "gut", "de" to emptyList()),
            Triple("zeit", "Zeit", "de" to emptyList()),
            Triple("teh", "the", "en" to emptyList()),
            Triple("hwllo", "hello", "en" to emptyList()),
            Triple("tihs", "this", "en" to emptyList()),
            Triple("thansk", "thanks", "en" to emptyList()),
            Triple("wri", "wir", "de" to emptyList())
        )
        var tp = 0
        for ((typo, expected, cfg) in typoCases) {
            val t0 = System.nanoTime()
            val fixed = SuggestionEngine.autoCorrectionFor(
                word = typo,
                locale = cfg.first,
                dictionaryStore = store,
                secondaryLocales = cfg.second
            )
            latenciesNs += (System.nanoTime() - t0)
            if (fixed == expected || fixed.equals(expected, ignoreCase = true)) tp++
        }

        // 4. Autocorrect false positives (valid German compounds, inflections, bilingual words, function words)
        val validNonCorruptCases = listOf(
            Triple("Projektplanung", "de", emptyList<String>()),
            Triple("Kaffeemaschine", "de", emptyList()),
            Triple("Terminkalender", "de", emptyList()),
            Triple("Arbeitsvertrag", "de", emptyList()),
            Triple("Sommerurlaub", "de", emptyList()),
            Triple("Geburtstagsgeschenk", "de", emptyList()),
            Triple("Arbeitstag", "de", emptyList()),
            Triple("Tagesplan", "de", emptyList()),
            Triple("Hausnummer", "de", emptyList()),
            Triple("lesbar", "de", emptyList()),
            Triple("machbar", "de", emptyList()),
            Triple("dankbar", "de", emptyList()),
            Triple("arbeitete", "de", emptyList()),
            Triple("gelesenen", "de", emptyList()),
            Triple("schnelleren", "de", emptyList()),
            Triple("und", "de", emptyList()),
            Triple("oder", "de", emptyList()),
            Triple("tomorrow", "de", listOf("en")),
            Triple("meeting", "de", listOf("en")),
            Triple("backup", "de", listOf("en")),
            Triple("update", "de", listOf("en")),
            Triple("deploy", "de", listOf("en"))
        )
        var fp = 0
        for ((validWord, loc, sec) in validNonCorruptCases) {
            val t0 = System.nanoTime()
            val fixed = SuggestionEngine.autoCorrectionFor(
                word = validWord,
                locale = loc,
                dictionaryStore = store,
                secondaryLocales = sec
            )
            latenciesNs += (System.nanoTime() - t0)
            if (fixed != null && !fixed.equals(validWord, ignoreCase = false)) {
                fp++
            }
        }

        // 5. Typo pollution rate: 1-time OOV typo must not be promoted into suggestions
        val typoSuggestions = timedSuggestions("Projektt", "de", emptyList(), store, "com.google.android.gm")
        val polluted = if (typoSuggestions.any { it.text == "Projekttypo" }) 1.0 else 0.0

        // Check undo/rejection protection: after rejecting an autocorrect for "teh" or "fremdwort", don't repeat it
        store.recordCorrectionRejected("fremdwort", learningEnabled = true, incognito = false)
        assertTrue(SuggestionEngine.autoCorrectionFor("fremdwort", "de", store) == null)

        val sortedMs = latenciesNs.map { it / 1_000_000.0 }.sorted()
        val avgMs = sortedMs.average()
        val p95Ms = sortedMs[((sortedMs.size - 1) * 0.95).toInt()]

        return BenchmarkMetrics(
            completionTop1 = compTop1.toDouble() / prefixTests.size,
            completionTop3 = compTop3.toDouble() / prefixTests.size,
            nextWordTop1 = nextTop1.toDouble() / nextWordCases.size,
            nextWordTop3 = nextTop3.toDouble() / nextWordCases.size,
            autocorrectTruePositive = tp.toDouble() / typoCases.size,
            autocorrectFalsePositive = fp.toDouble() / validNonCorruptCases.size,
            typoPollutionRate = polluted,
            avgLatencyMs = avgMs,
            p95LatencyMs = p95Ms
        )
    }

    @Test
    fun benchmarkPredictionAndAutocorrectQuality() {
        val m = runSuite()
        println(
            "PREDICTION_BENCHMARK " +
                "compTop1=${"%.3f".format(m.completionTop1)} " +
                "compTop3=${"%.3f".format(m.completionTop3)} " +
                "nextTop1=${"%.3f".format(m.nextWordTop1)} " +
                "nextTop3=${"%.3f".format(m.nextWordTop3)} " +
                "acTP=${"%.3f".format(m.autocorrectTruePositive)} " +
                "acFP=${"%.3f".format(m.autocorrectFalsePositive)} " +
                "typoPollution=${"%.3f".format(m.typoPollutionRate)} " +
                "avgMs=${"%.3f".format(m.avgLatencyMs)} " +
                "p95Ms=${"%.3f".format(m.p95LatencyMs)}"
        )
        assertTrue("Expected compTop1 >= 0.78, got ${m.completionTop1}", m.completionTop1 >= 0.78)
        assertTrue("Expected compTop3 >= 0.95, got ${m.completionTop3}", m.completionTop3 >= 0.95)
        assertTrue("Expected nextTop1 >= 0.84, got ${m.nextWordTop1}", m.nextWordTop1 >= 0.84)
        assertTrue("Expected nextTop3 >= 0.90, got ${m.nextWordTop3}", m.nextWordTop3 >= 0.90)
        assertTrue("Expected acTP >= 0.75, got ${m.autocorrectTruePositive}", m.autocorrectTruePositive >= 0.75)
        assertTrue("Expected acFP <= 0.05, got ${m.autocorrectFalsePositive}", m.autocorrectFalsePositive <= 0.05)
        assertTrue("Expected zero single-typo pollution, got ${m.typoPollutionRate}", m.typoPollutionRate == 0.0)
        assertTrue("Expected avg keystroke latency < 10ms, got ${m.avgLatencyMs}", m.avgLatencyMs < 10.0)
        assertTrue("Expected p95 keystroke latency < 20ms, got ${m.p95LatencyMs}", m.p95LatencyMs < 20.0)
    }

    @Test
    fun germanCompoundsAndInflectionsAreProtectedFromFalseAutocorrect() {
        val store = AdaptiveDictionaryStore(storageFile = null)
        val validGermanWords = listOf(
            "Kaffeemaschine",
            "Projektplanung",
            "Terminkalender",
            "Arbeitsvertrag",
            "arbeitete",
            "gelesenen",
            "schnelleren"
        )
        for (word in validGermanWords) {
            val correction = SuggestionEngine.autoCorrectionFor(word, "de", store)
            assertTrue("Expected no false correction for '$word', got '$correction'", correction == null)
        }
    }

    private data class CorpusStats(
        var total: Int = 0,
        var top1: Int = 0,
        var top3: Int = 0,
        var suggestionTotal: Int = 0,
        var acTotal: Int = 0,
        var acExactTp: Int = 0,
        var acManualNeeded: Int = 0,
        var preserveTotal: Int = 0,
        var falseForcedEdits: Int = 0,
        var sentenceStartTotal: Int = 0,
        var sentenceStartWrong: Int = 0,
        var localeTotal: Int = 0,
        var localeWrong: Int = 0,
        val latenciesNs: MutableList<Long> = ArrayList()
    )

    private fun loadCorpus(resourcePath: String): JSONObject {
        val stream = checkNotNull(javaClass.getResourceAsStream(resourcePath)) {
            "Missing prediction corpus resource: $resourcePath"
        }
        return stream.bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
    }

    private fun evaluateCorpus(resourcePath: String): Pair<String, Map<String, CorpusStats>> {
        val root = loadCorpus(resourcePath)
        val locale = root.getString("locale")
        val version = root.getString("version")
        val cases = root.getJSONArray("cases")
        val store = AdaptiveDictionaryStore(storageFile = null)
        val byCategory = linkedMapOf<String, CorpusStats>()
        val allStats = CorpusStats()

        // JVM warm-up so p50/p95 reflect steady-state latency
        repeat(8) {
            SuggestionEngine.suggestionsFor("morg", locale, includeEmoji = false, dictionaryStore = store)
            SuggestionEngine.autoCorrectionFor("nciht", locale, dictionaryStore = store)
        }

        fun evaluateTextAutoCorrect(textBeforeCursor: String, explicitWord: String?, secondary: List<String>): String? {
            val word = explicitWord ?: CandidateRanker.extractTrailingWord(textBeforeCursor)
            val prevContext = if (word.isNotEmpty() && textBeforeCursor.endsWith(word)) {
                textBeforeCursor.dropLast(word.length)
            } else {
                textBeforeCursor
            }
            val (prevWord, prevTwoWord) = CandidateRanker.extractPreviousTwoWords(prevContext)
            val atStart = CandidateRanker.isAtSentenceStart(textBeforeCursor, word)
            return SuggestionEngine.autoCorrectionFor(
                word = word,
                locale = locale,
                dictionaryStore = store,
                secondaryLocales = secondary,
                previousWord = prevWord,
                previousTwoWord = prevTwoWord,
                atSentenceStart = atStart
            )
        }

        val failures = mutableListOf<String>()

        for (i in 0 until cases.length()) {
            val item = cases.getJSONObject(i)
            val id = item.getString("id")
            val category = item.getString("category")
            val type = item.getString("type")
            val text = item.getString("textBeforeCursor")
            val secondary = item.optJSONArray("secondary")?.let { arr ->
                List(arr.length()) { arr.getString(it) }
            } ?: emptyList()
            val explicitWord = item.optString("word", "").takeIf { it.isNotEmpty() }
            val cat = byCategory.getOrPut(category) { CorpusStats() }
            cat.total++
            allStats.total++

            when (type) {
                "suggestion" -> {
                    val expected = item.getString("expected")
                    val t0 = System.nanoTime()
                    val chips = SuggestionEngine.suggestionsFor(
                        textBeforeCursor = text,
                        locale = locale,
                        includeEmoji = false,
                        dictionaryStore = store,
                        secondaryLocales = secondary
                    )
                    val dt = System.nanoTime() - t0
                    cat.latenciesNs += dt
                    allStats.latenciesNs += dt
                    cat.suggestionTotal++
                    allStats.suggestionTotal++
                    if (chips.firstOrNull()?.text?.equals(expected, ignoreCase = true) == true) {
                        cat.top1++
                        allStats.top1++
                    }
                    if (chips.any { it.text.equals(expected, ignoreCase = true) }) {
                        cat.top3++
                        allStats.top3++
                    }
                }
                "autocorrect" -> {
                    val expected = item.getString("expected")
                    val t0 = System.nanoTime()
                    val fixed = evaluateTextAutoCorrect(text, explicitWord, secondary)
                    val dt = System.nanoTime() - t0
                    cat.latenciesNs += dt
                    allStats.latenciesNs += dt
                    cat.acTotal++
                    allStats.acTotal++
                    if (fixed == expected) {
                        cat.acExactTp++
                        allStats.acExactTp++
                    } else {
                        cat.acManualNeeded++
                        allStats.acManualNeeded++
                        failures += "$id($category): '$text' -> got='$fixed' expected='$expected'"
                    }
                }
                "preserve", "preserve_token" -> {
                    val t0 = System.nanoTime()
                    val token = CandidateRanker.extractTrailingToken(text)
                    val fixed = if (type == "preserve_token" && CandidateRanker.isNonWordOrTechnicalToken(token)) {
                        null
                    } else {
                        evaluateTextAutoCorrect(text, explicitWord, secondary)
                    }
                    val dt = System.nanoTime() - t0
                    cat.latenciesNs += dt
                    allStats.latenciesNs += dt
                    cat.preserveTotal++
                    allStats.preserveTotal++
                    if (fixed != null && fixed != (explicitWord ?: CandidateRanker.extractTrailingWord(text))) {
                        cat.falseForcedEdits++
                        allStats.falseForcedEdits++
                        failures += "$id($category): '$text' -> FALSE EDIT '$fixed'"
                    }
                }
                "not_sentence_start" -> {
                    cat.sentenceStartTotal++
                    allStats.sentenceStartTotal++
                    if (CandidateRanker.isAtSentenceStart(text, "")) {
                        cat.sentenceStartWrong++
                        allStats.sentenceStartWrong++
                        failures += "$id($category): '$text' -> WRONG sentence start=true"
                    }
                }
                "locale_active" -> {
                    val expectedLocale = item.getString("expectedLocale")
                    val (prevWord, prevTwoWord) = CandidateRanker.extractPreviousTwoWords(text)
                    val active = CandidateRanker.detectSentenceLocale(
                        primaryLocale = locale,
                        secondaryLocales = secondary,
                        prevWord = prevWord,
                        prevTwoWord = prevTwoWord
                    )
                    cat.localeTotal++
                    allStats.localeTotal++
                    if (!active.startsWith(expectedLocale)) {
                        cat.localeWrong++
                        allStats.localeWrong++
                        failures += "$id($category): '$text' -> WRONG locale='$active' expected='$expectedLocale'"
                    }
                }
            }
        }

        val sb = StringBuilder()
        val allSortedMs = allStats.latenciesNs.map { it / 1_000_000.0 }.sorted()
        val p50 = allSortedMs.getOrElse(((allSortedMs.size - 1) * 0.50).toInt()) { 0.0 }
        val p95 = allSortedMs.getOrElse(((allSortedMs.size - 1) * 0.95).toInt()) { 0.0 }
        sb.appendLine("EVAL_CORPUS version=$version locale=$locale cases=${allStats.total} " +
            "top1=${allStats.top1}/${allStats.suggestionTotal} top3=${allStats.top3}/${allStats.suggestionTotal} " +
            "acExactTP=${allStats.acExactTp}/${allStats.acTotal} manualNeeded=${allStats.acManualNeeded} " +
            "falseForced=${allStats.falseForcedEdits}/${allStats.preserveTotal} " +
            "sentStartWrong=${allStats.sentenceStartWrong}/${allStats.sentenceStartTotal} " +
            "localeWrong=${allStats.localeWrong}/${allStats.localeTotal} " +
            "p50Ms=${"%.3f".format(p50)} p95Ms=${"%.3f".format(p95)}")
        for ((catName, st) in byCategory) {
            val sMs = st.latenciesNs.map { it / 1_000_000.0 }.sorted()
            val cp50 = sMs.getOrElse(((sMs.size - 1) * 0.50).toInt()) { 0.0 }
            val cp95 = sMs.getOrElse(((sMs.size - 1) * 0.95).toInt()) { 0.0 }
            sb.appendLine("  CAT $catName n=${st.total} " +
                (if (st.suggestionTotal > 0) "top1=${st.top1}/${st.suggestionTotal} top3=${st.top3}/${st.suggestionTotal} " else "") +
                (if (st.acTotal > 0) "acExactTP=${st.acExactTp}/${st.acTotal} manual=${st.acManualNeeded} " else "") +
                (if (st.preserveTotal > 0) "falseForced=${st.falseForcedEdits}/${st.preserveTotal} " else "") +
                (if (st.sentenceStartTotal > 0) "sentStartWrong=${st.sentenceStartWrong}/${st.sentenceStartTotal} " else "") +
                (if (st.localeTotal > 0) "localeWrong=${st.localeWrong}/${st.localeTotal} " else "") +
                "p50Ms=${"%.3f".format(cp50)} p95Ms=${"%.3f".format(cp95)}")
        }
        for (f in failures) {
            sb.appendLine("  FAIL: $f")
        }
        return sb.toString() to byCategory
    }

    @Test
    fun versionedDeAndEnCorporaEvaluation() {
        val deEval = loadCorpus("/prediction/de_eval_v1.json")
        val deTune = loadCorpus("/prediction/de_tuning_v1.json")
        val enEval = loadCorpus("/prediction/en_eval_v1.json")
        val enTune = loadCorpus("/prediction/en_tuning_v1.json")

        assertTrue("de_eval_v1 must have >= 100 cases", deEval.getJSONArray("cases").length() >= 100)
        assertTrue("en_eval_v1 must have >= 100 cases", enEval.getJSONArray("cases").length() >= 100)

        fun textSet(obj: JSONObject): Set<String> {
            val arr = obj.getJSONArray("cases")
            return (0 until arr.length()).map { arr.getJSONObject(it).getString("textBeforeCursor").lowercase() }.toSet()
        }
        val deOverlap = textSet(deEval).intersect(textSet(deTune))
        val enOverlap = textSet(enEval).intersect(textSet(enTune))
        assertTrue("DE eval and tuning sets must be disjoint, overlap=$deOverlap", deOverlap.isEmpty())
        assertTrue("EN eval and tuning sets must be disjoint, overlap=$enOverlap", enOverlap.isEmpty())

        val (deReport, deStats) = evaluateCorpus("/prediction/de_eval_v1.json")
        val (enReport, enStats) = evaluateCorpus("/prediction/en_eval_v1.json")
        val (deTuneReport, deTuneStats) = evaluateCorpus("/prediction/de_tuning_v1.json")
        val (enTuneReport, enTuneStats) = evaluateCorpus("/prediction/en_tuning_v1.json")
        print(deReport)
        print(enReport)
        print(deTuneReport)
        print(enTuneReport)

        assertEqualsZero("DE eval falseForced", deStats.values.sumOf { it.falseForcedEdits })
        assertEqualsZero("EN eval falseForced", enStats.values.sumOf { it.falseForcedEdits })
        assertEqualsZero("DE eval sentStartWrong", deStats.values.sumOf { it.sentenceStartWrong })
        assertEqualsZero("DE eval localeWrong", deStats.values.sumOf { it.localeWrong })
        assertEqualsZero("DE tuning falseForced", deTuneStats.values.sumOf { it.falseForcedEdits })
        assertEqualsZero("EN tuning falseForced", enTuneStats.values.sumOf { it.falseForcedEdits })
        assertEqualsZero("DE tuning sentStartWrong", deTuneStats.values.sumOf { it.sentenceStartWrong })
    }

    private fun assertEqualsZero(label: String, actual: Int) {
        assertTrue("Expected $label == 0, got $actual", actual == 0)
    }
}
