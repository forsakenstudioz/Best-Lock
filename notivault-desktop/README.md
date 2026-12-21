# NotiVault for PC

NotiVault for Windows and Linux saves every notification that pops up on your computer, so you can search and reread it after it's gone. It's a sister app to [NotiVault for Android](../notivault).

## Features

- Saves **every desktop notification** as it arrives, even after you dismiss or clear it
- **Search** titles, messages and app names
- **Filter by app**, with a count for each app
- Open an entry to see the full text, then **Copy** or **Delete** it
- **Keep for** 7 days, 30 days, 90 days, 1 year or forever
- **Exclude apps**, with the option to delete what's already saved from them
- **PIN lock**: when a PIN is set, NotiVault locks whenever you close its window
- Runs quietly in the **system tray**, and can start when you sign in. Use the tray menu to pause saving or quit.
- Light and dark mode follow your system setting
- Everything stays in one SQLite file on your computer. NotiVault never goes online.

## Download

Get it from the repo's releases. Look for the release named **NotiVault for PC**:

- **Windows 10/11:** `NotiVault-Setup-x.y.z.exe` installs it. `NotiVault-x.y.z.exe` is a portable version that runs without installing. The builds aren't code-signed, so SmartScreen may warn you: choose **More info → Run anyway**.
- **Linux:** the `.AppImage` (make it executable, then run it) or the `.deb` for Debian, Ubuntu and Mint.

## How it works

### Windows

Windows writes every toast notification to its own database, `%LOCALAPPDATA%\Microsoft\Windows\Notifications\wpndatabase.db` (SQLite), as soon as it's shown. NotiVault checks that file about once a second, copies it when it has changed, and saves any notification it hasn't seen before.

Windows' official notification-listener API only works for apps installed as MSIX packages, and it asks for permission. Reading the database needs neither.

- A toast stays in the database until you dismiss it from Notification Center. Since NotiVault checks every second, it catches notifications even if you close them quickly.
- When an app updates a notification (for example an edited message), the new text is saved as a new entry.
- App names come from the Start menu. If an app isn't there, the name is made from its app ID.
- Windows only stores notifications that appear in Notification Center. An app whose notifications are turned off in Windows Settings isn't saved.

### Linux

NotiVault runs `dbus-monitor` on your session bus and reads notifications on their way to the desktop's notification server:

- `org.freedesktop.Notifications.Notify`: the standard interface, used by KDE Plasma, XFCE, Cinnamon, MATE, `notify-send` and most apps
- `org.gtk.Notifications.AddNotification`: GNOME's own interface, used by GTK apps and Flatpak apps on GNOME

`dbus-monitor` comes in the `dbus` package (on Debian/Ubuntu: `dbus-bin`), which every desktop distribution already has.

On GNOME the system tray is hidden unless you install the *AppIndicator* extension. Without it, open NotiVault again from the app menu to bring its window back. It keeps saving in the background either way.

## Build

Needs Node.js 22 or newer.

```sh
npm install
npm start            # run it
npm test             # unit tests
npm run dist:win     # Windows installer + portable exe, into dist/ (on Windows)
npm run dist:linux   # AppImage + deb, into dist/ (on Linux)
```

Linux packages can't be built on Windows. The GitHub Actions workflow `.github/workflows/notivault-desktop.yml` builds both platforms. It also runs `scripts/linux-live-check.mjs` under a real D-Bus session with the `dunst` notification daemon, to check the Linux listener against real notifications. Pushing a tag named `notivault-desktop-v1.0.0` publishes a release. It's not marked "latest", so the phone APK release stays on top.

For development, set `NOTIVAULT_DATA` to a folder to keep a test vault separate from your real one.

### Code

| File | What it does |
|---|---|
| `src/main/main.js` | Window, tray, start at login, PIN lock, IPC |
| `src/main/store.js` | The vault (SQLite through Node's built-in `node:sqlite`, so there are no native modules). It also remembers deletions, so Windows can't add a deleted entry back. |
| `src/main/settings.js` | Settings JSON; the PIN is stored as a salted scrypt hash |
| `src/main/sources/windows.js` | Windows database reader and toast XML parser |
| `src/main/sources/linux.js` | `dbus-monitor` reader and parser |
| `src/renderer/` | The window's UI (plain HTML, CSS and JS) |
