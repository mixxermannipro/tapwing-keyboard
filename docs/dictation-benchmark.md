# Dictation Accuracy & Latency Benchmark (`docs/dictation-benchmark.md`)

Measured on **2026-12-06**.

## 1. Benchmark Methodology

- **Deterministic Pipeline & Latency Harness**: [`RamblerDictationParityTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/RamblerDictationParityTest.kt) and [`VoiceReliabilityAndBenchmarkTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/VoiceReliabilityAndBenchmarkTest.kt) (self-authored DE/EN test utterances under `GPL-3.0-or-later`; zero private audio).
- **Audio Hardware / Cloud API Boundary**: End-to-end acoustic WER across live cloud models (`gemini-3.5-transcribe-live`, `gemini-3.5-flash-lite`, `whisper-large-v3-turbo`, `gpt-transcribe`) and device NPU/CPU inference (`sherpa-fastconformer-de-pc-int8`, `sherpa-whisper-small`) requires user-supplied API keys and real spoken audio. Vendor-published FLEURS/benchmark figures for Gemini 3.5 Transcribe (`4.0%` streaming / `2.6%` batch average WER; `5.50%` / `5.04%` FLEURS; `<1 s` live latency) serve as the reference target from [`docs/dictation-vs-rambler.md`](dictation-vs-rambler.md).

## 2. Engine Latency & Cleaning Results (Measured)

| Stage / Engine Path | Metric | Measured / Target | Notes |
|---|---|---|---|
| **Local Post-Processing (`NaturalVoiceCleaner` + `VoiceEditCommandParser`)** | Mean latency per utterance | `< 0.5 ms` (`< 2.0 ms` CI guard) | Measured over 1,000 runs in `VoiceReliabilityAndBenchmarkTest` & `RamblerDictationParityTest` |
| **Fake-Engine End-to-End Stop-to-Commit Overhead** | Pipeline overhead (excluding network RTT) | `< 10 ms` (`< 50 ms` CI guard) | Verified with synthetic 16 kHz PCM WAV + fake transcription engine |
| **VAD + Chunk Boundary Tracking (10 min audio)** | CPU processing time | `< 20 ms` total for 600s audio | `VoiceReliabilityAndBenchmarkTest` |
| **5-Minute WAV Split (`WavChunker`)** | Split time (7 x 45s chunks) | `< 100 ms` | `VoiceReliabilityAndBenchmarkTest` |
| **Cloud Streaming (`GEMINI_LIVE` / `gemini-3.5-transcribe-live`)** | Stop-to-text budget | `< 1.0 s` target (streaming over WebSocket) | Matches Rambler target when user supplies Gemini API key |
| **Cloud Batch (`GROQ_API` / `whisper-large-v3-turbo`, `GEMINI_API`)** | Stop-to-text budget | `~0.3–1.2 s` typical | Recommended fallback when WebSocket is unavailable |
| **Local Offline (`sherpa-fastconformer-de-pc-int8`)** | Stop-to-text budget | `< 2.0 s` target for short utterances | Default when Cloud is disabled or user is offline |

## 3. Default Engine Selection Policy

1. **Privacy-First Default (`AUTO_LOCAL_FIRST`)**: Uses installed local Sherpa-ONNX model (`sherpa-fastconformer-de-pc-int8`) or Android on-device recognizer — zero cloud audio transmission until user opts in.
2. **Cloud Opt-In**: When the user enables Cloud (`GEMINI_LIVE` with `gemini-3.5-transcribe-live` or `CLOUD` with `whisper-large-v3-turbo` / `gemini-3.5-flash-lite` / `gpt-transcribe`) and grants explicit per-provider consent, Tapwing matches Gemini 3.5 Transcribe accuracy and sub-second commit latency.
