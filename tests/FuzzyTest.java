package io.freemytv;

/** Search's typos (Fuzzy), without a TV. */
public final class FuzzyTest {
    private static void near(String typed, String name) {
        if (Fuzzy.far(typed, name) > Fuzzy.NEAR) throw new AssertionError(typed + " / " + name + ": " + Fuzzy.far(typed, name));
    }

    private static void apart(String typed, String name) {
        if (Fuzzy.far(typed, name) <= Fuzzy.NEAR) throw new AssertionError(typed + " / " + name + ": " + Fuzzy.far(typed, name));
    }

    private static void asks(String typed, String probe) {
        if (!Fuzzy.probes(typed).contains(probe)) throw new AssertionError(typed + ": " + Fuzzy.probes(typed));
    }

    /** Names, then the other words each one answers to. */
    private static final String[][] ROWS = {{"Theme", "Automatic Light Dark Schedule Look & feel"}, {"Background blur", "Low Medium High Off Look & feel"},
        {"Status icons", "Look & feel"}, {"Sounds", "Off Glass Look & feel"}, {"Sound volume", "Low Medium High Look & feel"},
        {"Guest Wi-Fi", "Home screen"}, {"App lock", "PIN Home screen"}, {"Bluetooth audio", "Home screen"}, {"Shelf", "Settings"},
        {"Performance mode", "Automatic Full Light Picks & watching Picks"}, {"Genre rows", "Picks & watching Picks"},
        {"Check every 4 hours", "Updates About"}, {"Updates", "About"}, {"Sleep Timer", "Settings"}};

    /** The settings found, best first, start with these. */
    private static void finds(String typed, String... first) {
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i : Fuzzy.find(typed, column(0), column(1))) names.add(ROWS[i][0]);
        if (names.size() < first.length || !names.subList(0, first.length).equals(java.util.Arrays.asList(first))) {
            throw new AssertionError(typed + ": " + names);
        }
        if (first.length == 0 && !names.isEmpty()) throw new AssertionError(typed + ": " + names);
    }

    private static String[] column(int at) {
        String[] out = new String[ROWS.length];
        for (int i = 0; i < out.length; i++) out[i] = ROWS[i][at];
        return out;
    }

    public static void main(String[] args) {
        finds("wifi", "Guest Wi-Fi");
        finds("wi fi", "Guest Wi-Fi");
        finds("dark mode", "Theme");
        finds("dark", "Theme");
        finds("shelf", "Shelf");
        finds("volme", "Sound volume");
        finds("sound", "Sounds", "Sound volume");
        finds("updates", "Updates", "Check every 4 hours");
        finds("genre", "Genre rows");
        finds("sleep", "Sleep Timer");
        finds("slepe timer", "Sleep Timer");
        finds("pin", "App lock");
        finds("blur", "Background blur");
        if (Fuzzy.find("blur", column(0), column(1)).size() != 1) throw new AssertionError("a right word brings no near ones");
        finds("xqzzv");
        finds("  ");
        finds("!!");
        begins("tita", "Titans|Titanic|Clash of the Titans");
        begins("TITANI", "Titanic");
        begins("titanic", "");   // typed already
        begins("poke", "Pokémon");
        begins("spiderm", "Spider-Man");
        begins(" ", "");
        begins("!!", "");
        near("brekin bad", "Breaking Bad");
        near("squidgame", "Squid Game");
        near("spider man", "Spider-Man: Homecoming");
        near("inceptoin", "Inception");
        near("rings of powr", "The Lord of the Rings: The Rings of Power");
        near("amelie", "Amélie");
        near("pokemn", "Pokémon");
        near("wensday", "Wednesday");
        near("severence", "Severance");
        near("sharuk khan", "Shah Rukh Khan");
        apart("inceptoin", "Insidious");
        apart("brekin bad", "Bad Boys");
        apart("xqzzv", "Up");
        apart("dune", "!!!");
        if (Fuzzy.far("dune", "Dune: Part Two") != 0) throw new AssertionError("the name may go on");
        if (Fuzzy.far("avengrs", "The Avengers") <= Fuzzy.far("avengrs", "Avengers")) throw new AssertionError("its start is nearer");
        asks("brekin bad", "bad");
        asks("opppenheimer", "oppenheimer");
        asks("the witchr", "witchr");
        asks("inceptoin", "incept");
        asks("severence", "sever");
        for (String s : new String[] {"", " ", "a", "the", "ab", "!!", "राज", "吉卜力"}) {
            Fuzzy.probes(s);
            Fuzzy.far(s, s);
        }
        if (Fuzzy.probes("one two three four five six seven").size() > 7) throw new AssertionError("7 requests at most");
        System.out.println("Fuzzy: ok");
    }

    private static final java.util.List<String> TITLES = java.util.Arrays.asList("Clash of the Titans", "Titans", "Titanic", "Pokémon", "Spider-Man", "titans");

    private static void begins(String typed, String wanted) {
        java.util.List<String> plains = new java.util.ArrayList<>();
        for (String t : TITLES) plains.add(Fuzzy.plain(t));
        String got = String.join("|", Fuzzy.begun(typed, TITLES, plains, 6));
        if (!got.equals(wanted)) throw new AssertionError(typed + ": " + got + ", not " + wanted);
    }
}
