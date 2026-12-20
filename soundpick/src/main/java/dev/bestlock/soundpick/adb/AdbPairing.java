package dev.bestlock.soundpick.adb;

import android.content.Context;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLSocket;

/**
 * "Pair device with pairing code", from the phone's own side: proves we know the 6-digit code
 * (SPAKE2 inside TLS), then hands adbd our public key so it trusts us from now on.
 */
public final class AdbPairing {

    private static final byte[] CLIENT = "adb pair client\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SERVER = "adb pair server\0".getBytes(StandardCharsets.US_ASCII);
    private static final int VERSION = 1, SPAKE2_MSG = 0, PEER_INFO = 1, PEER_INFO_SIZE = 8192;

    /** Throws with a readable message when pairing fails (wrong code, dialog closed...). */
    public static void pair(Context c, int port, String code) throws Exception {
        AdbKey key = AdbKey.get(c);
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            plain.setSoTimeout(20000);
            SSLSocket tls = key.wrap(plain);
            byte[] ekm = exportKeyingMaterial(tls);
            byte[] codeBytes = code.trim().getBytes(StandardCharsets.UTF_8);
            byte[] password = new byte[codeBytes.length + ekm.length];
            System.arraycopy(codeBytes, 0, password, 0, codeBytes.length);
            System.arraycopy(ekm, 0, password, codeBytes.length, ekm.length);

            Spake2 spake = new Spake2(true, CLIENT, SERVER, password);
            OutputStream out = tls.getOutputStream();
            DataInputStream in = new DataInputStream(tls.getInputStream());
            send(out, SPAKE2_MSG, spake.message());
            byte[] theirs = receive(in, SPAKE2_MSG);
            byte[] aesKey = hkdf(spake.finish(theirs), "adb pairing_auth aes-128-gcm key".getBytes(StandardCharsets.US_ASCII), 16);

            byte[] info = new byte[PEER_INFO_SIZE];   // type 0 = RSA public key, then the key text
            byte[] pub = key.adbPublicKey().getBytes(StandardCharsets.UTF_8);
            System.arraycopy(pub, 0, info, 1, Math.min(pub.length, PEER_INFO_SIZE - 2));
            send(out, PEER_INFO, gcm(Cipher.ENCRYPT_MODE, aesKey, info));
            byte[] reply;
            try {
                reply = receive(in, PEER_INFO);
            } catch (IOException e) {
                throw new IOException("Wrong pairing code? The phone closed the connection.", e);
            }
            try {
                gcm(Cipher.DECRYPT_MODE, aesKey, reply);
            } catch (Exception e) {
                throw new IOException("Wrong pairing code.", e);
            }
        }
    }

    private static void send(OutputStream out, int type, byte[] payload) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(6 + payload.length);   // header: version, type, size (big-endian)
        b.put((byte) VERSION).put((byte) type).putInt(payload.length).put(payload);
        out.write(b.array());
        out.flush();
    }

    private static byte[] receive(DataInputStream in, int type) throws IOException {
        int version = in.readUnsignedByte(), t = in.readUnsignedByte(), size = in.readInt();
        if (version != VERSION || t != type || size <= 0 || size > 2 * PEER_INFO_SIZE)
            throw new IOException("Unexpected answer from the phone.");
        byte[] b = new byte[size];
        in.readFully(b);
        return b;
    }

    /** AES-128-GCM; each side's first (and only) message uses nonce 0. */
    private static byte[] gcm(int mode, byte[] key, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, new byte[12]));
        return c.doFinal(data);
    }

    private static byte[] hkdf(byte[] ikm, byte[] info, int len) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info);
        mac.update((byte) 1);
        byte[] okm = mac.doFinal();
        byte[] out = new byte[len];
        System.arraycopy(okm, 0, out, 0, len);
        return out;
    }

    /** TLS exporter (label "adb-label" with its NUL). Public API on Android 12+, Conscrypt before. */
    private static byte[] exportKeyingMaterial(SSLSocket s) throws Exception {
        String label = "adb-label\u0000";
        try {
            return android.net.ssl.SSLSockets.exportKeyingMaterial(s, label, null, 64);
        } catch (NoSuchMethodError | NoClassDefFoundError e) {
            Class<?> conscrypt = Class.forName("com.android.org.conscrypt.Conscrypt");
            return (byte[]) conscrypt.getMethod("exportKeyingMaterial", SSLSocket.class, String.class, byte[].class, int.class)
                    .invoke(null, s, label, null, 64);
        }
    }

    private AdbPairing() {
    }
}
