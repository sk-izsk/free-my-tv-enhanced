package io.freemytv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * [custom] Home Settings > Accent color, drawn: the gradient on the focus rings, the pills and the progress bars, a little
 * of it in the glass, and the streak of light that crosses what was just selected. With the choice Off each of them draws
 * the plain colour it's given, as before. The shaders are made when the colours change, not while drawing. UI thread only.
 */
final class AccentPaint {
    // The streak, measured on the video it was asked with: 0.2 s after the selection a pale veil crosses the card in 0.3 s,
    // bottom first, about 20% white at its middle and fading as it goes. Brighter than that, it distracts.
    private static final long WAIT_MS = 200, STREAK_MS = 300;
    private static final float LEAN = -16;   // degrees

    /** The last poster's colour (From the poster): the other screens and an app shelf without posters keep it. */
    static int poster = 0xFFFFFFFF;

    private int[] stops;
    private float amount, night = 1;
    private Shader ring, nightRing, pill, streak;
    private final Matrix place = new Matrix();
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long[] glassKeys = new long[12];
    private final Shader[] glasses = new Shader[12];
    private int nextGlass;
    /** Goes up when the colours change: for what keeps a drawing of them. */
    int version;

    /** One screen layer's streak: which item it's for, and when it leaves. */
    static final class Sweep {
        private int key;
        private long from;
        private boolean seen;
        boolean moving;   // or about to: draw again

        void begin() {
            seen = moving = false;
        }

        /** Nothing selected on this layer: the next selection has its streak, even on the same item. */
        void end() {
            if (!seen) key = 0;
        }
    }

    Sweep sweep = new Sweep();

    // MARK: - Colours

    /** The person's choice; true when it changed. */
    boolean read() {
        return set(Gradients.of(Prefs.accent(), Prefs.accentDealt(), poster), Gradients.TINT[Prefs.accentTint()]);
    }

    boolean set(int[] colours, float tint) {
        tint = colours == null ? 0 : tint * Gradients.colour(colours);
        if (java.util.Arrays.equals(colours, stops) && tint == amount) return false;
        stops = colours;
        amount = tint;
        ring = nightRing = pill = streak = null;
        java.util.Arrays.fill(glasses, null);
        version++;
        return true;
    }

    boolean on() {
        return stops != null;
    }

    /** How dark the look is (0 day, 1 night): a ring by day is darker. */
    void setNight(float value) {
        if (value == night) return;
        night = value;
        ring = null;
    }

    private static Shader across(int a, int b, int c) {
        return new LinearGradient(0, 0, 1, 1, new int[] {a, b, c}, null, Shader.TileMode.CLAMP);   // over a unit box (over())
    }

    private Shader over(Shader s, RectF r) {
        place.setScale(r.width(), r.height());
        place.postTranslate(r.left, r.top);
        s.setLocalMatrix(place);
        return s;
    }

    private int ringColour(int i) {
        return Accent.mix(Gradients.day(stops[i], Gradients.colour(stops)), stops[i], night);
    }

    // MARK: - Drawing: `plain` is the colour with the choice Off

    /** A focus ring, with the width already on `p`. `dark`: over a screen that's dark by day too. */
    void ring(Canvas c, RectF r, float radius, Paint p, int plain, float alpha, boolean dark) {
        if (stops == null) {
            p.setShader(null);
            p.setColor(Ui.alpha(plain, alpha));
            c.drawRoundRect(r, radius, radius, p);
            return;
        }
        if (dark && nightRing == null) nightRing = across(stops[0], stops[1], stops[2]);
        if (!dark && ring == null) ring = across(ringColour(0), ringColour(1), ringColour(2));
        draw(c, r, radius, p, over(dark ? nightRing : ring, r), alpha);
    }

    /** Text in the accent's light shade, on dark; `plain` with the choice Off. */
    int light(int plain) {
        return stops == null ? plain : Accent.mix(stops[1], 0xFFFFFFFF, 0.5f);
    }

    /** A selected pill, row or bar: bright enough for the dark text on it. */
    void pill(Canvas c, RectF r, float radius, Paint p, int plain, float alpha) {
        if (stops == null) {
            p.setShader(null);
            p.setColor(Ui.alpha(plain, alpha));
            c.drawRoundRect(r, radius, radius, p);
            return;
        }
        if (pill == null) pill = across(Accent.strong(stops[0]), Accent.strong(stops[1]), Accent.strong(stops[2]));
        draw(c, r, radius, p, over(pill, r), alpha);
    }

    /** Glass of the colour `argb`, with the gradient (from x0 to x1) in it: one fill, as without. */
    void glass(Canvas c, RectF r, float radius, Paint p, int argb, float alpha, float x0, float x1) {
        if (amount <= 0) {
            if (argb == 0) return;
            p.setShader(null);
            p.setColor(Ui.alpha(argb, alpha));
            c.drawRoundRect(r, radius, radius, p);
            return;
        }
        if (r.width() < 0.2f * (x1 - x0)) {   // a button or a tile: too little of the gradient to see, and a plain fill costs nothing more
            float at = Ui.clamp((r.centerX() - x0) / (x1 - x0)) * 2;
            int i = at < 1 ? 0 : 1;
            p.setShader(null);
            p.setColor(Ui.alpha(Gradients.under(argb, Accent.mix(stops[i], stops[i + 1], at - i), amount), alpha));
            c.drawRoundRect(r, radius, radius, p);
            return;
        }
        long key = argb & 0xFFFFFFFFL | (long) (Math.round(x0) * 8191 + Math.round(x1)) << 32;
        Shader s = null;
        for (int i = 0; i < glasses.length && s == null; i++) if (glassKeys[i] == key) s = glasses[i];
        if (s == null) {
            s = new LinearGradient(x0, 0, x1, 0, new int[] {Gradients.under(argb, stops[0], amount), Gradients.under(argb, stops[1], amount),
                    Gradients.under(argb, stops[2], amount)}, null, Shader.TileMode.CLAMP);
            glassKeys[nextGlass] = key;
            glasses[nextGlass] = s;
            nextGlass = (nextGlass + 1) % glasses.length;
        }
        draw(c, r, radius, p, s, alpha);
    }

    private static void draw(Canvas c, RectF r, float radius, Paint p, Shader s, float alpha) {
        p.setShader(s);
        p.setColor(0xFF000000);
        p.setAlpha(Math.round(255 * Ui.clamp(alpha)));
        c.drawRoundRect(r, radius, radius, p);
        p.setShader(null);
    }

    /** White with some of the gradient's colour `i`. */
    private int veil(int i, float alpha) {
        return Ui.alpha(Accent.mix(stops[i], 0xFFFFFFFF, 0.6f), alpha);
    }

    /** The streak over the selected item `key` (not 0), once per selection; ask at every draw while it's selected. */
    void glow(Canvas c, RectF r, float radius, int key) {
        if (stops == null || Ui.lite) return;
        sweep.seen = true;
        long now = SystemClock.uptimeMillis();
        if (key != sweep.key) {
            sweep.key = key;
            sweep.from = now + WAIT_MS;
        }
        float t = (now - sweep.from) / (float) STREAK_MS;
        if (t >= 1) return;
        sweep.moving = true;
        if (t <= 0) return;
        if (streak == null) {
            streak = new LinearGradient(0, 0, 1, 0, new int[] {veil(0, 0), veil(0, 0.1f), veil(1, 0.2f), veil(2, 0.1f), veil(2, 0)},
                    null, Shader.TileMode.CLAMP);
        }
        float lean = r.height() / 2 * (float) Math.tan(Math.toRadians(-LEAN)), band = Math.max(0.6f * r.width(), 0.5f * r.height());
        float x = r.left - band - lean + (r.width() + band + 2 * lean) * t;
        place.setScale(band * (float) Math.cos(Math.toRadians(LEAN)), 1);
        place.postRotate(LEAN);
        place.postTranslate(x, r.centerY());
        streak.setLocalMatrix(place);
        light.setShader(streak);
        light.setAlpha(Math.round(255 * (1 - 0.6f * t)));
        c.save();
        c.clipRect(Math.max(r.left, x - lean), r.top, Math.min(r.right, x + band + lean), r.bottom);   // only what it covers
        c.drawRoundRect(r, radius, radius, light);
        c.restore();
    }

    // MARK: - Random

    private static boolean listening;

    /** Random: another gradient each time the TV turns on, from the wall or from standby. */
    static void listen(Context c) {
        if (listening) return;
        listening = true;
        Context app = c.getApplicationContext();
        int boot = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        if (Prefs.newBoot(boot)) Prefs.dealAccent();
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent i) {
                Prefs.dealAccent();   // on the way out, so it's there when the screen comes on
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }
}
