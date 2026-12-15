# AGENTS.md — Tapwing Keyboard Repository Rules

Repository guidelines for autonomous coding agents and contributors working in `/home/manuelblasaditsch/Documents/Codex/Tapwing`.

- **Repository Map:** See [docs/REPO_STRUCTURE.md](docs/REPO_STRUCTURE.md) for directory layout, module roles, quick navigation ("Where to Change What"), and key files.
- **Architecture & Code Review:** See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for state ownership and invariants, and [docs/CODE_REVIEW.md](docs/CODE_REVIEW.md) for the codebase review and refactoring roadmap.

## Build & Toolchain

- **JDK 21 is required** for all Gradle tasks (`compileSdk = 37`, `buildToolsVersion = "37.0.0"`, Gradle `9.9.3`, AGP `9.5.3`).
  - Always set `JAVA_HOME=/home/manuelblasaditsch/.local/share/jdks/temurin-21` (or an installed JDK 21) if the system default `java` is a JRE without `javac`.
- **Standard verification for Android changes (must pass before merge):**
  ```bash
  ./scripts/check-docs-version.sh
  ./scripts/check-spdx-headers.sh
  JAVA_HOME=/home/manuelblasaditsch/.local/share/jdks/temurin-21 ./gradlew \
    :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:lintRelease \
    :app:assembleDebugAndroidTest :app:koverXmlReport :app:koverVerify --no-daemon
  JAVA_HOME=/home/manuelblasaditsch/.local/share/jdks/temurin-21 ./gradlew :app:bundleRelease --no-daemon
  ```
- **Website changes:** Run `bash scripts/check-website.sh` with Node 22 and `./scripts/check-docs-version.sh`. No Android build is needed for website-only changes.
- **Docs/version/privacy:** Run `./scripts/sync-docs-version.sh` when changing its inputs, and commit any generated updates in the same PR. Verify with `./scripts/check-docs-version.sh`. The required PR job also checks metadata for docs-only PRs.
- **16 KB ELF Page Alignment Check:** Every 64-bit `.so` inside `app/build/outputs/bundle/release/app-release.aab` must have `PT_LOAD` `p_align >= 16384` (verified in CI by `.github/workflows/ci.yml` and `.github/workflows/play-store-release.yml`).
- **R8 Release Smoke Test:** Never trust debug-only launch tests when changing dependencies, ProGuard rules, or manifest components. Always verify the R8-minified release APK (`:app:assembleRelease`) launches both `SettingsActivity` and `TapwingInputMethodService` on an emulator or device without `FATAL EXCEPTION` in `logcat`.

## Licensing, Headers & DCO

- **License:** `GPL-3.0-or-later` with Google ML Kit / Google Play services Section 7 exception (`LICENSE-EXCEPTION.md`).
- **SPDX Headers:** Every `.kt` file under `app/src/` MUST start with:
  ```kotlin
  // SPDX-License-Identifier: GPL-3.0-or-later
  ```
  Verified by `./scripts/check-spdx-headers.sh`.
- **Developer Certificate of Origin (DCO):** Every commit MUST include a `Signed-off-by:` trailer (`git commit -s`).
- **Trademarks (`TRADEMARKS.md`):** Never use Google trademarks (`Rambler`, `Klartext`, `Gemini` as feature names) in user-facing UI strings. Provider names belong strictly in engine pickers and privacy disclosures.
- **Provenance (`docs/provenance.md`):** Document any newly added third-party libraries and downloadable models in `OpenSourceLicensesCatalog.kt` and `docs/provenance.md`.

## Git & Release Workflow

- **Never commit or push directly to `main`.** Create a focused feature/fix branch, open a PR, ensure CI is green, and merge via PR.
- **Never edit release signing or Play Store credentials handling** outside documented workflow processes.
- **Docs Version Sync (`scripts/check-docs-version.sh`):** Keep the current `2.9.x` series in `README.md`, `docs/README.en.md`, `CHANGELOG.md`, `PLAY_STORE_GUIDE.md`, `docs/play-store/DATA_SAFETY_AND_REVIEW.md`, `docs/play-store/STORE_LISTING_DE.md`, `docs/play-store/STORE_LISTING_EN.md`, and keep the date in `PRIVACY_POLICY.md` synchronized with `site/public/privacy.html`.

## Privacy, Security & Battery Guardrails

- **Local-First Default:** Never upload audio, surrounding text, or vocabulary to any cloud provider without explicit per-provider `CloudConsent`. Never read/send surrounding text or custom vocabulary in `privateEditor`, `incognitoMode`, or `IME_FLAG_NO_PERSONALIZED_LEARNING`.
- **Integrity-Pinned Downloads:** Every downloadable model in `LocalModelCatalog.kt` must be pinned to a commit hash with exact `exactSizeBytes`, `sha256`, and license metadata (`DownloadIntegrityVerifier`).
- **Battery Efficiency (`docs/battery.md`, `BatteryEfficiencyTest.kt`):**
  - Never call `warmInstalledLocalModel` or `prepareOfflineSpeech` inside `TapwingInputMethodService.kt` (warm models strictly when the user presses the microphone).
  - Keep `Lifecycle.Event.ON_STOP` on `onFinishInputView()` and unload all native speech/LLM/Audio-LLM engines immediately on `Intent.ACTION_SCREEN_OFF`.

## Clean Code & Agent Guardrails

- **No unsafe `!!` assertions:** Never use `!!` in `app/src/main/`; prefer local smart-cast `val`, `?.let`, `checkNotNull`, or early returns.
- **Cancellation-safe coroutines:** Inside `suspend` functions, use `runCatchingCancellable` (`util/CoroutineUtils.kt`) instead of `kotlin.runCatching`, and use `delay(...)` instead of `Thread.sleep(...)`.
- **Testable UI logic:** Keep layout math, state transitions, and geometry helpers as pure `internal` functions (e.g., `KeyboardGridMetrics.kt`, `KeyboardOverlays.kt`) covered by JVM unit tests.
- **Compose touch stability:** In `KeyCap.kt`, `pointerInput` must key strictly on `keyIdentity` (read dynamic state via `rememberUpdatedState`); keep overlays isolated from key caps.
- **Modular files:** Prefer small, single-responsibility files (`<= 500–600` lines for new/refactored components) over expanding existing large coordinators.
