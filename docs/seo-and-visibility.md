# Sichtbarkeit ohne Budget (`0 €`) — Playbook & Status (`docs/seo-and-visibility.md`)

Leitfaden für Issue #163: organische Auffindbarkeit über Website, Google Play, Suchmaschinen und kostenlose Communities — **ohne Werbung und ohne bezahlte Tools**.

---

## 1. Reihenfolge (Gate-Regel)

1. **Geschlossener Google-Play-Test abschließen:** 12 echte Tester über 14 Tage ohne Abbruch, Abstürze/ANRs in der Play Console auf 0 halten → erst dann Produktionszugriff beantragen.
2. **Öffentlichen Play-Link freischalten:** Erst sobald `https://play.google.com/store/apps/details?id=com.tapwing.keyboard` öffentlich erreichbar ist, in Verzeichnissen (AlternativeTo, Product Hunt, Show HN, Reddit) launchen. Bis dahin bleibt der geschlossene Play-Test + signierte GitHub-APKs der Installationsweg.
3. **Ehrliche Distribution (kein F-Droid-Claim):** Tapwing nutzt über die dokumentierte GPLv3-Section-7-Ausnahme Google ML Kit / Google Play services (`OCR`, `GenAI Prompt`) und wird daher **nicht** auf F-Droid gelistet.

---

## 2. Website & Suchmaschinen (`site/public/`)

- **Statische HTML-Seiten ohne JavaScript-Zwang:**
  - `/` (`index.html`), `/gboard-alternative` (`gboard-alternative.html`), `/offline-diktat` (`offline-diktat.html`), `/privacy`, `/kontakt`, `/impressum`
  - Jede Seite besitzt eigenes `<title>`, `<meta name="description">`, `<h1>`, `<link rel="canonical">`, `1200×630` OpenGraph (`og:image`), Twitter-Tags und gültiges JSON-LD (`MobileApplication` mit `price: 0` ohne künstliches `aggregateRating`, plus `FAQPage` & `BreadcrumbList`).
- **Crawler & Sitemap:**
  - `robots.txt` erlaubt allen Suchmaschinen und KI-Crawlern (inkl. `Googlebot`, `Bingbot`, `BraveBot`, `GPTBot`, `ClaudeBot`, `PerplexityBot`, `OAI-SearchBot`) den Zugriff.
  - `node scripts/generate-sitemap.mjs` hält `site/public/sitemap.xml` synchron; `deploy-site.yml` prüft `--check` vor jedem Deploy und meldet aktualisierte URLs automatisch über die kostenlose **IndexNow-API** (`tapwing-indexnow-9f4c2a8e7b1d4063a5e2c9f1087d3b64.txt`).
- **Manuelle Einmal-Schritte (0 €) im Browser:**
  1. **Google Search Console:** Property `https://tapwing-keyboard.mixxermannipropvp.workers.dev/` per HTML-Tag oder DNS verifizieren und `https://tapwing-keyboard.mixxermannipropvp.workers.dev/sitemap.xml` einreichen.
  2. **Bing Webmaster Tools:** Property importieren/verifizieren und `sitemap.xml` einreichen (künftige URLs gehen über IndexNow automatisch mit raus).
  3. **Brave Search:** Startseite einmalig über das kostenlose Brave-Einreichungsformular melden; echtes Wachstum entsteht durch Traffic von Brave-Nutzern und offene Erlaubnis für `BraveBot`.

---

## 3. Google Play Store ASO (`docs/play-store/`)

- **DE (`de-DE`):** Titel `Tapwing: Offline-Tastatur` (25/30 Zeichen), Kurzbeschreibung `Private QWERTZ-Tastatur mit Offline-Diktat – ohne Tracking.` (59/80 Zeichen).
- **EN (`en-US`):** Titel `Tapwing: Offline Keyboard` (25/30 Zeichen), Kurzbeschreibung `Private QWERTY/QWERTZ keyboard with offline dictation – no tracking.` (68/80 Zeichen).
- **Screenshots:** Erste 3 Play-Store-Screenshots sollten direkt **Tippen (QWERTZ)**, **Offline-Diktat**, **3-Schritte-Aktivierung** und **Gboard-.zip-Import** zeigen, um Deinstallationsraten niedrig zu halten.
- **Nach erstem organischem Traffic:** Ein kostenloses **Store Listing Experiment** in der Play Console testen (z. B. erstes Screenshot-Motiv) und erst nach statistischer Signifikanz übernehmen.

---

## 4. GitHub-Repository & kostenlose Verzeichnisse (nach Play-Launch)

- **GitHub About / Topics:** Kategorie-Beschreibung, Website-URL und 20 Such-Topics (`android-keyboard`, `privacy`, `offline`, `qwertz`, `gboard-alternative`, `offline-dictation`, ...) gesetzt; `docs/screenshots/social-preview-1280x640.jpg` im GitHub-Repository unter *Settings → General → Social preview* hochladen.
- **Kostenlose Launches (erst mit öffentlicher Play-URL):**
  - **AlternativeTo:** Als kostenlose Alternative zu *Gboard*, *SwiftKey* und *HeliBoard* einreichen (ohne 5-$-Priority-Gebühr).
  - **Product Hunt & Show HN (`news.ycombinator.com/submit`):** Zeitlich versetzt mit Fokus auf *Privacy + Offline-Diktat + Gboard-.zip-Import*.
  - **Reddit (`r/fossdroid`, `r/droidappshowcase`, `r/Privacy`, `r/degoogle`, `r/Android`, `r/SideProject`):** Subreddit-Regeln beachten, transparent als Entwickler vorstellen („Ich habe Tapwing gebaut…“) und konkrete Fragen ehrlich beantworten.
