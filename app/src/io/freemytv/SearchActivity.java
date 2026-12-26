package io.freemytv;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * [custom] Search, beside Shows on the home screen (or a top button): our keyboard at the left, what TMDB finds at the right,
 * as you type, on cards like the suggestions', and over them the names it may become ("tita": Titanic, Titans). Empty, it shows the suggestions and what was searched for before. OK on a
 * card opens it in the apps of Open picks with (Nuvio, Stremio…): its one app at once, or its page with the list open.
 * One request to TMDB per pause in the typing. In :home, whose crashes the watchdog counts: nothing may escape the loaders.
 */
public class SearchActivity extends Activity {
    private static Recs nextRecs;
    private static Bitmap nextOver;
    private static SearchView showing;

    /** Opens it out of its button, over a blur of the home screen. */
    static void open(Activity a, Recs recs, View from, RectF button) {
        nextRecs = recs;
        nextOver = null;
        ScreenBlur.capture(a, new Handler(Looper.getMainLooper()), blurred -> {   // may come before the page or after it
            if (showing != null) showing.over(blurred);
            else nextOver = blurred;
        });
        a.startActivity(new Intent(a, SearchActivity.class), ActivityOptions.makeScaleUpAnimation(from, Math.round(button.left),
                Math.round(button.top), Math.max(1, Math.round(button.width())), Math.max(1, Math.round(button.height()))).toBundle());
    }

    private SearchView view;

    /** The checks' steps ("search right", "search ok", "search type dune"), as TitleActivity's: adb's shell only, and no key goes to the TV. */
    private final BroadcastReceiver perf = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            String step = String.valueOf(intent.getStringExtra("do"));
            if (!step.startsWith("search ") || !view.step(step.substring(7))) return;
            if (isOrderedBroadcast()) setResultData(view.said());
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (nextRecs == null) {   // the process was started again
            finish();
            return;
        }
        Ui.init(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        view = showing = new SearchView(this, nextRecs);
        nextRecs = null;
        if (nextOver != null) view.over(nextOver);
        nextOver = null;
        setContentView(view);
        registerReceiver(perf, new IntentFilter(HomeView.PERF), android.Manifest.permission.DUMP, null);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        return view != null && view.onKey(e) || super.dispatchKeyEvent(e);
    }

    @Override protected void onStop() {
        super.onStop();
        if (view != null) view.stopPhone();   // the phone's page is open only while its code shows
    }

    /** An app is in front: its cards don't stay in memory behind it. */
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (view != null && level >= TRIM_MEMORY_UI_HIDDEN) view.dropPictures();
    }

    @Override protected void onDestroy() {
        if (view != null) {
            if (showing == view) showing = null;
            view.release();
            unregisterReceiver(perf);
        }
        super.onDestroy();
    }

    static final class SearchView extends TypeView {
        private static final int RESULTS = SIDE_ZONE, RECENT = SIDE_ZONE + 1, NAMES = SIDE_ZONE + 2, ACROSS = 3, MOST = 12, MORE = 9, KEPT = 6;
        private static final int ID_RECENT = 200, ID_NAMES = 300;
        private static final float CARD_W = 257, CARD_H = 355, STEP_X = 290, STEP_Y = 424, CARDS_Y = 232, HEAD_H = 72, CHIPS_Y = 866, NAMES_Y = 162, CHIP_H = 54;
        private static final long PAUSE_MS = 350;

        private final Recs recs;
        private final ExecutorService asking = Workers.single("search"), pictures = Workers.single("search-pictures");
        private final List<Recs.Pick> cards = new ArrayList<>();
        private final List<String> names = new ArrayList<>(), recent = new ArrayList<>();
        /** Titles to suggest from, and their Fuzzy.plain: the best known ones (the first `known`), then what the last search found. */
        private final List<String> pool = new ArrayList<>(), plains = new ArrayList<>();
        private int known;
        private final Chips before = new Chips(), begun = new Chips();   // the recent searches; the suggested names
        private final Map<String, Bitmap> faces = new HashMap<>();
        private final Set<String> asked = new HashSet<>();
        private String heading, shownFor = "", moreHeading = "";
        private int split;   // from this card on, titles like the best match, under a heading of their own
        private int index;
        private volatile int request;   // goes up with every text: an answer to an older one is dropped
        private boolean waiting, toResults;
        private final Runnable ask = this::ask;
        private final Glide ring = new Glide();
        private final Spring scroll = new Spring(0.3f, 1, 0);
        private boolean ringPlaced;
        private final TextPaint nameP, chipP;
        private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF card = new RectF();

        SearchView(Activity a, Recs recs) {
            super(a, Ui.tr("Search"), null, Ui.tr("Movies and shows"), Ui.tr("Search"), "");
            this.recs = recs;
            nameP = new TextPaint(Ui.text(Ui.medium, 24 * k, WHITE));
            chipP = new TextPaint(Ui.text(Ui.medium, 26 * k, WHITE));
            for (String s : saved().getString("recent", "").split("\n")) if (!s.isEmpty()) recent.add(s);
            layRecent();
            suggest();
            recs.learnKnown();
            asking.execute(() -> {
                try {
                    final List<String> all = recs.knownTitles(), plain = new ArrayList<>();
                    for (String s : all) plain.add(Fuzzy.plain(s));
                    main.post(() -> {
                        pool.addAll(0, all);
                        plains.addAll(0, plain);
                        known = all.size();
                        layNames(null);
                    });
                } catch (RuntimeException | OutOfMemoryError e) {   // only what the searches find, then
                    AppLog.w("search, names: " + e.getClass().getSimpleName());
                }
            });
        }

        private SharedPreferences saved() {   // its own file: what was searched for doesn't travel with the settings
            return getContext().getSharedPreferences("searches", Context.MODE_PRIVATE);
        }

        // MARK: - What it finds

        private void suggest() {
            List<Recs.Pick> all = new ArrayList<>(recs.now());
            Set<String> seen = new HashSet<>();
            for (String kind : new String[] {"movie", "tv"}) all.addAll(recs.now(kind));
            all.removeIf(p -> p.photo != null || p.poster == null || p.poster.isEmpty() || !seen.add(Recs.key(p)));
            show(all.size() > MOST + MORE ? all.subList(0, MOST + MORE) : all, Ui.tr("Suggestions for you"));
        }

        @Override void changed() {
            main.removeCallbacks(ask);
            request++;
            toResults = false;
            String q = plan.text.trim();
            if (q.isEmpty()) {
                waiting = false;
                shownFor = "";
                suggest();
            } else if (!q.equals(shownFor)) {
                waiting = true;
                main.postDelayed(ask, PAUSE_MS);
            } else {
                waiting = false;
            }
            layNames(null);
        }

        /** The names what's typed may become, now; `near`: what to show when none begins with it (a typo's titles). */
        private void layNames(List<Recs.Pick> near) {
            String was = zone == NAMES ? begun.all.get(begun.at) : null;
            List<String> names = Fuzzy.begun(plan.text, pool, plains, KEPT);
            if (names.isEmpty() && near != null) for (Recs.Pick p : near) if (names.size() < KEPT && !names.contains(p.title)) names.add(p.title);
            begun.lay(names, SIDE_X * k, NAMES_Y * k, RIGHT * k, 1);
            if (zone == NAMES) {   // the focus stays on its name
                int to = begun.all.indexOf(was);
                begun.at = to < begun.size() ? Math.max(0, to) : 0;   // it may be past the ones that fit
                if (begun.size() == 0) toKeys();
            }
            spoken.readAgain();
            invalidate();
        }

        /** The names the last search found join the best known ones, in the place of the one before's. */
        private void learn(Recs.Found got) {
            pool.subList(known, pool.size()).clear();
            plains.subList(known, plains.size()).clear();
            for (Recs.Pick p : got.titles) {
                pool.add(p.title);
                plains.add(Fuzzy.plain(p.title));
            }
            layNames(got.near && got.person == null ? got.titles : null);
        }

        private void ask() {
            final String q = plan.text.trim();
            final int mine = ++request;
            asking.execute(() -> {
                if (mine != request) return;   // typed on meanwhile
                Recs.Found found = null;
                try {
                    if (Recs.hasKey(getContext())) found = recs.search(q, MOST, () -> mine != request);
                } catch (Exception | OutOfMemoryError e) {
                    AppLog.w("search: " + e.getClass().getSimpleName());
                }
                final Recs.Found got = found;
                main.post(() -> {
                    if (released || mine != request) return;
                    waiting = false;
                    if (got == null) {
                        heading = fit(Recs.hasKey(getContext()) ? Ui.tr("Couldn't search. Try again.") : Ui.tr("No TMDB key: add yours in Home Settings > TMDB key."));
                        shownFor = "";
                        invalidate();
                        return;
                    }
                    shownFor = q;
                    show(got.titles, got.titles.isEmpty() ? Ui.trf("Nothing found for {word}.", "word", q)
                            : got.person != null ? Ui.trf("With {name}", "name", got.person)
                            : got.near ? Ui.trf("Close to {word}", "word", q) : Ui.trf("Results for {word}", "word", q));
                    learn(got);
                    if (toResults && !got.titles.isEmpty()) enterResults(0);
                    toResults = false;
                });
                if (got == null || got.person != null || got.titles.isEmpty() || mine != request) return;
                try {
                    final Recs.Pick best = got.titles.get(0);
                    final List<Recs.Pick> more = recs.related(best, got.titles, MORE);
                    main.post(() -> {
                        if (!released && mine == request && !more.isEmpty()) showMore(more);
                    });
                } catch (Exception | OutOfMemoryError e) {   // the results stay as they are
                    AppLog.w("search, related: " + e.getClass().getSimpleName());
                }
            });
        }

        private void show(List<Recs.Pick> found, String title) {
            if (zone == RESULTS) toKeys();
            cards.clear();
            names.clear();
            Set<String> kept = new HashSet<>();
            for (Recs.Pick p : found) {
                put(p);
                kept.add(p.poster);
            }
            split = cards.size();
            faces.keySet().retainAll(kept);
            asked.retainAll(faces.keySet());
            heading = fit(title);
            index = 0;
            scroll.snap(0);
            spoken.readAgain();
            invalidate();
        }

        private void put(Recs.Pick p) {
            cards.add(p);
            names.add(TextUtils.ellipsize(p.title, nameP, CARD_W * k, TextUtils.TruncateAt.END).toString());
        }

        private String fit(String title) {
            return TextUtils.ellipsize(title, headP, (RIGHT - SIDE_X) * k, TextUtils.TruncateAt.END).toString();
        }

        /** Under the results, which stay where they are. */
        private void showMore(List<Recs.Pick> more) {
            for (Recs.Pick p : more) put(p);
            moreHeading = Ui.tr("More like this");
            spoken.readAgain();
            invalidate();
        }

        /** The last key: to the results, now or when they come. */
        @Override void done(String text) {
            String q = text.trim();
            if (q.isEmpty()) return;
            keep(q);
            if (q.equals(shownFor)) {
                if (!cards.isEmpty()) enterResults(0);
                return;
            }
            main.removeCallbacks(ask);
            waiting = toResults = true;
            ask();
        }

        /** Among the recent searches, first. */
        private void keep(String q) {
            recent.removeIf(q::equalsIgnoreCase);
            recent.add(0, q);
            while (recent.size() > KEPT) recent.remove(KEPT);
            saved().edit().putString("recent", String.join("\n", recent)).apply();
            layRecent();
        }

        @Override void leave() {
            activity.finish();
        }

        // MARK: - Pictures

        /** The poster with its badges in one bitmap, made once off this thread: drawing a card is drawing one picture. */
        private Bitmap face(Recs.Pick p) {
            Bitmap have = faces.get(p.poster);
            if (have == null && asked.add(p.poster)) {
                pictures.execute(() -> {
                    try {
                        final Bitmap b = compose(p);
                        main.post(() -> {
                            if (released || !asked.contains(p.poster)) return;
                            faces.put(p.poster, b);
                            invalidate();
                        });
                    } catch (Exception | OutOfMemoryError e) {   // stays asked: not again for this list
                        AppLog.w("search picture: " + e.getClass().getSimpleName());
                    }
                });
            }
            return have;
        }

        private Bitmap compose(Recs.Pick p) throws java.io.IOException {
            Bitmap poster = ServiceIcons.picture(getContext(), p.poster, "w342", "title-w342");
            int w = Math.round(CARD_W * k), h = Math.round(CARD_H * k);
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            BitmapShader shader = new BitmapShader(poster, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = Math.max(w / (float) poster.getWidth(), h / (float) poster.getHeight());
            Matrix m = new Matrix();
            m.setScale(s, s);
            m.postTranslate((w - poster.getWidth() * s) / 2, (h - poster.getHeight() * s) / 3);
            shader.setLocalMatrix(m);
            paint.setShader(shader);
            c.drawRoundRect(0, 0, w, h, 22 * k, 22 * k, paint);
            Paint text = Ui.text(Ui.semibold, 21 * k, WHITE), glass = new Paint(Paint.ANTI_ALIAS_FLAG);
            badge(c, text, glass, p.kind.equals("movie") ? Ui.tr("Movie") : Ui.tr("Series"), false, false, w);
            badge(c, text, glass, p.rating, true, false, w);
            float used = badge(c, text, glass, p.year, false, true, w);
            if (p.genre != null && !p.genre.isEmpty()) {   // "Action & Adventure": its first word, and only what fits beside the year
                String g = TextUtils.ellipsize(p.genre.split(" & |/")[0], new TextPaint(text), w - used - 54 * k, TextUtils.TruncateAt.END).toString();
                if (g.length() > 3) badge(c, text, glass, g, true, true, w);
            }
            return Backdrop.gpu(out);
        }

        /** As the suggestions': a small dark pill in a corner. How much of the width it took. */
        private float badge(Canvas c, Paint text, Paint glass, String s, boolean right, boolean bottom, int w) {
            if (s == null || s.isEmpty()) return 0;
            float wide = text.measureText(s) + 20 * k, tall = 32 * k, inset = 10 * k;
            RectF r = new RectF(right ? w - inset - wide : inset, bottom ? CARD_H * k - inset - tall : inset, 0, 0);
            r.right = r.left + wide;
            r.bottom = r.top + tall;
            glass.setStyle(Paint.Style.FILL);
            glass.setColor(0x99101012);
            c.drawRoundRect(r, tall / 2, tall / 2, glass);
            glass.setStyle(Paint.Style.STROKE);
            glass.setStrokeWidth(2 * k);
            glass.setColor(0x33FFFFFF);
            c.drawRoundRect(r, tall / 2, tall / 2, glass);
            c.drawText(s, r.left + 10 * k, r.centerY() + Ui.halfCap(text), text);
            return wide + inset;
        }

        void dropPictures() {
            faces.clear();
            asked.clear();
        }

        @Override void release() {
            if (menu != null) menu.dismiss();
            super.release();
            asking.shutdownNow();
            pictures.shutdownNow();
        }

        // MARK: - Drawing

        @Override boolean drawSide(Canvas c, float dt) {
            boolean named = begun.draw(c, zone == NAMES);   // in the heading's place, so the cards never move
            if (begun.size() == 0) c.drawText(waiting ? Ui.tr("Searching…") : heading, SIDE_X * k, 212 * k, headP);
            scroll.target = scrolled();
            boolean moving = scroll.step(dt);
            cardBox(index, card);
            if (!ringPlaced) ring.place(card);
            else moving |= ring.step(card);
            ringPlaced = zone == RESULTS;
            float up = scroll.value * k;
            c.save();
            c.clipRect(0, (CARDS_Y - 13) * k, getWidth(), getHeight());
            c.translate(0, -up);
            if (split < cards.size()) c.drawText(moreHeading, SIDE_X * k, (rowY(rowOf(split)) - 20) * k, headP);
            for (int i = 0; i < cards.size(); i++) {
                cardBox(i, card);
                if (card.bottom + 60 * k < up + CARDS_Y * k || card.top > up + getHeight()) continue;
                Bitmap b = face(cards.get(i));
                if (b != null) {
                    c.drawBitmap(b, Math.round(card.left), card.top, picture);
                } else {
                    fill.setColor(0x24FFFFFF);
                    c.drawRoundRect(card, 22 * k, 22 * k, fill);
                }
                nameP.setColor(zone == RESULTS && i == index ? WHITE : 0xB3FFFFFF);
                c.drawText(names.get(i), card.left, card.bottom + 38 * k, nameP);
            }
            if (zone == RESULTS && !cards.isEmpty()) {
                look.glow(c, ring.at, 22 * k, 1000 * request + index + 1);
                at.set(ring.at);
                at.inset(-7 * k, -7 * k);
                line.setStrokeWidth(5 * k);
                look.ring(c, at, 29 * k, line, WHITE, 1, true);
            }
            c.restore();
            if (before.size() > 0) c.drawText(Ui.tr("Recent"), LEFT * k, (CHIPS_Y - 18) * k, noteP);
            return moving | named | before.draw(c, zone == RECENT);
        }

        /** Texts on pills, side by side: the recent searches under the keyboard, the suggested names over the cards. */
        private final class Chips {
            List<String> all = new ArrayList<>();
            int at;
            private final List<String> shown = new ArrayList<>();
            final List<RectF> box = new ArrayList<>();
            private final Glide pill = new Glide();

            /** As many of them, from the first, as fit in that many lines. */
            void lay(List<String> texts, float left, float top, float right, int lines) {
                all = texts;
                shown.clear();
                box.clear();
                float x = left, y = top;
                for (String s : texts) {
                    String t = TextUtils.ellipsize(s, chipP, 360 * k, TextUtils.TruncateAt.END).toString();
                    float w = chipP.measureText(t) + 52 * k;
                    if (x + w > right) {
                        if (--lines == 0) break;
                        x = left;
                        y += (CHIP_H + 16) * k;
                    }
                    shown.add(t);
                    box.add(new RectF(x, y, x + w, y + CHIP_H * k));
                    x += w + 16 * k;
                }
                at = Math.min(at, Math.max(0, size() - 1));
            }

            int size() {
                return box.size();
            }

            boolean draw(Canvas c, boolean focused) {
                float r = CHIP_H / 2 * k;
                fill.setColor(0x24FFFFFF);
                for (int i = 0; i < box.size(); i++) c.drawRoundRect(box.get(i), r, r, fill);
                boolean moving = false;
                if (focused) {
                    moving = pill.step(box.get(at));
                    look.pill(c, pill.at, r, fill, WHITE, 1);
                }
                for (int i = 0; i < box.size(); i++) {
                    RectF b = box.get(i);
                    chipP.setColor(focused && pill.covers(b) > 0.5f ? INK : WHITE);
                    c.drawText(shown.get(i), b.left + 26 * k, b.centerY() + Ui.halfCap(chipP), chipP);
                }
                return moving;
            }
        }

        /** The chips of a zone, or null. */
        private Chips chips(int zone) {
            return zone == RECENT ? before : zone == NAMES ? begun : null;
        }

        private void enterChips(int to, int at) {
            Chips row = chips(to);
            row.at = at;
            if (zone != to) row.pill.place(row.box.get(at));
            zone = to;
            moved();
        }

        /** Two lines of them at most, under the keyboard. */
        private void layRecent() {
            before.lay(recent, LEFT * k, CHIPS_Y * k, (SIDE_X - 56) * k, 2);
            if (zone == RECENT && before.size() == 0) toKeys();
        }

        private int rows() {
            return cards.isEmpty() ? 0 : rowOf(cards.size() - 1) + 1;
        }

        /** The related titles begin a row of their own. */
        private int rowOf(int i) {
            return i < split ? i / ACROSS : (split + ACROSS - 1) / ACROSS + (i - split) / ACROSS;
        }

        private int columnOf(int i) {
            return (i < split ? i : i - split) % ACROSS;
        }

        /** The card at that row, in that column or its last one. */
        private int cardAt(int row, int column) {
            int before = (split + ACROSS - 1) / ACROSS;
            return row < before ? Math.min(row * ACROSS + column, split - 1) : Math.min(split + (row - before) * ACROSS + column, cards.size() - 1);
        }

        private float rowY(int row) {
            return CARDS_Y + row * STEP_Y + (split < cards.size() && row >= rowOf(split) ? HEAD_H : 0);
        }

        /** How far down the cards are: the focused row and the next one show, and all of the focused one with its name. */
        private float scrolled() {
            if (cards.isEmpty()) return 0;
            int row = rowOf(index), top = Math.max(0, Math.min(row, rows() - 2));
            float up = rowY(top) - CARDS_Y - (split < cards.size() && top == rowOf(split) ? HEAD_H : 0);
            return Math.max(up, rowY(row) + CARD_H + 56 - 1080);
        }

        private void cardBox(int i, RectF out) {
            float x = SIDE_X + columnOf(i) * STEP_X, y = rowY(rowOf(i));
            out.set(x * k, y * k, (x + CARD_W) * k, (y + CARD_H) * k);
        }

        // MARK: - The remote

        private void enterResults(int i) {
            zone = RESULTS;
            index = i;
            ringPlaced = false;
            moved();
        }

        @Override boolean sideEnter(int dx, int dy) {
            if (dy > 0 && before.size() > 0) {
                enterChips(RECENT, before.at);
            } else if (dx > 0 && begun.size() > 0) {   // as in Stremio: the names first, the cards under them
                enterChips(NAMES, 0);
            } else if (dx > 0 && !cards.isEmpty()) {   // the first card of the row beside the keys
                enterResults(cardAt(Math.min(rowOf(index) + (plan.y >= 5 ? 1 : 0), rows() - 1), 0));
            } else {
                return false;
            }
            return true;
        }

        @Override void sidePress(int dx, int dy) {
            Chips row = chips(zone);
            if (row != null) {
                if (dx == 0 && dy == 0) {
                    click.open();
                    String q = row.all.get(row.at);
                    before.at = 0;
                    plan.set(q);
                    changed();
                    done(q);
                } else if (dx != 0 && row.at + dx >= 0 && row.at + dx < row.size()) {
                    enterChips(zone, row.at + dx);
                } else if (zone == NAMES) {
                    if (dx < 0) toKeys();
                    else if (dy < 0) toButtons();
                    else if (dy > 0 && !cards.isEmpty()) enterResults(cardAt(0, Math.min(ACROSS - 1, (int) ((row.box.get(row.at).centerX() / k - SIDE_X) / STEP_X))));
                } else if (dy < 0) {
                    toKeys();
                } else if (dx > 0) {
                    sideEnter(1, 0);
                }
                return;
            }
            if (dx == 0 && dy == 0) {
                openCard();
                return;
            }
            int line = rowOf(index) + dy, column = columnOf(index) + dx;
            if (column < 0) toKeys();
            else if (line < 0 && begun.size() > 0) enterChips(NAMES, begun.at);
            else if (line < 0) toButtons();
            else if (line < rows() && column < ACROSS) {
                int to = cardAt(line, column);
                if (to == index) return;
                index = to;
                moved();
            }
        }

        /** As a suggestion on the home screen: OK opens its page (with Title page off, the app), holding OK asks where to play it. */
        private void openCard() {
            Recs.Pick p = take();
            if (p == null) return;
            click.open();
            if (Prefs.titlePage()) TitleActivity.open(activity, recs, p, this, card);
            else playIn(p, OpenWith.chosen(getContext()));
        }

        @Override boolean sideHolds() {
            return zone == RESULTS;
        }

        @Override void sideHold() {
            Recs.Pick p = take();
            if (p == null) return;
            click.open();
            if (OpenWith.first(getContext()) == null && p.pkg != null) launch(p.pkg, Recs.serviceName(p), p.link);   // no app chosen: its own service
            else playIn(p, OpenWith.choice(getContext()));
        }

        /** The focused card, with its place in `card`; what was typed is among the recent searches from now on. */
        private Recs.Pick take() {
            if (index >= cards.size()) return null;
            if (!plan.text.trim().isEmpty()) keep(plan.text.trim());
            cardBox(index, card);
            card.offset(0, -scrolled() * k);
            return cards.get(index);
        }

        private Dialog menu;

        private void playIn(Recs.Pick p, List<String[]> apps) {
            String link = Recs.nuvioLink(p.kind, p.id);
            if (apps.isEmpty()) TitleActivity.open(activity, recs, p, this, card);
            else if (apps.size() == 1) launch(apps.get(0)[0], apps.get(0)[1], link);
            else menu = PlayMenu.show(activity, p.title, apps, i -> launch(apps.get(i)[0], apps.get(i)[1], link));
        }

        private void launch(String pkg, String name, String link) {
            cardBox(index, card);
            card.offset(0, -scrolled() * k);
            if (HomeApps.open(activity, HomeApps.app(pkg, name, link), this, Math.round(card.left), Math.round(card.top),
                    Math.round(card.width()), Math.round(card.height()))) return;
            Toast.makeText(activity, Ui.trf("Couldn't open {app}.", "app", name), Toast.LENGTH_LONG).show();
        }

        @Override void sideItems(List<Integer> out) {
            for (int i = 0; i < before.size(); i++) out.add(ID_RECENT + i);
            for (int i = 0; i < begun.size(); i++) out.add(ID_NAMES + i);
            for (int i = 0; i < cards.size(); i++) out.add(ID_SIDE + i);
        }

        @Override int sideFocused() {
            return zone == RECENT ? ID_RECENT + before.at : zone == NAMES ? ID_NAMES + begun.at : ID_SIDE + index;
        }

        @Override void sideFocus(int id) {
            if (id >= ID_RECENT) {
                int to = id >= ID_NAMES ? NAMES : RECENT, i = id - (to == NAMES ? ID_NAMES : ID_RECENT);
                if (i < chips(to).size()) enterChips(to, i);
            } else if (id - ID_SIDE < cards.size()) {
                if (zone != RESULTS) ringPlaced = false;
                zone = RESULTS;
                index = id - ID_SIDE;
                moved();
            }
        }

        @Override boolean sideBox(int id, RectF out) {
            if (id >= ID_RECENT) {
                Chips row = id >= ID_NAMES ? begun : before;
                int i = id - (id >= ID_NAMES ? ID_NAMES : ID_RECENT);
                if (i >= row.size()) return false;
                out.set(row.box.get(i));
                return true;
            }
            if (id - ID_SIDE >= cards.size()) return false;
            cardBox(id - ID_SIDE, out);
            out.offset(0, -scrolled() * k);
            return out.bottom > CARDS_Y * k && out.top < getHeight();
        }

        @Override String sideText(int id) {
            if (id >= ID_NAMES) return id - ID_NAMES < begun.size() ? begun.all.get(id - ID_NAMES) : "";
            if (id >= ID_RECENT) return id - ID_RECENT < recent.size() ? Ui.tr("Recent") + ": " + recent.get(id - ID_RECENT) : "";
            if (id - ID_SIDE >= cards.size()) return "";
            Recs.Pick p = cards.get(id - ID_SIDE);
            return TitleActivity.join(p.title, p.kind.equals("movie") ? Ui.tr("Movie") : Ui.tr("Series"), p.year, p.rating, p.genre);
        }

        @Override String said() {
            return zone >= SIDE_ZONE ? sideText(sideFocused()) : super.said() + " " + heading;
        }
    }
}
