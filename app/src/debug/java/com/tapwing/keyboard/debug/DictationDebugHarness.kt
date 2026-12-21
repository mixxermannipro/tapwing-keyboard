// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.debug

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.tapwing.keyboard.ai.DownloadIntegrityVerifier
import com.tapwing.keyboard.ai.LocalInferenceEngine
import com.tapwing.keyboard.ai.LocalModelCatalog
import com.tapwing.keyboard.ai.LocalModelKind
import com.tapwing.keyboard.ai.LocalModelManager
import com.tapwing.keyboard.ai.LocalModelSpec
import com.tapwing.keyboard.ai.SherpaOnnxEngine
import com.tapwing.keyboard.ai.TarBz2Extractor
import com.tapwing.keyboard.data.DialectProfile
import com.tapwing.keyboard.data.KeyboardLocales
import com.tapwing.keyboard.data.VoiceDictationMode
import com.tapwing.keyboard.dictionary.AdaptiveDictionaryStore
import com.tapwing.keyboard.stt.SttVocabularySelector
import com.tapwing.keyboard.voice.AdaptiveSpeechDetector
import com.tapwing.keyboard.voice.AtomicVoiceCommitFormatter
import com.tapwing.keyboard.voice.AudioSignalProcessor
import com.tapwing.keyboard.voice.DictationFidelityGuard
import com.tapwing.keyboard.voice.IncrementalWhisper
import com.tapwing.keyboard.voice.NaturalVoiceCleaner
import com.tapwing.keyboard.voice.SpeechChunkBoundaries
import com.tapwing.keyboard.voice.VoiceCaptureTranscriber
import com.tapwing.keyboard.voice.WavHeaderUtil
import com.tapwing.keyboard.voice.WavRecordingResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Debug-only evaluation runner that drives Tapwing's REAL production dictation classes
 * end-to-end on 16 kHz mono WAV fixtures, logging every pipeline stage separately:
 *   1. Stage VAD / silence / trimming (`AdaptiveSpeechDetector`, `SpeechChunkBoundaries`, `WavRecordingResult`)
 *   2. Stage Raw segments (actual `SherpaOnnxEngine` / `LocalInferenceEngine` decode)
 *   3. Stage Merged (`IncrementalWhisper.joinTranscriptSegments`)
 *   4. Stage Rule-cleaned (`NaturalVoiceCleaner.cleanForMode` + real `AdaptiveDictionaryStore`)
 *   5. Stage Fidelity fallback (`DictationFidelityGuard.selectSafeCleanupForMode`)
 *   6. Stage Inserted (`AtomicVoiceCommitFormatter.formatForInsertion`)
 *
 * Strictly excluded from Release builds (lives under `app/src/debug/`).
 */
object DictationDebugHarness {

    private const val SAMPLE_RATE = 16_000
    private const val PCM_BYTES_PER_SECOND = SAMPLE_RATE * 2L
    private const val READ_CHUNK_SAMPLES = SAMPLE_RATE / 20 // matches WavAudioRecorder.READ_CHUNK_SAMPLES
    private const val EDGE_PADDING_BYTES = PCM_BYTES_PER_SECOND * 3 / 10

    data class StageResult(
        val json: JSONObject
    )

    /**
     * Installs a local model archive (already verified on host or verified here via SHA-256)
     * into `com.tapwing.keyboard.debug`'s private `noBackupFilesDir/tapwing_models/`.
     */
    fun installModelFromArchiveIfNeeded(
        context: Context,
        modelId: String,
        archiveFile: File
    ): Pair<LocalModelSpec, File> {
        val spec = requireNotNull(LocalModelCatalog.findById(modelId)) { "Unknown model: $modelId" }
        val mgr = LocalModelManager.getInstance(context)
        mgr.installedModelFile(modelId)?.let { return spec to it }
        require(archiveFile.isFile) { "Archive missing: ${archiveFile.absolutePath}" }
        DownloadIntegrityVerifier.verify(archiveFile, spec.exactSizeBytes, spec.sha256).getOrThrow()
        val target = mgr.modelFileFor(spec)
        if (spec.kind.isSherpa) {
            if (target.exists()) target.deleteRecursively()
            target.mkdirs()
            TarBz2Extractor.extract(archiveFile, target)
            require(LocalModelManager.hasValidSherpaInstallation(spec, target)) {
                "Extracted Sherpa model incomplete for $modelId"
            }
        } else {
            target.parentFile?.mkdirs()
            archiveFile.copyTo(target, overwrite = true)
        }
        mgr.refreshStates()
        return spec to target
    }

    /**
     * Runs one 16 kHz mono WAV fixture through the real Tapwing pipeline (simulating live
     * chunking identically to `WavAudioRecorder` + `IncrementalWhisper`, then decoding through
     * the real `SherpaOnnxEngine` / `LocalInferenceEngine`).
     */
    suspend fun evaluateCase(
        context: Context,
        caseJson: JSONObject,
        wavFile: File,
        spec: LocalModelSpec,
        modelPath: File,
        appSha: String,
        isWarm: Boolean,
        voiceMode: VoiceDictationMode = VoiceDictationMode.NATURAL_CLEANUP,
        useChunkedIncrementalPath: Boolean = true,
        customInsertFn: ((String) -> String)? = null
    ): StageResult = withContext(Dispatchers.IO) {
        val id = caseJson.getString("id")
        val locale = caseJson.getString("locale")
        val multilingual = caseJson.optBoolean("multilingual", false)
        val dialect = runCatching {
            DialectProfile.valueOf(caseJson.optString("dialect_profile", "STANDARD"))
        }.getOrDefault(DialectProfile.STANDARD)
        val dictArr = caseJson.optJSONArray("dictionary_terms") ?: JSONArray()
        val dictTerms = (0 until dictArr.length()).mapNotNull { dictArr.optString(it).takeIf(String::isNotBlank) }

        val out = JSONObject().apply {
            put("id", id)
            put("split", caseJson.optString("split"))
            put("language", caseJson.optString("language"))
            put("locale", locale)
            put("multilingual", multilingual)
            put("dialect_profile", dialect.name)
            put("audio_source", caseJson.optString("audio_source"))
            put("app_sha", appSha)
            put("device_class", Build.MODEL.replace(' ', '_'))
            put("android_release", Build.VERSION.RELEASE)
            put("android_sdk", Build.VERSION.SDK_INT)
            put("selected_model", spec.id)
            put("active_model", spec.id)
            put("warm", isWarm)
            put("voice_mode", voiceMode.name)
            put("chunked_path", useChunkedIncrementalPath)
            put("dictionary_terms", dictArr)
        }

        val tempDir = File(context.cacheDir, "eval_tmp_${id}_${System.nanoTime()}").apply { mkdirs() }
        val dictFile = File(tempDir, "dict.json")
        try {
            if (!wavFile.isFile || wavFile.length() <= 44L) {
                out.put("failed", true).put("error", "missing_or_empty_wav")
                return@withContext StageResult(out)
            }

            // Stage 1: Exact WavAudioRecorder VAD + chunk boundary replay using true RIFF `data` chunk
            val rawBytes = wavFile.readBytes()
            val (dataOffset, pcmLen) = AudioSignalProcessor.findWavDataChunk(rawBytes)
                ?: run {
                    out.put("failed", true).put("error", "invalid_wav_no_data_chunk")
                    return@withContext StageResult(out)
                }
            val vad = AdaptiveSpeechDetector()
            val softSec = if (spec.kind.isSherpa) 14 else 16
            val hardSec = if (spec.kind.isSherpa) 18 else 24
            val boundaries = SpeechChunkBoundaries(softMaxSeconds = softSec, hardMaxSeconds = hardSec)
            val chunkRanges = mutableListOf<LongRange>()
            var peak = 0
            var firstActivity = -1L
            var lastActivityEnd = 0L
            var voicedFrames = 0
            var totalBytes = 0L
            val chunkByteLen = READ_CHUNK_SAMPLES * 2
            while (totalBytes < pcmLen) {
                val count = minOf(chunkByteLen, pcmLen - totalBytes.toInt())
                val samples = count / 2
                var sumSq = 0.0
                var framePeak = 0
                var zc = 0
                var prevS = 0
                for (i in 0 until samples) {
                    val idx = dataOffset + totalBytes.toInt() + i * 2
                    val s = ((rawBytes[idx].toInt() and 0xFF) or (rawBytes[idx + 1].toInt() shl 8)).toShort().toInt()
                    val a = abs(s)
                    if (a > framePeak) framePeak = a
                    sumSq += s.toDouble() * s
                    if (i > 0 && ((s >= 0 && prevS < 0) || (s < 0 && prevS >= 0))) zc++
                    prevS = s
                }
                if (framePeak > peak) peak = framePeak
                val rms = sqrt(sumSq / maxOf(1, samples)).coerceAtLeast(1.0)
                val zcr = if (samples > 1) zc.toDouble() / (samples - 1) else 0.0
                val voiced = vad.observe(rms, zcr)
                val hasSignal = vad.hasSignal(framePeak)
                if (voiced) {
                    voicedFrames++
                    if (firstActivity < 0) firstActivity = totalBytes
                    lastActivityEnd = totalBytes + count
                }
                totalBytes += count
                boundaries.observe(totalBytes, voiced = voiced, decoderReady = true, hasSignal = hasSignal)?.let {
                    chunkRanges += it
                }
            }
            boundaries.tail(totalBytes)?.let { chunkRanges += it }

            val trimmedStart: Long
            val trimmedEnd: Long
            if (firstActivity >= 0) {
                trimmedStart = (firstActivity - EDGE_PADDING_BYTES).coerceAtLeast(0L)
                trimmedEnd = (lastActivityEnd + EDGE_PADDING_BYTES).coerceAtMost(totalBytes)
            } else {
                trimmedStart = 0L
                trimmedEnd = totalBytes
            }
            val trimmedLen = (trimmedEnd - trimmedStart).coerceAtLeast(0L)
            val durationMs = trimmedLen * 1000L / PCM_BYTES_PER_SECOND
            val recordingResult = WavRecordingResult(
                file = wavFile,
                durationMs = durationMs,
                peakSampleAbs = peak,
                totalPcmBytes = trimmedLen,
                voicedFrames = voicedFrames
            )
            // Use the exact production capture rejection gate shared with TapwingVoiceController.
            val captureRejected = recordingResult.shouldRejectCapture()
            val vadInfo = JSONObject()
                .put("raw_duration_ms", totalBytes * 1000L / PCM_BYTES_PER_SECOND)
                .put("trimmed_duration_ms", durationMs)
                .put("peak_abs", peak)
                .put("voiced_frames", voicedFrames)
                .put("is_silent_flag", recordingResult.isSilent)
                .put("is_too_short_flag", recordingResult.isTooShort)
                .put("chunk_count", chunkRanges.size)
                .put("baseline_gate_rejects", captureRejected)
            out.put("stage_vad", vadInfo)

            // Dictionary & hotwords
            val store = AdaptiveDictionaryStore(dictFile, synchronousPersistence = true)
            dictTerms.forEach { term -> store.addCustomWord(term, weight = 80) }
            val selectedVocab = SttVocabularySelector.selectRelevant(dictTerms, contextText = "")
            val vocabHint = selectedVocab.joinToString(", ").takeIf { it.isNotEmpty() }
            val hotwords = IncrementalWhisper.parseHotwords(vocabHint)
            val langHint = if (spec.kind == LocalModelKind.SHERPA_CANARY) {
                KeyboardLocales.baseLang(locale)
            } else {
                KeyboardLocales.baseLang(locale).takeIf { !multilingual }
            }
            val hotwordsTokensBuilt = if (spec.kind.isSherpa && hotwords.isNotEmpty()) {
                SherpaOnnxEngine.buildHotwordsString(hotwords, File(modelPath, "tokens.txt"))
            } else {
                ""
            }
            out.put("hotwords_requested", JSONArray(hotwords.toList()))
            out.put("hotwords_tokenized_count", hotwordsTokensBuilt.lines().count { it.isNotBlank() })

            // Measure Stop -> Insert timing
            val tStop = SystemClock.elapsedRealtime()

            // Stage 2 & 3: Real ASR decode mirroring VoiceCaptureTranscriber.transcribeSinglePass
            val rawSegments = JSONArray()
            var mergedRaw = ""
            var decodeError: String? = null
            val trimmedWav = File(tempDir, "trimmed.wav")
            if (!captureRejected) {
                writeSubWav(rawBytes, dataOffset, pcmLen, trimmedStart until trimmedEnd, trimmedWav)
            }
            val preferWholeWav = !captureRejected && VoiceCaptureTranscriber.shouldPreferWholeWavDecode(trimmedWav, spec)
            out.put("whole_wav_single_pass", preferWholeWav)
            if (captureRejected) {
                mergedRaw = ""
            } else if (useChunkedIncrementalPath && !preferWholeWav && chunkRanges.isNotEmpty()) {
                for ((idx, range) in chunkRanges.withIndex()) {
                    val partWav = File(tempDir, "chunk_$idx.wav")
                    writeSubWav(rawBytes, dataOffset, pcmLen, range, partWav)
                    val res = LocalInferenceEngine.transcribeWav(
                        wavPath = partWav.absolutePath,
                        spec = spec,
                        modelPath = modelPath,
                        languageCode = langHint,
                        initialPrompt = IncrementalWhisper.buildContextPrompt(vocabHint, mergedRaw),
                        hotwords = hotwords
                    )
                    if (res.isFailure) {
                        decodeError = res.exceptionOrNull()?.message ?: "decode_failed"
                        break
                    }
                    val seg = res.getOrNull().orEmpty().trim()
                    rawSegments.put(seg)
                    if (seg.isNotEmpty()) {
                        mergedRaw = IncrementalWhisper.joinTranscriptSegments(mergedRaw, seg)
                    }
                }
            } else {
                val res = LocalInferenceEngine.transcribeWav(
                    wavPath = trimmedWav.absolutePath,
                    spec = spec,
                    modelPath = modelPath,
                    languageCode = langHint,
                    initialPrompt = IncrementalWhisper.buildContextPrompt(vocabHint, ""),
                    hotwords = hotwords
                )
                if (res.isFailure) {
                    decodeError = res.exceptionOrNull()?.message ?: "decode_failed"
                } else {
                    val seg = res.getOrNull().orEmpty().trim()
                    rawSegments.put(seg)
                    mergedRaw = seg
                }
            }

            out.put("stage_raw_segments", rawSegments)
            out.put("stage_merged", mergedRaw)
            if (decodeError != null) {
                out.put("failed", true).put("error", decodeError)
                out.put("stop_to_insert_ms", SystemClock.elapsedRealtime() - tStop)
                return@withContext StageResult(out)
            }

            // Stage 4: Rule cleanup (`NaturalVoiceCleaner.cleanForMode` with real `AdaptiveDictionaryStore`)
            val ruleCleaned = NaturalVoiceCleaner.cleanForMode(
                rawTranscript = mergedRaw,
                locale = locale,
                mode = voiceMode,
                removeFillers = true,
                autoPunctuate = true,
                dictionaryStore = store,
                multilingual = multilingual,
                autoBulletLists = true,
                dialectProfile = dialect
            )
            out.put("stage_rule_cleaned", ruleCleaned)

            // Stage 5: Optional AI cleanup (off in pure local rules mode) + Fidelity Guard check
            val aiCleaned: String? = null
            val safeFinal = DictationFidelityGuard.selectSafeCleanupForMode(
                rawTranscript = mergedRaw,
                ruleCleaned = ruleCleaned,
                aiCandidate = aiCleaned.orEmpty(),
                mode = voiceMode,
                customVocabulary = selectedVocab.toSet()
            )
            out.put("stage_ai_cleaned", JSONObject.NULL)
            out.put("stage_fidelity_fallback", safeFinal == ruleCleaned)
            out.put("stage_final", safeFinal)

            // Stage 6: Actual text insertion formatting (+ optional live EditText commit)
            val formattedForInsert = if (safeFinal.isNotBlank()) {
                AtomicVoiceCommitFormatter.formatForInsertion(safeFinal, beforeCursorExcludingComposing = "")
            } else {
                ""
            }
            val insertedText = if (customInsertFn != null && formattedForInsert.isNotBlank()) {
                customInsertFn(formattedForInsert)
            } else {
                formattedForInsert
            }
            val stopToInsertMs = SystemClock.elapsedRealtime() - tStop
            out.put("stage_inserted", insertedText)
            out.put("stop_to_insert_ms", stopToInsertMs)
            out.put("failed", false)
            StageResult(out)
        } catch (t: Throwable) {
            out.put("failed", true).put("error", t.javaClass.simpleName + ": " + (t.message ?: ""))
            StageResult(out)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun writeSubWav(
        sourceWavBytes: ByteArray,
        dataOffset: Int,
        pcmLen: Int,
        pcmRange: LongRange,
        outFile: File
    ) {
        val pcmTotal = pcmLen.toLong().coerceAtLeast(0L)
        val lo = pcmRange.first.coerceIn(0L, pcmTotal)
        val hi = (pcmRange.last + 1L).coerceIn(lo, pcmTotal)
        val len = (hi - lo).coerceAtLeast(0L)
        RandomAccessFile(outFile, "rw").use { raf ->
            raf.write(WavHeaderUtil.buildHeader(len))
            if (len > 0L) {
                raf.write(sourceWavBytes, dataOffset + lo.toInt(), len.toInt())
            }
        }
    }

    /**
     * Exposes `AudioSignalProcessor.readWavToNormalizedFloats` check for silent WAV verification.
     */
    fun inspectTokensFileSample(modelDir: File, queryTerms: List<String>): Map<String, String> {
        val tokensFile = File(modelDir, "tokens.txt")
        if (!tokensFile.isFile) return emptyMap()
        return queryTerms.associateWith { term ->
            SherpaOnnxEngine.buildHotwordsString(listOf(term), tokensFile)
        }
    }
}
