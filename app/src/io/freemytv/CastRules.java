package io.freemytv;

/** [custom] The cast page's sums (TitleActivity, Recs.loadPerson), without Android, so tests/HomeExtrasTest runs them. */
final class CastRules {
    private CastRules() {}

    /** Full years from `born` to `day` ("yyyy-MM-dd" both), or -1 when either isn't a date. */
    static int age(String born, String day) {
        if (born == null || day == null || !born.matches("\\d{4}-\\d{2}-\\d{2}") || !day.matches("\\d{4}-\\d{2}-\\d{2}")) return -1;
        int years = Integer.parseInt(day.substring(0, 4)) - Integer.parseInt(born.substring(0, 4));
        return Math.max(-1, day.substring(5).compareTo(born.substring(5)) < 0 ? years - 1 : years);
    }

    /**
     * How much a title is one the person is known for: how many people rated it, less for a small part (`order`: the
     * place in a film's cast, from 0) and for a guest in a show (`episodes`). Without this a one-episode guest is
     * "known for" the most watched show there is.
     */
    static double fame(int votes, int order, int episodes, boolean movie) {
        return movie ? votes / (1 + Math.max(0, order) * 0.25) : votes * Math.min(10, Math.max(0, episodes)) / 10.0;
    }

    /** A talk show, the news, or the person as themselves: not a part they played. */
    static boolean asSelf(String character) {
        return character != null && character.matches("(?i)(self|himself|herself|themselves|themself)\\b.*");
    }
}
