#!/usr/bin/env bash
set -o pipefail

mkdir -p build/android-ui-capture
adb logcat -c || true
adb logcat -b all -v threadtime "*:E" "AndroidRuntime:V" "libc:V" "DEBUG:V" "LiveFrameIntelligence:V" > build/android-ui-capture/instrumentation-live-logcat.txt 2>&1 &
LOGCAT_PID=$!

cleanup() {
  kill "$LOGCAT_PID" 2>/dev/null || true
  wait "$LOGCAT_PID" 2>/dev/null || true
}
trap cleanup EXIT

chmod +x ./gradlew
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
TEST_STATUS=$?

if [ "$TEST_STATUS" -eq 0 ]; then
  adb wait-for-device
  if ! adb install -r app/build/outputs/apk/debug/app-debug.apk; then
    echo "ERROR: debug APK installation failed"
    TEST_STATUS=1
  elif ! adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk; then
    echo "ERROR: instrumentation APK installation failed"
    TEST_STATUS=1
  fi
fi

if [ "$TEST_STATUS" -eq 0 ]; then
  if ! adb shell pm grant in.shraddha.ai android.permission.CAMERA; then
    echo "ERROR: camera runtime permission grant failed"
    TEST_STATUS=1
  else
    CAMERA_PERMISSION_RESULT="$(adb shell pm check-permission android.permission.CAMERA in.shraddha.ai 0 2>&1 || true)"
    printf "Camera permission check: %s\n" "$CAMERA_PERMISSION_RESULT"
    if [[ "$CAMERA_PERMISSION_RESULT" != *"granted=true"* && "$CAMERA_PERMISSION_RESULT" != "granted" ]]; then
      echo "ERROR: camera runtime permission was not granted"
      adb shell dumpsys package in.shraddha.ai | grep -A8 -B4 "android.permission.CAMERA" || true
      TEST_STATUS=1
    fi
  fi
fi

if [ "$TEST_STATUS" -eq 0 ]; then
  ./gradlew :app:connectedDebugAndroidTest --no-daemon --stacktrace
  TEST_STATUS=$?
fi

if [ "$TEST_STATUS" -eq 0 ]; then
  bash .github/scripts/android-ci-smoke.sh
  TEST_STATUS=$?
fi

if [ "$TEST_STATUS" -ne 0 ]; then
  {
    echo "===== adb devices ====="
    timeout 15s adb devices -l || true
    echo "===== crash buffer ====="
    timeout 20s adb logcat -d -b crash -v threadtime || true
    echo "===== full logcat tail ====="
    timeout 30s adb logcat -d -b all -v threadtime || true
    echo "===== app process list ====="
    timeout 15s adb shell ps -A || true
    echo "===== app memory ====="
    timeout 20s adb shell dumpsys meminfo in.shraddha.ai || true
    echo "===== activity exit info ====="
    timeout 20s adb shell dumpsys activity exit-info in.shraddha.ai || true
    echo "===== camera service ====="
    timeout 20s adb shell dumpsys media.camera || true
    echo "===== guest memory ====="
    timeout 15s adb shell cat /proc/meminfo || true
  } > build/android-ui-capture/failure-diagnostics.txt 2>&1
  timeout 10s adb logcat -d -b all -v threadtime > build/android-ui-capture/instrumentation-logcat-tail.txt 2>&1 || true
fi

exit "$TEST_STATUS"
