// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.VoiceDictationMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Raw-vs-cleaned dictation benchmark (2026-12-15 reliability audit).
 *
 * Measures the two stages separately on simulated ASR raw hypotheses
 * (`benchmark-corpus.json`): WER of the raw hypothesis against the reference,
 * and WER after [NaturalVoiceCleaner.cleanForMode]. Proper-noun hit rate is
 * reported per stage and category. Acoustic ASR engines (Sherpa/Whisper/
 * Audio-LLM/Cloud) are device-only and are NOT exercised here; the synthetic
 * WAV fixtures in `corpus.json` are verified decodable by
 * `DictationErrorAndFidelityTest`. See docs/dictation-benchmark.md.
 */
class DictationRawVsCleanedBenchmarkTest {

    private data class Case(
        val id: String,
        val category: String,
        val locale: String,
        val dialectProfile: DialectProfile,
        val reference: String,
        val raw: String,
        val properNouns: List<String>,
        val multilingual: Boolean,
    )

    private fun loadCases(): List<Case> {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("dictation/benchmark-corpus.json")
        ) { "Missing dictation/benchmark-corpus.json test resource" }
        val root = JSONObject(stream.bufferedReader().readText())
        val arr = root.getJSONArray("cases")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val nouns = o.optJSONArray("properNouns")
            Case(
                id = o.getString("id"),
                category = o.getString("category"),
                locale = o.getString("locale"),
                dialectProfile = o.optString("dialectProfile", "STANDARD")
                    .let { DialectProfile.valueOf(it) },
                reference = o.getString("reference"),
                raw = o.getString("raw"),
                properNouns = (0 until (nouns?.length() ?: 0)).map { nouns!!.getString(it) },
                multilingual = o.optBoolean("multilingual", false),
            )
        }
    }

    @Test
    fun rawVersusCleanedBenchmarkSeparatesStages() {
        val cases = loadCases()
        assertTrue("expected >= 15 benchmark cases, got ${cases.size}", cases.size >= 15)
        assertTrue("need DE cases", cases.any { it.locale.startsWith("de") })
        assertTrue("need EN cases", cases.any { it.locale.startsWith("en") })
        assertTrue("need dialect cases", cases.any { it.category == "dialect" })

        data class Row(
            val case: Case,
            val rawWer: Double,
            val cleanedWer: Double,
            val verbatimWer: Double,
            val standardWer: Double?,
        )

        val rows = mutableListOf<Row>()
        val nounPairsRaw = mutableListOf<Pair<String, List<String>>>()
        val nounPairsCleaned = mutableListOf<Pair<String, List<String>>>()
        val nounPairsConcise = mutableListOf<Pair<String, List<String>>>()

        for (c in cases) {
            val rawWer = DictationFidelityGuard.wordErrorRate(c.reference, c.raw)
            val cleaned = NaturalVoiceCleaner.cleanForMode(
                c.raw, c.locale, VoiceDictationMode.NATURAL_CLEANUP,
                dialectProfile = c.dialectProfile, multilingual = c.multilingual,
            )
            val cleanedWer = DictationFidelityGuard.wordErrorRate(c.reference, cleaned)
            val verbatim = NaturalVoiceCleaner.cleanForMode(
                c.raw, c.locale, VoiceDictationMode.VERBATIM,
                dialectProfile = c.dialectProfile, multilingual = c.multilingual,
            )
            assertEquals("VERBATIM must pass raw through (${c.id})", c.raw.trim(), verbatim)
            val verbatimWer = DictationFidelityGuard.wordErrorRate(c.reference, verbatim)
            // Dialect before/after: STANDARD profile cleaning vs. dialect profile cleaning.
            val standardWer = if (c.category == "dialect") {
                val std = NaturalVoiceCleaner.cleanForMode(
                    c.raw, c.locale, VoiceDictationMode.NATURAL_CLEANUP,
                    dialectProfile = DialectProfile.STANDARD,
                )
                DictationFidelityGuard.wordErrorRate(c.reference, std)
            } else {
                null
            }
            val concise = NaturalVoiceCleaner.cleanForMode(
                c.raw, c.locale, VoiceDictationMode.CONCISE,
                dialectProfile = c.dialectProfile, multilingual = c.multilingual,
            )
            rows += Row(c, rawWer, cleanedWer, verbatimWer, standardWer)
            if (c.properNouns.isNotEmpty()) {
                nounPairsRaw += c.raw to c.properNouns
                nounPairsCleaned += cleaned to c.properNouns
                nounPairsConcise += concise to c.properNouns
            }
            println(
                "BENCH ${c.id} cat=${c.category} rawWER=%.3f cleanedWER=%.3f standardWER=%s cleaned=%s"
                    .format(rawWer, cleanedWer, standardWer?.let { "%.3f".format(it) } ?: "-", cleaned)
            )
        }

        val avgRaw = rows.map { it.rawWer }.average()
        val avgCleaned = rows.map { it.cleanedWer }.average()
        val nounRaw = DictationFidelityGuard.properNounHitRate(nounPairsRaw)
        val nounCleaned = DictationFidelityGuard.properNounHitRate(nounPairsCleaned)
        val nounConcise = DictationFidelityGuard.properNounHitRate(nounPairsConcise)
        println(
            ("BENCH SUMMARY cases=${rows.size} avgRawWER=%.3f avgCleanedWER=%.3f " +
                "nounRaw=%.3f nounCleaned=%.3f nounConcise=%.3f")
                .format(avgRaw, avgCleaned, nounRaw, nounCleaned, nounConcise)
        )
        for ((category, catRows) in rows.groupBy { it.case.category }) {
            println(
                "BENCH CATEGORY $category n=${catRows.size} " +
                    "rawWER=%.3f cleanedWER=%.3f".format(
                        catRows.map { it.rawWer }.average(),
                        catRows.map { it.cleanedWer }.average(),
                    )
            )
        }

        // Stage separation: cleanup must improve WER overall and never lose names.
        // Thresholds measured 2026-12-15 on this corpus: avgRawWER=0.353,
        // avgCleanedWER=0.082. Limits keep headroom but fail on real regressions.
        assertTrue(
            "cleaned WER ($avgCleaned) must be below raw WER ($avgRaw)",
            avgCleaned < avgRaw,
        )
        assertTrue(
            "avg cleaned WER $avgCleaned above 0.12 budget (raw=$avgRaw)",
            avgCleaned <= 0.12,
        )
        assertTrue(
            "cleanup must cut WER by >= 0.15 absolute (raw=$avgRaw cleaned=$avgCleaned)",
            avgRaw - avgCleaned >= 0.15,
        )
        // No category may get worse through cleanup (misheard-name and
        // code-switching cases are expected to stay equal, not improve).
        for ((category, catRows) in rows.groupBy { it.case.category }) {
            val catRaw = catRows.map { it.rawWer }.average()
            val catCleaned = catRows.map { it.cleanedWer }.average()
            assertTrue(
                "category $category regressed: raw=$catRaw cleaned=$catCleaned",
                catCleaned <= catRaw + 1e-9,
            )
        }
        assertTrue(
            "proper-noun hit rate cleaned=$nounCleaned below 0.70 floor",
            nounCleaned >= 0.70,
        )
        assertTrue(
            "cleanup must not lose proper nouns (raw=$nounRaw cleaned=$nounCleaned)",
            nounCleaned >= nounRaw,
        )
        assertTrue(
            "CONCISE must not lose proper nouns vs NATURAL (natural=$nounCleaned concise=$nounConcise)",
            nounConcise >= nounCleaned,
        )
        // Misheard-name cases: cleaner must not hallucinate a correction.
        for ((id, noun) in listOf("de_name_misheard_mandel" to "Manuel", "en_name_misheard_kovalski" to "Kowalski")) {
            val c = cases.single { it.id == id }
            val cleaned = NaturalVoiceCleaner.cleanForMode(
                c.raw, c.locale, VoiceDictationMode.NATURAL_CLEANUP,
                dialectProfile = c.dialectProfile, multilingual = c.multilingual,
            )
            assertTrue(
                "$id: cleaner invented '$noun' from misheard raw '${c.raw}'",
                !cleaned.split(Regex("[^\\p{L}]+")).contains(noun),
            )
        }
        // Dialect normalization must beat STANDARD cleaning on dialect cases.
        val dialectRows = rows.filter { it.case.category == "dialect" }
        val avgStandard = dialectRows.mapNotNull { it.standardWer }.average()
        val avgDialect = dialectRows.map { it.cleanedWer }.average()
        assertTrue(
            "dialect profile WER ($avgDialect) must beat STANDARD ($avgStandard) on dialect cases",
            avgDialect < avgStandard,
        )
        assertTrue(
            "dialect cleaned WER $avgDialect above 0.30 budget (measured 0.196)",
            avgDialect <= 0.30,
        )
    }
}
