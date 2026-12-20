#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Select CI checks for the exact tree being tested; unknown changes run more."""

import re
import subprocess
import sys


def classify(paths):
    android = website = False
    for path in paths:
        if path.startswith(b"site/") or path in {
            b"scripts/check-website.sh",
            b"scripts/generate-sitemap.mjs",
        }:
            website = True
        elif path.startswith(b".github/workflows/") or path == b"scripts/ci-scope.py":
            # Workflow edits may affect either path. Validate both.
            android = website = True
        elif path.startswith(b"docs/") and path.endswith(b".md"):
            continue
        elif path in {
            b"AGENTS.md", b"README.md", b"CHANGELOG.md", b"CONTRIBUTING.md",
            b"PLAY_STORE_GUIDE.md", b"PRIVACY_POLICY.md", b"SECURITY.md", b"TRADEMARKS.md",
        }:
            continue
        else:
            android = True
    return android, website


def changes(base, head):
    if not all(re.fullmatch(r"[0-9a-f]{40}", sha) and int(sha, 16) for sha in (base, head)):
        raise ValueError("no usable comparison commits")
    # Treat renames as deletions + additions so both paths are classified.
    result = subprocess.run(
        ["git", "diff", "--name-only", "--no-renames", "-z", base, head, "--"],
        capture_output=True, check=True,
    )
    return [path for path in result.stdout.split(b"\0") if path]


if __name__ == "__main__":
    try:
        android, website = classify(changes(*sys.argv[1:]))
    except (ValueError, subprocess.CalledProcessError):
        print("Could not compare commits; checking Android and website.", file=sys.stderr)
        android = website = True
    print(f"android={str(android).lower()}\nwebsite={str(website).lower()}")
