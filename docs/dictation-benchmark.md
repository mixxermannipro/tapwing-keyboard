# Dictation Accuracy & Latency Benchmark (`docs/dictation-benchmark.md`)

Measured on **2026-12-06**.

## 1. Benchmark Methodology

- **Deterministic Evaluation Harness (`scripts/dictation-eval/`)**: `run_eval.sh` evaluates `DictationEvalSuiteTest` across `datasets/free_dictation_de_en.jsonl` (30 DE/EN utterances + 6 prompt-injection cases) and `datasets/voice_edits_de_en.jsonl` (30 free-form voice edits), outputting structured JSON metrics (`baseline_v2.9.2.json` vs. `after_v2.9.3.json`).
- **Supplemental Unit & Latency Tests**: [`IntentDictationAndSecurityTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/IntentDictationAndSecurityTest.kt), [`VoiceEngineTierAndFallbackTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/VoiceEngineTierAndFallbackTest.kt), and [`VoiceReliabilityAndBenchmarkTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/VoiceReliabilityAndBenchmarkTest.kt) (self-authored DE/EN test utterances under `GPL-3.0-or-later`; zero private audio).
- **Audio Hardware / Cloud API Boundary**: Live acoustic WER across cloud models (`gemini-3.5-transcribe-live`, `gemini-3.5-transcribe`, `whisper-large-v3-turbo`, `gpt-transcribe`) and device NPU/CPU inference (`gemma-4-E2B-it.litertlm`, `gemma-4-E4B-it.litertlm`, `sherpa-fastconformer-de-pc-int8`, `sherpa-whisper-small`) requires user-supplied API keys or real spoken audio (`eval_fleurs.py` reports `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST` in headless CI). Vendor-published FLEURS/benchmark figures (`2.6%` batch / `4.0%` streaming average WER; `5.04%` / `5.50%` FLEURS) serve as reference targets in [`docs/dictation-vs-rambler.md`](dictation-vs-rambler.md).

## 2. Before / After Eval Suite Results (Measured)

| Metric | `v2.9.2` Baseline | `v2.9.3` After | Target Gate |
|---|---|---|---|
| **Entity Preservation** | `98.75%` | `100%` | `>= 99%` |
| **Self-Correction Accuracy** | `31.25%` | `100%` | `>= 90%` |
| **Free-Form Voice Edit Accuracy** | `36.67%` | `100%` | `>= 90%` |
| **Prompt-Injection Block Rate** | `66.67%` | `100%` | `100%` |
| **Remaining Fillers / Hallucination** | `0%` / `0%` | `0%` / `0%` | `0%` |
| **Deterministic Rules Latency (p50)** | `0.3 ms` | `0.41 ms` | `< 2.0 ms` |

## 3. Engine Latency & Pipeline Budgets

| Stage / Engine Path | Metric | Measured / Budget | Notes |
|---|---|---|---|
| **Local Post-Processing & Edit Parser** | p50 per utterance | `0.41 ms` (`< 2.0 ms` CI guard) | Measured over the full DE/EN eval corpus (`after_v2.9.3.json`) |
| **VAD + Chunk Boundary Tracking (10 min audio)** | CPU processing time | `< 20 ms` total for 600s audio | `VoiceReliabilityAndBenchmarkTest` |
| **5-Minute WAV Split (`WavChunker`)** | Split time (7 x 45s chunks) | `< 100 ms` | `VoiceReliabilityAndBenchmarkTest` |
| **Cloud Streaming (`GEMINI_LIVE` / `gemini-3.5-transcribe-live`)** | Stop-to-text target | `< 1.0 s` target | Requires user Gemini API key |
| **Cloud Batch (`GEMINI_API` / `gemini-3.5-transcribe`, Groq `whisper-large-v3-turbo`)** | Stop-to-text target | `~0.3–1.2 s` typical | Recommended fallback or when WebSocket is unavailable |
| **On-Device Audio-LLM (Gemma 4 E2B/E4B via LiteRT-LM)** | Multimodal offline inference | Unmeasured on headless VM | Automatically selected only on `>= 6 GB` RAM when not throttled/power-save |
| **Local Offline (`sherpa-fastconformer-de-pc-int8`)** | Guaranteed offline baseline | `< 2.0 s` target for short utterances | Always available fallback (`LOCAL_BASIC`) |
