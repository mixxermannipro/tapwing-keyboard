# Tapwing App-Symbol (Adaptive Icon, Dunkelmodus & Themed Icons)

Dieses Dokument beschreibt Design, Farbwerte, Kontraste, Sicherheitszone und das plattformbedingte Verhalten des Tapwing-Launcher-Symbols (`#111`).

## 1. Farbwerte & Kontrast

Ziel ist eine dunkle, neutrale Kachel (wie bei System- und Drittanbieter-Apps im Dunkelmodus), auf der die Tapwing-Markenidentität (Tastenkappe mit violettem Flügel und Funke) klar lesbar bleibt:

| Ebene / Element | Farbwert | Zweck | WCAG-Kontrast |
|---|---|---|---|
| Hintergrund-Kachel (`ic_launcher_background.xml`) | `#FF2A2A2A` | Neutrales Dunkelgrau ohne Verlauf (passt zu `#282828`–`#2B2B2B`-Kacheln im Dunkelmodus) | Basis |
| Tastenkappe (`ic_launcher_foreground.xml`) | `#FFF5EEFC` | Helle, minimal getönte Tastenkappe | **12,66 : 1** auf `#2A2A2A` |
| Oberer Flügel & Funke (`ic_launcher_foreground.xml`) | `#FF6750A4` | Primäres Tapwing-Violett | **5,68 : 1** auf `#F5EEFC` |
| Unterer Flügel (`ic_launcher_foreground.xml`) | `#FF7459BD` | Sekundäres Tapwing-Violett | **4,74 : 1** auf `#F5EEFC` |
| Monochrom-Silhouetten-Ebene (`ic_launcher_monochrome.xml`) | `#FF000000` (`evenOdd`) | Tastenkappe mit ausgestanztem Flügel & Funke für Android 13+ Themed Icons | Durch Launcher-Palette bestimmt |

Alle Kontrastwerte liegen deutlich über der Mindestanforderung von **4,5 : 1**.

## 2. Geometrie & 66-dp-Sicherheitszone

- Viewport: `108dp × 108dp` (Standard für Android `<adaptive-icon>`).
- Sichtbare Launcher-Maske: zentrale `72dp × 72dp` (`18..90`).
- Garantierte Sicherheitszone ohne Beschnitt durch runde, Squircle- oder Tropfen-Masken: `66dp`-Kreis um `(54, 54)` (Radius `33dp`, Bounding-Box `21..87`).
- Tastenkappe: `x ∈ [25, 83]`, `y ∈ [32, 76]`, Eckenradius `11dp`. Maximaler Abstand vom Mittelpunkt `(54, 54)`:
  $$\sqrt{(72 - 54)^2 + (65 - 54)^2} + 11 = \sqrt{18^2 + 11^2} + 11 \approx 32{,}10\text{ dp} \le 33{,}00\text{ dp}$$
- Flügel und Funke liegen vollständig innerhalb der Tastenkappe und berühren sich nicht (wichtig für saubere `evenOdd`-Aussparungen in der Monochrom-Ebene).

## 3. Verhalten in Dunkelmodus, Hellmodus & Themed Icons

Wie Android mit adaptiven App-Symbolen umgeht (ehrlich eingeordnet):

1. **Keine automatische `-night`-Umschaltung bei Launcher-Symbolen:** Stock-Android- und die meisten OEM-Launcher (u. a. Pixel Launcher, MagicOS) laden `<adaptive-icon>`-Ressourcen beim App-Start/Icon-Caching **ohne** die UI-Mode-Konfiguration (`drawable-night`) für App-Icons neu auszuwerten. Eine separate `drawable-night`-Kachel würde daher auf den meisten Geräten ignoriert oder inkonsistent zwischengespeichert.
2. **Dynamische Anpassung über `<monochrome>` (Android 13+ Themed Icons):** Beide Adaptiv-Icons (`mipmap-anydpi-v26/ic_launcher.xml` und `ic_launcher_round.xml`) enthalten jetzt `<monochrome android:drawable="@drawable/ic_launcher_monochrome" />`. Aktiviert der Nutzer im Launcher *Themed Icons* / symbolbasierte Farbgebung, färbt Android (und kompatible Launcher) das Symbol automatisch dunkel im Dunkelmodus und hell im Hellmodus passend zum Hintergrundbild ein.
3. **Ohne Themed Icons (Standardform):** Die Kachel nutzt ein neutrales Dunkelgrau (`#2A2A2A`) statt des früheren violetten Verlaufs. Dadurch fügt sich das Tapwing-Symbol im Dunkelmodus nahtlos neben Apps wie Einstellungen, Karten, YouTube, Gmail oder Fotos ein und bleibt auch im Hellmodus mit seiner hellen Tastenkappe klar erkennbar.

## 4. Vorschauen & Generierung

Alle PNG-Vorschauen sowie das 512×512-Store-Symbol (`docs/screenshots/tapwing-icon.png`) werden direkt aus den Android-XML-Vektordateien über [`scripts/icon-preview.sh`](../scripts/icon-preview.sh) erzeugt:

- Dunkle Kachel (Squircle): [`docs/icon-previews/dark-squircle.png`](icon-previews/dark-squircle.png)
- Dunkle Kachel (Rund): [`docs/icon-previews/dark-round.png`](icon-previews/dark-round.png)
- Themed Icon (Dunkelmodus): [`docs/icon-previews/themed-dark.png`](icon-previews/themed-dark.png)
- Themed Icon (Hellmodus): [`docs/icon-previews/themed-light.png`](icon-previews/themed-light.png)
- Sicherheitszone (108 dp / 72 dp / 66 dp): [`docs/icon-previews/safe-zone-108dp.png`](icon-previews/safe-zone-108dp.png)
- Play-Store-Symbol (512 × 512): [`docs/screenshots/tapwing-icon.png`](screenshots/tapwing-icon.png)

## 5. Verifikation

- **Unit-Test:** [`LauncherIconTest.kt`](../app/src/test/java/com/tapwing/keyboard/LauncherIconTest.kt) prüft Manifest-Referenzen, `<background>`/`<foreground>`/`<monochrome>` in beiden `mipmap-anydpi-v26`-Dateien, die 66-dp-Sicherheitszone aller Pfadkoordinaten sowie Kontrast (`>= 4.5:1`) und neutralen Grauwert der Kachel.
- **Emulator-Prüfung (`tapwing-local-36`, Android 16 / API 36):** Debug-APK installiert und im App-Drawer bei aktiviertem und deaktiviertem Dunkelmodus (`cmd uimode night yes` / `no`) visuell per Screenshot geprüft: kein Beschnitt innerhalb der runden Maske, neutralgraue `#2A2A2A`-Kachel und scharfer Vordergrund in beiden Modi (bestätigt zudem, dass Stock-Launcher ohne *Themed Icons* das Standardsymbol nicht automatisch nach `uimode` umladen).
- **Hinweis für echtes Gerät:** Da der drahtlose ADB-Kopplungsport `37545` auf dem Zielgerät bereits geschlossen war (`Connection refused`), steht die abschließende Sichtprüfung im Honor-MagicOS-Launcher unter *Eigentümer prüft* im PR.
