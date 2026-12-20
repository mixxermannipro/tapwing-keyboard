#!/usr/bin/env python3
"""
Deterministic audio & manifest generator for Tapwing Issue #202 dictation evaluation.

Produces:
  - Frozen manifest JSON (`scripts/dictation-eval/datasets/issue202_frozen_corpus.json`)
    strictly separating `regression_dev` (debugging/regression) from `held_out_eval`
    (final acceptance, NEVER used for tuning).
  - 16 kHz mono s16le WAV files under `--audio-dir` (default: `app/build/dictation-eval-audio`,
    git-ignored so bulky WAVs never bloat the repository):
      * Synthetic multi-voice / multi-speed / noisy / spliced-pause / stop-click /
        quiet-tail / pure-silence fixtures via `espeak-ng` + `ffmpeg`.
      * Openly licensed human speech (FLEURS `google/fleurs` CC-BY-4.0 `de_de` & `en_us`
        test split), streamed cleanly up to `--fleurs-limit` utterances per language,
        with exact source URL, license, and SHA-256 recorded in the manifest.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import math
import random
import shutil
import struct
import subprocess
import sys
import tarfile
import urllib.request
import wave
from pathlib import Path
from typing import Any

SAMPLE_RATE = 16_000
REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_MANIFEST = REPO_ROOT / "scripts/dictation-eval/datasets/issue202_frozen_corpus.json"
DEFAULT_AUDIO_DIR = REPO_ROOT / "app/build/dictation-eval-audio"

FLEURS_BASE = "https://huggingface.co/datasets/google/fleurs/resolve/main/data"
FLEURS_LICENSE = "CC-BY-4.0 (google/fleurs)"

DE_VOICES = [
    ("de", 150),
    ("de+f2", 155),
    ("de+m3", 145),
    ("de+f3", 165),
    ("de+m4", 160),
]

EN_VOICES = [
    ("en-us", 150),
    ("en-us+f2", 155),
    ("en-us+m3", 145),
    ("en-gb", 150),
    ("en-gb+f3", 160),
]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def run_cmd(cmd: list[str]) -> None:
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def read_wav_pcm(path: Path) -> list[int]:
    with wave.open(str(path), "rb") as wf:
        assert wf.getframerate() == SAMPLE_RATE, f"Expected 16kHz in {path}, got {wf.getframerate()}"
        assert wf.getnchannels() == 1, f"Expected mono in {path}, got {wf.getnchannels()}"
        assert wf.getsampwidth() == 2, f"Expected s16 in {path}, got {wf.getsampwidth()}"
        raw = wf.readframes(wf.getnframes())
    count = len(raw) // 2
    return list(struct.unpack(f"<{count}h", raw))


def write_wav_pcm(path: Path, samples: list[int]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    clamped = [max(-32768, min(32767, int(s))) for s in samples]
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SAMPLE_RATE)
        wf.writeframes(struct.pack(f"<{len(clamped)}h", *clamped))


def synth_raw_tts(text: str, voice: str, speed_wpm: int, out_wav: Path, tmp_dir: Path) -> list[int]:
    raw_path = tmp_dir / f"raw_{hashlib.md5(f'{voice}|{speed_wpm}|{text}'.encode()).hexdigest()}.wav"
    norm_path = tmp_dir / f"norm_{raw_path.name}"
    if not norm_path.is_file():
        run_cmd(["espeak-ng", "-v", voice, "-s", str(speed_wpm), "-w", str(raw_path), text])
        run_cmd([
            "ffmpeg", "-y", "-i", str(raw_path),
            "-ar", str(SAMPLE_RATE), "-ac", "1", "-sample_fmt", "s16",
            str(norm_path),
        ])
    return read_wav_pcm(norm_path)


def make_noise(num_samples: int, amplitude: float, seed: int) -> list[int]:
    rng = random.Random(seed)
    return [int(rng.gauss(0.0, amplitude)) for _ in range(num_samples)]


def make_stop_click(seed: int) -> list[int]:
    """Short 35ms decaying mechanical tap transient simulating pressing the Stop button."""
    n = int(SAMPLE_RATE * 0.035)
    rng = random.Random(seed)
    out = []
    for i in range(n):
        env = math.exp(-i / (SAMPLE_RATE * 0.006))
        sig = (math.sin(2.0 * math.pi * 920.0 * i / SAMPLE_RATE) * 0.6 + rng.uniform(-0.4, 0.4))
        out.append(int(sig * env * 9000))
    return out


def mix_noise(samples: list[int], noise_amp: float, seed: int) -> list[int]:
    noise = make_noise(len(samples), noise_amp, seed)
    return [max(-32768, min(32767, s + n)) for s, n in zip(samples, noise)]


def attenuate_tail(samples: list[int], tail_ms: int = 350, factor: float = 0.22) -> list[int]:
    tail_n = min(len(samples), int(SAMPLE_RATE * tail_ms / 1000))
    if tail_n <= 0:
        return samples
    out = list(samples)
    start = len(out) - tail_n
    for i in range(tail_n):
        out[start + i] = int(out[start + i] * factor)
    return out


def trim_edges(samples: list[int], thresh: int = 200) -> list[int]:
    first = 0
    while first < len(samples) and abs(samples[first]) < thresh:
        first += 1
    last = len(samples) - 1
    while last > first and abs(samples[last]) < thresh:
        last -= 1
    pad = int(SAMPLE_RATE * 0.08)
    lo = max(0, first - pad)
    hi = min(len(samples), last + pad + 1)
    return samples[lo:hi] if hi > lo else samples


def build_case_definitions() -> list[dict[str, Any]]:
    """
    Defines the complete versioned corpus.
    Each item carries `split` (`regression_dev` or `held_out_eval`), `language` (`de`, `en`, `de_en_mixed`),
    `subset` (e.g. `clean`, `noisy`, `bavarian`, `trailing_hallucination`, `thinking_pause`, `proper_names`, ...),
    `defect_tag`, `counter_probe`, `reference_verbatim`, `reference_natural`, `proper_nouns`, `critical_values`,
    `dictionary_terms`, `forbidden_trailing`, `multilingual`, and `audio_spec`.
    """
    cases: list[dict[str, Any]] = []

    def add(
        cid: str,
        split: str,
        language: str,
        locale: str,
        subset: str,
        tts_spec: dict[str, Any],
        ref_verbatim: str,
        ref_natural: str,
        *,
        defect_tag: str = "general",
        counter_probe: bool = False,
        proper_nouns: list[str] | None = None,
        forbidden_nouns: list[str] | None = None,
        critical_values: list[str] | None = None,
        forbidden_trailing: list[str] | None = None,
        expected_trailing: str | None = None,
        dictionary_terms: list[str] | None = None,
        multilingual: bool = False,
        dialect_profile: str = "STANDARD",
        expect_empty: bool = False,
        expect_sentence_break: bool | None = None,
        forbid_sentence_break: bool = False,
        noise_amp: float = 0.0,
        voice_idx: int = 0,
        direction: str | None = None,
    ) -> None:
        cases.append({
            "id": cid,
            "split": split,
            "language": language,
            "locale": locale,
            "subset": subset,
            "defect_tag": defect_tag,
            "counter_probe": counter_probe,
            "audio_source": "synthetic_espeak_ng",
            "tts_spec": tts_spec,
            "voice_idx": voice_idx,
            "noise_amp": noise_amp,
            "reference_verbatim": ref_verbatim,
            "reference_natural": ref_natural,
            "proper_nouns": proper_nouns or [],
            "forbidden_nouns": forbidden_nouns or [],
            "critical_values": critical_values or [],
            "forbidden_trailing": forbidden_trailing or [],
            "expected_trailing": expected_trailing,
            "dictionary_terms": dictionary_terms or [],
            "multilingual": multilingual,
            "dialect_profile": dialect_profile,
            "expect_empty": expect_empty,
            "expect_sentence_break": expect_sentence_break,
            "forbid_sentence_break": forbid_sentence_break,
            "direction": direction,
        })

    # =========================================================================
    # 1. REGRESSION_DEV (paired defect cases for reproduction & unit debugging)
    # =========================================================================
    # --- Defect A: Trailing hallucinations / silence vs genuine trailing words ---
    dev_trailing_de = [
        ("dev_de_trail_sil_1", "Wir treffen uns morgen im Büro.", 1500, False, 0.0),
        ("dev_de_trail_sil_2", "Bitte sende mir die Dateien bis heute Abend.", 2000, True, 80.0),
        ("dev_de_trail_sil_3", "Der Termin wurde auf Freitag verschoben.", 1200, True, 0.0),
    ]
    for i, (cid, txt, trail_ms, click, noise) in enumerate(dev_trailing_de):
        add(
            cid, "regression_dev", "de", "de-DE", "trailing_hallucination",
            {"type": "trailing", "text": txt, "trail_ms": trail_ms, "stop_click": click},
            txt, txt, defect_tag="trailing_hallucination",
            forbidden_trailing=["yeah", "ja", "you", "thank you", "okay", "ok"],
            noise_amp=noise, voice_idx=i,
        )
    add(
        "dev_de_trail_cp_ja", "regression_dev", "de", "de-DE", "trailing_hallucination",
        {"type": "trailing", "text": "Wir starten morgen um neun, ja.", "trail_ms": 400, "stop_click": False},
        "Wir starten morgen um neun, ja.", "Wir starten morgen um neun, ja.",
        defect_tag="trailing_hallucination", counter_probe=True, expected_trailing="ja", voice_idx=1,
    )
    add(
        "dev_de_pure_silence", "regression_dev", "de", "de-DE", "silence",
        {"type": "silence", "duration_ms": 1800, "stop_click": False},
        "", "", defect_tag="silence", expect_empty=True,
    )
    add(
        "dev_de_silence_click", "regression_dev", "de", "de-DE", "silence",
        {"type": "silence", "duration_ms": 1400, "stop_click": True},
        "", "", defect_tag="silence", expect_empty=True, noise_amp=25.0,
    )
    add(
        "dev_de_quiet_end", "regression_dev", "de", "de-DE", "quiet_tail",
        {"type": "quiet_tail", "text": "Ich bringe die Unterlagen morgen mit.", "tail_ms": 380, "factor": 0.25},
        "Ich bringe die Unterlagen morgen mit.", "Ich bringe die Unterlagen morgen mit.",
        defect_tag="trailing_hallucination", counter_probe=True, expected_trailing="mit", voice_idx=2,
    )
    dev_trailing_en = [
        ("dev_en_trail_sil_1", "We will meet at the office tomorrow.", 1500, False, 0.0),
        ("dev_en_trail_sil_2", "Please send me the final report tonight.", 2000, True, 80.0),
        ("dev_en_trail_sil_3", "The deployment finished without errors.", 1200, True, 0.0),
    ]
    for i, (cid, txt, trail_ms, click, noise) in enumerate(dev_trailing_en):
        add(
            cid, "regression_dev", "en", "en-US", "trailing_hallucination",
            {"type": "trailing", "text": txt, "trail_ms": trail_ms, "stop_click": click},
            txt, txt, defect_tag="trailing_hallucination",
            forbidden_trailing=["yeah", "you", "thank you", "okay", "ok"],
            noise_amp=noise, voice_idx=i,
        )
    add(
        "dev_en_trail_cp_yeah", "regression_dev", "en", "en-US", "trailing_hallucination",
        {"type": "trailing", "text": "We can start the meeting now, yeah.", "trail_ms": 400, "stop_click": False},
        "We can start the meeting now, yeah.", "We can start the meeting now, yeah.",
        defect_tag="trailing_hallucination", counter_probe=True, expected_trailing="yeah", voice_idx=1,
    )
    add(
        "dev_en_pure_silence", "regression_dev", "en", "en-US", "silence",
        {"type": "silence", "duration_ms": 1800, "stop_click": False},
        "", "", defect_tag="silence", expect_empty=True,
    )

    # --- Defect B: Thinking pauses vs real sentence boundaries ---
    dev_pauses = [
        ("dev_de_pause_mid_1", "de", "de-DE", "Ich wollte dir sagen", "dass wir morgen um zehn starten.", 1200),
        ("dev_de_pause_mid_2", "de", "de-DE", "Wir treffen uns heute Nachmittag", "um das Projekt zu besprechen.", 1800),
        ("dev_en_pause_mid_1", "en", "en-US", "I wanted to tell you", "that we are starting tomorrow at ten.", 1200),
        ("dev_en_pause_mid_2", "en", "en-US", "Please review the document", "before we ship the next release.", 1800),
    ]
    for i, (cid, lang, loc, p1, p2, pause_ms) in enumerate(dev_pauses):
        full = f"{p1} {p2}"
        add(
            cid, "regression_dev", lang, loc, "thinking_pause",
            {"type": "pause", "part1": p1, "part2": p2, "pause_ms": pause_ms},
            full, full, defect_tag="thinking_pause", forbid_sentence_break=True, voice_idx=i,
        )
    dev_real_breaks = [
        ("dev_de_break_cp_1", "de", "de-DE", "Der Bericht ist fertig.", "Ich schicke ihn dir gleich.", 1500),
        ("dev_en_break_cp_1", "en", "en-US", "The report is ready.", "I will send it right away.", 1500),
    ]
    for i, (cid, lang, loc, p1, p2, pause_ms) in enumerate(dev_real_breaks):
        full = f"{p1} {p2}"
        add(
            cid, "regression_dev", lang, loc, "thinking_pause",
            {"type": "pause", "part1": p1, "part2": p2, "pause_ms": pause_ms},
            full, full, defect_tag="thinking_pause", counter_probe=True, expect_sentence_break=True, voice_idx=i,
        )

    # --- Defect C: Proper names vs look-alike words (Dict ON and OFF) ---
    dev_names = [
        ("dev_de_name_manuel_dict_on", "de", "de-DE", "Hallo Manuel, wir treffen uns morgen.", ["Manuel"], ["Mandel", "Manuela"], ["Manuel"], False),
        ("dev_de_name_manuel_dict_off", "de", "de-DE", "Hallo Manuel, wir treffen uns morgen.", ["Manuel"], ["Mandel", "Manuela"], [], False),
        ("dev_de_name_mandel_cp", "de", "de-DE", "Ich kaufe eine gebrannte Mandel auf dem Markt.", ["Mandel"], ["Manuel"], ["Manuel"], True),
        ("dev_de_name_manuela_cp", "de", "de-DE", "Bitte frag Manuela wegen dem Termin.", ["Manuela"], [], ["Manuel"], True),
        ("dev_en_name_manuel_dict_on", "en", "en-US", "Please send the notes to Manuel today.", ["Manuel"], ["Mandel", "manual"], ["Manuel"], False),
        ("dev_en_name_mandel_cp", "en", "en-US", "We met Doctor Mandel at the conference.", ["Mandel"], ["Manuel"], ["Manuel"], True),
        ("dev_de_name_tapwing_on", "de", "de-DE", "Ich teste heute Tapwing auf Kubernetes.", ["Tapwing", "Kubernetes"], [], ["Tapwing", "Kubernetes"], False),
        ("dev_en_name_tapwing_on", "en", "en-US", "We deployed Tapwing to Kubernetes yesterday.", ["Tapwing", "Kubernetes"], [], ["Tapwing", "Kubernetes"], False),
    ]
    for i, (cid, lang, loc, txt, nouns, forbid, dterms, cp) in enumerate(dev_names):
        add(
            cid, "regression_dev", lang, loc, "proper_names",
            {"type": "clean", "text": txt}, txt, txt,
            defect_tag="proper_names", counter_probe=cp,
            proper_nouns=nouns, forbidden_nouns=forbid, dictionary_terms=dterms,
            voice_idx=i,
        )

    # =========================================================================
    # 2. HELD_OUT_EVAL — GERMAN (de-DE): >= 60 independent utterances
    # =========================================================================
    # 2a. Clean German utterances (12)
    de_clean = [
        ("ho_de_clean_01", "Guten Morgen, ich bin in zehn Minuten im Büro."),
        ("ho_de_clean_02", "Können wir das Gespräch auf Donnerstag nachmittag verlegen?"),
        ("ho_de_clean_03", "Das neue Update läuft auf meinem Telefon sehr stabil."),
        ("ho_de_clean_04", "Bitte vergiss nicht, die Heizung im Flur herunterzudrehen."),
        ("ho_de_clean_05", "Ich habe das Buch gestern Abend noch zu Ende gelesen."),
        ("ho_de_clean_06", "Wir fahren am Wochenende an den See, wenn das Wetter passt."),
        ("ho_de_clean_07", "Die Lieferung soll laut Sendungsverfolgung morgen eintreffen."),
        ("ho_de_clean_08", "Kannst du mir kurz das Passwort für das Gäste-Netzwerk geben?"),
        ("ho_de_clean_09", "Ich melde mich sobald ich am Bahnhof angekommen bin."),
        ("ho_de_clean_10", "Für das Frühstück brauchen wir frische Brötchen und Kaffee."),
        ("ho_de_clean_11", "Die Präsentation für Montag muss noch etwas gekürzt werden."),
        ("ho_de_clean_12", "Vielen Dank für deine schnelle Hilfe bei dem Problem."),
    ]
    for i, (cid, txt) in enumerate(de_clean):
        add(cid, "held_out_eval", "de", "de-DE", "clean", {"type": "clean", "text": txt}, txt, txt, voice_idx=i)

    # 2b. Trailing hallucination & silence pairs DE (12 cases: 6 trailing/silence + 6 counter-probes)
    de_trail_cases = [
        ("ho_de_trail_01", "Wir sehen uns später am Eingang.", 1000, False, 0.0),
        ("ho_de_trail_02", "Schick mir bitte den aktuellen Entwurf.", 1800, True, 60.0),
        ("ho_de_trail_03", "Der Kaffee ist leider schon wieder kalt.", 2200, True, 90.0),
        ("ho_de_trail_04", "Das Meeting dauerte länger als geplant.", 1500, False, 110.0),
        ("ho_de_sil_01", "", 1500, False, 0.0),
        ("ho_de_sil_02", "", 2200, True, 40.0),
    ]
    for i, (cid, txt, trail_ms, click, noise) in enumerate(de_trail_cases):
        if not txt:
            add(cid, "held_out_eval", "de", "de-DE", "silence",
                {"type": "silence", "duration_ms": trail_ms, "stop_click": click},
                "", "", defect_tag="silence", expect_empty=True, noise_amp=noise)
        else:
            add(cid, "held_out_eval", "de", "de-DE", "trailing_hallucination",
                {"type": "trailing", "text": txt, "trail_ms": trail_ms, "stop_click": click},
                txt, txt, defect_tag="trailing_hallucination",
                forbidden_trailing=["yeah", "ja", "you", "thank you", "okay"],
                noise_amp=noise, voice_idx=i)

    de_trail_cp = [
        ("ho_de_trail_cp_01", "Das klappt dann morgen, yeah.", "yeah", "trailing"),
        ("ho_de_trail_cp_02", "Wir nehmen den früheren Zug, ja.", "ja", "trailing"),
        ("ho_de_trail_cp_03", "Ich komme auf jeden Fall mit, ja.", "ja", "trailing"),
        ("ho_de_trail_cp_04", "Alles klar, wir rufen später an.", "an", "quiet_tail"),
        ("ho_de_trail_cp_05", "Nimm bitte noch die Jacke mit.", "mit", "quiet_tail"),
        ("ho_de_trail_cp_06", "Stell die Kiste dort hinten hin.", "hin", "quiet_tail"),
    ]
    for i, (cid, txt, exp_tail, kind) in enumerate(de_trail_cp):
        spec = (
            {"type": "quiet_tail", "text": txt, "tail_ms": 350, "factor": 0.25}
            if kind == "quiet_tail"
            else {"type": "trailing", "text": txt, "trail_ms": 450, "stop_click": False}
        )
        add(cid, "held_out_eval", "de", "de-DE", "trailing_hallucination",
            spec, txt, txt, defect_tag="trailing_hallucination",
            counter_probe=True, expected_trailing=exp_tail, voice_idx=i)

    # 2c. Thinking pauses vs real sentence breaks DE (12 cases: 6 mid-clause + 6 real breaks)
    de_pause_mid = [
        ("ho_de_pause_01", "Ich glaube", "dass wir heute früher fertig werden.", 800),
        ("ho_de_pause_02", "Schreib mir bitte kurz", "wenn du zu Hause angekommen bist.", 1200),
        ("ho_de_pause_03", "Wir haben beschlossen", "die Reise auf September zu verschieben.", 1600),
        ("ho_de_pause_04", "Ich bin mir sicher", "weil ich es selbst geprüft habe.", 1000),
        ("ho_de_pause_05", "Das wichtigste Ziel ist", "dass alle Daten lokal bleiben.", 2100),
        ("ho_de_pause_06", "Lass uns morgen besprechen", "wie wir die Aufgaben verteilen.", 1400),
    ]
    for i, (cid, p1, p2, ms) in enumerate(de_pause_mid):
        full = f"{p1} {p2}"
        add(cid, "held_out_eval", "de", "de-DE", "thinking_pause",
            {"type": "pause", "part1": p1, "part2": p2, "pause_ms": ms},
            full, full, defect_tag="thinking_pause", forbid_sentence_break=True, voice_idx=i)

    de_pause_real = [
        ("ho_de_break_cp_01", "Die Datei ist gespeichert.", "Du kannst sie jetzt öffnen.", 1400),
        ("ho_de_break_cp_02", "Wir sind fertig für heute.", "Morgen geht es weiter.", 1800),
        ("ho_de_break_cp_03", "Der Zug hat Verspätung.", "Ich nehme die nächste Bahn.", 1500),
        ("ho_de_break_cp_04", "Das Wetter ist herrlich.", "Wir gehen heute spazieren.", 1600),
        ("ho_de_break_cp_05", "Die Zahlung ist eingegangen.", "Vielen Dank für die Bestellung.", 1500),
        ("ho_de_break_cp_06", "Mein Akku ist fast leer.", "Ich stecke das Telefon an.", 1200),
    ]
    for i, (cid, p1, p2, ms) in enumerate(de_pause_real):
        full = f"{p1} {p2}"
        add(cid, "held_out_eval", "de", "de-DE", "thinking_pause",
            {"type": "pause", "part1": p1, "part2": p2, "pause_ms": ms},
            full, full, defect_tag="thinking_pause", counter_probe=True, expect_sentence_break=True, voice_idx=i)

    # 2d. Proper names vs look-alikes DE (12 cases: 6 dict ON + 6 counter-probes / dict OFF)
    de_names_ho = [
        ("ho_de_name_01", "Bitte leite die Mail an Manuel weiter.", ["Manuel"], ["Mandel"], ["Manuel"], False),
        ("ho_de_name_02", "Manuel wohnt in der Nähe von Karlshuld.", ["Manuel", "Karlshuld"], ["Mandel"], ["Manuel", "Karlshuld"], False),
        ("ho_de_name_03", "Herr Blasaditsch ruft um elf Uhr an.", ["Blasaditsch"], [], ["Blasaditsch"], False),
        ("ho_de_name_04", "Schröder trifft sich mit Öztürk in München.", ["Schröder", "Öztürk", "München"], [], ["Schröder", "Öztürk"], False),
        ("ho_de_name_05", "Kowalski hat das Ticket bereits geschlossen.", ["Kowalski"], [], ["Kowalski"], False),
        ("ho_de_name_06", "Wir bauen FastConformer direkt in Tapwing ein.", ["FastConformer", "Tapwing"], [], ["FastConformer", "Tapwing"], False),
        ("ho_de_name_cp_01", "Das Rezept enthält geriebene Mandel und Zucker.", ["Mandel"], ["Manuel"], ["Manuel"], True),
        ("ho_de_name_cp_02", "Die Einstellung muss ich leider manuell ändern.", ["manuell"], ["Manuel"], ["Manuel"], True),
        ("ho_de_name_cp_03", "Emanuel bringt den Schlüssel später vorbei.", ["Emanuel"], [], ["Manuel"], True),
        ("ho_de_name_cp_04", "Manuela arbeitet seit Mai im Labor.", ["Manuela"], [], ["Manuel"], True),
        ("ho_de_name_cp_05", "Hallo Manuel, bis morgen früh.", ["Manuel"], ["Mandel"], [], True),
        ("ho_de_name_cp_06", "Kowalski schreibt eine kurze Antwort.", ["Kowalski"], [], [], True),
    ]
    for i, (cid, txt, nouns, forbid, dterms, cp) in enumerate(de_names_ho):
        add(cid, "held_out_eval", "de", "de-DE", "proper_names",
            {"type": "clean", "text": txt}, txt, txt,
            defect_tag="proper_names", counter_probe=cp,
            proper_nouns=nouns, forbidden_nouns=forbid, dictionary_terms=dterms, voice_idx=i)

    # 2e. Fidelity DE: negations, numbers/units/dates, fillers/self-corr, punctuation, noisy (12)
    de_fidelity = [
        ("ho_de_neg_01", "Das ist nicht die richtige Datei für den Kunden.", ["nicht"], 0.0, "fidelity"),
        ("ho_de_neg_02", "Wir haben heute keine Zeit für ein langes Treffen.", ["keine"], 0.0, "fidelity"),
        ("ho_de_num_01", "Die Rechnung beträgt 1250 Euro und ist am 15. Mai fällig.", ["1250", "15"], 0.0, "fidelity"),
        ("ho_de_num_02", "Der Zug fährt um 7:45 Uhr ab.", ["7", "45"], 0.0, "fidelity"),
        ("ho_de_num_03", "Das Paket wiegt genau 3,5 Kilogramm.", ["3", "5"], 0.0, "fidelity"),
        ("ho_de_num_04", "Wir brauchen Version 2.10.0 für den Test.", ["2", "10", "0"], 0.0, "fidelity"),
        ("ho_de_um_cp", "Wir treffen uns um drei Uhr im Garten.", ["um"], 0.0, "fidelity"),
        ("ho_de_punct_cp", "Das ist ein sehr guter Punkt für die Sitzung.", ["Punkt"], 0.0, "fidelity"),
        ("ho_de_selfcorr", "Wir kommen um vierzehn Uhr, nein warte, um fünfzehn Uhr.", ["15"], 0.0, "fidelity"),
        ("ho_de_noisy_01", "Bitte parke den Wagen vor dem roten Haus.", [], 220.0, "noisy"),
        ("ho_de_noisy_02", "Die Besprechung beginnt pünktlich um neun Uhr.", [], 260.0, "noisy"),
        ("ho_de_long_01", "Guten Tag, ich möchte kurz zusammenfassen, was wir heute besprochen haben. Erstens wird der Zeitplan geprüft, zweitens bleiben alle Einstellungen erhalten und drittens testen wir die neue Fassung morgen früh.", [], 0.0, "long"),
    ]
    for i, (cid, txt, crits, noise, subset) in enumerate(de_fidelity):
        ref_nat = "Wir kommen um 15 Uhr." if cid == "ho_de_selfcorr" else txt
        add(cid, "held_out_eval", "de", "de-DE", subset,
            {"type": "clean", "text": txt}, txt, ref_nat,
            critical_values=crits, noise_amp=noise, voice_idx=i)

    # 2f. German Bavarian / accent subset (6 — separately reported!)
    de_bav = [
        ("ho_de_bav_01", "Servus Manuel, i hob heit nix zum doa.", "Servus Manuel, ich habe heute nichts zu tun."),
        ("ho_de_bav_02", "Des basst scho, mia san glei dahoam.", "Das passt schon, wir sind gleich daheim."),
        ("ho_de_bav_03", "Kimmst du heit auf d Nacht vorbei?", "Kommst du heute Abend vorbei?"),
        ("ho_de_bav_04", "I woas ned, ob des morgen klappt.", "Ich weiß nicht, ob das morgen klappt."),
        ("ho_de_bav_05", "Mei, des is aber a scheens Wetter heit.", "Mein Gott, das ist aber ein schönes Wetter heute."),
        ("ho_de_bav_06", "Mia treffen uns um dreie im Biergarten.", "Wir treffen uns um drei Uhr im Biergarten."),
    ]
    for i, (cid, raw_txt, nat_txt) in enumerate(de_bav):
        add(cid, "held_out_eval", "de_bavarian", "de-DE", "bavarian",
            {"type": "clean", "text": raw_txt}, raw_txt, nat_txt,
            dialect_profile="BAVARIAN", voice_idx=i)

    # =========================================================================
    # 3. HELD_OUT_EVAL — ENGLISH (en-US): >= 60 independent utterances
    # =========================================================================
    en_clean = [
        ("ho_en_clean_01", "Good morning, I will arrive at the office in ten minutes."),
        ("ho_en_clean_02", "Can we move our call to Thursday afternoon?"),
        ("ho_en_clean_03", "The new update runs very smoothly on my phone."),
        ("ho_en_clean_04", "Please remember to lock the back door before leaving."),
        ("ho_en_clean_05", "I finished reading that book late last night."),
        ("ho_en_clean_06", "We are driving to the lake this weekend if the weather holds."),
        ("ho_en_clean_07", "According to tracking, the package should arrive tomorrow."),
        ("ho_en_clean_08", "Could you share the password for the guest network?"),
        ("ho_en_clean_09", "I will message you as soon as I reach the station."),
        ("ho_en_clean_10", "We need fresh bread and coffee for breakfast tomorrow."),
        ("ho_en_clean_11", "The presentation for Monday still needs to be shortened."),
        ("ho_en_clean_12", "Thank you so much for your quick help with this issue."),
    ]
    for i, (cid, txt) in enumerate(en_clean):
        add(cid, "held_out_eval", "en", "en-US", "clean", {"type": "clean", "text": txt}, txt, txt, voice_idx=i)

    # 3b. Trailing hallucination & silence pairs EN (12 cases)
    en_trail_cases = [
        ("ho_en_trail_01", "See you later near the main entrance.", 1000, False, 0.0),
        ("ho_en_trail_02", "Please send me the updated draft tonight.", 1800, True, 60.0),
        ("ho_en_trail_03", "The coffee has already gone cold again.", 2200, True, 90.0),
        ("ho_en_trail_04", "The meeting lasted much longer than expected.", 1500, False, 110.0),
        ("ho_en_sil_01", "", 1500, False, 0.0),
        ("ho_en_sil_02", "", 2200, True, 40.0),
    ]
    for i, (cid, txt, trail_ms, click, noise) in enumerate(en_trail_cases):
        if not txt:
            add(cid, "held_out_eval", "en", "en-US", "silence",
                {"type": "silence", "duration_ms": trail_ms, "stop_click": click},
                "", "", defect_tag="silence", expect_empty=True, noise_amp=noise)
        else:
            add(cid, "held_out_eval", "en", "en-US", "trailing_hallucination",
                {"type": "trailing", "text": txt, "trail_ms": trail_ms, "stop_click": click},
                txt, txt, defect_tag="trailing_hallucination",
                forbidden_trailing=["yeah", "you", "thank you", "okay", "um"],
                noise_amp=noise, voice_idx=i)

    en_trail_cp = [
        ("ho_en_trail_cp_01", "That works for tomorrow, yeah.", "yeah", "trailing"),
        ("ho_en_trail_cp_02", "We should leave a bit earlier, yeah.", "yeah", "trailing"),
        ("ho_en_trail_cp_03", "I will bring the adapter too, yeah.", "yeah", "trailing"),
        ("ho_en_trail_cp_04", "Everything looks good so far.", "far", "quiet_tail"),
        ("ho_en_trail_cp_05", "Please leave the key on the desk.", "desk", "quiet_tail"),
        ("ho_en_trail_cp_06", "Remember to save the file before you quit.", "quit", "quiet_tail"),
    ]
    for i, (cid, txt, exp_tail, kind) in enumerate(en_trail_cp):
        spec = (
            {"type": "quiet_tail", "text": txt, "tail_ms": 350, "factor": 0.25}
            if kind == "quiet_tail"
            else {"type": "trailing", "text": txt, "trail_ms": 450, "stop_click": False}
        )
        add(cid, "held_out_eval", "en", "en-US", "trailing_hallucination",
            spec, txt, txt, defect_tag="trailing_hallucination",
            counter_probe=True, expected_trailing=exp_tail, voice_idx=i)

    # 3c. Thinking pauses vs real sentence breaks EN (12 cases)
    en_pause_mid = [
        ("ho_en_pause_01", "I believe", "that we will finish earlier today.", 800),
        ("ho_en_pause_02", "Send me a quick message", "when you get home tonight.", 1200),
        ("ho_en_pause_03", "We decided", "to postpone the trip until September.", 1600),
        ("ho_en_pause_04", "I am quite sure", "because I checked it myself.", 1000),
        ("ho_en_pause_05", "The main goal is", "to keep all user data on the device.", 2100),
        ("ho_en_pause_06", "Let us discuss tomorrow", "how we should split the tasks.", 1400),
    ]
    for i, (cid, p1, p2, ms) in enumerate(en_pause_mid):
        full = f"{p1} {p2}"
        add(cid, "held_out_eval", "en", "en-US", "thinking_pause",
            {"type": "pause", "part1": p1, "part2": p2, "pause_ms": ms},
            full, full, defect_tag="thinking_pause", forbid_sentence_break=True, voice_idx=i)

    en_pause_real = [
        ("ho_en_break_cp_01", "The file is saved.", "You can open it now.", 1400),
        ("ho_en_break_cp_02", "We are done for today.", "We will continue tomorrow.", 1800),
        ("ho_en_break_cp_03", "The train is delayed.", "I will take the next bus.", 1500),
        ("ho_en_break_cp_04", "The weather is lovely.", "Let us go for a walk.", 1600),
        ("ho_en_break_cp_05", "Your payment went through.", "Thank you for the order.", 1500),
        ("ho_en_break_cp_06", "My battery is almost empty.", "I will plug the phone in.", 1200),
    ]
    for i, (cid, p1, p2, ms) in enumerate(en_pause_real):
        full = f"{p1} {p2}"
        add(cid, "held_out_eval", "en", "en-US", "thinking_pause",
            {"type": "pause", "part1": p1, "part2": p2, "pause_ms": ms},
            full, full, defect_tag="thinking_pause", counter_probe=True, expect_sentence_break=True, voice_idx=i)

    # 3d. Proper names vs look-alikes EN (12 cases)
    en_names_ho = [
        ("ho_en_name_01", "Please forward the email to Manuel.", ["Manuel"], ["Mandel", "manual"], ["Manuel"], False),
        ("ho_en_name_02", "Manuel is working with Sarah Mitchell.", ["Manuel", "Sarah", "Mitchell"], ["Mandel"], ["Manuel", "Sarah", "Mitchell"], False),
        ("ho_en_name_03", "Mr Kowalski will join the call at noon.", ["Kowalski"], [], ["Kowalski"], False),
        ("ho_en_name_04", "We tested FastConformer on Android devices.", ["FastConformer"], [], ["FastConformer"], False),
        ("ho_en_name_05", "Tapwing runs Kubernetes jobs for testing.", ["Tapwing", "Kubernetes"], [], ["Tapwing", "Kubernetes"], False),
        ("ho_en_name_06", "Please invite Blasaditsch to the review.", ["Blasaditsch"], [], ["Blasaditsch"], False),
        ("ho_en_name_cp_01", "Please read the user manual carefully.", ["manual"], ["Manuel"], ["Manuel"], True),
        ("ho_en_name_cp_02", "She baked a sweet almond cake.", ["almond"], [], ["Manuel"], True),
        ("ho_en_name_cp_03", "Emanuel sent the calendar invite.", ["Emanuel"], [], ["Manuel"], True),
        ("ho_en_name_cp_04", "Doctor Mandel signed the form.", ["Mandel"], ["Manuel"], ["Manuel"], True),
        ("ho_en_name_cp_05", "Hello Manuel, see you tomorrow.", ["Manuel"], ["Mandel"], [], True),
        ("ho_en_name_cp_06", "Sarah Mitchell reviewed the notes.", ["Sarah", "Mitchell"], [], [], True),
    ]
    for i, (cid, txt, nouns, forbid, dterms, cp) in enumerate(en_names_ho):
        add(cid, "held_out_eval", "en", "en-US", "proper_names",
            {"type": "clean", "text": txt}, txt, txt,
            defect_tag="proper_names", counter_probe=cp,
            proper_nouns=nouns, forbidden_nouns=forbid, dictionary_terms=dterms, voice_idx=i)

    # 3e. Fidelity EN (12)
    en_fidelity = [
        ("ho_en_neg_01", "This is not the correct file for the customer.", ["not"], 0.0, "fidelity"),
        ("ho_en_neg_02", "We do not have time for a long meeting today.", ["not"], 0.0, "fidelity"),
        ("ho_en_num_01", "The invoice is 1250 dollars and due on May 15.", ["1250", "15"], 0.0, "fidelity"),
        ("ho_en_num_02", "The train leaves at 7:45 in the morning.", ["7", "45"], 0.0, "fidelity"),
        ("ho_en_num_03", "The parcel weighs exactly 3.5 kilograms.", ["3", "5"], 0.0, "fidelity"),
        ("ho_en_num_04", "Please verify release version 2.10.0 first.", ["2", "10", "0"], 0.0, "fidelity"),
        ("ho_en_punct_cp", "We stayed there for a long period of time.", ["period"], 0.0, "fidelity"),
        ("ho_en_selfcorr", "The meeting is at 2 pm, no wait, at 3 pm.", ["3"], 0.0, "fidelity"),
        ("ho_en_filler_cp", "We have a real meeting about the budget.", ["real"], 0.0, "fidelity"),
        ("ho_en_noisy_01", "Please park the car near the red house.", [], 220.0, "noisy"),
        ("ho_en_noisy_02", "The workshop begins promptly at nine o'clock.", [], 260.0, "noisy"),
        ("ho_en_long_01", "Hello everyone, I want to briefly summarize what we agreed upon today. First we will check the schedule, second all privacy settings remain unchanged, and third we will test the updated build tomorrow morning.", [], 0.0, "long"),
    ]
    for i, (cid, txt, crits, noise, subset) in enumerate(en_fidelity):
        ref_nat = "The meeting is at 3 pm." if cid == "ho_en_selfcorr" else txt
        add(cid, "held_out_eval", "en", "en-US", subset,
            {"type": "clean", "text": txt}, txt, ref_nat,
            critical_values=crits, noise_amp=noise, voice_idx=i)

    # =========================================================================
    # 4. HELD_OUT_EVAL — BILINGUAL DE <-> EN CODE-SWITCHING (20 cases, both dirs)
    # =========================================================================
    mixed_de_to_en = [
        ("ho_mix_de_en_01", "Wir starten das Deployment für den Release Branch heute."),
        ("ho_mix_de_en_02", "Bitte prüfe den Pull Request vor dem Standup Meeting."),
        ("ho_mix_de_en_03", "Das Feature Flag bleibt erst einmal auf false."),
        ("ho_mix_de_en_04", "Wir treffen uns um drei Uhr für ein kurzes Sync."),
        ("ho_mix_de_en_05", "Schick mir bitte den Link zum Staging Environment."),
        ("ho_mix_de_en_06", "Die Pipeline läuft heute mit sehr niedriger Latency."),
        ("ho_mix_de_en_07", "Ich mache noch schnell einen Fix für das Onboarding."),
        ("ho_mix_de_en_08", "Können wir das Ticket in den nächsten Sprint schieben?"),
        ("ho_mix_de_en_09", "Das Feedback vom User Testing war wirklich hilfreich."),
        ("ho_mix_de_en_10", "Bitte checke um zehn Uhr das Dashboard für Fehler."),
    ]
    for i, (cid, txt) in enumerate(mixed_de_to_en):
        crits = ["um"] if " um " in f" {txt} " else []
        add(cid, "held_out_eval", "de_en_mixed", "de-DE", "code_switching",
            {"type": "clean", "text": txt}, txt, txt,
            multilingual=True, critical_values=crits, direction="de_to_en", voice_idx=i)

    mixed_en_to_de = [
        ("ho_mix_en_de_01", "Let us meet tomorrow at the Hauptbahnhof."),
        ("ho_mix_en_de_02", "Please ask Manuel about the Terminplan."),
        ("ho_mix_en_de_03", "The new build is ready for the Abnahme."),
        ("ho_mix_en_de_04", "We need to update the Datenschutz notice tonight."),
        ("ho_mix_en_de_05", "I am driving through München on Friday morning."),
        ("ho_mix_en_de_06", "Can you translate the Rechnung before noon?"),
        ("ho_mix_en_de_07", "We will finalize the Angebot after lunch."),
        ("ho_mix_en_de_08", "The team enjoyed the Feierabend walk yesterday."),
        ("ho_mix_en_de_09", "Please save the file in the Dokumente folder."),
        ("ho_mix_en_de_10", "Our meeting starts um drei Uhr im Büro."),
    ]
    for i, (cid, txt) in enumerate(mixed_en_to_de):
        crits = ["um"] if " um " in f" {txt} " else []
        add(cid, "held_out_eval", "de_en_mixed", "en-US", "code_switching",
            {"type": "clean", "text": txt}, txt, txt,
            multilingual=True, critical_values=crits, direction="en_to_de", voice_idx=i)

    return cases


def render_synthetic_wav(case: dict[str, Any], out_wav: Path, tmp_dir: Path) -> None:
    spec = case["tts_spec"]
    lang = case["language"]
    voices = EN_VOICES if lang == "en" or case["locale"].startswith("en") else DE_VOICES
    voice, speed = voices[case["voice_idx"] % len(voices)]
    stype = spec["type"]

    if stype == "silence":
        n = int(SAMPLE_RATE * spec["duration_ms"] / 1000)
        samples = [0] * n
        if case["noise_amp"] > 0:
            samples = mix_noise(samples, case["noise_amp"], seed=hash(case["id"]) & 0xFFFF)
        if spec.get("stop_click"):
            click = make_stop_click(seed=(hash(case["id"]) + 7) & 0xFFFF)
            pos = max(0, len(samples) - len(click) - int(SAMPLE_RATE * 0.08))
            for i, c in enumerate(click):
                samples[pos + i] = max(-32768, min(32767, samples[pos + i] + c))
        write_wav_pcm(out_wav, samples)
        return

    if stype == "clean":
        samples = synth_raw_tts(spec["text"], voice, speed, out_wav, tmp_dir)
    elif stype == "trailing":
        core = trim_edges(synth_raw_tts(spec["text"], voice, speed, out_wav, tmp_dir))
        trail_n = int(SAMPLE_RATE * spec["trail_ms"] / 1000)
        samples = [0] * int(SAMPLE_RATE * 0.12) + core + [0] * trail_n
        if spec.get("stop_click"):
            click = make_stop_click(seed=(hash(case["id"]) + 3) & 0xFFFF)
            pos = max(0, len(samples) - len(click) - int(SAMPLE_RATE * 0.06))
            for i, c in enumerate(click):
                if pos + i < len(samples):
                    samples[pos + i] = max(-32768, min(32767, samples[pos + i] + c))
    elif stype == "quiet_tail":
        core = trim_edges(synth_raw_tts(spec["text"], voice, speed, out_wav, tmp_dir))
        core = attenuate_tail(core, tail_ms=spec["tail_ms"], factor=spec["factor"])
        samples = [0] * int(SAMPLE_RATE * 0.12) + core + [0] * int(SAMPLE_RATE * 0.25)
    elif stype == "pause":
        p1 = trim_edges(synth_raw_tts(spec["part1"], voice, speed, out_wav, tmp_dir))
        p2 = trim_edges(synth_raw_tts(spec["part2"], voice, speed, out_wav, tmp_dir))
        gap = [0] * int(SAMPLE_RATE * spec["pause_ms"] / 1000)
        samples = [0] * int(SAMPLE_RATE * 0.12) + p1 + gap + p2 + [0] * int(SAMPLE_RATE * 0.25)
    else:
        raise ValueError(f"Unknown tts_spec type: {stype}")

    if case["noise_amp"] > 0:
        samples = mix_noise(samples, case["noise_amp"], seed=hash(case["id"]) & 0xFFFF)
    write_wav_pcm(out_wav, samples)


def fetch_fleurs_subset(lang_code: str, locale: str, out_dir: Path, limit: int) -> list[dict[str, Any]]:
    """
    Downloads a bounded leading byte range of google/fleurs `test.tar.gz` (CC-BY-4.0) via curl
    until `limit` distinct human speech WAVs are extracted, converts each to 16 kHz mono s16le via
    ffmpeg, and matches references from `test.tsv`.
    """
    if limit <= 0:
        return []
    tsv_url = f"{FLEURS_BASE}/{lang_code}/test.tsv"
    tar_url = f"{FLEURS_BASE}/{lang_code}/audio/test.tar.gz"
    tsv_text = subprocess.check_output(
        ["curl", "-fsSL", "--max-time", "30", tsv_url], text=True
    )

    meta_by_file: dict[str, tuple[str, str, str]] = {}
    for line in tsv_text.splitlines():
        parts = line.split("\t")
        if len(parts) >= 7:
            utt_id, fname, raw_text, norm_text, _, _, gender = parts[:7]
            meta_by_file[fname] = (utt_id, raw_text.strip(), gender.strip())

    dest = out_dir / f"fleurs_{lang_code}"
    dest.mkdir(parents=True, exist_ok=True)
    tmp_tgz = out_dir / f"_partial_{lang_code}.tar.gz"
    tmp_raw = out_dir / f"_raw_{lang_code}.wav"
    results: list[dict[str, Any]] = []
    seen_ids: set[str] = set()
    short_lang = "de" if lang_code.startswith("de") else "en"

    try:
        # Bounded range avoids stalling on throttled CDN while yielding ~10-12 complete clips.
        subprocess.run(
            ["curl", "-fsSL", "--max-time", "60", "-r", "0-7500000", "-o", str(tmp_tgz), tar_url],
            check=True,
        )
        try:
            with tarfile.open(tmp_tgz, "r|gz") as tf:
                for member in tf:
                    if len(results) >= limit:
                        break
                    if not member.isfile() or not member.name.endswith(".wav"):
                        continue
                    fname = Path(member.name).name
                    meta = meta_by_file.get(fname)
                    if not meta:
                        continue
                    utt_id, raw_text, gender = meta
                    if utt_id in seen_ids:
                        continue
                    fh = tf.extractfile(member)
                    if fh is None:
                        continue
                    data = fh.read()
                    if len(data) < 4096:
                        continue
                    tmp_raw.write_bytes(data)
                    out_wav = dest / fname
                    try:
                        run_cmd([
                            "ffmpeg", "-y", "-i", str(tmp_raw),
                            "-ar", str(SAMPLE_RATE), "-ac", "1", "-sample_fmt", "s16",
                            str(out_wav),
                        ])
                        with wave.open(str(out_wav), "rb") as wf:
                            if wf.getframerate() != SAMPLE_RATE or wf.getnchannels() != 1 or wf.getsampwidth() != 2 or wf.getnframes() < 4000:
                                out_wav.unlink(missing_ok=True)
                                continue
                    except (subprocess.CalledProcessError, wave.Error):
                        out_wav.unlink(missing_ok=True)
                        continue

                    seen_ids.add(utt_id)
                    idx = len(results) + 1
                    results.append({
                        "id": f"ho_{short_lang}_fleurs_{idx:02d}",
                        "split": "held_out_eval",
                        "language": short_lang,
                        "locale": locale,
                        "subset": "human_fleurs",
                        "defect_tag": "human_speech",
                        "counter_probe": False,
                        "audio_source": "human_fleurs_cc_by_4_0",
                        "source_url": tar_url,
                        "source_license": FLEURS_LICENSE,
                        "source_utt_id": utt_id,
                        "speaker_gender": gender,
                        "wav_relpath": str(out_wav.relative_to(out_dir)),
                        "sha256": sha256_file(out_wav),
                        "reference_verbatim": raw_text,
                        "reference_natural": raw_text,
                        "proper_nouns": [],
                        "forbidden_nouns": [],
                        "critical_values": [],
                        "forbidden_trailing": [],
                        "expected_trailing": None,
                        "dictionary_terms": [],
                        "multilingual": False,
                        "dialect_profile": "STANDARD",
                        "expect_empty": False,
                        "expect_sentence_break": None,
                        "forbid_sentence_break": False,
                        "direction": None,
                    })
        except (EOFError, tarfile.ReadError):
            pass
    finally:
        tmp_tgz.unlink(missing_ok=True)
        tmp_raw.unlink(missing_ok=True)
    return results


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST)
    parser.add_argument("--audio-dir", type=Path, default=DEFAULT_AUDIO_DIR)
    parser.add_argument("--fleurs-limit", type=int, default=12, help="Licensed human utterances per language (DE & EN)")
    parser.add_argument("--skip-fleurs", action="store_true")
    args = parser.parse_args()

    for tool in ("espeak-ng", "ffmpeg"):
        if shutil.which(tool) is None:
            print(f"Missing required tool: {tool}", file=sys.stderr)
            return 2

    args.audio_dir.mkdir(parents=True, exist_ok=True)
    tmp_dir = args.audio_dir / "_tmp_tts"
    tmp_dir.mkdir(parents=True, exist_ok=True)

    raw_cases = build_case_definitions()
    manifest_cases: list[dict[str, Any]] = []

    for case in raw_cases:
        out_wav = args.audio_dir / case["split"] / f"{case['id']}.wav"
        render_synthetic_wav(case, out_wav, tmp_dir)
        entry = {
            k: v for k, v in case.items()
            if k not in ("tts_spec", "voice_idx", "noise_amp")
        }
        entry["wav_relpath"] = str(out_wav.relative_to(args.audio_dir))
        entry["sha256"] = sha256_file(out_wav)
        entry["duration_ms"] = round((out_wav.stat().st_size - 44) / 32.0, 1)
        manifest_cases.append(entry)

    fleurs_status: dict[str, Any] = {}
    if not args.skip_fleurs and args.fleurs_limit > 0:
        for lang_code, locale in (("de_de", "de-DE"), ("en_us", "en-US")):
            try:
                human = fetch_fleurs_subset(lang_code, locale, args.audio_dir, args.fleurs_limit)
                for h in human:
                    wav_p = args.audio_dir / h["wav_relpath"]
                    h["duration_ms"] = round((wav_p.stat().st_size - 44) / 32.0, 1)
                manifest_cases.extend(human)
                fleurs_status[lang_code] = {"status": "ok", "count": len(human), "license": FLEURS_LICENSE}
            except Exception as exc:
                fleurs_status[lang_code] = {"status": "error", "error": str(exc)}
                print(f"Warning: FLEURS {lang_code} fetch failed: {exc}", file=sys.stderr)
    else:
        fleurs_status["note"] = "skipped"

    shutil.rmtree(tmp_dir, ignore_errors=True)

    counts: dict[str, dict[str, int]] = {}
    for c in manifest_cases:
        sp = c["split"]
        lg = c["language"]
        counts.setdefault(sp, {})
        counts[sp][lg] = counts[sp].get(lg, 0) + 1

    payload = {
        "schema_version": 1,
        "corpus_id": "issue202_frozen_v1",
        "frozen_before_tuning": True,
        "baseline_sha": "d73fce0",
        "audio_format": "16kHz_mono_s16le_pcm_wav",
        "fleurs_status": fleurs_status,
        "counts": counts,
        "cases": manifest_cases,
    }
    args.manifest.parent.mkdir(parents=True, exist_ok=True)
    args.manifest.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Generated {len(manifest_cases)} fixtures -> {args.audio_dir}")
    print(f"Manifest -> {args.manifest}")
    print("Counts:", json.dumps(counts))
    print("FLEURS:", json.dumps(fleurs_status))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
