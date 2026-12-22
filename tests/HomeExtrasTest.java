package io.freemytv;

import java.util.HashMap;
import java.util.Map;

/** [custom] Usual app first's choice, App lock's PIN rules, a folder's order and the cast page's sums, on a computer. */
public class HomeExtrasTest {
    private static int failed;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        Map<String, Object> m = new HashMap<>();
        m.put("7|com.netflix.ninja", 5);
        m.put("7|com.google.android.youtube.tv", 9);
        m.put("2|com.amazon.amazonvideo.livingroom", 20);
        m.put("7|odd", "x");
        check("com.google.android.youtube.tv".equals(UsualApp.best(m, 7)), "usual: the most opened in this part of the day");
        check(UsualApp.best(m, 3) == null, "usual: nothing opened then, no choice");
        m.clear();
        m.put("7|a", 2);
        check(UsualApp.best(m, 7) == null, "usual: twice isn't a habit yet");
        check(AppLock.validPin("1234") && AppLock.validPin("12345678") && !AppLock.validPin("123")
                && !AppLock.validPin("123456789") && !AppLock.validPin("12a4") && !AppLock.validPin(null), "PIN: 4 to 8 digits");
        String h = AppLock.digest("salt", "1234");
        check(h.length() == 64 && h.equals(AppLock.digest("salt", "1234")) && !h.equals(AppLock.digest("other", "1234"))
                && !h.equals(AppLock.digest("salt", "1235")), "PIN: salted SHA-256, never the PIN itself");
        java.util.List<String> apps = java.util.Arrays.asList("a", "b", "c", "hidden");
        check(Folders.ordered(apps, java.util.Arrays.asList("c", "a", "b")).equals(java.util.Arrays.asList("c", "a", "b", "hidden")),
                "folder order: the new order, an app not shown keeps the end");
        check(Folders.ordered(apps, java.util.Arrays.asList("x", "b")).equals(java.util.Arrays.asList("b", "a", "c", "hidden")),
                "folder order: an app no longer in the folder isn't added");
        check("stremio:///detail/series/tt0944947".equals(OpenWith.stremio("nuvio://tmdb/series/1399", "tt0944947"))
                && "stremio:///detail/movie/tt0133093".equals(OpenWith.stremio("nuvio://tmdb/movie/603", "tt0133093")), "open with: Nuvio's link as Stremio's");
        check(OpenWith.stremio("nuvio://tmdb/movie/603", null) == null && OpenWith.stremio("nuvio://tmdb/movie/603", "") == null
                && OpenWith.stremio("nuvio://tmdb/movie/603", "tt1/../x") == null, "open with: no IMDb id, no link");
        int[] px = new int[100];
        java.util.Arrays.fill(px, 0xFF808080);
        check(Accent.of(px) == 0xFFFFFFFF, "accent: a grey picture keeps white");
        java.util.Arrays.fill(px, 0, 30, 0xFF102060);   // more blue than red: blue, not the purple between them
        java.util.Arrays.fill(px, 30, 45, 0xFF802018);
        int blue = Accent.of(px);
        check((blue & 255) == 255 && (blue >> 16 & 255) < 80, "accent: the hue that weighs most, not the average");
        java.util.Arrays.fill(px, 0xFF2C3A30);   // a dim, muted green photo
        int green = Accent.of(px);
        check((green >> 8 & 255) == 255 && (green >> 16 & 255) < 150, "accent: a muted photo's hue shows");
        java.util.Arrays.fill(px, 0xFFD01818);   // red sits on both ends of the hues
        px[0] = 0xFFD01828;
        int red = Accent.of(px);
        check((red >> 16 & 255) == 255 && (red & 255) < 80, "accent: red");
        for (int c : new int[] {blue, red, 0xFF0000FF, 0xFFFFFF00, 0xFFFFFFFF}) {   // 0x1C1C1E's luminance is 0.012
            check((Accent.luminance(Accent.strong(c)) + 0.05f) / 0.062f >= 4.5f
                    && (Accent.luminance(Accent.pale(c)) + 0.05f) / 0.062f >= 7, "accent: dark text reads on the button and on a row");
        }
        for (String id : Gradients.CHOICES) {
            int[] s = Gradients.of(id, "magma", 0xFFFFFFFF);
            check(id.equals(Gradients.OFF) ? s == null : s.length == 3, "accent colour: three colours, none for Off: " + id);
            if (s == null) continue;
            for (int i = 0; i <= 20; i++) {   // along the whole pill, not only at its colours
                int a = Accent.strong(s[i < 10 ? 0 : 1]), b = Accent.strong(s[i < 10 ? 1 : 2]);
                check((Accent.luminance(Accent.mix(a, b, i % 10 / 10f)) + 0.05f) / 0.062f >= 4.5f, "accent colour: dark text reads on the pill: " + id);
            }
            for (int c : s) check(Accent.luminance(Gradients.day(c, Gradients.colour(s))) < 0.21f, "accent colour: the ring stands out by day: " + id);
        }
        check(Gradients.of(Gradients.RANDOM, "magma", 0)[1] == 0xFFFF4D4D && Gradients.of(Gradients.RANDOM, "", 0) != null, "accent colour: random is what was dealt");
        check(Gradients.colour(Gradients.ofPoster(0xFFFFFFFF)) == 0, "accent colour: a poster without colour tints nothing");
        String dealt = "";
        java.util.Random random = new java.util.Random(7);
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean again = false;
        for (int i = 0; i < 500; i++) {
            String next = Gradients.deal(dealt, random);
            again |= next.equals(dealt);
            seen.add(dealt = next);
        }
        check(!again, "accent colour: random never repeats");
        check(seen.size() == 10, "accent colour: random deals all ten and nothing else");
        // Half-clear black glass over white, half of the gradient's red over that: 0x80 grey, then halfway to red.
        int glass = Gradients.under(0x80000000, 0xFFFF0000, 0.5f), clear = 255 - (glass >>> 24);
        int shown = clear + Math.round((glass >> 16 & 255) * (glass >>> 24) / 255f);
        check(Math.abs(shown - 191) <= 2 && Gradients.under(0, 0xFFFF0000, 0) == 0, "accent tint: one fill is the glass and the tint over it");
        java.util.Set<Integer> looks = new java.util.HashSet<>();
        boolean back = true;
        for (int blur = 0; blur <= Backdrop.SHARP; blur++) {
            for (boolean unit : new boolean[] {false, true}) {
                int look = Look.of(blur, unit);
                looks.add(look);
                back &= Look.blur(look) == blur && Look.unit(look) == unit;
            }
        }
        check(back && looks.size() == 2 * (Backdrop.SHARP + 1), "look: every blur with Highlight and with Grow is its own number");
        check(CastRules.age("1970-12-22", "2026-12-22") == 56 && CastRules.age("1970-12-23", "2026-12-22") == 55
                && CastRules.age("2000-02-29", "2026-02-28") == 25, "age: counts on the birthday, not before");
        check(CastRules.age("", "2026-12-22") == -1 && CastRules.age(null, "2026-12-22") == -1 && CastRules.age("1970", "2026-12-22") == -1
                && CastRules.age("2030-01-01", "2026-12-22") == -1, "age: none without a whole date, or born later");
        check(CastRules.fame(1000, 0, 0, true) > CastRules.fame(3000, 20, 0, true), "known for: a lead before a small part in a bigger film");
        check(CastRules.fame(2000, 0, 60, false) > CastRules.fame(9000, 0, 1, false), "known for: a show's regular before a guest in a bigger one");
        check(CastRules.asSelf("Self - Guest") && CastRules.asSelf("Himself") && !CastRules.asSelf("Selfridge")
                && !CastRules.asSelf("") && !CastRules.asSelf(null), "known for: as themselves isn't a part");
        if (failed > 0) System.exit(1);
    }
}
