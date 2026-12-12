package io.freemytv;

import java.util.HashMap;
import java.util.Map;

/** [custom] Usual app first's choice and App lock's PIN rules, on a computer. */
public class HomeExtrasTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        Map<String, Object> m = new HashMap<>();
        m.put("7|com.netflix.ninja", 5);
        m.put("7|com.google.android.youtube.tv", 9);
        m.put("2|com.amazon.amazonvideo.livingroom", 20);
        m.put("7|odd", "x");
        check("com.google.android.youtube.tv".equals(UsualApp.best(m, 7)), "usual: the most opened in this part of the day");
        check(UsualApp.best(m, 3) == null, "usual: nothing opened then, no choice");
        m.clear();
        m.put("7|a", 2);
        check(UsualApp.best(m, 7) == null, "usual: twice isn't a habit yet");
        check(AppLock.validPin("1234") && AppLock.validPin("12345678") && !AppLock.validPin("123")
                && !AppLock.validPin("123456789") && !AppLock.validPin("12a4") && !AppLock.validPin(null), "PIN: 4 to 8 digits");
        String h = AppLock.digest("salt", "1234");
        check(h.length() == 64 && h.equals(AppLock.digest("salt", "1234")) && !h.equals(AppLock.digest("other", "1234"))
                && !h.equals(AppLock.digest("salt", "1235")), "PIN: salted SHA-256, never the PIN itself");
        if (failed > 0) System.exit(1);
    }
}
