package io.freemytv;

import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.animation.AnimationUtils;
import android.view.animation.PathInterpolator;

/**
 * [custom] A highlight that travels to the focused item instead of fading out here and in there (Stremio Origin's motion:
 * 0.2 s, most of it in the first frames). A new target starts from where it is, so fast presses make one movement.
 */
final class Glide {
    static final PathInterpolator SNAP = new PathInterpolator(0.23f, 1, 0.32f, 1);
    static final float MS = 200;

    final RectF at = new RectF();
    /** 0 at rest, up to 1 half way: how much a pill stretches along its way. */
    float stretch;
    private final RectF from = new RectF(), to = new RectF();
    private long since;
    private final PathInterpolator curve;
    private final float ms;

    Glide() {
        this(SNAP, MS);
    }

    Glide(PathInterpolator curve, float ms) {
        this.curve = curve;
        this.ms = ms;
    }

    /** There at once. */
    void place(RectF r) {
        at.set(r);
        from.set(r);
        to.set(r);
        stretch = 0;
    }

    /** One frame toward `target`; true while it moves. */
    boolean step(RectF target) {
        long now = AnimationUtils.currentAnimationTimeMillis();
        if (!target.equals(to)) {
            from.set(at);
            to.set(target);
            since = now - 16;   // it leaves on this very frame
        }
        if (at.equals(to)) return false;
        float t = Math.min(1, (now - since) / ms), e = curve.getInterpolation(t);
        if (t >= 1) {
            at.set(to);
            stretch = 0;
            return true;   // the frame that shows it at rest
        }
        at.set(from.left + (to.left - from.left) * e, from.top + (to.top - from.top) * e,
                from.right + (to.right - from.right) * e, from.bottom + (to.bottom - from.bottom) * e);
        stretch = 4 * e * (1 - e);
        return true;
    }

    /** How much of `r` it covers (0 to 1): the item's text changes color as it arrives. */
    float covers(RectF r) {
        float x = Math.min(r.right, at.right) - Math.max(r.left, at.left), y = Math.min(r.bottom, at.bottom) - Math.max(r.top, at.top);
        return x <= 0 || y <= 0 ? 0 : Ui.clamp(x * y / (r.width() * r.height()));
    }

    /** A held arrow moves one step per 112 ms (80 across), so the focus stops where the key is let go. */
    static final class Pace {
        private long last;

        /** True: this repeat comes too soon, drop it. First presses always count. */
        boolean tooSoon(KeyEvent e) {
            int code = e.getKeyCode();
            boolean across = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (!across && code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (e.getRepeatCount() > 0 && e.getEventTime() - last < (across ? 80 : 112)) return true;
            last = e.getEventTime();
            return false;
        }
    }
}
