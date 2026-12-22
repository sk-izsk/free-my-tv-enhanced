package io.freemytv;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * [custom] The badges of the Continue Watching row (length, rating, year), the same as the picks'. The TV's watch data
 * has none, so each title is looked up on TMDB once (Recs.titleBadges, with your key; nothing without one) and kept
 * on the TV. The home screen only reads the cache while it draws; the lookups run on one background thread.
 */
final class WatchInfo {
    private WatchInfo() {}

    private static final String[] NONE = new String[3];   // looked up this run and not found: not asked again until a restart
    private static final Map<String, String[]> CACHE = new ConcurrentHashMap<>();
    private static final ExecutorService IO = Workers.single("watch-info");
    private static final String SEP = "\u0001";

    private static String key(WatchNext.Item it) {
        return "v5|" + it.title.toLowerCase(Locale.ROOT) + "|" + (it.episode != null) + "|" + Ui.language;   // v3: with the TMDB id, v4: and the service, v5: or its TMDB logo
    }

    /** {kind ("movie" or "tv"), TMDB id} of the title, or null when it isn't known (no key, no match, not looked up yet). */
    static String[] ref(WatchNext.Item it) {
        String[] v = get(it);
        if (v == null || v.length < 5 || v[3] == null || v[3].isEmpty() || v[4] == null || v[4].isEmpty()) return null;
        return new String[] {v[3], v[4]};
    }

    /** The TV's app that carries the title (TMDB's providers, only the ones installed), or null. */
    static String service(WatchNext.Item it) {
        String[] v = get(it);
        return v == null || v.length < 6 || v[5] == null || v[5].isEmpty() ? null : v[5];
    }

    /** {rating, length, year} (each may be null), or null when not known (yet). Memory only: safe while drawing. */
    static String[] get(WatchNext.Item it) {
        if (it.title == null || it.clip) return null;   // a clip isn't a film or a show, whatever its title matches
        String[] v = CACHE.get(key(it));
        return v == NONE ? null : v;
    }

    /** Looks up what the cache lacks, then runs `done` (on the lookup thread) if anything new arrived. */
    static void load(Context c, List<WatchNext.Item> items, Runnable done) {
        final List<WatchNext.Item> todo = new ArrayList<>();
        for (WatchNext.Item it : items) if (it.title != null && !it.clip && !CACHE.containsKey(key(it))) todo.add(it);
        if (todo.isEmpty()) return;
        final SharedPreferences sp = c.getApplicationContext().getSharedPreferences("watchinfo", Context.MODE_PRIVATE);
        IO.execute(() -> {
            boolean fresh = false;
            // Titles leave Continue Watching but stayed saved for good, old key versions too: past 300, start over.
            // shortcut: drops every title at once (each is one TMDB lookup again), keep an order if lookups matter.
            if (sp.getAll().size() > 300) sp.edit().clear().apply();
            for (WatchNext.Item it : todo) {
                String k = key(it);
                if (CACHE.containsKey(k)) continue;
                String saved = sp.getString(k, null);
                if (saved != null) {
                    CACHE.put(k, saved.split(SEP, -1));
                    fresh = true;
                    continue;
                }
                try {
                    String[] v = Recs.titleBadges(c, it.title, it.episode != null);
                    if (v == null) {
                        CACHE.put(k, NONE);
                        continue;
                    }
                    CACHE.put(k, v);
                    sp.edit().putString(k, join(v)).apply();
                    fresh = true;
                } catch (Exception e) {   // offline, a bad key: try again at the next start; never reaches the home screen
                    AppLog.w("watch badges: " + e.getMessage());
                }
            }
            if (fresh && done != null) done.run();
        });
    }

    private static String join(String[] v) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < v.length; i++) s.append(i > 0 ? SEP : "").append(v[i] == null ? "" : v[i]);
        return s.toString();
    }
}
