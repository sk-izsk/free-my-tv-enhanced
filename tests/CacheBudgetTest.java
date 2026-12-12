package io.freemytv;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;

/** [custom] CacheBudget.trim on a folder of made-up files. */
public class CacheBudgetTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    private static File file(File dir, String name, int bytes, long modified) throws IOException {
        File f = new File(dir, name);
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new byte[bytes]);
        }
        f.setLastModified(modified);
        return f;
    }

    public static void main(String[] args) throws IOException {
        File root = Files.createTempDirectory("cache-budget").toFile();
        long now = System.currentTimeMillis();
        File oldest = file(root, "recs/a.jpg", 400, now - 50_000_000);
        File old = file(root, "genre-rows/b.jpg", 400, now - 40_000_000);
        File recent = file(root, "provider-logos/c.png", 400, now - 1000);
        File stale = file(root, "recs/d.jpg.part", 100, now - 20 * 60_000L);
        File fresh = file(root, "recs/e.jpg.part", 100, now - 1000);
        long kept = CacheBudget.trim(root, 1000, now);
        check(!stale.exists(), "an old .part goes");
        check(fresh.exists(), "a .part still downloading stays");
        check(!oldest.exists(), "the oldest file goes first");
        check(old.exists() && recent.exists(), "the rest stays once it fits");
        check(kept <= 1000, "what's kept fits (" + kept + ")");
        check(CacheBudget.trim(root, 10_000, now) == kept, "under the limit nothing goes");
        if (failed > 0) System.exit(1);
    }
}
