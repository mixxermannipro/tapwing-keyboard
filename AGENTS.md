# Tapwing Keyboard

Start with the matching row in the [repo map](docs/REPO_STRUCTURE.md), then read the implementation and its test. Use `git ls-files` or `rg` to narrow the search. Read [architecture](docs/ARCHITECTURE.md) for state ownership only when it matters; the [code review](docs/CODE_REVIEW.md) is background, not required reading.

## Setup and first check

Run commands at the repo root. Android needs a full JDK 21 (`JAVA_HOME`), the Android SDK (`ANDROID_HOME`; platform and Build Tools from [app/build.gradle.kts](app/build.gradle.kts)), and the repo's `./gradlew` wrapper. No signing or Play credentials are needed for the checks below.

| Change | First check from the repo root |
| --- | --- |
| Keyboard logic | `./gradlew :app:testPlayDebugUnitTest --tests 'com.tapwing.keyboard.KeyboardGridMetricsTest'` (substitute the relevant test class) |
| Website | `bash scripts/check-website.sh` (Node 22), then `./scripts/check-docs-version.sh` |
| Docs, version, privacy | `./scripts/check-docs-version.sh`; if inputs changed, run `./scripts/sync-docs-version.sh` and commit the generated updates |

Before opening a PR, run `git diff --check` and say what passed or could not run. For Android, run the [full Android checklist](docs/REPO_STRUCTURE.md#tests--verification) before merge. The focused test is for the edit loop, not a replacement for CI. Docs and website-only changes do not need a local Android build.

## Rules that affect every change

- Keep changes focused; branch from `main`, never commit or push directly to it, and merge through a PR after checks pass. Sign off each commit with `git commit -s` (DCO). Do not change release or Play credentials handling.
- Licence: `GPL-3.0-or-later` with the [Google ML Kit / Play services exception](LICENSE-EXCEPTION.md). Every Kotlin file under `app/src/` starts with
<!-- REUSE-IgnoreStart -->
`// SPDX-License-Identifier: GPL-3.0-or-later`.
<!-- REUSE-IgnoreEnd -->
Document new libraries/models in `OpenSourceLicensesCatalog.kt` and [provenance](docs/provenance.md). Follow [trademark rules](TRADEMARKS.md): provider names only in engine pickers and privacy disclosures, never as feature names.
- Treat [version.properties](version.properties) as the current version source. Keep docs and the website privacy date in sync with the policy.
- Keep audio, surrounding text and vocabulary local unless the user grants explicit per-provider `CloudConsent`. In `privateEditor`, `incognitoMode`, or `IME_FLAG_NO_PERSONALIZED_LEARNING`, never read or send surrounding text or vocabulary. Pin model downloads in `LocalModelCatalog.kt` by commit, `exactSizeBytes`, SHA-256 and licence metadata; preserve `DownloadIntegrityVerifier`.
- For [battery](docs/battery.md), warm speech models only on microphone press, never from `TapwingInputMethodService.kt`. Preserve `ON_STOP` in `onFinishInputView()` and immediately unload native speech, LLM and Audio-LLM engines on `ACTION_SCREEN_OFF`.
- No unsafe `!!` in `app/src/main/`. In suspend paths use `runCatchingCancellable` and `delay`, not `runCatching` and `Thread.sleep`. Keep state/geometry functions pure and unit-tested. Keep `KeyCap.kt` pointer input keyed only on `keyIdentity`, read changing state via `rememberUpdatedState`, and isolate overlays. Prefer focused new/refactored files (up to 500–600 lines).
