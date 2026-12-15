# Tapwing-Website auf Cloudflare Pages

Das vorgesehene Produktionsziel ist [tapwing.pages.dev](https://tapwing.pages.dev/). Die statischen Dateien liegen in `site/public/`. Änderungen an der Website werden im Pull Request in GitHub Actions geprüft, ohne sie zu veröffentlichen.

## Automatische Veröffentlichung prüfen

Im Cloudflare-Dashboard des Pages-Projekts prüfen, ob der Produktions-Deploy aus `mixxermannipro/tapwing-keyboard`, Branch `main`, kommt und `site/public/` als Ausgabe verwendet. Auch automatische Produktions-Deploys und Build-Watch-Paths prüfen. Wenn das Projekt stattdessen direkt hochgeladen wurde, ist damit noch kein automatischer Deploy aus GitHub eingerichtet.

Der alte Workers-Workflow und seine Verweise gehören nicht zur Pages-Auslieferung. Nicht manuell starten. Für die endgültige Bereinigung zuerst die Pages-Quelle bestätigen, dann die alten Aufrufe entfernen und die Canonical-URLs, Sitemap, Robots-Datei und Projektlinks auf die bestätigte Pages-Adresse ausrichten.

Bei Merge-Nachrichten keine GitHub-CI-Überspringmarker verwenden. Sie können GitHub-Workflows auch dann verhindern, wenn sie nur beschreibend im Text stehen.

## Vor dem Merge lokal prüfen

```bash
# Node.js 22
bash scripts/check-website.sh
./scripts/check-docs-version.sh
```

Bei Änderungen an `version.properties`, `CHANGELOG.md` oder `PRIVACY_POLICY.md` vorher `./scripts/sync-docs-version.sh` ausführen und die generierten Änderungen im selben PR aufnehmen. Der manuelle Play-Release führt seine eigene Versionierung unverändert aus. Es gibt keinen separaten Docs-Bot-Push auf `main` mehr.

## Nach einem Pages-Deploy prüfen

- `https://tapwing.pages.dev/`, `/privacy`, `/impressum`, `/kontakt`, `/robots.txt` und `/sitemap.xml` abrufen.
- Den Produktions-Commit im Pages-Dashboard mit dem erwarteten `main`-Commit vergleichen.
- Für eine Versionsänderung `https://tapwing.pages.dev/js/site-config.js` und für eine Datenschutzänderung das Datum auf `/privacy` prüfen. Das Datum muss mit `Effective Date / Stand:` in [`PRIVACY_POLICY.md`](../PRIVACY_POLICY.md) übereinstimmen.

Wird die Google-Gruppe für den geschlossenen Test geändert, beide Verweise im selben PR anpassen: `googleGroupUrl` in `site/public/js/site-config.js` und den statischen Link in `site/public/index.html`.
