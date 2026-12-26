#!/usr/bin/env bash
# Installs Yixu.app in an iPhone simulator, taps through every game and takes pictures (needs a Mac): shots.sh <Yixu.app> <out dir>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
app=$1; mkdir -p "$2"; out=$(cd "$2" && pwd)
id=com.kc.board.oss
# The cloud's Macs do not all carry the same simulators: take an Xcode whose own iOS version has an iPhone to run on.
device=
for xcode in $(ls -d "${DEVELOPER_DIR%/Contents/Developer}" /Applications/Xcode_26*.app | awk '!seen[$0]++'); do
  [ -d "$xcode" ] || continue
  export DEVELOPER_DIR="$xcode/Contents/Developer"
  sdk=$(xcrun --sdk iphonesimulator --show-sdk-version 2>/dev/null) || continue
  device=$(xcrun simctl list devices available -j | SDK="$sdk" python3 -c '
import json,os,sys
want="iOS-"+os.environ["SDK"].replace(".","-")
d=json.load(sys.stdin)["devices"]
print(next((x["udid"] for r in sorted(d) if r.split("SimRuntime.")[-1]==want for x in d[r] if x["name"].startswith(("iPhone 17","iPhone 16"))),""))')
  [ -n "$device" ] && { echo "testing with $(basename "$xcode"), iOS $sdk"; break; }
done
[ -n "$device" ] || { echo "no iPhone simulator fits any Xcode here"; xcrun simctl list devices available; exit 1; }
xcrun simctl boot "$device" || true
xcrun simctl bootstatus "$device" -b | tail -1
xcrun simctl install "$device" "$app"
xcrun simctl launch --console-pty "$device" $id > "$out/console.txt" 2>&1 &
# A simulator fresh from its box can take a minute over the first launch.
running() { local list; list=$(xcrun simctl spawn "$device" launchctl list) && [[ "$list" == *"$id"* ]]; }
for _ in $(seq 30); do sleep 2; running && break; done
sleep 15
xcrun simctl io "$device" screenshot "$out/first.png"
crashes() { find ~/Library/Logs/DiagnosticReports -name 'Yixu*' -newer "$app/Info.plist" -exec cp {} "$out/" \; ; }
if ! running; then
  echo "the app did not stay open"; tail -60 "$out/console.txt"
  # The cloud's Macs write no crash report for it, so the debugger has to tell where it stopped.
  pid=$(xcrun simctl launch --wait-for-debugger "$device" $id | sed 's/.*: //')
  perl -e 'alarm 120; exec @ARGV' xcrun lldb --batch -p "$pid" -o "process continue" -k "bt 40" -k "quit" 2>&1 | cut -c1-300 | tee "$out/fault.txt" | tail -60 || true
  exit 1
fi
command -v xcodegen > /dev/null || brew install --quiet xcodegen
(cd "$here/uitest" && xcodegen --quiet)
status=0
# The one picture in the album that moves, for a sticker.
xcrun simctl addmedia "$device" "$here/uitest/wave.gif" && export TEST_RUNNER_WAVE=1
# xcodebuild hands the test only what carries this prefix.
for name in KBOARD_TEST_PORT KBOARD_TEST_PIN KBOARD_TEST_INVITE; do [ -z "${!name:-}" ] || export "TEST_RUNNER_$name=${!name}"; done
TEST_RUNNER_SHOTS="$out" xcodebuild test -project "$here/uitest/YixuUITest.xcodeproj" -scheme YixuUITest \
  -destination "id=$device" -derivedDataPath "$here/build/uitest" $(for t in ${ONLY:-YixuUITest/Walk YixuUITest/Together}; do echo "-only-testing:$t"; done) > "$out/uitest.txt" 2>&1 || status=$?
grep -E "Test Case .*(passed|failed)|error:|Executed|BUILD FAILED" "$out/uitest.txt" | sort -u || true
crashes
exit $status
