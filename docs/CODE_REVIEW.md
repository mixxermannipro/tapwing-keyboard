# Tapwing End-to-End Code Review Report

**Review Date:** 2026-12-13  
**Reviewed Scope:** Full Android codebase (`app/src/main/java/com/tapwing/keyboard/` — ~65.8k lines across 162 Kotlin files, 83 JVM unit test files, Gradle/CI/scripts/docs configuration).

---

## 1. Executive Summary & Strengths

Tapwing has a mature security, privacy, and battery-engineering foundation paired with strong automated verification gates:

- **Privacy & Crypto Discipline:** Local-first defaults, hardware-backed encryption (`EncryptedFileStore`, `SecureKeyStorage`), explicit per-provider `CloudConsent`, and `SensitiveEditorGuard` checks enforced by tests (`CloudConsentEnforcementTest`, `PrivacyHardeningTest`, `SensitiveEditorGuardTest`).
- **Battery & Lifecycle Hygiene:** Native models are never warmed on keyboard open, Compose pauses at `ON_STOP` in `onFinishInputView()`, and `ACTION_SCREEN_OFF` unloads native speech/LLM engines (`BatteryEfficiencyTest`, `PowerEfficiencyPolicy`).
- **Clean Static Hygiene:** Zero `GlobalScope` usages, zero `println` debug leftovers, zero empty `catch` blocks, active SPDX license header check (`scripts/check-spdx-headers.sh`), docs/version sync gate (`scripts/check-docs-version.sh`), Kover coverage threshold (`minBound(29)`), and 16 KB ELF alignment verification in CI.

---

## 2. Issues Identified & Resolved in This Review Cycle

### PR #170 — `fix/shift-glyph-and-symbols-height`
1. **Single-Shift Indicator Ambiguity (`KeyboardGrid.kt` -> `KeyboardGridMetrics.kt` & `KeyCap.kt`):**
   - *Finding:* `ShiftArrowGlyph` only filled the arrow for `ShiftState.CAPS_LOCK`, leaving `ShiftState.ONCE` as an outline arrow visually close to `ShiftState.OFF`.
   - *Fix:* Extracted `ShiftGlyphVisual` and `resolveShiftGlyphVisual(shiftState)`: `OFF` renders an outline arrow, `ONCE` renders a **filled** arrow without underline bar, and `CAPS_LOCK` renders a **filled** arrow with the horizontal underline bar.
2. **Keyboard Height Jump in `?123` Symbols & Numpad Modes:**
   - *Finding:* When the 5-row number-row `LETTERS` page switched to 4-row `SYMBOLS` (`?123`), `SYMBOLS_EXT` (`=\<`), `NUMPAD`, or `PHONE_PAD`, total grid height shrank sharply (up to ~53 dp).
   - *Fix:* Added `computeKeyboardGridMetrics(...)` to lock `totalGridHeightDp` across all layout pages and convert the extra vertical space in 4-row modes into larger vertical row spacing (`keyInnerPaddingVerticalDp`) with evenly spaced full-height rows, backed by `KeyboardGridMetricsTest.kt`.

### PR #171 — `refactor/keyboard-ui-modularity`
3. **2,021-line `KeyboardGrid.kt` Monolith:**
   - *Finding:* `KeyboardGrid.kt` mixed pure geometry calculations, alternate/preview/trail overlays, 3 complex `pointerInput` gesture handlers, and grid row orchestration in one file.
   - *Fix:* Split into `KeyboardGridMetrics.kt` (159 lines), `KeyboardOverlays.kt` (495 lines), `KeyCap.kt` (1,048 lines with extracted `spacebarTouchModifier`, `backspaceTouchModifier`, `standardKeyTouchModifier` preserving `pointerInput(keyIdentity)`), and `KeyboardGrid.kt` (587 lines).
4. **1,667-line `SuggestionStrip.kt` & Internal Trademark Remnants:**
   - *Finding:* Voice strip composables bloated `SuggestionStrip.kt` and still carried internal `RamblerWaveform` / `RAMBLER_BAR_MULTIPLIERS` identifiers.
   - *Fix:* Extracted voice strip UI to `SuggestionStripVoice.kt` (527 lines) with neutral `VoiceWaveform` / `VOICE_WAVEFORM_BAR_MULTIPLIERS` naming while keeping `PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation` evaluation centrally in `SuggestionStrip.kt`.
5. **8 Unsafe `!!` Non-Null Assertions in Production Code:**
   - *Finding:* `SwipeGestureDecoder.kt`, `SettingsApiKeysScreen.kt`, `SettingsClipboardScreen.kt`, `SettingsDictationScreen.kt`, `SettingsDictionaryScreen.kt`, and `EmojiPanel.kt` used `!!` assertions.
   - *Fix:* Replaced all 8 with null-safe local `val` bindings / `?.let`. Zero unsafe `!!` remain in `app/src/main/java/`.

### PR #172 — `refactor/coroutines-cancellation-safety`
6. **`runCatching` Swallowing `CancellationException` in `suspend` Functions:**
   - *Finding:* Multiple `suspend` functions across `ai/`, `voice/`, and `clipboard/` wrapped suspending calls (`withLock`, `withTimeoutOrNull`, `.await()`, `delay`, IO calls) inside `kotlin.runCatching`, which catches `CancellationException` and breaks structured concurrency.
   - *Fix:* Added `util/CoroutineUtils.kt` (`runCatchingCancellable`) + `CoroutineUtilsTest.kt`, and migrated suspending blocks across 11 files (`GeminiNanoClient`, `LocalLlmEngine`, `LocalAudioLlmEngine`, `LocalInferenceEngine`, `SherpaOnnxEngine`, `LocalModelManager`, `CloudAiClient`, `CloudDictation`, `WavAudioRecorder`, `VoiceSelfTest`, `ScreenshotMonitor`), plus fixed `WavAudioRecorder.start`'s `catch (ex: Exception)` cancellation leak.
7. **Blocking `Thread.sleep` Inside Cloud Retry Loops:**
   - *Finding:* `CloudAiClient.executeWithTransientRetry` and `CloudDictation.withTransientRetry` blocked IO threads via `Thread.sleep` during transient 429/5xx backoff.
   - *Fix:* Converted both retry helpers to `suspend` functions using `kotlinx.coroutines.delay(...)` while keeping OkHttp calls interruptible via `runInterruptible`.

### Docs & Agent-Readiness PR (`docs/agent-readiness-and-code-review`)
8. **Agent-Readiness Documentation:**
   - Updated `docs/REPO_STRUCTURE.md` with a "Where to Change What" navigation table, created `docs/ARCHITECTURE.md` and `docs/CODE_REVIEW.md`, and added Clean Code & Agent Guardrails to `AGENTS.md`.

---

## 3. Repository & CI Tooling Observations

- **`Tapwing CI` (`Build, Unit Tests, Lint & Coverage` and `Unsigned Release AAB & 16 KB ELF Alignment`):** Passing on PRs. Note (2026-12-15 audit): the main-push run for `44e9fc1` failed on the wall-clock perf assertion in `StabilityPerformanceAndA11yTest` (shared-runner CPU noise; same code passed on the PR run), and the squash-merged release tip `8a08066` initially had no CI run at all because the release workflow committed with `[skip ci]`. Both are fixed: the perf test now uses the best of several batches (budget unchanged at 5 ms/op), and the release workflow runs the full CI task set on the exact tree it builds and no longer skips CI for the version-bump commit.
- **Pre-existing non-code CI workflow issues on GitHub:**
  - `CodeQL Security Scan` (`.github/workflows/codeql.yml`) fails on every run: verified 2026-12-14 (run `49378118553`), autobuild dies with `KotlinVersionTooRecentError: Kotlin version 2.5.0 is too recent. CodeQL currently supports versions below 2.4.30`. There is currently **no supported combination** without downgrading the app toolchain (Kotlin `2.5.0` + AGP `9.5.3`), which we explicitly do not do for a scanner. **Revisit condition:** re-run the scheduled CodeQL scan after each CodeQL bundle update; as soon as the `kotlin-version-too-new` diagnostic disappears from the SARIF output, CodeQL coverage is restored with no code change. **Trigger:** weekly on `main`, or manually when checking extractor support. This known failure does not run on every PR. **Interim alternative (already active):** Android Lint runs with `abortOnError = true` in CI (`lintPlayDebug`/`lintFossDebug` + `lintPlayRelease`/`lintFossRelease`), plus the unit-test suite; Dependabot alerts remain the dependency-vulnerability channel.
  - `Dependency Review` (`.github/workflows/dependency-review.yml`) fails because GitHub's *Dependency graph* is not enabled in the repository's **Settings -> Code security and analysis**. Enabling it is a repository-owner setting (left unchanged here); until then this check stays red on PRs and must not be treated as a code failure.
  - The standalone PR labeler was removed: GitHub rejects its event by default on public repos. Labels can still be set manually without weakening that policy.
- **`app/lint-baseline.xml`:** Contains 15 resolved legacy entries; periodically regenerating/cleaning the baseline will keep lint output tidy.

---

## 4. Prioritized Future Maintainability Roadmap

The following large modules work reliably today and are covered by unit tests, so they were intentionally left out of the urgent fix/refactor PRs to avoid high-risk mega-diffs. They are the top candidates for incremental future cleanup PRs:

| Priority | Target File (Current Size) | Recommended Split |
|---|---|---|
| **P1** | `TapwingKeyboardRoot.kt` (645 lines, ~128 parameters) | Group callback lambdas into `@Immutable` action objects (`KeyboardInputCallbacks`, `ClipboardCallbacks`, `VoiceCallbacks`, `PanelNavigationCallbacks`) to simplify `KeyboardViewHost` wiring and Compose parameter lists. |
| **P1** | `AdaptiveDictionaryStore.kt` (2,183 lines) | Split into `DictionaryIndex` (SymSpell/swipe buckets & prefix lookups), `DictionaryPersistenceCodec` (JSON/Gboard TSV/ZIP import/export), and `ProfileLearningStore`. |
| **P2** | `TapwingVoiceController.kt` (2,114 lines) | Extract `SystemSpeechSessionRunner` and `TwoPassTranscriptionOrchestrator` from session lifecycle state management. |
| **P2** | `SuggestionEngine.kt` (1,826 lines) | Split into `CandidateRanker`, `AutoCorrectAndGrammarRules`, and `KeyboardGeometryMetrics`. |
| **P3** | `TextInputCoordinator.kt` (1,672 lines) | Separate `SwipeInputHandler` and `ShiftAndAutoCapController` from core composing/commit logic. |
| **P3** | `SettingsDictationScreen.kt` (1,439 lines) & `EmojiPanel.kt` (1,461 lines) | Split into focused section composables (`LocalVoiceModelsSection`, `CloudVoiceSection`, `StickerGridTab`). |
