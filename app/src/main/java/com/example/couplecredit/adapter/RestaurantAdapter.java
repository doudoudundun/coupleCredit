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
import com.example.couplecredit.utils.RestaurantFormatUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class RestaurantAdapter extends RecyclerView.Adapter<RestaurantAdapter.ViewHolder> {

    public interface RestaurantActionListener {
        void onItemClick(AuthApiModels.RestaurantItemData item);
        void onEdit(AuthApiModels.RestaurantItemData item);
        void onDelete(AuthApiModels.RestaurantItemData item);
    }

    private final List<AuthApiModels.RestaurantItemData> items = new ArrayList<>();
    private final RestaurantActionListener listener;

    public RestaurantAdapter(RestaurantActionListener listener) {
        this.listener = listener;
    }

    public void setData(List<AuthApiModels.RestaurantItemData> newItems) {
        List<AuthApiModels.RestaurantItemData> oldList = new ArrayList<>(items);
        List<AuthApiModels.RestaurantItemData> nextList = newItems != null ? new ArrayList<>(newItems) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldList.get(oldPos).restaurantId == nextList.get(newPos).restaurantId;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                AuthApiModels.RestaurantItemData a = oldList.get(oldPos);
                AuthApiModels.RestaurantItemData b = nextList.get(newPos);
                return Objects.equals(a.name, b.name)
                        && Objects.equals(a.category, b.category)
                        && Objects.equals(a.avgCost, b.avgCost)
                        && Objects.equals(a.distance, b.distance)
                        && Objects.equals(a.address, b.address)
                        && Objects.equals(a.imageUrl, b.imageUrl);
            }
        });
        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_restaurant, parent, false);
        LiquidWaterRippleDrawable.attachTapRipple(view, 18f, 0xFF07C160);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        AuthApiModels.RestaurantItemData item = items.get(position);

        holder.tvName.setText(item.name);

        // Category tag
        if (item.category != null && !item.category.isEmpty()) {
            holder.tvCategoryTag.setText(item.category);
            holder.tvCategoryTag.setVisibility(View.VISIBLE);
        } else {
            holder.tvCategoryTag.setVisibility(View.GONE);
        }

        holder.tvAvgCost.setText(RestaurantFormatUtils.formatAvgCost(item.avgCost));
        holder.tvDistance.setText(RestaurantFormatUtils.formatDistance(item.distance));

        // Address
        if (item.address != null && !item.address.isEmpty()) {
            holder.tvAddress.setText(item.address);
            holder.tvAddress.setVisibility(View.VISIBLE);
        } else {
            holder.tvAddress.setVisibility(View.GONE);
        }

        // Image
        if (item.imageUrl != null && !item.imageUrl.isEmpty()) {
            String url = ApiConfigManager.resolveResourceUrl(holder.itemView.getContext(), item.imageUrl);
            Glide.with(holder.itemView.getContext()).load(url).into(holder.ivImage);
            holder.ivImage.setVisibility(View.VISIBLE);
        } else {
            holder.ivImage.setVisibility(View.GONE);
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onItemClick(item);
        });

        holder.itemView.setOnLongClickListener(v -> {
            if (listener != null) listener.onEdit(item);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView ivImage;
        TextView tvName;
        TextView tvCategoryTag;
        TextView tvAvgCost;
        TextView tvDistance;
        TextView tvAddress;

        ViewHolder(View view) {
            super(view);
            ivImage = view.findViewById(R.id.iv_restaurant_image);
            tvName = view.findViewById(R.id.tv_restaurant_name);
            tvCategoryTag = view.findViewById(R.id.tv_category_tag);
            tvAvgCost = view.findViewById(R.id.tv_avg_cost);
            tvDistance = view.findViewById(R.id.tv_distance);
            tvAddress = view.findViewById(R.id.tv_address);
        }
    }
}
