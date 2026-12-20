#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify that source edits in version.properties, CHANGELOG.md and PRIVACY_POLICY.md propagate into website output."""

from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SYNC_SCRIPT = ROOT / "scripts" / "sync_docs_version.py"

FILES_TO_COPY = [
    "version.properties",
    "CHANGELOG.md",
    "PRIVACY_POLICY.md",
    "README.md",
    "docs/README.en.md",
    "docs/play-store/DATA_SAFETY_AND_REVIEW.md",
    "PLAY_STORE_GUIDE.md",
    "site/public/js/site-config.js",
    "site/public/index.html",
    "site/public/en/index.html",
    "site/public/privacy.html",
]


class SyncDocsVersionTest(unittest.TestCase):
    def test_source_changes_propagate_to_website_outputs(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_root = Path(tmp)
            for rel in FILES_TO_COPY:
                src = ROOT / rel
                self.assertTrue(src.is_file(), f"Missing expected file: {rel}")
                dst = tmp_root / rel
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src, dst)

            (tmp_root / "version.properties").write_text(
                "versionCode=30\nversionName=2.11.0\n",
                encoding="utf-8",
            )
            changelog = (tmp_root / "CHANGELOG.md").read_text(encoding="utf-8")
            changelog = changelog.replace(
                "## [Unreleased]\n",
                "## [Unreleased]\n\n"
                "## [2.11.0] — `versionCode = 30` (2027-01-15)\n\n"
                "### Automatisierter Sync-Test & Release-Hinweis\n"
                "- Verifies automatic propagation into DE and EN website files.\n",
                1,
            )
            (tmp_root / "CHANGELOG.md").write_text(changelog, encoding="utf-8")

            privacy = (tmp_root / "PRIVACY_POLICY.md").read_text(encoding="utf-8")
            privacy = privacy.replace("`2026-12-13`", "`2027-01-15`", 1)
            (tmp_root / "PRIVACY_POLICY.md").write_text(privacy, encoding="utf-8")

            stale_check = subprocess.run(
                [sys.executable, str(SYNC_SCRIPT), "--root", str(tmp_root), "--check"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertNotEqual(stale_check.returncode, 0, "Expected --check to fail before sync")

            run_sync = subprocess.run(
                [sys.executable, str(SYNC_SCRIPT), "--root", str(tmp_root)],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(run_sync.returncode, 0, run_sync.stderr)

            clean_check = subprocess.run(
                [sys.executable, str(SYNC_SCRIPT), "--root", str(tmp_root), "--check"],
                capture_output=True,
                text=True,
                check=False,
            )
            self.assertEqual(clean_check.returncode, 0, clean_check.stderr)

            config_js = (tmp_root / "site/public/js/site-config.js").read_text(encoding="utf-8")
            self.assertIn("currentVersion: '2.11.0'", config_js)
            self.assertIn("versionCode: 30", config_js)
            self.assertIn("privacyDate: '2027-01-15'", config_js)

            for html_rel in ("site/public/index.html", "site/public/en/index.html"):
                html_text = (tmp_root / html_rel).read_text(encoding="utf-8")
                self.assertIn("data-sync-version>v2.11.0<", html_text)
                self.assertIn("data-sync-version-code>30<", html_text)
                self.assertIn("versionCode = 30", html_text)
                self.assertIn("Automatisierter Sync-Test &amp; Release-Hinweis", html_text)
                self.assertIn("data-sync-privacy-date>2027-01-15<", html_text)

            privacy_html = (tmp_root / "site/public/privacy.html").read_text(encoding="utf-8")
            self.assertIn("Stand / Effective Date: 2027-01-15", privacy_html)


if __name__ == "__main__":
    unittest.main()
