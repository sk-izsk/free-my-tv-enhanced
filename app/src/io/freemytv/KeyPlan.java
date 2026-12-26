package io.freemytv;

/**
 * [custom] What our keyboard's keys are, where an arrow goes, and what they do to the text (Z-Tube's keyboard, itself after
 * Stremio Origin's search). Six across in the order of the alphabet: nobody has to know a computer's keyboard. Space, Delete
 * and Shift stand beside the letters, each as tall as several rows, so they are only a few steps to the side; leaving one
 * goes back to the row it was entered from. OK held on a letter opens the pad round it: left deletes, right is a space, up
 * the other case, down the numbers and common symbols. No Android here: tests/KeyPlanTest.java runs it.
 */
final class KeyPlan {
    static final String LETTERS = "abcdefghijklmnopqrstuvwxyz1234567890";
    static final String SYMBOLS = ".,?!'\"-_/\\:;@#&*+=()[]{}<>%$€£^~|`°•";
    static final int ACROSS = 6, MAX = 300;
    /** Keys are numbers: 0 to 35 the places of LETTERS and SYMBOLS, then these. */
    static final int SPACE = 36, DELETE = 37, SHIFT = 38, SWAP = 39, CLEAR = 40, DONE = 41, COUNT = 42;
    /** The pad's numbers and symbols, five across; it opens on the 8, so nothing is more than four steps away. */
    static final String EXTRAS = "1234567890.,?!'-&@#:";
    static final int EXTRAS_ACROSS = 5, EXTRAS_START = 7;
    static final int NONE = 0, MOVED = 1, TYPED = 2;
    private static final long TWICE_MS = 600;

    /** The key at each step: 7 rows of 8. */
    private static final int[][] ROWS = new int[7][];

    static {
        for (int y = 0; y < 6; y++) {
            ROWS[y] = new int[8];
            ROWS[y][0] = SPACE;
            for (int x = 0; x < ACROSS; x++) ROWS[y][x + 1] = y * ACROSS + x;
            ROWS[y][7] = y < 3 ? DELETE : SHIFT;
        }
        ROWS[6] = new int[] {SWAP, SWAP, CLEAR, CLEAR, DONE, DONE, DONE, DONE};
    }

    int x = 1, y;
    boolean symbols;
    /** Capitals: 0 off, 1 for one letter, 2 until Shift is pressed again. */
    int shift;
    private long shiftedAt = -TWICE_MS;
    /** The pad: the letter it's open on (0: closed), and the one of EXTRAS picked (-1: its first page). */
    char pad;
    int extra = -1;
    String text = "";

    int key() {
        return ROWS[y][x];
    }

    /** One arrow; false: it leaves the keyboard that way. */
    boolean step(int dx, int dy) {
        int toX = x + dx, toY = y + dy;
        while (toY >= 0 && toY < ROWS.length && toX >= 0 && toX < 8) {
            if (ROWS[toY][toX] != key()) {
                x = toX;
                y = toY;
                return true;
            }
            toX += dx;
            toY += dy;
        }
        return false;
    }

    /** The focus on that key; a tall one keeps the row it was entered from. */
    void land(int key) {
        if (key() == key) return;
        for (int row = 0; row < ROWS.length; row++) {
            for (int at = 0; at < 8; at++) {
                if (ROWS[row][at] != key) continue;
                x = at;
                y = row;
                return;
            }
        }
    }

    /** What a letter's key shows, and types. */
    char face(int key) {
        char c = (symbols ? SYMBOLS : LETTERS).charAt(key);
        return shift == 0 ? c : Character.toUpperCase(c);
    }

    /** OK on the focused key; DONE changes nothing here. */
    void press(long now) {
        int key = key();
        if (key < SPACE) {
            type(face(key));
        } else if (key == SPACE) {
            type(' ');
        } else if (key == DELETE) {
            delete();
        } else if (key == SHIFT) {
            symbols = false;   // symbols have no capitals: Shift there goes back to the letters
            shift = shift == 0 ? 1 : shift == 1 && now - shiftedAt < TWICE_MS ? 2 : 0;
            shiftedAt = now;
        } else if (key == SWAP) {
            symbols = !symbols;
            shift = 0;
        } else if (key == CLEAR) {
            text = "";
        }
    }

    /** OK held: the pad on a letter, everything gone on Delete; false: nothing for this key. */
    boolean hold() {
        int key = key();
        if (key == DELETE) {
            text = "";
            return true;
        }
        if (key >= SPACE) return false;
        pad = face(key);
        extra = -1;
        return true;
    }

    /** The pad's letter in its other case, or 0 for a number or a symbol. */
    char other() {
        char o = Character.isUpperCase(pad) ? Character.toLowerCase(pad) : Character.toUpperCase(pad);
        return o == pad ? 0 : o;
    }

    /** An arrow (or 0, 0 for OK) while the pad is open. */
    int padPress(int dx, int dy) {
        if (extra >= 0 && (dx != 0 || dy != 0)) {
            int toX = Math.max(0, Math.min(EXTRAS_ACROSS - 1, extra % EXTRAS_ACROSS + dx));
            int toY = Math.max(0, Math.min((EXTRAS.length() - 1) / EXTRAS_ACROSS, extra / EXTRAS_ACROSS + dy));
            int to = toY * EXTRAS_ACROSS + toX;
            if (to == extra) return NONE;
            extra = to;
            return MOVED;
        }
        if (dy > 0) {
            extra = EXTRAS_START;
            return MOVED;
        }
        if (dy < 0 && other() == 0) return NONE;
        char c = extra >= 0 ? EXTRAS.charAt(extra) : dy < 0 ? other() : dx > 0 ? ' ' : pad;
        boolean gone = dx < 0;
        closePad();
        if (gone) delete();
        else type(c);
        return TYPED;
    }

    void closePad() {
        pad = 0;
        extra = -1;
    }

    void type(char c) {
        if (text.length() < MAX) text += c;
        if (shift == 1) shift = 0;
    }

    void delete() {
        if (!text.isEmpty()) text = text.substring(0, text.offsetByCodePoints(text.length(), -1));
    }

    void set(String s) {
        text = s.length() <= MAX ? s : s.substring(0, Character.isHighSurrogate(s.charAt(MAX - 1)) ? MAX - 1 : MAX);   // never half an emoji
    }
}
