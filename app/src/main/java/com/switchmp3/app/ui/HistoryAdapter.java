package com.switchmp3.app.ui;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.switchmp3.app.R;
import com.switchmp3.app.data.ConversionRecord;
import com.switchmp3.app.databinding.ItemHistoryBinding;
import com.switchmp3.app.util.MediaUtils;

import java.util.ArrayList;
import java.util.List;

public final class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder> {

    public interface Listener {
        void onPlay(@NonNull ConversionRecord record);

        void onRename(@NonNull ConversionRecord record);

        void onShare(@NonNull ConversionRecord record);

        void onDelete(@NonNull ConversionRecord record);
    }

    private final Listener listener;
    private final ArrayList<ConversionRecord> items = new ArrayList<>();

    public HistoryAdapter(@NonNull Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submitList(@NonNull List<ConversionRecord> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).getId().hashCode();
    }

    @NonNull
    @Override
    public HistoryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemHistoryBinding binding = ItemHistoryBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new HistoryViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull HistoryViewHolder holder, int position) {
        holder.bind(items.get(position), listener);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class HistoryViewHolder extends RecyclerView.ViewHolder {
        private final ItemHistoryBinding binding;

        HistoryViewHolder(@NonNull ItemHistoryBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(@NonNull ConversionRecord record, @NonNull Listener listener) {
            binding.historyTitle.setText(record.getDisplayName());
            binding.historyMeta.setText(binding.getRoot().getContext().getString(
                    R.string.history_meta,
                    record.getBitrateKbps(),
                    MediaUtils.formatDuration(record.getDurationMs()),
                    MediaUtils.formatBytes(record.getSizeBytes())));

            String displayName = record.getDisplayName();
            binding.getRoot().setContentDescription(binding.getRoot().getContext().getString(
                    R.string.content_desc_play, displayName));
            binding.getRoot().setOnClickListener(view -> listener.onPlay(record));
            binding.renameButton.setOnClickListener(view -> listener.onRename(record));
            binding.shareButton.setOnClickListener(view -> listener.onShare(record));
            binding.deleteButton.setOnClickListener(view -> listener.onDelete(record));

            binding.renameButton.setContentDescription(binding.getRoot().getContext().getString(
                    R.string.content_desc_rename, displayName));
            binding.shareButton.setContentDescription(binding.getRoot().getContext().getString(
                    R.string.content_desc_share, displayName));
            binding.deleteButton.setContentDescription(binding.getRoot().getContext().getString(
                    R.string.content_desc_delete, displayName));
        }
    }
}
