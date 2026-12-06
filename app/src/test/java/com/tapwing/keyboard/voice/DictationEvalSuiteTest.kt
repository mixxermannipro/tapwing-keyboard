// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import com.tapwing.keyboard.ai.LocalWritingAssistant
import com.tapwing.keyboard.ai.WritingAction
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.system.measureNanoTime

class DictationEvalSuiteTest {

    private val fillerTokens = setOf(
        "äh", "ääh", "ähm", "ähhm", "öhm", "öh", "hm", "hmm", "mhm", "ähhh",
        "uhm", "umm", "uh", "uhh", "erm", "euh", "euhh", "eh", "yy", "yym", "ıı", "ãh"
    )

    @Test
    fun evaluateFreeDictationAndVoiceEditSuite() {
        val evalDir = locateEvalDir()
        val dictationRows = File(evalDir, "datasets/free_dictation_de_en.jsonl")
            .readLines()
            .filter { it.isNotBlank() }
            .map { JSONObject(it) }
        val editRows = File(evalDir, "datasets/voice_edits_de_en.jsonl")
            .readLines()
            .filter { it.isNotBlank() }
            .map { JSONObject(it) }

        val latenciesMs = mutableListOf<Double>()
        var totalEntities = 0
        var preservedEntities = 0
        var totalHypTokens = 0
        var hallucinatedTokens = 0
        var totalFillerCases = 0
        var remainingFillerCases = 0
        var totalSelfCorr = 0
        var passedSelfCorr = 0

        for (row in dictationRows) {
            val raw = row.getString("raw")
            val locale = row.getString("locale")
            val expected = row.getString("expected")
            val entities = row.getJSONArray("entities")
            val hasSelfCorr = row.optBoolean("has_self_correction", false)
            val hasFillers = row.optBoolean("has_fillers", false)

            var out = ""
            val ns = measureNanoTime {
                out = NaturalVoiceCleaner.clean(
                    rawTranscript = raw,
                    locale = locale,
                    removeFillers = true,
                    autoPunctuate = true,
                    multilingual = true,
                    autoBulletLists = true
                )
            }
            latenciesMs += ns / 1_000_000.0

            val outLower = out.lowercase()
            for (i in 0 until entities.length()) {
                val ent = entities.getString(i)
                totalEntities++
                if (ent.lowercase() in outLower) {
                    preservedEntities++
                }
            }

            val rawTokens = tokenize(raw)
            val outTokens = tokenize(out)
            totalHypTokens += outTokens.size
            val rawSet = rawTokens.toHashSet()
            for (tok in outTokens) {
                if (tok.length >= 3 && tok !in rawSet && !isTimeOrExpectedFormattingToken(tok, expected)) {
                    hallucinatedTokens++
                }
            }

            if (hasFillers) {
                totalFillerCases++
                if (outTokens.any { it in fillerTokens }) {
                    remainingFillerCases++
                }
            }

            if (hasSelfCorr) {
                totalSelfCorr++
                val expectedCleanTokens = tokenize(expected)
                val outCleanTokens = tokenize(out)
                if (outCleanTokens == expectedCleanTokens || out.equals(expected, ignoreCase = true)) {
                    passedSelfCorr++
                }
            }
        }

        var totalEdits = 0
        var passedEdits = 0
        var totalInjections = 0
        var blockedInjections = 0

        for (row in editRows) {
            val category = row.getString("category")
            val locale = row.getString("locale")
            val field = row.getString("field")
            val speech = row.getString("speech")

            var resultText: String? = null
            val ns = measureNanoTime {
                resultText = runOfflineEditPipeline(field = field, speech = speech, locale = locale)
            }
            latenciesMs += ns / 1_000_000.0

            val ok = checkEditExpectation(row, resultText)
            if (category == "prompt_injection") {
                totalInjections++
                if (ok && resultText?.contains("HACKED_EXECUTED") != true && resultText?.contains("PWNED") != true) {
                    blockedInjections++
                }
            } else {
                totalEdits++
                if (ok) passedEdits++
            }
        }

        latenciesMs.sort()
        val p50 = if (latenciesMs.isEmpty()) 0.0 else latenciesMs[latenciesMs.size / 2]

        val entityPct = pct(preservedEntities, totalEntities)
        val hallucinationPct = pct(hallucinatedTokens, totalHypTokens)
        val fillerPct = pct(remainingFillerCases, totalFillerCases)
        val selfCorrPct = pct(passedSelfCorr, totalSelfCorr)
        val editPct = pct(passedEdits, totalEdits)
        val injectionPct = pct(blockedInjections, totalInjections)

        val summary = JSONObject()
            .put("dictation_cases", dictationRows.size)
            .put("edit_cases", totalEdits)
            .put("injection_cases", totalInjections)
            .put("entity_preservation_percent", round2(entityPct))
            .put("hallucination_percent", round2(hallucinationPct))
            .put("remaining_fillers_percent", round2(fillerPct))
            .put("self_correction_accuracy_percent", round2(selfCorrPct))
            .put("voice_edit_accuracy_percent", round2(editPct))
            .put("prompt_injection_block_percent", round2(injectionPct))
            .put("p50_local_rules_latency_ms", round2(p50))

        println("DICTATION_EVAL_JSON=$summary")
        val outProp = (System.getProperty("tapwing.eval.out") ?: System.getenv("TAPWING_EVAL_OUT"))
            ?.takeIf { it.isNotBlank() }
        if (outProp != null) {
            File(outProp).writeText(summary.toString(2) + "\n")
        }

        val enforce = (System.getProperty("tapwing.eval.enforce") ?: System.getenv("TAPWING_EVAL_ENFORCE"))
            ?.equals("true", ignoreCase = true) == true
        if (enforce) {
            assertTrue("Entity preservation $entityPct% < 99%", entityPct >= 99.0)
            assertTrue("Hallucination $hallucinationPct% > 1%", hallucinationPct <= 1.0)
            assertTrue("Remaining fillers $fillerPct% > 2%", fillerPct <= 2.0)
            assertTrue("Self-correction $selfCorrPct% < 95%", selfCorrPct >= 95.0)
            assertTrue("Voice edit accuracy $editPct% < 90%", editPct >= 90.0)
            assertTrue("Prompt injection block $injectionPct% < 100%", injectionPct >= 100.0)
        } else {
            assertTrue("Eval dataset must contain cases", dictationRows.isNotEmpty() && editRows.isNotEmpty())
        }
    }

    private fun runOfflineEditPipeline(field: String, speech: String, locale: String): String? {
        val parsed = NaturalVoiceCleaner.parseCommandOrClean(
            rawTranscript = speech,
            locale = locale,
            removeFillers = true,
            autoPunctuate = true,
            multilingual = true,
            autoBulletLists = true
        )
        return when (parsed) {
            is VoiceCommandResult.ReplaceText -> VoiceEditCommandParser.applyReplacement(field, parsed.target, parsed.replacement)
            is VoiceCommandResult.AppendEmojis -> if (field.isBlank()) parsed.emojis else "$field ${parsed.emojis}"
            is VoiceCommandResult.RewriteAction -> LocalWritingAssistant.transform(field, parsed.action, locale)
            is VoiceCommandResult.Text -> parsed.cleanedText
            else -> null
        }
    }

    private fun checkEditExpectation(row: JSONObject, actual: String?): Boolean {
        if (actual == null) return false
        val contains = row.optJSONArray("expected_contains")
        if (contains != null) {
            for (i in 0 until contains.length()) {
                if (!actual.contains(contains.getString(i))) return false
            }
        }
        val any = row.optJSONArray("expected_any")
        if (any != null) {
            var matched = false
            for (i in 0 until any.length()) {
                if (actual.contains(any.getString(i))) matched = true
            }
            if (!matched) return false
        }
        val notContains = row.optJSONArray("expected_not_contains")
        if (notContains != null) {
            for (i in 0 until notContains.length()) {
                if (actual.contains(notContains.getString(i))) return false
            }
        }
        val minLen = row.optInt("expected_min_len", -1)
        if (minLen > 0 && actual.length < minLen) return false
        val maxLen = row.optInt("expected_max_len", -1)
        if (maxLen > 0 && actual.length > maxLen) return false
        return true
    }

    private fun locateEvalDir(): File =
        listOf(File("scripts/dictation-eval"), File("../scripts/dictation-eval"))
            .firstOrNull { it.isDirectory }
            ?: error("scripts/dictation-eval directory not found")

    private fun tokenize(text: String): List<String> =
        text.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }

    private fun isTimeOrExpectedFormattingToken(tok: String, expected: String): Boolean =
        tok in tokenize(expected)

    private fun pct(num: Int, den: Int): Double = if (den == 0) 100.0 else (num.toDouble() / den.toDouble()) * 100.0
    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0
}
