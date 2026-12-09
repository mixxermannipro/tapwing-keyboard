#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Keep version references, README highlights and website metadata in sync.

Single source of truth:
  * ``version.properties``  -> versionName / versionCode
  * ``PRIVACY_POLICY.md``   -> privacy effective date
  * ``CHANGELOG.md``        -> latest release heading + section titles

Run without arguments to rewrite the generated blocks.  Run with ``--check``
to fail when a file would change (used by CI).  Run with ``--release`` inside
the release workflow to move ``[Unreleased]`` into the new version section.
"""

from __future__ import annotations

import argparse
import difflib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

BLOCK_START = "<!-- auto:latest-changes:start -->"
BLOCK_END = "<!-- auto:latest-changes:end -->"


def read(relative_path: str) -> str:
    return (ROOT / relative_path).read_text(encoding="utf-8")


def write(relative_path: str, content: str) -> None:
    (ROOT / relative_path).write_text(content, encoding="utf-8")


def prepare_release(name: str, code: str, date: str) -> bool:
    """Turn the topmost [Unreleased] section into the current release."""
    text = read("CHANGELOG.md")
    if re.search(rf"^## \[{re.escape(name)}\]", text, re.MULTILINE):
        return False
    match = re.search(r"^## \[Unreleased\][ \t]*$", text, re.MULTILINE)
    if not match:
        return False
    heading = f"## [{name}] — `versionCode = {code}` ({date})"
    replacement = f"## [Unreleased]\n\n{heading}"
    write("CHANGELOG.md", text[: match.start()] + replacement + text[match.end() :])
    return True


def full_version() -> tuple[str, str]:
    text = read("version.properties")
    name_match = re.search(r"^versionName=(.+)$", text, re.MULTILINE)
    code_match = re.search(r"^versionCode=(\d+)$", text, re.MULTILINE)
    if not name_match or not code_match:
        raise SystemExit("ERROR: version.properties lacks versionName or versionCode")
    return name_match.group(1).strip(), code_match.group(1)


def privacy_date() -> str:
    text = read("PRIVACY_POLICY.md")
    match = re.search(r"Effective Date / Stand:\*\*\s*`([0-9]{4}-[0-9]{2}-[0-9]{2})`", text)
    if not match:
        raise SystemExit("ERROR: PRIVACY_POLICY.md has no effective date")
    return match.group(1)


def changelog_sections() -> list[tuple[str, str, list[str]]]:
    """Return (label, date, subsection titles) for every changelog entry."""
    lines = read("CHANGELOG.md").splitlines()
    sections: list[tuple[str, str, list[str]]] = []
    index = 0
    while index < len(lines):
        line = lines[index]
        if not line.startswith("## ["):
            index += 1
            continue
        match = re.match(
            r"^## \[([^\]]+)\](?: — `versionCode = \d+`)?(?: \(([0-9-]+)\))?$",
            line,
        )
        end = next(
            (pos for pos in range(index + 1, len(lines)) if lines[pos].startswith("## ")),
            len(lines),
        )
        if match:
            titles = [line[4:].strip() for line in lines[index + 1 : end] if line.startswith("### ")]
            sections.append((match.group(1).strip(), (match.group(2) or "").strip(), titles))
        index = end
    return sections


def latest_changelog_section() -> tuple[str, str, list[str]]:
    """Prefer a populated Unreleased section, otherwise the newest release."""
    sections = changelog_sections()
    unreleased = next(
        (section for section in sections if section[0].lower() == "unreleased"),
        None,
    )
    if unreleased and unreleased[2]:
        return unreleased
    released = next(
        (section for section in sections if section[0].lower() != "unreleased"),
        None,
    )
    return released or ("", "", [])


def latest_changes_block(language: str) -> str:
    label, date, titles = latest_changelog_section()
    is_unreleased = label.lower() == "unreleased"

    if language == "de":
        heading = "### Nächste Änderungen" if is_unreleased or not label else "### Letzte Änderungen"
        changelog_link = "[Vollständiges Changelog](CHANGELOG.md)"
        if is_unreleased or not label:
            meta = f"**In Arbeit** · {changelog_link}"
        else:
            parts = [f"**{label}**"]
            if date:
                parts.append(date)
            parts.append(changelog_link)
            meta = " · ".join(parts)

        bullets = [f"- {title}" for title in titles[:8]]
        if len(titles) > 8:
            bullets.append("- …")
        body = [meta]
        if bullets:
            body.extend(["", *bullets])
    else:
        heading = "### Upcoming Changes" if is_unreleased or not label else "### Latest Changes"
        changelog_link = "[Full changelog](../CHANGELOG.md)"
        if is_unreleased or not label:
            meta = f"**Work in progress** · {changelog_link}"
        else:
            parts = [f"**{label}**"]
            if date:
                parts.append(date)
            parts.append(changelog_link)
            meta = " · ".join(parts)
        body = [meta]

    return "\n".join([BLOCK_START, heading, "", *body, BLOCK_END])


def replace_block(text: str, block: str, anchor: str) -> str:
    pattern = re.compile(re.escape(BLOCK_START) + r".*?" + re.escape(BLOCK_END), re.DOTALL)
    if pattern.search(text):
        return pattern.sub(block, text)
    index = text.find(anchor)
    if index < 0:
        raise SystemExit(f"ERROR: anchor '{anchor}' not found")
    return text[:index] + block + "\n\n" + text[index:]


def sync_readme(text: str, name: str, code: str) -> str:
    series = ".".join(name.split(".")[:2]) + ".x"
    text = re.sub(
        r"!\[Version [^\]]+\]\(https://img\.shields\.io/badge/Version-[0-9.]+-",
        f"![Version {name}](https://img.shields.io/badge/Version-{name}-",
        text,
    )
    text = re.sub(
        r"(> Tapwing `)[^`]+(` \(`versionCode = )\d+(`\))",
        rf"\g<1>{name}\g<2>{code}\g<3>",
        text,
    )
    text = re.sub(
        r"^(#{2,3} Highlights in `)[^`]+`[^\n]*$",
        rf"\g<1>{series}`",
        text,
        flags=re.MULTILINE,
    )
    return replace_block(text, latest_changes_block("de"), "## Screenshots")


def sync_readme_en(text: str, name: str, code: str) -> str:
    series = ".".join(name.split(".")[:2]) + ".x"
    text = re.sub(
        r"!\[Version [^\]]+\]\(https://img\.shields\.io/badge/Version-[0-9.]+-",
        f"![Version {name}](https://img.shields.io/badge/Version-{name}-",
        text,
    )
    text = re.sub(
        r"(Tapwing `)[^`]+(` \(`versionCode = )\d+(`\))",
        rf"\g<1>{name}\g<2>{code}\g<3>",
        text,
    )
    text = re.sub(
        r"^(#{2,3} Highlights in `)[^`]+`[^\n]*$",
        rf"\g<1>{series}`",
        text,
        flags=re.MULTILINE,
    )
    return replace_block(text, latest_changes_block("en"), "## What You Can Do")


def sync_data_safety(text: str, name: str, code: str) -> str:
    return re.sub(
        r"(Target release: \*\*Tapwing )[0-9.]+( \(`versionCode = )\d+(`)",
        rf"\g<1>{name}\g<2>{code}\g<3>",
        text,
    )


def sync_play_store_guide(text: str, name: str, code: str) -> str:
    text = re.sub(
        r"(## 1\. Ready-to-Use Play Console Release Package \(`v)[0-9.]+(`, `versionCode = )\d+(`\))",
        rf"\g<1>{name}\g<2>{code}\g<3>",
        text,
    )
    return re.sub(r"Tapwing-v[0-9]+\.[0-9]+\.[0-9]+-", f"Tapwing-v{name}-", text)


def sync_site_config(text: str, name: str) -> str:
    return re.sub(r"(currentVersion:\s*')[^']+(')", rf"\g<1>{name}\g<2>", text)


def sync_site_index(text: str, name: str) -> str:
    return re.sub(
        r"(<a[^>]*data-live-release[^>]*>)v[0-9.]+ · GitHub(</a>)",
        rf"\g<1>v{name} · GitHub\g<2>",
        text,
    )


def sync_site_privacy(text: str, date: str) -> str:
    return re.sub(
        r"(Stand / Effective Date: )[0-9]{4}-[0-9]{2}-[0-9]{2}",
        rf"\g<1>{date}",
        text,
    )


def collect_changes(name: str, code: str, date: str) -> list[tuple[str, str, str]]:
    targets = [
        ("README.md", lambda text: sync_readme(text, name, code)),
        ("docs/README.en.md", lambda text: sync_readme_en(text, name, code)),
        (
            "docs/play-store/DATA_SAFETY_AND_REVIEW.md",
            lambda text: sync_data_safety(text, name, code),
        ),
        ("PLAY_STORE_GUIDE.md", lambda text: sync_play_store_guide(text, name, code)),
        ("site/public/js/site-config.js", lambda text: sync_site_config(text, name)),
        ("site/public/index.html", lambda text: sync_site_index(text, name)),
        ("site/public/privacy.html", lambda text: sync_site_privacy(text, date)),
    ]

    changes: list[tuple[str, str, str]] = []
    for path, update in targets:
        if not (ROOT / path).is_file():
            continue
        old = read(path)
        new = update(old)
        if new != old:
            changes.append((path, old, new))
    return changes


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check",
        action="store_true",
        help="Do not write files; exit 1 when something is out of sync.",
    )
    parser.add_argument(
        "--release",
        action="store_true",
        help="Turn the current [Unreleased] changelog section into this release first.",
    )
    args = parser.parse_args()

    if args.check and args.release:
        parser.error("--check and --release cannot be combined")

    name, code = full_version()
    date = privacy_date()

    if args.release:
        from datetime import date as date_type

        if prepare_release(name, code, date_type.today().isoformat()):
            print(f"UPDATED: CHANGELOG.md (released [{name}])")

    changes = collect_changes(name, code, date)

    if args.check:
        if not changes:
            print(f"OK: README, Play docs and website match v{name} (versionCode={code}), privacy {date}.")
            return 0
        for path, old, new in changes:
            print(f"OUT_OF_SYNC: {path}", file=sys.stderr)
            diff = difflib.unified_diff(
                old.splitlines(keepends=True),
                new.splitlines(keepends=True),
                fromfile=f"a/{path}",
                tofile=f"b/{path}",
                n=1,
            )
            sys.stderr.writelines(diff)
        print(
            "ERROR: README/docs/website metadata is stale. "
            "Run ./scripts/sync-docs-version.sh and commit the result.",
            file=sys.stderr,
        )
        return 1

    if not changes:
        print(f"OK: nothing to sync for v{name} (versionCode={code}).")
        return 0

    for path, _, new in changes:
        write(path, new)
        print(f"UPDATED: {path}")
    print(f"Synced v{name} (versionCode={code}), privacy {date}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
