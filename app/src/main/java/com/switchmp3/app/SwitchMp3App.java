package com.switchmp3.app;

import android.app.Application;

import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.util.NotificationUtils;

public final class SwitchMp3App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationUtils.createChannel(this);
        // Warm the history cache before the first activity frame.
        HistoryRepository.getInstance(this);
    }
}
