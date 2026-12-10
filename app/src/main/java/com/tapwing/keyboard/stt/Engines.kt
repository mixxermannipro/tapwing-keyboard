// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import java.io.File

/** One recorded utterance handed to an ASR/direct-audio engine. */
data class AudioInput(
    val file: File?,
    val mimeType: String = "audio/wav",
    val durationMs: Long = 0L
)

data class AsrRequest(
    val audio: AudioInput,
    val language: String? = null,
    /** Whisper `prompt` biasing text (vocabulary + cursor context). */
    val promptHint: String = "",
    val context: EditorContextSnapshot? = null
)

data class AsrResult(
    val rawTranscript: String,
    val providerId: String
)

/** Speech → raw transcript (Groq Whisper, Sherpa-ONNX, …). */
interface AsrEngine {
    val id: String
    suspend fun transcribe(request: AsrRequest): Result<AsrResult>
}

data class TextProcessRequest(
    val rawTranscript: String,
    /** Bounded cursor context; empty unless the user opted in to cloud context. */
    val contextSnippet: String = "",
    val styleProfile: AppStyleProfile = AppStyleProfile.DEFAULT,
    val vocabulary: List<String> = emptyList()
)

data class TextProcessResult(
    val text: String,
    val providerId: String
)

/** Raw transcript → cleaned/rewritten text (cloud LLM, Gemini Nano, rules). */
interface TextProcessorEngine {
    val id: String
    suspend fun process(request: TextProcessRequest): Result<TextProcessResult>
}

/** Structured result of a direct-audio (1-hop) call. */
data class DirectTranscription(
    val rawTranscript: String,
    val action: SttAction,
    /** Exact substring to replace for REPLACE_SELECTION / EDIT_BEFORE_CURSOR; "" for INSERT. */
    val target: String = "",
    val text: String,
    val providerId: String
)

/** Audio → structured intent in a single call (Gemini direct-audio mode). */
interface DirectAudioEngine {
    val id: String
    suspend fun transcribeDirect(request: AsrRequest): Result<DirectTranscription>
}

/** Orchestrates ASR + text processing (+ optional direct-audio) with failover. */
interface VoicePipelineOrchestrator {
    suspend fun transcribe(request: AsrRequest): Result<DirectTranscription>
}
