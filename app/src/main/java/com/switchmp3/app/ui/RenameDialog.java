package com.switchmp3.app.ui;

import android.app.Activity;
import android.content.ContentValues;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;
import com.switchmp3.app.R;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.databinding.DialogRenameBinding;
import com.switchmp3.app.util.MediaUtils;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared rename dialog used by the main screen and the file manager. It changes both the
 * physical file and the persisted history entry.
 */
public final class RenameDialog {

    private static final String TAG = "RenameDialog";

    public interface OnRenamedListener {
        void onRenamed(@NonNull ConversionRecord updated);
    }

    private RenameDialog() {
    }

    public static void show(@NonNull Activity activity,
                            @NonNull ConversionRecord record,
                            @NonNull HistoryRepository repository,
                            @NonNull OnRenamedListener listener) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        DialogRenameBinding binding = DialogRenameBinding.inflate(activity.getLayoutInflater());
        String currentBase = MediaUtils.stripExtension(record.getDisplayName());
        binding.nameInput.setText(currentBase);
        binding.nameInput.setSelection(0, currentBase.length());

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.rename_title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.rename_confirm, null)
                .create();

        dialog.setOnShowListener(ignored -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            positive.setTextColor(ContextCompat.getColor(activity, R.color.primary));
            negative.setTextColor(ContextCompat.getColor(activity, R.color.text_secondary));

            positive.setOnClickListener(view -> {
                CharSequence rawInput = binding.nameInput.getText();
                String baseName = validateRename(
                        activity,
                        rawInput != null ? rawInput.toString() : "",
                        record,
                        repository,
                        binding.nameLayout);
                if (baseName == null) {
                    return;
                }
                String newDisplayName = baseName + ".mp3";
                if (newDisplayName.equals(record.getDisplayName())) {
                    dialog.dismiss();
                    return;
                }

                positive.setEnabled(false);
                binding.nameInput.setEnabled(false);
                ExecutorService executor = Executors.newSingleThreadExecutor();
                executor.execute(() -> {
                    try {
                        RenameResult result = renameAudioFile(
                                activity, record, newDisplayName, baseName);
                        ConversionRecord updated = null;
                        if (result.success) {
                            updated = repository.rename(
                                    record.getId(),
                                    newDisplayName,
                                    result.uri.toString(),
                                    result.localPath);
                        }
                        RenameResult finalResult = result;
                        ConversionRecord finalUpdated = updated;
                        activity.runOnUiThread(() -> {
                            if (activity.isFinishing() || activity.isDestroyed()) {
                                return;
                            }
                            if (finalResult.success && finalUpdated != null) {
                                dialog.dismiss();
                                listener.onRenamed(finalUpdated);
                            } else {
                                positive.setEnabled(true);
                                binding.nameInput.setEnabled(true);
                                int errorRes = finalResult.errorRes != 0
                                        ? finalResult.errorRes : R.string.rename_failed;
                                binding.nameLayout.setError(activity.getString(errorRes));
                            }
                        });
                    } finally {
                        executor.shutdown();
                    }
                });
            });

            binding.nameInput.setOnEditorActionListener((view, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    positive.performClick();
                    return true;
                }
                return false;
            });
            binding.nameInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                    // No-op.
                }

                @Override
                public void onTextChanged(CharSequence text, int start, int before, int count) {
                    if (binding.nameLayout.getError() != null) {
                        binding.nameLayout.setError(null);
                    }
                }

                @Override
                public void afterTextChanged(Editable editable) {
                    // No-op.
                }
            });
            binding.nameInput.requestFocus();
            Window window = dialog.getWindow();
            if (window != null) {
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    @Nullable
    private static String validateRename(@NonNull Activity activity,
                                         @NonNull String rawInput,
                                         @NonNull ConversionRecord record,
                                         @NonNull HistoryRepository repository,
                                         @NonNull TextInputLayout inputLayout) {
        String value = rawInput.trim();
        if (value.toLowerCase(Locale.ROOT).endsWith(".mp3")) {
            value = value.substring(0, value.length() - 4).trim();
        }
        if (value.isEmpty()) {
            inputLayout.setError(activity.getString(R.string.rename_empty));
            return null;
        }
        if (value.length() > 60) {
            inputLayout.setError(activity.getString(R.string.rename_too_long));
            return null;
        }
        if (value.startsWith(".") || value.endsWith(".")
                || value.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*")) {
            inputLayout.setError(activity.getString(R.string.rename_invalid));
            return null;
        }
        String newDisplayName = value + ".mp3";
        if (repository.isNameTaken(newDisplayName, record.getId())) {
            inputLayout.setError(activity.getString(R.string.rename_taken));
            return null;
        }
        inputLayout.setError(null);
        return value;
    }

    @NonNull
    private static RenameResult renameAudioFile(@NonNull Activity activity,
                                                @NonNull ConversionRecord record,
                                                @NonNull String newDisplayName,
                                                @NonNull String newBaseName) {
        try {
            if (record.getLocalPath() != null) {
                File source = new File(record.getLocalPath());
                if (!source.exists()) {
                    return RenameResult.failure(R.string.rename_file_missing);
                }
                File target = new File(source.getParentFile(), newDisplayName);
                if (target.exists()) {
                    return RenameResult.failure(R.string.rename_taken);
                }
                if (!source.renameTo(target)) {
                    return RenameResult.failure(R.string.rename_failed);
                }
                Uri newUri = FileProvider.getUriForFile(
                        activity.getApplicationContext(),
                        activity.getPackageName() + ".fileprovider",
                        target);
                return RenameResult.success(newUri, target.getAbsolutePath());
            }

            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, newDisplayName);
            values.put(MediaStore.MediaColumns.TITLE, newBaseName);
            int updated = activity.getApplicationContext().getContentResolver().update(
                    Uri.parse(record.getUri()), values, null, null);
            if (updated <= 0) {
                return RenameResult.failure(R.string.rename_file_missing);
            }
            return RenameResult.success(Uri.parse(record.getUri()), null);
        } catch (Exception exception) {
            Log.w(TAG, "Could not rename " + record.getUri(), exception);
            return RenameResult.failure(R.string.rename_failed);
        }
    }

    private static final class RenameResult {
        final boolean success;
        final Uri uri;
        final String localPath;
        final int errorRes;

        private RenameResult(boolean success, @Nullable Uri uri,
                             @Nullable String localPath, int errorRes) {
            this.success = success;
            this.uri = uri;
            this.localPath = localPath;
            this.errorRes = errorRes;
        }

        static RenameResult success(@NonNull Uri uri, @Nullable String localPath) {
            return new RenameResult(true, uri, localPath, 0);
        }

        static RenameResult failure(int errorRes) {
            return new RenameResult(false, null, null, errorRes);
        }
    }
}
