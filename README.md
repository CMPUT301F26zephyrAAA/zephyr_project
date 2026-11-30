# zephyr_AAA: Zephyr Campsites

Zephyr Campsites is a lottery-based campsite booking app for Android. Instead of first-come, first-served booking, owners set a registration window and a number of winners, campers join the waitlist, and a scheduled Cloud Function draws the winners when registration closes. Every entrant then gets a result notification. Built for CMPUT 301 (Fall 2026), University of Alberta, by team zephyr_AAA.

## Who uses it

**Campers** search and filter campsites, scan a campsite's QR code to open its page, and join or leave a waitlist. Winners get a push notification and a reservation offer, and can accept it or decline it. Campers can review campsites, message owners, cancel reservations, and export their reservations as CSV.

**Campsite owners** register campsites with photos, tags, a registration period, a booking period and a winner count. They can run lotteries across two of their own campsites, or join a shared lottery with other owners by invitation. Owners can see the waitlist, send notifications to entrants, manage reservations, and open a chat with each booked camper.

**Admins** are granted through a custom Firebase claim. They can moderate uploaded images, remove campsites, reviews and profiles, and search the admin message and notification logs.

## What runs where

- **The Android app** (`code/app/`, Kotlin and Jetpack Compose) handles the UI, and calls backend functions for anything that must be trusted.
- **Cloud Functions** (`code/functions/`, Node.js) do the work the client must not be trusted with: the lottery draw (`automaticLotteryDraw`), selecting winners and sending results, booking and waitlist actions, shared-lottery invitations, image moderation, campsite availability, admin role management, and the notification search index.
- **Firestore and Storage rules** (`code/*.rules`) decide who can read and write each collection and image path.

Lotteries are drawn on the server, so entrants cannot influence the result from the app.

## Account model

Users sign in anonymously with Firebase Authentication, so there is no username or password. Each installation gets its own Firebase UID. Existing profiles were linked to their new UIDs in a controlled rollout. The steps and the rules that followed are in [`code/FIREBASE-ROLLOUT.md`](code/FIREBASE-ROLLOUT.md).

## Building the app

1. Clone the repository: git clone https://github.com/CMPUT301F26zephyrAAA/zephyr_project.git
2. Add your Firebase config at `code/app/google-services.json`. It is not in the repo, and the build fails without it.
3. Open `code/` in Android Studio and let Gradle sync. The minimum supported Android version is 7.0 (API 24), and the target is API 37.
4. Run on an emulator or a device with internet access. The app reads and writes live Firestore data.

## Running the tests
cd code
./gradlew testDebugUnitTest # Android unit tests
./gradlew connectedDebugAndroidTest # Android UI tests, needs an emulator or device

cd code/functions
npm test # Cloud Functions unit tests


CI runs the Android build on every push and on pull requests into `main`.

## Deploying the backend

Rules, indexes and functions are deployed with the Firebase CLI from the Firebase project root. Some changes must go out in a fixed order, so read [`code/FIREBASE-ROLLOUT.md`](code/FIREBASE-ROLLOUT.md) before deploying. It covers:

- The owner reservation chat release (PR #153)
- Owner privilege removal
- Admin reservation message logs (US 03.12.01)
- Reservation rules and confirmation (US 02.11.01 and US 01.05.01)

## Repository map

code/app/ Android app
code/functions/ Cloud Functions and tests
code/scripts/ End-to-end and utility scripts
code/*.rules Firestore and Storage security rules
code/FIREBASE-ROLLOUT.md Deployment order and account-linking steps
doc/team.txt Team roster
.github/workflows/ CI


## Team

## Team

| Name | GitHub |
|---|---|
| Prerna Sumesh | [prernasumesh](https://github.com/prernasumesh) |
| Bhav Saluja | [bhavsaluja](https://github.com/bhavsaluja) |
| Oluwatimileyin Alamu | [technelle](https://github.com/technelle) |
| Hiral Handa | [hiralh](https://github.com/hiralh) |

## License

Apache License 2.0. See [LICENSE](LICENSE).
