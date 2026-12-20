# SoundPick: Play Store listing

## App name
SoundPick: Sound Output Picker

## Short description (max 80)
Pick where sound plays: speaker, wired, Bluetooth, or all at once, in sync.

## Full description
Choose where your phone plays music and videos, without disconnecting anything.

Plug in wired headphones while Bluetooth earbuds are connected, and Android picks for you. SoundPick gives the choice back, like picking the sound output on a computer:

• Phone speaker, 3.5 mm headphones, USB audio or any connected Bluetooth device: tap one and the sound moves there. Everything else stays connected.
• Several connected Bluetooth devices? All of them are listed; pick the one to play on.
• Play on several at once: speaker + wired + Bluetooth together.
• Sync: Bluetooth is always a little late. SoundPick delays the speaker and wired headphones to match, so they play in time. Calibrate it automatically with the microphone, or set it by ear. Every Bluetooth device remembers its own delay and volume.
• Separate volume for the speaker/wired copy, to balance it against Bluetooth.
• Quick settings tile and home screen widget.
• Light and dark theme.

How it works
Android doesn't let apps choose where all sound plays. SoundPick uses Android's own, official Wireless debugging (in Developer options) on your phone itself to start a small helper that only routes audio. Setup takes about two minutes, once, with no computer. After a restart SoundPick turns Wireless debugging on for a few seconds, starts the helper and turns it off again. Rooted phones and a computer (adb) work too.

Good to know
• Needs Android 11 or newer. Playing on several outputs at once needs Android 12 or newer.
• The one-time setup and the start after a restart need a Wi-Fi connection (any Wi-Fi, even another phone's hotspot; no internet needed).
• Only one Bluetooth device can play at a time; that's Android's Bluetooth audio.
• Sync copies what media apps play. A few streaming apps block that; their sound then plays on Bluetooth only.
• Calls and ringtones keep using Android's own choice.

Private by design: no ads, no accounts, no tracking. SoundPick doesn't use the internet and sends nothing anywhere.

## Category
Music & Audio

## Tags
audio output, bluetooth, headphones, speaker, sound

## Data safety form
- Does the app collect or share any of the required user data types? **No.**
- Is all user data encrypted in transit? Not applicable (no data transferred).
- Do you provide a way for users to request that their data is deleted? Not applicable (no data collected; uninstalling deletes local settings).
Note for review: microphone audio is used only during user-started calibration, processed in memory on the device, never stored or transmitted (Data safety counts only data sent off the device).

## App content declarations
- Ads: No
- Target audience: 13+ (not designed for children)
- Foreground service: type shortService (no declaration needed)
- Sensitive permissions: RECORD_AUDIO (calibration of Bluetooth sync, user-started)

## Privacy policy URL
https://github.com/forsakenstudioz/Best-Lock/blob/main/soundpick/PRIVACY.md

## Notes for the reviewer (App access)
The app needs a one-time setup with Android's Wireless debugging (Developer options) to start its audio-routing helper; this is explained in the app. To test: Settings > About phone > tap Build number 7 times; open SoundPick and follow "Pair". Alternatively, with adb: the command is shown in the app under "Or from a computer".

## Screenshots to take
1. Output list with speaker, wired and a Bluetooth device
2. "Play on several at once" with ticks
3. Sync card (calibrate + sliders)
4. Widget on the home screen
5. Quick settings tile dialog
6. Light theme version of 1
