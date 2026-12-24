#!/usr/bin/env bash
set -Eeuo pipefail

API_LEVEL="${1:-}"
IMAGE_FLAVOR="${2:-google_apis}"
AVD_NAME="${3:-shraddha-api${API_LEVEL}}"
MEMORY_MB="${4:-2048}"

if [[ ! "$API_LEVEL" =~ ^[0-9]{2,3}$ ]]; then
  echo "Usage: $0 <api-level> <google_apis|default> [avd-name] [memory-mb]" >&2
  exit 2
fi
if [[ ! "$IMAGE_FLAVOR" =~ ^(google_apis|default)$ ]]; then
  echo "Unsupported Android system-image flavor: $IMAGE_FLAVOR" >&2
  exit 2
fi
if [[ ! "$MEMORY_MB" =~ ^[0-9]{4,5}$ ]]; then
  echo "Emulator memory must be specified in MB (for example 2048)." >&2
  exit 2
fi

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
export ANDROID_HOME="$SDK_ROOT"
export ANDROID_SDK_ROOT="$SDK_ROOT"
SDKMANAGER="$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$SDKMANAGER" ]]; then
  SDKMANAGER="$(find "$SDK_ROOT/cmdline-tools" -type f -name sdkmanager -print 2>/dev/null | sort -V | tail -n 1)"
fi
if [[ -z "$SDKMANAGER" || ! -x "$SDKMANAGER" ]]; then
  echo "sdkmanager not found under $SDK_ROOT/cmdline-tools" >&2
  find "$SDK_ROOT" -maxdepth 4 -type f \( -name sdkmanager -o -name avdmanager \) -print || true
  exit 1
fi
TOOLS_BIN="$(dirname "$SDKMANAGER")"
AVDMANAGER="$TOOLS_BIN/avdmanager"
ADB="$SDK_ROOT/platform-tools/adb"
EMULATOR="$SDK_ROOT/emulator/emulator"
# sdkmanager/avdmanager must exist to bootstrap packages; adb and emulator
# are installed below and must not be required before that install step.
if [[ ! -x "$AVDMANAGER" ]]; then
  echo "Required Android SDK executable is missing: $AVDMANAGER" >&2
  exit 1
fi

# Keep the emulator setup compatible with current Ubuntu hosted images.
if ! ldconfig -p 2>/dev/null | grep -F 'libpulse.so.0' >/dev/null; then
  sudo apt-get update
  sudo apt-get install -y --no-install-recommends libpulse0
fi

if [[ -n "${GITHUB_ENV:-}" ]]; then
  {
    echo "ANDROID_HOME=$SDK_ROOT"
    echo "ANDROID_SDK_ROOT=$SDK_ROOT"
  } >> "$GITHUB_ENV"
fi
if [[ -n "${GITHUB_PATH:-}" ]]; then
  {
    echo "$SDK_ROOT/platform-tools"
    echo "$SDK_ROOT/emulator"
    echo "$TOOLS_BIN"
  } >> "$GITHUB_PATH"
fi

"$SDKMANAGER" --version
LICENSE_LOG="${RUNNER_TEMP:-/tmp}/android-api-$API_LEVEL-licenses.log"
set +e
set +o pipefail
yes | timeout --signal=TERM --kill-after=10s 5m "$SDKMANAGER" --licenses >"$LICENSE_LOG" 2>&1
license_status=${PIPESTATUS[1]}
set -e
set -o pipefail
if [[ "$license_status" -ne 0 ]]; then
  cat "$LICENSE_LOG"
  echo "Android API $API_LEVEL SDK license acceptance failed (exit $license_status)" >&2
  exit "$license_status"
fi

IMAGE="system-images;android-$API_LEVEL;$IMAGE_FLAVOR;x86_64"
SDK_PACKAGES=("platform-tools" "emulator" "platforms;android-$API_LEVEL" "$IMAGE")
INSTALL_LOG="${RUNNER_TEMP:-/tmp}/android-api-$API_LEVEL-sdk-install.log"
set +e
timeout --signal=TERM --kill-after=30s 35m \
  "$SDKMANAGER" --install "${SDK_PACKAGES[@]}" >"$INSTALL_LOG" 2>&1
install_status=$?
set -e
if [[ "$install_status" -ne 0 ]]; then
  cat "$INSTALL_LOG"
  echo "Android API $API_LEVEL SDK package installation failed (exit $install_status)" >&2
  exit "$install_status"
fi
cat "$INSTALL_LOG"

for executable in "$ADB" "$EMULATOR"; do
  if [[ ! -x "$executable" ]]; then
    echo "Android SDK package installation did not provide required executable: $executable" >&2
    exit 1
  fi
done

# Keep AVD creation and emulator lookup on one explicit, stable directory.
AVD_HOME="${HOME}/.android/avd"
mkdir -p "$AVD_HOME"
export ANDROID_AVD_HOME="$AVD_HOME"
AVD_PATH="$AVD_HOME/$AVD_NAME.avd"
AVD_INI="$AVD_HOME/$AVD_NAME.ini"
AVD_CREATE_LOG="${RUNNER_TEMP:-/tmp}/android-api-$API_LEVEL-avd-create.log"
printf 'no\n' | "$AVDMANAGER" create avd --force -n "$AVD_NAME" -k "$IMAGE" -d pixel_2 -p "$AVD_PATH" >"$AVD_CREATE_LOG" 2>&1
cat "$AVD_CREATE_LOG"
if [[ ! -f "$AVD_INI" || ! -d "$AVD_PATH" ]]; then
  echo "AVD creation did not produce the expected AVD files." >&2
  "$AVDMANAGER" list avd || true
  exit 1
fi
if ! "$EMULATOR" -list-avds | grep -Fxq "$AVD_NAME"; then
  echo "Emulator cannot discover the newly created AVD." >&2
  "$EMULATOR" -list-avds || true
  exit 1
fi

EMULATOR_LOG="${RUNNER_TEMP:-/tmp}/emulator-api-$API_LEVEL.log"
# GitHub-hosted Ubuntu runners do not consistently expose /dev/kvm.
# Use hardware acceleration only when KVM is actually available; otherwise
# explicitly select QEMU software emulation instead of letting auto-detection fail.
EMULATOR_ACCEL=(-accel off)
if [[ -r /dev/kvm && -w /dev/kvm ]]; then
  EMULATOR_ACCEL=(-accel on)
  echo "KVM is available; using hardware-accelerated Android emulator."
else
  echo "KVM is unavailable; enabling QEMU TCG software CPU emulation (slower boot)."
  # Recent Android Emulator releases reject -accel off unless this explicit
  # opt-in is present. This is required on GitHub-hosted runners without KVM.
  export ANDROID_I_WANT_MY_TCG=yes
fi

"$EMULATOR" -avd "$AVD_NAME" "${EMULATOR_ACCEL[@]}" -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data -no-metrics -gpu swiftshader -camera-back emulated -camera-front emulated -cores 2 -memory "$MEMORY_MB" -partition-size 4096 >"$EMULATOR_LOG" 2>&1 &
echo "Started Android API $API_LEVEL emulator ($AVD_NAME, ${MEMORY_MB} MB RAM)."

"$ADB" start-server
if ! timeout 120s "$ADB" wait-for-device; then
  cat "$EMULATOR_LOG"
  echo "ADB did not detect Android API $API_LEVEL within 2 minutes" >&2
  exit 1
fi

# Wait for boot, user storage, PackageManager, ActivityManager and WindowManager.
bash .github/scripts/wait-for-android-emulator.sh
echo "Android API $API_LEVEL emulator is ready for Gradle/instrumentation work."