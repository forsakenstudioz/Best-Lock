# Best Lock

An open-source, Good Lock–style customisation suite for Xiaomi **HyperOS** (and other Android 10+ phones).

> Not affiliated with Samsung or Xiaomi. Best Lock is an independent project that brings similar *kinds* of customisation to non-Samsung phones.

Like Good Lock, each module is its own small app, so you install only the ones you want.

## Download

Get the APKs from the **[latest release](https://github.com/forsakenstudioz/Best-Lock/releases/latest)**: `NotiFall.apk` and `NotiVault.apk`. Open the downloaded file on your phone and allow "Install unknown apps" for your browser or file manager when Android asks. Both need Android 10 or newer.

**Found a bug?** Tap **Send bug report** (NotiFall: bottom of the main screen; NotiVault: Settings) and send it to the developer. The report shows everything in it before you share it: what the app did, your phone model and the app's settings. It never contains message text or who sent it.

## Modules

| Module | Folder | What it does |
|---|---|---|
| **NotiFall** | [`notifall/`](notifall) | When a notification arrives, that app's icon falls across the lock screen |
| **NotiVault** | [`notivault/`](notivault) | Saves every notification so you can search and reread them, even deleted messages |
| **SoundPick** | [`soundpick/`](soundpick) | Choose where sound plays (speaker, wired, any Bluetooth, or several at once) and keep Bluetooth in sync |

More modules are planned.

---

## NotiFall

When a notification arrives, a shower of that app's icon (WhatsApp, Discord, …) falls across the lock screen for a few seconds.

**Styles:** Rain · Snow · Bubbles · Sparkle · Burst

**Features**
- **Dark mode for screen-off:** on AMOLED screens only the icons light up, on pure black, then the screen switches off again. Tap to stop it and see the lock screen.
- **Glow** in each app's own colour, and **depth blur** (far icons are small, faint and soft)
- **Choose apps:** every app, or only the ones you tick
- **Per-app settings:** each app can have its own style, amount and size
- **Quiet hours:** no effect during set times, e.g. 23:00–07:00
- **Pocket check:** skipped when the phone is in a pocket or face down
- Skips silent notifications, ongoing ones (music, downloads, ringing calls) and anything Do Not Disturb blocks
- **Recent notifications** log that survives restarts and gives a reason for every skip

### How it works

- `NotiListener` is a `NotificationListenerService`. It hears new notifications and applies the filters.
- `Rain` decides where each effect is drawn. **No accessibility service is used**, so Google Pay, PhonePe and banking apps work normally alongside NotiFall.
  - Phone locked or screen off: `RainActivity`, a see-through full-screen page allowed over the lock screen. A silent full-screen notification opens it, the way alarm and call screens open, and is removed as soon as the page is up.
  - Phone unlocked: a see-through "display over other apps" layer that touches pass through.
- `RainView` is the particle engine for all styles.
- HyperOS can wake the screen for a notification just before the app hears about it. `Rain` notices that the screen has only just come on and still uses dark mode, so the lock screen never flashes. After a dark rain the screen is asked to time out at once.
- While the effect is on the lock screen, Android shows the wallpaper behind it rather than the clock and notifications; they come back when the effect ends.

### Permissions

- **Notification access**
- **Notifications** (allowed by default; NotiFall's own are silent and removed straight away)
- **Full-screen notifications** (Settings → Apps → Special app access → Full screen notifications)
- Optional, only for the effect while the phone is unlocked: **Display over other apps**
- On Xiaomi / HyperOS: turn on **Autostart** for NotiFall (Security → Permissions → Autostart) and lock it in Recents, or HyperOS stops it and it misses notifications.

---

## NotiVault

A history of every notification, kept privately on the phone.

**Features**
- Saves **every notification**. Chat apps that use Android's messaging style (WhatsApp, Telegram, Messages…) are saved **one message at a time**, so messages stay readable after the notification is cleared or the sender deletes them.
- **Search** across titles, text, chat names and apps
- **Filter by app**, with a count for each app
- Tap an entry for the full text, plus **Copy**, **Open app** and **Delete**
- **Keep for** 7 days, 30 days, 90 days, 1 year or forever
- Optionally saves silent notifications and ongoing ones (music, downloads, calls)
- **Exclude apps**, optionally deleting their saved history
- **Fingerprint / PIN lock** for the app
- Stored in on-device SQLite only. No internet permission, and backup is turned off (`allowBackup="false"`).

### Permissions

- **Notification access**

---

## SoundPick

Pick where music and videos play without disconnecting anything: phone speaker, wired headphones, USB audio, any connected Bluetooth device, or several at once. **Sync** delays the speaker and wired headphones to match Bluetooth, with automatic calibration or by ear, remembered per Bluetooth device. Quick settings tile and home screen widget. Needs Android 11+ and a one-time setup with Wireless debugging (no computer needed). Details: [`soundpick/README.md`](soundpick/README.md).

---

## HyperOS notes

- **Keeping the apps running:** set Battery to **No restrictions**, turn on **Autostart**, and lock the app in recent apps (long-press its card → lock), so "clear all" doesn't kill it.
- **Installing over USB/adb:** needs Developer options → **Install via USB**. The phone asks for confirmation the first time each app is installed.
- **Granting permissions over adb:** needs **USB debugging (Security settings)**. Open each app once first, so Android connects its notification listener.
  ```
  adb shell cmd notification allow_listener dev.bestlock.notifall/dev.bestlock.notifall.NotiListener
  adb shell cmd notification allow_listener dev.bestlock.notivault/dev.bestlock.notivault.VaultListener
  adb shell appops set dev.bestlock.notifall TURN_SCREEN_ON allow
  ```

## Building

Needs JDK 17 and the Android SDK (platform 36). Create `local.properties` with your SDK path, or set `ANDROID_HOME`, then:

```
./gradlew assembleDebug          # Windows: gradlew.bat assembleDebug
adb install -r notifall/build/outputs/apk/debug/notifall-debug.apk
adb install -r notivault/build/outputs/apk/debug/notivault-debug.apk
adb install -r soundpick/build/outputs/apk/debug/soundpick-debug.apk
```

Developers and AI assistants: start with [`AGENTS.md`](AGENTS.md).

The project uses plain Java and the Android framework only, with no AndroidX or other dependencies.
