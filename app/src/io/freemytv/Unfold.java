package io.freemytv;

import android.view.animation.PathInterpolator;

/**
 * [custom] A row of round buttons whose selected one opens to show its name and closes again (Z-Tube's player buttons and
 * Stremio Origin's bar): 0.27 s, most of it in the first frames; the name comes in as the button is nearly open and is
 * gone before it closes. Turned back half way, it goes on from where it is.
 */
final class Unfold {
    static final PathInterpolator OUT = new PathInterpolator(0.2f, 0.8f, 0.2f, 1);
    static final float MS = 266;
    private static final float NAME_WAIT = 66, NAME_IN = 250, NAME_OUT = 110;

    /** How open each one is, and how much of its name shows: 0 to 1. */
    final float[] open, name;
    private final float[] from, nameFrom;
    private final boolean[] wide;
    private final long[] since;

    private final int split;

    Unfold(int n, int split) {
        this.split = split;
        open = new float[n];
        name = new float[n];
        from = new float[n];
        nameFrom = new float[n];
        wide = new boolean[n];
        since = new long[n];
    }

    /** True when that changed something. `snap`: at once. */
    boolean set(int i, boolean to, boolean snap, long now) {
        boolean changed = wide[i] != to;
        if (snap) {
            changed |= since[i] != 0;
            open[i] = name[i] = to ? 1 : 0;
            since[i] = 0;
        } else if (changed) {
            from[i] = open[i];
            nameFrom[i] = name[i];
            since[i] = now;
        }
        wide[i] = to;
        return changed;
    }

    /** One frame: 1 while one of the first `split` moves, 2 while a later one does, or both. */
    int step(long now) {
        int moving = 0;
        for (int i = 0; i < open.length; i++) {
            if (since[i] == 0) continue;
            moving |= i < split ? 1 : 2;
            float t = Math.max(0, now - since[i]), e = OUT.getInterpolation(Math.min(1, t / MS));
            open[i] = from[i] + ((wide[i] ? 1 : 0) - from[i]) * e;
            float n = Ui.clamp(wide[i] ? (t - NAME_WAIT) / NAME_IN : t / NAME_OUT);
            name[i] = wide[i] ? nameFrom[i] + (1 - nameFrom[i]) * n : nameFrom[i] * (1 - n);
            if (t >= MS && n >= 1) since[i] = 0;   // the frame that shows it at rest
        }
        return moving;
    }
}
