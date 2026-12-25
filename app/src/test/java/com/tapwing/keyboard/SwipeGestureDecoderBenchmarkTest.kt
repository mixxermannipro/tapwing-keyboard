// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import com.tapwing.keyboard.dictionary.KeyCenter
import com.tapwing.keyboard.dictionary.LanguageVocabularies
import com.tapwing.keyboard.dictionary.LoadedDictionaryPack
import com.tapwing.keyboard.dictionary.OfflineDictionaryPackManager
import com.tapwing.keyboard.dictionary.SwipeGestureDecoder
import com.tapwing.keyboard.dictionary.SwipePoint
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Comprehensive synthetic swipe benchmark (Issue #306 / #241) across DE, EN, FR, ES
 * covering standard words, confusable pairs, double letters, umlauts/accents, and
 * cross-language bilingual swipes (EN on DE QWERTZ, DE on EN QWERTY, FR/ES bilingual),
 * including bilingual context switching and realistic finger jitter.
 *
 * Prints exact Top-1 and Top-3 accuracy per category and overall so regressions and
 * bilingual blending gaps are always reported honestly.
 */
class SwipeGestureDecoderBenchmarkTest {

    private data class BenchmarkCase(
        val word: String,
        val locale: String,
        val layout: String,
        val secondaryLocales: List<String> = emptyList(),
        val previousWord: String? = null,
        val previousTwoWord: String? = null,
        val offlinePack: LoadedDictionaryPack? = null,
        val category: String,
        val useDirectUmlauts: Boolean = false
    )

    private val germanPackForBilingual: LoadedDictionaryPack by lazy {
        OfflineDictionaryPackManager.parseFrequencyWordList(
            langCode = "de",
            lines = sequenceOf(
                "und\t250000", "die\t220000", "der\t210000", "das\t190000", "ist\t180000",
                "nicht\t120000", "für\t100000", "was\t95000", "hat\t92000", "wie\t88000",
                "war\t75000", "gut\t68000", "mich\t64000", "Zeit\t58000", "Tag\t52000",
                "bei\t50000", "bis\t42000", "Problem\t38000", "Name\t35000", "mal\t31000",
                "Team\t24000", "Action\t15000", "Comment\t12000", "the\t5", "much\t2", "know\t2"
            )
        )
    }

    private fun qwertzCenters(): List<KeyCenter> = buildList {
        "qwertzuiop".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
        "asdfghjkl".forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
        "yxcvbnm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
    }

    private fun qwertzUmlautCenters(): List<KeyCenter> = buildList {
        "qwertzuiopü".forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 50f)) }
        "asdfghjklöä".forEachIndexed { idx, ch -> add(KeyCenter(ch, 45f + idx * 90f, 150f)) }
        "yxcvbnm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 160f + idx * 90f, 250f)) }
    }

    private fun qwertyCenters(): List<KeyCenter> = buildList {
        "qwertyuiop".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
        "asdfghjkl".forEachIndexed { idx, ch -> add(KeyCenter(ch, 100f + idx * 100f, 150f)) }
        "zxcvbnm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
    }

    private fun azertyCenters(): List<KeyCenter> = buildList {
        "azertyuiop".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 50f)) }
        "qsdfghjklm".forEachIndexed { idx, ch -> add(KeyCenter(ch, 50f + idx * 100f, 150f)) }
        "wxcvbn".forEachIndexed { idx, ch -> add(KeyCenter(ch, 180f + idx * 100f, 250f)) }
    }

    private fun centersFor(layout: String, useDirectUmlauts: Boolean): List<KeyCenter> = when {
        layout == "qwertz" && useDirectUmlauts -> qwertzUmlautCenters()
        layout == "qwertz" -> qwertzCenters()
        layout == "azerty" -> azertyCenters()
        else -> qwertyCenters()
    }

    private fun syntheticGesture(
        word: String,
        centers: List<KeyCenter>,
        rng: Random? = null,
        jitterPx: Float = 0f
    ): List<SwipePoint> {
        val byChar = centers.associateBy { it.char }
        val resolved = word.lowercase().mapNotNull { ch ->
            byChar[ch] ?: byChar[LanguageVocabularies.foldCharBase(ch)]
        }
        if (resolved.size < 2) return emptyList()
        val pts = ArrayList<SwipePoint>(resolved.size * 5)
        var timeMs = 0L
        for (i in 0 until resolved.size) {
            val curr = resolved[i]
            val prev = if (i > 0) resolved[i - 1] else null
            if (prev != null && prev.char == curr.char) {
                // Realistic dwell on repeated letter
                timeMs += 85L
                pts += SwipePoint(curr.x, curr.y, timeMs)
                continue
            }
            if (prev != null) {
                val dist = hypot(curr.x - prev.x, curr.y - prev.y)
                val segDuration = (dist * 0.45f).toLong().coerceIn(25L, 120L)
                for (s in 1..4) {
                    val t = s / 4f
                    val jx = if (rng != null && jitterPx > 0f && s < 4) (rng.nextFloat() * 2f - 1f) * jitterPx else 0f
                    val jy = if (rng != null && jitterPx > 0f && s < 4) (rng.nextFloat() * 2f - 1f) * jitterPx else 0f
                    pts += SwipePoint(
                        x = prev.x + (curr.x - prev.x) * t + jx,
                        y = prev.y + (curr.y - prev.y) * t + jy,
                        timestampMs = timeMs + (segDuration * t).toLong()
                    )
                }
                timeMs += segDuration
            } else {
                pts += SwipePoint(curr.x, curr.y, timeMs)
            }
        }
        return pts
    }

    private fun buildCorpus(): List<BenchmarkCase> = buildList {
        // 1. German (DE) on QWERTZ — confusables, double letters, umlauts, nouns
        val deWords = listOf(
            "hallo", "danke", "bitte", "heute", "morgen", "gestern", "jetzt", "gleich",
            "immer", "wieder", "mehr", "sehr", "viele", "vielleicht", "eigentlich", "genau",
            "super", "perfekt", "alles", "machen", "gehen", "kommen", "sehen", "sagen",
            "wissen", "geben", "nehmen", "finden", "bleiben", "brauchen", "wollen", "sollen",
            "mit", "mir", "und", "gut", "hat", "der", "die", "das",
            "nicht", "auch", "eine", "haben", "aber", "noch", "mich", "wenn", "dann",
            "kaffee", "wasser", "freund", "familie", "arbeit", "problem", "projekt", "nachricht",
            "termin", "woche", "wochenende", "stunden", "minuten", "einfach", "schnell", "zusammen",
            "richtig", "wichtig", "fertig", "hoffentlich", "wirklich", "leider", "trotzdem", "deshalb",
            "schicken", "schreiben", "verstehen", "helfen", "arbeiten", "lernen", "speichern", "unterwegs"
        )
        deWords.forEach { add(BenchmarkCase(it, "de", "qwertz", category = "DE")) }

        // German umlauts / ß on QWERTZ without dedicated umlaut keys
        val deDiacritics = listOf(
            "über", "für", "schön", "groß", "natürlich", "möchte", "hätte", "wäre",
            "während", "straße", "büro", "frühstück", "zurück", "können", "müssen", "dürfen",
            "würde", "später", "früher", "möglich", "größer", "grüße", "lösung", "prüfen"
        )
        deDiacritics.forEach { add(BenchmarkCase(it, "de", "qwertz", category = "DE_diacritic")) }
        listOf("über", "schön", "möchte", "zurück", "büro", "für").forEach {
            add(BenchmarkCase(it, "de", "qwertz", category = "DE_direct_umlaut", useDirectUmlauts = true))
        }

        // 2. English (EN) on QWERTY — confusables, double letters, common words
        val enWords = listOf(
            "the", "they", "there", "that", "this", "with", "what", "when", "would", "could",
            "should", "about", "think", "great", "good", "hello", "thanks", "thank", "please", "sorry",
            "today", "tomorrow", "yesterday", "morning", "evening", "night", "weekend", "meeting", "message", "phone",
            "number", "work", "office", "company", "project", "home", "house", "street", "friend", "friends",
            "family", "coffee", "water", "lunch", "dinner", "breakfast", "really", "actually", "probably", "definitely",
            "maybe", "always", "never", "often", "sometimes", "already", "still", "right", "perfect", "awesome",
            "amazing", "important", "possible", "available", "ready", "finished", "check", "update", "review", "reply",
            "confirm", "schedule", "keyboard", "language", "settings", "search", "browser", "because", "between", "together"
        )
        enWords.forEach { add(BenchmarkCase(it, "en", "qwerty", category = "EN")) }

        // 3. French (FR) on AZERTY (incl. accented forms)
        val frWords = listOf(
            "bonjour", "salut", "merci", "pardon", "demain", "hier", "maintenant", "toujours",
            "jamais", "souvent", "faire", "aller", "venir", "voir", "dire", "savoir",
            "pouvoir", "vouloir", "devoir", "temps", "jour", "semaine", "mois", "heure",
            "minute", "message", "travail", "projet", "maison", "famille", "question", "clavier",
            "langue", "comment", "pourquoi", "quand", "parce", "encore", "avant", "beaucoup",
            "très", "désolé", "année", "réunion", "café", "problème", "réponse", "déjà",
            "après", "numéro", "téléphone", "adresse", "français"
        )
        frWords.forEach { add(BenchmarkCase(it, "fr", "azerty", category = "FR")) }

        // 4. Spanish (ES) on QWERTY (incl. accented forms & ñ)
        val esWords = listOf(
            "hola", "gracias", "buenos", "tardes", "noches", "siempre", "nunca", "ahora",
            "mejor", "grande", "nuevo", "nueva", "hacer", "tener", "estar", "querer",
            "poder", "tengo", "tienes", "tiene", "estoy", "tiempo", "semana", "hora",
            "minuto", "trabajo", "casa", "mensaje", "proyecto", "amigo", "familia", "problema",
            "pregunta", "respuesta", "teclado", "idioma", "ajustes", "porque", "cuando", "sobre",
            "durante", "mañana", "también", "café", "reunión", "teléfono", "dirección", "número",
            "español", "perdón", "aquí", "allí"
        )
        esWords.forEach { add(BenchmarkCase(it, "es", "qwerty", category = "ES")) }

        // 5. Bilingual: EN words swiped on DE QWERTZ layout
        val enOnDe = listOf(
            "hello", "thanks", "thank", "please", "sorry", "today", "tomorrow", "yesterday",
            "morning", "evening", "meeting", "message", "friend", "friends", "family", "coffee",
            "really", "actually", "probably", "definitely", "always", "never", "because", "awesome",
            "perfect", "great", "would", "could", "should", "about", "think", "office",
            "together", "keyboard", "language", "settings", "browser", "action", "check", "update",
            "review", "reply", "ready", "finished", "confirm", "schedule", "there", "they",
            "this", "with", "what", "when", "available", "possible", "weather", "dinner"
        )
        enOnDe.forEach {
            add(BenchmarkCase(it, locale = "de", layout = "qwertz", secondaryLocales = listOf("en"), category = "BI_EN_on_DE"))
        }

        // 6. Bilingual with secondary-language context (previousWord / previousTwoWord)
        val contextualEnOnDe = listOf(
            Triple("thank", null, "you"),
            Triple("good", null, "morning"),
            Triple("see", null, "you"),
            Triple("see", null, "the"),
            Triple("don't", null, "know"),
            Triple("don't", null, "think"),
            Triple("very", null, "much"),
            Triple("very", null, "good"),
            Triple("sounds", null, "good"),
            Triple("sounds", null, "great"),
            Triple("really", null, "like"),
            Triple("me", "let", "know"),
            Triple("a", "have", "great"),
            Triple("good", "sounds", "thanks")
        )
        contextualEnOnDe.forEach { (prev, prev2, target) ->
            add(
                BenchmarkCase(
                    word = target,
                    locale = "de",
                    layout = "qwertz",
                    secondaryLocales = listOf("en"),
                    previousWord = prev,
                    previousTwoWord = prev2,
                    offlinePack = germanPackForBilingual,
                    category = "BI_EN_ctx_on_DE"
                )
            )
        }

        // 7. Bilingual: DE words swiped on EN QWERTY layout
        val deOnEn = listOf(
            "hallo", "danke", "bitte", "heute", "morgen", "gestern", "immer", "vielleicht",
            "natürlich", "über", "schön", "wochenende", "nachricht", "termin", "freund", "arbeit",
            "kaffee", "wasser", "zusammen", "fertig", "wichtig", "richtig", "zurück", "unterwegs",
            "hoffentlich", "schicken", "schreiben", "verstehen", "speichern", "wirklich", "trotzdem", "deshalb",
            "einfach", "schnell", "möchte", "können", "müssen", "problem", "projekt", "telefon"
        )
        deOnEn.forEach {
            add(BenchmarkCase(it, locale = "en", layout = "qwerty", secondaryLocales = listOf("de"), category = "BI_DE_on_EN"))
        }

        // 8. Bilingual: FR on DE and ES on EN
        val frOnDe = listOf("bonjour", "merci", "demain", "toujours", "maintenant", "travail", "maison", "famille", "beaucoup", "clavier")
        frOnDe.forEach {
            add(BenchmarkCase(it, locale = "de", layout = "qwertz", secondaryLocales = listOf("fr"), category = "BI_FR_on_DE"))
        }
        val esOnEn = listOf("hola", "gracias", "siempre", "trabajo", "casa", "mensaje", "amigo", "familia", "problema", "teclado")
        esOnEn.forEach {
            add(BenchmarkCase(it, locale = "en", layout = "qwerty", secondaryLocales = listOf("es"), category = "BI_ES_on_EN"))
        }
    }

    private fun evaluate(corpus: List<BenchmarkCase>, jitterPx: Float = 0f, seed: Int = 42): Pair<Double, Double> {
        val rng = if (jitterPx > 0f) Random(seed) else null
        val stats = linkedMapOf<String, IntArray>() // [total, top1, top3]
        val misses = mutableListOf<String>()

        var total = 0
        var top1 = 0
        var top3 = 0

        for (c in corpus) {
            val centers = centersFor(c.layout, c.useDirectUmlauts)
            val points = syntheticGesture(c.word, centers, rng, jitterPx)
            if (points.size < 2) continue

            val candidates = SwipeGestureDecoder.decodeSwipe(
                points = points,
                keyCenters = centers,
                locale = c.locale,
                previousWord = c.previousWord,
                secondaryLocales = c.secondaryLocales,
                offlinePack = c.offlinePack,
                previousTwoWord = c.previousTwoWord
            )
            val isTop1 = candidates.firstOrNull()?.equals(c.word, ignoreCase = true) == true
            val isTop3 = candidates.any { it.equals(c.word, ignoreCase = true) }

            val bucket = stats.getOrPut(c.category) { IntArray(3) }
            bucket[0]++
            total++
            if (isTop1) {
                bucket[1]++
                top1++
            }
            if (isTop3) {
                bucket[2]++
                top3++
            }
            if (!isTop1) {
                val tag = if (isTop3) "TOP3_ONLY" else "MISS"
                misses += "[$tag] ${c.category} '${c.word}' (prev=${c.previousWord}) -> $candidates"
            }
        }

        val label = if (jitterPx > 0f) "jitter=${jitterPx}px" else "clean"
        println("=== SwipeGestureDecoder Benchmark ($label, N=$total) ===")
        for ((cat, arr) in stats) {
            val t = arr[0]
            val p1 = 100.0 * arr[1] / t
            val p3 = 100.0 * arr[2] / t
            println(String.format("  %-18s N=%3d  Top-1=%5.1f%% (%d/%d)  Top-3=%5.1f%% (%d/%d)", cat, t, p1, arr[1], t, p3, arr[2], t))
        }
        val overall1 = 100.0 * top1 / total
        val overall3 = 100.0 * top3 / total
        println(String.format("  %-18s N=%3d  Top-1=%5.1f%% (%d/%d)  Top-3=%5.1f%% (%d/%d)", "OVERALL", total, overall1, top1, total, overall3, top3, total))
        if (misses.isNotEmpty()) {
            println("  Non-Top-1 (${misses.size}):")
            misses.forEach { println("    $it") }
        }
        return overall1 to overall3
    }

    @Test
    fun benchmarkCleanMultilingualAndBilingualSwipes() {
        val corpus = buildCorpus()
        assertTrue("Benchmark corpus must have >= 100 words, got ${corpus.size}", corpus.size >= 100)

        // Sanity check: every word in the corpus must exist in its target vocabulary.
        for (c in corpus) {
            val targetLang = if (c.secondaryLocales.isNotEmpty()) c.secondaryLocales.first() else c.locale
            val vocab = LanguageVocabularies.indexFor(targetLang).lowerToCanonical
            assertTrue(
                "Word '${c.word}' missing from vocabulary '$targetLang' (category=${c.category})",
                vocab.containsKey(c.word.lowercase())
            )
        }

        val (top1Pct, top3Pct) = evaluate(corpus, jitterPx = 0f)
        assertTrue(
            String.format("Target Top-1 >= 90.0%%, got %.2f%%", top1Pct),
            top1Pct >= 90.0
        )
        assertTrue(
            String.format("Target Top-3 >= 97.0%%, got %.2f%%", top3Pct),
            top3Pct >= 97.0
        )
    }

    @Test
    fun benchmarkNoisyJitteredSwipes() {
        val corpus = buildCorpus()
        val (top1Pct, top3Pct) = evaluate(corpus, jitterPx = 22f, seed = 2026)
        // Report-only floor for synthetic jittered gestures; strict 90/97 target is on clean benchmark.
        assertTrue(String.format("Jittered Top-1 collapsed: %.2f%%", top1Pct), top1Pct >= 80.0)
        assertTrue(String.format("Jittered Top-3 collapsed: %.2f%%", top3Pct), top3Pct >= 90.0)
    }
}
