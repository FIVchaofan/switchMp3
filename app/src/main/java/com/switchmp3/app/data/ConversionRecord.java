package com.switchmp3.app.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * A finished MP3 conversion. Everything needed to render the history list is stored here,
 * so the list survives process death without touching the media database.
 */
public final class ConversionRecord {

    private final String id;
    private final String displayName;
    private final String sourceName;
    private final String uri;
    private final String localPath;
    private final long durationMs;
    private final long sizeBytes;
    private final long createdAt;
    private final int bitrateKbps;

    public ConversionRecord(@NonNull String id,
                            @NonNull String displayName,
                            @NonNull String sourceName,
                            @NonNull String uri,
                            @Nullable String localPath,
                            long durationMs,
                            long sizeBytes,
                            long createdAt,
                            int bitrateKbps) {
        this.id = id;
        this.displayName = displayName;
        this.sourceName = sourceName;
        this.uri = uri;
        this.localPath = localPath;
        this.durationMs = durationMs;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
        this.bitrateKbps = bitrateKbps;
    }

    @NonNull
    public String getId() {
        return id;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    @NonNull
    public String getSourceName() {
        return sourceName;
    }

    @NonNull
    public String getUri() {
        return uri;
    }

    @Nullable
    public String getLocalPath() {
        return localPath;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public int getBitrateKbps() {
        return bitrateKbps;
    }

    @NonNull
    public ConversionRecord renamed(@NonNull String newDisplayName,
                                    @NonNull String newUri,
                                    @Nullable String newLocalPath) {
        return new ConversionRecord(
                id,
                newDisplayName,
                sourceName,
                newUri,
                newLocalPath,
                durationMs,
                sizeBytes,
                createdAt,
                bitrateKbps);
    }

    @NonNull
    public JSONObject toJson() throws JSONException {
        JSONObject object = new JSONObject();
        object.put("id", id);
        object.put("displayName", displayName);
        object.put("sourceName", sourceName);
        object.put("uri", uri);
        if (localPath != null) {
            object.put("localPath", localPath);
        }
        object.put("durationMs", durationMs);
        object.put("sizeBytes", sizeBytes);
        object.put("createdAt", createdAt);
        object.put("bitrateKbps", bitrateKbps);
        return object;
    }

    @Nullable
    public static ConversionRecord fromJson(@Nullable JSONObject object) {
        if (object == null) {
            return null;
        }
        String uri = object.optString("uri", "");
        String displayName = object.optString("displayName", "");
        if (uri.isEmpty() || displayName.isEmpty()) {
            return null;
        }
        String id = object.optString("id", "");
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString();
        }
        String sourceName = object.optString("sourceName", displayName);
        String localPath = object.has("localPath") && !object.isNull("localPath")
                ? object.optString("localPath", null) : null;
        return new ConversionRecord(
                id,
                displayName,
                sourceName,
                uri,
                localPath,
                object.optLong("durationMs", 0L),
                object.optLong("sizeBytes", 0L),
                object.optLong("createdAt", System.currentTimeMillis()),
                object.optInt("bitrateKbps", 192)
        );
    }
}
