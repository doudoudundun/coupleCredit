package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

/**
 * Apple Liquid Glass 风格悬浮操作按钮（直接继承 {@link FloatingActionButton}）。
 *
 * <p>保留与 {@code FloatingActionButton} 完全一致的接口、{@code app:fabSize="mini"} 与
 * {@link com.example.couplecredit.navigation.FloatingNavigationInsets} 避让能力，同时赋予：
 * <ul>
 *   <li>白色/次级悬浮按钮：通透磨砂液态玻璃球体 + 135° 双重菲涅尔高光环 + 极细外轮廓；</li>
 *   <li>品牌绿/主悬浮按钮：着色液态玻璃球体 + 顶部高光弯月面 + 135° 菲涅尔高光环；</li>
 *   <li>柔和接触投影（8dp 悬浮 → 2dp 贴地）与弹簧按压/非对称双轴液体回弹。</li>
 * </ul>
 */
public class LiquidFloatingActionButton extends FloatingActionButton {

    private final LiquidGlassSurface glassSurface;
    private final LiquidPressHelper pressHelper;
    private final Rect contentRect = new Rect();
    private final RectF circleBounds = new RectF();
    private boolean frostedLightFab;

    public LiquidFloatingActionButton(@NonNull Context context) {
        this(context, null);
    }

    public LiquidFloatingActionButton(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.floatingActionButtonStyle);
    }

    public LiquidFloatingActionButton(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);
        pressHelper = new LiquidPressHelper(this);
        pressHelper.setOnVisualStateChangedListener(this::invalidate);

        setStateListAnimator(null);
        setRippleColor(Color.TRANSPARENT);

        float restElev = getResources().getDimension(R.dimen.lg_elevation_rest);
        float pressedElev = getResources().getDimension(R.dimen.lg_elevation_pressed);
        setCompatElevation(restElev);
        LiquidGlassSurface.applySoftShadowColors(this);
        pressHelper.setDriveElevation(true);
        pressHelper.setElevationRange(restElev, pressedElev);
        pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);

        syncGlassAppearanceFromTint(getBackgroundTintList());
    }

    @Override
    public void setBackgroundTintList(@Nullable ColorStateList tint) {
        super.setBackgroundTintList(tint);
        if (glassSurface != null) {
            syncGlassAppearanceFromTint(tint);
        }
    }

    private void syncGlassAppearanceFromTint(@Nullable ColorStateList tint) {
        int color = tint != null ? tint.getDefaultColor()
                : ContextCompat.getColor(getContext(), R.color.lg_accent);
        frostedLightFab = ColorUtils.calculateLuminance(color) > 0.80;
        if (frostedLightFab) {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_FROSTED);
            // 将纯白底轻度转为半透明玻璃基底，保持图标清晰的同时具备通透感
            int frostedFill = ContextCompat.getColor(getContext(),
                    glassSurface.isNightMode() ? R.color.lg_glass_fill_night : R.color.lg_indicator_pill_light);
            super.setBackgroundTintList(ColorStateList.valueOf(frostedFill));
        } else {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_ACCENT);
            glassSurface.setAccentColor(color);
        }
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent ev) {
        pressHelper.onTouchEvent(ev);
        return super.onTouchEvent(ev);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        // 使用 FAB 真实圆形内容区（避免 mini FAB 外围最小触控扩展区导致描边偏大）
        if (getContentRect(contentRect) && contentRect.width() > 0 && contentRect.height() > 0) {
            circleBounds.set(contentRect);
        } else {
            circleBounds.set(0f, 0f, w, h);
        }
        float radius = Math.min(circleBounds.width(), circleBounds.height()) * 0.5f;
        float motion = LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress());
        glassSurface.drawGlassOverlay(canvas, circleBounds, radius, motion, !frostedLightFab);
        pressHelper.drawTouchSheen(canvas, circleBounds, radius);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        pressHelper.cancel();
    }
}
