package com.example.couplecredit.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.AssetImageDisplay;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class AssetAdapter extends RecyclerView.Adapter<AssetAdapter.ViewHolder> {

    public interface OnAssetClickListener {
        void onAssetClick(AuthApiModels.AssetItemData asset);
    }

    private final List<AuthApiModels.AssetItemData> assets = new ArrayList<>();
    private final OnAssetClickListener listener;

    public AssetAdapter(List<AuthApiModels.AssetItemData> assets, OnAssetClickListener listener) {
        if (assets != null) {
            this.assets.addAll(assets);
        }
        this.listener = listener;
    }

    public void updateData(List<AuthApiModels.AssetItemData> newAssets) {
        List<AuthApiModels.AssetItemData> oldList = new ArrayList<>(assets);
        List<AuthApiModels.AssetItemData> nextList = newAssets != null ? new ArrayList<>(newAssets) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldList.get(oldPos).assetId == nextList.get(newPos).assetId;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                AuthApiModels.AssetItemData a = oldList.get(oldPos);
                AuthApiModels.AssetItemData b = nextList.get(newPos);
                return a.holdDays == b.holdDays
                        && Double.compare(a.dailyCost, b.dailyCost) == 0
                        && Objects.equals(a.name, b.name)
                        && Objects.equals(a.status, b.status)
                        && Objects.equals(a.imageUrl, b.imageUrl)
                        && Objects.equals(a.currentValue, b.currentValue)
                        && Objects.equals(a.purchasePrice, b.purchasePrice)
                        && Objects.equals(a.updatedAt, b.updatedAt);
            }
        });
        assets.clear();
        assets.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_asset_card, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        AuthApiModels.AssetItemData asset = assets.get(position);

        holder.tvAssetName.setText(asset.name != null ? asset.name : "未命名资产");
        holder.tvAssetInfo.setText(String.format(Locale.CHINA, "%d天 · ¥%.1f/天", asset.holdDays, asset.dailyCost));
        Double price = asset.currentValue != null ? asset.currentValue : asset.purchasePrice;
        holder.tvAssetPrice.setText(price != null ? String.format(Locale.CHINA, "¥%.0f", price) : "未填价格");

        if (asset.status != null) {
            switch (asset.status) {
                case "active":
                    holder.tvAssetStatus.setText("在用");
                    holder.tvAssetStatus.setTextColor(0xFF067A43);
                    holder.tvAssetStatus.setBackgroundResource(R.drawable.bg_asset_badge_active);
                    break;
                case "idle":
                    holder.tvAssetStatus.setText("闲置");
                    holder.tvAssetStatus.setTextColor(0xFFB26A00);
                    holder.tvAssetStatus.setBackgroundResource(R.drawable.bg_asset_badge_idle);
                    break;
                case "disposed":
                    holder.tvAssetStatus.setText("已处置");
                    holder.tvAssetStatus.setTextColor(0xFF6B726D);
                    holder.tvAssetStatus.setBackgroundResource(R.drawable.bg_asset_badge_disposed);
                    break;
                default:
                    holder.tvAssetStatus.setText("在用");
                    holder.tvAssetStatus.setTextColor(0xFF067A43);
                    holder.tvAssetStatus.setBackgroundResource(R.drawable.bg_asset_badge_active);
                    break;
            }
        }

        String baseUrl = ApiConfigManager.getBaseUrl(holder.itemView.getContext());
        AssetImageDisplay.load(holder.ivAssetImage, baseUrl, asset.imageUrl,
                400, 800, true, R.drawable.ic_asset_placeholder);

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onAssetClick(asset);
            }
        });
    }

    @Override
    public int getItemCount() {
        return assets == null ? 0 : assets.size();
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        Glide.with(holder.ivAssetImage.getContext().getApplicationContext()).clear(holder.ivAssetImage);
        super.onViewRecycled(holder);
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView ivAssetImage;
        TextView tvAssetName, tvAssetInfo, tvAssetPrice, tvAssetStatus;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivAssetImage = itemView.findViewById(R.id.iv_asset_image);
            tvAssetName = itemView.findViewById(R.id.tv_asset_name);
            tvAssetInfo = itemView.findViewById(R.id.tv_asset_info);
            tvAssetPrice = itemView.findViewById(R.id.tv_asset_price);
            tvAssetStatus = itemView.findViewById(R.id.tv_asset_status);
            LiquidWaterRippleDrawable.attachTapRipple(itemView, 18f, 0xFF07C160);
        }
    }
}
