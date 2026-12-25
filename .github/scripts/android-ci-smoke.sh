#!/usr/bin/env bash
set -Eeuo pipefail

# Readiness probe discovers the real emulator serial and writes it only after
# ADB, Android boot, user storage and core system services are ready.
bash .github/scripts/wait-for-android-emulator.sh

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
ADB="$SDK_ROOT/platform-tools/adb"
if [[ ! -x "$ADB" ]]; then ADB="$(command -v adb || true)"; fi
if [[ -z "$ADB" || ! -x "$ADB" ]]; then
  echo "ERROR: Android Debug Bridge executable was not found."
  exit 2
fi

SERIAL_FILE="${RUNNER_TEMP:-/tmp}/shraddha-emulator-serial"
if [[ ! -s "$SERIAL_FILE" ]]; then
  echo "ERROR: readiness probe did not publish a verified emulator serial."
  "$ADB" devices -l || true
  exit 1
fi
SERIAL="$(tr -d '\r\n' < "$SERIAL_FILE")"
if [[ ! "$SERIAL" =~ ^emulator-[0-9]+$ ]]; then
  echo "ERROR: readiness probe returned an invalid emulator serial: '$SERIAL'."
  exit 1
fi
if [[ "$("$ADB" -s "$SERIAL" get-state 2>/dev/null || true)" != device ]]; then
  echo "ERROR: verified emulator '$SERIAL' disconnected before APK installation."
  "$ADB" devices -l || true
  exit 1
fi

# Pin all tools to the exact device discovered by the readiness probe.
export ANDROID_SERIAL="$SERIAL"
echo "Using verified Android emulator: $ANDROID_SERIAL"

CAPTURE_DIR="build/android-ui-capture"
mkdir -p "$CAPTURE_DIR"
echo "Emulator serial: $ANDROID_SERIAL" > "$CAPTURE_DIR/device-info.txt"
"$ADB" -s "$SERIAL" shell wm size >> "$CAPTURE_DIR/device-info.txt" 2>&1 || true
"$ADB" -s "$SERIAL" shell wm density >> "$CAPTURE_DIR/device-info.txt" 2>&1 || true

dump_diagnostics() {
  echo "===== ADB devices ====="
  "$ADB" devices -l || true
  echo "===== Emulator logcat ====="
  "$ADB" -s "$SERIAL" logcat -d -t 600 || true
}
trap 'status=$?; if (( status != 0 )); then dump_diagnostics; fi' EXIT

APK_PATH="app/build/outputs/apk/debug/app-universal-debug.apk"
if [[ ! -f "$APK_PATH" ]]; then APK_PATH="app/build/outputs/apk/debug/app-debug.apk"; fi
if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: universal debug APK was not generated."
  find app/build/outputs/apk/debug -maxdepth 1 -type f -name '*.apk' -print || true
  exit 1
fi

echo "Installing universal debug APK: $APK_PATH"
install_ok=false
for attempt in 1 2 3 4 5; do
  echo "APK install attempt $attempt/5 on $SERIAL"
  if [[ "$("$ADB" -s "$SERIAL" get-state 2>/dev/null || true)" != device ]]; then
    echo "ERROR: emulator '$SERIAL' disconnected during install."
    "$ADB" devices -l || true
    exit 1
  fi
  if timeout 180 "$ADB" -s "$SERIAL" install --no-streaming -r "$APK_PATH"; then
    install_ok=true
    break
  fi
  "$ADB" reconnect offline >/dev/null 2>&1 || true
  sleep 10
done
if [[ "$install_ok" != true ]]; then
  echo "ERROR: APK could not be installed after 5 attempts."
  exit 1
fi

"$ADB" -s "$SERIAL" shell monkey -p in.shraddha.ai 1
for attempt in 1 2 3 4 5 6; do
  if "$ADB" -s "$SERIAL" shell pidof in.shraddha.ai | grep -q '[0-9]'; then
    echo "Shraddha AI process is running."
    # Capture evidence from the same installed APK and emulator session.
    sleep 8
    # Preserve first-run onboarding evidence, then enter the actual app Home.
    "$ADB" -s "$SERIAL" shell uiautomator dump /sdcard/shraddha-onboarding.xml >/dev/null 2>&1 || true
    "$ADB" -s "$SERIAL" pull /sdcard/shraddha-onboarding.xml "$CAPTURE_DIR/onboarding-hierarchy.xml" >/dev/null 2>&1 || true
    "$ADB" -s "$SERIAL" exec-out screencap -p > "$CAPTURE_DIR/onboarding-screen.png"
    # Tap an accessible UI node using its live UIAutomator bounds, not device-specific coordinates.
    tap_accessible_node() {
      local hierarchy="$1" label="$2"
      local point
      point="$(python3 - "$hierarchy" "$label" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
needle = " ".join(sys.argv[2].split())
for node in root.iter("node"):
    text = " ".join(node.attrib.get("text", "").split())
    description = " ".join(node.attrib.get("content-desc", "").split())
    if text == needle or description == needle:
        m = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print(f"{(x1+x2)//2} {(y1+y2)//2}")
            raise SystemExit(0)
raise SystemExit(1)
PY
)" || { echo "ERROR: accessible UI node '$label' not found in $hierarchy"; return 1; }
      read -r x y <<< "$point"
      echo "Tapping '$label' at live bounds center ($x,$y)"
      "$ADB" -s "$SERIAL" shell input tap "$x" "$y"
    }
    capture_page() {
      local name="$1"
      sleep 3
      "$ADB" -s "$SERIAL" shell uiautomator dump "/sdcard/shraddha-$name.xml" >/dev/null 2>&1 || true
      "$ADB" -s "$SERIAL" pull "/sdcard/shraddha-$name.xml" "$CAPTURE_DIR/$name-hierarchy.xml" >/dev/null 2>&1 || true
      "$ADB" -s "$SERIAL" exec-out screencap -p > "$CAPTURE_DIR/$name-screen.png"
    }

    # Onboarding labels follow the app language; support both legacy English and Hindi.
    if grep -Eq 'text="(Skip|छोड़ें)"|content-desc="(Skip|छोड़ें)"' "$CAPTURE_DIR/onboarding-hierarchy.xml" 2>/dev/null; then
      if grep -Eq 'text="छोड़ें"|content-desc="छोड़ें"' "$CAPTURE_DIR/onboarding-hierarchy.xml"; then
        tap_accessible_node "$CAPTURE_DIR/onboarding-hierarchy.xml" "छोड़ें"
      else
        tap_accessible_node "$CAPTURE_DIR/onboarding-hierarchy.xml" "Skip"
      fi
      sleep 6
    fi
    "$ADB" -s "$SERIAL" shell dumpsys activity activities > "$CAPTURE_DIR/activity-state.txt" 2>&1 || true
    capture_page "home"
    if grep -Eq 'text="(Skip|छोड़ें)"|content-desc="(Skip|छोड़ें)"' "$CAPTURE_DIR/home-hierarchy.xml" 2>/dev/null; then
      echo "ERROR: onboarding Skip/छोड़ें action did not navigate to Home."
      exit 1
    fi

    # Capture the primary destinations from the same installed build and emulator.
    for page in Assistant Experts More; do
      tap_accessible_node "$CAPTURE_DIR/home-hierarchy.xml" "$page"
      capture_page "$(printf '%s' "$page" | tr '[:upper:]' '[:lower:]')"
    done
    tap_accessible_node "$CAPTURE_DIR/home-hierarchy.xml" "Home"
    capture_page "home-return"
    tap_accessible_node "$CAPTURE_DIR/home-hierarchy.xml" "सेटिंग्स"
    capture_page "settings"

    # Capture secondary Settings destinations using live accessibility bounds.
    tap_accessible_node "$CAPTURE_DIR/settings-hierarchy.xml" "मित्र"
    capture_page "profile"
    "$ADB" -s "$SERIAL" shell input keyevent 4
    capture_page "settings-current"

    scroll_settings_until() {
      local label="$1" direction="${2:-down}" attempt
      for attempt in 1 2 3 4 5; do
        if python3 - "$CAPTURE_DIR/settings-current-hierarchy.xml" "$label" <<'PY'
import sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except (OSError, ET.ParseError):
    raise SystemExit(1)
needle = sys.argv[2].strip()
raise SystemExit(0 if any(
    node.attrib.get("text", "").strip() == needle
    or node.attrib.get("content-desc", "").strip() == needle
    for node in root.iter("node")
) else 1)
PY
        then
          return 0
        fi
        if [[ "$direction" == "down" ]]; then
          "$ADB" -s "$SERIAL" shell input swipe 540 1450 540 650 450
        else
          "$ADB" -s "$SERIAL" shell input swipe 540 650 540 1450 450
        fi
        capture_page "settings-current"
      done
      echo "ERROR: Settings section '$label' was not found after scrolling."
      return 1
    }
    scroll_settings_until "गोपनीयता और सुरक्षा"
    tap_accessible_node "$CAPTURE_DIR/settings-current-hierarchy.xml" "गोपनीयता और सुरक्षा"
    capture_page "settings-privacy-expanded"
    # Expanded Settings content continues below the viewport. Scroll the
    # Settings container before looking for the nested Privacy Center action.
    "$ADB" -s "$SERIAL" shell input swipe 540 1480 540 650 450
    capture_page "settings-privacy-expanded"
    tap_accessible_node "$CAPTURE_DIR/settings-privacy-expanded-hierarchy.xml" "गोपनीयता केंद्र"
    capture_page "privacy"
    "$ADB" -s "$SERIAL" shell input keyevent 4
    capture_page "settings-current"

    scroll_settings_until "ऐप की जानकारी और सहायता"
    tap_accessible_node "$CAPTURE_DIR/settings-current-hierarchy.xml" "ऐप की जानकारी और सहायता"
    capture_page "settings-about-expanded"
    # The About entry is nested inside the expanded Settings card and can
    # sit below the viewport on smaller devices. Scroll before resolving it.
    "$ADB" -s "$SERIAL" shell input swipe 540 1480 540 650 450
    capture_page "settings-about-expanded"
    tap_accessible_node "$CAPTURE_DIR/settings-about-expanded-hierarchy.xml" "Shraddha AI के बारे में"
    capture_page "about"

    # About is opened from the Settings destination; return through Settings
    # to the Home tab before resolving Home's live navigation bounds.
    "$ADB" -s "$SERIAL" shell input keyevent 4
    "$ADB" -s "$SERIAL" shell input keyevent 4
    capture_page "home-after-settings"
    # Capture Voice and Library from their real in-app entry points as well.
    tap_accessible_node "$CAPTURE_DIR/home-after-settings-hierarchy.xml" "More"
    capture_page "quick-actions"

    # The More destination is a long, scrollable list. Capture its lower
    # content as well; a single top-of-screen screenshot falsely makes the
    # last card look clipped and never verifies the secondary tools.
    scroll_more_page() {
      local direction="$1"
      if [[ "$direction" == "down" ]]; then
        "$ADB" -s "$SERIAL" shell input swipe 540 1480 540 620 450
      else
        "$ADB" -s "$SERIAL" shell input swipe 540 620 540 1480 450
      fi
      sleep 1
    }
    for index in 1 2 3; do
      scroll_more_page down
      capture_page "quick-actions-scroll-$index"
    done
    # Return to the top so the existing accessible Voice Packs tap remains
    # deterministic and uses a fresh hierarchy from the initial viewport.
    for index in 1 2 3; do scroll_more_page up; done
    capture_page "quick-actions-top"
    tap_accessible_node "$CAPTURE_DIR/quick-actions-top-hierarchy.xml" "ऑफ़लाइन आवाज़ पैक"
    capture_page "voice-library"
    "$ADB" -s "$SERIAL" shell input keyevent 4
    capture_page "quick-actions-return"
    tap_accessible_node "$CAPTURE_DIR/quick-actions-return-hierarchy.xml" "AI लाइब्रेरी और डाउनलोड"
    capture_page "plugin-library"
    "$ADB" -s "$SERIAL" shell input keyevent 4
    capture_page "quick-actions-data-vault-top"
    # Data Vault lives under the collapsed "अन्य सुविधाएँ" group. Expand
    # that group first, then scroll the expanded list until its real action
    # is present in the live accessibility hierarchy.
    for index in 1 2 3; do scroll_more_page down; capture_page "quick-actions-data-vault-scroll-$index"; done
    tap_accessible_node "$CAPTURE_DIR/quick-actions-data-vault-scroll-3-hierarchy.xml" "अन्य सुविधाएँ  ▼"
    capture_page "quick-actions-data-vault-expanded"
    data_vault_found=false
    for index in 1 2 3 4 5 6; do
      if grep -Eq 'text="यादें और बैकअप"|content-desc="यादें और बैकअप"' "$CAPTURE_DIR/quick-actions-data-vault-expanded-hierarchy.xml"; then
        data_vault_found=true
        break
      fi
      scroll_more_page down
      capture_page "quick-actions-data-vault-expanded"
    done
    if [[ "$data_vault_found" != true ]]; then
      echo "ERROR: Data Vault action did not appear after expanding More > अन्य सुविधाएँ."
      exit 1
    fi
    tap_accessible_node "$CAPTURE_DIR/quick-actions-data-vault-expanded-hierarchy.xml" "यादें और बैकअप"
    capture_page "data-vault"
    echo "Captured Home, Assistant, Experts, More, Settings, Profile, Privacy, About, Voice Library, Plugin Library and Data Vault screenshots with UI hierarchies."
    exit 0
  fi
  sleep 5
done
echo "ERROR: Shraddha AI process did not remain running after launch."
exit 1
