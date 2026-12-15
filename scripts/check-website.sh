#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."

for script in site/public/js/*.js site/public/js/*.mjs; do
    node --check "$script"
done
node site/public/js/demo-engine.test.mjs
node scripts/generate-sitemap.mjs --check
