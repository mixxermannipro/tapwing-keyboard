#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MISSING=()
while IFS= read -r -d '' file; do
    # REUSE-IgnoreStart
    if ! head -n 5 "$file" | grep -q "SPDX-License-Identifier: GPL-3.0-or-later"; then
    # REUSE-IgnoreEnd
        MISSING+=("$file")
    fi
done < <(find app/src -type f -name "*.kt" -print0 | sort -z)

if [ "${#MISSING[@]}" -gt 0 ]; then
    # REUSE-IgnoreStart
    echo "ERROR: Missing or wrong SPDX-License-Identifier: GPL-3.0-or-later header in ${#MISSING[@]} Kotlin file(s):"
    # REUSE-IgnoreEnd
    printf '  %s\n' "${MISSING[@]}"
    exit 1
fi

TOTAL=$(find app/src -type f -name "*.kt" | wc -l)
echo "OK: All ${TOTAL} Kotlin files under app/src/ carry the GPL-3.0-or-later SPDX header."
