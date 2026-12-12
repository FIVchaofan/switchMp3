package com.switchmp3.app.conversion;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;
import com.arthenica.ffmpegkit.Statistics;
import com.switchmp3.app.MainActivity;
import com.switchmp3.app.R;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.util.MediaUtils;
import com.switchmp3.app.util.NotificationUtils;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Converts a user-picked video to MP3 in a foreground service, then publishes the file to
 * MediaStore (or app-scoped storage on older Android releases).
 */
public final class ConversionService extends Service {

    private static final String TAG = "ConversionService";

    public static final String ACTION_START = "com.switchmp3.app.action.START_CONVERSION";
    public static final String ACTION_CANCEL = "com.switchmp3.app.action.CANCEL_CONVERSION";

    private static final String EXTRA_URI = "extra_uri";
    private static final String EXTRA_SOURCE_NAME = "extra_source_name";
    private static final String EXTRA_DURATION = "extra_duration";
    private static final String EXTRA_BITRATE = "extra_bitrate";

    private static final int NOTIFICATION_ID = 1701;
    private static final long WAKELOCK_TIMEOUT_MS = TimeUnit.HOURS.toMillis(2);
    private static final long MAX_CONVERSION_WAIT_MS = TimeUnit.HOURS.toMillis(2);

    private final Object stateLock = new Object();

    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile FFmpegSession ffmpegSession;
    private PowerManager.WakeLock wakeLock;

    private int startId;
    private Uri sourceUri;
    private String sourceName;
    private long durationMs;
    private int bitrateKbps = 192;
    private int lastNotifiedProgress = -1;
    private String lastNotificationText = "";

    @NonNull
    public static Intent createIntent(@NonNull Context context, @NonNull Uri uri,
                                      @NonNull String sourceName, long durationMs, int bitrateKbps) {
        return new Intent(context, ConversionService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URI, uri.toString())
                .putExtra(EXTRA_SOURCE_NAME, sourceName)
                .putExtra(EXTRA_DURATION, durationMs)
                .putExtra(EXTRA_BITRATE, bitrateKbps);
    }

    public static void cancel(@NonNull Context context) {
        Intent intent = new Intent(context, ConversionService.class).setAction(ACTION_CANCEL);
        try {
            context.startService(intent);
        } catch (Exception exception) {
            Log.w(TAG, "Could not deliver cancel action", exception);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationUtils.createChannel(this);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            requestCancel();
            return START_NOT_STICKY;
        }

        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        if (running) {
            return START_NOT_STICKY;
        }

        String uriString = intent.getStringExtra(EXTRA_URI);
        String name = intent.getStringExtra(EXTRA_SOURCE_NAME);
        if (uriString == null || name == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        sourceUri = Uri.parse(uriString);
        sourceName = name;
        durationMs = intent.getLongExtra(EXTRA_DURATION, 0L);
        bitrateKbps = clampBitrate(intent.getIntExtra(EXTRA_BITRATE, 192));
        this.startId = startId;
        running = true;
        cancelled = false;

        try {
            startForegroundCompat(buildProgressNotification(0, getString(R.string.progress_preparing)));
        } catch (RuntimeException exception) {
            Log.e(TAG, "Could not start foreground service", exception);
            running = false;
            ConversionState.error(getString(R.string.error_generic));
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        acquireWakeLock();
        ConversionState.begin(getString(R.string.progress_preparing));

        Thread worker = new Thread(this::runConversion, "mp3-conversion");
        worker.start();
        return START_NOT_STICKY;
    }

    private void startForegroundCompat(@NonNull Notification notification) {
        ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        : 0);
    }

    private void runConversion() {
        File inputFile = null;
        File outputFile = null;
        try {
            cleanupStaleCache();
            inputFile = copyInputToCache();
            if (cancelled) {
                throw new CancellationException();
            }

            updateRunningState(ConversionState.Status.CONVERTING, 8,
                    getString(R.string.progress_converting), true);

            outputFile = new File(getCacheDir(), "mp3_" + UUID.randomUUID() + ".mp3");
            String ffmpegLog = runFfmpeg(inputFile, outputFile);

            if (cancelled) {
                throw new CancellationException();
            }
            if (!outputFile.exists() || outputFile.length() <= 0L) {
                throw new ConversionFailure(R.string.error_generic, ffmpegLog);
            }

            updateRunningState(ConversionState.Status.SAVING, 96,
                    getString(R.string.progress_saving), true);

            SavedOutput saved = saveOutput(outputFile);
            long finalDuration = durationMs > 0L
                    ? durationMs
                    : MediaUtils.readDurationMs(this, saved.uri);
            ConversionRecord record = new ConversionRecord(
                    UUID.randomUUID().toString(),
                    saved.displayName,
                    sourceName,
                    saved.uri.toString(),
                    saved.localPath,
                    finalDuration,
                    saved.sizeBytes,
                    System.currentTimeMillis(),
                    bitrateKbps);

            HistoryRepository.getInstance(this).add(record);
            ConversionState.success(record);
            showCompletionNotification(record);
            Log.i(TAG, "Conversion complete: " + saved.uri);
        } catch (CancellationException exception) {
            finishCancelled();
        } catch (StorageException exception) {
            finishFailure(R.string.error_storage, exception.getMessage());
        } catch (ConversionFailure exception) {
            finishFailure(exception.messageRes, exception.details);
        } catch (Throwable throwable) {
            if (cancelled) {
                finishCancelled();
            } else {
                Log.e(TAG, "Unexpected conversion failure", throwable);
                finishFailure(R.string.error_generic, Log.getStackTraceString(throwable));
            }
        } finally {
            if (inputFile != null) {
                //noinspection ResultOfMethodCallIgnored
                inputFile.delete();
            }
            if (outputFile != null) {
                //noinspection ResultOfMethodCallIgnored
                outputFile.delete();
            }
            synchronized (stateLock) {
                running = false;
                ffmpegSession = null;
            }
            releaseWakeLock();
            stopSelf(startId);
        }
    }

    @NonNull
    private File copyInputToCache() throws IOException, StorageException, CancellationException {
        long totalSize = MediaUtils.querySize(getContentResolver(), sourceUri);
        long estimatedOutput = MediaUtils.estimateMp3Size(bitrateKbps, durationMs);
        File cacheDir = getCacheDir();
        try {
            long available = new StatFs(cacheDir.getAbsolutePath()).getAvailableBytes();
            long required = totalSize + estimatedOutput + 32L * 1024L * 1024L;
            if (totalSize > 0L && available < required) {
                throw new StorageException("Not enough cache space: need " + required
                        + " bytes, available " + available);
            }
        } catch (IllegalArgumentException ignored) {
            // StatFs is best effort; the copy itself will surface a real failure.
        }

        String extension = MediaUtils.extensionOf(sourceName);
        File inputFile = new File(cacheDir, "input_" + UUID.randomUUID() + "." + extension);
        InputStream input = null;
        OutputStream output = null;
        try {
            input = getContentResolver().openInputStream(sourceUri);
            if (input == null) {
                throw new IOException("Content resolver returned no stream");
            }
            input = new BufferedInputStream(input, 256 * 1024);
            output = new BufferedOutputStream(new FileOutputStream(inputFile), 256 * 1024);

            byte[] buffer = new byte[256 * 1024];
            long copied = 0L;
            int lastProgress = -1;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (cancelled) {
                    throw new CancellationException();
                }
                output.write(buffer, 0, read);
                copied += read;
                if (totalSize > 0L) {
                    int progress = (int) Math.min(7L, copied * 7L / totalSize);
                    if (progress != lastProgress) {
                        lastProgress = progress;
                        updateRunningState(ConversionState.Status.PREPARING, progress,
                                getString(R.string.progress_preparing), false);
                    }
                }
            }
            output.flush();
        } catch (CancellationException exception) {
            //noinspection ResultOfMethodCallIgnored
            inputFile.delete();
            throw exception;
        } catch (IOException exception) {
            //noinspection ResultOfMethodCallIgnored
            inputFile.delete();
            throw exception;
        } finally {
            closeQuietly(input);
            closeQuietly(output);
        }
        return inputFile;
    }

    @NonNull
    private String runFfmpeg(@NonNull File inputFile, @NonNull File outputFile)
            throws ConversionFailure, CancellationException {
        String baseName = MediaUtils.sanitizeBaseName(sourceName);
        String[] arguments = new String[]{
                "-y",
                "-hide_banner",
                "-loglevel", "error",
                "-i", inputFile.getAbsolutePath(),
                "-vn",
                "-map", "0:a:0",
                "-c:a", "libmp3lame",
                "-b:a", bitrateKbps + "k",
                "-ar", "44100",
                "-ac", "2",
                "-map_metadata", "0",
                "-id3v2_version", "3",
                "-write_xing", "1",
                "-metadata", "title=" + baseName,
                "-metadata", "artist=视频转 MP3",
                "-metadata", "comment=在设备本地提取",
                outputFile.getAbsolutePath()
        };

        final CountDownLatch latch = new CountDownLatch(1);
        final ReturnCode[] returnCode = new ReturnCode[1];
        final String[] output = new String[1];

        try {
            FFmpegSession session = FFmpegKit.executeWithArgumentsAsync(
                    arguments,
                    completedSession -> {
                        returnCode[0] = completedSession.getReturnCode();
                        String sessionOutput = completedSession.getOutput();
                        output[0] = sessionOutput != null ? sessionOutput : "";
                        latch.countDown();
                    },
                    log -> {
                        // FFmpeg logs are captured on completion for diagnostics.
                    },
                    statistics -> onStatistics(statistics));
            synchronized (stateLock) {
                ffmpegSession = session;
            }
            if (cancelled) {
                FFmpegKit.cancel(session.getSessionId());
            }
            if (!latch.await(MAX_CONVERSION_WAIT_MS, TimeUnit.MILLISECONDS)) {
                FFmpegKit.cancel(session.getSessionId());
                throw new ConversionFailure(R.string.error_generic, "FFmpeg timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new CancellationException();
        } catch (ConversionFailure exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new ConversionFailure(R.string.error_generic, Log.getStackTraceString(throwable));
        } finally {
            synchronized (stateLock) {
                ffmpegSession = null;
            }
        }

        if (cancelled) {
            throw new CancellationException();
        }
        if (!ReturnCode.isSuccess(returnCode[0])) {
            String log = output[0] != null ? output[0] : "";
            throw new ConversionFailure(friendlyError(log), log);
        }
        return output[0] != null ? output[0] : "";
    }

    private void onStatistics(@Nullable Statistics statistics) {
        if (statistics == null || durationMs <= 0L || cancelled) {
            return;
        }
        double timeMs = statistics.getTime();
        if (timeMs <= 0d) {
            return;
        }
        double ratio = Math.max(0d, Math.min(1d, timeMs / durationMs));
        int progress = 8 + (int) Math.round(ratio * 86d);
        updateRunningState(ConversionState.Status.CONVERTING, progress,
                getString(R.string.progress_converting), false);
    }

    private int friendlyError(@NonNull String log) {
        String lower = log.toLowerCase(Locale.US);
        if (lower.contains("does not contain any stream")
                || lower.contains("matches no streams")
                || lower.contains("stream map '0:a:0'")) {
            return R.string.error_no_audio;
        }
        if (lower.contains("no space left") || lower.contains("enospc")) {
            return R.string.error_storage;
        }
        return R.string.error_generic;
    }

    private void updateRunningState(@NonNull ConversionState.Status status, int progress,
                                    @NonNull String text, boolean forceNotification) {
        ConversionState.update(status, progress, text);
        if (forceNotification || Math.abs(progress - lastNotifiedProgress) >= 2) {
            lastNotifiedProgress = progress;
            notifyProgress(progress, text);
        }
    }

    private void notifyProgress(int progress, @NonNull String text) {
        if (text.equals(lastNotificationText) && progress == lastNotifiedProgress) {
            return;
        }
        lastNotificationText = text;
        if (!NotificationUtils.canPostNotifications(this)) {
            return;
        }
        try {
            Notification notification = buildProgressNotification(progress, text);
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification);
        } catch (SecurityException exception) {
            Log.w(TAG, "Notifications are not permitted", exception);
        }
    }

    @NonNull
    private Notification buildProgressNotification(int progress, @NonNull String text) {
        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPendingIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent cancelIntent = new Intent(this, ConversionService.class)
                .setAction(ACTION_CANCEL);
        PendingIntent cancelPendingIntent = PendingIntent.getService(this, 1, cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, NotificationUtils.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setColor(ContextCompat.getColor(this, R.color.primary))
                .setContentTitle(getString(R.string.app_name))
                .setContentText(sourceName + " · " + text)
                .setSubText(text)
                .setContentIntent(openPendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setProgress(100, Math.max(0, Math.min(100, progress)), false)
                .addAction(R.drawable.ic_close, getString(R.string.notification_cancel),
                        cancelPendingIntent)
                .build();
    }

    private void showCompletionNotification(@NonNull ConversionRecord record) {
        if (!NotificationUtils.canPostNotifications(this)) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            return;
        }
        stopForeground(Service.STOP_FOREGROUND_DETACH);
        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPendingIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, NotificationUtils.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setColor(ContextCompat.getColor(this, R.color.primary))
                .setContentTitle(getString(R.string.notification_done_title))
                .setContentText(getString(R.string.notification_done_text, record.getDisplayName()))
                .setContentIntent(openPendingIntent)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build();
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification);
        } catch (SecurityException exception) {
            Log.w(TAG, "Notifications are not permitted", exception);
        }
    }

    private void finishCancelled() {
        ConversionState.cancelled();
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID);
    }

    private void finishFailure(int messageRes, @Nullable String details) {
        if (details != null) {
            Log.e(TAG, getString(messageRes) + "\n" + details);
        }
        String message = getString(messageRes);
        ConversionState.error(message);
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        if (!NotificationUtils.canPostNotifications(this)) {
            return;
        }
        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPendingIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, NotificationUtils.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setColor(ContextCompat.getColor(this, R.color.danger))
                .setContentTitle(getString(R.string.notification_failed))
                .setContentText(message)
                .setContentIntent(openPendingIntent)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build();
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification);
        } catch (SecurityException exception) {
            Log.w(TAG, "Notifications are not permitted", exception);
        }
    }

    private void requestCancel() {
        if (!running) {
            return;
        }
        cancelled = true;
        FFmpegSession session;
        synchronized (stateLock) {
            session = ffmpegSession;
        }
        if (session != null) {
            FFmpegKit.cancel(session.getSessionId());
        }
        if (NotificationUtils.canPostNotifications(this)) {
            try {
                lastNotifiedProgress = -2;
                Notification notification = buildProgressNotification(0,
                        getString(R.string.notification_cancelling));
                NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification);
            } catch (SecurityException ignored) {
                // The UI still shows the cancelled state.
            }
        }
        ConversionState.update(ConversionState.Status.CONVERTING,
                ConversionState.current().getProgress(), getString(R.string.progress_cancelling));
    }

    @NonNull
    private SavedOutput saveOutput(@NonNull File source) throws IOException, StorageException {
        HistoryRepository repository = HistoryRepository.getInstance(this);
        String baseName = MediaUtils.sanitizeBaseName(sourceName);
        String displayName = baseName + ".mp3";
        int suffix = 2;
        while (repository.findOutputName(displayName) != null && suffix < 100) {
            displayName = baseName + " (" + suffix + ").mp3";
            suffix++;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return saveToMediaStore(source, displayName);
            } catch (Exception exception) {
                Log.w(TAG, "MediaStore save failed, falling back to app storage", exception);
            }
        }
        return saveToAppStorage(source, displayName);
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    @NonNull
    private SavedOutput saveToMediaStore(@NonNull File source, @NonNull String displayName)
            throws IOException, StorageException {
        ContentResolver resolver = getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.TITLE, MediaUtils.stripExtension(displayName));
        values.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_MUSIC + File.separator + "SwitchMp3");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri item = resolver.insert(collection, values);
        if (item == null) {
            throw new IOException("MediaStore refused to create an audio item");
        }

        try {
            try (InputStream input = new BufferedInputStream(new FileInputStream(source));
                 OutputStream output = resolver.openOutputStream(item)) {
                if (output == null) {
                    throw new IOException("MediaStore returned no output stream");
                }
                copyChecked(input, new BufferedOutputStream(output, 256 * 1024));
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            int updated = resolver.update(item, done, null, null);
            if (updated <= 0) {
                throw new IOException("MediaStore did not publish the audio item");
            }
            return new SavedOutput(item, null, displayName, source.length());
        } catch (Exception exception) {
            try {
                resolver.delete(item, null, null);
            } catch (Exception ignored) {
                // Best effort cleanup.
            }
            if (exception instanceof IOException) {
                throw (IOException) exception;
            }
            throw new IOException("Could not write MP3 to MediaStore", exception);
        }
    }

    @NonNull
    private SavedOutput saveToAppStorage(@NonNull File source, @NonNull String displayName)
            throws IOException, StorageException {
        File baseDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC);
        if (baseDir == null) {
            baseDir = new File(getFilesDir(), "Music");
        }
        File targetDir = new File(baseDir, "SwitchMp3");
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("Could not create " + targetDir);
        }
        File target = new File(targetDir, displayName);
        int suffix = 2;
        while (target.exists() && suffix < 100) {
            target = new File(targetDir,
                    MediaUtils.stripExtension(displayName) + " (" + suffix + ").mp3");
            suffix++;
        }
        try (InputStream input = new BufferedInputStream(new FileInputStream(source));
             OutputStream output = new BufferedOutputStream(new FileOutputStream(target))) {
            copyChecked(input, output);
        } catch (Exception exception) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            if (exception instanceof IOException) {
                throw (IOException) exception;
            }
            throw new IOException("Could not write MP3", exception);
        }
        MediaScannerConnection.scanFile(this, new String[]{target.getAbsolutePath()}, null, null);
        Uri uri = FileProvider.getUriForFile(this,
                getPackageName() + ".fileprovider", target);
        return new SavedOutput(uri, target.getAbsolutePath(), target.getName(), target.length());
    }

    private void copyChecked(@NonNull InputStream input, @NonNull OutputStream output)
            throws IOException, CancellationException {
        byte[] buffer = new byte[256 * 1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (cancelled) {
                throw new CancellationException();
            }
            output.write(buffer, 0, read);
        }
        output.flush();
    }

    private void cleanupStaleCache() {
        File cacheDir = getCacheDir();
        File[] files = cacheDir.listFiles();
        if (files == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(12);
        for (File file : files) {
            String name = file.getName();
            if ((name.startsWith("input_") || name.startsWith("mp3_"))
                    && file.lastModified() < cutoff) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    private void acquireWakeLock() {
        try {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            if (powerManager != null) {
                wakeLock = powerManager.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "SwitchMp3:conversion");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(WAKELOCK_TIMEOUT_MS);
            }
        } catch (Exception exception) {
            Log.w(TAG, "Could not acquire wake lock", exception);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
            // Best effort.
        } finally {
            wakeLock = null;
        }
    }

    private static int clampBitrate(int bitrate) {
        if (bitrate <= 0) {
            return 192;
        }
        return bitrate == 128 || bitrate == 192 || bitrate == 320 ? bitrate : 192;
    }

    private static void closeQuietly(@Nullable java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Best effort.
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (running) {
            cancelled = true;
            FFmpegSession session;
            synchronized (stateLock) {
                session = ffmpegSession;
            }
            if (session != null) {
                FFmpegKit.cancel(session.getSessionId());
            }
        }
        releaseWakeLock();
        super.onDestroy();
    }

    private static final class SavedOutput {
        final Uri uri;
        final String localPath;
        final String displayName;
        final long sizeBytes;

        SavedOutput(Uri uri, @Nullable String localPath, String displayName, long sizeBytes) {
            this.uri = uri;
            this.localPath = localPath;
            this.displayName = displayName;
            this.sizeBytes = sizeBytes;
        }
    }

    private static final class StorageException extends Exception {
        StorageException(String message) {
            super(message);
        }
    }

    private static final class ConversionFailure extends Exception {
        final int messageRes;
        final String details;

        ConversionFailure(int messageRes, @Nullable String details) {
            super(details);
            this.messageRes = messageRes;
            this.details = details;
        }
    }
}
