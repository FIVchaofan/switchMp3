package com.switchmp3.app.ui;

import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.snackbar.Snackbar;
import com.switchmp3.app.R;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.databinding.ActivityFilesBinding;

import java.util.List;

/** Full library screen: play, rename, share and delete every converted file. */
public final class FileManagerActivity extends AppCompatActivity implements HistoryAdapter.Listener {

    private ActivityFilesBinding binding;
    private HistoryRepository repository;
    private HistoryAdapter adapter;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        binding = ActivityFilesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        repository = HistoryRepository.getInstance(this);
        applyInsets();
        binding.backButton.setOnClickListener(view -> finish());

        adapter = new HistoryAdapter(this);
        binding.fileList.setLayoutManager(new LinearLayoutManager(this));
        binding.fileList.setItemAnimator(new DefaultItemAnimator());
        binding.fileList.setAdapter(adapter);

        repository.getRecords().observe(this, this::renderRecords);
    }

    private void applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout());
            view.setPadding(
                    Math.max(bars.left, cutout.left),
                    Math.max(bars.top, cutout.top),
                    Math.max(bars.right, cutout.right),
                    Math.max(bars.bottom, cutout.bottom));
            return windowInsets;
        });
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), binding.root);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        ViewCompat.requestApplyInsets(binding.root);
    }

    private void renderRecords(@Nullable List<ConversionRecord> records) {
        int count = records != null ? records.size() : 0;
        adapter.submitList(records != null ? records : java.util.Collections.emptyList());
        binding.fileCount.setText(getString(R.string.files_count, count));
        boolean empty = count == 0;
        binding.fileList.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onPlay(@NonNull ConversionRecord record) {
        MediaActions.openPlayer(this, record);
    }

    @Override
    public void onRename(@NonNull ConversionRecord record) {
        RenameDialog.show(this, record, repository,
                updated -> showMessage(getString(R.string.renamed, updated.getDisplayName())));
    }

    @Override
    public void onShare(@NonNull ConversionRecord record) {
        if (!MediaActions.share(this, record)) {
            showMessage(R.string.error_share_failed);
        }
    }

    @Override
    public void onDelete(@NonNull ConversionRecord record) {
        MediaActions.confirmDelete(this, record, repository,
                deleted -> showMessage(deleted ? R.string.deleted : R.string.error_generic));
    }

    private void showMessage(@StringRes int messageRes) {
        Snackbar snackbar = Snackbar.make(binding.root, messageRes, Snackbar.LENGTH_SHORT);
        styleSnackbar(snackbar);
        snackbar.show();
    }

    private void showMessage(@NonNull CharSequence message) {
        Snackbar snackbar = Snackbar.make(binding.root, message, Snackbar.LENGTH_SHORT);
        styleSnackbar(snackbar);
        snackbar.show();
    }

    private void styleSnackbar(@NonNull Snackbar snackbar) {
        snackbar.setBackgroundTint(ContextCompat.getColor(this, R.color.surface_high));
        snackbar.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        snackbar.setActionTextColor(ContextCompat.getColor(this, R.color.primary));
    }
}
