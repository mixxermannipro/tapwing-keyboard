# Dialect & Accent Support (`docs/dialect.md`)

Evaluated on **2026-12-06** (Issue #109).

---

## 1. Speech-to-Text: Capabilities, Measurements & Honest Boundaries

### Corpus & Measurement (`app/src/test/resources/dialect/dialect-corpus.tsv`)
- **License**: `GPL-3.0-or-later` (100% self-authored evaluation rows; zero private user audio).
- **Local Phonetic Normalization (`NaturalVoiceCleaner` + `BavarianVocabulary.cautiousPhoneticNormalize`)**:
  - Baseline (`DialectProfile.STANDARD`): `WER = 0.510` (regional tokens `i hob`, `mia san`, `bisserl`, `ned`, `nix`, `ois`, `dahoam`, `kimmt`, `woaß`, `a bissle`, `a weng` remain unnormalized vs. Standard Written German).
  - With `DialectProfile.BAVARIAN` / `AUSTRIAN` / `SWABIAN` / `FRANCONIAN`: `WER = 0.096` (`-81.2%` relative error reduction) while preserving greetings (`Servus`) and proper names (`Manuel`, `Çağrı`, `Şükran`, `Łukasz`, `Ḥasan`) untouched.
  - Verified in [`DialectAndBavarianTest.kt`](../app/src/test/java/com/tapwing/keyboard/dialect/DialectAndBavarianTest.kt).

### Recommended Engines for Dialect & Accented Speech
1. **Cloud (with explicit user consent)**: **Google Gemini (`gemini-3.5-transcribe-live` / `gemini-3.5-flash-lite`)** paired with `DialectProfile` prompt guidance (`CleanupPromptBuilder` & `CloudDictation`) and regional hotwords.
2. **Offline (no network)**: **Sherpa-ONNX `sherpa-fastconformer-de-pc-int8`** (or `sherpa-whisper-small` for broader acoustic robustness), fed with `BavarianVocabulary.dialectHotwordsFor(profile)` + `cautiousPhoneticNormalize`.

### Honest Acoustic Boundary (Without Real Speaker Recordings)
- Public Bavarian speech datasets (such as BR / LMU München *Betthupferl*, https://arxiv.org/html/2506.02894) show substantially higher WER for strong Bavarian, Franconian, and Swabian acoustic input on standard High-German acoustic models.
- Because Tapwing does not bundle real speakers' audio or private recordings in Git, **live acoustic microphone WER on real Bavarian speakers cannot be measured autonomously in CI** — it requires the device owner's voluntary test on-device (`Eigentümer prüft`).
- To make collecting optional personal reference samples effortless and strictly local, see [`docs/dialect-recording-guide.md`](dialect-recording-guide.md) and [`scripts/record-dialect-sample.sh`](../scripts/record-dialect-sample.sh).

---

## 2. Typing: Bavarian Add-On & Accented Names

1. **Toggleable Bavarian Vocabulary (`TapwingPrefs.bavarianTypingEnabled`)**:
   - Enabled in **Settings -> Languages & Layout -> Bavarian typing vocabulary (addon to German)**.
   - Curated self-authored lexicon in [`BavarianVocabulary.kt`](../app/src/main/java/com/tapwing/keyboard/dictionary/BavarianVocabulary.kt) (`Servus`, `Griaß di`, `mei`, `oida`, `g'scheit`, `heit`, `Semmel`, `Brezn`, `gell`, `bisserl`, `ned`, `nix`, `ois`, `hob i`, `dahoam`, `fei`, `pfiati`, `Schmarrn`, `Brotzeit`, `Wiesn`, `basst`, `scho`, `nimma`, `freilich`, etc.).
   - Suggested during prefix typing and next-word prediction, protected from false High-German autocorrection, and retained locally in `AdaptiveDictionaryStore` (never in sensitive/incognito fields).
2. **Long-Press Accented Characters & Name Protection**:
   - Extended long-press `alternates` in [`KeyboardModels.kt`](../app/src/main/java/com/tapwing/keyboard/ui/keyboard/KeyboardModels.kt) for German QWERTZ and English QWERTY:
     - Turkish: `ç`, `ğ`, `ı`, `İ`, `ö`, `ş`, `ü`
     - Slavic: `č`, `ć`, `đ`, `ď`, `ě`, `ł`, `ń`, `ň`, `ř`, `š`, `ś`, `ť`, `ž`, `ź`, `ż`, `ů`
     - Arabic transliteration: `ā`, `ī`, `ū`, `ḥ`, `ṣ`, `ṭ`, `ḍ`, `ẓ`
   - `SuggestionEngine.shouldSkipAutoCorrectToken` preserves names containing extended diacritics (`Çağrı`, `Şükran`, `Łukasz`, `Željko`, `Đorđe`, `Jiří`, `Ṭāriq`, `Ḥasan`) so autocorrect never mangles them.
