#!/usr/bin/env bash
set -Eeuo pipefail

mkdir -p build/android-ui-capture
LOGCAT_PID=""
cleanup() {
  if [[ -n "${LOGCAT_PID}" ]]; then
    kill "${LOGCAT_PID}" 2>/dev/null || true
    wait "${LOGCAT_PID}" 2>/dev/null || true
  fi
}
trap cleanup EXIT

adb logcat -c || true
adb logcat -b all -v threadtime "*:E" "AndroidRuntime:V" "libc:V" "DEBUG:V" "LiveFrameIntelligence:V" > build/android-ui-capture/instrumentation-live-logcat.txt 2>&1 &
LOGCAT_PID=$!

chmod +x ./gradlew
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb wait-for-device
adb shell pm grant in.shraddha.ai android.permission.CAMERA
permission_status="$(adb shell pm check-permission --user 0 android.permission.CAMERA in.shraddha.ai)"
echo "Camera permission status: ${permission_status}"
test "${permission_status}" = "granted"
./gradlew :app:connectedDebugAndroidTest --no-daemon --stacktrace
bash .github/scripts/android-ci-smoke.sh
