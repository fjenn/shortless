#!/bin/sh
# Runs the iPhone UI tests and exports their screenshots. Usage: tools/ios-ui-tests.sh <shots-dir> [Class[/testName] ...]
# Without names, everything. On one simulator on purpose: Xcode's parallel copies each boot from
# scratch, which costs more than it saves and starves everything else on the Mac.
set -u
cd "$(dirname "$0")/../app/ios" || exit 1
R=../../build/flow.xcresult; OUT=$1; rm -rf "$R"
xcodegen -q
# The Mac's keyboard counts as attached, which keeps the phone's own off the screen; tests need to see it.
U=${SIM:-$(cat .sim-ui-udid)}; xcrun simctl bootstatus "$U" -b >/dev/null
xcrun simctl spawn "$U" defaults write com.apple.keyboard.preferences AutomaticMinimizationEnabled -bool false
shift; for t in "$@"; do set -- "$@" "-only-testing:UITests/$t"; shift; done
xcodebuild test -project Sanscroll.xcodeproj -scheme Sanscroll -destination "id=$U" \
  -derivedDataPath ../../build/dd-app -resultBundlePath "$R" CODE_SIGNING_ALLOWED=NO -parallel-testing-enabled NO "$@" </dev/null 2>&1 |
  grep -E "error:|Test Case.*(passed|failed)|TEST (SUCC|FAIL)|BUILD FAILED" | sed -E "s/^.*\/(UITests.*error:) -\[UITests\./\1 /; s/^Test Case.*UITests\.//"
T=$(mktemp -d); xcrun xcresulttool export attachments --path "$R" --output-path "$T" >/dev/null 2>&1
mkdir -p "$OUT"
python3 -I - "$T" "$OUT" <<'PY'
import json,sys,shutil
src,out=sys.argv[1:]
for t in json.load(open(src+"/manifest.json")):
    for a in t["attachments"]:
        if a["exportedFileName"].endswith(".png"):
            n=a["suggestedHumanReadableName"].split("_")[0]; shutil.copy(f"{src}/{a['exportedFileName']}",f"{out}/{n}.png"); print("shot",n)
PY
rm -rf "$T"
