#!/usr/bin/env bash
# Installs Yixu.app in an iPhone simulator, taps through every game and takes pictures (needs a Mac): shots.sh <Yixu.app> <out dir>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
app=$1; mkdir -p "$2"; out=$(cd "$2" && pwd)
id=com.kc.board.oss
device=$(xcrun simctl list devices available -j | python3 -c '
import json,sys
d=json.load(sys.stdin)["devices"]
print([x["udid"] for r in sorted(d) if "iOS-26" in r for x in d[r] if x["name"].startswith(("iPhone 17","iPhone 16"))][0])')
xcrun simctl boot "$device" || true
xcrun simctl bootstatus "$device" -b | tail -1
xcrun simctl install "$device" "$app"
xcrun simctl launch --console-pty "$device" $id > "$out/console.txt" 2>&1 &
sleep 12
xcrun simctl io "$device" screenshot "$out/first.png"
crashes() { find ~/Library/Logs/DiagnosticReports -name 'Yixu*' -newer "$app/Info.plist" -exec cp {} "$out/" \; ; }
if ! xcrun simctl spawn "$device" launchctl list | grep -q "$id"; then
  echo "the app did not stay open"; tail -60 "$out/console.txt"; crashes; exit 1
fi
command -v xcodegen > /dev/null || brew install --quiet xcodegen
(cd "$here/uitest" && xcodegen --quiet)
status=0
TEST_RUNNER_SHOTS="$out" xcodebuild test -project "$here/uitest/YixuUITest.xcodeproj" -scheme YixuUITest \
  -destination "id=$device" -derivedDataPath "$here/build/uitest" > "$out/uitest.txt" 2>&1 || status=$?
grep -E "Test Case .*(passed|failed)|error:|Executed|BUILD FAILED" "$out/uitest.txt" | sort -u || true
crashes
exit $status
