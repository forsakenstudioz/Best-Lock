# SoundPick

Choose where media plays: phone speaker, 3.5 mm, USB audio, any connected Bluetooth device, or
several at once, without disconnecting anything. **Sync** keeps the speaker/wired in time with
Bluetooth (which is always late). App, quick settings tile and home screen widget.
Android 11+ (several-at-once needs 12+). For users: see STORE.md. Privacy: PRIVACY.md.

## The big picture

Apps can't change where *all* audio plays: that needs `MODIFY_AUDIO_ROUTING` (and Bluetooth
switching needs `BLUETOOTH_PRIVILEGED`), which only the system and the **adb shell** have. So:

```
 SoundPick app (normal app)                      Helper: Server.java, runs as the adb shell
 ─────────────────────────                       ──────────────────────────────────────────
 MainActivity / PickTile / Widget                started with:
        │  Helper.send("SET 8 AA:BB…")            CLASSPATH=<our base.apk> setsid app_process / dev.bestlock.soundpick.Server
        ▼                                         • routes media: IAudioService.setPreferredDevicesForStrategy
 Helper.java ── Binder transact ───────────────▶ • Bluetooth: BluetoothAdapter.setActiveDevice
        ▲                                         • Sync: Echo.java (capture + delayed copy)
        └── LinkProvider (ContentProvider) ◀───── hands its Binder to the app ("attach")
```

- **Why a Binder via a ContentProvider:** an abstract unix socket was tried first; SELinux blocks
  `untrusted_app → shell` socket connections. The helper instead calls the app's
  `LinkProvider` (`IActivityManager.getContentProviderExternal` + `IContentProvider.call`) and
  hands over its Binder. It watches the app's uid (`registerUidObserverForUids`) and hands it over
  again when the app process restarts (with ~10 s of retries).
- **The helper only answers our app's uid** (and shell/root), and runs each command with
  `Binder.clearCallingIdentity()`: otherwise Android checks the *app's* permissions for things
  like audio capture and refuses (that bug crashed sync once).
- Commands (strings): `PING`, `LIST`, `SET <type> <addr>`, `SETM <type,addr>…`, `AUTO`,
  `SYNC <offsetMs> <gain%> <type,addr>…`, `SYNCADJ <offsetMs> <gain%>`, `STOP`.
  `LIST` returns `D` (devices), `B` (connected Bluetooth audio devices), `C` (current media
  output), `P` (chosen), `S` (sync status) lines, then `END`. Parsed by `Outputs.parse`.
- `Server.VERSION`: bump it whenever the helper changes. The app replaces an older running
  helper automatically (`Starter.start` → `STOP` → start the new one).
- Test the helper without the app: `adb shell "CLASSPATH=$(pm path dev.bestlock.soundpick | grep
  base.apk | cut -d: -f2) app_process / dev.bestlock.soundpick.Server cmd LIST"`. Note: that path
  doesn't go through the Binder, so caller-identity bugs don't show; always test through the app too.

## Features and how they work

- **Pick an output:** `setPreferredDevicesForStrategy` for the strategy that plays
  `USAGE_MEDIA`. Android 11 only has the one-device call (`setPreferredDeviceForStrategy`); the
  helper falls back to it.
- **Several at once:** the same call with a list. The audio engine then drives one playback
  thread to all those devices (seen in `dumpsys media.audio_flinger`). One stream means one
  volume and Bluetooth lags, hence Sync.
- **All Bluetooth devices:** Android exposes only the *active* A2DP device as an output. The helper
  lists connected audio devices (`BluetoothAdapter.createAdapter(AttributionSource)`; outside an
  app you must first call `BluetoothFrameworkInitializer.setBluetoothServiceManager` and have a main
  Looper) and switches with `setActiveDevice`. Android drops the preferred device ~1 s after a
  Bluetooth switch, so the helper re-applies it. Only one Bluetooth device can play at a time.
- **Sync** (`Echo.java`): media → Bluetooth only. The helper registers an `AudioPolicy` mix with
  `ROUTE_FLAG_LOOP_BACK_RENDER` (captures media/game/unknown from all apps but itself, which keep
  playing to Bluetooth), then plays a delayed, gain-scaled copy with `USAGE_ASSISTANCE_ACCESSIBILITY`,
  whose strategy is pointed at the speaker/wired. Delay = measured Bluetooth latency − capture
  latency + the user's per-device offset; a control loop keeps it steady; it pauses on silence.
  Don't use `allowPrivilegedPlaybackCapture` (limits capture to 16 kHz). Apps that set
  `ALLOW_CAPTURE_BY_NONE` can't be copied.
- **Calibration** (`Calibrator.java`): plays chirps as media during sync, records the mic, finds
  the two arrivals by FFT cross-correlation. The phone speaker is added to the copy during the
  measurement as an audible reference (wired headphones can't be heard by the mic; they share the
  speaker's timing). A second run with +150 ms tells which arrival is which. Result saved per
  Bluetooth address (`syncOffset_<MAC>`, `syncGain_<MAC>` in prefs).
- **Widget** (`Widget.java`, RemoteViews) and **tile** (`PickTile.java`) use the same `Helper.tap`.

## Starting the helper without a computer

`Starter.start` tries, in order: an already-running current helper → **root** (`su 2000 -c`) →
**Wireless debugging** (Android 11+). The phone's own adbd is reached on 127.0.0.1:

- `adb/` is our own adb client: `Spake2.java` (BoringSSL-compatible SPAKE2 on edwards25519 with
  BigInteger; its M/N points are generated from seeds and match BoringSSL), `AdbPairing.java`
  (TLS 1.3, exporter label `"adb-label\0"`, HKDF `"adb pairing_auth aes-128-gcm key"`, AES-GCM
  PeerInfo), `AdbShell.java` (CNXN → STLS → TLS with our cert → OPEN `shell:`), `AdbKey.java`
  (RSA key in private storage, hand-built self-signed X.509, adb's public key format),
  `AdbServices.java` (finds ports by mDNS, and by probing 127.0.0.1 across
  `/proc/sys/net/ipv4/ip_local_port_range` for a port that answers CNXN with STLS, because the
  mDNS announcement is often missing after a reboot).
- Pairing: the user opens "Pair device with pairing code"; leaving Settings would close it, so
  the code is typed into a notification with a reply box (`PairReceiver`), or in the app in split
  screen.
- On first run the helper `pm grant`s the app `WRITE_SECURE_SETTINGS`, so the app can switch
  `adb_wifi_enabled` on for a few seconds after a reboot and off again (and, optionally,
  Developer options: "Hide Developer options", for banking apps).
- The start command ends with `& sleep 2`: adbd kills processes still attached to the shell when
  the connection closes, before the helper's `setsid` takes effect.
- After a reboot/update (`AutoStart`), the start runs in `StartService` (a short foreground
  service), because HyperOS freezes background apps mid-start. A job retries when Wi-Fi is back,
  and a job every 3 days reconnects so Android doesn't forget the pairing (it does after 7
  unused days).
- Not done on purpose: keeping a classic adb TCP port open across reboots (to avoid needing
  Wi-Fi). It exposes adb on the network; rejected for user safety.
- Brands that block background starts (Xiaomi, Oppo/Realme/OnePlus, Vivo, Huawei/Honor):
  `Background.java` points users to the right settings page.

## Status (December 2026)

Verified on a Redmi Note 13 Pro 5G (HyperOS, Android 16): picking outputs, several at once,
Bluetooth switching, sync (with the measured delay), widget, tile, pairing, starting the helper
without a computer, replacing the helper after an update, port probing after a reboot.
Not yet verified on a phone: the helper coming back by itself after a real reboot (with Autostart
on), automatic calibration, "Hide Developer options", the light theme.
