#!/bin/sh
# Builds the debug iPhone app and starts it in a simulator. Usage: SIM=<udid> tools/ios-run.sh [launch arguments]
set -eu
cd "$(dirname "$0")/../app/ios"
SIM=${SIM:-$(cat .sim-ui-udid)}
xcodegen -q
xcodebuild build -project Sanscroll.xcodeproj -scheme Sanscroll -destination "id=$SIM" -derivedDataPath ../../build/dd-app \
  CODE_SIGNING_ALLOWED=NO </dev/null 2>&1 | grep -E "error:|^e: |BUILD FAILED" && exit 1 || true
xcrun simctl install "$SIM" ../../build/dd-app/Build/Products/Debug-iphonesimulator/Sanscroll.app
xcrun simctl launch --terminate-running-process "$SIM" tech.opena.sanscroll "$@"
