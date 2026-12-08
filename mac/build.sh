#!/bin/bash
# Builds mac/build/Spellsy.app with the Command Line Tools' swiftc (no Xcode project needed).
set -euo pipefail
cd "$(dirname "$0")"
APP=build/Spellsy.app
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS"
cp Info.plist "$APP/Contents/"
mkdir -p "$APP/Contents/Resources"
cp ../app/src/main/res/font/caveat.ttf ../app/src/main/res/font/newsreader.ttf "$APP/Contents/Resources/"
# App icon: every size macOS wants, made from icon/icon-1024.png (drawn by icon/draw.swift).
ICONSET=build/Spellsy.iconset
rm -rf "$ICONSET" && mkdir -p "$ICONSET"
for PX in 16 32 128 256 512; do
    sips -z $PX $PX icon/icon-1024.png --out "$ICONSET/icon_${PX}x${PX}.png" >/dev/null
    sips -z $((PX * 2)) $((PX * 2)) icon/icon-1024.png --out "$ICONSET/icon_${PX}x${PX}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$APP/Contents/Resources/Spellsy.icns"
# `./build.sh release` builds for Apple Silicon and Intel; everyday builds only for this Mac.
ARCHS="arm64"
[ "${1:-}" = "release" ] && ARCHS="arm64 x86_64"
BINS=()
for ARCH in $ARCHS; do
    swiftc -O -target "$ARCH-apple-macos14" Sources/*.swift -o "build/Spellsy-$ARCH"
    BINS+=("build/Spellsy-$ARCH")
done
lipo -create "${BINS[@]}" -output "$APP/Contents/MacOS/Spellsy"
# Sign with the local "Spellsy Dev" certificate if this Mac has one, so macOS keeps the
# Accessibility/Microphone permissions across rebuilds. Ad-hoc signing works too, but each
# rebuild then counts as a new app and the permissions must be granted again.
if security find-certificate -c "Spellsy Dev" >/dev/null 2>&1; then
    codesign --force --sign "Spellsy Dev" --identifier com.spellc.mac "$APP"
else
    codesign --force --sign - --identifier com.spellc.mac "$APP"
fi
echo "Built $APP"

# `./build.sh install`: replace the copy in /Applications and start it (it opens at login from there).
if [ "${1:-}" = "install" ]; then
    pkill -x Spellsy || true
    rm -rf /Applications/Spellsy.app
    cp -R "$APP" /Applications/
    open /Applications/Spellsy.app
    echo "Installed /Applications/Spellsy.app"
fi

# `./build.sh release`: zip the app for the website's "Download for Mac" button.
if [ "${1:-}" = "release" ]; then
    rm -f ../docs/Spellsy-mac.zip
    ditto -c -k --keepParent "$APP" ../docs/Spellsy-mac.zip
    echo "Zipped ../docs/Spellsy-mac.zip ($(du -h ../docs/Spellsy-mac.zip | cut -f1))"
fi
