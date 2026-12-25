package com.example.smartcitydigibank;

import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

final class AuditAdapter extends ListAdapter<LocalDb.Audit, AuditAdapter.Holder> {
    private final DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    AuditAdapter() {
        super(new DiffUtil.ItemCallback<LocalDb.Audit>() {
            @Override
            public boolean areItemsTheSame(@NonNull LocalDb.Audit oldRow, @NonNull LocalDb.Audit newRow) {
                return oldRow.row == newRow.row;
            }

            @Override
            public boolean areContentsTheSame(@NonNull LocalDb.Audit oldRow, @NonNull LocalDb.Audit newRow) {
                // A row's identity is stable because the database prohibits edits.
                return oldRow.row == newRow.row;
            }
        });
    }

    void display(List<LocalDb.Audit> replacement) {
        submitList(new ArrayList<>(replacement));
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        TextView item = new TextView(parent.getContext());
        int pad = (int) (10 * item.getResources().getDisplayMetrics().density);
        item.setPadding(0, pad, 0, pad);
        item.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        return new Holder(item);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        LocalDb.Audit row = getItem(position);
        holder.text.setText(holder.text.getContext().getString(R.string.audit_row,
                time.format(Instant.ofEpochMilli(row.timestamp)), row.operation.replace('_', ' '),
                row.outcome, row.elapsedMs));
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView text;
        Holder(TextView text) { super(text); this.text = text; }
    }
}
