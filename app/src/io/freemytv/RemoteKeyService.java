package io.freemytv;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;

/**
 * Sees the remote's keys before any app does, so the app buttons work from inside Netflix, Disney and the rest. The
 * system waits for it on every key (up to half a second), so it runs in a process of its own and does next to nothing.
 */
public class RemoteKeyService extends AccessibilityService {
    @Override protected boolean onKeyEvent(KeyEvent event) {
        return RemoteKeys.onKey(this, event);
    }

    private boolean filtering = true;

    /**
     * [custom] The key filter re-injects every key, and a held OK then clears one letter instead of the whole line on an
     * on-screen keyboard (it loses the key's repeat). Our buttons have no use while someone types, so the filter is off
     * while a keyboard window is up. Only the windows' types are read, never their content.
     */
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        boolean keyboard = false;
        try {
            java.util.List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) for (AccessibilityWindowInfo w : windows) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) keyboard = true;
                w.recycle();
            }
        } catch (RuntimeException ex) {
            return;
        }
        if (filtering == !keyboard) return;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        if (keyboard) info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        else info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        setServiceInfo(info);
        filtering = !keyboard;
        AppLog.w("key filter " + (filtering ? "on" : "off (keyboard)"));
    }

    @Override public void onInterrupt() {}
}
