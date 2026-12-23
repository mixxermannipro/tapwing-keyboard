#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT_DIR"

if [ -z "${JAVA_HOME:-}" ] && [ -d "$HOME/.local/share/jdks/temurin-21" ]; then
    export JAVA_HOME="$HOME/.local/share/jdks/temurin-21"
fi

OUT_FILE="${1:-scripts/dictation-eval/latest_eval.json}"
ENFORCE="${2:-false}"
AUDIO_MANIFEST="${3:-}"

TAPWING_EVAL_OUT="$ROOT_DIR/$OUT_FILE" TAPWING_EVAL_ENFORCE="$ENFORCE" \
./gradlew :app:testPlayDebugUnitTest \
    --tests "com.tapwing.keyboard.voice.DictationEvalSuiteTest" \
    --rerun-tasks \
    --no-daemon

echo "Saved evaluation report to $OUT_FILE:"
cat "$OUT_FILE"

if [ -n "$AUDIO_MANIFEST" ]; then
    python3 scripts/dictation-eval/eval_audio_pipeline.py --manifest "$AUDIO_MANIFEST"
else
    python3 scripts/dictation-eval/eval_audio_pipeline.py --dry-run-fixtures
fi
