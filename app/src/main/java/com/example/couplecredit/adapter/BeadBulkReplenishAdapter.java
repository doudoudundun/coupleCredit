package com.example.couplecredit.adapter;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.utils.BeadUtils;
import com.example.couplecredit.viewmodel.BeadInventoryViewModel;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class BeadBulkReplenishAdapter extends RecyclerView.Adapter<BeadBulkReplenishAdapter.ViewHolder> {

    private final List<BeadInventoryViewModel.BeadInventoryItem> items = new ArrayList<>();
    private final Set<String> selectedCodes = new HashSet<>();
    private Runnable onSelectionChanged;

    public void setOnSelectionChanged(Runnable callback) {
        this.onSelectionChanged = callback;
    }

    public void submitList(List<BeadInventoryViewModel.BeadInventoryItem> newItems) {
        List<BeadInventoryViewModel.BeadInventoryItem> oldList = new ArrayList<>(items);
        List<BeadInventoryViewModel.BeadInventoryItem> nextList = newItems != null
                ? new ArrayList<>(newItems) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return Objects.equals(oldList.get(oldPos).colorCode, nextList.get(newPos).colorCode);
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                BeadInventoryViewModel.BeadInventoryItem a = oldList.get(oldPos);
                BeadInventoryViewModel.BeadInventoryItem b = nextList.get(newPos);
                return Objects.equals(a.colorCode, b.colorCode)
                        && Objects.equals(a.hexColor, b.hexColor)
                        && a.quantity == b.quantity;
            }
        });
        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    public int getSelectedCount() {
        return selectedCodes.size();
    }

    public List<String> getSelectedCodesInDisplayOrder() {
        List<String> orderedCodes = new ArrayList<>();
        for (BeadInventoryViewModel.BeadInventoryItem item : items) {
            if (selectedCodes.contains(item.colorCode)) {
                orderedCodes.add(item.colorCode);
            }
        }
        for (String code : selectedCodes) {
            if (!orderedCodes.contains(code)) {
                orderedCodes.add(code);
            }
        }
        return orderedCodes;
    }

    public void clearSelections() {
        if (selectedCodes.isEmpty()) return;
        Set<String> previouslySelected = new HashSet<>(selectedCodes);
        selectedCodes.clear();
        for (int i = 0; i < items.size(); i++) {
            if (previouslySelected.contains(items.get(i).colorCode)) {
                notifyItemChanged(i);
            }
        }
        if (onSelectionChanged != null) {
            onSelectionChanged.run();
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_bulk_replenish_color, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        BeadInventoryViewModel.BeadInventoryItem item = items.get(position);
        holder.tvCode.setText(item.colorCode);

        GradientDrawable swatch = (GradientDrawable) holder.viewSwatch.getBackground();
        if (swatch == null) {
            swatch = new GradientDrawable();
            swatch.setShape(GradientDrawable.OVAL);
            float d = holder.itemView.getResources().getDisplayMetrics().density;
            swatch.setStroke(Math.max(2, Math.round(d * 1.1f)), Color.parseColor("#D4D0C5"));
            holder.viewSwatch.setBackground(swatch);
        }
        swatch.setColor(BeadUtils.parseColorSafely(item.hexColor));

        boolean isSelected = selectedCodes.contains(item.colorCode);
        holder.cb.setOnCheckedChangeListener(null);
        holder.cb.setChecked(isSelected);
        holder.itemView.setBackgroundResource(isSelected
                ? R.drawable.bg_bead_bulk_item_selected
                : R.drawable.bg_bead_bulk_item);

        holder.cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                selectedCodes.add(item.colorCode);
            } else {
                selectedCodes.remove(item.colorCode);
            }
            holder.itemView.setBackgroundResource(isChecked
                    ? R.drawable.bg_bead_bulk_item_selected
                    : R.drawable.bg_bead_bulk_item);
            if (onSelectionChanged != null) {
                onSelectionChanged.run();
            }
        });

        holder.itemView.setOnClickListener(v -> {
            holder.cb.setChecked(!holder.cb.isChecked());
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        CheckBox cb;
        View viewSwatch;
        TextView tvCode;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            cb = itemView.findViewById(R.id.cb_bulk_color);
            viewSwatch = itemView.findViewById(R.id.view_bulk_swatch);
            tvCode = itemView.findViewById(R.id.tv_bulk_color_code);
            LiquidWaterRippleDrawable.attachTapRipple(itemView, 12f, 0xFF07C160);
        }
    }
}
