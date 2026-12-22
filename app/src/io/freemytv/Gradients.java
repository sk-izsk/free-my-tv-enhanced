package io.freemytv;

import java.util.Random;

/**
 * [custom] Home Settings > Accent color: the gradients to choose from, and what each choice comes to. Always three
 * colours, so one gradient can ease into another. Plain Java, so tests/HomeExtrasTest.java can run it on a computer.
 */
final class Gradients {
    private Gradients() {}

    static final String RANDOM = "random", POSTER = "poster", OFF = "off";
    /** In the order Home Settings shows them. */
    static final String[] CHOICES = {"nebula", "electric", "aurora", "lagoon", "hologram", "dusk", "magma", "peach", "candy", "neon",
            RANDOM, POSTER, OFF};
    private static final int[][] STOPS = {
        {0xFF5B5BFF, 0xFFB44DFF, 0xFFFF5FA2}, two(0xFF00E0FF, 0xFF6A4DFF), two(0xFF34E5B0, 0xFF7B6CFF), two(0xFF00D9A3, 0xFF00A3FF),
        {0xFF7DE2FC, 0xFFB9A7FF, 0xFFFFA6D5}, {0xFFFF9A6B, 0xFFC77BC8, 0xFF7A6BFF}, {0xFFFFB03A, 0xFFFF4D4D, 0xFFC2187A},
        two(0xFFFFC371, 0xFFFF7A8A), two(0xFFFF6FB5, 0xFF9B5CFF), two(0xFFC6FF3D, 0xFF00E5A0),
    };
    /** Home Settings > Accent tint: how much of the gradient is in the glass (Off, Light, Medium, Strong). */
    static final float[] TINT = {0, 0.08f, 0.15f, 0.24f};

    private static int[] two(int a, int b) {
        return new int[] {a, Accent.mix(a, b, 0.5f), b};
    }

    private static int[] named(String id) {
        for (int i = 0; i < STOPS.length; i++) if (CHOICES[i].equals(id)) return STOPS[i];
        return null;
    }

    /** The colours of a choice, or null for Off. `dealt`: Random's gradient now; `poster`: the last poster's accent. */
    static int[] of(String choice, String dealt, int poster) {
        if (choice.equals(POSTER)) return ofPoster(poster);
        if (!choice.equals(RANDOM)) return named(choice);
        int[] s = named(dealt);
        return s != null ? s : STOPS[0];
    }

    static int[] ofPoster(int accent) {
        return two(Accent.mix(accent, 0xFFFFFFFF, 0.35f), accent);
    }

    /** Random's next gradient: never the one it was. */
    static String deal(String last, Random random) {
        int was = -1;
        for (int i = 0; i < STOPS.length; i++) if (CHOICES[i].equals(last)) was = i;
        int i = random.nextInt(was < 0 ? STOPS.length : STOPS.length - 1);
        return CHOICES[was >= 0 && i >= was ? i + 1 : i];
    }

    /** 0 for white and grey, 1 for a colour: a poster without colour tints nothing. */
    static float colour(int[] stops) {
        float most = 0;
        for (int c : stops) {
            int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
            most = Math.max(most, (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b))) / 255f);
        }
        return Math.min(1, most / 0.4f);
    }

    /** A border by day: dark enough to stand out on the light look (white, for a poster without colour, turns to ink). */
    static int day(int c, float colour) {
        float most = 0.012f + 0.19f * colour;
        int out = c;
        for (float f = 0.02f; f < 1 && Accent.luminance(out) > most; f += 0.02f) out = Accent.mix(c, 0xFF000000, f);
        return out;
    }

    /** The gradient seen through as well as under a glass of this colour, as one colour: one pass to draw instead of two. */
    static int under(int glass, int stop, float amount) {
        float own = (glass >>> 24) / 255f, all = 1 - (1 - own) * (1 - amount);
        if (all <= 0) return 0;
        return Accent.mix(stop, glass | 0xFF000000, own * (1 - amount) / all) & 0xFFFFFF | Math.round(255 * all) << 24;
    }
}
