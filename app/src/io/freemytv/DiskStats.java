package io.freemytv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * [custom] What TV Status reads from the TV's ADB, parsed: /proc/stat's CPU line and `dumpsys diskstats`' app sizes
 * (Android's own record, made now and then by the system, not a live scan). No Android classes, so
 * tests/DiskStatsTest.java runs it on a computer.
 */
final class DiskStats {
    private DiskStats() {}

    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");

    /** One app's cache. */
    static final class App {
        final String pkg;
        final long cache;

        App(String pkg, long cache) {
            this.pkg = pkg;
            this.cache = cache;
        }
    }

    /** {busy, total} jiffies from /proc/stat's first line: user to steal (guest time is already in user). */
    static long[] cpu(String line) {
        String[] p = line.trim().split("\\s+");
        if (p.length < 5 || !p[0].equals("cpu")) return null;
        long total = 0, idle = 0;
        try {
            for (int i = 1; i < p.length && i <= 8; i++) {
                long v = Long.parseLong(p[i]);
                total += v;
                if (i == 4 || i == 5) idle += v;   // idle, iowait
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return new long[] {total - idle, total};
    }

    /**
     * The apps with at least `min` bytes of cache, largest first, at most `max`; total[0] gets every app's cache.
     * Empty when the dump lacks the arrays or they don't line up.
     */
    static List<App> topCaches(String dump, int max, long min, long[] total) {
        List<App> all = new ArrayList<>();
        List<String> names = strings(line(dump, "Package Names: "));
        List<Long> sizes = numbers(line(dump, "Cache Sizes: "));
        if (names == null || sizes == null || names.size() != sizes.size()) return all;
        for (int i = 0; i < names.size(); i++) {
            long size = sizes.get(i);
            total[0] += size;
            if (size >= min && PACKAGE.matcher(names.get(i)).matches()) all.add(new App(names.get(i), size));
        }
        Collections.sort(all, (a, b) -> Long.compare(b.cache, a.cache));
        return all.size() > max ? new ArrayList<>(all.subList(0, max)) : all;
    }

    private static String line(String dump, String prefix) {
        for (String l : dump.split("\n")) {
            String t = l.trim();
            if (t.startsWith(prefix)) return t.substring(prefix.length()).trim();
        }
        return null;
    }

    /** ["a","b"]: package names have no quotes or commas in them. */
    private static List<String> strings(String array) {
        if (array == null || !array.startsWith("[") || !array.endsWith("]")) return null;
        List<String> out = new ArrayList<>();
        String body = array.substring(1, array.length() - 1).trim();
        if (body.isEmpty()) return out;
        for (String s : body.split(",")) {
            s = s.trim();
            if (s.length() < 2 || s.charAt(0) != '"' || s.charAt(s.length() - 1) != '"') return null;
            out.add(s.substring(1, s.length() - 1));
        }
        return out;
    }

    private static List<Long> numbers(String array) {
        if (array == null || !array.startsWith("[") || !array.endsWith("]")) return null;
        List<Long> out = new ArrayList<>();
        String body = array.substring(1, array.length() - 1).trim();
        if (body.isEmpty()) return out;
        try {
            for (String s : body.split(",")) out.add(Long.parseLong(s.trim()));
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }
}
