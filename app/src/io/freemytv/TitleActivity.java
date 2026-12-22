package io.freemytv;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * [custom] A title's own page (OK on a suggestion or a genre row's card; Home Settings > Picks > Title page): its photo,
 * story, Play (the apps of Open picks with), trailer, reviews, Love it and Not for me, the cast and more like it, whose
 * titles open their own page here. OK on a face opens the person's page: photo, story and the titles they're known for.
 * One request to TMDB per page (Recs.loadPage, loadPerson). Always dark, as the photo is. It runs
 * in :home, whose crashes the watchdog counts: nothing may escape the loaders.
 */
public class TitleActivity extends Activity {
    /** What the page shows: a title (`pick` has the first of it, Recs.loadPage the rest) or a person (Recs.loadPerson). */
    static final class Page {
        final Recs.Pick pick;      // null on a person's page
        final String[] person;     // as in `cast`; null on a title's page
        String title, logo, rating, meta, story, backdrop, trailer;
        final List<String[]> cast = new ArrayList<>();      // name, role, photo ("/x.jpg" or null), TMDB id
        final List<String[]> reviews = new ArrayList<>();   // who, "★ 9" or null, text
        final List<Recs.Pick> more = new ArrayList<>();
        final List<Recs.Pick> known = new ArrayList<>();    // a person's titles; `more` shows them all, or the kind in `only`
        String only;
        boolean asked, done;   // done: loaded, or it failed
        int zone, button, item, face;

        Page(Recs.Pick p) {
            pick = p;
            person = null;
            title = p.title;
            logo = p.titleLogo;
            rating = p.rating;
            story = p.overview;
            backdrop = p.backdrop;
            meta = join(p.year, p.length, p.genre);
        }

        /** The person's page, over the dark blur of the title it was opened from. */
        Page(String[] cast, String photo) {
            pick = null;
            person = cast;
            title = cast[0];
            backdrop = photo;
            meta = "";
            button = TitleView.READ;
        }
    }

    static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String s : parts) if (s != null && !s.isEmpty()) b.append(b.length() > 0 ? "  ·  " : "").append(s);
        return b.toString();
    }

    private static Recs nextRecs;
    private static Recs.Pick nextPick;

    /** Opens the title's page out of its card. */
    static void open(Activity a, Recs recs, Recs.Pick p, View from, RectF card) {
        nextRecs = recs;
        nextPick = p;
        a.startActivity(new Intent(a, TitleActivity.class), ActivityOptions.makeScaleUpAnimation(from, Math.round(card.left),
                Math.round(card.top), Math.max(1, Math.round(card.width())), Math.max(1, Math.round(card.height()))).toBundle());
    }

    /** The checks' steps ("title down", "title ok"…), as HomeView's: adb's shell only, and no key goes to the TV. */
    private final BroadcastReceiver perf = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            String step = String.valueOf(intent.getStringExtra("do"));
            switch (step) {
                case "title up": view.press(KeyEvent.KEYCODE_DPAD_UP); break;
                case "title down": view.press(KeyEvent.KEYCODE_DPAD_DOWN); break;
                case "title left": view.press(KeyEvent.KEYCODE_DPAD_LEFT); break;
                case "title right": view.press(KeyEvent.KEYCODE_DPAD_RIGHT); break;
                case "title ok": view.press(KeyEvent.KEYCODE_DPAD_CENTER); break;
                case "title back": view.back(); break;
                default: return;
            }
            if (isOrderedBroadcast()) setResultData(view.spokenText(view.focusedId()));
        }
    };

    private TitleView view;
    /** YouTube is over it for the trailer: the page waits, so Back from it comes here. */
    private boolean wait;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (nextPick == null || nextRecs == null) {   // the process was started again: there's no title any more
            finish();
            return;
        }
        Ui.init(this);
        view = new TitleView(this, nextRecs, nextPick);
        nextPick = null;
        nextRecs = null;
        setContentView(view);
        registerReceiver(perf, new IntentFilter(HomeView.PERF), android.Manifest.permission.DUMP, null);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        return view != null && view.onKey(e) || super.dispatchKeyEvent(e);
    }

    @Override protected void onResume() {
        super.onResume();
        wait = false;
    }

    /** Leaving (Home, an app): closed, so its pictures don't stay in memory behind. */
    @Override protected void onStop() {
        super.onStop();
        if (!wait && !isChangingConfigurations()) finish();
    }

    @Override protected void onDestroy() {
        if (view != null) {
            view.release();
            unregisterReceiver(perf);
        }
        super.onDestroy();
    }

    static final class TitleView extends View {
        private static final int INK = 0xFF1C1C1E, WHITE = 0xFFFFFFFF, STAR = 0xFFFFC94D;
        private static final int Z_BUTTONS = 0, Z_MORE = 1, Z_CAST = 2;
        private static final int PLAY = 0, TRAILER = 1, REVIEWS = 2, LOVE = 3, NO = 4, READ = 5, MOVIES = 6, SHOWS = 7;   // the last three: a person's
        private static final int NONE = 0, APPS = 1, LIST = 2, TEXT = 3;   // the glass panel at the right
        private static final int ID_CAST = 50, ID_STORY = 90, ID_MORE = 100, ID_PANEL = 1000;
        private static final float LEFT = 80, STORY_W = 900, BUTTONS_Y = 514, BUTTON_H = 72, CAST_STEP = 204, CAST_D = 124;
        private static final float MORE_Y = 918, MORE_W = 190, MORE_H = 285, MORE_STEP = 218, MORE_LIFT = 165;
        /** A person's page: the photo at the left, the text beside it, the titles below; it all fits, so nothing lifts. */
        private static final float FACE_W = 372, FACE_H = 496, FACE_Y = 74, TEXT_X = 512, TEXT_W = 1300, KNOWN_Y = 698;
        private static final float PANEL_L = 1010, PANEL_T = 50, PANEL_W = 860, PAD = 44, LIST_Y = 190, APP_H = 96, REVIEW_H = 196, GAP = 20;

        private static final class Pic {
            final Bitmap bitmap;
            final BitmapShader shader;

            Pic(Bitmap b) {
                bitmap = b;
                shader = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
        }

        private final TitleActivity activity;
        private final Recs recs;
        private final float k;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ExecutorService pages = Workers.single("title-page"), pictures = Workers.single("title-pictures");
        private final LruCache<String, Pic> pics = new LruCache<>(32);
        private final Set<String> asked = new HashSet<>();
        private final Click click;
        private final Spoken spoken;
        private boolean released;

        /** The pages opened from one another; the last one shows. */
        private final List<Page> stack = new ArrayList<>();
        private Page page;
        private StaticLayout titleText, storyText;
        private String metaText;
        private final List<String[]> castText = new ArrayList<>();
        private final List<Integer> buttons = new ArrayList<>();
        private final RectF[] buttonBox = new RectF[8];
        private Bitmap background;
        private Pic glass;
        /** The photo's accent (Accent): strong on the selected button and poster's ring, pale under a row's text. */
        private int strong = WHITE, pale = WHITE, raw = WHITE;
        private final AccentPaint look = new AccentPaint();   // Home Settings' Accent color; Off: the photo's, as above
        private final boolean fromPoster = Prefs.accent().equals(Gradients.POSTER);   // this page's photo

        private int panel = NONE, panelIndex, panelShown;   // panelShown: what is drawn while it slides out
        private final List<String[]> apps = new ArrayList<>();
        private final List<StaticLayout> reviewText = new ArrayList<>();
        private StaticLayout whole;

        private final Spring backIn = new Spring(0.4f, 1, 0), lift = new Spring(0.3f, 1, 0), moreAt = new Spring(0.3f, 1, 0),
                slide = new Spring(0.34f, 1, 0), listAt = new Spring(0.3f, 1, 0), textAt = new Spring(0.3f, 1, 0);
        private final Glide pill = new Glide(), ring = new Glide(), face = new Glide(), panelPill = new Glide();
        private final Glide.Pace pace = new Glide.Pace();
        private boolean placed, panelPlaced;
        private long lastFrame;

        private final TextPaint titleP, storyP, reviewP, wholeP, metaP, starP, headP, buttonP, nameP, roleP, panelP, subP, whoP;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), plain = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF box = new RectF(), clip = new RectF();
        private final Matrix matrix = new Matrix();
        private final Path[] icons = new Path[5];
        private final Runnable redraw = this::postInvalidate;
        private float touchX, touchY;

        TitleView(TitleActivity a, Recs recs, Recs.Pick first) {
            super(a);
            activity = a;
            this.recs = recs;
            k = getResources().getDisplayMetrics().widthPixels / 1920f;
            click = new Click(a);
            titleP = new TextPaint(Ui.text(Ui.displaySemibold, 76 * k, WHITE));
            storyP = new TextPaint(Ui.text(Ui.regular, 27 * k, 0xEBFFFFFF));
            reviewP = new TextPaint(Ui.text(Ui.regular, 25 * k, WHITE));
            wholeP = new TextPaint(Ui.text(Ui.regular, 27 * k, 0xEBFFFFFF));
            metaP = new TextPaint(Ui.text(Ui.semibold, 28 * k, 0xE6FFFFFF));
            starP = new TextPaint(Ui.text(Ui.semibold, 28 * k, STAR));
            headP = new TextPaint(Ui.text(Ui.semibold, 28 * k, WHITE));
            buttonP = new TextPaint(Ui.text(Ui.semibold, 27 * k, WHITE));
            nameP = new TextPaint(Ui.text(Ui.medium, 21 * k, WHITE));
            nameP.setTextAlign(Paint.Align.CENTER);
            roleP = new TextPaint(Ui.text(Ui.regular, 19 * k, 0x99FFFFFF));
            roleP.setTextAlign(Paint.Align.CENTER);
            panelP = new TextPaint(Ui.text(Ui.displaySemibold, 40 * k, WHITE));
            subP = new TextPaint(Ui.text(Ui.regular, 24 * k, 0xA6FFFFFF));
            whoP = new TextPaint(Ui.text(Ui.semibold, 26 * k, WHITE));
            line.setStyle(Paint.Style.STROKE);
            look.read();
            for (int i = 0; i < buttonBox.length; i++) buttonBox[i] = new RectF();
            makeIcons();
            setFocusable(true);
            spoken = new Spoken(this, new Spoken.Source() {
                @Override public void items(List<Integer> out) {
                    if (panel != NONE) {
                        for (int i = 0; i < panelCount(); i++) out.add(ID_PANEL + i);
                        return;
                    }
                    out.add(ID_STORY);
                    for (int i = 0; i < buttons.size(); i++) out.add(1 + i);
                    for (int i = 0; i < page.cast.size(); i++) out.add(ID_CAST + i);
                    for (int i = 0; i < page.more.size(); i++) out.add(ID_MORE + i);
                }
                @Override public String text(int id) { return spokenText(id); }
                @Override public boolean bounds(int id, Rect out) {
                    if (!boxOf(id, clip)) return false;
                    clip.round(out);
                    return true;
                }
                @Override public int focused() { return focusedId(); }
                @Override public void focus(int id) { focusOn(id); }
                @Override public void click(int id) { press(KeyEvent.KEYCODE_DPAD_CENTER); }
                @Override public boolean clickable(int id) { return id != ID_STORY && panel != TEXT; }
            });
            show(new Page(first), true);
        }

        @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
            return spoken;
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            spoken.readAgain();
        }

        void release() {
            released = true;
            pages.shutdownNow();
            pictures.shutdownNow();
            pics.evictAll();
            click.release();
        }

        // MARK: - The page

        private void show(Page p, boolean push) {
            if (push) stack.add(p);
            page = p;
            background = null;
            glass = null;
            reviewText.clear();   // the other page's, and its panel if it was still sliding out
            slide.snap(0);
            backIn.snap(0);
            moreAt.snap(Math.max(0, p.item - 7));
            lift.snap(lifted() ? 1 : 0);
            placed = false;
            lay();
            loadBackground(p);
            if (!p.asked) {
                p.asked = true;
                run(pages, () -> {
                    try {
                        final Page got = p.person != null ? recs.loadPerson(p.person) : recs.loadPage(p.pick);
                        main.post(() -> loaded(p, got));
                    } catch (Exception | OutOfMemoryError e) {
                        AppLog.w("title page: " + e.getClass().getSimpleName());
                        main.post(() -> loaded(p, null));
                    }
                });
            }
            spoken.focusMoved();
            invalidate();
        }

        private void loaded(Page p, Page got) {
            if (released) return;
            p.done = true;
            if (got != null) {
                boolean photo = got.backdrop != null && !got.backdrop.equals(p.backdrop) && p.backdrop == null;
                p.title = got.title;
                p.logo = got.logo;
                p.rating = got.rating;
                p.meta = got.meta;
                p.story = got.story;
                p.trailer = got.trailer;
                p.cast.addAll(got.cast);
                p.reviews.addAll(got.reviews);
                p.more.addAll(got.more);
                p.known.addAll(got.known);
                p.more.addAll(p.known);
                if (photo) {   // the card's photo stays: another one would jump
                    p.backdrop = got.backdrop;
                    if (p == page) loadBackground(p);
                }
            } else if (p == page) {
                toast(Ui.tr("Couldn't load the details."));
            }
            if (p != page) return;
            lay();
            if (p.person != null) {   // its buttons only come now: nothing to glide from
                placed = false;
                if (buttons.isEmpty() && !p.more.isEmpty()) p.zone = Z_MORE;
            }
            spoken.focusMoved();
            invalidate();
        }

        /** Everything that is measured, once per change: drawing only draws. */
        private void lay() {
            boolean person = page.person != null;
            float wide = person ? TEXT_W : STORY_W;
            titleText = lines(page.title == null ? "" : page.title, titleP, wide, person ? 1 : 2, 1);
            String story = page.story == null ? "" : person ? page.story.replaceAll("\\s+", " ") : page.story;
            storyText = lines(story, storyP, wide, person ? 6 : 5, 1.2f);
            float room = wide * k - (page.rating == null ? 0 : starP.measureText(page.rating + "  ·  "));
            metaText = cut(page.meta, metaP, room);
            castText.clear();
            for (String[] c : page.cast) {
                castText.add(new String[] {cut(c[0], nameP, 180 * k), cut(c[1] == null ? "" : c[1], roleP, 180 * k)});
            }
            buttons.clear();
            if (person) {
                if (!TextUtils.equals(storyText.getText(), story)) buttons.add(READ);
                boolean movies = false, shows = false;
                for (Recs.Pick p : page.known) {
                    if (p.kind.equals("movie")) movies = true;
                    else shows = true;
                }
                if (movies && shows) {
                    buttons.add(MOVIES);
                    buttons.add(SHOWS);
                }
            } else {
                buttons.add(PLAY);
            }
            if (page.done && !person) {
                if (page.trailer != null && !OpenWith.trailerChoice(getContext()).isEmpty()) buttons.add(TRAILER);
                buttons.add(REVIEWS);
                buttons.add(LOVE);
                buttons.add(NO);
            }
            if (!buttons.contains(page.button)) page.button = buttons.isEmpty() ? READ : buttons.get(0);
            float x = (person ? TEXT_X : LEFT) * k, y = person ? FACE_Y + FACE_H - BUTTON_H : BUTTONS_Y;
            for (int b : buttons) {
                float w = buttonP.measureText(label(b)) + (b < READ ? 106 : 72) * k;   // a person's have no icon
                buttonBox[b].set(x, y * k, x + w, (y + BUTTON_H) * k);
                x += w + 18 * k;
            }
        }

        private String label(int b) {
            switch (b) {
                case PLAY: return Ui.tr("Play");
                case TRAILER: return Ui.tr("Trailer");
                case REVIEWS: return Ui.tr("Reviews") + (page.reviews.isEmpty() ? "" : " · " + page.reviews.size());
                case LOVE: return loved() ? Ui.tr("Loved") : Ui.tr("Love it");
                case READ: return Ui.tr("Read more");
                case MOVIES: return Ui.tr("Movies");
                case SHOWS: return Ui.tr("Shows");
                default: return Ui.tr("Not for me");
            }
        }

        private boolean loved() {
            for (String s : Prefs.tasteLoved()) if (s.startsWith(Recs.key(page.pick) + "|")) return true;
            return false;
        }

        private static String cut(String s, TextPaint p, float w) {
            return TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString();
        }

        private StaticLayout lines(String s, TextPaint p, float w, int max, float spacing) {
            StaticLayout l = layout(s, p, w, max, spacing);
            int last = l.getLineCount() - 1;
            if (last < 0 || l.getEllipsisCount(last) == 0) return l;
            // Again with only what shows: a cut layout goes through all of the hidden text at every frame.
            return layout(s.substring(0, l.getLineStart(last) + l.getEllipsisStart(last)) + "\u2026", p, w, max, spacing);
        }

        private StaticLayout layout(String s, TextPaint p, float w, int max, float spacing) {
            return StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.round(w * k)).setMaxLines(max).setLineSpacing(0, spacing)
                    .setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
        }

        // MARK: - Pictures

        private void run(ExecutorService on, Runnable r) {
            if (!released) on.execute(r);
        }

        private Pic pic(String path, String size) {
            if (path == null || path.isEmpty()) return null;
            final String key = size + path;   // a face is asked for small in the cast and large on its page
            Pic have = pics.get(key);
            if (have == null && asked.add(key)) {
                run(pictures, () -> {
                    try {
                        final Bitmap b = ServiceIcons.picture(getContext(), path, size, "title-" + size);
                        main.post(() -> {
                            asked.remove(key);
                            if (released) return;
                            pics.put(key, new Pic(b));
                            invalidate();
                        });
                    } catch (Exception | OutOfMemoryError e) {   // stays asked: not again for this visit
                        AppLog.w("title picture: " + e.getClass().getSimpleName());
                    }
                });
            }
            return have;
        }

        /** The photo at the right, melting into its own dark blur, in one bitmap; the blur alone is the panel's glass. */
        private void loadBackground(Page p) {
            if (p.backdrop == null) return;
            final int w = getResources().getDisplayMetrics().widthPixels, h = Math.round(1080 * k);
            run(pictures, () -> {
                try {
                    Bitmap photo = ServiceIcons.picture(getContext(), p.backdrop, "w1280", "title-w1280");
                    final int sw = 48, sh = 27;
                    Bitmap small = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(photo, 192, 108, true), sw, sh, true)
                            .copy(Bitmap.Config.ARGB_8888, true);
                    int[] px = new int[sw * sh];
                    small.getPixels(px, 0, sw, 0, 0, sw, sh);
                    final int accent = Accent.of(px), bright = Accent.strong(accent), light = Accent.pale(accent);
                    ScreenBlur.blur(px, sw, sh, 3, 3);
                    small.setPixels(px, 0, sw, 0, 0, sw, sh);
                    Canvas dim = new Canvas(small);
                    dim.drawColor(0xA8000000);
                    Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(out);
                    Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
                    RectF all = new RectF(0, 0, w, h), at = new RectF(420 * k, 0, 1920 * k, 844 * k);
                    c.drawBitmap(small, null, all, paint);
                    if (p.person == null) {   // a person's page keeps only the blur: text goes over all of it
                        c.saveLayer(at, null);
                        c.drawBitmap(photo, null, at, paint);
                        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                        paint.setShader(new LinearGradient(at.left, 0, at.left + at.width() * 0.55f, 0, 0, 0xFF000000, Shader.TileMode.CLAMP));
                        c.drawRect(at, paint);
                        paint.setShader(new LinearGradient(0, at.height() * 0.5f, 0, at.height(), 0xFF000000, 0, Shader.TileMode.CLAMP));
                        c.drawRect(at, paint);
                        c.restore();
                    }
                    final Bitmap ready = Backdrop.gpu(out);
                    main.post(() -> {
                        if (released || p != page) return;
                        background = ready;
                        glass = new Pic(small);
                        strong = bright;
                        pale = light;
                        raw = accent;
                        backIn.target = 1;
                        invalidate();
                    });
                } catch (Exception | OutOfMemoryError e) {
                    AppLog.w("title photo: " + e.getClass().getSimpleName());
                }
            });
        }

        // MARK: - Drawing

        @Override protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
            lift.target = lifted() ? 1 : 0;
            moreAt.target = Math.max(0, Math.min(page.item - 7, page.more.size() - 8));
            slide.target = panel == NONE ? 0 : 1;
            boolean moving = backIn.step(dt) | lift.step(dt) | moreAt.step(dt) | slide.step(dt) | listAt.step(dt) | textAt.step(dt);
            box.set(buttonBox[page.button]);
            if (!placed) pill.place(box);
            else moving |= pill.step(box);
            moreBox(page.item, box);
            if (!placed) ring.place(box);
            else moving |= ring.step(box);
            castBox(page.face, box);
            if (!placed) face.place(box);
            else moving |= face.step(box);
            placed = true;
            if (fromPoster) look.set(Gradients.ofPoster(accent(raw)), 0);
            look.sweep.begin();

            c.drawColor(0xFF0B0D0C);
            if (background != null && backIn.value > 0.002f) {
                plain.setAlpha(Math.round(255 * Ui.clamp(backIn.value)));
                c.drawBitmap(background, 0, 0, plain);
            }
            c.save();
            c.translate(0, -lift.value * MORE_LIFT * k);
            if (page.person != null) drawPerson(c);
            else drawHead(c);
            drawButtons(c);
            drawCast(c);
            drawMore(c);
            c.restore();
            if (slide.value > 0.002f) moving |= drawPanel(c, dt);
            look.sweep.end();
            moving |= look.sweep.moving;
            lastFrame = moving ? now : 0;
            if (moving) postInvalidateOnAnimation();
        }

        private void drawHead(Canvas c) {
            Bitmap logo = page.logo == null ? null : ServiceIcons.title(getContext(), page.logo, Math.round(620 * k), Math.round(170 * k), redraw);
            if (logo != null) {
                c.drawBitmap(logo, LEFT * k, 240 * k - logo.getHeight(), picture(1));
            } else if (page.logo == null) {   // with a logo on its way, no title that turns into it
                c.save();
                c.translate(LEFT * k, 240 * k - titleText.getHeight());
                titleText.draw(c);
                c.restore();
            }
            float x = LEFT * k, y = 290 * k;
            if (page.rating != null) {
                c.drawText(page.rating, x, y, starP);
                x += starP.measureText(page.rating);
                if (!metaText.isEmpty()) {
                    c.drawText("  ·  ", x, y, metaP);
                    x += metaP.measureText("  ·  ");
                }
            }
            c.drawText(metaText, x, y, metaP);
            c.save();
            c.translate(LEFT * k, 316 * k);
            storyText.draw(c);
            c.restore();
        }

        private void drawPerson(Canvas c) {
            box.set(LEFT * k, FACE_Y * k, (LEFT + FACE_W) * k, (FACE_Y + FACE_H) * k);
            String photo = page.person[2];
            Pic p = pic(photo, "h632");
            if (p == null && photo != null) p = pics.get("w185" + photo);   // the cast's own, until the large one is in
            if (p != null) {
                drawPic(c, p, box, 26 * k, 0.2f);
            } else {
                fill.setColor(0x24FFFFFF);
                c.drawRoundRect(box, 26 * k, 26 * k, fill);
            }
            float x = TEXT_X * k, y = FACE_Y * k + titleText.getHeight();
            c.save();
            c.translate(x, FACE_Y * k);
            titleText.draw(c);
            c.restore();
            c.drawText(metaText, x, y + 34 * k, metaP);
            c.save();
            c.translate(x, y + 58 * k);
            storyText.draw(c);
            c.restore();
        }

        private Paint picture(float alpha) {
            picture.setShader(null);
            picture.setAlpha(Math.round(255 * alpha));
            return picture;
        }

        /** White until the photo is in, then its colour, eased in with it. */
        private int accent(int shade) {
            return background == null ? WHITE : Accent.mix(WHITE, shade, Ui.clamp(backIn.value));
        }

        private void drawButtons(Canvas c) {
            float r = BUTTON_H / 2 * k;
            line.setStrokeWidth(1.5f * k);
            line.setColor(Ui.alpha(accent(pale), 0.22f));
            fill.setColor(Ui.alpha(accent(pale), 0.14f));
            for (int b : buttons) {
                c.drawRoundRect(buttonBox[b], r, r, fill);
                c.drawRoundRect(buttonBox[b], r, r, line);
            }
            if (page.only != null) {   // Movies or Shows, while the row shows only those
                line.setStrokeWidth(3 * k);
                look.ring(c, buttonBox[page.only.equals("movie") ? MOVIES : SHOWS], r, line, accent(strong), 1, true);
            }
            boolean on = page.zone == Z_BUTTONS && !buttons.isEmpty();
            if (on) {
                look.pill(c, pill.at, r, fill, accent(strong), 1);
                glow(c, pill.at, r, page.button);
            }
            for (int b : buttons) {
                RectF box = buttonBox[b];
                int ink = on && pill.covers(box) > 0.5f ? INK : WHITE;
                if (b < READ) {
                    fill.setColor(ink);
                    c.save();
                    c.translate(box.left + 30 * k, box.centerY() - 14 * k);
                    c.scale(28 * k / 24, 28 * k / 24);
                    c.drawPath(icons[b], fill);
                    c.restore();
                }
                buttonP.setColor(ink);
                c.drawText(label(b), box.left + (b < READ ? 72 : 36) * k, box.centerY() + Ui.halfCap(buttonP), buttonP);
            }
        }

        /** The streak over what's selected on the page: again on a page opened from this one. */
        private void glow(Canvas c, RectF r, float radius, int index) {
            if (panel == NONE) look.glow(c, r, radius, 10_000 * (1 + stack.size()) + 1000 * page.zone + index);
        }

        private void drawCast(Canvas c) {
            if (page.cast.isEmpty()) return;
            c.drawText(Ui.tr("Cast"), LEFT * k, 640 * k, headP);
            float r = CAST_D / 2 * k;
            for (int i = 0; i < page.cast.size(); i++) {
                castBox(i, box);
                float cx = box.centerX();
                Pic p = pic(page.cast.get(i)[2], "w185");
                if (p != null) {
                    drawPic(c, p, box, r, 0.2f);
                } else {
                    fill.setColor(0x24FFFFFF);
                    c.drawOval(box, fill);
                }
                c.drawText(castText.get(i)[0], cx, 814 * k, nameP);
                c.drawText(castText.get(i)[1], cx, 840 * k, roleP);
            }
            if (page.zone == Z_CAST) {
                line.setStrokeWidth(4 * k);
                glow(c, face.at, r, page.face);
                box.set(face.at);
                box.inset(-8 * k, -8 * k);
                look.ring(c, box, r + 8 * k, line, accent(strong), 1, true);
            }
        }

        private void castBox(int i, RectF out) {
            float r = CAST_D / 2 * k, cx = (LEFT + 90 + i * CAST_STEP) * k;
            out.set(cx - r, 660 * k, cx + r, 660 * k + 2 * r);
        }

        private void drawMore(Canvas c) {
            if (page.more.isEmpty()) return;
            c.drawText(page.person == null ? Ui.tr("More like this") : page.only == null ? Ui.tr("Known for")
                    : page.only.equals("movie") ? Ui.tr("Movies") : Ui.tr("Shows"), LEFT * k, ((page.person == null ? MORE_Y : KNOWN_Y) - 22) * k, headP);
            c.save();
            c.translate(-moreAt.value * MORE_STEP * k, 0);
            for (int i = 0; i < page.more.size(); i++) {
                moreBox(i, box);
                float x = box.left - moreAt.value * MORE_STEP * k;
                if (x > getWidth() || x + box.width() < 0) continue;
                Recs.Pick p = page.more.get(i);
                Pic pic = pic(p.poster, "w342");
                if (pic != null) {
                    drawPic(c, pic, box, 14 * k, 0);
                } else {
                    fill.setColor(0x24FFFFFF);
                    c.drawRoundRect(box, 14 * k, 14 * k, fill);
                }
            }
            if (page.zone == Z_MORE) {
                glow(c, ring.at, 14 * k, page.item);
                box.set(ring.at);
                box.inset(-9 * k, -9 * k);
                line.setStrokeWidth(4 * k);
                look.ring(c, box, 21 * k, line, accent(strong), 1, true);
            }
            c.restore();
        }

        private void moreBox(int i, RectF out) {
            float x = (LEFT + i * MORE_STEP) * k;
            float y = page.person == null ? MORE_Y : KNOWN_Y;
            out.set(x, y * k, x + MORE_W * k, (y + MORE_H) * k);
        }

        /** The title page moves up for its last row; a person's page shows all of it. */
        private boolean lifted() {
            return page.zone == Z_MORE && page.person == null;
        }

        /** The picture filling the box, `top` of what's cut coming off above. */
        private void drawPic(Canvas c, Pic p, RectF at, float r, float top) {
            float pw = p.bitmap.getWidth(), ph = p.bitmap.getHeight(), s = Math.max(at.width() / pw, at.height() / ph);
            matrix.setScale(s, s);
            matrix.postTranslate(at.centerX() - pw * s / 2, at.top - (ph * s - at.height()) * top);
            p.shader.setLocalMatrix(matrix);
            picture.setAlpha(255);
            picture.setShader(p.shader);
            c.drawRoundRect(at, r, r, picture);
        }

        private int panelCount() {
            return panel == APPS ? apps.size() : panel == LIST ? Math.max(1, page.reviews.size()) : panel == TEXT ? 1 : 0;
        }

        private void rowBox(int kind, int i, RectF out) {
            float h = kind == APPS ? APP_H : REVIEW_H, x = PANEL_L + PAD, y = PANEL_T + (kind == APPS ? 150 : LIST_Y - PANEL_T) + i * (h + GAP);
            out.set(x * k, y * k, (PANEL_L + PANEL_W - PAD) * k, (y + h) * k);
        }

        private boolean drawPanel(Canvas c, float dt) {
            float s = Ui.clamp(slide.value);
            c.drawColor(Ui.alpha(0xFF000000, 0.45f * s));
            c.save();
            c.translate((1 - s) * (PANEL_W + 80) * k, 0);
            box.set(PANEL_L * k, PANEL_T * k, (PANEL_L + PANEL_W) * k, 1030 * k);
            float r = 40 * k;
            if (glass != null) {
                matrix.setScale(1920 * k / glass.bitmap.getWidth(), 1080 * k / glass.bitmap.getHeight());
                glass.shader.setLocalMatrix(matrix);
                picture.setAlpha(255);
                picture.setShader(glass.shader);
                c.drawRoundRect(box, r, r, picture);
                fill.setColor(0x14FFFFFF);
            } else {
                fill.setColor(0xFF1C1C1E);
            }
            c.drawRoundRect(box, r, r, fill);
            line.setStrokeWidth(1.5f * k);
            line.setColor(0x38FFFFFF);
            c.drawRoundRect(box, r, r, line);
            float x = (PANEL_L + PAD) * k;
            int kind = panelShown;
            String[] review = kind == TEXT && panelIndex < page.reviews.size() ? page.reviews.get(panelIndex) : null;
            c.drawText(kind == APPS ? Ui.tr("Open with") : review != null ? cut(review[0], panelP, 640 * k)
                    : page.person != null ? cut(page.title, panelP, 760 * k) : Ui.tr("Reviews"), x, 132 * k, panelP);
            c.drawText(kind == APPS ? cut(page.title, subP, 760 * k) : review != null && review[1] != null ? review[1] : Ui.tr("From TMDB"), x, 168 * k, subP);
            clip.set(PANEL_L * k, 184 * k, (PANEL_L + PANEL_W) * k, 1028 * k);
            c.clipRect(clip);
            boolean moving = false;
            if (kind == TEXT) {
                if (whole != null) {
                    c.translate(x, 200 * k - textAt.value);
                    whole.draw(c);
                }
            } else if (kind == LIST && page.reviews.isEmpty()) {
                c.drawText(Ui.tr("No reviews yet"), x, 250 * k, headP);
            } else {
                rowBox(kind, panelIndex, box);
                if (!panelPlaced) panelPill.place(box);
                else moving = panelPill.step(box);
                panelPlaced = true;
                c.translate(0, -listAt.value * k);
                int n = kind == APPS ? apps.size() : page.reviews.size();
                fill.setColor(Ui.alpha(accent(pale), 0.09f));
                for (int i = 0; i < n; i++) {
                    rowBox(kind, i, box);
                    c.drawRoundRect(box, 26 * k, 26 * k, fill);
                }
                look.pill(c, panelPill.at, 26 * k, fill, accent(pale), 1);
                if (panel != NONE) look.glow(c, panelPill.at, 26 * k, 1 + panelIndex);
                for (int i = 0; i < n; i++) {
                    rowBox(kind, i, box);
                    if (box.bottom < (184 + listAt.value) * k || box.top > (1028 + listAt.value) * k) continue;
                    int ink = panelPill.covers(box) > 0.5f ? INK : WHITE;
                    whoP.setColor(ink);
                    if (kind == APPS) {
                        Bitmap icon = ServiceIcons.get(getContext(), apps.get(i)[0], Math.round(56 * k), redraw);
                        if (icon != null) c.drawBitmap(icon, box.left + 24 * k, box.centerY() - 28 * k, picture(1));
                        c.drawText(apps.get(i)[1], box.left + 104 * k, box.centerY() + Ui.halfCap(whoP), whoP);
                        continue;
                    }
                    String[] rev = page.reviews.get(i);
                    c.drawText(rev[0], box.left + 30 * k, box.top + 46 * k, whoP);
                    if (rev[1] != null) c.drawText(rev[1], box.right - 30 * k - whoP.measureText(rev[1]), box.top + 46 * k, whoP);
                    reviewP.setColor(ink);
                    c.save();
                    c.translate(box.left + 30 * k, box.top + 66 * k);
                    reviewText.get(i).draw(c);
                    c.restore();
                }
            }
            c.restore();
            return moving;
        }

        /** Play, trailer, reviews, love it, not for me: 24 × 24. */
        private void makeIcons() {
            for (int i = 0; i < icons.length; i++) icons[i] = new Path();
            triangle(icons[PLAY], 7, 4, 20, 12, 20);
            icons[TRAILER].setFillType(Path.FillType.EVEN_ODD);
            icons[TRAILER].addRoundRect(new RectF(2, 5, 22, 19), 3, 3, Path.Direction.CW);
            triangle(icons[TRAILER], 9.5f, 8.5f, 15.5f, 12, 15.5f);
            icons[REVIEWS].addRoundRect(new RectF(3, 4, 21, 17), 3, 3, Path.Direction.CW);
            Path tail = new Path();
            tail.moveTo(7, 16);
            tail.lineTo(7, 21.5f);
            tail.lineTo(13, 16);
            tail.close();
            icons[REVIEWS].op(tail, Path.Op.UNION);
            Path h = icons[LOVE];
            h.moveTo(12, 21);
            h.cubicTo(5, 15.5f, 2.5f, 12.5f, 2.5f, 8.8f);
            h.cubicTo(2.5f, 3.4f, 9.2f, 1.9f, 12, 6.6f);
            h.cubicTo(14.8f, 1.9f, 21.5f, 3.4f, 21.5f, 8.8f);
            h.cubicTo(21.5f, 12.5f, 19, 15.5f, 12, 21);
            h.close();
            icons[NO].addRoundRect(new RectF(4, 10.4f, 20, 13.6f), 1.6f, 1.6f, Path.Direction.CW);
        }

        private static void triangle(Path p, float left, float top, float right, float middle, float bottom) {
            p.moveTo(left, top);
            p.lineTo(right, middle);
            p.lineTo(left, bottom);
            p.close();
        }

        // MARK: - Keys, pointer, TalkBack

        boolean onKey(KeyEvent e) {
            click.key(e);
            int code = e.getKeyCode();
            boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
            boolean arrow = code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT;
            if (!ok && !arrow && code != KeyEvent.KEYCODE_BACK) return false;
            if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
            if (arrow ? pace.tooSoon(e) : e.getRepeatCount() > 0) return true;
            if (code == KeyEvent.KEYCODE_BACK) back();
            else if (!ok || spoken.keyClick()) press(ok ? KeyEvent.KEYCODE_DPAD_CENTER : code);
            return true;
        }

        void press(int code) {
            int dx = code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 0;
            int dy = code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 0;
            boolean ok = dx == 0 && dy == 0;
            if (panel != NONE) {
                if (ok) pressPanel();
                else if (panel == TEXT) scrollText(dy);
                else movePanel(panelIndex + dy);
            } else if (page.zone == Z_MORE) {
                if (ok) openMore();
                else if (dy < 0) focusOn(page.cast.isEmpty() ? 1 + buttons.indexOf(page.button) : ID_CAST + page.face);
                else if (dx != 0) focusOn(ID_MORE + page.item + dx);
            } else if (page.zone == Z_CAST) {
                if (ok) openPerson();
                else if (dy < 0) focusOn(1 + buttons.indexOf(page.button));
                else if (dy > 0) focusOn(ID_MORE + page.item);
                else focusOn(ID_CAST + page.face + dx);
            } else if (ok) {
                if (buttons.contains(page.button)) pressButton();   // a person's page has none while it loads
            } else if (dy > 0) {
                focusOn(page.cast.isEmpty() ? ID_MORE + page.item : ID_CAST + page.face);
            } else if (dx != 0) {
                focusOn(1 + buttons.indexOf(page.button) + dx);
            }
            invalidate();
        }

        private int focusedId() {
            return panel != NONE ? ID_PANEL + (panel == TEXT ? 0 : panelIndex) : page.zone == Z_MORE ? ID_MORE + page.item
                    : page.zone == Z_CAST ? ID_CAST + page.face : 1 + buttons.indexOf(page.button);
        }

        /** The focus on that item, if there is one (an arrow at a row's end goes nowhere). */
        private void focusOn(int id) {
            if (id == focusedId()) return;
            if (id >= ID_PANEL) {
                if (panel != NONE && panel != TEXT) movePanel(id - ID_PANEL);
                return;
            }
            if (panel != NONE) return;
            if (id >= ID_MORE) {
                if (id - ID_MORE >= page.more.size()) return;
                page.zone = Z_MORE;
                page.item = id - ID_MORE;
            } else if (id >= ID_CAST && id < ID_CAST + page.cast.size()) {
                page.zone = Z_CAST;
                page.face = id - ID_CAST;
            } else if (id == ID_MORE - 1 && page.zone == Z_MORE || id < 1 || id > buttons.size()) {
                return;
            } else {
                page.zone = Z_BUTTONS;
                page.button = buttons.get(id - 1);
            }
            click.move();
            spoken.focusMoved();
            invalidate();
        }

        void back() {
            if (panel == TEXT && page.person == null) {
                setPanel(LIST, panelIndex);
            } else if (panel != NONE) {
                panel = NONE;   // panelShown stays: it slides out as it was
            } else if (stack.size() > 1) {
                stack.remove(stack.size() - 1);
                show(stack.get(stack.size() - 1), false);
            } else {
                click.back();
                activity.finish();
                return;
            }
            click.back();
            spoken.focusMoved();
            invalidate();
        }

        private void pressButton() {
            Recs.Pick p = page.pick;
            switch (page.button) {
                case PLAY:
                    play();
                    return;
                case TRAILER:
                    apps.clear();
                    apps.addAll(OpenWith.trailerChoice(getContext()));
                    choose();
                    return;
                case REVIEWS:
                    if (reviewText.isEmpty() || reviewText.size() != page.reviews.size() || panelShown != LIST) {
                        reviewText.clear();
                        for (String[] r : page.reviews) reviewText.add(lines(r[2].replace('\n', ' '), reviewP, PANEL_W - 2 * PAD - 60, 3, 1.15f));
                    }
                    click.open();
                    setPanel(LIST, 0);
                    return;
                case READ:
                    openText(page.story);
                    return;
                case MOVIES:
                case SHOWS: {   // only those; again, all of them
                    String kind = page.button == MOVIES ? "movie" : "tv";
                    page.only = kind.equals(page.only) ? null : kind;
                    page.more.clear();
                    for (Recs.Pick t : page.known) if (page.only == null || page.only.equals(t.kind)) page.more.add(t);
                    page.item = 0;
                    moreAt.snap(0);
                    click.open();
                    spoken.focusMoved();
                    return;
                }
                case LOVE:
                    Prefs.loveTitle(Recs.key(p), page.title);
                    toast(Ui.trf("More like {title} coming up.", "title", page.title));
                    break;
                default:
                    Prefs.notForMe(Recs.key(p));
                    toast(Ui.trf("{title} won't be suggested again.", "title", page.title));
            }
            click.open();
            recs.refreshIfStale();
            if (page.button == NO) back();
            else lay();
        }

        private void play() {
            Recs.Pick p = page.pick;
            apps.clear();
            if (OpenWith.first(getContext()) == null && p.pkg != null) {   // no app chosen: its own service, as its card did
                launch(p.pkg, Recs.serviceName(p), p.link);
                return;
            }
            apps.addAll(OpenWith.choice(getContext()));
            choose();
        }

        /** Play or Trailer: its only app opens, or the panel asks which one. */
        private void choose() {
            if (apps.isEmpty()) {
                toast(Ui.tr("Choose an app in Home Settings › Picks › Open picks with."));
            } else if (apps.size() == 1) {
                openIn(0);
            } else {
                click.open();
                setPanel(APPS, 0);
            }
        }

        private void openIn(int app) {
            activity.wait = page.button == TRAILER;
            launch(apps.get(app)[0], apps.get(app)[1], page.button == TRAILER ? OpenWith.TRAILER + page.trailer : Recs.nuvioLink(page.pick.kind, page.pick.id));
        }

        private void launch(String pkg, String name, String link) {
            click.open();
            RectF r = buttonBox[page.button];
            if (!HomeApps.open(activity, HomeApps.app(pkg, name, link), this, Math.round(r.left), Math.round(r.top), Math.round(r.width()), Math.round(r.height()))) {
                activity.wait = false;
                toast(Ui.trf("Couldn't open {app}.", "app", name));
            }
        }

        private void openMore() {
            if (page.item >= page.more.size()) return;
            click.open();
            show(new Page(page.more.get(page.item)), true);
        }

        /** OK on a face of the cast. */
        private void openPerson() {
            String[] who = page.cast.get(page.face);
            click.open();
            show(new Page(who, page.backdrop), true);
        }

        /** A whole review, or a person's whole story, in the panel. */
        private void openText(String text) {
            whole = lines(text, wholeP, PANEL_W - 2 * PAD, Integer.MAX_VALUE, 1.25f);
            textAt.snap(0);
            click.open();
            setPanel(TEXT, panelIndex);
        }

        private void setPanel(int kind, int index) {
            boolean from = panel != NONE;
            panel = panelShown = kind;
            panelIndex = index;
            panelPlaced = false;
            if (kind != TEXT) listAt.snap(listScroll());
            if (!from) slide.velocity = 0;
            spoken.focusMoved();
            invalidate();
        }

        private void pressPanel() {
            if (panel == APPS) {
                openIn(panelIndex);
            } else if (panel == LIST && !page.reviews.isEmpty()) {
                openText(page.reviews.get(panelIndex)[2]);
            }
        }

        private void movePanel(int to) {
            if (to == panelIndex || to < 0 || to >= panelCount()) return;
            panelIndex = to;
            listAt.target = listScroll();
            click.move();
            spoken.focusMoved();
            invalidate();
        }

        /** The list scrolls once the focused review would be the fourth. */
        private float listScroll() {
            return panel == LIST ? Math.max(0, Math.min(panelIndex - 1, page.reviews.size() - 3)) * (REVIEW_H + GAP) : 0;
        }

        private void scrollText(int dy) {
            float most = Math.max(0, whole.getHeight() - 800 * k);
            textAt.target = Math.max(0, Math.min(most, textAt.target + dy * 260 * k));
        }

        private boolean boxOf(int id, RectF out) {
            if (id >= ID_PANEL) {
                if (panel == TEXT) {
                    out.set(PANEL_L * k, PANEL_T * k, (PANEL_L + PANEL_W) * k, 1030 * k);
                    return true;
                }
                if (id - ID_PANEL >= panelCount()) return false;
                rowBox(panel, id - ID_PANEL, out);
                out.offset(0, -listAt.target * k);
                return out.top >= 180 * k && out.top < 1000 * k;
            }
            float up = lifted() ? MORE_LIFT * k : 0;
            if (id >= ID_MORE) {
                if (id - ID_MORE >= page.more.size()) return false;
                moreBox(id - ID_MORE, out);
                out.offset(-moreAt.target * MORE_STEP * k, 0);
            } else if (id == ID_STORY) {
                out.set(LEFT * k, 70 * k, (page.person == null ? LEFT + STORY_W : TEXT_X + TEXT_W) * k, (page.person == null ? 500 : FACE_Y + FACE_H - BUTTON_H - 8) * k);
            } else if (id >= ID_CAST && id < ID_CAST + page.cast.size()) {
                castBox(id - ID_CAST, out);
            } else if (id >= 1 && id <= buttons.size()) {
                out.set(buttonBox[buttons.get(id - 1)]);
            } else {
                return false;
            }
            out.offset(0, -up);
            return out.right > 0 && out.left < getWidth();
        }

        private String spokenText(int id) {
            if (id >= ID_PANEL) {
                int i = id - ID_PANEL;
                if (panel == TEXT) return page.person != null ? page.story : page.reviews.get(panelIndex)[2];
                if (i >= panelCount()) return "";
                if (panel == APPS) return apps.get(i)[1];
                if (page.reviews.isEmpty()) return Ui.tr("No reviews yet");
                String[] r = page.reviews.get(i);
                return r[0] + ", " + (r[1] == null ? "" : r[1] + ", ") + r[2];
            }
            if (id >= ID_MORE) return id - ID_MORE < page.more.size() ? page.more.get(id - ID_MORE).title : "";
            if (id == ID_STORY) {
                return join(page.title, page.rating, page.meta, page.story);
            }
            if (id >= ID_CAST && id < ID_CAST + page.cast.size()) {
                String[] who = page.cast.get(id - ID_CAST);
                return Ui.tr("Cast") + ": " + who[0] + (who[1] == null || who[1].isEmpty() ? "" : ", " + who[1]);
            }
            return id >= 1 && id <= buttons.size() ? label(buttons.get(id - 1)) : "";
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                touchX = e.getX();
                touchY = e.getY();
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP && Math.hypot(e.getX() - touchX, e.getY() - touchY) < 24 * k) {
                int from = panel != NONE ? ID_PANEL : 1, to = panel != NONE ? ID_PANEL + panelCount() : ID_MORE + page.more.size();
                for (int id = from; id < to; id++) {
                    if (id == ID_STORY || !boxOf(id, clip) || !clip.contains(touchX, touchY)) continue;
                    focusOn(id);
                    press(KeyEvent.KEYCODE_DPAD_CENTER);
                    return true;
                }
                if (panel != NONE) back();
            }
            return true;
        }

        private void toast(String text) {
            Toast.makeText(getContext(), text, Toast.LENGTH_SHORT).show();
        }
    }
}
