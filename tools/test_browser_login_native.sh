#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/browser-login-native
swiftc iosApp/Shared/SignedApplicationGroups.swift iosApp/iosApp/BrowserLoginEnvelope.swift iosApp/BrowserConnectionShared/BrowserLoginMailbox.swift tools/browser-login-native/main.swift -o build/browser-login-native/tests
build/browser-login-native/tests browser-extension/test/fixture.json
