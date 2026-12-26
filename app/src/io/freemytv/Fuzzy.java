package io.freemytv;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * [custom] Search with typos in it. TMDB finds half-typed words but nothing once a letter is wrong ("brekin bad"), so then
 * shorter pieces of what was typed are asked for (probes), and what they bring is kept by how near its name is (far).
 * No Android here: tests/FuzzyTest.java runs it.
 */
final class Fuzzy {
    private Fuzzy() {}

    /** The most a name may differ: about one letter in three. */
    static final float NEAR = 0.34f;
    private static final int MOST = 7;
    private static final Set<String> SMALL = new HashSet<>(Arrays.asList("the", "a", "an", "of", "and", "in", "to", "part"));

    /** Small letters without accents or punctuation: "Spider-Man: Homecoming" is "spiderman homecoming". */
    static String plain(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{Mn}|['’\\-]", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** How far a name is from what was typed: wrong letters per letter typed. The name may go on after it, or start before it. */
    static float far(String typed, String name) {
        String q = plain(typed), t = plain(name);
        String joined = q.replace(" ", "");
        if (joined.isEmpty() || t.isEmpty()) return 1;
        float best = wrong(joined, t.replace(" ", ""));   // "squidgame"
        for (int from = 0; from >= 0 && from < t.length(); ) {
            best = Math.min(best, wrong(q, t.substring(from)) + (from > 0 ? 0.5f : 0));
            int space = t.indexOf(' ', from);
            from = space < 0 ? -1 : space + 1;
        }
        return best / joined.length();
    }

    /**
     * What to suggest while typing: the names that begin with it, then those with a word that does, in the order they came,
     * each once and never what's typed already. `plains` is each name's plain(), made ahead: this runs at every letter.
     */
    static List<String> begun(String typed, List<String> names, List<String> plains, int most) {
        String q = plain(typed);
        List<String> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        Set<String> seen = new HashSet<>();
        seen.add(q);
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < names.size() && out.size() < most; i++) {
                String n = plains.get(i);
                if ((pass == 0 ? n.startsWith(q) : n.contains(" " + q)) && seen.add(n)) out.add(names.get(i));
            }
        }
        return out;
    }

    private static final int RIGHT = 5, CLOSE = 6, SOME = 7;

    /**
     * Settings' search: which of `names` fit, best first. `also` has the other words each one answers to (its choices, where
     * it is). A name with every word right, else one with a typo, else ("dark mode") those with any of the words.
     */
    static List<Integer> find(String typed, String[] names, String[] also) {
        String q = plain(typed);
        List<Integer> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        int[] rank = new int[names.length];
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < names.length; i++) best = Math.min(best, rank[i] = rank(q, plain(names[i]), plain(also[i])));
        if (best > RIGHT) {
            for (int i = 0; i < names.length; i++) if (far(typed, names[i]) <= NEAR) best = rank[i] = CLOSE;
        }
        int last = best <= RIGHT ? RIGHT : best == CLOSE ? CLOSE : Integer.MAX_VALUE - 1;
        for (int i = 0; i < names.length; i++) if (rank[i] <= last) out.add(i);
        out.sort((x, y) -> rank[x] - rank[y]);   // the ones alike stay in their order
        return out;
    }

    /** 0 to RIGHT: every word is there; from SOME on, only some, by which come first; else MAX_VALUE. */
    private static int rank(String q, String name, String also) {
        String n = " " + name, all = n + " " + also;
        if (n.startsWith(" " + q)) return name.length() == q.length() ? 0 : 1;
        if (n.contains(" " + q)) return 2;
        if (q.length() > 1 && n.replace(" ", "").contains(q.replace(" ", ""))) return 3;   // "wi fi", or inside a word
        String[] words = q.split(" ");
        int inName = 0, inAll = 0, first = words.length;
        for (int i = 0; i < words.length; i++) {
            if (n.contains(" " + words[i])) inName++;
            if (!all.contains(" " + words[i])) continue;
            inAll++;
            first = Math.min(first, i);
        }
        if (inName == words.length) return 4;
        if (inAll == words.length) return RIGHT;
        return inAll == 0 ? Integer.MAX_VALUE : SOME + (words.length - inAll) * 100 + first;
    }

    /** Letters to change, add, drop or swap for `a` to be the start of `b`. */
    private static int wrong(String a, String b) {
        int m = Math.min(b.length(), a.length() * 2);
        int[] before = null, last = new int[m + 1];
        for (int j = 0; j <= m; j++) last[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] now = new int[m + 1];
            now[0] = i;
            for (int j = 1; j <= m; j++) {
                char x = a.charAt(i - 1), y = b.charAt(j - 1);
                now[j] = Math.min(Math.min(last[j], now[j - 1]) + 1, last[j - 1] + (x == y ? 0 : 1));
                if (i > 1 && j > 1 && x == b.charAt(j - 2) && a.charAt(i - 2) == y) now[j] = Math.min(now[j], before[j - 2] + 1);
            }
            before = last;
            last = now;
        }
        int best = a.length();
        for (int v : last) best = Math.min(best, v);
        return best;
    }

    /** What to ask for instead, best first: without a stuck key's letters, its longest words, and their beginnings. */
    static List<String> probes(String typed) {
        String all = plain(typed), once = all.replaceAll("(.)\\1\\1+", "$1$1");
        List<String> out = new ArrayList<>(), words = new ArrayList<>();
        for (String w : once.split(" ")) if (!SMALL.contains(w)) words.add(w);
        boolean several = once.indexOf(' ') > 0;
        words.sort((x, y) -> y.length() - x.length());
        if (words.size() > 2) words = words.subList(0, 2);
        if (!once.equals(all)) out.add(once);
        if (several) {
            for (String w : words) add(out, w);
            StringBuilder starts = new StringBuilder();
            for (String w : once.split(" ")) starts.append(' ').append(w, 0, Math.min(w.length(), w.length() < 6 ? 2 : 3));
            add(out, starts.toString().trim());
        }
        // One word: every start counts. Two: the longer one's first, then the other's.
        float[] cuts = several ? new float[] {0.75f, 0.5f} : new float[] {0.8f, 0.66f, 0.55f, 0.4f};
        for (String w : words) for (float cut : cuts) add(out, w.substring(0, Math.min(w.length(), Math.max(3, Math.round(w.length() * cut)))));
        return out.size() > MOST ? out.subList(0, MOST) : out;
    }

    private static void add(List<String> out, String s) {
        if (s.length() > 1 && !out.contains(s)) out.add(s);
    }
}
