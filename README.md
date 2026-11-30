# Zephyr Campsites

Zephyr Campsites is an Android app for reserving campsites through a lottery. Campsite owners list a campsite with a registration period, a booking period and a number of winners. Campers (entrants) join the lottery waitlist. Once registration ends, the winners are drawn automatically and every entrant is notified of the result. Admins keep the platform tidy by removing campsites, profiles, images, ratings and reviews.


## Team

- bhavsaluja
- prernasumesh
- technelle
- hiralh

## Features

### Entrants (campers)

- Search campsites, and open a campsite by scanning its QR code.
- View a campsite's details, availability, rating and reviews, and rate and review campsites.
- Join or leave a campsite's lottery waitlist.
- Get notified of lottery results and messages from campsite owners.
- As a lottery winner, accept or decline the reservation offer.
- View current, past and cancelled reservations, cancel a reservation, and message the campsite's owner.
- Edit your profile.

### Campsite owners

- Register and edit campsites, including their lottery settings.
- View the waitlist, send notifications to entrants, and see sent notifications.
- See active, past and cancelled reservations, cancel a booking, and message booked users.
- Run shared lotteries with other owners.

### Admins

- Browse, search and remove campsites, images, profiles, ratings and reviews.
- Switch between the entrant and owner views.

## How it works

- Users sign in anonymously with Firebase Authentication. There is no username or password.
- Lottery draws run automatically for campsites whose registration period has ended.
- Each Firebase user has its own profile. 

## Tech stack

| Area | What we use |
|---|---|
| Language | Kotlin 2.2.10 |
| UI | Jetpack Compose with Material 3, Navigation Compose 2.10.2 |
| Backend | Firebase: Cloud Firestore, Firebase Authentication, Cloud Storage, Cloud Messaging and Cloud Functions (in `code/functions/`) |
| Images | Coil |
| QR codes | qrcode-kotlin for generating codes, easyqrscan for scanning |
| Maps | MapLibre |
| Build | Gradle (Kotlin DSL), Android Gradle Plugin 9.4.1 |
| Targets | Android 7.0 (API 24) and newer; target SDK 37 |
| Tests | JUnit and Mockito for unit tests; Compose UI tests and Espresso for instrumented tests; Node's test runner for Cloud Functions |
| CI | GitHub Actions (`android.yml`) |

## Getting started

1. Clone the repository:

git clone https://github.com/CMPUT301F26zephyrAAA/zephyr_project.git

3. Put the Firebase configuration file at `code/app/google-services.json`. 
4. Open the `code/` folder in Android Studio and let Gradle sync.
5. Run the app on an emulator or a device with Android 7.0 (API 24) or newer. The device needs internet access, because the data lives in Firestore.

## Running the tests

cd code
./gradlew testDebugUnitTest # Android unit tests
./gradlew connectedDebugAndroidTest # Android UI tests, needs an emulator or device

cd functions
npm test # Cloud Functions unit tests

GitHub Actions builds the app on every push and on pull requests into `main`.

## Project layout

code/app/ Android app (Kotlin, Jetpack Compose)
code/functions/ Firebase Cloud Functions and their tests
code/scripts/ End-to-end test and utility scripts
code/*.rules Firestore and Storage security rules
code/FIREBASE-ROLLOUT.md Firebase rollout and account-linking steps
doc/ Team roster
.github/workflows/ CI workflow


## License

This project is licensed under the Apache License 2.0. The full text is in the [LICENSE](LICENSE) file.
