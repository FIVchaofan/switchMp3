package com.switchmp3.app.util;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;

public final class MediaUtils {

    private MediaUtils() {
    }

    public static final class VideoInfo {
        private final Uri uri;
        private final String displayName;
        private final long durationMs;
        private final long sizeBytes;
        private final int width;
        private final int height;
        private final boolean hasAudio;
        private final Bitmap thumbnail;

        VideoInfo(@NonNull Uri uri, @NonNull String displayName, long durationMs, long sizeBytes,
                  int width, int height, boolean hasAudio, @Nullable Bitmap thumbnail) {
            this.uri = uri;
            this.displayName = displayName;
            this.durationMs = durationMs;
            this.sizeBytes = sizeBytes;
            this.width = width;
            this.height = height;
            this.hasAudio = hasAudio;
            this.thumbnail = thumbnail;
        }

        @NonNull
        public Uri getUri() {
            return uri;
        }

        @NonNull
        public String getDisplayName() {
            return displayName;
        }

        public long getDurationMs() {
            return durationMs;
        }

        public long getSizeBytes() {
            return sizeBytes;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public boolean hasAudio() {
            return hasAudio;
        }

        @Nullable
        public Bitmap getThumbnail() {
            return thumbnail;
        }
    }

    @NonNull
    public static VideoInfo readVideo(@NonNull Context context, @NonNull Uri uri) {
        ContentResolver resolver = context.getContentResolver();
        String displayName = queryDisplayName(resolver, uri);
        long size = querySize(resolver, uri);

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            long duration = parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION));
            int width = (int) parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int height = (int) parseLong(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String hasAudioValue = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            boolean hasAudio = !"no".equalsIgnoreCase(hasAudioValue);
            Boolean scannedAudio = scanForAudioTrack(context, uri);
            if (scannedAudio != null) {
                hasAudio = scannedAudio;
            }

            Bitmap thumbnail = null;
            try {
                thumbnail = extractThumbnail(retriever);
            } catch (Exception ignored) {
                // A missing thumbnail is not fatal; the UI keeps its video icon.
            }

            return new VideoInfo(uri, displayName, duration, size, width, height, hasAudio, thumbnail);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Cannot read video metadata", exception);
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // Best effort.
            }
        }
    }

    /**
     * Returns true when an audio track is present, false when the container was read
     * successfully but has none, and null when the container could not be inspected.
     */
    @Nullable
    private static Boolean scanForAudioTrack(@NonNull Context context, @NonNull Uri uri) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(context, uri, null);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    return Boolean.TRUE;
                }
            }
            return Boolean.FALSE;
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                extractor.release();
            } catch (Exception ignored) {
                // Best effort.
            }
        }
    }

    @Nullable
    private static Bitmap extractThumbnail(@NonNull MediaMetadataRetriever retriever) {        int maxEdge = 320;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            return retriever.getScaledFrameAtTime(
                    0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxEdge, maxEdge);
        }
        Bitmap frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
        if (frame == null) {
            return null;
        }
        int width = frame.getWidth();
        int height = frame.getHeight();
        float scale = Math.min(1f, maxEdge / (float) Math.max(width, height));
        if (scale >= 1f) {
            return frame;
        }
        Bitmap scaled = Bitmap.createScaledBitmap(
                frame, Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), true);
        if (scaled != frame) {
            frame.recycle();
        }
        return scaled;
    }

    @NonNull
    public static String queryDisplayName(@NonNull ContentResolver resolver, @NonNull Uri uri) {
        try (Cursor cursor = resolver.query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String value = cursor.getString(index);
                    if (!TextUtils.isEmpty(value)) {
                        return value;
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall back to the URI path below.
        }
        String fallback = uri.getLastPathSegment();
        return TextUtils.isEmpty(fallback) ? "video" : fallback;
    }

    public static long querySize(@NonNull ContentResolver resolver, @NonNull Uri uri) {
        try (Cursor cursor = resolver.query(uri,
                new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (index >= 0 && !cursor.isNull(index)) {
                    return cursor.getLong(index);
                }
            }
        } catch (Exception ignored) {
            // Unknown size is fine.
        }
        return 0L;
    }

    public static long readDurationMs(@NonNull Context context, @NonNull Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            return parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception ignored) {
            return 0L;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // Best effort.
            }
        }
    }

    private static long parseLong(@Nullable String value) {
        if (TextUtils.isEmpty(value)) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    @NonNull
    public static String formatDuration(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs) / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    @NonNull
    public static String formatBytes(long bytes) {
        if (bytes <= 0L) {
            return "0 MB";
        }
        double value = bytes;
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.getDefault(), "%.0f KB", value / 1024d);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.getDefault(), "%.1f MB", value / (1024d * 1024d));
        }
        return String.format(Locale.getDefault(), "%.2f GB", value / (1024d * 1024d * 1024d));
    }

    public static long estimateMp3Size(int bitrateKbps, long durationMs) {
        if (bitrateKbps <= 0 || durationMs <= 0L) {
            return 0L;
        }
        return Math.round((durationMs / 1000d) * bitrateKbps * 125d);
    }

    @NonNull
    public static String stripExtension(@NonNull String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            return name.substring(0, dot);
        }
        return name;
    }

    @NonNull
    public static String sanitizeBaseName(@NonNull String name) {
        String base = stripExtension(name).trim();
        base = base.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        base = base.replaceAll("\\s+", " ").trim();
        while (base.startsWith(".")) {
            base = base.substring(1);
        }
        if (base.isEmpty()) {
            base = "音频";
        }
        if (base.length() > 80) {
            base = base.substring(0, 80).trim();
        }
        return base;
    }

    @NonNull
    public static String extensionOf(@NonNull String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            String extension = name.substring(dot + 1).toLowerCase(Locale.US);
            if (extension.matches("[a-z0-9]{1,8}")) {
                return extension;
            }
        }
        return "mp4";
    }
}
