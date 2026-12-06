# Tapwing Dictation vs. Google Gboard Rambler (`docs/dictation-vs-rambler.md`)

Comparison Date: **2026-12-06**
Primary Sources:
- Google Gboard Help (Voice Typing / Rambler): https://support.google.com/gboard/answer/17468539
- Google Gemini 3.5 Transcribe Announcement: https://blog.google/innovation-and-ai/models-and-research/gemini-models/gemini-3-5-transcribe/
- 9to5Google Gboard Rambler Analysis: https://9to5google.com/2026/08/13/gboard-rambler-prompt/
- Google Gemini API Models: https://ai.google.dev/gemini-api/docs/models

---

## Feature & Performance Comparison Matrix

| Capability | Google Gboard Rambler | Tapwing Today | Gap | Decision |
|---|---|---|---|---|
| **Core Speech Model** | Gemini 3.5 Transcribe (`gemini-3.5-transcribe-live` / batch) | Gemini Live (`gemini-3.5-transcribe-live`), Gemini Batch (`gemini-3.5-flash-lite`), Groq Whisper Turbo, OpenAI `gpt-transcribe`, plus offline Sherpa-ONNX (FastConformer, Nemotron, Parakeet, Whisper, Kroko, Canary) | Equal on Gemini; Tapwing adds true offline & multi-cloud choice | **Parity / Exceeds** (default cloud: Gemini/Groq; default offline: Sherpa FastConformer) |
| **Activation & Controls** | Tap mic -> speak -> Checkmark, OR press-and-hold mic -> release | Tap mic -> speak -> Checkmark, AND press-and-hold mic (>=260 ms) -> release (`VoiceMicStripButton` in `SuggestionStrip.kt`) | Closed | **Parity** (both tap-to-toggle and hold-to-speak) |
| **Live Text Preview vs. Post-Stop** | Waveform bar while speaking; formatted text appears at stop (avoids mid-sentence rewrites in target field) | Waveform bar in suggestion strip (optional strip-only preview on streaming engines); target editor receives clean formatted text on stop | Closed | **Explicit Decision:** Keep target editor untouched until stop (`onTranscriptReady`), showing live waveform + optional strip preview inside Tapwing's bar. Prevents cursor flicker in chat/browser fields. |
| **Filler & Stutter Removal** | Removes hesitation sounds, repetitions, false starts | `NaturalVoiceCleaner` strips DE/EN/multi-lang fillers, prefix stutters (`g- gehe`), and accidental duplicates while preserving intentional repeats (`sehr sehr`) | None | **Parity** |
| **Self-Corrections** | Natural mid-utterance corrections (`"Dienstag, nein, Mittwoch"`, `"Tuesday, no, Wednesday"`) | `NaturalVoiceCleaner.applySelfCorrections` handles clause discards, clock/place/prep corrections, and weekday/time `"nein"/"also"/"no"` corrections | Closed | **Parity** |
| **Free-Form Voice Editing** | Natural replacements (`"ändere blau zu grün"`), tone rewrites (`"klingt professioneller"`), emoji commands (`"füge ein Sushi-Emoji hinzu"`) | `VoiceEditCommandParser` + `VoiceSessionCoordinator` handles targeted replacements (`ReplaceText` with 1-tap Undo), free-form `WritingAction` rewrites, and spoken emojis via `EmojiCatalog` (`AppendEmojis`) | Closed | **Parity** |
| **Custom Vocabulary** | Optional personal dictionary terms passed as hints | `VoiceSessionCoordinator.buildCustomVoiceVocabulary` passes non-sensitive terms from `AdaptiveDictionaryStore` + non-sensitive `PersonalProfile` (name/company/city) when not in private/incognito fields | Closed | **Parity (Privacy-Hardened)** |
| **Mid-Sentence Code-Switching** | Preserves mixed languages (e.g., DE+EN) without translation | `voiceMultilingualCodeSwitching` passes `multilingualLanguages` to Gemini Live, CloudDictation, and `NaturalVoiceCleaner` | None | **Parity** |
| **Offline Behavior & Retry** | Basic cleanup, punctuation, capitalization offline; Retry button on network loss | Offline Sherpa-ONNX / on-device speech + `NaturalVoiceCleaner` full punctuation/capitalization + `VoiceUiState.canRetry` with `"Retry"` / `"Wiederholen"` chip on transient cloud failure (`retryLastFailedCloud()`) | Closed | **Parity / Exceeds** (full local Sherpa-ONNX models work completely offline) |
| **Hardware Availability** | Restricted to Pixel 11 & Pixel 10 (excl. 10a) | Works on any Android 10+ (API 29+) device | Tapwing advantage | **Tapwing Advantage** |
| **Privacy & Consent** | Google Cloud processing under Gboard settings | Offline by default; Cloud requires explicit per-provider consent (`CloudProviderPolicy`), zero telemetry, temp WAVs deleted immediately (retained only transiently until Retry/Dismiss/Cancel) | Tapwing advantage | **Tapwing Advantage** |
