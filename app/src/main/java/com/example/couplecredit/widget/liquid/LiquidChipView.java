package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.content.ContextCompat;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 紧凑型胶囊芯片（32dp 标准高度，兼容 {@link android.widget.TextView}）。
 *
 * <p>用于筛选条、优先级标签、分类切换等悬浮胶囊：
 * 未选中时呈晶莹磨砂玻璃，选中时平滑切换为着色液态玻璃，全系标配弹簧按压与双轴微晃。
 */
public class LiquidChipView extends AppCompatTextView {

    private final LiquidGlassSurface glassSurface;
    private final LiquidBackdropHelper backdropHelper;
    private final LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();
    private boolean glassEnabled = true;
    private boolean liveBlurRequested = false;
    private float cornerRadiusPx;

    public LiquidChipView(@NonNull Context context) {
        this(context, null);
    }

    public LiquidChipView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidChipView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        glassSurface = new LiquidGlassSurface(context);
        backdropHelper = new LiquidBackdropHelper(this);
        pressHelper = new LiquidPressHelper(this);
        pressHelper.setOnVisualStateChangedListener(this::invalidate);

        int accentOverride = 0;
        int tintOverride = 0;
        boolean liveBlur = false;
        float defaultRadius = getResources().getDimension(R.dimen.lg_radius_pill);
        cornerRadiusPx = defaultRadius;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidChipView, defStyleAttr, 0);
            accentOverride = a.getColor(R.styleable.LiquidChipView_lgAccentColor, 0);
            tintOverride = a.getColor(R.styleable.LiquidChipView_lgTintColor, 0);
            glassEnabled = a.getBoolean(R.styleable.LiquidChipView_lgGlassEnabled, true);
            cornerRadiusPx = a.getDimension(R.styleable.LiquidChipView_lgCornerRadius, defaultRadius);
            liveBlur = a.getBoolean(R.styleable.LiquidChipView_lgLiveBlur, false);
            a.recycle();
        }
        liveBlurRequested = liveBlur;
        backdropHelper.setEnabled(liveBlur);
        if (accentOverride != 0) {
            glassSurface.setAccentColor(accentOverride);
        }
        if (tintOverride != 0) {
            glassSurface.setTintColor(tintOverride);
        }

        setGravity(Gravity.CENTER);
        setClickable(true);
        setFocusable(true);
        if (glassEnabled) {
            setBackgroundColor(Color.TRANSPARENT);
            float restElev = liveBlur ? getResources().getDimension(R.dimen.lg_elevation_card) : 0f;
            float pressedElev = 0f;
            LiquidGlassSurface.configureRoundedOutlineAndShadow(this, cornerRadiusPx, restElev);
            pressHelper.setDriveElevation(restElev > 0f);
            pressHelper.setElevationRange(restElev, pressedElev);
            pressHelper.setPressedScale(LiquidMotion.PRESS_SCALE);
        }
        syncSelectedStyle();
    }

    public void setChipAccentColor(@ColorInt int color) {
        glassSurface.setAccentColor(color);
        invalidate();
    }

    public void setChipTintColor(@ColorInt int color) {
        glassSurface.setTintColor(color);
        invalidate();
    }

    @Override
    public void setSelected(boolean selected) {
        super.setSelected(selected);
        syncSelectedStyle();
        invalidate();
    }

    private void syncSelectedStyle() {
        if (glassSurface == null) {
            return;
        }
        if (isSelected()) {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_ACCENT);
        } else if (liveBlurRequested) {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_CLEAR);
        } else {
            glassSurface.setStyle(LiquidGlassSurface.STYLE_CHIP);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        pressHelper.onTouchEvent(event);
        return super.onTouchEvent(event);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (glassEnabled) {
            invalidateOutline();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        backdropHelper.onAttachedToWindow();
    }

    @Override
    public void draw(Canvas canvas) {
        if (LiquidBackdropHelper.shouldSkipForCapture(this)) {
            return;
        }
        super.draw(canvas);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (glassEnabled) {
            int w = getWidth();
            int h = getHeight();
            if (w > 0 && h > 0) {
                drawBounds.set(0f, 0f, w, h);
                float r = Math.min(cornerRadiusPx, Math.min(w, h) * 0.5f);
                float motion = LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress());
                boolean hasLiveBackdrop = backdropHelper.drawBackdrop(canvas, drawBounds, r, motion);
                glassSurface.setBackdropActive(hasLiveBackdrop);
                glassSurface.draw(canvas, drawBounds, r, motion);
                pressHelper.drawTouchSheen(canvas, drawBounds, r);
            }
        }
        super.onDraw(canvas);
    }

    @Override
    protected void onDetachedFromWindow() {
        backdropHelper.onDetachedFromWindow();
        pressHelper.cancel();
        super.onDetachedFromWindow();
    }
}
