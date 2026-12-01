package io.freemytv;

import android.service.notification.NotificationListenerService;

/**
 * [custom] Brings the remote's key service back after the TV kills the app (Hisense at standby, TCL's TGuard): Android
 * keeps a listener's permission through a force stop and binds it again, which starts this process. It reads no
 * notification and does nothing else. Allowed with the key service (HomeMode.remoteService), taken back with it.
 * After CleanYourTV's GuardRevival (MIT, github.com/Gathin23/cleanyourtv).
 */
public class Revival extends NotificationListenerService {
    // Two minutes, as HomeActivity waits: Hisense's firmware force-stops an app that starts a service process in the
    // first minute after the TV wakes, which is when the TV's kill brings this listener back.
    @Override public void onListenerConnected() {
        try {
            if (RemoteKeys.serviceWanted() && !HomeMode.remoteServiceRunning(this)) HomeMode.ensureRemoteService(this, 120_000);
        } catch (RuntimeException e) {   // nothing here may take the process down
            AppLog.w("revival: " + e);
        }
    }
}
