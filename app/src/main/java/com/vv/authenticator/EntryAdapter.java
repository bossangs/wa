package com.vv.authenticator;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class EntryAdapter extends RecyclerView.Adapter<EntryAdapter.VH> {

    public interface Listener {
        void onCopy(Entry entry);

        void onDeleteRequest(Entry entry);
    }

    private final List<Entry> items = new ArrayList<>();
    private final RecyclerView recyclerView;
    private final Listener listener;

    public EntryAdapter(RecyclerView recyclerView, Listener listener) {
        this.recyclerView = recyclerView;
        this.listener = listener;
    }

    public void setItems(List<Entry> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_entry, parent, false);
        return new VH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Entry entry = items.get(position);
        holder.tvName.setText(entry.title());
        if (entry.issuer == null || entry.issuer.trim().isEmpty()) {
            holder.tvIssuer.setVisibility(View.GONE);
        } else {
            holder.tvIssuer.setVisibility(View.VISIBLE);
            holder.tvIssuer.setText(entry.issuer);
        }
        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onCopy(items.get(pos));
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onDeleteRequest(items.get(pos));
            }
            return true;
        });
        holder.btnDelete.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onDeleteRequest(items.get(pos));
            }
        });
        bindTicking(holder, entry);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    /** 每秒刷新当前可见条目的验证码与倒计时。 */
    public void tick() {
        if (recyclerView == null) {
            return;
        }
        for (int i = 0; i < recyclerView.getChildCount(); i++) {
            RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && pos < items.size() && holder instanceof VH) {
                bindTicking((VH) holder, items.get(pos));
            }
        }
    }

    private void bindTicking(VH holder, Entry entry) {
        long now = System.currentTimeMillis();
        String code = Totp.currentCode(entry.secret, entry.digits, entry.period, entry.algorithm);
        holder.tvCode.setText(Totp.withSpace(code));

        long period = entry.period > 0 ? entry.period : 30;
        long left = period - ((now / 1000L) % period);
        if (left <= 0) {
            left = period;
        }
        holder.progress.setMax((int) period);
        holder.progress.setProgress((int) left);
        holder.tvRemain.setText(left + "秒");

        int colorRes = left <= 5 ? R.color.accent_red : R.color.brand;
        holder.progress.setProgressTintList(ColorStateList.valueOf(
                ContextCompat.getColor(holder.itemView.getContext(), colorRes)));
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView tvName;
        final TextView tvIssuer;
        final TextView tvCode;
        final TextView tvRemain;
        final ProgressBar progress;
        final ImageButton btnDelete;

        VH(@NonNull View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tvName);
            tvIssuer = itemView.findViewById(R.id.tvIssuer);
            tvCode = itemView.findViewById(R.id.tvCode);
            tvRemain = itemView.findViewById(R.id.tvRemain);
            progress = itemView.findViewById(R.id.progress);
            btnDelete = itemView.findViewById(R.id.btnDelete);
        }
    }
}
