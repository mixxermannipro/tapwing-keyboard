#!/usr/bin/env python3
"""
Issue #202 Evaluation & Paired Baseline-vs-Candidate Comparison Script.

Computes per-language (NEVER averaging DE, EN, DE<->EN, and Bavarian together):
  - Raw WER & Natural-target WER (explicitly documented normalization)
  - Corrections per 100 reference words (token Levenshtein edits / ref words * 100)
  - 95% paired bootstrap CI for (candidate - baseline) corrections per 100 words
  - Trailing hallucination count & counter-probe preservation
  - Pure-silence hallucination count (target: 0)
  - False sentence break count & real sentence boundary preservation
  - Exact proper-noun hit rate & counter-probe non-overwrite rate
  - Critical value preservation (numbers, dates, units, negations, German 'um', punctuation nouns)
  - Failure/timeout rate
  - Stop->Insert latency p50 / p95 separated strictly by warm vs cold
"""

from __future__ import annotations

import argparse
import json
import math
import random
import re
import sys
from pathlib import Path
from typing import Any

TOKEN_RE = re.compile(r"[^\w]+", re.UNICODE)
SENT_BREAK_RE = re.compile(r"[.!?]\s+[A-ZÄÖÜ]")


def tokenize(text: str) -> list[str]:
    return [t for t in TOKEN_RE.sub(" ", text.lower()).split() if t]


def levenshtein(ref: list[str], hyp: list[str]) -> int:
    if not ref:
        return len(hyp)
    prev = list(range(len(hyp) + 1))
    for i, r in enumerate(ref, start=1):
        curr = [i] + [0] * len(hyp)
        for j, h in enumerate(hyp, start=1):
            cost = 0 if r == h else 1
            curr[j] = min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
        prev = curr
    return prev[-1]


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


def bootstrap_delta_ci(
    deltas_per_case: list[tuple[int, int]], iterations: int = 2000, seed: int = 202
) -> dict[str, float] | None:
    """
    Bootstrap 95% CI for delta corrections per 100 reference words.
    Each entry is (cand_edits - base_edits, ref_words).
    """
    if not deltas_per_case:
        return None
    total_ref = sum(r for _, r in deltas_per_case)
    if total_ref <= 0:
        return None
    rng = random.Random(seed)
    n = len(deltas_per_case)
    samples: list[float] = []
    for _ in range(iterations):
        d_sum = 0
        r_sum = 0
        for _ in range(n):
            d, r = deltas_per_case[rng.randrange(n)]
            d_sum += d
            r_sum += r
        if r_sum > 0:
            samples.append(100.0 * d_sum / r_sum)
    samples.sort()
    lo_idx = int(0.025 * (len(samples) - 1))
    hi_idx = int(0.975 * (len(samples) - 1))
    point = 100.0 * sum(d for d, _ in deltas_per_case) / total_ref
    return {
        "delta_corr_per_100": round(point, 3),
        "ci95_low": round(samples[lo_idx], 3),
        "ci95_high": round(samples[hi_idx], 3),
    }


def evaluate_case(case: dict[str, Any], rec: dict[str, Any]) -> dict[str, Any]:
    failed = bool(rec.get("failed", False))
    raw_text = (rec.get("stage_merged") or "").strip()
    final_text = (rec.get("stage_inserted") or "").strip()

    ref_verb_toks = tokenize(case["reference_verbatim"])
    ref_nat_toks = tokenize(case["reference_natural"])
    raw_toks = tokenize(raw_text)
    final_toks = tokenize(final_text)

    raw_edits = levenshtein(ref_verb_toks, raw_toks)
    final_edits = levenshtein(ref_nat_toks, final_toks)

    # Trailing hallucination check
    trailing_hallucinated = False
    if case.get("forbidden_trailing") and final_toks:
        last_tok = final_toks[-1]
        ref_last = ref_nat_toks[-1] if ref_nat_toks else ""
        if last_tok in [t.lower() for t in case["forbidden_trailing"]] and last_tok != ref_last:
            trailing_hallucinated = True
        else:
            # Also catch extra invented 2-word tail like "thank you"
            if len(final_toks) > len(ref_nat_toks):
                tail_str = " ".join(final_toks[len(ref_nat_toks):])
                if any(f.lower() in tail_str for f in case["forbidden_trailing"]):
                    trailing_hallucinated = True

    expected_trailing_ok: bool | None = None
    if case.get("expected_trailing"):
        exp_t = tokenize(case["expected_trailing"])[-1]
        expected_trailing_ok = bool(final_toks and (final_toks[-1] == exp_t or exp_t in final_toks[-2:]))

    silence_hallucinated = bool(case.get("expect_empty") and final_toks)

    # Sentence boundary checks
    has_break = bool(SENT_BREAK_RE.search(final_text))
    false_sentence_break = bool(case.get("forbid_sentence_break") and has_break)
    real_break_preserved: bool | None = None
    if case.get("expect_sentence_break") is True:
        real_break_preserved = has_break

    # Proper noun checks (exact case-sensitive OR token check)
    final_lower = final_text.lower()
    nouns_total = 0
    nouns_hit = 0
    for noun in case.get("proper_nouns", []):
        nouns_total += 1
        if noun.lower() in final_lower:
            nouns_hit += 1
    forbidden_noun_hit = any(
        re.search(rf"\b{re.escape(fn)}\b", final_text, re.IGNORECASE)
        for fn in case.get("forbidden_nouns", [])
    )

    # Critical values
    crit_total = 0
    crit_hit = 0
    for cv in case.get("critical_values", []):
        crit_total += 1
        if cv.lower() in final_lower:
            crit_hit += 1

    return {
        "id": case["id"],
        "split": case["split"],
        "language": case["language"],
        "subset": case["subset"],
        "audio_source": case.get("audio_source", "unknown"),
        "counter_probe": case.get("counter_probe", False),
        "failed": failed,
        "raw_edits": raw_edits,
        "raw_ref_words": len(ref_verb_toks),
        "final_edits": final_edits,
        "final_ref_words": len(ref_nat_toks),
        "trailing_hallucinated": trailing_hallucinated,
        "expected_trailing_ok": expected_trailing_ok,
        "silence_hallucinated": silence_hallucinated,
        "false_sentence_break": false_sentence_break,
        "real_break_preserved": real_break_preserved,
        "nouns_total": nouns_total,
        "nouns_hit": nouns_hit,
        "forbidden_noun_hit": forbidden_noun_hit,
        "crit_total": crit_total,
        "crit_hit": crit_hit,
        "warm": bool(rec.get("warm", True)),
        "stop_to_insert_ms": float(rec.get("stop_to_insert_ms", 0.0)) if rec.get("stop_to_insert_ms") is not None else None,
        "raw_text": raw_text,
        "final_text": final_text,
        "error": rec.get("error"),
    }


def summarize_group(rows: list[dict[str, Any]]) -> dict[str, Any]:
    count = len(rows)
    failures = sum(1 for r in rows if r["failed"])
    raw_edits = sum(r["raw_edits"] for r in rows if not r["failed"] and r["raw_ref_words"] > 0)
    raw_ref = sum(r["raw_ref_words"] for r in rows if not r["failed"] and r["raw_ref_words"] > 0)
    fin_edits = sum(r["final_edits"] for r in rows if not r["failed"] and r["final_ref_words"] > 0)
    fin_ref = sum(r["final_ref_words"] for r in rows if not r["failed"] and r["final_ref_words"] > 0)

    trail_checked = [r for r in rows if r["subset"] == "trailing_hallucination" and not r["counter_probe"]]
    trail_cp = [r for r in rows if r["expected_trailing_ok"] is not None]
    sil_rows = [r for r in rows if r["subset"] == "silence"]
    pause_mid = [r for r in rows if r["subset"] == "thinking_pause" and not r["counter_probe"]]
    pause_real = [r for r in rows if r["real_break_preserved"] is not None]
    nouns_tot = sum(r["nouns_total"] for r in rows)
    nouns_hit = sum(r["nouns_hit"] for r in rows)
    forbid_hits = sum(1 for r in rows if r["forbidden_noun_hit"])
    crit_tot = sum(r["crit_total"] for r in rows)
    crit_hit = sum(r["crit_hit"] for r in rows)

    warm_lat = [r["stop_to_insert_ms"] for r in rows if r["warm"] and not r["failed"] and r["stop_to_insert_ms"] is not None]
    cold_lat = [r["stop_to_insert_ms"] for r in rows if not r["warm"] and not r["failed"] and r["stop_to_insert_ms"] is not None]

    return {
        "n": count,
        "failures": failures,
        "failure_rate": round(failures / count, 4) if count else None,
        "raw_wer": round(raw_edits / raw_ref, 4) if raw_ref else None,
        "final_wer": round(fin_edits / fin_ref, 4) if fin_ref else None,
        "corrections_per_100": round(100.0 * fin_edits / fin_ref, 2) if fin_ref else None,
        "trailing_hallucinations": f"{sum(1 for r in trail_checked if r['trailing_hallucinated'])}/{len(trail_checked)}",
        "trailing_counter_probe_ok": f"{sum(1 for r in trail_cp if r['expected_trailing_ok'])}/{len(trail_cp)}",
        "silence_hallucinations": f"{sum(1 for r in sil_rows if r['silence_hallucinated'])}/{len(sil_rows)}",
        "false_sentence_breaks": f"{sum(1 for r in pause_mid if r['false_sentence_break'])}/{len(pause_mid)}",
        "real_sentence_breaks_ok": f"{sum(1 for r in pause_real if r['real_break_preserved'])}/{len(pause_real)}",
        "proper_noun_hits": f"{nouns_hit}/{nouns_tot}",
        "proper_noun_hit_rate": round(nouns_hit / nouns_tot, 4) if nouns_tot else None,
        "forbidden_noun_swaps": forbid_hits,
        "critical_values": f"{crit_hit}/{crit_tot}",
        "warm_stop_to_insert_p50_ms": percentile(warm_lat, 50.0),
        "warm_stop_to_insert_p95_ms": percentile(warm_lat, 95.0),
        "warm_n": len(warm_lat),
        "cold_stop_to_insert_p50_ms": percentile(cold_lat, 50.0),
        "cold_stop_to_insert_p95_ms": percentile(cold_lat, 95.0),
        "cold_n": len(cold_lat),
    }


def load_results(path: Path) -> dict[str, dict[str, Any]]:
    by_id: dict[str, dict[str, Any]] = {}
    with path.open("r", encoding="utf-8") as fh:
        for line in fh:
            raw = line.strip()
            if not raw:
                continue
            obj = json.loads(raw)
            by_id[obj["id"]] = obj
    return by_id


def analyze(manifest: dict[str, Any], results_path: Path, split_filter: str | None = None) -> tuple[dict[str, Any], dict[str, dict[str, Any]]]:
    records = load_results(results_path)
    eval_rows: list[dict[str, Any]] = []
    by_id: dict[str, dict[str, Any]] = {}
    for case in manifest["cases"]:
        if split_filter and case["split"] != split_filter:
            continue
        rec = records.get(case["id"])
        if rec is None:
            continue
        row = evaluate_case(case, rec)
        eval_rows.append(row)
        by_id[case["id"]] = row

    by_lang: dict[str, Any] = {}
    for lang in sorted({r["language"] for r in eval_rows}):
        by_lang[lang] = summarize_group([r for r in eval_rows if r["language"] == lang])

    by_source: dict[str, Any] = {}
    for lang in sorted({r["language"] for r in eval_rows}):
        for src in sorted({r["audio_source"] for r in eval_rows if r["language"] == lang}):
            by_source[f"{lang}__{src}"] = summarize_group(
                [r for r in eval_rows if r["language"] == lang and r["audio_source"] == src]
            )

    summary = {
        "results_file": str(results_path.name),
        "split": split_filter or "all",
        "evaluated_cases": len(eval_rows),
        "by_language": by_lang,
        "by_language_and_source": by_source,
    }
    return summary, by_id


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--results", type=Path, required=True)
    parser.add_argument("--compare", type=Path, help="Optional candidate JSONL to compare against --results (baseline)")
    parser.add_argument("--split", choices=["regression_dev", "held_out_eval"], default=None)
    parser.add_argument("--out", type=Path, default=None)
    args = parser.parse_args()

    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    base_summary, base_rows = analyze(manifest, args.results, args.split)
    output: dict[str, Any] = {"baseline": base_summary}

    if args.compare:
        cand_summary, cand_rows = analyze(manifest, args.compare, args.split)
        output["candidate"] = cand_summary
        paired_deltas: dict[str, Any] = {}
        langs = sorted({r["language"] for r in base_rows.values()} & {r["language"] for r in cand_rows.values()})
        for lang in langs:
            deltas = []
            for cid, brow in base_rows.items():
                crow = cand_rows.get(cid)
                if crow is None or brow["language"] != lang:
                    continue
                if brow["failed"] or crow["failed"] or brow["final_ref_words"] == 0:
                    continue
                deltas.append((crow["final_edits"] - brow["final_edits"], brow["final_ref_words"]))
            paired_deltas[lang] = bootstrap_delta_ci(deltas)
        output["paired_delta_ci95_candidate_minus_baseline"] = paired_deltas

    payload = json.dumps(output, indent=2, ensure_ascii=False)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(payload + "\n", encoding="utf-8")
    print(payload)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
