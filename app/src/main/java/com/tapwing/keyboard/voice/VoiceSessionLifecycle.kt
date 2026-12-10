// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.voice

import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Metadata for a failed final-pass capture that may be safely retried while its
 * session generation, audio file, and TTL remain valid.
 */
internal data class VoiceRetryArtifact(
    val sessionId: Long,
    val wavFile: File,
    val createdAtMs: Long,
    val maxAgeMs: Long = DEFAULT_RETRY_TTL_MS
) {
    fun isValid(nowMs: Long): Boolean {
        if (nowMs - createdAtMs > maxAgeMs) return false
        return wavFile.isFile && wavFile.length() > WavHeaderUtil.HEADER_BYTES
    }

    companion object {
        const val DEFAULT_RETRY_TTL_MS: Long = 5 * 60_000L
    }
}

/**
 * Pure session-generation and single-commit guard for dictation sessions.
 * Prevents stale jobs/callbacks from older sessions from mutating UI state or
 * committing text twice, and enforces deterministic cleanup of temporary WAV files.
 */
internal class VoiceSessionLifecycleGuard(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val generationCounter = AtomicLong(0L)

    @Volatile
    private var activeSessionId: Long = 0L

    @Volatile
    private var committedSessionId: Long = 0L

    @Volatile
    private var activeRetry: VoiceRetryArtifact? = null

    fun beginSession(): Long {
        clearRetryArtifact()
        val next = generationCounter.incrementAndGet()
        activeSessionId = next
        return next
    }

    fun currentSessionId(): Long = activeSessionId

    fun isCurrent(sessionId: Long): Boolean = sessionId > 0L && sessionId == activeSessionId

    @Synchronized
    fun tryMarkCommitted(sessionId: Long): Boolean {
        if (!isCurrent(sessionId)) return false
        if (committedSessionId == sessionId) return false
        committedSessionId = sessionId
        return true
    }

    @Synchronized
    fun invalidateActiveSession(): Long {
        clearRetryArtifact()
        val next = generationCounter.incrementAndGet()
        activeSessionId = 0L
        return next
    }

    @Synchronized
    fun registerRetryArtifact(sessionId: Long, wavFile: File, maxAgeMs: Long = VoiceRetryArtifact.DEFAULT_RETRY_TTL_MS): Boolean {
        if (!isCurrent(sessionId)) {
            runCatching { wavFile.delete() }
            return false
        }
        val existing = activeRetry
        if (existing != null && existing.wavFile != wavFile) {
            runCatching { existing.wavFile.delete() }
        }
        val artifact = VoiceRetryArtifact(
            sessionId = sessionId,
            wavFile = wavFile,
            createdAtMs = clockMs(),
            maxAgeMs = maxAgeMs
        )
        if (!artifact.isValid(clockMs())) {
            runCatching { wavFile.delete() }
            activeRetry = null
            return false
        }
        activeRetry = artifact
        return true
    }

    @Synchronized
    fun consumeValidRetryArtifact(): VoiceRetryArtifact? {
        val artifact = activeRetry ?: return null
        activeRetry = null
        if (!artifact.isValid(clockMs())) {
            runCatching { artifact.wavFile.delete() }
            return null
        }
        return artifact
    }

    @Synchronized
    fun hasValidRetryArtifact(): Boolean {
        val artifact = activeRetry ?: return false
        if (!artifact.isValid(clockMs())) {
            activeRetry = null
            runCatching { artifact.wavFile.delete() }
            return false
        }
        return true
    }

    @Synchronized
    fun clearRetryArtifact() {
        val artifact = activeRetry ?: return
        activeRetry = null
        runCatching { artifact.wavFile.delete() }
    }
}

/**
 * Formats a final transcript for atomic replacement of an active composing span
 * without inserting duplicate leading spaces or colliding with preceding words.
 */
internal object AtomicVoiceCommitFormatter {
    fun formatForInsertion(
        finalText: String,
        beforeCursorExcludingComposing: String
    ): String {
        val clean = finalText.trim()
        if (clean.isEmpty()) return ""
        val before = beforeCursorExcludingComposing
        if (before.isEmpty()) return clean
        val lastChar = before.last()
        val firstChar = clean.first()
        val needsSpace = !lastChar.isWhitespace() &&
            lastChar !in "([{\"„'" &&
            firstChar !in ".,!?;:)]}\"”'\n"
        return if (needsSpace) " $clean" else clean
    }

    fun stripTrailingComposing(beforeCursorWithComposing: String, composingText: String): String {
        if (composingText.isEmpty()) return beforeCursorWithComposing
        return if (beforeCursorWithComposing.endsWith(composingText)) {
            beforeCursorWithComposing.dropLast(composingText.length)
        } else {
            beforeCursorWithComposing
        }
    }
}
