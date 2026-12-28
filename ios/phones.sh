#!/usr/bin/env bash
# The long check on one kind of iPhone (needs a Mac): phones.sh <Yixu.app> <out dir>, with
#   IOS=27.2 PHONE="iPhone 18 Pro"    the system and the phone to imitate
#   TESTS="Walk Phone/testRest"       groups of on-screen tests, or single ones
#   CHINESE=1     a phone set to Chinese, with a pinyin keyboard
#   LARGE=1       the pages once more in large letters
#   RESIGN=1      another bundle id, as sideloading tools give an app
#   OLD=<app>     an older version first, then this one over it
#   SECOND="iPhone 17e"    a second phone at the same table
#   PAIRS="PhoneA:PhoneB"  what the two of them do, one pair of groups after the other
#   UNITS=<test.kexe>      the unit tests, on this system as well (all but the ones that need the network)
# Pictures, logs, crash reports and notes.txt end up in the out dir; what needs a look is printed at the end.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); root=$(dirname "$here")
app=$(cd "$1" && pwd); mkdir -p "$2"; out=$(cd "$2" && pwd); work=$(mktemp -d)
status=0

# ---- the oldest Xcode here that is not older than the wanted system
xcode=$(for x in /Applications/Xcode*.app; do
  [ -L "$x" ] && continue
  sdk=$(DEVELOPER_DIR="$x/Contents/Developer" xcrun --sdk iphonesimulator --show-sdk-version 2> /dev/null) || continue
  if [ "$(printf '%s\n' "$IOS" "$sdk" | sort -V | head -1)" = "$IOS" ]; then echo "$sdk $x"; fi
done | sort -V | head -1 | cut -d' ' -f2-)
[ -n "$xcode" ] || { echo "no Xcode here for iOS $IOS"; ls -d /Applications/Xcode*; exit 1; }
export DEVELOPER_DIR="$xcode/Contents/Developer"
runtime="com.apple.CoreSimulator.SimRuntime.iOS-${IOS//./-}"
if ! xcrun simctl list runtimes | grep -qF "$runtime"; then
  # Apple still hands out systems from iOS 16 on, but only to a new Xcode.
  xcode=$(ls -d /Applications/Xcode_26*.app | sort -V | tail -1); export DEVELOPER_DIR="$xcode/Contents/Developer"
  echo "fetching iOS $IOS"; xcodebuild -downloadPlatform iOS -buildVersion "$IOS" 2>&1 | tail -3
  xcrun simctl list runtimes | grep -F "$runtime" || { xcrun simctl list runtimes; exit 1; }
fi
echo "$(basename "$xcode"), iOS $IOS, $PHONE"

# ---- phones
start() { xcrun simctl boot "$1" || true; xcrun simctl bootstatus "$1" -b | tail -1; }
make() { xcrun simctl create "$1" "$2" "$runtime"; }
a=$(make yixu-a "$PHONE"); start "$a"
if [ -n "${CHINESE:-}" ]; then
  set_() { xcrun simctl spawn "$a" defaults write "Apple Global Domain" "$@"; }
  set_ AppleLanguages -array zh-Hans-CN; set_ AppleLocale -string zh_CN
  set_ AppleKeyboards -array "zh_Hans-Pinyin@sw=Pinyin-Simplified;hw=Automatic" "en_US@sw=QWERTY;hw=Automatic"
  xcrun simctl shutdown "$a"; start "$a"
fi

# ---- a loudspeaker: without one no sound ever starts, and what playing one does to the app goes unseen
if ! system_profiler SPAudioDataType 2> /dev/null | grep -q "Default Output Device: Yes"; then
  brew install --quiet --cask blackhole-2ch > "$out/audio.txt" 2>&1 && sudo killall coreaudiod && sleep 4 || true
fi
system_profiler SPAudioDataType >> "$out/audio.txt" 2>&1 || true

# ---- the app
bundle() { /usr/libexec/PlistBuddy -c "$1" "$2/Info.plist"; }
id=$(bundle "Print :CFBundleIdentifier" "$app")
if [ -n "${RESIGN:-}" ]; then
  id="$id.A1B2C3D4E5"
  for one in "$app" ${OLD:+"$OLD"}; do bundle "Set :CFBundleIdentifier $id" "$one"; codesign --force --sign - "$one"; done
fi

# ---- our server, behind a relay that can cut the line
if [ -d "$root/server/build/install" ]; then
  while read -r line; do export "${line?}"; done < <(bash "$here/server.sh" "$work/server")
  export CUT="$work/cut"; python3 "$here/relay.py" 8444 "$KBOARD_TEST_PORT" "$CUT" > "$out/relay.txt" 2>&1 &
  export KBOARD_TEST_PORT=8444
  # ---- and something that answers like an AI model
  # (over https, as the app demands, with a certificate that this phone is told to trust)
  export MODEL_PORT=8555 MODEL_KEY="$(openssl rand -hex 8)"
  curve="-newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes"
  openssl req -x509 $curve -days 30 -subj "/CN=Yixu check" -keyout "$work/ca.key" -out "$work/ca.pem" \
    -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign" 2> /dev/null
  openssl req $curve -subj "/CN=localhost" -keyout "$work/model.key" -out "$work/model.csr" 2> /dev/null
  printf 'subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE\n' > "$work/ext"
  openssl x509 -req -in "$work/model.csr" -CA "$work/ca.pem" -CAkey "$work/ca.key" -CAcreateserial -days 30 -extfile "$work/ext" -out "$work/model.pem" 2> /dev/null
  xcrun simctl keychain "$a" add-root-cert "$work/ca.pem"
  python3 "$here/uitest/model.py" "$MODEL_PORT" "$MODEL_KEY" "$CUT-model" "$work/model.pem" "$work/model.key" > "$out/model.txt" 2>&1 &
fi

# ---- the tests
command -v xcodegen > /dev/null || brew install --quiet xcodegen > /dev/null
(cd "$here/uitest" && xcodegen --quiet)
xcodebuild build-for-testing -project "$here/uitest/YixuUITest.xcodeproj" -scheme YixuUITest -destination "id=$a" \
  -derivedDataPath "$here/build/uitest" > "$out/build.txt" 2>&1 || { grep -E "error:|BUILD" "$out/build.txt" | sort -u | head -30; exit 1; }
plan=$(find "$here/build/uitest/Build/Products" -name '*.xctestrun' | head -1)
# xcodebuild hands a test only what carries this prefix.
for name in KBOARD_TEST_PORT KBOARD_TEST_PIN KBOARD_TEST_INVITE CUT CHINESE MODEL_PORT MODEL_KEY; do [ -z "${!name:-}" ] || export "TEST_RUNNER_$name=${!name}"; done
export TEST_RUNNER_APP_ID="$id" TEST_RUNNER_SHOTS="$out" TEST_RUNNER_VERSION="$(bundle "Print :CFBundleShortVersionString" "$app")"
run() { # <phone> <log> <group or test>...
  local phone=$1 log=$2 test; shift 2
  local begun=$SECONDS good=0
  xcodebuild test-without-building -xctestrun "$plan" -destination "id=$phone" $(for test in "$@"; do echo "-only-testing:YixuUITest/$test"; done) > "$out/$log.txt" 2>&1 || good=$?
  # Said at once and not only at the end: a check that is cut short would otherwise tell nothing.
  echo "$(date +%H:%M:%S) $log: $([ $good = 0 ] && echo passed || echo "FAILED ($good)") after $((SECONDS - begun)) s"
  # The app's own word on why it ended, see tellFaults in Main.kt.
  if grep -qE "is not running|crashed|the app ended|no sticker" "$out/$log.txt"; then
    xcrun simctl spawn "$phone" log show --last 6m --style compact --predicate 'eventMessage CONTAINS "YIXU FAULT" OR eventMessage CONTAINS "YIXU PICTURE"' 2> /dev/null | tee "$out/fault-$log.txt" | cut -c1-300 | head -70 || true
  fi
  return $good
}
touch "$work/started"; : > "$out/notes.txt"
( while :; do ps -axo time=,rss=,comm= | awk -v t="$(date +%s)" '/Yixu\.app\/Yixu$/ {print t, $1, $2}'; sleep 2; done > "$out/usage.txt" ) &
# What a test wants on the phone's clipboard; an app that is not in front may not put it there itself.
# And a game it wants to find saved, put where the app keeps its settings: name, kind and value on each line.
( while :; do
    if [ -f "$out/clip" ]; then
      xcrun simctl pbcopy "$a" < "$out/clip" && sleep 1
      [ "$(xcrun simctl pbpaste "$a")" = "$(cat "$out/clip")" ] && echo "CLIP is there" >> "$out/clip.txt" || echo "CLIP got lost" >> "$out/clip.txt"
      rm -f "$out/clip"
    fi
    if [ -f "$out/settings" ]; then
      where="$(xcrun simctl get_app_container "$a" "$id" data)/Library/Preferences/yixu.kboard.settings"
      while IFS=$'\t' read -r key kind value || [ -n "$key" ]; do xcrun simctl spawn "$a" defaults write "$where" "$key" "-$kind" "$value" < /dev/null; done < "$out/settings"
      rm -f "$out/settings"
    fi
    sleep 0.5
  done ) &
trap 'kill $(jobs -p) 2> /dev/null || true' EXIT

if [ -n "${UNITS:-}" ] && [ -z "${SECOND:-}" ]; then
  xcrun simctl spawn "$a" "$UNITS" --ktest_logger=SIMPLE "--ktest_filter=*-*NetTest*" > "$out/units.txt" 2>&1 || status=1
  grep -E "FAILED|^FONT|^HOLLOW|tests from|signal" "$out/units.txt" | cut -c1-400 | tail -90 || true
fi
if [ -n "${OLD:-}" ]; then
  xcrun simctl install "$a" "$OLD"; run "$a" before Before || status=1
fi
xcrun simctl install "$a" "$app"
if [ -n "${OLD:-}" ]; then run "$a" after After || status=1; fi
xcrun simctl addmedia "$a" "$here/uitest/invite.png" && export TEST_RUNNER_ALBUM=1
# The simulator of iOS 27 cannot ask "Allow Paste" (its clipboard service may not put up an alert), so there it is answered beforehand.
if [ "${IOS%%.*}" -ge 27 ]; then
  sqlite3 "$HOME/Library/Developer/CoreSimulator/Devices/$a/data/Library/TCC/TCC.db" "INSERT OR REPLACE INTO access (service, client, client_type, auth_value, auth_reason, auth_version, flags) VALUES ('kTCCServicePasteboard', '$id', 0, 2, 4, 2, 0);" || echo "pasting could not be allowed beforehand"
fi
if [ -n "${UNITS:-}" ] && [ -n "${KBOARD_TEST_PORT:-}" ]; then
  # A hundred connections one after the other on a busy phone, before anything else runs here.
  SIMCTL_CHILD_KBOARD_TEST_PORT=$KBOARD_TEST_PORT SIMCTL_CHILD_KBOARD_TEST_PIN=$KBOARD_TEST_PIN \
    xcrun simctl spawn "$a" "$UNITS" --ktest_logger=SIMPLE "--ktest_filter=*NetTest.manyFreshConnections*" > "$out/connections.txt" 2>&1 || true
  grep -E "CONNECTIONS|FAILED|SKIPPED" "$out/connections.txt" | cut -c1-700 | head -4 || true
fi
for group in ${TESTS:-}; do
  run "$a" "test-${group//\//-}" "$group" || status=1
  xcrun simctl pbpaste "$a" > "$out/clipboard-${group//\//-}.txt" 2> /dev/null || true
done
if [ -n "${LARGE:-}" ]; then
  # Afresh, so that no game is open: the pages before a game are to be seen too.
  xcrun simctl uninstall "$a" "$id"; xcrun simctl install "$a" "$app"
  mkdir -p "$out/large"; xcrun simctl ui "$a" content_size extra-extra-extra-large
  TEST_RUNNER_SHOTS="$out/large" run "$a" large Walk || status=1
  TEST_RUNNER_SHOTS="$out/large" run "$a" large-more Phone/testKeyboardRoom Phone/testHomeWithOpenGames || status=1
fi
if [ -n "${SECOND:-}" ]; then
  b=$(make yixu-b "$SECOND"); start "$b"; xcrun simctl install "$b" "$app"
  mkdir -p "$out/pair"; export TEST_RUNNER_PAIR="$out/pair"
  # What this Mac itself hears of rooms on its network, and a room of nobody's (9999) that the phones should list.
  dns-sd -B _kboard._tcp local. > "$out/bonjour.txt" 2>&1 &
  dns-sd -R "KB2-9999-G-00112233445566" _kboard._tcp local. 5555 > "$out/bonjour-9999.txt" 2>&1 &
  # The same code started from the command line, which macOS lets onto the local network; an app on the screen waits for somebody to allow it.
  if [ -n "${UNITS:-}" ]; then
    xcrun simctl spawn "$a" "$UNITS" --ktest_logger=SIMPLE "--ktest_filter=*NetTest.lan*" > "$out/lan.txt" 2>&1 || true
    echo "ROOMS ON THIS NETWORK FROM THE COMMAND LINE:"; grep -E "OK|PASSED|FAILED|tests from" "$out/lan.txt" | cut -c1-200 || true
  fi
  # One small test each, one after the other: two fresh simulators starting everything for the first time at once take minutes.
  run "$a" warm-a Walk/testHome || true
  run "$b" warm-b Walk/testHome || true
  ( until [ -f "$out/pair/net" ]; do sleep 1; done; xcrun simctl addmedia "$b" "$out/pair/invite.png"; sleep 2; echo yes > "$out/pair/net-photo" ) &
  for pair in ${PAIRS:-PhoneA:PhoneB}; do
    rm -f "$out/pair"/*; what=${pair//[:\/]/-}
    run "$a" "phone-a-$what" "${pair%:*}" & one=$!
    run "$b" "phone-b-$what" "${pair#*:}" & two=$!
    wait $one || status=1
    wait $two || status=1
  done
  echo "HEARD ON THE NETWORK:"; grep -cE "Add .*KB2-" "$out/bonjour.txt" || true; grep -E "KB2-" "$out/bonjour.txt" | awk '{print $2, $NF}' | sort | uniq -c | head -12 || true
  log show --last 25m --style compact --predicate 'process == "mDNSResponder"' 2> /dev/null | grep -iE "denied|policy|noauth|not permitted" | tail -60 > "$out/bonjour-denied.txt" || true
fi

# ---- what came of it
grep -hE "^Test Case .*(passed|failed|skipped)|error: |crashed" "$out"/{before,after,test-*,large*,phone-*}.txt 2> /dev/null | cut -c1-260 | awk '!seen[$0]++' || true
grep -hE "LAYOUT|THINK|SWITCHES|TOUCH" "$out/notes.txt" "$out/large/notes.txt" 2> /dev/null | cut -d' ' -f2- || true
python3 - "$out" <<'P'
import sys
out = sys.argv[1]
seconds = lambda text: sum(float(part) * 60 ** i for i, part in enumerate(reversed(text.split(':'))))
used = [(int(t), seconds(c), int(m) / 1024) for t, c, m in (line.split() for line in open(out + '/usage.txt') if len(line.split()) == 3)]
rest = [(int(line.split()[0]), line.split()[2]) for line in open(out + '/notes.txt') if ' REST ' in line]
for (begin, name), (end, _) in zip(rest[::2], rest[1::2]):
    mine = [u for u in used if begin + 2 <= u[0] <= end]
    if len(mine) > 2 and mine[-1][1] >= mine[0][1]:
        print(f'AT REST {name}: {100 * (mine[-1][1] - mine[0][1]) / (mine[-1][0] - mine[0][0]):.1f} % of a core, {mine[-1][2]:.0f} MB')
if used: print(f'most memory: {max(u[2] for u in used):.0f} MB')
P
while read -r report; do cp "$report" "$out/"; echo "CRASH REPORT $(basename "$report")"; status=1; done \
  < <(find ~/Library/Logs/DiagnosticReports -name 'Yixu-*' ! -name '*UITest*' -newer "$work/started" 2> /dev/null)
exit $status
