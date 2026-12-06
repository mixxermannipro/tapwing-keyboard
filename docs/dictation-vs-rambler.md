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
