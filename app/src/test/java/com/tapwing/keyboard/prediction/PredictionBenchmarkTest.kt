// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.prediction

import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.dictionary.SuggestionEngine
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
}
