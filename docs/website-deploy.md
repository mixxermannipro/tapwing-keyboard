# Tapwing Website & Datenschutzerklärung deployen

Die statische Website (Startseite, `/privacy`, `/impressum`, `/kontakt`) liegt im Ordner [`site/`](../site/) und wird über Cloudflare Workers (`tapwing-keyboard.mixxermannipropvp.workers.dev`) ausgeliefert.

## Voraussetzungen
- Node.js (für `npx wrangler`)
- Cloudflare-Konto, dem der Worker `tapwing-keyboard` gehört

## Einmalig anmelden & deployen

```bash
cd site
npx wrangler login
npx wrangler deploy
```

## Nach dem Deploy prüfen

1. Aufrufen oder per `curl` prüfen:
   ```bash
   curl -fsSL https://tapwing-keyboard.mixxermannipropvp.workers.dev/privacy | grep "Stand / Effective Date"
   ```
2. Sicherstellen, dass das angezeigte Datum mit `Effective Date / Stand:` in [`PRIVACY_POLICY.md`](../PRIVACY_POLICY.md) übereinstimmt (wird auch automatisch in CI durch [`scripts/check-docs-version.sh`](../scripts/check-docs-version.sh) geprüft).
