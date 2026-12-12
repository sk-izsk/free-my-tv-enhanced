package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * [custom] The owner's addition (see ENHANCED.md): Guest Wi-Fi. A network's name and password, typed once in Home
 * Settings > Guest Wi-Fi, shown as the QR code phones join with (the drawer's Guest Wi-Fi tile, there only once one is
 * saved). They live in a private file, never in Prefs: so never in Export settings, sync-settings.sh or a log. The TV's
 * own Wi-Fi isn't read or changed. In :home.
 */
public class GuestWifiActivity extends Activity {
    private static final String FILE = "guest-wifi";

    /** {name, password}, or null when none is saved. */
    static String[] saved(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        if (!f.isFile()) return null;
        try {
            String[] lines = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n", -1);
            return lines.length >= 2 && !lines[0].isEmpty() ? new String[] {lines[0], lines[1]} : null;
        } catch (IOException e) {
            return null;
        }
    }

    static boolean has(Context c) {
        return new File(c.getFilesDir(), FILE).isFile();   // a stat: the drawer asks every time it builds
    }

    /** Saves a network (null name: forgets it). Null when saved, else why not. */
    static String save(Context c, String name, String password) {
        File f = new File(c.getFilesDir(), FILE), tmp = new File(c.getFilesDir(), FILE + ".part");
        if (name == null || name.trim().isEmpty()) {
            f.delete();
            return null;
        }
        if (name.contains("\n") || password.contains("\n")) return Ui.tr("That doesn't look like a Wi-Fi network.");
        if (!password.isEmpty() && (password.length() < 8 || password.length() > 63)) {
            return Ui.tr("A Wi-Fi password has 8 to 63 characters.");
        }
        try {
            Qr.encode(qrText(name, password));
        } catch (IllegalArgumentException e) {
            return Ui.tr("Too long for a QR code.");
        }
        try (FileOutputStream os = new FileOutputStream(tmp)) {
            os.write((name + "\n" + password).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            tmp.delete();
            return Ui.trf("Error: {error}.", "error", String.valueOf(e.getMessage()));
        }
        return tmp.renameTo(f) ? null : Ui.trf("Error: {error}.", "error", "rename");
    }

    /** The text phones read from a Wi-Fi QR code (WPA, or open without a password). */
    static String qrText(String name, String password) {
        return "WIFI:T:" + (password.isEmpty() ? "nopass" : "WPA") + ";S:" + escape(name) + ";"
                + (password.isEmpty() ? "" : "P:" + escape(password) + ";") + ";";
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') b.append('\\');
            b.append(ch);
        }
        return b.toString();
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.init(this);
        String[] net = saved(this);
        if (net == null) {
            finish();
            return;
        }
        setContentView(new QrView(this, net[0], net[1]));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (e.getAction() == KeyEvent.ACTION_UP) finish();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) finish();
    }

    /** The code, the network's name and its password (for what can't scan), drawn once. */
    private static final class QrView extends View {
        private final Bitmap qr;
        private final String name, password;
        private final Paint title, line, small, plain = new Paint(), card = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        QrView(Context c, String name, String password) {
            super(c);
            this.name = name;
            this.password = password;
            qr = SettingsActivity.SettingsView.qrBitmap(Qr.encode(qrText(name, password)));
            float k = getResources().getDisplayMetrics().widthPixels / 1920f;
            title = Ui.text(Ui.displaySemibold, 54 * k, 0xFFFFFFFF);
            line = Ui.text(Ui.semibold, 34 * k, 0xF2FFFFFF);
            small = Ui.text(Ui.regular, 28 * k, 0xB3FFFFFF);
            for (Paint p : new Paint[] {title, line, small}) p.setTextAlign(Paint.Align.CENTER);
            card.setColor(0xFFFFFFFF);
            setContentDescription(Ui.tr("Guest Wi-Fi") + ": " + name);
        }

        @Override protected void onDraw(Canvas c) {
            float k = getWidth() / 1920f, cx = getWidth() / 2f, size = 520 * k, top = 190 * k;
            c.drawColor(0xFF111113);
            c.drawText(Ui.tr("Guest Wi-Fi"), cx, 130 * k, title);
            rect.set(cx - size / 2, top, cx + size / 2, top + size);
            c.drawRoundRect(rect, 22 * k, 22 * k, card);
            c.drawBitmap(qr, null, rect, plain);   // no filtering: sharp modules
            c.drawText(name, cx, top + size + 70 * k, line);
            if (!password.isEmpty()) c.drawText(Ui.trf("Password: {password}", "password", password), cx, top + size + 118 * k, small);
            c.drawText(Ui.tr("Point a phone's camera at the code to join."), cx, top + size + 170 * k, small);
        }
    }
}
