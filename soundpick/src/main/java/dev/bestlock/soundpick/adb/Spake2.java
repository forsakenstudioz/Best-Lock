package dev.bestlock.soundpick.adb;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * SPAKE2 over edwards25519, compatible with the one Android's adbd uses for "Pair device with
 * pairing code" (BoringSSL's SPAKE2, with its password-scalar adjustment). Plain BigInteger maths:
 * slow by crypto standards, but pairing runs it once.
 */
final class Spake2 {

    // ---- edwards25519 (-x^2 + y^2 = 1 + d x^2 y^2 over GF(2^255 - 19)) ----

    static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    static final BigInteger L = BigInteger.ONE.shiftLeft(252).add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger D = BigInteger.valueOf(-121665).multiply(inv(BigInteger.valueOf(121666))).mod(P);
    private static final BigInteger I = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);

    static final class Point {
        final BigInteger x, y;

        Point(BigInteger x, BigInteger y) {
            this.x = x.mod(P);
            this.y = y.mod(P);
        }
    }

    private static final Point ZERO = new Point(BigInteger.ZERO, BigInteger.ONE);
    static final Point BASE;
    static final Point M, N;

    static {
        BigInteger by = BigInteger.valueOf(4).multiply(inv(BigInteger.valueOf(5))).mod(P);
        BASE = new Point(recoverX(by), by);
        M = seedPoint("edwards25519 point generation seed (M)");
        N = seedPoint("edwards25519 point generation seed (N)");
    }

    private static BigInteger inv(BigInteger v) {
        return v.modPow(P.subtract(BigInteger.valueOf(2)), P);
    }

    private static BigInteger recoverX(BigInteger y) {
        BigInteger yy = y.multiply(y);
        BigInteger xx = yy.subtract(BigInteger.ONE).multiply(inv(D.multiply(yy).add(BigInteger.ONE))).mod(P);
        BigInteger x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (!x.multiply(x).subtract(xx).mod(P).equals(BigInteger.ZERO)) x = x.multiply(I).mod(P);
        if (x.testBit(0)) x = P.subtract(x);
        return x;
    }

    private static boolean onCurve(Point p) {
        BigInteger xx = p.x.multiply(p.x), yy = p.y.multiply(p.y);
        return yy.subtract(xx).subtract(BigInteger.ONE).subtract(D.multiply(xx).multiply(yy)).mod(P).equals(BigInteger.ZERO);
    }

    static Point add(Point a, Point b) {
        BigInteger t = D.multiply(a.x).multiply(b.x).multiply(a.y).multiply(b.y).mod(P);
        BigInteger x = a.x.multiply(b.y).add(b.x.multiply(a.y)).multiply(inv(BigInteger.ONE.add(t)));
        BigInteger y = a.y.multiply(b.y).add(a.x.multiply(b.x)).multiply(inv(BigInteger.ONE.subtract(t)));
        return new Point(x, y);
    }

    static Point neg(Point a) {
        return new Point(a.x.negate(), a.y);
    }

    static Point mul(Point p, BigInteger k) {
        Point r = ZERO;
        for (int i = k.bitLength() - 1; i >= 0; i--) {
            r = add(r, r);
            if (k.testBit(i)) r = add(r, p);
        }
        return r;
    }

    static byte[] encode(Point p) {
        byte[] out = le(p.y, 32);
        if (p.x.testBit(0)) out[31] |= (byte) 0x80;
        return out;
    }

    /** Throws if the bytes aren't a point on the curve. */
    static Point decode(byte[] s) {
        byte[] c = s.clone();
        boolean sign = (c[31] & 0x80) != 0;
        c[31] &= 0x7f;
        BigInteger y = fromLe(c);
        BigInteger x = recoverX(y);
        if (x.testBit(0) != sign) x = P.subtract(x);
        Point p = new Point(x, y);
        if (!onCurve(p)) throw new IllegalArgumentException("not a curve point");
        return p;
    }

    /** M and N: hash a seed until the hash decodes as a point (how BoringSSL made them). */
    private static Point seedPoint(String seed) {
        byte[] v = sha256(seed.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        while (true) {
            try {
                return decode(v);
            } catch (IllegalArgumentException e) {
                v = sha256(v);
            }
        }
    }

    // ---- SPAKE2 ----

    private final boolean alice;
    private final byte[] myName, theirName;
    private final BigInteger privateKey;     // already multiplied by the cofactor 8
    private final BigInteger passwordScalar;
    private final byte[] passwordHash;
    private final byte[] myMsg;

    /** alice: the side that uses M (adb's pairing client). Names are sent with their trailing NUL. */
    Spake2(boolean alice, byte[] myName, byte[] theirName, byte[] password) {
        this.alice = alice;
        this.myName = myName;
        this.theirName = theirName;
        byte[] rnd = new byte[64];
        new SecureRandom().nextBytes(rnd);
        privateKey = fromLe(rnd).mod(L).shiftLeft(3);

        passwordHash = sha512(password);
        BigInteger ps = fromLe(passwordHash).mod(L);
        // BoringSSL makes the password scalar a multiple of 8 by adding l, 2l and 4l as needed.
        BigInteger order = L;
        for (int bit = 1; bit <= 4; bit <<= 1) {
            if (ps.and(BigInteger.valueOf(bit)).signum() != 0) ps = ps.add(order);
            order = order.shiftLeft(1);
        }
        passwordScalar = ps;

        Point mine = add(mul(BASE, privateKey), mul(alice ? M : N, passwordScalar));
        myMsg = encode(mine);
    }

    byte[] message() {
        return myMsg.clone();
    }

    /** The shared 64-byte key, from the other side's message. */
    byte[] finish(byte[] theirMsg) {
        Point qStar = decode(theirMsg);
        Point q = add(qStar, neg(mul(alice ? N : M, passwordScalar)));
        byte[] dh = encode(mul(q, privateKey));
        ByteArrayOutputStream t = new ByteArrayOutputStream();
        if (alice) {
            prefixed(t, myName);
            prefixed(t, theirName);
            prefixed(t, myMsg);
            prefixed(t, theirMsg);
        } else {
            prefixed(t, theirName);
            prefixed(t, myName);
            prefixed(t, theirMsg);
            prefixed(t, myMsg);
        }
        prefixed(t, dh);
        prefixed(t, passwordHash);
        return sha512(t.toByteArray());
    }

    private static void prefixed(ByteArrayOutputStream out, byte[] data) {
        long n = data.length;
        for (int i = 0; i < 8; i++) out.write((int) (n >>> (8 * i)) & 0xff);
        out.write(data, 0, data.length);
    }

    // ---- bytes ----

    static BigInteger fromLe(byte[] b) {
        byte[] be = new byte[b.length + 1];
        for (int i = 0; i < b.length; i++) be[b.length - i] = b[i];
        return new BigInteger(be);
    }

    static byte[] le(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        byte[] out = new byte[len];
        for (int i = 0; i < len && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    static byte[] sha256(byte[] b) {
        return digest("SHA-256", b);
    }

    static byte[] sha512(byte[] b) {
        return digest("SHA-512", b);
    }

    private static byte[] digest(String alg, byte[] b) {
        try {
            return MessageDigest.getInstance(alg).digest(b);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
