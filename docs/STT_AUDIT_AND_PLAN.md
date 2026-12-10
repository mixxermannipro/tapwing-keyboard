// SPDX-License-Identifier: GPL-3.0-or-later

# STT-Tiefenanalyse und Upgrade-Plan (Rambler-Niveau)

Stand: 2026-12-10 · Basis: `main` @ `9b1c966` (v2.9.7) · Branch: `feat/rambler-stt-pipeline`

> Hinweis zu Namen: „Rambler“ ist eine Google-Marke (`TRADEMARKS.md`). Die Bezeichnung
> steht nur in dieser Doku und in internen Code-Bezeichnern, **nicht** in Nutzer-Texten
> der App. Nutzer-Labels sind neutral (z. B. „Direkt-Audio (ein Aufruf)“).

## 0. Methode und Annahmen (autonom getroffen)

- Geprüft per Direktlektüre der Schlüsseldateien plus zwei paralleler Code-Karten
  (Helfer-Suche). Jede Aussage unten mit `❌/⚠️` wurde im Code verifiziert
  (z. B. `grep` auf `MediaCodec|MediaMuxer|Silero`: keine Treffer).
- Basislinie vor jeder Änderung: `./scripts/check-docs-version.sh` ✅,
  `./scripts/check-spdx-headers.sh` ✅, `RamblerDictationParityTest` frisch ausgeführt ✅.
- **Annahme 1 – kein neues Gradle-Modul.** Ein eigenes Modul bräuchte Dependency-Umbau
  mit hohem Bruchrisiko. Gewählt: sauber isoliertes Paket
  `com.tapwing.keyboard.stt` in `:app`, Kern ohne Android-Abhängigkeiten (pur testbar).
- **Annahme 2 – kein Room.** Das Projekt speichert Wörter/Snippets in einem
  JSON-Speicher (`dictionary/AdaptiveDictionaryStore.kt`, 2133 Zeilen) mit
  Import/Export. Room wäre eine neue Abhängigkeit ohne Mehrwert; der neue
  STT-Kern nutzt die vorhandene Ablage über eine schlanke Schnittstelle.
- **Annahme 3 – Kontakte später.** `READ_CONTACTS` ist nicht deklariert. Eine neue
  Berechtigung braucht Play-Deklaration (Datensicherheit) und eigenen Prüfpfad.
  Die Vokabular-Auswahl ist so gebaut, dass Kontaktnamen später als weitere
  Quelle einspeisen können; der Schalter bleibt als offener Punkt dokumentiert.
- **Annahme 4 – Silero-Schnittstelle statt Schein-Implementierung.** Es liegt kein
  ONNX-Runtime-Java-Paket im Projekt (nur Sherpa-ONNX nativ). Geliefert wird:
  VAD-Schnittstelle + Energie-VAD (sofort einsatzfähig, trimmt Pausen vor Upload)
  + Silero-Adapter-Signatur. Für echtes Silero fehlen: Dependency
  `com.microsoft.onnxruntime:onnxruntime-android`, ein per Hash gepinntes
  `silero_vad.onnx` in `LocalModelCatalog.kt` (Größe+SHA-256+Lizenz, per
  `DownloadIntegrityVerifier`) und `docs/provenance.md`-Eintrag. Hashes werden
  nicht erfunden.
- **Annahme 5 – Modell-IDs dynamisch statt fest verdrahtet.** Der Repo-Katalog
  (`ai/AiModelCatalog.kt`) führt Stand Dezember 2026 die 3.x-Generation als
  geprüft und die 2.5er als abgekündigt mit Auto-Migration. Neue Defaults werden
  deshalb **nicht** auf 2.5 gesetzt (würde Migration + Katalogtest brechen),
  sondern: Groq-Text-Standard auf den freien, schnellen `openai/gpt-oss-20b`,
  alte Llama-IDs als abgekündigt migrieren, und ein `CloudModelDirectory`
  (Groq `GET /models`, Gemini `GET /v1beta/models`) bauen, damit IDs ohne
  App-Update aktualisierbar sind. Nutzer-Eigen-IDs bleiben immer erlaubt.
- **Annahme 6 – Kompression nach Stopp, nicht live parallel.** Der Recorder
  schreibt weiter WAV auf Platte (lokale Engines brauchen PCM). Vor jedem
  Cloud-Upload wird mit `MediaCodec`+`MediaMuxer` nach M4A/AAC 24 kbit/s kodiert;
  schlägt das fehl, geht das Original-WAV raus (nie Audioverlust). Live-Kodieren
  über den vorhandenen PCM-Kanal ist der nächste Schritt, wenn der PCM-Kanal
  alle Pfade speist.

## 1. Ist-Zustand: alle STT-relevanten Dateien

### 1.1 Aufnahme, VAD, Audioformate (`voice/`)

| Datei | Zweck | Befund |
|---|---|---|
| `voice/WavAudioRecorder.kt` (678) | `AudioRecord` 16 kHz Mono PCM → WAV-Datei; AEC/AGC/NoiseSuppressor, BT-Routing, Audio-Fokus, Pause (`setPaused`), End-Trim | Kein `MediaCodec`/`MediaMuxer`, kein M4A/Ogg. 32 KB/s WAV roh. `pcmChannel` verwirft still bei Überlauf (DROP_OLDEST) |
| `voice/IncrementalWhisper.kt` | `AdaptiveSpeechDetector` (RMS+ZCR-Energie-VAD, kein NN), `SpeechChunkBoundaries`, lokales Streaming | Kein Silero. VAD wirkt nur im lokalen Streaming-Pfad, nicht als Upload-Trim |
| `voice/AudioSignalProcessor.kt` | WAV→Float-Normalisierung für Sherpa | Cloud-Pfad bekommt rohes WAV |
| `voice/VoiceSessionLifecycle.kt` | Generations-/Single-Commit-Guard, Retry-Artefakt (Datei + 5-min-TTL) | Solide; WAV wird bei Erfolg gelöscht |

### 1.2 Cloud-Speech und Text-Modelle

| Datei | Zweck | Befund |
|---|---|---|
| `voice/CloudDictation.kt` (530) | Groq-Whisper (Multipart), Gemini-Batch (Interactions/`generateContent`), OpenAI-STT; je 1 Retry à 350 ms | WAV hartkodiert (`dictation.wav`, `audio/wav`). Kein `Retry-After`, Fehlerkörper verworfen. Gemini lädt ganze Datei + Base64 in RAM. Custom-STT-Endpunkt unmöglich (Exakt-URL-Match in `CloudSpeechProvider.from()`) |
| `ai/CloudAiClient.kt` (530) | Text-Cleanup/Rewrites: Gemini, Groq, OpenRouter, xAI, OpenAI-kompatibel | 1 Retry à 350 ms, kein `Retry-After`. Defaults veraltet: `DEFAULT_GROQ_MODEL = llama-3.3-70b-versatile`, Fallback `llama-3.1-8b-instant` (beide laut Auftrag nicht mehr im Groq-Free-Standardplan) |
| `ai/AiModelCatalog.kt` (397) | Modell-Presets, Defaults, Abkündigungs-Migration | IDs an ≥4 Stellen dupliziert (Katalog, `CloudDictation`, `CloudAiClient`, `GeminiLiveDictation.MODEL`). Groq-Text-Default = Llama 3.3 70B (s. o.). Kein dynamisches Laden (`GET /models` existiert nicht) |
| `voice/GeminiLiveDictation.kt` | Gemini-Live-WebSocket (OkHttp) | Kein Reconnect; keine Socket-Timeouts außer Connect. Modell hartkodiert |
| `voice/TapwingVoiceController.kt` (2023) | Aufnahme + Engine-Routing (lokal/Cloud/Live/System), Fallback-Ketten ×3 dupliziert, Retry aus WAV-Datei | Default-Pfad Single-Pass ohne Gesamt-Timeout; Kandidaten-Kette multipliziert Worst-Case-Latenz |
| `ai/WritingToolsEngine.kt` | `cleanupVoiceTranscript()`: Smart-Bypass → Provider → Fallback-Provider → Regeln | **Kein Timeout**: `VoicePipelinePolicy.maxCleanupTimeoutMs` wird nirgends gelesen (toter Wert). Worst Case ≈ 40 s+ |
| `ai/CleanupPromptBuilder.kt` | System-Prompts, `<think>`-Stripping, Präambel-Sanitizer | Gut. Präambel-Liste enger als Rambler-Spezifikation (z. B. „Gerne“ allein bleibt) |
| `voice/DictationFidelityGuard.kt` (532) | Treue-Prüfung (Namen/Zahlen/Negation erhalten), Fallback auf Regeln | Stark, strenger als Spezifikation (Faktor 2+40 statt 2,5/+180). Fragen werden nicht beantwortet (neue Tokens → Ablehnung) |
| `voice/VoicePipelinePolicy.kt` (619) | Zwei-Pass-Planung (Default **aus**), Privacy, Cooldowns | Plan wirkt nur im Zwei-Pass-Pfad; im Default wirkungslos |
| `voice/VoiceEngineTierSelector.kt` | Zweites, älteres Tier-System | Drift-Risiko zu `VoicePipelinePolicy` |

### 1.3 Lokal / Offline

| Datei | Zweck | Befund |
|---|---|---|
| `ai/SherpaOnnxEngine.kt` (798) | Sherpa-ONNX offline + Streaming (FastConformer, Parakeet v3/Ultra, Canary) | Parakeet-TDT-0.6B-v3-INT8 bereits als Downloadmodell im Katalog ✅ (On-Demand, kein APK-Ballast) |
| `ai/LocalModelCatalog.kt` (624) | Gepinnte Modelle (Größe, SHA-256, Lizenz) | Vorbildlich; kein Silero-Eintrag |
| `ai/LocalInferenceEngine.kt`, `voice/IncrementalWhisper.kt` | Whisper.cpp/Sherpa-Dispatcher | Unter Mutex, ohne Abbruch-Timeout |
| `ai/GeminiNanoClient.kt` | ML-Kit-GenAI-Cleanup (AICore) | Beste Timeout-Disziplin (2,5 s/8 s). Regel-Fallback existiert (`LocalWritingAssistant`) ✅ |
| `ai/LocalLlmEngine.kt`, `ai/LocalAudioLlmEngine.kt` | GGUF-/Audio-LLM-Cleanup | Kein Timeout |

### 1.4 IME, Kontext, Datenschutz (`ime/`, `voice/`)

| Datei | Zweck | Befund |
|---|---|---|
| `ime/TapwingInputMethodService.kt` (768) | Lebenszyklus, verdrahtet Koordinatoren | Editorwechsel löscht Undo; Screen-Aus löscht Engines ✅ |
| `ime/SensitiveEditorGuard.kt` | Passwort/PIN/OTP/IBAN-Erkennung, `IME_FLAG_NO_PERSONALIZED_LEARNING` | ✅ fail-closed (null → sensibel) |
| `voice/DictationContextPolicy.kt` | Feld-Kategorien (EMAIL/CHAT/SEARCH/CODE/NOTE), Kontext nur ≤240 Zeichen vor Cursor, Cloud-Kontext nur mit Opt-in (`voiceCloudSendContext=false`) | ✅ vorbildlich. Kein Text **nach** Cursor, keine Auswahl im Bundle |
| `ime/EditorSessionController.kt` | `EditorSessionSnapshot` (Paket, inputType, imeOptions, privat-Flag…) | Grundlage für neuen Kontext-Snapshot vorhanden |
| `ime/VoiceSessionCoordinator.kt` (1190) | Clients bauen (Consent/Key), Transkript → Regeln → LLM → Fidelity-Guard → Einfügen; Voice-Edit-Pläne | Herzstück. Kein expliziter Zustandsautomat (Zustand implizit im Controller) |
| `ime/TextInputCoordinator.kt` (1661) | Tippen, Undo/Redo, manueller Korrektur-Lerner (ein Wort) | Auto-Diff nur Einzelwort, kein 10-s-Beobachtungsfenster mit Chip |

### 1.5 Voice-UI

| Datei | Zweck | Befund |
|---|---|---|
| `ui/keyboard/SuggestionStrip.kt` | Mikrofon-Knopf mit **Tap vs. Halten (260 ms)** ✅, Aufnahme-Leiste mit Pause ✅, Fehlerchip mit Retry ✅, **Rückgängig-Chip + 3 Schnell-Umschreibungen** ✅ | **Kein Rohtext-Knopf**: Rohtranskript bleibt intern (`oversight`: `UndoSnapshot` führt kein Rohtext-Feld). Kein kombinierter Post-Commit-Balken |
| `ui/keyboard/VoicePanel.kt` | Onboarding-Blatt | Nur Einführung |
| Pause/Resume | Nur lokale WAV-Pfade (`canPause=false` bei System-Speech) | ⚠️ Teilausbau |

### 1.6 Einstellungen, Schlüssel, Vokabular

| Datei | Zweck | Befund |
|---|---|---|
| `settings/SettingsDictationScreen.kt` (1209) | Engine-/Modus-/Provider-Wahl, Consent, Diagnose | Kein STT-Modus-Schalter im Rambler-Sinn (Turbo/Direkt/Lokal/Custom), keine Modell-Verzeichnis-Aktualisierung |
| `settings/SettingsApiKeysScreen.kt` | Schlüssel je Anbieter speichern/testen/löschen | ✅ |
| `data/SecureKeyStorage.kt` | AES-256-GCM, Android-Keystore, nur CE-Entsperrt | ✅. Ein globaler Alias: Invalidierung löscht alle Schlüssel still (Restrisiko dokumentiert) |
| `dictionary/AdaptiveDictionaryStore.kt` | Wörter, Snippets (`/trigger`→Body mit Platzhaltern), Voice-Korrekturen, Import/Export (JSON/TSV/ZIP) | ✅ Snippets existieren, aber **kein Voice-Fast-Path** (Snippet wird nicht aus gesprochenem Wort ausgelöst) |
| `data/TapwingPreferences.kt` | DataStore-Einstellungen | Keine STT-Modus-Einstellung; Defaults für Modell-IDs hartkodiert statt katalogabgeleitet |

### 1.7 Tests (Bestand)

Vorhanden und grün: `RamblerDictationParityTest`, `IntentDictationAndSecurityTest`,
`DictationFidelityGuardHardeningTest`, `VoicePipelinePolicyTest`,
`VoiceEngineTierAndFallbackTest`, `SttGboardParityUpgradeTest`,
`DictationEvalSuiteTest`, `AiModelCatalogTest`, `CleanupPromptBuilderTest`,
`CloudConsentEnforcementTest`, `SensitiveEditorGuardTest`, `UndoManagerTest` u. a.
**Lücke:** kein Test prüft `Retry-After`/429-Router, Cleanup-Timeout,
Passwortfeld-„0 Cloud-Aufrufe“ auf Router-Ebene, Snippet-Fast-Path,
Auto-Diff über ein Wort hinaus, EDIT_BEFORE_CURSOR-Offset-Logik isoliert.

## 2. Schwachstellen (priorisiert)

1. **Kein Audio-Encoding (größter Hebel).** WAV 32 KB/s roh; 60 s ≈ 1,9 MB.
   Gemini zusätzlich als Base64 im RAM (+33 %). Upload-Zeit und Quota-Verbrauch
   lassen sich mit M4A/AAC 24 kbit/s (~8× kleiner) drastisch senken.
2. **Kein neuronales VAD.** Energie-VAD trimmt nur Ränder im lokalen Pfad.
   Lange interne Pausen laden Whisper-Halluzinationen ein und kosten Upload.
3. **429-Handling minimal.** Genau 1 Wiederholung nach fixen 350 ms an beiden
   HTTP-Stellen; `Retry-After` wird nie gelesen; kein Abkling-Schutz pro
   Anbieter. Bei Gemini-Free-RPM (≈5–15/min) führt das zu vermeidbaren Fehlern.
4. **Tote Timeouts.** `maxCleanupTimeoutMs` (5/12 s) wird nirgends angewendet;
   Cleanup kann sequenziell Primary+Fallback ≈ 40 s blockieren. Spezifikation
   verlangt 3,5 s Hartgrenze für Cloud-Cleanup mit Fallback.
5. **Kein Direkt-Audio-Modus.** Gemini wird nur als Transkriptions- oder
   Text-Modell genutzt; der 1-Aufruf-Weg (Audio rein → strukturiertes JSON mit
   `raw_transcript`/`action`/`text`) fehlt komplett. Diktat in privaten Feldern
   blockiert Cloud korrekt, aber einen Router-Beweis „0 Aufrufe“ gibt es nicht.
6. **Hartkodierte Modell-IDs an ≥4 Stellen** + Substring-Erkennung
   (`contains("transcribe")`). Veraltete Groq-Llama-Defaults sind im Code
   noch Standard (s. §1.2). Kein dynamisches Modell-Verzeichnis.
7. **Rohtext nach dem Einfügen unsichtbar.** Nutzer kann bereinigten Text nicht
   1:1 gegen das Rohtranskript tauschen (Undo ja, Rohtext nein).
8. **Auto-Diff zu eng.** Lernt nur Einzelwort-Ersatz bei gleicher Anfangsbuchstaben-
   Logik; kein Fenster (10 s), kein Chip-Angebot, keine Format-/Phrasen-Korrektur.
9. **Kontext-Snapshot unvollständig.** Nur 240 Zeichen davor (lokal);
   Auswahl und Text danach fehlen im Bundle; Groq-`prompt` bekommt keinen
   Cursor-Kontext (nur Vokabular + vorheriges Segment).
10. **Verbindungsaufbau kalt.** Kein Pre-Warming; `HttpURLConnection` synchrgon
    (IO-Thread, ok), aber TLS-Handshake liegt in der gefühlten Latenz nach „Fertig“.
11. **Retry nur bei Fehler aus der Cloud.** Nach Erfolg wird das Audio gelöscht;
    erneutes Transkribieren mit anderer Engine geht nicht (Ringpuffer fehlt).
12. **Custom-STT-Endpunkt blockiert** (Exakt-URL-Vergleich), `CUSTOM_BYOK`
    damit für STT nicht nutzbar.

## 3. Gap-Matrix: Ist vs. Rambler-Ziel (aus dem Auftrag)

| Fähigkeit | Ziel | Ist | Urteil |
|---|---|---|---|
| Zustandsautomat IDLE/RECORDING/PAUSED/PROCESSING/COMMITTED/ERROR_RETRYABLE | explizit, testbar | implizit im Controller | ⚠️ neu als Kern + verdrahtet |
| Tap-Start/Done, Halten-zum-Sprechen, Pause/Resume (Puffer bleibt) | alle drei | ✅ Tap + Halten 260 ms + Pause (lokale Pfade) | ✅ (Pause nur lokal) |
| AEC/NoiseSuppressor wenn vorhanden | ja | ✅ in `WavAudioRecorder` | ✅ |
| Silero-VAD (ONNX) | immer verfügbar lokal | ❌ nur Energie-VAD | ❌ Schnittstelle + Energie-Fallback jetzt; Silero-Modell als Folgepunkt |
| Streaming-Encoding M4A 24 kbit/s / Ogg-Opus | parallel zur Aufnahme | ❌ WAV roh | ⚠️ Kodierung vor Upload jetzt; Live-Kodierung Folgepunkt |
| Connection Pre-Warming bei RECORDING | ja | ❌ | ✅ neu (geteilter OkHttp-Pool, nur bei konfigurierter Cloud) |
| Audio-Ringpuffer (letzte Aufnahme) für Retry/Nachbearbeitung | ja, mit Löschung | ⚠️ nur Fehler-Retry aus WAV-Datei | ⚠️ Kern + Ablage im Controller; „Erneut transkribieren“ als Folgepunkt |
| Kontext-Snapshot (Paket, Typ, Auswahl, ±Zeichen) | 500 davor / 200 danach | ⚠️ 240 davor lokal | ✅ neuer Snapshot-Typ; Bundle-Limits bleiben (Datenschutz) |
| Harter Passwort-Schutz (Cloud blockiert, Historie aus) | ja | ✅ `SensitiveEditorGuard` + Policy | ✅ + Router-Test „0 Aufrufe“ |
| Schlüssel sicher (Keystore) | ja | ✅ AES-GCM/Keystore | ✅ |
| Modi: Turbo-Kaskade / Direkt-Audio-1-Hop / Lokal / Custom-BYOK | 4 Modi | ❌ (Engine-Wahl ≠ Modi) | ✅ neu (`SttPipelineMode`) |
| Failover-Router 429/5xx/Timeout mit `Retry-After`-Cooldown | Flash→Flash-Lite→Groq→Lokal | ⚠️ Modell-Fallback nur textseitig, 1 Retry | ✅ Router-Kern neu + Cleanup-Timeout verdrahtet |
| Snippet-Fast-Path 0 ms vor LLM | ja | ❌ Snippets nur getippt | ✅ verdrahtet in `cleanupVoiceTranscript` |
| App-Stil-Profile | zuordenbar | ⚠️ Feld-Kategorien + `perAppTones` | ✅ Profil-Auflösung neu; Prompt-Hinweis verdrahtet |
| Structured JSON: INSERT / REPLACE_SELECTION / EDIT_BEFORE_CURSOR | ja | ⚠️ Regel-Parser + Edit-Pläne (offline) | ✅ Direkt-Audio-Protokoll neu, Guardrails, Fallback auf Rohtext |
| Code-Switching-Freundlichkeit | kein Zwangs-Übersetzen | ✅ Prompts + Modusregeln | ✅ bleibt |
| Guardrails: `<raw_speech>`, `<think>`-Strip, Längen-Wächter, Präfix-Wächter, JSON-Fallback | Pflicht | ⚠️ `<USER_SPEECH>` + Think-Strip + Fidelity-Guard; Präfix-Liste eng; Längenregel strenger | ✅ Wächter-Kern nach Spezifikation neu, verdrahtet im Direkt-Pfad |
| Post-Commit-Leiste: Rückgängig / Rohtext / Schnell-Rewrites / Retry | 8–10 s | ⚠️ Rückgängig + Rewrites + Fehler-Retry; Rohtext fehlt | ✅ Rohtext-Knopf neu |
| Persönliches Wörterbuch: verwalten, Import/Export | ja | ✅ `SettingsDictionaryScreen` | ✅ bleibt; Top-N-Auswahl neu |
| Kontakte (Opt-in) | optional | ❌ keine Berechtigung | ❌ Folgepunkt (s. Annahme 3) |
| Auto-Diff-Lerner mit 10-s-Fenster + Chip | ja | ⚠️ Einzelwort still | ⚠️ Detektor-Kern neu; stiller Lerner bleibt, Chip Folgepunkt |
| Dynamische Modell-Listen (`GET /models`) | ja | ❌ | ✅ `CloudModelDirectory` neu (Parser + Client) |
| Groq-Free-Defaults (gpt-oss statt Llama) | ja | ❌ Llama-Defaults | ✅ Migration neu |
| Reasoning minimal + `<think>`-Strip bei gpt-oss | ja | ⚠️ Strip ja, Arg. nein | ✅ `reasoning_effort=low` für Groq |
| Sherpa/Parakeet lokal voreingestellt | ja | ✅ im Katalog | ✅ bleibt (Standard-Download beim Einrichten) |

## 4. Ziel-Architektur (Paket `stt/`)

```
com.tapwing.keyboard.stt
├─ SttPipelineMode.kt        4 Modi + Session-Zustände (reine Enums)
├─ VoiceSessionStateMachine  IDLE→RECORDING⇄PAUSED→PROCESSING→COMMITTED_ACTION_BAR / ERROR_RETRYABLE
├─ EditorContextSnapshot     Paket/Typ/Optionen/Auswahl/±Text + Datenschutz-Prädikate (rein)
├─ Engines.kt                AsrEngine / TextProcessorEngine / DirectAudioEngine (Schnittstellen)
├─ FailoverRouter.kt         Kandidaten-Kette, Timeout, 429/5xx, Cooldown-Spur
├─ RateLimitCooldown.kt      Retry-After parsen (Sekunden), Sperrzeiten je Anbieter
├─ CleanupGuardrails.kt      Think-Strip, Längen-Wächter, Präfix-Wächter, JSON-Rettung
├─ DirectAudioProtocol.kt    Gemini-Payload (Schema) + defensives Parsen → (raw, action, target, text)
├─ VoiceSnippetFastPath.kt   Trigger→Text ohne LLM (rein, normalisiert)
├─ AppStyleProfile.kt        casual_chat/formal_email/notes_structured/code_technical/default
├─ VocabularySelector.kt     Top-N relevante Wörter für prompt/LLM-Kontext (rein)
├─ AutoDiffLearner.kt        Wort-Diff (eingefügt vs. manuell korrigiert) → Lernvorschlag (rein)
├─ EditApplier.kt            INSERT/REPLACE_SELECTION/EDIT_BEFORE_CURSOR/UNDO auf String-Puffer (rein, deterministisch)
├─ VadTrimmer.kt             VoiceActivityDetector + Energie-Trim (interne Pausen) + Silero-Adapter-Signatur
├─ LastAudioRingBuffer.kt    letzte Aufnahme (Bytes+Zeitstempel), TTL, hartes Leeren
├─ CloudModelDirectory.kt    /models-Parser (Groq/Gemini) + Client
└─ android/ CompressedAudioEncoder.kt (MediaCodec→M4A, Fallback WAV), ConnectionPreWarmer.kt (OkHttp)
```

Verdrahtung (minimale Eingriffe, Scope-Grenzen eingehalten):
`CloudDictation` (komprimierte Dateien + MIME, Direkt-Audio, Custom-URL,
Cursor-Kontext im `prompt`), `CloudAiClient` (neue Defaults, `reasoning_effort`),
`AiModelCatalog` (Migration), `TapwingPreferences` (`sttPipelineMode`),
`VoiceSessionCoordinator` (Modus-Routing, Vokabular-Auswahl, Rohtext-Tausch,
Direkt-Handler), `TapwingVoiceController` (Zustandsautomat, Ringpuffer-Ablage),
`WritingToolsEngine` (3,5-s-Cloud-Timeout + Snippet-Fast-Path),
`CleanupPromptBuilder` (Stil-Profil-Hinweis), `SuggestionStrip` (Rohtext-Chip),
`SettingsDictationScreen` (Modus-Wähler), `strings.xml` + alle Locale-Dateien
(neutrale Labels; alle 9 Sprachen, da Lint `MissingTranslation` erzwingt).

## 5. Umbauplan (Aufgaben in Reihenfolge)

1. **TDD-Kern:** Tests für Wächter, Router/Cooldown, Zustandsautomat,
   Snippet-Pfad, Auto-Diff, Edit-Applier, Kontext-Snapshot, VAD-Trim,
   Ringpuffer, Modell-Verzeichnis-Parser → rot → Kern grün.
2. **Encoder + CloudDictation:** M4A-Kodierung (Fallback WAV), MIME nach
   Dateiendung, interne Pausen trimmen, `Retry-After` aus Fehlern,
   OkHttp-`post()` (geteilter Client für Pre-Warming), Direkt-Audio-1-Hop,
   Custom-Audio-URL, Cursor-Kontext im Groq-`prompt`.
3. **Defaults & Migration:** Groq-Text → `openai/gpt-oss-20b` (Fallback 120b),
   Llama-IDs abgekündigt migrieren, Katalog-Presets bereinigen,
   `reasoning_effort=low` für Groq-gpt-oss, Katalogtest anpassen.
4. **Einstellung + Routing:** `SttPipelineMode` in Prefs + Settings-Wähler;
   Koordinator routet Lokal/Direkt/Custom/Turbo; Vokabular-Top-N.
5. **Cleanup-Härtung:** 3,5-s-Timeout nur für Cloud-Versuche in
   `cleanupVoiceTranscript`; Snippet-Fast-Path 0 ms.
6. **Rohtext-Chip:** `UndoSnapshot.rawTranscript`, Anhänge-Kette
   Koordinator→IME→`TextInputCoordinator`, Chip in der Leiste, Tausch-Logik
   nur bei exakt unverändertem Block.
7. **Zustandsautomat + Pre-Warming + Ringpuffer** im Controller verdrahten
   (Start/Pause/Stopp/Fertig/Fehler/Neustart), helle Linien bleiben:
   **kein** Warm-up beim Tastatur-Öffnen (Akku-Regeln), nur bei echtem Diktatstart.
8. **Verifikation:** `testDebugUnitTest` (frisch), `assembleDebug`,
   `lintDebug`, SPDX-/Docs-Skripte, `git diff --check`. Push, PR, Merge erst
   bei grünem CI.

## 6. Offene Punkte (manuell am Gerät zu prüfen)

- Mikrofon-Latenz Start→Bereit (Recorder, AEC/NS-Geräteunterschiede).
- Echte Groq-/Gemini-Schlüssel (BYOK): Turbo-Kaskade, Direkt-Audio-1-Hop,
  429-Verhalten mit echten `Retry-After`-Werten, Gemini-RPM-Grenzen.
- M4A-Kodierung auf Geräten ohne AAC-Hardware-Kodierer (Fallback WAV muss greifen).
- Parakeet-v3-On-Demand-Download + Offline-Diktat (Größe, SHA-256, Startzeit).
- Silero-VAD: Dependency + gepinntes Modell (Folgepunkt, s. Annahme 4).
- Kontakte-Opt-in: Berechtigung + Play-Datendeklaration (Folgepunkt, s. Annahme 3).
- Auto-Diff-Chip (10-s-Fenster) in der Leiste; heute lernt der vorhandene
  Einzelwort-Lerner still weiter.
- Live-Kodierung parallel zur Aufnahme statt Kodierung nach Stopp.
