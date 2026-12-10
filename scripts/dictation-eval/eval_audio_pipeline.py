#!/usr/bin/env python3
"""
Tapwing Two-Pass Voice Dictation Audio Evaluation Harness.

Evaluates WAV-based dictation manifests across 4 acoustic/language buckets:
  - clean_de
  - noisy_de
  - en
  - mixed_de_en

Measures (strictly separated from target thresholds):
  - WER (Word Error Rate)
  - TTFT p50 / p95 (Time To First Token, ms)
  - Stop-to-Final p50 / p95 (ms)
  - Partial Stability (0.0..1.0)
  - Spoken Command Accuracy (0.0..1.0)
  - Failure Rate (0.0..1.0)
  - Device telemetry summaries (RAM MB peak, CPU %, Battery mAh/min, Thermal state)
"""

from __future__ import annotations

import argparse
import json
import math
import re
import sys
import wave
from pathlib import Path
from typing import Any

BUCKETS = ("clean_de", "noisy_de", "en", "mixed_de_en")

TARGETS = {
    "wer_max": {
        "clean_de": 0.08,
        "noisy_de": 0.16,
        "en": 0.08,
        "mixed_de_en": 0.12,
    },
    "ttft_p50_ms_max": 350.0,
    "ttft_p95_ms_max": 700.0,
    "stop_to_final_p50_ms_max": 900.0,
    "stop_to_final_p95_ms_max": 2200.0,
    "partial_stability_min": 0.90,
    "command_accuracy_min": 0.92,
    "failure_rate_max": 0.02,
}

TOKEN_RE = re.compile(r"[^\w]+", re.UNICODE)


def tokenize(text: str) -> list[str]:
    return [t for t in TOKEN_RE.sub(" ", text.lower()).split() if t]


def word_error_rate(reference: str, hypothesis: str) -> tuple[int, int]:
    ref = tokenize(reference)
    hyp = tokenize(hypothesis)
    if not ref:
        return (len(hyp), 0)
    prev = list(range(len(hyp) + 1))
    for i, r_tok in enumerate(ref, start=1):
        curr = [i] + [0] * len(hyp)
        for j, h_tok in enumerate(hyp, start=1):
            cost = 0 if r_tok == h_tok else 1
            curr[j] = min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
        prev = curr
    return (prev[-1], len(ref))


def percentile(values: list[float], p: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    if len(ordered) == 1:
        return round(ordered[0], 2)
    idx = (len(ordered) - 1) * (p / 100.0)
    lo = math.floor(idx)
    hi = math.ceil(idx)
    if lo == hi:
        return round(ordered[lo], 2)
    frac = idx - lo
    return round(ordered[lo] * (1.0 - frac) + ordered[hi] * frac, 2)


def compute_partial_stability(partials: list[str]) -> float | None:
    if not partials:
        return None
    prev_words: list[str] = []
    emitted = 0
    retracted = 0
    for frame in partials:
        words = tokenize(frame)
        if not words:
            continue
        common = 0
        for a, b in zip(prev_words, words):
            if a == b:
                common += 1
            else:
                break
        if len(words) > len(prev_words):
            emitted += len(words) - len(prev_words)
        if len(prev_words) > common:
            retracted += len(prev_words) - common
        prev_words = words
    denom = max(emitted, 1)
    return round(max(0.0, min(1.0, 1.0 - (retracted / denom))), 4)


def inspect_wav(wav_path: Path) -> dict[str, Any]:
    if not wav_path.is_file():
        return {"exists": False}
    try:
        with wave.open(str(wav_path), "rb") as wf:
            rate = wf.getframerate()
            channels = wf.getnchannels()
            width = wf.getsampwidth()
            frames = wf.getnframes()
            duration_s = round(frames / float(rate), 3) if rate > 0 else 0.0
            return {
                "exists": True,
                "sample_rate_hz": rate,
                "channels": channels,
                "sample_width_bytes": width,
                "duration_sec": duration_s,
                "valid_16k_mono_pcm": rate == 16000 and channels == 1 and width == 2 and frames > 0,
            }
    except (wave.Error, OSError) as exc:
        return {"exists": True, "error": str(exc), "valid_16k_mono_pcm": False}


def dry_run_fixtures() -> list[dict[str, Any]]:
    """Synthetic schema-verification fixtures (never reported as real device audio)."""
    return [
        {
            "id": "fixture_clean_de_1",
            "bucket": "clean_de",
            "reference": "Wir treffen uns morgen um 14 Uhr in München.",
            "hypothesis": "Wir treffen uns morgen um 14 Uhr in München.",
            "partials": ["Wir", "Wir treffen uns", "Wir treffen uns morgen um 14 Uhr in München"],
            "ttft_ms": 210.0,
            "stop_to_final_ms": 620.0,
            "expected_commands": 1,
            "matched_commands": 1,
            "failed": False,
            "telemetry": {"ram_mb_peak": 290.0, "cpu_pct_avg": 32.0, "battery_mah_per_min": 4.2, "thermal_status": "NONE"},
        },
        {
            "id": "fixture_noisy_de_1",
            "bucket": "noisy_de",
            "reference": "Bitte nicht vergessen das Paket heute abzugeben.",
            "hypothesis": "Bitte nicht vergessen das Paket heute abzugeben.",
            "partials": ["Bitte", "Bitte nicht vergessen", "Bitte nicht vergessen das Paket heute abzugeben"],
            "ttft_ms": 260.0,
            "stop_to_final_ms": 840.0,
            "expected_commands": 0,
            "matched_commands": 0,
            "failed": False,
            "telemetry": {"ram_mb_peak": 340.0, "cpu_pct_avg": 41.0, "battery_mah_per_min": 5.1, "thermal_status": "LIGHT"},
        },
        {
            "id": "fixture_en_1",
            "bucket": "en",
            "reference": "Please check release v2.9.4 before Friday.",
            "hypothesis": "Please check release v2.9.4 before Friday.",
            "partials": ["Please", "Please check release", "Please check release v2.9.4 before Friday"],
            "ttft_ms": 195.0,
            "stop_to_final_ms": 580.0,
            "expected_commands": 0,
            "matched_commands": 0,
            "failed": False,
            "telemetry": {"ram_mb_peak": 280.0, "cpu_pct_avg": 29.0, "battery_mah_per_min": 3.9, "thermal_status": "NONE"},
        },
        {
            "id": "fixture_mixed_1",
            "bucket": "mixed_de_en",
            "reference": "Wir starten das Deployment für den Release Branch heute.",
            "hypothesis": "Wir starten das Deployment für den Release Branch heute.",
            "partials": ["Wir starten", "Wir starten das Deployment", "Wir starten das Deployment für den Release Branch heute"],
            "ttft_ms": 240.0,
            "stop_to_final_ms": 790.0,
            "expected_commands": 1,
            "matched_commands": 1,
            "failed": False,
            "telemetry": {"ram_mb_peak": 355.0, "cpu_pct_avg": 38.0, "battery_mah_per_min": 4.8, "thermal_status": "NONE"},
        },
    ]


def evaluate_entries(entries: list[dict[str, Any]], manifest_dir: Path | None, data_source: str) -> dict[str, Any]:
    bucket_stats: dict[str, dict[str, Any]] = {
        b: {"count": 0, "edits": 0, "ref_words": 0, "failures": 0} for b in BUCKETS
    }
    ttft_list: list[float] = []
    stop_final_list: list[float] = []
    stability_list: list[float] = []
    cmd_expected = 0
    cmd_matched = 0
    total_count = 0
    total_failures = 0
    wav_checked = 0
    wav_valid = 0
    ram_peaks: list[float] = []
    cpu_avgs: list[float] = []
    battery_rates: list[float] = []
    thermal_rank = {"NONE": 0, "LIGHT": 1, "MODERATE": 2, "SEVERE": 3, "CRITICAL": 4}
    thermal_max = "NONE"

    for entry in entries:
        total_count += 1
        bucket = entry.get("bucket", "clean_de")
        if bucket not in bucket_stats:
            bucket_stats[bucket] = {"count": 0, "edits": 0, "ref_words": 0, "failures": 0}
        bstat = bucket_stats[bucket]
        bstat["count"] += 1

        if entry.get("wav_path") and manifest_dir is not None:
            wav_checked += 1
            info = inspect_wav((manifest_dir / entry["wav_path"]).resolve())
            if info.get("valid_16k_mono_pcm"):
                wav_valid += 1

        failed = bool(entry.get("failed", False))
        if failed:
            total_failures += 1
            bstat["failures"] += 1
        else:
            edits, ref_len = word_error_rate(entry.get("reference", ""), entry.get("hypothesis", ""))
            bstat["edits"] += edits
            bstat["ref_words"] += ref_len

        if entry.get("ttft_ms") is not None:
            ttft_list.append(float(entry["ttft_ms"]))
        if entry.get("stop_to_final_ms") is not None:
            stop_final_list.append(float(entry["stop_to_final_ms"]))

        if entry.get("partial_stability") is not None:
            stability_list.append(float(entry["partial_stability"]))
        elif entry.get("partials"):
            score = compute_partial_stability(entry["partials"])
            if score is not None:
                stability_list.append(score)

        cmd_expected += int(entry.get("expected_commands", 0))
        cmd_matched += int(entry.get("matched_commands", 0))

        tel = entry.get("telemetry") or {}
        if tel.get("ram_mb_peak") is not None:
            ram_peaks.append(float(tel["ram_mb_peak"]))
        if tel.get("cpu_pct_avg") is not None:
            cpu_avgs.append(float(tel["cpu_pct_avg"]))
        if tel.get("battery_mah_per_min") is not None:
            battery_rates.append(float(tel["battery_mah_per_min"]))
        th = str(tel.get("thermal_status", "NONE")).upper()
        if thermal_rank.get(th, 0) > thermal_rank.get(thermal_max, 0):
            thermal_max = th

    per_bucket_wer: dict[str, float | None] = {}
    total_edits = 0
    total_ref_words = 0
    for b, st in bucket_stats.items():
        if st["ref_words"] > 0:
            per_bucket_wer[b] = round(st["edits"] / float(st["ref_words"]), 4)
            total_edits += st["edits"]
            total_ref_words += st["ref_words"]
        else:
            per_bucket_wer[b] = None

    overall_wer = round(total_edits / float(total_ref_words), 4) if total_ref_words > 0 else None
    mean_stability = round(sum(stability_list) / len(stability_list), 4) if stability_list else None
    cmd_accuracy = round(cmd_matched / float(cmd_expected), 4) if cmd_expected > 0 else None
    failure_rate = round(total_failures / float(total_count), 4) if total_count > 0 else None

    return {
        "schema_version": 2,
        "data_source": data_source,
        "total_samples": total_count,
        "wav_validation": {
            "checked": wav_checked,
            "valid_16k_mono_pcm": wav_valid,
        },
        "measured": {
            "overall_wer": overall_wer,
            "bucket_wer": per_bucket_wer,
            "ttft_p50_ms": percentile(ttft_list, 50.0),
            "ttft_p95_ms": percentile(ttft_list, 95.0),
            "stop_to_final_p50_ms": percentile(stop_final_list, 50.0),
            "stop_to_final_p95_ms": percentile(stop_final_list, 95.0),
            "partial_stability_mean": mean_stability,
            "command_accuracy": cmd_accuracy,
            "failure_rate": failure_rate,
            "device_telemetry": {
                "ram_mb_peak_max": round(max(ram_peaks), 2) if ram_peaks else None,
                "cpu_pct_avg_mean": round(sum(cpu_avgs) / len(cpu_avgs), 2) if cpu_avgs else None,
                "battery_mah_per_min_mean": round(sum(battery_rates) / len(battery_rates), 2) if battery_rates else None,
                "thermal_status_max": thermal_max if (ram_peaks or cpu_avgs or battery_rates) else None,
            },
        },
        "targets": TARGETS,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Tapwing two-pass dictation audio evaluation harness")
    parser.add_argument("--manifest", type=Path, help="Path to local JSONL manifest referencing 16 kHz mono WAV files")
    parser.add_argument("--dry-run-fixtures", action="store_true", help="Run deterministic synthetic fixture check")
    parser.add_argument("--out", type=Path, help="Optional path to write JSON report")
    args = parser.parse_args()

    if not args.manifest and not args.dry_run_fixtures:
        parser.error("Specify either --manifest <jsonl> or --dry-run-fixtures")

    if args.manifest:
        if not args.manifest.is_file():
            print(f"Manifest not found: {args.manifest}", file=sys.stderr)
            return 2
        entries = []
        with args.manifest.open("r", encoding="utf-8") as fh:
            for line in fh:
                raw = line.strip()
                if not raw or raw.startswith("#"):
                    continue
                entries.append(json.loads(raw))
        report = evaluate_entries(entries, args.manifest.parent, data_source="real_audio_manifest")
    else:
        report = evaluate_entries(dry_run_fixtures(), None, data_source="synthetic_dry_run_fixture")

    payload = json.dumps(report, indent=2, ensure_ascii=False)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(payload + "\n", encoding="utf-8")
    print(payload)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
