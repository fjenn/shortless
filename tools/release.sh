#!/bin/sh
# Builds what a release ships into build/release/: the signed APK, the sideload IPA and its AltStore source.
# Publishes nothing. Version: app/ios/project.yml; Android must match.
# Android signing: app/keystore.properties (not in git). The IPA is unsigned: AltStore and friends sign it.
set -eu
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}" ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
field() { sed -n -E "s/^ *$1: *\"?([^\"]*)\"? *$/\1/p" app/ios/project.yml | head -1; }
V=$(field MARKETING_VERSION); B=$(field CURRENT_PROJECT_VERSION)
grep -q "versionName = \"$V\"" app/android/build.gradle.kts && grep -q "versionCode = $B\$" app/android/build.gradle.kts ||
  { echo "Android's version differs from $V ($B)"; exit 1; }
[ -f app/keystore.properties ] || { echo "No app/keystore.properties: the APK would be unsigned"; exit 1; }
OUT=build/release; mkdir -p "$OUT"; rm -f "$OUT"/*

(cd app && ./gradlew -q :android:assembleRelease)
cp app/android/build/outputs/apk/release/android-release.apk "$OUT/Shortless-$V.apk"
"$(ls -d "$ANDROID_HOME"/build-tools/* | tail -1)/apksigner" verify "$OUT/Shortless-$V.apk"

(cd app/ios && xcodegen -q && xcodebuild build -project Sanscroll.xcodeproj -scheme Sanscroll -configuration Release \
  -destination generic/platform=iOS -derivedDataPath ../../build/dd-release CODE_SIGNING_ALLOWED=NO >../../build/release-ios.log 2>&1) ||
  { grep -E 'error:|^e:' build/release-ios.log | sort -u | head; exit 1; }
T=$(mktemp -d); mkdir "$T/Payload"
cp -R build/dd-release/Build/Products/Release-iphoneos/Sanscroll.app "$T/Payload/"
# As in an App Store archive: no debug symbols, which carry this computer's folder names.
strip -S -x "$T/Payload/Sanscroll.app/Sanscroll" 2>/dev/null
(cd "$T" && zip -qry app.ipa Payload); mv "$T/app.ipa" "$OUT/Shortless-$V.ipa"; rm -rf "$T"

URL="https://github.com/fjenn/shortless/releases/download/v$V" V=$V B=$B OUT=$OUT python3 -I - <<'P'
import datetime, hashlib, json, os
e = os.environ; out, v = e["OUT"], e["V"]; ipa = f"{out}/Shortless-{v}.ipa"
text = "Instagram, YouTube and other social apps without Reels and Shorts."
source = {"name": "Shortless", "identifier": "tech.opena.sanscroll.source", "website": "https://opena.tech/shortless",
  "apps": [{"name": "Shortless", "bundleIdentifier": "tech.opena.sanscroll", "developerName": "opena.tech", "subtitle": "Social apps without the endless feed",
    "localizedDescription": text, "iconURL": "https://raw.githubusercontent.com/fjenn/shortless/main/brand/icon.png", "tintColor": "#14150F", "category": "social",
    "versions": [{"version": v, "buildVersion": e["B"], "date": datetime.date.today().isoformat(), "localizedDescription": "Counts how many people use the app, without knowing who. A switch in Settings turns it off.",
      "downloadURL": f"{e['URL']}/Shortless-{v}.ipa", "size": os.path.getsize(ipa), "minOSVersion": "17.0", "sha256": hashlib.sha256(open(ipa, "rb").read()).hexdigest()}],
    "appPermissions": {"entitlements": [], "privacy": {
      "NSCameraUsageDescription": "Lets you take a photo or video to post or send.",
      "NSMicrophoneUsageDescription": "Lets you record video with sound to post or send.",
      "NSPhotoLibraryAddUsageDescription": "Lets you save photos and videos from the sites."}}}], "news": []}
json.dump(source, open(f"{out}/altstore.json", "w"), indent=2)
P
(cd "$OUT" && shasum -a 256 Shortless-* > SHA256SUMS.txt); ls -lh "$OUT"
