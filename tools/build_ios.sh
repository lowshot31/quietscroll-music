#!/usr/bin/env bash
set -euo pipefail
task_root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$task_root"
configuration="${QUIETSCROLL_IOS_CONFIGURATION:-Release}"
case "$configuration" in Release|Debug) ;; *) echo "Invalid iOS configuration" >&2; exit 2;; esac
mkdir -p build
bash iosApp/scripts/test-native-customization.sh | tee build/ios-native-tests.log
xcodebuild -version
xcodebuild \
  -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -configuration "$configuration" -sdk iphoneos \
  -destination 'generic/platform=iOS' -derivedDataPath build/dd \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY='' build \
  > >(tee build/ios-build.log) 2>&1 &
build_pid=$!
(
  while kill -0 "$build_pid" 2>/dev/null; do
    sleep 45
    kill -0 "$build_pid" 2>/dev/null || break
    echo "::group::Native build progress $(date -u '+%H:%M:%S UTC')"
    ps -axo pid=,comm=,%cpu=,rss= | awk '/java|konan|swift|clang|xcodebuild/ && !/awk/ {print}' | head -n 12 || true
    echo "::endgroup::"
  done
) &
progress_pid=$!
trap 'kill "$progress_pid" 2>/dev/null || true' EXIT
set +e
wait "$build_pid"
build_status=$?
set -e
exit "$build_status"
