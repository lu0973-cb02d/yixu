#!/usr/bin/env bash
# Runs Yixu.app in an iPhone simulator and takes pictures (needs a Mac): shots.sh <Yixu.app> <out dir>
set -euo pipefail
app=$1 out=$2; mkdir -p "$out"
id=com.kc.board.oss
device=$(xcrun simctl list devices available -j | python3 -c '
import json,sys
d=json.load(sys.stdin)["devices"]
found=[x["udid"] for r in sorted(d) if "iOS-26-0" in r or "iOS-26" in r for x in d[r] if x["name"].startswith("iPhone 17") or x["name"].startswith("iPhone 16")]
print(found[0])')
xcrun simctl boot "$device" || true
xcrun simctl bootstatus "$device" -b | tail -1
xcrun simctl install "$device" "$app"
shot() { sleep "$2"; xcrun simctl io "$device" screenshot "$out/$1.png"; }
xcrun simctl launch --console-pty "$device" $id > "$out/console.txt" 2>&1 &
shot home 12
xcrun simctl spawn "$device" launchctl list | grep -q "$id" && echo "still running" || { echo "the app is not running"; tail -40 "$out/console.txt"; find ~/Library/Logs/DiagnosticReports -name 'Yixu*' -newer "$app" -exec head -c 6000 {} \; ; exit 1; }
