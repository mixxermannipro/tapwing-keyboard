# Voluntary Local Dialect Recording Guide (50 Sentences, ~5 Minutes)

This optional guide helps the device owner record 50 short Bavarian / accented German test utterances **strictly locally** (outside Git) to benchmark real acoustic recognition on Tapwing.

## Privacy & Consent Rules
- All recordings stay on your own local filesystem (default: `$HOME/.local/share/tapwing-dialect-samples/`).
- **Never** commit audio files or personal transcripts to the Git repository.
- Only record yourself or consenting volunteers.

## Quick Start (5 Minutes)
1. Run the helper script from the repository root:
   ```bash
   ./scripts/record-dialect-sample.sh
   ```
2. Read each displayed prompt naturally (e.g. Bavarian or accented Standard German) and press **Enter** when done with each sentence.
3. The script saves 16 kHz mono WAV files (`01.wav` .. `50.wav`) alongside `manifest.tsv` (`audio_path \t reference_text`) locally outside the repo.
4. Test the recordings in Tapwing on your phone (`Settings -> Voice Dictation -> Dialekt / Akzent-Modus`) using both **Local (Sherpa-ONNX)** and **Cloud (Gemini)** and compare against the reference text.
