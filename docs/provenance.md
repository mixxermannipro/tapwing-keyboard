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

Tapwing bundles **no** custom fonts, **no** bundled audio files (key press audio uses Android `AudioManager.playSoundEffect`), and **no** bundled ML models inside the APK/AAB. Starting with the Day-1 DE/EN starter packs (#297) and extended to 11 additional global locales (#298), Tapwing bundles 13 compact, gzip-compressed, case-preserving frequency dictionaries in `app/src/main/assets/dictionaries/` (1,756,109 bytes / 1,715.0 KB combined: `de`/`en` 457,690 bytes / 447.0 KB + 11 global locales 1,298,419 bytes / 1,268.0 KB).

| Category | Component | License | Origin / Notes | In `OpenSourceLicensesCatalog.kt`? |
|---|---|---|---|---|
| **Android / Kotlin** | AndroidX Core, Lifecycle, Activity-Compose, SavedState-KTX, Compose BOM, DataStore, Autofill, Window 1.5.0, ProfileInstaller (bundled; installs `assets/dexopt/baseline.prof`, see `docs/BASELINE_PROFILE.md`) | Apache-2.0 | Google / AOSP (`gradle/libs.versions.toml`, `app/build.gradle.kts`) | Yes |
| **Benchmark (test-only)** | AndroidX Macrobenchmark + UiAutomator (`:baselineprofile` module only, never bundled in the app) | Apache-2.0 | Google / AOSP (`gradle/libs.versions.toml`) | No (test-only) |
| **Kotlin Runtime** | Kotlin stdlib, `kotlinx-coroutines` | Apache-2.0 | JetBrains s.r.o. | Yes |
| **Speech Recognition** | Sherpa-ONNX (`com.k2fsa.sherpa:sherpa-onnx-static-link-onnxruntime`) | Apache-2.0 + MIT (ONNX Runtime) | k2-fsa / Xiaomi / Microsoft | Yes |
| **Local LLM Runtime** | Llamatik (`com.llamatik:library-android`, `llama.cpp`) & LiteRT-LM (`com.google.ai.edge.litertlm:litertlm-android`) | MIT / Apache-2.0 | Llamatik, llama.cpp & Google LiteRT-LM contributors | Yes |
| **Networking & Archives** | OkHttp (`com.squareup.okhttp3:okhttp`), Apache Commons Compress, `org.json:json` | Apache-2.0 / JSON License | Square, ASF, JSON.org | OkHttp & Commons Compress listed |
| **OCR & GenAI** | Google Play Services ML Kit (`play-services-mlkit-text-recognition` 19.0.2, `digital-ink-recognition` 19.0.0, `genai-prompt` 1.0.0, `genai-proofreading` 1.0.0-beta1, `genai-rewriting` 1.0.0-beta1, `genai-speech-recognition` 1.0.0-beta1) | Google APIs / Android SDK Terms | Google LLC (covered by GPLv3 Sec. 7 exception in `LICENSE-EXCEPTION.md`; `play` flavor only) | Yes |
| **Downloadable Dictionaries** | FrequencyWords (9 languages, SHA-256 verified on demand) | MIT / CC-BY-SA-4.0 | Hermit Dave / OpenSubtitles (`OfflineDictionaryPackManager.kt`) | Yes |
| **Bundled Starter Dictionaries (DE/EN, #297)** | `app/src/main/assets/dictionaries/de.tsv.gz` (40,000 entries, 230,503 bytes, SHA-256 `74c945abc6e496f9a3efd264647faa5462649bcfd70ecd954349e2817fb76be4`) & `en.tsv.gz` (40,000 entries, 227,187 bytes, SHA-256 `2b7a388598470de433d6b6823b4ee343a363ed8e6af2398cdb789e523329f0e5`) — 457,690 bytes (447.0 KB) combined | CC-BY-SA-4.0 / CC-BY-2.0-FR | Built offline via `scripts/build-dictionaries/generate_bundled_dictionaries.py` from: (1) `hermitdave/FrequencyWords` commit `525f9b560de45753a5ea01069454e72e9aa541c6` (`content/2018/de/de_50k.txt`, SHA-256 `d9e50546fd7e8b6fe6542a2b33c51d1331092b2a3916ec09f80d97856068705b`; `content/2018/en/en_50k.txt`, SHA-256 `5351ff405b1126ef555791dd4d9798a48e3e9a501a9fc481a9da957752cfb458`, **CC-BY-SA-4.0** data / MIT code); (2) **Tatoeba** sentence exports dated `2026-12-19` (`deu_sentences.tsv.bz2`, SHA-256 `1c1941fab08cf7f26d737f25b96fe8ac08c9a6b1a036c08cd2235294807da5ea`; `eng_sentences.tsv.bz2`, SHA-256 `3de4dfae557e97f78f579501f465af0623981aa51bcc56254277196c7258c347`, **CC-BY-2.0-FR**) for non-sentence-start truecasing (`min_upper_share=0.55`) and English contraction restoration (removing OpenSubtitles split-contraction stubs and rescaling `don`); (3) `gambolputty/german-nouns` commit `da71a2bc519b952b28c9b0b80971cff6efb508f6` (`german_nouns/nouns.csv`, SHA-256 `7b34ca76bb753fa5d3d2b683ecc987824ae874b375ac999a797074fafba2768e`, German Wiktionary, **CC-BY-SA-4.0**) as German noun casing fallback for words unseen mid-sentence in Tatoeba (excluding abbreviations/affixes/symbols). *Excluded sources:* AOSP LatinIME wordlists were rejected because `LatinIME/NOTICE` states `Includes Dictionaries © Lexiteria LLC. Used by permission.`; `UD_German-HDT` was rejected because its `LICENSE.txt` limits text distribution to academic use. | Yes |
| **Bundled Starter Dictionaries (Global, #298)** | 11 packs (`fr`, `es`, `it`, `pt`, `nl`, `pl`, `tr`, `ru`, `uk`, `ar`, `el`), 20,000 entries each — 1,298,419 bytes (1,268.0 KB) combined (full per-file SHA-256 table below) | CC-BY-SA-4.0 / CC-BY-2.0-FR | Built offline via `scripts/build-dictionaries/generate_bundled_dictionaries.py` (`--limit 20000`, `--truecase-min-upper-share 0.55`, gzip level 9, `mtime=0`) from `hermitdave/FrequencyWords` commit `525f9b560de45753a5ea01069454e72e9aa541c6` (`content/2018/<lang>/<lang>_50k.txt`, **CC-BY-SA-4.0** data / MIT code) and **Tatoeba** `2026-12-19` per-language sentence exports (**CC-BY-2.0-FR**). Multi-script `TOKEN_RE` covers Latin (with diacritics), Greek, Cyrillic, and Arabic. For `ar`, harakat/tashkeel combining marks (`U+064B..U+065F`, `U+0670`) are stripped and variant frequencies summed for unvocalized input compatibility with `BundledDictionaryLoader.isValidWord()`. *Known upstream caveats:* `uk_50k.txt` in OpenSubtitles2018 contains ~5% Russian-orthography tokens (e.g., `что`, `ты`, chars `ыэъё`) and omits `Україна`/`Київ` from its top 20,000 entries; `ell` has a few accent-less uppercase sentence-initial variants (`Οχι`, `Ελα`, `Εχω`). No data was fabricated or substituted. | Yes |
| **Downloadable Models** | NeMo FastConformer/Nemotron/Parakeet, Sherpa Whisper/Kroko/Canary, Gemma 4 E2B/E4B (LiteRT-LM), LFM2.5, Qwen3.5 | CC-BY-4.0 / Apache-2.0 / MIT / LFM 1.0 | Hugging Face / k2-fsa / litert-community pinned commits (`LocalModelCatalog.kt`) | Yes |
| **Neural Swipe Model (pinned, runner pending #336/#337)** | `youcoded/swipe-typing` (`swipe-model.bin`, commit `c12f9e049ff9fba47c8f489ee807b92c2563a75d`, `2,115,260` bytes, SHA-256 `941272a7017229a73e07d1c0bd766757e739174db3a42fb622c26256b8c46110`) | MIT (plus FUTO `swipe.futo.org` MIT training data license) | Custom little-endian `SKNN` v1 binary (2 Conv1D layers width 96 kernel 5, 2-layer BiGRU 128 hidden, shared pointer/blank scorer; ~529k float32 weights — **not** ONNX/LiteRT). Languages: `en`, `es`, `fr`, `de` (layout-independent). Trained and released by Destin Moss via youcoded.ai, 2026; real training swipes from `futo-org/swipe.futo.org` (MIT, Copyright (c) 2025 FUTO; keep `NOTICE.md` and `FUTO-SWIPE-DATA-LICENSE.txt`). Not bundled in APK/AAB; pinned in `LocalModelCatalog.neuralSwipeModels`. | Yes (`neuralSwipeModels`) |
| **Moonshine v2 Streaming ASR Models (pinned, runner pending #342/#343)** | 13 first-party `moonshine-ai/moonshine-voice-assets` `quantized_26_11_07` packs (commit `e318117203f245fda2ca0142db6b8c057d86671c`, 8 files each = 104 pinned files; `en`, `de`, `es`, `ar`, `ja`, `vi`, `zh`, `tl`) | MIT | Useful Sensors, Inc. (dba Moonshine AI) — explicitly MIT for all streaming models per `https://github.com/moonshine-ai/moonshine/blob/main/LICENSE`. Legacy non-streaming non-English Moonshine v1 models (Community License, incl. `uk`/`ar`/`es`/`ja`/`ko`/`vi`/`zh`) are excluded. Not bundled in APK/AAB; pinned in `LocalModelCatalog.moonshineModels` with per-file exact byte sizes and SHA-256 checksums. See Section 4 table below for details & missing locales. | Yes (`moonshineModels`) |
| **Silero Neural VAD Model (pinned, #320)** | `snakers4/silero-vad` `v6.3` (`src/silero_vad/data/silero_vad.onnx`, commit `63d4a2a7bfce8cd9bb39ed8fa0afcb5236d73e01`, `2,204,103` bytes, SHA-256 `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31`) | MIT | Silero Team (`Copyright (c) 2020-present Silero Team`). Not bundled in APK/AAB; pinned in `LocalModelCatalog.vadModels` for integrity-verified on-demand download and stateful frame evaluation via `VadTrimmer.trimWithNeuralVad` (reusing Sherpa-ONNX's bundled ONNX Runtime without duplicate `.so` binaries). | Yes (`vadModels`) |
| **Emoji Annotations** | Unicode CLDR default emoji annotations (`common/annotations/<lang>.xml`, languages fr/es/it/pt/nl/pl/tr/ru/uk/ar/el), reduced to compact keyword TSVs (`app/src/main/resources/emoji_kw_<lang>.tsv`, emojis restricted to the Unicode 16 base catalog, FE0F-normalized) | Unicode-3.0 (license identifier `Unicode-3.0` as declared in the CLDR XML headers) | Unicode, Inc. — https://github.com/unicode-org/cldr (downloaded 2026-12-23); generation: default annotations only, `\|`-joined keywords space-joined | Yes |

### Bundled Global Starter Dictionaries (#298) — Checksums

| Lang | Entries | Gzip Bytes | Output `.tsv.gz` SHA-256 | FrequencyWords Input SHA-256 | Tatoeba Export (`2026-12-19`) | Tatoeba SHA-256 |
| --- | ---: | ---: | --- | --- | --- | --- |
| `fr` | 20,000 | 115,596 | `aa8bdab671e5a64ce80ae44adf9e13b38bdea5d7c92b44b2a420c22b19089780` | `f81f7c570b6433764da99aa30f4dfb08d81c5926301377b709af23a13b1f9596` | `fra_sentences.tsv.bz2` | `a70b4311ea0fbc254d9ca5fb0f8e84f73905fe579f0c576185d88bb46774ba93` |
| `es` | 20,000 | 118,001 | `dcf6ff8f1c05d5ff027de4710386a6c279557b22cd61f740c9596efc425932d4` | `dcff3ad4316192f4dc4ff7d26e637c6ff314ef1ca0f3f720c5649018a71056c0` | `spa_sentences.tsv.bz2` | `dc9cbf6c7d2f18564a530769f021b4c9801d29e83be2771aa8d55898375a6e21` |
| `it` | 20,000 | 112,663 | `d1bd271583350738486876c12605ff23eb3d16a385309486f1b79034afc3d8bf` | `bb96cdcb56d28342c1e909db6b2525448b7767136b7e86a2ccc649a1be66fc19` | `ita_sentences.tsv.bz2` | `a03361cc9d14bc74e811ee26e5fa6ca5d436c58c3e644be6128e7f6cb1423853` |
| `pt` | 20,000 | 114,620 | `cd509322d1a87c782b3f10bd29537781e5e86243e8d3a66d4fa9fb15a428d3ca` | `f97704382f97273ff59488b1885e7ac90d20f81fd92e5fbad3e3ce43633f495c` | `por_sentences.tsv.bz2` | `5d6a43324c5f8f0be4316b36eb4394ab271ffdab8cba4e6e9a265340840643b5` |
| `nl` | 20,000 | 115,531 | `43518ea45be5bc145ce2a4f21ba469e489851291d93b517e157983239788afcb` | `099bd0c27b514d54284360ad9ce2b4ef7b6903b22e848b67ab10f6aa2adb4baa` | `nld_sentences.tsv.bz2` | `b8aa50f992b2178ebf31c9eee2491a7eddff43c7c4790b4b454612f05d574040` |
| `pl` | 20,000 | 116,991 | `73cd0b7b666762c7f814ccad85b52a43dbd6ba58e1e8f0591ac96fa70d5d2f67` | `50bf8d30d1ed4f5cedceb3e40e74d793ec6bec0f16d9f3dd0a2c9e313402e10f` | `pol_sentences.tsv.bz2` | `c72d65c9aebeb83432abfc1fbec00ab08a4fddc87d2617f09b93f253dafabb86` |
| `tr` | 20,000 | 117,893 | `bc0fbf2a6cb2dcff00f9e215d78c96b16ed4c3250b0243f3944d325cfac495a1` | `480192844e7fdfe9591bbf0b9cfbb96ed5751cfbba7024fd45d8cb7508e07d5c` | `tur_sentences.tsv.bz2` | `d1ff516b58c2de197154c1ccfda1e3f7e97d76d773bd30c769109c68bf8a45df` |
| `ru` | 20,000 | 128,280 | `1458e1862f210e4239bfdb189f302134a2ee83b9db5ef8d18d25e81b7262b7b5` | `6095f507cc167488ec66ada5a85ac50433503a08ad24a07c6eabdf54352c4e7f` | `rus_sentences.tsv.bz2` | `5a1c3d7d01e26decf2f81fdd8b0a9de82e52b304d4cfea7767f575e8366d7a33` |
| `uk` | 20,000 | 107,450 | `52af44fbdd7c96982d19d3a3ee63d9b5756a3f60b8ba611a4254d8571ab443d9` | `881686fe66a168b79f6a9ee2f6cbbf944cfb12bfb7040913ef535cb29bd86ec9` | `ukr_sentences.tsv.bz2` | `60140988f498a433ffb03e5e17c80047e480d0e72ebfcef8e7d33d7096801aae` |
| `ar` | 20,000 | 113,868 | `c111407a16b3a7f3326929a374d099c1f0bd39904f3e55fa81ec60e85918175c` | `bbe98b4b92902b392bdefa2e555a108fdb42a5dd79d261674be5ab666229e19f` | `ara_sentences.tsv.bz2` | `875c7a343c771c402f8fec3998483523299cf00bcb1ad66392992c5a2e4055d9` |
| `el` | 20,000 | 137,526 | `a735be65ea68dc8ed235c6a3216ce05e7782075d5140cb9070d4cd154ea17fda` | `7ec8f6de52c38f36a04add5d1613b116aed576e10c5e3b40d0001e8572de978c` | `ell_sentences.tsv.bz2` | `d4988cfcfe1ae59732d9850181cc1966bf735959b4e432ffe923fa3a026c92ca` |

---

## 5. License History & SPDX Consistency

- **Historical Apache-2.0 / GPL-3.0-or-later window (`dffff2a`..`299dc28`)**: Because no GPL-only external code (such as HeliBoard/OpenBoard) was present in Tapwing, the historical dual availability under `Apache-2.0` up to commit `299dc28b80e791e750cff20ff10694b031d6604e` (documented in [`docs/licensing.md`](licensing.md)) had **no** GPL copyleft conflict.
- **Current license**: `GPL-3.0-or-later` with Section 7 exception for Google ML Kit (`LICENSE-EXCEPTION.md`).
- **SPDX Enforcement**: All `.kt` source files under `app/src/` carry
<!-- REUSE-IgnoreStart -->
`// SPDX-License-Identifier: GPL-3.0-or-later`,
<!-- REUSE-IgnoreEnd -->
verified automatically in CI by [`scripts/check-spdx-headers.sh`](../scripts/check-spdx-headers.sh) alongside [`REUSE.toml`](../REUSE.toml) and `reuse lint`.

---

## 6. Static Bigram N-gram Tables (#301)

Starting with Issue #301 (part 1/3 of #240), Tapwing bundles two compact, deterministic, read-only, log-quantized bigram tables (`prev\tnext\tscore`, scores `1..255`, UTF-8 LF, gzip level 9, `mtime=0`, `filename=""`) in `app/src/main/assets/ngrams/` for Day-1 contextual next-word prediction via `StaticNgramStore.kt`.

- **License:** `CC-BY-2.0-FR` (Tatoeba sentence exports — same verified source already cited in Section 4 above).
- **Download Date:** `2026-12-25` (raw `.tsv.bz2` exports fetched temporarily outside the repo and never committed).
- **Combined Size:** `280,955` bytes (`274.4 KB`).
- **Build Method:** Clause-split tokenization (breaking on `[.!?…;:,\(\)\[\]{}"„“‚‘«»—–/\n\r\t]+`, NFC normalization, curly-apostrophe normalization `’`/`‘` → `'`, lowercasing, single-letter tokens allowed only for English `i` and `a`, excluding Tatoeba's notorious `tom`/`mary`/`toms`/`marys` placeholder-name pairs), retaining the top 30,000 bigrams per language, log-quantized linearly from `log1p(count)` onto integer range `1..255`, sorted deterministically by `(prev, -score, next)`.
- **Privacy:** Static, read-only assets; zero network calls, zero telemetry, never learns or mutates user text (safe for `privateEditor`, `incognitoMode`, and `IME_FLAG_NO_PERSONALIZED_LEARNING`).

| Asset | Source URL | Input SHA-256 | Entries (Unique `prev`) | Raw Count Range | Gzip Bytes | Output SHA-256 |
|---|---|---|---|---|---|---|
| `app/src/main/assets/ngrams/de.tsv.gz` | `https://downloads.tatoeba.org/exports/per_language/deu/deu_sentences.tsv.bz2` | `1c1941fab08cf7f26d737f25b96fe8ac08c9a6b1a036c08cd2235294807da5ea` | 30,000 (2,833) | `18..25,282` | 140,613 (137.3 KB) | `5218f4fab841fbe34e3d6b400f0e02a1d2cf37db1049d164bff29e66256cd31f` |
| `app/src/main/assets/ngrams/en.tsv.gz` | `https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2` | `3de4dfae557e97f78f579501f465af0623981aa51bcc56254277196c7258c347` | 30,000 (3,034) | `45..75,571` | 140,342 (137.1 KB) | `4cc789486bc29e98a42b4f3708c442d58dbff013244408ce901234d8141b2744` |

Note: Minor contributor-specific proper nouns remain in the Tatoeba sentence exports (e.g., occasional `rima`/`layla`/`skura` co-occurrences in English `and`). No external non-CC wordlists were used.

---

## 7. Moonshine v2 Streaming ASR Models (#341)

Starting with Issue #341 (part 1/3 of #259), Tapwing pins all 13 official, first-party **MIT-licensed** Moonshine v2 streaming speech-recognition packs from `https://huggingface.co/moonshine-ai/moonshine-voice-assets` at pinned commit `e318117203f245fda2ca0142db6b8c057d86671c` (`quantized_26_11_07`) in `LocalModelCatalog.moonshineModels`. No model weights are bundled inside the APK/AAB; runtime integration and multi-file downloading follow in #342/#343.

- **License Verification:** `https://github.com/moonshine-ai/moonshine/blob/main/LICENSE` (read live) states explicitly that Moonshine models are **MIT** by default in every language and size, **including all streaming speech-to-text models** and all English models. Every upstream base repo (`moonshine-ai/moonshine-streaming-*`) additionally declares `license: mit` in its model card metadata.
- **Excluded Non-MIT Models:** The legacy non-streaming non-English Moonshine v1 models (`ar`, `ja`, `ko`, `zh`, `es-base`, `uk`, `vi` — including third-party `csukuangfj/sherpa-onnx-moonshine-*-quantized-2026-02-27` repackagings) remain under the non-commercial **Moonshine AI Community License** ($1M revenue cap) and are **excluded**.
- **Format & Compatibility Caveat:** First-party `quantized_26_11_07` packs ship quantized **`.ort`** flatbuffer graphs (`frontend.model.ort`, `frontend.weights.ort`, `encoder.ort`, `adapter.ort`, `cross_kv.ort`, `decoder_kv.ort`, plus `streaming_config.json` and `tokenizer.bin`; optional `decoder_kv_with_attention.ort` for word timestamps is omitted from the required set). Follow-up issue #342 must verify `.ort` flatbuffer compatibility with the ONNX Runtime statically linked inside `sherpa-onnx` 2.0.3.
- **Checksum Verification:** All 104 per-file byte sizes and 64-character SHA-256 digests are recorded in `LocalModelCatalog.moonshineModels` (LFS objects cross-checked via Hugging Face API `?blobs=true` and HTTP `HEAD` `x-linked-size` / `x-linked-etag`; non-LFS `frontend.model.ort` and `streaming_config.json` downloaded directly from the pinned commit and hashed with SHA-256).
- **Unavailable / Missing Packs (reported honestly, no metadata fabricated):**
  - **Ukrainian (`uk`):** No MIT Moonshine v2 streaming checkpoint exists yet (neither officially under `moonshine-ai/` nor as a community streaming export). Only non-MIT legacy v1 `moonshine-{tiny,base}-uk` exist.
  - **Multilingual single checkpoint:** Moonshine v2 streaming checkpoints are monolingual (one model + language-specific tokenizer per language).
  - **Other Tapwing locales:** `fr`, `it` (only a community Apache-2.0 safetensors repo `jmsweng/moonshine-streaming-small-it`, no official MIT ONNX/ORT build), `pt`, `nl`, `pl`, `tr`, `ru`, `el`, and `ko` have no official MIT Moonshine v2 streaming release yet.

| Model ID | Lang | Size Tier | Files | Total Bytes (MiB) | Upstream Base Repo (Commit) | `encoder.ort` SHA-256 |
| --- | --- | --- | ---: | ---: | --- | --- |
| `moonshine-v2-tiny-streaming-en` | `en` | `tiny` | 8 | 45,397,987 (43.29) | `moonshine-ai/moonshine-streaming-tiny` (`f8e9dfd8c562`) | `1d54417bdab3942b3faf953efaa9119443b95d9805129501541bc4c0580f3bca` |
| `moonshine-v2-small-streaming-en` | `en` | `small` | 8 | 142,461,422 (135.86) | `moonshine-ai/moonshine-streaming-small` (`2c036506f23a`) | `3d8f4b778135111f5c7653a7cc258e5809ef9fa9124bc85c03598c251460d012` |
| `moonshine-v2-medium-streaming-en` | `en` | `medium` | 8 | 269,297,983 (256.82) | `moonshine-ai/moonshine-streaming-medium` (`57b843633a8c`) | `7886fa918eb1178c71fb1dbf4f5c3446f540c41270c6779f131c5c2a4ea5fb93` |
| `moonshine-v2-tiny-streaming-de` | `de` | `tiny` | 8 | 32,219,068 (30.73) | `moonshine-ai/moonshine-streaming-tiny-de` (`928bfb925992`) | `8e3b10d69f53e37eded238ceee7c8eaecd83e1c3741133cba7497c2413ea3eb9` |
| `moonshine-v2-small-streaming-de` | `de` | `small` | 8 | 121,586,543 (115.95) | `moonshine-ai/moonshine-streaming-small-de` (`56473ba32b22`) | `1aafdbef7cd56bb019d9d744654a3c21265e7442b0369d47528542b535829597` |
| `moonshine-v2-tiny-streaming-es` | `es` | `tiny` | 8 | 32,218,637 (30.73) | `moonshine-ai/moonshine-streaming-tiny-es` (`215dc49e20d2`) | `58abb4ffff5161f2cc17535edd3d6e46679d37f1d0907068df9a5fca0e93ff97` |
| `moonshine-v2-small-streaming-es` | `es` | `small` | 8 | 121,586,112 (115.95) | `moonshine-ai/moonshine-streaming-small-es` (`8cb0974f29ca`) | `5fa525788d37493e1974f7293c49d54806bca2598de9fe140de3d05189e03045` |
| `moonshine-v2-tiny-streaming-ar` | `ar` | `tiny` | 8 | 32,251,475 (30.76) | `moonshine-ai/moonshine-streaming-tiny-ar` (`2d3a98630656`) | `071afa0a97117353c3f5f6e9f6dc32b2b03929461ff51f25385d65a35177d940` |
| `moonshine-v2-tiny-streaming-ja` | `ja` | `tiny` | 8 | 32,222,025 (30.73) | `moonshine-ai/moonshine-streaming-tiny-ja` (`a82871d17fed`) | `5a5236ce22421f0e80173b8469c5c773c9f8b8765844c37257e5a2083ea08305` |
| `moonshine-v2-small-streaming-ja` | `ja` | `small` | 8 | 121,589,500 (115.96) | `moonshine-ai/moonshine-streaming-small-ja` (`ac31061435fa`) | `526b28674f97f6331712ed44bb0727ce95dc2e0e139f9e70c6f0b7c8aa9c41d5` |
| `moonshine-v2-tiny-streaming-vi` | `vi` | `tiny` | 8 | 32,211,072 (30.72) | `moonshine-ai/moonshine-streaming-tiny-vi` (`66db8154425c`) | `832ee6f223d0e0e7a5ae6d2ee4edeaabb72740dee44530bf2d1e538d4ff935ea` |
| `moonshine-v2-tiny-streaming-zh` | `zh` | `tiny` | 8 | 32,192,216 (30.70) | `moonshine-ai/moonshine-streaming-tiny-zh` (`32952a39f7c5`) | `0dbb59314c6009aaa65a183933cb2178b88b814c77973b7275d9070ded3a1dbd` |
| `moonshine-v2-tiny-streaming-tl` | `tl` | `tiny` | 8 | 32,211,545 (30.72) | `moonshine-ai/moonshine-streaming-tiny-tl` (`e6a1c2659b60`) | `4e38d2715f69d954e133ee0ade7608e3b0960c15f5b690278107b8a42f040ed4` |

---

## 8. Silero Neural VAD Model (#320)

Starting with Issue #320 (part 1/3 of #247), Tapwing pins the official upstream **MIT-licensed** Silero VAD `v6.3` ONNX model in `LocalModelCatalog.vadModels` and extends `VadTrimmer.kt` with the pure-JVM testable `SileroVadFrameScorer` / `NeuralVadBackend` seam and `VadTrimmer.trimWithNeuralVad(...)` (gracefully falling back to `EnergyVadClassifier` when absent, unavailable, unsupported, or throwing). No model weights are bundled in the APK/AAB, and no duplicate ONNX Runtime `.so` dependency is added.

| Field | Verified Value |
| --- | --- |
| **Model ID** | `silero-vad-v6.3-onnx` |
| **Upstream Repo / Tag** | `https://github.com/snakers4/silero-vad` (`v6.3`) |
| **Pinned Commit** | `63d4a2a7bfce8cd9bb39ed8fa0afcb5236d73e01` (2026-11-23) |
| **Download URL** | `https://raw.githubusercontent.com/snakers4/silero-vad/63d4a2a7bfce8cd9bb39ed8fa0afcb5236d73e01/src/silero_vad/data/silero_vad.onnx` |
| **Exact Byte Size** | `2,204,103` bytes (2.10 MiB; verified via HTTP `HEAD` `Content-Length` and full download) |
| **SHA-256** | `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` |
| **License** | `MIT` (`Copyright (c) 2020-present Silero Team`; `https://raw.githubusercontent.com/snakers4/silero-vad/63d4a2a7bfce8cd9bb39ed8fa0afcb5236d73e01/LICENSE`, SHA-256 `2e63e9a38b6e8fc0c7bc37ce174caca1862870856c6daf5697cfb785e925520b`) |
| **ONNX Interface** | IR v8, v5+ stateful schema (`input`, `state [2, 1, 128]`, `sr` → `output`, `stateN`); 512-sample window + 64-sample context at 16 kHz (256 + 32 at 8 kHz) |

- **Sherpa-ONNX Compatibility Note:** The `v6.3` tensor signature matches `k2-fsa/sherpa-onnx` `silero-vad-model.cc`'s v5+ loader (`input`/`state`/`sr` → `output`/`stateN`). Confirm runtime ONNX opset compatibility with the statically linked ONNX Runtime inside `sherpa-onnx` `2.0.3` when wiring the live Android downloader/session runner in follow-up work.
