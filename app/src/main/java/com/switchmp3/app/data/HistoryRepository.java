package com.switchmp3.app.data;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Small, dependency-free history store backed by SharedPreferences. The media file itself
 * lives in the public Music collection (Android 10+) or app-scoped external storage.
 */
public final class HistoryRepository {

    private static final String TAG = "HistoryRepository";
    private static final String PREFS = "conversion_history";
    private static final String KEY_RECORDS = "records_v1";
    private static final int MAX_RECORDS = 100;

    private static volatile HistoryRepository instance;

    private final Context appContext;
    private final SharedPreferences preferences;
    private final ArrayList<ConversionRecord> cache = new ArrayList<>();
    private final MutableLiveData<List<ConversionRecord>> records = new MutableLiveData<>();

    private HistoryRepository(@NonNull Context context) {
        appContext = context.getApplicationContext();
        preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
        records.setValue(Collections.unmodifiableList(new ArrayList<>(cache)));
    }

    @NonNull
    public static HistoryRepository getInstance(@NonNull Context context) {
        HistoryRepository local = instance;
        if (local == null) {
            synchronized (HistoryRepository.class) {
                local = instance;
                if (local == null) {
                    local = new HistoryRepository(context);
                    instance = local;
                }
            }
        }
        return local;
    }

    @NonNull
    public LiveData<List<ConversionRecord>> getRecords() {
        return records;
    }

    @Nullable
    public synchronized ConversionRecord findById(@NonNull String id) {
        for (ConversionRecord record : cache) {
            if (record.getId().equals(id)) {
                return record;
            }
        }
        return null;
    }

    public synchronized void add(@NonNull ConversionRecord record) {
        cache.removeIf(item -> item.getId().equals(record.getId()));
        cache.add(0, record);
        while (cache.size() > MAX_RECORDS) {
            cache.remove(cache.size() - 1);
        }
        persistLocked();
        publishLocked();
    }

    public synchronized void remove(@NonNull String id) {
        if (cache.removeIf(item -> item.getId().equals(id))) {
            persistLocked();
            publishLocked();
        }
    }

    /**
     * Deletes the actual MP3 as well as its history entry. A missing file is not treated as
     * an error: the important part is that the stale entry disappears.
     */
    public boolean delete(@NonNull ConversionRecord record) {
        boolean deleted = true;
        try {
            if (record.getLocalPath() != null) {
                File file = new File(record.getLocalPath());
                deleted = !file.exists() || file.delete();
            } else {
                ContentResolver resolver = appContext.getContentResolver();
                int rows = resolver.delete(Uri.parse(record.getUri()), null, null);
                deleted = rows >= 0;
            }
        } catch (Exception exception) {
            Log.w(TAG, "Could not delete " + record.getUri(), exception);
            deleted = false;
        }
        remove(record.getId());
        return deleted;
    }

    @Nullable
    public synchronized String findOutputName(@NonNull String displayName) {
        for (ConversionRecord record : cache) {
            if (record.getDisplayName().equalsIgnoreCase(displayName)) {
                return record.getDisplayName();
            }
        }
        return null;
    }

    public synchronized boolean isNameTaken(@NonNull String displayName,
                                             @Nullable String excludeRecordId) {
        for (ConversionRecord record : cache) {
            if (excludeRecordId != null && record.getId().equals(excludeRecordId)) {
                continue;
            }
            if (record.getDisplayName().equalsIgnoreCase(displayName)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    public synchronized ConversionRecord rename(@NonNull String recordId,
                                                @NonNull String newDisplayName,
                                                @NonNull String newUri,
                                                @Nullable String newLocalPath) {
        for (int i = 0; i < cache.size(); i++) {
            ConversionRecord current = cache.get(i);
            if (!current.getId().equals(recordId)) {
                continue;
            }
            ConversionRecord updated = current.renamed(
                    newDisplayName, newUri, newLocalPath);
            cache.set(i, updated);
            persistLocked();
            publishLocked();
            return updated;
        }
        return null;
    }

    private void load() {
        String raw = preferences.getString(KEY_RECORDS, null);
        if (raw == null) {
            return;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);
                ConversionRecord record = ConversionRecord.fromJson(object);
                if (record != null) {
                    cache.add(record);
                }
            }
        } catch (Exception exception) {
            Log.w(TAG, "Could not read conversion history", exception);
        }
    }

    private void persistLocked() {
        JSONArray array = new JSONArray();
        for (ConversionRecord record : cache) {
            try {
                array.put(record.toJson());
            } catch (Exception exception) {
                Log.w(TAG, "Could not serialize history entry", exception);
            }
        }
        preferences.edit().putString(KEY_RECORDS, array.toString()).apply();
    }

    private void publishLocked() {
        records.postValue(Collections.unmodifiableList(new ArrayList<>(cache)));
    }
}
