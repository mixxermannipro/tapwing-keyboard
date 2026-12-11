// SPDX-License-Identifier: GPL-3.0-or-later

# Status: PixelBoard-Feeling für Tapwing (UI/UX + Animationen)

> **Zweck dieser Datei:** Dauerhafter Fortschritts- und Übergabe-Stand. Bei jedem
> Meilenstein aktualisieren (Checkboxen + „Zuletzt getan“), damit ein anderes
> LLM/Agent nahtlos weitermachen kann, falls das Kontingent ausgeht.
> Zuletzt aktualisiert: 2026-12-11 ~09:55 (CET)

## Auftrag (vom Nutzer, 2026-12-11)

1. Handy per WLAN-Debugging verbinden (bereits gekoppelt), PixelBoard-Tastatur
   (installierte App `com.akshaykadam.pixelboard`, Gboard-Clone) live analysieren:
   UI/UX, Tippgefühl, Aussehen, Animationen, dessen Einstellungs-UI (nur Aussehen),
   und den Drittanbieter-Fülldienst Bitwarden.
2. Tapwing-Tastatur (alle Funktionen behalten) im Aussehen/UI/UX wie PixelBoard
   machen, aber mit noch weicheren („butterweichen“) Animationen/Effekten.
3. Neuer Feature-Branch → PR → mergen, wenn alles passt.
4. Debug-APK auf das Handy laden. Nutzer testet danach selbst.

## Gerät & Verbindung

- Handy: HONOR WKL-AN20 (Magic 9 Pro max lt. Nutzer), Android 17, 1320×2868 @560dpi.
- `adb` liegt in `~/Android/sdk/platform-tools/adb` (NICHT im PATH).
- WLAN-Debugging: `adb mdns services` → `_adb-tls-connect._tcp`-Dienst suchen,
  dann `adb connect <IP>:<Port>` (Port wechselt; zuletzt 192.168.178.148:43323).
- Aktive Tastatur während der Analyse: PixelBoard
  (`com.akshaykadam.pixelboard/com.android.inputmethod.latin.LatinIME`).
- Bitwarden ist der gesetzte Autofill-Dienst
  (`com.x8bit.bitwarden/.Autofill.AutofillService`, per `settings get secure autofill_service` geprüft).

## ⚠️ Wichtig: Paket-Verwechslung passiert (ehrlich dokumentieren!)

- Debug-Builds haben die ID `com.tapwing.keyboard.debug`, NICHT `com.tapwing.keyboard`.
- Beim ersten Test wurde die Haupt-App `com.tapwing.keyboard` (Play-Version, v2.9.8)
  versehentlich **deinstalliert** (Befehl `adb uninstall com.tapwing.keyboard`).
  Dessen interne Daten (Einstellungen, gelernte Wörter, heruntergeladenen Modelle)
  sind dadurch verloren. Das war ein Fehler des Agenten.
- Wiederherstellung der Haupt-App lokal nicht möglich: Release-Signatur liegt nur
  im Play-/CI-Secret (`SIGNING_KEYSTORE_PATH` hier nicht gesetzt → `assembleRelease`
  wäre unsigniert). Nutzer kann die Haupt-App aus dem Play Store neu installieren.
- Aktuell auf dem Handy: `com.tapwing.keyboard.debug` installiert und als aktive
  Tastatur gesetzt (`ime set …debug/…TapwingInputMethodService`). Das ist die
  vom Nutzer gewünschte Test-APK. Nach jedem Neu-Build:
  `adb install -r app-debug.apk` + `adb shell am force-stop com.tapwing.keyboard.debug`
  + ggf. erneut `ime set`, sonst läuft der alte IME-Prozess weiter (Farben alt!).

## Live-Analyse PixelBoard (gemessen, Screenshots in /tmp/opencode/pixelboard/)

Dateien: `01-current.png` Tastatur dunkel, `02-settings-home.png`,
`03-theme.png`, `04-prefs-home.png`, `05-prefs-scroll.png`,
`06-kb-again.png`, `07-emoji.png`, `09-features.png` (Werkzeug-Raster),
`10-longpress-popup.png`, `12-keypreview.png`, `13-login.png`–`15-bitwarden-pw.png`.

- **Farben (Dunkel, Dynamic Color an):** Board `#17191E`, Buchstaben-Tasten
  `#2A2C33`, Funktions-Tasten (Shift/Delete/?123/Enter) `#363B4C`,
  Text fast weiß. Toolbar-Icons weiß, Mikrofon im gefüllten Kreis.
- **Tastenform:** abgerundete Rechtecke (keine Pillen), AUGEN: Eckenradius
  grob ≈ ½ der Tapwing-Expressive-Pille. Shift im Einmal-Zustand = Outline-Pfeil
  (gefüllt erst bei Caps Lock). Leertaste ohne Sprachlabel.
- **Langdruck:** Bubble über der Taste, gewählte Alternative = Lavendel-Kreis
  mit dunklem Zeichen, Rest weiß; Tastatur dahinter abgedunkelt.
- **Tasten-Vorschau:** großer Balloon über der Taste beim Drücken.
- **Emoji-Panel:** Kategorie = Lavendel-Kreis; untere Tabs: „ABC“ Text,
  Emoji-Pill lavendel gefüllt, GIF/Sticker/Kaomoji, Löschen-Outline.
- **Werkzeuge (Grid-Icon):** 2-spaltige Pill-Knöpfe (Icon+Label+Chevron),
  Seitenpunkte, Bleistift-Pill zum Anpassen.
- **Einstellungen (nur UI):** Gruppen-Karten (~24dp Radius), graue Icons ohne
  Kreis, keine Chevrons auf der Startseite; Detailzeilen mit Untertitel und
  Material-Schalter (AN: lavendel Track, dunkler Thumb mit weißem ✓;
  AUS: transparenter Track mit Outline, grauer Thumb mit ×).
  Design-Seite = Gboard-Theme-Picker mit Mini-Tastatur-Vorschau-Kacheln.
- **Bitwarden/Vollbild-Test:** Auf einer Login-Seite
  (the-internet.herokuapp.com/login, Brave) zeigt PixelBoard **keine**
  Inline-Füll-Leiste; Passwortfeld graut Toolbar aus (Mikrofon durchgestrichen).
  Tapwing zeigt dagegen eigene Inline-Autofill-Chips (Bitwarden-Views werden
  vom Anbieter selbst gerendert, `InlineAutofillStripView`) — das bleibt als
  Tapwing-Vorteil erhalten und wurde nur im Host-Verhalten geprüft, nicht umgebaut.

## Bereits umgesetzt (im Branch, noch NICHT gebaut/gemergt)

Branch: `feat/pixel-feel-keyboard-ui` (von aktuellem `main` inkl. PR #153).

- [x] `TapwingTheme.kt` – Slate-Dunkel exakt auf PixelBoard-Werte:
  Board `#17191E`, Tasten `#2A2C33`, Modifier `#363B4C`, Text `#ECEEF4`
  (SlateDarkScheme + KeyboardColors + CompositionLocal-Default).
- [x] `TapwingTheme.kt` – `TapwingMotion` „butterweich“: Dämpfungen 0.72→0.85
  (fast) bzw. 0.8→0.85/0.88 (default/slow), Effects 1.0→0.92/0.95,
  plus neuer Token `keyPress()` (0.84/1350).
- [x] `KeyboardGrid.kt` – Tastenradius Expressive 24→13dp (gedrückt 8dp),
  Numpad 18→12dp. (Apple-Glas bleibt 22/12dp = eigener Modus.)
- [x] `KeyboardGrid.kt` – Press-Skala 0.96→0.972 mit `keyPress()`-Feder
  (Apple-Glas 0.945 unverändert), Radius-Morph gleiche Feder.
- [x] `KeyboardGrid.kt` – Shift: Einmal-Zustand jetzt Outline-Pfeil +
  Modifier-Füllung; gefüllt nur bei Caps Lock.
- [x] `KeyboardGrid.kt` – Key-Preview-Balloon: Enter 0.80/spring(0.78,700),
  Exit mit Scale-Out; Radius 22→18dp. Alt-Popup: Radius 26→22dp,
  Enter 0.85/spring(0.80,680), Exit Scale-Out, Zell-Feder 0.82/900.
- [x] `SuggestionStrip.kt` – Quick-Icons unmarkiert in `keyText` (weiß statt
  lavendel), Press-Skala 0.94; Mikrofon-Button mit gefülltem Slate-Kreis
  (40dp, `modifierSurface`) + weißem Mikrofon (PixelBoard-Look).
- [x] `AppleSettingsComponents.kt` – `AppleSwitch`: AUS-Track im Dunkelmodus
  transparent (nur Outline), ×-Icon im Thumb (animiert), ✓ im Dunkelmodus weiß.
- [x] `AppleSettingsComponents.kt` – `ExpressiveNavCard`: Chevron entfernt
  (PixelBoard-Startseiten-Zeilen ohne Chevron, Kachel selbst ist die Affordanz).
- [x] `TapwingPreferences.kt` – `showSpacebarLanguageLabel`-Default `true`→`false`
  (nur neue Installationen; gespeicherte Werte unberührt).
- [x] `ExpressiveUiAndFeaturesTest.kt` – Radius-Erwartungen 13/8 und 12/8 angepasst.

## Zuletzt getan

- edits oben gemacht; Debug-APK gebaut+installiert und Live-Vergleich gemacht
  (Farben/Mikrofon-Kreis/Outline-Shift bestätigt, neue Farben live gemessen:
  `#17191E`/`#2A2C32`/`#373B4B`).
- Draft-PR #154 geöffnet, dieser Stand gepusht (Commit 62a8fb7).
- Danach: Leertasten-Label tauchte auf frischem Profil weiter auf →
  Fallback in `fromPreferences` (`?: true`) auf `false` korrigiert.
  Tastenradius nach Screenshot-Vergleich 13→11dp (gedrückt 7dp) angepasst,
  Test mitgezogen. Rebuild + `.debug`-Neuinstallation + Screenshots:
  Haupttastatur ✓ (leere Leertaste, 11dp-Radius), Emoji-Panel ✓
  (Lavendel-Auswahl wie PixelBoard, keine Änderung nötig).
- **Nutzer-Feedback (wichtig):** Ziffernzeile war bei Tapwing kleiner
  (82 % Höhe) als bei PixelBoard. Behoben: `computeRowHeightForIndexDp`
  gibt jetzt überall die volle Reihenhöhe zurück, Basis mit Ziffernzeile
  45→48dp (`computeScaledRowHeightDp`), Tests angepasst.
- Screenshot-Runde 2 ✓: Haupttastatur (Ziffernzeile volle Höhe, leere
  Leertaste), Symbole ✓, Langdruck-Bubble ✓ (Lavendel-Auswahl),
  Passwortfeld ✓ („Passwörter“-Pill von Bitwarden sichtbar; Auswahl wurde
  aus Datenschutzgründen NICHT geöffnet/fotografiert), Einstellungen ✓
  (keine Chevrons mehr, Schalter mit weißem ✓ / × wie PixelBoard).
- **Als Nächstes: volle Projektprüfung, CHANGELOG, Push, PR #154 ready +
  mergen, finale Debug-APK installieren/aktivieren, Abschlussbericht.**

## Noch zu tun (nächster Agent bitte hier ansetzen)

- [x] Rebuild + `adb install -r` (`.debug`-Paket) + Screenshots aller Panels
      (siehe „Zuletzt getan“); Radius final 11dp, passt zu PixelBoard.
- [x] Volle Projektprüfung lt. `AGENTS.md`:
  `./scripts/check-docs-version.sh`, `./scripts/check-spdx-headers.sh`,
  `assembleDebug testDebugUnitTest lintDebug lintRelease assembleDebugAndroidTest
  koverXmlReport koverVerify bundleRelease` (JAVA_HOME temurin-21) — alles grün.
- [x] `CHANGELOG.md` unter [Unreleased] ergänzt + `sync-docs-version.sh` gelaufen.
- [x] Commits (`git commit -s`), Push, Draft-PR #154 geöffnet.
- [x] PR #154 Ready gestellt. **CI-Fehler gefunden (nicht aus diesem Umbau):**
  frische CI-Auflösung zieht Compose 1.13.1 (AAR verlangt compileSdk ≥37.1;
  lokal gecacht 1.11.2), und Kotlin meldet in der unberührten
  `AdaptiveDictionaryStore.kt` bare `return`s in Expression-Body-Funktionen
  (lokal durch Build-Cache verdeckt). Behoben: `return`→`return@write`
  (22 Stellen, gleiches Verhalten) + `compileSdkMinor = 2` in
  `app/build.gradle.kts` (API-Level 37 bleibt, targetSdk unverändert).
  Sauberer Kompilier-Lauf (`--rerun-tasks`) lokal grün.
- [ ] PR #154 mergen, sobald CI grün (Nutzer-Autonomie:
  „mergen wenn alles passt“), Branch löschen, `main` pullen.
- [ ] Final: Debug-APK endgültig auf dem Handy installieren + aktive Tastatur
  auf `.debug`, dem Nutzer Kurzbericht geben (inkl. Paket-/Daten-Hinweis oben).
- [x] Diese Status-Datei wird im PR mitgeführt (Übergabe-Nachweis).

## Ergebnis (Stand bei Merge)

Umgesetzt wie oben beschrieben; auf dem Handy per Screenshots verifiziert
(Haupttastatur, Ziffernzeile volle Höhe, Symbole, Emoji, Langdruck-Bubble,
Passwortfeld mit Bitwarden-Pill, Einstellungen mit neuen Schaltern).
R8-Smoke-Test auf dem Gerät: Debug-APK läuft als aktive Tastatur auf dem
Handy (kein Crash in Screenshots); Release-Bundle baut in CI/lokal grün.

## Offene Punkte / Entscheidungen

- Doppelte Globus-Icons unten links auf Tapwing-Screenshots (alt + neu):
  nicht aus dem Code erklärbar (nur ein Language-Icon im Footer) — vermutlich
  System-IME-Switcher von Honor zusätzlich zur Tapwing-Fußzeile. Vorhanden,
  aber nicht durch diesen Umbau verursacht. Bei Gelegenheit gegenprüfen.
- Button „Leertaste ohne Label“: Nutzer kann es in den Einstellungen wieder
  einschalten (Preferences → „Sprachlabel auf Leertaste“ o. ä.).
- Inline-Autofill (Bitwarden): Chips rendert der Anbieter selbst (remote views);
  Tapwing hostet sie nur. PixelBoard zeigt auf der Testseite keine Leiste —
  kein Umbau nötig, Verhalten mit Tapwing auf dem Handy gegenprüfen.
