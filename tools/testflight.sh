#!/bin/sh
# Uploads the iPhone app to TestFlight for the team itself (internal testers only, nothing goes to review).
#   tools/testflight.sh build    archive only
#   tools/testflight.sh upload   upload that archive, wait for Apple, add the account holder as tester
# Needs ~/.sanscroll/asc.env (ASC_KEY_ID, ASC_KEY_PATH, ASC_ISSUER, TEAM_ID) and the app entry in App Store Connect.
set -eu
cd "$(dirname "$0")/.."
. "$HOME/.sanscroll/asc.env"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}" ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
ID=tech.opena.sanscroll
OUT="$PWD/build/testflight"; ARCHIVE="$OUT/Sanscroll.xcarchive"; mkdir -p "$OUT"
# STORE=1: a build that may also go to the App Store. Without it Apple keeps it to internal testers for good.
INTERNAL=$([ "${STORE:-}" = 1 ] && echo false || echo true)
asc() { ruby tools/asc-api.rb "$@"; }
get() { ruby -rjson -e "d=JSON.parse(STDIN.read)['data']; $1"; }
signed() { xcodebuild "$@" -allowProvisioningUpdates -authenticationKeyPath "$ASC_KEY_PATH" -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER"; }

case "${1:-}" in
build)
  rm -rf "${OUT:?}/Sanscroll.xcarchive"
  (cd app/ios && xcodegen -q && signed archive -project Sanscroll.xcodeproj -scheme Sanscroll -configuration Release \
    -destination generic/platform=iOS -archivePath "$ARCHIVE" -derivedDataPath ../../build/dd-release \
    DEVELOPMENT_TEAM="$TEAM_ID") > "$OUT/archive.log" 2>&1 ||
    { grep -E 'error:|^e:' "$OUT/archive.log" | sort -u | head -20; tail -5 "$OUT/archive.log"; exit 1; }
  echo "archived $(plutil -extract CFBundleShortVersionString raw "$ARCHIVE/Products/Applications/Sanscroll.app/Info.plist") ($(plutil -extract CFBundleVersion raw "$ARCHIVE/Products/Applications/Sanscroll.app/Info.plist"))";;
upload)
  APP=$(asc GET "/v1/apps?filter%5BbundleId%5D=$ID" | get "puts d.find{|a| a['attributes']['bundleId']=='$ID'}&.dig('id').to_s")
  [ -n "$APP" ] || { echo "App Store Connect has no app entry for $ID yet"; exit 1; }
  B=$(plutil -extract CFBundleVersion raw "$ARCHIVE/Products/Applications/Sanscroll.app/Info.plist")
  cat > "$OUT/options.plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>method</key><string>app-store-connect</string><key>destination</key><string>upload</string>
<key>teamID</key><string>$TEAM_ID</string><key>signingStyle</key><string>automatic</string>
<key>testFlightInternalTestingOnly</key><$INTERNAL/><key>manageAppVersionAndBuildNumber</key><false/>
</dict></plist>
P
  signed -exportArchive -archivePath "$ARCHIVE" -exportOptionsPlist "$OUT/options.plist" -exportPath "$OUT/export" > "$OUT/export.log" 2>&1 ||
    { tail -30 "$OUT/export.log"; exit 1; }
  echo "uploaded build $B"
  G=$(asc GET "/v1/apps/$APP/betaGroups?limit=50" | get "puts d.find{|g| g['attributes']['isInternalGroup']}&.dig('id').to_s")
  [ -n "$G" ] || G=$(asc POST /v1/betaGroups '{"data":{"type":"betaGroups","attributes":{"name":"Team","isInternalGroup":true,"hasAccessToAllBuilds":true},"relationships":{"app":{"data":{"type":"apps","id":"'"$APP"'"}}}}}' | get "puts d['id']")
  BODY=$(asc GET '/v1/users?limit=50&filter%5Broles%5D=ACCOUNT_HOLDER' | G="$G" ruby -rjson -e 'u=JSON.parse(STDIN.read)["data"][0]["attributes"]; puts({data:{type:"betaTesters",attributes:{email:u["username"],firstName:u["firstName"],lastName:u["lastName"]},relationships:{betaGroups:{data:[{type:"betaGroups",id:ENV["G"]}]}}}}.to_json)')
  asc POST /v1/betaTesters "$BODY" >/dev/null 2>&1 || true
  echo "testers in the internal group: $(asc GET "/v1/betaGroups/$G/betaTesters?limit=200" | get 'puts d.size')"
  for _ in $(seq 1 60); do
    S=$(asc GET "/v1/builds?filter%5Bapp%5D=$APP&filter%5Bversion%5D=$B&fields%5Bbuilds%5D=processingState" | get "puts d[0] ? d[0]['attributes']['processingState'] : 'WAITING'")
    case "$S" in VALID|FAILED|INVALID) break;; esac; sleep 30
  done
  echo "Apple says: $S"; [ "$S" = VALID ];;
*) sed -n 2,6p "$0"; exit 2;;
esac
