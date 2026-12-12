package io.freemytv;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * [custom] The app's own cache folder (posters, backdrops, genre row and provider images, shelf logos) kept under
 * LIMIT: once per process start, on a background thread, the oldest files go first, and download leftovers (.part)
 * older than 10 minutes always go. All of it loads again when it's needed, so nothing is lost but a download.
 * Clear caches (TV Status) still empties it whole. No Android classes: tests/CacheBudgetTest.java runs it.
 */
final class CacheBudget {
    private CacheBudget() {}

    static final long LIMIT = 40L * 1024 * 1024;
    private static volatile boolean done;

    /** 20 s after the home screen starts (not while it draws its first frames), at the lowest priority. */
    static void trimOnce(File root) {
        if (done) return;
        done = true;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(20_000);
                trim(root, LIMIT, System.currentTimeMillis());
            } catch (InterruptedException | RuntimeException ignored) {   // a cache: nothing to report
            }
        }, "cache-budget");
        t.setPriority(Thread.MIN_PRIORITY);   // Android's lowest (nice 19)
        t.setDaemon(true);
        t.start();
    }

    /** Deletes the oldest files under `root` until the rest fit in `limit`; returns the bytes kept. */
    static long trim(File root, long limit, long now) {
        List<File> files = new ArrayList<>();
        collect(root, files, 0);
        long total = 0;
        List<File> keep = new ArrayList<>();
        for (File f : files) {
            if (f.getName().endsWith(".part") && now - f.lastModified() > 10 * 60_000L) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            } else {
                keep.add(f);
                total += f.length();
            }
        }
        if (total <= limit) return total;
        File[] sorted = keep.toArray(new File[0]);
        long[] when = new long[sorted.length];
        for (int i = 0; i < sorted.length; i++) when[i] = sorted[i].lastModified();   // read once: it's a file system call
        Integer[] idx = new Integer[sorted.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Long.compare(when[a], when[b]));
        for (int i = 0; i < idx.length && total > limit; i++) {
            File f = sorted[idx[i]];
            long len = f.length();
            if (f.delete()) total -= len;
        }
        return total;
    }

    private static void collect(File dir, List<File> out, int depth) {
        File[] list = dir.listFiles();
        if (list == null || depth > 3) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, out, depth + 1);
            else out.add(f);
        }
    }
}
