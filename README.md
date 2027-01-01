# Find partner's phone

Ring your partner's Android phone from yours, even when it's on silent. It's for when their phone is lost in the sofa, or when you need to get their attention.

**[Download the app](https://github.com/undeadvampiresnail/FindTheirPhone/releases/latest/download/FindPartnersPhone.apk)** (Android 10 or newer, about 6 MB)

![Four screens of the app: the Ring button, the question before a ring, the other phone ringing, and the long press for full volume](docs/screens.png)

- **You choose the volume**, from a soft chime at 1% to full volume for a lost phone.
- **No accidents.** The app asks before every ring, and a loud one takes a long press.
- **You see what happens.** The screen shows whether the other phone is ringing yet.
- **It stops by itself** after 2 minutes, or when someone taps Stop on either phone. Then the volume goes back to what it was.
- **Your own sound.** Each phone can use the chime or a sound file of its own.
- **No account, no ads, no location.** The phones link with a code that works once.

## Install it

Do this on both phones. Each needs Google Play services and an internet connection.

1. Open the download link above in the phone's browser, then open the downloaded file.
2. Android asks whether your browser may install apps. Allow it, go back, and tap **Install**.
3. Google Play Protect may warn that it doesn't know the app, because it isn't in the Play Store. If it offers to scan the app, choose that.
4. Open the app and turn on the settings it lists, so the phone can ring on silent and while it sleeps.

Then link the phones: type your name on both, tap **Show a code** on one, and **Enter a code** on the other.

On a Samsung, also open Android's Settings, search for "sleeping apps", and make sure this app isn't on that list.

## If something doesn't work

- **"App not installed" after Play Protect asks for a PIN or fingerprint.** We saw this on one Galaxy S9, where the PIN screen closed by itself. Try again and choose the scan instead of installing anyway. On that S9 it only installed with Play Protect's scanning paused. If you do that, download only from this page and turn scanning back on straight after.
- **"Not ringing yet".** The other phone may be asleep, switched off or offline. The app keeps calling it for up to 2 minutes. Check that every setting on that phone's Settings page in the app is on.
- **It's too quiet.** Raise the volume slider on the phone that rings the other one, or use the full-volume button.

## Updates

The app looks for a new version when you open it. From Android 12 it installs when you leave the app. Older phones ask you to confirm.

## What it stores

The phones reach each other through a small server on Cloudflare and Google's Firebase push service. For each linked phone, the server keeps the name you typed, the address Google uses to reach the phone, when it was last online, and a scrambled copy of its key. It also keeps the last ring, and the times of recent rings to limit how many can be sent. It never gets your location, contacts or sound files.

**Unlink**, in the app's settings, deletes all of this from the server.

## For developers

See [DEVELOPING.md](DEVELOPING.md) for how it works and how to build it. Found a problem? [Open an issue](https://github.com/undeadvampiresnail/FindTheirPhone/issues).
