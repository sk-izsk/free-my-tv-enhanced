package io.freemytv;

import android.os.Process;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * [custom] Single-thread executors for work done while a screen draws (decoding, parsing, files, network). Their
 * threads run at background priority: at the default one a poster decode takes CPU from the UI thread on a 4-core TV,
 * and frames drop. Named, so dumpsys and traces say whose they are.
 */
final class Workers {
    private Workers() {}

    static ExecutorService single(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(() -> {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            }, name);
            t.setDaemon(true);
            return t;
        });
    }
}
