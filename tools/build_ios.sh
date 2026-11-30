#!/usr/bin/env bash
set -euo pipefail
task_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$task_root"
configuration="${QUIETSCROLL_IOS_CONFIGURATION:-Release}"
case "$configuration" in Release|Debug) ;; *) echo "Invalid iOS configuration" >&2; exit 2;; esac
mkdir -p build
python3 tools/sync_player_design.py --check
bash tools/test_browser_login_native.sh | tee build/browser-login-native-tests.log
python3 tools/build_browser_extension.py
bash iosApp/scripts/test-native-customization.sh | tee build/ios-native-tests.log
xcodebuild -version
# -force_load inputs must exist when Xcode plans the link graph. Preparing this
# here also catches a missing Go archive before expensive Kotlin compilation.
SDK_NAME=iphoneos bash WireGuard/build-ios.sh | tee build/ios-wireguard.log
test -s WireGuard/build/libytmuwg.a
test -s WireGuard/build/libytmuwg.h
# Xcode 27 can report a successful warning-emitting Swift compile as failed
# with -quiet. Keep raw output in a file and print bounded progress instead.
xcodebuild \
  -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -configuration "$configuration" -sdk iphoneos \
  -destination 'generic/platform=iOS' -derivedDataPath build/dd \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY='' build \
  > build/ios-build.log 2>&1 &
build_pid=$!
(
  while kill -0 "$build_pid" 2>/dev/null; do
    sleep 45
    kill -0 "$build_pid" 2>/dev/null || break
    echo "::group::Native build progress $(date -u '+%H:%M:%S UTC')"
    ps -axo pid=,ucomm=,pcpu=,rss= | sort -k3 -nr | head -n 8 || true
    tail -n 8 build/ios-build.log || true
    echo "::endgroup::"
  done
) &
progress_pid=$!
trap 'kill "$progress_pid" 2>/dev/null || true' EXIT
set +e
wait "$build_pid"
build_status=$?
set -e
if [ "$build_status" -ne 0 ]; then
  grep -nE 'error:|OutOfMemory|Caused by:|What went wrong:|BUILD FAILED' build/ios-build.log | tail -n 25 || true
  tail -n 100 build/ios-build.log
fi
exit "$build_status"
