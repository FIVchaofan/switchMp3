package com.switchmp3.app.conversion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.switchmp3.app.data.ConversionRecord;

/**
 * Process-local conversion state observed by the UI. A foreground service owns the actual
 * work; this object lets the activity re-attach after a configuration change without binding.
 */
public final class ConversionState {

    public enum Status {
        IDLE,
        PREPARING,
        CONVERTING,
        SAVING,
        SUCCESS,
        ERROR,
        CANCELLED
    }

    public static final class Snapshot {
        private final Status status;
        private final int progress;
        private final String message;
        private final ConversionRecord record;
        private final String error;

        private Snapshot(Status status, int progress, String message,
                         @Nullable ConversionRecord record, @Nullable String error) {
            this.status = status;
            this.progress = progress;
            this.message = message;
            this.record = record;
            this.error = error;
        }

        @NonNull
        public Status getStatus() {
            return status;
        }

        public int getProgress() {
            return progress;
        }

        @NonNull
        public String getMessage() {
            return message;
        }

        @Nullable
        public ConversionRecord getRecord() {
            return record;
        }

        @Nullable
        public String getError() {
            return error;
        }

        public boolean isRunning() {
            return status == Status.PREPARING || status == Status.CONVERTING || status == Status.SAVING;
        }
    }

    private static final MutableLiveData<Snapshot> LIVE =
            new MutableLiveData<>(new Snapshot(Status.IDLE, 0, "", null, null));

    private static final Object RESULT_LOCK = new Object();
    private static boolean resultConsumed = true;

    private ConversionState() {
    }

    @NonNull
    public static LiveData<Snapshot> getLiveData() {
        return LIVE;
    }

    @NonNull
    public static Snapshot current() {
        Snapshot snapshot = LIVE.getValue();
        return snapshot != null ? snapshot : new Snapshot(Status.IDLE, 0, "", null, null);
    }

    public static boolean isRunning() {
        return current().isRunning();
    }

    public static void begin(@NonNull String message) {
        publish(Status.PREPARING, 0, message, null, null);
    }

    public static void update(@NonNull Status status, int progress, @NonNull String message) {
        int clamped = Math.max(0, Math.min(100, progress));
        publish(status, clamped, message, null, null);
    }

    public static void success(@NonNull ConversionRecord record) {
        synchronized (RESULT_LOCK) {
            resultConsumed = false;
        }
        publish(Status.SUCCESS, 100, "", record, null);
    }

    public static void error(@NonNull String message) {
        publish(Status.ERROR, 0, "", null, message);
    }

    public static void cancelled() {
        publish(Status.CANCELLED, 0, "", null, null);
    }

    public static void idle() {
        publish(Status.IDLE, 0, "", null, null);
    }

    /**
     * Returns true exactly once for a completed conversion. This prevents duplicate snackbars
     * when the activity re-observes the same result after a rotation.
     */
    public static boolean consumeResult(@NonNull String recordId) {
        synchronized (RESULT_LOCK) {
            if (resultConsumed) {
                return false;
            }
            resultConsumed = true;
            return true;
        }
    }

    private static void publish(Status status, int progress, String message,
                                @Nullable ConversionRecord record, @Nullable String error) {
        LIVE.postValue(new Snapshot(status, progress, message, record, error));
    }
}
