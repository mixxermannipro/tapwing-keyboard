// SPDX-License-Identifier: GPL-3.0-or-later

# Status: Backup-Restore + Leertasten-Cursor (danach Play-Release + Repo-Clean)

> Dauerhafter Fortschritts-Stand (vom Nutzer gewünscht, falls ein anderes
> LLM übernehmen muss). Bei jedem Meilenstein aktualisieren.
> Zuletzt aktualisiert: 2026-12-11 (Beginn)

## Auftrag

1. **Daten überleben Neuinstallation:** Wörterbuch, Gelerntes, API-Schlüssel,
   alle Einstellungen/Voreinstellungen, lokale KI-Modelle — „wenn möglich“.
2. **Leertaste:** Langdruck stellt KEINE Sprache mehr um (Sprache nur in
   Einstellungen). Langer Druck + links/rechts wischen = nur Cursor bewegen.
3. Autonom: neuer Branch → PR → mergen wenn alles passt.
4. Danach neuer **Play-Store-Release (Alpha)** über GitHub Actions,
   Release-Notes: was seit letztem Release gemacht wurde.
5. **Ganz am Ende:** komplettes Repo aufräumen (ungenutzte Dateien/Ordner
   löschen, Branches aufräumen) — „clean“ ohne Ballast.

## Ist-Zustand (geprüft)

- `allowBackup="false"`, `data_extraction_rules.xml` schließt alles aus.
- Speicherorte: Einstellungen = DE-DataStore (`datastore/tapwing_preferences…`),
  Wörterbuch = CE-Datei `tapwing_dictionary_state.json`, Tipp-Statistik =
  `tapwing_typing_stats.json`, Profil = SharedPrefs `tapwing_personal_profile_secure`,
  Modelle = `noBackupFilesDir/tapwing_models` (nie im Backup, gewollt),
  Zwischenablage = `tapwing_clipboard_history.json` (sensibel, kein Backup),
  API-Schlüssel = Keystore-AES-GCM in SharedPrefs `tapwing_secure_keys`
  (nach Neuinstallation wertlos, Keystore-Key wird gelöscht).
- Leertaste: `KeyboardGrid` SPACE-Zweig hat `longJob` (Delay+80ms) →
  `onSpaceLongPress` = `onSwitchLanguage`; danach wird der Rest der Geste
  geschluckt. Cursor-Trackpad existiert bereits (Tracker + „Cursor“-Pill).
- Release-Workflow `.github/workflows/play-store-release.yml`:
  `workflow_dispatch` mit track=alpha, version_bump=patch, release_notes.
  Version wird im Workflow berechnet (version.properties lokal 2.9.8/26).

## Design-Entscheidungen (autonom getroffen)

- **Auto Backup an** mit expliziten Includes (Einstellungen DE-DataStore,
  Wörterbuch, Statistik, Profil, Schlüssel-Escrow). Modelle bleiben draußen
  (Auto-Backup-Limit 25 MB — Dateien sind 100 MB–2,7 GB; Auswahl/Einstellungen
  kommen zurück, Modelle lädt man per Fingertipp neu herunter).
  Zwischenablage bleibt draußen (Datenschutz).
- **API-Schlüssel:** Haupt-Speicher bleibt Keystore-verschlüsselt. Zusätzlich
  optionale, mit Nutzer-Passphrase (PBKDF2) verschlüsselte Backup-Kopie
  (Escrow in `tapwing_key_escrow`-Prefs, im Backup enthalten). Nach
  Neuinstallation: Passphrase eingeben → Schlüssel werden wiederhergestellt
  und neu Keystore-verschlüsselt. Ohne Passphrase kein Schlüssel im Backup
  (Standard-Schutz bleibt).
- **Leertaste:** `longJob` + `onSpaceLongPress` komplett entfernt; übrig:
  kurzer Tipp = Leerzeichen, Halten+Wischen = Cursor (vorhandener Tracker).

## Fortschritt

- [x] Status-Datei angelegt (diese)
- [x] Leertaste: Sprachwechsel entfernt (Code + `lang_enabled_footer`-Texte DE/EN/alle Locales)
- [x] Manifest + `data_extraction_rules.xml` + `backup_rules.xml` (Auto Backup)
- [x] Schlüssel-Escrow in `SecureKeyStorage` (+ Unit-Tests grün;
      `java.util.Base64` statt `android.util.Base64` in der Escrow)
- [x] UI: Privacy-Abschnitt (Passphrase setzen/löschen) + API-Schlüssel-Wiederherstellung
- [x] Strings DE/EN (+ übrige Locales), PrivacyPolicy + Site angepasst;
      Manifest-Test auf neue Regeln aktualisiert (inkl. Ausschluss-Assertions)
- [ ] E2E auf Handy (`.debug`): Passphrase + Testschlüssel → `bmgr` Backup →
      deinstallieren → neu installieren → Escrow/Settings wieder da?
      **Blockiert:** WLAN-Debugging am Handy derzeit aus (kein mDNS-Dienst,
      Port zu) — bitte am Handy wieder einschalten, dann nachholen.
      Code/Tests sind lokal + in der CI grün verifiziert.
- [x] Volle Projektprüfung (`AGENTS.md`) lokal grün inkl. `bundleRelease`,
      CHANGELOG + Docs-Sync (README aktualisiert).
- [ ] PR → CI grün → Merge auf `main` (läuft)
- [ ] Play-Release: `gh workflow run play-store-release.yml` (alpha, patch,
      Release-Notes „seit letztem Release“: PR #153, #154, dieser PR + CI-Fixes)
- [ ] Repo-Clean am Ende (eigener PR): nur nachweislich Ungenutztes löschen,
      gemergte Branches (lokal+remote) aufräumen, Build-Artefakte raus,
      `local.properties` behalten. Status-Dateien dann entfernen.
