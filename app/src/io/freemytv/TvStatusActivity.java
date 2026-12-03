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
import android.os.Debug;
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
import java.util.concurrent.Executors;

/**
 * [custom] The owner's addition (see ENHANCED.md): TV Status, a glass panel on the right over the live home screen,
 * drawn as the "TV Status" section of Weatherglass TV's settings drawer (github.com/faizaldjoo/weatherglass-tv, MIT:
 * its layout, sizes and colors). Memory, storage, CPU (sampled through the TV's own ADB every few seconds while open), how long the TV has
 * been up and its network; and four actions, all through the TV's ADB: Free memory (am kill-all: background processes
 * only), Clear caches (pm trim-caches), Restart home screen, Reboot TV (OK twice); and the Performance mode switch.
 * Opened from the drawer's shortcut, a top button (HomeApps) or a remote button over any app (RemoteKeys). Back closes it. Nothing here may throw into :home (its watchdog counts crashes).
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
    private static final String[] ICONS = {"recents", "store", "home", "tv", "fan"};
    private static final String[] ACTIONS = {"Free memory", "Clear caches", "Restart home screen", "Reboot TV", "Performance mode"};
    private static final int REBOOT = 3, PERF = 4;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private PanelView view;
    private Click click;
    private volatile boolean open = true;

    // What the panel shows, written on the main thread (never built while drawing).
    private String memPct = "…", memNote = "", ours = "", storePct = "…", storeNote = "", cpuPct = "…", cpuNote = "",
            upValue = "…", netWord = "…", netNote = "";
    private float memFrac, storeFrac, cpuFrac = -1;
    private int netBars;
    /** What a row says on its right: its hint, or how its action went ("Freed 120 MB"). */
    private final String[] rowText = {"stops background apps", "", "", "about 40 s", ""};
    private long[] lastCpu;
    private int focus;
    private boolean rebootArmed, busy;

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
        view = new PanelView(this, k);
        setContentView(view);
        // Asked for from the remote: no copy came with it, so take one if the home screen is behind us.
        if (frost == null && HomeActivity.shown != null) {
            ScreenBlur.capture(HomeActivity.shown, main, blurred -> {
                if (!open) return;
                frost = blurred;
                view.invalidate();
            });
        }
        perfText();
        refreshLocal();
        sampleCpu();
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
        io.shutdownNow();
        click.release();
        super.onDestroy();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    // MARK: - What's measured

    /** Memory, storage, uptime and network: what the app can read itself (cheap; every 2 s while open). */
    private void refreshLocal() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            long used = mi.totalMem - mi.availMem;
            memFrac = mi.totalMem > 0 ? used / (float) mi.totalMem : 0;
            memPct = Math.round(memFrac * 100) + "%";
            memNote = gb(used) + " GB of " + gb(mi.totalMem) + " GB";
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            long total = fs.getTotalBytes(), free = fs.getAvailableBytes();
            storeFrac = total > 0 ? (total - free) / (float) total : 0;
            storePct = Math.round(storeFrac * 100) + "%";
            storeNote = gb(free) + " GB free of " + gb(total) + " GB";
            upValue = duration(SystemClock.elapsedRealtime());
            network();
        } catch (RuntimeException e) {
            AppLog.w("tv status: " + e.getMessage());
        }
        view.invalidate();
        if (open) main.postDelayed(this::refreshLocal, 2000);
    }

    /** CPU use since the last sample, from /proc/stat through the TV's ADB (apps can't read it); every 3 s while open. */
    private void sampleCpu() {
        io.execute(() -> {
            long[] now = null;
            try (Adb adb = Adb.connect(getApplicationContext(), 10_000, null)) {
                now = parseCpu(adb.shell("head -1 /proc/stat"));
            } catch (Throwable e) {
                AppLog.w("tv status cpu: " + e.getMessage());
            }
            final long[] sample = now;
            main.post(() -> {
                if (sample == null) {
                    if (cpuFrac < 0) cpuPct = "Unavailable";
                } else if (lastCpu != null) {
                    long busyD = sample[0] - lastCpu[0], allD = sample[1] - lastCpu[1];
                    if (allD > 0) {
                        cpuFrac = Math.max(0, Math.min(1, busyD / (float) allD));
                        cpuPct = Math.round(cpuFrac * 100) + "%";
                        cpuNote = "the whole TV, 3 s";
                    }
                }
                if (sample != null) lastCpu = sample;
                view.invalidate();
                if (open) main.postDelayed(this::sampleCpu, 3000);
            });
        });
    }

    /** {busy, total} jiffies from /proc/stat's first line. */
    private static long[] parseCpu(String line) {
        String[] p = line.trim().split("\\s+");
        if (p.length < 5 || !p[0].equals("cpu")) return null;
        long total = 0, idle = 0;
        for (int i = 1; i < p.length; i++) {
            long v = Long.parseLong(p[i]);
            total += v;
            if (i == 4 || i == 5) idle += v;   // idle, iowait
        }
        return new long[] {total - idle, total};
    }

    /** The signal as 0 to 4 bars and a word (Wired, or Wi-Fi with its strength in dBm), as Weatherglass shows it. */
    private void network() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
        netNote = "";
        if (caps == null) {
            netBars = 0;
            netWord = "No network";
        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            netBars = 4;
            netWord = "Wired";
        } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            netWord = "Wi-Fi";
            int rssi = Build.VERSION.SDK_INT >= 29 ? caps.getSignalStrength() : Integer.MIN_VALUE;
            if (rssi == Integer.MIN_VALUE) {   // Android 8 and 9 don't say without another permission
                netBars = 4;
            } else {
                netBars = rssi >= -55 ? 4 : rssi >= -65 ? 3 : rssi >= -75 ? 2 : 1;
                netNote = rssi + " dBm";
            }
        } else {
            netBars = 4;
            netWord = "Connected";
        }
    }

    private static String gb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f", bytes / 1073741824.0);
    }

    private static String duration(long ms) {
        long m = ms / 60_000, d = m / 1440, h = m % 1440 / 60;
        if (d > 0) return d + (d == 1 ? " day" : " days");
        if (h > 0) return h + " h " + m % 60 + " min";
        return m % 60 + " min";
    }

    private void perfText() {
        rowText[PERF] = Prefs.performance() ? "On" : "Off";
    }

    // MARK: - Actions

    private void act(int i) {
        if (busy) return;
        if (i == PERF) {   // the home screen behind reads Ui.lite as it draws
            boolean on = !Prefs.performance();
            Prefs.setPerformance(on);
            Ui.lite = on;
            disarm();
            perfText();
            click.open();
            view.invalidate();
            return;
        }
        if (i == REBOOT && !rebootArmed) {
            rebootArmed = true;
            rowText[REBOOT] = "OK again to reboot";
            click.open();
            view.invalidate();
            main.postDelayed(() -> { disarm(); view.invalidate(); }, 5000);
            return;
        }
        rebootArmed = false;
        if (i == 2) {   // the home screen's process ends; the system brings Home back
            click.open();
            finish();
            // Its own handler: onDestroy clears `main`.
            new Handler(Looper.getMainLooper()).postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 400);
            return;
        }
        busy = true;
        rowText[i] = i == REBOOT ? "Rebooting…" : "One moment…";
        click.open();
        view.invalidate();
        io.execute(() -> {
            String result;
            try (Adb adb = Adb.connect(getApplicationContext(), 15_000, null)) {
                if (i == 0) {
                    long before = availMem();
                    adb.shell("am kill-all");
                    SystemClock.sleep(1500);
                    result = "Freed " + Math.max(0, availMem() - before) / 1048576 + " MB";
                } else if (i == 1) {
                    long before = freeData();
                    adb.shell("pm trim-caches 1024G");
                    result = "Cleared " + Math.max(0, freeData() - before) / 1048576 + " MB";
                } else {
                    adb.shell("reboot");
                    result = "Rebooting…";
                }
            } catch (Throwable e) {
                AppLog.w("tv status action: " + e.getMessage());
                result = "Couldn't: try again";
            }
            final String r = result;
            main.post(() -> {
                busy = false;
                rowText[i] = r;
                view.invalidate();
            });
        });
    }

    private void disarm() {
        if (!rebootArmed) return;
        rebootArmed = false;
        rowText[REBOOT] = "about 40 s";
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

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                if (!down) return true;
                int next = focus + (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
                if (next >= 0 && next < ACTIONS.length) {
                    focus = next;
                    disarm();
                    click.move();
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
                if (!down && !e.isCanceled()) act(focus);
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!down) {
                    click.move();
                    finish();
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
        private static final float L = 26, R = 684, INSET = 24, ROWS_TOP = 520, LIST_H = 60, GAP = 2, BAR_H = 6;
        private static final int BLUE = 0xFF5AA9FF, AMBER = 0xFFFFC266, INK = 0xFF1C1C1E;
        private final float k;
        private final boolean night;
        private final Paint heading, header, big, note, rowLabel, rowValue, small;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), white = new Paint(Paint.ANTI_ALIAS_FLAG),
                sheen = new Paint(Paint.ANTI_ALIAS_FLAG), border = new Paint(Paint.ANTI_ALIAS_FLAG),
                shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Shadows shadows = new Shadows();
        private final RectF r = new RectF();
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
            white.setColor(0xFFF5F5F7);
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
            c.drawRoundRect(r, rad, rad, fill);
            c.drawRoundRect(r, rad, rad, sheen);
            r.inset(k, k);
            c.drawRoundRect(r, rad, rad, border);

            c.drawText("TV Status", (L + 14) * k, 70 * k + Ui.halfCap(heading), heading);

            float x = (L + INSET) * k, width = (R - L - 2 * INSET) * k, mid = x + width / 2;
            stat(c, "MEMORY", "apps", memPct, memNote, memFrac, x, width, 126);
            stat(c, "STORAGE", "usb", storePct, storeNote, storeFrac, x, width, 222);
            stat(c, "CPU", "bolt", cpuPct, cpuNote, cpuFrac, x, width, 318);
            title(c, "UP FOR", "sync", x, 424 * k);
            title(c, "NETWORK", "wifi", mid, 424 * k);
            float y = 470 * k;
            c.drawText(upValue, x, y, big);
            for (int i = 0; i < 4; i++) {   // signal bars, as Weatherglass draws them
                float bh = (9 + 5 * i) * k, bx = mid + i * 9 * k;
                fill.setColor(i < netBars ? (netBars <= 1 ? AMBER : 0xFFFFFFFF) : 0x40FFFFFF);
                r.set(bx, y - bh, bx + 6 * k, y);
                c.drawRoundRect(r, 2 * k, 2 * k, fill);
            }
            c.drawText(netWord, mid + 46 * k, y, big);
            if (!netNote.isEmpty()) c.drawText(netNote, mid + 46 * k + big.measureText(netWord) + 16 * k, y, note);

            for (int i = 0; i < ACTIONS.length; i++) {
                float top = (ROWS_TOP + i * (LIST_H + GAP)) * k;
                r.set(L * k, top, R * k, top + LIST_H * k);
                boolean f = i == focus;
                if (f) {   // the focused row: white, a touch larger, with a soft shadow
                    float s = 1.02f, cx = r.centerX(), cy = r.centerY(), hw = r.width() * s / 2, hh = r.height() * s / 2;
                    r.set(cx - hw, cy - hh, cx + hw, cy + hh);
                    float rr = 22 * k * s;
                    r.offset(0, 10 * k);
                    shadow.setColor(0x66000000);
                    shadows.draw(c, r, rr, 22 * k, shadow);
                    r.offset(0, -10 * k);
                    c.drawRoundRect(r, rr, rr, white);
                }
                boolean danger = i == REBOOT;
                rowLabel.setColor(danger ? (f ? 0xFFD70015 : 0xFFFF6B64) : f ? INK : 0xF2FFFFFF);
                float base = r.centerY() + Ui.halfCap(rowLabel);
                Symbols.draw(getContext(), c, ICONS[i], r.left + (INSET + 12) * k, r.centerY(), 28 * k, rowLabel.getColor());
                c.drawText(ACTIONS[i], r.left + (INSET + 48) * k, base, rowLabel);
                rowValue.setColor(f ? 0x991C1C1E : 0x9EFFFFFF);
                c.drawText(rowText[i], r.right - INSET * k, base, rowValue);
            }
            c.drawText("Back  close", x, (H - 20) * k, small);
            c.restore();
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
