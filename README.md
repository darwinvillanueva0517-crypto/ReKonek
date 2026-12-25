# ReKonek

ReKonek is a personal Android APK prototype for hands-free Google Meet recovery during an active class. It watches for a real, validated internet connection, reopens the saved meeting after an outage, and safely clicks only known join actions.

## Included in this preview

- Saved Google Meet link or meeting code
- User-started foreground Class Mode
- Debounced connection-loss and stable-restoration detection
- Google Meet Accessibility button detection
- On-device ML Kit OCR fallback; screenshots are never saved
- Pocket Lock with very low overlay brightness and proximity-sensor blackout
- Two-finger hold for 3 seconds, then swipe up, to unlock Pocket Lock
- Persistent Stop action and clear Accessibility disclosure
- No camera, microphone, location, contacts, or storage permission

## Install and set up

1. Install `dist/ReKonek-0.1.0-preview.apk` on the Infinix phone. Android may ask you to allow installation from the sending app.
2. Open ReKonek and paste the Google Meet link.
3. Tap **SET UP** beside Meeting assistant, read the disclosure, then enable **ReKonek meeting assistant** in Android Accessibility settings.
4. Open ReKonek's app settings and allow unrestricted battery/background activity. On XOS, also allow Auto-start if shown.
5. Return to ReKonek and tap **Start Ride Mode** before moving.
6. To reveal the phone again, hold the Pocket Lock with two fingers for 3 seconds, then swipe upward.

## Important limitations

- ReKonek cannot bypass a PIN, pattern, fingerprint, or face lock. Pressing the power button or rebooting pauses automatic recovery until the user unlocks the device.
- A meeting host can still require admission after **Ask to join**.
- Google Meet UI labels can change. The first real-device test should confirm the current button labels on the installed Meet version.
- XOS battery cleanup varies by firmware, so a 30–60 minute real-device soak test is required.
- Android reserves some system-edge gestures; Pocket Lock hides the system bars, but XOS edge-swipe behavior still needs to be confirmed on the actual phone.
- Configure the app before riding. Never handle or look at the phone while moving.

## Build and Fast Deploy

The checked-in Gradle wrapper builds with JDK 17 and Android SDK 35. This workspace also contains project-local portable tools under the ignored `.tooling` directory.

### Full Build (Tests + Lint + APK)
```powershell
.\build-apk.ps1
```
The script runs unit tests, Android lint, and the debug APK build, then copies the installable preview to `dist/ReKonek-0.1.0-preview.apk`.

### 1-Click Fast Deploy (Auto-Update to Phone)
Kapag may binago kang code at gusto mong agad mag-update ang app sa phone nang hindi nag-u-uninstall:
```powershell
.\deploy.ps1
```
Awtomatiko nitong:
1. Ibi-build ang app (mabilisang assembleDebug nang walang mabagal na lint/test).
2. Ipu-push at i-u-update ang app sa nakasaksak na Android phone via ADB (`install -r`).
3. Bubuksan agad ang updated app sa screen ng phone nang hindi nawawala ang dating settings at permissions.

