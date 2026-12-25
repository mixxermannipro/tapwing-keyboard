#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Acoustic WAV dictation benchmark runner (Issue #323, part of #248).

Reads a JSON manifest (schema in docs/dictation-benchmark.md, example in
fixtures/manifest.example.json), validates it strictly, and reports raw ASR
WER, post-cleanup WER, entity retention, self-correction accuracy, TTFW,
stop-to-insert latency, peak PSS RAM and thermal status as Markdown tables.

This runner never transcribes audio and uses no network/API keys: the
hypotheses and telemetry in the manifest are recorded from the ASR run
under test, and ``wav_path`` links each record to its local WAV file.
``--dry-run`` skips every audio check (CI-safe, fixture placeholders are
fine); without it, each ``wav_path`` must exist and carry a RIFF/WAVE header.

WER: the canonical definition is ``DictationFidelityGuard.wordErrorRate``
(Kotlin, app/src/main): token-level Levenshtein over lowercase tokens split
on ``[^\\p{L}\\p{N}]+``, divided by the reference token count (empty
reference: 0.0 for an empty hypothesis, else 1.0). This file adds NO second
WER implementation: it normalizes tokens to that Kotlin tokenization and
delegates the distance to the existing ``eval_acoustic.wer`` mirror.

Usage:
    python3 scripts/dictation-eval/run_acoustic_eval.py --dry-run \
        --manifest scripts/dictation-eval/fixtures/manifest.example.json
    python3 scripts/dictation-eval/run_acoustic_eval.py \
        --manifest path/to/manifest.json [--out report.md]
    python3 scripts/dictation-eval/run_acoustic_eval.py --self-test
"""

from __future__ import annotations

import argparse
import contextlib
import io
import json
import math
import re
import statistics
import sys
from pathlib import Path

_SCRIPT_DIR = Path(__file__).resolve().parent
if str(_SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(_SCRIPT_DIR))

from eval_acoustic import percentile, wer as _eval_acoustic_wer  # noqa: E402

DEFAULT_MANIFEST = _SCRIPT_DIR / "fixtures" / "manifest.example.json"
REQUIRED_FIELDS = ("id", "language", "bucket", "wav_path", "reference")
LANGUAGE_RE = re.compile(r"^[a-z]{2,3}(-[A-Z]{2})?(\+[a-z]{2,3}(-[A-Z]{2})?)*$")
BUCKET_RE = re.compile(r"^[a-z][a-z0-9_]*$")
THERMAL_ORDER = ["NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "SHUTDOWN"]
THERMAL_STATUSES = set(THERMAL_ORDER)
NOISE_LEVELS = {"none", "low", "medium", "high"}


def _tokenize_kotlin(text: str) -> list[str]:
    """Lowercase tokens split on non-letter/non-number, like Kotlin.

    Kotlin splits on ``[^\\p{L}\\p{N}]+``; Python ``\\w`` also keeps ``_``,
    so each ``\\w`` chunk is split on ``_`` to match (``release_branch``
    is two Kotlin tokens, one Python token).
    """
    tokens: list[str] = []
    for chunk in re.split(r"[^\w]+", text.lower(), flags=re.UNICODE):
        tokens.extend(part for part in chunk.split("_") if part)
    return tokens


def word_error_rate(reference: str, hypothesis: str) -> float:
    """WER per DictationFidelityGuard.wordErrorRate (Kotlin canonical).

    Delegates to eval_acoustic.wer (the existing Python mirror) after
    Kotlin-style tokenization; no Levenshtein loop lives in this file.
    """
    return _eval_acoustic_wer(
        " ".join(_tokenize_kotlin(reference)),
        " ".join(_tokenize_kotlin(hypothesis)),
    )


def _is_number(value: object) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def _is_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _ttfw_ms(rec: dict):
    return rec.get("ttfw_ms", rec.get("ttft_ms"))


def _stop_to_insert_ms(rec: dict):
    return rec.get("stop_to_insert_ms", rec.get("stop_to_final_ms"))


def _check_number(rec: dict, field: str, label: str, errors: list[str]) -> None:
    value = rec.get(field)
    if value is not None and (not _is_number(value) or value < 0):
        errors.append(f"{label}: '{field}' must be a number >= 0 or null")


def validate_case(rec: dict, seen_ids: set[str], index: int) -> list[str]:
    errors: list[str] = []
    label = f"cases[{index}]"
    if isinstance(rec.get("id"), str) and rec["id"].strip():
        label = f"case {rec['id']}"
    for field in REQUIRED_FIELDS:
        if not isinstance(rec.get(field), str) or not rec[field].strip():
            errors.append(f"{label}: missing/empty string field '{field}'")
    if isinstance(rec.get("id"), str) and rec["id"].strip():
        if rec["id"] in seen_ids:
            errors.append(f"{label}: duplicate id")
        seen_ids.add(rec["id"])
    if isinstance(rec.get("language"), str) and rec["language"].strip():
        if not LANGUAGE_RE.match(rec["language"]):
            errors.append(f"{label}: language {rec['language']!r} must look like 'de-DE', 'de-AT' or 'de-DE+en-US'")
    if isinstance(rec.get("bucket"), str) and rec["bucket"].strip():
        if not BUCKET_RE.match(rec["bucket"]):
            errors.append(f"{label}: bucket must match {BUCKET_RE.pattern}")
    if isinstance(rec.get("wav_path"), str) and rec["wav_path"].strip():
        if not rec["wav_path"].lower().endswith(".wav"):
            errors.append(f"{label}: wav_path must end in '.wav'")
    if "hypothesis" in rec and not isinstance(rec["hypothesis"], str):
        errors.append(f"{label}: 'hypothesis' must be a string")
    cleaned = rec.get("hypothesis_cleaned")
    if cleaned is not None and not isinstance(cleaned, str):
        errors.append(f"{label}: 'hypothesis_cleaned' must be a string or null")
    entities = rec.get("expected_entities", [])
    if not isinstance(entities, list) or not all(isinstance(e, str) for e in entities):
        errors.append(f"{label}: 'expected_entities' must be a list of strings")
    expected = rec.get("expected_commands", 0)
    matched = rec.get("matched_commands", 0)
    for field, value in (("expected_commands", expected), ("matched_commands", matched)):
        if not _is_int(value) or value < 0:
            errors.append(f"{label}: '{field}' must be an int >= 0")
    if _is_int(expected) and _is_int(matched) and matched > expected:
        errors.append(f"{label}: matched_commands ({matched}) > expected_commands ({expected})")
    for field in ("ttfw_ms", "ttft_ms", "stop_to_insert_ms", "stop_to_final_ms"):
        _check_number(rec, field, label, errors)
    if "ttfw_ms" in rec and "ttft_ms" in rec and rec.get("ttfw_ms") is not None and rec.get("ttft_ms") is not None:
        if rec["ttfw_ms"] != rec["ttft_ms"]:
            errors.append(f"{label}: 'ttfw_ms' and alias 'ttft_ms' disagree")
    if (
        "stop_to_insert_ms" in rec
        and "stop_to_final_ms" in rec
        and rec.get("stop_to_insert_ms") is not None
        and rec.get("stop_to_final_ms") is not None
        and rec["stop_to_insert_ms"] != rec["stop_to_final_ms"]
    ):
        errors.append(f"{label}: 'stop_to_insert_ms' and alias 'stop_to_final_ms' disagree")
    if "noise_level" in rec and rec["noise_level"] not in NOISE_LEVELS:
        errors.append(f"{label}: noise_level must be one of {sorted(NOISE_LEVELS)}")
    _check_number(rec, "pause_s", label, errors)
    telemetry = rec.get("telemetry", {})
    if not isinstance(telemetry, dict):
        errors.append(f"{label}: 'telemetry' must be an object")
    else:
        _check_number(telemetry, "ram_mb_peak", label, errors)
        thermal = telemetry.get("thermal_status", "NONE")
        if thermal not in THERMAL_STATUSES:
            errors.append(f"{label}: unknown thermal_status {thermal!r} (allowed: {THERMAL_ORDER})")
    return errors


def load_manifest(path: Path) -> tuple[dict, list[dict]]:
    """Load and strictly validate a manifest; raise ValueError/OSError."""
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise ValueError(f"{path}: invalid JSON ({exc})") from exc
    if not isinstance(data, dict):
        raise ValueError(f"{path}: top level must be a JSON object with 'version' and 'cases'")
    errors: list[str] = []
    if data.get("version") != 1 or isinstance(data.get("version"), bool):
        errors.append(f"{path}: 'version' must be 1")
    cases = data.get("cases")
    if not isinstance(cases, list) or not cases:
        errors.append(f"{path}: 'cases' must be a non-empty list")
        cases = []
    records: list[dict] = []
    seen: set[str] = set()
    for index, rec in enumerate(cases):
        if not isinstance(rec, dict):
            errors.append(f"cases[{index}]: record must be a JSON object")
            continue
        case_errors = validate_case(rec, seen, index)
        errors.extend(case_errors)
        if not case_errors:
            records.append(rec)
    if errors:
        raise ValueError("; ".join(errors))
    return data, records


def check_wav_files(records: list[dict], manifest_path: Path) -> list[str]:
    """Real mode only: every wav_path must exist and be RIFF/WAVE."""
    errors: list[str] = []
    for rec in records:
        wav = Path(rec["wav_path"])
        candidates = [wav] if wav.is_absolute() else [manifest_path.parent / wav, Path.cwd() / wav]
        found = next((c for c in candidates if c.is_file()), None)
        label = f"case {rec['id']}"
        if found is None:
            errors.append(
                f"{label}: wav_path not found: {rec['wav_path']} "
                "(record the WAV locally or re-run with --dry-run to skip audio checks)"
            )
            continue
        header = found.read_bytes()[:12]
        if len(header) < 12 or header[:4] != b"RIFF" or header[8:12] != b"WAVE":
            errors.append(f"{label}: wav_path is not a RIFF/WAVE file: {found}")
    return errors


def _mean_or_none(values: list[float]):
    return round(statistics.mean(values), 4) if values else None


def _median_or_none(values: list[float]):
    return statistics.median(values) if values else None


def _p95_or_none(values: list[float]):
    return round(percentile(values, 95), 1) if values else None


def _worst_thermal(statuses: list[str]) -> str:
    return max(statuses, key=THERMAL_ORDER.index) if statuses else "NONE"


def _summarize(records: list[dict]) -> dict:
    raw_wers = [word_error_rate(r["reference"], r.get("hypothesis", "")) for r in records]
    cleaned = [r for r in records if isinstance(r.get("hypothesis_cleaned"), str)]
    cleaned_wers = [word_error_rate(r["reference"], r["hypothesis_cleaned"]) for r in cleaned]
    entity_total = entity_hits = 0
    for r in records:
        hyp = (r.get("hypothesis_cleaned") or r.get("hypothesis") or "").lower()
        for entity in r.get("expected_entities", []):
            entity_total += 1
            if entity.lower() in hyp:
                entity_hits += 1
    expected_cmds = sum(r.get("expected_commands", 0) for r in records)
    matched_cmds = sum(r.get("matched_commands", 0) for r in records)
    ttfw = [float(v) for r in records if _is_number(v := _ttfw_ms(r))]
    stop = [float(v) for r in records if _is_number(v := _stop_to_insert_ms(r))]
    ram = [
        float(r["telemetry"]["ram_mb_peak"])
        for r in records
        if isinstance(r.get("telemetry"), dict) and _is_number(r["telemetry"].get("ram_mb_peak"))
    ]
    thermals = [
        r.get("telemetry", {}).get("thermal_status", "NONE") if isinstance(r.get("telemetry"), dict) else "NONE"
        for r in records
    ]
    by_bucket: dict[str, dict] = {}
    for bucket in sorted({r["bucket"] for r in records}):
        subset = [r for r in records if r["bucket"] == bucket]
        sub_cleaned = [r for r in subset if isinstance(r.get("hypothesis_cleaned"), str)]
        sub_ttfw = [float(v) for r in subset if _is_number(v := _ttfw_ms(r))]
        sub_stop = [float(v) for r in subset if _is_number(v := _stop_to_insert_ms(r))]
        sub_ram = [
            float(r["telemetry"]["ram_mb_peak"])
            for r in subset
            if isinstance(r.get("telemetry"), dict) and _is_number(r["telemetry"].get("ram_mb_peak"))
        ]
        sub_thermals = [
            r.get("telemetry", {}).get("thermal_status", "NONE") if isinstance(r.get("telemetry"), dict) else "NONE"
            for r in subset
        ]
        by_bucket[bucket] = {
            "count": len(subset),
            "raw_wer": _mean_or_none([word_error_rate(r["reference"], r.get("hypothesis", "")) for r in subset]),
            "cleaned_wer": _mean_or_none(
                [word_error_rate(r["reference"], r["hypothesis_cleaned"]) for r in sub_cleaned]
            ),
            "ttfw_ms_median": _median_or_none(sub_ttfw),
            "stop_to_insert_ms_median": _median_or_none(sub_stop),
            "ram_mb_peak_max": max(sub_ram) if sub_ram else None,
            "worst_thermal": _worst_thermal(sub_thermals),
        }
    languages: dict[str, int] = {}
    for r in records:
        languages[r["language"]] = languages.get(r["language"], 0) + 1
    thermal_counts = {s: thermals.count(s) for s in THERMAL_ORDER if s in thermals}
    return {
        "records": len(records),
        "languages": dict(sorted(languages.items())),
        "raw_wer": _mean_or_none(raw_wers),
        "cleaned_wer": _mean_or_none(cleaned_wers),
        "entity_retention": round(entity_hits / entity_total, 4) if entity_total else None,
        "self_correction_accuracy": round(matched_cmds / expected_cmds, 4) if expected_cmds else None,
        "ttfw_ms_median": _median_or_none(ttfw),
        "ttfw_ms_p95": _p95_or_none(ttfw),
        "stop_to_insert_ms_median": _median_or_none(stop),
        "stop_to_insert_ms_p95": _p95_or_none(stop),
        "ram_mb_peak_max": max(ram) if ram else None,
        "ram_mb_peak_median": _median_or_none(ram),
        "thermal_counts": thermal_counts,
        "worst_thermal": _worst_thermal(thermals),
        "by_bucket": by_bucket,
    }


def render_markdown(report: dict, mode: str) -> str:
    def fmt(value) -> str:
        return "n/a" if value is None else str(value)

    thermal_text = ", ".join(f"{s} x{c}" for s, c in report["thermal_counts"].items()) or "n/a"
    languages_text = ", ".join(f"{lang} x{c}" for lang, c in report["languages"].items()) or "n/a"
    lines = [
        "# Dictation acoustic benchmark report",
        "",
        f"- Mode: {mode}",
        f"- Records: {report['records']}",
        f"- Languages: {languages_text}",
        f"- Raw ASR WER (mean per record): {fmt(report['raw_wer'])}",
        f"- Post-cleanup WER (mean per record): {fmt(report['cleaned_wer'])}",
        f"- Entity retention: {fmt(report['entity_retention'])}",
        f"- Self-correction accuracy: {fmt(report['self_correction_accuracy'])}",
        f"- TTFW median / p95 (ms): {fmt(report['ttfw_ms_median'])} / {fmt(report['ttfw_ms_p95'])}",
        f"- Stop-to-insert median / p95 (ms): {fmt(report['stop_to_insert_ms_median'])} / {fmt(report['stop_to_insert_ms_p95'])}",
        f"- Peak PSS RAM max / median (MB): {fmt(report['ram_mb_peak_max'])} / {fmt(report['ram_mb_peak_median'])}",
        f"- Thermal impact (worst): {report['worst_thermal']}; counts: {thermal_text}",
        "",
        "| Bucket | Count | Raw WER | Cleaned WER | TTFW median (ms) | Stop-to-insert median (ms) | Peak RAM max (MB) | Worst thermal |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
    ]
    for bucket, stats in report["by_bucket"].items():
        lines.append(
            f"| {bucket} | {stats['count']} | {fmt(stats['raw_wer'])} | {fmt(stats['cleaned_wer'])} | "
            f"{fmt(stats['ttfw_ms_median'])} | {fmt(stats['stop_to_insert_ms_median'])} | "
            f"{fmt(stats['ram_mb_peak_max'])} | {stats['worst_thermal']} |"
        )
    lines.append("")
    return "\n".join(lines)


def run_self_test() -> int:
    """Audio-free smoke test: WER parity, fixture schema/report, bad manifest."""
    checks = 0

    def check(condition: bool, message: str) -> None:
        nonlocal checks
        checks += 1
        if not condition:
            raise AssertionError(message)

    try:
        # WER parity with DictationFidelityGuard.wordErrorRate semantics.
        check(word_error_rate("Wir treffen uns morgen", "Wir treffen uns morgen") == 0.0, "perfect WER != 0.0")
        check(abs(word_error_rate("one two three four", "one two four") - 0.25) < 1e-9, "deletion WER != 0.25")
        check(word_error_rate("", "") == 0.0 and word_error_rate("", "words") == 1.0, "empty-reference WER wrong")
        check(
            word_error_rate("release branch", "release_branch") == 0.0,
            "underscore must split tokens like Kotlin [^\\p{L}\\p{N}]+",
        )
        # Example fixture: schema, coverage, metrics.
        _, records = load_manifest(DEFAULT_MANIFEST)
        check(len(records) >= 8, f"example fixture has only {len(records)} cases")
        languages = {r["language"] for r in records}
        for required in ("de-DE", "en-US", "fr-FR", "es-ES", "de-AT", "de-CH"):
            check(required in languages, f"example fixture missing language {required}")
        check(any("+" in lang for lang in languages), "example fixture missing code-switching language")
        buckets = {r["bucket"] for r in records}
        for required in ("code_switching", "background_noise", "long_pause", "self_correction"):
            check(required in buckets, f"example fixture missing bucket {required}")
        report = _summarize(records)
        markdown = render_markdown(report, "dry-run (no audio opened)")
        for needle in ("Raw ASR WER", "Post-cleanup WER", "TTFW", "Peak PSS RAM", "Thermal impact",
                       "| Bucket | Count | Raw WER | Cleaned WER | TTFW median (ms) |",
                       "Stop-to-insert median (ms)", "Peak RAM max (MB)"):
            check(needle in markdown, f"report missing {needle!r}")
        check(report["raw_wer"] is not None and report["raw_wer"] > report["cleaned_wer"], "raw WER should exceed cleaned WER on fixture")
        check(report["ttfw_ms_median"] is not None and report["ram_mb_peak_max"] is not None, "TTFW/RAM missing on fixture")
        # Dry-run CLI on the fixture exits 0 without opening audio.
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main(["--dry-run", "--manifest", str(DEFAULT_MANIFEST)])
        check(code == 0, f"dry-run on example fixture exited {code}")
        check("Peak RAM max (MB)" in buffer.getvalue(), "dry-run output missing RAM column")
        # Faulty manifests: missing reference and invalid JSON both fail.
        import tempfile

        with tempfile.TemporaryDirectory() as tmp:
            bad = Path(tmp) / "bad.json"
            bad.write_text(json.dumps({"version": 1, "cases": [
                {"id": "x", "language": "de-DE", "bucket": "clean", "wav_path": "x.wav"}
            ]}), encoding="utf-8")
            try:
                load_manifest(bad)
                raise AssertionError("manifest without reference was accepted")
            except ValueError:
                checks += 1
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                check(main(["--dry-run", "--manifest", str(bad)]) != 0, "faulty manifest CLI exit must be != 0")
            broken = Path(tmp) / "broken.json"
            broken.write_text("{ not json", encoding="utf-8")
            try:
                load_manifest(broken)
                raise AssertionError("invalid JSON manifest was accepted")
            except ValueError:
                checks += 1
        # Real mode without audio files must refuse (no faked acoustic run).
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            check(main(["--manifest", str(DEFAULT_MANIFEST)]) != 0, "real mode without WAV files must exit != 0")
    except AssertionError as exc:
        print(f"self-test: FAIL: {exc}", file=sys.stderr)
        return 1
    print(f"self-test: PASS ({checks} checks, no audio opened)")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, help="JSON manifest (default with --dry-run: fixtures/manifest.example.json)")
    parser.add_argument("--dry-run", action="store_true",
                        help="Do not open/check audio; validate schema and report recorded fixture metrics (CI-safe)")
    parser.add_argument("--out", type=Path, help="Write the Markdown report here instead of stdout")
    parser.add_argument("--self-test", action="store_true",
                        help="Run the built-in audio-free smoke test and exit")
    args = parser.parse_args(argv)

    if args.self_test:
        return run_self_test()

    manifest_path = args.manifest
    if manifest_path is None and args.dry_run:
        manifest_path = DEFAULT_MANIFEST
    if manifest_path is None:
        parser.error("--manifest is required (or pass --dry-run for the example fixture, or --self-test)")

    try:
        _, records = load_manifest(manifest_path)
    except (OSError, ValueError) as exc:
        print(f"error: manifest invalid: {exc}", file=sys.stderr)
        return 2

    if args.dry_run:
        mode = "dry-run (no audio opened)"
    else:
        wav_errors = check_wav_files(records, manifest_path)
        if wav_errors:
            for error in wav_errors:
                print(f"error: {error}", file=sys.stderr)
            return 2
        mode = "recorded hypotheses/telemetry; WAV files present (audio not transcribed by this runner)"

    markdown = render_markdown(_summarize(records), mode)
    if args.out:
        try:
            args.out.write_text(markdown, encoding="utf-8")
        except OSError as exc:
            print(f"error: cannot write report: {exc}", file=sys.stderr)
            return 2
    else:
        print(markdown, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
