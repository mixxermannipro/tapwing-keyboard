<div align="center">

<img src="docs/screenshots/tapwing-header.jpg" width="900" alt="Tapwing Keyboard mit Tastatur und Wortvorschlägen" />

# Tapwing Keyboard

**Private Offline-Android-Tastatur mit 15 Layouts (inkl. RTL/Arabisch, Kyrillisch & Griechisch), lokalem Offline-Diktat, freier Sprachbearbeitung, Inline-Autofill/Passkeys, Foto-Texterkennung aus gewähltem Bild — und null Tracking.**

*Privacy-first Android keyboard — free and open-source software (GPL-3.0-or-later) with on-device offline voice dictation, Material 3 UI, and zero ads or telemetry ([English README](docs/README.en.md)).*

![Version 2.11.1](https://img.shields.io/badge/Version-2.11.1-6750A4?style=flat-square)
![Android 10+](https://img.shields.io/badge/Android-10%2B-307D5D?style=flat-square&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7451BD?style=flat-square&logo=kotlin&logoColor=white)
![Lizenz Open Source (GPL-3.0-or-later)](https://img.shields.io/badge/Lizenz-Open%20Source%20(GPL--3.0--or--later)-307D5D?style=flat-square)
[![Website](https://img.shields.io/badge/Website-live-307D5D?style=flat-square&logo=cloudflare&logoColor=white)](https://tapwing.pages.dev)
[![GitHub Release](https://img.shields.io/github/v/release/mixxermannipro/tapwing-keyboard?style=flat-square&logo=github)](https://github.com/mixxermannipro/tapwing-keyboard/releases)
[![Google Play – geschlossener Test](https://img.shields.io/badge/Google%20Play-Geschlossener%20Test-307D5D?style=flat-square&logo=googleplay&logoColor=white)](https://play.google.com/apps/testing/com.tapwing.keyboard)

[Website](https://tapwing.pages.dev) · [Google Play · Geschlossener Test](https://play.google.com/apps/testing/com.tapwing.keyboard) · [GitHub Releases](https://github.com/mixxermannipro/tapwing-keyboard/releases) · [Gboard Alternative](https://tapwing.pages.dev/gboard-alternative) · [Offline-Diktat](https://tapwing.pages.dev/offline-diktat) · [Screenshots](#screenshots) · [Diktat vs. Rambler](docs/dictation-vs-rambler.md) · [English](docs/README.en.md)

<!-- TODO(maintainer): 15-Sekunden-Airplane-Mode-Diktat-Demo als GIF/Video hier einbetten. -->
<p align="center"><a href="https://tapwing.pages.dev/">▶ Interaktive Demo (Tippen &amp; Diktat) auf der Website ansehen</a></p>

</div>

---

> Tapwing `2.11.1` (`versionCode = 31`) unterstützt Android 10 bis Android 17 (`arm64-v8a`) inklusive verifiziertem 16-KB-ELF-Alignment für Google Play.

<!-- auto:latest-changes:start -->
### Letzte Änderungen

**2.11.1** · 2026-12-21 · [Vollständiges Changelog](CHANGELOG.md)

- Stabiler Wechsel auf die Symbol-Tastatur (`?123`)
- Lizenz-Konsistenz, REUSE & DCO (`chore/license-consistency`)
- Website zeigt alle sechs aktuellen Screenshots
<!-- auto:latest-changes:end -->

## Screenshots

| Tippen (QWERTZ · Dunkel) | Diktat & Offline-Modelle | Passwörter, Passkeys & Autofill |
| :---: | :---: | :---: |
| <img src="docs/screenshots/tippen.jpg" width="230" alt="Aktuelle dunkle QWERTZ-Tastatur mit Wortvorschlägen und DE/EN-Leertaste" /> | <img src="docs/screenshots/diktat.jpg" width="230" alt="Sprechen statt Tippen mit lokalen Sherpa-ONNX-Modellen und Diktat-Bereinigung" /> | <img src="docs/screenshots/werkzeuge.jpg" width="230" alt="Moderne Material-3-Karte für Passwörter, Passkeys und Inline-Autofill" /> |
| **Aussehen & Farben** | **Kopierte Texte & OCR** | **Schreibhilfe & Korrektur** |
| <img src="docs/screenshots/themen.jpg" width="230" alt="Design-Einstellungen mit Schiefer, Material You, AMOLED und Glas-Modus" /> | <img src="docs/screenshots/zwischenablage.jpg" width="230" alt="Einstellungen für Verlauf, automatisches Löschen und Einzelbild-OCR" /> | <img src="docs/screenshots/schreibhilfe.jpg" width="230" alt="Einstellungen für Autokorrektur, Rückgängig, Rechner und Alltagskürzel" /> |

---

## Funktionen

| Bereich | Beschreibung |
| :--- | :--- |
| **Globales Tippen – 15 Layouts** | Deutsch (`QWERTZ`, `QWERTZ CH` mit Umlautreihe), Englisch (`QWERTY`, `QWERTY UK`), Französisch (`AZERTY`), Spanisch/Italienisch/Portugiesisch/Niederländisch/Polnisch (`QWERTY`), Türkisch (`Türkçe Q`), Russisch & Ukrainisch (`ЙЦУКЕН`), Arabisch (RTL) und Griechisch. Dazu Wisch-Tippen (Glide), dynamische Hitboxen, Rollover/Chording (z. B. Shift-Chord), layout-gewichtete Autokorrektur mit 1-Tap Proactive Undo, optionales **Bairisch-Vokabular** und sicheres lokales Wortlernen. |
| **Emoji, Sticker & Löschen** | Unicode-16-Katalog (über 1.700 Emojis) mit DE/EN-Suche, Sticker-Katalog, konfigurierbaren Hauttönen, Swipe-Backspace mit Live-Auswahl einzelner Wörter/Grapheme und 1-Tap-Undo. |
| **Autofill, Passkeys & Smart-Fill** | Inline-Autofill für Login-/Adressfelder (u. a. Bitwarden, Proton Pass, 1Password, KeePassDX), Passkey-Vorschläge und Smart-Fill (z. B. Datum, Uhrzeit, Adresse) – komplett ohne Cloud-Zwang, mit striktem Ausschluss in Passwort-/OTP-/Inkognito-Feldern. |
| **Absichtsbasiertes Diktat (3 Modi)** | Wahl zwischen **Wortwörtlich**, **Intelligent bereinigt** (Füllwörter, Stottern, Selbstkorrekturen, Satzzeichen, `•`-Listen, DE+EN Code-Switching) und **Prägnant & kompakt**. Regionaler **Dialekt-Modus** (Standard, Bairisch, Österreichisch, Schweizerdeutsch, Schwäbisch, Fränkisch). |
| **Freie Sprachbearbeitung (Offline & Cloud)** | Natürliche Sprachbefehle wie *„ändere X zu Y“*, *„mach das professioneller“*, *„füge ein passendes Emoji hinzu“* sowie **Diktat + Bearbeitung in einer Äußerung** über deterministische JSON-Pläne (`VoiceEditPlan`), gezielt auf den letzten diktierten Block mit atomarem 1-Tap-Undo. |
| **5-Stufen-Engine-Auswahl (`VoiceEngineTierSelector`)** | Passt sich automatisch an RAM, Akku-Sparmodus, Temperatur, Netz & Privatsphäre an: **Lokal Basis** (Sherpa-ONNX / Whisper), **Lokal Plus** (lokales LLM), **Lokales Audio-LLM** (**Gemma 4 E2B / E4B** via **LiteRT-LM**), **Gemini Nano / AICore** (**ML Kit GenAI Prompt API**) sowie optional **Cloud Free-Tier / BYO-Key** (**Gemini 3.5 Transcribe / Live**, **Groq Whisper Large v3 Turbo**, **OpenAI**). |
| **Schreibhilfe, Übersetzung & OCR** | Lokales Korrekturlesen, Umformulieren, Zusammenfassen und Inline-Übersetzen über eingebaute Regeln, lokale GGUF-Modelle (`Llamatik` mit automatischem Idle-Unload) oder Cloud-APIs nach expliziter Einwilligung. Texterkennung (OCR) aus einem einzeln gewählten Bild über den System Photo Picker (`ML Kit`, lokal) **ohne Kamera- oder Speicherberechtigungen**. Zusätzlich stellt sich Tapwing als systemweiter Android-Sprachdienst (`RecognitionService`) bereit. |
| **Wörterbuch, Zwischenablage & Design** | SHA-256-verifizierte `FrequencyWords`-Wörterbücher, Gboard-kompatibler Import/Export, Textkürzel (`/datum`, `/zeit`), OTP-Schutz für die Zwischenablage, **Material 3 Expressive** Oberfläche mit weichen Feder-Animationen, Predictive Back, Live-Höhenregler (`75%–135%`) und WCAG-AAA-Kontrast. |

### Tapwing Keyboard im Vergleich

| Feature | Tapwing Keyboard | Gboard | FUTO Keyboard | HeliBoard |
| :--- | :---: | :---: | :---: | :---: |
| Komplett offline nutzbar (Tippen + Diktat) | ✅ | ❌ (Cloud) | ✅ | ⚠️ (Diktat extern) |
| Open Source | ✅ GPL-3.0-or-later | ❌ | ⚠️ Source-available | ✅ |
| Tracking / Werbung | keine | ⚠️ Google-Dienste | keine | keine |
| Offline-Sprachdiktat | ✅ lokal & optional Cloud | ❌ | ✅ lokal | ❌ (externer Dienst nötig) |
| Inline-Autofill & Passkeys | ✅ | ⚠️ (Google-Konto) | ❌ | ⚠️ Basis |
| Emoji + Sticker | ✅ | ✅ | ✅ | ✅ |

_Stand: Dezember 2026, bewusst vereinfacht — Hersteller können Funktionen ändern._

### Highlights in `2.11.x`
- **R8-Release-Stabilität:** Behobene Startup-Crashes in R8-Release-Builds durch explizite ProGuard-Keep-Regeln ([Details in der Architektur-Doku](docs/ARCHITECTURE.md)).
- **Absichtsbasiertes Diktat im Benchmark ([Vergleich vs. Google Rambler](docs/dictation-vs-rambler.md)):** Im deterministischen Benchmark (`scripts/dictation-eval/`) stiegen Entitäten-Erhalt auf **`100 %`** (`98,75 %` vorher), Selbstkorrektur-Auflösung (DE/EN) auf **`100 %`** (`31,25 %` vorher), freie Offline-Sprachbearbeitung auf **`100 %`** (`36,67 %` vorher) und Prompt-Injection-Blockrate auf **`100 %`** (`66,67 %` vorher) bei **`0,41 ms`** p50-Latenz der lokalen Regeln. *(Hinweis: Echte akustische Cloud-WER-Werte sind ohne hinterlegten Nutzer-API-Key in Headless-CI als `SKIPPED_NO_API_KEY_OR_WAV_MANIFEST` markiert.)*
- **On-Device Audio-LLM & GenAI Prompt:** Commit-gepinnte **Gemma 4 E2B / E4B** (`.litertlm`, Apache-2.0) mit exakter Bytegröße & SHA-256-Prüfung, **ML Kit GenAI Prompt API** und **Gemini 3.5 Transcribe** (`/v1beta/interactions` mit `custom_vocabulary` & automatischem `:generateContent`-Fallback) sowie `customVocabulary` für **Gemini Live**.
- **Datenschutz & Sicherheit:** CE-/DE-Speichertrennung (`PersonalProfileStorage` & `SecureKeyStorage` zusätzlich mit Android Keystore AES-256-GCM geschützt (StrongBox-first, TEE-Fallback)), opt-in `voiceCloudSendContext` standardmäßig **Aus**, und strenger Schutz in Passwort-, OTP-, Kreditkarten- und Inkognito-Feldern.

---

## Erste Schritte

1. Tapwing über den [geschlossenen Google-Play-Test](https://play.google.com/apps/testing/com.tapwing.keyboard), die [GitHub Releases](https://github.com/mixxermannipro/tapwing-keyboard/releases) (signierte `.apk`, auch per **Obtainium** aus den GitHub Releases abonnierbar), einen [eigenen Build](#lokal-bauen) installieren. F-Droid/IzzyOnDroid folgen, sobald Tapwing in diesen Archiven gelistet ist.
2. In Android unter *System → Bildschirmtastatur* **Tapwing** aktivieren und als aktive Tastatur wählen.
3. Für schnelles Offline-Diktat unter **Diktat** ein empfohlenes Sherpa-ONNX-, Whisper- oder Gemma-4-Audio-LLM-Modell laden (oder optional einen eigenen API-Key im **API-Tresor** speichern und je Anbieter freigeben).

## Verarbeitung und Datenschutz

Alle Kernfunktionen verarbeiten Eingaben **100 % lokal auf dem Gerät**. Es gibt weder Werbung noch Analyse-Tracker. Cloud-Funktionen übertragen Daten erst nach ausdrücklicher Opt-in-Einwilligung je Anbieter; Editor-Kontext vor dem Cursor (`voiceCloudSendContext`) bleibt standardmäßig deaktiviert. Details stehen in [PRIVACY_POLICY.md](PRIVACY_POLICY.md) und [docs/play-store/DATA_SAFETY_AND_REVIEW.md](docs/play-store/DATA_SAFETY_AND_REVIEW.md).

## Lokal bauen

Voraussetzungen: **JDK 21**, **Android SDK 37**, **Build-Tools 37.0.0** (Release-ABI: `arm64-v8a` mit verifiziertem 16-KB-ELF-Alignment).

```bash
./scripts/check-docs-version.sh
./scripts/check-spdx-headers.sh
JAVA_HOME="$JDK21_HOME" ./gradlew :app:assemblePlayDebug :app:assembleFossDebug :app:testPlayDebugUnitTest :app:testFossDebugUnitTest :app:lintPlayDebug :app:lintFossDebug :app:lintPlayRelease :app:lintFossRelease :app:koverVerify
```

Release-APK & signiertes Play-Store-AAB bauen:

```bash
./scripts/build-release.sh
```

### Release-APK prüfen

Jede signierte Release-APK liegt mit `SHA256SUMS.txt` und einer SLSA-Herkunfts-Attestierung (Sigstore) vor. Integrität und Herkunft lokal prüfen:

```bash
sha256sum -c SHA256SUMS.txt
gh attestation verify Tapwing-v<version>-release.apk --owner mixxermannipro
```

Alternativ beides in einem Schritt: `./scripts/verify-reproducible-build.sh --sums SHA256SUMS.txt --attest Tapwing-v<version>-release.apk` (Details in [SECURITY.md](SECURITY.md)).

Weitere Details: [docs/seo-and-visibility.md](docs/seo-and-visibility.md), [docs/dictation-vs-rambler.md](docs/dictation-vs-rambler.md), [docs/dictation-benchmark.md](docs/dictation-benchmark.md), [docs/provenance.md](docs/provenance.md), [docs/licensing.md](docs/licensing.md) und [PLAY_STORE_GUIDE.md](PLAY_STORE_GUIDE.md).

> Versions-Badge, Release-Link und der Block „Nächste Änderungen“ werden automatisch aus `version.properties`, `PRIVACY_POLICY.md` und `CHANGELOG.md` erzeugt. Nach Änderungen genügt `./scripts/sync-docs-version.sh`; CI und GitHub Actions prüfen bzw. aktualisieren den Stand.

## Lizenz & Mitwirken

Fehler und Vorschläge können über [GitHub Issues](https://github.com/mixxermannipro/tapwing-keyboard/issues) gemeldet werden; Hinweise für Beiträge stehen in [CONTRIBUTING.md](CONTRIBUTING.md) (DCO `Signed-off-by`).
Tapwing ist **freie Open-Source-Software (GPL-3.0-or-later)** gemäß [LICENSE](LICENSE), mit Zusatzerlaubnis für Google ML Kit / Google Play services in [LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md) (historische Basis bis einschließlich Commit `299dc28b80e791e750cff20ff10694b031d6604e` zusätzlich unter Apache-2.0; Markenregeln in [TRADEMARKS.md](TRADEMARKS.md)).
