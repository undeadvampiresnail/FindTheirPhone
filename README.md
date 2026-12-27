# Find partner's phone

An Android app for two people. One taps Ring and the other's phone sounds an alarm at full volume, even on silent.

**Now:** a test version that only rings the phone it's on. Linking two phones comes next.

| Path | What it does |
| --- | --- |
| `RingService.kt` | Sounds the alarm for up to 2 minutes, then puts the volume back |
| `SoundOverride.kt` | Alarm volume and Do Not Disturb |
| `RingActivity.kt` | The Stop screen, also over the lock screen |
| `AlarmReceiver.kt` | Test rings set for later on the same phone |
| `MainActivity.kt` | Permission checks and test buttons |

Things to keep:

- `targetSdk` stays at 34. From 35, Android no longer lets an app turn Do Not Disturb off.
- Android holds any app's alarm for at least 5 seconds, so a ring from the other phone must start `RingService` directly, not set an alarm.
- Android 17 silences background sound unless a foreground service is running. Keep `USE_EXACT_ALARM` and the alarm audio type, which avoid its stricter rule.
- Every build people install is signed with the same key, or updates won't install over the old version. The key is kept out of this repo. Pass it with `SIGNING_KEY_FILE` and `SIGNING_KEY_PASSWORD`.

Build: `gradle assembleRelease`. Tests: `gradle testDebugUnitTest`, and `gradle connectedDebugAndroidTest` with an emulator.
