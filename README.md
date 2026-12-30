# Find partner's phone

An Android app for two people. One rings and the other's phone chimes at the volume you choose, even on silent. It asks before it rings, and a loud ring takes a long press, so a stray tap does nothing.

The two phones link with a one-time code; there are no accounts. A ring goes through a small server on Cloudflare Workers, which wakes the other phone with a Firebase push message.

| Path | What it does |
| --- | --- |
| `app/` | The Android app |
| `MainActivity.kt` | The screens: linking, ringing and settings |
| `Page.kt`, `RingDisc.kt` | The pieces the screens are built from, and the big Ring and Stop button |
| `Server.kt`, `PushService.kt` | Talk to the server, and receive rings |
| `RingService.kt`, `SoundOverride.kt` | Sound the alarm at the chosen volume for up to 2 minutes, then put the volume back |
| `RingSound.kt` | The chime, or a sound file picked on that phone. A picked file stays on the phone |
| `RingActivity.kt` | The Stop screen, also over the lock screen |
| `Updater.kt` | Looks for a newer version when the app opens, and installs it |
| `CheckIn.kt` | Tells the server once a day that this phone is still there |
| `server/` | The server. `npm test` runs its tests; a push to `main` deploys it |

Things to keep:

- `targetSdk` stays at 34. From 35, Android no longer lets an app turn Do Not Disturb off.
- Android holds any app's alarm for at least 5 seconds, so a ring from the other phone must start `RingService` directly, not set an alarm.
- Android 17 silences background sound unless a foreground service is running. Keep `USE_EXACT_ALARM` and the alarm audio type, which avoid its stricter rule.
- Every build people install is signed with the same key, or updates won't install over the old version. The key is kept out of this repo. Pass it with `SIGNING_KEY_FILE` and `SIGNING_KEY_PASSWORD`.

Build: `gradle assembleRelease`. Tests: `gradle testDebugUnitTest`, and `gradle connectedDebugAndroidTest` with an emulator.

## Updates

A push to `main` that passes the tests becomes a new version: the workflow signs it and puts it in a GitHub release with `latest.json`. The first line of the commit message is the note people see. The app looks for a newer release each time it opens, checks the download and installs it. Put `[skip ci]` in the commit message to push without a new version.

## Setup

Two GitHub Actions secrets deploy the server: `CLOUDFLARE_API_TOKEN` (it may edit Workers Scripts and read Account Settings) and `FCM_SERVICE_ACCOUNT` (the whole JSON key file of a Firebase service account).

The app reads its server address and Firebase app details from the environment when it is built: `SERVER_URL`, `FCM_PROJECT_ID`, `FCM_APP_ID`, `FCM_API_KEY` and `FCM_SENDER_ID`. A build without them can only ring its own phone.

Releases take them from the secret `GOOGLE_SERVICES` (the whole `google-services.json`) and the Actions variable `SERVER_URL`. They also need the secrets `SIGNING` (the key file in base64) and `SIGNING_PASSWORD`. Nothing is released until all of them are set.

`ServerTest` checks the app against the real server code. Run `node test/local.js` in `server/`, then the unit tests with `TEST_SERVER_URL=http://127.0.0.1:8799`.

The app's typeface is Rubik, under the SIL Open Font License in `licenses/`.
