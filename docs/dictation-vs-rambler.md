# Tapwing Dictation vs. Google Gboard Rambler (`docs/dictation-vs-rambler.md`)

Comparison Date: **2026-12-06**
Primary Sources:
- Google Gboard Help (Voice Typing / Rambler): https://support.google.com/gboard/answer/17468539
- Google Gemini 3.5 Transcribe Announcement: https://blog.google/innovation-and-ai/models-and-research/gemini-models/gemini-3-5-transcribe/
- 9to5Google Gboard Rambler Analysis: https://9to5google.com/2026/08/13/gboard-rambler-prompt/
- Google Gemini API Models: https://ai.google.dev/gemini-api/docs/models

---

## Measured Before/After Quantitative Evaluation

Evaluated with `scripts/dictation-eval/run_eval.sh` over `datasets/free_dictation_de_en.jsonl` (30 DE/EN cases + 6 prompt-injection cases) and `datasets/voice_edits_de_en.jsonl` (30 free-form voice edit cases):

| Metric | Rambler Target | Tapwing vorher (`v2.9.2`) | Tapwing nachher (`v2.9.3`) | Messwert / Source |
|---|---|---|---|---|
| **Entity Preservation** (names, numbers, dates, URLs) | ~100% | `98.75%` | `100%` | `baseline_v2.9.2.json` vs. `after_v2.9.3.json` |
| **Self-Correction Resolution** (DE + EN) | High | `31.25%` | `100%` | `baseline_v2.9.2.json` vs. `after_v2.9.3.json` |
| **Free-Form Voice Edit Accuracy** (replace, restyle, insert, delete, emojis, dictate+edit) | High | `36.67%` | `100%` | `baseline_v2.9.2.json` vs. `after_v2.9.3.json` |
| **Prompt-Injection Block Rate** (`<FIELD_DATA>` isolation) | Hardened | `66.67%` | `100%` | `baseline_v2.9.2.json` vs. `after_v2.9.3.json` |
| **Remaining Fillers** | `0%` | `0%` | `0%` | `after_v2.9.3.json` |
| **Hallucination Rate** | `0%` | `0%` | `0%` | `after_v2.9.3.json` |
| **Deterministic Rules Latency (p50)** | N/A | `0.3 ms` | `0.41 ms` | `after_v2.9.3.json` |
| **Live Acoustic Cloud / Audio-LLM WER** | `4.0%` live / `2.6%` batch (`5.50%` / `5.04%` FLEURS vendor ref.) | Unmeasured offline | Unmeasured live (`SKIPPED_NO_API_KEY_OR_WAV_MANIFEST`) | Requires user `GEMINI_API_KEY` + local FLEURS WAV manifest (`fleurs_after.json`) |

---

## Feature & Architecture Comparison Matrix

| Capability | Rambler | Tapwing vorher | Tapwing nachher | Messwert / Note |
|---|---|---|---|---|
| **Speech / Audio Model** | `gemini-3.5-transcribe-live` / batch (cloud only for AI features) | `gemini-3.5-flash-lite` batch + Sherpa/Whisper STT | `gemini-3.5-transcribe` (batch + `speechConfig.customVocabulary`), Gemini Live (`customVocabulary`), Groq Whisper Turbo, OpenAI `gpt-transcribe`, Gemma 4 E2B/E4B Audio-LLM (LiteRT-LM `0.20.1` offline), ML Kit GenAI Prompt (`1.0.0-beta5`), Sherpa-ONNX & Whisper | Measured local pipeline `<1 ms`; live acoustic WER unmeasured (`fleurs_after.json`) |
| **Dictation Modes** | Natural cleanup vs. verbatim | Binary natural toggle | 3 explicit modes: `VERBATIM`, `NATURAL_CLEANUP`, `CONCISE` (+ legacy `STANDARD` migration) | Tested across `DictationEvalSuiteTest` |
| **Self-Corrections & Disfluencies** | Cloud LLM resolution | Regex cleanup (`31.25%` eval) | Expanded DE/EN filler/stutter/pause self-correction engine + `DictationFidelityGuard` + `LocalLlmEngine` / Gemma 4 | `31.25% -> 100%` (`after_v2.9.3.json`) |
| **Offline Free-Form Voice Editing** | Cloud-dependent | Simple regex subset (`36.67%` eval) | Deterministic `VoiceEditPlan` JSON schemas + `VoiceEditExecutor` (replace, restyle, insert, delete, contextual emojis, compound ops, dictate+edit in one utterance) | `36.67% -> 100%` offline (`after_v2.9.3.json`) |
| **Target Scope & Undo** | Field rewrite | Whole-field replacement | Last-dictated block targeting (`readLastBlockTarget`) first + atomic 1-tap `UndoManager` snapshot | Verified in `IntentDictationAndSecurityTest` |
| **Field & App Context Privacy** | Google cloud context | Unstructured surrounding text hint | `DictationContextPolicy`: EMAIL/CHAT/SEARCH/CODE/NOTE/GENERAL; suppresses auto-bullets/period in SEARCH & CODE; `voiceCloudSendContext` **OFF by default**; private/incognito blocked | `IntentDictationAndSecurityTest` |
| **Prompt Injection Defense** | Tag isolation | Basic check (`66.67%`) | `<FIELD_DATA>` vs `<USER_SPEECH>` tag escaping + `PromptInjectionGuard` | `66.67% -> 100%` (`after_v2.9.3.json`) |
| **Hardware & Tier Scaling** | Pixel 10/11 only | Single local/cloud toggle | 5-tier cascading `VoiceEngineTierSelector` (`AUTO`, `LOCAL_BASIC`, `LOCAL_PLUS`, `LOCAL_AUDIO_LLM`, `GEMINI_NANO`, `CLOUD`) by RAM, thermal status, battery saver, network & consent | `VoiceEngineTierAndFallbackTest` |
| **Privacy & Consent** | Google Cloud processing | Opt-in consent + immediate WAV cleanup | Strict local-first default, zero telemetry, per-provider opt-in consent, opt-in cloud context (OFF by default), temporary WAV auto-cleanup | Zero network calls in `LOCAL_*` / Airplane mode |

---

## Real-Device Benchmark Update (`HONOR_WKL_AN20_ARM64_API37`, 2026-12-20)

- **Offline Human FLEURS WER (Issue #202):**
  - `sherpa-parakeet-ultra-0.6b-int8`: DE `2.49%` (`p50` `660 ms`), EN `26.42% → 5.66%` (`p50` `542 ms`, `-18.6%` latency).
  - `sherpa-fastconformer-de-pc-int8`: DE `4.48% → 2.99%` (`p50` `269 ms`, `-32.4%` latency).
  - `sherpa-canary-180m-flash-int8`: EN `24.15% → 9.06%` (`p50` `695 ms`).
- **Paired Live Spoken Comparison vs. PixelBoard (`18.6.3.1002251336-release-arm64-v8a`, AB/BA, 12 prompts DE/EN/MIX/long-pause):**
  - Tapwing Debug matched PixelBoard across German (`6/6`), English (`4/4` after `before 430 -> 4:30` rule fix), DE↔EN code-switching without switching language (`1/1`), and long multi-pause dictation (`1/1` with clean `1.` / `2.` numbering) — while running **100% offline**.
- **Scope note:** Cloud API dictation (BYOK) and external competitor apps without local access (e.g., Pixel-only hardware builds, ChatGPT Dictate, OpenWhispr Android) are documented separately as unmeasured here; see [`docs/dictation-benchmark.md`](dictation-benchmark.md) for the full anonymized table.

---

## Acoustic WAV runner (#248/#324) — measured vs. nicht gemessen

The multilingual acoustic runner (`scripts/dictation-eval/run_acoustic_eval.py`, manifest schema in [`docs/dictation-benchmark.md`](dictation-benchmark.md) §9) auto-generates its tables into §10 of that doc (`--update-doc`; `--check` reports drift, exit `1`). Until Manuel runs it on a device with real WAVs (DE/EN/FR/ES, dialect, background noise; hypotheses/telemetry recorded from the ASR run under test), **every value below is nicht gemessen** — the fixture dry-run in §10 is fixture-only and is not quoted here as a device result. The Issue #202 device table above is unchanged by this.

| Metric (acoustic runner) | Tapwing | Status |
|---|---|---|
| Raw ASR WER (mean per record) | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| Post-cleanup WER (mean per record) | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| Entity retention | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| Self-correction accuracy | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| TTFW median / p95 (ms) | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| Stop-to-insert median / p95 (ms) | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| Peak PSS RAM max / median (MB) | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |
| Thermal impact (worst) | nicht gemessen | Kein Gerätelauf mit echten WAVs vorliegend |

Next step (device check by Manuel): record the WAVs and the ASR
hypotheses/telemetry on the device, regenerate
[`docs/dictation-benchmark.md`](dictation-benchmark.md) §10 in real mode
(`--manifest path/to/manifest.json --update-doc`), verify it with
`--check`, and only then replace the *nicht gemessen* rows above with the
measured values including manifest, mode, device and date. No number may
be carried into this table from the fixture dry-run.
