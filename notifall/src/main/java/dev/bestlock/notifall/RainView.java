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
 *
 * Rain, Snow, Bubbles, Sparkle and Burst move in real time. The physics styles
 * (Fireworks, Fountain, Bounce, Vortex, Confetti) run on a clock scaled by the
 * Speed setting, so speed changes the whole motion, gravity included.
 */
public class RainView extends View {

    public interface Listener { void onRainFinished(); }

    private static final float TAU = 6.2831855f;

    private static final class P {
        Icons.Art art;
        Prefs prefs;
        int style;
        float x, y, vx, vy;
        float size, alpha, depth;
        float rot, vrot;
        float swayAmp, swayFreq, phase;
        boolean swayX;            // sway sideways (true) or up/down (false)
        float age, life;          // seconds; life <= 0 means "until it leaves the screen"
        float fadeFrom = 0.6f;    // fraction of life after which it fades out
        boolean glow, blur;
        // physics styles
        float ts = 1f;            // time scale (Speed setting)
        float g;                  // gravity, px/s²
        float scale = 1f;
        float flipFreq;           // confetti: turns per second around its vertical axis
        int shell;                // fireworks rocket: icons in the shell it bursts into (0 = a spark)
        float x0, y0, tx, ty;     // rocket path
        float ang, rad0, spin, ccx, ccy;   // vortex
        boolean twinkle;
    }

    private static final class Emitter {
        Icons.Art art;
        Prefs prefs;
        int remaining, firstBatch;
        long nextAt, interval;
    }

    private final List<P> ps = new ArrayList<>();
    private final List<P> born = new ArrayList<>();
    private final List<Emitter> emitters = new ArrayList<>();
    private final Random rnd = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF dst = new RectF();
    private final Listener listener;
    private final float dp;
    private final boolean dark;
    private boolean started;
    private long lastFrame;
    private int cannon;           // confetti: alternates left/right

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
        long dur;
        switch (p.style) {
            case Prefs.STYLE_BURST:    dur = Math.min(1500, p.durationSec * 400L); break;
            case Prefs.STYLE_CONFETTI: dur = Math.min(1200, p.durationSec * 300L); break;
            default:                   dur = p.durationSec * 1000L;
        }
        int pieces = e.remaining;
        if (p.style == Prefs.STYLE_FIREWORKS) {
            pieces = (int) Math.ceil(e.remaining / (double) shellSize(p));
        }
        e.interval = Math.max(8, dur / pieces);
        e.nextAt = SystemClock.uptimeMillis();
        switch (p.style) {
            case Prefs.STYLE_FIREWORKS: e.firstBatch = 0; break;
            case Prefs.STYLE_CONFETTI:  e.firstBatch = Math.max(2, p.amount / 2); break;
            case Prefs.STYLE_FOUNTAIN:
            case Prefs.STYLE_BOUNCE:
            case Prefs.STYLE_VORTEX:    e.firstBatch = Math.min(e.remaining, Math.max(2, p.amount / 8)); break;
            default:                    e.firstBatch = Math.min(e.remaining, Math.max(2, p.amount / 6));
        }
        e.firstBatch = Math.min(e.remaining, e.firstBatch);
        emitters.add(e);      // icons are created in onDraw, once the real screen size is known
        if (lastFrame == 0) lastFrame = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    private static int shellSize(Prefs p) { return Math.max(5, p.amount / 5); }

    private float r() { return rnd.nextFloat(); }
    private float pm() { return rnd.nextFloat() * 2f - 1f; }

    /** A new icon with depth, size, look and speed taken from the settings. */
    private P base(Icons.Art art, Prefs s) {
        P p = new P();
        p.art = art;
        p.prefs = s;
        p.style = s.style;
        p.depth = r();
        p.size = s.sizeDp * dp * (0.45f + 0.65f * p.depth);
        p.alpha = 0.45f + 0.55f * p.depth;
        p.glow = s.glow;
        p.blur = s.blur;
        p.rot = pm() * s.rotation;
        p.vrot = pm() * s.rotation * 0.8f;
        p.phase = r() * TAU;
        p.swayX = true;
        p.ts = Math.max(0.3f, s.speed / 5f);
        return p;
    }

    /** Creates one piece of the effect; returns how many icons of the burst it used. */
    private int spawn(Emitter e, boolean early) {
        Prefs s = e.prefs;
        float w = getWidth(), h = getHeight();
        float speedMul = s.speed / 5f;
        P p = base(e.art, s);
        int used = 1;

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
            case Prefs.STYLE_FIREWORKS: {
                // A small rocket rises from the bottom and bursts into a ring of icons.
                used = Math.min(e.remaining, shellSize(s));
                p.shell = used;
                p.x0 = w * (0.15f + 0.7f * r()); p.y0 = h + p.size;
                p.tx = p.x0 + pm() * w * 0.12f;
                p.tx = Math.max(w * 0.15f, Math.min(w * 0.85f, p.tx));
                p.ty = h * (0.16f + 0.3f * r());
                p.x = p.x0; p.y = p.y0;
                p.size = s.sizeDp * dp * 0.35f;
                p.alpha = 1f;
                p.rot = 0; p.vrot = 0;
                p.life = 0.8f; p.fadeFrom = 1f;
                p.blur = false;
                break;
            }
            case Prefs.STYLE_FOUNTAIN: {
                p.x = w / 2f + pm() * w * 0.04f; p.y = h + p.size * 0.5f;
                p.vx = pm() * w * 0.32f;
                p.vy = -h * (1.15f + 0.3f * r());
                p.g = h * 1.5f;
                p.vrot = pm() * Math.max(90, s.rotation * 3);
                break;
            }
            case Prefs.STYLE_BOUNCE: {
                p.x = w * (0.1f + 0.8f * r()); p.y = -p.size - (early ? r() * h * 0.25f : 0);
                p.vx = pm() * w * 0.18f;
                p.vy = h * 0.2f * r();
                p.g = h * 2.2f;
                p.life = 3.4f; p.fadeFrom = 0.7f;
                p.vrot = pm() * Math.max(60, s.rotation * 2);
                break;
            }
            case Prefs.STYLE_VORTEX: {
                // Icons start outside the screen and spiral into a point, shrinking away.
                p.ang = r() * TAU;
                p.rad0 = (float) Math.hypot(w, h) * 0.55f * (0.85f + 0.3f * r());
                p.spin = (1.1f + 0.6f * r()) * TAU;
                p.ccx = w / 2f; p.ccy = h * 0.45f;
                p.life = 1.8f + 0.8f * r(); p.fadeFrom = 0.8f;
                p.vrot = 0;
                break;
            }
            case Prefs.STYLE_CONFETTI: {
                // Two cannons in the bottom corners; pieces flutter down slowly.
                boolean left = (cannon++ & 1) == 0;
                p.x = left ? -p.size * 0.3f : w + p.size * 0.3f;
                p.y = h * 0.82f;
                double a = Math.toRadians(55 + r() * 25);
                float v = h * (0.95f + 0.4f * r());
                p.vx = (left ? 1 : -1) * (float) Math.cos(a) * v;
                p.vy = -(float) Math.sin(a) * v;
                p.g = h * 0.55f;
                p.life = 3.8f; p.fadeFrom = 0.7f;
                p.flipFreq = 1.5f + r() * 2.5f;
                p.vrot = pm() * 360;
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
        return used;
    }

    /** Fireworks: the rocket at the top of its climb turns into a ring of icons. */
    private void explode(P rocket) {
        float w = getWidth(), h = getHeight();
        int n = rocket.shell;
        float ring = Math.min(w, h);
        for (int i = 0; i < n; i++) {
            P q = base(rocket.art, rocket.prefs);
            q.x = rocket.x; q.y = rocket.y;
            double a = TAU * i / n + pm() * 0.25f;
            float v = ring * (0.55f + 0.35f * r());
            q.vx = (float) Math.cos(a) * v; q.vy = (float) Math.sin(a) * v;
            q.g = 110 * dp;
            q.life = 1.5f + 0.5f * r(); q.fadeFrom = 0.45f;
            q.twinkle = true;
            q.vrot = pm() * Math.max(60, rocket.prefs.rotation * 2);
            born.add(q);
        }
    }

    /** Rocket position along its eased path at time a. */
    private void rocketAt(P p, float a, float[] out) {
        float t = Math.max(0f, Math.min(1f, a / p.life));
        float e = 1f - (1f - t) * (1f - t);          // fast launch, slowing to the top
        out[0] = p.x0 + (p.tx - p.x0) * e;
        out[1] = p.y0 + (p.ty - p.y0) * e;
    }

    private final float[] tmp = new float[2];

    /** Moves a physics-style icon by one frame. Returns false when it is done. */
    private boolean step(P p, float sdt, int w, int h) {
        switch (p.style) {
            case Prefs.STYLE_FIREWORKS: {
                if (p.shell > 0) {
                    rocketAt(p, p.age, tmp);
                    p.x = tmp[0]; p.y = tmp[1];
                    if (p.age >= p.life) { explode(p); return false; }
                    return true;
                }
                float drag = (float) Math.exp(-1.8f * sdt);
                p.vx *= drag; p.vy *= drag;
                p.vy += p.g * sdt;
                break;
            }
            case Prefs.STYLE_FOUNTAIN:
                p.vy += p.g * sdt;
                break;
            case Prefs.STYLE_BOUNCE: {
                p.vy += p.g * sdt;
                float half = p.size / 2f;
                float floor = h - half;
                if (p.y + p.vy * sdt > floor && p.vy > 0) {
                    p.y = floor;
                    p.vy = -p.vy * 0.55f;
                    p.vx *= 0.8f;
                    p.vrot *= 0.7f;
                    if (Math.abs(p.vy) < 60 * dp) p.vy = 0;
                    return true;
                }
                if ((p.x < half && p.vx < 0) || (p.x > w - half && p.vx > 0)) p.vx = -p.vx;
                break;
            }
            case Prefs.STYLE_VORTEX: {
                float t = Math.min(1f, p.age / p.life);
                float rad = p.rad0 * (float) Math.pow(1f - t, 0.8f);
                float a = p.ang + p.spin * t * t;
                p.x = p.ccx + (float) Math.cos(a) * rad;
                p.y = p.ccy + (float) Math.sin(a) * rad;
                p.scale = 0.2f + 0.8f * (rad / p.rad0);
                p.rot = (float) Math.toDegrees(a);
                return true;
            }
            case Prefs.STYLE_CONFETTI: {
                float drag = (float) Math.exp(-2.0f * sdt);
                p.vx *= drag; p.vy *= drag;
                p.vy += p.g * sdt;
                break;
            }
        }
        p.x += p.vx * sdt;
        p.y += p.vy * sdt;
        p.rot += p.vrot * sdt;
        return true;
    }

    private static boolean physics(int style) { return style >= Prefs.STYLE_FIREWORKS; }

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
                while (e.firstBatch > 0 && e.remaining > 0) {
                    int used = spawn(e, true);
                    e.remaining -= used;
                    e.firstBatch -= used;
                }
                e.firstBatch = 0;
                e.nextAt = now;
            }
            while (e.remaining > 0 && now >= e.nextAt) {
                e.remaining -= spawn(e, false);
                e.nextAt += (long) (e.interval * (0.5f + r()));
            }
            if (e.remaining <= 0) it.remove();
        }

        int w = getWidth(), h = getHeight();
        for (Iterator<P> it = ps.iterator(); it.hasNext(); ) {
            P p = it.next();
            float cx, cy;
            if (physics(p.style)) {
                float sdt = dt * p.ts;
                p.age += sdt;
                if (!step(p, sdt, w, h)) { it.remove(); continue; }
                cx = p.x; cy = p.y;
            } else {
                p.age += dt;
                if (p.style == Prefs.STYLE_BURST) {
                    float drag = (float) Math.exp(-1.4f * dt);
                    p.vx *= drag; p.vy *= drag;
                    p.vy += 60 * dp * dt;                 // a little gravity
                }
                p.x += p.vx * dt;
                p.y += p.vy * dt;
                p.rot += p.vrot * dt;
                float sway = (float) Math.sin(p.age * p.swayFreq * TAU + p.phase) * p.swayAmp;
                cx = p.x + (p.swayX ? sway : 0);
                cy = p.y + (p.swayX ? 0 : sway);
            }
            float scale = p.scale, alpha = p.alpha;

            if (p.life > 0) {
                if (p.age >= p.life) { it.remove(); continue; }
                float t = p.age / p.life;
                if (p.style == Prefs.STYLE_SPARKLE) {
                    scale = (float) Math.sin(Math.PI * t);
                    alpha *= 0.75f + 0.25f * (float) Math.sin(p.age * 14 + p.phase);
                } else if (t > p.fadeFrom) {
                    alpha *= 1f - (t - p.fadeFrom) / (1f - p.fadeFrom);
                }
                if (p.twinkle && t > 0.4f) {
                    alpha *= 0.65f + 0.35f * (float) Math.sin(p.age * 22 + p.phase);
                }
            }
            if (p.style == Prefs.STYLE_BUBBLES && cy < h * 0.3f) {
                alpha *= Math.max(0f, cy / (h * 0.3f));          // pop near the top
            }
            float m = p.size * 2;
            if (p.life <= 0 && (cy > h + m && p.vy >= 0 || cy < -m * 3 && p.vy < 0 || cx > w + m)) {
                it.remove(); continue;
            }
            if (alpha <= 0.01f || scale <= 0.01f) continue;

            if (p.shell > 0) drawTrail(canvas, p);
            drawIcon(canvas, p, cx, cy, scale, alpha);
        }
        if (!born.isEmpty()) { ps.addAll(born); born.clear(); }

        if (!started) return;   // layer is up but no icons added yet
        if (ps.isEmpty() && emitters.isEmpty()) {
            lastFrame = 0;
            if (listener != null) listener.onRainFinished();
        } else {
            postInvalidateOnAnimation();
        }
    }

    /** Fireworks rocket: fading copies of itself along the path it just took. */
    private void drawTrail(Canvas canvas, P p) {
        for (int k = 5; k >= 1; k--) {
            rocketAt(p, p.age - k * 0.035f, tmp);
            float f = 1f - k / 6f;
            float half = p.size * (0.4f + 0.5f * f) / 2f;
            paint.setAlpha((int) (255 * 0.5f * f));
            dst.set(tmp[0] - half, tmp[1] - half, tmp[0] + half, tmp[1] + half);
            canvas.drawBitmap(p.art.glow != null ? p.art.glow : p.art.icon, null, dst, paint);
        }
    }

    private void drawIcon(Canvas canvas, P p, float cx, float cy, float scale, float alpha) {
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
        if (p.flipFreq > 0) {
            float flip = (float) Math.cos(p.age * p.flipFreq * TAU);
            canvas.scale(Math.abs(flip) < 0.08f ? Math.copySign(0.08f, flip) : flip, 1f);
        }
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
}
