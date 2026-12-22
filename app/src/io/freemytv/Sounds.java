package io.freemytv;

import java.util.Arrays;

/** [custom] The remote's sounds to choose from (Click plays them). Plain Java, so tests/SoundsTest.java can run it on a computer. */
final class Sounds {
    private Sounds() {}

    static final String OFF = "off", TOCK = "tock";
    /** Settings' list, and the start of each file's name in assets/remote-sounds. */
    static final String[] NAMES = {TOCK, "chime", "crystal", "glass", "bubble", "wood", "harp", "felt", "keys", "retro"};
    static final int MOVE = 0, OK = 1, BACK = 2;
    private static final String[] KINDS = {"move", "ok", "back"};
    /** Sound volume: Low, Medium, High. Medium is as loud as the one sound there was before the list. */
    private static final float[] VOLUME = {0.07f, 0.14f, 0.28f};
    static final int MEDIUM = 1, LEVELS = VOLUME.length;

    static String file(String sound, int kind) {
        return "remote-sounds/" + sound + "_" + KINDS[kind] + ".flac";
    }

    /** The choice now: the old on/off setting ("sounds") still says whether there is any; without a name, the tock. */
    static String choice(boolean on, String saved) {
        return !on ? OFF : Arrays.asList(NAMES).contains(saved) ? saved : TOCK;
    }

    /** How loud to play one; a held arrow's repeats are at half, so they don't rattle. */
    static float volume(int level, int kind, boolean held) {
        return VOLUME[level] * (kind != MOVE ? 1.4f : held ? 0.5f : 1);
    }
}
