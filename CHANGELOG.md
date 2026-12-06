# Changelog

All notable changes to Tapwing are documented in this file.

## [Unreleased]

## [2.9.3] — Hotfix (2026-12-06)

### Critical fix
- **Crash on launch fixed**: v2.9.2 closed immediately when opening the app or the keyboard. v2.9.3 restores the stable, verified v2.9.1 application code and build toolchain (AGP 8.13, `compileSdk` 36) while keeping licensing/docs updates. The v2.9.2 features (Material 3 Expressive UI, dialect support, voice edits, prediction upgrades) will return in a later release once the crash cause is isolated and covered by a launch smoke test.

## [2.9.2] — `versionCode = 20` (2026-12-06)

### UI, UX & Material 3 Expressive (`#129`)
- **Pixel / Android 16 Material 3 Expressive Design**: Replaced static settings layouts with `24dp` / `4dp` segmented tonal cards, crisp tonal surfaces (`surfaceContainerLowest`..`surfaceContainerHighest`), `LargeTopAppBar` / `MediumTopAppBar` collapsing scroll headers, `SingleChoiceSegmentedButtonRow` for System/Light/Dark switching, smooth theme color transitions, and dynamic edge-to-edge status/navigation bar contrast.
- **Butter-Smooth Spring Motion & Predictive Back**: Centralized M3 Expressive spring physics in `TapwingMotion`, wired `PredictiveBackHandler` live scale/radius gestures, expanded `AppleSwitch` thumbs on press, animated disclosures, and upgraded keyboard key presses & panel transitions (`TapwingKeyboardRoot`, `KeyboardGrid`, `SuggestionStrip`, `WritingAidPanel`).

### Dictation, Dialects & Personalization (`#105`, `#106`, `#108`, `#109`, `#110`)
- **Dialect & Bavarian Support (`#109`)**: Added `DialectProfile` STT normalization (`STANDARD`, `BAVARIAN`, `AUSTRIAN`, `ALEMANNIC_SWISS`), local `BavarianVocabulary` typing suggestions/autocorrect protection, Turkish/Slavic/Arabic long-press alternates + extended accented name protection, and dialect benchmark corpus (`dialect-corpus.tsv`).
- **Voice Editing, Hold-to-Speak & Retry (`#106`)**: Added free-form spoken edit commands (`VoiceEditCommandParser`), tap or hold-to-speak microphone strip button, cloud failure Retry pill (`btn_retry`), privacy-safe custom voice vocabulary hints (`buildCustomVoiceVocabulary`), and weekday/time self-correction cleanup.
- **Prediction & Safe Personalization (`#105`)**: Upgraded `AdaptiveDictionaryStore` with interpolated Stupid-Backoff scoring, sentence-start predictions, OOV typo pollution guard (`count >= 2`), German compound/inflection awareness, and smooth `KeyCenter` proximity scoring.

### AI Models, Security & Privacy (`#101`, `#104`, `#107`, `#121`)
- **Up-to-Date AI Model Catalog (`#101`)**: Replaced deprecated/retired OpenAI, xAI, Gemini, and OpenRouter models with active 2026 models plus automatic startup migration (`migrateDeprecatedModelId`).
- **Undo & Live Privacy Compliance (`#104`, `#121`)**: Blocked `UndoManager` capture in sensitive/incognito editors, cleared undo history on editor change/hide, and deployed the updated `2026-12-06` privacy policy site (`site/public/*`) live to Cloudflare Workers.
- **Provenance & GPL-3.0 SPDX Enforcement (`#107`)**: Documented independent provenance (`docs/provenance.md`), standardized `// SPDX-License-Identifier: GPL-3.0-or-later` across `app/src/`, and enforced `scripts/check-spdx-headers.sh` in CI.

### Battery & Performance
- **On-Demand Model Loading & Idle Lifecycle (`#110`)**: Stopped eagerly warming speech/Whisper models and probing on-device `SpeechRecognizer` on every `onStartInputView` / preference emission; throttled disk state refreshes (`PowerEfficiencyPolicy`, 30s cooldown), skipped redundant snippet/emoji UI state copies, paused Compose's frame clock via `ON_STOP` when the keyboard hides, unloaded native models immediately on `ACTION_SCREEN_OFF`, tightened idle model unload timers (45s speech / 60s LLM), and gated/layer-isolated `SuggestionStrip` infinite animations (including Power Save Mode support).

### Design & Launcher Icon
- **Dark-Mode Adaptive Icon & Monochrome Layer**: Updated `ic_launcher_background` from a purple gradient to neutral dark gray (`#2A2A2A`), refined `ic_launcher_foreground` within the 66dp safe zone with >= 4.5:1 contrast, added `ic_launcher_monochrome` to both `ic_launcher.xml` and `ic_launcher_round.xml` for Android 13+ themed icons, and added `scripts/icon-preview.sh` plus `docs/icon.md`.

### Build & Tooling
- **`compileSdk` 37, Gradle 9.9.3, AGP 9.5.3 & okhttp 5.5.1 (`#123`)**: Raised `compileSdk`/`buildToolsVersion` to `37` / `37.0.0`, upgraded Gradle (`9.9.3`), AGP (`9.5.3`), Play Publisher (`4.1.2`), and bumped `okhttp` from `5.3.2` to `5.5.1`; `targetSdk` stays at `36`.

### Licensing & Governance
- **Relicensed to `GPL-3.0-or-later`**: Replaced the previous "Tapwing Source Available" license with the GNU General Public License v3.0 or later (`LICENSE`, `LICENSES/GPL-3.0-or-later.txt`), updating all `SPDX-License-Identifier` headers and `REUSE.toml`.
- **GPLv3 Section 7 Exception & Trademarks**: Added `LICENSE-EXCEPTION.md` for linking/combining with Google ML Kit and Google Play services libraries, and `TRADEMARKS.md` clarifying name and logo usage for forks.
- **DCO & Transparency**: Adopted the Developer Certificate of Origin (`Signed-off-by`) in `CONTRIBUTING.md`, updated `docs/licensing.md` (preserving the historical Apache-2.0 baseline through commit `299dc28b80e791e750cff20ff10694b031d6604e`), and added a **Tapwing** entry (`GPL-3.0-or-later`, source link, no-warranty notice) in **Settings -> About / Licenses**.

## [2.9.0] — `versionCode = 17` (2026-11-26)

### Security & Privacy Hardening
- **CE Storage Isolation & Direct Boot Guard**: Moved `PersonalProfileStorage` into user-unlocked Credential-Encrypted (CE) storage encrypted with Android Keystore AES-256-GCM; migrated `AdaptiveDictionaryStore`, `ClipboardStore`, and `TypingStatsStore` files from Device-Protected (DE) storage to CE storage with zero-fill deletion of legacy DE copies and `UserManager.isUserUnlocked()` guards.
- **Opt-In Smart Profile Learning & Sensitive Editor Guard**: Changed `smartProfileAutoLearn` default to `false` (opt-in with explicit confirmation dialog), added `SensitiveEditorGuard` to block profile learning, stats, and clipboard persistence on password, `IME_FLAG_NO_PERSONALIZED_LEARNING`, credit card, and OTP/PIN editors (plus OTP code clipboard filtering), and eliminated cross-editor learning race conditions via `ImeProfileLearningController`.
- **Zero Storage/Media Permissions**: Removed `READ_MEDIA_IMAGES` and `READ_EXTERNAL_STORAGE` completely; kept Photo OCR strictly via Android's single-item `PickVisualMedia` system picker and explicit clipboard image handling.
- **Model & Dictionary Supply-Chain Integrity**: Pinned all 17 downloadable on-device speech/LLM models and 9 FrequencyWords dictionary packs to exact byte sizes and SHA-256 checksums (`DownloadIntegrityVerifier`), enforcing verification before extraction or activation.
- **Explicit Cloud Consent & Loopback-Only HTTP**: Added per-provider `CloudConsentDialog`, active cloud transmission badge in suggestion/voice/writing bars, a dedicated **Privacy & Cloud Consent** screen with instant revocation, and restricted `CloudAiClient` cleartext HTTP strictly to loopback (`localhost`, `127.0.0.1`, `::1`).
- **On-Device Memory & Crash Isolation**: Enforced off-main-thread checks for Sherpa/LLM inference, added a 120s idle auto-unload watchdog for local LLMs, trimmed speech+LLM memory in `onTrimMemory`, and isolated panel actions cleanly.

### Architecture, Licensing & Tooling
- **Modular UI Refactoring**: Split `SettingsScreens.kt` into 13 focused composables and split `InlinePanels.kt` into 6 panel files.
- **Licensing Transparency**: Added `REUSE.toml`, SPDX file headers, updated `docs/licensing.md`, preserved `META-INF/NOTICE*`/`LICENSE*` notices, and added an in-app **Open-Source & Model Licenses** screen (`OpenSourceLicensesCatalog`) with model attribution and clickable license links.
- **Build & CI**: Migrated dependencies to `gradle/libs.versions.toml`, enabled Kotlin/Android lint security rules, added Kover (`0.9.11`) test coverage reporting, GitHub Actions CI + Dependabot, and `scripts/check-docs-version.sh`.

---

## Earlier Releases
- **2.8.0 (`versionCode = 16`)**: Direct-Boot-hardened preferences, `PickVisualMedia` OCR flow hardening, adaptive dictionary & suggestion performance improvements.
- **2.7.0 (`versionCode = 15`)**: On-device GGUF LLM support, multilingual dictation improvements with auto bullet lists, WCAG AAA key contrast & large labels, archive/ZIP hardening.
- **2.6.x and earlier**: Expressive capsule keyboard, customizable Quick Bar, `.zip` personal dictionary import/export, CameraX OCR, Sherpa-ONNX offline speech recognition, Smart Fill.
