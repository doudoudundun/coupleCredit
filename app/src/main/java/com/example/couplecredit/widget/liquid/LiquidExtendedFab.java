package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;

/**
 * Apple Liquid Glass 风格扩展胶囊悬浮按钮（直接继承 {@link ExtendedFloatingActionButton}）。
 *
 * <p>用于如库存页「添加物资」等带文字的悬浮胶囊按钮：保留原有高度、图标与布局占位，
 * 统一叠加 135° 双重菲涅尔高光、触点辐射高光、柔和接触阴影与弹簧按压/非对称双轴液体晃动。
 */
public class LiquidExtendedFab extends ExtendedFloatingActionButton {

    private final LiquidGlassSurface glassSurface;
    private final LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();
    private boolean darkSurface = true;

    public LiquidExtendedFab(@NonNull Context context) {
        this(context, null);
    }

    public LiquidExtendedFab(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.extendedFloatingActionButtonStyle);
    }

    public LiquidExtendedFab(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);
        pressHelper = new LiquidPressHelper(this);
        pressHelper.setOnVisualStateChangedListener(this::invalidate);

        setStateListAnimator(null);
        setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));

        float restElev = Math.max(getElevation(), getResources().getDimension(R.dimen.lg_elevation_rest));
        float pressedElev = getResources().getDimension(R.dimen.lg_elevation_pressed);
        setElevation(restElev);
        LiquidGlassSurface.applySoftShadowColors(this);
        pressHelper.setDriveElevation(true);
        pressHelper.setElevationRange(restElev, pressedElev);
        pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);

        syncSurfaceTint(getBackgroundTintList());
    }

    @Override
    public void setBackgroundTintList(@Nullable ColorStateList tint) {
        super.setBackgroundTintList(tint);
        if (glassSurface != null) {
            syncSurfaceTint(tint);
        }
    }

    private void syncSurfaceTint(@Nullable ColorStateList tint) {
        int color = tint != null ? tint.getDefaultColor()
                : ContextCompat.getColor(getContext(), R.color.lg_accent);
        darkSurface = ColorUtils.calculateLuminance(color) <= 0.80;
        glassSurface.setStyle(darkSurface ? LiquidGlassSurface.STYLE_ACCENT : LiquidGlassSurface.STYLE_FROSTED);
        if (darkSurface) {
            glassSurface.setAccentColor(color);
            LiquidGlassSurface.applyTintedShadowColor(this, color);
        } else {
            LiquidGlassSurface.applySoftShadowColors(this);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        pressHelper.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        int top = getInsetTop();
        int bottom = getInsetBottom();
        drawBounds.set(0f, top, w, Math.max(top + 1, h - bottom));
        float pillRadius = Math.min(drawBounds.width(), drawBounds.height()) * 0.5f;
        float motion = LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress());
        glassSurface.drawGlassOverlay(canvas, drawBounds, pillRadius, motion, darkSurface);
        pressHelper.drawTouchSheen(canvas, drawBounds, pillRadius);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        pressHelper.cancel();
    }
}
