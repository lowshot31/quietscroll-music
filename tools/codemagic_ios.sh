#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME=/nonexistent
export ANDROID_SDK_ROOT=/nonexistent
export GOTOOLCHAIN=auto
if ! command -v xcodegen >/dev/null; then brew install xcodegen; fi
if ! command -v go >/dev/null; then brew install go; fi
java -version
go version
chmod +x gradlew
python3 tools/build_browser_extension.py
(cd iosApp && xcodegen generate)
bash tools/build_ios.sh
bash tools/package_ios.sh
