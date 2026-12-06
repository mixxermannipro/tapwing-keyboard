# Tapwing Intent-Based Dictation Plan (`docs/rambler-plan.md`)

Date: **2026-12-06**
Issue: `mixxermannipro/tapwing-keyboard#132`

---

## 1. Problem & Goal

Before `#132`, Tapwing processed dictation mostly as a linear chain: STT -> regex rules (`NaturalVoiceCleaner`) -> regex edit matching (`VoiceEditCommandParser`) -> rigid `DictationFidelityGuard` -> optional text cleanup (`CleanupPromptBuilder`). Meanwhile, `v2.9.2` also suffered a fatal R8 release startup crash in `MlKitInitProvider` due to stripped `ComponentRegistrar` constructors.

Our goal is an **intent-based dictation and free-form voice editing system** that matches or exceeds Google Gboard Rambler in understanding, accuracy, editing flexibility, and speed — while keeping **full offline capability, zero telemetry, per-provider consent, and broad Android 10+ (`minSdk 29`) support** within free local and free-tier cloud options.

---

## 2. Core Architecture

### 2.1 Three Dictation Modes (`VoiceDictationMode`)
1. **Verbatim (`VERBATIM`):** Literal transcript with minimal formatting (migrated cleanly from legacy `STANDARD`).
2. **Clean (`NATURAL_CLEANUP`, default):** Removes fillers, stutters, and false starts; resolves mid-sentence self-corrections; applies grammar, punctuation, paragraphs, lists, and field-aware formatting while preserving 100% of non-corrected facts/names/numbers.
3. **Concise (`CONCISE`):** Condenses verbose phrasing into crisp, ready-to-send wording ("take the important parts") while strictly enforcing preservation of names, numbers, dates, currency amounts, URLs, emails, and personal dictionary terms.

### 2.2 Intent Classification & Structured Edit Plans (`VoiceEditPlan` + `VoiceEditExecutor`)
- Every utterance resolves to one of three plan types:
  - `VoicePlan.Dictate(text)`
  - `VoicePlan.Edit(ops: List<VoiceEditOp>)`
  - `VoicePlan.DictateAndEdit(text, ops: List<VoiceEditOp>)`
- Allowlisted `VoiceEditOp` operations:
  - `Replace(target, replacement, scope)` with tolerant fuzzy fallback (exact -> case-insensitive -> umlaut-folded -> bounded Levenshtein)
  - `Restyle(style, scope)` (`PROFESSIONAL`, `POLITE`, `CASUAL`, `CONCISE`, `EMOTIVE`, `BULLET_LIST`, `PROOFREAD`, `REPHRASE`, `SUMMARIZE`)
  - `Insert(position, text, anchor)`
  - `Delete(target, scope)`
  - `AddEmoji(query, count, contextual)` (context-aware selection from `EmojiCatalog`, never hardcoded)
- **Target Scoping Priority:** Active selection -> verified `lastDictatedBlock` immediately before cursor -> full field text.
- **Single Atomic Undo + Visible Diff Chip:** Every voice insertion or edit records a single undo entry and shows an actionable summary chip (e.g., `Samstag → Sonntag · Rückgängig`).
- **Offline Parity:** Both rule/heuristic parsing (`VoiceEditCommandParser`) and `VoiceEditExecutor` support combined multi-op edits and dictation+command in the same utterance **100% offline in airplane mode**.

### 2.3 Prompt-Injection Isolation (`PromptInjectionGuard`)
- Voice commands are parsed **only** from `<USER_SPEECH>` (the user's microphone transcript).
- Editor text (e.g., quoted incoming emails) is wrapped in `<FIELD_DATA>...</FIELD_DATA>` with control tokens stripped and treated strictly as passive data.
- `VoiceEditPlanParser` strictly validates JSON against the allowlist (rejecting `send`, `share`, `open_url`, or field-escape ops) and blocks echoed canary instructions.

### 2.4 Five Engine Tiers & Cascading Fallback (`VoiceEngineTierSelector`)
1. `CLOUD` (`gemini-3.5-transcribe` / `gemini-3.5-transcribe-live` with `customVocabulary`, or Groq `whisper-large-v3-turbo` + free-tier LLM, or OpenAI-compatible) — opt-in only with `CloudConsent` + API key.
2. `GEMINI_NANO` (`com.google.mlkit:genai-prompt:1.0.0-beta5` + proofreading/rewriting fallback) — zero-cost on-device on AICore devices.
3. `LOCAL_AUDIO_LLM` (Gemma 4 E2B / E4B `.litertlm` via `litertlm-android:0.20.1`) — native on-device multimodal audio understanding on 6–8+ GB devices (`docs/local-audio-llm.md`).
4. `LOCAL_PLUS` (Sherpa-ONNX / Whisper STT + local GGUF LLM via Llamatik).
5. `LOCAL_BASIC` (Sherpa-ONNX / Android on-device STT + 9-language `NaturalVoiceCleaner` + `VoiceEditCommandParser` + `VoiceEditExecutor`).

Auto-selection considers RAM, thermal status, network availability, installed models, privacy mode, and explicit `CloudConsent`, cascading cleanly on failure.

### 2.5 Context, Speed & 9 Languages
- **Field & App Context (`DictationContextPolicy`):** Differentiates `EMAIL`, `CHAT`, `SEARCH`, `CODE`, `NOTE`, `GENERAL` (e.g. `CODE`/`SEARCH` suppress auto-punctuation/lists).
- **Strict Context Privacy:** `privateEditor`, `incognitoMode`, and `IME_FLAG_NO_PERSONALIZED_LEARNING` never read surrounding text or custom vocabulary. Cloud engines receive surrounding text **only** when `voiceCloudSendContext` (default `false`) is explicitly enabled.
- **Latency Optimizations:** Mic-press warming inside `VoiceSessionCoordinator` / `TapwingVoiceController` (preserving `BatteryEfficiencyTest` zero-eager-load on keyboard open), prompt/vocab caching, and incremental segment pre-cleaning during speech.
- **9 Languages:** Filler, self-correction, discard, and punctuation rules across all 9 Tapwing locales (`de`, `en`, `fr`, `es`, `it`, `pt`, `nl`, `pl`, `tr`).

---

## 3. Rollout & Verification

1. **PR 1 (`fix/release-mlkit-r8-crash-and-eval-baseline`):** Fix R8 `ComponentRegistrar` startup crash, verify release APK on emulator, add `AGENTS.md`, `docs/rambler-plan.md`, `docs/local-audio-llm.md`, and `scripts/dictation-eval/` with baseline `v2.9.2` metrics.
2. **PR 2 (`feat/intent-dictation-core`):** Implement 3 modes, `VoiceEditPlan` + `VoiceEditExecutor`, `PromptInjectionGuard`, combined/trailing commands, tolerant fuzzy replace, contextual emojis, 9-language rules, `DictationContextPolicy`, and last-block targeting.
3. **PR 3 (`feat/rambler-engines-litert-and-ui`):** Integrate `litertlm-android:0.20.1` (Gemma 4 E2B/E4B), `genai-prompt:1.0.0-beta5`, `gemini-3.5-transcribe` + `customVocabulary`, `VoiceEngineTierSelector`, mic-press pre-warming, Settings UI + 9-locale strings, post-change eval metrics, `docs/dictation-vs-rambler.md`, privacy docs, and APK + Play Store release workflow updates.
