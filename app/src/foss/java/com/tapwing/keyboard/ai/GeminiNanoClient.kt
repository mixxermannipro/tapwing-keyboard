// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import android.content.Context

/**
 * `foss` flavor stand-in for the Play-only Gemini Nano wrapper (Issue #326).
 * The foss build links no Google ML Kit / Play services code, so on-device
 * Gemini Nano is always reported as unavailable and every call fails fast,
 * letting the writing-tools fallback chain pick the local rules / local LLM.
 */
object GeminiNanoClient {

    private val unavailable = IllegalStateException("Gemini Nano is not part of the foss build")

    fun closePersistentClient() = Unit

    suspend fun checkPromptAvailability(): NanoAvailability = NanoAvailability.UNAVAILABLE

    suspend fun warmupPrompt(): Boolean = false

    suspend fun runPrompt(@Suppress("UNUSED_PARAMETER") prompt: String): Result<String> =
        Result.failure(unavailable)

    @Suppress("UNUSED_PARAMETER")
    suspend fun checkAvailability(context: Context, locale: String): NanoAvailability =
        NanoAvailability.UNAVAILABLE

    @Suppress("UNUSED_PARAMETER")
    suspend fun requestDownload(context: Context, locale: String): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    suspend fun processText(
        context: Context,
        text: String,
        action: WritingAction,
        locale: String
    ): Result<String> = Result.failure(unavailable)
}
