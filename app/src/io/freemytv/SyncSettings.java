package io.freemytv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * [custom] The owner's addition (see ENHANCED.md): the TV's on-screen settings out and in over adb, to copy one TV's
 * setup to another (Prefs can't be read or written from outside: not debuggable, allowBackup=false). Only adb's shell
 * may, as for Secrets. Runs in :home, the process that holds the settings.
 *
 *   export:  adb shell content query --uri content://io.freemytv.sync/settings      (one row: json=…)
 *   import:  adb exec-in content write --uri content://io.freemytv.sync/settings < settings.json
 *            adb shell content call --uri content://io.freemytv.sync --method apply
 *
 * apply replaces the settings with the file's and restarts the home screen (its process ends; Home brings it back).
 * The JSON is {key: {"t": s|i|l|b|f|set, "v": value}}; the remote buttons' file (Prefs.keysText, read by :keys) rides
 * along as {"#remote-keys": {"t": "keys", "v": its text}}.
 * Never carried, either way (each TV keeps its own): the keys typed on the TV, the switches that need a grant through
 * the TV's own ADB (Now Playing, Home Assistant), the Live TV button's and At power-on's input ids and a running sleep timer (LOCAL).
 * The whole file is read and checked before anything changes: too big, a bad type or a value Backup's rules refuse,
 * and nothing is applied. Remote Buttons come only from the same remote (BackupRules.sameRemote), as Import does.
 */
public class SyncSettings extends ContentProvider {
    private static final int SHELL_UID = 2000;
    private static final String KEYS = "#remote-keys";
    private static final int MAX_BYTES = 512 * 1024;
    /** This TV's own: never exported, never imported, and kept through an import. */
    static final Set<String> LOCAL = new HashSet<>(java.util.Arrays.asList("tmdbKey", "watchmodeKey", "nowPlaying",
            "homeAssistant", "liveButton", "powerOnInput", "sleepAt", "sleepFrom"));

    @Override public boolean onCreate() {
        return true;
    }

    private static void shellOnly() {
        int caller = Binder.getCallingUid();
        if (caller != SHELL_UID && caller != 0) throw new SecurityException("only adb");
    }

    private SharedPreferences sp() {
        return getContext().getSharedPreferences("settings", android.content.Context.MODE_MULTI_PROCESS);
    }

    private File incoming() {
        return new File(getContext().getFilesDir(), "settings-import.json");
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) {
        shellOnly();
        JSONObject out = new JSONObject();
        try {
            for (Map.Entry<String, ?> e : sp().getAll().entrySet()) {
                Object v = e.getValue();
                if (LOCAL.contains(e.getKey()) || BackupRules.ownInput(e.getKey(), v)) continue;
                JSONObject one = new JSONObject();
                if (v instanceof String) one.put("t", "s").put("v", v);
                else if (v instanceof Integer) one.put("t", "i").put("v", v);
                else if (v instanceof Long) one.put("t", "l").put("v", v);
                else if (v instanceof Boolean) one.put("t", "b").put("v", v);
                else if (v instanceof Float) one.put("t", "f").put("v", (double) (Float) v);
                else if (v instanceof Set) one.put("t", "set").put("v", new JSONArray((Set<?>) v));
                else continue;
                out.put(e.getKey(), one);
            }
            String keys = Prefs.keysText();
            if (!keys.isEmpty()) out.put(KEYS, new JSONObject().put("t", "keys").put("v", keys));
        } catch (Exception ex) {
            AppLog.w("sync export: " + ex.getMessage());
        }
        MatrixCursor c = new MatrixCursor(new String[] {"json"});
        c.addRow(new Object[] {out.toString()});
        return c;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        shellOnly();
        if (!mode.contains("w")) throw new FileNotFoundException("write only");
        return ParcelFileDescriptor.open(incoming(), ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE
                | ParcelFileDescriptor.MODE_TRUNCATE);
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        shellOnly();
        Bundle out = new Bundle();
        if (!"apply".equals(method)) {
            out.putString("result", "unknown method");
            return out;
        }
        try {
            File f = incoming();
            if (f.length() > MAX_BYTES) throw new IllegalArgumentException("file too large");
            JSONObject in = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            // Read and check everything first: a bad entry changes nothing.
            Map<String, Object> values = new java.util.HashMap<>();
            String keys = null;
            java.util.List<String> languages = java.util.Arrays.asList(Ui.languages());
            java.util.List<String> managed = BackupRules.managed();
            for (Iterator<String> it = in.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONObject one = in.getJSONObject(key);
                String t = one.getString("t");
                if (KEYS.equals(key)) {
                    if (!"keys".equals(t)) throw new IllegalArgumentException("bad " + key);
                    keys = one.getString("v");
                    continue;
                }
                if (LOCAL.contains(key) || key.length() > 100) continue;
                Object v;
                switch (t) {
                    case "s": v = one.getString("v"); break;
                    case "i": v = one.getInt("v"); break;
                    case "l": v = one.getLong("v"); break;
                    case "b": v = one.getBoolean("v"); break;
                    case "f": v = (float) one.getDouble("v"); break;
                    case "set": {
                        Set<String> set = new HashSet<>();
                        JSONArray a = one.getJSONArray("v");
                        for (int i = 0; i < a.length(); i++) set.add(a.getString(i));
                        v = set;
                        break;
                    }
                    default: throw new IllegalArgumentException("bad type for " + key);
                }
                if (BackupRules.ownInput(key, v)) continue;
                if (managed.contains(key) && !BackupRules.ok(key, v, languages, Recs.MAX_CARDS, SleepOverlay.PLACES)) {
                    throw new IllegalArgumentException("bad value for " + key);
                }
                values.put(key, v);
            }
            boolean remoteOk = keys != null && RemoteKeys.supported() && BackupRules.sameRemote(codes(keys), Prefs.KEYS);
            SharedPreferences.Editor ed = sp().edit();
            for (Map.Entry<String, ?> e : sp().getAll().entrySet()) {
                if (BackupRules.ownInput(e.getKey(), e.getValue())) values.remove(e.getKey());   // this TV's port stays its choice
                else if (!LOCAL.contains(e.getKey())) ed.remove(e.getKey());
            }
            for (Map.Entry<String, Object> e : values.entrySet()) {
                Object v = e.getValue();
                if (v instanceof String) ed.putString(e.getKey(), (String) v);
                else if (v instanceof Integer) ed.putInt(e.getKey(), (Integer) v);
                else if (v instanceof Long) ed.putLong(e.getKey(), (Long) v);
                else if (v instanceof Boolean) ed.putBoolean(e.getKey(), (Boolean) v);
                else if (v instanceof Float) ed.putFloat(e.getKey(), (Float) v);
                else {
                    @SuppressWarnings("unchecked") Set<String> set = (Set<String>) v;
                    ed.putStringSet(e.getKey(), set);
                }
            }
            if (!ed.commit()) throw new java.io.IOException("couldn't save the settings");
            boolean remoteDone = remoteOk && Prefs.setKeysText(keys);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            String remote = keys == null ? "" : remoteDone ? "; remote buttons copied"
                    : remoteOk ? "; remote buttons NOT saved" : "; remote buttons kept (another remote)";
            out.putString("result", "applied " + values.size() + " settings" + remote + "; the home screen restarts");
            android.content.Context app = getContext().getApplicationContext();
            if (remoteDone) HomeMode.ensureRemoteService(app, 3_000);
            Updates.schedule(app);   // the automatic check follows its switch
            // The home screen and its settings start over with them (Home, or the system, brings them back).
            new Handler(Looper.getMainLooper()).postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 500);
        } catch (Exception e) {
            out.putString("result", "failed, nothing changed: " + e.getMessage());
        }
        return out;
    }

    /** The key codes a remote buttons file names ("code=app" lines; the TV Status line isn't a button). */
    static Set<String> codes(String keysText) {
        Set<String> out = new HashSet<>();
        for (String line : keysText.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0 && line.substring(0, eq).matches("[0-9]+")) out.add(line.substring(0, eq));
        }
        return out;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
