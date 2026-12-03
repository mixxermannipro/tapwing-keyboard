# Diktat-Fehleranalyse & Worttreue-Maßnahmen (Issue #108)

Dieses Dokument beschreibt die stufenweise Analyse falscher Wörter und Erkennungsfehler beim Diktieren (Leitfall: gesprochenes **„Manuel“** wird zu **„Mandel“** oder **„Manuela“**) sowie die umgesetzten Schutzmaßnahmen im Repository.

---

## 1. Stufenweise Ursachenanalyse

| Stufe im Diktatpfad | Beteiligte Dateien | Gefundener Fehler / Befund | Auswirkung |
|---|---|---|---|
| **Stufe 1: Aufnahme & Signal** | `voice/WavAudioRecorder.kt`, `voice/AudioSignalProcessor.kt` | 16-kHz-PCM-Normalisierung und adaptives AGC-Noise-Gating sind stabil; auf synthetischen 16-kHz-Clips (`espeak-ng` + `ffmpeg`, 380 KB, 8 WAV-Dateien) ergab die Prüfung konsistente `sampleRate = 16000` und sauberes Signal-RMS. | Keine Wortvertauschung in Stufe 1. |
| **Stufe 2: Lokale Spracherkennung (Sherpa-ONNX)** | `ai/SherpaOnnxEngine.kt`, `ai/LocalInferenceEngine.kt`, `voice/TapwingVoiceController.kt`, `voice/IncrementalWhisper.kt`, `ime/VoiceSessionCoordinator.kt` | `SherpaOnnxEngine` verwendete fest `decodingMethod = "greedy_search"` und übernahm weder persönliche Wörter (`customVocab`) noch `bpe.vocab` / `hotwordsScore`. Dadurch fehlte bei lokalem Streaming und Offline-Transducer (FastConformer DE, Nemotron 3.5, Kroko Zipformer) jegliche Priorisierung für Eigennamen wie `Manuel`. | Seltene Eigennamen kippen ohne Hotword-Biasing leichter zu häufigeren, phonetisch nahen Standardwörtern (z. B. `Manuel` → `Mandel`). |
| **Stufe 3a: Regelbasierte Bereinigung & Fuzzy-Abgleich** | `dictionary/AdaptiveDictionaryStore.kt`, `voice/NaturalVoiceCleaner.kt` | 1. **`AdaptiveDictionaryStore.bestFuzzyCustomMatch`:** `LanguageVocabularies.containsStandardWord(...)` deckt nur den kleinen Basis-Wortschatz (~500 Wörter) ab. Dadurch hatten `Manuel`, `Mandel`, `Manuell` und `Manuela` untereinander Levenshtein-Distanz `1` bei identischem Anfangsbuchstaben `'M'` — ein einzelner Eintrag (`Mandel` oder `Manuela`) im eigenen Wörterbuch überschrieb `Manuel` automatisch (und umgekehrt).<br>2. **`NaturalVoiceCleaner.germanCommaMeanCorrection`:** `"Hallo, ich meine Manuel hat das gut gelöst"` verlor durch das Muster vor `, ich meine ` den Satzanfang `"Hallo, ich meine "`.<br>3. **Android ICU Regex (`PatternNative`) im Gerätetest auf HONOR WKL-AN20 gefunden:** `englishDiscardClause` in `NaturalVoiceCleaner.kt` enthielt im Lookbehind einen unbegrenzten Quantifizierer `\s+` (`(?<!\b(?:do\s+not|...)\s)`), was auf echtem Android (nicht jedoch in Desktop-JVM-Tests!) beim Klassenladen eine `PatternSyntaxException` (`ExceptionInInitializerError`) auslöste. | Direktes Überschreiben gültiger Namen/Minimalpaare und vollständiger Absturz von `NaturalVoiceCleaner` auf Android-Geräten. |
| **Stufe 3b: KI-/LLM-Nachbearbeitung** | `ai/WritingToolsEngine.kt`, `ai/CleanupPromptBuilder.kt`, `voice/CloudDictation.kt`, `voice/DictationFidelityGuard.kt` | `WritingToolsEngine.cleanupVoiceTranscript(...)` prüfte die KI-Ausgabe zuvor nur über `looksOverTruncated(...)` (Mindestwortanzahl ≥ 45 %), aber **nicht** auf Worttreue gegenüber dem Rohtranskript. Ersetzte ein Sprachmodell `Manuel` still durch `Mandel`, wurde die Änderung übernommen. | Unbemerkte Wortersetzungen durch Cloud- oder lokale LLMs. |

---

## 2. Umgesetzte Maßnahmen

1. **Lokales Hotword-Biasing & Modified Beam Search (`SherpaOnnxEngine`, `LocalInferenceEngine`, `IncrementalWhisper`, `TapwingVoiceController`, `VoiceSessionCoordinator`):**
   - Neue Funktion `SherpaOnnxEngine.buildHotwordsString(...)`: segmentiert persönliche Wörter und Eigennamen anhand von `tokens.txt` (SentencePiece-`▁`-Tokens) in gültige Token-Folgen.
   - Bei vorhandenen Hotwords nutzen `SHERPA_TRANSDUCER` und `SHERPA_STREAMING` `decodingMethod = "modified_beam_search"`, `maxActivePaths = 4`, `hotwordsScore = 1.8f` (sowie `bpe.vocab`, falls vorhanden) mit automatischem Fallback auf `greedy_search`.
   - `VoiceSessionCoordinator` → `TapwingVoiceController` / `IncrementalWhisper` reichen bis zu 25 Begriffe aus `AdaptiveDictionaryStore.topVocabularyForVoice(...)` durch (im Inkognito-Modus leer).
2. **Konservativer Fuzzy-Schutz (`AdaptiveDictionaryStore.bestFuzzyCustomMatch`):**
   - Überschreibt nie Wörter aus `learnedUnigramsLower`, `PROTECTED_DISTINCT_WORDS` (u. a. `Manuel`, `Mandel`, `Manuell`, `Manuela`, `Emanuel` sowie deutsche Minimalpaare wie `wieder`/`wider`, `Seite`/`Saite`, `mahlen`/`malen`), abgelehnte Korrekturen (`rejectedCorrections`) oder reine 1-Buchstaben-Flexions-/Geschlechtsendungen (`Manuel` ↔ `Manuela`).
   - Echte ASR-Tippfehler seltener Eigenbegriffe (z. B. `Tapwig` → `Tapwing`, `Kubernetis` → `Kubernetes`) bleiben weiterhin aktiv.
3. **Android-kompatible Regelbereinigung (`NaturalVoiceCleaner`):**
   - Lookbehind-Quantifizierer aus `englishDiscardClause` entfernt (`englishNegatedDiscardPrefix`-Lambda-Prüfung), auf echtem Gerät (HONOR WKL-AN20) verifiziert.
   - Begrüßungen und Interjektionen vor `, ich meine` (`Hallo, ich meine ...`, `Servus, ich meine ...`) werden nicht länger gelöscht.
4. **Harte KI-Worttreue-Prüfung (`DictationFidelityGuard`, `WritingToolsEngine`, `CleanupPromptBuilder`, `CloudDictation`):**
   - Prompts untersagen ausdrücklich jede Wortersetzung bei Namen und Inhaltwörtern.
   - `DictationFidelityGuard.isFaithfulCleanup(...)` prüft jede KI-Bereinigung vor der Übernahme: Führt ein Modell ein neues, nicht im Rohtranskript (und nicht im persönlichen Wörterbuch/Zahlenformat) vorkommendes Inhaltswort wie `Mandel` statt `Manuel` ein, greift automatisch der sichere Fallback auf die regelbasierte Bereinigung (`ruleCleaned`).

---

## 3. Messwerte (Vorher vs. Nachher)

Testbasis: Synthetischer Regressionskorpus [`corpus.json`](../app/src/test/resources/dictation/corpus.json) (12 Textsätze mit Eigennamen, Minimalpaaren, zweisprachigen Fachbegriffen, Zahlen/Uhrzeiten, Selbstkorrekturen, dialektnahem Deutsch + 8 synthetische 16-kHz-WAV-Clips unter `app/src/test/resources/dictation/wav/`).

| Messgröße | Vorher (`main` vor #108) | Nachher (`fix/dictation-word-errors`) |
|---|---|---|
| **Fuzzy-Fehltausch `Manuel` ↔ `Mandel` / `Manuela`** | `Manuel` wurde bei Eintrag `Mandel`/`Manuela` fälschlich zu `Mandel`/`Manuela` umgeschrieben | **0 %** Fehltausch (`assertNull` in beide Richtungen) |
| **Greeting + `, ich meine`** (`"Hallo, ich meine Manuel..."`) | `"Hallo, ich meine "` wurde entfernt | Vollständig erhalten |
| **LLM-Ersetzung** (`"Hallo Manuel..."` → `"Hallo Mandel..."`) | Ungeprüft akzeptiert (`looksOverTruncated` = false) | **100 % abgelehnt**, automatischer Fallback auf `"Hallo Manuel, ..."` |
| **Korpus Wortfehlerrate (WER)** | *(Fehlerrate durch Name-/Greeting-Regressionen > 0)* | **0,00** (`<= 0,05` in CI abgesichert) |
| **Korpus Eigennamen-Trefferquote** | *(unter 100 % bei Minimalpaaren/Namen)* | **100 %** (`>= 95 %` in CI abgesichert) |
| **Android-Geräteausführung (`NaturalVoiceCleaner`)** | Absturz beim Laden (`ExceptionInInitializerError` auf ICU-Regex) | **Grün** auf **HONOR WKL-AN20** (`DictationPipelineInstrumentedTest`, `0,896 s`) |

---

## 4. Abgrenzung zu #106 und #109

- **Issue #108 (dieser PR):** Ursachenanalyse und Behebung von Wortersetzungen und Eigennamen-Fehlern in Erkennung (`SherpaOnnxEngine`), Wörterbuch (`AdaptiveDictionaryStore`), Regelwerk (`NaturalVoiceCleaner`) und KI-Nachbearbeitung (`DictationFidelityGuard`, `WritingToolsEngine`).
- **Issue #106 („Diktat auf Google-Rambler-Niveau“):** Deckt allgemeine Diktat-Funktionen, UI-Abläufe, Latenz und Geschwindigkeit ab.
- **Issue #109 („Akzente und Dialekte / Bairisch“):** Deckt dialektspezifisches Vokabular, Dialekt-Erkennung beim Sprechen & Tippen sowie echte Dialektaufnahmen ab.
