# Changelog

All notable changes to Tapwing are documented in this file.

## [Unreleased]

## [2.11.2] — `versionCode = 32` (2026-12-26)

## [2.11.1] — `versionCode = 31` (2026-12-21)

### Stabiler Wechsel auf die Symbol-Tastatur (`?123`)
- **`?123`-Umschaltung bei aktiver Zahlenreihe behoben**: Beim Tippen auf `?123` wechselt Tapwing jetzt wieder zuverlässig zwischen der 5-zeiligen Buchstaben-Ansicht (mit Zahlenreihe) und der 4-zeiligen Symbol-Ansicht. Zeilen- und Tasten-Identitäten in `KeyboardGrid` werden nun von unten gezählt, damit die gedrückte Taste beim Layout-Wechsel nicht vorzeitig verworfen wird.

### Lizenz-Konsistenz, REUSE & DCO (`chore/license-consistency`)
- **Kanonischer Lizenzwortlaut überall**: Alle öffentlichen Stellen (README DE/EN, Website DE/EN inkl. Meta-Tags, Store-Texte, App-Lizenzbildschirm in allen 9 Sprachen, Leitfäden) nennen jetzt einheitlich „Freie Open-Source-Software (GPL-3.0-or-later)“ bzw. „Free and open-source software (GPL-3.0-or-later)“ statt des verkürzten `(GPL-3.0)`; fehlende Lizenzzeilen auf den Seiten Kontakt/Datenschutz/Impressum und in den Store-Beschreibungen ergänzt (inkl. Quellcode-Link und Markenhinweis), markenrechtliche Formulierungen neutralisiert.
- **Section-7-Status dokumentiert**: `docs/licensing.md` vermerkt geprüft, dass die Ausnahme für Google ML Kit / Play services aktuell benötigt wird (`releaseRuntimeClasspath`); Gemma-3- (Terms of Use) vs. Gemma-4-Lizenz (Apache-2.0 upstream) im Katalog eindeutig getrennt.
- **REUSE-Lint in CI**: `reuse lint` grün, als eigener CI-Job; ungültige SPDX-Prosa-Ausdrücke in Doku/Skripten per REUSE-Ignore bereinigt, SPDX-Header-Skript prüft jetzt exakt `GPL-3.0-or-later`.
- **Konsistenztest**: Neuer Unit-Test `LicenseConsistencyTest` prüft REUSE.toml, SPDX-Header, LICENSE-Kopf, App-Strings aller Sprachen, Website, Manifest-Berechtigungen gegen `DATA_SAFETY_AND_REVIEW.md` sowie die Abdeckung aller direkten Laufzeit-Abhängigkeiten, Modelle und Wörterbücher im Lizenzkatalog.
- **DCO gehärtet**: Pull-Request-Template mit DCO-Checkbox und CI-Check, der PR-Commits ohne `Signed-off-by` markiert (Bots und Repo-Inhaber ausgenommen); GitHub-Repo-Beschreibung auf den kanonischen Wortlaut aktualisiert (`license.spdx_id = GPL-3.0`).

### Website zeigt alle sechs aktuellen Screenshots
- **Passwörter & Ausfüllen und Aussehen & Farben ergänzt**: Die Produkt-Tour auf `tapwing.pages.dev` (DE/EN) zeigt jetzt alle sechs aktuellen App-Screenshots wie in der `README.md` — inklusive Tour-Beschriftungen, Bildliste für Suchmaschinen und der Seite zur Gboard-Alternative.

## [2.11.0] — `versionCode = 30` (2026-12-21)

### Zuverlässiges Tippen, DE/EN-Vorhersage & lokales Lernen (#212)
- **Weniger falsche Autokorrekturen in DE & EN**: Versionierte Auswertungskorpora (`de_eval_v1.json`, `en_eval_v1.json`, je 20 Tuning-Fälle); erzwungene Fehlkorrekturen sanken von `15/59` auf `0/59` (DE) bzw. `10/58` auf `0/58` (EN), Satzanfang-Fehler von `8/10` auf `0/10` und Sprachzuordnungsfehler von `3/3` auf `0/3`.
- **Zweisprachige Phrasen, Marken & Kontraktionen**: Exakte 2-Wort-Phrasen (`I am → ready`) erhalten im Ranking Vorrang, deutsches „im“ bleibt geschützt, englische Kontraktionen funktionieren im EN-Kontext, und Markenschreibweisen (`iPhone`, `GitHub`) werden ohne Shift-Rutscher (`hAllo`) gelernt.
- **Alltagsfixes für alle 15 Tastatur- & 9 App-Sprachen**: Autokorrektur mit muttersprachlichen Sonderzeichen (u. a. TR/PL/FR/PT), eindeutige Akzent-Wiederherstellung, 1- & 2-Wort-Folgevorhersagen und Tippfehler-/Emoji-Listen für alle 15 Eingabesprachen (`de`, `de_CH`, `en`, `en_GB`, `fr`, `es`, `it`, `pt`, `nl`, `pl`, `tr`, `ru`, `uk`, `ar`, `el`), Abkürzungen & arabisches `؟` beim Satzanfang, sprachbezogener Shift-Rutscher-Schutz, mehrsprachige OTP-/Passwort-Erkennung, lokalisierte Rückgängig-Labels (`UndoLabels`) sowie die moderne Autofill-Oberfläche in allen 9 UI-Sprachen (`values`, `de`, `es`, `fr`, `it`, `nl`, `pl`, `pt`, `tr`).
- **Sicheres Löschen & Cursor-Steuerung**: Graphem-sicheres Löschen (Emoji-ZWJ, Flaggen, kombinierende Akzente), Rückwärts-Auswahl-Normalisierung, geschütztes Rückgängig nach `onSelectionChanged`, kein blindes `KEYCODE_DEL` am Textanfang und sauberes Touch-Hitbox-Aufräumen in `KeyCap`.

### Modernes Inline-Autofill & Passkey-Erlebnis (#212)
- **Neue Material-3-Expressive-Setup-Karte**: *Passwörter & Ausfüllen* zeigt jetzt eine verständliche Status-Karte mit Schutz-Hinweis (*„Lokal · keine Daten in Tapwing gespeichert“*), direkten Aktionsknöpfen (*Passwort-Manager wählen* / *System-Autofill*) und einklappbarer Diagnose- & Browser-Hilfe (Brave, Chrome, Passkeys).
- **Zuverlässigere & modernere Inline-Chips**: Überarbeitete Pill-Optik im Dunkel- und Hellmodus, Schutz laufender Inline-Anfragen über `onStartInputView`/Kaltstart-Sequenzen hinweg (u. a. Android 17) sowie Erhalt der inflatierten `InlineContentView`-Maße, damit scrollbare Chips nicht mehr auf `0px` kollabieren.

### Zwischenablage, Datenschutz & Diktat-Zuverlässigkeit (#212, #213, #216)
- **Zwischenablage & Secret-/OTP-Schutz**: Schreib-Generation verhindert das Wiederauftauchen gelöschter Einträge bei asynchronem Speichern, Eingefügtes wird nicht mehr fälschlich gelernt, Secret-Erkennung erweitert (`gsk_`, `gho_`/`ghs_`/`github_pat_`, `glpat-`, `AKIA`, `xox[bpa]-`, `hf_`, PEM, Bearer) und OTP-Filter präzisiert (ohne Fehlalarme bei `2026`/`10115`).
- **Diktat ohne Stille-Halluzinationen (#213)**: Stille- & Stopp-Klick-Unterdrückung (keine Phantom-Wörter am Ende), Noise-Gate & robustes WAV-Header-Parsing.
- **Lange Aufnahmen & längere Denkpausen (#213)**: Bis zu 10 Minuten Aufnahmedauer, 2,4 s Pausen-Toleranz, 28 s Einzelpass-Fenster, nahtloses Zusammenfügen ohne falsche Satzbrüche sowie saubere Aufzählungen ohne hängendes „und“/„and“.
- **Universeller Minimalpaar- & Eigennamen-Schutz (#213)**: Universeller Schutz für alle kurzen/mittleren Wörter (DE/EN + Beugungsstämme, keine blinden Überschreibungen bei Eigennamen), `▁`-Hotword-Tokenisierung für Umlaute, priorisierte Profil-/Wörterbuch-Hotwords und englische Kompakt-Uhrzeiten (`before 430` → `before 4:30`).
- **Gehärteter Bereinigungs-Prompt & Empfehlung vom Tapwing-Macher (#213)**: No-Degradation-Regel für lokale & Cloud-LLMs sowie neue Empfehlungskarte im Diktat-Einstellungsmenü und im Sprach-Onboarding in 9 Sprachen (`Parakeet Ultra 0.6B` als Mehrsprach-Empfehlung ab 6 GB RAM).
- **10 weitere Sprachen beim Diktat (#216)**: Pausen- und Fortsetzungs-Fixes auf `fr`, `es`, `it`, `pt`, `nl`, `pl`, `tr`, `ru`, `uk` und `el` ausgeweitet (inkl. Unicode-Wortgrenzen; `de`/`en` unverändert).

### Neue Screenshots, Banner & Website-Aktualisierung
- **Frische App-Screenshots & dunkle Banner**: Alle Screenshots in `README.md` und auf `tapwing.pages.dev` sowie Header-, Social-Preview- und OG-Grafiken spiegeln jetzt das aktuelle dunkle Schiefer-Design und die neuen Autofill- & Diktat-Ansichten wider.
- **Aktuelle Produkttexte**: Website (DE/EN & `llms.txt`/`llms-full.txt`) an Android 10–17, Inline-Autofill/Passkeys, Diktat-Verbesserungen und den echten Funktionsstand angepasst.

## [2.10.0] — `versionCode = 29` (2026-12-14)

### 30-Sekunden-Start & direkte Größen-/Einhand-Anpassung (#183)
- **Geführter 3-Schritte-Start**: Einfacher Einstieg ohne Fachbegriffe (`1. Tastatur aktivieren`, `2. Tapwing auswählen`, `3. Bereit & ausprobieren`) mit optionalem 1-Klick-Download für das passende Offline-Sprachmodell.
- **Direkte Größen- & Einhand-Steuerung auf der Tastatur**: Im Größenmenü (`KeyboardResizePanel`) lassen sich Tastaturhöhe (`75 %–135 %`), Unterabstand und der Einhand-Modus (`Aus` / `Links` / `Rechts`) direkt mit Live-Vorschau umschalten und zurücksetzen.

### Intelligentes Tippen, Wischen & Zweisprachigkeit (#179, #180, #181)
- **Dynamische Tasten-Hitboxen & Kontext-Autokorrektur**: Trefferzonen passen sich an wahrscheinliche Folgebuchstaben an; Autokorrektur und Ranking berücksichtigen das vorherige Wort (Bigramme).
- **Wisch-Tippen auf Gboard-Niveau**: Live-Wortvorschau schon während des Wischens, Bigram-Ranking und 1-Tap-Wort-Rückgängig beim Zurückwischen über Backspace.
- **Nahtloses DE+EN-Mischen & Pro-App-Sprachgedächtnis**: Deutsche und englische Wörter im selben Satz bleiben ohne falsche Autokorrektur geschützt; Tapwing merkt sich lokal je App die bevorzugte Eingabesprache.

### Schnelle zweisprachige Offline-Emoji-Suche (#182)
- **Deutsche Synonyme & Tippfehler-Toleranz**: Findet Emojis offline über deutsche und englische Begriffe (inkl. Alltagssynonymen) sowie fehlertolerante Suche.
- **Dauerhafter Hautton-Merker**: Einmal gewählte Hauttöne bleiben lokal gespeichert.

### Systemweites Diktat, Alltagskürzel & Autofill (#174–#178)
- **Systemweiter Tapwing-Sprachdienst**: Eigenständige Spracheingabe (Voice IME) und 1-Klick-Download für Offline-Diktat direkt im Tastatur-Banner.
- **Alltagskürzel & Autofill**: Natürliche Textkürzel ohne Schrägstrich sowie gestärkte Inline-Unterstützung für Passwort-Manager und Passkeys.
- **Ruhigere Einstellungen**: Klarere Struktur für Einsteiger.

### Verschlankung, Datenschutz & Architektur (#184–#187)
- **Mehr Vertrauen & weniger Ballast**: Kamera-OCR samt `CAMERA`-Berechtigung sowie LAN-QR-Sync und eingebaute Web-Schnellsuche entfernt.
- **Saubere Codebasis**: Sprach- und KI-Backends konsolidiert, große Kernmodule modularisiert und `app/lint-baseline.xml` aufgeräumt.

## [2.9.9] — `versionCode = 27` (2026-12-11)

### Daten überleben die Neuinstallation + Leertaste nur noch Cursor
- **Android Auto Backup**: Einstellungen, gelerntes Wörterbuch, Tippstatistik und Profil werden automatisch gesichert und nach einer Neuinstallation wiederhergestellt. Heruntergeladene KI-Modelle (zu groß fürs 25-MB-Backup) und die Zwischenablage bleiben ausgeschlossen; die Modell-Auswahl kommt zurück, Dateien werden bei Bedarf neu geladen.
- **API-Schlüssel optional mit sichern**: Mit einer Backup-Passphrase (Einstellungen → Datenschutz) werden Schlüssel zusätzlich verschlüsselt im Backup gespeichert (PBKDF2 + AES-GCM, nie im Klartext) und nach einer Neuinstallation per Passphrase wiederhergestellt. Ohne Passphrase bleibt alles beim Keystore-verschlüsselten Stand.
- **Leertaste**: Langes Drücken wechselt keine Sprache mehr (Sprache nur über Globus-Taste/Einstellungen). Halten + Links/Rechts-Wischen bewegt nur den Cursor, Tippen fügt ein Leerzeichen ein.

### PixelBoard-Anmutung & weichere Animationen
- **Tastatur sieht aus wie PixelBoard**: Gemessene Dunkel-Farben (`#17191E` Board, `#2A2C33` Tasten, `#363B4C` Funktionstasten), abgerundete Rechteck-Tasten statt Pillen, **Ziffernzeile in voller Reihenhöhe**, leere Leertaste als Standard, Outline-Shift (gefüllt nur bei Caps Lock), Mikrofon im gefüllten Kreis, weiße Toolbar-Icons.
- **Butterweiche Federn**: Höher gedämpfte Material-3-Expressive-Springs (weniger Gummi, kein abruptes Schnappen), sanftere Tasten-Press-Skala/Radius-Morph, weichere Ein-/Ausgangs-Physik für Tasten-Vorschau-Balloon und Langdruck-Bubble.
- **Einstellungen**: Material-Schalter im Pixel-Stil (weißes ✓ auf dunklem Thumb, × im Aus-Thumb, transparenter Aus-Track), Startseiten-Zeilen ohne Chevron.

### Einfachere Diktat-Einstellungen (Spracherkennung & Bereinigung)
- **Zwei klare Auswahlen statt überlagerter Modi**: *Einstellungen → Diktat* zeigt jetzt oben nur noch „Spracherkennung“ (Standard-Android, lokale Modelle wie Parakeet/Sherpa/Whisper, Cloud-KI) und „Diktat-Bereinigung“ (Aus, lokale KI, Cloud-KI) — jeweils mit dem passenden Detail direkt darunter (Modellwahl, Anbieter/Schlüssel, Pipeline-Variante).
- **System-Prompt griffbereit**: Der bestehende Tapwing-Bereinigungs-Prompt (`CleanupPromptBuilder`, unverändert) ist als Voreinstellung direkt unter der Bereinigungs-Auswahl bearbeitbar; leer = Standard, mit „Standard“-Knopf zurücksetzbar.
- **Keine Pipeline geändert**: Die einfachen Modi schreiben exakt dieselben Speicherfelder wie bisher; Expertenwahl (Profile, Engine-/Tier-Listen, Direkt-Audio/BYOK/Gemini Live, Audio-LLM-Katalog, Diagnose, Dialekt) bleibt unter „Erweitert“ erreichbar. Material-3-Expressive-Design unverändert.

### Website-Branding an das App-Symbol angepasst
- **Neues Website-Farbschema aus den Symbolfarben**: Hellmodus mit warmen Creme-Flächen (`#F5F4EF`, abgeleitet von der hellen Symbol-Kachel) und Slate-Blau-Akzent (von der hellen Flügel-Farbe `#2D3645`); Dunkelmodus mit nahezu schwarzen Flächen (Kachel `#1D1E23`) und Creme-Akzent (Flügel `#ECEAE5`). Die Lavendel-Schemata der Website sind ersetzt; die Tastatur-Demo-Themen bleiben treue App-Vorbilder (inkl. Lavendel-Standard).
- **Symbol folgt dem Farbmodus**: Website-Logo und Tab-Icon zeigen im Hellmodus die helle, im Dunkelmodus die dunkle Variante (neues Asset `site/public/assets/tapwing-icon-light.png`, umfärbt aus dem dunklen Website-Icon); `theme-color`-Metas aller Seiten und `site.webmanifest` an die neue Palette angepasst.

## [2.9.8] — `versionCode = 26` (2026-12-10)

### App-Symbol-Refresh (Dunkelmodus-Standard)
- **Neues App-Symbol**: Das Launcher-Symbol zeigt jetzt eine Flügel-Form aus getreppten Tastenkappen mit Enter-Pfeiltaste. Der Dunkelmodus-Entwurf (nahezu schwarze Kachel `#1D1E23`, creme-weiße Flügel-Fläche) ist der Standard für App-Icon, Website-Logo und Store-Symbol; der Hellmodus-Entwurf dient als helle Light-Variante in den Previews.
- **Adaptive Ebenen aktualisiert**: `ic_launcher_background.xml`, `ic_launcher_foreground.xml` (Even-Odd-Aussparungen für Kappen-Abstände und Enter-Pfeil) und `ic_launcher_monochrome.xml` für Themed Icons neu gesetzt; alle Vorschauen (`docs/icon-previews/`), das 512×512-Store-Symbol und das Website-Icon (`site/public/assets/tapwing-icon.png`) erneuert.
- **Tests & Doku**: `LauncherIconTest` an die neue Kachel angepasst (Sicherheitszone und Kontrast bleiben Pflicht), `docs/icon.md` und README-Beschreibungen aktualisiert.

### STT-Pipeline-Modi & Rohtext-Wiederherstellung
- **Vier wählbare Diktat-Pipelines**: Neuer Modus-Wähler in *Einstellungen → Diktat* mit **Turbo** (schnell & kostenlos), **Direkt-Audio** (ein Aufruf via Gemini-Live), **Nur lokal** (offline, ohne Cloud-Upload) und **Eigener Anbieter** (BYOK mit eigener `/audio/transcriptions`-URL). Alle Labels neutral gehalten (Markenregeln).
- **Rohtext-Chip**: Nach jedem Diktat zeigt die Vorschlagsleiste einen Chip „Rohtext", der den eingefügten Block per 1 Tap gegen das unbereinigte Rohtranskript zurücktauscht — nur solange der Block unverändert ist und selbst wieder rückgängig machbar.

### STT-Kernpaket & zuverlässigeres Cloud-Cleanup
- **Neues `stt`-Kernpaket**: Sitzungs-Zustandsautomat, Failover-Router mit 429/5xx-Cooldown, Cleanup-Guardrails (Think-Strip, Längen- & Präfix-Wächter, JSON-Rettung), Direkt-Audio-Protokoll, Snippet-Fast-Path, Stil-Profile, Vokabular-Auswahl, deterministischer Edit-Applier, VAD-Trim, Audio-Ringpuffer und komprimierter Audio-Encoder mit M4A→WAV-Fallback.
- **Cloud-Cleanup mit Hard-Timeout**: Komprimierte Uploads und ein 3,5-Sekunden-Hard-Timeout mit rule-basiertem Fallback machen die Textbereinigung auch bei langsamem Netz zuverlässig; die Akku-Regeln bleiben erhalten (kein Modell-Warm-up beim Tastatur-Öffnen).
- **Audit & Plan**: `docs/STT_AUDIT_AND_PLAN.md` hält Ist-Analyse, Umsetzung und die offenen Echtgeräte-Punkte (Mikrofon-Latenz, echte BYOK-Keys, M4A→WAV, Parakeet-v3-Download) fest.

## [2.9.7] — `versionCode = 25` (2026-12-09)

### Autofill, Clipboard, Diktat & Typing-Upgrades
- **Inline-Autofill (Android 11+)**: Chips für Passwort-Manager mit fontskalierbaren Spezifikationen, AMOLED-/Hochkontrast-Farben, gepinnten und scrollbaren Vorschlägen, Editor-Wechsel-Schutz bei WebView-/Biometrie-Neustarts sowie einer reinen PII-freien Diagnoseanzeige (nur Status, Zeiten und Zähler).
- **Clipboard-Panel**: Kategorien (Links, Kontakte/Adressen, Codes, Text, Bilder), Suche, Mehrfachauswahl, manuelles Anlegen/Bearbeiten, Ein-Klick-Entitäten, sensible Vorschauen (Passwörter, Karten, IBANs, 2FA) und optionales Leeren der System-Zwischenablage nach sensiblen Einfügen. Sensible Inhalte werden nicht in der Historie gespeichert.
- **Diktat & On-Device-KI**: Audio-LLM hat Vorrang vor Sherpa in lokalen Modi, adaptive VAD verwirft Tastatur-/Papiergeräusche, überlappende WAV-Chunks verhindern Wortabbrüche an Segmentgrenzen, lokale LLMs erhalten ein längeres Token-Budget, und Prompt-Injection-Guards kapseln diktierten Text. Neue geräteabhängige Diktat-Profile (ohne KI, lokal, Hybrid, Cloud) respektieren weiterhin Einwilligung, private Felder und Inkognito.
- **Sprachbearbeitung**: Weniger Fehlauslösungen bei deutschen Wörtern wie „Liste“ oder „kürzer“, konservative Kommasetzung, „Senden“ löst nur in nicht-leeren, geeigneten Feldern aus, und ein mitten im Diktat geschlossenes Feld bewahrt den Text als wiederherstellbaren Entwurf.
- **Tippen & Touch**: Auswahl wird beim Tippen sauber ersetzt, doppelte Leerzeichen erzeugen mitten im Wort keinen Punkt, Backspace-Wischen markiert Wörter live (vor/zurück) und löscht erst beim Loslassen, Halte-Backspace fasst Einzelzeichen zu einem Undo-Schritt zusammen, und Zeilenumbrüche werden beim Wortlöschen korrekt behandelt.
- **Layout & Vorschläge**: Zweizeilige Akzent-Popups mit zentriertem deutschen Umlaut-Default, nummerischer Ziffernblock-Umschalter (`12/34`), horizontale Leertasten-Cursorsteuerung ohne versehentliche Zeilenwechsel, adaptive Trefferzonen und lernende Korrekturen aus manuellen Wortersetzungen.
- **UI & Sprachen**: Feiner abgestimmtes Gboard-Slate-Theme (dunkel/hell), Option zum Ausblenden der unteren Navigationsleiste, aufgeräumte Werkzeugleiste und vollständige Übersetzungen der neuen Texte in allen 9 Locales.
- **Website**: Neue statische Tapwing-Website unter `site/` mit interaktiver Demo, Themes, i18n, Datenschutz/Impressum/Kontakt, `_headers`, `robots.txt`, `sitemap.xml`, Web-Manifest sowie `llms.txt`/`llms-full.txt` für Such- und KI-Crawler.

### Automatisierung & Dokumentation
- **Automatischer Website-Deploy**: Der neue Workflow `.github/workflows/deploy-site.yml` veröffentlicht `site/` bei jeder Änderung auf `main` direkt zu Cloudflare Workers und prüft anschließend die Live-Routen.
- **Automatische Versions- und README-Pflege**: `scripts/sync-docs-version.sh` synchronisiert Version, `versionCode`, Release-Überschriften, den letzten Changelog-Auszug, das Datenschutz-Datum und die Website-Metadaten aus `version.properties`, `PRIVACY_POLICY.md` und `CHANGELOG.md`. CI und Release-Workflow prüfen bzw. erzeugen den Stand automatisch.
- **GitHub-Repo**: Die Website ist als Repository-Homepage und über die README verlinkt.

## [2.9.6] — `versionCode = 24` (2026-12-07)

### Gboard Design & Typing (#139)
- **Design wie Gboard (dunkel)**: Standard-Theme (Slate, dunkel) jetzt mit fast schwarzem Hintergrund `#141418`, blaugrauen Pillentasten `#2E3138`, bläulichen Funktionstasten `#3A4050` und hellem Enter `#A8C7FA` mit dunklem Icon. Ziffernreihe, Kleinbuchstaben und Pillentastenform waren bereits Standard.
- **Löschen mitten im Text repariert**: Beim Tippen auf eine Stelle mitten im Wort wurde bisher automatisch eine Composing-Region über das ganze Wort gelegt; `finishComposingText()` springt in echten Editoren ans Ende dieser Region, sodass Backspace / Tippen danach am Wortende statt an der Cursorposition wirkte. Die automatische Region wurde entfernt; Vorschläge funktionieren weiter über den umgebenden Text.
- **Umlaute bei Long-Press**: Langes Drücken auf `a`/`o`/`u`/`s` wählt direkt `ä`/`ö`/`ü`/`ß` als erste Variante vor (vorher stand das Hint-Zeichen `@`/`{`/`<`/`#` zuerst); Loslassen ohne Wischen übernimmt sie. Long-Press-Verzögerung bleibt bei 280 ms.
- **Leertaste-Wischen**: Cursor-Steuerung per Leertaste (länger halten, dann links/rechts wischen) funktionierte bereits; sie war vom selben Composing-Region-Fehler betroffen, weil `moveCursor2D` vorher `finishComposing` aufrief – das ist mit der Entfernung der Region behoben.
- **"Rückgängig machen" nach Löschen**: Nach einem normalen Backspace erscheint jetzt der Undo-Chip und stellt das gelöschte Zeichen an der Cursorposition wieder her (nicht in privaten / Inkognito-Feldern).

## [2.9.5] — `versionCode = 23` (2026-12-06)

### Fixes
- **Gboard-Grade Spacebar, Backspace & Rollover Stability**:
  - Added `BoardTouchCoordinator.flushPendingRollover()` and called it on Space and Backspace down events so fast overlapping keystrokes always commit held letters before inserting a space or deleting.
  - Raised Spacebar cursor-swipe activation threshold (`22.dp`) with horizontal dominance filtering (`requireHorizontalDominance = true`) so normal thumb taps on Space never jump the cursor instead of inserting a space.
  - Guarded Backspace left-swipe word deletion with a `42.dp` horizontal-dominant start threshold (`backspaceSwipeStartPx`) and isolated it from hold-repeat so multi-character deletion never jumps into deleting whole words, and ensured auto-word-repeat (`repeats >= 15`) records `usedWordSwipe` for undo restoration.
  - Raised Glide typing start threshold (`38.dp`) to prevent accidental swipe words during rapid two-thumb tapping.
- **Composing-Text Synchronization & Double-Space Guard**:
  - Verified editor buffer consistency before Backspace composing edits and avoided `deleteBeforeText` fallback when `setComposingRegion` is unavailable, preventing duplicated or jumping characters.
  - Tracked `hasExternalComposingRegion` cleanly and restricted selection-triggered composing regions to true mid-word cursor placements (`beforeWord.isNotEmpty() && afterWord.isNotEmpty()`).
  - Reset `lastSpaceTapUptimeMs` on non-Space keys, Backspace, cursor trackpad moves, and selection changes so non-consecutive spaces never trigger double-space periods.

## [2.9.4] — `versionCode = 22` (2026-12-06)

### Fixes & Docs
- **Gemini 3.5 Transcribe Interactions API & Safe Fallback**: Updated `CloudDictation.requestGemini` to call `v1beta/interactions` (`generation_config.transcription_config` with `smart`/`verbatim` mode and `custom_vocabulary`) for `gemini-3.5-transcribe` with automatic fallback to `gemini-3.5-flash-lite:generateContent` if HTTP 400/404 occurs, removing invalid `speechConfig` from `:generateContent` payloads.
- **Documentation Sync**: Updated `README.md` and `docs/README.en.md` for `2.9.x` features (Material 3 Expressive, intent-based dictation, offline voice editing, 5-tier selector, Gemma 4 LiteRT-LM Audio-LLM, ML Kit GenAI Prompt, Gemini 3.5 Transcribe/Live, and verified R8 fixes).

## [2.9.3] — `versionCode = 21` (2026-12-06)

### Fixes
- **P0 R8/ML Kit Startup Crash Fix**: Kept zero-arg constructors on `ComponentRegistrar` implementations (`CommonComponentRegistrar`, `VisionCommonRegistrar`) and ML Kit / LiteRT-LM reflection entrypoints in `app/proguard-rules.pro`, fixing immediate `DependencyCycleException` crashes on launching Settings or the keyboard IME in R8-minified release builds.

### Intent-Based Dictation & Voice Editing (`#132`)
- **Three Dictation Modes**: Added explicit `VERBATIM`, `NATURAL_CLEANUP`, and `CONCISE` dictation modes (`VoiceDictationMode`) with automatic legacy `STANDARD` -> `VERBATIM` migration in preferences and backup codecs.
- **Offline Structured Voice Editing (`VoiceEditPlan`, `VoiceEditExecutor`)**: Added deterministic JSON edit plans and offline parser support for free-form restyling, targeted replace/insert/delete, contextual emojis, compound multi-op commands, and combined dictation + editing in one utterance. Last-dictated block targeting (`readLastBlockTarget`) with atomic 1-tap `UndoManager` snapshot restoration.
- **Device-Aware 5-Tier Engine Selection & Fallbacks**: Added `VoiceEngineTierSelector` (`AUTO`, `LOCAL_BASIC`, `LOCAL_PLUS`, `LOCAL_AUDIO_LLM`, `GEMINI_NANO`, `CLOUD`) adapting to device RAM, battery saver, thermal status, network availability, consent, and incognito/private fields.
- **Gemma 4 E2B/E4B Audio-LLM & ML Kit GenAI Prompt**: Integrated `com.google.ai.edge.litertlm:litertlm-android:0.20.1` (`LocalAudioLlmEngine`) with commit-pinned Apache-2.0 Gemma 4 `.litertlm` downloads (`LOCAL_AUDIO_LLM` + `"LITE"` header check), `com.google.mlkit:genai-prompt:1.0.0-beta5` (`GeminiNanoClient.runPrompt`), and mic-press-only pre-warming with automatic screen-off/memory-trim unloading.
- **Gemini 3.5 Transcribe & Live Custom Vocabulary**: Updated `CloudDictation.GEMINI_MODEL` to `gemini-3.5-transcribe` with `speechConfig.customVocabulary` (capped at 100 terms, no diarization/timestamps) and added `customVocabulary` to `GeminiLiveConfig.setup()`.
- **Field Context Policy & Prompt-Injection Isolation**: Added `DictationContextPolicy` (EMAIL/CHAT/SEARCH/CODE/NOTE/GENERAL, cloud cursor context `voiceCloudSendContext` OFF by default, strict private/incognito blocking) and `<FIELD_DATA>` vs `<USER_SPEECH>` tag isolation (`100%` eval block rate).

## [2.9.2] — `versionCode = 20` (2026-12-06)

### UI, UX & Material 3 Expressive (`#129`)
- **Pixel / Android 16 Material 3 Expressive Design**: Replaced static settings layouts with `24dp` / `4dp` segmented tonal cards, crisp tonal surfaces (`surfaceContainerLowest`..`surfaceContainerHighest`), `LargeTopAppBar` / `MediumTopAppBar` collapsing scroll headers, `SingleChoiceSegmentedButtonRow` for System/Light/Dark switching, smooth theme color transitions, and dynamic edge-to-edge status/navigation bar contrast.
- **Butter-Smooth Spring Motion & Predictive Back**: Centralized M3 Expressive spring physics in `TapwingMotion`, wired `PredictiveBackHandler` live scale/radius gestures, expanded `AppleSwitch` thumbs on press, animated disclosures, and upgraded keyboard key presses & panel transitions (`TapwingKeyboardRoot`, `KeyboardGrid`, `SuggestionStrip`, `WritingAidPanel`).

### Dictation, Dialects & Personalization (`#105`, `#106`, `#108`, `#109`, `#110`)
- **Dialect & Bavarian Support (`#109`)**: Added `DialectProfile` STT normalization (`STANDARD`, `BAVARIAN`, `AUSTRIAN`, `ALEMANNIC_SWISS`), local `BavarianVocabulary` typing suggestions/autocorrect protection, Turkish/Slavic/Arabic long-press alternates + extended accented name protection, and dialect benchmark corpus (`dialect-corpus.tsv`).
- **Voice Editing, Hold-to-Speak & Retry (`#106`)**: Added free-form spoken edit commands (`VoiceEditCommandParser`), tap or hold-to-speak microphone strip button, cloud failure Retry pill (`btn_retry`), privacy-safe custom voice vocabulary hints (`buildCustomVoiceVocabulary`), and weekday/time self-correction cleanup.
- **Prediction & Safe Personalization (`#105`)**: Upgraded `AdaptiveDictionaryStore` with interpolated Stupid-Backoff scoring, sentence-start predictions, OOV typo pollution guard (`count >= 2`), German compound/inflection awareness, and smooth `KeyCenter` proximity scoring.

### AI Models, Security & Privacy (`#101`, `#104`, `#107`, `#121`)
- **Up-to-Date AI Model Catalog (`#101`)**: Replaced deprecated/retired OpenAI, xAI, Gemini, and OpenRouter models with active 2026 models plus automatic startup migration (`migrateDeprecatedModelId`).
- **Undo & Live Privacy Compliance (`#104`, `#121`)**: Blocked `UndoManager` capture in sensitive/incognito editors, cleared undo history on editor change/hide, and deployed the updated `2026-12-06` privacy policy site (`site/public/*`) live to Cloudflare Workers.
<!-- REUSE-IgnoreStart -->
- **Provenance & GPL-3.0 SPDX Enforcement (`#107`)**: Documented independent provenance (`docs/provenance.md`), standardized `// SPDX-License-Identifier: GPL-3.0-or-later` across `app/src/`, and enforced `scripts/check-spdx-headers.sh` in CI.
<!-- REUSE-IgnoreEnd -->

### Battery & Performance
- **On-Demand Model Loading & Idle Lifecycle (`#110`)**: Stopped eagerly warming speech/Whisper models and probing on-device `SpeechRecognizer` on every `onStartInputView` / preference emission; throttled disk state refreshes (`PowerEfficiencyPolicy`, 30s cooldown), skipped redundant snippet/emoji UI state copies, paused Compose's frame clock via `ON_STOP` when the keyboard hides, unloaded native models immediately on `ACTION_SCREEN_OFF`, tightened idle model unload timers (45s speech / 60s LLM), and gated/layer-isolated `SuggestionStrip` infinite animations (including Power Save Mode support).

### Design & Launcher Icon
- **Dark-Mode Adaptive Icon & Monochrome Layer**: Updated `ic_launcher_background` from a purple gradient to neutral dark gray (`#2A2A2A`), refined `ic_launcher_foreground` within the 66dp safe zone with >= 4.5:1 contrast, added `ic_launcher_monochrome` to both `ic_launcher.xml` and `ic_launcher_round.xml` for Android 13+ themed icons, and added `scripts/icon-preview.sh` plus `docs/icon.md`.

### Build & Tooling
- **`compileSdk` 37, Gradle 9.9.3, AGP 9.5.3 & okhttp 5.5.1 (`#123`)**: Raised `compileSdk`/`buildToolsVersion` to `37` / `37.0.0`, upgraded Gradle (`9.9.3`), AGP (`9.5.3`), Play Publisher (`4.1.2`), and bumped `okhttp` from `5.3.2` to `5.5.1`; `targetSdk` stays at `36`.

### Licensing & Governance
- **Relicensed to `GPL-3.0-or-later`**: Replaced the previous "Tapwing Source Available" license with the GNU General Public License v3.0 or later (`LICENSE`, `LICENSES/GPL-3.0-or-later.txt`), updating all `SPDX-License-Identifier` headers and `REUSE.toml`.
- **GPLv3 Section 7 Exception & Trademarks**: Added `LICENSE-EXCEPTION.md` for linking/combining with Google ML Kit and Google Play services libraries, and `TRADEMARKS.md` clarifying name and logo usage for forks.
- **DCO & Transparency**: Adopted the Developer Certificate of Origin (`Signed-off-by`) in `CONTRIBUTING.md`, updated `docs/licensing.md` (preserving the historical Apache-2.0 baseline through commit `299dc28b80e791e750cff20ff10694b031d6604e`), and added a **Tapwing** entry (`GPL-3.0-or-later`, source link, no-warranty notice) in **Settings -> About / Licenses**.

## [2.9.0] — `versionCode = 17` (2026-11-26)

### Security & Privacy Hardening
- **CE Storage Isolation & Direct Boot Guard**: Moved `PersonalProfileStorage` into user-unlocked Credential-Encrypted (CE) storage encrypted with Android Keystore AES-256-GCM; migrated `AdaptiveDictionaryStore`, `ClipboardStore`, and `TypingStatsStore` files from Device-Protected (DE) storage to CE storage with zero-fill deletion of legacy DE copies and `UserManager.isUserUnlocked()` guards.
- **Opt-In Smart Profile Learning & Sensitive Editor Guard**: Changed `smartProfileAutoLearn` default to `false` (opt-in with explicit confirmation dialog), added `SensitiveEditorGuard` to block profile learning, stats, and clipboard persistence on password, `IME_FLAG_NO_PERSONALIZED_LEARNING`, credit card, and OTP/PIN editors (plus OTP code clipboard filtering), and eliminated cross-editor learning race conditions via `ImeProfileLearningController`.
- **Zero Storage/Media Permissions**: Removed `READ_MEDIA_IMAGES` and `READ_EXTERNAL_STORAGE` completely; kept Photo OCR strictly via Android's single-item `PickVisualMedia` system picker and explicit clipboard image handling.
- **Model & Dictionary Supply-Chain Integrity**: Pinned all 17 downloadable on-device speech/LLM models and 9 FrequencyWords dictionary packs to exact byte sizes and SHA-256 checksums (`DownloadIntegrityVerifier`), enforcing verification before extraction or activation.
- **Explicit Cloud Consent & Loopback-Only HTTP**: Added per-provider `CloudConsentDialog`, active cloud transmission badge in suggestion/voice/writing bars, a dedicated **Privacy & Cloud Consent** screen with instant revocation, and restricted `CloudAiClient` cleartext HTTP strictly to loopback (`localhost`, `127.0.0.1`, `::1`).
- **On-Device Memory & Crash Isolation**: Enforced off-main-thread checks for Sherpa/LLM inference, added a 120s idle auto-unload watchdog for local LLMs, trimmed speech+LLM memory in `onTrimMemory`, and isolated panel actions cleanly.

### Architecture, Licensing & Tooling
- **Modular UI Refactoring**: Split `SettingsScreens.kt` into 13 focused composables and split `InlinePanels.kt` into 6 panel files.
- **Licensing Transparency**: Added `REUSE.toml`, SPDX file headers, updated `docs/licensing.md`, preserved `META-INF/NOTICE*`/`LICENSE*` notices, and added an in-app **Open-Source & Model Licenses** screen (`OpenSourceLicensesCatalog`) with model attribution and clickable license links.
- **Build & CI**: Migrated dependencies to `gradle/libs.versions.toml`, enabled Kotlin/Android lint security rules, added Kover (`0.9.11`) test coverage reporting, GitHub Actions CI + Dependabot, and `scripts/check-docs-version.sh`.

---

## Earlier Releases
- **2.8.0 (`versionCode = 16`)**: Direct-Boot-hardened preferences, `PickVisualMedia` OCR flow hardening, adaptive dictionary & suggestion performance improvements.
- **2.7.0 (`versionCode = 15`)**: On-device GGUF LLM support, multilingual dictation improvements with auto bullet lists, WCAG AAA key contrast & large labels, archive/ZIP hardening.
- **2.6.x and earlier**: Expressive capsule keyboard, customizable Quick Bar, `.zip` personal dictionary import/export, CameraX OCR, Sherpa-ONNX offline speech recognition, Smart Fill.
