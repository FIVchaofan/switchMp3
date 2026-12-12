package com.switchmp3.app;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
import androidx.lifecycle.LiveData;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.snackbar.Snackbar;
import com.switchmp3.app.conversion.ConversionService;
import com.switchmp3.app.conversion.ConversionState;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.databinding.ActivityMainBinding;
import com.switchmp3.app.ui.FileManagerActivity;
import com.switchmp3.app.ui.HistoryAdapter;
import com.switchmp3.app.ui.MediaActions;
import com.switchmp3.app.ui.RenameDialog;
import com.switchmp3.app.util.MediaUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public final class MainActivity extends AppCompatActivity implements HistoryAdapter.Listener {

    private static final String STATE_SELECTED_URI = "state_selected_uri";
    private static final String STATE_BITRATE = "state_bitrate";
    private static final String STATE_PENDING_PERMISSION = "state_pending_permission";
    private static final String PREFS_SETTINGS = "settings";
    private static final String KEY_BITRATE = "bitrate";
    private static final String KEY_NOTIFICATION_ASKED = "notification_asked";

    private ActivityMainBinding binding;
    private HistoryAdapter historyAdapter;
    private HistoryRepository historyRepository;
    private SharedPreferences settings;

    private ActivityResultLauncher<String[]> videoPicker;
    private ActivityResultLauncher<String> notificationPermission;

    private final ExecutorService metadataExecutor = Executors.newSingleThreadExecutor();
    private final AtomicInteger metadataGeneration = new AtomicInteger();

    @Nullable
    private Uri selectedUri;
    @Nullable
    private MediaUtils.VideoInfo selectedVideo;
    private int bitrateKbps = 192;
    private boolean pendingStartAfterPermission;
    private ConversionState.Snapshot lastSnapshot;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        settings = getSharedPreferences(PREFS_SETTINGS, MODE_PRIVATE);
        historyRepository = HistoryRepository.getInstance(this);

        applyInsets();
        registerLaunchers();
        setupViews();
        setupObservers();

        bitrateKbps = normalizeBitrate(settings.getInt(KEY_BITRATE, 192));
        binding.bitrateGroup.check(buttonIdForBitrate(bitrateKbps));
        updateBitrateUi();

        if (savedInstanceState != null) {
            pendingStartAfterPermission =
                    savedInstanceState.getBoolean(STATE_PENDING_PERMISSION, false);
            int restoredBitrate = normalizeBitrate(
                    savedInstanceState.getInt(STATE_BITRATE, bitrateKbps));
            if (restoredBitrate != bitrateKbps) {
                bitrateKbps = restoredBitrate;
                binding.bitrateGroup.check(buttonIdForBitrate(bitrateKbps));
                updateBitrateUi();
            }
            String uri = savedInstanceState.getString(STATE_SELECTED_URI);
            if (uri != null) {
                loadVideo(Uri.parse(uri), true);
            }
        } else {
            handleIncomingIntent(getIntent());
        }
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

    private void registerLaunchers() {
        videoPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                this::onVideoPicked);

        notificationPermission = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (!granted) {
                        showMessage(R.string.notifications_off);
                    }
                    if (pendingStartAfterPermission) {
                        pendingStartAfterPermission = false;
                        startConversionInternal();
                    }
                });
    }

    private void setupViews() {
        historyAdapter = new HistoryAdapter(this);
        binding.historyList.setLayoutManager(new LinearLayoutManager(this));
        binding.historyList.setAdapter(historyAdapter);

        binding.selectCard.setOnClickListener(view -> openVideoPicker());
        binding.convertButton.setOnClickListener(view -> onConvertClicked());
        binding.cancelButton.setOnClickListener(view -> requestCancel());
        binding.manageFilesButton.setOnClickListener(view -> startActivity(
                new Intent(this, FileManagerActivity.class)));

        binding.bitrateGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            int selected = bitrateForButtonId(checkedId);
            if (selected != 0) {
                bitrateKbps = selected;
                settings.edit().putInt(KEY_BITRATE, selected).apply();
                updateBitrateUi();
            }
        });

        binding.convertButton.setEnabled(false);
    }

    private void setupObservers() {
        LiveData<List<ConversionRecord>> records = historyRepository.getRecords();
        records.observe(this, list -> {
            List<ConversionRecord> safeList = list != null ? list : new ArrayList<>();
            List<ConversionRecord> preview = safeList.size() > 4
                    ? new ArrayList<>(safeList.subList(0, 4)) : safeList;
            historyAdapter.submitList(preview);
            boolean empty = safeList.isEmpty();
            binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
            binding.historyList.setVisibility(empty ? View.GONE : View.VISIBLE);
        });

        ConversionState.getLiveData().observe(this, this::renderState);
    }

    private void renderState(@Nullable ConversionState.Snapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        boolean wasRunning = lastSnapshot != null && lastSnapshot.isRunning();
        boolean running = snapshot.isRunning();

        if (running) {
            boolean newlyVisible = binding.progressCard.getVisibility() != View.VISIBLE;
            binding.progressCard.setVisibility(View.VISIBLE);
            binding.progressStatus.setText(progressText(snapshot));
            binding.progressPercent.setText(getString(
                    R.string.progress_percent, snapshot.getProgress()));
            binding.progressBar.setProgressCompat(snapshot.getProgress(), true);
            if (newlyVisible) {
                binding.cancelButton.setEnabled(true);
            }
            setControlsEnabled(false);
            if (!wasRunning) {
                scrollProgressIntoView();
            }
        } else {
            binding.progressCard.setVisibility(View.GONE);
            setControlsEnabled(true);
            switch (snapshot.getStatus()) {
                case SUCCESS:
                    if (snapshot.getRecord() != null
                            && ConversionState.consumeResult(snapshot.getRecord().getId())) {
                        showSuccess(snapshot.getRecord());
                    }
                    break;
                case ERROR:
                    showFailure(snapshot.getError());
                    break;
                case CANCELLED:
                    showMessage(R.string.cancelled);
                    break;
                case IDLE:
                default:
                    break;
            }
        }
        lastSnapshot = snapshot;
    }

    @NonNull
    private String progressText(@NonNull ConversionState.Snapshot snapshot) {
        if (!TextUtils.isEmpty(snapshot.getMessage())) {
            return snapshot.getMessage();
        }
        switch (snapshot.getStatus()) {
            case PREPARING:
                return getString(R.string.progress_preparing);
            case SAVING:
                return getString(R.string.progress_saving);
            case CONVERTING:
            default:
                return getString(R.string.progress_converting);
        }
    }

    private void setControlsEnabled(boolean enabled) {
        binding.selectCard.setEnabled(enabled);
        binding.selectCard.setClickable(enabled);
        binding.selectCard.setFocusable(enabled);
        binding.selectCard.setAlpha(enabled ? 1f : 0.58f);

        setBitrateControlsEnabled(enabled);
        boolean canConvert = enabled && selectedVideo != null && selectedVideo.hasAudio();
        binding.convertButton.setEnabled(canConvert);
    }

    private void setBitrateControlsEnabled(boolean enabled) {
        LinearLayout group = binding.bitrateGroup;
        for (int i = 0; i < group.getChildCount(); i++) {
            group.getChildAt(i).setEnabled(enabled);
        }
    }

    private void scrollProgressIntoView() {
        binding.progressCard.post(() -> {
            int target = binding.progressCard.getTop() - dp(12);
            binding.scrollView.smoothScrollTo(0, Math.max(0, target));
        });
    }

    private void openVideoPicker() {
        if (ConversionState.isRunning()) {
            showMessage(R.string.error_conversion_running);
            return;
        }
        videoPicker.launch(new String[]{"video/*"});
    }

    private void onVideoPicked(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // Some providers only grant access for the current session; that is enough here.
        }
        loadVideo(uri);
    }

    private void loadVideo(@NonNull Uri uri) {
        loadVideo(uri, false);
    }

    private void loadVideo(@NonNull Uri uri, boolean restoreSelection) {
        if (!restoreSelection && ConversionState.isRunning()) {
            showMessage(R.string.error_conversion_running);
            return;
        }
        int generation = metadataGeneration.incrementAndGet();
        selectedUri = uri;
        selectedVideo = null;
        binding.convertButton.setEnabled(false);
        binding.selectIconBox.setVisibility(View.VISIBLE);
        binding.selectedThumb.setVisibility(View.GONE);
        binding.selectedThumb.setImageDrawable(null);
        binding.selectAction.setVisibility(View.GONE);
        binding.selectTitle.setText(R.string.reading_video);
        binding.selectMeta.setText(R.string.reading_video_hint);
        binding.selectMeta.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        binding.selectCard.setContentDescription(getString(R.string.reading_video));
        binding.estimatedSize.setText(R.string.estimated_size_unknown);

        metadataExecutor.execute(() -> {
            MediaUtils.VideoInfo info = null;
            Exception failure = null;
            try {
                info = MediaUtils.readVideo(getApplicationContext(), uri);
            } catch (Exception exception) {
                failure = exception;
            }
            MediaUtils.VideoInfo finalInfo = info;
            Exception finalFailure = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()
                        || generation != metadataGeneration.get()) {
                    return;
                }
                if (finalFailure != null || finalInfo == null) {
                    selectedUri = null;
                    selectedVideo = null;
                    binding.convertButton.setEnabled(false);
                    binding.selectTitle.setText(R.string.select_video);
                    binding.selectMeta.setText(R.string.select_video_hint);
                    binding.selectMeta.setTextColor(
                            ContextCompat.getColor(this, R.color.text_secondary));
                    binding.selectAction.setVisibility(View.GONE);
                    binding.selectIconBox.setVisibility(View.VISIBLE);
                    binding.selectedThumb.setVisibility(View.GONE);
                    binding.estimatedSize.setText(R.string.estimated_size_unknown);
                    showMessage(R.string.file_read_error);
                    return;
                }
                applyVideo(finalInfo);
            });
        });
    }

    private void applyVideo(@NonNull MediaUtils.VideoInfo info) {
        selectedVideo = info;
        binding.selectTitle.setText(info.getDisplayName());
        binding.selectMeta.setText(buildVideoMeta(info));
        binding.selectMeta.setTextColor(ContextCompat.getColor(this,
                info.hasAudio() ? R.color.text_secondary : R.color.danger));
        binding.selectAction.setVisibility(View.VISIBLE);
        binding.selectCard.setContentDescription(info.getDisplayName());

        if (info.getThumbnail() != null) {
            binding.selectedThumb.setImageBitmap(info.getThumbnail());
            binding.selectedThumb.setVisibility(View.VISIBLE);
            binding.selectIconBox.setVisibility(View.GONE);
        } else {
            binding.selectedThumb.setVisibility(View.GONE);
            binding.selectIconBox.setVisibility(View.VISIBLE);
        }

        boolean canConvert = info.hasAudio() && !ConversionState.isRunning();
        binding.convertButton.setEnabled(canConvert);
        setBitrateControlsEnabled(info.hasAudio() && !ConversionState.isRunning());
        updateBitrateUi();
    }

    @NonNull
    private String buildVideoMeta(@NonNull MediaUtils.VideoInfo info) {
        if (!info.hasAudio()) {
            return getString(R.string.no_audio_track);
        }
        List<String> parts = new ArrayList<>();
        if (info.getDurationMs() > 0L) {
            parts.add(getString(R.string.meta_duration,
                    MediaUtils.formatDuration(info.getDurationMs())));
        }
        if (info.getSizeBytes() > 0L) {
            parts.add(MediaUtils.formatBytes(info.getSizeBytes()));
        }
        if (info.getWidth() > 0 && info.getHeight() > 0) {
            parts.add(getString(R.string.meta_resolution, info.getWidth(), info.getHeight()));
        }
        String separator = getString(R.string.meta_separator);
        return parts.isEmpty() ? getString(R.string.meta_selected)
                : TextUtils.join(separator, parts);
    }

    private void updateBitrateUi() {
        switch (bitrateKbps) {
            case 128:
                binding.bitrateHint.setText(R.string.bitrate_128_hint);
                break;
            case 320:
                binding.bitrateHint.setText(R.string.bitrate_320_hint);
                break;
            case 192:
            default:
                binding.bitrateHint.setText(R.string.bitrate_192_hint);
                break;
        }
        if (selectedVideo != null && selectedVideo.getDurationMs() > 0L && selectedVideo.hasAudio()) {
            long estimate = MediaUtils.estimateMp3Size(bitrateKbps, selectedVideo.getDurationMs());
            binding.estimatedSize.setText(
                    getString(R.string.estimated_size, MediaUtils.formatBytes(estimate)));
            binding.estimatedSize.setVisibility(View.VISIBLE);
        } else if (selectedVideo != null && !selectedVideo.hasAudio()) {
            binding.estimatedSize.setVisibility(View.GONE);
        } else {
            binding.estimatedSize.setText(R.string.estimated_size_unknown);
            binding.estimatedSize.setVisibility(View.VISIBLE);
        }
    }

    private void onConvertClicked() {
        if (ConversionState.isRunning()) {
            showMessage(R.string.error_conversion_running);
            return;
        }
        if (selectedVideo == null || selectedUri == null) {
            openVideoPicker();
            return;
        }
        if (!selectedVideo.hasAudio()) {
            showMessage(R.string.error_no_audio);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !settings.getBoolean(KEY_NOTIFICATION_ASKED, false)) {
            pendingStartAfterPermission = true;
            settings.edit().putBoolean(KEY_NOTIFICATION_ASKED, true).apply();
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
            return;
        }

        startConversionInternal();
    }

    private void startConversionInternal() {
        if (selectedVideo == null || selectedUri == null || ConversionState.isRunning()) {
            return;
        }
        ConversionState.begin(getString(R.string.progress_preparing));
        try {
            ContextCompat.startForegroundService(this, ConversionService.createIntent(
                    this,
                    selectedUri,
                    selectedVideo.getDisplayName(),
                    selectedVideo.getDurationMs(),
                    bitrateKbps));
            setControlsEnabled(false);
        } catch (Exception exception) {
            ConversionState.error(getString(R.string.error_generic));
        }
    }

    private void requestCancel() {
        binding.cancelButton.setEnabled(false);
        binding.progressStatus.setText(R.string.progress_cancelling);
        ConversionService.cancel(this);
    }

    private void showSuccess(@NonNull ConversionRecord record) {
        Snackbar snackbar = themedSnackbar(R.string.saved_snackbar, Snackbar.LENGTH_LONG);
        snackbar.setAction(R.string.open, view -> MediaActions.openPlayer(this, record));
        snackbar.show();
    }

    private void showFailure(@Nullable String message) {
        String text = TextUtils.isEmpty(message) ? getString(R.string.error_generic) : message;
        Snackbar snackbar = themedSnackbar(text, Snackbar.LENGTH_LONG);
        if (selectedVideo != null && selectedVideo.hasAudio()
                && !getString(R.string.error_no_audio).equals(text)) {
            snackbar.setAction(R.string.retry, view -> onConvertClicked());
        }
        snackbar.show();
    }

    @Override
    public void onPlay(@NonNull ConversionRecord record) {
        MediaActions.openPlayer(this, record);
    }

    @Override
    public void onShare(@NonNull ConversionRecord record) {
        if (!MediaActions.share(this, record)) {
            showMessage(R.string.error_share_failed);
        }
    }

    @Override
    public void onRename(@NonNull ConversionRecord record) {
        RenameDialog.show(this, record, historyRepository,
                updated -> showMessage(getString(R.string.renamed, updated.getDisplayName())));
    }

    @Override
    public void onDelete(@NonNull ConversionRecord record) {
        MediaActions.confirmDelete(this, record, historyRepository,
                deleted -> showMessage(deleted ? R.string.deleted : R.string.error_generic));
    }

    private void handleIncomingIntent(@Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        Uri uri = extractStream(intent);
        if (uri != null) {
            loadVideo(uri);
        }
    }

    @Nullable
    @SuppressWarnings("deprecation")
    private Uri extractStream(@NonNull Intent intent) {
        ClipData clipData = intent.getClipData();
        if (clipData != null && clipData.getItemCount() > 0
                && clipData.getItemAt(0).getUri() != null) {
            return clipData.getItemAt(0).getUri();
        }
        Parcelable extra;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extra = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        } else {
            extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        }
        return extra instanceof Uri ? (Uri) extra : null;
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void showMessage(@StringRes int messageRes) {
        themedSnackbar(messageRes, Snackbar.LENGTH_SHORT).show();
    }

    private void showMessage(@NonNull CharSequence message) {
        themedSnackbar(message, Snackbar.LENGTH_SHORT).show();
    }

    @NonNull
    private Snackbar themedSnackbar(@StringRes int messageRes, int duration) {
        return themedSnackbar(getString(messageRes), duration);
    }

    @NonNull
    private Snackbar themedSnackbar(@NonNull CharSequence message, int duration) {
        Snackbar snackbar = Snackbar.make(binding.root, message, duration);
        snackbar.setBackgroundTint(ContextCompat.getColor(this, R.color.surface_high));
        snackbar.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        snackbar.setActionTextColor(ContextCompat.getColor(this, R.color.primary));
        return snackbar;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (selectedUri != null) {
            outState.putString(STATE_SELECTED_URI, selectedUri.toString());
        }
        outState.putInt(STATE_BITRATE, bitrateKbps);
        outState.putBoolean(STATE_PENDING_PERMISSION, pendingStartAfterPermission);
    }

    @Override
    protected void onDestroy() {
        metadataGeneration.incrementAndGet();
        metadataExecutor.shutdownNow();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int normalizeBitrate(int bitrate) {
        return bitrate == 128 || bitrate == 320 ? bitrate : 192;
    }

    private static int buttonIdForBitrate(int bitrate) {
        switch (bitrate) {
            case 128:
                return R.id.bitrate128;
            case 320:
                return R.id.bitrate320;
            case 192:
            default:
                return R.id.bitrate192;
        }
    }

    private static int bitrateForButtonId(int id) {
        if (id == R.id.bitrate128) {
            return 128;
        }
        if (id == R.id.bitrate192) {
            return 192;
        }
        if (id == R.id.bitrate320) {
            return 320;
        }
        return 0;
    }
}
