// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

import java.io.File

/**
 * Legacy STT contract DTOs retained while referenced by `CoverageRatchet70Test`
 * (outside the scope of #317). Unused engine/orchestrator interfaces were
 * removed in #317.
 */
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

/** Structured result of a direct-audio (1-hop) call. */
data class DirectTranscription(
    val rawTranscript: String,
    val action: SttAction,
    /** Exact substring to replace for REPLACE_SELECTION / EDIT_BEFORE_CURSOR; "" for INSERT. */
    val target: String = "",
    val text: String,
    val providerId: String
)
