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
import bz2
import csv
import gzip
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path
from typing import Iterable

ARABIC_HARAKAT_RE = re.compile(r"[\u064B-\u065F\u0670]")
LETTER_CLASS = (
    r"A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u024F\u1E00-\u1EFF"
    r"\u0370-\u03FF\u1F00-\u1FFF"
    r"\u0400-\u04FF\u0500-\u052F"
    r"\u0621-\u064A\u066E-\u06D3\u06FA-\u06FF"
)
TOKEN_RE = re.compile(rf"[{LETTER_CLASS}]+(?:['’ʼ-][{LETTER_CLASS}]+)*")
SENT_START_PREV_RE = re.compile(r"[.!?…:\n\"„“‚‘«»(\[¿¡]\s*$")
GERMAN_NOUN_SKIP_POS = ("Abkürzung", "Buchstabe", "Affix", "Gebundenes", "Suffix", "Symbol")
ENGLISH_CONTRACTION_SUFFIXES = ("n't", "'m", "'ve", "'ll", "'re", "'d")
ENGLISH_SPLIT_CONTRACTION_STUBS = frozenset({
    "didn",
    "doesn",
    "isn",
    "wasn",
    "wouldn",
    "couldn",
    "aren",
    "ain",
    "shouldn",
    "weren",
    "hasn",
    "hadn",
    "mustn",
    "needn",
    "shan",
    "re",
    "ve",
    "ll",
})
ENGLISH_RESCALED_SPLIT_STEMS = frozenset({"don"})
ENGLISH_CONTRACTION_S_FORMS = frozenset({
    "it's",
    "that's",
    "he's",
    "she's",
    "there's",
    "let's",
    "what's",
    "who's",
    "where's",
    "here's",
    "when's",
    "how's",
    "why's",
    "everything's",
    "everyone's",
    "everybody's",
    "nothing's",
    "nobody's",
    "something's",
    "someone's",
    "somebody's",
    "today's",
    "tonight's",
    "tomorrow's",
    "yesterday's",
})


def normalize_lang(lang_code: str) -> str:
    base = lang_code.strip().lower().replace("_", "-").split("-", 1)[0]
    if not base:
        raise ValueError("Language code must not be empty")
    return base


def normalize_word_for_lang(word: str, lang: str) -> str:
    normalized = unicodedata.normalize("NFC", word)
    if lang == "ar":
        # Strip Arabic harakat/tashkeel combining marks (Mn) so entries match unvocalized
        # keyboard input and pass BundledDictionaryLoader.isValidWord (Char.isLetter()).
        normalized = ARABIC_HARAKAT_RE.sub("", normalized)
    return normalized


def normalize_key(word: str, lang: str) -> str:
    normalized = normalize_word_for_lang(word, lang)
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

        canonical = normalize_word_for_lang(word_raw, lang)
        if not is_valid_word(canonical):
            continue

        lower = normalize_key(canonical, lang)
        existing = dedup.get(lower)
        if existing is None:
            dedup[lower] = (canonical, freq)
        elif lang == "ar":
            # Sum frequencies when vocalized variants collapse to the same base form.
            dedup[lower] = (existing[0], existing[1] + freq)
        elif freq > existing[1]:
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


def _open_text_maybe_bz2(path: Path):
    if path.suffix == ".bz2":
        return bz2.open(path, "rt", encoding="utf-8")
    return path.open("r", encoding="utf-8")


def load_tatoeba_truecase(
    path: Path,
    lang: str,
) -> tuple[Counter[str], dict[str, Counter[str]]]:
    """Scan a Tatoeba sentence TSV(.bz2) for total counts and non-sentence-start casing counts."""
    total_counts: Counter[str] = Counter()
    mid_case: dict[str, Counter[str]] = defaultdict(Counter)
    with _open_text_maybe_bz2(path) as fh:
        for line in fh:
            parts = line.rstrip("\n").split("\t", 2)
            if len(parts) != 3:
                continue
            text = parts[2]
            for match in TOKEN_RE.finditer(text):
                raw = match.group(0).replace("’", "'").replace("ʼ", "'")
                canonical = normalize_word_for_lang(raw, lang)
                if not is_valid_word(canonical):
                    continue
                key = normalize_key(canonical, lang)
                total_counts[key] += 1
                start = match.start()
                if start > 0:
                    prev = text[max(0, start - 3) : start]
                    if not SENT_START_PREV_RE.search(prev) and text[:start].strip():
                        mid_case[key][canonical] += 1
    return total_counts, mid_case


def load_german_nouns_csv(path: Path) -> dict[str, str]:
    """Load capitalized German noun forms (excluding abbreviations/affixes/symbols) from Wiktionary CSV."""
    nouns: dict[str, str] = {}
    skip_cols = {"pos", "genus", "genus 1", "genus 2", "genus 3", "genus 4"}
    with path.open("r", encoding="utf-8") as fh:
        reader = csv.DictReader(fh)
        for row in reader:
            pos = row.get("pos", "")
            if any(skip in pos for skip in GERMAN_NOUN_SKIP_POS):
                continue
            for col, val in row.items():
                if col in skip_cols or not val:
                    continue
                word = unicodedata.normalize("NFC", val.strip())
                if (
                    len(word) >= 2
                    and word[0].isupper()
                    and not (len(word) > 1 and word.isupper())
                    and is_valid_word(word)
                ):
                    nouns.setdefault(normalize_key(word, "de"), word)
    return nouns


def resolve_truecase(
    key: str,
    fallback_word: str,
    lang: str,
    mid_case: dict[str, Counter[str]] | None,
    min_upper_share: float,
    german_nouns: dict[str, str] | None,
) -> str:
    if mid_case is not None:
        counts = mid_case.get(key)
        if counts:
            total = sum(counts.values())
            lower_count = counts.get(key, 0)
            upper_share = (total - lower_count) / total
            if upper_share >= min_upper_share:
                non_lower = [(form, count) for form, count in counts.items() if form != key]
                non_lower.sort(key=lambda item: (-item[1], item[0]))
                return non_lower[0][0]
            return key
    if lang == "de" and german_nouns is not None:
        noun = german_nouns.get(key)
        if noun is not None:
            return noun
    return fallback_word


def is_english_contraction(lower_key: str) -> bool:
    if "'" not in lower_key:
        return False
    if lower_key in ENGLISH_CONTRACTION_S_FORMS:
        return True
    return lower_key.endswith(ENGLISH_CONTRACTION_SUFFIXES)


def merge_english_contractions(
    entries: list[tuple[str, int]],
    total_counts: Counter[str],
    mid_case: dict[str, Counter[str]],
    min_count: int,
    min_upper_share: float,
) -> list[tuple[str, int]]:
    existing = {normalize_key(word, "en"): freq for word, freq in entries}
    the_fw = existing.get("the", 0)
    the_tat = total_counts.get("the", 0)
    if the_fw <= 0 or the_tat <= 0:
        return entries
    scale = the_fw / the_tat

    merged: dict[str, tuple[str, int]] = {}
    for word, freq in entries:
        key = normalize_key(word, "en")
        if key in ENGLISH_SPLIT_CONTRACTION_STUBS:
            continue
        if key in ENGLISH_RESCALED_SPLIT_STEMS:
            tat_count = total_counts.get(key, 0)
            if tat_count <= 0:
                continue
            freq = max(1, round(tat_count * scale))
        merged[key] = (word, freq)
    for key, tat_count in total_counts.items():
        if tat_count < min_count or key in merged or not is_english_contraction(key):
            continue
        scaled_freq = max(1, round(tat_count * scale))
        canonical = resolve_truecase(
            key=key,
            fallback_word=key,
            lang="en",
            mid_case=mid_case,
            min_upper_share=min_upper_share,
            german_nouns=None,
        )
        merged[key] = (canonical, scaled_freq)

    sorted_items = sorted(
        merged.items(),
        key=lambda item: (-item[1][1], item[0], item[1][0]),
    )
    return [value for _, value in sorted_items]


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
    parser.add_argument(
        "--truecase-tatoeba",
        type=Path,
        default=None,
        help="Optional local Tatoeba sentence export (.tsv or .tsv.bz2) for mid-sentence truecasing.",
    )
    parser.add_argument(
        "--truecase-min-upper-share",
        type=float,
        default=0.55,
        help="Minimum non-sentence-start non-lowercase share to adopt capitalized casing. Default: 0.55.",
    )
    parser.add_argument(
        "--german-nouns-csv",
        type=Path,
        default=None,
        help="Optional local WiktionaryDE german-nouns CSV used as DE casing fallback when unseen in Tatoeba.",
    )
    parser.add_argument(
        "--merge-en-contractions-from-tatoeba",
        action="store_true",
        help="When --lang en and --truecase-tatoeba are set, merge missing English contractions scaled to 'the'.",
    )
    parser.add_argument(
        "--min-contraction-count",
        type=int,
        default=50,
        help="Minimum Tatoeba count for merged English contractions. Default: 50.",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    if args.limit < 0:
        print("ERROR: --limit must be >= 0", file=sys.stderr)
        return 2
    if not (0.0 < args.truecase_min_upper_share <= 1.0):
        print("ERROR: --truecase-min-upper-share must be in (0, 1]", file=sys.stderr)
        return 2
    if not args.input.is_file():
        print(f"ERROR: Input file not found: {args.input}", file=sys.stderr)
        return 2
    if args.truecase_tatoeba is not None and not args.truecase_tatoeba.is_file():
        print(f"ERROR: Tatoeba file not found: {args.truecase_tatoeba}", file=sys.stderr)
        return 2
    if args.german_nouns_csv is not None and not args.german_nouns_csv.is_file():
        print(f"ERROR: German nouns CSV not found: {args.german_nouns_csv}", file=sys.stderr)
        return 2

    lang = normalize_lang(args.lang)
    with args.input.open("r", encoding="utf-8") as fh:
        entries = parse_entries(fh, lang)

    tat_totals: Counter[str] | None = None
    tat_mid: dict[str, Counter[str]] | None = None
    if args.truecase_tatoeba is not None:
        tat_totals, tat_mid = load_tatoeba_truecase(args.truecase_tatoeba, lang)

    german_nouns: dict[str, str] | None = None
    if lang == "de" and args.german_nouns_csv is not None:
        german_nouns = load_german_nouns_csv(args.german_nouns_csv)

    if tat_mid is not None or german_nouns is not None:
        entries = [
            (
                resolve_truecase(
                    key=normalize_key(word, lang),
                    fallback_word=word,
                    lang=lang,
                    mid_case=tat_mid,
                    min_upper_share=args.truecase_min_upper_share,
                    german_nouns=german_nouns,
                ),
                freq,
            )
            for word, freq in entries
        ]

    if (
        args.merge_en_contractions_from_tatoeba
        and lang == "en"
        and tat_totals is not None
        and tat_mid is not None
    ):
        entries = merge_english_contractions(
            entries=entries,
            total_counts=tat_totals,
            mid_case=tat_mid,
            min_count=args.min_contraction_count,
            min_upper_share=args.truecase_min_upper_share,
        )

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
