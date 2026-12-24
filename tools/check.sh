#!/bin/sh
# Every automated check that needs no phone, side by side: page rules in both web engines, the app's rule tests.
# At most 8 browsers at once: with more, tests that hold or drag start to miss their timing.
cd "$(dirname "$0")/.." || exit 1
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}" ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
if [ "${1:-}" = page ]; then # engine, file, shard
  L=$(cd core && ENGINE=$2 SHARD=$4 node --test "test/$3.test.mjs" 2>&1) && { echo "ok    $3 $2 $4: $(echo "$L" | sed -n 's/^. pass //p') passed"; exit; }
  echo "FAIL  $3 $2 $4"; echo "$L" | grep -E '^ *✖|Error' | sort -u | head -12; exit 1
fi
(app/gradlew -q -p app :shared:testAndroidHostTest 2>&1 && echo "ok    app rules" || { echo "FAIL  app rules"; exit 1; }) & A=$!
for e in webkit chromium; do for t in "others 1/4" "others 2/4" "others 3/4" "others 4/4" "instagram 1/3" "instagram 2/3" "instagram 3/3" "x 1/1" "ads 1/1"; do echo "$e $t"; done; done |
  xargs -P 8 -L 1 tools/check.sh page; P=$?
wait $A && [ $P = 0 ]
