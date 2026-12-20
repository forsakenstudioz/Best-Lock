package dev.bestlock.soundpick.adb;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.Signature;

import javax.net.ssl.SSLSocket;

/** A tiny adb client: connects to the phone's own adbd and runs one shell command. */
public final class AdbShell {

    private static final int CNXN = 0x4e584e43, OPEN = 0x4e45504f, OKAY = 0x59414b4f, CLSE = 0x45534c43,
            WRTE = 0x45545257, AUTH = 0x48545541, STLS = 0x534c5453;
    private static final int VERSION = 0x01000001, MAX_DATA = 1024 * 1024, STLS_VERSION = 0x01000000;

    private InputStream in;
    private OutputStream out;

    /** Runs the command and returns what it printed. Throws if adbd doesn't trust us (not paired). */
    public static String run(Context c, int port, String command) throws Exception {
        AdbKey key = AdbKey.get(c);
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            plain.setSoTimeout(15000);
            AdbShell a = new AdbShell();
            a.in = plain.getInputStream();
            a.out = plain.getOutputStream();
            a.send(CNXN, VERSION, MAX_DATA, "host::\0".getBytes(StandardCharsets.US_ASCII));
            Msg m = a.read();
            if (m.cmd == STLS) {   // wireless debugging: switch to TLS, adbd checks our key there
                a.send(STLS, STLS_VERSION, 0, new byte[0]);
                // adbd checks our key during/just after the handshake and hangs up if it doesn't know it.
                try {
                    SSLSocket tls = key.wrap(plain);
                    a.in = tls.getInputStream();
                    a.out = tls.getOutputStream();
                    m = a.read();
                } catch (IOException e) {
                    throw new NotPaired(e);
                }
            }
            if (m.cmd == AUTH) m = a.auth(key, m);    // classic "adb tcpip" port
            if (m.cmd != CNXN) throw new IOException("Unexpected answer from adb.");

            a.send(OPEN, 1, 0, ("shell:" + command + "\0").getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            int remote = 0;
            while (true) {
                m = a.read();
                if (m.cmd == OKAY) {
                    remote = m.arg0;
                } else if (m.cmd == WRTE) {
                    output.write(m.data, 0, m.data.length);
                    a.send(OKAY, 1, m.arg0, new byte[0]);
                } else if (m.cmd == CLSE) {
                    a.send(CLSE, 1, remote, new byte[0]);
                    break;
                }
            }
            return output.toString("UTF-8");
        }
    }

    /** Legacy key check: sign adbd's token; if it doesn't know us, offer the key (phone shows a prompt). */
    private Msg auth(AdbKey key, Msg m) throws Exception {
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initSign(key.privateKey);
        byte[] sha1Prefix = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
        s.update(sha1Prefix);
        s.update(m.data);
        send(AUTH, 2, 0, s.sign());
        Msg r = read();
        if (r.cmd != AUTH) return r;
        send(AUTH, 3, 0, (key.adbPublicKey() + "\0").getBytes(StandardCharsets.UTF_8));
        return read();
    }

    /** adbd doesn't trust SoundPick's key: pairing is needed (again). */
    public static final class NotPaired extends IOException {
        NotPaired(Throwable cause) {
            super("The phone doesn't trust SoundPick (yet). Pair it with Wireless debugging.", cause);
        }
    }

    private static final class Msg {
        int cmd, arg0, arg1;
        byte[] data;
    }

    private void send(int cmd, int arg0, int arg1, byte[] data) throws IOException {
        int sum = 0;
        for (byte b : data) sum += b & 0xff;
        ByteBuffer h = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~cmd).put(data);
        out.write(h.array());
        out.flush();
    }

    private Msg read() throws IOException {
        byte[] head = new byte[24];
        new DataInputStream(in).readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = h.getInt();
        m.arg0 = h.getInt();
        m.arg1 = h.getInt();
        int len = h.getInt();
        if (len < 0 || len > MAX_DATA) throw new IOException("Bad adb message.");
        m.data = new byte[len];
        new DataInputStream(in).readFully(m.data);
        return m;
    }

    private AdbShell() {
    }
}
