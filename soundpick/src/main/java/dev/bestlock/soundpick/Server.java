package dev.bestlock.soundpick;

import android.content.AttributionSource;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Process;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The SoundPick helper. It is not part of the app's normal process: it is started from a computer
 * (adb over USB or wireless debugging) with
 *
 *   adb shell "CLASSPATH=$(pm path dev.bestlock.soundpick | grep base.apk | cut -d: -f2) setsid app_process / dev.bestlock.soundpick.Server"
 *
 * so it runs with the adb shell's rights, which include changing audio routing. Apps can't do that
 * by themselves. It hands the app a Binder (through the app's LinkProvider) and answers only the app.
 * When the app's process dies and comes back, the helper notices and hands it over again.
 *
 * Commands (one string in, one string out):
 *   PING                 -> OK <version>
 *   LIST                 -> D/C/P lines (devices, current media output, chosen output), then END
 *   SET <type> <address> -> OK | ERR <reason>   (address "-" for none)
 *   AUTO                 -> OK | ERR <reason>   (let Android decide again)
 *   STOP                 -> OK, then the helper exits
 */
public final class Server {

    public static final int VERSION = 7;
    public static final String DESCRIPTOR = "dev.bestlock.soundpick.Helper";
    public static final int CALL = IBinder.FIRST_CALL_TRANSACTION;
    public static final String AUTHORITY = Outputs.PACKAGE + ".link";

    private static final int ROLE_OUTPUT = 2;   // AudioDeviceAttributes.ROLE_OUTPUT
    private static final String SHELL = "com.android.shell";

    private static int appUid = -1;
    private static Handler main;
    private static final Link link = new Link();
    private static volatile boolean delivered;

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("cmd")) {   // one-off command, for testing from adb
            Looper.prepareMainLooper();
            System.out.println(handle(String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))));
            System.out.flush();
            if (Echo.on()) {   // testing sync: let it run a while, then put things back
                for (int i = 0; i < 20; i++) {
                    SystemClock.sleep(1000);
                    System.out.println(Echo.status());
                    System.out.flush();
                }
                handle("AUTO");
            }
            System.exit(0);   // Bluetooth leaves threads running
        }
        Looper.prepareMainLooper();
        main = new Handler(Looper.myLooper());
        // A failure in a side thread (like sync) must never take the whole helper down.
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> log("thread " + t.getName() + " failed: " + e));
        appUid = appUid();
        if (appUid < 0) {
            System.out.println("SoundPick isn't installed.");
            return;
        }
        boolean ok = false;
        for (int i = 0; i < 20 && !ok; i++) {
            ok = deliver();
            if (!ok) SystemClock.sleep(500);
        }
        if (!ok) {
            System.out.println("Couldn't reach the SoundPick app. Is it installed for this user?");
            return;
        }
        watchApp();
        watchDevices();
        // Lets the app switch Wireless debugging on by itself after a restart (see Starter).
        try {
            Runtime.getRuntime().exec(new String[]{"pm", "grant", Outputs.PACKAGE,
                    "android.permission.WRITE_SECURE_SETTINGS"}).waitFor();
            // Xiaomi's Autostart switch (an app op only Xiaomi has; harmless elsewhere). HyperOS may
            // reset it, so the app still asks the user to switch it on.
            String m = (android.os.Build.MANUFACTURER + android.os.Build.BRAND).toLowerCase(java.util.Locale.ROOT);
            if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco"))
                Runtime.getRuntime().exec(new String[]{"appops", "set", Outputs.PACKAGE, "10008", "allow"}).waitFor();
        } catch (Exception e) {
            log("grant: " + e);
        }
        System.out.println("SoundPick helper " + VERSION + " started (pid " + Process.myPid() + "). You can close this window.");
        System.out.flush();
        Looper.loop();
    }

    /** The Binder the app talks to. */
    static final class Link extends Binder {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (code != CALL) return super.onTransact(code, data, reply, flags);
            int uid = Binder.getCallingUid();
            if (uid != appUid && uid != 0 && uid != 2000) return false;
            data.enforceInterface(DESCRIPTOR);
            String cmd = data.readString();
            reply.writeNoException();
            // Act as ourselves (the shell), not as the app that called: Android checks the caller's
            // permissions for things like audio capture, and the app doesn't have them.
            long id = Binder.clearCallingIdentity();
            try {
                reply.writeString(handle(cmd == null ? "" : cmd.trim()));
            } finally {
                Binder.restoreCallingIdentity(id);
            }
            if ("STOP".equals(cmd)) main.postDelayed(() -> System.exit(0), 200);
            return true;
        }
    }

    static String handle(String line) {
        String[] p = line.split(" ");
        try {
            switch (p[0]) {
                case "PING":
                    return "OK " + VERSION;
                case "LIST":
                    return list();
                case "SET":
                case "SETM": {
                    stopSync();
                    List<String[]> want = new ArrayList<>();
                    if (p[0].equals("SET")) {
                        want.add(new String[]{p[1], p.length > 2 ? p[2] : "-"});
                    } else {
                        for (int i = 1; i < p.length; i++) want.add(p[i].split(",", -1));
                    }
                    return setPreferred(want);
                }
                case "SYNC": {   // SYNC <offsetMs> <gain%> <bluetooth type,addr> <local type,addr>...
                    List<String[]> bt = new ArrayList<>(), local = new ArrayList<>();
                    for (int i = 3; i < p.length; i++) {
                        String[] ta = p[i].split(",", -1);
                        (Outputs.isBluetooth(Integer.parseInt(ta[0])) ? bt : local).add(ta);
                    }
                    if (bt.size() != 1 || local.isEmpty()) return "ERR sync needs one Bluetooth and one other output";
                    Echo.stopRunning();
                    String r = setPreferred(bt);                       // media: Bluetooth only
                    if (!r.startsWith("OK")) return r;
                    setStrategy(Echo.COPY_USAGE, local);               // the copy: speaker / wired
                    syncLocal = local;
                    return Echo.start(Integer.parseInt(p[1]), Integer.parseInt(p[2]) / 100f);
                }
                case "SYNCADJ":  // SYNCADJ <offsetMs> <gain%>
                    return Echo.adjust(Integer.parseInt(p[1]), Integer.parseInt(p[2]) / 100f);
                case "AUTO":
                    stopSync();
                    call(audioService(), "removePreferredDevicesForStrategy", mediaStrategy());
                    return "OK";
                case "STOP":
                    return "OK";
                default:
                    return "ERR unknown command";
            }
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            log(line + " failed: " + c);
            return "ERR " + c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }

    // ---- handing the Binder to the app ----

    /** Calls the app's LinkProvider with our Binder. This starts the app's process if needed. */
    private static synchronized boolean deliver() {
        Bundle extras = new Bundle();
        extras.putBinder("link", link);
        extras.putInt("version", VERSION);
        Bundle r = callApp("attach", extras);
        if (r == null) return false;
        try {
            IBinder old = r.getBinder("old");
            if (old != null && old != link && old.isBinderAlive()) send(old, "STOP");   // an earlier helper
            IBinder app = r.getBinder("app");
            if (app != null) app.linkToDeath(() -> delivered = false, 0);
        } catch (Exception e) {
            log("link: " + e);
        }
        delivered = true;
        return true;
    }

    private static Bundle callApp(String method, Bundle extras) {
        Object am = null;
        IBinder token = new Binder();
        try {
            am = activityManager();
            Object holder = call(am, "getContentProviderExternal", AUTHORITY, 0, token, "SoundPick");
            if (holder == null) return null;
            Object provider = holder.getClass().getField("provider").get(holder);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                AttributionSource me = new AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build();
                return (Bundle) call(provider, "call", me, AUTHORITY, method, null, extras);
            }
            // Android 11: call(callingPackage, featureId, authority, method, arg, extras)
            return (Bundle) call(provider, "call", SHELL, null, AUTHORITY, method, null, extras);
        } catch (Throwable t) {
            log(method + " failed: " + (t.getCause() != null ? t.getCause() : t));
            return null;
        } finally {
            if (am != null) {
                try {
                    call(am, "removeContentProviderExternalAsUser", AUTHORITY, token, 0);
                } catch (Throwable t) {
                    try {
                        call(am, "removeContentProviderExternal", AUTHORITY, token);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    /** Tells the app when an output is plugged in or goes away, so its widget can update. */
    private static void watchDevices() {
        Runnable tell = () -> new Thread(() -> callApp("changed", new Bundle())).start();
        try {
            android.media.AudioManager am = android.media.AudioManager.class.getConstructor().newInstance();
            long since = SystemClock.uptimeMillis();
            am.registerAudioDeviceCallback(new android.media.AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
                    if (SystemClock.uptimeMillis() - since < 2000) return;   // the initial list
                    later(tell);
                }

                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
                    later(tell);
                }
            }, main);
        } catch (Throwable t) {
            log("can't watch devices: " + (t.getCause() != null ? t.getCause() : t));
        }
    }

    private static Runnable pendingTell;

    private static void later(Runnable r) {
        if (pendingTell != null) main.removeCallbacks(pendingTell);
        pendingTell = r;
        main.postDelayed(r, 1000);
    }

    /**
     * Android tells us whenever the app's process state changes. If the app came back after being
     * killed, it has lost our Binder, so we hand it over again.
     */
    private static void watchApp() {
        Binder observer = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return false;
                try {
                    data.enforceInterface("android.app.IUidObserver");
                    int uid = data.readInt();
                    if (uid == appUid && !delivered) main.post(Server::scheduleRedeliver);
                } catch (Throwable ignored) {
                }
                return true;
            }
        };
        observer.attachInterface(null, "android.app.IUidObserver");
        try {
            Object proxy = Class.forName("android.app.IUidObserver$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, observer);
            int which = 1 | 2 | 8;   // process state, gone, active
            Object am = activityManager();
            try {
                call(am, "registerUidObserverForUids", proxy, which, -1, SHELL, new int[]{appUid});
            } catch (NoSuchMethodException e) {
                call(am, "registerUidObserver", proxy, which, -1, SHELL);
            }
        } catch (Throwable t) {
            log("can't watch the app: " + (t.getCause() != null ? t.getCause() : t));
        }
    }

    private static int tries;

    /**
     * Hands the Binder over again. Right after an update or a restart the app may not be up yet, or
     * Android may not have published its provider, so keep trying for about 10 seconds.
     */
    private static final Runnable redeliver = new Runnable() {
        @Override
        public void run() {
            if (delivered) return;
            if (appRunning() && deliver()) return;
            if (++tries < 20) main.postDelayed(this, 500);
        }
    };

    private static void scheduleRedeliver() {
        tries = 0;
        main.removeCallbacks(redeliver);
        main.postDelayed(redeliver, 150);
    }

    private static boolean appRunning() {
        try {
            List<?> procs = (List<?>) call(activityManager(), "getRunningAppProcesses");
            if (procs == null) return false;
            for (Object p : procs) if (p.getClass().getField("uid").getInt(p) == appUid) return true;
        } catch (Throwable t) {
            log("process list failed: " + t);
        }
        return false;
    }

    static String send(IBinder b, String cmd) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeString(cmd);
            b.transact(CALL, data, reply, 0);
            reply.readException();
            return reply.readString();
        } catch (Exception e) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // ---- bluetooth ----

    private static final android.os.ParcelUuid A2DP_SINK =
            android.os.ParcelUuid.fromString("0000110B-0000-1000-8000-00805F9B34FB");
    private static Object bt;

    /** A BluetoothAdapter speaking for the shell (which may manage Bluetooth). */
    private static android.bluetooth.BluetoothAdapter adapter() throws Exception {
        if (bt == null) {
            // In an app, Android wires Bluetooth to its system service at startup; here we do it ourselves.
            try {
                Class<?> init = Class.forName("android.bluetooth.BluetoothFrameworkInitializer");
                Class<?> bsm = Class.forName("android.os.BluetoothServiceManager");
                init.getMethod("setBluetoothServiceManager", bsm).invoke(null, bsm.getConstructor().newInstance());
            } catch (Throwable t) {
                log("bluetooth init: " + (t.getCause() != null ? t.getCause() : t));
            }
            AttributionSource me = new AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build();
            bt = android.bluetooth.BluetoothAdapter.class.getMethod("createAdapter", AttributionSource.class)
                    .invoke(null, me);
        }
        return (android.bluetooth.BluetoothAdapter) bt;
    }

    /** Connected Bluetooth devices that can play music. Android only routes audio to the active one. */
    private static List<android.bluetooth.BluetoothDevice> btAudioDevices() {
        List<android.bluetooth.BluetoothDevice> out = new ArrayList<>();
        try {
            for (android.bluetooth.BluetoothDevice d : adapter().getBondedDevices()) {
                if (!(Boolean) d.getClass().getMethod("isConnected").invoke(d)) continue;
                boolean audio = false;
                android.os.ParcelUuid[] uuids = d.getUuids();
                if (uuids != null) for (android.os.ParcelUuid u : uuids) if (A2DP_SINK.equals(u)) audio = true;
                android.bluetooth.BluetoothClass c = d.getBluetoothClass();
                if (c != null && c.getMajorDeviceClass() == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO)
                    audio = true;
                if (audio) out.add(d);
            }
        } catch (Throwable t) {
            log("bluetooth list failed: " + (t.getCause() != null ? t.getCause() : t));
        }
        return out;
    }

    private static List<?> btActive() {
        try {
            Object r = adapter().getClass().getMethod("getActiveDevices", int.class).invoke(adapter(), 2 /* A2DP */);
            if (r instanceof List) return (List<?>) r;
        } catch (Throwable t) {
            log("active bluetooth unknown: " + (t.getCause() != null ? t.getCause() : t));
        }
        return Collections.emptyList();
    }

    /** Makes this Bluetooth device the one Android plays audio on, and waits until its output appears. */
    private static boolean activateBluetooth(String address) throws Exception {
        for (Object a : btActive()) if (address.equalsIgnoreCase(String.valueOf(a))) return false;
        android.bluetooth.BluetoothDevice dev = adapter().getRemoteDevice(address.toUpperCase());
        Object ok = adapter().getClass().getMethod("setActiveDevice", android.bluetooth.BluetoothDevice.class, int.class)
                .invoke(adapter(), dev, 0 /* ACTIVE_DEVICE_AUDIO */);
        if (!Boolean.TRUE.equals(ok)) throw new IllegalStateException("Bluetooth refused to switch to " + address);
        for (int i = 0; i < 40; i++) {   // up to 4 s
            if (hasOutput(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, address)) break;
            SystemClock.sleep(100);
        }
        return true;
    }

    private static boolean hasOutput(int type, String address) throws Exception {
        for (AudioDeviceInfo d : outputs())
            if (d.getType() == type && address.equalsIgnoreCase(d.getAddress())) return true;
        return false;
    }

    static AudioDeviceInfo[] outputs() throws Exception {
        return (AudioDeviceInfo[]) Class.forName("android.media.AudioManager")
                .getMethod("getDevicesStatic", int.class).invoke(null, 2 /* GET_DEVICES_OUTPUTS */);
    }

    // ---- audio ----

    private static String list() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (AudioDeviceInfo d : outputs()) {
            if (!Outputs.isPickable(d.getType())) continue;
            sb.append("D\t").append(d.getId()).append('\t').append(d.getType()).append('\t')
                    .append(clean(d.getAddress())).append('\t').append(clean(String.valueOf(d.getProductName())))
                    .append('\n');
        }
        for (android.bluetooth.BluetoothDevice d : btAudioDevices()) {
            String name = null;
            try {
                name = (String) d.getClass().getMethod("getAlias").invoke(d);
            } catch (Throwable ignored) {
            }
            if (name == null) name = d.getName();
            sb.append("B\t").append(d.getAddress()).append('\t').append(clean(name)).append('\n');
        }
        for (Object a : currentMedia()) sb.append("C\t").append(attrLine(a)).append('\n');
        Object pref = call(audioService(), "getPreferredDevicesForStrategy", mediaStrategy());
        if (pref instanceof List) for (Object a : (List<?>) pref) sb.append("P\t").append(attrLine(a)).append('\n');
        String sync = Echo.status();
        if (sync != null) {
            sb.append(sync).append('\n');
            for (String[] ta : syncLocal) {   // the copy plays here too
                String line = ta[0] + "\t" + (ta.length > 1 && !"-".equals(ta[1]) ? ta[1] : "");
                sb.append("P\t").append(line).append('\n').append("C\t").append(line).append('\n');
            }
        }
        return sb.append("END").toString();
    }

    /** Plays media on these outputs ({type, address} each; address "-" for none). */
    private static String setPreferred(List<String[]> want) throws Exception {
        Class<?> ada = Class.forName("android.media.AudioDeviceAttributes");
        List<Object> devs = new ArrayList<>();
        boolean switchedBt = false;
        for (String[] ta : want) {
            int type = Integer.parseInt(ta[0]);
            String address = ta.length > 1 && !"-".equals(ta[1]) ? ta[1] : "";
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && !address.isEmpty()) switchedBt |= activateBluetooth(address);
            devs.add(ada.getConstructor(int.class, int.class, String.class).newInstance(ROLE_OUTPUT, type, address));
        }
        // After a Bluetooth switch Android tidies up the old device a moment later and drops the choice
        // with it, so check and set it again.
        for (int i = 0; i < (switchedBt ? 4 : 1); i++) {
            Object r = call(audioService(), "setPreferredDevicesForStrategy", mediaStrategy(), devs);
            if (r instanceof Integer && (Integer) r != 0) return "ERR audio system said " + r;
            if (!switchedBt) break;
            SystemClock.sleep(700);
            Object now = call(audioService(), "getPreferredDevicesForStrategy", mediaStrategy());
            if (now instanceof List && ((List<?>) now).size() == devs.size()) break;
        }
        return "OK";
    }

    private static List<String[]> syncLocal = Collections.emptyList();

    private static void stopSync() throws Exception {
        if (!Echo.on()) return;
        Echo.stopRunning();
        setStrategy(Echo.COPY_USAGE, Collections.emptyList());
        syncLocal = Collections.emptyList();
    }

    /** Points the strategy that plays this usage at these outputs (none: Android decides). */
    private static void setStrategy(int usage, List<String[]> outputs) throws Exception {
        AudioAttributes aa = new AudioAttributes.Builder().setUsage(usage).build();
        Class<?> c = Class.forName("android.media.audiopolicy.AudioProductStrategy");
        int id = -1;
        for (Object st : (List<?>) c.getMethod("getAudioProductStrategies").invoke(null)) {
            if ((Boolean) c.getMethod("supportsAudioAttributes", AudioAttributes.class).invoke(st, aa)) {
                id = (Integer) c.getMethod("getId").invoke(st);
                break;
            }
        }
        if (id < 0 || id == mediaStrategy()) throw new IllegalStateException("no separate strategy for usage " + usage);
        Class<?> ada = Class.forName("android.media.AudioDeviceAttributes");
        List<Object> devs = new ArrayList<>();
        for (String[] ta : outputs) {
            devs.add(ada.getConstructor(int.class, int.class, String.class).newInstance(ROLE_OUTPUT,
                    Integer.parseInt(ta[0]), ta.length > 1 && !"-".equals(ta[1]) ? ta[1] : ""));
        }
        if (devs.isEmpty()) call(audioService(), "removePreferredDevicesForStrategy", id);
        else call(audioService(), "setPreferredDevicesForStrategy", id, devs);
    }

    /** Where media is playing right now. */
    private static List<?> currentMedia() {
        AudioAttributes media = mediaAttributes();
        try {
            Class<?> as = Class.forName("android.media.AudioSystem");
            for (Method m : as.getMethods()) {
                if (!m.getName().equals("getDevicesForAttributes")) continue;
                Class<?>[] t = m.getParameterTypes();
                Object r = t.length == 2 ? m.invoke(null, media, false) : t.length == 1 ? m.invoke(null, media) : null;
                if (r instanceof List) return (List<?>) r;
            }
        } catch (Throwable t) {
            log("current output unknown: " + t);
        }
        return Collections.emptyList();
    }

    private static String attrLine(Object a) throws Exception {
        Class<?> c = a.getClass();
        int type = (Integer) c.getMethod("getType").invoke(a);
        String address = (String) c.getMethod("getAddress").invoke(a);
        return type + "\t" + clean(address);
    }

    private static AudioAttributes mediaAttributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    private static int strategy = -1;

    private static int mediaStrategy() throws Exception {
        if (strategy >= 0) return strategy;
        Class<?> c = Class.forName("android.media.audiopolicy.AudioProductStrategy");
        List<?> all = (List<?>) c.getMethod("getAudioProductStrategies").invoke(null);
        Method supports = c.getMethod("supportsAudioAttributes", AudioAttributes.class);
        for (Object s : all) {
            if ((Boolean) supports.invoke(s, mediaAttributes())) {
                strategy = (Integer) c.getMethod("getId").invoke(s);
                return strategy;
            }
        }
        throw new IllegalStateException("no media strategy");
    }

    private static Object audio;

    private static Object audioService() throws Exception {
        if (audio == null) audio = service("audio", "android.media.IAudioService$Stub");
        return audio;
    }

    private static Object activity;

    private static Object activityManager() throws Exception {
        if (activity == null) activity = service("activity", "android.app.IActivityManager$Stub");
        return activity;
    }

    private static Object service(String name, String stub) throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, name);
        return Class.forName(stub).getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    /** Calls the method with this name and argument count (signatures differ between Android versions). */
    private static Object call(Object target, String name, Object... args) throws Exception {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == args.length) {
                return m.invoke(target, args);
            }
        }
        // Android 11 only has the one-device versions of the routing calls.
        switch (name) {
            case "setPreferredDevicesForStrategy": {
                List<?> devs = (List<?>) args[1];
                return call(target, "setPreferredDeviceForStrategy", args[0], devs.get(0));
            }
            case "getPreferredDevicesForStrategy": {
                Object one = call(target, "getPreferredDeviceForStrategy", args[0]);
                return one == null ? Collections.emptyList() : Collections.singletonList(one);
            }
            case "removePreferredDevicesForStrategy":
                return call(target, "removePreferredDeviceForStrategy", args[0]);
        }
        throw new NoSuchMethodException(name);
    }

    // ---- misc ----

    private static int appUid() {
        try {
            Object pm = service("package", "android.content.pm.IPackageManager$Stub");
            for (Method m : pm.getClass().getMethods()) {
                if (!m.getName().equals("getPackageUid")) continue;
                Class<?>[] t = m.getParameterTypes();
                if (t.length == 3 && t[1] == long.class) return (Integer) m.invoke(pm, Outputs.PACKAGE, 0L, 0);
                if (t.length == 3 && t[1] == int.class) return (Integer) m.invoke(pm, Outputs.PACKAGE, 0, 0);
            }
        } catch (Throwable t) {
            log("app uid unknown: " + t);
        }
        return -1;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ');
    }

    private static void log(String msg) {
        android.util.Log.w("SoundPickHelper", msg);
    }

    private Server() {
    }
}
