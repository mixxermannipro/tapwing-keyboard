#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [ -f "version.properties" ]; then
    VERSION_NAME=$(grep -E '^versionName=' version.properties | head -n 1 | cut -d'=' -f2- | tr -d '[:space:]')
    VERSION_CODE=$(grep -E '^versionCode=' version.properties | head -n 1 | cut -d'=' -f2- | tr -dc '0-9')
else
    VERSION_NAME=$(grep -E 'versionName\s*=' app/build.gradle.kts | head -n 1 | cut -d'"' -f2)
    VERSION_CODE=$(grep -E 'versionCode\s*=' app/build.gradle.kts | head -n 1 | tr -dc '0-9')
fi

if [ -z "$VERSION_NAME" ] || [ -z "$VERSION_CODE" ]; then
    echo "ERROR: Could not read versionName / versionCode"
    exit 1
fi

MAJOR_MINOR=$(printf '%s' "$VERSION_NAME" | sed -E 's/^([0-9]+\.[0-9]+)\..*/\1/')
echo "Checking docs consistency for v${VERSION_NAME} (series ${MAJOR_MINOR}.x, versionCode=${VERSION_CODE})..."

FILES=(
    "README.md"
    "docs/README.en.md"
    "CHANGELOG.md"
    "PLAY_STORE_GUIDE.md"
    "docs/play-store/DATA_SAFETY_AND_REVIEW.md"
    "docs/play-store/STORE_LISTING_DE.md"
    "docs/play-store/STORE_LISTING_EN.md"
)

FAILED=0
for f in "${FILES[@]}"; do
    if [ ! -f "$f" ]; then
        echo "ERROR: Missing expected doc file: $f"
        FAILED=1
        continue
    fi
    if ! grep -qF "${MAJOR_MINOR}." "$f"; then
        echo "ERROR: $f does not mention version series ${MAJOR_MINOR}.x"
        FAILED=1
    fi
done

if ! grep -qE "versionCode\s*=\s*[0-9]+" docs/play-store/DATA_SAFETY_AND_REVIEW.md; then
    echo "ERROR: docs/play-store/DATA_SAFETY_AND_REVIEW.md does not document versionCode"
    FAILED=1
fi

if [ -f "PRIVACY_POLICY.md" ] && [ -f "site/public/privacy.html" ]; then
    POLICY_DATE=$(grep -E "Effective Date / Stand:" PRIVACY_POLICY.md | grep -oE "[0-9]{4}-[0-9]{2}-[0-9]{2}" | head -n 1 || true)
    SITE_DATE=$(grep -E "Stand / Effective Date:" site/public/privacy.html | grep -oE "[0-9]{4}-[0-9]{2}-[0-9]{2}" | head -n 1 || true)
    if [ -z "$POLICY_DATE" ] || [ -z "$SITE_DATE" ] || [ "$POLICY_DATE" != "$SITE_DATE" ]; then
        echo "ERROR: Privacy date mismatch: PRIVACY_POLICY.md='$POLICY_DATE' vs site/public/privacy.html='$SITE_DATE'"
        FAILED=1
    fi
else
    echo "ERROR: Missing PRIVACY_POLICY.md or site/public/privacy.html"
    FAILED=1
fi

echo "Checking generated README/website version references..."
if ! "$ROOT_DIR/scripts/sync-docs-version.sh" --check; then
    echo "ERROR: README, Play docs or website metadata is stale. Run ./scripts/sync-docs-version.sh and commit the result."
    FAILED=1
fi

if [ "$FAILED" -ne 0 ]; then
    exit 1
fi

echo "OK: All docs match series ${MAJOR_MINOR}.x (current v${VERSION_NAME}, versionCode=${VERSION_CODE}) and privacy date ${POLICY_DATE}."
