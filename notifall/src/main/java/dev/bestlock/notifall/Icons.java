package dev.bestlock.notifall;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.LruCache;

/** Everything drawn for one app: its icon, a blurred copy and a coloured glow. */
public final class Icons {

    public static final class Art {
        public Bitmap icon;
        public Bitmap blurred;
        public Bitmap glow;
        public int color;
    }

    private static final int PX = 192;
    private static final LruCache<String, Art> cache = new LruCache<>(24);

    /**
     * @param info  the ApplicationInfo the notification carries, used when the
     *              package isn't visible to us through the package manager
     * @param color the notification's accent colour, or 0
     */
    public static Art forPackage(Context c, String pkg, ApplicationInfo info, int color) {
        Art a = cache.get(pkg);
        if (a != null) return a;
        Drawable d = null;
        PackageManager pm = c.getPackageManager();
        try { d = pm.getApplicationIcon(pkg); } catch (Exception ignored) { }
        if (d == null && info != null) {
            try { d = pm.getApplicationIcon(info); } catch (Exception ignored) { }
        }
        if (d == null) return null;

        a = new Art();
        a.icon = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(a.icon);
        d.setBounds(0, 0, PX, PX);
        d.draw(canvas);
        a.color = usable(color) ? color : dominantColor(a.icon);
        a.blurred = blur(a.icon);
        a.glow = glow(a.color);
        cache.put(pkg, a);
        return a;
    }

    public static String label(Context c, String pkg, ApplicationInfo info) {
        PackageManager pm = c.getPackageManager();
        try { return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); }
        catch (Exception ignored) { }
        if (info != null) {
            try { return pm.getApplicationLabel(info).toString(); } catch (Exception ignored) { }
        }
        return pkg;
    }

    private static boolean usable(int color) {
        if (color == 0 || Color.alpha(color) < 128) return false;
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        return hsv[1] > 0.25f && hsv[2] > 0.25f;   // skip greys / black / white
    }

    /** Saturation-weighted average colour of the icon, pushed to full brightness. */
    private static int dominantColor(Bitmap b) {
        float x = 0, y = 0, wSum = 0, sSum = 0;
        float[] hsv = new float[3];
        for (int py = 0; py < b.getHeight(); py += 4) {
            for (int px = 0; px < b.getWidth(); px += 4) {
                int c = b.getPixel(px, py);
                if (Color.alpha(c) < 200) continue;
                Color.colorToHSV(c, hsv);
                float w = hsv[1] * hsv[2];
                double rad = Math.toRadians(hsv[0]);
                x += Math.cos(rad) * w;
                y += Math.sin(rad) * w;
                wSum += w;
                sSum += hsv[1] * w;
            }
        }
        if (wSum < 1f) return 0xFFFFFFFF;                     // grey icon -> white glow
        float hue = (float) Math.toDegrees(Math.atan2(y, x));
        if (hue < 0) hue += 360;
        return Color.HSVToColor(new float[]{hue, Math.max(0.55f, sSum / wSum), 1f});
    }

    private static Bitmap glow(int color) {
        int s = 128;
        Bitmap g = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(g);
        int rgb = color & 0x00FFFFFF;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(s / 2f, s / 2f, s / 2f,
                new int[]{0xB0000000 | rgb, 0x50000000 | rgb, 0x00000000 | rgb},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(s / 2f, s / 2f, s / 2f, p);
        return g;
    }

    /** Soft blur: shrink, box-blur three times, and let bilinear scaling smooth it when drawn. */
    private static Bitmap blur(Bitmap src) {
        int s = 48, pad = 6, n = s + pad * 2;
        Bitmap small = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(small);
        c.drawBitmap(Bitmap.createScaledBitmap(src, s, s, true), pad, pad, null);
        int[] px = new int[n * n];
        small.getPixels(px, 0, n, 0, 0, n, n);
        for (int i = 0; i < 3; i++) { px = boxPass(px, n, true); px = boxPass(px, n, false); }
        small.setPixels(px, 0, n, 0, 0, n, n);
        return small;
    }

    private static int[] boxPass(int[] in, int n, boolean horizontal) {
        int r = 2, div = r * 2 + 1;
        int[] out = new int[in.length];
        for (int line = 0; line < n; line++) {
            for (int i = 0; i < n; i++) {
                int a = 0, rr = 0, g = 0, b = 0;
                for (int k = -r; k <= r; k++) {
                    int j = Math.min(n - 1, Math.max(0, i + k));
                    int c = horizontal ? in[line * n + j] : in[j * n + line];
                    a += c >>> 24; rr += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
                }
                int v = ((a / div) << 24) | ((rr / div) << 16) | ((g / div) << 8) | (b / div);
                if (horizontal) out[line * n + i] = v; else out[i * n + line] = v;
            }
        }
        return out;
    }
}
