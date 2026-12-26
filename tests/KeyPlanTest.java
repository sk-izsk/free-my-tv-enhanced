package io.freemytv;

/** The keyboard's keys, arrows and pad (KeyPlan), without a TV. */
public final class KeyPlanTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void go(KeyPlan p, String way) {
        for (char c : way.toCharArray()) p.step(c == 'r' ? 1 : c == 'l' ? -1 : 0, c == 'd' ? 1 : c == 'u' ? -1 : 0);
    }

    private static void ok(KeyPlan p, long now) {
        p.press(now);
    }

    public static void main(String[] args) {
        check(KeyPlan.LETTERS.length() == 36 && KeyPlan.SYMBOLS.length() == 36, "36 places on both sides");

        KeyPlan p = new KeyPlan();
        check(p.key() == 0 && p.face(0) == 'a', "opens on the a");
        check(!p.step(0, -1), "up from the first row leaves");
        go(p, "ddl");
        check(p.key() == KeyPlan.SPACE && p.y == 2, "Space, from the third row");
        check(!p.step(-1, 0), "left of Space leaves");
        go(p, "r");
        check(p.key() == 12, "back to the row it was entered from");
        go(p, "lu");
        check(p.key() == KeyPlan.SPACE && p.y == 2, "up from a tall key that starts at the top leaves");
        go(p, "d");
        check(p.key() == KeyPlan.SWAP, "down from Space: the keys under it, in one step");
        go(p, "r");
        check(p.key() == KeyPlan.CLEAR, "a wide key counts once");
        go(p, "r");
        check(p.key() == KeyPlan.DONE, "Done");
        check(!p.step(1, 0) && !p.step(0, 1), "right of and under Done leave");
        p.land(5);
        go(p, "r");
        check(p.key() == KeyPlan.DELETE, "Delete is right of the first rows");
        go(p, "d");
        check(p.key() == KeyPlan.SHIFT, "Shift is under it");
        p.land(KeyPlan.SHIFT);
        check(p.y == 3, "landing where it is keeps the row");

        p = new KeyPlan();
        ok(p, 0);
        p.land(KeyPlan.SHIFT);
        ok(p, 1000);
        p.land(1);
        check(p.face(1) == 'B', "capitals show");
        ok(p, 1100);
        ok(p, 1200);
        check(p.text.equals("aBb") && p.shift == 0, "Shift is for one letter");
        p.land(KeyPlan.SHIFT);
        ok(p, 2000);
        ok(p, 2300);
        check(p.shift == 2, "twice quickly: caps lock");
        p.land(2);
        ok(p, 2400);
        ok(p, 2500);
        check(p.text.equals("aBbCC"), "it stays");
        p.land(KeyPlan.SHIFT);
        ok(p, 9000);
        check(p.shift == 0, "off again");
        ok(p, 9100);
        check(p.shift == 1, "on once");
        ok(p, 9900);
        check(p.shift == 0, "slowly twice: off");
        p.land(KeyPlan.SWAP);
        ok(p, 0);
        check(p.symbols && p.face(3) == '!', "symbols");
        p.land(KeyPlan.SHIFT);
        ok(p, 20000);
        check(!p.symbols, "Shift goes back to the letters");
        p.land(KeyPlan.DELETE);
        ok(p, 0);
        check(p.text.equals("aBbC"), "Delete");
        check(p.hold() && p.text.isEmpty(), "held, it clears");
        ok(p, 0);
        check(p.text.isEmpty(), "nothing to delete");
        p.set("hi 😀");
        p.delete();
        check(p.text.equals("hi "), "an emoji from a phone goes whole");
        p.land(KeyPlan.CLEAR);
        ok(p, 0);
        check(p.text.isEmpty(), "Clear");
        check(!p.hold(), "only letters and Delete can be held");

        p = new KeyPlan();
        p.set("x");
        p.land(3);
        check(p.hold() && p.pad == 'd' && p.other() == 'D', "the pad on the d");
        check(p.padPress(0, 0) == KeyPlan.TYPED && p.text.equals("xd") && p.pad == 0, "OK types it");
        p.hold();
        p.padPress(0, -1);
        check(p.text.equals("xdD"), "up: the capital");
        p.hold();
        p.padPress(1, 0);
        check(p.text.equals("xdD "), "right: a space");
        p.hold();
        p.padPress(-1, 0);
        check(p.text.equals("xdD") && p.pad == 0, "left: deletes");
        p.hold();
        check(p.padPress(0, 1) == KeyPlan.MOVED && p.extra == 7, "down: the numbers, on the 8");
        check(p.padPress(1, 0) == KeyPlan.MOVED && p.padPress(1, 0) == KeyPlan.MOVED && p.padPress(1, 0) == KeyPlan.NONE, "they end at the side");
        p.padPress(0, 0);
        check(p.text.equals("xdD0") && p.pad == 0 && p.extra == -1, "OK types the number");
        p.land(26);
        p.hold();
        check(p.other() == 0 && p.padPress(0, -1) == KeyPlan.NONE && p.pad == '1', "a number has no capital: the pad stays");
        p.closePad();

        p.set(new String(new char[400]).replace('\0', 'a'));
        check(p.text.length() == KeyPlan.MAX, "no longer than MAX");
        p.type('b');
        check(p.text.length() == KeyPlan.MAX && !p.text.contains("b"), "and no letter past it");
        p.set(new String(new char[KeyPlan.MAX - 1]).replace('\0', 'a') + "😀");
        check(p.text.length() == KeyPlan.MAX - 1, "an emoji that doesn't fit goes whole");
        System.out.println("KeyPlan: ok");
    }
}
