package io.freemytv;

import java.util.List;

/** [custom] DiskStats against saved shapes of /proc/stat and dumpsys diskstats (Android 11). */
public class DiskStatsTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        long[] c = DiskStats.cpu("cpu  100 5 50 800 20 3 2 0 40 0");
        check(c != null && c[1] == 980 && c[0] == 160, "cpu: guest columns not added again");
        check(DiskStats.cpu("intr 1 2 3") == null, "cpu: another line is null");
        check(DiskStats.cpu("cpu 1 2 x 4 5") == null, "cpu: a bad number is null");

        String dump = "Latency: 1ms [512B Data Write]\n"
                + "App Cache Size: 113000448\n"
                + "Package Names: [\"com.a.big\",\"com.b.small\",\"com.c.mid\",\"bad name\"]\n"
                + "App Sizes: [1,2,3,4]\n"
                + "Cache Sizes: [9000000,32768,3000000,5000000]\n";
        long[] total = new long[1];
        List<DiskStats.App> top = DiskStats.topCaches(dump, 8, 1048576, total);
        check(top.size() == 2, "diskstats: only 1 MB and up, valid names (" + top.size() + ")");
        check(top.size() == 2 && top.get(0).pkg.equals("com.a.big") && top.get(1).pkg.equals("com.c.mid"), "diskstats: largest first");
        check(total[0] == 9000000 + 32768 + 3000000 + 5000000, "diskstats: total counts every app");
        check(DiskStats.topCaches(dump, 1, 1048576, new long[1]).size() == 1, "diskstats: at most max");
        check(DiskStats.topCaches("Package Names: [\"com.a.b\"]\nCache Sizes: [1,2]\n", 8, 0, new long[1]).isEmpty(), "diskstats: arrays that don't line up");
        check(DiskStats.topCaches("nothing here", 8, 0, new long[1]).isEmpty(), "diskstats: no arrays");
        String mem = "Total PSS by process:\n    190,849K: com.google.android.gms (pid 17042)\n"
                + "    123,590K: system (pid 801)\n    110,265K: io.freemytv:home (pid 29612 / activities)\n\nTotal PSS by OOM\n";
        List<DiskStats.Proc> p = DiskStats.topMemory(mem, 8);
        check(p.size() == 3 && p.get(0).kb == 190849 && p.get(0).pkg().equals("com.google.android.gms"), "meminfo: KB and package");
        check(p.size() == 3 && p.get(1).pkg() == null && p.get(2).name.equals("io.freemytv:home")
                && p.get(2).pkg().equals("io.freemytv"), "meminfo: system has no package; a process keeps its own part");
        check(DiskStats.topMemory(mem, 2).size() == 2 && DiskStats.topMemory("nothing", 8).isEmpty(), "meminfo: at most max, none without the section");
        if (failed > 0) System.exit(1);
    }
}
