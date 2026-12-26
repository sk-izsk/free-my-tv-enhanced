package io.freemytv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeProvider;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.net.InetAddress;
import java.util.List;
import java.util.function.Consumer;

/**
 * [custom] Everything typed on the TV is typed here (Z-Tube's keyboard): the text's box, our letters at the left (KeyPlan),
 * and at the right what the page is for. Beside the box: the TV's usual keyboard, for other languages, and a QR code to
 * type on a phone (TypePage). Search's page is one (SearchActivity); ask() puts one over Settings or the home screen. The
 * highlight and the letters only move and change colour, so a frame allocates nothing. White on
 * dark glass day and night, as All Apps.
 */
class TypeView extends FrameLayout {
    static final int INK = 0xFF1C1C1E, WHITE = 0xFFFFFFFF;
    /** Where the focus is: the two round buttons, the keys, or what a page has beside them (its own numbers from SIDE_ZONE). */
    static final int BUTTONS = 0, KEYS = 1, SIDE_ZONE = 2;
    private static final int ID_BUTTONS = 50, ID_TEXT = 60, ID_PAD = 70;
    static final int ID_SIDE = 100;   // a page's own items, from here on
    static final float LEFT = 80, FIELD_Y = 64, FIELD_H = 80, KEYS_Y = 176, SIDE_X = 1004, RIGHT = 1840;
    private static final float KEY = 92, TALL = 72, GAP = 12, SIDE = 116, ROUND = 10 * 2, WIDE = (KEY + GAP) * KeyPlan.ACROSS + GAP + 2 * SIDE;
    /** The keyboard's lower edge. */
    static final float KEYS_END = KEYS_Y + 7 * (TALL + GAP) - GAP;
    private static final long HOLD_MS = 450;

    final Activity activity;
    final float k;
    final KeyPlan plan = new KeyPlan();
    final Click click;
    final Spoken spoken;
    final AccentPaint look = new AccentPaint();
    final Handler main = new Handler(Looper.getMainLooper());
    int zone = KEYS;
    boolean released;
    private final String title, note, hint, action;
    private final boolean night;
    private int button;
    /** The key that closed or changed the pad, until it is let go: held on, it would move the highlight too. */
    private int spent;
    private boolean okDown;
    private int okZone;   // where OK went down: letting it go elsewhere does nothing
    private final Runnable hold = this::hold;
    private final Glide pill = new Glide(Glide.SNAP, 140), roundPill = new Glide();
    private final Spring caret = new Spring(0.12f, 1, 0), backIn = new Spring(0.3f, 1, 0);
    private boolean placed;
    private long lastFrame;
    private final Glide.Pace pace = new Glide.Pace();
    private Bitmap background;
    private EditText box;
    private TypePage phone;
    private Bitmap qr;
    private String phoneError;
    private StaticLayout side, phoneText;

    final TextPaint headP, noteP;
    private final TextPaint fieldP, keyP, smallP;
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), plain = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint crisp = new Paint();
    final RectF at = new RectF();
    private final RectF[] keys = new RectF[KeyPlan.COUNT], rounds = {new RectF(), new RectF()};
    private final RectF field = new RectF(), padAt = new RectF();
    private final String[] faces = new String[KeyPlan.SPACE], extras = new String[KeyPlan.EXTRAS.length()];
    private boolean facesSymbols;
    private int facesShift = -1;
    private float touchX, touchY;

    TypeView(Activity a, String title, String note, String hint, String action, String initial) {
        super(a);
        activity = a;
        this.title = title;
        this.note = note;
        this.hint = hint;
        this.action = action;
        k = getResources().getDisplayMetrics().widthPixels / 1920f;
        click = new Click(a);
        look.read();
        night = HomeData.get(a).isNight(System.currentTimeMillis());
        plan.set(initial == null ? "" : initial);
        headP = new TextPaint(Ui.text(Ui.semibold, 30 * k, WHITE));
        noteP = new TextPaint(Ui.text(Ui.regular, 25 * k, Ui.contrast ? 0xE6FFFFFF : 0xB3FFFFFF));
        fieldP = new TextPaint(Ui.text(Ui.medium, 32 * k, WHITE));
        keyP = new TextPaint(Ui.text(Ui.semibold, 32 * k, WHITE));
        keyP.setTextAlign(Paint.Align.CENTER);
        smallP = new TextPaint(Ui.text(Ui.regular, 23 * k, Ui.contrast ? 0xE6FFFFFF : 0xB3FFFFFF));
        line.setStyle(Paint.Style.STROKE);
        lay();
        for (int i = 0; i < extras.length; i++) extras[i] = String.valueOf(KeyPlan.EXTRAS.charAt(i));
        setWillNotDraw(false);
        setFocusable(true);
        spoken = new Spoken(this, new Spoken.Source() {
            @Override public void items(List<Integer> out) {
                if (plan.pad != 0) {
                    out.add(ID_PAD);
                    return;
                }
                out.add(ID_TEXT);
                out.add(ID_BUTTONS);
                out.add(ID_BUTTONS + 1);
                for (int i = 0; i < KeyPlan.COUNT; i++) out.add(1 + i);
                if (qr == null) sideItems(out);
            }
            @Override public String text(int id) { return spokenText(id); }
            @Override public boolean bounds(int id, Rect out) {
                if (!boxOf(id, at)) return false;
                at.round(out);
                return true;
            }
            @Override public int focused() {
                return plan.pad != 0 ? ID_PAD : zone == KEYS ? 1 + plan.key() : zone == BUTTONS ? ID_BUTTONS + button : sideFocused();
            }
            @Override public void focus(int id) { focusOn(id); }
            @Override public void click(int id) { ok(); }
            @Override public boolean clickable(int id) { return id != ID_TEXT; }
            @Override public boolean holdable(int id) { return id >= ID_SIDE ? sideHolds() : id >= 1 && id <= KeyPlan.COUNT && holds(id - 1); }
            @Override public void hold(int id) { TypeView.this.hold(); }
        });
    }

    private static Dialog asking;
    private static TypeView open;
    private Dialog dialog;

    /** Home was pressed: the one over it goes, as with Back. */
    static void dismiss() {
        if (asking != null) asking.dismiss();
    }

    /** The checks' steps ("up", "ok", "type dune"), sent by adb's shell: no key goes to the TV. The key's code, or 0. */
    static int stepKey(String step) {
        switch (step) {
            case "up": return KeyEvent.KEYCODE_DPAD_UP;
            case "down": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "left": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "right": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "ok": case "hold": return KeyEvent.KEYCODE_DPAD_CENTER;
            case "back": return KeyEvent.KEYCODE_BACK;
            default: return 0;
        }
    }

    /** One of those steps here; false: not one. */
    boolean step(String step) {
        int code = stepKey(step);
        if (step.startsWith("type ")) setText(step.substring(5));
        else if (code == 0) return false;
        else {
            onKey(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            if (step.equals("hold")) postDelayed(() -> onKey(new KeyEvent(KeyEvent.ACTION_UP, code)), 700);
            else onKey(new KeyEvent(KeyEvent.ACTION_UP, code));
        }
        return true;
    }

    /** A step for the one that's open over a screen, and what it says then. */
    static boolean stepOpen(String step) {
        return open != null && open.step(step);
    }

    static String saidOpen() {
        return open == null ? null : open.said();
    }

    /** What has the focus and what's typed, for those checks. */
    String said() {
        return zone + " " + plan.key() + " [" + plan.text + "]";
    }

    /** One over the screen it's asked from: `done` gets the text, or nothing when it's left with Back. */
    static void ask(Activity a, String title, String note, String hint, String action, String initial, Consumer<String> done) {
        show(new TypeView(a, title, note, hint, action, initial) {
            @Override void done(String text) {
                close();
                done.accept(text);
            }
        });
    }

    /** `view` over the screen of its activity, until it's left or closes itself. */
    static void show(TypeView view) {
        Dialog dialog = view.dialog = new Dialog(view.activity, R.style.FreeMyTV_Drawer);
        Bitmap home = view.activity instanceof SettingsActivity ? SettingsActivity.backdrop() : null;
        if (home != null) view.over(home.copy(Bitmap.Config.ARGB_8888, true));   // Settings covers only the right: the home screen under it
        else ScreenBlur.capture(view.activity, view.main, view::over);
        dialog.setOnKeyListener((d, code, e) -> view.onKey(e));
        dialog.setOnDismissListener(d -> {
            if (asking == d) {
                asking = null;
                open = null;
            }
            view.release();
        });
        asking = dialog;
        open = view;
        dialog.setContentView(view);
        dialog.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        dialog.show();
    }

    // MARK: - What a page does with it

    /** The text is another one now. */
    void changed() {}

    /** The last key. */
    void done(String text) {}

    /** Back. */
    void leave() { close(); }

    final void close() {
        if (dialog != null) dialog.dismiss();
    }

    void sideItems(List<Integer> out) {}
    int sideFocused() { return -1; }
    void sideFocus(int id) {}
    boolean sideBox(int id, RectF out) { return false; }
    String sideText(int id) { return ""; }
    /** An arrow or OK (0, 0) in one of the page's own zones. */
    void sidePress(int dx, int dy) {}
    /** Holding OK does something in the page's zone: then OK acts when it's let go. */
    boolean sideHolds() { return false; }
    void sideHold() {}
    /** An arrow leaves the keys to the right or down; false: nothing there. */
    boolean sideEnter(int dx, int dy) { return false; }

    /** What's beside the keys; true while something of it moves. */
    boolean drawSide(Canvas c, float dt) {
        c.save();
        c.translate(SIDE_X * k, KEYS_Y * k);
        side.draw(c);
        c.restore();
        return false;
    }

    // MARK: - Layout

    private void lay() {
        for (int i = 0; i < keys.length; i++) keys[i] = new RectF();
        for (int i = 0; i < KeyPlan.SPACE; i++) {
            float x = LEFT + SIDE + GAP + i % KeyPlan.ACROSS * (KEY + GAP), y = KEYS_Y + i / KeyPlan.ACROSS * (TALL + GAP);
            keys[i].set(x * k, y * k, (x + KEY) * k, (y + TALL) * k);
        }
        float right = LEFT + WIDE - SIDE, low = KEYS_Y + 6 * (TALL + GAP), half = 3 * (TALL + GAP) - GAP;
        key(KeyPlan.SPACE, LEFT, KEYS_Y, SIDE, 6 * (TALL + GAP) - GAP);
        key(KeyPlan.DELETE, right, KEYS_Y, SIDE, half);
        key(KeyPlan.SHIFT, right, KEYS_Y + half + GAP, SIDE, half);
        key(KeyPlan.SWAP, LEFT, low, SIDE + GAP + KEY, TALL);
        key(KeyPlan.CLEAR, LEFT + SIDE + KEY + 2 * GAP, low, 2 * KEY + GAP, TALL);
        float last = LEFT + SIDE + 3 * KEY + 4 * GAP;
        key(KeyPlan.DONE, last, low, LEFT + WIDE - last, TALL);
        field.set(LEFT * k, FIELD_Y * k, 1656 * k, (FIELD_Y + FIELD_H) * k);
        for (int i = 0; i < 2; i++) rounds[i].set((1672 + 96 * i) * k, FIELD_Y * k, (1752 + 96 * i) * k, (FIELD_Y + FIELD_H) * k);
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(title);
        b.setSpan(new android.text.style.RelativeSizeSpan(1.5f), 0, b.length(), 0);
        b.setSpan(new android.text.style.ForegroundColorSpan(WHITE), 0, b.length(), 0);
        if (note != null) b.append("\n\n").append(note);
        side = lines(b);
        for (String s : new String[] {"space", "backspace", "shift", "capslock"}) Symbols.warm(getContext(), s, 44 * k);
        for (String s : new String[] {"keyboard", "qr"}) Symbols.warm(getContext(), s, 36 * k);
    }

    private void key(int i, float x, float y, float w, float h) {
        keys[i].set(x * k, y * k, (x + w) * k, (y + h) * k);
    }

    StaticLayout lines(CharSequence s) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), noteP, Math.round((RIGHT - SIDE_X) * k)).setLineSpacing(0, 1.2f)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build();
    }

    /** What was on the screen, blurred: it goes behind, under All Apps' glass (grey by day, dark at night, Accent tint). Null: none, plain. */
    void over(Bitmap blurred) {
        if (released) return;
        if (blurred != null) {
            look.glass(new Canvas(blurred), new RectF(0, 0, blurred.getWidth(), blurred.getHeight()), 0, new Paint(Paint.DITHER_FLAG),
                    night ? 0x9E0B0B0D : 0x8A48484E, 1, 0, blurred.getWidth());
        }
        background = blurred;
        backIn.target = 1;
        invalidate();
    }

    // MARK: - Drawing

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        boolean moving = backIn.step(dt);
        c.drawColor(Ui.alpha(night ? 0xFF0B0B0D : 0xFF48484E, Ui.clamp(backIn.value)));   // until the blur is there, the screen under it shows
        if (background != null) {
            plain.setAlpha(Math.round(255 * Ui.clamp(backIn.value)));
            at.set(0, 0, getWidth(), getHeight());
            c.drawBitmap(background, null, at, plain);
            plain.setAlpha(255);
        }
        look.sweep.begin();
        if (!placed) {
            pill.place(keys[plan.key()]);
            roundPill.place(rounds[button]);
        } else {
            moving |= pill.step(keys[plan.key()]) | roundPill.step(rounds[button]);
        }
        placed = true;
        moving |= drawField(c, dt);
        drawRounds(c);
        drawKeys(c);
        if (plan.pad != 0) drawPad(c);
        if (qr != null || phoneError != null) drawPhone(c);
        else moving |= drawSide(c, dt);
        look.sweep.end();
        moving |= look.sweep.moving;
        lastFrame = moving ? now : 0;
        if (moving) postInvalidateOnAnimation();
    }

    private boolean drawField(Canvas c, float dt) {
        float r = field.height() / 2;
        fill.setColor(0x24FFFFFF);
        c.drawRoundRect(field, r, r, fill);
        line.setStrokeWidth(3 * k);
        look.ring(c, field, r, line, 0xB3FFFFFF, 0.8f, true);
        if (box != null) return false;   // the TV's keyboard types in it
        String text = plan.text;
        float left = field.left + 40 * k, room = field.width() - 90 * k, wide = fieldP.measureText(text), base = field.centerY() + Ui.halfCap(fieldP);
        fieldP.setColor(text.isEmpty() ? 0x80FFFFFF : WHITE);
        float shift = Math.min(0, room - wide);   // the end always shows
        c.save();
        c.clipRect(field.left + 30 * k, field.top, field.right - 30 * k, field.bottom);
        c.drawText(text.isEmpty() ? hint : text, left + shift + (text.isEmpty() ? 14 * k : 0), base, fieldP);
        caret.target = left + shift + wide + 5 * k;
        if (caret.value == 0) caret.snap(caret.target);
        boolean moving = caret.step(dt);
        at.set(caret.value, field.top + 20 * k, caret.value + 3 * k, field.bottom - 20 * k);
        look.pill(c, at, 1.5f * k, fill, WHITE, 1);
        c.restore();
        return moving;
    }

    private void drawRounds(Canvas c) {
        for (int i = 0; i < 2; i++) {
            RectF r = rounds[i];
            fill.setColor(i == 1 && qr != null ? 0x4DFFFFFF : 0x24FFFFFF);
            c.drawOval(r, fill);
        }
        if (zone == BUTTONS) look.pill(c, roundPill.at, roundPill.at.height() / 2, fill, WHITE, 1);
        for (int i = 0; i < 2; i++) {
            RectF r = rounds[i];
            Symbols.draw(getContext(), c, i == 0 ? "keyboard" : "qr", r.centerX(), r.centerY(), 36 * k, zone == BUTTONS && roundPill.covers(r) > 0.5f ? INK : WHITE);
        }
    }

    /** The light shade of the accent: the numbers and the last key, as in Z-Tube; white with Accent color Off. */
    private int light() {
        return look.light(WHITE);
    }

    private void drawKeys(Canvas c) {
        if (facesSymbols != plan.symbols || facesShift != plan.shift) {
            for (int i = 0; i < faces.length; i++) faces[i] = String.valueOf(plan.face(i));
            facesSymbols = plan.symbols;
            facesShift = plan.shift;
        }
        float r = ROUND * k;
        boolean on = zone == KEYS;
        if (on) look.pill(c, pill.at, r, fill, WHITE, 1);
        fill.setColor(0x1FFFFFFF);
        line.setStrokeWidth(2 * k);
        line.setColor(0x1FFFFFFF);
        for (RectF key : keys) c.drawRoundRect(key, r, r, fill);
        for (int i = 0; i < keys.length; i++) {
            if (i == KeyPlan.DONE || i == KeyPlan.SHIFT && plan.shift != 0) line.setColor(Ui.alpha(light(), 0.6f));
            c.drawRoundRect(keys[i], r, r, line);
            line.setColor(0x1FFFFFFF);
        }
        for (int i = 0; i < keys.length; i++) {
            RectF key = keys[i];
            boolean lit = on && pill.covers(key) > 0.5f;
            boolean coloured = i < KeyPlan.SPACE ? Character.isDigit(faces[i].charAt(0)) : i == KeyPlan.DONE || i == KeyPlan.SHIFT && plan.shift != 0;
            face(c, i < KeyPlan.SPACE ? faces[i] : null, i, key, lit ? INK : coloured ? light() : WHITE);
        }
        c.drawText(holdHint(), LEFT * k, (KEYS_END + 38) * k, smallP);
    }

    private String fitted;

    private String holdHint() {
        if (fitted == null) {
            fitted = TextUtils.ellipsize(Ui.tr("Hold OK on a letter:  ← Delete  → Space  ↑ Capital  ↓ Numbers"), smallP, WIDE * k, TextUtils.TruncateAt.END).toString();
        }
        return fitted;
    }

    /** A key's letter, word or icon. */
    private void face(Canvas c, String letter, int key, RectF r, int ink) {
        String icon = key == KeyPlan.SPACE ? "space" : key == KeyPlan.DELETE ? "backspace" : key == KeyPlan.SHIFT ? plan.shift == 2 ? "capslock" : "shift" : null;
        if (icon != null) {
            Symbols.draw(getContext(), c, icon, r.centerX(), r.centerY(), 44 * k, ink);
            return;
        }
        if (letter == null) letter = key == KeyPlan.SWAP ? plan.symbols ? "ABC" : "!#?" : key == KeyPlan.CLEAR ? Ui.tr("Clear") : action;
        keyP.setColor(ink);
        float room = r.width() - 20 * k, wide = keyP.measureText(letter);
        if (wide > room) keyP.setTextSize(32 * k * room / wide);
        c.drawText(letter, r.centerX(), r.centerY() + Ui.halfCap(keyP), keyP);
        if (wide > room) keyP.setTextSize(32 * k);
    }

    /** The pad: its middle on the letter, or as near as it stays inside the keyboard. */
    private void drawPad(Canvas c) {
        boolean more = plan.extra >= 0;
        float w = more ? KEY * KeyPlan.EXTRAS_ACROSS + GAP * (KeyPlan.EXTRAS_ACROSS + 1) : SIDE * 3 + GAP * 4, h = more ? TALL * 4 + GAP * 5 : TALL * 3 + GAP * 4;
        RectF key = keys[plan.key()];
        float x = Math.max(LEFT * k, Math.min((LEFT + WIDE - w) * k, key.centerX() - w * k / 2));
        float y = Math.max(KEYS_Y * k, Math.min((KEYS_END - h) * k, key.centerY() - h * k / 2));
        padAt.set(x, y, x + w * k, y + h * k);
        fill.setColor(0xF52A2A2F);
        c.drawRoundRect(padAt, 28 * k, 28 * k, fill);
        line.setStrokeWidth(2 * k);
        line.setColor(0x40FFFFFF);
        c.drawRoundRect(padAt, 28 * k, 28 * k, line);
        float r = ROUND * k;
        if (more) {
            for (int i = 0; i < extras.length; i++) {
                float px = x + (GAP + i % KeyPlan.EXTRAS_ACROSS * (KEY + GAP)) * k, py = y + (GAP + i / KeyPlan.EXTRAS_ACROSS * (TALL + GAP)) * k;
                at.set(px, py, px + KEY * k, py + TALL * k);
                plate(c, r, i == plan.extra);
                face(c, extras[i], -1, at, i == plan.extra ? INK : i < 10 ? light() : WHITE);
            }
            return;
        }
        for (int i = 0; i < 5; i++) {   // up, left, the letter, right, down
            if (i == 0 && plan.other() == 0) continue;
            float px = x + (GAP + (i == 1 ? 0 : i == 3 ? 2 : 1) * (SIDE + GAP)) * k, py = y + (GAP + (i == 0 ? 0 : i == 4 ? 2 : 1) * (TALL + GAP)) * k;
            at.set(px, py, px + SIDE * k, py + TALL * k);
            plate(c, r, i == 2);
            face(c, i == 0 ? String.valueOf(plan.other()) : i == 2 ? String.valueOf(plan.pad) : i == 4 ? "12?" : null,
                    i == 1 ? KeyPlan.DELETE : i == 3 ? KeyPlan.SPACE : -1, at, i == 2 ? INK : WHITE);
        }
    }

    private void plate(Canvas c, float r, boolean on) {
        if (on) {
            look.pill(c, at, r, fill, WHITE, 1);
            return;
        }
        fill.setColor(0x1FFFFFFF);
        c.drawRoundRect(at, r, r, fill);
    }

    private void drawPhone(Canvas c) {
        float x = SIDE_X * k, y = KEYS_Y * k;
        if (qr != null) {
            int n = qr.getWidth();
            float wide = Math.max(1, (int) (420 * k / n)) * n;   // whole pixels per module
            at.set(x, y, x + wide, y + wide);
            c.drawBitmap(qr, null, at, crisp);
            y += wide + 30 * k;
        }
        if (phoneText == null) return;
        c.save();
        c.translate(x, y);
        phoneText.draw(c);
        c.restore();
    }

    // MARK: - Keys

    /** True: used up here. */
    boolean onKey(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN, first = e.getRepeatCount() == 0;
        if (box != null) {   // the TV's keyboard has the keys; its own Back closes it first
            if (code != KeyEvent.KEYCODE_BACK && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (down) endBox();
            return true;
        }
        click.key(e);
        if (spent == code) {
            if (!down) spent = 0;
            if (!down || !first) return true;
            spent = 0;
        }
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        int dx = code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 0;
        int dy = code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 0;
        if (code == KeyEvent.KEYCODE_BACK) {
            if (down && first) back();
            return true;
        }
        if (!ok && dx == 0 && dy == 0) return down && typed(e);
        if (plan.pad != 0) {
            // The OK still held from opening it does nothing; a held arrow only moves among the numbers.
            if (!down || !first && (ok || plan.extra < 0 || pace.tooSoon(e))) return true;
            padPress(dx, dy, code);
            return true;
        }
        if (!ok) {
            if (down && !pace.tooSoon(e)) arrow(dx, dy);
            return true;
        }
        if (down && first) {
            okDown = spoken.keyClick();
            if (!okDown) return true;
            okZone = zone;
            if (holdable()) main.postDelayed(hold, HOLD_MS);   // typed when it's let go, or held
            else ok();
        } else if (!down) {
            main.removeCallbacks(hold);
            if (okDown && !e.isCanceled() && zone == okZone && holdable()) ok();
            okDown = false;
        }
        return true;
    }

    /** A real keyboard's key, or one from a remote app on a phone. */
    private boolean typed(KeyEvent e) {
        int c = e.getUnicodeChar();
        if (e.getKeyCode() == KeyEvent.KEYCODE_DEL) plan.delete();
        else if (c >= ' ' && c <= 0xFFFF && (c & KeyCharacterMap.COMBINING_ACCENT) == 0) plan.type((char) c);
        else return false;
        plan.closePad();
        textChanged();
        return true;
    }

    private boolean holdable() {
        return zone == KEYS ? holds(plan.key()) : zone >= SIDE_ZONE && sideHolds();
    }

    private static boolean holds(int key) {
        return key < KeyPlan.SPACE || key == KeyPlan.DELETE;
    }

    private void hold() {
        boolean moved = okDown && zone != okZone;
        okDown = false;
        if (moved) return;
        if (zone >= SIDE_ZONE && sideHolds()) {
            sideHold();
            return;
        }
        if (zone != KEYS || !plan.hold()) return;
        click.open();
        if (plan.pad == 0) textChanged();
        spoken.focusMoved();
        invalidate();
    }

    private void padPress(int dx, int dy, int code) {
        boolean page = plan.extra < 0;
        int did = plan.padPress(dx, dy);
        if (did == KeyPlan.NONE) return;
        if (did == KeyPlan.TYPED || page) spent = code;
        if (did == KeyPlan.TYPED) {
            click.open();
            textChanged();
        } else {
            click.move();
        }
        spoken.focusMoved();
        invalidate();
    }

    private void arrow(int dx, int dy) {
        if (zone >= SIDE_ZONE) {
            sidePress(dx, dy);
        } else if (zone == BUTTONS) {
            if (dy > 0) toKeys();
            else if (dx != 0 && button + dx >= 0 && button + dx < 2) focusOn(ID_BUTTONS + button + dx);
        } else if (plan.step(dx, dy)) {
            moved();
        } else if (dy < 0) {
            toButtons();
        } else if (dx > 0 || dy > 0) {
            if (qr == null) sideEnter(dx, dy);
        }
        invalidate();
    }

    void toKeys() {
        zone = KEYS;
        pill.place(keys[plan.key()]);
        moved();
    }

    void toButtons() {
        zone = BUTTONS;
        roundPill.place(rounds[button]);
        moved();
    }

    void moved() {
        click.move();
        spoken.focusMoved();
        invalidate();
    }

    private void ok() {
        if (zone >= SIDE_ZONE) {
            sidePress(0, 0);
        } else if (zone == BUTTONS) {
            click.open();
            if (button == 0) startBox();
            else if (qr != null || phoneError != null) hideCode();
            else startPhone();
        } else if (plan.pad != 0) {
            padPress(0, 0, 0);
        } else {
            click.open();
            if (plan.key() == KeyPlan.DONE) {
                done(plan.text);
                return;
            }
            String was = plan.text;
            plan.press(SystemClock.uptimeMillis());
            if (!was.equals(plan.text)) textChanged();
            else spoken.focusMoved();
        }
        invalidate();
    }

    private void back() {
        if (plan.pad != 0) {
            plan.closePad();
            click.back();
            spoken.focusMoved();
        } else if (qr != null || phoneError != null) {
            hideCode();
            click.back();
        } else {
            click.back();
            leave();
        }
        invalidate();
    }

    /** The whole text at once (a recent search, the phone). */
    void setText(String s) {
        plan.set(s);
        textChanged();
    }

    private void textChanged() {
        changed();
        spoken.focusMoved();
        invalidate();
    }

    // MARK: - The TV's own keyboard

    private void startBox() {
        stopPhone();   // one place to type at a time: the box wouldn't show what the phone sends
        box = new EditText(activity) {
            @Override public boolean onKeyPreIme(int code, KeyEvent e) {
                if (code != KeyEvent.KEYCODE_BACK) return super.onKeyPreIme(code, e);
                if (e.getAction() == KeyEvent.ACTION_UP) endBox();
                return true;
            }
        };
        box.setSingleLine(true);
        box.setBackground(null);
        box.setPadding(Math.round(40 * k), 0, Math.round(40 * k), 0);
        box.setTextColor(WHITE);
        box.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 32 * k);
        box.setTypeface(fieldP.getTypeface());
        box.setHint(hint);
        box.setHintTextColor(0x80FFFFFF);
        box.setFilters(new InputFilter[] {new InputFilter.LengthFilter(KeyPlan.MAX)});
        box.setImeOptions(EditorInfo.IME_ACTION_DONE);
        box.setText(plan.text);
        box.setSelection(box.length());
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                plan.set(s.toString());
                changed();
            }
        });
        box.setOnEditorActionListener((v, id, e) -> {
            endBox();
            done(plan.text);
            return true;
        });
        LayoutParams p = new LayoutParams(Math.round(field.width()), Math.round(field.height()));
        p.leftMargin = Math.round(field.left);
        p.topMargin = Math.round(field.top);
        addView(box, p);
        box.requestFocus();
        box.post(() -> {
            if (box != null) keyboard().showSoftInput(box, 0);
        });
    }

    private InputMethodManager keyboard() {
        return getContext().getSystemService(InputMethodManager.class);
    }

    private void endBox() {
        EditText was = box;
        if (was == null) return;
        box = null;
        keyboard().hideSoftInputFromWindow(getWindowToken(), 0);
        post(() -> removeView(was));   // it may be handling the key that closed it
        requestFocus();
        toKeys();
    }

    // MARK: - Typing on a phone

    private void startPhone() {
        InetAddress lan = KeyPage.lanAddress(getContext());
        String say;
        try {
            if (lan == null) {
                say = phoneError = Ui.tr("The TV isn't on a network.");
            } else {
                if (phone != null) phone.close();   // a new code each time: the last one's page may be about to end
                final TypePage[] mine = new TypePage[1];   // what an older page still says is dropped
                phone = mine[0] = new TypePage(lan, title, action, plan.text, new TypePage.Listener() {
                    @Override public void typed(String text, boolean done) {
                        main.post(() -> {
                            if (released || phone == null || phone != mine[0]) return;
                            hideCode();   // the phone is there: what's beside the keys shows again, and it can go on typing
                            plan.closePad();
                            if (!text.equals(plan.text)) setText(text);
                            if (done) done(plan.text);
                        });
                    }
                    @Override public void ended() {
                        main.post(() -> {
                            if (phone == mine[0]) stopPhone();
                        });
                    }
                });
                qr = SettingsActivity.SettingsView.qrBitmap(Qr.encode(phone.url));
                say = Ui.tr("On the same Wi-Fi, point your phone's camera at the code. What you type there shows here.");
                activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (java.io.IOException | RuntimeException e) {
            stopPhone();
            say = phoneError = Ui.trf("Error: {error}.", "error", String.valueOf(e.getMessage()));
        }
        phoneText = lines(say);
        if (zone >= SIDE_ZONE) toKeys();
        spoken.readAgain();
        invalidate();
    }

    void stopPhone() {
        if (phone != null) phone.close();
        phone = null;
        hideCode();
    }

    private void hideCode() {
        if (qr == null && phoneError == null) return;
        qr = null;
        phoneError = null;
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        spoken.readAgain();
        invalidate();
    }

    void release() {
        if (released) return;
        released = true;
        stopPhone();
        main.removeCallbacksAndMessages(null);
        click.release();
    }

    /** The screen under it is gone (or this one is): nothing of it stays open. */
    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        release();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE && phone != null) stopPhone();
    }

    // MARK: - TalkBack, pointer

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return spoken;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        spoken.readAgain();
    }

    void focusOn(int id) {
        if (id >= ID_SIDE) {
            sideFocus(id);
            return;
        }
        if (id >= 1 && id <= KeyPlan.COUNT) {
            if (zone != KEYS) pill.place(keys[id - 1]);
            zone = KEYS;
            plan.land(id - 1);
        } else if (id == ID_BUTTONS || id == ID_BUTTONS + 1) {
            if (zone != BUTTONS) roundPill.place(rounds[id - ID_BUTTONS]);
            zone = BUTTONS;
            button = id - ID_BUTTONS;
        } else {
            return;
        }
        moved();
    }

    private boolean boxOf(int id, RectF out) {
        if (id >= ID_SIDE) return qr == null && sideBox(id, out);
        if (id == ID_PAD) out.set(padAt);
        else if (id == ID_TEXT) out.set(field);
        else if (id >= ID_BUTTONS) out.set(rounds[id - ID_BUTTONS]);
        else out.set(keys[id - 1]);
        return true;
    }

    private String spokenText(int id) {
        if (id >= ID_SIDE) return sideText(id);
        if (id == ID_PAD) return plan.extra >= 0 ? extras[plan.extra] : plan.pad + ". " + Ui.tr("Hold OK on a letter:  ← Delete  → Space  ↑ Capital  ↓ Numbers");
        if (id == ID_TEXT) return plan.text.isEmpty() ? hint : plan.text;
        if (id == ID_BUTTONS) return Ui.tr("The TV's own keyboard");
        if (id == ID_BUTTONS + 1) return Ui.tr("Type on your phone");
        switch (id - 1) {
            case KeyPlan.SPACE: return Ui.tr("Space");
            case KeyPlan.DELETE: return Ui.tr("Delete");
            case KeyPlan.SHIFT: return plan.shift == 0 ? Ui.tr("Capitals") : Ui.tr("Capitals, on");
            case KeyPlan.SWAP: return plan.symbols ? "ABC" : "!#?";
            case KeyPlan.CLEAR: return Ui.tr("Clear");
            case KeyPlan.DONE: return action;
            default: return String.valueOf(plan.face(id - 1));
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchX = e.getX();
            touchY = e.getY();
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP && Math.hypot(e.getX() - touchX, e.getY() - touchY) < 24 * k) {
            if (plan.pad != 0) {
                back();
                return true;
            }
            List<Integer> ids = new java.util.ArrayList<>();
            sideItems(ids);
            ids.add(ID_BUTTONS);
            ids.add(ID_BUTTONS + 1);
            for (int i = 1; i <= KeyPlan.COUNT; i++) ids.add(i);
            for (int id : ids) {
                if (!boxOf(id, at) || !at.contains(touchX, touchY)) continue;
                focusOn(id);
                ok();
                break;
            }
        }
        return true;
    }
}
