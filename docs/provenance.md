# Code Provenance & Third-Party Audit (`docs/provenance.md`)

Audit Date: **2026-12-06**
Audited Tapwing Revision: `acc3e12` (full history back to initial commit `dffff2a087d910948c08761ec3510e08702393c2`, `2026-11-19`)
Compared Reference: **HeliBoard** (`https://github.com/Helium314/HeliBoard`, commit `1063863`, tag `v4.3-beta2`)

---

## 1. Summary Verdict

**Result: Case B — Independent Kotlin/Compose Implementation (no copied HeliBoard, OpenBoard, or AOSP LatinIME source code found).**

No third-party keyboard code was adopted into Tapwing; therefore, no foreign source-code attributions or upstream keyboard copyright headers are added. Third-party runtime libraries, downloadable speech/LLM models, and downloadable word-frequency packs remain documented in [`OpenSourceLicensesCatalog.kt`](../app/src/main/java/com/tapwing/keyboard/ai/OpenSourceLicensesCatalog.kt) and visible in **Settings -> System -> Open-Source & Model Licenses**.

To keep public claims conservative and verifiable, earlier non-verifiable wording in `SwipeGestureDecoder.kt` and `docs/play-store/STORE_LISTING_EN.md` was clarified to `"independent"` / `"independently built"`.

---

## 2. Audit Methodology

1. **Full Git History Scan** (`dffff2a`..`acc3e12`):
   - Inspected initial commit `dffff2a087d910948c08761ec3510e08702393c2` (54 files, 8,339 insertions): already structured as pure Kotlin + Jetpack Compose (`TapwingInputMethodService.kt`, `KeyboardGrid.kt`, `SuggestionEngine.kt`, `EmojiCatalog.kt`, `UndoManager.kt`, etc.).
   - Searched commit diffs (`git log -S`) for `"HeliBoard"`, `"Helium314"`, `"OpenBoard"`, `"AnySoftKeyboard"`, and `"Android Open Source Project"`:
     - `HeliBoard`: **0 hits**
     - `Helium314`: **0 hits**
     - `OpenBoard`: **0 hits**
     - `AnySoftKeyboard`: **0 hits**
     - `Android Open Source Project`: **1 hit** (`8e25db5`, solely in `OpenSourceLicensesCatalog.kt` as attribution for AndroidX & Jetpack Compose).
   - Searched `app/src/` for foreign `Copyright` lines: only Tapwing's own `Copyright © 2026 Manuel Blasaditsch` in `strings.xml`.
2. **Structural & Code Comparison against HeliBoard (`1063863`, `v4.3-beta2`)**:
   - Tapwing has 101 `.kt` main source files (`com.tapwing.keyboard.*`), 0 `.java` files, 0 `.cpp`/JNI files, and 0 bundled binary `.dict`/layout `.json`/emoji `.txt` assets.
   - HeliBoard has 342 `.kt`/`.java` main source files (`helium314.keyboard.*` and `com.android.inputmethod.latin.*`), native C++ JNI (`BinaryDictionary`), bundled `assets/dicts/main_*.dict`, `assets/emoji/*.txt`, and `assets/layouts/*.json`.
   - File stem overlap across all main source files is exactly 1 generic Android screen name (`SettingsActivity`), with completely independent Compose implementation in Tapwing.
   - Zero occurrences in Tapwing of AOSP LatinIME / HeliBoard architectural identifiers (`BinaryDictionary`, `DicTraverseSession`, `FusionDictionary`, `InputPointers`, `ResizableIntArray`, `EXTRA_GESTURE_TRAIL_AREA_ABOVE_KEYBOARD_RATIO`).

---

## 3. Area-by-Area Comparison

| Area | Tapwing Implementation | HeliBoard (`v4.3-beta2`) | Verdict |
|---|---|---|---|
| **IME & Keyboard UI** | Jetpack Compose (`KeyboardGrid.kt`, `TapwingKeyboardRoot.kt`, `SuggestionStrip.kt`, `TapwingTheme.kt`) | Android `View`/`Canvas` keyboard (`KeyboardView`, `MainKeyboardView`, XML/JSON layouts) | **Eigenständig** (independent) |
| **Swipe / Glide Decoder** | `dictionary/SwipeGestureDecoder.kt` — pure Kotlin `(startKey, endKey)` bucketing + banded Sakoe-Chiba DTW over `KeyCenter` | `GestureStrokeRecognitionPoints.java` + native gesture library / `InputPointers` | **Eigenständig** (independent) |
| **Prediction & Dictionaries** | `dictionary/SuggestionEngine.kt`, `LanguageVocabularies.kt`, `AdaptiveDictionaryStore.kt`, optional downloaded FrequencyWords packs (`OfflineDictionaryPackManager.kt`) | AOSP C++ `BinaryDictionary` (`Ver2`/`Ver4` `.dict` binary tries) + `Suggest.kt` | **Eigenständig** (independent) |
| **Emoji Data** | `emoji/EmojiCatalog.kt` — curated Kotlin `EmojiCategory` lists with German & English search keywords | `assets/emoji/*.txt` + `EmojiParser.kt` + `EmojiPalettesView.java` | **Eigenständig** (independent) |
| **Layouts & Diacritics** | `ui/keyboard/KeyboardModels.kt` & `data/KeyboardLocales.kt` — Kotlin data definitions for 9 locales | `assets/layouts/*.json/*.txt` + `assets/locale_key_texts/*.txt` | **Eigenständig** (independent) |
| **Voice & AI Tools** | `voice/` (Sherpa-ONNX, CloudDictation, GeminiLive, NaturalVoiceCleaner) & `ai/` (Llamatik, ML Kit GenAI, CloudAiClient) | Not present in HeliBoard | **Eigenständig** (independent) |
| **Bundled Vector / XML Icons** | Android adaptive launcher icons (`ic_launcher_*`), chip backgrounds (`bg_autofill_chip_*`), Material Icons Extended (`androidx.compose.material:material-icons-extended`) | Separate HeliBoard drawable set | **Eigenständig** / standard AndroidX |

---

## 4. Third-Party Libraries, Fonts, Sounds, Models & Data

Tapwing bundles **no** custom fonts, **no** bundled audio files (key press audio uses Android `AudioManager.playSoundEffect`), and **no** bundled ML models or dictionaries inside the APK/AAB.

| Category | Component | License | Origin / Notes | In `OpenSourceLicensesCatalog.kt`? |
|---|---|---|---|---|
| **Android / Kotlin** | AndroidX Core, Lifecycle, Activity-Compose, Compose BOM, DataStore, Autofill, ProfileInstaller (bundled; installs `assets/dexopt/baseline.prof`, see `docs/BASELINE_PROFILE.md`) | Apache-2.0 | Google / AOSP (`gradle/libs.versions.toml`) | Yes |
| **Benchmark (test-only)** | AndroidX Macrobenchmark + UiAutomator (`:baselineprofile` module only, never bundled in the app) | Apache-2.0 | Google / AOSP (`gradle/libs.versions.toml`) | No (test-only) |
| **Kotlin Runtime** | Kotlin stdlib, `kotlinx-coroutines` | Apache-2.0 | JetBrains s.r.o. | Yes |
| **Speech Recognition** | Sherpa-ONNX (`com.k2fsa.sherpa:sherpa-onnx-static-link-onnxruntime`) | Apache-2.0 + MIT (ONNX Runtime) | k2-fsa / Xiaomi / Microsoft | Yes |
| **Local LLM Runtime** | Llamatik (`com.llamatik:library-android`, `llama.cpp`) & LiteRT-LM (`com.google.ai.edge.litertlm:litertlm-android`) | MIT / Apache-2.0 | Llamatik, llama.cpp & Google LiteRT-LM contributors | Yes |
| **Networking & Archives** | OkHttp (`com.squareup.okhttp3:okhttp`), Apache Commons Compress, `org.json:json` | Apache-2.0 / JSON License | Square, ASF, JSON.org | OkHttp & Commons Compress listed |
| **OCR & GenAI** | Google Play Services ML Kit (`play-services-mlkit-text-recognition`, `genai-prompt`, `genai-proofreading`, `genai-rewriting`) | Google APIs / Android SDK Terms | Google LLC (covered by GPLv3 Sec. 7 exception in `LICENSE-EXCEPTION.md`) | Yes |
| **Downloadable Dictionaries** | FrequencyWords (9 languages, SHA-256 verified on demand) | MIT / CC-BY-SA-4.0 | Hermit Dave / OpenSubtitles (`OfflineDictionaryPackManager.kt`) | Yes |
| **Downloadable Models** | NeMo FastConformer/Nemotron/Parakeet, Sherpa Whisper/Kroko/Canary, Gemma 4 E2B/E4B (LiteRT-LM), LFM2.5, Qwen3.5 | CC-BY-4.0 / Apache-2.0 / MIT / LFM 1.0 | Hugging Face / k2-fsa / litert-community pinned commits (`LocalModelCatalog.kt`) | Yes |
| **Emoji Annotations** | Unicode CLDR default emoji annotations (`common/annotations/<lang>.xml`, languages fr/es/it/pt/nl/pl/tr/ru/uk/ar/el), reduced to compact keyword TSVs (`app/src/main/resources/emoji_kw_<lang>.tsv`, emojis restricted to the Unicode 16 base catalog, FE0F-normalized) | Unicode-3.0 (license identifier `Unicode-3.0` as declared in the CLDR XML headers) | Unicode, Inc. — https://github.com/unicode-org/cldr (downloaded 2026-12-23); generation: default annotations only, `\|`-joined keywords space-joined | Yes |

---

## 5. License History & SPDX Consistency

- **Historical Apache-2.0 / GPL-3.0-or-later window (`dffff2a`..`299dc28`)**: Because no GPL-only external code (such as HeliBoard/OpenBoard) was present in Tapwing, the historical dual availability under `Apache-2.0` up to commit `299dc28b80e791e750cff20ff10694b031d6604e` (documented in [`docs/licensing.md`](licensing.md)) had **no** GPL copyleft conflict.
- **Current license**: `GPL-3.0-or-later` with Section 7 exception for Google ML Kit (`LICENSE-EXCEPTION.md`).
- **SPDX Enforcement**: All `.kt` source files under `app/src/` carry
<!-- REUSE-IgnoreStart -->
`// SPDX-License-Identifier: GPL-3.0-or-later`,
<!-- REUSE-IgnoreEnd -->
verified automatically in CI by [`scripts/check-spdx-headers.sh`](../scripts/check-spdx-headers.sh) alongside [`REUSE.toml`](../REUSE.toml) and `reuse lint`.
