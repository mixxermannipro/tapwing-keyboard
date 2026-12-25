# Tapwing Architecture Guide

Verbindlicher Architektur-Überblick für Entwickler und Coding-Agenten in `/home/manuelblasaditsch/Documents/Codex/Tapwing`.

---

## 1. Runtime Architecture & Data Flow

```
Android InputMethodManager
  │
  ▼
TapwingInputMethodService (ime/TapwingInputMethodService.kt)
  ├── EditorSessionController      (EditorInfo, Private/Password/Incognito Guard, Field Context)
  ├── TextInputCoordinator         (Key presses, Shift state machine, AutoCorrect, Swipe, Undo)
  ├── VoiceSessionCoordinator      (Mic lifecycle, TapwingVoiceController, cleanup pipeline)
  ├── WritingToolsCoordinator      (On-device & consented cloud rewrite/translate)
  ├── ClipboardSessionController   (ClipboardStore, ScreenshotMonitor, paste chips)
  └── InlineAutofillCoordinator    (Android 11+ autofill suggestions & SmartFill)
  │
  ▼
KeyboardViewHost (ime/KeyboardViewHost.kt)
  │  Attaches Lifecycle/SavedState/ViewModel owners + hosts ComposeView
  ▼
TapwingKeyboardRoot (ui/keyboard/TapwingKeyboardRoot.kt)
  ├── SuggestionStrip + SuggestionStripVoice  (Suggestions, QuickBar, Voice toolbar, Autofill)
  ├── KeyboardGrid -> KeyCap + KeyboardOverlays + KeyboardGridMetrics
  └── Sub-Panels (EmojiPanel, ClipboardPanel, ToolsGridPanel, TranslatePanel, WritingAidPanel)
```

---

## 2. State Ownership

| State / Store | Owner | Persistence | Notes |
|---|---|---|---|
| `TapwingPrefs` | `TapwingPreferencesRepository` (`data/TapwingPreferences.kt`) | DataStore Preferences (device-protected storage support) | Single source of truth for user settings |
| `ImeUiState` | `TapwingInputMethodService` (`ime/ImeUiState.kt`) | In-memory per IME session | `@Immutable` snapshot driving `TapwingKeyboardRoot` |
| `VoiceUiState` | `TapwingVoiceController` (`voice/TapwingVoiceController.kt`) | In-memory (`StateFlow`) | Dictation state, RMS, partials, engine badge |
| `ClipboardStore` | `ClipboardSessionController` (`clipboard/ClipboardStore.kt`) | Encrypted file (`EncryptedFileStore`) | Auto-expires per `ClipboardRetention` |
| `AdaptiveDictionaryStore` | Service-scoped singleton (`dictionary/AdaptiveDictionaryStore.kt`) | Encrypted JSON + user dictionary | Guarded by `ReentrantReadWriteLock`; bypassed in private/incognito fields |

---

## 3. Critical Engineering Invariants

### Compose & Keyboard Touch Performance
1. **Stable `pointerInput(keyIdentity)`:** In `ui/keyboard/KeyCap.kt`, `pointerInput` MUST key ONLY on `keyIdentity`. Dynamic values (`shiftState`, `prefs`, callbacks) MUST be read through `rememberUpdatedState(...)`. Keying on `shiftState` or `prefs` cancels active gestures and drops fast typing taps.
2. **No snapshot reads in layout callbacks:** `GridGeometry` (`KeyboardOverlays.kt`) and `KeyBounds` (`KeyCap.kt`) use plain mutable fields rather than Compose snapshot `mutableStateOf` so `onGloballyPositioned` never triggers cascading recompositions across 40+ keys.
3. **Isolated overlays:** Key preview bubbles, alternate character popups, and the glide swipe trail live in sibling overlay composables (`KeyboardOverlays.kt`) so pressing a key never recomposes the key grid.
4. **Constant grid height across pages:** `computeKeyboardGridMetrics` (`KeyboardGridMetrics.kt`) anchors total grid height to the user's configured `LETTERS` page (4 or 5 rows) so switching to `?123` (`SYMBOLS`), `=\<` (`SYMBOLS_EXT`), `NUMPAD`, or `PHONE_PAD` never changes the keyboard window height; extra slot height is converted into wider vertical spacing.

### Coroutines & Concurrency
5. **Never swallow `CancellationException`:** Inside `suspend` functions, NEVER wrap suspending calls in `kotlin.runCatching`. Always use `runCatchingCancellable` (`util/CoroutineUtils.kt`) so structured concurrency cancellation propagates immediately.
6. **Non-blocking retry backoffs:** Inside `suspend` functions (`CloudAiClient`, `CloudDictation`), prefer `kotlinx.coroutines.delay(...)` over `Thread.sleep(...)` so cancelled requests abort immediately. Wrap blocking synchronous HTTP calls in `runInterruptible`.

### Privacy, Consent & Security
7. **Per-provider cloud consent:** Every cloud AI/STT call requires explicit `CloudConsent` validated via `CloudProviderPolicy.isConsentValid(...)`. Enforced statically and dynamically by `CloudConsentEnforcementTest.kt`.
8. **Private/incognito field isolation:** When `privateEditor`, `incognitoMode`, or `IME_FLAG_NO_PERSONALIZED_LEARNING` is active, never learn words, never read/send surrounding text or custom vocabulary to cloud endpoints, and suppress personalized suggestions/autofill previews.
9. **No unsafe `!!` in production code:** Use explicit `?.let`, local `val` smart-casts, `checkNotNull`, or early returns.

### Battery & Release Verification
10. **Lazy native engine loading:** Never warm speech or LLM models on keyboard open (`TapwingInputMethodService.kt`); warm strictly on microphone press.
11. **Immediate lifecycle & screen-off cleanup:** Transition Compose lifecycle to `Lifecycle.Event.ON_STOP` in `onFinishInputView()` and unload native speech/LLM/Audio-LLM engines on `Intent.ACTION_SCREEN_OFF` (`BatteryEfficiencyTest.kt`).
12. **Decorative animations:** Always gate infinite Compose transitions behind `PowerEfficiencyPolicy.shouldRunDecorativeVoiceAnimation(...)` in `SuggestionStrip.kt`.
13. **Release R8 & 16 KB ELF:** Keep ProGuard rules valid (`ReleaseProguardRulesTest.kt`), verify release APK launch behavior on changes to dependencies/manifest/ProGuard, and verify 16 KB `p_align >= 16384` on all 64-bit `.so` files in `app-release.aab`.
    - **R8 keep rules (AGP 9 full mode, `app/proguard-rules.pro`):** explicit keeps for ML Kit/Firebase `ComponentRegistrar` implementations, Room databases (`* extends RoomDatabase`, `WorkDatabase_Impl`), AndroidX Startup `Initializer`s, and LiteRT-LM/WorkManager entry points. R8-only startup crashes (2.11.x) came from exactly these reflective registrations being stripped; any new reflective library must add keep rules in the same commit and pass `ReleaseProguardRulesTest`.
    - **16 KB alignment gate:** CI builds the unsigned release AAB and fails unless every 64-bit `.so` in the bundle has `p_align >= 16384` (Play 16 KB page-size requirement).
    - **Dictation benchmarks:** deterministic rule/LLM evaluation lives in `scripts/dictation-eval/` (see `docs/dictation-benchmark.md`); acoustic cloud WER is `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST` in headless CI, never silently green.

### On-Device Audio-LLM Backends & FOSS Freedom

- **Backend order:** `LocalAudioLlmEngine.kt` loads the LiteRT-LM main model through `AudioLlmBackendSelector` in three tiers: `NPU` first, then `GPU`, then `CPU` (`AudioLlmBackend` enum order).
- **Failure caching:** a backend that throws while loading a model is cached as failed for that model path and skipped on later loads in the same session, so unsupported chipsets pay the retry cost once. The cache is cleared on engine unload (`reset()`), including idle and `ACTION_SCREEN_OFF` unloads.
- **PODAI separation:** vendor NPU runtimes (Qualcomm / MediaTek) are never bundled in the main APK/AAB. They are delivered only through Play AI Packs (PODAI), prepared in the `play` flavor (#339). If no pack is present the NPU tier fails and the selector falls through to GPU/CPU.
- **FOSS freedom:** the `foss` flavor stays 100% free of proprietary vendor binaries; the `fossRelease` dependency graph must not contain vendor NPU/Play delivery artifacts. `NpuFossFreedomTest.kt` guards this and the sections above.
- **Licences:** LiteRT-LM (Apache-2.0) is listed in `OpenSourceLicensesCatalog.kt`; any new library must be added there and to `docs/provenance.md`.

---

## 4. Clean Code & Agent Guidelines

- **Extract pure logic from Composables:** Place math, state transitions, and layout geometry in pure `internal` functions (e.g., `KeyboardGridMetrics.kt`, `KeyboardOverlays.kt`) with JVM unit tests.
- **Keep files focused and modular:** Aim for single-responsibility files (ideally `<= 500–600` lines for new/refactored components) instead of adding new responsibilities to existing large coordinators.
- **License & commits:** Every `.kt` file under `app/src/` starts with
<!-- REUSE-IgnoreStart -->
`// SPDX-License-Identifier: GPL-3.0-or-later`,
<!-- REUSE-IgnoreEnd -->
and every commit uses `git commit -s` (DCO) on a feature/fix branch with a PR.
