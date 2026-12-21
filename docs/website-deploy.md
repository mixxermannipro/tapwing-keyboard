# Tapwing-Website auf Cloudflare Pages

Das vorgesehene Produktionsziel ist [tapwing.pages.dev](https://tapwing.pages.dev/). Die statischen Dateien liegen in `site/public/`. Änderungen an der Website werden im Pull Request in GitHub Actions geprüft, ohne sie zu veröffentlichen.

## Automatische Veröffentlichung prüfen

Im Cloudflare-Dashboard des Pages-Projekts (`tapwing`) prüfen, ob der Produktions-Deploy aus `mixxermannipro/tapwing-keyboard`, Branch `main`, kommt und `site/public/` als Ausgabe (`build_command: ""`) verwendet. Wichtig für **Build Watch Paths**: Cloudflare Pages erwartet `site/*` (ein einzelnes `*` schließt `/` mit ein; `site/**` überspringt Unterverzeichnisse unter `site/public/`). Für Pull-Request-Vorschauen müssen Preview-Deployments im Pages-Projekt aktiviert sein.

Der frühere Workers-Workflow (`deploy-site.yml`) und `site/wrangler.toml` wurden entfernt, damit Merges auf `main` keinen Workers-Deploy mehr auslösen. Canonicals, Sitemap, `robots.txt` und Projektlinks verweisen auf `https://tapwing.pages.dev/`.

Bei Merge-Nachrichten keine GitHub-CI-Überspringmarker verwenden. Sie können GitHub-Workflows und Cloudflare Pages auch dann überspringen, wenn sie nur beschreibend im Text stehen.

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
