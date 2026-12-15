package com.example.couplecredit.utils;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation;
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Asset cutouts retain their full subject; ordinary photos keep center-crop. */
public final class AssetImageDisplay {
    private static final BitmapTransformation CUTOUT = new CropAlphaBounds(false);
    private static final BitmapTransformation SQUARE_CUTOUT = new CropAlphaBounds(true);

    private AssetImageDisplay() { }

    public static boolean isControlledCutout(String imageUrl) {
        if (imageUrl == null) return false;
        int query = imageUrl.indexOf('?');
        String path = query < 0 ? imageUrl : imageUrl.substring(0, query);
        return path.matches("/uploads/assetv_[a-f0-9]{16}_[a-f0-9]{16}\\.png")
                || path.matches("/uploads/nobg_[A-Za-z0-9_-]+\\.png");
    }

    /** Zero width keeps the photo's original URL. A square canvas is only used for list cards. */
    public static void load(ImageView view, String baseUrl, String imageUrl,
                            int photoWidth, int cutoutWidth, boolean squareCard, int placeholder) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            Glide.with(view).clear(view);
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (placeholder != 0) view.setImageResource(placeholder); else view.setImageDrawable(null);
            return;
        }
        boolean cutout = isControlledCutout(imageUrl);
        view.setImageTintList(null);
        view.setScaleType(cutout ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        int width = cutout ? cutoutWidth : photoWidth;
        String url = baseUrl + imageUrl;
        if (width > 0) url += (imageUrl.contains("?") ? "&w=" : "?w=") + width;
        if (cutout) {
            RequestBuilder<Bitmap> request = Glide.with(view).asBitmap().load(url)
                    // Decode enough of the original canvas to preserve small subjects before cropping.
                    .override(1024, 1024).downsample(DownsampleStrategy.AT_MOST)
                    .disallowHardwareConfig().transform(squareCard ? SQUARE_CUTOUT : CUTOUT);
            if (placeholder != 0) request.placeholder(placeholder).error(placeholder);
            request.into(view);
        } else {
            RequestBuilder<Drawable> request = Glide.with(view).load(url).centerCrop();
            if (placeholder != 0) request.placeholder(placeholder).error(placeholder);
            request.into(view);
        }
    }

    /** Return a new pooled bitmap around every nonzero alpha pixel; leave empty images unchanged. */
    @VisibleForTesting
    public static Bitmap cropTransparent(Bitmap source, BitmapPool pool, boolean squareCard) {
        if (source.isRecycled() || source.getWidth() <= 0 || source.getHeight() <= 0) return source;
        int width = source.getWidth(), height = source.getHeight();
        int left = width, top = height, right = -1, bottom = -1;
        int[] row = new int[width];
        for (int y = 0; y < height; y++) {
            source.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                if ((row[x] >>> 24) == 0) continue;
                left = Math.min(left, x); right = Math.max(right, x);
                top = Math.min(top, y); bottom = y;
            }
        }
        if (right < left || bottom < top) return source;
        int subjectWidth = right - left + 1, subjectHeight = bottom - top + 1;
        int pad = Math.max(1, Math.round(Math.max(subjectWidth, subjectHeight) * 0.06f));
        int outWidth = subjectWidth + pad * 2, outHeight = subjectHeight + pad * 2;
        if (squareCard) outWidth = outHeight = Math.max(outWidth, outHeight);
        Bitmap result = pool.get(outWidth, outHeight, Bitmap.Config.ARGB_8888);
        result.setHasAlpha(true);
        result.eraseColor(Color.TRANSPARENT);
        int dx = (outWidth - subjectWidth) / 2, dy = (outHeight - subjectHeight) / 2;
        new Canvas(result).drawBitmap(source, new Rect(left, top, right + 1, bottom + 1),
                new Rect(dx, dy, dx + subjectWidth, dy + subjectHeight), null);
        return result;
    }

    private static final class CropAlphaBounds extends BitmapTransformation {
        private static final String ID = "com.example.couplecredit.asset.alpha-bounds.v1";
        private final boolean squareCard;

        CropAlphaBounds(boolean squareCard) { this.squareCard = squareCard; }

        @NonNull
        @Override protected Bitmap transform(@NonNull BitmapPool pool, @NonNull Bitmap source,
                                             int outWidth, int outHeight) {
            return cropTransparent(source, pool, squareCard);
        }

        @Override public void updateDiskCacheKey(@NonNull MessageDigest digest) {
            digest.update(ID.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) (squareCard ? 1 : 0));
        }

        @Override public boolean equals(Object other) {
            return other instanceof CropAlphaBounds && ((CropAlphaBounds) other).squareCard == squareCard;
        }

        @Override public int hashCode() { return 31 * ID.hashCode() + (squareCard ? 1 : 0); }
    }
}
