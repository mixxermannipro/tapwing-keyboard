// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.stt

/**
 * The four selectable speech-to-text pipeline modes (Settings → Diktat).
 * Internal identifiers follow the Rambler-style specification; user-facing
 * labels in `strings.xml` stay neutral (see `TRADEMARKS.md`).
 */
enum class SttPipelineMode {
    /** Groq Whisper (Turbo-Standard) → Free-Tier-Cleanup-LLM, mit Fallbacks. */
    TURBO_FREE_CASCADE,

    /** Gemini Direkt-Audio: ein Aufruf, Audio rein → strukturiertes JSON raus. */
    RAMBLER_DIRECT_AUDIO,

    /** 100 % auf dem Gerät (Sherpa-ONNX/Parakeet + lokales Cleanup). */
    LOCAL_ONLY,

    /** Frei konfigurierbare OpenAI-kompatible Endpunkte (BYOK). */
    CUSTOM_BYOK
}

/** Explicit dictation session states (mirrors the Rambler action-bar model). */
enum class SttSessionState {
    IDLE,
    RECORDING,
    PAUSED,
    PROCESSING,
    COMMITTED_ACTION_BAR,
    ERROR_RETRYABLE
}

/** How a recording was started: tap-to-toggle or press-and-hold. */
enum class SttGesture {
    TAP,
    HOLD
}

/** What the (direct-audio) model decided to do with the spoken text. */
enum class SttAction {
    INSERT,
    REPLACE_SELECTION,
    EDIT_BEFORE_CURSOR
}
