#!/usr/bin/env bash
# Build the hkDouyin module, optionally run tests and install to the connected device.
# Usage: build.sh [--test] [--install]
set -euo pipefail
cd "$(dirname "$0")/../../../.."
export JAVA_HOME="${JAVA_HOME:-/d/jdk-17.0.2}"
./gradlew :app:assembleDebug --console=plain
for arg in "$@"; do
  case "$arg" in
    --test) ./gradlew :app:testDebugUnitTest --console=plain ;;
    --install) adb install -r app/build/outputs/apk/debug/app-debug.apk ;;
  esac
done
echo "APK: app/build/outputs/apk/debug/app-debug.apk"
