package io.freemytv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Map;

/**
 * [custom] The owner's addition (see ENHANCED.md): Home Settings > Usual app first. While it's on, each app opened from
 * this home screen counts once for the part of the day it was opened in (8 parts of 3 hours), and Home puts the
 * focus on the shelf app opened most in this part of the day (3 times at least), not the first one. Only what's opened
 * here: no usage access, nothing read from other apps. Kept in its own private file (never exported or synced);
 * turning it off forgets it.
 */
final class UsualApp {
    private UsualApp() {}

    private static final int AT_LEAST = 3, HALVE_AT = 40, MOST_ENTRIES = 160;

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("usual", Context.MODE_PRIVATE);
    }

    static int slot(long now) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        return cal.get(Calendar.HOUR_OF_DAY) / 3;
    }

    /** An app was opened from the home screen (UI thread; apply() writes later). */
    static void opened(Context c, String pkg) {
        if (pkg == null || !Prefs.usualFirst()) return;
        SharedPreferences sp = sp(c);
        Map<String, ?> all = sp.getAll();
        String prefix = slot(System.currentTimeMillis()) + "|";
        SharedPreferences.Editor e = sp.edit();
        int n = sp.getInt(prefix + pkg, 0) + 1;
        e.putInt(prefix + pkg, n);
        if (n > HALVE_AT) {   // older habits fade: the whole part of the day counts half
            for (Map.Entry<String, ?> en : all.entrySet()) {
                if (en.getKey().startsWith(prefix) && en.getValue() instanceof Integer) {
                    e.putInt(en.getKey(), Math.max(1, ((Integer) en.getValue()) / 2));
                }
            }
            e.putInt(prefix + pkg, n / 2);
        }
        if (all.size() > MOST_ENTRIES) {   // apps opened once and never again leave
            for (Map.Entry<String, ?> en : all.entrySet()) {
                if (Integer.valueOf(1).equals(en.getValue()) && !en.getKey().equals(prefix + pkg)) e.remove(en.getKey());
            }
        }
        e.apply();
    }

    /** The app opened most in this part of the day, or null (too few times, or off). */
    static String now(Context c) {
        if (!Prefs.usualFirst()) return null;
        return best(sp(c).getAll(), slot(System.currentTimeMillis()));
    }

    static String best(Map<String, ?> all, int slot) {
        String prefix = slot + "|", top = null;
        int most = AT_LEAST - 1;
        for (Map.Entry<String, ?> en : all.entrySet()) {
            if (!en.getKey().startsWith(prefix) || !(en.getValue() instanceof Integer)) continue;
            int n = (Integer) en.getValue();
            if (n > most) {
                most = n;
                top = en.getKey().substring(prefix.length());
            }
        }
        return top;
    }

    static void forget(Context c) {
        sp(c).edit().clear().apply();
    }
}
