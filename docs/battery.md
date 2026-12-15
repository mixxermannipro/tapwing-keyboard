# Tapwing Akku- & Ressourcen-Analyse (`#110`)

Dieses Dokument hält die reale Ausgangsmessung auf dem Nutzergerät (**HONOR WKL-AN20**, Android 17 / SDK 37), die identifizierten Ursachen, die umgesetzten Sparmaßnahmen (ohne Funktions- oder Qualitätsverlust) sowie die Vorher-/Nachher-Messungen fest.

## 1. Ausgangsmessung auf dem Nutzergerät (`v2.9.0`, `com.tapwing.keyboard`)

Vor jeder Code-Änderung wurden auf dem verbundenen **HONOR WKL-AN20** (`u0a260`, PID `7918`, ~24 h Laufzeit im Produktivbetrieb) folgende Messwerte per `adb shell dumpsys` und `ps -AT` erhoben:

| Kennzahl | Ausgangswert (`v2.9.0`, produktiv) | Beobachtung |
|---|---|---|
| Geschätzter Gesamtverbrauch (`batterystats`) | **73,9 mAh** (`bg: 45,2 mAh`, `fgs: 28,7 mAh`) | Einer der höchsten App-Verbraucher im System |
| CPU-Zeit gesamt | **27m 17s** (`23m 46s usr` + `3m 30s krn`) | `Main`: 8m 35s · `RenderThread`: 8m 00s · `DefaultDispatcher` (7 Threads): 3m 37s |
| CPU-Verbrauch bei Bildschirm AUS / Doze | **4,44 mAh** (Audio: `5s 306ms`) | Unnötige Aktivität nach Bildschirm-Aus / im Hintergrund |
| Speicher im Hintergrund (38 Min. nach letzter Aktivität) | **706 MB Total PSS** (**413 MB Native Heap**, 253 MB SwapPss Dirty) | Natives Sprach-/LLM-Modell verblieb lange im RAM |
| `gfxinfo` (3.850 Frames) | 64 janky (`1,66 %`), Legacy 423 (`10,99 %`), 99. Perzentil `25 ms` | Hohe `RenderThread`-Zeit pro Frame-Anzahl |

## 2. Identifizierte Hauptursachen

1. **Unbedingtes Modell-Vorwärmen bei jedem Tastatur-Öffnen (`TapwingInputMethodService.onStartInputView` & `collectPreferences`):**
   Bei jedem Öffnen eines Textfelds — selbst für reines Tippen ohne Spracheingabe — wurden `warmInstalledLocalModel(...)` und `prepareOfflineSpeech(...)` gestartet. Das lud hunderte MB an nativen Modellen in den RAM (`413 MB Native Heap`), setzte den Leerlauf-Timer permanent zurück und verbrannte CPU auf `DefaultDispatcher`-Threads.
2. **Compose-Frame-Clock lief bei ausgeblendeter Tastatur weiter:**
   `onFinishInputView()` setzte den Service-Lifecycle nur auf `ON_PAUSE`, nicht auf `ON_STOP`. Dadurch blieb der `PausableMonotonicFrameClock` für Compose-Animationen und Transitions aktiv, statt vollständig zu pausieren.
3. **Dauerhafte Animationen & Frame-Rekompilation in `SuggestionStrip.kt`:**
   `RamblerWaveform` und `VoiceToolbarRow` starteten `rememberInfiniteTransition` ohne Rücksicht auf Pause-/Energiesparmodus; `VoiceToolbarRow` las den animierten `Float`-Wert per `by`-Delegate direkt in der Composable-Funktion statt erst innerhalb `Modifier.graphicsLayer { ... }`, was bei jedem Frame unnötige Rekompositionen auslöste.
4. **Wiederholte Dateisystem-Scans und `uiState`-Kopien bei jedem `onStartInputView`:**
   `offlinePackManager.refreshStates()` und `modelManager.refreshStates()` liefen bei jedem Öffnen der Tastatur erneut, und `snippets`/`recentEmojis` wurden auch ohne Änderung neu in `uiState` kopiert.
5. **Keine sofortige Freigabe bei `ACTION_SCREEN_OFF` & lange Modell-Haltezeiten:**
   Bei ausgeschaltetem Bildschirm blieben geladene native Modelle bis zum Ablauf der 60s/120s-Timer im Speicher.

## 3. Umgesetzte Maßnahmen (ohne Qualitäts- oder Funktionsverlust)

| Maßnahme | Datei(en) | Auswirkung |
|---|---|---|
| **Eager-Warming & Eager-Speech-Probe entfernt** (Modelle laden erst bei Start des Diktats) | `TapwingInputMethodService.kt` | Kein unnötiger 400+ MB Modell-Load beim normalen Tippen; Diktat-Qualität unverändert |
| **Compose-Clock bei versteckter Tastatur pausieren (`ON_STOP`)** | `TapwingInputMethodService.kt` | Null Compose-Frame-Ticks im Hintergrund |
| **Sofortige Modell-Entladung bei `ACTION_SCREEN_OFF`** | `TapwingInputMethodService.kt` | Verhindert RAM-/CPU-Restlast im Doze-/Screen-Off-Zustand |
| **Disk-Refresh-Cooldown (30 s) & Deduplizierung von `uiState`-Updates** | `PowerEfficiencyPolicy.kt`, `TapwingInputMethodService.kt` | Weniger I/O und weniger Rekompositionen bei schnellem Feldwechsel |
| **Energiesparmodus (`PowerManager.isPowerSaveMode`) + `graphicsLayer`-Isolation** | `ImeUiState.kt`, `KeyboardViewHost.kt`, `TapwingKeyboardRoot.kt`, `SuggestionStrip.kt` | Keine `rememberInfiniteTransition`-Frames bei Pause/Energiesparmodus; 0 Toolbar-Rekompositionen pro Animations-Frame |
| **Straffere Idle-Unload-Timeouts** (Speech/Whisper `45 s`, LLM `60 s`) | `SherpaOnnxEngine.kt`, `LocalInferenceEngine.kt`, `LocalLlmEngine.kt` | Schnelleres Freigeben von ~400 MB Native Heap nach Inaktivität bei unveränderter Folgediktat-Geschwindigkeit |

### Bewusst **nicht** geändert
- **Kein Verkleinern/Quantisieren der Erkennungsmodelle:** Wortfehlerrate (WER) und Eigennamen-Erkennung bleiben unverändert (`#108`, `#109`).
- **Keine Reduktion von Tippen, Wischen, Vorschlägen, Zwischenablage, OCR, KI-Schreibhilfe oder persönlichem Wörterbuch:** Alle Funktionen arbeiten identisch weiter.

## 4. Kontrollierte Vorher-/Nachher-Messung auf dem HONOR WKL-AN20 (`com.tapwing.keyboard.debug`)

Durchgeführt mit [`scripts/battery-bench.sh`](../scripts/battery-bench.sh) auf dem verbundenen **HONOR WKL-AN20** (Android 17) vor und nach den Änderungen:

> **Wichtig zur Einordnung:** Die Werte unten sind **Speicher- (RAM/PSS) und Frame-Messungen, keine Strommessungen**. Weniger RAM belegt für sich allein **keine** längere Akkulaufzeit. Echter Stromverbrauch wird nur über `batterystats` (mAh) belegt: §1 nennt die Ausgangswerte im Produktivbetrieb, §6 beschreibt die noch ausstehende Mehrtages-Messung nach dem Release. Das Skript erfasst zusätzlich Kaltstart-Zeit (`am start -W`) und den Speicher 5 s nach Bildschirm-Aus (Modell-Entladen bei `ACTION_SCREEN_OFF`) als wiederholbare Phasen.

| Messwert (`scripts/battery-bench.sh`) | Vorher (`main`) | Nachher (`perf/battery-optimization`) | Veränderung |
|---|---|---|---|
| Gerenderte Frames / Janky Frames (`gfxinfo`) | 575 / **26 (4,52 %)** | 610 / **24 (3,93 %)** | **-13 %** Jank-Anteil |
| Legacy Janky Frames (`gfxinfo`) | **90 (15,65 %)** | **58 (9,51 %)** | **-39 %** Legacy-Jank |
| 90. / 95. / 99. Frame-Perzentil | 12 ms / 18 ms / 40 ms | **11 ms / 16 ms / 36 ms** | **-8 % bis -11 %** |
| Active UI `TOTAL PSS` (`meminfo`) | **185.992 KB** | **175.743 KB** | **-10,2 MB (-5,5 %)** |
| Active UI `Native Heap` | **20.652 KB** | **17.896 KB** | **-13,3 %** |
| Active UI `TOTAL RSS` | **370.548 KB** | **337.916 KB** | **-32,6 MB (-8,8 %)** |
| Geöffnete Debug-IME-Sitzung (`TapwingInputMethodService`) | — (Produktiv-IME `v2.9.0`: **706 MB PSS / 413 MB Native Heap**) | **139 MB PSS / 27,4 MB Native Heap**, **0** Modell-Loads im `logcat` | **-80 % PSS / -93 % Native Heap** beim Öffnen ohne Diktat |
| Background-CPU nach Bench (`batterystats`) | `0 ms usr + 0 ms krn` (`7s 720ms fg`) | `0 ms usr + 0 ms krn` (`7s 640ms fg`) | Kein Hintergrund-Leak |

## 5. Absicherung gegen Rückfall

- [`BatteryEfficiencyTest.kt`](../app/src/test/java/com/tapwing/keyboard/BatteryEfficiencyTest.kt) prüft `PowerEfficiencyPolicy` (Disk-Cooldown, Power-Save-Animation-Gating, Idle-Timeouts) und verhindert per statischem Regressionswächter, dass `warmInstalledLocalModel` / `prepareOfflineSpeech` wieder in `TapwingInputMethodService`, `ON_STOP` entfernt oder `rememberInfiniteTransition` ungeschützt eingesetzt wird.

## 6. Eigentümer prüft (Mehrtagestest am Honor-Gerät)

Da ein mehrtägiger Alltagszyklus mit echtem Tipp- und Diktierverhalten erst nach Release messbar ist:
1. Aktualisierte Version auf dem **HONOR WKL-AN20** als aktive Tastatur im Alltag nutzen (1–2 Tage).
2. Unter **Einstellungen → Akku → Akkunutzung nach App → Tapwing** (oder per `adb shell dumpsys batterystats --charged com.tapwing.keyboard`) prüfen, ob Hintergrund-mAh und Bildschirm-aus-CPU-Zeit deutlich unter den Ausgangswert (`73,9 mAh` gesamt / `4,44 mAh` Screen-Off) gefallen sind.
