package io.freemytv;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.concurrent.ExecutorService;

/**
 * [custom] The owner's addition (see ENHANCED.md): TV Status, a glass panel on the right over the live home screen,
 * drawn as the "TV Status" section of Weatherglass TV's settings drawer (github.com/faizaldjoo/weatherglass-tv, MIT:
 * its layout, sizes and colors). Memory, storage, CPU (sampled through the TV's own ADB while open, over one
 * connection), how long the TV has been up and its network; and the rows: Storage details (the apps with the most
 * cache, from Android's own record), Apps using memory (dumpsys meminfo's summary, read on demand), Clear caches (pm trim-caches), Close background apps (am kill-all), Restart home
 * screen, Reboot TV (OK twice) and Performance mode. Each says how it really went: the commands' exit codes are read
 * (Adb.run), and a refusal, a timeout or an unchanged number is said as such, never as success.
 * Opened from the drawer's shortcut, a top button (HomeApps) or a remote button over any app (RemoteKeys). Back closes it
 * (or leaves Storage details). Nothing here may throw into :home (its watchdog counts crashes).
 */
public class TvStatusActivity extends Activity {
    // [custom] The same panel as Settings (SettingsActivity: 710 × 876, 30 from the right, 96 from the top of a 1920 × 1080 screen).
    private static final float W = 710, H = 876, RIGHT = 30, TOP = 96, PAD = 44;   // PAD: room around the panel for its shadow
    // The home screen as it was when TV Status was asked for from it, blurred (HomeView); none over another app.
    private static volatile Bitmap frost;
    private static volatile Boolean homeNight;

    static void setBackdrop(Bitmap blurred, boolean night) {
        frost = blurred;
        homeNight = night;
    }
    private static final String[] ICONS = {"usb", "apps", "store", "recents", "home", "tv", "fan"};
    private static final int STORAGE = 0, MEMORY = 1, CLEAR = 2, CLOSE = 3, RESTART = 4, REBOOT = 5, PERF = 6;
    /** Storage details' rows: at most this many apps, each with at least 1 MB of cache. */
    private static final int TOP_APPS = 8;
    private static final long MB = 1048576;
    /** Whether `pm clear --cache-only` exists here (Android 14+ firmware that lists it in pm help); null: not asked yet. */
    private static volatile Boolean cacheOnly;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Workers.single("tv-status");
    private final ExecutorService local = Workers.single("tv-status-local");
    private PanelView view;
    private Click click;
    private volatile boolean open = true;
    /** The connection CPU samples go over while the panel is open (closed with it, which also ends a blocked read). */
    private volatile Adb cpuAdb;
    /** Why this TV can't run the ADB rows (USB debugging off, Fire TV...); null where it can. */
    private String noAdb;

    // What the panel shows, written on the main thread (never built while drawing).
    private String memPct = "…", memNote = "", storePct = "…", storeNote = "", cpuPct = "…", cpuNote = "",
            upValue = "…", netWord = "…", netNote = "";
    private float memFrac, storeFrac, cpuFrac = -1;
    private int netBars;
    private String[] labels;
    /** What a row says on its right: its hint, or how its action went. */
    private final String[] rowText = new String[ICONS.length];
    private long[] lastCpu;
    private long lastCpuAt, cpuWait = 3000;
    private int focus;
    private boolean rebootArmed, busy;
    private String hintReboot, hintCacheOnly, hintAppInfo, hintForceStop, titleText, footer;
    private String[] upper;

    // Storage details: a second page in the same panel.
    private boolean details;
    private int detailsOf = STORAGE;   // STORAGE or MEMORY
    private String detailsNote = "";
    private final java.util.List<String[]> apps = new java.util.ArrayList<>();   // {package, label, right-hand text}
    private int appFocus;
    private final Glide.Pace pace = new Glide.Pace();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        click = new Click(this);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float k = dm.widthPixels / 1920f;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.x = Math.round((RIGHT - PAD) * k);
        lp.y = Math.round((TOP - PAD) * k);
        lp.width = Math.round((W + 2 * PAD) * k);
        lp.height = Math.round((H + 2 * PAD) * k);
        getWindow().setAttributes(lp);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        overridePendingTransition(0, 0);
        labels = new String[] {Ui.tr("Storage details"), Ui.tr("Apps using memory"), Ui.tr("Clear caches"), Ui.tr("Close background apps"),
                Ui.tr("Restart home screen"), Ui.tr("Reboot TV"), Ui.tr("Performance mode")};
        hintReboot = Ui.tr("about 40 s");
        java.util.Locale loc = Ui.locale();
        upper = new String[] {Ui.tr("Memory").toUpperCase(loc), Ui.tr("Storage").toUpperCase(loc), Ui.tr("CPU").toUpperCase(loc),
                Ui.tr("Up for").toUpperCase(loc), Ui.tr("Network").toUpperCase(loc)};
        footer = Ui.tr("Back: close");
        titleText = Ui.tr("TV Status");
        hintCacheOnly = Ui.tr("OK: clear that app's cache");
        hintAppInfo = Ui.tr("OK: App info, where Clear cache is");
        hintForceStop = Ui.tr("OK: App info, where Force stop is");
        noAdb = Capabilities.missing(this, Capabilities.NEED_ADB);
        java.util.Arrays.fill(rowText, "");
        rowText[REBOOT] = hintReboot;
        if (noAdb != null) for (int i = 0; i < PERF; i++) if (i != RESTART) rowText[i] = Ui.tr("Unavailable");
        view = new PanelView(this, k);
        setContentView(view);
        // Asked for from the remote: no copy came with it, so take one if the home screen is behind us.
        if (frost == null && HomeActivity.shown != null && !Ui.lite) {
            ScreenBlur.capture(HomeActivity.shown, main, blurred -> {
                if (!open) return;
                frost = blurred;
                view.invalidate();
            });
        }
        perfText();
        refreshLocal();
        if (noAdb == null) sampleCpu();
        else cpuPct = Ui.tr("Unavailable");
    }

    @Override protected void onStop() {
        super.onStop();
        if (!isFinishing()) finish();
    }

    /** Home, or anything else taking the screen: the panel goes, never left above the home screen or holding the keys. */
    @Override protected void onPause() {
        super.onPause();
        if (!isFinishing()) finish();
    }

    @Override protected void onDestroy() {
        open = false;
        frost = null;
        homeNight = null;
        main.removeCallbacksAndMessages(null);
        Adb a = cpuAdb;
        if (a != null) a.close();   // ends a read that's waiting
        io.shutdownNow();
        local.shutdownNow();
        click.release();
        super.onDestroy();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    // MARK: - What's measured

    /** Memory, storage, uptime and network: what the app can read itself, every 2 s while open, off the UI thread. */
    private void refreshLocal() {
        local.execute(() -> {
            final String[] t = new String[8];
            final float[] f = new float[2];
            final int[] bars = new int[1];
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long used = mi.totalMem - mi.availMem;
                f[0] = mi.totalMem > 0 ? used / (float) mi.totalMem : 0;
                t[0] = Math.round(f[0] * 100) + "%";
                t[1] = Ui.trf("{used} GB of {total} GB", "used", gb(used), "total", gb(mi.totalMem));
                StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
                long total = fs.getTotalBytes(), free = fs.getAvailableBytes();
                f[1] = total > 0 ? (total - free) / (float) total : 0;
                t[2] = Math.round(f[1] * 100) + "%";
                t[3] = Ui.trf("{free} GB free of {total} GB", "free", gb(free), "total", gb(total));
                t[4] = duration(SystemClock.elapsedRealtime());
                network(t, bars);
            } catch (RuntimeException e) {
                AppLog.w("tv status: " + e.getMessage());
                return;
            } finally {
                if (open) main.postDelayed(this::refreshLocal, 2000);
            }
            main.post(() -> {
                if (!open) return;
                memFrac = f[0];
                memPct = t[0];
                memNote = t[1];
                storeFrac = f[1];
                storePct = t[2];
                storeNote = t[3];
                upValue = t[4];
                netWord = t[5];
                netNote = t[6];
                netBars = bars[0];
                view.invalidate();
            });
        });
    }

    /**
     * CPU use since the last sample, from /proc/stat through the TV's ADB (apps can't read it), over one connection while
     * open. Not while an action runs (it has the worker); after a failure it waits longer each time (up to 30 s).
     */
    private void sampleCpu() {
        if (!open) return;
        if (busy) {
            main.postDelayed(this::sampleCpu, 3000);
            return;
        }
        io.execute(() -> {
            long[] now = null;
            String refused = null;
            try {
                if (cpuAdb == null) cpuAdb = Adb.connect(getApplicationContext(), 10_000, null);
                now = DiskStats.cpu(cpuAdb.shell("head -1 /proc/stat"));
            } catch (Throwable e) {
                AppLog.w("tv status cpu: " + e.getMessage());
                if (e instanceof Adb.NotAllowed) refused = e.getMessage();
                Adb a = cpuAdb;
                cpuAdb = null;
                if (a != null) a.close();
            }
            final long[] sample = now;
            final String why = refused;
            final long at = SystemClock.elapsedRealtime();
            main.post(() -> {
                if (!open) return;
                if (why != null) {   // asked once: no more prompts on the TV while the panel is open
                    cpuPct = Ui.tr("Unavailable");
                    cpuNote = why;
                    view.invalidate();
                    return;
                }
                if (sample == null) {
                    if (cpuFrac < 0) cpuPct = Ui.tr("Unavailable");
                    cpuWait = Math.min(30_000, cpuWait * 2);
                } else {
                    cpuWait = 3000;
                    if (lastCpu != null) {
                        long busyD = sample[0] - lastCpu[0], allD = sample[1] - lastCpu[1];
                        if (allD > 0) {
                            cpuFrac = Math.max(0, Math.min(1, busyD / (float) allD));
                            cpuPct = Math.round(cpuFrac * 100) + "%";
                            cpuNote = Ui.trf("the whole TV, {n} s", "n", Math.max(1, Math.round((at - lastCpuAt) / 1000f)));
                        }
                    }
                    lastCpu = sample;
                    lastCpuAt = at;
                }
                view.invalidate();
                main.postDelayed(this::sampleCpu, cpuWait);
            });
        });
    }

    /** The signal as 0 to 4 bars and a word (Wired, or Wi-Fi with its strength in dBm), as Weatherglass shows it. */
    private void network(String[] t, int[] bars) {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
        t[6] = "";
        if (caps == null) {
            bars[0] = 0;
            t[5] = Ui.tr("No network");
        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            bars[0] = 4;
            t[5] = Ui.tr("Wired");
        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            t[5] = Ui.tr("Wi-Fi");
            int rssi = Build.VERSION.SDK_INT >= 29 ? caps.getSignalStrength() : Integer.MIN_VALUE;
            if (rssi == Integer.MIN_VALUE) {   // Android 8 and 9 don't say without another permission
                bars[0] = 4;
            } else {
                bars[0] = rssi >= -55 ? 4 : rssi >= -65 ? 3 : rssi >= -75 ? 2 : 1;
                t[6] = rssi + " dBm";
            }
        } else {
            bars[0] = 4;
            t[5] = Ui.tr("Connected");
        }
    }

    private static String gb(long bytes) {
        return String.format(Ui.locale(), "%.1f", bytes / 1073741824.0);
    }

    private static String duration(long ms) {
        long m = ms / 60_000, d = m / 1440, h = m % 1440 / 60;
        if (d > 0) return Ui.plural("plural|one:{n} day|other:{n} days", d);
        if (h > 0) return Ui.trf("{h} h {m} min", "h", h, "m", m % 60);
        return Ui.trf("{m} min", "m", m % 60);
    }

    private void perfText() {
        rowText[PERF] = SettingsActivity.SettingsView.performanceValue();
    }

    // MARK: - Actions

    private void act(int i) {
        if (busy) return;
        if (i == PERF) {   // the home screen behind reads Ui.lite as it draws
            Prefs.stepPerformanceMode(1);
            Ui.lite = Prefs.performance();
            disarm();
            perfText();
            click.open();
            view.invalidate();
            return;
        }
        if (noAdb != null && i != RESTART) {
            click.move();
            android.widget.Toast.makeText(this, noAdb, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (i == REBOOT && !rebootArmed) {
            rebootArmed = true;
            rowText[REBOOT] = Ui.tr("OK again to reboot");
            click.open();
            view.announceForAccessibility(rowText[REBOOT]);
            view.invalidate();
            main.postDelayed(() -> { disarm(); view.invalidate(); }, 5000);
            return;
        }
        rebootArmed = false;
        if (i == RESTART) {   // the home screen's process ends; the system brings Home back
            click.open();
            finish();
            // Its own handler: onDestroy clears `main`.
            new Handler(Looper.getMainLooper()).postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 400);
            return;
        }
        if (i == STORAGE || i == MEMORY) {
            click.open();
            openDetails(i);
            return;
        }
        busy = true;
        rowText[i] = i == REBOOT ? Ui.tr("Rebooting…") : Ui.tr("One moment…");
        click.open();
        view.invalidate();
        io.execute(() -> {
            String result;
            try (Adb adb = Adb.connect(getApplicationContext(), 15_000, null)) {
                if (i == CLOSE) {
                    Adb.Result r = adb.run("am kill-all", 20_000);
                    if (!r.ok()) {
                        result = refused(r);
                    } else {
                        SystemClock.sleep(1500);
                        result = Ui.trf("{n} MB of memory free now", "n", availMem() / MB);
                    }
                } else if (i == CLEAR) {
                    result = clearCaches(adb);
                } else {
                    adb.shell("reboot");
                    result = Ui.tr("Rebooting…");
                }
            } catch (java.net.SocketTimeoutException e) {
                result = Ui.tr("Still working: check again in a minute");
            } catch (Adb.NotAllowed e) {
                result = e.getMessage();
            } catch (Throwable e) {
                AppLog.w("tv status action: " + e.getMessage());
                result = Ui.tr("Couldn't reach the TV's ADB: try again");
            }
            final String r = result;
            main.post(() -> {
                busy = false;
                if (!open) return;
                rowText[i] = r;
                view.announceForAccessibility(labels[i] + ": " + r);
                view.invalidate();
            });
        });
    }

    /**
     * pm trim-caches with more than any TV has, so Android empties every app's cache (app data and sign-ins stay), as
     * CleanMyTV and Tellyscope do. Free space is read before and after on the same volume: the difference is what's
     * said, approximately (other apps write meanwhile), and "already small" when it didn't move.
     */
    private String clearCaches(Adb adb) throws java.io.IOException {
        long before = freeData();
        Adb.Result r = adb.run("pm trim-caches 1024G", 120_000);
        if (!r.ok() || r.out.contains("Exception") || r.out.contains("Error")) return refused(r);
        SystemClock.sleep(1000);
        long after = freeData();
        if (after - before < MB) {   // the volume's numbers can lag behind the deletes
            SystemClock.sleep(1500);
            after = freeData();
        }
        long freed = Math.max(0, after - before);
        return freed >= MB
                ? Ui.trf("{freed} MB freed, {free} GB free", "freed", freed / MB, "free", gb(after))
                : Ui.trf("Already small: {free} GB free", "free", gb(after));
    }

    private static String refused(Adb.Result r) {
        String why = r.code == -1 ? "" : r.firstLine();
        AppLog.w("tv status: refused (" + r.code + ") " + why);
        return why.isEmpty() ? Ui.tr("The TV refused") : Ui.trf("The TV refused: {why}", "why", why);
    }

    private void disarm() {
        if (!rebootArmed) return;
        rebootArmed = false;
        rowText[REBOOT] = hintReboot;
    }

    private long availMem() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem;
    }

    private static long freeData() {
        return new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
    }

    // MARK: - Storage details

    /**
     * The apps with the most cache, from `dumpsys diskstats`: Android's own record of app sizes, made now and then (not a
     * live scan), so it's read once, with no scanning of anything. OK on an app clears its cache where Android can
     * (pm clear --cache-only, Android 14+), else opens its App info, which has Clear cache. Never plain pm clear.
     */
    private void openDetails(int which) {
        details = true;
        detailsOf = which;
        appFocus = 0;
        apps.clear();
        detailsNote = Ui.tr("One moment…");
        view.invalidate();
        io.execute(() -> {
            String note;
            java.util.List<String[]> got = new java.util.ArrayList<>();
            try (Adb adb = Adb.connect(getApplicationContext(), 15_000, null)) {
                if (which == MEMORY) {   // what each process holds now, from the system's own summary (on demand: it's heavy)
                    for (DiskStats.Proc pr : DiskStats.topMemory(adb.shell(DiskStats.MEMINFO), TOP_APPS)) {
                        got.add(new String[] {pr.pkg(), pr.name, Ui.trf("{n} MB", "n", pr.kb / 1024)});
                    }
                    throw new Done(got.isEmpty() ? Ui.tr("The TV didn't say.") : Ui.tr("What each app holds in memory now, most first."));
                }
                if (cacheOnly == null) {
                    cacheOnly = Build.VERSION.SDK_INT >= 34 && adb.shell("pm help 2>&1").contains("--cache-only");
                }
                long[] total = new long[1];
                for (DiskStats.App a : DiskStats.topCaches(adb.shell("dumpsys diskstats"), TOP_APPS, MB, total)) {
                    got.add(new String[] {a.pkg, a.pkg, Ui.trf("{n} MB", "n", a.cache / MB)});
                }
                note = got.isEmpty() ? Ui.tr("No app keeps more than 1 MB of cache.")
                        : Ui.trf("{n} MB of cache in all. Android measures this now and then, not live.", "n", total[0] / MB);
            } catch (Done d) {
                note = d.getMessage();
            } catch (Adb.NotAllowed e) {
                note = e.getMessage();
            } catch (Throwable e) {
                AppLog.w("tv status storage: " + e.getMessage());
                note = Ui.tr("Couldn't reach the TV's ADB: try again");
            }
            final String n = note;
            main.post(() -> {
                if (!open || !details) return;
                android.content.pm.PackageManager pm = getPackageManager();
                for (String[] a : got) {
                    if (a[0] == null) continue;   // "system" and other processes that aren't an app
                    try {
                        String label = pm.getApplicationLabel(pm.getApplicationInfo(a[0], 0)).toString();
                        int c = a[1].indexOf(':');
                        a[1] = c < 0 ? label : label + " · " + a[1].substring(c + 1);   // an app's second process
                    } catch (Exception ignored) {   // not visible to us: its package name
                    }
                }
                apps.addAll(got);
                detailsNote = n;
                view.announceForAccessibility(n);
                view.invalidate();
            });
        });
    }

    /** Ends the memory page's read early with its note. */
    private static final class Done extends Exception {
        Done(String note) {
            super(note, null, false, false);
        }
    }

    private void actOnApp(int i) {
        if (i < 0 || i >= apps.size() || busy) return;
        final String[] a = apps.get(i);
        if (a[0] == null) {   // the system itself: nothing to open
            click.move();
            return;
        }
        click.open();
        if (detailsOf == STORAGE && Boolean.TRUE.equals(cacheOnly)) {
            busy = true;
            a[2] = Ui.tr("One moment…");
            view.invalidate();
            io.execute(() -> {
                String result;
                try (Adb adb = Adb.connect(getApplicationContext(), 15_000, null)) {
                    Adb.Result r = adb.run("pm clear --cache-only " + a[0], 60_000);
                    result = r.ok() && !r.out.contains("Error") ? Ui.tr("Cleared") : refused(r);
                } catch (Adb.NotAllowed e) {
                    result = e.getMessage();
                } catch (Throwable e) {
                    result = Ui.tr("Couldn't reach the TV's ADB: try again");
                }
                final String r = result;
                main.post(() -> {
                    busy = false;
                    if (!open) return;
                    a[2] = r;
                    view.announceForAccessibility(a[1] + ": " + r);
                    view.invalidate();
                });
            });
            return;
        }
        try {   // App info has Clear cache; the panel closes as it opens
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", a[0], null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(this, Ui.trf("Couldn't open {app}.", "app", Ui.tr("App info")), android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        click.key(e);
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                if (!down || pace.tooSoon(e)) return true;
                int step = e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1;
                if (details) {
                    int next = appFocus + step;
                    if (next >= 0 && next < apps.size()) {
                        appFocus = next;
                        click.move();
                        view.announceForAccessibility(apps.get(next)[1] + ", " + apps.get(next)[2]);
                        view.invalidate();
                    }
                    return true;
                }
                int next = focus + step;
                if (next >= 0 && next < ICONS.length) {
                    focus = next;
                    disarm();
                    click.move();
                    view.announceForAccessibility(labels[next] + (rowText[next].isEmpty() ? "" : ", " + rowText[next]));
                    view.invalidate();
                }
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (!down && !e.isCanceled()) {
                    if (details) actOnApp(appFocus);
                    else act(focus);
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down) {
                    click.back();
                    if (details) {
                        details = false;
                        view.invalidate();
                    } else {
                        finish();
                    }
                }
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    // MARK: - Drawing

    /**
     * Weatherglass TV's TV Status, as its settings drawer draws it: dark glass at night, grey glass by day, white text on
     * both; small grey headers, a big value with a grey note, thin blue bars (amber from 85%), then the action rows with
     * the focused one in white (Apple TV's focus).
     */
    private final class PanelView extends View {
        private static final float L = 26, R = 684, INSET = 24, ROWS_TOP = 462, LIST_H = 52, GAP = 2, BAR_H = 6;
        private static final int BLUE = 0xFF5AA9FF, AMBER = 0xFFFFC266, INK = 0xFF1C1C1E;
        private final float k;
        private final boolean night;
        private final Paint heading, header, big, note, rowLabel, rowValue, small;
        private final java.util.Map<String, String> fitted = new java.util.HashMap<>();
        private String noteOf;
        private java.util.List<String> noteLines = java.util.Collections.emptyList();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), white = new Paint(Paint.ANTI_ALIAS_FLAG),
                sheen = new Paint(Paint.ANTI_ALIAS_FLAG), border = new Paint(Paint.ANTI_ALIAS_FLAG),
                shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Shadows shadows = new Shadows();
        private final RectF r = new RectF();
        private final Glide pill = new Glide();   // the white row under the focus, travelling from row to row
        private int pillPage = -1;
        private final AccentPaint accent = new AccentPaint();   // [custom]
        private BitmapShader frostShader;
        private Bitmap frostShaderOf;
        private final Paint frostPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        PanelView(Context c, float k) {
            super(c);
            this.k = k;
            Boolean homeDark = homeNight;
            night = homeDark != null ? homeDark : HomeData.get(c).isNight(System.currentTimeMillis());
            heading = Ui.text(Ui.displaySemibold, 40 * k, 0xFFFFFFFF);
            header = Ui.text(Ui.semibold, 18 * k, 0x94FFFFFF);
            header.setLetterSpacing(0.06f);
            big = Ui.numbers(Ui.medium, 26 * k, 0xF2FFFFFF);
            note = Ui.text(Ui.regular, 21 * k, 0xE0FFFFFF);
            rowLabel = Ui.text(Ui.medium, 26 * k, 0xF2FFFFFF);
            rowValue = Ui.text(Ui.regular, 23 * k, 0x8CFFFFFF);
            rowValue.setTextAlign(Paint.Align.RIGHT);
            small = Ui.text(Ui.regular, 20 * k, 0x8CFFFFFF);
            accent.read();
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(1.5f * k);
            setFocusable(true);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            sheen.setShader(new LinearGradient(0, PAD * k, 0, (PAD + 220) * k, night ? 0x1FFFFFFF : 0x29FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            border.setShader(new LinearGradient(0, PAD * k, 0, (PAD + H) * k, 0x52FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
            shadow.setMaskFilter(new android.graphics.BlurMaskFilter(22 * k, android.graphics.BlurMaskFilter.Blur.NORMAL));
        }

        @Override protected void onDraw(Canvas c) {
            float w = W * k, h = H * k, rad = 44 * k;
            c.save();
            c.translate(PAD * k, PAD * k);
            r.set(0, 0, w, h);
            r.offset(-14 * k, 10 * k);
            shadow.setColor(0x73000000);
            shadows.draw(c, r, rad, 22 * k, shadow);   // the soft shadow round the panel, as Settings
            // Painted glass: TVs turn window blur off, so the panel can't show the screen behind blurred.
            r.set(0, 0, w, h);
            Bitmap shot = frost;
            if (shot != null) {
                // The home screen behind, blurred (HomeView took the copy), under a lighter glass: as Settings.
                if (frostShader == null || frostShaderOf != shot) {
                    frostShaderOf = shot;
                    frostShader = Frost.filter(new BitmapShader(shot, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP), BitmapShader.FILTER_MODE_LINEAR);
                    Matrix m = new Matrix();
                    m.setScale(1920 * k / shot.getWidth(), 1080 * k / shot.getHeight());
                    m.postTranslate(-(1920 - RIGHT - W) * k - PAD * k, -TOP * k - PAD * k);
                    frostShader.setLocalMatrix(m);
                    frostPaint.setShader(frostShader);
                }
                c.drawRoundRect(r, rad, rad, frostPaint);
                fill.setColor(night ? 0x9E0B0B0D : 0x8A48484E);
            } else {
                fill.setColor(night ? 0xF21C1C1E : 0xF25A5A62);   // over another app: plain glass
            }
            accent.glass(c, r, rad, fill, fill.getColor(), 1, r.left, r.right);   // [custom] Accent tint
            c.drawRoundRect(r, rad, rad, sheen);
            r.inset(k, k);
            c.drawRoundRect(r, rad, rad, border);

            float x = (L + INSET) * k, width = (R - L - 2 * INSET) * k, mid = x + width / 2;
            if (details) {
                drawDetails(c, x, width);
                c.restore();
                return;
            }
            c.drawText(titleText, (L + 14) * k, 70 * k + Ui.halfCap(heading), heading);
            stat(c, upper[0], "apps", memPct, memNote, memFrac, x, width, 122);
            stat(c, upper[1], "usb", storePct, storeNote, storeFrac, x, width, 208);
            stat(c, upper[2], "bolt", cpuPct, cpuNote, cpuFrac, x, width, 294);
            title(c, upper[3], "sync", x, 392 * k);
            title(c, upper[4], "wifi", mid, 392 * k);
            float y = 434 * k;
            c.drawText(upValue, x, y, big);
            for (int i = 0; i < 4; i++) {   // signal bars, as Weatherglass draws them
                float bh = (9 + 5 * i) * k, bx = mid + i * 9 * k;
                fill.setColor(i < netBars ? (netBars <= 1 ? AMBER : 0xFFFFFFFF) : 0x40FFFFFF);
                r.set(bx, y - bh, bx + 6 * k, y);
                c.drawRoundRect(r, 2 * k, 2 * k, fill);
            }
            c.drawText(netWord, mid + 46 * k, y, big);
            if (!netNote.isEmpty()) c.drawText(netNote, mid + 46 * k + big.measureText(netWord) + 16 * k, y, note);

            drawPill(c, 0, ROWS_TOP + focus * (LIST_H + GAP));
            for (int i = 0; i < ICONS.length; i++) {
                row(c, (ROWS_TOP + i * (LIST_H + GAP)) * k, i == REBOOT, ICONS[i], labels[i], rowText[i]);
            }
            c.drawText(footer, x, (H - 14) * k, small);
            c.restore();
        }

        /** Storage details: its title, the note, and an app a row with its cache on the right. */
        private void drawDetails(Canvas c, float x, float width) {
            c.drawText(labels[detailsOf], (L + 14) * k, 70 * k + Ui.halfCap(heading), heading);
            float y = 136 * k;
            if (!detailsNote.equals(noteOf)) {   // wrapped once per note, not every frame
                noteOf = detailsNote;
                noteLines = wrap(detailsNote, width);
            }
            for (String line : noteLines) {
                c.drawText(line, x, y, note);
                y += 30 * k;
            }
            if (!apps.isEmpty()) drawPill(c, 1, 220 + appFocus * (LIST_H + GAP));
            for (int i = 0; i < apps.size(); i++) {
                String[] a = apps.get(i);
                row(c, (220 + i * (LIST_H + GAP)) * k, false, "store", a[1], a[2]);
            }
            c.drawText(detailsOf == MEMORY ? hintForceStop : Boolean.TRUE.equals(cacheOnly) ? hintCacheOnly : hintAppInfo, x, (H - 14) * k, small);
        }

        /** The focused row's white pill, a touch larger than the row, with a soft shadow; on another page it's there at once. */
        private void drawPill(Canvas c, int page, float top) {
            float dx = (R - L) * 0.01f * k, dy = LIST_H * 0.01f * k, rr = 22.4f * k;
            r.set(L * k - dx, top * k - dy, R * k + dx, (top + LIST_H) * k + dy);
            if (page != pillPage) pill.place(r);
            pillPage = page;
            if (pill.step(r)) postInvalidateOnAnimation();
            r.set(pill.at);
            r.offset(0, 10 * k);
            shadow.setColor(0x66000000);
            shadows.draw(c, r, rr, 22 * k, shadow);
            accent.pill(c, pill.at, rr, white, 0xFFF5F5F7, 1);   // [custom] Accent color
        }

        /** One row: its symbol, the label and, on the right, its value; dark once the pill is under it. */
        private void row(Canvas c, float top, boolean danger, String icon, String label, String value) {
            r.set(L * k, top, R * k, top + LIST_H * k);
            boolean f = pill.covers(r) > 0.5f;
            rowLabel.setColor(danger ? (f ? 0xFFD70015 : 0xFFFF6B64) : f ? INK : 0xF2FFFFFF);
            float base = r.centerY() + Ui.halfCap(rowLabel);
            Symbols.draw(getContext(), c, icon, r.left + (INSET + 12) * k, r.centerY(), 28 * k, rowLabel.getColor());
            float labelX = r.left + (INSET + 48) * k;
            c.drawText(label, labelX, base, rowLabel);
            rowValue.setColor(f ? 0x991C1C1E : 0x9EFFFFFF);
            float room = r.right - INSET * k - labelX - rowLabel.measureText(label) - 24 * k;
            c.drawText(fit(value, room), r.right - INSET * k, base, rowValue);
        }

        /** The value cut to fit beside its label: made once per text and room (a result can be long), not every frame. */
        private String fit(String value, float room) {
            String key = value + "|" + (int) room;
            String f = fitted.get(key);
            if (f == null) {
                if (fitted.size() > 64) fitted.clear();
                f = android.text.TextUtils.ellipsize(value, new android.text.TextPaint(rowValue), Math.max(0, room),
                        android.text.TextUtils.TruncateAt.END).toString();
                fitted.put(key, f);
            }
            return f;
        }

        /** The note in lines that fit the panel's width. */
        private java.util.List<String> wrap(String text, float width) {
            java.util.List<String> out = new java.util.ArrayList<>();
            String line = "";
            for (String word : text.split(" ")) {
                String next = line.isEmpty() ? word : line + " " + word;
                if (!line.isEmpty() && note.measureText(next) > width) {
                    out.add(line);
                    line = word;
                } else {
                    line = next;
                }
            }
            if (!line.isEmpty()) out.add(line);
            return out;
        }

        /** A section's small grey header, with its symbol before it. */
        private void title(Canvas c, String text, String icon, float x, float y) {
            Symbols.draw(getContext(), c, icon, x + 10 * k, y - 6.5f * k, 20 * k, 0x94FFFFFF);
            c.drawText(text, x + 34 * k, y, header);
        }

        /** A measurement: its header, the value with a grey note after it, and a thin bar (frac < 0: none yet). */
        private void stat(Canvas c, String name, String icon, String val, String extra, float frac, float x, float width, float top) {
            // The old design, no symbol: the name, then the value at the far left and its note at the far right, then the bar.
            c.drawText(name, x, top * k, header);
            float y = (top + 42) * k;
            c.drawText(val, x, y, big);
            if (!extra.isEmpty()) {
                note.setTextAlign(Paint.Align.RIGHT);
                c.drawText(extra, x + width, y, note);
                note.setTextAlign(Paint.Align.LEFT);
            }
            y += 16 * k;
            fill.setColor(0x24FFFFFF);
            r.set(x, y, x + width, y + BAR_H * k);
            c.drawRoundRect(r, BAR_H * k / 2, BAR_H * k / 2, fill);
            if (frac <= 0) return;
            fill.setColor(frac >= 0.85f ? AMBER : BLUE);
            r.right = x + width * Math.min(1, frac);
            c.drawRoundRect(r, BAR_H * k / 2, BAR_H * k / 2, fill);
        }
    }
}
