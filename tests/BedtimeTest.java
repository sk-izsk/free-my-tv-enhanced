package io.freemytv;

import java.util.Calendar;

/** [custom] Bedtime.next and Bedtime.step (pure Java parts) on a computer. */
public class BedtimeTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    private static long at(int h, int m) {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.MARCH, 10, h, m, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        check(Bedtime.next(at(21, 0), 23 * 60) == at(23, 0), "later today");
        check(Bedtime.next(at(23, 30), 23 * 60) == at(23, 0) + 24 * 3600_000L, "passed: tomorrow");
        check(Bedtime.next(at(23, 0), 23 * 60) == at(23, 0) + 24 * 3600_000L, "exactly now: tomorrow, never twice");
        check(Bedtime.step(-1, 1) == 22 * 60 && Bedtime.step(-1, -1) == 22 * 60, "from off: 22:00");
        check(Bedtime.step(23 * 60 + 45, 1) == -1 && Bedtime.step(0, -1) == -1, "off past the ends of the day");
        check(Bedtime.step(22 * 60, 1) == 22 * 60 + 15 && Bedtime.step(22 * 60, -1) == 21 * 60 + 45, "15-minute steps");
        if (failed > 0) System.exit(1);
    }
}
