<div align="center">

<img src="docs/screenshots/tapwing-header.jpg" width="900" alt="Tapwing Keyboard mit Tastatur und Wortvorschlägen" />

# Tapwing

**Private Offline-Android-Tastatur (`QWERTZ`/`QWERTY`) mit lokalem Offline-Diktat, freier Sprachbearbeitung, Foto-Texterkennung aus gewähltem Bild und null Tracking.**

*Privacy-first open-source Android keyboard (`GPL-3.0`) with on-device offline voice dictation, Material 3 UI, and zero ads or telemetry ([English README](docs/README.en.md)).*

![Version 2.10.0](https://img.shields.io/badge/Version-2.10.0-6750A4?style=flat-square)
![Android 10+](https://img.shields.io/badge/Android-10%2B-307D5D?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7451BD?style=flat-square&logo=kotlin&logoColor=white)
![Lizenz Open Source (GPL-3.0-or-later)](https://img.shields.io/badge/Lizenz-Open%20Source%20(GPL--3.0--or--later)-307D5D?style=flat-square)
[![Website](https://img.shields.io/badge/Website-live-307D5D?style=flat-square&logo=cloudflare&logoColor=white)](https://tapwing-keyboard.mixxermannipropvp.workers.dev)

[Website](https://tapwing-keyboard.mixxermannipropvp.workers.dev) · [Google Play · Geschlossener Test](https://play.google.com/apps/testing/com.tapwing.keyboard) · [Gboard Alternative](https://tapwing-keyboard.mixxermannipropvp.workers.dev/gboard-alternative) · [Offline-Diktat](https://tapwing-keyboard.mixxermannipropvp.workers.dev/offline-diktat) · [Screenshots](#screenshots) · [Diktat vs. Rambler](docs/dictation-vs-rambler.md) · [English](docs/README.en.md)

</div>

---

> Tapwing `2.10.0` (`versionCode = 29`) unterstützt Android 10 bis Android 16+ (`arm64-v8a`) inklusive verifiziertem 16-KB-ELF-Alignment für Google Play.

<!-- auto:latest-changes:start -->
### Letzte Änderungen

**2.10.0** · 2026-12-14 · [Vollständiges Changelog](CHANGELOG.md)

- 30-Sekunden-Start & direkte Größen-/Einhand-Anpassung (#183)
- Intelligentes Tippen, Wischen & Zweisprachigkeit (#179, #180, #181)
- Schnelle zweisprachige Offline-Emoji-Suche (#182)
- Systemweites Diktat, Alltagskürzel & Autofill (#174–#178)
- Verschlankung, Datenschutz & Architektur (#184–#187)
<!-- auto:latest-changes:end -->

## Screenshots

| Tippen (QWERTZ) | Diktat & Offline-Modelle | Werkzeuge & OCR |
| :---: | :---: | :---: |
| <img src="docs/screenshots/tippen.jpg" width="230" alt="Deutsches QWERTZ-Layout mit Wortvorschlägen" /> | <img src="docs/screenshots/diktat.jpg" width="230" alt="Diktat-Einstellungen mit lokalen Sherpa-ONNX-, Whisper- und Gemma-4-Modellen" /> | <img src="docs/screenshots/werkzeuge.jpg" width="230" alt="Werkzeugübersicht mit Schreibhilfe, Scannen und Text-Edit" /> |
| **Themes & Material 3** | **Zwischenablage** | **Schreibhilfe & API-Tresor** |
| <img src="docs/screenshots/themen.jpg" width="230" alt="Design-Einstellungen mit Farbschema und Höhenregler" /> | <img src="docs/screenshots/zwischenablage.jpg" width="230" alt="Tastatur mit Einfügevorschlag aus der Zwischenablage" /> | <img src="docs/screenshots/schreibhilfe.jpg" width="230" alt="Einstellungen für lokale und optionale Cloud-Schreibhilfe" /> |

---

## Funktionen

| Bereich | Beschreibung |
| :--- | :--- |
| **Tippen, Bairisch & Vorschläge** | Deutsch (`QWERTZ`, optional mit Umlautreihe & Schweizer Layout), Englisch (`QWERTY`), `AZERTY` + optionales **Bairisch-Vokabular** (`BavarianVocabulary`), Wisch-Tippen (Glide), layout-gewichtete Autokorrektur mit 1-Tap Proactive Undo und sicheres lokales Wortlernen. |
| **Absichtsbasiertes Diktat (3 Modi)** | Wahl zwischen **Wortwörtlich**, **Intelligent bereinigt** (Füllwörter, Stottern, Selbstkorrekturen, Satzzeichen, `•`-Listen, DE+EN Code-Switching) und **Prägnant & kompakt**. Regionaler **Dialekt-Modus** (Standard, Bairisch, Österreichisch, Schweizerdeutsch, Schwäbisch, Fränkisch). |
| **Freie Sprachbearbeitung (Offline & Cloud)** | Natürliche Sprachbefehle wie *„ändere X zu Y“*, *„mach das professioneller“*, *„füge ein passendes Emoji hinzu“* sowie **Diktat + Bearbeitung in einer Äußerung** über deterministische JSON-Pläne (`VoiceEditPlan`), gezielt auf den letzten diktierten Block mit atomarem 1-Tap-Undo. |
| **5-Stufen-Engine-Auswahl (`VoiceEngineTierSelector`)** | Passt sich automatisch an RAM, Akku-Sparmodus, Temperatur, Netz & Privatsphäre an: **Lokal Basis** (Sherpa-ONNX / Whisper), **Lokal Plus** (lokales LLM), **Lokales Audio-LLM** (**Gemma 4 E2B / E4B** via **LiteRT-LM**), **Gemini Nano / AICore** (**ML Kit GenAI Prompt API**) sowie optional **Cloud Free-Tier / BYO-Key** (**Gemini 3.5 Transcribe / Live**, **Groq Whisper Large v3 Turbo**, **OpenAI**). |
| **Schreibhilfe & OCR** | Lokales Korrekturlesen, Umformulieren, Zusammenfassen und Übersetzen über eingebaute Regeln, lokale GGUF-Modelle (`Llamatik` mit automatischem Idle-Unload) oder Cloud-APIs nach expliziter Einwilligung. Texterkennung (OCR) aus einem einzeln gewählten Bild über den System Photo Picker (`ML Kit`, lokal) **ohne Kamera- oder Speicherberechtigungen**. |
| **Wörterbuch, Zwischenablage & Design** | SHA-256-verifizierte `FrequencyWords`-Wörterbücher, Gboard-kompatibler Import/Export, Textkürzel (`/datum`, `/zeit`), OTP-Schutz für die Zwischenablage, **Material 3 Expressive** Oberfläche mit weichen Feder-Animationen, Predictive Back, Live-Höhenregler (`75%–135%`) und WCAG-AAA-Kontrast. |

### Highlights in `2.10.x`
- **R8-Release-Stabilität:** Behobene Startup-Crashes in R8-Release-Builds durch explizite ProGuard-Keep-Regeln für `ComponentRegistrar` (ML Kit), `RoomDatabase` / `WorkDatabase_Impl` (LiteRT-LM / WorkManager) und `androidx.startup.Initializer`.
- **Absichtsbasiertes Diktat im Benchmark ([Vergleich vs. Google Rambler](docs/dictation-vs-rambler.md)):** Im deterministischen Benchmark (`scripts/dictation-eval/`) stiegen Entitäten-Erhalt auf **`100 %`** (`98,75 %` vorher), Selbstkorrektur-Auflösung (DE/EN) auf **`100 %`** (`31,25 %` vorher), freie Offline-Sprachbearbeitung auf **`100 %`** (`36,67 %` vorher) und Prompt-Injection-Blockrate auf **`100 %`** (`66,67 %` vorher) bei **`0,41 ms`** p50-Latenz der lokalen Regeln. *(Hinweis: Echte akustische Cloud-WER-Werte sind ohne hinterlegten Nutzer-API-Key in Headless-CI als `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST` markiert.)*
- **On-Device Audio-LLM & GenAI Prompt:** Commit-gepinnte **Gemma 4 E2B / E4B** (`.litertlm`, Apache-2.0) mit exakter Bytegröße & SHA-256-Prüfung, **ML Kit GenAI Prompt API** und **Gemini 3.5 Transcribe** (`/v1beta/interactions` mit `custom_vocabulary` & automatischem `:generateContent`-Fallback) sowie `customVocabulary` für **Gemini Live**.
- **Datenschutz & Sicherheit:** CE-/DE-Speichertrennung (`PersonalProfileStorage` & `SecureKeyStorage` zusätzlich mit Android Keystore AES-256-GCM geschützt), opt-in `voiceCloudSendContext` standardmäßig **Aus**, und strenger Schutz in Passwort-, OTP-, Kreditkarten- und Inkognito-Feldern.

---

## Erste Schritte

1. Tapwing über den [geschlossenen Google-Play-Test](https://play.google.com/apps/testing/com.tapwing.keyboard), die [GitHub Releases](https://github.com/mixxermannipro/tapwing-keyboard/releases) (signierte `.apk`) oder einen [eigenen Build](#lokal-bauen) installieren.
2. In Android unter *System → Bildschirmtastatur* **Tapwing** aktivieren und als aktive Tastatur wählen.
3. Für schnelles Offline-Diktat unter **Diktat** ein empfohlenes Sherpa-ONNX-, Whisper- oder Gemma-4-Audio-LLM-Modell laden (oder optional einen eigenen API-Key im **API-Tresor** speichern und je Anbieter freigeben).

## Verarbeitung und Datenschutz

Alle Kernfunktionen verarbeiten Eingaben **100 % lokal auf dem Gerät**. Es gibt weder Werbung noch Analyse-Tracker. Cloud-Funktionen übertragen Daten erst nach ausdrücklicher Opt-in-Einwilligung je Anbieter; Editor-Kontext vor dem Cursor (`voiceCloudSendContext`) bleibt standardmäßig deaktiviert. Details stehen in [PRIVACY_POLICY.md](PRIVACY_POLICY.md) und [docs/play-store/DATA_SAFETY_AND_REVIEW.md](docs/play-store/DATA_SAFETY_AND_REVIEW.md).

## Lokal bauen

Voraussetzungen: **JDK 21**, **Android SDK 37**, **Build-Tools 37.0.0** (Release-ABI: `arm64-v8a` mit verifiziertem 16-KB-ELF-Alignment).

```bash
./scripts/check-docs-version.sh
./scripts/check-spdx-headers.sh
JAVA_HOME="$JDK21_HOME" ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:lintRelease :app:koverVerify
```

Release-APK & signiertes Play-Store-AAB bauen:

```bash
./scripts/build-release.sh
```

Weitere Details: [docs/seo-and-visibility.md](docs/seo-and-visibility.md), [docs/dictation-vs-rambler.md](docs/dictation-vs-rambler.md), [docs/dictation-benchmark.md](docs/dictation-benchmark.md), [docs/provenance.md](docs/provenance.md), [docs/licensing.md](docs/licensing.md) und [PLAY_STORE_GUIDE.md](PLAY_STORE_GUIDE.md).

> Versions-Badge, Release-Link und der Block „Nächste Änderungen“ werden automatisch aus `version.properties`, `PRIVACY_POLICY.md` und `CHANGELOG.md` erzeugt. Nach Änderungen genügt `./scripts/sync-docs-version.sh`; CI und GitHub Actions prüfen bzw. aktualisieren den Stand.

## Lizenz & Mitwirken

Fehler und Vorschläge können über [GitHub Issues](https://github.com/mixxermannipro/tapwing-keyboard/issues) gemeldet werden; Hinweise für Beiträge stehen in [CONTRIBUTING.md](CONTRIBUTING.md) (DCO `Signed-off-by`).
Tapwing ist **Open Source (`GPL-3.0-or-later`)** gemäß [LICENSE](LICENSE), mit Zusatzerlaubnis für Google ML Kit / Google Play services in [LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md) (historische Basis bis einschließlich Commit `299dc28b80e791e750cff20ff10694b031d6604e` zusätzlich unter Apache-2.0; Markenregeln in [TRADEMARKS.md](TRADEMARKS.md)).
