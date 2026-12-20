# Best Lock: guide for AI assistants and developers

Read this first. It explains how the repo is built, how each app works, how to test on a phone,
and the platform quirks that shaped the code. Module details are in each module's own docs.

## What this is

A suite of small, independent Android apps (a "Good Lock" alternative for Xiaomi HyperOS and other
phones). Each module is its own app with its own package, versions and Play Store listing.

| Module | Package | Min Android | What it does | Docs |
|---|---|---|---|---|
| `notifall/` | `dev.bestlock.notifall` | 10 (API 29) | App icons rain over the lock screen when a notification arrives | README.md, notifall/PRIVACY.md |
| `notivault/` | `dev.bestlock.notivault` | 10 (API 29) | Notification history, searchable, kept on the phone | README.md |
| `soundpick/` | `dev.bestlock.soundpick` | 11 (API 30) | Choose where media plays (speaker / wired / any Bluetooth / several at once), Bluetooth sync | soundpick/README.md, soundpick/PRIVACY.md, soundpick/STORE.md |

## Code rules

- Plain Java 17 + the Android framework only. **No AndroidX, no Kotlin, no third-party libraries.**
  UIs are built in code (no layout XML except widgets). Keep it that way unless the owner asks.
- Write everything ourselves: the owner publishes these on the Play Store and doesn't want code
  copied from other apps. Use only public platform APIs in app code; hidden APIs are used only by
  SoundPick's helper, which runs as the adb shell (see soundpick/README.md).
- Comments explain *why* (platform quirks), not what. User-facing text is plain, friendly English.
- Support light and dark mode (colours in `res/values` + `res/values-night`).

## Build

Needs JDK 17 and the Android SDK (platform 36). Set `ANDROID_HOME` (or `local.properties`), and
`JAVA_HOME` to a JDK 17.

```
./gradlew :soundpick:assembleDebug        # Windows: gradlew.bat ...
./gradlew :notifall:assembleDebug
./gradlew :soundpick:bundleRelease        # signed .aab for the Play Store
```

Outputs: `<module>/build/outputs/apk/debug/<module>-debug.apk`,
`<module>/build/outputs/bundle/release/<module>-release.aab`.

**Release signing:** each module's `build.gradle` reads `../../release-keys/keystore.properties`
(a folder *next to* the repo, never inside it), or the file named by `RELEASE_KEY_PROPERTIES`.
Without it, release builds are unsigned. Never commit keys (`.gitignore` blocks `*.jks`,
`keystore.properties`). Play updates need the same key, so it must be backed up.

**Versions:** bump `versionCode`/`versionName` in the module's `build.gradle` for every Play upload.

**Windows gotcha:** PowerShell 5.1 `Set-Content -Encoding utf8` writes a BOM that breaks
`build.gradle`. Edit with an editor, Python or sed instead.

## Testing on a phone

- Install debug builds with `adb install -r <apk>`. The phones used so far have the apps installed
  as **debug-signed** builds; a release-signed APK can't replace those
  (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) without uninstalling first (which deletes the app's data
  and, for SoundPick, its pairing).
- Debug builds are debuggable, so `adb shell run-as <package> ...` can read/edit
  `shared_prefs/*.xml` for testing.
- Logs: `adb logcat -s SoundPick SoundPickHelper NotiFall`.
- `uiautomator dump` can fail with "could not get idle state" while animations run; retry.
- Ask the owner before anything disruptive on their phone (rebooting, uninstalling, changing
  system settings, moving their music to another output).

## Xiaomi HyperOS quirks (they explain a lot of the code)

- **Autostart** (Xiaomi app op `10008`): without it HyperOS blocks background starts, including
  `BOOT_COMPLETED`. Setting it with `adb shell appops set <pkg> 10008 allow` doesn't stick (and
  `install -r` resets it); only the switch in the Security app (`com.miui.securitycenter`,
  `AutoStartManagementActivity`) sticks. Apps guide the user there (`Setup.java`, `Background.java`).
- **Freezer** (GreezeManager / "millet"): HyperOS freezes background apps within seconds, even
  during a JobScheduler job. Work that must finish runs in a short **foreground service**
  (SoundPick `StartService`), or the app is whitelisted (`cmd deviceidle whitelist +<pkg>`).
- **SwipeUpClean** kills apps when Recents is cleared; locking the app in Recents helps.
- `settings put secure`/`pm grant` over adb need Developer options → **USB debugging (Security
  settings)**; installing over adb needs **Install via USB**.
- Wireless debugging turns itself off at times and its port changes every time it starts.
  Its network (mDNS) announcement is often missing, especially after a reboot.
- Payment apps (Google Pay, PhonePe…) refuse to work while a sideloaded **accessibility service**
  is on, so none of these apps use one. Some banking/UPI apps also refuse to run while
  **Developer options** is on (relevant to SoundPick's setup).

## Git

- Branch `main`, remote `origin` (GitHub). Commit messages: a summary line, then why.
- Don't commit build output, `local.properties` or keys.
