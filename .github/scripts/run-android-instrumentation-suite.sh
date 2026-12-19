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

echo "Capturing production UI before instrumentation so failures cannot suppress visual evidence."
UI_ARTIFACT_DIR="${RUNNER_TEMP:-/tmp}/shraddha-ui-qa-api-$API_LEVEL"
UI_CAPTURE_STATUS=0
mkdir -p "$UI_ARTIFACT_DIR"

wait_for_app() {
  for attempt in 1 2 3 4 5 6 7 8; do
    if "$ADB" -s "$SERIAL" shell pidof in.shraddha.ai | grep -q '[0-9]'; then
      sleep 5
      return 0
    fi
    sleep 3
  done
  return 1
}

capture_ui_state() {
  local label="$1"
  echo "Capturing UI state: $label"
  "$ADB" -s "$SERIAL" shell am force-stop in.shraddha.ai
  "$ADB" -s "$SERIAL" shell monkey -p in.shraddha.ai 1 >/dev/null
  if ! wait_for_app; then
    echo "Shraddha AI did not remain running for UI profile $label." >&2
    return 1
  fi
  # Wait for Compose onboarding content, not merely the Android process/splash screen.
  local ready=0
  for attempt in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
    "$ADB" -s "$SERIAL" shell uiautomator dump /sdcard/shraddha-ui-ready.xml >/dev/null 2>&1 || true
    if "$ADB" -s "$SERIAL" shell cat /sdcard/shraddha-ui-ready.xml 2>/dev/null | grep -q 'text="Next"'; then
      ready=1
      break
    fi
    sleep 2
  done
  if [[ "$ready" -ne 1 ]]; then
    echo "Onboarding content did not become accessible for UI profile $label." >&2
    return 1
  fi
  sleep 2
  "$ADB" -s "$SERIAL" exec-out screencap -p > "$UI_ARTIFACT_DIR/$label.png"
  "$ADB" -s "$SERIAL" shell uiautomator dump /sdcard/shraddha-ui.xml >/dev/null
  "$ADB" -s "$SERIAL" pull /sdcard/shraddha-ui.xml "$UI_ARTIFACT_DIR/$label.xml" >/dev/null
}

# Reuse the single APK already built for this workflow on both API levels.
if {
  capture_ui_state "default"
  "$ADB" -s "$SERIAL" shell wm size 360x800
  capture_ui_state "compact-360x800"
  "$ADB" -s "$SERIAL" shell wm size 320x720
  "$ADB" -s "$SERIAL" shell settings put system font_scale 1.30
  capture_ui_state "small-screen-large-font"
}; then
  :
else
  UI_CAPTURE_STATUS=$?
  echo "UI capture failed on API $API_LEVEL; instrumentation will still run." >&2
fi
# Restore emulator display settings before instrumentation starts.
"$ADB" -s "$SERIAL" shell settings put system font_scale 1.0
"$ADB" -s "$SERIAL" shell wm size reset
echo "UI capture phase finished for API $API_LEVEL (status=$UI_CAPTURE_STATUS)."

if [[ "$UI_CAPTURE_STATUS" -ne 0 ]]; then
  echo "Android API $API_LEVEL UI capture failed; inspect partial evidence before accepting this run." >&2
fi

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

if [[ "$UI_CAPTURE_STATUS" -ne 0 ]]; then
  exit "$UI_CAPTURE_STATUS"
fi


