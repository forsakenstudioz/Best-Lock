# SoundPick privacy policy

Last updated: 20 December 2026

SoundPick lets you choose where your phone plays media (phone speaker, wired headphones, USB or Bluetooth devices, or several at once) and keeps Bluetooth in time with the other outputs. This page explains what SoundPick uses, what it keeps and what it shares.

## In short

SoundPick collects nothing and sends nothing anywhere. It has no ads, analytics, accounts or tracking. Everything it does happens on your phone.

## The helper and Wireless debugging

Android doesn't let normal apps change where all audio plays. SoundPick therefore starts a small helper with the rights of Android's own debugging tools ("adb"), using one of these, as you choose:

- **Wireless debugging** (Developer options, Android 11+): you pair SoundPick once with a pairing code. SoundPick then connects to your phone's own Wireless debugging (on the phone itself, address 127.0.0.1) to start the helper, for example after the phone restarts. It never connects to other devices.
- **Root**, if your phone is rooted.
- **A computer** with adb, if you prefer.

The helper only routes audio: it chooses outputs, switches the active Bluetooth device, and (in sync mode) plays a delayed copy of media on the speaker or wired headphones. When it first runs, it allows SoundPick to switch Wireless debugging (and, if you ask for it, Developer options) on and off, so SoundPick can turn them on for a few seconds after a restart and off again.

For pairing, SoundPick creates its own key on your phone. The key never leaves the phone except as the public part handed to your phone's Wireless debugging during pairing.

## Audio

- **Sync mode** copies the sound that media apps play, delays it and plays it on the speaker or wired headphones. The audio is processed in memory as it plays. It is never recorded to storage and never sent anywhere.
- **Calibration** (only when you tap Calibrate) plays a few beeps and listens with the microphone for about 10 seconds to measure the delay. The recording is analysed in memory, then discarded. Nothing is stored or sent.

## What SoundPick keeps on your phone

- Your choices: outputs, "several at once", sync on/off, and for each Bluetooth device its delay and volume (stored with the device's Bluetooth address, so each device gets its own settings).
- Whether pairing is done, and SoundPick's pairing key.

This stays in SoundPick's private storage. Uninstalling SoundPick deletes it. Backup of SoundPick's data is turned off.

## Internet

SoundPick's internet permission is used only to talk to your phone's own Wireless debugging over the phone's internal address (127.0.0.1). SoundPick makes no other network connections.

## Permissions

- **Microphone:** only during calibration, as above.
- **Notifications:** to let you type the pairing code without leaving Settings, and to show "Starting SoundPick…" for a few seconds after a restart.
- **Run at startup:** to start the helper again after the phone restarts.
- **Foreground service:** the few seconds of "Starting SoundPick…", so the phone doesn't pause SoundPick halfway.
- **Network state, internet:** for Wireless debugging on the phone itself, as above.
- **Write secure settings:** granted by the helper, not by you. Lets SoundPick switch Wireless debugging (and, if you ask, Developer options) on for a few seconds after a restart and off again.

## Children

SoundPick isn't directed at children and collects no data from anyone.

## Contact

Questions about this policy: open an issue at https://github.com/forsakenstudioz/Best-Lock/issues
