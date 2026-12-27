package com.example.couplecredit.adapter;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.fragment.InventoryFragment;
import com.example.couplecredit.fragment.InventoryFragment.InventoryItem;
import com.example.couplecredit.view.InventoryDeckGeometry;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class InventoryAdapter extends RecyclerView.Adapter<InventoryAdapter.ViewHolder> {

    public interface InventoryActionListener {
        void onConsume(InventoryItem item);
        void onReplenish(InventoryItem item);
        void onEdit(InventoryItem item);
        void onDelete(InventoryItem item);
    }

    private final Context context;
    private final List<InventoryItem> items = new ArrayList<>();
    private final InventoryActionListener actionListener;

    public InventoryAdapter(Context context, List<InventoryItem> items, InventoryActionListener actionListener) {
        this.context = context;
        if (items != null) {
            this.items.addAll(items);
        }
        this.actionListener = actionListener;
    }

    public void updateData(List<InventoryItem> newItems) {
        List<InventoryItem> oldList = new ArrayList<>(items);
        List<InventoryItem> nextList = newItems != null ? new ArrayList<>(newItems) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldList.get(oldPos).id == nextList.get(newPos).id;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                InventoryItem a = oldList.get(oldPos);
                InventoryItem b = nextList.get(newPos);
                return Double.compare(a.quantity, b.quantity) == 0
                        && Double.compare(a.threshold, b.threshold) == 0
                        && a.isExpired == b.isExpired
                        && a.isExpiring == b.isExpiring
                        && a.isLowStock == b.isLowStock
                        && Objects.equals(a.name, b.name)
                        && Objects.equals(a.category, b.category)
                        && Objects.equals(a.unit, b.unit)
                        && Objects.equals(a.imageUrl, b.imageUrl)
                        && Objects.equals(a.expirationDate, b.expirationDate)
                        && Objects.equals(a.lastConsumedAt, b.lastConsumedAt)
                        && Objects.equals(a.updatedAt, b.updatedAt)
                        && Objects.equals(a.lastActionLabel, b.lastActionLabel);
            }
        });
        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_inventory, parent, false);
        float scale = InventoryDeckGeometry.layoutScaleForFont(
                parent.getResources().getConfiguration().fontScale);
        resizeHeight(view, InventoryDeckGeometry.FULL_ROOT_HEIGHT_DP * scale);
        resizeHeight(view.findViewById(R.id.layout_inventory_card),
                InventoryDeckGeometry.FULL_ROOT_HEIGHT_DP * scale);
        resizeHeight(view.findViewById(R.id.layout_inventory_details), 84f * scale);
        resizeHeight(view.findViewById(R.id.layout_inventory_summary),
                InventoryDeckGeometry.FULL_SUMMARY_HEIGHT_DP * scale);
        View actions = view.findViewById(R.id.layout_inventory_actions);
        ViewGroup.MarginLayoutParams actionsParams = (ViewGroup.MarginLayoutParams) actions.getLayoutParams();
        actionsParams.bottomMargin = Math.round(InventoryDeckGeometry.FULL_SUMMARY_HEIGHT_DP * scale
                * view.getResources().getDisplayMetrics().density);
        actions.setLayoutParams(actionsParams);
        resizeHeight(view.findViewById(R.id.layout_inventory_head_row), 16f * scale);
        resizeHeight(view.findViewById(R.id.tv_last_consumed), 18f * scale);
        resizeHeight(view.findViewById(R.id.layout_inventory_status_row), 16f * scale);
        // Preserve 48dp hit areas while matching the compact outlined pills.
        float remainingInset = 48f - Math.min(48f, 24f * scale);
        float opticalOffset = Math.min(6f, remainingInset / 2f);
        float density = view.getResources().getDisplayMetrics().density;
        for (int actionId : new int[]{R.id.btn_consume, R.id.btn_replenish}) {
            View action = view.findViewById(actionId);
            Drawable background = action.getBackground();
            if (background instanceof InsetDrawable) {
                Drawable shape = ((InsetDrawable) background).getDrawable().mutate();
                action.setBackground(new InsetDrawable(shape, 0,
                        Math.round((remainingInset / 2f + opticalOffset) * density), 0,
                        Math.round((remainingInset / 2f - opticalOffset) * density)));
            }
            action.setPadding(0, Math.round(2f * opticalOffset * density), 0, 0);
        }
        return new ViewHolder(view);
    }

    private static void resizeHeight(View view, float heightDp) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        params.height = Math.round(heightDp * view.getResources().getDisplayMetrics().density);
        view.setLayoutParams(params);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        InventoryItem item = items.get(position);
        resetCardPresentation(holder);

        String categoryText = buildCategoryText(item);
        holder.tvName.setText(item.name);
        holder.tvCategory.setText(categoryText);
        String quantityText = buildQuantityText(item);
        holder.tvQuantity.setText(quantityText);
        holder.tvCompactName.setText(item.name);
        holder.tvCompactQuantity.setText(quantityText);
        holder.tvLastConsumed.setText(buildStatusText(item));
        bindExpirationStatus(holder, item);
        String itemName = item.name == null || item.name.trim().isEmpty() ? "物资" : item.name;
        holder.ivImage.setContentDescription(itemName + "的图片");
        holder.btnConsume.setContentDescription("消耗 " + itemName);
        holder.btnReplenish.setContentDescription("补货 " + itemName);
        holder.btnMore.setContentDescription(itemName + "的更多操作");

        if (item.isLowStock()) {
            holder.tvLowStockBadge.setVisibility(View.VISIBLE);
        } else {
            holder.tvLowStockBadge.setVisibility(View.GONE);
        }

        if (item.note != null && !item.note.trim().isEmpty()) {
            holder.tvNote.setVisibility(View.VISIBLE);
            holder.tvNote.setText(item.note);
        } else {
            // The note shares a fixed-height metadata line; GONE lets the other
            // metadata use that line's width without changing card geometry.
            holder.tvNote.setText(null);
            holder.tvNote.setVisibility(View.GONE);
        }

        // A recycled holder may still be loading the previous item's image.
        // Recycler teardown can run after its Activity is destroyed. Clearing an existing
        // request must not try to retrieve/create an Activity-scoped RequestManager.
        Glide.with(holder.ivImage.getContext().getApplicationContext()).clear(holder.ivImage);
        if (item.imageUrl != null && !item.imageUrl.isEmpty()) {
            Glide.with(holder.ivImage.getContext())
                    .load(ApiConfigManager.resolveResourceUrl(context, item.imageUrl))
                    .placeholder(R.drawable.ic_inventory_placeholder)
                    .error(R.drawable.ic_inventory_placeholder)
                    .centerCrop()
                    .into(holder.ivImage);
        } else {
            holder.ivImage.setImageResource(R.drawable.ic_inventory_placeholder);
        }

        holder.btnConsume.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onConsume(item);
            }
        });

        holder.btnReplenish.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onReplenish(item);
            }
        });

        holder.btnMore.setOnClickListener(v -> showMoreMenu(v, item));
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        Glide.with(holder.ivImage.getContext().getApplicationContext()).clear(holder.ivImage);
        holder.ivImage.setImageResource(R.drawable.ic_inventory_placeholder);
        resetCardPresentation(holder);
        super.onViewRecycled(holder);
    }

    private void resetCardPresentation(@NonNull ViewHolder holder) {
        // Layout managers may temporarily swap these layers while a row is in
        // the roller.  Rebinding/recycling must restore the ordinary list
        // presentation for LinearLayoutManager and TalkBack.
        holder.itemView.setClipBounds(null);
        holder.itemView.setTranslationX(0f);
        holder.itemView.setTranslationY(0f);
        holder.itemView.setScaleX(1f);
        holder.itemView.setScaleY(1f);
        holder.itemView.setAlpha(1f);
        holder.itemView.setRotationX(0f);
        holder.itemView.setTranslationZ(0f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            holder.itemView.setRenderEffect(null);
        }
        holder.layoutInventoryCard.setAlpha(1f);
        holder.layoutInventoryCard.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        holder.layoutInventoryCompact.setAlpha(0f);
        holder.layoutInventoryCompact.setTranslationY(0f);
        holder.layoutInventoryCompact.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    private void bindExpirationStatus(ViewHolder holder, InventoryItem item) {
        // The status row itself has a fixed height; an absent expiry can yield
        // its horizontal space to the date without changing deck geometry.
        holder.tvExpirationStatus.setVisibility(View.GONE);
        holder.tvExpirationStatus.setText(null);
        holder.tvExpirationStatus.setTextColor(Color.parseColor("#F59E0B"));

        String status = buildExpirationStatus(item);
        if (status == null) {
            return;
        }
        holder.tvExpirationStatus.setVisibility(View.VISIBLE);
        holder.tvExpirationStatus.setText(status);
        if (item.isExpired) {
            holder.tvExpirationStatus.setTextColor(Color.parseColor("#D14343"));
        } else {
            holder.tvExpirationStatus.setTextColor(Color.parseColor("#F59E0B"));
        }
    }

    private String buildExpirationStatus(InventoryItem item) {
        Calendar expiration = parseDate(item.expirationDate);
        if (expiration == null) {
            return null;
        }
        Calendar today = Calendar.getInstance();
        zeroTime(today);
        zeroTime(expiration);

        long diffMillis = expiration.getTimeInMillis() - today.getTimeInMillis();
        int diffDays = (int) (diffMillis / (24L * 60L * 60L * 1000L));

        if (diffDays < 0 || item.isExpired) {
            return "已过期";
        }
        if (diffDays == 0) {
            return "今天到期";
        }
        if (diffDays <= 3 || item.isExpiring) {
            return diffDays + " 天后到期";
        }
        return null;
    }

    private Calendar parseDate(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
            format.setLenient(false);
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(format.parse(value.trim()));
            return calendar;
        } catch (ParseException | NullPointerException e) {
            return null;
        }
    }

    private void zeroTime(Calendar calendar) {
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
    }

    private String buildStatusText(InventoryItem item) {
        if (item.lastConsumedAt != null && !item.lastConsumedAt.isEmpty()) {
            return "消耗 " + formatDate(item.lastConsumedAt);
        }
        if (item.updatedAt != null && !item.updatedAt.isEmpty()) {
            return "更新 " + formatDate(item.updatedAt);
        }
        return "最近更新: 暂无记录";
    }

    private void showMoreMenu(View anchor, InventoryItem item) {
        Context ctx = anchor.getContext();

        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 8));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 12));
        bg.setColor(Color.WHITE);
        container.setBackground(bg);

        int popupWidth = dp(ctx, 120);
        PopupWindow popup = new PopupWindow(container, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(dp(ctx, 6));

        String[] labels = {"编辑", "删除"};
        int[] colors = {Color.parseColor("#333333"), Color.parseColor("#E53935")};
        Runnable[] actions = {
                () -> { if (actionListener != null) actionListener.onEdit(item); },
                () -> { if (actionListener != null) actionListener.onDelete(item); }
        };

        for (int i = 0; i < labels.length; i++) {
            TextView row = new TextView(ctx);
            row.setText(labels[i]);
            row.setTextColor(colors[i]);
            row.setTextSize(14);
            row.setPadding(dp(ctx, 16), 0, dp(ctx, 16), 0);
            row.setMinHeight(dp(ctx, 48));
            row.setGravity(android.view.Gravity.CENTER);
            int fi = i;
            row.setOnClickListener(v -> {
                popup.dismiss();
                actions[fi].run();
            });
            container.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            if (i < labels.length - 1) {
                View divider = new View(ctx);
                divider.setBackgroundColor(Color.parseColor("#EEEEEE"));
                container.addView(divider, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1))));
            }
        }

        container.measure(View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int popupHeight = container.getMeasuredHeight();

        int offsetX = anchor.getWidth() - popupWidth + dp(ctx, 4);
        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int screenHeight = ctx.getResources().getDisplayMetrics().heightPixels;
        boolean showAbove = location[1] + anchor.getHeight() + popupHeight > screenHeight;

        if (showAbove) {
            popup.showAsDropDown(anchor, offsetX, -(anchor.getHeight() + popupHeight));
        } else {
            popup.showAsDropDown(anchor, offsetX, 0);
        }
    }

    private int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    private String formatDate(String dateStr) {
        if (dateStr == null || dateStr.trim().isEmpty()) {
            return "";
        }
        String normalized = dateStr.trim().replace('T', ' ');
        if (normalized.contains(".")) {
            normalized = normalized.substring(0, normalized.indexOf('.'));
        }
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
            parser.setLenient(false);
            Date parsed = parser.parse(normalized);
            if (parsed != null) {
                return new SimpleDateFormat("M/d HH:mm", Locale.getDefault()).format(parsed);
            }
        } catch (ParseException ignored) {
            // 兼容服务端返回的非标准日期文本，下面保留可读的短形式。
        }
        if (normalized.length() >= 16) {
            return normalized.substring(5, 16);
        }
        return normalized;
    }

    private String trimQuantity(double value) {
        if (value == (long) value) {
            return String.format(Locale.getDefault(), "%d", (long) value);
        }
        return String.format(Locale.getDefault(), "%.1f", value);
    }

    private String buildCategoryText(InventoryItem item) {
        if (item.category == null || item.category.trim().isEmpty()) {
            return "未分类";
        }
        return item.category;
    }

    private String buildQuantityText(InventoryItem item) {
        String quantity = trimQuantity(item.quantity);
        String unit = item.unit == null ? "" : item.unit.trim();
        return unit.isEmpty() ? quantity : quantity + " " + unit;
    }

    @Override
    public int getItemCount() {
        return items != null ? items.size() : 0;
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        View layoutInventoryCard;
        View layoutInventoryCompact;
        ImageView ivImage;
        TextView tvName;
        TextView tvCategory;
        TextView tvQuantity;
        TextView tvCompactName;
        TextView tvCompactQuantity;
        TextView tvLowStockBadge;
        TextView tvLastConsumed;
        TextView tvExpirationStatus;
        TextView tvNote;
        TextView btnConsume;
        TextView btnReplenish;
        ImageButton btnMore;

        ViewHolder(View itemView) {
            super(itemView);
            layoutInventoryCard = itemView.findViewById(R.id.layout_inventory_card);
            layoutInventoryCompact = itemView.findViewById(R.id.layout_inventory_compact);
            ivImage = itemView.findViewById(R.id.iv_inventory_image);
            tvName = itemView.findViewById(R.id.tv_inventory_name);
            tvCategory = itemView.findViewById(R.id.tv_inventory_category);
            tvQuantity = itemView.findViewById(R.id.tv_quantity);
            tvCompactName = itemView.findViewById(R.id.tv_inventory_compact_name);
            tvCompactQuantity = itemView.findViewById(R.id.tv_inventory_compact_quantity);
            tvLowStockBadge = itemView.findViewById(R.id.tv_low_stock_badge);
            tvLastConsumed = itemView.findViewById(R.id.tv_last_consumed);
            tvExpirationStatus = itemView.findViewById(R.id.tv_expiration_status);
            tvNote = itemView.findViewById(R.id.tv_note);
            btnConsume = itemView.findViewById(R.id.btn_consume);
            btnReplenish = itemView.findViewById(R.id.btn_replenish);
            btnMore = itemView.findViewById(R.id.btn_more);
        }
    }
}
