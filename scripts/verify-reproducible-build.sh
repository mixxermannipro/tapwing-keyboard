#!/usr/bin/env bash
# Verify a Tapwing release APK: SHA-256 against the release SHA256SUMS.txt
# manifest and, on request, the SLSA build-provenance attestation that the
# release workflow attached to the signed artifacts (Issues #368-#370).
#
# Usage:
#   scripts/verify-reproducible-build.sh [--sums <SHA256SUMS.txt>] [--attest] <apk> [<apk> ...]
#
# Without --sums, a SHA256SUMS.txt next to the first APK (or in the current
# directory) is used. Prints PASS/FAIL per artifact and exits non-zero if
# any check fails. --attest additionally runs:
#   gh attestation verify <apk> --owner mixxermannipro
set -euo pipefail

OWNER="mixxermannipro"
SUMS=""
ATTEST=0
APKS=()

while [ $# -gt 0 ]; do
    case "$1" in
        --sums)
            [ $# -ge 2 ] || { echo "FAIL: --sums needs a path argument" >&2; exit 2; }
            SUMS="$2"; shift 2 ;;
        --attest)
            ATTEST=1; shift ;;
        -h|--help)
            sed -n '2,13p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
        --*)
            echo "FAIL: unknown option '$1'" >&2; exit 2 ;;
        *)
            APKS+=("$1"); shift ;;
    esac
done

[ "${#APKS[@]}" -gt 0 ] || { echo "FAIL: no APK given (see --help)" >&2; exit 2; }

if [ -z "$SUMS" ]; then
    first_dir="$(dirname "${APKS[0]}")"
    if [ -f "$first_dir/SHA256SUMS.txt" ]; then
        SUMS="$first_dir/SHA256SUMS.txt"
    elif [ -f "./SHA256SUMS.txt" ]; then
        SUMS="./SHA256SUMS.txt"
    else
        echo "FAIL: no SHA256SUMS.txt found — pass --sums <path>" >&2
        exit 1
    fi
fi
[ -f "$SUMS" ] || { echo "FAIL: sums file not found: $SUMS" >&2; exit 1; }

failures=0
for apk in "${APKS[@]}"; do
    if [ ! -f "$apk" ]; then
        echo "FAIL: artifact not found: $apk" >&2
        failures=$((failures + 1))
        continue
    fi
    base="$(basename "$apk")"
    expected="$(awk -v f="$base" '$2 == f || $2 == "*" f {print $1; exit}' "$SUMS")"
    actual="$(sha256sum "$apk" | awk '{print $1}')"
    if [ -z "$expected" ]; then
        echo "FAIL: $base has no entry in $SUMS" >&2
        failures=$((failures + 1))
    elif [ "$expected" = "$actual" ]; then
        echo "PASS: $base sha256=$actual"
    else
        echo "FAIL: $base sha256 mismatch (expected $expected, got $actual)" >&2
        failures=$((failures + 1))
    fi

    if [ "$ATTEST" -eq 1 ]; then
        if ! command -v gh >/dev/null 2>&1; then
            echo "FAIL: --attest needs the GitHub CLI (gh) in PATH" >&2
            failures=$((failures + 1))
        elif gh attestation verify "$apk" --owner "$OWNER"; then
            echo "PASS: $base build provenance attestation verified (owner=$OWNER)"
        else
            echo "FAIL: $base build provenance attestation verification failed" >&2
            failures=$((failures + 1))
        fi
    fi
done

if [ "$failures" -gt 0 ]; then
    echo "RESULT: FAIL ($failures failing check(s))" >&2
    exit 1
fi
echo "RESULT: PASS"
