package dev.bestlock.soundpick.adb;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Finds this phone's own wireless-debugging ports, which Android announces on the local network. */
public final class AdbServices {

    public static final String CONNECT = "_adb-tls-connect._tcp";
    public static final String PAIRING = "_adb-tls-pairing._tcp";

    /** The port, or -1 if this phone doesn't announce one within the time. */
    @SuppressWarnings("deprecation")
    public static int find(Context c, String type, long timeoutMs) {
        NsdManager nsd = c.getSystemService(NsdManager.class);
        AtomicInteger port = new AtomicInteger(-1);
        CountDownLatch done = new CountDownLatch(1);
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override
            public void onServiceFound(NsdServiceInfo info) {
                nsd.resolveService(info, new NsdManager.ResolveListener() {
                    @Override
                    public void onServiceResolved(NsdServiceInfo r) {
                        if (!isThisPhone(r.getHost())) return;
                        int p = r.getPort();
                        // Announcements can be stale (an old port from before Wireless debugging restarted):
                        // only take a port that actually answers.
                        new Thread(() -> {
                            if (answers(p)) {
                                port.compareAndSet(-1, p);
                                done.countDown();
                            }
                        }).start();
                    }

                    @Override
                    public void onResolveFailed(NsdServiceInfo s, int error) {
                    }
                });
            }

            @Override
            public void onDiscoveryStarted(String t) {
            }

            @Override
            public void onStartDiscoveryFailed(String t, int e) {
                done.countDown();
            }

            @Override
            public void onServiceLost(NsdServiceInfo s) {
            }

            @Override
            public void onDiscoveryStopped(String t) {
            }

            @Override
            public void onStopDiscoveryFailed(String t, int e) {
            }
        };
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener);
            done.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try {
                nsd.stopServiceDiscovery(listener);
            } catch (Exception ignored) {
            }
        }
        return port.get();
    }

    /**
     * When the network announcement is missing (it often is right after a restart): try this phone's
     * own ports in Android's range for them, and take the one that answers like adb.
     */
    public static int probe(long timeoutMs) {
        int[] range = localPortRange();
        AtomicInteger found = new AtomicInteger(-1);
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger(range[0]);
        long end = android.os.SystemClock.uptimeMillis() + timeoutMs;
        Thread[] workers = new Thread[48];
        for (int w = 0; w < workers.length; w++) {
            workers[w] = new Thread(() -> {
                int p;
                while (found.get() < 0 && android.os.SystemClock.uptimeMillis() < end
                        && (p = next.getAndIncrement()) <= range[1]) {
                    if (isAdb(p)) found.compareAndSet(-1, p);
                }
            });
            workers[w].start();
        }
        for (Thread t : workers) {
            try {
                t.join();
            } catch (InterruptedException ignored) {
            }
        }
        return found.get();
    }

    /** adbd answers a CNXN with STLS (wireless debugging). */
    private static boolean isAdb(int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 150);
            s.setSoTimeout(600);
            byte[] data = "host::\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(24 + data.length).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int cnxn = 0x4e584e43;
            int sum = 0;
            for (byte x : data) sum += x & 0xff;
            b.putInt(cnxn).putInt(0x01000001).putInt(1024 * 1024).putInt(data.length).putInt(sum).putInt(~cnxn).put(data);
            s.getOutputStream().write(b.array());
            byte[] head = new byte[24];
            new java.io.DataInputStream(s.getInputStream()).readFully(head);
            int cmd = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
            return cmd == 0x534c5453;   // STLS
        } catch (Exception e) {
            return false;
        }
    }

    /** The kernel's range for automatically chosen ports (where adbd's port comes from). */
    private static int[] localPortRange() {
        try {
            String[] f = new String(java.nio.file.Files.readAllBytes(
                    java.nio.file.Paths.get("/proc/sys/net/ipv4/ip_local_port_range"))).trim().split("\\s+");
            return new int[]{Integer.parseInt(f[0]), Integer.parseInt(f[1])};
        } catch (Exception e) {
            return new int[]{30000, 60999};
        }
    }

    private static boolean answers(int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 700);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Another phone on the same Wi-Fi may announce wireless debugging too: only take ours. */
    private static boolean isThisPhone(InetAddress host) {
        if (host == null) return false;
        if (host.isLoopbackAddress()) return true;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a.equals(host)) return true;
        } catch (Exception ignored) {
        }
        return false;
    }

    private AdbServices() {
    }
}
