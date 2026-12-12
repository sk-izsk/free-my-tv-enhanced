package io.freemytv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.SystemClock;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * [custom] The owner's addition (see ENHANCED.md): App lock. A PIN (Home Settings > App lock) and the apps locked with
 * it (All Apps: hold OK > Lock): opening one from this home screen, its picks or the screensaver asks for the PIN first.
 * A lock on this home screen, for children: the TV's own settings, voice and remote buttons still open apps. The PIN
 * is kept salted and hashed, with the list, in a private file (never in Prefs: not exported, synced or logged). Five
 * wrong tries wait 30 seconds. In :home.
 */
final class AppLock {
    private AppLock() {}

    private static final String FILE = "app-lock";
    private static final int TRIES = 5;
    private static final long WAIT_MS = 30_000;

    private static String salt, hash;
    private static final Set<String> apps = new LinkedHashSet<>();
    private static long loadedStamp = -1;   // the file's time when read: another process (the screensaver's) changed it
    private static int wrong;
    private static long waitUntil;
    /** The app whose PIN was just given: the open that follows skips the question once. */
    private static String passed;

    private static synchronized void load(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        long stamp = f.lastModified();   // 0 when there's none
        if (stamp == loadedStamp) return;
        loadedStamp = stamp;
        salt = hash = null;
        apps.clear();
        if (!f.isFile()) return;
        try {
            String[] l = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n", -1);
            if (l.length < 3 || l[0].isEmpty() || l[1].isEmpty()) return;
            salt = l[0];
            hash = l[1];
            for (String p : l[2].split(",")) if (!p.isEmpty()) apps.add(p);
        } catch (IOException e) {
            AppLog.w("app lock: unreadable");
        }
    }

    private static synchronized void save(Context c) {
        File f = new File(c.getFilesDir(), FILE), tmp = new File(c.getFilesDir(), FILE + ".part");
        if (hash == null) {
            f.delete();
            apps.clear();
            loadedStamp = 0;
            return;
        }
        try (FileOutputStream os = new FileOutputStream(tmp)) {
            os.write((salt + "\n" + hash + "\n" + String.join(",", apps)).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(f)) tmp.delete();
        loadedStamp = f.lastModified();
    }

    static synchronized boolean on(Context c) {
        load(c);
        return hash != null;
    }

    static synchronized int count(Context c) {
        load(c);
        return apps.size();
    }

    static synchronized boolean locked(Context c, String pkg) {
        load(c);
        return hash != null && pkg != null && apps.contains(pkg);
    }

    static synchronized void setLocked(Context c, String pkg, boolean lock) {
        load(c);
        if (hash == null || pkg == null) return;
        if (lock ? apps.add(pkg) : apps.remove(pkg)) save(c);
    }

    /** Whether `open` may go ahead for pkg now (once after its PIN). */
    static synchronized boolean pass(String pkg) {
        if (pkg == null || !pkg.equals(passed)) return false;
        passed = null;
        return true;
    }

    static String digest(String salt, String pin) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest((salt + ":" + pin).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean validPin(String pin) {
        return pin != null && pin.matches("[0-9]{4,8}");
    }

    /** A new PIN (4 to 8 digits); the locked apps stay. Null when saved, else why not. */
    static synchronized String setPin(Context c, String pin) {
        load(c);
        if (!validPin(pin)) return Ui.tr("A PIN has 4 to 8 digits.");
        byte[] r = new byte[16];
        new SecureRandom().nextBytes(r);
        StringBuilder b = new StringBuilder();
        for (byte x : r) b.append(String.format("%02x", x));
        salt = b.toString();
        hash = digest(salt, pin);
        save(c);
        return null;
    }

    static synchronized void turnOff(Context c) {
        load(c);
        salt = hash = null;
        save(c);
    }

    private static synchronized boolean matches(String pin) {
        if (hash == null || pin == null) return false;
        byte[] a = digest(salt, pin).getBytes(StandardCharsets.US_ASCII), b = hash.getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(a, b);
    }

    /** Asks for the PIN, then runs `ok`. Five wrong tries wait 30 s. */
    static void ask(Activity a, String title, Runnable ok) {
        long now = SystemClock.elapsedRealtime();
        if (now < waitUntil) {
            Toast.makeText(a, Ui.trf("Too many tries: wait {n} s.", "n", (waitUntil - now + 999) / 1000), Toast.LENGTH_SHORT).show();
            return;
        }
        EditText field = new EditText(a);
        field.setSingleLine();
        field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        field.setHint(Ui.tr("PIN"));
        new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setView(field)
                .setPositiveButton(Ui.tr("OK"), (d, w) -> {
                    if (matches(field.getText().toString())) {
                        wrong = 0;
                        ok.run();
                    } else {
                        if (++wrong >= TRIES) {
                            wrong = 0;
                            waitUntil = SystemClock.elapsedRealtime() + WAIT_MS;
                        }
                        Toast.makeText(a, Ui.tr("Wrong PIN."), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(Ui.tr("Cancel"), null)
                .show();
    }

    /** Asks for the PIN, then opens the app (HomeApps.open asks for it again, and this lets it through once). */
    static void askToOpen(Activity a, String pkg, String label, Runnable open) {
        ask(a, Ui.trf("{app} is locked", "app", label), () -> {
            synchronized (AppLock.class) {
                passed = pkg;
            }
            open.run();
        });
    }
}
