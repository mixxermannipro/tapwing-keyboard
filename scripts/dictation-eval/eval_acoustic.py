#!/usr/bin/env python3
"""Real acoustic WAV dictation benchmark runner (Issue #248).

Reads a JSONL manifest (one record per WAV, see
datasets/audio_manifest.example.jsonl), validates it strictly, and computes
raw ASR WER, post-cleanup WER, entity retention, self-correction accuracy,
TTFW / stop-to-final latency and peak-RAM summaries from the recorded
hypotheses and telemetry. No audio is transcribed here: hypotheses come from
the ASR run under test (e.g. eval_fleurs.py output or a device capture), so
this runner is reproducible offline and in CI dry-runs.

Usage:
    python3 scripts/dictation-eval/eval_acoustic.py --manifest path.jsonl [--out report.md]
    python3 scripts/dictation-eval/eval_acoustic.py --dry-run-fixtures
"""

from __future__ import annotations

import argparse
import json
import re
import statistics
import sys
from pathlib import Path

REQUIRED_FIELDS = ("id", "bucket", "wav_path", "reference")
BUCKET_RE = re.compile(r"^[a-z][a-z0-9_]*$")
THERMAL_STATUSES = {"NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "SHUTDOWN"}


def tokenize(text: str) -> list[str]:
    return [t for t in re.split(r"[^\w]+", text.lower(), flags=re.UNICODE) if t]


def wer(reference: str, hypothesis: str) -> float:
    """Token-level WER (Levenshtein / reference tokens), mirroring
    DictationFidelityGuard.wordErrorRate in Kotlin."""
    ref = tokenize(reference)
    hyp = tokenize(hypothesis)
    if not ref:
        return 0.0 if not hyp else 1.0
    prev = list(range(len(hyp) + 1))
    for i, r in enumerate(ref, 1):
        curr = [i] + [0] * len(hyp)
        for j, h in enumerate(hyp, 1):
            curr[j] = min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + (0 if r == h else 1))
        prev = curr
    return prev[-1] / len(ref)


def validate_record(rec: dict, seen_ids: set[str]) -> list[str]:
    errors: list[str] = []
    label = rec.get("id") or "<missing id>"
    for field in REQUIRED_FIELDS:
        if field not in rec or not isinstance(rec[field], str) or not rec[field].strip():
            errors.append(f"{label}: missing/empty string field '{field}'")
    if isinstance(rec.get("id"), str):
        if rec["id"] in seen_ids:
            errors.append(f"{label}: duplicate id")
        seen_ids.add(rec["id"])
    if isinstance(rec.get("bucket"), str) and not BUCKET_RE.match(rec["bucket"]):
        errors.append(f"{label}: bucket must match {BUCKET_RE.pattern}")
    if "hypothesis" in rec and not isinstance(rec["hypothesis"], str):
        errors.append(f"{label}: 'hypothesis' must be a string")
    if "hypothesis_cleaned" in rec and not isinstance(rec["hypothesis_cleaned"], str):
        errors.append(f"{label}: 'hypothesis_cleaned' must be a string")
    if "expected_entities" in rec and not isinstance(rec["expected_entities"], list):
        errors.append(f"{label}: 'expected_entities' must be a list")
    for field in ("ttft_ms", "stop_to_final_ms"):
        if rec.get(field) is not None and not isinstance(rec[field], (int, float)):
            errors.append(f"{label}: '{field}' must be a number or null")
    for field in ("expected_commands", "matched_commands"):
        if not isinstance(rec.get(field, 0), int) or isinstance(rec.get(field), bool):
            errors.append(f"{label}: '{field}' must be an int")
    telemetry = rec.get("telemetry", {})
    if not isinstance(telemetry, dict):
        errors.append(f"{label}: 'telemetry' must be an object")
    elif telemetry.get("thermal_status", "NONE") not in THERMAL_STATUSES:
        errors.append(f"{label}: unknown thermal_status {telemetry.get('thermal_status')!r}")
    return errors


def validate_manifest(path: Path) -> list[dict]:
    records: list[dict] = []
    seen: set[str] = set()
    errors: list[str] = []
    for lineno, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            rec = json.loads(line)
        except json.JSONDecodeError as exc:
            errors.append(f"line {lineno}: invalid JSON ({exc})")
            continue
        if not isinstance(rec, dict):
            errors.append(f"line {lineno}: record must be a JSON object")
            continue
        record_errors = validate_record(rec, seen)
        errors.extend(record_errors)
        if not record_errors:
            records.append(rec)
    if errors:
        raise ValueError("; ".join(errors))
    if not records:
        raise ValueError(f"manifest {path} contains no valid records")
    return records


def percentile(values: list[float], pct: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    rank = (len(ordered) - 1) * (pct / 100.0)
    lo, hi = int(rank), min(int(rank) + 1, len(ordered) - 1)
    return ordered[lo] + (ordered[hi] - ordered[lo]) * (rank - lo)


def compute_report(records: list[dict]) -> dict:
    raw_wers = [wer(r["reference"], r.get("hypothesis", "")) for r in records]
    cleaned = [r for r in records if isinstance(r.get("hypothesis_cleaned"), str)]
    cleaned_wers = [wer(r["reference"], r["hypothesis_cleaned"]) for r in cleaned]

    entity_total = entity_hits = 0
    for r in records:
        hyp = (r.get("hypothesis_cleaned") or r.get("hypothesis") or "").lower()
        for entity in r.get("expected_entities", []):
            entity_total += 1
            if str(entity).lower() in hyp:
                entity_hits += 1

    expected_cmds = sum(r.get("expected_commands", 0) for r in records)
    matched_cmds = sum(r.get("matched_commands", 0) for r in records)
    ttft = [r["ttft_ms"] for r in records if isinstance(r.get("ttft_ms"), (int, float))]
    stop_final = [r["stop_to_final_ms"] for r in records if isinstance(r.get("stop_to_final_ms"), (int, float))]
    ram = [r["telemetry"]["ram_mb_peak"] for r in records
           if isinstance(r.get("telemetry", {}).get("ram_mb_peak"), (int, float))]

    by_bucket: dict[str, dict] = {}
    for bucket in sorted({r["bucket"] for r in records}):
        subset = [r for r in records if r["bucket"] == bucket]
        by_bucket[bucket] = {
            "count": len(subset),
            "raw_wer": round(statistics.mean(wer(r["reference"], r.get("hypothesis", "")) for r in subset), 4),
        }

    return {
        "records": len(records),
        "raw_wer": round(statistics.mean(raw_wers), 4),
        "cleaned_wer": round(statistics.mean(cleaned_wers), 4) if cleaned_wers else None,
        "entity_retention": round(entity_hits / entity_total, 4) if entity_total else None,
        "self_correction_accuracy": round(matched_cmds / expected_cmds, 4) if expected_cmds else None,
        "ttft_ms_median": statistics.median(ttft) if ttft else None,
        "ttft_ms_p95": round(percentile(ttft, 95), 1) if ttft else None,
        "stop_to_final_ms_median": statistics.median(stop_final) if stop_final else None,
        "ram_mb_peak_max": max(ram) if ram else None,
        "by_bucket": by_bucket,
    }


def render_markdown(report: dict) -> str:
    def fmt(value) -> str:
        return "n/a" if value is None else str(value)

    lines = [
        "# Dictation acoustic benchmark report",
        "",
        f"- Records: {report['records']}",
        f"- Raw ASR WER: {fmt(report['raw_wer'])}",
        f"- Post-cleanup WER: {fmt(report['cleaned_wer'])}",
        f"- Entity retention: {fmt(report['entity_retention'])}",
        f"- Self-correction accuracy: {fmt(report['self_correction_accuracy'])}",
        f"- TTFW median / p95 (ms): {fmt(report['ttft_ms_median'])} / {fmt(report['ttft_ms_p95'])}",
        f"- Stop-to-final median (ms): {fmt(report['stop_to_final_ms_median'])}",
        f"- Peak RAM max (MB): {fmt(report['ram_mb_peak_max'])}",
        "",
        "| Bucket | Count | Raw WER |",
        "| --- | ---: | ---: |",
    ]
    for bucket, stats in report["by_bucket"].items():
        lines.append(f"| {bucket} | {stats['count']} | {stats['raw_wer']} |")
    lines.append("")
    return "\n".join(lines)


DRY_RUN_FIXTURES: list[dict] = [
    {
        "id": "dry_clean_de_001", "bucket": "clean_de", "wav_path": "local_audio/dry_clean_de_001.wav",
        "reference": "Wir treffen uns morgen um 14 Uhr in München.",
        "hypothesis": "Wir treffen uns morgen um 14 Uhr in München.",
        "hypothesis_cleaned": "Wir treffen uns morgen um 14 Uhr in München.",
        "expected_entities": ["München"], "expected_commands": 0, "matched_commands": 0,
        "ttft_ms": 120.0, "stop_to_final_ms": 180.0,
        "telemetry": {"ram_mb_peak": 210.0, "thermal_status": "NONE"},
    },
    {
        "id": "dry_noisy_en_001", "bucket": "noisy_en", "wav_path": "local_audio/dry_noisy_en_001.wav",
        "reference": "Please check release v2.9.4 before Friday.",
        "hypothesis": "Please check release two point nine before Friday.",
        "hypothesis_cleaned": "Please check release v2.9.4 before Friday.",
        "expected_entities": ["v2.9.4"], "expected_commands": 0, "matched_commands": 0,
        "ttft_ms": 340.0, "stop_to_final_ms": 420.0,
        "telemetry": {"ram_mb_peak": 260.0, "thermal_status": "LIGHT"},
    },
    {
        "id": "dry_mixed_de_en_001", "bucket": "mixed_de_en", "wav_path": "local_audio/dry_mixed_de_en_001.wav",
        "reference": "Wir starten das Deployment für den Release Branch heute.",
        "hypothesis": "Wir starten das Deployment für den Release Branch heute.",
        "hypothesis_cleaned": "Wir starten das Deployment für den Release Branch heute.",
        "expected_entities": [], "expected_commands": 1, "matched_commands": 1,
        "ttft_ms": 210.0, "stop_to_final_ms": 250.0,
        "telemetry": {"ram_mb_peak": 230.0, "thermal_status": "NONE"},
    },
]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, help="JSONL manifest to evaluate")
    parser.add_argument("--dry-run-fixtures", action="store_true",
                        help="Validate the built-in fixtures and print a report (CI-safe)")
    parser.add_argument("--out", type=Path, help="Write the Markdown report here instead of stdout")
    args = parser.parse_args(argv)

    if args.dry_run_fixtures:
        records = DRY_RUN_FIXTURES
        for rec in records:
            errors = validate_record(rec, set())
            if errors:
                print(f"fixture {rec['id']} invalid: {errors}", file=sys.stderr)
                return 2
    elif args.manifest:
        try:
            records = validate_manifest(args.manifest)
        except (OSError, ValueError) as exc:
            print(f"manifest error: {exc}", file=sys.stderr)
            return 2
    else:
        parser.error("pass --manifest or --dry-run-fixtures")

    report = compute_report(records)
    markdown = render_markdown(report)
    if args.out:
        args.out.write_text(markdown, encoding="utf-8")
    else:
        print(markdown, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
