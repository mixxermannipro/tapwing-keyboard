#!/usr/bin/env bash
# Verify 16 KB ELF PT_LOAD alignment (and no executable stacks) for every
# 64-bit .so inside release AABs (Issues #264/#358). CI runs this script on
# BOTH the playRelease and fossRelease bundles; use it locally before Play
# uploads or F-Droid/IzzyOnDroid submissions.
# Usage: scripts/check-16kb-alignment.sh [path/to/bundle.aab ...]
# With no arguments, both flavor bundles are checked (built if missing).
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [ $# -eq 0 ]; then
    set -- app/build/outputs/bundle/playRelease/app-play-release.aab \
           app/build/outputs/bundle/fossRelease/app-foss-release.aab
fi

for AAB in "$@"; do
    if [ ! -f "$AAB" ]; then
        echo "AAB not found at $AAB — building unsigned release bundle..."
        case "$AAB" in
            *fossRelease*|*foss*) ./gradlew :app:bundleFossRelease --no-daemon ;;
            *) ./gradlew :app:bundlePlayRelease --no-daemon ;;
        esac
    fi

    python3 - "$AAB" <<'PY'
import os, struct, sys, zipfile

aab = sys.argv[1]
bad, checked = [], 0
with zipfile.ZipFile(aab) as zf:
    for info in zf.infolist():
        if not info.filename.endswith(".so"):
            continue
        data = zf.read(info.filename)
        if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:  # 64-bit only
            continue
        checked += 1
        e_phoff = struct.unpack_from("<Q", data, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
        aligns, exec_load = [], False
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            p_type, p_flags, _, _, _, _, _, p_align = struct.unpack_from("<IIQQQQQQ", data, off)
            if p_type == 1:  # PT_LOAD
                aligns.append(p_align)
            elif p_type == 0x6474E551 and p_flags & 0x1:  # PT_GNU_STACK with PF_X
                exec_load = True
        if not aligns or any(a < 16384 for a in aligns) or exec_load:
            bad.append((info.filename, aligns, exec_load))

print(f"Verified {checked} 64-bit .so libraries in {aab}")
if bad:
    for name, aligns, exec_load in bad:
        print(f"ERROR: {name} PT_LOAD alignment={aligns} exec_stack={exec_load}", file=sys.stderr)
    sys.exit(1)
print("16KB_ALIGN_OK")
PY
done
