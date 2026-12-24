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

# Emulator ADB can briefly drop its shell transport immediately after streamed APK
# installs. Wait for Android boot and retry package-manager operations with logs.
adb_ready=false
for attempt in $(seq 1 30); do
  boot_completed="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [[ "${boot_completed}" == "1" ]]; then
    adb_ready=true
    break
  fi
  echo "Waiting for Android shell/package manager (attempt ${attempt}/30; boot=${boot_completed:-unavailable})"
  sleep 2
done
if [[ "${adb_ready}" != "true" ]]; then
  adb devices -l || true
  echo "Android emulator did not become shell-ready after APK installation." >&2
  exit 1
fi

permission_granted=false
for attempt in $(seq 1 5); do
  echo "Granting CAMERA permission (attempt ${attempt}/5)"
  if adb shell pm grant in.shraddha.ai android.permission.CAMERA; then
    permission_granted=true
    break
  fi
  adb get-state || true
  sleep 3
done
if [[ "${permission_granted}" != "true" ]]; then
  adb shell dumpsys package in.shraddha.ai | grep -A8 -B4 "android.permission.CAMERA" || true
  echo "Could not grant CAMERA permission after retries." >&2
  exit 1
fi

permission_status=""
for attempt in $(seq 1 5); do
  permission_status="$(adb shell dumpsys package in.shraddha.ai 2>&1 | tr -d '\r' | grep -F 'android.permission.CAMERA' || true)"
  echo "Camera permission check (attempt ${attempt}/5): ${permission_status:-not reported}"
  if grep -q 'granted=true' <<< "${permission_status}"; then
    break
  fi
  sleep 2
done
if ! grep -q 'granted=true' <<< "${permission_status}"; then
  echo "CAMERA permission is not reported as granted by PackageManager." >&2
  exit 1
fi
./gradlew :app:connectedDebugAndroidTest --no-daemon --stacktrace
bash .github/scripts/android-ci-smoke.sh
