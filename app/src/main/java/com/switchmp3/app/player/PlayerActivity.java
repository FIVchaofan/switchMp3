package com.switchmp3.app.player;

import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.snackbar.Snackbar;
import com.switchmp3.app.R;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.data.HistoryRepository;
import com.switchmp3.app.databinding.ActivityPlayerBinding;
import com.switchmp3.app.ui.MediaActions;
import com.switchmp3.app.util.MediaUtils;

/** In-app audio player for a converted MP3. */
public final class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_RECORD_ID = "extra_record_id";

    private ActivityPlayerBinding binding;
    private HistoryRepository historyRepository;
    private ConversionRecord record;

    private MediaPlayer player;
    private boolean prepared;
    private boolean userSeeking;
    private boolean resumeOnStart;
    private boolean activityStarted;
    private int durationMs;
    private int pendingSeekMs;

    private final Handler progressHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (!prepared || player == null) {
                return;
            }
            updateProgress();
            progressHandler.postDelayed(this, 250L);
        }
    };

    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        binding = ActivityPlayerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        applyInsets();
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        historyRepository = HistoryRepository.getInstance(this);

        String recordId = getIntent().getStringExtra(EXTRA_RECORD_ID);
        record = recordId != null ? historyRepository.findById(recordId) : null;
        if (record == null) {
            Toast.makeText(this, R.string.player_missing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        binding.title.setText(record.getDisplayName());
        binding.meta.setText(getString(
                R.string.player_meta,
                record.getBitrateKbps(),
                MediaUtils.formatDuration(record.getDurationMs())));
        binding.totalTime.setText(MediaUtils.formatDuration(record.getDurationMs()));
        setupControls();
        setupAudioFocus();
        preparePlayer();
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

    private void setupControls() {
        binding.backButton.setOnClickListener(view -> finish());
        binding.shareButton.setOnClickListener(view -> {
            if (!MediaActions.share(this, record)) {
                showMessage(R.string.player_share_failed);
            }
        });
        binding.playButton.setOnClickListener(view -> {
            if (!prepared || player == null) {
                return;
            }
            if (player.isPlaying()) {
                pausePlayback(true);
            } else {
                startPlayback();
            }
        });
        binding.rewindButton.setOnClickListener(view -> skipBy(-10_000));
        binding.forwardButton.setOnClickListener(view -> skipBy(10_000));

        binding.seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || durationMs <= 0) {
                    return;
                }
                pendingSeekMs = (int) (durationMs * (progress / 1000d));
                binding.currentTime.setText(MediaUtils.formatDuration(pendingSeekMs));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                userSeeking = false;
                if (prepared && player != null) {
                    player.seekTo(Math.max(0, Math.min(durationMs, pendingSeekMs)));
                    updateProgress();
                }
            }
        });
    }

    private void setupAudioFocus() {
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(this::onAudioFocusChanged)
                .build();
    }

    private void preparePlayer() {
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            player.setOnPreparedListener(mediaPlayer -> {
                prepared = true;
                durationMs = Math.max(0, mediaPlayer.getDuration());
                if (durationMs <= 0L) {
                    durationMs = (int) Math.max(0L, record.getDurationMs());
                }
                binding.totalTime.setText(MediaUtils.formatDuration(durationMs));
                if (pendingSeekMs > 0) {
                    mediaPlayer.seekTo(Math.min(pendingSeekMs, durationMs));
                }
                startPlayback();
            });
            player.setOnCompletionListener(mediaPlayer -> {
                updatePlayPauseUi(false);
                stopProgressUpdates();
                clearKeepScreenOn();
                pendingSeekMs = 0;
                mediaPlayer.seekTo(0);
                binding.seekBar.setProgress(0);
                binding.currentTime.setText(MediaUtils.formatDuration(0));
                abandonAudioFocus();
            });
            player.setOnErrorListener((mediaPlayer, what, extra) -> {
                prepared = false;
                updatePlayPauseUi(false);
                stopProgressUpdates();
                clearKeepScreenOn();
                showMessage(R.string.player_error);
                binding.playButton.setEnabled(false);
                binding.rewindButton.setEnabled(false);
                binding.forwardButton.setEnabled(false);
                return true;
            });
            player.setDataSource(this, Uri.parse(record.getUri()));
            player.prepareAsync();
        } catch (Exception exception) {
            prepared = false;
            showMessage(R.string.player_error);
            binding.playButton.setEnabled(false);
            binding.rewindButton.setEnabled(false);
            binding.forwardButton.setEnabled(false);
        }
    }

    private void onAudioFocusChanged(int focusChange) {
        if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            if (player != null) {
                player.setVolume(1f, 1f);
            }
        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (player != null && player.isPlaying()) {
                pausePlayback(false);
            }
        }
    }

    private void startPlayback() {
        if (!prepared || player == null) {
            return;
        }
        if (!activityStarted) {
            resumeOnStart = true;
            return;
        }
        if (audioManager != null && focusRequest != null) {
            audioManager.requestAudioFocus(focusRequest);
        }
        player.start();
        updatePlayPauseUi(true);
        startProgressUpdates();
        keepScreenOn();
    }

    private void pausePlayback(boolean abandonFocus) {
        if (player != null && player.isPlaying()) {
            player.pause();
        }
        updatePlayPauseUi(false);
        stopProgressUpdates();
        clearKeepScreenOn();
        if (abandonFocus) {
            abandonAudioFocus();
        }
    }

    private void skipBy(int deltaMs) {
        if (!prepared || player == null || durationMs <= 0) {
            return;
        }
        int target = Math.max(0, Math.min(durationMs,
                player.getCurrentPosition() + deltaMs));
        player.seekTo(target);
        pendingSeekMs = target;
        updateProgress();
    }

    private void updateProgress() {
        if (!prepared || player == null || userSeeking) {
            return;
        }
        int position = Math.max(0, player.getCurrentPosition());
        if (durationMs > 0) {
            binding.seekBar.setProgress(
                    (int) Math.min(1000L, position * 1000L / durationMs));
        }
        binding.currentTime.setText(MediaUtils.formatDuration(position));
    }

    private void startProgressUpdates() {
        progressHandler.removeCallbacks(progressTicker);
        progressHandler.post(progressTicker);
    }

    private void stopProgressUpdates() {
        progressHandler.removeCallbacks(progressTicker);
    }

    private void updatePlayPauseUi(boolean playing) {
        binding.playButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        binding.playButton.setContentDescription(getString(
                playing ? R.string.player_pause : R.string.player_play));
    }

    private void keepScreenOn() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void clearKeepScreenOn() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void abandonAudioFocus() {
        if (audioManager != null && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        }
    }

    private void showMessage(int messageRes) {
        Snackbar snackbar = Snackbar.make(binding.root, messageRes, Snackbar.LENGTH_LONG);
        snackbar.setBackgroundTint(ContextCompat.getColor(this, R.color.surface_high));
        snackbar.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
        snackbar.show();
    }

    @Override
    protected void onStart() {
        super.onStart();
        activityStarted = true;
        if (resumeOnStart && prepared) {
            resumeOnStart = false;
            startPlayback();
        }
    }

    @Override
    protected void onStop() {
        activityStarted = false;
        if (player != null && player.isPlaying()) {
            resumeOnStart = true;
            pausePlayback(true);
        } else {
            resumeOnStart = false;
            clearKeepScreenOn();
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        stopProgressUpdates();
        clearKeepScreenOn();
        abandonAudioFocus();
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
                // Already released or not prepared.
            }
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
