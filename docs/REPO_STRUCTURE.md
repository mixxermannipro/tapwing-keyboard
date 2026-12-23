# Repository Structure / Aufbau des Repositories

Kurze Orientierungshilfe für Mitwirkende und Coding-Agenten im Tapwing-Repository (`com.tapwing.keyboard`).

Weitere Leitfäden:
- [docs/ARCHITECTURE.md](ARCHITECTURE.md) — Datenfluss, State-Ownership und kritische Invarianten
- [docs/CODE_REVIEW.md](CODE_REVIEW.md) — Vollständiger Code-Review-Bericht und Refactoring-Roadmap
- [AGENTS.md](../AGENTS.md) — Verbindliche Build-, Lizenz-, Git-, Privacy-, Akku- und Clean-Code-Regeln

---

## Top-Level Layout

| Pfad | Zweck / Purpose |
|---|---|
| `app/` | Android-App-Modul (Kotlin, Jetpack Compose, JNI/native Libs) |
| `docs/` | Architektur-, Code-Review-, Lizenz-, Provenienz-, Benchmark- und Play-Store-Dokumentation |
| `docs/play-store/` | Store-Texte (`DE`/`EN`), Data-Safety-Deklaration und Release-Setup (`RELEASE_SETUP.md`) |
| `scripts/` | Build-, Lizenzheader-, Doku-Sync-, Benchmark- und Evaluations-Skripte |
| `site/` | Statische Website (`site/public/`) inklusive Online-Datenschutzerklärung; siehe [Deploy-Hinweise](website-deploy.md) |
| `.github/workflows/` | CI, CodeQL, Dependabot, Site-Deploy und Play-Store-Release. Docs-Sync läuft im PR, ohne Bot-Push auf `main`. |
| `PRIVACY_POLICY.md` | Kanonische Datenschutzerklärung (DE + EN), synchronisiert mit `site/public/privacy.html` |
| `PLAY_STORE_GUIDE.md` | Lokaler Release-Ablauf und Play-Console-Checkliste |
| `AGENTS.md` | Verbindliche Toolchain-, Lizenz-, Git-, Privacy-, Akku- und Clean-Code-Regeln |
| `version.properties` | Aktuelle `versionName` und `versionCode` |

---

## Android Source Packages (`app/src/main/java/com/tapwing/keyboard/`)

| Paket | Aufgabenbereich |
|---|---|
| `ai/` | Lokale & optionale Cloud-KI-Clients (`LocalInferenceEngine`, `LocalLlmEngine`, `LocalAudioLlmEngine`, `SherpaOnnxEngine`, `CloudAiClient`, `WritingToolsEngine`, `LocalModelCatalog`, `DownloadIntegrityVerifier`, `NativeModelLifecycle`) |
| `clipboard/` | Zwischenablage-Verlauf mit Klassifikation, OTP-Maskierung und Keystore-Verschlüsselung (`ClipboardStore`, `ClipboardClassifier`, `ScreenshotMonitor`) |
| `data/` | Preferences (`TapwingPreferences`, `AppLocaleMemory`), verschlüsselte Ablagen (`EncryptedFileStore`, `PersonalProfileStorage`, `SecureKeyStorage`, `TypingStatsStore`, `CloudTransparencyLog`), Auto-Backup-Agent (`TapwingBackupAgent`), Löschhelfer (`LocalDataWiper`) und JSON-Backup (`SettingsBackupCodec`) |
| `dictionary/` | Adaptives Wörterbuch (`AdaptiveDictionaryStore`, `DictionaryIndex`, `DictionaryPersistenceCodec`, `ProfileLearningStore`), Vorschläge (`SuggestionEngine`, `CandidateRanker`, `AutoCorrectAndGrammarRules`), Swipe-Decoder (`SwipeGestureDecoder`), Sprachvokabulare (`LanguageVocabularies`) und Offline-Sprachpakete (`OfflineDictionaryPackManager`) |
| `emoji/` | Offline-Emoji-, Kaomoji- und lokale Sticker-Kataloge (`EmojiCatalog`, `KaomojiCatalog`, `StickerCatalog`, `StickerRenderer`) |
| `ime/` | Input-Method-Service (`TapwingInputMethodService`), View-Host (`KeyboardViewHost`), `ImeUiState`, Sitzungs-, Diktat-, Schreibhilfe-, Autofill- und Datenschutz-Koordinatoren |
| `settings/` | Jetpack-Compose-Einstellungsscreens (`SettingsActivity`, `SettingsScreens`, `SettingsPrivacyScreen`, `SettingsApiKeysScreen`, `SettingsDictationScreen`, `SettingsDictationModelsSection`, `SettingsDictationSupportCards`, `SettingsDictationAdvancedSection`, `SettingsDictationDiagnostics`, `OnboardingWizardScreen`, etc.) |
| `stt/` | Multi-Tier-Spracherkennung, Audio-Vorverarbeitung, Guardrails, Rate-Limit-Tracking und Failover-Routing |
| `ui/` | Tastatur-UI, Pillen-Tastenfeld, Overlays, Toolbar, Panels und Themes (`TapwingKeyboardRoot`, `KeyboardRootCallbacks`, `KeyboardModels`, `KeyboardGrid`, `KeyCap`, `KeyboardGridMetrics`, `DynamicHitboxBias`, `KeyboardOverlays`, `SuggestionStrip`, `SuggestionStripVoice`, `BoardTouchCoordinator`, `TapwingTheme`) |
| `undo/` | Feldwechsel-sicheres Rückgängig-System (`UndoManager`) |
| `util/` | Gemeinsame Core-Hilfsfunktionen (`CoroutineUtils` mit `runCatchingCancellable`) |
| `voice/` | Diktat-Aufnahme (`WavAudioRecorder`), `DictationContextPolicy`, `SystemSpeechSessionRunner`, `VoiceCaptureTranscriber`, lokales & optionales Cloud-Diktat (`CloudDictation`, `GeminiLiveDictation`, `TapwingVoiceController`, `NaturalVoiceCleaner`) |

---

## Where to Change What (Schnellnavigation für Coding-Agenten)

| Aufgabe / Bereich | Primäre Datei(en) | Zugehörige Tests |
|---|---|---|
| Tasten-Layouts, Sprachen, `?123` / `=\<` / Numpad | `ui/keyboard/KeyboardModels.kt`, `data/KeyboardLocales.kt` | `KeyboardLayoutsTest.kt`, `KeyboardLocalesTest.kt` |
| Tastenhöhe, Abstände, Shift-Icon, Corner-Radius, Split-Logik | `ui/keyboard/KeyboardGridMetrics.kt`, `ui/keyboard/KeyCap.kt`, `ui/keyboard/KeyboardGrid.kt` | `KeyboardGridMetricsTest.kt`, `SplitKeyboardTest.kt`, `ExpressiveUiAndFeaturesTest.kt` |
| Touch-Hitboxen, Rollover, Shift-Tap/Caps-Lock, Glide-Trail, Popups | `ui/keyboard/BoardTouchCoordinator.kt`, `ui/keyboard/KeyboardOverlays.kt`, `ui/keyboard/KeyCap.kt` | `BoardTouchCoordinatorTest.kt`, `PopupAndAlternatesTest.kt`, `SpacebarTrackpadTest.kt` |
| Vorschlagsleiste, QuickBar, Sprach-Toolbar | `ui/keyboard/SuggestionStrip.kt`, `ui/keyboard/SuggestionStripVoice.kt`, `data/QuickBarAction.kt` | `BatteryEfficiencyTest.kt`, `QuickBarActionTest.kt` |
| Texteingabe, Auto-Caps, Auto-Correct, Swipe-Commit, Undo | `ime/TextInputCoordinator.kt`, `undo/UndoManager.kt` | `ime/TextInputCoordinatorTest.kt`, `SuggestionEngineTest.kt`, `SwipeGestureDecoderTest.kt` |
| Wörterbuch, Vorschläge, Grammatik-Hints | `dictionary/SuggestionEngine.kt`, `dictionary/AdaptiveDictionaryStore.kt` | `AdaptiveDictionaryTest.kt`, `SuggestionEngineTest.kt`, `prediction/` |
| Diktat-Pipeline, STT-Tiers, Bereinigung, Voice-Befehle | `voice/TapwingVoiceController.kt`, `voice/SystemSpeechSessionRunner.kt`, `voice/VoiceCaptureTranscriber.kt`, `ime/VoiceSessionCoordinator.kt`, `voice/NaturalVoiceCleaner.kt`, `stt/` | `voice/VoicePipelinePolicyTest.kt`, `voice/VoiceBackendConsolidationTest.kt`, `stt/SttCoreTest.kt`, `DictationErrorAndFidelityTest.kt` |
| Cloud-AI, Einwilligung (Consent), Modelle, Integrität | `ai/CloudProviderPolicy.kt`, `ai/CloudAiClient.kt`, `ai/LocalModelCatalog.kt`, `ai/LocalModelManager.kt` | `CloudConsentEnforcementTest.kt`, `LocalModelCatalogAndArchiveTest.kt`, `ModelIntegrityAndArchiveSecurityTest.kt` |
| Zwischenablage, Inline-Autofill, Datenschutz-Schutz | `clipboard/ClipboardStore.kt`, `ime/SensitiveEditorGuard.kt`, `ime/InlineAutofillCoordinator.kt` | `ClipboardStoreTest.kt`, `SensitiveEditorGuardTest.kt`, `PrivacyHardeningTest.kt`, `InlineAutofillUpgradeTest.kt` |
| Einstellungen, Onboarding & JSON-Backup | `settings/SettingsScreens.kt`, `settings/SettingsPrivacyScreen.kt`, `data/TapwingPreferences.kt`, `data/SettingsBackupCodec.kt` | `settings/`, `ProfileAndLanSyncTest.kt`, `StorageMigrationAndDirectBootTest.kt` |
| Themes, Farben, Motion-Tokens | `ui/theme/TapwingTheme.kt` | `StabilityPerformanceAndA11yTest.kt` |

---

## Tests & Verification

- **JVM Unit Tests:** `app/src/test/java/com/tapwing/keyboard/`. Den gezielten Einstieg und die Toolchain beschreibt [AGENTS.md](../AGENTS.md#setup-and-first-check).
- **Instrumentation Tests:** `app/src/androidTest/`.
- **Vor dem Merge von Android-Änderungen:** Mit eingerichtetem JDK 21 und Android-SDK aus dem Repo-Root ausführen:
  ```bash
  ./scripts/check-docs-version.sh
  ./scripts/check-spdx-headers.sh
  ./gradlew :app:assemblePlayDebug :app:assembleFossDebug :app:testPlayDebugUnitTest :app:testFossDebugUnitTest \
    :app:lintPlayDebug :app:lintFossDebug :app:lintPlayRelease :app:lintFossRelease \
    :app:assemblePlayDebugAndroidTest :app:koverXmlReport :app:koverVerify --no-daemon
  ./gradlew :app:bundlePlayRelease --no-daemon
  ```
- **Release-Bundle ohne produktive Signing-Zugangsdaten bauen.** Die CI prüft jede 64-Bit-`.so` im `app/build/outputs/bundle/playRelease/app-play-release.aab`: `PT_LOAD`-Alignment mindestens 16 KiB. Siehe [CI](../.github/workflows/ci.yml) und [Play-Release](../.github/workflows/play-store-release.yml).
- **R8-Smoke-Test bei Änderungen an Abhängigkeiten, ProGuard oder Manifest-Komponenten:** Das minimierte Release-APK (`./gradlew :app:assemblePlayRelease`) auf Emulator oder Gerät prüfen. `SettingsActivity` und `TapwingInputMethodService` müssen ohne `FATAL EXCEPTION` in `logcat` starten; ein Debug-Start genügt nicht.
