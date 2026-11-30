#!/bin/sh
# Runs AccessibilityModeEndToEndTest (WF.01.04) with each phase in its own app process.
# AI Citation [AI-47]
# Anthropic, Claude Code assisted with this script.
# AI usage and citation documented in the team AI Documentation.
#
# Run it from code/ with an Android emulator or device connected, inside the local emulators
# (the app's default Firebase app uses its own project ID, so the emulators must use it too):
#   firebase emulators:exec --config firebase.notifications.test.json \
#     --only auth,functions,firestore,storage --project <app project ID> \
#     "sh scripts/run-accessibility-e2e.sh"
# The test points every Firebase service at these emulators, so nothing reaches the live project.
set -e
cd "$(dirname "$0")/.."

ADB="${ADB:-adb}"
APP=com.example.zephyrcampsites
RUNNER="$APP.test/androidx.test.runner.AndroidJUnitRunner"
TEST="$APP.AccessibilityModeEndToEndTest"

sh ./gradlew -q :app:installDebug :app:installDebugAndroidTest
for port in 8082 9099 5001 9199; do
  "$ADB" reverse "tcp:$port" "tcp:$port" > /dev/null
done
# The app must be in front for the UI test, so wake the screen and dismiss the lock screen.
"$ADB" shell input keyevent KEYCODE_WAKEUP
"$ADB" shell wm dismiss-keyguard

# Runs one phase as a separate `am instrument` process and stops unless it passed.
run_phase() {
  echo "Phase $1: $2"
  output=$("$ADB" shell am instrument -w -e accessibilityPhase "$1" -e class "$TEST#$2" "$RUNNER")
  echo "$output"
  echo "$output" | grep -q "^OK (1 test)" || exit 1
}

# A first-time user: no saved choice. Notification permission is granted so its prompt does
# not cover the app.
"$ADB" shell pm clear "$APP" > /dev/null
"$ADB" shell pm grant "$APP" android.permission.POST_NOTIFICATIONS 2> /dev/null || true
run_phase first firstLaunchIsOffAndAnEntrantTurnsItOn
# Closes the app, then reopens it in a new process with the same app data.
"$ADB" shell am force-stop "$APP"
run_phase later laterLaunchKeepsItOnForAnOwnerWhoTurnsItOff
# The same installation, now given the administrator claim, in another new process.
"$ADB" shell am force-stop "$APP"
run_phase admin administratorUsesSettingsAndKeepsTheChoiceAcrossRoles
echo "All accessibility phases passed."
