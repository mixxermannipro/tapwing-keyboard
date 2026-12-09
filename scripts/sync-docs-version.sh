#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Sync README, Play docs and website metadata with version.properties.
# Usage: ./scripts/sync-docs-version.sh [--check]
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
exec python3 "$ROOT_DIR/scripts/sync_docs_version.py" "$@"
