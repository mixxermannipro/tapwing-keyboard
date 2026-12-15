#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Reproducible benchmark for Tapwing via ADB. Memory (PSS/RSS) and energy are
# reported separately: PSS is RAM usage, NOT battery drain. Energy evidence is
# the batterystats CPU time / mAh counters; a 15 s window is far too short for
# meaningful mAh deltas, so treat CPU time as the short-window energy proxy and
# use multi-day batterystats (docs/battery.md §6) for real mAh comparisons.
set -euo pipefail

ADB="${ADB:-adb}"
if ! command -v "$ADB" >/dev/null 2>&1; then
    ADB="/home/manuelblasaditsch/Android/sdk/platform-tools/adb"
fi

DEVICE="${1:-}"
PKG="${2:-com.tapwing.keyboard.debug}"

if [ -n "$DEVICE" ]; then
    ADB_CMD=("$ADB" -s "$DEVICE")
else
    ADB_CMD=("$ADB")
fi

echo "=== Tapwing Battery & Resource Benchmark ==="
echo "Package: $PKG"
echo "Device:  $("${ADB_CMD[@]}" shell getprop ro.product.manufacturer | tr -d '\r') $("${ADB_CMD[@]}" shell getprop ro.product.model | tr -d '\r') (Android $("${ADB_CMD[@]}" shell getprop ro.build.version.release | tr -d '\r'))"

APP_ID="$("${ADB_CMD[@]}" shell dumpsys package "$PKG" | grep -m1 "appId=" | sed -E 's/.*appId=([0-9]+).*/\1/' || true)"
echo "appId:   ${APP_ID:-unknown}"

# Clean slate
"${ADB_CMD[@]}" shell am force-stop "$PKG" || true
"${ADB_CMD[@]}" shell dumpsys batterystats --reset >/dev/null
sleep 1

# Phase A: Active UI + scrolling (also captures cold-start time)
START_OUT="$("${ADB_CMD[@]}" shell am start -W -n "$PKG/com.tapwing.keyboard.settings.SettingsActivity" || true)"
echo "--- Cold Start (SettingsActivity, am start -W) ---"
printf '%s\n' "$START_OUT" | grep -E "TotalTime|WaitTime|ThisTime" || true
sleep 2
"${ADB_CMD[@]}" shell dumpsys gfxinfo "$PKG" reset >/dev/null || true

for _ in 1 2 3; do
    "${ADB_CMD[@]}" shell input swipe 540 1650 540 650 250
    sleep 1
    "${ADB_CMD[@]}" shell input swipe 540 650 540 1650 250
    sleep 1
done

echo ""
echo "--- Active UI GFXInfo ---"
"${ADB_CMD[@]}" shell dumpsys gfxinfo "$PKG" | grep -E "Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile|Number Slow" || true

echo ""
echo "--- Active MEMINFO ---"
"${ADB_CMD[@]}" shell dumpsys meminfo "$PKG" | grep -E "TOTAL PSS|Native Heap:|Java Heap:|Graphics:" | head -n 6 || true

# Phase B: Return to background/idle for 15s and measure idle retention + CPU
"${ADB_CMD[@]}" shell input keyevent 3
sleep 15

echo ""
echo "--- Idle (15s background) MEMINFO ---"
"${ADB_CMD[@]}" shell dumpsys meminfo "$PKG" | grep -E "TOTAL PSS|Native Heap:|Java Heap:|Graphics:" | head -n 6 || true

echo ""
echo "--- BatteryStats (Active + 15s Idle) ---"
"${ADB_CMD[@]}" shell dumpsys batterystats "$PKG" | grep -E "Proc $PKG|CPU:|Total cpu time" | head -n 10 || true

# Phase C: screen off -> Tapwing must unload native speech/LLM engines
# immediately on ACTION_SCREEN_OFF. Compare PSS/Native Heap against Phase B.
"${ADB_CMD[@]}" shell input keyevent 26 || true
sleep 5

echo ""
echo "--- Screen-Off (5s, model-unload check) MEMINFO ---"
"${ADB_CMD[@]}" shell dumpsys meminfo "$PKG" | grep -E "TOTAL PSS|Native Heap:|Java Heap:|Graphics:" | head -n 6 || true
"${ADB_CMD[@]}" shell input keyevent 26 || true

"${ADB_CMD[@]}" shell am force-stop "$PKG" || true
echo "=== Benchmark complete ==="
