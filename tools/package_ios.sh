#!/usr/bin/env bash
# Ad-hoc packaging only. SideStore supplies the user's signing identity later.
set -euo pipefail
cd "$(dirname "$0")/.."
APP=build/dd/Build/Products/Release-iphoneos/QuietScroll.app
test -d "$APP"
for framework in "$APP"/Frameworks/*.framework; do
  [ -e "$framework" ] || continue
  codesign --force --sign - --timestamp=none "$framework"
done
codesign --force --sign - --timestamp=none --generate-entitlement-der \
  --entitlements iosApp/LayaWidgets/LayaWidgets.entitlements "$APP/PlugIns/LayaWidgets.appex"
codesign --force --sign - --timestamp=none --generate-entitlement-der \
  --entitlements iosApp/VoryveBrowserExtension/VoryveBrowserExtension.entitlements "$APP/PlugIns/VoryveBrowserExtension.appex"
codesign --force --sign - --timestamp=none --generate-entitlement-der \
  --entitlements iosApp/iosApp/iosApp.entitlements "$APP"
codesign --verify --deep --strict "$APP"
# A new staging directory makes retries independent of an interrupted archive.
stage="$(mktemp -d "$(pwd)/build/ipa.XXXXXX")"
mkdir -p "$stage/Payload" dist
cp -R "$APP" "$stage/Payload/"
output="$(pwd)/dist/Voryve-1.0.0-rc.3-iOS.ipa"
rm -f "$output"
(cd "$stage" && zip -qry "$output" Payload)
python3 tools/verify_distribution.py ios "$output"
git rev-parse HEAD > dist/ios-build-source.txt
shasum -a 256 "$output" > dist/ios-SHA256SUMS.txt
