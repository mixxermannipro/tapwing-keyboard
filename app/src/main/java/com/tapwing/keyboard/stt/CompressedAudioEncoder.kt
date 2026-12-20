// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.tapwing.keyboard.voice.WavHeaderUtil
import java.io.File
import java.io.RandomAccessFile

/**
 * Compresses 16 kHz mono PCM WAV recordings to compact M4A (AAC, 24 kbit/s
 * mono) for cloud upload via the platform `MediaCodec` + `MediaMuxer`
 * (no extra dependency, API 29+ per `minSdk`). A 60 s dictation shrinks
 * from ~1.9 MB WAV to ~180 KB, which cuts upload time and free-tier
 * audio-second consumption equally.
 *
 * Failure contract: any encoder/muxer problem returns `false` and deletes
 * the partial output — callers then upload the uncompressed WAV instead.
 * Audio is never lost because encoding failed.
 */
object CompressedAudioEncoder {

    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNEL_COUNT = 1
    const val DEFAULT_BIT_RATE_BPS = 24_000
    const val OUTPUT_EXTENSION = "m4a"
    const val WAV_HEADER_BYTES = 44
    private const val INPUT_CHUNK_BYTES = 8_192
    private const val DEQUEUE_TIMEOUT_US = 10_000L
    private const val ENCODE_DEADLINE_MS = 120_000L

    fun mimeForFile(file: File): String =
        DirectAudioProtocol.audioMimeTypeForExtension(file.extension)

    /**
     * Encodes [wav] (16 kHz mono 16-bit PCM, 44-byte header) to [output] as
     * M4A/AAC. Must be called from an IO thread. Returns true only when a
     * non-trivial output file was written.
     */
    fun compressWavToM4a(
        wav: File,
        output: File,
        bitRateBps: Int = DEFAULT_BIT_RATE_BPS
    ): Boolean = runCatching {
        require(wav.isFile && wav.length() > WAV_HEADER_BYTES) { "WAV missing or empty" }
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()

        val format = MediaFormat().apply {
            setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_AAC)
            setInteger(MediaFormat.KEY_SAMPLE_RATE, SAMPLE_RATE_HZ)
            setInteger(MediaFormat.KEY_CHANNEL_COUNT, CHANNEL_COUNT)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, INPUT_CHUNK_BYTES * 2)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            RandomAccessFile(wav, "r").use { input ->
                input.seek(WAV_HEADER_BYTES.toLong())
                val pcmChunk = ByteArray(INPUT_CHUNK_BYTES)
                val bufferInfo = MediaCodec.BufferInfo()
                var trackIndex = -1
                var muxerStarted = false
                var inputDone = false
                var outputDone = false
                var totalBytesFed = 0L
                val deadlineNs = System.nanoTime() + ENCODE_DEADLINE_MS * 1_000_000L

                fun startMuxerIfNeeded() {
                    if (!muxerStarted) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                }

                while (!outputDone) {
                    check(System.nanoTime() < deadlineNs) { "AAC encode deadline exceeded" }

                    if (!inputDone) {
                        val inputIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
                        if (inputIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inputIndex)
                                ?: throw IllegalStateException("Encoder input buffer missing")
                            val read = input.read(pcmChunk)
                            val presentationTimeUs = totalBytesFed * 1_000_000L /
                                (SAMPLE_RATE_HZ * 2)
                            if (read < 0) {
                                codec.queueInputBuffer(
                                    inputIndex, 0, 0, presentationTimeUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                inputBuffer.clear()
                                inputBuffer.put(pcmChunk, 0, read)
                                codec.queueInputBuffer(inputIndex, 0, read, presentationTimeUs, 0)
                                totalBytesFed += read
                            }
                        }
                    }

                    val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
                    when (outputIndex) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> startMuxerIfNeeded()
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> {
                            if (outputIndex >= 0) {
                                val outputBuffer = codec.getOutputBuffer(outputIndex)
                                    ?: throw IllegalStateException("Encoder output buffer missing")
                                if (bufferInfo.size > 0) {
                                    startMuxerIfNeeded()
                                    outputBuffer.position(bufferInfo.offset)
                                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, outputBuffer, bufferInfo)
                                }
                                codec.releaseOutputBuffer(outputIndex, false)
                                if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                    outputDone = true
                                }
                            }
                        }
                    }
                }
            }
            runCatching { codec.stop() }
            runCatching { if (output.exists()) muxer.stop() }
        } finally {
            runCatching { codec.release() }
            runCatching { muxer.release() }
        }

        output.isFile && output.length() > 1_024L
    }.getOrElse {
        runCatching { output.delete() }
        false
    }
}

/**
 * Prepares a recording for cloud upload: trims long internal pauses with
 * the VAD trimmer, then (optionally) encodes to M4A. Every step falls back
 * to the previous representation on failure, so the result is always a
 * playable upload file. Temporary files land in [workDir] (cache) and are
 * deleted by the caller after the request.
 */
object SttAudioPreparer {

    fun prepare(source: File, workDir: File, compress: Boolean): File {
        if (!source.isFile || !source.extension.equals("wav", ignoreCase = true)) return source
        val trimmed = trimWavPauses(source, workDir) ?: source
        if (!compress) return trimmed
        val output = File(workDir, "tapwing_upload_${System.nanoTime()}.${CompressedAudioEncoder.OUTPUT_EXTENSION}")
        return if (CompressedAudioEncoder.compressWavToM4a(trimmed, output)) output else trimmed
    }
}

private fun trimWavPauses(source: File, workDir: File): File? = runCatching {
    val rawBytes = source.readBytes()
    val (dataOffset, dataSize) = com.tapwing.keyboard.voice.AudioSignalProcessor.findWavDataChunk(rawBytes)
        ?: return null
    if (dataSize <= 0) return null
    val pcm = rawBytes.copyOfRange(dataOffset, dataOffset + dataSize)
    val trimmedPcm = VadTrimmer.trimInternalPauses(pcm, CompressedAudioEncoder.SAMPLE_RATE_HZ)
    if (trimmedPcm.size == pcm.size) return null
    workDir.mkdirs()
    val out = File(workDir, "tapwing_trimmed_${System.nanoTime()}.wav")
    RandomAccessFile(out, "rw").use { raf ->
        raf.write(ByteArray(CompressedAudioEncoder.WAV_HEADER_BYTES))
        raf.write(trimmedPcm)
        WavHeaderUtil.writeWavHeader(raf, trimmedPcm.size.toLong())
    }
    out
}.getOrNull()
