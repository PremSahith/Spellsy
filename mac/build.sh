#!/bin/bash
# Builds mac/build/Spellsy.app with the Command Line Tools' swiftc (no Xcode project needed).
set -euo pipefail
cd "$(dirname "$0")"
APP=build/Spellsy.app
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS"
cp Info.plist "$APP/Contents/"
swiftc -O -target arm64-apple-macos14 Sources/*.swift -o "$APP/Contents/MacOS/Spellsy"
# Ad-hoc signature: enough to run on this Mac.
codesign --force --sign - --identifier com.spellc.mac "$APP"
echo "Built $APP"
