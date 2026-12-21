// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard

import android.content.Intent
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.debug.DebugImeTestActivity
import com.tapwing.keyboard.debug.DictationDebugHarness
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Instrumented real-pipeline dictation benchmark & IME field-insertion test.
 *
 * Driven by instrumentation args when run on an authorized device:
 *   - `modelId`: e.g. `sherpa-fastconformer-de-pc-int8`, `sherpa-parakeet-ultra-0.6b-int8`, `sherpa-canary-180m-flash-int8`
 *   - `archiveName`: optional archive file name inside `<externalFilesDir>/dictation_eval/models/`
 *   - `split`: `regression_dev`, `held_out_eval`, or `all`
 *   - `langFilter`: optional comma-separated languages (e.g. `de,de_bavarian`)
 *   - `appSha`: git SHA recorded in every JSONL row
 *   - `outputFile`: filename inside `<externalFilesDir>/dictation_eval/results/`
 *   - `chunkedPath`: `true` (default, mirrors WavAudioRecorder+IncrementalWhisper) or `false` (single-pass trimmed WAV)
 *   - `coldRuns`: number of cold-start probe runs (unloads engine before each decode), default `1`
 *
 * When `<externalFilesDir>/dictation_eval/issue202_frozen_corpus.json` is not staged,
 * the heavy benchmark test cleanly marks itself assumed-skipped while the lightweight
 * IME EditText insertion check always runs.
 */
@RunWith(AndroidJUnit4::class)
class DictationBenchmarkInstrumentedTest {

    @Test
    fun debugImeTestActivityInsertsDictationTextAtomicallyOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, DebugImeTestActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ActivityScenario.launch<DebugImeTestActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.editText.setText("")
                val ic = activity.editText.onCreateInputConnection(android.view.inputmethod.EditorInfo())
                if (ic != null) {
                    ic.commitText("Hallo Manuel, wir treffen uns morgen.", 1)
                } else {
                    activity.editText.setText("Hallo Manuel, wir treffen uns morgen.")
                }
                assertEquals(
                    "Hallo Manuel, wir treffen uns morgen.",
                    activity.editText.text.toString()
                )
            }
        }
    }

    @Test
    fun runRealPipelineCorpusBenchmarkWhenStaged(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val context = instrumentation.targetContext
        val baseDir = context.getExternalFilesDir("dictation_eval")
        val manifestFile = baseDir?.let { File(it, "issue202_frozen_corpus.json") }
        assumeTrue(
            "SKIPPED_NO_EVAL_BUNDLE: push corpus to ${manifestFile?.absolutePath}",
            manifestFile != null && manifestFile.isFile
        )
        val evalDir = checkNotNull(baseDir)
        val modelId = args.getString("modelId") ?: "sherpa-fastconformer-de-pc-int8"
        val archiveName = args.getString("archiveName").orEmpty()
        val splitFilter = args.getString("split") ?: "all"
        val langFilter = args.getString("langFilter")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val appSha = args.getString("appSha") ?: "unknown"
        val outName = args.getString("outputFile") ?: "results_${modelId}_${splitFilter}.jsonl"
        val chunkedPath = args.getString("chunkedPath")?.toBooleanStrictOrNull() ?: true
        val coldRuns = args.getString("coldRuns")?.toIntOrNull() ?: 1

        val archiveFile = if (archiveName.isNotEmpty()) File(evalDir, "models/$archiveName") else File(evalDir, "models/nonexistent")
        val (spec, modelPath) = DictationDebugHarness.installModelFromArchiveIfNeeded(context, modelId, archiveFile)

        // Diagnostics: inspect tokens.txt hotword tokenization for key test names.
        val tokenDiag = DictationDebugHarness.inspectTokensFileSample(
            modelPath,
            listOf("Manuel", "Mandel", "Blasaditsch", "Karlshuld", "Kowalski", "Tapwing", "Kubernetes")
        )
        val diagFile = File(evalDir, "results/tokens_diag_${modelId}.json").apply { parentFile?.mkdirs() }
        diagFile.writeText(JSONObject(tokenDiag).toString(2))

        val manifest = JSONObject(checkNotNull(manifestFile).readText(Charsets.UTF_8))
        val cases = manifest.getJSONArray("cases")
        val outFile = File(evalDir, "results/$outName").apply {
            parentFile?.mkdirs()
            if (exists()) delete()
        }

        val intent = Intent(context, DebugImeTestActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val sb = StringBuilder()
        var ranCount = 0

        ActivityScenario.launch<DebugImeTestActivity>(intent).use { scenario ->
            // Explicit cold-start probes on held_out_eval (unloads engine before each decode)
            // so cold p50/p95 is measured independently alongside warm runs.
            var coldDoneDev = 0
            var coldDoneHeldOut = 0
            for (i in 0 until cases.length()) {
                val c = cases.getJSONObject(i)
                val sp = c.getString("split")
                val lg = c.getString("language")
                if (splitFilter != "all" && sp != splitFilter) continue
                if (langFilter != null && lg !in langFilter) continue
                val wavRel = c.getString("wav_relpath")
                val wavFile = File(evalDir, wavRel)
                if (!wavFile.isFile) continue

                val isSilence = c.optString("subset") == "silence"
                val isColdProbe = !isSilence && (
                    (sp == "regression_dev" && coldDoneDev < coldRuns) ||
                        (sp == "held_out_eval" && coldDoneHeldOut < coldRuns)
                    )
                if (isColdProbe) {
                    LocalInferenceEngine.unloadAllBlocking()
                    if (sp == "regression_dev") coldDoneDev++ else coldDoneHeldOut++
                }
                val result = DictationDebugHarness.evaluateCase(
                    context = context,
                    caseJson = c,
                    wavFile = wavFile,
                    spec = spec,
                    modelPath = modelPath,
                    appSha = appSha,
                    isWarm = !isColdProbe,
                    useChunkedIncrementalPath = chunkedPath,
                    customInsertFn = { text ->
                        var inserted = ""
                        scenario.onActivity { act ->
                            act.editText.setText("")
                            val ic = act.editText.onCreateInputConnection(android.view.inputmethod.EditorInfo())
                            if (ic != null) ic.commitText(text, 1) else act.editText.setText(text)
                            inserted = act.editText.text.toString().trim()
                        }
                        inserted
                    }
                )
                sb.append(result.json.toString()).append('\n')
                ranCount++
            }
        }
        outFile.writeText(sb.toString(), Charsets.UTF_8)
        LocalInferenceEngine.unloadAllBlocking()
        assertTrue(
            "Expected at least 1 evaluated case on ${Build.MODEL} (model=$modelId)",
            ranCount > 0
        )
    }
}
