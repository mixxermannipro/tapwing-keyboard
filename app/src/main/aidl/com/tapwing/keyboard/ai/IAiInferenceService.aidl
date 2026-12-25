// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai;

/**
 * Sole IPC boundary between the IME process and the isolated :ai process.
 * Hosts heavy native speech, local LLM, and Audio-LLM engines so lmkd kills
 * of the inference process cannot take down TapwingInputMethodService.
 *
 * Implementations must never load models eagerly on bind/create, must never
 * perform network I/O or telemetry, and must unload native engines promptly
 * when idle, under memory pressure, or on ACTION_SCREEN_OFF.
 */
interface IAiInferenceService {
    /** Lightweight health check used by clients to verify binder liveness. */
    boolean ping();

    /**
     * Loads the given catalog model into memory in the :ai process on explicit request
     * (for example on microphone press). Never called eagerly on IME startup.
     * Returns true on success or throws IllegalStateException with details on failure.
     */
    boolean warmModel(
        String modelId,
        String modelPath,
        String languageCode,
        in String[] hotwords
    );

    /**
     * Transcribes a local WAV file with a Sherpa-ONNX or Whisper speech model.
     * Returns the transcribed text (empty string for silent audio) or throws
     * IllegalStateException with details on failure.
     */
    String transcribeWav(
        String wavPath,
        String modelId,
        String modelPath,
        String languageCode,
        String initialPrompt,
        boolean translateToEnglish,
        in String[] hotwords
    );

    /**
     * Transcribes a local WAV file with an on-device multimodal Audio-LLM (LiteRT-LM).
     * Privacy-gated inputs (customVocabulary, cursorContext) must only be passed by
     * the caller when permitted by privateEditor/incognito/NO_PERSONALIZED_LEARNING checks.
     */
    String transcribeAudioLlm(
        String wavPath,
        String modelId,
        String modelPath,
        String voiceModeName,
        String languageCode,
        in String[] multilingualLanguages,
        in String[] customVocabulary,
        String dialectProfileName,
        String cursorContext
    );

    /**
     * Runs a local GGUF LLM writing or cleanup action via Llamatik.
     * Privacy-gated inputs (customVocabulary) must only be passed by the caller when
     * permitted by privateEditor/incognito/NO_PERSONALIZED_LEARNING checks.
     */
    String processText(
        String text,
        String actionName,
        String locale,
        String modelId,
        String modelPath,
        String customCleanupPrompt,
        boolean useSystemLanguageForCleanup,
        in String[] customVocabulary,
        boolean autoBulletLists,
        String dialectProfileName,
        String voiceModeName,
        String fieldCategoryName
    );

    /** Requests non-blocking unload of the specified model (path or catalog id). */
    void unloadModel(String modelPathOrId);

    /** Requests immediate non-blocking unload of all native engines in the :ai process. */
    void unloadAll();
}
