# Tapwing Website & Datenschutzerklärung deployen

Die statische Website (Startseite, `/privacy`, `/impressum`, `/kontakt`) liegt im Ordner [`site/`](../site/) und wird über Cloudflare Workers (`tapwing-keyboard.mixxermannipropvp.workers.dev`) ausgeliefert.

## Automatischer Deploy (GitHub Actions)

Der Workflow [`.github/workflows/deploy-site.yml`](../.github/workflows/deploy-site.yml) veröffentlicht die Website automatisch, sobald sich etwas unter `site/` auf `main` ändert. Er prüft vorher die JavaScript-Dateien und die Demo-Tests und ruft danach die Live-Routen ab.

Zusätzlich stößt der Release-Workflow den Deploy an, wenn eine neue App-Version die Website-Metadaten (Version, Datenschutz-Datum) aktualisiert.

### Einmalige Einrichtung

1. **Cloudflare-API-Token anlegen:** Im Cloudflare-Dashboard unter *My Profile → API Tokens → Create Token* die Vorlage **„Edit Cloudflare Workers“** wählen. Als Account die eigene Account-ID eintragen und den Token kopieren.
2. **Token als GitHub-Secret speichern:**
   ```bash
   gh secret set CLOUDFLARE_API_TOKEN --repo mixxermannipro/tapwing-keyboard
   ```
   Den Token beim Passwort-Prompt einfügen (er wird nicht im Chat oder Log angezeigt).
3. **Account-ID als GitHub-Variable speichern** (die ID ist kein Geheimnis):
   ```bash
   npx wrangler whoami   # zeigt die Account-ID
   gh variable set CLOUDFLARE_ACCOUNT_ID --repo mixxermannipro/tapwing-keyboard --body "<Account-ID>"
   ```

Danach läuft der Deploy ohne weiteres Zutun. Fehlt das Secret, bricht der Workflow mit einer klaren Fehlermeldung ab, statt still zu überspringen.

### Manuell auslösen

```bash
gh workflow run deploy-site.yml --repo mixxermannipro/tapwing-keyboard
```

## Lokal anmelden & deployen

```bash
cd site
npx wrangler login
npx wrangler deploy
```

## Version, README und Datenschutz synchron halten

[`scripts/sync-docs-version.sh`](../scripts/sync-docs-version.sh) liest die aktuelle Version aus `version.properties`, das Datenschutz-Datum aus `PRIVACY_POLICY.md` und die letzten Änderungen aus `CHANGELOG.md`. Das Skript aktualisiert automatisch:

- Versions-Badge und Versionszeile in `README.md` und `docs/README.en.md`
- den Block „Letzte Änderungen“ in `README.md` und „Latest Changes“ in `docs/README.en.md`
- die Release-Angaben in `PLAY_STORE_GUIDE.md` und `docs/play-store/DATA_SAFETY_AND_REVIEW.md`
- `currentVersion` und den Release-Fallback in `site/public/`
- das Datum in `site/public/privacy.html`

Der Release-Workflow führt das Skript mit `--release` aus und wandelt dabei den `[Unreleased]`-Abschnitt automatisch in den neuen Versionsabschnitt um. Der Workflow [`.github/workflows/sync-docs.yml`](../.github/workflows/sync-docs.yml) aktualisiert die Dateien zusätzlich bei Änderungen an `CHANGELOG.md`, `version.properties` oder `PRIVACY_POLICY.md` auf `main`.

Lokal prüfen:

```bash
./scripts/sync-docs-version.sh --check
./scripts/check-docs-version.sh
```

## Nach dem Deploy prüfen

```bash
curl -fsSL https://tapwing-keyboard.mixxermannipropvp.workers.dev/privacy | grep "Stand / Effective Date"
curl -fsSL https://tapwing-keyboard.mixxermannipropvp.workers.dev/robots.txt
curl -fsSL https://tapwing-keyboard.mixxermannipropvp.workers.dev/sitemap.xml
curl -fsSL https://tapwing-keyboard.mixxermannipropvp.workers.dev/llms.txt
```

Das angezeigte Datum muss mit `Effective Date / Stand:` in [`PRIVACY_POLICY.md`](../PRIVACY_POLICY.md) übereinstimmen. Diese Prüfung läuft auch in CI über [`scripts/check-docs-version.sh`](../scripts/check-docs-version.sh).

## Google-Gruppe für den geschlossenen Play-Test anpassen

Falls deine Google-Gruppe einen anderen Slug als `tapwing-testers` hat, trage deine exakte Gruppen-URL einmalig in [`site/public/js/site-config.js`](../site/public/js/site-config.js) (`googleGroupUrl`) sowie als statisches `href` in [`site/public/index.html`](../site/public/index.html) ein.
