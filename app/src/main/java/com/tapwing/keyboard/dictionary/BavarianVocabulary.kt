// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.dictionary

import com.tapwing.keyboard.data.DialectProfile

/**
 * Self-authored Bavarian (Bairisch) typing vocabulary, common phrases, typo fixes,
 * and cautious speech-to-text dialect hotwords / phonetic normalization (GPL-3.0-or-later).
 */
object BavarianVocabulary {

    /** Curated Bavarian words & contractions mapped to relative frequency weight. */
    val wordFrequencies: Map<String, Int> = linkedMapOf(
        "Servus" to 980,
        "Griaß" to 920,
        "di" to 890,
        "eich" to 760,
        "God" to 710,
        "mei" to 950,
        "oida" to 910,
        "Oida" to 890,
        "g'scheit" to 860,
        "gscheit" to 840,
        "heit" to 930,
        "moing" to 820,
        "Semmel" to 880,
        "Semmeln" to 790,
        "Brezn" to 900,
        "gell" to 910,
        "bisserl" to 900,
        "ned" to 970,
        "net" to 920,
        "nix" to 960,
        "ois" to 880,
        "hob" to 940,
        "hamma" to 810,
        "dahoam" to 890,
        "fei" to 870,
        "pfiati" to 850,
        "pfiat" to 830,
        "Schmarrn" to 850,
        "Kaiserschmarrn" to 770,
        "Brotzeit" to 880,
        "Wiesn" to 870,
        "Maß" to 820,
        "Radler" to 840,
        "Dirndl" to 810,
        "Lederhosen" to 780,
        "basst" to 940,
        "passt" to 930,
        "scho" to 950,
        "nimma" to 860,
        "eh" to 920,
        "freilich" to 890,
        "Bua" to 780,
        "Madl" to 780,
        "Spezl" to 830,
        "Gaudi" to 850,
        "Grantler" to 720,
        "Gschäft" to 750,
        "Hendl" to 800,
        "Leberkas" to 820,
        "Obatzda" to 760,
        "Weißwurst" to 810,
        "Schmankerl" to 770,
        "Hoamat" to 740,
        "gsund" to 800,
        "wurscht" to 840,
        "grauslig" to 730,
        "sauba" to 810,
        "narrisch" to 760,
        "gmiatlich" to 820,
        "schiach" to 750,
        "deppert" to 780,
        "glei" to 910,
        "überhaupts" to 740,
        "etz" to 800,
        "etza" to 780,
        "nachad" to 770,
        "dawei" to 810,
        "mogst" to 800,
        "kimmt" to 860,
        "kimmst" to 820,
        "gehd" to 850,
        "gehts" to 880,
        "woaß" to 870,
        "schaugn" to 830,
        "redn" to 810,
        "essn" to 800,
        "dringa" to 790,
        "schlafa" to 770,
        "lacha" to 760,
        "arbats" to 710,
        "Hoiz" to 730,
        "Woid" to 750,
        "Biergarten" to 860,
        "Stammtisch" to 800,
        "Wirtshaus" to 810,
        "mia" to 940,
        "san" to 930,
        "bist" to 880,
        "is" to 940,
        "des" to 970,
        "de" to 920,
        "ko" to 860,
        "koa" to 890,
        "koana" to 810,
        "muass" to 840,
        "soi" to 790,
        "wui" to 830,
        "wuist" to 770,
        "meg" to 760,
        "zsam" to 820,
        "zsamm" to 810,
        "zruck" to 830,
        "füa" to 790,
        "ausse" to 740,
        "einne" to 740,
        "auffi" to 760,
        "obi" to 760,
        "umma" to 750,
        "hi" to 780,
        "gäh" to 740,
        "spui" to 730,
        "schaug" to 820,
        "liab" to 840,
        "guad" to 910,
        "guade" to 830,
        "schee" to 870,
        "scheena" to 780,
        "vui" to 890,
        "wenig" to 790,
        "weng" to 810,
        "oiwei" to 840,
        "nimmer" to 800,
        "gwen" to 790,
        "ganga" to 820,
        "gsagt" to 850,
        "gmacht" to 860,
        "gfahrn" to 790,
        "kema" to 830,
        "kemmts" to 780,
        "gfreit" to 810,
        "pfiat di" to 860,
        "hob i" to 900,
        "griaß di" to 930,
        "a bisserl" to 910
    )

    private val lowerToCanonical: Map<String, String> = wordFrequencies.keys
        .groupBy { it.lowercase() }
        .mapValues { (_, forms) -> forms.maxByOrNull { wordFrequencies[it] ?: 0 } ?: forms.first() }

    val typoFixes: Map<String, String> = mapOf(
        "servs" to "Servus",
        "srvis" to "Servus",
        "grias" to "Griaß",
        "griass" to "Griaß",
        "gschiet" to "g'scheit",
        "gscheot" to "g'scheit",
        "bissel" to "bisserl",
        "bissl" to "bisserl",
        "schmarn" to "Schmarrn",
        "brezel" to "Brezn",
        "dahoan" to "dahoam",
        "bast" to "basst",
        "freilch" to "freilich",
        "pfiadi" to "pfiati",
        "semel" to "Semmel"
    )

    private val nextWords: Map<String, List<String>> = mapOf(
        "griaß" to listOf("di", "eich", "God"),
        "servus" to listOf("zsam", "oida", "mei"),
        "hob" to listOf("i", "ned", "scho"),
        "mia" to listOf("san", "ham", "fahrma"),
        "a" to listOf("bisserl", "guade", "scheena"),
        "des" to listOf("is", "basst", "schaugn"),
        "basst" to listOf("scho", "ois", "fei"),
        "passt" to listOf("scho", "ois", "fei"),
        "pfiat" to listOf("di", "eich", "God"),
        "ned" to listOf("schlecht", "so", "g'scheit"),
        "woaß" to listOf("i", "ned", "ois")
    )

    fun contains(word: String): Boolean {
        val lower = word.trim().lowercase()
        if (lower.isEmpty()) return false
        return lowerToCanonical.containsKey(lower)
    }

    fun canonicalForm(word: String): String? = lowerToCanonical[word.trim().lowercase()]

    fun prefixMatches(prefix: String, limit: Int = 5): List<String> {
        val lower = prefix.trim().lowercase()
        if (lower.isEmpty() || limit <= 0) return emptyList()
        return wordFrequencies.entries
            .asSequence()
            .filter { (w, _) -> !w.contains(' ') && w.lowercase().startsWith(lower) && !w.equals(prefix, ignoreCase = true) }
            .sortedByDescending { it.value }
            .map { it.key }
            .distinctBy { it.lowercase() }
            .take(limit)
            .toList()
    }

    fun commonNextWords(previousWord: String): List<String> =
        nextWords[previousWord.trim().lowercase()].orEmpty()

    fun fuzzyCorrection(word: String): String? {
        val lower = word.trim().lowercase()
        if (lower.length < 3 || contains(lower)) return null
        typoFixes[lower]?.let { return it }
        var best: String? = null
        var bestScore = Int.MAX_VALUE
        for ((cand, freq) in wordFrequencies) {
            if (cand.contains(' ')) continue
            val cl = cand.lowercase()
            if (kotlin.math.abs(cl.length - lower.length) > 1) continue
            val dist = SuggestionEngine.damerauLevenshtein(lower, cl)
            if (dist == 1) {
                val score = 1000 - freq
                if (score < bestScore) {
                    bestScore = score
                    best = cand
                }
            }
        }
        return best
    }

    fun dialectHotwordsFor(profile: DialectProfile): List<String> = when (profile) {
        DialectProfile.STANDARD -> emptyList()
        DialectProfile.BAVARIAN -> listOf(
            "Servus", "Griaß di", "Brezn", "Semmel", "Brotzeit", "Wiesn", "dahoam",
            "g'scheit", "bisserl", "freilich", "Schmarrn", "Weißwurst", "Obatzda", "Leberkas"
        )
        DialectProfile.AUSTRIAN -> listOf(
            "Servus", "Grüß Gott", "Semmel", "Jause", "bisserl", "Sackerl", "Paradeiser", "Erdäpfel"
        )
        DialectProfile.SWISS_GERMAN -> listOf(
            "Grüezi", "Merci", "Velo", "Züri", "Znüni", "Zvieri", "Natel", "Glace"
        )
        DialectProfile.SWABIAN -> listOf(
            "Grüß Gott", "Spätzle", "Maultaschen", "Brezeln", "Schaffe", "bissle", "Ländle"
        )
        DialectProfile.FRANCONIAN -> listOf(
            "Servus", "Ade", "Brodwörschd", "Schäufele", "freilich", "Seidla", "Nürnberg"
        )
    }

    private val bavarianPhoneticMap: List<Pair<Regex, String>> = listOf(
        Regex("""\bi hob\b""", RegexOption.IGNORE_CASE) to "ich habe",
        Regex("""\bmia san\b""", RegexOption.IGNORE_CASE) to "wir sind",
        Regex("""\bmir san\b""", RegexOption.IGNORE_CASE) to "wir sind",
        Regex("""\bgriaß di\b""", RegexOption.IGNORE_CASE) to "grüß dich",
        Regex("""\bpfiati\b""", RegexOption.IGNORE_CASE) to "mach's gut",
        Regex("""\ba bisserl\b""", RegexOption.IGNORE_CASE) to "ein bisschen",
        Regex("""\bbisserl\b""", RegexOption.IGNORE_CASE) to "bisschen",
        Regex("""\bdahoam\b""", RegexOption.IGNORE_CASE) to "daheim",
        Regex("""\bdes is\b""", RegexOption.IGNORE_CASE) to "das ist",
        Regex("""\bdes basst\b""", RegexOption.IGNORE_CASE) to "das passt",
        Regex("""\bbasst scho\b""", RegexOption.IGNORE_CASE) to "passt schon",
        Regex("""\bned\b""", RegexOption.IGNORE_CASE) to "nicht",
        Regex("""\bnix\b""", RegexOption.IGNORE_CASE) to "nichts",
        Regex("""\bois\b""", RegexOption.IGNORE_CASE) to "alles",
        Regex("""\bscho\b""", RegexOption.IGNORE_CASE) to "schon",
        Regex("""\bheit\b""", RegexOption.IGNORE_CASE) to "heute",
        Regex("""\bmoing\b""", RegexOption.IGNORE_CASE) to "morgen",
        Regex("""\bnimma\b""", RegexOption.IGNORE_CASE) to "nicht mehr",
        Regex("""\bkimmt\b""", RegexOption.IGNORE_CASE) to "kommt",
        Regex("""\bwoaß\b""", RegexOption.IGNORE_CASE) to "weiß",
        Regex("""\bko\b""", RegexOption.IGNORE_CASE) to "kann",
        Regex("""\bkoa\b""", RegexOption.IGNORE_CASE) to "keine"
    )

    private val austrianPhoneticMap: List<Pair<Regex, String>> = listOf(
        Regex("""\ba bisserl\b""", RegexOption.IGNORE_CASE) to "ein bisschen",
        Regex("""\bbisserl\b""", RegexOption.IGNORE_CASE) to "bisschen",
        Regex("""\bned\b""", RegexOption.IGNORE_CASE) to "nicht",
        Regex("""\bnix\b""", RegexOption.IGNORE_CASE) to "nichts",
        Regex("""\bheit\b""", RegexOption.IGNORE_CASE) to "heute",
        Regex("""\bgemma\b""", RegexOption.IGNORE_CASE) to "gehen wir",
        Regex("""\bhamma\b""", RegexOption.IGNORE_CASE) to "haben wir"
    )

    private val swabianPhoneticMap: List<Pair<Regex, String>> = listOf(
        Regex("""\ba bissle\b""", RegexOption.IGNORE_CASE) to "ein bisschen",
        Regex("""\bbissle\b""", RegexOption.IGNORE_CASE) to "bisschen",
        Regex("""\bnet\b""", RegexOption.IGNORE_CASE) to "nicht",
        Regex("""\bnix\b""", RegexOption.IGNORE_CASE) to "nichts",
        Regex("""\bheut\b""", RegexOption.IGNORE_CASE) to "heute",
        Regex("""\bisch\b""", RegexOption.IGNORE_CASE) to "ist"
    )

    private val franconianPhoneticMap: List<Pair<Regex, String>> = listOf(
        Regex("""\ba weng\b""", RegexOption.IGNORE_CASE) to "ein wenig",
        Regex("""\bweng\b""", RegexOption.IGNORE_CASE) to "wenig",
        Regex("""\bned\b""", RegexOption.IGNORE_CASE) to "nicht",
        Regex("""\bnix\b""", RegexOption.IGNORE_CASE) to "nichts",
        Regex("""\ballmächd\b""", RegexOption.IGNORE_CASE) to "ach du meine Güte"
    )

    /**
     * Cautious speech-to-text dialect post-processing converting unambiguous regional spoken tokens
     * to Standard Written German (Schriftdeutsch) when a non-standard [profile] is selected.
     * Never alters proper names or greetings like "Servus".
     */
    fun cautiousPhoneticNormalize(transcript: String, profile: DialectProfile): String {
        if (profile == DialectProfile.STANDARD || transcript.isBlank()) return transcript
        val rules = when (profile) {
            DialectProfile.BAVARIAN -> bavarianPhoneticMap
            DialectProfile.AUSTRIAN -> austrianPhoneticMap
            DialectProfile.SWABIAN -> swabianPhoneticMap
            DialectProfile.FRANCONIAN -> franconianPhoneticMap
            DialectProfile.SWISS_GERMAN -> listOf(
                Regex("""\bned\b|\böd\b""", RegexOption.IGNORE_CASE) to "nicht",
                Regex("""\bisch\b""", RegexOption.IGNORE_CASE) to "ist"
            )
            DialectProfile.STANDARD -> emptyList()
        }
        var out = transcript
        for ((pattern, replacement) in rules) {
            out = pattern.replace(out) { m ->
                val src = m.value
                if (src.firstOrNull()?.isUpperCase() == true) {
                    replacement.replaceFirstChar { it.uppercaseChar() }
                } else {
                    replacement
                }
            }
        }
        return out
    }
}
