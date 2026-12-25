#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build compact, deterministic, case-preserving gzip TSV frequency dictionaries.

Output format (UTF-8, LF line endings, gzip level 9, mtime=0):
  # optional metadata comments
  word\tfreq

Canonical casing (e.g. ``Fenster``, ``München``, ``I'm``, ``Français``, ``Türkçe``)
is preserved in the output. Lookup keys are normalized to NFC and lowercased
(with Turkish dotted/dotless ``I`` handling when ``--lang tr``).

This script performs no network access. All inputs must be provided locally.
"""

from __future__ import annotations

import argparse
import gzip
import sys
import unicodedata
from pathlib import Path
from typing import Iterable


def normalize_lang(lang_code: str) -> str:
    base = lang_code.strip().lower().replace("_", "-").split("-", 1)[0]
    if not base:
        raise ValueError("Language code must not be empty")
    return base


def normalize_key(word: str, lang: str) -> str:
    normalized = unicodedata.normalize("NFC", word)
    if lang == "tr":
        return normalized.replace("İ", "i").replace("I", "ı").lower()
    return normalized.lower()


def is_valid_word(word: str) -> bool:
    if len(word) < 2:
        return False
    if word.lower() == "n't":
        return False
    if word[0] in ("'", "-") or word[-1] in ("'", "-"):
        return False
    has_letter = False
    for ch in word:
        if ch.isalpha():
            has_letter = True
        elif ch not in ("'", "-"):
            return False
    return has_letter


def parse_entries(lines: Iterable[str], lang: str) -> list[tuple[str, int]]:
    dedup: dict[str, tuple[str, int]] = {}
    for raw_line in lines:
        trimmed = raw_line.strip()
        if not trimmed or trimmed.startswith("#"):
            continue
        if "\t" in trimmed:
            parts = trimmed.split("\t", 1)
        else:
            parts = trimmed.split(None, 1)
        if len(parts) != 2:
            continue
        word_raw = parts[0].strip()
        freq_raw = parts[1].strip()
        try:
            freq = int(freq_raw)
        except ValueError:
            continue
        if freq <= 0:
            continue

        canonical = unicodedata.normalize("NFC", word_raw)
        if not is_valid_word(canonical):
            continue

        lower = normalize_key(canonical, lang)
        existing = dedup.get(lower)
        if existing is None or freq > existing[1]:
            dedup[lower] = (canonical, freq)

    sorted_items = sorted(
        dedup.items(),
        key=lambda item: (-item[1][1], item[0], item[1][0]),
    )
    return [value for _, value in sorted_items]


def build_tsv_payload(
    entries: list[tuple[str, int]],
    comments: list[str],
) -> str:
    lines: list[str] = []
    for comment in comments:
        cleaned = comment.replace("\r", " ").replace("\n", " ").strip()
        if cleaned:
            lines.append(f"# {cleaned}")
    for word, freq in entries:
        lines.append(f"{word}\t{freq}")
    return ("\n".join(lines) + "\n") if lines else ""


def write_gzip_tsv(output_path: Path, payload: str) -> None:
    output_path.parent.mkdir(parents=True, exist_ok=True)
    with output_path.open("wb") as raw_out:
        with gzip.GzipFile(
            filename="",
            mode="wb",
            fileobj=raw_out,
            compresslevel=9,
            mtime=0,
        ) as gz_out:
            gz_out.write(payload.encode("utf-8"))


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Pack a UTF-8 word frequency list into a case-preserving .tsv.gz dictionary."
    )
    parser.add_argument("--lang", required=True, help="ISO language code (e.g. de, en, fr, tr).")
    parser.add_argument("--input", required=True, type=Path, help="Input UTF-8 frequency list (word\\tfreq or word freq).")
    parser.add_argument("--output", required=True, type=Path, help="Output .tsv.gz path.")
    parser.add_argument(
        "--limit",
        type=int,
        default=50000,
        help="Maximum entries to emit after deduplication (0 keeps all). Default: 50000.",
    )
    parser.add_argument("--source", default="", help="Optional source comment written to header.")
    parser.add_argument("--license", default="", help="Optional license comment written to header.")
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if args.limit < 0:
        print("ERROR: --limit must be >= 0", file=sys.stderr)
        return 2
    if not args.input.is_file():
        print(f"ERROR: Input file not found: {args.input}", file=sys.stderr)
        return 2

    lang = normalize_lang(args.lang)
    with args.input.open("r", encoding="utf-8") as fh:
        entries = parse_entries(fh, lang)

    if args.limit > 0:
        entries = entries[: args.limit]

    comments = [f"lang: {lang}", f"entries: {len(entries)}"]
    if args.source:
        comments.append(f"source: {args.source}")
    if args.license:
        comments.append(f"license: {args.license}")

    payload = build_tsv_payload(entries, comments)
    write_gzip_tsv(args.output, payload)
    size_bytes = args.output.stat().st_size
    print(f"Wrote {len(entries)} entries for '{lang}' to {args.output} ({size_bytes} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
