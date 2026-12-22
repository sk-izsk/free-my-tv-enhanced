package io.freemytv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * [custom] The owner's addition (see ENHANCED.md phase 5): up to three genre rows under the shelf (Home Settings →
 * Picks → Genre rows; off until a genre is chosen). Each row is TMDB's most popular titles of that genre on the TV's
 * services (Recs.genreRow, the picks' own filter), movies and shows, refreshed every 3 hours; the home screen shows 7 of
 * the selected tab's kind, with the picks' own cards. Their posters (and the opened card's photo) are kept in a small memory cache and on
 * disk, loaded only for the rows the selected tab shows: nothing is fetched or decoded while the rows are off.
 * One worker for the process (a recreated home screen used to leave its own behind), and a closed instance publishes
 * nothing. A failed image waits FAIL_WAIT before it's asked again (a redraw used to ask again at once).
 */
final class GenreRows {
    static final int MAX_ROWS = 3, PER_ROW = 7;
    private static final long EVERY = 3 * 3600_000L;
    private static final String IMAGES = "https://image.tmdb.org/t/p/";
    private static final long FAIL_WAIT = 10 * 60_000L;
    private static final int MAX_BYTES = 1024 * 1024, MAX_SIDE = 1280;   // w342 is ~40 KB, w780 ~100 KB

    interface Listener {
        void onGenreRows();
        void onGenreImage();
    }

    private final Context context;
    private final Recs recs;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Workers.single("genre-rows");
    private boolean closed;
    /** "Horror|movie" → its titles. Replaced whole (read on the main thread, written there too). */
    private Map<String, List<Recs.Pick>> rows = new HashMap<>();
    private String loadedFor = "";
    private long loadedAt;
    private boolean loading;
    /** At most 21 posters of about 300 KB, and the opened card's photo with its neighbours' (1.2 MB each). */
    private final LruCache<String, Recs.Poster> posters = new LruCache<>(MAX_ROWS * PER_ROW);
    private final LruCache<String, Art> arts = new LruCache<>(4);
    private final Set<String> pending = new HashSet<>();
    private final Map<String, Long> failed = new HashMap<>();

    GenreRows(Context c, Recs recs, Listener listener) {
        context = c.getApplicationContext();
        this.recs = recs;
        this.listener = listener;
    }

    /** The genres chosen, in order (at most MAX_ROWS). */
    static List<String> chosen() {
        List<String> g = Prefs.genreRows();
        return g.size() > MAX_ROWS ? g.subList(0, MAX_ROWS) : g;
    }

    /** Fetches the rows if the genres changed or they're older than 3 hours (in the background; the listener says when). */
    void refreshIfStale() {
        List<String> genres = chosen();
        String key = String.join(",", genres) + "|" + Recs.key().hashCode() + "|" + Prefs.tasteNo().hashCode();
        long now = System.currentTimeMillis();
        if (genres.isEmpty() || loading || key.equals(loadedFor) && now - loadedAt < EVERY && now >= loadedAt) return;
        loading = true;
        IO.execute(() -> {
            if (closed) return;
            Map<String, List<Recs.Pick>> out = new HashMap<>();
            for (String g : genres) {
                for (String kind : new String[] {"movie", "tv"}) {
                    try {
                        out.put(g + "|" + kind, recs.genreRow(g, kind, 2 * PER_ROW));   // spares for the ones the picks show
                    } catch (Exception e) {
                        AppLog.w("genre row " + g + " " + kind + ": " + e.getMessage());
                    }
                }
            }
            boolean any = false;
            for (List<Recs.Pick> l : out.values()) any |= !l.isEmpty();
            final boolean got = any;   // nothing yet (the picks' filter not known): asked again next time, not in 3 hours
            main.post(() -> {
                loading = false;
                if (!got || closed) return;
                rows = out;
                loadedFor = key;
                loadedAt = System.currentTimeMillis();
                listener.onGenreRows();   // which asks for the shown rows' images (prefetch)
            });
        });
    }

    /** The row's titles for a tab: "movie", "tv", or null (Explore: movies and shows alternating). */
    List<Recs.Pick> row(String genre, String kind) {
        List<Recs.Pick> movies = rows.get(genre + "|movie"), shows = rows.get(genre + "|tv");
        if (movies == null) movies = Collections.emptyList();
        if (shows == null) shows = Collections.emptyList();
        if ("movie".equals(kind)) return movies;
        if ("tv".equals(kind)) return shows;
        List<Recs.Pick> out = new ArrayList<>();
        for (int i = 0; i < movies.size() || i < shows.size(); i++) {
            if (i < movies.size()) out.add(movies.get(i));
            if (i < shows.size()) out.add(shows.get(i));
        }
        return out;
    }

    /** The rows the tab shows, before they slide in: their images are then ready instead of decoding as they move. */
    void prefetch(List<Recs.Pick> shown) {
        for (Recs.Pick p : shown) poster(p);
    }

    /** Memory is short: the images go (from the disk cache again when the rows show). */
    void trimImages() {
        posters.evictAll();
        arts.evictAll();
    }

    /** No more work or callbacks for this instance (its home screen is gone). */
    void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        posters.evictAll();
        arts.evictAll();
    }

    /** The card's poster if it's ready; else null, and it's fetched (the listener asks for a redraw when it comes). */
    Recs.Poster poster(Recs.Pick p) {
        boolean own = p.poster != null && !p.poster.isEmpty();
        String path = own ? p.poster : p.backdrop;   // no poster: the middle of its photo
        return get(posters, "w342", path, b -> Recs.posterOf(b));
    }

    /** The opened card's photo (Card focus: Grow), as poster(). */
    Art art(Recs.Pick p) {
        return get(arts, "w780", p.backdrop, b -> new Art(Backdrop.unit(b)));
    }

    static final class Art {
        final Bitmap bitmap;
        final BitmapShader shader;

        Art(Bitmap bitmap) {
            this.bitmap = bitmap;
            shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
    }

    private <T> T get(LruCache<String, T> cache, String size, String path, java.util.function.Function<Bitmap, T> made) {
        if (closed || path == null || path.isEmpty()) return null;
        T have = cache.get(path);
        if (have != null) return have;
        String key = size + path;
        Long at = failed.get(key);
        long now = System.currentTimeMillis();
        if (at != null && now - at < FAIL_WAIT && now >= at) return null;
        if (pending.add(key)) {
            IO.execute(() -> {
                Bitmap file = closed ? null : load(size, path);
                T made1 = null;
                try {
                    if (file != null) made1 = made.apply(file);
                } catch (RuntimeException | OutOfMemoryError e) {
                    AppLog.w("genre row image: " + e.getClass().getSimpleName());
                }
                final T got = made1;
                main.post(() -> {
                    pending.remove(key);
                    if (closed) return;
                    if (got == null) {
                        if (failed.size() > 200) failed.clear();
                        failed.put(key, System.currentTimeMillis());
                        return;
                    }
                    failed.remove(key);
                    cache.put(path, got);
                    listener.onGenreImage();
                });
            });
        }
        return null;
    }

    /**
     * From the disk cache, else from TMDB (then cached); null on any error. Background thread only. The download goes
     * to a .part file renamed when whole, so a process killed halfway leaves nothing that looks cached; a file that
     * doesn't decode is deleted.
     */
    private Bitmap load(String size, String path) {
        File dir = new File(context.getCacheDir(), "genre-rows");
        File f = new File(dir, size + path.replace("/", "-"));
        File part = new File(dir, f.getName() + ".part");
        try {
            if (!f.exists()) {
                if (!dir.exists() && !dir.mkdirs()) return null;
                HttpURLConnection c = (HttpURLConnection) new URL(IMAGES + size + path).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    if (c.getResponseCode() != 200) return null;
                    byte[] buf = new byte[16 * 1024];
                    int total = 0;
                    for (int n; (n = in.read(buf)) > 0; ) {
                        if ((total += n) > MAX_BYTES) return null;
                        out.write(buf, 0, n);
                    }
                } finally {
                    c.disconnect();
                }
                if (!part.renameTo(f)) return null;
                Recs.prune(dir);
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), bounds);
            Bitmap b = null;
            if (bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth <= MAX_SIDE && bounds.outHeight <= MAX_SIDE) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.RGB_565;   // opaque photos: half the memory
                b = BitmapFactory.decodeFile(f.getPath(), o);
            }
            //noinspection ResultOfMethodCallIgnored
            if (b == null) f.delete();
            return b;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
    }
}
