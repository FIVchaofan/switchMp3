package com.switchmp3.app.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.switchmp3.app.R;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.player.PlayerActivity;

/** Small shared actions for library rows: in-app playback, sharing and deletion. */
public final class MediaActions {

    public interface OnDeletedListener {
        void onDeleted(boolean fileDeleted);
    }

    private MediaActions() {
    }

    public static void openPlayer(@NonNull Activity activity,
                                  @NonNull ConversionRecord record) {
        Intent intent = new Intent(activity, PlayerActivity.class)
                .putExtra(PlayerActivity.EXTRA_RECORD_ID, record.getId());
        activity.startActivity(intent);
    }

    public static boolean share(@NonNull Activity activity,
                                @NonNull ConversionRecord record) {
        Uri uri = Uri.parse(record.getUri());
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(activity.getString(R.string.type_mp3))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(record.getDisplayName(), uri));
        try {
            activity.startActivity(Intent.createChooser(send,
                    activity.getString(R.string.share_chooser)));
            return true;
        } catch (ActivityNotFoundException | SecurityException exception) {
            return false;
        }
    }

    public static void confirmDelete(@NonNull Activity activity,
                                     @NonNull ConversionRecord record,
                                     @NonNull HistoryRepository repository,
                                     @NonNull OnDeletedListener listener) {
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.delete_title)
                .setMessage(R.string.delete_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete_confirm, (ignored, which) -> {
                    boolean deleted = repository.delete(record);
                    listener.onDeleted(deleted);
                })
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setTextColor(ContextCompat.getColor(activity, R.color.danger)));
        dialog.show();
    }
}
