package com.switchmp3.app.util;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationManagerCompat;

public final class NotificationUtils {

    public static final String CHANNEL_ID = "video_to_mp3";

    private NotificationUtils() {
    }

    public static void createChannel(@NonNull Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(com.switchmp3.app.R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(context.getString(com.switchmp3.app.R.string.notification_channel_desc));
        channel.setShowBadge(false);
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
    }

    public static boolean canPostNotifications(@NonNull Context context) {
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }
}
