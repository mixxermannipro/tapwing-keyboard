#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Voluntary local 50-sentence dialect recording helper (stores nothing inside Git).
set -euo pipefail

OUT_DIR="${1:-$HOME/.local/share/tapwing-dialect-samples/$(date +%Y%m%d-%H%M%S)}"
mkdir -p "$OUT_DIR"
MANIFEST="$OUT_DIR/manifest.tsv"
: > "$MANIFEST"

PROMPTS=(
  "Servus, i hob heit koa Zeit fürs Meeting."
  "Griaß di Manuel, basst morgen um zehne?"
  "Mia san glei dahoam und macha a Brotzeit."
  "Des is a bisserl knapp, aber des geht scho."
  "I woaß ned, ob des heit noch kimmt."
  "Bringst ma bitte zwoa Brezn und a Semmel mit?"
  "Oida, des war gestern auf der Wiesn echt a Gaudi."
  "Pfiat di, bis moing im Büro!"
  "Es gibt heit nix Neichs zum Projektstatus."
  "Kimmst du nachad noch auf an Kaffee vorbei?"
  "Des basst ois, freilich mach ma des so."
  "I muass glei noch kurz dahoam anruafa."
  "Hamma des ned scho am Dienstag ausgmacht?"
  "Schaugn ma mal, wia des Wetter am Wochenende werd."
  "Des war g'scheit guat, dankschee für dei Hilfe."
  "A Maß Radler und a Portion Obatzda bitte."
  "Mei Spezl hat g'sagt, er kimmt a bisserl später."
  "Des geht si heit nimma aus, mach ma's morgen."
  "Ich treffe mich um three o'clock mit dem Team."
  "Çağrı und Şükran kommen heute etwas später."
  "Łukasz und Jiří prüfen das neue Release."
  "Ṭāriq und Ḥasan schicken die Unterlagen gleich."
  "Kannst du das bitte nochmal kurz durchschauen?"
  "Wir brauchen noch zwei Plätze im Biergarten."
  "Das ist mir ehrlich gesagt komplett wurscht."
  "Gell, du denkst noch an den Termin am Freitag?"
  "Servus zsam, fangen wir direkt pünktlich an."
  "I hob des Dokument scho gestern weggschickt."
  "Des schaut sauba aus, basst genau so."
  "Sei fei vorsichtig auf der Straße, es regnet stark."
  "Kaiserschmarrn mit Apfelmus wär jetzt guat."
  "Wo san denn meine Schlüssel scho wieder?"
  "Mir ham heit noch drei Gespräche vor uns."
  "Sag bitte Bescheid, sobald du angekommen bist."
  "Des is fei ned so einfach wie ma denkt."
  "Magst du lieber a Weißwurst oder an Leberkas?"
  "Dawei kannst du schon mal den Entwurf öffnen."
  "Ich ruf dich nach dem Mittagessen wieder an."
  "Wann fährt denn der nächste Zug nach München?"
  "Die Präsentation für den Kunden ist fast fertig."
  "Bitte schick mir die Adresse per Nachricht."
  "Mir san gestern noch lang zam gsessn."
  "Etz schau ma erst einmal, was dabei rauskommt."
  "Kannst du mir ein paar Stichpunkte notieren?"
  "Das klingt professionell, genau so lassen wir es."
  "I frei mi scho aufs Wochenende in den Bergen."
  "Am Montag um neun Uhr starten wir den Sprint."
  "Bitte vergiss das nicht bis heute Abend."
  "Danke dir vielmals und einen schönen Feierabend!"
  "Pfiati, mach's guad und bis bald!"
)

if ! command -v arecord >/dev/null 2>&1; then
  echo "INFO: 'arecord' (alsa-utils) not found. Writing prompt list only to $MANIFEST"
  for i in "${!PROMPTS[@]}"; do
    printf '%02d.wav\t%s\n' "$((i + 1))" "${PROMPTS[$i]}" >> "$MANIFEST"
  done
  echo "Prompts written to $MANIFEST"
  exit 0
fi

echo "Saving voluntary local samples to: $OUT_DIR"
echo "Press Enter to start each sentence, then Enter again to stop recording."
for i in "${!PROMPTS[@]}"; do
  idx=$(printf '%02d' "$((i + 1))")
  wav="$OUT_DIR/${idx}.wav"
  prompt="${PROMPTS[$i]}"
  echo
  echo "[$idx/50] $prompt"
  read -r -p "Press Enter to record (or Ctrl+C to stop)..."
  arecord -q -f S16_LE -r 16000 -c 1 "$wav" &
  rec_pid=$!
  read -r -p "Recording... Press Enter to stop."
  kill -INT "$rec_pid" >/dev/null 2>&1 || true
  wait "$rec_pid" >/dev/null 2>&1 || true
  printf '%s\t%s\n' "$wav" "$prompt" >> "$MANIFEST"
done

echo "Done! 50 local samples recorded to $OUT_DIR"
