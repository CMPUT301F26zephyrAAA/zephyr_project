#!/bin/sh
# Runs DeviceIdentityEndToEndTest (US 01.09.01) with each phase in its own app process.
# AI Citation [AI-46]
# Anthropic, Claude Code assisted with this script.
# AI usage and citation documented in the team AI Documentation.
#
# Run it from code/ with an Android emulator or device connected, inside the local emulators
# (the app's default Firebase app uses its own project ID, so the emulators must use it too):
#   firebase emulators:exec --config firebase.notifications.test.json \
#     --only auth,functions,firestore,storage --project <app project ID> \
#     "sh scripts/run-device-identity-e2e.sh"
# The test points every Firebase service at these emulators, so nothing reaches the live project.
set -e
cd "$(dirname "$0")/.."

ADB="${ADB:-adb}"
APP=com.example.zephyrcampsites
RUNNER="$APP.test/androidx.test.runner.AndroidJUnitRunner"
TEST="$APP.DeviceIdentityEndToEndTest"

sh ./gradlew -q :app:installDebug :app:installDebugAndroidTest
for port in 8082 9099 5001 9199; do
  "$ADB" reverse "tcp:$port" "tcp:$port" > /dev/null
done

# Clears app data, as a fresh installation has none. Notification permission is granted so the
# system prompt does not cover the app.
fresh_install() {
  "$ADB" shell pm clear "$APP" > /dev/null
  "$ADB" shell pm grant "$APP" android.permission.POST_NOTIFICATIONS 2> /dev/null || true
}

# Runs one phase as a separate `am instrument` process and stops unless it passed.
run_phase() {
  echo "Phase $1: $2"
  output=$("$ADB" shell am instrument -w -e deviceIdentityPhase "$1" -e class "$TEST#$2" "$RUNNER")
  echo "$output"
  echo "$output" | grep -q "^OK (1 test)" || exit 1
}

fresh_install
run_phase first firstLaunchCreatesProfileWithoutLogin
# A new process with the same app data, as when the app is reopened.
"$ADB" shell am force-stop "$APP"
run_phase later laterLaunchRestoresProfileAndActivity
fresh_install
run_phase fresh newInstallationGetsSeparateProfile
echo "All device identity phases passed."
