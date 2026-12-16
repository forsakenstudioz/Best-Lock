package dev.bestlock.notifall;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Draws the icon effect. Every icon gets a random "depth": near icons are big,
 * bright, sharp and fast; far ones are small, faint, blurred and slow.
 */
public class RainView extends View {

    public interface Listener { void onRainFinished(); }

    private static final class P {
        Icons.Art art;
        int style;
        float x, y, vx, vy;
        float size, alpha, depth;
        float rot, vrot;
        float swayAmp, swayFreq, phase;
        boolean swayX;            // sway sideways (true) or up/down (false)
        float age, life;          // seconds; life <= 0 means "until it leaves the screen"
        boolean glow, blur;
    }

    private static final class Emitter {
        Icons.Art art;
        Prefs prefs;
        int remaining, firstBatch;
        long nextAt, interval;
    }

    private final List<P> ps = new ArrayList<>();
    private final List<Emitter> emitters = new ArrayList<>();
    private final Random rnd = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private final Listener listener;
    private final float dp;
    private final boolean dark;
    private boolean started;
    private long lastFrame;

    /** dark = paint a pure black background so only the icons light up (AMOLED). */
    public RainView(Context c, boolean dark, Listener l) {
        super(c);
        this.dark = dark;
        listener = l;
        dp = c.getResources().getDisplayMetrics().density;
    }

    public void addBurst(Icons.Art art, Prefs p) {
        started = true;
        Emitter e = new Emitter();
        e.art = art;
        e.prefs = p;
        e.remaining = Math.max(1, p.amount);
        long dur = p.style == Prefs.STYLE_BURST ? Math.min(1500, p.durationSec * 400L) : p.durationSec * 1000L;
        e.interval = Math.max(8, dur / e.remaining);
        e.nextAt = SystemClock.uptimeMillis();
        e.firstBatch = Math.min(e.remaining, Math.max(2, p.amount / 6));
        emitters.add(e);      // icons are created in onDraw, once the real screen size is known
        if (lastFrame == 0) lastFrame = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    private float r() { return rnd.nextFloat(); }
    private float pm() { return rnd.nextFloat() * 2f - 1f; }

    private void spawn(Emitter e, boolean early) {
        Prefs s = e.prefs;
        float w = getWidth(), h = getHeight();
        float speedMul = s.speed / 5f;

        P p = new P();
        p.art = e.art;
        p.style = s.style;
        p.depth = r();
        p.size = s.sizeDp * dp * (0.45f + 0.65f * p.depth);
        p.alpha = 0.45f + 0.55f * p.depth;
        p.glow = s.glow;
        p.blur = s.blur;
        p.rot = pm() * s.rotation;
        p.vrot = pm() * s.rotation * 0.8f;
        p.phase = r() * 6.283f;
        p.swayX = true;

        switch (s.style) {
            case Prefs.STYLE_SNOW: {
                float v = h / 9f * speedMul * (0.5f + 0.6f * p.depth);
                p.x = r() * w; p.y = -p.size - (early ? r() * h * 0.2f : 0);
                p.vy = v;
                p.swayAmp = (18 + r() * 34) * dp;
                p.swayFreq = 0.15f + r() * 0.3f;
                p.vrot = pm() * Math.max(20, s.rotation);
                break;
            }
            case Prefs.STYLE_BUBBLES: {
                float v = h / 5.5f * speedMul * (0.5f + 0.6f * p.depth);
                p.x = r() * w; p.y = h + p.size + (early ? r() * h * 0.2f : 0);
                p.vy = -v;
                p.swayAmp = (8 + r() * 18) * dp;
                p.swayFreq = 0.4f + r() * 0.7f;
                p.rot = pm() * s.rotation * 0.3f; p.vrot = 0;
                break;
            }
            case Prefs.STYLE_SPARKLE: {
                p.x = w * (0.05f + 0.9f * r()); p.y = h * (0.05f + 0.9f * r());
                p.life = (1.3f + r() * 1.2f) / Math.max(0.4f, speedMul);
                p.vrot = pm() * s.rotation * 0.5f;
                break;
            }
            case Prefs.STYLE_BURST: {
                p.x = w / 2f; p.y = h * 0.42f;
                double a = r() * Math.PI * 2;
                float v = Math.min(w, h) * (0.6f + 0.7f * r()) * 1.2f * speedMul;
                p.vx = (float) Math.cos(a) * v; p.vy = (float) Math.sin(a) * v;
                p.life = 2.6f;
                p.vrot = pm() * Math.max(60, s.rotation * 2);
                break;
            }
            default: { // RAIN
                float flowLen = s.direction == Prefs.DIR_DOWN ? h : w;
                float v = flowLen / 3.2f * speedMul * (0.55f + 0.6f * p.depth) * (0.9f + 0.2f * r());
                float back = early ? r() * flowLen * 0.25f : 0;
                if (s.direction == Prefs.DIR_DOWN) {
                    p.x = r() * w; p.y = -p.size - back; p.vy = v;
                } else {
                    p.x = -p.size - back; p.y = r() * h; p.vx = v; p.swayX = false;
                }
                p.swayAmp = (6 + r() * 14) * dp * (s.rotation > 0 ? 1f : 0.5f);
                p.swayFreq = 0.6f + r() * 1.2f;
            }
        }
        ps.add(p);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        if (dark) canvas.drawColor(0xFF000000);
        if (getWidth() == 0 || getHeight() == 0) { postInvalidateOnAnimation(); return; }

        for (Iterator<Emitter> it = emitters.iterator(); it.hasNext(); ) {
            Emitter e = it.next();
            if (e.firstBatch > 0) {
                for (int i = 0; i < e.firstBatch; i++) { spawn(e, true); e.remaining--; }
                e.firstBatch = 0;
                e.nextAt = now;
            }
            while (e.remaining > 0 && now >= e.nextAt) {
                spawn(e, false);
                e.remaining--;
                e.nextAt += (long) (e.interval * (0.5f + r()));
            }
            if (e.remaining <= 0) it.remove();
        }

        int w = getWidth(), h = getHeight();
        for (Iterator<P> it = ps.iterator(); it.hasNext(); ) {
            P p = it.next();
            p.age += dt;
            if (p.style == Prefs.STYLE_BURST) {
                float drag = (float) Math.exp(-1.4f * dt);
                p.vx *= drag; p.vy *= drag;
                p.vy += 60 * dp * dt;                 // a little gravity
            }
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.rot += p.vrot * dt;

            float sway = (float) Math.sin(p.age * p.swayFreq * 6.283f + p.phase) * p.swayAmp;
            float cx = p.x + (p.swayX ? sway : 0);
            float cy = p.y + (p.swayX ? 0 : sway);
            float scale = 1f, alpha = p.alpha;

            if (p.life > 0) {
                if (p.age >= p.life) { it.remove(); continue; }
                float t = p.age / p.life;
                if (p.style == Prefs.STYLE_SPARKLE) {
                    scale = (float) Math.sin(Math.PI * t);
                    alpha *= 0.75f + 0.25f * (float) Math.sin(p.age * 14 + p.phase);
                } else if (t > 0.6f) {
                    alpha *= 1f - (t - 0.6f) / 0.4f;
                }
            }
            if (p.style == Prefs.STYLE_BUBBLES && cy < h * 0.3f) {
                alpha *= Math.max(0f, cy / (h * 0.3f));          // pop near the top
            }
            float m = p.size * 2;
            if (p.life <= 0 && (cy > h + m || cy < -m * 3 && p.vy < 0 || cx > w + m)) {
                it.remove(); continue;
            }
            if (alpha <= 0.01f || scale <= 0.01f) continue;

            float half = p.size * scale / 2f;
            canvas.save();
            canvas.translate(cx, cy);
            if (p.glow && p.art.glow != null) {
                float gh = half * 2.1f;
                dst.set(-gh, -gh, gh, gh);
                paint.setAlpha((int) (255 * alpha * (dark ? 0.9f : 0.7f)));
                canvas.drawBitmap(p.art.glow, null, dst, paint);
            }
            canvas.rotate(p.rot);
            paint.setAlpha((int) (255 * alpha));
            if (p.blur && p.depth < 0.35f && p.art.blurred != null) {
                float bh = half * 1.25f;                         // blurred copy has padding
                dst.set(-bh, -bh, bh, bh);
                canvas.drawBitmap(p.art.blurred, null, dst, paint);
            } else {
                dst.set(-half, -half, half, half);
                canvas.drawBitmap(p.art.icon, null, dst, paint);
            }
            canvas.restore();
        }

        if (!started) return;   // layer is up but no icons added yet
        if (ps.isEmpty() && emitters.isEmpty()) {
            lastFrame = 0;
            if (listener != null) listener.onRainFinished();
        } else {
            postInvalidateOnAnimation();
        }
    }
}
