package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.util.AttributeSet;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 卡片容器（全局自动升级所有 {@code <androidx.cardview.widget.CardView>}）。
 *
 * <p>保留 100% {@link CardView} API 兼容，统一赋予全应用列表卡片与功能卡片：
 * <ul>
 *   <li>现代连续大圆角（自动将过小的 8~14dp 旧卡片圆角柔化至 ≥18dp）；</li>
 *   <li>高通透液态玻璃基底、135° 顶部环境镜面高光与双重菲涅尔内描边；</li>
 *   <li>柔和接触阴影色彩（API 28+），零 {@code onDraw} 对象分配，确保 RecyclerView 60fps 流畅滚动。</li>
 * </ul>
 */
public class LiquidCardView extends CardView {

    private final LiquidGlassSurface glassSurface;
    private final RectF drawBounds = new RectF();
    private boolean darkSurface;

    public LiquidCardView(@NonNull Context context) {
        this(context, null);
    }

    public LiquidCardView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, androidx.cardview.R.attr.cardViewStyle);
    }

    public LiquidCardView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);

        float density = getResources().getDisplayMetrics().density;
        float minModernRadius = 18f * density;
        if (getRadius() < minModernRadius) {
            setRadius(minModernRadius);
        }

        float elev = getCardElevation();
        if (elev <= 0f) {
            setCardElevation(2.5f * density);
        } else {
            setCardElevation(Math.min(elev, 4f * density));
        }
        LiquidGlassSurface.applySoftShadowColors(this);
        syncGlassTint(getCardBackgroundColor());
    }

    @Override
    public void setCardBackgroundColor(@ColorInt int color) {
        super.setCardBackgroundColor(adaptGlassCardColor(color));
        if (glassSurface != null) {
            darkSurface = ColorUtils.calculateLuminance(color) < 0.55;
        }
    }

    @Override
    public void setCardBackgroundColor(@Nullable ColorStateList color) {
        if (color != null) {
            int def = color.getDefaultColor();
            super.setCardBackgroundColor(ColorStateList.valueOf(adaptGlassCardColor(def)));
            if (glassSurface != null) {
                darkSurface = ColorUtils.calculateLuminance(def) < 0.55;
            }
        } else {
            super.setCardBackgroundColor(color);
        }
    }

    private void syncGlassTint(@Nullable ColorStateList current) {
        if (current == null) {
            return;
        }
        int def = current.getDefaultColor();
        darkSurface = ColorUtils.calculateLuminance(def) < 0.55;
        super.setCardBackgroundColor(ColorStateList.valueOf(adaptGlassCardColor(def)));
    }

    @ColorInt
    private int adaptGlassCardColor(@ColorInt int raw) {
        if (Color.alpha(raw) == 0) {
            return raw;
        }
        boolean night = glassSurface != null && glassSurface.isNightMode();
        if (!night && ColorUtils.calculateLuminance(raw) > 0.90) {
            return ContextCompat.getColor(getContext(), R.color.lg_glass_card_light);
        }
        return raw;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        drawBounds.set(0f, 0f, w, h);
        float r = Math.min(getRadius(), Math.min(w, h) * 0.5f);
        glassSurface.drawGlassOverlay(canvas, drawBounds, r, 0f, darkSurface);
    }
}
