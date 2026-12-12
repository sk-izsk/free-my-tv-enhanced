package io.freemytv;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

import java.util.Calendar;

/**
 * [custom] The owner's addition (see ENHANCED.md): Bedtime, Sleep Timer > Bedtime. Every day at that time, if the TV is
 * on, the sleep timer starts for one minute (its pill and a toast say so), so the TV goes off unless the timer is
 * stopped in Sleep Timer. One alarm, never a wake-up: a TV that was off hears it late, when it comes on, and then
 * nothing happens (LATE). Set again at every home screen start (an alarm doesn't survive a restart) and after each one.
 * The alarm goes to SleepKey in :home, where the timer and its settings live.
 */
final class Bedtime {
    private Bedtime() {}

    static final String ACTION = HomeMode.PKG + ".BEDTIME";
    private static final long LATE = 5 * 60_000L;

    private static PendingIntent alarm(Context c, long at, int flags) {
        Intent i = new Intent(ACTION).setClass(c, SleepKey.class).putExtra("at", at);
        return PendingIntent.getBroadcast(c, 1, i, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    /** The next time `minutes` (of the day) comes, after `now`. */
    static long next(long now, int minutes) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, minutes / 60);
        cal.set(Calendar.MINUTE, minutes % 60);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= now) cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /** The alarm for the next bedtime, or none while it's off. */
    static void schedule(Context c) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent old = alarm(c, 0, PendingIntent.FLAG_NO_CREATE);
        if (old != null) {
            am.cancel(old);
            old.cancel();
        }
        int minutes = Prefs.bedtime();
        if (minutes < 0) return;
        long at = next(System.currentTimeMillis(), minutes);
        PendingIntent pi = alarm(c, at, PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC, at, pi);   // RTC: never turns anything on
        } catch (SecurityException e) {   // Android 12 with exact alarms off for us: within a minute
            am.setWindow(AlarmManager.RTC, at, 60_000, pi);
        }
    }

    /** The alarm went off (SleepKey, :home): the next one, then one minute on the timer if it's time and the TV is on. */
    static void fire(Context c, long at) {
        schedule(c);
        if (Prefs.bedtime() < 0 || System.currentTimeMillis() - at > LATE) return;
        if (!c.getSystemService(PowerManager.class).isInteractive() || !Capabilities.adb(c)) return;
        int left = SleepTimer.minutesLeft(c);
        if (left > 0 && left <= 1) return;   // already about to sleep
        SleepTimer.listen(c);
        SleepTimer.set(c, 1);
        AppLog.w("Bedtime: the TV turns off in a minute");
        android.widget.Toast.makeText(c, Ui.tr("Bedtime: the TV turns off in a minute. Sleep Timer in Settings stops it."),
                android.widget.Toast.LENGTH_LONG).show();
    }

    /** ← → on its row: off, then 22:00, in steps of 15 minutes round the day, and off again after 23:45 (or before 0:00). */
    static int step(int now, int dir) {
        if (now < 0) return 22 * 60;
        int next = now + 15 * (dir < 0 ? -1 : 1);
        return next < 0 || next >= 24 * 60 ? -1 : next;
    }
}
