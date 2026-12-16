# Best Lock

An open-source, Good Lock–style customisation suite for Xiaomi **HyperOS** (and other Android 10+ phones).

> Not affiliated with Samsung or Xiaomi. Best Lock is an independent project that brings similar *kinds* of customisation to non-Samsung phones.

## Modules

| Module | Status | What it does |
|---|---|---|
| **Icon Rain** | ✅ Working | When a notification arrives, that app's icon rains across the lock screen |

More modules are planned.

---

## Icon Rain

When a notification arrives, a shower of that app's icon (WhatsApp, Discord, …) falls across the lock screen for a few seconds.

**Styles:** Rain · Snow · Bubbles · Sparkle · Burst

**Features**
- **Dark mode for screen-off:** on AMOLED screens only the icons light up, on pure black, then the screen switches off again. Tap to stop it and see the lock screen.
- **Glow** in each app's own colour, and **depth blur** (far icons are small, faint and soft)
- **Choose apps:** every app, or only the ones you tick
- **Per-app settings:** each app can have its own style, amount and size
- **Quiet hours:** no effect during set times, e.g. 23:00–07:00
- **Pocket check:** skipped when the phone is in a pocket or face down
- Skips silent notifications, ongoing ones (music, downloads) and anything Do Not Disturb blocks
- **Recent notifications** log in the app shows what happened to each notification and why

### How it works

- `NotiListener` is a `NotificationListenerService`. It hears new notifications and applies the filters.
- `RainService` is an `AccessibilityService` used **only** for its overlay window type, which Android draws above the lock screen. It doesn't read screen content (`canRetrieveWindowContent="false"`), and its window ignores touches unless it's in dark mode.
- `RainView` is the particle engine for all styles.
- HyperOS can wake the screen for a notification just before the app hears about it. `RainService` notices that the display hasn't actually turned on yet and uses dark mode, so the lock screen never flashes.

### Requirements

- Android 10 (API 29) or newer
- **Notification access** for Icon Rain
- **Accessibility → Icon Rain lock screen effect** turned on
- Android 14 and newer: **Turn screen on** permission for screen-off mode (Settings → Apps → Special app access → Turn screen on)

### HyperOS notes

- If you install from an APK file, Android 13+ blocks the accessibility permission at first. Go to App info → ⋮ → **Allow restricted settings**, then turn it on.
- To stop HyperOS from killing it, set Battery to **No restrictions** and turn on **Autostart**.
- Installing over USB/adb needs Developer options → **Install via USB**.
- Granting permissions over adb needs **USB debugging (Security settings)**:
  ```
  adb shell cmd notification allow_listener dev.iconrain/dev.iconrain.NotiListener
  adb shell settings put secure enabled_accessibility_services dev.iconrain/dev.iconrain.RainService
  adb shell settings put secure accessibility_enabled 1
  adb shell appops set dev.iconrain TURN_SCREEN_ON allow
  ```

## Building

Needs JDK 17 and the Android SDK (platform 36). Create `local.properties` with your SDK path, or set `ANDROID_HOME`, then:

```
./gradlew assembleDebug          # Windows: gradlew.bat assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The project uses plain Java and the Android framework only, with no AndroidX or other dependencies.
