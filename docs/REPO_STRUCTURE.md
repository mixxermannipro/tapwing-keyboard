# Repository Structure / Aufbau des Repositories

Kurze Orientierungshilfe für Mitwirkende und Agenten im Tapwing-Repository (`com.tapwing.keyboard`).

---

## Top-Level Layout

| Pfad | Zweck / Purpose |
|---|---|
| `app/` | Android-App-Modul (Kotlin, Jetpack Compose, JNI/native Libs) |
| `docs/` | Architektur-, Lizenz-, Provenienz-, Benchmark- und Play-Store-Dokumentation |
| `docs/play-store/` | Store-Texte (`DE`/`EN`), Data-Safety-Deklaration und Release-Setup (`RELEASE_SETUP.md`) |
| `scripts/` | Build-, Lizenzheader-, Doku-Sync-, Benchmark- und Evaluations-Skripte |
| `site/` | Statische Cloudflare-Workers-Website (`site/public/`) inklusive Online-Datenschutzerklärung |
| `.github/workflows/` | CI, CodeQL, Dependabot, Site-Deploy, Doku-Sync und Play-Store-Release |
| `PRIVACY_POLICY.md` | Kanonische Datenschutzerklärung (DE + EN), synchronisiert mit `site/public/privacy.html` |
| `PLAY_STORE_GUIDE.md` | Lokaler Release-Ablauf und Play-Console-Checkliste |
| `AGENTS.md` | Verbindliche Toolchain-, Lizenz-, Git-, Privacy- und Akku-Regeln |
| `version.properties` | Aktuelle `versionName` und `versionCode` |

---

## Android Source Packages (`app/src/main/java/com/tapwing/keyboard/`)

| Paket | Aufgabenbereich |
|---|---|
| `ai/` | Lokale & optionale Cloud-KI-Clients (`LocalInferenceEngine`, `LocalLlmEngine`, `LocalAudioLlmEngine`, `SherpaOnnxEngine`, `CloudAiClient`, `WritingToolsEngine`, `LocalModelCatalog`, `DownloadIntegrityVerifier`) |
| `clipboard/` | Zwischenablage-Verlauf mit Klassifikation, OTP-Maskierung und Keystore-Verschlüsselung (`ClipboardStore`, `ClipboardClassifier`, `ScreenshotMonitor`) |
| `data/` | Preferences (`TapwingPreferences`), verschlüsselte Ablagen (`EncryptedFileStore`, `PersonalProfileStorage`, `SecureKeyStorage`, `TypingStatsStore`, `CloudTransparencyLog`), Auto-Backup-Agent (`TapwingBackupAgent`), Löschhelfer (`LocalDataWiper`), JSON-Backup (`SettingsBackupCodec`) und Suchanbieter (`QuickSearch`) |
| `dictionary/` | Adaptives Wörterbuch (`AdaptiveDictionaryStore`), Vorschläge (`SuggestionEngine`), Swipe-Decoder (`SwipeGestureDecoder`), Sprachvokabulare (`LanguageVocabularies`) und Offline-Sprachpakete |
| `emoji/` | Offline-Emoji- und Kaomoji-Kataloge |
| `ime/` | Input-Method-Service (`TapwingInputMethodService`), View-Host (`KeyboardViewHost`), Sitzungs-, Diktat-, Schreibhilfe- und Datenschutz-Koordinatoren |
| `ocr/` | Kamera- und Einzelbild-OCR auf dem Gerät (`ScanTextActivity`, ML Kit / PickVisualMedia) |
| `settings/` | Jetpack-Compose-Einstellungsscreens (`SettingsActivity`, `SettingsScreens`, `SettingsPrivacyScreen`, `SettingsApiKeysScreen`, `SettingsDictationScreen`, etc.) |
| `stt/` | Multi-Tier-Spracherkennung, Audio-Vorverarbeitung, Guardrails und Failover-Routing |
| `ui/` | Tastatur-UI, Pillen-Tastenfeld, Toolbar, Panels und Themes (`KeyboardGrid`, `SuggestionStrip`, `TapwingKeyboardRoot`, `QuickSearchPanel`, `TapwingTheme`) |
| `undo/` | Feldwechsel-sicheres Rückgängig-System (`UndoManager`) |
| `voice/` | Diktat-Aufnahme, `DictationContextPolicy`, lokales & optionales Cloud-Diktat |

---

## Tests & Verification

- **JVM Unit Tests:** `app/src/test/java/com/tapwing/keyboard/`
- **Instrumentation Tests:** `app/src/androidTest/`
- **Standard Checks:**
  ```bash
  ./scripts/check-docs-version.sh
  ./scripts/check-spdx-headers.sh
  JAVA_HOME=/home/manuelblasaditsch/.local/share/jdks/temurin-21 ./gradlew \
    :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:lintRelease \
    :app:assembleDebugAndroidTest :app:koverXmlReport :app:koverVerify :app:bundleRelease --no-daemon
  ```
