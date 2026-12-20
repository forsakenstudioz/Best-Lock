package dev.bestlock.soundpick;

import android.media.AudioDeviceInfo;

import java.util.ArrayList;
import java.util.List;

/** Output devices: which ones can be picked, their names, and the helper's LIST reply. */
public final class Outputs {

    public static final String PACKAGE = "dev.bestlock.soundpick";

    /** One output the user can pick. */
    public static final class Device {
        public final int type;
        public final String address;
        public final String name;
        /** A connected Bluetooth device that isn't the active one: picking it switches Bluetooth over. */
        public final boolean standby;

        public Device(int type, String address, String name) {
            this(type, address, name, false);
        }

        Device(int type, String address, String name, boolean standby) {
            this.type = type;
            this.address = address == null ? "" : address;
            this.name = name == null ? "" : name;
            this.standby = standby;
        }

        /** "8,AA:BB:..." or "2,-" for the helper. */
        public String spec() {
            return type + "," + (address.isEmpty() ? "-" : address);
        }

        public boolean same(int type, String address) {
            return this.type == type && this.address.equalsIgnoreCase(address == null ? "" : address);
        }

        /** "Phone speaker", "Wired headphones", "Bluetooth: Boat Rockerz 450"... */
        public String label() {
            String kind = kind(type);
            if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return kind;
            boolean useful = !name.isEmpty() && !name.equalsIgnoreCase(android.os.Build.MODEL)
                    && !name.equalsIgnoreCase("h2w") && !name.equalsIgnoreCase("null");
            return useful && isBluetooth(type) ? name : useful ? kind + " (" + name + ")" : kind;
        }
    }

    /** The parsed LIST reply. */
    public static final class State {
        public final List<Device> devices = new ArrayList<>();
        /** Where media plays right now. */
        public final List<Device> current = new ArrayList<>();
        /** The output picked in SoundPick; empty means Android decides. */
        public final List<Device> chosen = new ArrayList<>();
        /** Sync mode (Bluetooth plus a delayed copy on speaker/wired) is running. */
        public boolean syncing;
        public int syncOffsetMs, btDelayMs, captureMs, syncGainPct = 100;
        /** What the screen shows, to skip redrawing when nothing changed (ignores live measurements). */
        public String signature = "";

        public boolean isCurrent(Device d) {
            for (Device c : current) if (d.same(c.type, c.address)) return true;
            return false;
        }

        public boolean isChosen(Device d) {
            for (Device c : chosen) if (d.same(c.type, c.address)) return true;
            return false;
        }

        /** The device media is playing on, if it's one of ours. */
        public Device playing() {
            for (Device d : devices) if (isCurrent(d)) return d;
            return null;
        }

        /** All devices media is playing on. */
        public List<Device> playingAll() {
            List<Device> out = new ArrayList<>();
            for (Device d : devices) if (isCurrent(d)) out.add(d);
            return out;
        }

        /** The chosen devices, with their names. */
        public List<Device> chosenAll() {
            List<Device> out = new ArrayList<>();
            for (Device d : devices) if (isChosen(d)) out.add(d);
            return out;
        }

        /** "Phone speaker + CMF Neckband Pro" */
        public String playingLabel() {
            List<Device> all = playingAll();
            if (all.isEmpty()) return "Automatic";
            StringBuilder sb = new StringBuilder();
            for (Device d : all) sb.append(sb.length() > 0 ? " + " : "").append(d.label());
            return sb.toString();
        }
    }

    public static State parse(String reply) {
        State s = new State();
        s.signature = reply.replaceAll("(?m)^(S\t[^\t]*\t[^\t]*\t[^\t]*)\t[^\t]*", "$1");
        for (String line : reply.split("\n")) {
            String[] f = line.split("\t", -1);
            try {
                switch (f[0]) {
                    case "D":
                        if (s.devices.stream().noneMatch(d -> d.same(Integer.parseInt(f[2]), f[3])))
                            s.devices.add(new Device(Integer.parseInt(f[2]), f[3], f[4]));
                        break;
                    case "B": {   // connected Bluetooth device: f[1] address, f[2] name
                        Device fresh = null;
                        for (int i = 0; i < s.devices.size(); i++) {
                            Device d = s.devices.get(i);
                            if (isBluetooth(d.type) && d.address.equalsIgnoreCase(f[1])) {
                                // the active one: keep it, but use the name the user gave it
                                if (!f[2].isEmpty()) s.devices.set(i, new Device(d.type, d.address, f[2]));
                                fresh = d;
                            }
                        }
                        if (fresh == null) s.devices.add(new Device(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, f[1], f[2], true));
                        break;
                    }
                    case "S":
                        s.syncing = "1".equals(f[1]);
                        s.syncOffsetMs = Integer.parseInt(f[2]);
                        s.btDelayMs = Integer.parseInt(f[3]);
                        s.captureMs = Integer.parseInt(f[4]);
                        s.syncGainPct = Integer.parseInt(f[5]);
                        break;
                    case "C":
                        if (s.current.stream().anyMatch(d -> d.same(Integer.parseInt(f[1]), f[2]))) break;
                        s.current.add(new Device(Integer.parseInt(f[1]), f[2], ""));
                        break;
                    case "P":
                        if (s.chosen.stream().anyMatch(d -> d.same(Integer.parseInt(f[1]), f[2]))) break;
                        s.chosen.add(new Device(Integer.parseInt(f[1]), f[2], ""));
                        break;
                }
            } catch (RuntimeException ignored) {
            }
        }
        s.devices.sort((a, b) -> rank(a.type) != rank(b.type) ? rank(a.type) - rank(b.type)
                : Boolean.compare(a.standby, b.standby));
        return s;
    }

    /** Outputs you'd play music on (not the earpiece, call audio or internal ones). */
    public static boolean isPickable(int type) {
        return rank(type) < 99;
    }

    private static int rank(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return 0;
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return 1;
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: return 2;
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:
            case AudioDeviceInfo.TYPE_HEARING_AID: return 3;
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC:
            case AudioDeviceInfo.TYPE_LINE_ANALOG:
            case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_AUX_LINE:
            case AudioDeviceInfo.TYPE_DOCK: return 4;
            default: return 99;
        }
    }

    public static boolean isBluetooth(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                || type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_HEARING_AID;
    }

    public static String kind(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "Phone speaker";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: return "Wired headphones (3.5 mm)";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: return "Wired headset (3.5 mm)";
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "USB audio";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: return "Bluetooth";
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER: return "Bluetooth LE";
            case AudioDeviceInfo.TYPE_HEARING_AID: return "Hearing aid";
            case AudioDeviceInfo.TYPE_HDMI:
            case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC: return "HDMI";
            case AudioDeviceInfo.TYPE_DOCK: return "Dock";
            default: return "Line out";
        }
    }

    private Outputs() {
    }
}
