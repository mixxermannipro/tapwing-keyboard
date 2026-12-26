<div align="center">

<img src="screenshots/tapwing-icon.png" width="96" alt="Tapwing app icon: a wing formed by staggered keyboard keycaps with an enter-arrow key" />

# Tapwing Keyboard

**Fast, privacy-first Android keyboard with 15 layouts (incl. RTL/Arabic, Cyrillic & Greek), intent-based offline dictation, free-form voice editing, inline autofill/passkeys, on-device Audio-LLM, text OCR — and zero tracking.**

![Version 2.11.2](https://img.shields.io/badge/Version-2.11.2-6750A4?style=flat-square)
![Android 10+](https://img.shields.io/badge/Android-10%2B-307D5D?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7451BD?style=flat-square&logo=kotlin&logoColor=white)
![License Open Source (GPL-3.0-or-later)](https://img.shields.io/badge/License-Open%20Source%20(GPL--3.0--or--later)-307D5D?style=flat-square)
[![Website](https://img.shields.io/badge/Website-live-307D5D?style=flat-square&logo=cloudflare&logoColor=white)](https://tapwing.pages.dev/en/)
[![GitHub Release](https://img.shields.io/github/v/release/mixxermannipro/tapwing-keyboard?style=flat-square&logo=github)](https://github.com/mixxermannipro/tapwing-keyboard/releases)
[![Google Play – closed test](https://img.shields.io/badge/Google%20Play-Closed%20Test-307D5D?style=flat-square&logo=googleplay&logoColor=white)](https://play.google.com/apps/testing/com.tapwing.keyboard)

[Website](https://tapwing.pages.dev/en/) · [Google Play · Closed test](https://play.google.com/apps/testing/com.tapwing.keyboard) · [GitHub Releases](https://github.com/mixxermannipro/tapwing-keyboard/releases) · [Gboard Alternative](https://tapwing.pages.dev/gboard-alternative) · [Offline Dictation](https://tapwing.pages.dev/offline-diktat) · [Screenshots](../README.md#screenshots) · [Dictation Benchmarks](dictation-vs-rambler.md) · [Deutsch](../README.md)

<!-- TODO(maintainer): embed a 15-second airplane-mode dictation demo (GIF/video) here. -->
<p align="center"><a href="https://tapwing.pages.dev/en/">▶ Watch the interactive typing &amp; dictation demo on the website</a></p>

</div>

Tapwing `2.11.2` (`versionCode = 32`) supports Android 10–17 (`arm64-v8a`) with verified 16 KB ELF page alignment, focusing on private on-device dictation, reliable DE/EN typing, modern Inline Autofill & Passkeys, local AI writing tools, and strict data isolation. Tapwing is free and open-source software (GPL-3.0-or-later); see [licensing](licensing.md).

<!-- auto:latest-changes:start -->
### Latest Changes

**2.11.2** · 2026-12-26 · [Full changelog](../CHANGELOG.md)
<!-- auto:latest-changes:end -->

## What You Can Do

| Feature | What it does |
| :--- | :--- |
| **Global typing – 15 layouts** | German (`QWERTZ`, `QWERTZ CH` with umlaut row), English (`QWERTY`, `QWERTY UK`), French (`AZERTY`), Spanish/Italian/Portuguese/Dutch/Polish (`QWERTY`), Turkish (`Türkçe Q`), Russian & Ukrainian (`ЙЦУКЕН`), Arabic (RTL), and Greek. Plus glide typing, dynamic hitboxes, rollover/chording (e.g. shift chording), layout-weighted autocorrection with 1-tap Proactive Undo, optional Bavarian vocabulary (`BavarianVocabulary`), and safe local word learning. |
| **Emoji, stickers & deleting** | Unicode 16 catalog (1,700+ emojis) with DE/EN search, sticker catalog, configurable skin tones, swipe-backspace with live word/grapheme selection, and 1-tap undo. |
| **Autofill, passkeys & Smart Fill** | Inline autofill for login/address fields (incl. Bitwarden, Proton Pass, 1Password, KeePassDX), passkey suggestions, and Smart Fill (e.g. dates, times, addresses) — fully offline-capable, strictly excluded from password/OTP/incognito fields. |
| **Intent-based dictation (3 modes)** | Choose **Verbatim**, **Smart Cleanup** (removes fillers & stutters, resolves DE/EN self-corrections, adds punctuation, `•` bullet lists, and preserves mid-sentence code-switching), or **Concise**, plus regional German dialect support. |
| **Free-form voice editing (offline & cloud)** | Speak natural edits (*"change X to Y"*, *"make it more professional"*, *"add a matching emoji"*) or combine **dictation + editing in one utterance** via deterministic `VoiceEditPlan` schemas targeting the last dictated block with atomic 1-tap Undo. |
| **5-tier device-aware engine selection** | Automatically scales by RAM, battery saver, thermals, connectivity, consent, and privacy (`VoiceEngineTierSelector`): **Local Basic** (Sherpa-ONNX / Whisper), **Local Plus** (local LLM), **Local Audio-LLM** (**Gemma 4 E2B / E4B** via **LiteRT-LM**), **Gemini Nano / AICore** (**ML Kit GenAI Prompt API**), and optional **Cloud Free-Tier / BYO-Key** (**Gemini 3.5 Transcribe / Live**, **Groq Whisper Large v3 Turbo**, **OpenAI**). |
| **Writing aid, translation & OCR** | Proofread, rephrase, summarize, or inline-translate using offline rules, local GGUF models (`Llamatik` with automatic idle unloading), or explicitly consented cloud providers. On-device ML Kit text recognition from a single image you pick via the system Photo Picker (**no camera or storage permissions**). Tapwing also registers as a system-wide Android speech service (`RecognitionService`). |
| **Dictionaries, clipboard & Material 3 UI** | SHA-256 verified offline `FrequencyWords` packs, Gboard-compatible import/export, snippets (`/date`, `/time`), OTP clipboard filtering, **Material 3 Expressive** cards & springs, predictive back, live height scaling (`75%–135%`), and WCAG-AAA contrast. |

## Tapwing Keyboard compared

| Feature | Tapwing Keyboard | Gboard | FUTO Keyboard | HeliBoard |
| :--- | :---: | :---: | :---: | :---: |
| Fully usable offline (typing + dictation) | ✅ | ❌ (cloud) | ✅ | ⚠️ (external dictation) |
| Open source | ✅ GPL-3.0-or-later | ❌ | ⚠️ Source-available | ✅ |
| Tracking / ads | none | ⚠️ Google services | none | none |
| Offline voice dictation | ✅ local & optional cloud | ❌ | ✅ local | ❌ (external service required) |
| Inline autofill & passkeys | ✅ | ⚠️ (Google account) | ❌ | ⚠️ basic |
| Emoji + stickers | ✅ | ✅ | ✅ | ✅ |

_Status: December 2026, deliberately simplified — vendors may change features._

## Highlights in `2.11.x`
- **R8 Release Crash Fixes**: Explicit ProGuard keep rules under AGP 9 / R8 full mode prevent minified-release startup crashes ([details in the architecture doc](ARCHITECTURE.md)).
- **Voice Quality & Security Benchmarks (`docs/dictation-vs-rambler.md`)**: In the deterministic `scripts/dictation-eval/` benchmark, entity preservation improved from `98.75%` to **`100%`**, DE/EN self-correction accuracy from `31.25%` to **`100%`**, offline voice editing accuracy from `36.67%` to **`100%`**, and `<FIELD_DATA>` prompt-injection blocking from `66.67%` to **`100%`** at `0.41 ms` p50 rules latency. *(Note: Live acoustic cloud WER requires a user API key and local audio, marked `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST` in headless CI.)*
- **On-Device Audio-LLM, GenAI Prompt & Cloud Fixes**: Commit-pinned Apache-2.0 **Gemma 4 E2B / E4B** (`.litertlm`, verified exact byte size & SHA-256), **ML Kit GenAI Prompt API**, **Gemini 3.5 Transcribe** via `/v1beta/interactions` (`custom_vocabulary`) with automatic `:generateContent` fallback, and `customVocabulary` for **Gemini Live**.
- **Privacy & Security**: CE/DE storage isolation (`PersonalProfileStorage` & `SecureKeyStorage` encrypted with `AndroidKeyStore` AES-256-GCM, StrongBox-first with TEE fallback), `voiceCloudSendContext` **Off by default**, zero storage permissions, and strict exclusion of password/OTP/incognito/`IME_FLAG_NO_PERSONALIZED_LEARNING` editors.

## Build Locally

Requires **JDK 21**, **Android SDK 37**, and **Build-Tools 37.0.0** (release ABI targets `arm64-v8a` with verified 16 KB ELF alignment).

```bash
./scripts/check-docs-version.sh
./scripts/check-spdx-headers.sh
JAVA_HOME="$JDK21_HOME" ./gradlew :app:assemblePlayDebug :app:assembleFossDebug :app:testPlayDebugUnitTest :app:testFossDebugUnitTest :app:lintPlayDebug :app:lintFossDebug :app:lintPlayRelease :app:lintFossRelease :app:koverVerify
./scripts/build-release.sh
```

See [PLAY_STORE_GUIDE.md](../PLAY_STORE_GUIDE.md), [PRIVACY_POLICY.md](../PRIVACY_POLICY.md), [docs/dictation-vs-rambler.md](dictation-vs-rambler.md), [docs/provenance.md](provenance.md), [docs/licensing.md](licensing.md), and [CONTRIBUTING.md](../CONTRIBUTING.md).

> The version badge, release link and “Upcoming Changes” block are generated from `version.properties`, `PRIVACY_POLICY.md` and `CHANGELOG.md`. Run `./scripts/sync-docs-version.sh` after changing them; CI and GitHub Actions verify or refresh the result.
