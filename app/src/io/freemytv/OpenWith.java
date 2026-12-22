package io.freemytv;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * [custom] The owner's addition (see ENHANCED.md): which apps a pick can open in. Any app on the TV that opens Nuvio's
 * title links (nuvio://tmdb/movie/603) or Stremio's (stremio:///detail/movie/tt0133093) can be one, such as Nuvio Arc
 * and Stremio Origin; one installed later shows up by itself. A pick keeps its Nuvio link; an app that takes only
 * Stremio's gets that one as it opens (stremio). Home Settings > Picks > Open picks with picks them and their order;
 * any other app can be added there too, and opens at its home. With two or more, OK on a
 * pick asks which one (HomeView's menu); with one, it just opens there. Open trailers with does the same for the
 * title page's Trailer, a YouTube link.
 */
final class OpenWith {
    private OpenWith() {}

    /** The most apps the chooser lists at once (the menu has no scroll). */
    static final int SHOWN = 3;

    private static final String NUVIO = "nuvio://tmdb/";
    private static final String[] PROBES = {NUVIO + "movie/603", "stremio:///detail/movie/tt0133093"};
    private static final long LOOKUP_MS = 2500;

    /** Every app on the TV that opens the links, as [package, label], in the system's order. */
    static List<String[]> candidates(Context c) {
        PackageManager pm = c.getPackageManager();
        List<String[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try {
            for (String probe : PROBES) {
                for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse(probe)), 0)) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(c.getPackageName()) || !seen.add(pkg)) continue;
                    out.add(new String[] {pkg, String.valueOf(ri.loadLabel(pm))});
                }
            }
        } catch (RuntimeException e) {
            AppLog.w("open with: couldn't list the apps: " + e.getMessage());
        }
        return out;
    }

    static final String TRAILER = "https://www.youtube.com/watch?v=";

    /** The apps on the TV that play a YouTube link (YouTube, SmartTube…), as [package, label]: browsers, which take any page, aren't. */
    static List<String[]> trailerApps(Context c) {
        PackageManager pm = c.getPackageManager();
        List<String[]> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try {
            for (ResolveInfo ri : pm.queryIntentActivities(page("https://example.com/"), PackageManager.MATCH_ALL)) seen.add(ri.activityInfo.packageName);
            for (ResolveInfo ri : pm.queryIntentActivities(page(TRAILER + "x"), PackageManager.MATCH_ALL)) {
                if (seen.add(ri.activityInfo.packageName)) out.add(new String[] {ri.activityInfo.packageName, String.valueOf(ri.loadLabel(pm))});
            }
        } catch (RuntimeException e) {
            AppLog.w("trailer: couldn't list the apps: " + e.getMessage());
        }
        return out;
    }

    private static Intent page(String address) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE);
    }

    /** The link is Nuvio's and this app doesn't take those: it wants Stremio's, which needs the title's IMDb id. */
    static boolean needsStremio(Context c, String pkg, String link) {
        return link != null && link.startsWith(NUVIO) && c.getPackageManager()
                .queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(pkg), 0).isEmpty();
    }

    /** The same title as Stremio's link, or null without an IMDb id: the app then opens at its home. */
    static String stremio(String nuvioLink, String imdb) {
        String title = nuvioLink.substring(NUVIO.length());   // movie/603, series/1399: the same two words in both
        return imdb == null || !imdb.matches("tt\\d+") ? null : "stremio:///detail/" + title.substring(0, title.indexOf('/') + 1) + imdb;
    }

    private static SharedPreferences ids(Context c) {
        return c.getSharedPreferences("imdb", Context.MODE_PRIVATE);
    }

    /** The picks' details bring the id along, so OK on a pick asks nobody. */
    static void remember(Context c, String nuvioLink, String imdb) {
        SharedPreferences ids = ids(c);
        SharedPreferences.Editor e = ids.edit();
        if (ids.getAll().size() > 500) e.clear();
        e.putString(nuvioLink, imdb).apply();
    }

    /** Hands Stremio's link (or null) to `then`: at once when the id is known, else after asking TMDB, on the main thread. */
    static void withStremio(Context c, String nuvioLink, Consumer<String> then) {
        String known = ids(c).getString(nuvioLink, null);
        if (known != null) {
            then.accept(stremio(nuvioLink, known));
            return;
        }
        Context app = c.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        AtomicBoolean done = new AtomicBoolean();
        main.postDelayed(() -> { if (done.compareAndSet(false, true)) then.accept(null); }, LOOKUP_MS);
        new Thread(() -> {
            String imdb = null;
            try {
                imdb = Recs.imdb(nuvioLink.substring(NUVIO.length()));
                if (!imdb.isEmpty()) remember(app, nuvioLink, imdb);
            } catch (Exception e) {
                AppLog.w("open with: no IMDb id: " + e.getClass().getSimpleName());
            }
            String link = stremio(nuvioLink, imdb);
            main.post(() -> { if (done.compareAndSet(false, true)) then.accept(link); });
        }, "imdb-id").start();
    }

    /** The chosen apps still on the TV, in the owner's order, as [package, label]; at most SHOWN. */
    static List<String[]> chosen(Context c) {
        return chosen(c, Prefs.openWith(), candidates(c));
    }

    private static List<String[]> chosen(Context c, List<String> picked, List<String[]> takers) {
        PackageManager pm = c.getPackageManager();
        List<String[]> out = new ArrayList<>();
        for (String pkg : picked) {
            String[] found = null;
            for (String[] app : takers) if (app[0].equals(pkg)) found = app;
            if (found == null && HomeApps.launchIntent(pm, pkg) != null) {   // any other app: its name alone, reading every app's costs 20 MB
                try {
                    found = new String[] {pkg, String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)))};
                } catch (PackageManager.NameNotFoundException e) {
                    continue;   // uninstalled just now
                }
            }
            if (found != null) out.add(found);
            if (out.size() == SHOWN) break;
        }
        return out;
    }

    /** Trailer's apps: the ones chosen in Open trailers with, or with none of them every app that plays YouTube links. */
    static List<String[]> trailerChoice(Context c) {
        List<String[]> takers = trailerApps(c), chosen = chosen(c, Prefs.trailerWith(), takers);
        return chosen.isEmpty() ? takers : chosen;
    }

    /** What the owner can add: the apps that take the link, then every other app, which opens at its own home. */
    static List<String[]> all(Context c, List<String[]> takers) {
        List<String[]> out = new ArrayList<>(takers);
        Set<String> seen = new HashSet<>();
        for (String[] app : out) seen.add(app[0]);
        for (String[] app : HomeApps.launchable(c)) if (seen.add(app[0])) out.add(new String[] {app[0], app[1]});
        return out;
    }

    /** What hold OK and Play ask: the chosen apps, or with fewer than two of them, every app that opens the title. */
    static List<String[]> choice(Context c) {
        List<String[]> chosen = chosen(c);
        if (chosen.size() > 1) return chosen;
        for (String[] app : candidates(c)) {
            if (chosen.size() < SHOWN && (chosen.isEmpty() || !chosen.get(0)[0].equals(app[0]))) chosen.add(app);
        }
        return chosen;
    }

    /** The first chosen app on the TV (where a pick opens without asking), or null for none. */
    static String first(Context c) {
        List<String[]> apps = chosen(c);
        return apps.isEmpty() ? null : apps.get(0)[0];
    }
}
