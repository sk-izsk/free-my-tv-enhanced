package io.freemytv;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeProvider;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * [custom] The home screen's Open with menu (HomeView.drawMenu), for a card held on another page (Search): same place, glass
 * and sizes. A dialog of its own, so the keys and TalkBack are only its.
 */
final class PlayMenu extends View {
    private static final float WIDTH = 720, PAD = 44, INSET = 16, ROW = 76, STEP = 80, ROUND = 36, ROWS_Y = PAD + 34 + 38 + 32;

    private final Dialog dialog;
    private final IntConsumer picked;
    private final float k;
    private final boolean night;
    private final String title;
    private final String[] rows;
    private final Click click;
    private final Spoken spoken;
    private final AccentPaint look = new AccentPaint();
    private final Shadows shadows = new Shadows();
    private final Glide.Pace pace = new Glide.Pace();
    private final Spring in = new Spring(0.26f, 0.86f, 0), at = new Spring(0.24f, 1, 0);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), frost = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG),
            shadow = new Paint(Paint.ANTI_ALIAS_FLAG), sheen = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titleP, subP, rowP;
    private final RectF panel = new RectF(), box = new RectF();
    private boolean frosted, okDown;
    private int index;
    private long lastFrame;

    /** `picked` gets the app's place in the list; Cancel and Back only close it. */
    static Dialog show(Activity a, String title, List<String[]> apps, IntConsumer picked) {
        Dialog dialog = new Dialog(a, R.style.FreeMyTV_Drawer);
        PlayMenu view = new PlayMenu(a, dialog, title, apps, picked);
        ScreenBlur.capture(a, new Handler(Looper.getMainLooper()), view::over);
        dialog.setOnKeyListener((d, code, e) -> view.onKey(e));
        dialog.setOnDismissListener(d -> view.click.release());
        dialog.setContentView(view);
        dialog.getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        dialog.show();
        return dialog;
    }

    private PlayMenu(Activity a, Dialog dialog, String name, List<String[]> apps, IntConsumer picked) {
        super(a);
        this.dialog = dialog;
        this.picked = picked;
        k = getResources().getDisplayMetrics().widthPixels / 1920f;
        night = HomeData.get(a).isNight(System.currentTimeMillis());
        click = new Click(a);
        look.read();
        titleP = new TextPaint(Ui.text(Ui.semibold, 34 * k, 0xFFFFFFFF));
        subP = new TextPaint(Ui.text(Ui.medium, 25 * k, 0x94FFFFFF));
        rowP = new TextPaint(Ui.text(Ui.medium, 30 * k, 0xFFFFFFFF));
        title = fit(name, titleP);
        rows = new String[apps.size() + 1];
        for (int i = 0; i < apps.size(); i++) rows[i] = fit(apps.get(i)[1], rowP);
        rows[apps.size()] = Ui.tr("Cancel");
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(1.5f * k);
        setFocusable(true);
        spoken = new Spoken(this, new Spoken.Source() {
            @Override public void items(List<Integer> out) { for (int i = 0; i < rows.length; i++) out.add(1 + i); }
            @Override public String text(int id) { return id == 1 ? title + ", " + Ui.tr("Open with") + ": " + rows[0] : rows[id - 1]; }
            @Override public boolean bounds(int id, Rect out) {
                row(id - 1, box);
                box.round(out);
                return true;
            }
            @Override public int focused() { return 1 + index; }
            @Override public void focus(int id) { move(id - 1 - index); }
            @Override public void click(int id) { pick(); }
        });
    }

    private String fit(String s, TextPaint p) {
        return TextUtils.ellipsize(s, p, (WIDTH - 2 * PAD) * k, TextUtils.TruncateAt.END).toString();
    }

    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() {
        return spoken;
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        float high = (ROWS_Y + (rows.length - 1) * STEP + ROW + INSET) * k, left = (w - WIDTH * k) / 2, top = (h - high) / 2;
        panel.set(left, top, left + WIDTH * k, top + high);
        sheen.setShader(new LinearGradient(0, top, 0, top + 220 * k, night ? 0x1FFFFFFF : 0x29FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        rim.setShader(new LinearGradient(0, top, 0, top + high, 0x52FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
    }

    private void row(int i, RectF out) {
        float y = panel.top + (ROWS_Y + i * STEP) * k;
        out.set(panel.left + INSET * k, y, panel.right - INSET * k, y + ROW * k);
    }

    /** The page behind, blurred: the menu waits for it (a frame or two), or comes without (null). */
    private void over(Bitmap b) {
        if (b != null) {
            BitmapShader s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(getResources().getDisplayMetrics().widthPixels / (float) b.getWidth(), getResources().getDisplayMetrics().heightPixels / (float) b.getHeight());
            s.setLocalMatrix(m);
            frost.setShader(s);
            frosted = true;
        }
        in.target = 1;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        boolean moving = in.step(dt) | at.step(dt);
        float v = in.value, a = Ui.clamp(v);
        if (a > 0.004f) {
            c.drawColor(Ui.alpha(night ? 0x50000000 : 0x28000000, a));
            float s = 0.92f + 0.08f * v, r = ROUND * k;
            look.sweep.begin();
            c.save();
            c.scale(s, s, panel.centerX(), panel.centerY());
            box.set(panel);
            box.offset(0, 18 * k);
            shadow.setColor(Ui.alpha(0xFF000000, (night ? 0.5f : 0.22f) * a));
            shadows.draw(c, box, r, 30 * k, shadow);
            if (frosted) {
                frost.setAlpha(Math.round(255 * a));
                c.drawRoundRect(panel, r, r, frost);
            }
            look.glass(c, panel, r, fill, frosted ? night ? 0x9E0B0B0D : 0x8A48484E : night ? 0xEC1C1C1E : 0xEC5A5A62, a, panel.left, panel.right);
            sheen.setAlpha(Math.round(255 * a));
            c.drawRoundRect(panel, r, r, sheen);
            box.set(panel);
            box.inset(k, k);
            rim.setAlpha(Math.round(255 * a));
            c.drawRoundRect(box, r, r, rim);
            float x = panel.left + PAD * k, y = panel.top + (PAD + 34) * k;
            titleP.setColor(Ui.alpha(0xFFFFFFFF, a));
            c.drawText(title, x, y, titleP);
            subP.setColor(Ui.alpha(0x94FFFFFF, a));
            c.drawText(Ui.tr("Open with"), x, y + 38 * k, subP);
            float rowR = (ROUND - INSET) * k;
            row(0, box);
            box.offset(0, (at.value * STEP + 8) * k);
            shadow.setColor(Ui.alpha(0x66000000, a));
            shadows.draw(c, box, rowR, 18 * k, shadow);
            box.offset(0, -8 * k);
            look.pill(c, box, rowR, fill, 0xFFFFFFFF, a);
            look.glow(c, box, rowR, 1 + index);
            for (int i = 0; i < rows.length; i++) {
                row(i, box);
                rowP.setColor(Ui.alpha(Accent.mix(0xFFFFFFFF, TypeView.INK, Ui.clamp(1 - Math.abs(at.value - i))), a));
                c.drawText(rows[i], box.left + 28 * k, box.centerY() + Ui.halfCap(rowP), rowP);
            }
            c.restore();
            look.sweep.end();
            moving |= look.sweep.moving;
        }
        lastFrame = moving ? now : 0;
        if (moving) postInvalidateOnAnimation();
    }

    private boolean onKey(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN, first = e.getRepeatCount() == 0;
        click.key(e);
        if (code == KeyEvent.KEYCODE_BACK) {
            if (down && first) {
                click.back();
                dialog.dismiss();
            }
        } else if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (down && !pace.tooSoon(e)) move(code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
        } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            // The OK still held from opening it: neither its repeats nor its release pick anything.
            if (down && first) okDown = true;
            else if (!down) {
                if (okDown && !e.isCanceled() && spoken.keyClick()) pick();
                okDown = false;
            }
        } else {
            return code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        }
        return true;
    }

    private void move(int by) {
        int to = Math.max(0, Math.min(rows.length - 1, index + by));
        if (to == index) return;
        index = to;
        at.target = to;
        click.move();
        spoken.focusMoved();
        invalidate();
    }

    private void pick() {
        boolean cancel = index == rows.length - 1;
        if (cancel) click.back();
        else click.open();
        dialog.dismiss();
        if (!cancel) picked.accept(index);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
        if (!panel.contains(e.getX(), e.getY())) dialog.dismiss();
        for (int i = 0; i < rows.length; i++) {
            row(i, box);
            if (!box.contains(e.getX(), e.getY())) continue;
            move(i - index);
            pick();
            break;
        }
        return true;
    }
}
