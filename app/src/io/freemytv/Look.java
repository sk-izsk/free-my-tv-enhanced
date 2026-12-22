package io.freemytv;

/**
 * [custom] What the picks' pictures were built for, as one number: Background blur (0 to 3, Backdrop.SHARP is 3) and
 * whether the cards open wide (Card focus: Grow). LEVELS must stay above the highest blur, or two looks share a number.
 */
final class Look {
    private Look() {}

    private static final int LEVELS = 4;

    static int of(int blur, boolean unit) { return blur + (unit ? LEVELS : 0); }
    static int blur(int look) { return look % LEVELS; }
    static boolean unit(int look) { return look >= LEVELS; }
}
