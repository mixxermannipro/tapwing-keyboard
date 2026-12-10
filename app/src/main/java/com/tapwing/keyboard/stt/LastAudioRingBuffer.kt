// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

/**
 * Holds the most recent dictation's audio for retry / provider fallback /
 * re-processing without speaking again (spec §2.1). Privacy contract:
 * - exactly one recording is kept (the latest),
 * - it expires after [ttlMs] (default 10 minutes),
 * - [clear] is called on every new dictation and on cancel.
 */
class LastAudioRingBuffer(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    class StoredAudio(
        val bytes: ByteArray,
        val mimeType: String,
        val storedAtMs: Long
    ) {
        override fun equals(other: Any?): Boolean =
            other is StoredAudio &&
                mimeType == other.mimeType &&
                storedAtMs == other.storedAtMs &&
                bytes.contentEquals(other.bytes)

        override fun hashCode(): Int =
            31 * (31 * mimeType.hashCode() + bytes.contentHashCode()) + storedAtMs.hashCode()
    }

    private var stored: StoredAudio? = null

    @Synchronized
    fun store(bytes: ByteArray, mimeType: String) {
        stored = StoredAudio(bytes.copyOf(), mimeType, clockMs())
    }

    /** Returns the buffered audio, or null when empty/expired (expired is cleared). */
    @Synchronized
    fun peek(): StoredAudio? {
        val current = stored ?: return null
        if (clockMs() - current.storedAtMs > ttlMs) {
            stored = null
            return null
        }
        return current
    }

    /** Returns and removes the buffered audio. */
    @Synchronized
    fun consume(): StoredAudio? {
        val current = peek()
        stored = null
        return current
    }

    @Synchronized
    fun clear() {
        stored = null
    }

    @Synchronized
    fun isEmpty(): Boolean = peek() == null

    companion object {
        const val DEFAULT_TTL_MS = 10 * 60_000L
    }
}
