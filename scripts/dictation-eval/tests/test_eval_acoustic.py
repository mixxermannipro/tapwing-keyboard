#!/usr/bin/env python3
"""Stdlib unittest suite for eval_acoustic.py (run: python3 -m unittest discover -s scripts/dictation-eval/tests)."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from eval_acoustic import (  # noqa: E402
    DRY_RUN_FIXTURES,
    compute_report,
    main,
    render_markdown,
    validate_manifest,
    wer,
)


class WerTest(unittest.TestCase):
    def test_perfect_hypothesis(self):
        self.assertEqual(0.0, wer("Wir treffen uns morgen", "Wir treffen uns morgen"))

    def test_substitution_and_insertion(self):
        self.assertAlmostEqual(0.25, wer("one two three four", "one two four"))  # deletion
        self.assertAlmostEqual(0.5, wer("one two", "one too two"))  # one insertion, "two" aligns

    def test_empty_reference(self):
        self.assertEqual(0.0, wer("", ""))
        self.assertEqual(1.0, wer("", "words"))


class ManifestValidationTest(unittest.TestCase):
    def _write(self, lines):
        tmp = tempfile.NamedTemporaryFile("w", suffix=".jsonl", delete=False, encoding="utf-8")
        tmp.write("\n".join(lines) + "\n")
        tmp.close()
        return Path(tmp.name)

    def test_example_manifest_is_valid(self):
        example = Path(__file__).resolve().parents[1] / "datasets" / "audio_manifest.example.jsonl"
        records = validate_manifest(example)
        self.assertEqual(4, len(records))

    def test_missing_reference_rejected(self):
        path = self._write([json.dumps({"id": "x", "bucket": "clean_de", "wav_path": "x.wav"})])
        with self.assertRaises(ValueError):
            validate_manifest(path)

    def test_duplicate_id_rejected(self):
        rec = {"id": "dup", "bucket": "clean_de", "wav_path": "x.wav", "reference": "Hallo Welt"}
        with self.assertRaises(ValueError):
            validate_manifest(self._write([json.dumps(rec), json.dumps(rec)]))


class ReportTest(unittest.TestCase):
    def test_dry_run_fixtures_report(self):
        report = compute_report(DRY_RUN_FIXTURES)
        self.assertEqual(3, report["records"])
        self.assertEqual(0.0, report["cleaned_wer"])
        self.assertGreater(report["raw_wer"], 0.0)
        self.assertEqual(1.0, report["entity_retention"])
        self.assertEqual(1.0, report["self_correction_accuracy"])
        self.assertEqual(260.0, report["ram_mb_peak_max"])
        self.assertIn("clean_de", report["by_bucket"])

    def test_markdown_contains_key_metrics(self):
        markdown = render_markdown(compute_report(DRY_RUN_FIXTURES))
        self.assertIn("Raw ASR WER", markdown)
        self.assertIn("TTFW", markdown)
        self.assertIn("| clean_de |", markdown)

    def test_dry_run_cli_exits_zero(self):
        self.assertEqual(0, main(["--dry-run-fixtures"]))


if __name__ == "__main__":
    unittest.main()
