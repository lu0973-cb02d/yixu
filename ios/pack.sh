#!/usr/bin/env bash
# Wraps the linked program into Yixu.app (needs a Mac): pack.sh <program.kexe> <iPhoneOS|iPhoneSimulator> <out dir>
# The result is only ad-hoc signed; a sideloading tool signs it again with the owner's Apple ID.
set -euo pipefail
program=$1 platform=$2 out=$3
root=$(cd "$(dirname "$0")/.." && pwd)
version=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' "$root/app/build.gradle.kts")
build=$(sed -n 's/.*versionCode = \([0-9]*\).*/\1/p' "$root/app/build.gradle.kts")
app="$out/Yixu.app"
# The debug symbols next to the program carry the same file name; an app made of them installs nowhere.
file "$program" | grep -q "executable arm64" || { echo "not a program: $program"; file "$program"; exit 1; }
rm -rf "$app"; mkdir -p "$app"
cp "$program" "$app/Yixu"; chmod +x "$app/Yixu"
cp "$root"/ios/bundle/*.png "$root"/app/src/main/res/raw/*.wav "$app/"
sed -e "s/@VERSION@/$version/" -e "s/@BUILD@/$build/" -e "s/@PLATFORM@/$platform/" "$root/ios/bundle/Info.plist" > "$app/Info.plist"
resources=$(find "$root/ios/build" -type d -name compose-resources -path "*$(basename "$(dirname "$program")")*" | head -1)
[ -z "$resources" ] || cp -R "$resources" "$app/"
plutil -lint "$app/Info.plist"
codesign --force --sign - "$app"
codesign --verify --strict "$app"
echo "packed $version ($build) for $platform: $(du -sh "$app" | cut -f1)"
