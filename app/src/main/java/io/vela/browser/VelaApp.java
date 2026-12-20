package io.vela.browser;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;

public class VelaApp extends Application {

    public static final String CHANNEL_DOWNLOADS = "vela_downloads";
    public static final int NOTIFICATION_PROGRESS = 4101;
    public static final int NOTIFICATION_DONE = 4102;

    @Override
    public void onCreate() {
        super.onCreate();
        createDownloadChannel();
    }

    public void createDownloadChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_DOWNLOADS, "Downloads",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Progress for videos and files saved with Vela");
        channel.setShowBadge(false);
        channel.enableLights(false);
        channel.enableVibration(false);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
    }
}
