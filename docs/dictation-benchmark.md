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

### Gerätevergleich Honor (offen, vorgegeben)

Gerät: HONOR WKL-AN20. Reihenfolge pro Tastatur (Tapwing, dann Gboard), gleiche
Sätze, danach zählen: Korrekturen = Löschungen + Ersetzungen bis zum Zielsatz.

**Tippen:** „Hallo Manuel, wir treffen uns morgen um 14:30 Uhr in Karlshuld.“
**Tippen:** „Schröder schickt die Unterlagen an Öztürk und Kowalski.“
**Wischen:** „Wir treffen uns um drei Uhr im Büro und besprechen das Meeting.“ (Glide)
**Diktat (Tapwing im Flugmodus):** „Hallo Manuel, der Zug kommt um sieben Uhr fünfundvierzig an.“
**Diktat (Tapwing im Flugmodus):** „Please send the report to Sarah Mitchell tomorrow.“
**Diktat Dialekt (Tapwing im Flugmodus):** „Servus Manuel, i hob heit nix zum doa.“

Akku separat und vergleichbar messen (gleiche Bedingungen, kein RAM-Schluss):
vorher/nachher `adb shell dumpsys batterystats --charged com.tapwing.keyboard`
bzw. Einstellungen → Akku → Tapwing, jeweils nach einem vollen Tag Alltagsnutzung;
Ausgangswerte siehe `docs/battery.md` §1. Bis zu diesen Messungen: **keine**
Gboard-Gleichwertigkeit und keine Produktionsreife behaupten.
