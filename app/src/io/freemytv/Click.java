package io.freemytv;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.view.KeyEvent;

import java.io.IOException;
import java.util.Arrays;

/**
 * The remote's sounds on this app's own screens: moving, OK and Back. [custom] The one chosen in Settings (Sounds), from
 * assets/remote-sounds: only its three files are loaded, and a new choice is picked up at the next key. A file that is
 * missing or doesn't play is silence.
 * SoundPool.play is a call to the audio server (5 to 16 ms on a KTC TV's MediaTek, Android 11), once per key: played
 * on the UI thread it made the first frames of a focus move stutter, so it plays from a thread of its own.
 */
final class Click {
    /** Longer than any of the sounds: Back's still plays as the screen it closes goes away. */
    private static final int LAST_MS = 600;
    private final AssetManager assets;
    private final HandlerThread thread = new HandlerThread("click", Process.THREAD_PRIORITY_BACKGROUND);
    private final Handler handler, main = new Handler(Looper.getMainLooper());
    private final Runnable next = this::next;
    private String asked;
    private boolean held, said;
    // The thread's own.
    private SoundPool pool;
    private String loaded = Sounds.OFF;
    private final int[] ids = new int[3];
    private final boolean[] ready = new boolean[3];
    private int waiting = -1;   // the key came before its file was loaded: it plays once it is
    private float waitingVolume;

    Click(Context c) {
        assets = c.getApplicationContext().getAssets();
        thread.start();
        handler = new Handler(thread.getLooper());
        String sound = asked = Prefs.sound();
        handler.post(() -> load(sound));
    }

    /** Each key of the screen, before it does anything: a held arrow is quieter. */
    void key(KeyEvent e) {
        held = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() > 0;
    }

    void move() { play(Sounds.MOVE, Prefs.sound()); }

    void open() { play(Sounds.OK, Prefs.sound()); }

    void back() { play(Sounds.BACK, Prefs.sound()); }

    /** That sound's OK, chosen or not (Settings' list). */
    void sample(String sound) { play(Sounds.OK, sound); }

    void release() {
        handler.postDelayed(() -> {
            load(Sounds.OFF);
            thread.quitSafely();
        }, LAST_MS);
    }

    private void next() {
        said = false;
    }

    private void play(int kind, String sound) {
        if (said || sound.equals(Sounds.OFF) && sound.equals(asked)) return;
        asked = sound;
        said = true;   // one sound per key: what else the same key does is silent
        main.post(next);
        float volume = Sounds.volume(Prefs.soundVolume(), kind, held);
        handler.post(() -> {
            if (!sound.equals(loaded)) load(sound);
            if (pool == null) return;
            if (ready[kind]) {
                pool.play(ids[kind], volume, volume, 1, 0, 1f);
            } else {
                waiting = kind;
                waitingVolume = volume;
            }
        });
    }

    private void load(String sound) {
        if (pool != null) pool.release();
        pool = null;
        Arrays.fill(ids, 0);
        Arrays.fill(ready, false);
        waiting = -1;
        loaded = sound;
        if (sound.equals(Sounds.OFF)) return;
        try {
            pool = new SoundPool.Builder().setMaxStreams(3).setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
            pool.setOnLoadCompleteListener(this::loaded);   // comes on this thread
        } catch (RuntimeException e) {
            AppLog.w("click sound unavailable: " + e.getMessage());
            return;
        }
        for (int kind = 0; kind < ids.length; kind++) {
            try (AssetFileDescriptor f = assets.openFd(Sounds.file(sound, kind))) {
                ids[kind] = pool.load(f, 1);
            } catch (IOException | RuntimeException e) {
                AppLog.w("click sound unavailable: " + e.getMessage());
            }
        }
    }

    private void loaded(SoundPool from, int id, int status) {
        if (from != pool || status != 0) return;
        for (int kind = 0; kind < ids.length; kind++) {
            if (ids[kind] != id) continue;
            ready[kind] = true;
            if (waiting != kind) continue;
            waiting = -1;
            from.play(id, waitingVolume, waitingVolume, 1, 0, 1f);
        }
    }
}
