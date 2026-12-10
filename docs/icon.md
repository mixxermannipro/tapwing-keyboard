# Tapwing App-Symbol (Adaptive Icon, Dunkelmodus-Standard & Light-Variante)

Dieses Dokument beschreibt Design, Farbwerte, Kontraste, Sicherheitszone und das plattformbedingte Verhalten des Tapwing-Launcher-Symbols. Das Symbol zeigt seit dem Icon-Refresh eine **Flügel-Form aus getreppten Tastenkappen** mit einer **Enter-Pfeiltaste** links; der Dunkelmodus-Entwurf ist der **Standard** (Standard-App-Icon und Standard-Logo auf Website/Dokumentation), der Hellmodus-Entwurf dient als **helle Light-Variante** bzw. in Light-Previews.

## 1. Farbwerte & Kontrast

| Ebene / Element | Farbwert | Zweck | WCAG-Kontrast |
|---|---|---|---|
| Hintergrund-Kachel (`ic_launcher_background.xml`) | `#FF1D1E23` | Near-black, leicht kühl getöntes Dunkel der Dunkelmodus-Designquelle (nahezu neutral, Kanalabstand ≤ 8) | Basis |
| Flügel-Tastenkappen (`ic_launcher_foreground.xml`) | `#FFECEAE5` | Creme-Weiße Tastenkappen-Fläche, als Even-Odd-Fläche mit ausgesparten Kappen-Abständen und Enter-Pfeil | **≈ 13,8 : 1** auf `#1D1E23` |
| Monochrom-Silhouetten-Ebene (`ic_launcher_monochrome.xml`) | `#FF000000` (`evenOdd`) | Flügel-Silhouette mit ausgestanzten Kappen-Abständen & Enter-Pfeil für Android 13+ Themed Icons | Durch Launcher-Palette bestimmt |

Der Kontrast zwischen Kachel und Flügelfläche liegt deutlich über der Mindestanforderung von **4,5 : 1** und wird von [`LauncherIconTest.kt`](../app/src/test/java/com/tapwing/keyboard/LauncherIconTest.kt) automatisiert geprüft.

## 2. Geometrie & 66-dp-Sicherheitszone

- Viewport: `108dp × 108dp` (Standard für Android `<adaptive-icon>`).
- Sichtbare Launcher-Maske: zentrale `72dp × 72dp` (`18..90`).
- Garantierte Sicherheitszone ohne Beschnitt durch runde, Squircle- oder Tropfen-Masken: `66dp`-Kreis um `(54, 54)` (Radius `33dp`, Bounding-Box `21..87`).
- Die Flügel-Silhouette wurde aus der Dunkelmodus-Designquelle getracet (Marching-Squares-Konturen, Douglas-Peucker-Vereinfachung) und radial um `(54, 54)` eingepasst: maximaler Abstand vom Mittelpunkt `32 dp` (Sicherheitszone `33 dp`), damit die Flügelspitzen auch unter runden Launcher-Masken nicht beschnitten werden.
- Die Zwischenräume der Tastenkappen und der Enter-Pfeil sind als Aussparungen (`fillType="evenOdd"`) ausgeführt; dadurch bleiben sie auch auf der Monochrom-Ebene saubere Negativflächen.

## 3. Dunkelmodus-Standard, Light-Variante & Themed Icons

1. **Dunkelmodus ist der Standard:** `ic_launcher.xml` und `ic_launcher_round.xml` kombinieren die dunkle Kachel (`#1D1E23`) mit der hellen Flügel-Silhouette. Dasselbe dunkle Symbol ist das Standard-Logo auf Website (`site/public/assets/tapwing-icon.png`) und in der Dokumentation.
2. **Light-Variante:** Der Hellmodus-Entwurf (creme-farbene Kachel mit dunkelblauem Flügel) wird als helle Variante in den Vorschauen geführt (`light-squircle.png`, `light-round.png`) und ist der Gegenpart zum Dunkelmodus-Standard.
3. **Keine automatische `-night`-Umschaltung bei Launcher-Symbolen:** Stock-Android- und die meisten OEM-Launcher (u. a. Pixel Launcher, MagicOS) laden `<adaptive-icon>`-Ressourcen beim App-Start/Icon-Caching **ohne** die UI-Mode-Konfiguration (`drawable-night`) für App-Icons neu auszuwerten. Eine separate `drawable-night`-Kachel würde daher auf den meisten Geräten ignoriert oder inkonsistent zwischengespeichert; deshalb bleibt das dunkle Symbol der einzige app-interne Standard.
4. **Dynamische Anpassung über `<monochrome>` (Android 13+ Themed Icons):** Beide Adaptiv-Icons enthalten `<monochrome android:drawable="@drawable/ic_launcher_monochrome" />`. Aktiviert der Nutzer im Launcher *Themed Icons* / symbolbasierte Farbgebung, färbt Android (und kompatible Launcher) das Symbol automatisch dunkel im Dunkelmodus und hell im Hellmodus passend zum Hintergrundbild ein — die Light-Variante wirkt damit themenabhängig ohne separate Ressource.

## 4. Vorschauen & Generierung

Alle PNG-Vorschauen sowie das 512×512-Store-Symbol (`docs/screenshots/tapwing-icon.png`) werden direkt aus den Android-XML-Vektordateien über [`scripts/icon-preview.sh`](../scripts/icon-preview.sh) erzeugt:

- Dunkle Kachel, Standard (Squircle): [`docs/icon-previews/dark-squircle.png`](icon-previews/dark-squircle.png)
- Dunkle Kachel, Standard (Rund): [`docs/icon-previews/dark-round.png`](icon-previews/dark-round.png)
- Light-Variante (Squircle): [`docs/icon-previews/light-squircle.png`](icon-previews/light-squircle.png)
- Light-Variante (Rund): [`docs/icon-previews/light-round.png`](icon-previews/light-round.png)
- Themed Icon (Dunkelmodus): [`docs/icon-previews/themed-dark.png`](icon-previews/themed-dark.png)
- Themed Icon (Hellmodus): [`docs/icon-previews/themed-light.png`](icon-previews/themed-light.png)
- Sicherheitszone (108 dp / 72 dp / 66 dp): [`docs/icon-previews/safe-zone-108dp.png`](icon-previews/safe-zone-108dp.png)
- Play-Store-Symbol (512 × 512): [`docs/screenshots/tapwing-icon.png`](screenshots/tapwing-icon.png)

Die beiden Light-Variante-Previews werden aus dem Hellmodus-Designentwurf (JPEG-Quelle) per Squircle-/Rund-Maske erzeugt und liegen eingecheckt unter `docs/icon-previews/`; die übrigen Vorschauen entstehen reproduzierbar aus den Vektoren.

## 5. Verifikation

- **Unit-Test:** [`LauncherIconTest.kt`](../app/src/test/java/com/tapwing/keyboard/LauncherIconTest.kt) prüft Manifest-Referenzen, `<background>`/`<foreground>`/`<monochrome>` in beiden `mipmap-anydpi-v26`-Dateien, die 66-dp-Sicherheitszone aller Pfadkoordinaten sowie Kontrast (`>= 4.5:1`) und den nahezu neutralen Dunkelwert der Kachel.
- **Vorschau-Render:** `scripts/icon-preview.sh` rendert die Vektoren ohne Fehler; die Sichtprüfung der Generierten (Squircle, Rund, Themed, Light) erfolgt visuell in diesem Dokument verlinkt.
- **Ehrlicher Stand zur Geräteprüfung:** Eine abschließende Sichtprüfung im echten App-Drawer (OEM-Launcher, aktivierter/deaktivierter Dunkelmodus) steht aus und wird als nächster Schritt im PR-Check bzw. auf dem Gerät nachgeholt; die Unit-Tests und Vorschau-Render sind auf dem Branch grün.