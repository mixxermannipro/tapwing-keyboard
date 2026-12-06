#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MISSING=()
while IFS= read -r -d '' file; do
    if ! head -n 5 "$file" | grep -q "SPDX-License-Identifier:"; then
        MISSING+=("$file")
    fi
done < <(find app/src -type f -name "*.kt" -print0 | sort -z)

if [ "${#MISSING[@]}" -gt 0 ]; then
    echo "ERROR: Missing SPDX-License-Identifier header in ${#MISSING[@]} Kotlin file(s):"
    printf '  %s\n' "${MISSING[@]}"
    exit 1
fi

TOTAL=$(find app/src -type f -name "*.kt" | wc -l)
echo "OK: All ${TOTAL} Kotlin files under app/src/ carry an SPDX-License-Identifier header."
