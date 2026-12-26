package io.freemytv;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * [custom] Settings' search: our keyboard at the left; at the right every setting, and as you type the ones that fit
 * (Fuzzy.find), each with where it is and what it's set to. OK goes to the setting on its own page.
 */
final class SettingsSearch extends TypeView {
    static final class Row {
        final String icon, name, place, value, also;
        final Runnable go;

        Row(String icon, String name, String place, String value, String also, Runnable go) {
            this.icon = icon;
            this.name = name;
            this.place = place;
            this.value = value;
            this.also = also + " " + place;
            this.go = go;
        }
    }

    private static final int LIST = SIDE_ZONE, SEEN = 8;
    private static final float LIST_Y = 236, ROW_H = 88, STEP = 96, MOST_VALUE = 300;

    private final List<Row> all;
    private final String[] names, also;
    private final List<Row> found = new ArrayList<>();
    private final List<String[]> texts = new ArrayList<>();   // name, place, value, cut to fit
    private String heading;
    private int index, top;
    private final Glide pill = new Glide(Glide.SNAP, 140);
    private final Spring scroll = new Spring(0.2f, 1, 0);
    private final TextPaint nameP, placeP, valueP;
    private final RectF row = new RectF();

    SettingsSearch(Activity a, List<Row> all) {
        super(a, Ui.tr("Search"), null, Ui.tr("Search settings"), Ui.tr("Search"), "");
        this.all = all;
        names = new String[all.size()];
        also = new String[all.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = all.get(i).name;
            also[i] = all.get(i).also;
        }
        nameP = new TextPaint(Ui.text(Ui.medium, 28 * k, WHITE));
        placeP = new TextPaint(Ui.text(Ui.regular, 21 * k, WHITE));
        valueP = new TextPaint(Ui.text(Ui.regular, 26 * k, WHITE));
        valueP.setTextAlign(TextPaint.Align.RIGHT);
        changed();
    }

    @Override void changed() {
        String q = plan.text.trim();
        found.clear();
        if (q.isEmpty()) found.addAll(all);
        else for (int i : Fuzzy.find(q, names, also)) found.add(all.get(i));
        texts.clear();
        for (Row r : found) {
            String value = cut(r.value, valueP, MOST_VALUE * k);
            float room = (RIGHT - SIDE_X - 76 - 30 - 24) * k - valueP.measureText(value);
            texts.add(new String[] {cut(r.name, nameP, room), cut(r.place, placeP, room), value});
        }
        heading = cut(q.isEmpty() ? Ui.tr("Settings") : found.isEmpty() ? Ui.trf("Nothing found for {word}.", "word", q)
                : Ui.trf("Results for {word}", "word", q),
                headP, (RIGHT - SIDE_X) * k);
        index = top = 0;
        scroll.snap(0);
        if (zone == LIST) toKeys();   // typed on the phone meanwhile
        spoken.readAgain();
        invalidate();
    }

    private static String cut(String s, TextPaint p, float width) {
        return TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString();
    }

    @Override void done(String text) {
        if (!text.trim().isEmpty()) sideEnter(1, 0);
    }

    // MARK: - Drawing

    @Override boolean drawSide(Canvas c, float dt) {
        c.drawText(heading, SIDE_X * k, 212 * k, headP);
        scroll.target = top * STEP;
        boolean moving = scroll.step(dt);
        c.save();
        c.clipRect(0, LIST_Y * k, getWidth(), (LIST_Y + SEEN * STEP) * k);
        c.translate(0, -scroll.value * k);
        float r = 18 * k;
        int from = Math.max(0, (int) (scroll.value / STEP)), end = Math.min(found.size(), from + SEEN + 2);
        fill.setColor(0x14FFFFFF);
        for (int i = from; i < end; i++) {
            box(i, row);
            c.drawRoundRect(row, r, r, fill);
        }
        if (zone == LIST) {
            box(index, row);
            moving |= pill.step(row);
            look.pill(c, pill.at, r, fill, WHITE, 1);
        }
        for (int i = from; i < end; i++) {
            box(i, row);
            boolean lit = zone == LIST && pill.covers(row) > 0.5f;
            String[] t = texts.get(i);
            float x = row.left + 76 * k;
            Symbols.draw(getContext(), c, found.get(i).icon, row.left + 39 * k, row.centerY(), 30 * k, lit ? INK : WHITE);
            nameP.setColor(lit ? INK : WHITE);
            c.drawText(t[0], x, row.top + 39 * k, nameP);
            placeP.setColor(lit ? 0xB31C1C1E : Ui.contrast ? 0xE6FFFFFF : 0x99FFFFFF);
            c.drawText(t[1], x, row.top + 69 * k, placeP);
            valueP.setColor(lit ? 0xB31C1C1E : 0xB3FFFFFF);
            c.drawText(t[2], row.right - 30 * k, row.centerY() + Ui.halfCap(valueP), valueP);
        }
        c.restore();
        if (top + SEEN < found.size()) {
            Symbols.draw(getContext(), c, "chevron_down", (SIDE_X + RIGHT) / 2 * k, (LIST_Y + SEEN * STEP + 18) * k, 22 * k, 0x99FFFFFF);
        }
        return moving;
    }

    private void box(int i, RectF out) {
        float y = LIST_Y + i * STEP;
        out.set(SIDE_X * k, y * k, RIGHT * k, (y + ROW_H) * k);
    }

    // MARK: - The remote

    private void go(int to) {
        index = to;
        top = Math.max(to - SEEN + 1, Math.min(top, to));
        if (zone != LIST) {
            zone = LIST;
            box(to, row);
            pill.place(row);
        }
        moved();
    }

    @Override boolean sideEnter(int dx, int dy) {
        if (dx <= 0 || found.isEmpty()) return false;
        go(index);
        return true;
    }

    @Override void sidePress(int dx, int dy) {
        if (dx == 0 && dy == 0) {
            click.open();
            Runnable go = found.get(index).go;
            close();
            go.run();
        } else if (dx < 0) {
            toKeys();
        } else if (index + dy < 0) {
            toButtons();
        } else if (dy != 0 && index + dy < found.size()) {
            go(index + dy);
        }
    }

    // MARK: - TalkBack, pointer

    @Override void sideItems(List<Integer> out) {
        for (int i = 0; i < found.size(); i++) out.add(ID_SIDE + i);
    }

    @Override int sideFocused() {
        return ID_SIDE + index;
    }

    @Override void sideFocus(int id) {
        if (id - ID_SIDE < found.size()) go(id - ID_SIDE);
    }

    @Override boolean sideBox(int id, RectF out) {
        int i = id - ID_SIDE;
        if (i < top || i >= Math.min(found.size(), top + SEEN)) return false;
        box(i, out);
        out.offset(0, -top * STEP * k);
        return true;
    }

    @Override String sideText(int id) {
        if (id - ID_SIDE >= found.size()) return "";
        Row r = found.get(id - ID_SIDE);
        return r.name + ", " + (r.value.isEmpty() ? "" : r.value + ", ") + r.place;
    }

    @Override String said() {
        return zone == LIST ? sideText(ID_SIDE + index) : super.said() + " " + heading + " " + found.size();
    }
}
