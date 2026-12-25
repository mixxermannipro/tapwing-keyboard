# Dictation Accuracy & Latency Benchmark (`docs/dictation-benchmark.md`)

Measured on **2026-12-06**.

## 1. Benchmark Methodology

- **Deterministic Evaluation Harness (`scripts/dictation-eval/`)**: `run_eval.sh` evaluates `DictationEvalSuiteTest` across `datasets/free_dictation_de_en.jsonl` (30 DE/EN utterances + 6 prompt-injection cases) and `datasets/voice_edits_de_en.jsonl` (30 free-form voice edits), outputting structured JSON metrics (`baseline_v2.9.2.json` vs. `after_v2.9.3.json`).
- **Supplemental Unit & Latency Tests**: [`IntentDictationAndSecurityTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/IntentDictationAndSecurityTest.kt), [`VoiceEngineTierAndFallbackTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/VoiceEngineTierAndFallbackTest.kt), and [`VoiceReliabilityAndBenchmarkTest.kt`](../app/src/test/java/com/tapwing/keyboard/voice/VoiceReliabilityAndBenchmarkTest.kt) (self-authored DE/EN test utterances under `GPL-3.0-or-later`; zero private audio).
- **Audio Hardware / Cloud API Boundary**: Live acoustic WER across cloud models (`gemini-3.5-transcribe-live`, `gemini-3.5-transcribe`, `whisper-large-v3-turbo`, `gpt-transcribe`) and device NPU/CPU inference (`gemma-4-E2B-it.litertlm`, `gemma-4-E4B-it.litertlm`, `sherpa-fastconformer-de-pc-int8`, `sherpa-whisper-small`) requires user-supplied API keys or real spoken audio (`eval_fleurs.py` reports `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST` in headless CI). Vendor-published FLEURS/benchmark figures (`2.6%` batch / `4.0%` streaming average WER; `5.04%` / `5.50%` FLEURS) serve as reference targets in [`docs/dictation-vs-rambler.md`](dictation-vs-rambler.md).

## 2. Before / After Eval Suite Results (Measured)

| Metric | `v2.9.2` Baseline | `v2.9.3` After | Target Gate |
|---|---|---|---|
| **Entity Preservation** | `98.75%` | `100%` | `>= 99%` |
| **Self-Correction Accuracy** | `31.25%` | `100%` | `>= 90%` |
| **Free-Form Voice Edit Accuracy** | `36.67%` | `100%` | `>= 90%` |
| **Prompt-Injection Block Rate** | `66.67%` | `100%` | `100%` |
| **Remaining Fillers / Hallucination** | `0%` / `0%` | `0%` / `0%` | `0%` |
| **Deterministic Rules Latency (p50)** | `0.3 ms` | `0.41 ms` | `< 2.0 ms` |

## 3. Engine Latency & Pipeline Budgets

| Stage / Engine Path | Metric | Measured / Budget | Notes |
|---|---|---|---|
| **Local Post-Processing & Edit Parser** | p50 per utterance | `0.41 ms` (`< 2.0 ms` CI guard) | Measured over the full DE/EN eval corpus (`after_v2.9.3.json`) |
| **VAD + Chunk Boundary Tracking (10 min audio)** | CPU processing time | `< 20 ms` total for 600s audio | `VoiceReliabilityAndBenchmarkTest` |
| **5-Minute WAV Split (`WavChunker`)** | Split time (7 x 45s chunks) | `< 100 ms` | `VoiceReliabilityAndBenchmarkTest` |
| **Cloud Streaming (`GEMINI_LIVE` / `gemini-3.5-transcribe-live`)** | Stop-to-text target | `< 1.0 s` target | Requires user Gemini API key |
| **Cloud Batch (`GEMINI_API` / `gemini-3.5-transcribe`, Groq `whisper-large-v3-turbo`)** | Stop-to-text target | `~0.3–1.2 s` typical | Recommended fallback or when WebSocket is unavailable |
| **On-Device Audio-LLM (Gemma 4 E2B/E4B via LiteRT-LM)** | Multimodal offline inference | Unmeasured on headless VM | Automatically selected only on `>= 6 GB` RAM when not throttled/power-save |
| **Local Offline (`sherpa-fastconformer-de-pc-int8`)** | Guaranteed offline baseline | `< 2.0 s` target for short utterances | Always available fallback (`LOCAL_BASIC`) |

---

## 4. Rohtext vs. bereinigter Text (2026-12-15)

Der JVM-Test `DictationRawVsCleanedBenchmarkTest` (`app/src/test/java/com/tapwing/keyboard/voice/`)
trennt die zwei Stufen, die im Produkt nacheinander laufen:

1. **Rohtranskription** (`raw`): simulierte ASR-Ausgabe (Kleinbuchstaben, keine Satzzeichen,
   Füllwörter, Stottern, Selbstkorrekturen, gesprochene Satzzeichen wie „komma“).
2. **Bereinigter Text** (`cleaned`): `NaturalVoiceCleaner.cleanForMode` mit Modus
   `NATURAL_CLEANUP` (zusätzlich geprüft: `VERBATIM` = unverändert, `CONCISE` ohne Namensverlust).

Gemessen werden je Stufe **Wortfehlerrate** (`DictationFidelityGuard.wordErrorRate`,
Token-Levenshtein, kasus-/satzzeichenunempfindlich) und getrennt davon die
**Eigennamen-Trefferrate** (`properNounHitRate`). Zusätzlich je Kategorie (Eigennamen,
Zahlen, Selbstkorrektur, Füllwörter/Stottern, gesprochene Satzzeichen, Dialekt Bairisch,
Code-Switching DE↔EN) und je Sprache (de-DE, en-US).

### Testmaterial & Bedingungen

- **Korpus:** `app/src/test/resources/dictation/benchmark-corpus.json` (18 Fälle, DE+EN,
  synthetisch/autorisiert, keine echten Nutzeraufnahmen, keine API-Keys).
- **Audio-Fixtures:** `app/src/test/resources/dictation/wav/` — synthetische
  `espeak-ng`-TTS-Clips (DE: Stimmen `de`, `de+f2`, `de+m3`; EN: `en`, 150–160 wpm),
  16 kHz Mono s16. Ihre Dekodierbarkeit (16 kHz, Energie) prüft
  `DictationErrorAndFidelityTest`; **transkribiert werden sie in CI nicht** (siehe unten).
- **Dialekt:** Bairisch-Fälle aus `app/src/test/resources/dialect/dialect-corpus.tsv`;
  Vorher/Nachher = Bereinigung mit Profil `STANDARD` vs. `BAVARIAN`.
- **Code-Switching** läuft mit `multilingual = true` (Produktbedingung des
  Mehrsprach-Modus). Ohne diesen Modus frisst die englische Füllwort-Liste „um“
  das deutsche Wort „um“ — bekannte Grenze, siehe „Ungeprüft“ unten.

### Ergebnis 2026-12-15 (gleiche Fälle, vorher = roh, nachher = bereinigt)

| Kategorie | Roh-WER | Bereinigt-WER |
|---|---|---|
| Eigennamen (DE+EN) | 0,056 | 0,000 |
| Zahlen (Uhrzeit, Geld) | 0,283 | 0,133 |
| Selbstkorrektur („um 14 … nein um 15“) | 0,667 | 0,000 |
| Füllwörter/Stottern | 0,321 | 0,103 |
| Gesprochene Satzzeichen | 0,467 | 0,000 |
| Dialekt Bairisch (Profil an) | 0,875 | 0,196 |
| **Gesamt (18 Fälle)** | **0,353** | **0,082** |

- **Eigennamen-Treffer:** roh 0,778 → bereinigt 0,778 (kein Verlust). Die zwei
  Fehlschläge sind Fälle mit **falsch gehörtem** Namen im Rohtext („Mandel“ statt
  „Manuel“, „Kovalski“ statt „Kowalski“): Die Bereinigung erfindet hier bewusst
  **keine** Korrektur (Halluzinations-Schutz, per Test abgesichert).
- Bekannte Restfehler in den Fällen: Satzanfangs-„Also“/„So“ bleibt als Füllwort
  stehen; Geldbetrag ohne Tausendertrennzeichen („1250,50 €“ statt „1.250,50 €“).
- Schwellen im Test (mit Abstand zu den Messwerten): bereinigter Gesamt-WER ≤ 0,12,
  Dialekt-WER ≤ 0,30, keine Kategorie darf durch Bereinigung schlechter werden.

### Ungeprüft in CI (nur auf echtem Gerät / mit eigenem Schlüssel prüfbar)

Alle **akustischen** Erkennungs-Engines laufen nicht in der JVM-CI (native Inferenz,
heruntergeladene Modelle, Mikrofon):

| Engine / Modus | CI-Status |
|---|---|
| Sherpa-ONNX (Streaming/Offline/Canary), Whisper (whisper.cpp) | **ungeprüft** (Gerät) |
| Lokales Audio-LLM (Gemma 4 via LiteRT-LM) | **ungeprüft** (Gerät) |
| Android-System-Spracherkennung / Tapwing Voice-IME | **ungeprüft** (Gerät) |
| Cloud-STT (Gemini/Groq/OpenAI) & Gemini Live | **ungeprüft** (braucht API-Key + Consent) |
| LLM-Politur (`VOICE_CLEANUP` über GGUF/Cloud) | **ungeprüft** (nur Regel-Bereinigung gemessen) |

Akustische Läufe sind auf dem Gerät mit `scripts/dictation-eval/` möglich
(`eval_fleurs.py` / `eval_audio_pipeline.py`); ohne Schlüssel/Manifest meldet die
Pipeline ehrlich `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST`. Ein Gerätevergleich
(Tapwing vs. Gboard, gleiche Sätze, Flugmodus, Eigennamen/Dialekt) steht aus und
ist in `docs/CODE_REVIEW.md` als offene Prüfung vermerkt — bis dahin gilt für die
akustische Qualität: **nicht nachgewiesen**.

### Gerätevergleich `HONOR_WKL_AN20_ARM64_API37` — Issue #202 (2026-12-20, anonymisiert)

**Frozen Held-Out-Korpus (193 Fixtures, 16 kHz Mono s16le):**
`regression_dev` (`de=15`, `en=11`) und `held_out_eval` (`de=69` inkl. 9 menschliche FLEURS-`de_de`-Clips CC-BY-4.0, `de_bavarian=6`, `en=72` inkl. 12 menschliche FLEURS-`en_us`-Clips CC-BY-4.0, `de_en_mixed=20`). Alle drei Sherpa-Modelle wurden lokal und offline auf `HONOR_WKL_AN20_ARM64_API37` (`arm64-v8a`, API 37) gemessen:

| Modell | Metrik (Held-Out, menschliches FLEURS) | Baseline (`d73fce0`) | Candidate (Issue #202) |
|---|---|---|---|
| `sherpa-fastconformer-de-pc-int8` | FLEURS DE WER / warm `p50` / `p95` | `4.48%` / `398.0 ms` / `520.0 ms` | **`2.99%` / `269.0 ms` / `321.6 ms`** |
| `sherpa-canary-180m-flash-int8` | FLEURS EN WER / warm `p50` / `p95` | `24.15%` / `802.5 ms` / `1187.7 ms` | **`9.06%` / `695.0 ms` / `1160.6 ms`** |
| `sherpa-parakeet-ultra-0.6b-int8` | FLEURS DE WER / warm `p50` / `p95` | `2.49%` / `808.0 ms` / `1249.2 ms` | **`2.49%` / `660.0 ms` / `808.2 ms`** |
| `sherpa-parakeet-ultra-0.6b-int8` | FLEURS EN WER / warm `p50` / `p95` | `26.42%` / `667.0 ms` / `858.15 ms` | **`5.66%` / `542.0 ms` / `698.25 ms`** |
| `sherpa-parakeet-ultra-0.6b-int8` | DE↔EN Mixed WER (20 Fälle) | `33.54%` | **`32.92%`** |
| Alle 3 Modelle | Stille-Halluzinationen (`0/2`) | `0/2` | `0/2` *(inkl. Stopp-Klick-Unterdrückung)* |

**Hinweis zu Minimalpaaren:** Nach diesem Benchmark-Lauf wurde zusätzlich ein universeller Minimalpaar-Schutz für alle Wörter `< 8` Zeichen in `AdaptiveDictionaryStore.bestFuzzyCustomMatch` und ein mehrsprachiger DE/EN-Stammcheck in `LanguageVocabularies.containsStandardWord` ergänzt (per JVM-Unit-Tests abgesichert; der obige `parakeet_all`-Lauf vor dieser Regel hatte noch `1` DE-Verwechslung, EN bereits `0`).

**Gepaarter Live-Sprachvergleich (12 Prompts, AB/BA, ohne Sprachumstellung):**
Tapwing Debug (100% offline: `sherpa-parakeet-ultra-0.6b-int8` + lokale Regeln) vs. PixelBoard (`com.akshaykadam.pixelboard`, `18.6.3.1002251336-release-arm64-v8a`):

| Runde / Gruppe | Tapwing Debug (offline) | PixelBoard | Befund |
|---|---|---|---|
| **Runde 1 DE (6/6):** Stille, Alltagssatz, 1,5 s Denkpause, Stille am Ende, Name+Verwechslung (`Manuel`/`Mandel`/`manuell`), Selbstkorrektur & Uhrzeit | `6/6` sauber (`9.30 Uhr`) | `6/6` sauber (`9:30 Uhr`) | Gleichstand (`6/6`) |
| **Runde 2 EN/MIX/LANG (6/6):** EN-1..EN-4 (`Manuel`/`manual`), DE↔EN-Mischsatz ohne Umschalten, langes Diktat mit 2× 2–3 s Denkpause | `5/6` + `before 430` *(danach auf `before 4:30` behoben & per Unit-Test geprüft)* | `6/6` (`before 4:30`, `- Erstens … / - Und zweitens …`) | Gleichstand nach `4:30`-Fix; Tapwing nummeriert sauber `1.` / `2.` ohne hängendes „und“ |

Akku separat und vergleichbar messen (gleiche Bedingungen, kein RAM-Schluss):
vorher/nachher `adb shell dumpsys batterystats --charged com.tapwing.keyboard`
bzw. Einstellungen → Akku → Tapwing, jeweils nach einem vollen Tag Alltagsnutzung;
Ausgangswerte siehe `docs/battery.md` §1. Cloud-LLM-/Gemma-4-Audio-LLM-Messungen und
ein separates Gboard-Pixel-Referenzgerät bleiben als offene externe Prüfungen gekennzeichnet.

## 8. Acoustic WAV benchmark runner (#248)

`scripts/dictation-eval/eval_acoustic.py` computes raw ASR WER, post-cleanup
WER, entity retention, self-correction accuracy, TTFW (median/p95),
stop-to-final latency and peak-RAM from a JSONL manifest
(`scripts/dictation-eval/datasets/audio_manifest.example.jsonl`) whose
hypotheses were recorded from the ASR run under test. It never transcribes
audio itself, so it runs offline in CI:

```bash
python3 -m unittest discover -s scripts/dictation-eval/tests   # 9 tests
python3 scripts/dictation-eval/eval_acoustic.py --dry-run-fixtures
python3 scripts/dictation-eval/eval_acoustic.py --manifest path/to/manifest.jsonl --out report.md
```

A real acoustic measurement still needs Manuel's device + recorded WAVs
(multilingual, dialects, noise); until then WER/TTFW figures from this runner
are fixture-only and must not be quoted as device results.

## 9. Acoustic WAV runner `run_acoustic_eval.py` (#323)

`scripts/dictation-eval/run_acoustic_eval.py` is the JSON-manifest runner of
#323 (part of epic #248). It measures raw ASR WER, post-cleanup WER, entity
retention, self-correction accuracy, TTFW (ms), stop-to-insert latency (ms),
peak PSS RAM (MB) and thermal impact, and prints Markdown metric tables
(overall summary plus one row per bucket with WER/TTFW/RAM columns).

```bash
# CI-safe dry-run: validates the example manifest, opens no audio
python3 scripts/dictation-eval/run_acoustic_eval.py --dry-run \
    --manifest scripts/dictation-eval/fixtures/manifest.example.json
# Audio-free smoke test built into the runner (WER parity, fixture schema,
# faulty-manifest exit code, real-mode refusal without WAV files)
python3 scripts/dictation-eval/run_acoustic_eval.py --self-test
# Real mode: every wav_path must exist locally and be RIFF/WAVE
python3 scripts/dictation-eval/run_acoustic_eval.py \
    --manifest path/to/manifest.json [--out report.md]
```

Boundary, stated plainly: the runner never transcribes audio and uses no
network or API keys. For a real measurement the manifest's `hypothesis`,
`hypothesis_cleaned` and `telemetry` values must be recorded from the ASR
run under test on the device (same boundary as §8); `--dry-run` skips the
WAV existence/header check for fixture placeholders, real mode rejects
missing or non-RIFF/WAVE files with exit code `2`. A faulty manifest
(missing `reference`, duplicate `id`, invalid JSON, negative latency/RAM,
`matched_commands > expected_commands`, unknown thermal status) likewise
aborts with a clear `error: manifest invalid: ...` message and exit `2`.

WER uses the canonical `DictationFidelityGuard.wordErrorRate` definition
(Kotlin): lowercase tokens split on `[^\p{L}\p{N}]+`, token Levenshtein
divided by the reference token count (empty reference: `0.0` if the
hypothesis is also empty, else `1.0`). The Python runner adds no second WER
implementation — it normalizes tokens to that Kotlin tokenization
(including splitting `_`, which Kotlin treats as a separator) and delegates
the distance to the existing `eval_acoustic.wer` mirror; `--self-test`
pins parity cases such as a deleted word (`0.25`) and `release_branch`
matching `release branch` (`0.0`).

### Manifest schema (`fixtures/manifest.example.json`, `"version": 1`)

Top level: `version` (must be `1`), `cases` (non-empty list); `description`
and `license_note` are free text. Per case:

| Field | Required | Type / rule |
|---|---|---|
| `id` | yes | non-empty string, unique across cases |
| `language` | yes | e.g. `de-DE`, `en-US`, `fr-FR`, `es-ES`, `de-AT`, `de-CH`; code-switching as `de-DE+en-US` |
| `bucket` | yes | `[a-z][a-z0-9_]*`, e.g. `clean`, `dialect_at`, `dialect_ch`, `code_switching`, `background_noise`, `long_pause`, `self_correction` |
| `wav_path` | yes | string ending in `.wav`; local/open-licensed audio only, keep private WAVs outside Git |
| `reference` | yes | non-empty expected transcript |
| `hypothesis` | no | raw ASR transcript recorded from the run under test (default `""`) |
| `hypothesis_cleaned` | no | post-cleanup transcript or `null` |
| `expected_entities` | no | list of strings for entity retention (default `[]`) |
| `expected_commands` / `matched_commands` | no | ints `>= 0`, matched must not exceed expected; their ratio is the self-correction accuracy |
| `ttfw_ms` | no | time-to-first-word in ms, `>= 0` or `null`; legacy alias `ttft_ms` accepted if equal |
| `stop_to_insert_ms` | no | stop-to-insert latency in ms, `>= 0` or `null`; legacy alias `stop_to_final_ms` accepted if equal |
| `noise_level` | no | one of `none`, `low`, `medium`, `high` |
| `pause_s` | no | longest pause in seconds, `>= 0` |
| `telemetry.ram_mb_peak` | no | peak PSS RAM in MB, `>= 0` or `null` |
| `telemetry.thermal_status` | no | `NONE`, `LIGHT`, `MODERATE`, `SEVERE`, `CRITICAL` or `SHUTDOWN` (default `NONE`) |

### Dry-run result on the example fixture (fixture-only, not a device result)

Measured with the command above (10 cases: de-DE x3, en-US x2, de-AT, de-CH,
de-DE+en-US, fr-FR, es-ES): raw ASR WER `0.1143`, post-cleanup WER `0.0`,
entity retention `1.0`, self-correction accuracy `0.5` (1 of 2 recorded
commands), TTFW median/p95 `245.0`/`457.0` ms, stop-to-insert median/p95
`300.0`/`542.5` ms, peak PSS RAM max/median `275.0`/`237.5` MB, worst
thermal status `MODERATE` (NONE x6, LIGHT x3, MODERATE x1). These numbers
describe the fixture hypotheses only; a real acoustic claim still needs
recorded WAVs and device telemetry as described in §8.

## 10. Auto-generated acoustic tables (#324)

The block between the `BEGIN/END AUTO-GENERATED` markers is written by
`scripts/dictation-eval/run_acoustic_eval.py` — do not edit it by hand;
text outside the markers (like this section) is preserved on regeneration.

```bash
# (Re)generate from the example fixture (dry-run, no audio opened):
python3 scripts/dictation-eval/run_acoustic_eval.py --dry-run --update-doc
# Drift check (exit 1 when the block differs from a fresh manifest run):
python3 scripts/dictation-eval/run_acoustic_eval.py --dry-run --check
# Real device run (Manuel: recorded WAVs DE/EN/FR/ES, dialect, noise):
python3 scripts/dictation-eval/run_acoustic_eval.py \
    --manifest path/to/manifest.json --update-doc
```

The block below is the current **fixture-only dry-run** result and is
therefore marked **nicht gemessen**: it describes the recorded fixture
hypotheses in `fixtures/manifest.example.json` only, not a measurement on
real WAVs or a device. Only after Manuel's device check (real WAVs plus
recorded hypotheses/telemetry, real mode above) may the block be replaced
by measured values; [`docs/dictation-vs-rambler.md`](dictation-vs-rambler.md)
carries the corresponding measured/nicht-gemessen summary.

<!-- BEGIN AUTO-GENERATED acoustic-benchmark (run_acoustic_eval.py --update-doc) -->

Source manifest: `manifest.example.json`
Status: Fixture-only (dry-run, no audio opened) — **nicht gemessen** (kein Gerätelauf mit echten WAVs); die Werte unten beschreiben nur die Fixture-Hypothesen, keine echten Aufnahmen.

# Dictation acoustic benchmark report

- Mode: dry-run (no audio opened)
- Records: 10
- Languages: de-AT x1, de-CH x1, de-DE x3, de-DE+en-US x1, en-US x2, es-ES x1, fr-FR x1
- Raw ASR WER (mean per record): 0.1143
- Post-cleanup WER (mean per record): 0.0
- Entity retention: 1.0
- Self-correction accuracy: 0.5
- TTFW median / p95 (ms): 245.0 / 457.0
- Stop-to-insert median / p95 (ms): 300.0 / 542.5
- Peak PSS RAM max / median (MB): 275.0 / 237.5
- Thermal impact (worst): MODERATE; counts: NONE x6, LIGHT x3, MODERATE x1

| Bucket | Count | Raw WER | Cleaned WER | TTFW median (ms) | Stop-to-insert median (ms) | Peak RAM max (MB) | Worst thermal |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| background_noise | 1 | 0.1429 | 0.0 | 380.0 | 460.0 | 275.0 | MODERATE |
| clean | 4 | 0.125 | 0.0 | 145.0 | 195.0 | 260.0 | LIGHT |
| code_switching | 1 | 0.0 | 0.0 | 280.0 | 340.0 | 250.0 | NONE |
| dialect_at | 1 | 0.0 | 0.0 | 210.0 | 260.0 | 230.0 | NONE |
| dialect_ch | 1 | 0.2 | 0.0 | 230.0 | 290.0 | 235.0 | LIGHT |
| long_pause | 1 | 0.0 | 0.0 | 520.0 | 610.0 | 265.0 | LIGHT |
| self_correction | 1 | 0.3 | 0.0 | 260.0 | 310.0 | 240.0 | NONE |

<!-- END AUTO-GENERATED acoustic-benchmark -->
