// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ai

import com.tapwing.keyboard.data.KeyboardLocales

enum class LocalModelKind {
    WHISPER_STT,
    SHERPA_STREAMING,
    SHERPA_TRANSDUCER,
    SHERPA_CANARY,
    LOCAL_LLM,
    LOCAL_AUDIO_LLM;

    val isSherpa: Boolean
        get() = this == SHERPA_STREAMING || this == SHERPA_TRANSDUCER || this == SHERPA_CANARY

    val isSpeechModel: Boolean
        get() = this != LOCAL_LLM && this != LOCAL_AUDIO_LLM

    val isLlm: Boolean
        get() = this == LOCAL_LLM

    val isAudioLlm: Boolean
        get() = this == LOCAL_AUDIO_LLM
}

data class LocalModelSpec(
    val id: String,
    val kind: LocalModelKind,
    val displayName: String,
    val fileName: String,
    val approxSizeMb: Int,
    val minRamGb: Int,
    val downloadUrl: String,
    val repoUrl: String,
    val isRecommended: Boolean = false,
    val summaryDe: String,
    val summaryEn: String,
    val requiredFiles: List<String> = emptyList(),
    val supportedLanguages: Set<String> = emptySet(),
    val speedBadgeDe: String = "",
    val speedBadgeEn: String = "",
    val highlightTagDe: String = "",
    val highlightTagEn: String = "",
    val nativePunctuation: Boolean = false,
    val supportsStreaming: Boolean = false,
    val supportsMultilingualCodeSwitching: Boolean = false,
    val streamingModelType: String = "zipformer2",
    val supportsNoThinkTag: Boolean = false,
    val isFlagshipTier: Boolean = false,
    val shortEngineLabel: String = "Whisper",
    val exactSizeBytes: Long = 0L,
    val sha256: String = "",
    val licenseName: String = "",
    val licenseUrl: String = "",
    val attributionNotice: String = "",
    val commercialUseNote: String = ""
) {
    fun supportsLocale(locale: String): Boolean {
        if (supportedLanguages.isEmpty()) return true
        return LocalModelCatalog.normalizeSpeechLocale(locale) in supportedLanguages
    }
}

object LocalModelCatalog {

    private val EUROPEAN_25_LANGS = setOf(
        "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de",
        "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "sk",
        "sl", "es", "sv", "ru", "uk"
    )

    private val NEMOTRON_MULTILINGUAL_LANGS = setOf(
        "en", "es", "fr", "it", "pt", "nl", "de", "tr", "ru", "ar",
        "hi", "ja", "ko", "vi", "uk", "pl", "sv", "cs", "nb", "da",
        "bg", "fi", "hr", "sk", "zh", "hu", "ro", "et"
    )

    val sherpaModels: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "sherpa-fastconformer-de-pc-int8",
            kind = LocalModelKind.SHERPA_TRANSDUCER,
            displayName = "NVIDIA FastConformer Deutsch (Int8)",
            fileName = "sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8.tar.bz2",
            approxSizeMb = 103,
            minRamGb = 3,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8.tar.bz2",
            repoUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8",
            isRecommended = true,
            summaryDe = "6–10× schneller als Whisper mit eingebauten Satzzeichen & Groß-/Kleinschreibung. Ideal für reines Deutsch.",
            summaryEn = "6–10x faster than Whisper with built-in punctuation & capitalization. Best speed/accuracy for German.",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            supportedLanguages = setOf("de"),
            speedBadgeDe = "⚡ ~0,25 Sek.",
            speedBadgeEn = "⚡ ~0.25s",
            highlightTagDe = "Schnell · Deutsch",
            highlightTagEn = "Fast · German",
            nativePunctuation = true,
            supportsStreaming = false,
            shortEngineLabel = "FastConformer",
            exactSizeBytes = 108_124_747L,
            sha256 = "73b3cce9f94a19fc04bc54b55abd576b622e3925a84ddd554a95e5984bc11677",
            licenseName = "CC-BY-4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            attributionNotice = "NVIDIA NeMo FastConformer / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Permitted with attribution (CC-BY-4.0)"
        ),
        LocalModelSpec(
            id = "sherpa-nemotron-3.5-streaming-multilingual-int8",
            kind = LocalModelKind.SHERPA_STREAMING,
            displayName = "NVIDIA Nemotron 3.5 Live Multilingual (Int8)",
            fileName = "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11.tar.bz2",
            approxSizeMb = 470,
            minRamGb = 6,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11.tar.bz2",
            repoUrl = "https://k2-fsa.github.io/sherpa/onnx/nemo/nemotron-streaming.html",
            summaryDe = "Echtzeit-Streaming für 28+ Sprachen inkl. Deutsch + Englisch gemischt, automatische Spracherkennung & native Satzzeichen.",
            summaryEn = "Real-time live streaming across 28+ languages with seamless DE/EN code-switching, auto language ID & native punctuation.",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            supportedLanguages = NEMOTRON_MULTILINGUAL_LANGS,
            speedBadgeDe = "⚡ Live · Mehrsprachig",
            speedBadgeEn = "⚡ Live · Multilingual",
            highlightTagDe = "Neu · Live DE+EN",
            highlightTagEn = "New · Live DE+EN",
            nativePunctuation = true,
            supportsStreaming = true,
            supportsMultilingualCodeSwitching = true,
            streamingModelType = "",
            shortEngineLabel = "Nemotron Live",
            exactSizeBytes = 475_271_763L,
            sha256 = "c6bf5e0df765f9d5b43bc9e0536d4b4b3e7d40bdf5ecf13e45f134c51c05ae3a",
            licenseName = "NVIDIA Open Model License",
            licenseUrl = "https://www.nvidia.com/en-us/agreements/enterprise-software/nvidia-open-model-license/",
            attributionNotice = "NVIDIA Nemotron ASR / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Permitted under NVIDIA Open Model License"
        ),
        LocalModelSpec(
            id = "sherpa-streaming-zipformer-de",
            kind = LocalModelKind.SHERPA_STREAMING,
            displayName = "Kroko Live-Streaming Deutsch",
            fileName = "sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06.tar.bz2",
            approxSizeMb = 54,
            minRamGb = 2,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06.tar.bz2",
            repoUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-de-kroko-2025-08-06",
            summaryDe = "Schreibt Wort für Wort live beim Sprechen – fast keine Wartezeit nach ✓. Ideal auch für ältere Handys.",
            summaryEn = "Streams words live as you speak with near-zero wait after ✓. Compact 54 MB for any phone.",
            requiredFiles = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt"),
            supportedLanguages = setOf("de"),
            speedBadgeDe = "⚡ Live · < 0,1 Sek.",
            speedBadgeEn = "⚡ Live · < 0.1s",
            highlightTagDe = "Echtzeit · 54 MB",
            highlightTagEn = "Real-time · 54 MB",
            nativePunctuation = false,
            supportsStreaming = true,
            streamingModelType = "zipformer2",
            shortEngineLabel = "Live",
            exactSizeBytes = 57_565_698L,
            sha256 = "9e27b783c20e67b0d0f13a258c1861fce199917c969d9176a438bee38df64962",
            licenseName = "CC-BY-SA-4.0 (Kroko Community)",
            licenseUrl = "https://huggingface.co/Banafo/Kroko-ASR/blob/main/LICENSE",
            attributionNotice = "Banafo Kroko ASR / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Community model under CC-BY-SA-4.0 (downloaded directly by user)"
        ),
        LocalModelSpec(
            id = "sherpa-parakeet-ultra-0.6b-int8",
            kind = LocalModelKind.SHERPA_TRANSDUCER,
            displayName = "NVIDIA Parakeet Ultra 0.6B (Int8)",
            fileName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8.tar.bz2",
            approxSizeMb = 464,
            minRamGb = 6,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8.tar.bz2",
            repoUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8",
            summaryDe = "Optimierte Weiterentwicklung von NVIDIA Parakeet v3 mit geringster Fehlerrate für Deutsch, Englisch & Mischsprache (25 EU-Sprachen).",
            summaryEn = "Fine-tuned NVIDIA Parakeet v3 with lowest WER in German, English & code-switching across 25 EU languages.",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            supportedLanguages = EUROPEAN_25_LANGS,
            speedBadgeDe = "⚡ ~0,35 Sek.",
            speedBadgeEn = "⚡ ~0.35s",
            highlightTagDe = "Top DE+EN · 25 Sprachen",
            highlightTagEn = "Top DE+EN · 25 languages",
            nativePunctuation = true,
            supportsStreaming = false,
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Parakeet",
            exactSizeBytes = 487_134_290L,
            sha256 = "d216b71d7f628b3f2f2a20ee7ead39ff0b075984959eb4bf6ddf8dc8da737c09",
            licenseName = "CC-BY-4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            attributionNotice = "NVIDIA NeMo Parakeet / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Permitted with attribution (CC-BY-4.0)"
        ),
        LocalModelSpec(
            id = "sherpa-parakeet-v3-0.6b-int8",
            kind = LocalModelKind.SHERPA_TRANSDUCER,
            displayName = "NVIDIA Parakeet TDT 0.6B v3 (Int8)",
            fileName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            approxSizeMb = 465,
            minRamGb = 6,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            repoUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            summaryDe = "Offizielles NVIDIA-Originalmodell für 25 europäische Sprachen mit automatischer Spracherkennung & eingebauten Satzzeichen.",
            summaryEn = "Official NVIDIA checkpoint for 25 European languages with automatic language detection and native punctuation.",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            supportedLanguages = EUROPEAN_25_LANGS,
            speedBadgeDe = "⚡ ~0,35 Sek.",
            speedBadgeEn = "⚡ ~0.35s",
            highlightTagDe = "NVIDIA · 25 Sprachen",
            highlightTagEn = "NVIDIA · 25 languages",
            nativePunctuation = true,
            supportsStreaming = false,
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Parakeet v3",
            exactSizeBytes = 487_211_443L,
            sha256 = "1495e91b59d7fc53ddca91f3431758ec99f8fa253fdb0e1e851be0f72b14b0f9",
            licenseName = "CC-BY-4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            attributionNotice = "NVIDIA NeMo Parakeet v3 / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Permitted with attribution (CC-BY-4.0)"
        ),
        LocalModelSpec(
            id = "sherpa-parakeet-v2-en-int8",
            kind = LocalModelKind.SHERPA_TRANSDUCER,
            displayName = "NVIDIA Parakeet TDT 0.6B v2 Englisch (Int8)",
            fileName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2",
            approxSizeMb = 460,
            minRamGb = 6,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2",
            repoUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
            summaryDe = "Offizielles NVIDIA-Englischmodell mit geringster Fehlerrate im Englischen (6,5 % WER) und nativer Zeichensetzung.",
            summaryEn = "Official NVIDIA English flagship with top English accuracy (6.5% WER) and built-in punctuation.",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            supportedLanguages = setOf("en"),
            speedBadgeDe = "⚡ ~0,35 Sek.",
            speedBadgeEn = "⚡ ~0.35s",
            highlightTagDe = "Beste Englisch-Qualität · NVIDIA",
            highlightTagEn = "Best English accuracy · NVIDIA",
            nativePunctuation = true,
            supportsStreaming = false,
            shortEngineLabel = "Parakeet v2",
            exactSizeBytes = 482_440_461L,
            sha256 = "6fc4426b54aa549a0019b8a75b8dea59164e71790a37ac56a045ad57f915f714",
            licenseName = "CC-BY-4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            attributionNotice = "NVIDIA NeMo Parakeet v2 / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Permitted with attribution (CC-BY-4.0)"
        ),
        LocalModelSpec(
            id = "sherpa-canary-180m-flash-int8",
            kind = LocalModelKind.SHERPA_CANARY,
            displayName = "NVIDIA Canary 180M Flash (Int8)",
            fileName = "sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8.tar.bz2",
            approxSizeMb = 146,
            minRamGb = 3,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8.tar.bz2",
            repoUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8",
            summaryDe = "Schnelles 4-Sprachen-Modell (Deutsch, Englisch, Französisch, Spanisch) mit nativer Zeichensetzung.",
            summaryEn = "Fast 4-language model (DE, EN, FR, ES) with built-in punctuation and capitalization.",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt"),
            supportedLanguages = setOf("de", "en", "fr", "es"),
            speedBadgeDe = "⚡ ~0,30 Sek.",
            speedBadgeEn = "⚡ ~0.30s",
            highlightTagDe = "Kompakt · DE/EN/FR/ES",
            highlightTagEn = "Compact · DE/EN/FR/ES",
            nativePunctuation = true,
            supportsStreaming = false,
            shortEngineLabel = "Canary",
            exactSizeBytes = 153_692_328L,
            sha256 = "7a38ed8b13f014ad632b09ff8d22e0c6f1359dd046af9235d281dfae841b9ab9",
            licenseName = "CC-BY-4.0",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            attributionNotice = "NVIDIA Canary 180M Flash / k2-fsa Sherpa-ONNX",
            commercialUseNote = "Permitted with attribution (CC-BY-4.0)"
        )
    )

    val whisperModels: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "whisper-base-q5_1",
            kind = LocalModelKind.WHISPER_STT,
            displayName = "Whisper Base (Q5_1)",
            fileName = "ggml-base-q5_1.bin",
            approxSizeMb = 60,
            minRamGb = 3,
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base-q5_1.bin",
            repoUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            isRecommended = true,
            summaryDe = "Schnell und kompakt für alle 99 Sprachen & gemischtes Sprechen auf älteren Geräten.",
            summaryEn = "Fast and lightweight for 99 languages & code-switching on older phones.",
            speedBadgeDe = "~0,8–1,5 Sek.",
            speedBadgeEn = "~0.8–1.5s",
            highlightTagDe = "99 Sprachen · 60 MB",
            highlightTagEn = "99 languages · 60 MB",
            nativePunctuation = true,
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Whisper",
            exactSizeBytes = 59_707_625L,
            sha256 = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898",
            licenseName = "MIT",
            licenseUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            attributionNotice = "OpenAI Whisper / Georgi Gerganov whisper.cpp",
            commercialUseNote = "Permitted (MIT)"
        ),
        LocalModelSpec(
            id = "whisper-tiny-q5_1",
            kind = LocalModelKind.WHISPER_STT,
            displayName = "Whisper Tiny (Q5_1)",
            fileName = "ggml-tiny-q5_1.bin",
            approxSizeMb = 32,
            minRamGb = 2,
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny-q5_1.bin",
            repoUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            summaryDe = "Minimaler Speicherbedarf (~32 MB), schnelle Fallback-Option für alle Sprachen.",
            summaryEn = "Ultra-compact (~32 MB), fast universal fallback.",
            speedBadgeDe = "~0,5–1,0 Sek.",
            speedBadgeEn = "~0.5–1.0s",
            highlightTagDe = "Ultra-Kompakt · 32 MB",
            highlightTagEn = "Ultra-compact · 32 MB",
            nativePunctuation = true,
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Whisper",
            exactSizeBytes = 32_152_673L,
            sha256 = "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7",
            licenseName = "MIT",
            licenseUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            attributionNotice = "OpenAI Whisper / Georgi Gerganov whisper.cpp",
            commercialUseNote = "Permitted (MIT)"
        ),
        LocalModelSpec(
            id = "whisper-small-q5_1",
            kind = LocalModelKind.WHISPER_STT,
            displayName = "Whisper Small (Q5_1)",
            fileName = "ggml-small-q5_1.bin",
            approxSizeMb = 190,
            minRamGb = 4,
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small-q5_1.bin",
            repoUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            summaryDe = "Stark bei Fachbegriffen, Namen & mehrsprachigem Diktat (DE+EN gemischt).",
            summaryEn = "Strong for names, technical terms & bilingual dictation across 99 languages.",
            speedBadgeDe = "~1,5–3,0 Sek.",
            speedBadgeEn = "~1.5–3.0s",
            highlightTagDe = "99 Sprachen · 190 MB",
            highlightTagEn = "99 languages · 190 MB",
            nativePunctuation = true,
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Whisper",
            exactSizeBytes = 190_085_487L,
            sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
            licenseName = "MIT",
            licenseUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            attributionNotice = "OpenAI Whisper / Georgi Gerganov whisper.cpp",
            commercialUseNote = "Permitted (MIT)"
        ),
        LocalModelSpec(
            id = "whisper-large-v3-turbo-q5_0",
            kind = LocalModelKind.WHISPER_STT,
            displayName = "Whisper Large-v3 Turbo (Q5_0)",
            fileName = "ggml-large-v3-turbo-q5_0.bin",
            approxSizeMb = 574,
            minRamGb = 8,
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q5_0.bin",
            repoUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            summaryDe = "Maximale Whisper-Genauigkeit für 99 Sprachen & Mischsprache (Geräte mit 8+ GB RAM).",
            summaryEn = "Maximum Whisper accuracy across 99 languages & code-switching (8+ GB RAM).",
            speedBadgeDe = "~2,5–5,0 Sek.",
            speedBadgeEn = "~2.5–5.0s",
            highlightTagDe = "Flaggschiff · 574 MB",
            highlightTagEn = "Flagship · 574 MB",
            nativePunctuation = true,
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Whisper",
            exactSizeBytes = 574_041_195L,
            sha256 = "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2",
            licenseName = "MIT",
            licenseUrl = "https://huggingface.co/ggerganov/whisper.cpp",
            attributionNotice = "OpenAI Whisper / Georgi Gerganov whisper.cpp",
            commercialUseNote = "Permitted (MIT)"
        )
    )

    /**
     * Curated 2026 on-device GGUF language models optimized for smartphone CPUs via Llamatik / llama.cpp.
     * Every architecture (lfm2, qwen35, gemma3) is natively compiled in Llamatik 1.10.1.
     */
    val llmModels: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "llm-lfm2.5-1.2b-q4km",
            kind = LocalModelKind.LOCAL_LLM,
            displayName = "LiquidAI LFM2.5 1.2B Instruct (Q4_K_M)",
            fileName = "LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
            approxSizeMb = 731,
            minRamGb = 4,
            downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/resolve/8ed288026e23958ad9dfa92d53ed773a8eee7125/LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
            repoUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF",
            isRecommended = true,
            summaryDe = "Hybrid-Architektur (Conv+Attention) speziell für Smartphones: extrem schnell (~40–60 tok/s) mit erstklassigem Deutsch & Englisch für Textbereinigung & Schreibhilfe.",
            summaryEn = "Hybrid mobile architecture (~40–60 tok/s on phone CPUs) with crisp German & English rewriting, proofreading, and dictation cleanup.",
            speedBadgeDe = "⚡ ~0,6–1,2 Sek.",
            speedBadgeEn = "⚡ ~0.6–1.2s",
            highlightTagDe = "Empfohlen · Ultra-Schnell",
            highlightTagEn = "Recommended · Ultra-Fast",
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "LFM2.5 1.2B",
            exactSizeBytes = 730_895_168L,
            sha256 = "b1b3de114215d9507409a662a501a631095a479a419584e8a2ded6304b19b4f5",
            licenseName = "LFM Open License v1.0",
            licenseUrl = "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/blob/8ed288026e23958ad9dfa92d53ed773a8eee7125/LICENSE",
            attributionNotice = "Liquid AI LFM2.5",
            commercialUseNote = "Free commercial use under LFM 1.0 terms"
        ),
        LocalModelSpec(
            id = "llm-qwen3.5-0.8b-q4km",
            kind = LocalModelKind.LOCAL_LLM,
            displayName = "Qwen 3.5 0.8B (Q4_K_M)",
            fileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
            approxSizeMb = 533,
            minRamGb = 3,
            downloadUrl = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf",
            repoUrl = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF",
            summaryDe = "Kompaktes 2026-Modell (533 MB) für jedes Smartphone. Blitzschnell im Direktmodus für Korrektur, Stichpunkte & Diktat-Glättung in 200+ Sprachen.",
            summaryEn = "Compact 2026 model (533 MB) for any phone. Blazing fast non-thinking cleanup, bullet lists & rewrites in 200+ languages.",
            speedBadgeDe = "⚡ ~0,4–0,9 Sek.",
            speedBadgeEn = "⚡ ~0.4–0.9s",
            highlightTagDe = "Kompakt · 533 MB",
            highlightTagEn = "Compact · 533 MB",
            supportsMultilingualCodeSwitching = true,
            supportsNoThinkTag = true,
            shortEngineLabel = "Qwen 3.5 0.8B",
            exactSizeBytes = 532_517_120L,
            sha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            attributionNotice = "Alibaba Qwen Team / Unsloth GGUF",
            commercialUseNote = "Permitted (Apache-2.0)"
        ),
        LocalModelSpec(
            id = "llm-qwen3.5-2b-q4km",
            kind = LocalModelKind.LOCAL_LLM,
            displayName = "Qwen 3.5 2B (Q4_K_M)",
            fileName = "Qwen3.5-2B-Q4_K_M.gguf",
            approxSizeMb = 1280,
            minRamGb = 6,
            downloadUrl = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_K_M.gguf",
            repoUrl = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF",
            summaryDe = "Cloud-Niveau direkt auf dem Handy: überragende Grammatik, Tonfall-Wechsel, Stichpunkte & DE+EN Mischsprache (Apache-2.0).",
            summaryEn = "Cloud-grade quality on device: outstanding grammar, tone shifts, bullet lists & multilingual code-switching (Apache-2.0).",
            speedBadgeDe = "⚡ ~1,0–2,0 Sek.",
            speedBadgeEn = "⚡ ~1.0–2.0s",
            highlightTagDe = "Beste Balance · Cloud-Niveau",
            highlightTagEn = "Best Balance · Cloud-Grade",
            supportsMultilingualCodeSwitching = true,
            supportsNoThinkTag = true,
            shortEngineLabel = "Qwen 3.5 2B",
            exactSizeBytes = 1_280_835_840L,
            sha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            attributionNotice = "Alibaba Qwen Team / Unsloth GGUF",
            commercialUseNote = "Permitted (Apache-2.0)"
        ),
        LocalModelSpec(
            id = "llm-gemma3-1b-q4km",
            kind = LocalModelKind.LOCAL_LLM,
            displayName = "Google Gemma 3 1B IT (Q4_K_M)",
            fileName = "gemma-3-1b-it-Q4_K_M.gguf",
            approxSizeMb = 806,
            minRamGb = 4,
            downloadUrl = "https://huggingface.co/unsloth/gemma-3-1b-it-GGUF/resolve/f0b45be0aac41bd6a100a4b5734cad5f67255bfb/gemma-3-1b-it-Q4_K_M.gguf",
            repoUrl = "https://huggingface.co/unsloth/gemma-3-1b-it-GGUF",
            summaryDe = "Leichtes Google-Modell mit sehr natürlichem Stil beim Umformulieren, Korrigieren & Zusammenfassen (140+ Sprachen).",
            summaryEn = "Lightweight Google model delivering natural phrasing for proofreading, rephrasing & summarizing across 140+ languages.",
            speedBadgeDe = "⚡ ~0,6–1,3 Sek.",
            speedBadgeEn = "⚡ ~0.6–1.3s",
            highlightTagDe = "Google · 806 MB",
            highlightTagEn = "Google · 806 MB",
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Gemma 3 1B",
            exactSizeBytes = 806_058_272L,
            sha256 = "8270790f3ab69fdfe860b7b64008d9a19986d8df7e407bb018184caa08798ebd",
            licenseName = "Gemma Terms of Use",
            licenseUrl = "https://ai.google.dev/gemma/terms",
            attributionNotice = "Google Gemma 3 / Unsloth GGUF",
            commercialUseNote = "Permitted under Gemma Terms of Use"
        ),
        LocalModelSpec(
            id = "llm-lfm2.5-2.6b-q4km",
            kind = LocalModelKind.LOCAL_LLM,
            displayName = "LiquidAI LFM2.5 2.6B (Q4_K_M)",
            fileName = "LFM2.5-2.6B-Q4_K_M.gguf",
            approxSizeMb = 1670,
            minRamGb = 6,
            downloadUrl = "https://huggingface.co/LiquidAI/LFM2.5-2.6B-GGUF/resolve/e7caca5d835a3901a8e0d63e94009429bafafdfc/LFM2.5-2.6B-Q4_K_M.gguf",
            repoUrl = "https://huggingface.co/LiquidAI/LFM2.5-2.6B-GGUF",
            summaryDe = "Flaggschiff-Hybridmodell (Aug. 2026): spielt auf dem Niveau großer Cloud-Modelle bei ~30 tok/s auf modernen Smartphones.",
            summaryEn = "Flagship 2026 hybrid model rivaling much larger cloud models at ~30 tok/s on modern smartphone CPUs.",
            speedBadgeDe = "⚡ ~1,2–2,2 Sek.",
            speedBadgeEn = "⚡ ~1.2–2.2s",
            highlightTagDe = "Flaggschiff · Schnell",
            highlightTagEn = "Flagship · Fast",
            supportsMultilingualCodeSwitching = true,
            isFlagshipTier = true,
            shortEngineLabel = "LFM2.5 2.6B",
            exactSizeBytes = 1_674_455_040L,
            sha256 = "02a8b7e17487d326e46d68ce0ba24211e1b80a14c4cd0597fa73c1cd697f52ed",
            licenseName = "LFM Open License v1.0",
            licenseUrl = "https://huggingface.co/LiquidAI/LFM2.5-2.6B-GGUF/blob/e7caca5d835a3901a8e0d63e94009429bafafdfc/LICENSE",
            attributionNotice = "Liquid AI LFM2.5",
            commercialUseNote = "Free commercial use under LFM 1.0 terms"
        ),
        LocalModelSpec(
            id = "llm-qwen3.5-4b-q4km",
            kind = LocalModelKind.LOCAL_LLM,
            displayName = "Qwen 3.5 4B (Q4_K_M)",
            fileName = "Qwen3.5-4B-Q4_K_M.gguf",
            approxSizeMb = 2740,
            minRamGb = 8,
            downloadUrl = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_K_M.gguf",
            repoUrl = "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF",
            summaryDe = "Maximale Offline-Intelligenz für Flaggschiff-Smartphones (8+ GB RAM) – professionelle E-Mails, komplexe Texte & perfekte Übersetzungen.",
            summaryEn = "Maximum offline intelligence for flagship phones (8+ GB RAM) — executive rewrites, complex cleanup & top translations.",
            speedBadgeDe = "~2,0–3,5 Sek.",
            speedBadgeEn = "~2.0–3.5s",
            highlightTagDe = "Max. Qualität · 8+ GB RAM",
            highlightTagEn = "Max Quality · 8+ GB RAM",
            supportsMultilingualCodeSwitching = true,
            supportsNoThinkTag = true,
            isFlagshipTier = true,
            shortEngineLabel = "Qwen 3.5 4B",
            exactSizeBytes = 2_740_937_888L,
            sha256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            attributionNotice = "Alibaba Qwen Team / Unsloth GGUF",
            commercialUseNote = "Permitted (Apache-2.0)"
        )
    )

    val audioLlmModels: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = "gemma-4-e2b-it-litertlm",
            kind = LocalModelKind.LOCAL_AUDIO_LLM,
            displayName = "Gemma 4 E2B Audio (LiteRT-LM)",
            fileName = "gemma-4-E2B-it.litertlm",
            approxSizeMb = 2468,
            minRamGb = 6,
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/2e12bfd869b2962984f97a1f2a26807316d534cc/gemma-4-E2B-it.litertlm",
            repoUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
            isRecommended = true,
            summaryDe = "Nativer Offline-Audio-zu-Text-Versteher (Gemma 4 E2B): hört Audio direkt inkl. Bereinigung, Korrekturen & Sprachbefehlen ohne Cloud (6+ GB RAM).",
            summaryEn = "Native offline Audio-LLM (Gemma 4 E2B): understands speech directly with cleanup, self-corrections & voice edits without cloud (6+ GB RAM).",
            speedBadgeDe = "Audio-LLM · 6+ GB RAM",
            speedBadgeEn = "Audio-LLM · 6+ GB RAM",
            highlightTagDe = "Empfohlen Audio-LLM · Apache 2.0",
            highlightTagEn = "Recommended Audio-LLM · Apache 2.0",
            supportsMultilingualCodeSwitching = true,
            shortEngineLabel = "Gemma 4 E2B",
            exactSizeBytes = 2_588_147_712L,
            sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            attributionNotice = "Google / LiteRT Community (gemma-4-E2B-it-litert-lm)",
            commercialUseNote = "Permitted (Apache-2.0)"
        ),
        LocalModelSpec(
            id = "gemma-4-e4b-it-litertlm",
            kind = LocalModelKind.LOCAL_AUDIO_LLM,
            displayName = "Gemma 4 E4B Audio (LiteRT-LM)",
            fileName = "gemma-4-E4B-it.litertlm",
            approxSizeMb = 3490,
            minRamGb = 8,
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/f254b5ba6e36f7d89cc7892e268e9877bc20f0a0/gemma-4-E4B-it.litertlm",
            repoUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm",
            summaryDe = "Flaggschiff-Audio-LLM (Gemma 4 E4B): höchste Offline-Treffsicherheit bei Diktat, Dialekt, Fachtermini & Sprachbearbeitung (8+ GB RAM).",
            summaryEn = "Flagship offline Audio-LLM (Gemma 4 E4B): highest offline accuracy for dictation, dialects, terminology & voice edits (8+ GB RAM).",
            speedBadgeDe = "Max. Audio-LLM · 8+ GB RAM",
            speedBadgeEn = "Max Audio-LLM · 8+ GB RAM",
            highlightTagDe = "Max. Qualität · 8+ GB RAM",
            highlightTagEn = "Max Quality · 8+ GB RAM",
            supportsMultilingualCodeSwitching = true,
            isFlagshipTier = true,
            shortEngineLabel = "Gemma 4 E4B",
            exactSizeBytes = 3_659_530_240L,
            sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
            licenseName = "Apache-2.0",
            licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
            attributionNotice = "Google / LiteRT Community (gemma-4-E4B-it-litert-lm)",
            commercialUseNote = "Permitted (Apache-2.0)"
        )
    )

    val speechModels: List<LocalModelSpec> = sherpaModels + whisperModels

    val allModels: List<LocalModelSpec> = speechModels + llmModels + audioLlmModels

    /**
     * Pinned optional neural swipe/glide encoder models (kept separate from [allModels] until
     * a dedicated runtime runner and downloader are wired up, so speech/LLM pickers and
     * [LocalModelManager] header validators remain unaffected).
     */
    data class NeuralSwipeModelSpec(
        val id: String,
        val displayName: String,
        val fileName: String,
        val format: String,
        val commitSha: String,
        val downloadUrl: String,
        val repoUrl: String,
        val supportedLanguages: Set<String>,
        val exactSizeBytes: Long,
        val sha256: String,
        val licenseName: String,
        val licenseUrl: String,
        val attributionNotice: String,
        val commercialUseNote: String,
        val formatNote: String
    )

    val neuralSwipeModels: List<NeuralSwipeModelSpec> = listOf(
        NeuralSwipeModelSpec(
            id = "youcoded-swipe-typing-sknn-v1",
            displayName = "youcoded swipe-typing CTC+GRU (EN/ES/FR/DE)",
            fileName = "swipe-model.bin",
            format = "SKNN v1 (custom Conv1D + 2-layer BiGRU + pointer/blank scorer, float32)",
            commitSha = "c12f9e049ff9fba47c8f489ee807b92c2563a75d",
            downloadUrl = "https://huggingface.co/youcoded/swipe-typing/resolve/c12f9e049ff9fba47c8f489ee807b92c2563a75d/swipe-model.bin",
            repoUrl = "https://huggingface.co/youcoded/swipe-typing",
            supportedLanguages = setOf("en", "es", "fr", "de"),
            exactSizeBytes = 2_115_260L,
            sha256 = "941272a7017229a73e07d1c0bd766757e739174db3a42fb622c26256b8c46110",
            licenseName = "MIT",
            licenseUrl = "https://huggingface.co/youcoded/swipe-typing/blob/c12f9e049ff9fba47c8f489ee807b92c2563a75d/NOTICE.md",
            attributionNotice = "Models trained and released by Destin Moss via youcoded.ai, 2026. Training data includes FUTO swipe.futo.org (MIT, Copyright (c) 2025 FUTO; see FUTO-SWIPE-DATA-LICENSE.txt).",
            commercialUseNote = "Permitted (MIT). Preserve NOTICE.md, credit line, and FUTO-SWIPE-DATA-LICENSE.txt when redistributing.",
            formatNote = "Custom little-endian SKNN v1 binary (not ONNX/LiteRT); ~529k float32 weights. Verify exact byte size and SHA-256 via DownloadIntegrityVerifier before loading."
        )
    )

    fun findNeuralSwipeById(id: String): NeuralSwipeModelSpec? = neuralSwipeModels.firstOrNull { it.id == id }

    private const val MOONSHINE_VOICE_ASSETS_COMMIT = "e318117203f245fda2ca0142db6b8c057d86671c"
    private const val MOONSHINE_VOICE_ASSETS_REPO_URL = "https://huggingface.co/moonshine-ai/moonshine-voice-assets"
    private const val MOONSHINE_LICENSE_URL = "https://github.com/moonshine-ai/moonshine/blob/main/LICENSE"
    private const val MOONSHINE_V2_ORT_FORMAT = "ORT flatbuffer (quantized_26_11_07, 5-graph incremental streaming + config/tokenizer)"
    private const val MOONSHINE_ATTRIBUTION_NOTICE = "Useful Sensors, Inc. (dba Moonshine AI) — moonshine-ai/moonshine-voice-assets"
    private const val MOONSHINE_COMMERCIAL_USE_NOTE = "Permitted (MIT). Applies to all Moonshine streaming models; legacy non-streaming non-English Moonshine v1 models (Community License) are excluded."
    private const val MOONSHINE_FORMAT_NOTE = "First-party quantized .ort flatbuffers (frontend.model.ort + frontend.weights.ort, encoder.ort, adapter.ort, cross_kv.ort, decoder_kv.ort, streaming_config.json, tokenizer.bin); optional decoder_kv_with_attention.ort omitted. Verify ORT version compatibility with sherpa-onnx 2.0.3 in #342 before enabling runtime loading. Verify every file's exact byte size and SHA-256 via DownloadIntegrityVerifier."

    /**
     * One commit-pinned downloadable file inside a multi-file model directory.
     */
    data class PinnedModelFile(
        val fileName: String,
        val exactSizeBytes: Long,
        val sha256: String
    )

    /**
     * Pinned optional Moonshine v2 streaming ASR models (kept separate from [allModels] until
     * the dedicated streaming runner and multi-file downloader are wired up in #342/#343, so
     * existing speech/LLM pickers, [LocalModelManager] archive/GGUF/LiteRT-LM validators, and
     * localized string coverage tests remain unaffected).
     *
     * Only MIT-licensed Moonshine v2 streaming checkpoints are included; legacy non-streaming
     * non-English Moonshine v1 models (Moonshine AI Community License) are intentionally excluded.
     */
    data class MoonshineModelSpec(
        val id: String,
        val displayName: String,
        val sizeTier: String,
        val languageCode: String,
        val format: String,
        val commitSha: String,
        val baseRepoUrl: String,
        val repoUrl: String,
        val baseDirPath: String,
        val files: List<PinnedModelFile>,
        val totalSizeBytes: Long,
        val licenseName: String,
        val licenseUrl: String,
        val attributionNotice: String,
        val commercialUseNote: String,
        val formatNote: String
    ) {
        fun fileDownloadUrl(file: PinnedModelFile): String =
            "$repoUrl/resolve/$commitSha/$baseDirPath/${file.fileName}"

        fun supportsLocale(locale: String): Boolean =
            KeyboardLocales.baseLang(locale) == languageCode
    }

    val moonshineModels: List<MoonshineModelSpec> = listOf(
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-en",
            displayName = "Moonshine Streaming Tiny (English)",
            sizeTier = "tiny",
            languageCode = "en",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-en/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_319_616L, "c5f9f7cc98c27a965d8e200816f7e5c07b892712bb30cf07444bbde4ffd38199"),
                PinnedModelFile("cross_kv.ort", 1_287_504L, "5f68900da4ea20f40fbe67bbec36399f0d47faedbd7198b29abd9dc5f472ef9f"),
                PinnedModelFile("decoder_kv.ort", 32_748_720L, "6564f2c9a19de44195a53e336e07d05108f14babab57105d623bb68b79572d75"),
                PinnedModelFile("encoder.ort", 7_674_856L, "1d54417bdab3942b3faf953efaa9119443b95d9805129501541bc4c0580f3bca"),
                PinnedModelFile("frontend.model.ort", 23_392L, "5662679f0e5758646d8eade3bc4b5d9ebda875feb6e696c0cc5f1a08fea2219e"),
                PinnedModelFile("frontend.weights.ort", 2_093_416L, "55c91d7efab9f7506d7d753131cba72145ff016be3447319fe414a31e13f25b4"),
                PinnedModelFile("streaming_config.json", 509L, "74fe5ddebd63b17caf59e8a3b18c17547ff7bce1642050edbb1c3962674f8950"),
                PinnedModelFile("tokenizer.bin", 249_974L, "6884b35fd6377d4c4d32336a0bc152f36b64d1e45b6503683cdc238250a8472d")
            ),
            totalSizeBytes = 45_397_987L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-small-streaming-en",
            displayName = "Moonshine Streaming Small (English)",
            sizeTier = "small",
            languageCode = "en",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-small",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/small-streaming-en/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 2_870_320L, "100d4806a3ba19b739fa9ae5c952e4d5267983090eea4a085e08d3e0bfd6875b"),
                PinnedModelFile("cross_kv.ort", 5_356_496L, "aa0ed033b7065ef744c36dce00228c708b43f2f2410e8ec782a960105c8595f7"),
                PinnedModelFile("decoder_kv.ort", 82_043_616L, "e4fae3869851b861177b5e1619c77ec9262365b2747ec322298d11753e88b38d"),
                PinnedModelFile("encoder.ort", 44_144_096L, "3d8f4b778135111f5c7653a7cc258e5809ef9fa9124bc85c03598c251460d012"),
                PinnedModelFile("frontend.model.ort", 26_992L, "4a8d5ef7e99a5e3011dbf09ffac4176056587f2aec20f885d606b9f55fbed408"),
                PinnedModelFile("frontend.weights.ort", 7_769_416L, "5379f3dfebe849c6cbacf84f0aa7441956f9572efe1720d44aa267e7dff93056"),
                PinnedModelFile("streaming_config.json", 512L, "26f02b6afb22d60871a5efd85c3d38e569cc0ddb6c5eb6e93d3260152ae8a47a"),
                PinnedModelFile("tokenizer.bin", 249_974L, "6884b35fd6377d4c4d32336a0bc152f36b64d1e45b6503683cdc238250a8472d")
            ),
            totalSizeBytes = 142_461_422L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-medium-streaming-en",
            displayName = "Moonshine Streaming Medium (English)",
            sizeTier = "medium",
            languageCode = "en",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-medium",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/medium-streaming-en/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 3_651_256L, "cbc25da09b781d3c7e4519fe7e7869d47caa6659e73b7d6f3dcc00613a5947af"),
                PinnedModelFile("cross_kv.ort", 11_643_720L, "5a93856515ee2ba577ab968f1238a55b84e6d4cc55b005f7d82d618d7b2db0fc"),
                PinnedModelFile("decoder_kv.ort", 147_137_432L, "83916c35fe11999ab1034cbc840602268b4f054282d4d7e0376ff2e55dcd4810"),
                PinnedModelFile("encoder.ort", 94_696_808L, "7886fa918eb1178c71fb1dbf4f5c3446f540c41270c6779f131c5c2a4ea5fb93"),
                PinnedModelFile("frontend.model.ort", 28_768L, "70d3b8de94e3b8e3b81b0fbb019e32a67d3eb40a174292e0db2e3536bdd833ba"),
                PinnedModelFile("frontend.weights.ort", 11_889_512L, "627934b415c8db6f275a14e59ff419436b27279e00bbc8ea30a274973dfc6dec"),
                PinnedModelFile("streaming_config.json", 513L, "28e83b7a28e91472692a035e0dae3116422ae43aeb2bef5ed822c44ce89b88af"),
                PinnedModelFile("tokenizer.bin", 249_974L, "6884b35fd6377d4c4d32336a0bc152f36b64d1e45b6503683cdc238250a8472d")
            ),
            totalSizeBytes = 269_297_983L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-de",
            displayName = "Moonshine Streaming Tiny (Deutsch)",
            sizeTier = "tiny",
            languageCode = "de",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-de",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-de/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "23b91142a35cfbc533a7f03ad8387d0b6d32856b465c6fe7a14ede44a254a345"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "25e6d9d4f16569c2ede7e23a381fe7c60cc4b0f141adc88580557d4530634f17"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "768b1464074fc4fb7327e8b863fc13dcd12cb7bbe8d8e9428fa7292f7fd9ca6e"),
                PinnedModelFile("encoder.ort", 7_674_856L, "8e3b10d69f53e37eded238ceee7c8eaecd83e1c3741133cba7497c2413ea3eb9"),
                PinnedModelFile("frontend.model.ort", 23_176L, "4445bb4c2f41b0dd993999e06dc9367a0dde0d42a2e777116e7d93be102dc43d"),
                PinnedModelFile("frontend.weights.ort", 2_093_280L, "233fda61d583403bbf13ea71b6ba2335fdf57eac71be85a97dcbb90a6c2f4186"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 103_319L, "5725ad3771a1339802f8cebeda0fa8f7723f5282b1ee726c2544774d7399b9a7")
            ),
            totalSizeBytes = 32_219_068L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-small-streaming-de",
            displayName = "Moonshine Streaming Small (Deutsch)",
            sizeTier = "small",
            languageCode = "de",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-small-de",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/small-streaming-de/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 2_869_296L, "be438a3eb12ba3697a9e474d20f899e52d8e27b43a6fc4c4c809d2a099646744"),
                PinnedModelFile("cross_kv.ort", 5_358_752L, "0c329cbf001bebbb9e34835e95676b9eb29e010405da46f65af511b8da16620e"),
                PinnedModelFile("decoder_kv.ort", 61_314_512L, "7da8ac9a1da2a486158ccde88c756fd876bf7f11ef1c2ba14b80e8edcd30028c"),
                PinnedModelFile("encoder.ort", 44_144_096L, "1aafdbef7cd56bb019d9d744654a3c21265e7442b0369d47528542b535829597"),
                PinnedModelFile("frontend.model.ort", 26_776L, "a93453223d93aa41d21691568cde3a01125fe00710a5f7004a825e1a322d3025"),
                PinnedModelFile("frontend.weights.ort", 7_769_280L, "8b417e2e0ee762e34d7163d24383823bb8bd1d037fb6966c32b3f86a3de4961f"),
                PinnedModelFile("streaming_config.json", 512L, "12d16c7f5ea6734d197b79baf47914ea7e996d6fca8d303a19aca10d0617cecc"),
                PinnedModelFile("tokenizer.bin", 103_319L, "5725ad3771a1339802f8cebeda0fa8f7723f5282b1ee726c2544774d7399b9a7")
            ),
            totalSizeBytes = 121_586_543L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-es",
            displayName = "Moonshine Streaming Tiny (Español)",
            sizeTier = "tiny",
            languageCode = "es",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-es",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-es/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "2efd97cd2ee7d89578dd1d429a849be9fe37ac81dd9c4e1d31c8a2e7f85d43e6"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "9e268b1b3bb0f9ff79bca6e76055d41298de0a5ba52505ee04907a2642efa3ae"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "7adf56b982df98e385d71823b9a40cf9296ae3a746efcf03f3d7bb4604032db0"),
                PinnedModelFile("encoder.ort", 7_674_856L, "58abb4ffff5161f2cc17535edd3d6e46679d37f1d0907068df9a5fca0e93ff97"),
                PinnedModelFile("frontend.model.ort", 23_176L, "9d19434b861de0c1d2aff52556911ae565cf3212ebe6d7f797c76c5c5066c2fc"),
                PinnedModelFile("frontend.weights.ort", 2_093_280L, "5e4d5471cd5d984d4b94a603d861539ebf1dc72de11b0cf13f38316725d5ce48"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 102_888L, "5fbb7d4314dcb18e03c5f975609e4a4cd572b22b01d2b2accb1b3e6830696f36")
            ),
            totalSizeBytes = 32_218_637L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-small-streaming-es",
            displayName = "Moonshine Streaming Small (Español)",
            sizeTier = "small",
            languageCode = "es",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-small-es",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/small-streaming-es/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 2_869_296L, "04b54114c8aab534222922640f7ca0882948ff9f6ed76777f6e184e55a8e8b15"),
                PinnedModelFile("cross_kv.ort", 5_358_752L, "4bfd0a641d72ccdae22751f86bbb2e25ff70c1fba4f81213f2415a1accff9618"),
                PinnedModelFile("decoder_kv.ort", 61_314_512L, "5b77c3d6baf801ef925a5bc54d7eb3db0c35ebbb86f8eaf5390d7f5bb42fef37"),
                PinnedModelFile("encoder.ort", 44_144_096L, "5fa525788d37493e1974f7293c49d54806bca2598de9fe140de3d05189e03045"),
                PinnedModelFile("frontend.model.ort", 26_776L, "69c76287f49db365aa278d4908ec450e69ca1b4bfb7e836159d963d623ee0c13"),
                PinnedModelFile("frontend.weights.ort", 7_769_280L, "2f5a0eb5f3004c9447810d74274a352746319a32144e31d95ef410f425b84dda"),
                PinnedModelFile("streaming_config.json", 512L, "12d16c7f5ea6734d197b79baf47914ea7e996d6fca8d303a19aca10d0617cecc"),
                PinnedModelFile("tokenizer.bin", 102_888L, "5fbb7d4314dcb18e03c5f975609e4a4cd572b22b01d2b2accb1b3e6830696f36")
            ),
            totalSizeBytes = 121_586_112L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-ar",
            displayName = "Moonshine Streaming Tiny (العربية)",
            sizeTier = "tiny",
            languageCode = "ar",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-ar",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-ar/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "9c1278a338b4ff268fc5741be01446d56ca9cba9ff5f4a75c5e1b2c2e2739361"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "e317af289233894f49da429d4561150c2f61ca86c1b9ca91c6edd3fb4fdeecb5"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "5c9a2bf2d9fc543fd4596b3ab4ab8d09f791aac5682eb1379fd8d59e34237db0"),
                PinnedModelFile("encoder.ort", 7_674_856L, "071afa0a97117353c3f5f6e9f6dc32b2b03929461ff51f25385d65a35177d940"),
                PinnedModelFile("frontend.model.ort", 23_176L, "04c552e66efe3f7206d0a69779864f93bf3cfaf2fa595c9ce5101c8e3854a414"),
                PinnedModelFile("frontend.weights.ort", 2_093_280L, "6cc4d70efffe757452996574d11065e7dac6a7ff0a9be3e2fec1d0266b062b0e"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 135_726L, "3acea39a89cdf44fa11f10bfdd7d05d9015d901999f8c8fa18988f19dcc6b267")
            ),
            totalSizeBytes = 32_251_475L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-ja",
            displayName = "Moonshine Streaming Tiny (日本語)",
            sizeTier = "tiny",
            languageCode = "ja",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-ja",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-ja/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "25f302e6203028e487d1b1f93db6fe5baf587373498062190160de70e0c4ae58"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "170ee70aeb3c82fd067193add0d1a8619cd16d4de80a5e0239dac12d956e8575"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "ccc047610727f9fe039212a0b2370a7f970e80776376a229181a76998ff5af20"),
                PinnedModelFile("encoder.ort", 7_674_856L, "5a5236ce22421f0e80173b8469c5c773c9f8b8765844c37257e5a2083ea08305"),
                PinnedModelFile("frontend.model.ort", 27_608L, "c6fdee4c81d421617b9571e43cf952dc1e7e4f45d0cb1dbf13104ee8af4ffd45"),
                PinnedModelFile("frontend.weights.ort", 2_093_288L, "673a7177f030da9ce948daa1af44ec5425b6f0825348aacb80f6a01c18e42a07"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 101_836L, "9f2599f20c3a9b03d79dbe122e443647c6589ce8e5c73e65e5c5d6f73485d5de")
            ),
            totalSizeBytes = 32_222_025L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-small-streaming-ja",
            displayName = "Moonshine Streaming Small (日本語)",
            sizeTier = "small",
            languageCode = "ja",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-small-ja",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/small-streaming-ja/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 2_869_296L, "edcf20b9d0bc0a92bc0ddf37d8b96599de35a6cbee970368ed74c774b055e546"),
                PinnedModelFile("cross_kv.ort", 5_358_752L, "fbd18ec7b9514391d7121f4d4abec1be05a60e94a0f174061428380bf772c3e7"),
                PinnedModelFile("decoder_kv.ort", 61_314_512L, "1246d81eeb96df05d0163dcd48ce271a061b01aa3aea047239fbde22485248be"),
                PinnedModelFile("encoder.ort", 44_144_096L, "526b28674f97f6331712ed44bb0727ce95dc2e0e139f9e70c6f0b7c8aa9c41d5"),
                PinnedModelFile("frontend.model.ort", 31_208L, "de65092295f011a39ee569f03d073e3564d94252efd74ebde16d720bcc43e38b"),
                PinnedModelFile("frontend.weights.ort", 7_769_288L, "4e89578a495a6c4dd5632e7acaf2fc38841e6831738c2702ef10f873125a14ec"),
                PinnedModelFile("streaming_config.json", 512L, "12d16c7f5ea6734d197b79baf47914ea7e996d6fca8d303a19aca10d0617cecc"),
                PinnedModelFile("tokenizer.bin", 101_836L, "9f2599f20c3a9b03d79dbe122e443647c6589ce8e5c73e65e5c5d6f73485d5de")
            ),
            totalSizeBytes = 121_589_500L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-vi",
            displayName = "Moonshine Streaming Tiny (Tiếng Việt)",
            sizeTier = "tiny",
            languageCode = "vi",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-vi",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-vi/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "8351344095ce2e7e8dca7a932c102c7976fd5031d9f50946c05fe4e8ea520cab"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "0a245cc6b617f9c3a2aebe3ba5e4e12dc6118750fb7e478ccb95fe629abe56cf"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "b398871f7668c667f9853758e1bd5ffb77d1ddf72f90ae73ecd4b1f05b3df1d9"),
                PinnedModelFile("encoder.ort", 7_674_856L, "832ee6f223d0e0e7a5ae6d2ee4edeaabb72740dee44530bf2d1e538d4ff935ea"),
                PinnedModelFile("frontend.model.ort", 23_176L, "fb8c8ae3cbc72f28e56a6f7577440b4e41e41a86b183d50ebd3d35215b712a7d"),
                PinnedModelFile("frontend.weights.ort", 2_093_280L, "beb51a94a57cb33ea740c23d7841ca2855e39fd9df7468a407dfd5eea471d8ca"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 95_323L, "004723b832413eca43dc95f5c1e14311fa78206f81e6bf99ce0e561c657ab209")
            ),
            totalSizeBytes = 32_211_072L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-zh",
            displayName = "Moonshine Streaming Tiny (中文)",
            sizeTier = "tiny",
            languageCode = "zh",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-zh",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-zh/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "84d1bed88310f5b6dd452203bcaffb765f017a7d06da8d84a898235ef5c90e12"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "22c2261f3120b766a91deceb4f32ca0bef0a8f2b181509ad0dc9fe6adbd0c23a"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "5caf9e4e9eaa39b93122338bfbad2917630afc51293f6229b935ae7df28bed33"),
                PinnedModelFile("encoder.ort", 7_674_856L, "0dbb59314c6009aaa65a183933cb2178b88b814c77973b7275d9070ded3a1dbd"),
                PinnedModelFile("frontend.model.ort", 27_608L, "d27a9c994b43fa6568121f502e8b99d511ffd0425d4090ffddcc82c9a5667971"),
                PinnedModelFile("frontend.weights.ort", 2_090_728L, "ac56e8ee7780e1f254ee26f2d9c9a3b3c6cfd2f6822cb3944924ae321f86dc50"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 74_587L, "f172da002a818b9968d5c7a995cc7c51acf2168331ab5f914b5b0860ceab8236")
            ),
            totalSizeBytes = 32_192_216L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        ),
        MoonshineModelSpec(
            id = "moonshine-v2-tiny-streaming-tl",
            displayName = "Moonshine Streaming Tiny (Tagalog)",
            sizeTier = "tiny",
            languageCode = "tl",
            format = MOONSHINE_V2_ORT_FORMAT,
            commitSha = MOONSHINE_VOICE_ASSETS_COMMIT,
            baseRepoUrl = "https://huggingface.co/moonshine-ai/moonshine-streaming-tiny-tl",
            repoUrl = MOONSHINE_VOICE_ASSETS_REPO_URL,
            baseDirPath = "model/tiny-streaming-tl/quantized_26_11_07",
            files = listOf(
                PinnedModelFile("adapter.ort", 1_318_472L, "a47413f3bab023770a82c3d2426edaac2571d4b6ef11f1de4f5ef04fe8921815"),
                PinnedModelFile("cross_kv.ort", 1_288_120L, "d449d3b4969cac1c0c07536c5c339bda1d8fa2768cebbfc81f4487f365a933bd"),
                PinnedModelFile("decoder_kv.ort", 19_717_336L, "7c34e8da5f52d98883a5a47ea5951fd33b2cdbde871189e623baf4f3accf96fc"),
                PinnedModelFile("encoder.ort", 7_674_856L, "4e38d2715f69d954e133ee0ade7608e3b0960c15f5b690278107b8a42f040ed4"),
                PinnedModelFile("frontend.model.ort", 27_608L, "a94955c8ef260db0f9cc04c96ab0d35fd59bab8d61acbb1b8b466dad638e0a87"),
                PinnedModelFile("frontend.weights.ort", 2_093_288L, "83a518fdf989752c52338031fd997d23f84ae9c1c45945a30cac91dcaba93518"),
                PinnedModelFile("streaming_config.json", 509L, "d31afd7c2dd5ee9ae3fa232312c5b42cb3e4fe1c6e9c53d885f2bea63023790a"),
                PinnedModelFile("tokenizer.bin", 91_356L, "f1d4f9f04a3943a535cf3ad53329ae465237dd4a11bd38c5a9db47a9164bf892")
            ),
            totalSizeBytes = 32_211_545L,
            licenseName = "MIT",
            licenseUrl = MOONSHINE_LICENSE_URL,
            attributionNotice = MOONSHINE_ATTRIBUTION_NOTICE,
            commercialUseNote = MOONSHINE_COMMERCIAL_USE_NOTE,
            formatNote = MOONSHINE_FORMAT_NOTE
        )
    )

    fun findMoonshineById(id: String): MoonshineModelSpec? = moonshineModels.firstOrNull { it.id == id }

    fun moonshineModelsForLocale(locale: String): List<MoonshineModelSpec> {
        val base = KeyboardLocales.baseLang(locale)
        return moonshineModels.filter { it.languageCode == base }
    }

    private const val SILERO_VAD_COMMIT = "63d4a2a7bfce8cd9bb39ed8fa0afcb5236d73e01"
    private const val SILERO_VAD_VERSION = "v6.3"
    private const val SILERO_VAD_REPO_URL = "https://github.com/snakers4/silero-vad"
    private const val SILERO_VAD_LICENSE_URL =
        "https://raw.githubusercontent.com/snakers4/silero-vad/$SILERO_VAD_COMMIT/LICENSE"

    /**
     * Pinned optional neural VAD model (kept separate from [allModels] until downloader UI and
     * native Sherpa-ONNX VAD session wiring are enabled, so existing speech/LLM pickers and
     * [LocalModelManager] validators remain unaffected).
     */
    data class SileroVadModelSpec(
        val id: String,
        val displayName: String,
        val version: String,
        val fileName: String,
        val format: String,
        val commitSha: String,
        val downloadUrl: String,
        val repoUrl: String,
        val supportedSampleRatesHz: Set<Int>,
        val windowSamplesAt16kHz: Int,
        val contextSamplesAt16kHz: Int,
        val defaultThreshold: Float,
        val exactSizeBytes: Long,
        val sha256: String,
        val licenseName: String,
        val licenseUrl: String,
        val attributionNotice: String,
        val commercialUseNote: String,
        val formatNote: String
    ) {
        fun supportsSampleRate(sampleRateHz: Int): Boolean =
            sampleRateHz in supportedSampleRatesHz
    }

    val vadModels: List<SileroVadModelSpec> = listOf(
        SileroVadModelSpec(
            id = "silero-vad-v6.3-onnx",
            displayName = "Silero VAD v6.3 (ONNX)",
            version = SILERO_VAD_VERSION,
            fileName = "silero_vad.onnx",
            format = "ONNX (IR v8, stateful v5+ signature: input/state/sr -> output/stateN)",
            commitSha = SILERO_VAD_COMMIT,
            downloadUrl = "https://raw.githubusercontent.com/snakers4/silero-vad/$SILERO_VAD_COMMIT/src/silero_vad/data/silero_vad.onnx",
            repoUrl = SILERO_VAD_REPO_URL,
            supportedSampleRatesHz = setOf(8_000, 16_000),
            windowSamplesAt16kHz = 512,
            contextSamplesAt16kHz = 64,
            defaultThreshold = 0.5f,
            exactSizeBytes = 2_204_103L,
            sha256 = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
            licenseName = "MIT",
            licenseUrl = SILERO_VAD_LICENSE_URL,
            attributionNotice = "Silero Team — snakers4/silero-vad ($SILERO_VAD_VERSION)",
            commercialUseNote = "Permitted (MIT). Preserve Copyright (c) 2020-present Silero Team notice when redistributing.",
            formatNote = "Upstream stateful ONNX model (~2.10 MiB; 512-sample window + 64-sample context at 16 kHz, 256 + 32 at 8 kHz, state shape [2, 1, 128]). Matches sherpa-onnx silero-vad-model.cc v5+ signature (no duplicate ONNX Runtime .so needed). Verify exact byte size and SHA-256 via DownloadIntegrityVerifier and confirm runtime ONNX opset compatibility with sherpa-onnx 2.0.3 before enabling live loading."
        )
    )

    fun findVadById(id: String): SileroVadModelSpec? = vadModels.firstOrNull { it.id == id }

    fun recommendedVad(): SileroVadModelSpec = vadModels.first()

    fun findById(id: String): LocalModelSpec? = allModels.firstOrNull { it.id == id }

    fun recommendedWhisper(): LocalModelSpec = whisperModels.first { it.isRecommended }

    fun recommendedSherpa(): LocalModelSpec = sherpaModels.first { it.isRecommended }

    fun recommendedLlm(): LocalModelSpec = llmModels.first { it.isRecommended }

    fun recommendedAudioLlm(): LocalModelSpec = audioLlmModels.first { it.isRecommended }

    private const val ID_FASTCONFORMER_DE = "sherpa-fastconformer-de-pc-int8"
    private const val ID_ZIPFORMER_DE = "sherpa-streaming-zipformer-de"
    private const val ID_CANARY_180M = "sherpa-canary-180m-flash-int8"
    private const val ID_PARAKEET_V2_EN = "sherpa-parakeet-v2-en-int8"
    private const val ID_PARAKEET_ULTRA = "sherpa-parakeet-ultra-0.6b-int8"
    private const val ID_NEMOTRON_MULTILINGUAL = "sherpa-nemotron-3.5-streaming-multilingual-int8"
    private const val ID_WHISPER_TINY = "whisper-tiny-q5_1"
    private const val ID_WHISPER_BASE = "whisper-base-q5_1"
    private const val ID_WHISPER_SMALL = "whisper-small-q5_1"
    private const val ID_WHISPER_LARGE_V3_TURBO = "whisper-large-v3-turbo-q5_0"

    private val CANARY_4_LANGS = setOf("de", "en", "fr", "es")

    data class SpeechModelRecommendation(
        val spec: LocalModelSpec,
        val normalizedLocale: String,
        val approxSizeMb: Int,
        val minRamGb: Int,
        val fitsDeviceRam: Boolean,
        val supportsMultilingualCodeSwitching: Boolean,
        val guidanceDe: String,
        val guidanceEn: String
    )

    /**
     * Normalizes regional BCP-47 tags and legacy ISO codes (e.g. `de-AT`, `en_GB`,
     * `es-MX`, `fr-CA`, `pt-BR`, `zh-Hans-CN`, `iw-IL`, `in-ID`, `no-NO`, `colemak`)
     * to the lowercase base language code used by speech model catalogs.
     */
    fun normalizeSpeechLocale(locale: String): String {
        val trimmed = locale.trim()
        if (trimmed.isEmpty()) return "en"
        val spec = KeyboardLocales.findSpec(trimmed)
        val base = spec?.baseLanguage?.lowercase() ?: KeyboardLocales.baseLang(trimmed)
        return when (base) {
            "iw" -> "he"
            "in" -> "id"
            "no" -> "nb"
            else -> base
        }
    }

    @JvmOverloads
    fun recommendedForLocale(
        locale: String,
        multilingual: Boolean = false,
        totalRamGb: Int? = null
    ): LocalModelSpec {
        val base = normalizeSpeechLocale(locale)
        if (totalRamGb != null) {
            return recommendedForLocaleAndRam(base, multilingual, totalRamGb)
        }
        if (multilingual) {
            return when {
                base in NEMOTRON_MULTILINGUAL_LANGS ->
                    findById(ID_NEMOTRON_MULTILINGUAL) ?: recommendedSherpa()
                base in EUROPEAN_25_LANGS ->
                    findById(ID_PARAKEET_ULTRA) ?: recommendedSherpa()
                else -> recommendedWhisper()
            }
        }
        return when {
            base == "de" -> findById(ID_FASTCONFORMER_DE) ?: recommendedSherpa()
            base in CANARY_4_LANGS -> findById(ID_CANARY_180M) ?: recommendedSherpa()
            base in EUROPEAN_25_LANGS -> findById(ID_PARAKEET_ULTRA) ?: recommendedSherpa()
            else -> recommendedWhisper()
        }
    }

    private fun recommendedForLocaleAndRam(
        base: String,
        multilingual: Boolean,
        totalRamGb: Int
    ): LocalModelSpec {
        if (totalRamGb <= 2) {
            return if (!multilingual && base == "de") {
                findById(ID_ZIPFORMER_DE) ?: findById(ID_WHISPER_TINY) ?: recommendedWhisper()
            } else {
                findById(ID_WHISPER_TINY) ?: recommendedWhisper()
            }
        }

        if (multilingual) {
            return when {
                totalRamGb >= 6 && base in NEMOTRON_MULTILINGUAL_LANGS ->
                    findById(ID_NEMOTRON_MULTILINGUAL) ?: bestWhisperForRam(totalRamGb)
                totalRamGb >= 6 && base in EUROPEAN_25_LANGS ->
                    findById(ID_PARAKEET_ULTRA) ?: bestWhisperForRam(totalRamGb)
                else -> bestWhisperForRam(totalRamGb)
            }
        }

        return when {
            base == "de" -> findById(ID_FASTCONFORMER_DE) ?: bestWhisperForRam(totalRamGb)
            base == "en" && totalRamGb >= 6 ->
                findById(ID_PARAKEET_V2_EN) ?: findById(ID_CANARY_180M) ?: bestWhisperForRam(totalRamGb)
            base in CANARY_4_LANGS ->
                findById(ID_CANARY_180M) ?: bestWhisperForRam(totalRamGb)
            totalRamGb >= 6 && base in EUROPEAN_25_LANGS ->
                findById(ID_PARAKEET_ULTRA) ?: bestWhisperForRam(totalRamGb)
            totalRamGb >= 6 && base in NEMOTRON_MULTILINGUAL_LANGS ->
                findById(ID_NEMOTRON_MULTILINGUAL) ?: bestWhisperForRam(totalRamGb)
            else -> bestWhisperForRam(totalRamGb)
        }
    }

    private fun bestWhisperForRam(totalRamGb: Int): LocalModelSpec = when {
        totalRamGb >= 8 -> findById(ID_WHISPER_LARGE_V3_TURBO) ?: recommendedWhisper()
        totalRamGb >= 4 -> findById(ID_WHISPER_SMALL) ?: recommendedWhisper()
        totalRamGb >= 3 -> findById(ID_WHISPER_BASE) ?: recommendedWhisper()
        else -> findById(ID_WHISPER_TINY) ?: recommendedWhisper()
    }

    @JvmOverloads
    fun speechRecommendationGuidance(
        locale: String,
        multilingual: Boolean = false,
        totalRamGb: Int? = null
    ): SpeechModelRecommendation {
        val normalized = normalizeSpeechLocale(locale)
        val spec = recommendedForLocale(normalized, multilingual = multilingual, totalRamGb = totalRamGb)
        val fitsRam = totalRamGb == null || spec.minRamGb <= totalRamGb
        val modeDe = if (multilingual) "mehrsprachig" else normalized.uppercase()
        val modeEn = if (multilingual) "multilingual" else normalized.uppercase()
        val ramNoteDe = if (fitsRam) {
            "ab ${spec.minRamGb} GB RAM"
        } else {
            "benötigt ${spec.minRamGb} GB RAM (Gerät: $totalRamGb GB)"
        }
        val ramNoteEn = if (fitsRam) {
            "requires ${spec.minRamGb}+ GB RAM"
        } else {
            "requires ${spec.minRamGb} GB RAM (device: $totalRamGb GB)"
        }
        return SpeechModelRecommendation(
            spec = spec,
            normalizedLocale = normalized,
            approxSizeMb = spec.approxSizeMb,
            minRamGb = spec.minRamGb,
            fitsDeviceRam = fitsRam,
            supportsMultilingualCodeSwitching = spec.supportsMultilingualCodeSwitching,
            guidanceDe = "${spec.displayName} (~${spec.approxSizeMb} MB, $ramNoteDe, $modeDe)",
            guidanceEn = "${spec.displayName} (~${spec.approxSizeMb} MB, $ramNoteEn, $modeEn)"
        )
    }

    /**
     * Focused beginner list: one fast single-language speech model for [locale]
     * plus one multilingual speech model, without exposing the full legacy matrix.
     * Never returns models that do not support [locale]; when [totalRamGb] is
     * provided (>= 2 GB), never exceeds the device RAM budget.
     */
    @JvmOverloads
    fun curatedPrimarySpeechModels(
        locale: String,
        totalRamGb: Int? = null
    ): List<LocalModelSpec> {
        val fastLocal = recommendedForLocale(locale, multilingual = false, totalRamGb = totalRamGb)
        val multilingual = recommendedForLocale(locale, multilingual = true, totalRamGb = totalRamGb)
        val candidates = listOf(fastLocal, multilingual)
            .filter { it.supportsLocale(locale) }
            .distinctBy { it.id }

        if (totalRamGb != null) {
            val ramFitting = if (totalRamGb >= 2) {
                candidates.filter { it.minRamGb <= totalRamGb }
            } else {
                candidates
            }
            return ramFitting.ifEmpty {
                listOf(recommendedForLocale(locale, multilingual = false, totalRamGb = totalRamGb))
            }
        }

        // Preserve Sherpa-first behavior for RAM-unspecified callers when a Sherpa model supports the locale.
        val sherpaSupported = candidates.filter { it.kind.isSherpa }
        return sherpaSupported.ifEmpty { candidates }
    }
}
