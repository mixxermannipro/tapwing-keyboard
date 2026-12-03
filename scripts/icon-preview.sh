#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Renders Tapwing adaptive launcher icon previews and the 512x512 Play Store icon
# directly from app/src/main/res/drawable/ic_launcher_*.xml.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OUT_DIR="docs/icon-previews"
mkdir -p "$OUT_DIR" "docs/screenshots"

python3 - <<'PY'
import os
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from PIL import Image, ImageDraw

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

def argb_to_css(hex_color: str) -> str:
    h = hex_color.strip().lstrip("#")
    if len(h) == 8:
        a = int(h[0:2], 16) / 255.0
        r, g, b = h[2:4], h[4:6], h[6:8]
        if a >= 0.999:
            return f"#{r}{g}{b}"
        return f"rgba({int(r,16)},{int(g,16)},{int(b,16)},{a:.3f})"
    return f"#{h}"

def parse_vector_paths(xml_path: str):
    tree = ET.parse(xml_path)
    root = tree.getroot()
    vw = root.attrib.get(f"{ANDROID_NS}viewportWidth", "108")
    vh = root.attrib.get(f"{ANDROID_NS}viewportHeight", "108")
    paths = []
    for elem in root.iter("path"):
        d = elem.attrib.get(f"{ANDROID_NS}pathData")
        fill = elem.attrib.get(f"{ANDROID_NS}fillColor")
        fill_type = elem.attrib.get(f"{ANDROID_NS}fillType", "nonzero")
        if fill_type == "evenOdd":
            fill_rule = "evenodd"
        else:
            fill_rule = "nonzero"
        if d and fill:
            paths.append((d, argb_to_css(fill), fill_rule))
    return vw, vh, paths

def render_svg(svg_content: str, size: int) -> Image.Image:
    with tempfile.TemporaryDirectory() as tmp:
        svg_path = os.path.join(tmp, "icon.svg")
        png_path = os.path.join(tmp, "icon.png")
        with open(svg_path, "w", encoding="utf-8") as fh:
            fh.write(svg_content)
        subprocess.run(
            ["magick", "-background", "none", "-density", "384", svg_path, "-resize", f"{size}x{size}", png_path],
            check=True,
        )
        return Image.open(png_path).convert("RGBA")

def build_svg(vw: str, vh: str, path_items, tint_override: str | None = None) -> str:
    lines = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw} {vh}" width="512" height="512">'
    ]
    for d, fill, fill_rule in path_items:
        color = tint_override if tint_override else fill
        lines.append(f'  <path d="{d}" fill="{color}" fill-rule="{fill_rule}" />')
    lines.append("</svg>")
    return "\n".join(lines)

def apply_squircle_mask(img: Image.Image, radius_ratio: float = 0.24) -> Image.Image:
    w, h = img.size
    mask = Image.new("L", (w, h), 0)
    draw = ImageDraw.Draw(mask)
    r = int(min(w, h) * radius_ratio)
    draw.rounded_rectangle((0, 0, w - 1, h - 1), radius=r, fill=255)
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out

def apply_circle_mask(img: Image.Image) -> Image.Image:
    w, h = img.size
    mask = Image.new("L", (w, h), 0)
    draw = ImageDraw.Draw(mask)
    draw.ellipse((0, 0, w - 1, h - 1), fill=255)
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out

def crop_adaptive_72dp(full_108: Image.Image, out_size: int = 512) -> Image.Image:
    # Android adaptive icon masks show the central 72dp out of 108dp (18..90 -> 1/6 margin)
    w, h = full_108.size
    m = w // 6
    cropped = full_108.crop((m, m, w - m, h - m))
    return cropped.resize((out_size, out_size), Image.Resampling.LANCZOS)

vw, vh, bg_paths = parse_vector_paths("app/src/main/res/drawable/ic_launcher_background.xml")
_, _, fg_paths = parse_vector_paths("app/src/main/res/drawable/ic_launcher_foreground.xml")
_, _, mono_paths = parse_vector_paths("app/src/main/res/drawable/ic_launcher_monochrome.xml")

# 1. Full 108dp composite (color)
full_color_svg = build_svg(vw, vh, bg_paths + fg_paths)
full_color = render_svg(full_color_svg, 768)

# Play Store 512x512 (72dp viewport scaled to 512x512 full bleed, matching Google Play icon spec)
play_store_512 = crop_adaptive_72dp(full_color, 512)
play_store_512.save("docs/screenshots/tapwing-icon.png")

# Dark squircle & dark round launcher previews
squircle_512 = apply_squircle_mask(play_store_512, 0.24)
squircle_512.save("docs/icon-previews/dark-squircle.png")

round_512 = apply_circle_mask(play_store_512)
round_512.save("docs/icon-previews/dark-round.png")

# 2. Themed Dark & Themed Light previews (Android 13+ monochrome tinting)
themed_dark_svg = build_svg(
    vw, vh,
    [("M0,0h108v108h-108z", "#1E1B24", "nonzero")] + [(d, "#D0BCFF", fr) for d, _, fr in mono_paths]
)
themed_dark_full = render_svg(themed_dark_svg, 768)
apply_circle_mask(crop_adaptive_72dp(themed_dark_full, 512)).save("docs/icon-previews/themed-dark.png")

themed_light_svg = build_svg(
    vw, vh,
    [("M0,0h108v108h-108z", "#EADDFF", "nonzero")] + [(d, "#21005D", fr) for d, _, fr in mono_paths]
)
themed_light_full = render_svg(themed_light_svg, 768)
apply_circle_mask(crop_adaptive_72dp(themed_light_full, 512)).save("docs/icon-previews/themed-light.png")

# 3. 108dp Safe-zone overlay (shows 108dp canvas, 72dp mask circle, 66dp safe-zone circle)
safe_img = full_color.resize((540, 540), Image.Resampling.LANCZOS)
overlay = Image.new("RGBA", (540, 540), (0, 0, 0, 0))
draw = ImageDraw.Draw(overlay)
# 108dp -> 5px per dp
# 72dp mask: r=36dp -> 180px, bounds [90, 450]
draw.ellipse((90, 90, 450, 450), outline=(255, 255, 255, 160), width=2)
# 66dp safe zone: r=33dp -> 165px, bounds [105, 435]
draw.ellipse((105, 105, 435, 435), outline=(76, 175, 80, 230), width=3)
safe_combined = Image.alpha_composite(safe_img, overlay)
safe_combined.save("docs/icon-previews/safe-zone-108dp.png")

print("Generated icon previews successfully.")
PY