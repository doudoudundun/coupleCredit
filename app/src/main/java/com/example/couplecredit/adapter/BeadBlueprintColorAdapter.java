package com.example.couplecredit.adapter;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.fragment.BeadBlueprintDetailFragment;
import com.example.couplecredit.utils.BeadUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class BeadBlueprintColorAdapter extends RecyclerView.Adapter<BeadBlueprintColorAdapter.ViewHolder> {

    public interface OnColorClickListener {
        void onColorClick(String colorCode);
    }

    public interface StockLookup {
        Integer getInventoryQuantity(String colorCode);
    }

    private final List<BeadBlueprintDetailFragment.BlueprintColorDisplayItem> items = new ArrayList<>();
    private OnColorClickListener colorClickListener;
    private StockLookup stockLookup;

    public void setOnColorClickListener(OnColorClickListener listener) {
        this.colorClickListener = listener;
    }

    public void setStockLookup(StockLookup lookup) {
        this.stockLookup = lookup;
    }

    public void submitList(List<BeadBlueprintDetailFragment.BlueprintColorDisplayItem> newItems) {
        List<BeadBlueprintDetailFragment.BlueprintColorDisplayItem> oldList = new ArrayList<>(items);
        List<BeadBlueprintDetailFragment.BlueprintColorDisplayItem> nextList = newItems != null ? new ArrayList<>(newItems) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return Objects.equals(oldList.get(oldPos).colorCode, nextList.get(newPos).colorCode);
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                BeadBlueprintDetailFragment.BlueprintColorDisplayItem a = oldList.get(oldPos);
                BeadBlueprintDetailFragment.BlueprintColorDisplayItem b = nextList.get(newPos);
                return a.quantityPerBuild == b.quantityPerBuild
                        && a.totalConsumed == b.totalConsumed
                        && a.isTransparent == b.isTransparent
                        && Objects.equals(a.hexColor, b.hexColor);
            }
        });
        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    public List<BeadBlueprintDetailFragment.BlueprintColorDisplayItem> getCurrentItems() {
        return new ArrayList<>(items);
    }

    public void updateItems(List<BeadBlueprintDetailFragment.BlueprintColorDisplayItem> newItems) {
        submitList(newItems);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_bead_blueprint_color, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        BeadBlueprintDetailFragment.BlueprintColorDisplayItem item = items.get(position);
        holder.tvCode.setText(item.colorCode);
        holder.tvQuantity.setText(String.format(Locale.getDefault(), "每次 %d 颗", item.quantityPerBuild));
        holder.tvTotal.setText(String.format(Locale.getDefault(), "累计 %d 颗", item.totalConsumed));
        holder.tvTransparent.setVisibility(item.isTransparent ? View.VISIBLE : View.GONE);

        if (holder.tvStock != null) {
            Integer stock = stockLookup != null ? stockLookup.getInventoryQuantity(item.colorCode) : null;
            if (stock != null) {
                holder.tvStock.setVisibility(View.VISIBLE);
                if (stock < item.quantityPerBuild) {
                    holder.tvStock.setText(String.format(Locale.getDefault(), "不足 · 剩 %d", stock));
                    holder.tvStock.setBackgroundResource(R.drawable.bg_diary_pill_coral_soft);
                    holder.tvStock.setTextColor(0xFFC94A3F);
                } else {
                    holder.tvStock.setText(String.format(Locale.getDefault(), "库存 %d", stock));
                    holder.tvStock.setBackgroundResource(R.drawable.bg_diary_pill_emerald_soft);
                    holder.tvStock.setTextColor(ContextCompat.getColor(holder.itemView.getContext(), R.color.brand_green_deep));
                }
            } else {
                holder.tvStock.setVisibility(View.GONE);
            }
        }

        GradientDrawable swatch = (GradientDrawable) holder.viewSwatch.getBackground();
        if (swatch == null) {
            swatch = new GradientDrawable();
            swatch.setShape(GradientDrawable.OVAL);
            float d = holder.itemView.getResources().getDisplayMetrics().density;
            swatch.setStroke(Math.max(2, Math.round(d * 1.15f)), Color.parseColor("#D4D0C5"));
            holder.viewSwatch.setBackground(swatch);
        }
        swatch.setColor(BeadUtils.parseColorSafely(item.hexColor));

        holder.itemView.setOnClickListener(v -> {
            if (colorClickListener != null) {
                colorClickListener.onColorClick(item.colorCode);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        View viewSwatch;
        TextView tvCode;
        TextView tvQuantity;
        TextView tvTotal;
        TextView tvTransparent;
        TextView tvStock;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            viewSwatch = itemView.findViewById(R.id.view_blueprint_color_swatch);
            tvCode = itemView.findViewById(R.id.tv_blueprint_color_code);
            tvQuantity = itemView.findViewById(R.id.tv_blueprint_color_quantity);
            tvTotal = itemView.findViewById(R.id.tv_blueprint_color_total);
            tvTransparent = itemView.findViewById(R.id.tv_blueprint_color_transparent);
            tvStock = itemView.findViewById(R.id.tv_blueprint_color_stock);
            LiquidWaterRippleDrawable.attachTapRipple(itemView, 18f, 0xFF07C160);
        }
    }
}

