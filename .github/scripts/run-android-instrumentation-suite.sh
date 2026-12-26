#!/usr/bin/env bash
set -Eeuo pipefail

API_LEVEL="${1:-}"
if [[ ! "$API_LEVEL" =~ ^(34|35)$ ]]; then
  echo "Usage: $0 <34|35>" >&2
  exit 2
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
ADB="$SDK_ROOT/platform-tools/adb"
if [[ ! -x "$ADB" ]]; then ADB="$(command -v adb || true)"; fi
if [[ -z "$ADB" || ! -x "$ADB" ]]; then
  echo "Android Debug Bridge executable was not found." >&2
  exit 2
fi

SERIAL_FILE="${RUNNER_TEMP:-/tmp}/shraddha-emulator-serial"
if [[ ! -s "$SERIAL_FILE" ]]; then
  echo "Readiness probe did not publish a verified emulator serial." >&2
  "$ADB" devices -l || true
  exit 1
fi
SERIAL="$(tr -d '\r\n' < "$SERIAL_FILE")"
if [[ ! "$SERIAL" =~ ^emulator-[0-9]+$ ]] ||
   [[ "$("$ADB" -s "$SERIAL" get-state 2>/dev/null || true)" != "device" ]]; then
  echo "Verified Android API $API_LEVEL emulator is no longer connected." >&2
  "$ADB" devices -l || true
  exit 1
fi
export ANDROID_SERIAL="$SERIAL"

CONNECTED_API_LEVEL="$("$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')"
if [[ "$CONNECTED_API_LEVEL" != "$API_LEVEL" ]]; then
  echo "Requested Android API $API_LEVEL but connected emulator reports API $CONNECTED_API_LEVEL." >&2
  exit 1
fi

APP_APK="app/build/outputs/apk/debug/app-debug.apk"
TEST_APK="app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
for apk in "$APP_APK" "$TEST_APK"; do
  if [[ ! -s "$apk" ]]; then
    echo "Required prebuilt APK is missing or empty: $apk" >&2
    exit 1
  fi
done

INSTRUMENTATION_LOG="${RUNNER_TEMP:-/tmp}/android-api-$API_LEVEL-instrumentation.log"
LOGCAT_LOG="${RUNNER_TEMP:-/tmp}/android-api-$API_LEVEL-logcat.log"
dump_diagnostics() {
  "$ADB" devices -l || true
  "$ADB" -s "$SERIAL" logcat -d -t 1500 >"$LOGCAT_LOG" 2>&1 || true
  cat "$LOGCAT_LOG" 2>/dev/null || true
}
trap 'status=$?; if (( status != 0 )); then dump_diagnostics; fi' EXIT

echo "Installing the shared build artifacts on verified emulator $SERIAL."
"$ADB" -s "$SERIAL" install --no-streaming -r "$APP_APK"
"$ADB" -s "$SERIAL" install --no-streaming -r "$TEST_APK"

echo "Running the complete Android instrumentation suite on API $API_LEVEL."
set +e
timeout --signal=TERM --kill-after=30s 45m \
  "$ADB" -s "$SERIAL" shell am instrument -w -r \
  in.shraddha.ai.test/in.shraddha.ai.test.SandboxOnlyAndroidJUnitRunner \
  >"$INSTRUMENTATION_LOG" 2>&1
instrumentation_status=$?
set -e
cat "$INSTRUMENTATION_LOG"

if [[ "$instrumentation_status" -ne 0 ]]; then
  echo "Android API $API_LEVEL instrumentation failed (exit $instrumentation_status)." >&2
  exit "$instrumentation_status"
fi
if ! grep -Eq "INSTRUMENTATION_CODE: -1" "$INSTRUMENTATION_LOG" ||
   ! grep -Eq "OK \\([1-9][0-9]* tests?\\)" "$INSTRUMENTATION_LOG" ||
   grep -Eq "FAILURES!!!|INSTRUMENTATION_CODE: [^ -]" "$INSTRUMENTATION_LOG"; then
  echo "Android API $API_LEVEL instrumentation did not report a clean, non-empty test run." >&2
  exit 1
fi

echo "Launching the production debug APK after instrumentation."
"$ADB" -s "$SERIAL" shell monkey -p in.shraddha.ai 1
for attempt in 1 2 3 4 5 6; do
  if "$ADB" -s "$SERIAL" shell pidof in.shraddha.ai | grep -q '[0-9]'; then
    echo "Shraddha AI main process is running on API $API_LEVEL."
    SCREENSHOT_DIR="${RUNNER_TEMP:-/tmp}/shraddha-api-$API_LEVEL-screenshots"
    SCREENSHOT_PATH="$SCREENSHOT_DIR/shraddha-api-$API_LEVEL-home.png"
    mkdir -p "$SCREENSHOT_DIR"
    "$ADB" -s "$SERIAL" shell input keyevent KEYCODE_WAKEUP
    "$ADB" -s "$SERIAL" shell wm dismiss-keyguard || true
    sleep 3
    "$ADB" -s "$SERIAL" exec-out screencap -p > "$SCREENSHOT_PATH"
    if [[ ! -s "$SCREENSHOT_PATH" ]] || ! file "$SCREENSHOT_PATH" | grep -q 'PNG image'; then
      echo "API $API_LEVEL screenshot capture failed or produced an invalid PNG." >&2
      exit 1
    fi
    echo "Captured API $API_LEVEL app screen: $SCREENSHOT_PATH"
    exit 0
  fi
  sleep 5
done

echo "Shraddha AI did not remain running after launch on API $API_LEVEL." >&2
exit 1
