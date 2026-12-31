#!/usr/bin/env bash

set -euo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

fail() {
  echo "$*" >&2
  exit 1
}

require_command() {
  command -v "$1" >/dev/null 2>&1 || fail "Missing required command: $1"
}

choose() {
  local title="$1" default="$2" answer index=1
  shift 2
  (( $# > 0 )) || fail "No available devices. Connect a device or create an emulator/simulator first."
  printf '\n%s\n' "$title"
  for answer in "$@"; do
    printf '%d) %s\n' "$index" "$answer"
    index=$((index + 1))
  done
  while true; do
    printf 'Selection [1-%d, default %d]: ' "$#" "$default"
    if [[ -t 0 && $# -lt 10 ]]; then
      read -r -n 1 answer || fail "Selection cancelled."
      printf '\n'
    else
      read -r answer || fail "Selection cancelled."
    fi
    answer="${answer:-$default}"
    if [[ "$answer" =~ ^[0-9]{1,3}$ ]] && (( 10#$answer >= 1 && 10#$answer <= $# )); then
      SELECTION=$((10#$answer - 1))
      return
    fi
    echo "Invalid selection."
  done
}

choose_target() {
  local kind identifier label select_first="${2:-false}"
  TARGET_KINDS=()
  TARGET_IDS=()
  TARGET_LABELS=()
  [[ -s "$WORK_DIR/targets" ]] || fail "No available devices. Connect a device or create an emulator/simulator first."
  while IFS=$'\t' read -r kind identifier label; do
    TARGET_KINDS+=("$kind")
    TARGET_IDS+=("$identifier")
    TARGET_LABELS+=("$label")
  done < "$WORK_DIR/targets"
  if [[ "$select_first" == true || ( "$select_first" == single && ${#TARGET_IDS[@]} == 1 ) ]]; then
    SELECTION=0
    echo "Using ${TARGET_LABELS[$SELECTION]}"
  else
    choose "${1:-Which device should run Storymile?}" 1 "${TARGET_LABELS[@]}"
  fi
  TARGET_KIND="${TARGET_KINDS[$SELECTION]}"
  TARGET_ID="${TARGET_IDS[$SELECTION]}"
}

find_android_tool() {
  local name="$1" relative="$2" sdk
  if command -v "$name" >/dev/null 2>&1; then
    command -v "$name"
    return
  fi
  for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" \
    "$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null || true)" \
    "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [[ -n "$sdk" && -x "$sdk/$relative" ]]; then
      printf '%s\n' "$sdk/$relative"
      return
    fi
  done
  return 1
}

find_running_avd() {
  local serial state details name
  "$ADB" devices > "$WORK_DIR/adb-devices"
  while read -r serial state details; do
    if [[ "$serial" == emulator-* && "$state" == device ]]; then
      name="$("$ADB" -s "$serial" emu avd name 2>/dev/null | sed -n '1{s/\r$//;p;}')"
      if [[ "$name" == "$TARGET_ID" ]]; then
        ANDROID_SERIAL_ID="$serial"
        return 0
      fi
    fi
  done < "$WORK_DIR/adb-devices"
  return 1
}

has_android_auto() {
  local version
  # An updated phone can list the original stub after the active package.
  version="$("$ADB" -s "$1" shell dumpsys package com.google.android.projection.gearhead </dev/null |
    awk -F= '/versionName=/ && !version {version=$2} END {print version}')" || return 1
  [[ -n "$version" && "$version" != *stub* ]]
}

prepare_android() {
  local target_filter="${1:-all}" select_first="${2:-false}" physical_only=false
  if [[ "$target_filter" == device || "$target_filter" == auto ]]; then
    physical_only=true
  fi
  ADB="$(find_android_tool adb platform-tools/adb)" || fail "Install Android SDK platform-tools and set ANDROID_HOME."
  EMULATOR="$(find_android_tool emulator emulator/emulator || true)"
  local serial state details name avd
  : > "$WORK_DIR/targets"
  : > "$WORK_DIR/running-avds"
  "$ADB" devices -l > "$WORK_DIR/adb-devices"
  while read -r serial state details; do
    [[ -n "$serial" && "$serial" != List ]] || continue
    [[ "$target_filter" != emulator || "$serial" == emulator-* ]] || continue
    [[ "$physical_only" == false || "$serial" != emulator-* ]] || continue
    if [[ "$state" != device ]]; then
      echo "Skipping $serial ($state). Unlock the device and authorize USB debugging if needed." >&2
      continue
    fi
    if [[ "$target_filter" == auto ]] && ! has_android_auto "$serial"; then
      echo "Skipping $serial. Install or update Android Auto on the phone." >&2
      continue
    fi
    if [[ "$serial" == emulator-* ]]; then
      name="$("$ADB" -s "$serial" emu avd name | sed -n '1{s/\r$//;p;}')"
      printf '%s\n' "$name" >> "$WORK_DIR/running-avds"
      printf 'device\t%s\t%s — running emulator (%s)\n' "$serial" "$name" "$serial" >> "$WORK_DIR/targets"
    else
      name="$("$ADB" -s "$serial" shell getprop ro.product.model </dev/null | tr -d '\r')"
      printf 'device\t%s\t%s — connected device (%s)\n' "$serial" "$name" "$serial" >> "$WORK_DIR/targets"
    fi
  done < "$WORK_DIR/adb-devices"
  if [[ "$physical_only" == false && -n "$EMULATOR" ]]; then
    "$EMULATOR" -list-avds > "$WORK_DIR/avds"
    while IFS= read -r avd; do
      avd="${avd%$'\r'}"
      [[ -n "$avd" ]] || continue
      if ! grep -Fxq -- "$avd" "$WORK_DIR/running-avds"; then
        printf 'avd\t%s\t%s — start emulator\n' "$avd" "$avd" >> "$WORK_DIR/targets"
      fi
    done < "$WORK_DIR/avds"
  fi
  if [[ "$target_filter" == auto ]]; then
    [[ -s "$WORK_DIR/targets" ]] || fail "Connect a phone with Android Auto and authorize USB debugging."
    choose_target "Which phone should run Android Auto?" single
  elif [[ "$target_filter" == emulator ]]; then
    [[ -s "$WORK_DIR/targets" ]] || fail "No available Android emulators. Create an AVD in Android Studio first."
    choose_target "Which emulator should run Storymile?" "$select_first"
  else
    if [[ "$target_filter" == device ]]; then
      [[ -s "$WORK_DIR/targets" ]] || fail "No available Android physical devices. Connect a device and authorize USB debugging first."
    fi
    choose_target "Which device should run Storymile?" "$select_first"
  fi
  ANDROID_SERIAL_ID="$TARGET_ID"
  if [[ "$TARGET_KIND" == avd ]]; then
    echo "Starting $TARGET_ID..."
    mkdir -p "$ROOT_DIR/build/run"
    nohup "$EMULATOR" -avd "$TARGET_ID" -gpu host > "$ROOT_DIR/build/run/android-emulator.log" 2>&1 < /dev/null &
    ANDROID_EMULATOR_PID=$!
  fi
}

wait_for_android() {
  local deadline booted
  if [[ "$TARGET_KIND" == avd ]]; then
    deadline=$((SECONDS + 180))
    until find_running_avd; do
      kill -0 "$ANDROID_EMULATOR_PID" 2>/dev/null || fail "Emulator exited. See build/run/android-emulator.log."
      (( SECONDS < deadline )) || fail "Emulator connection timed out. See build/run/android-emulator.log."
      sleep 2
    done
  fi
  echo "Waiting for Android on $ANDROID_SERIAL_ID..."
  deadline=$((SECONDS + 180))
  while true; do
    booted="$("$ADB" -s "$ANDROID_SERIAL_ID" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
    [[ "$booted" == 1 ]] && break
    (( SECONDS < deadline )) || fail "Android did not finish booting within three minutes."
    sleep 2
  done
}

install_android_apk() {
  local app_id="$1" apk="$2" install_status
  if "$ADB" -s "$ANDROID_SERIAL_ID" install -r "$apk" 2>&1 | tee "$WORK_DIR/android-install"; then
    return 0
  else
    install_status=$?
  fi
  grep -q 'INSTALL_FAILED_VERSION_DOWNGRADE' "$WORK_DIR/android-install" || return "$install_status"

  echo "Newer app version installed. Retrying with downgrade enabled..."
  if "$ADB" -s "$ANDROID_SERIAL_ID" install -r -d "$apk" 2>&1 | tee "$WORK_DIR/android-install"; then
    return 0
  else
    install_status=$?
  fi
  grep -Eqi 'INSTALL_FAILED_VERSION_DOWNGRADE|(unknown|unrecognized|unsupported|invalid) (option|argument).*-d' \
    "$WORK_DIR/android-install" || return "$install_status"

  echo "Downgrade is not supported. Uninstalling $app_id and deleting its app data before reinstalling..."
  "$ADB" -s "$ANDROID_SERIAL_ID" uninstall "$app_id"
  "$ADB" -s "$ANDROID_SERIAL_ID" install "$apk"
}

launch_head_unit() {
  echo "To enable Android Auto developer mode, tap Version and permission info 10 times on the phone."
  echo "In Android Auto developer settings, enable Unknown sources."
  echo "In the Android Auto settings menu, select Start head unit server."
  if [[ -t 0 ]]; then
    read -r -p "Press Return when the server is running. " || fail "Launch cancelled."
  fi
  # Allocate a free local port so another device's forwarding rule stays intact.
  DHU_PORT="$("$ADB" -s "$ANDROID_SERIAL_ID" forward tcp:0 tcp:5277)"
  [[ "$DHU_PORT" =~ ^[0-9]+$ ]] || fail "ADB did not return a forwarded port."
  # The DHU looks for configuration and voice samples relative to its working directory.
  (cd "$(dirname "$1")" && ./desktop-head-unit "--adb=127.0.0.1:$DHU_PORT")
}

run_android() {
  local target_filter="${1:-all}" select_first="${2:-false}" build_type=Debug dhu=""
  require_command python3
  if [[ "$target_filter" == auto ]]; then
    dhu="$(find_android_tool desktop-head-unit extras/google/auto/desktop-head-unit)" \
      || fail "Install Android Auto Desktop Head Unit Emulator in Android Studio's SDK Manager."
  fi
  prepare_android "$target_filter" "$select_first"
  if [[ "$select_first" == false && -z "$dhu" ]]; then
    choose "Which Android build should be installed?" 1 Debug Release
    [[ "$SELECTION" == 0 ]] || build_type=Release
  fi
  ./gradlew --quiet ":app:android:assemble$build_type"
  wait_for_android
  python3 - "$ROOT_DIR" "$build_type" > "$WORK_DIR/apk" <<'PY'
import json
import pathlib
import sys

variant = sys.argv[2].lower()
directory = pathlib.Path(sys.argv[1]) / "app/android/build/outputs/apk" / variant
metadata = json.loads((directory / "output-metadata.json").read_text())
apks = metadata["elements"]
if len(apks) != 1:
    sys.exit(f"Expected one {variant} APK; split APKs need a matching device configuration.")
print(metadata["applicationId"])
print(directory / apks[0]["outputFile"])
PY
  local app_id apk activity
  { read -r app_id; read -r apk; } < "$WORK_DIR/apk"
  if [[ -n "$dhu" ]]; then
    # Keep the phone's library if installation fails. Skip the uninstall fallback.
    "$ADB" -s "$ANDROID_SERIAL_ID" install -r "$apk"
  else
    install_android_apk "$app_id" "$apk"
    activity="$("$ADB" -s "$ANDROID_SERIAL_ID" shell cmd package resolve-activity --brief \
      -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app_id" | tr -d '\r' | tail -n 1)"
    [[ "$activity" == */* ]] || fail "Could not resolve the launcher activity for $app_id."
  fi
  if [[ "$FRESH" == true ]]; then
    echo "Clearing $app_id on $ANDROID_SERIAL_ID..."
    # Clear after installation so the launch starts without any restored app data.
    "$ADB" -s "$ANDROID_SERIAL_ID" shell pm clear --user current "$app_id" | tr -d '\r' | grep -Fxq Success \
      || fail "Could not clear $app_id on $ANDROID_SERIAL_ID."
  fi
  if [[ -n "$dhu" ]]; then
    # Let the car connect to the media service without starting the phone activity.
    launch_head_unit "$dhu"
    return
  fi
  "$ADB" -s "$ANDROID_SERIAL_ID" shell am start -W -S -n "$activity" | tee "$WORK_DIR/android-launch"
  grep -q '^Status: ok' "$WORK_DIR/android-launch" || fail "Android did not report a successful launch."
}

run_android_release_tests() {
  local test_status
  prepare_android emulator
  wait_for_android
  if ANDROID_SERIAL="$ANDROID_SERIAL_ID" \
    ./gradlew --quiet :app:android-blackbox-test:connectedReleaseAndroidTest; then
    echo "✅ Android release tests passed."
  else
    test_status=$?
    echo "❌ Android release tests failed (exit code $test_status)." >&2
    return "$test_status"
  fi
}

clear_desktop_data() {
  local home_dir="${HOME:?}" cache_dir
  # Match DesktopStoragePlatform's storage and cache roots.
  case "$(uname -s)" in
    Darwin) cache_dir="$home_dir/Library/Caches/Storymile" ;;
    Linux)
      cache_dir="$home_dir/.cache"
      if [[ "${XDG_CACHE_HOME:-}" == /* ]]; then
        cache_dir="$XDG_CACHE_HOME"
      fi
      cache_dir="$cache_dir/storymile"
      ;;
    CYGWIN*|MINGW*|MSYS*)
      cache_dir="$home_dir/AppData/Local"
      case "${LOCALAPPDATA:-}" in
        [a-zA-Z]:[\\/]*|\\\\*) cache_dir="$(cygpath -u "$LOCALAPPDATA")" ;;
      esac
      cache_dir="$cache_dir/Storymile/Cache"
      ;;
    *) fail "Cannot find the Storymile cache directory on this Desktop platform." ;;
  esac
  echo "Clearing Desktop storage and cache..."
  rm -rf -- "$home_dir/.storymile/storage" "$cache_dir/storage"
}

run_desktop() {
  if [[ $# == 0 ]]; then
    local sizes=(phone tablet desktop)
    choose "Which Desktop window size?" 1 "Phone (480 × 840)" "Tablet (1100 × 760)" "Desktop (1440 × 900)"
    set -- :app:desktop:hotRunDesktop --auto --args="--window-size=${sizes[$SELECTION]}"
  fi
  if [[ "$FRESH" == true ]]; then
    clear_desktop_data
  fi
  ./gradlew --quiet "$@"
}

run_desktop_tests() {
  local test_status
  if ./gradlew --quiet :app:desktop:desktopTest; then
    echo "✅ Desktop instrumented tests passed."
  else
    test_status=$?
    echo "❌ Desktop instrumented tests failed (exit code $test_status)." >&2
    return "$test_status"
  fi
}

run_web_tests() {
  local test_status
  require_command node
  require_command npm
  require_command npx
  require_command python3
  if ./gradlew --quiet -Pstorymile.enableWasm=true --no-isolated-projects :app:web:wasmJsBrowserDistribution && (
    cd "$ROOT_DIR/app/web/e2e" &&
    npm ci &&
    npx playwright install --with-deps chromium &&
    npm test
  ); then
    echo "✅ Wasm browser smoke tests passed."
  else
    test_status=$?
    echo "❌ Wasm browser smoke tests failed (exit code $test_status)." >&2
    return "$test_status"
  fi
}

clear_ios_data() {
  local bundle_id="$1" installed
  echo "Clearing $bundle_id on $TARGET_ID..."
  # Uninstall only an app that is present. A failed device query must stop the launch.
  if [[ "$TARGET_KIND" == simulator ]]; then
    installed="$(
      xcrun simctl listapps "$TARGET_ID" | plutil -convert xml1 -o - -- - |
        python3 -c 'import plistlib, sys; print(sys.argv[1] in plistlib.loads(sys.stdin.buffer.read()))' "$bundle_id"
    )"
    if [[ "$installed" == True ]]; then
      xcrun simctl uninstall "$TARGET_ID" "$bundle_id"
    fi
  else
    xcrun devicectl device info apps --device "$TARGET_ID" --bundle-id "$bundle_id" \
      --quiet --json-output "$WORK_DIR/ios-apps.json"
    installed="$(python3 -c 'import json, sys; print(bool(json.load(sys.stdin)["result"]["apps"]))' \
      < "$WORK_DIR/ios-apps.json")"
    if [[ "$installed" == True ]]; then
      xcrun devicectl device uninstall app --device "$TARGET_ID" "$bundle_id"
    fi
  fi
}

run_ios() {
  [[ "$(uname -s)" == Darwin ]] || fail "iOS requires macOS and Xcode."
  require_command xcodebuild
  require_command xcode-select
  require_command xcrun
  require_command python3
  xcrun xcdevice list --timeout 5 > "$WORK_DIR/apple-devices.json"
  python3 - "$WORK_DIR/apple-devices.json" > "$WORK_DIR/targets" <<'PY'
import json
import sys

devices = json.load(open(sys.argv[1]))
for device in sorted(devices, key=lambda d: (d.get("simulator", False), d.get("name", ""))):
    if not device.get("available") or device.get("ignored"):
        continue
    platform = device.get("platform")
    if platform not in ("com.apple.platform.iphoneos", "com.apple.platform.iphonesimulator"):
        continue
    simulator = device.get("simulator", False)
    if simulator and device.get("architecture") != "arm64":
        continue
    kind = "simulator" if simulator else "device"
    name = device["name"].replace("\t", " ").replace("\n", " ")
    version = device.get("operatingSystemVersion", "")
    identifier = device["identifier"]
    print(f"{kind}\t{identifier}\t{name} — iOS {version}, {kind} ({identifier})")
PY
  choose_target
  local sdk destination derived app_path bundle_id developer_dir device_hub simulator_app
  local signing=() apps=()
  if [[ "$TARGET_KIND" == simulator ]]; then
    sdk=iphonesimulator
    destination="platform=iOS Simulator,id=$TARGET_ID"
    xcrun simctl bootstatus "$TARGET_ID" -b
    developer_dir="$(xcode-select -p)"
    device_hub="$developer_dir/../Applications/DeviceHub.app"
    simulator_app="$developer_dir/Applications/Simulator.app"
    if [[ -d "$device_hub" ]]; then
      open -a "$device_hub" "devices://device/open?id=$TARGET_ID"
    elif [[ -d "$simulator_app" ]]; then
      open -a "$simulator_app" --args -CurrentDeviceUDID "$TARGET_ID"
    else
      fail "Cannot find Device Hub or Simulator in the selected Xcode installation: $developer_dir"
    fi
    signing=(CODE_SIGNING_ALLOWED=NO)
  else
    sdk=iphoneos
    destination="platform=iOS,id=$TARGET_ID"
    echo "Device builds require TEAM_ID in app/ios/Configuration/Config.xcconfig and Xcode signing access."
    signing=(-allowProvisioningUpdates)
  fi
  derived="$ROOT_DIR/build/run/ios"
  GRADLE_OPTS="${GRADLE_OPTS:-} -Dorg.gradle.logging.level=quiet" \
    xcodebuild -quiet -project "$ROOT_DIR/app/ios/iosApp.xcodeproj" -scheme iosApp \
    -configuration Debug -destination "$destination" -derivedDataPath "$derived" \
    "${signing[@]}" build
  apps=("$derived/Build/Products/Debug-$sdk/"*.app)
  [[ ${#apps[@]} == 1 && -d "${apps[0]}" ]] || fail "Expected one built app in $derived/Build/Products/Debug-$sdk."
  app_path="${apps[0]}"
  bundle_id="$(python3 - "$app_path/Info.plist" <<'PY'
import plistlib
import sys

with open(sys.argv[1], "rb") as file:
    print(plistlib.load(file)["CFBundleIdentifier"])
PY
  )"
  if [[ "$FRESH" == true ]]; then
    clear_ios_data "$bundle_id"
  fi
  if [[ "$TARGET_KIND" == simulator ]]; then
    xcrun simctl install "$TARGET_ID" "$app_path"
    xcrun simctl launch --terminate-running-process "$TARGET_ID" "$bundle_id"
  else
    xcrun devicectl device install app --device "$TARGET_ID" "$app_path"
    xcrun devicectl device process launch --device "$TARGET_ID" --terminate-existing "$bundle_id"
  fi
}

run_ios_tests() {
  local test_status
  [[ "$(uname -s)" == Darwin ]] || fail "iOS requires macOS and Xcode."
  require_command xcodebuild
  require_command xcrun
  require_command python3
  if ./scripts/ios-smoke-test.sh; then
    echo "✅ iOS smoke tests passed."
  else
    test_status=$?
    echo "❌ iOS smoke tests failed (exit code $test_status)." >&2
    return "$test_status"
  fi
}

cleanup() {
  if [[ "$DHU_PORT" =~ ^[0-9]+$ ]]; then
    "$ADB" -s "$ANDROID_SERIAL_ID" forward --remove "tcp:$DHU_PORT" || true
  fi
  rm -rf -- "$WORK_DIR"
}

USAGE="Usage: ./run.sh [--fresh] [--desktop | --hot | --emulator | --device | --android-auto | --web-test | --ios-test | --desktop-test]"
FRESH=false
MODE=""
for argument in "$@"; do
  case "$argument" in
    --fresh) FRESH=true ;;
    *)
      [[ -z "$MODE" && -n "$argument" ]] || fail "$USAGE"
      MODE="$argument"
      ;;
  esac
done
if [[ "$MODE" == --help || "$MODE" == -h ]]; then
  echo "$USAGE"
  echo "Choose Android, Desktop (hot reload), iOS, Wasm, or platform tests."
  echo "Then choose a device, emulator, or window size."
  echo "Use --fresh to clear storage and cache for the selected app before launch."
  echo "Use --desktop to start Desktop without hot reload or the menu."
  echo "Use --hot to start Desktop hot reload without the menu."
  echo "Use --emulator to launch Android Debug on the first available emulator without the menu."
  echo "Use --device to launch Android Debug on the first available physical device without the menu."
  echo "Use --android-auto to install Android Debug on a phone and open the Desktop Head Unit."
  echo "Use --web-test to build and test the production web app without the menu."
  echo "Use --ios-test to run Release iOS smoke tests on a fresh simulator without the menu."
  echo "Use --desktop-test to run Desktop instrumented tests without the menu."
  exit 0
fi

DHU_PORT=""
WORK_DIR="$(mktemp -d "${TMPDIR:-/tmp}/storymile-run.XXXXXX")"
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
case "$MODE" in
  --desktop) run_desktop :app:desktop:run; exit 0 ;;
  --hot) run_desktop :app:desktop:hotRunDesktop --auto; exit 0 ;;
  --emulator) run_android emulator true; exit 0 ;;
  --device) run_android device true; exit 0 ;;
  --android-auto) run_android auto; exit 0 ;;
  --web-test) run_web_tests; exit 0 ;;
  --ios-test) run_ios_tests; exit 0 ;;
  --desktop-test) run_desktop_tests; exit 0 ;;
  "") ;;
  *) fail "$USAGE" ;;
esac

choose "What would you like to run?" 2 Android Desktop iOS Wasm "Android release tests" \
  "Desktop instrumented tests" "iOS smoke tests" "Wasm browser smoke tests" "Android Auto (Desktop Head Unit)"
PLATFORM="$SELECTION"
case "$PLATFORM" in
  0) run_android ;;
  1) run_desktop ;;
  2) run_ios ;;
  3) STORYMILE_RUN_FRESH="$FRESH" \
    ./gradlew --quiet -Pstorymile.enableWasm=true --no-isolated-projects :app:web:wasmJsBrowserDevelopmentRun ;;
  4) run_android_release_tests ;;
  5) run_desktop_tests ;;
  6) run_ios_tests ;;
  7) run_web_tests ;;
  8) run_android auto ;;
esac
