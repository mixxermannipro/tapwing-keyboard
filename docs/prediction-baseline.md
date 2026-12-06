# Prediction, Next-Word & Autocorrect Baseline (`docs/prediction-baseline.md`)

Measured via [`PredictionBenchmarkTest.kt`](../app/src/test/java/com/tapwing/keyboard/prediction/PredictionBenchmarkTest.kt) on **2026-12-06**.

- **Corpus & License**: 100% self-authored German & English test sentences, compounds, inflections, bilingual DE+EN phrases, and synthetic app contexts (`GPL-3.0-or-later`; zero private user data, zero network access).
- **Command**: `./gradlew :app:testDebugUnitTest --tests "com.tapwing.keyboard.prediction.PredictionBenchmarkTest" --info`

---

## Before vs. After Results

| Metric | Baseline (Before) | Improved (After) | Delta |
|---|---:|---:|---:|
| Word Completion Top-1 | `0.800` | `0.800` | `0.000` |
| Word Completion Top-3 | `1.000` | `1.000` | `0.000` |
| Next-Word Top-1 | `0.786` | `0.857` | `+0.071` |
| Next-Word Top-3 | `0.857` | `0.929` | `+0.072` |
| Autocorrect True-Positive Rate | `0.714` | `0.786` | `+0.072` |
| Autocorrect False-Positive Rate | `0.000` | `0.000` | `0.000` |
| Single-Typo OOV Pollution Rate | `1.000` | `0.000` | `-1.000` |
| Mean Latency per Keystroke | `1.276 ms` | `0.261 ms` | `-1.015 ms` |
| p95 Latency per Keystroke | `1.421 ms` | `0.788 ms` | `-0.633 ms` |

---

## Implemented Changes

1. **Interpolated Stupid-Backoff Next-Word Scoring (`AdaptiveDictionaryStore.predictNextWordsScored`, `SuggestionEngine.blendNextWordCandidates`)**:
   - Combines trigram (`0.62`), per-app bigram (`0.22`), global bigram (`0.12`), recency decay (`0.04`), and unigram log-frequency prior (`0.008 * ln(1 + count)`), smoothly blending learned context with static `LanguageVocabularies.commonNextWords`.
   - Tracks confirmed per-app and global sentence-start words (`predictSentenceStartWords`) so next-word suggestions also adapt after `.`, `!`, and `?`.
2. **Personalization Without Typo Pollution (`AdaptiveDictionaryStore.rankedPrefixCandidates`)**:
   - Single-occurrence unconfirmed out-of-vocabulary words (`count < 2` without bigram/trigram/custom-dictionary confirmation) are no longer promoted into prefix suggestions.
   - `SensitiveEditorGuard` continues to block all learning in password, OTP, payment, and incognito fields.
3. **Geometric Key-Center Autocorrect & German Morphology (`SuggestionEngine.kt`)**:
   - Smooth Euclidean `KeyCenter` distance curve (`0.28 + 0.16 * sqrt(distSq)` for tight neighbors vs. `1.15` for distant keys) plus optional `liveKeyCenters` support in `autoCorrectionFor`.
   - Added `isLikelyValidGermanCompoundOrInflection` (stem + suffix and 2-part Fugen-`s`/`n`/`en`/`es`/`er` compound splitting) to prevent false-positive corrections on valid German compound nouns and inflections.
   - Added high-confidence 3-letter correction path for clear top-120 typos (`"udn"` -> `"und"`, `"gzu"` -> `"gut"`) while preserving rejection/undo memory (`recordCorrectionRejected`).
   - Improved bilingual contraction recognition in `resolveActiveLocaleOrder` (e.g. `"let's"`).
