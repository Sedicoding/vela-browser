package io.vela.browser.util;

import android.os.Handler;
import android.os.Looper;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/** In-process change notifications for the download UI. */
public final class DownloadEvents {

    public interface Listener {
        void onDownloadsChanged();
    }

    private static final Set<Listener> LISTENERS = new CopyOnWriteArraySet<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private DownloadEvents() {
    }

    public static void addListener(Listener listener) {
        if (listener != null) LISTENERS.add(listener);
    }

    public static void removeListener(Listener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    public static void notifyChanged() {
        MAIN.post(() -> {
            for (Listener listener : LISTENERS) {
                try {
                    listener.onDownloadsChanged();
                } catch (Exception ignored) {
                    // A destroyed activity should never break the download loop.
                }
            }
        });
    }
}
