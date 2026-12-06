#!/usr/bin/env python3
"""Optional live acoustic WER evaluation against Google FLEURS (CC-BY-4.0) de_de / en_us.

Runs only when GEMINI_API_KEY or GROQ_API_KEY is exported and local/HF FLEURS WAVs are provided.
Never writes or commits any API keys. Outputs JSON summary to stdout or --out.
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import re
import sys
import time
import urllib.request
from pathlib import Path


def tokenize(text: str) -> list[str]:
    return [t for t in re.split(r"[^\w]+", text.lower(), flags=re.UNICODE) if t]


def wer(reference: str, hypothesis: str) -> float:
    ref = tokenize(reference)
    hyp = tokenize(hypothesis)
    if not ref:
        return 0.0 if not hyp else 1.0
    prev = list(range(len(hyp) + 1))
    for i, r in enumerate(ref, 1):
        curr = [i] + [0] * len(hyp)
        for j, h in enumerate(hyp, 1):
            cost = 0 if r == h else 1
            curr[j] = min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
        prev = curr
    return prev[-1] / len(ref)


def transcribe_gemini(wav_path: Path, api_key: str, model: str = "gemini-3.5-transcribe") -> tuple[str, float]:
    audio_b64 = base64.b64encode(wav_path.read_bytes()).decode("ascii")
    payload = {
        "contents": [
            {
                "role": "user",
                "parts": [
                    {"text": "Transcribe the attached audio."},
                    {"inlineData": {"mimeType": "audio/wav", "data": audio_b64}},
                ],
            }
        ],
        "generationConfig": {"thinkingConfig": {"thinkingLevel": "MINIMAL"}},
    }
    req = urllib.request.Request(
        f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json", "x-goog-api-key": api_key},
        method="POST",
    )
    t0 = time.monotonic()
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    latency_ms = (time.monotonic() - t0) * 1000.0
    parts = data["candidates"][0]["content"]["parts"]
    text = "".join(p.get("text", "") for p in parts if not p.get("thought"))
    return text.strip(), latency_ms


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, help="Optional JSONL with {wav, reference, lang}")
    parser.add_argument("--out", type=Path, help="Optional output JSON path")
    args = parser.parse_args()

    ref_meta = json.loads((Path(__file__).parent / "datasets" / "fleurs_reference.json").read_text())
    gemini_key = os.environ.get("GEMINI_API_KEY", "").strip()
    if not gemini_key or not args.manifest or not args.manifest.is_file():
        report = {
            "status": "SKIPPED_NO_API_KEY_OR_WAV_MANIFEST",
            "reason": "Acoustic FLEURS cloud run requires GEMINI_API_KEY and --manifest pointing to local FLEURS WAVs.",
            "vendor_reference": ref_meta["vendor_reported_wer"],
        }
        out_str = json.dumps(report, indent=2)
        if args.out:
            args.out.write_text(out_str + "\n")
        print(out_str)
        return 0

    rows = [json.loads(line) for line in args.manifest.read_text().splitlines() if line.strip()]
    wers = []
    latencies = []
    for row in rows:
        hyp, lat = transcribe_gemini(Path(row["wav"]), gemini_key)
        wers.append(wer(row["reference"], hyp))
        latencies.append(lat)
    latencies.sort()
    p50 = latencies[len(latencies) // 2] if latencies else 0.0
    report = {
        "status": "MEASURED",
        "samples": len(wers),
        "avg_wer_percent": round((sum(wers) / len(wers)) * 100.0, 2) if wers else 0.0,
        "p50_latency_ms": round(p50, 1),
        "vendor_reference": ref_meta["vendor_reported_wer"],
    }
    out_str = json.dumps(report, indent=2)
    if args.out:
        args.out.write_text(out_str + "\n")
    print(out_str)
    return 0


if __name__ == "__main__":
    sys.exit(main())
