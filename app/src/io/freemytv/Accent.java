package io.freemytv;

/**
 * [custom] A picture's accent colour (the title page's selection, ENHANCED.md): the hue that weighs most in it, not the
 * average, which turns grey where two colours meet. Plain Java, so tests/HomeExtrasTest.java can run it on a computer.
 */
final class Accent {
    private Accent() {}

    private static final int HUES = 24;

    /** The accent among those pixels, or white for a picture without colour. */
    static int of(int[] pixels) {
        float[] weight = new float[HUES], r = new float[HUES], g = new float[HUES], b = new float[HUES];
        for (int p : pixels) {
            int red = p >> 16 & 255, green = p >> 8 & 255, blue = p & 255;
            int max = Math.max(red, Math.max(green, blue)), min = Math.min(red, Math.min(green, blue)), d = max - min;
            if (d < 8 || d * 10 < max) continue;   // grey, or too dark to tell
            float hue = max == red ? (green - blue) / (float) d + 6 : max == green ? (blue - red) / (float) d + 8 : (red - green) / (float) d + 10;
            hue = hue % 6 * 60;
            float w = d / 255f * d / max;
            if (hue >= 10 && hue < 45 && d < 0.65f * max) w *= 0.4f;   // skin: a face shouldn't choose the colour alone
            int i = Math.min(HUES - 1, (int) (hue * HUES / 360));
            weight[i] += w;
            r[i] += w * red / max;
            g[i] += w * green / max;
            b[i] += w * blue / max;
        }
        int best = 0;
        float most = 0;
        for (int i = 0; i < HUES; i++) {   // a hue with its neighbours: one that falls between two isn't split
            float w = weight[i] + weight[(i + 1) % HUES] + weight[(i + HUES - 1) % HUES];
            if (w > most) {
                most = w;
                best = i;
            }
        }
        if (most < 0.002f * pixels.length) return 0xFFFFFFFF;
        float red = 0, green = 0, blue = 0;
        for (int n = best + HUES - 1; n <= best + HUES + 1; n++) {
            red += r[n % HUES] / most;
            green += g[n % HUES] / most;
            blue += b[n % HUES] / most;
        }
        float d = 1 - Math.min(red, Math.min(green, blue)), more = Math.max(1, 0.45f / d);   // a muted photo's hue still shows
        return rgb(1 - (1 - red) * more, 1 - (1 - green) * more, 1 - (1 - blue) * more);
    }

    /** For the selected button: bright enough for dark text, and no neon yellow or cyan in a dark room. */
    static int strong(int accent) {
        if (accent == 0xFFFFFFFF) return accent;
        int out = accent;
        for (float f = 0.02f; f < 1 && luminance(out) < 0.3f; f += 0.02f) out = mix(accent, 0xFFFFFFFF, f);
        for (float f = 0.02f; f < 1 && luminance(out) > 0.5f; f += 0.02f) out = mix(accent, 0xFF000000, f);
        return out;
    }

    /** Under a row's text: nearly white, with the accent in it. */
    static int pale(int accent) {
        return mix(accent, 0xFFFFFFFF, 0.72f);
    }

    static float luminance(int c) {
        return 0.2126f * linear(c >> 16 & 255) + 0.7152f * linear(c >> 8 & 255) + 0.0722f * linear(c & 255);
    }

    private static float linear(int v) {
        float s = v / 255f;
        return s <= 0.04045f ? s / 12.92f : (float) Math.pow((s + 0.055f) / 1.055f, 2.4f);
    }

    static int mix(int a, int b, float f) {
        return rgb(((a >> 16 & 255) * (1 - f) + (b >> 16 & 255) * f) / 255, ((a >> 8 & 255) * (1 - f) + (b >> 8 & 255) * f) / 255,
                ((a & 255) * (1 - f) + (b & 255) * f) / 255);
    }

    private static int rgb(float r, float g, float b) {
        return 0xFF000000 | channel(r) << 16 | channel(g) << 8 | channel(b);
    }

    private static int channel(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255)));
    }
}
