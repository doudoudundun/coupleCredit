package com.example.couplecredit.adapter;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;
import com.example.couplecredit.R;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.FoodImageRequest;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 识别确认页的食物项列表。
 *
 * <p>展示口径（对应 spec §4.2）：
 * unitBased=true 显示「N 个 × 标准克重 · 共 Xg」并标「高可信」；
 * 目测克数标「目测」；kcal 为空时提示手填，不显示 0 kcal（0 会误导成没有热量）。
 */
public class FoodAiItemAdapter extends RecyclerView.Adapter<FoodAiItemAdapter.Holder> {

    private static final BitmapTransformation THUMBNAIL_CROP = new CutoutThumbnailTransformation();

    public interface Listener {
        void onEditGrams(int position);

        void onReplace(int position);

        void onRemove(int position);

        default void onImageLoadStateChanged() { }
    }

    private final List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
    private final List<String> fingerprints = new ArrayList<>();
    private final Listener listener;
    private String selectedItemId;
    private final Set<Holder> imageHolders = new HashSet<>();

    public FoodAiItemAdapter(List<FoodVisionModels.AnalysisItem> initialItems, Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
        if (initialItems != null) {
            for (FoodVisionModels.AnalysisItem item : initialItems) {
                this.items.add(item);
                this.fingerprints.add(fingerprintOf(item, null));
            }
        }
    }

    public void submitItems(List<FoodVisionModels.AnalysisItem> nextItems) {
        List<FoodVisionModels.AnalysisItem> oldItems = new ArrayList<>(items);
        List<String> oldPrints = new ArrayList<>(fingerprints);
        List<FoodVisionModels.AnalysisItem> newItems = nextItems != null ? new ArrayList<>(nextItems) : new ArrayList<>();
        List<String> newPrints = new ArrayList<>(newItems.size());
        for (FoodVisionModels.AnalysisItem item : newItems) {
            newPrints.add(fingerprintOf(item, selectedItemId));
        }
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldItems.size(); }
            @Override public int getNewListSize() { return newItems.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return Objects.equals(oldItems.get(oldPos).ensureItemId(), newItems.get(newPos).ensureItemId());
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                return oldPrints.get(oldPos).equals(newPrints.get(newPos));
            }
        });
        items.clear();
        items.addAll(newItems);
        fingerprints.clear();
        fingerprints.addAll(newPrints);
        diff.dispatchUpdatesTo(this);
    }

    public void setSelectedItemId(String itemId) {
        if (Objects.equals(selectedItemId, itemId)) return;
        selectedItemId = itemId;
        submitItems(new ArrayList<>(items));
    }

    private static String fingerprintOf(FoodVisionModels.AnalysisItem item, String activeSelectedId) {
        if (item == null) return "";
        String id = item.ensureItemId();
        boolean selected = id.equals(activeSelectedId);
        String coverage = item.nutritionCoverage == null ? "" : String.valueOf(item.nutritionCoverage.calories);
        String cutout = item.visual == null ? "" : (item.visual.isReady() + ":" + item.visual.cutoutUrl + ":" + item.visual.hasLocation());
        return id + "|" + selected + "|" + item.label() + "|" + buildMeta(item) + "|"
                + item.hasKcal() + "|" + item.kcal + "|" + coverage + "|"
                + FoodVisionModels.detailText(item) + "|" + cutout;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_food_ai, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        FoodVisionModels.AnalysisItem item = items.get(position);
        boolean selected = item.ensureItemId().equals(selectedItemId);
        holder.itemView.setBackgroundResource(selected
                ? R.drawable.food_nosh_row_selected : android.R.color.transparent);
        holder.itemView.setContentDescription(item.label() + "，"
                + (item.hasKcal() ? FoodVisionModels.nutrientText(item.kcal,
                item.nutritionCoverage == null ? null : item.nutritionCoverage.calories, "千卡") : "热量待补")
                + (item.visual != null && item.visual.hasLocation() ? "，已定位" : "，未定位"));
        holder.tvName.setText(item.label());
        holder.tvMeta.setText(buildMeta(item));
        String calorieCoverage = item.nutritionCoverage == null ? null : item.nutritionCoverage.calories;
        holder.tvKcal.setText(item.hasKcal()
                ? FoodVisionModels.nutrientText(item.kcal, calorieCoverage, " kcal") : "—");
        holder.tvWarning.setText(item.hasKcal() ? "热量仅覆盖部分食材" : "未识别热量，点这里手填");
        holder.tvWarning.setVisibility(!item.hasKcal() || "partial".equals(calorieCoverage) ? View.VISIBLE : View.GONE);
        String details = FoodVisionModels.detailText(item);
        holder.tvDetails.setText(details);
        holder.tvDetails.setVisibility(details.isEmpty() ? View.GONE : View.VISIBLE);
        holder.tvKcal.setTextColor(holder.itemView.getContext().getColor(
                item.hasKcal() ? R.color.food_nosh_ink : R.color.food_nosh_muted));
        String cutoutUrl = item.visual == null ? null : item.visual.cutoutUrl;
        boolean hasControlledCutout = item.visual != null && item.visual.isReady()
                && cutoutUrl != null
                && cutoutUrl.matches("/uploads/mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png")
                && cutoutUrl.endsWith("_" + item.ensureItemId() + ".png");
        String imageKey = hasControlledCutout ? item.ensureItemId() + ":" + cutoutUrl : null;
        if (!java.util.Objects.equals(holder.imageKey, imageKey) || holder.imageRequest == null) {
            if (holder.imageRequest != null) holder.imageRequest.cancel();
            holder.imageKey = imageKey;
            holder.ivThumb.setImageResource(R.drawable.food_nosh_thumb);
            holder.imageRequest = null;
            imageHolders.add(holder);
            if (hasControlledCutout) {
                FoodImageRequest request = new FoodImageRequest(Glide.with(holder.ivThumb), Glide.with(holder.ivThumb).asBitmap()
                        .load(ApiConfigManager.getBaseUrl(holder.itemView.getContext()) + cutoutUrl)
                        // Retain small foods before the transparent canvas is cropped.
                        .override(512, 512)
                        .downsample(DownsampleStrategy.AT_MOST)
                        .disallowHardwareConfig()
                        .transform(THUMBNAIL_CROP), (active, state, bitmap) -> {
                            if (holder.imageRequest != active || !java.util.Objects.equals(holder.imageKey, imageKey)) return;
                            if (state == FoodImageRequest.State.LOADED) holder.ivThumb.setImageBitmap(bitmap);
                            if (listener != null) listener.onImageLoadStateChanged();
                        });
                holder.imageRequest = request;
                request.start();
            }
        }
        holder.btnReplace.setTag("replace:" + item.ensureItemId());
        holder.btnRemove.setTag("remove:" + item.ensureItemId());

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onEditGrams(holder.getAdapterPosition());
        });
        holder.btnReplace.setOnClickListener(v -> {
            if (listener != null) listener.onReplace(holder.getAdapterPosition());
        });
        holder.btnRemove.setOnClickListener(v -> {
            if (listener != null) listener.onRemove(holder.getAdapterPosition());
        });
    }

    /** 「2 个 × 50g · 共 100g · 高可信」/「150g · 目测估算」 */
    static String buildMeta(FoodVisionModels.AnalysisItem item) {
        StringBuilder builder = new StringBuilder();
        String grams = FoodVisionModels.formatNumber(item.grams) + "g";
        if (item.gramsAdjusted) {
            builder.append(grams).append(" · 已调整");
        } else if (item.unitBased && item.count != null && item.unit != null && !item.unit.isEmpty()) {
            builder.append(FoodVisionModels.formatNumber(item.count)).append(' ')
                    .append(item.unit).append(" × 标准克重 · 共 ").append(grams);
        } else if (item.count != null && item.unit != null && !item.unit.isEmpty()) {
            builder.append(FoodVisionModels.formatNumber(item.count)).append(' ')
                    .append(item.unit).append(" · ").append(grams).append(" · 目测");
        } else {
            builder.append(grams).append(item.unitBased ? " · 高可信" : " · 目测");
        }
        if (item.estimated) builder.append(" · 待审核");
        return builder.toString();
    }

    @Override
    public long getItemId(int position) {
        if (position < 0 || position >= items.size()) return RecyclerView.NO_ID;
        try {
            return Long.parseUnsignedLong(items.get(position).ensureItemId(), 16);
        } catch (NumberFormatException invalidId) {
            return RecyclerView.NO_ID;
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public int getFailedImageCount() {
        int count = 0;
        for (Holder holder : imageHolders) {
            if (holder.imageRequest != null
                    && holder.imageRequest.getState() == FoodImageRequest.State.FAILED) count++;
        }
        return count;
    }

    public void retryFailedImages() {
        for (Holder holder : imageHolders) {
            if (holder.imageRequest != null) holder.imageRequest.retryFailed();
        }
    }

    public void clearImages() {
        for (Holder holder : imageHolders) {
            if (holder.imageRequest != null) holder.imageRequest.cancel();
            holder.imageRequest = null;
            holder.imageKey = null;
        }
        imageHolders.clear();
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        if (holder.imageRequest != null) holder.imageRequest.cancel();
        holder.imageRequest = null;
        holder.imageKey = null;
        holder.ivThumb.setImageResource(R.drawable.food_nosh_thumb);
        imageHolders.remove(holder);
        super.onViewRecycled(holder);
    }

    static class Holder extends RecyclerView.ViewHolder {
        FoodImageRequest imageRequest;
        String imageKey;
        final TextView tvName;
        final TextView tvMeta;
        final TextView tvKcal;
        final TextView tvWarning;
        final TextView tvDetails;
        final TextView btnReplace;
        final TextView btnRemove;
        final ImageView ivThumb;

        Holder(View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tv_food_item_name);
            tvMeta = itemView.findViewById(R.id.tv_food_item_meta);
            tvKcal = itemView.findViewById(R.id.tv_food_item_kcal);
            tvWarning = itemView.findViewById(R.id.tv_food_item_warning);
            tvDetails = itemView.findViewById(R.id.tv_food_item_details);
            btnReplace = itemView.findViewById(R.id.btn_food_item_replace);
            btnRemove = itemView.findViewById(R.id.btn_food_item_remove);
            ivThumb = itemView.findViewById(R.id.iv_food_nosh_thumb);
            LiquidWaterRippleDrawable.attachTapRipple(itemView, 12f, 0xFF07C160);
            LiquidWaterRippleDrawable.attachTapRipple(btnReplace, 16f, 0xFF07C160);
            LiquidWaterRippleDrawable.attachTapRipple(btnRemove, 16f, 0xFFC94A3F);
        }
    }

    /** Crops only this thumbnail; full-size cutouts and photo coordinates remain untouched. */
    private static final class CutoutThumbnailTransformation extends BitmapTransformation {
        private static final String ID = "com.example.couplecredit.food.cutout-thumbnail.v1";
        private static final int OUTPUT_SIZE = 256;
        private static final long MAX_INPUT_PIXELS = 1024L * 1024L;
        private static final float INSET_FRACTION = 0.08f;

        @NonNull
        @Override
        protected Bitmap transform(@NonNull BitmapPool pool, @NonNull Bitmap source,
                                   int outWidth, int outHeight) {
            Bitmap result = pool.get(OUTPUT_SIZE, OUTPUT_SIZE, Bitmap.Config.ARGB_8888);
            result.setHasAlpha(true);
            result.eraseColor(Color.TRANSPARENT);
            try {
                if (source.isRecycled()) return result;
                int width = source.getWidth();
                int height = source.getHeight();
                if (width <= 0 || height <= 0
                        || (long) width * height > MAX_INPUT_PIXELS) return result;
                int[] pixels = new int[width * height];
                source.getPixels(pixels, 0, width, 0, 0, width, height);
                int[] bounds = FoodThumbnailAlphaBounds.find(pixels, width, height);
                if (bounds == null) return result;
                Rect sourceRect = new Rect(bounds[0], bounds[1], bounds[2], bounds[3]);
                float available = OUTPUT_SIZE * (1 - 2 * INSET_FRACTION);
                float scale = Math.min(available / sourceRect.width(), available / sourceRect.height());
                float drawnWidth = sourceRect.width() * scale;
                float drawnHeight = sourceRect.height() * scale;
                float left = (OUTPUT_SIZE - drawnWidth) / 2;
                float top = (OUTPUT_SIZE - drawnHeight) / 2;
                RectF destination = new RectF(left, top, left + drawnWidth, top + drawnHeight);
                new Canvas(result).drawBitmap(source, sourceRect, destination,
                        new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            } catch (IllegalArgumentException | IllegalStateException invalidBitmap) {
                // Keep the transparent result so the neutral placeholder remains visible.
            }
            return result;
        }

        @Override
        public void updateDiskCacheKey(@NonNull MessageDigest digest) {
            digest.update(ID.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof CutoutThumbnailTransformation;
        }

        @Override
        public int hashCode() {
            return ID.hashCode();
        }
    }
}

/** Returns inclusive left/top and exclusive right/bottom for any nontransparent pixel. */
final class FoodThumbnailAlphaBounds {
    private FoodThumbnailAlphaBounds() { }

    static int[] find(int[] pixels, int width, int height) {
        if (pixels == null || width <= 0 || height <= 0
                || (long) width * height != pixels.length) return null;
        int left = width, top = height, right = -1, bottom = -1;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if ((pixels[y * width + x] >>> 24) == 0) continue;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x);
                bottom = Math.max(bottom, y);
            }
        }
        return right < 0 ? null : new int[]{left, top, right + 1, bottom + 1};
    }
}
