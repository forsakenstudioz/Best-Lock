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
