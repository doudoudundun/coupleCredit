package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.LinearLayout;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.couplecredit.R;

/**
 * 通用 Apple Liquid Glass 线性容器（100% 兼容 {@link LinearLayout} 类型引用）。
 *
 * <p>适用于悬浮工具栏、输入悬浮条、超椭圆 24dp 玻璃功能卡片、数据摘要浮层与弹窗主面板：
 * <ul>
 *   <li>支持 {@code app:lgSurfaceStyle}（panel / card / frosted / clear / accent / input / chip / track）；</li>
 *   <li>支持 {@code app:lgTintColor} 叠加克制模块水彩透色；</li>
 *   <li>支持 {@code app:lgLiveBlur="true"} 在 API 31+/33+ 启用真·实时背景高斯模糊与 AGSL 边缘凸透镜折射；</li>
 *   <li>可点击卡片或开启 {@code app:lgInteractive="true"} 时自动启用弹簧按压、触点辐射高光与非对称双轴液体回弹。</li>
 * </ul>
 */
public class LiquidGlassLinearLayout extends LinearLayout {

    private final LiquidGlassSurface glassSurface;
    @Nullable
    private LiquidBackdropHelper backdropHelper;
    @Nullable
    private LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();

    private boolean glassEnabled = true;
    private boolean interactive = false;
    private boolean elevationEnabled = true;
    private int surfaceStyle = LiquidGlassSurface.STYLE_CARD;
    private float cornerRadiusPx;
    private float restingElevationPx;
    private float pressedElevationPx;

    public LiquidGlassLinearLayout(@NonNull Context context) {
        this(context, null);
    }

    public LiquidGlassLinearLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidGlassLinearLayout(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setWillNotDraw(false);

        glassSurface = new LiquidGlassSurface(context);

        int parsedStyle = LiquidGlassSurface.STYLE_CARD;
        float defaultRadius = getResources().getDimension(R.dimen.lg_radius_card);
        float parsedRadius = -1f;
        int tintColor = 0;
        int accentOverride = 0;
        boolean liveBlur = false;
        boolean interactiveExplicit = false;
        boolean interactiveValue = false;

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidGlassContainer, defStyleAttr, 0);
            parsedStyle = a.getInt(R.styleable.LiquidGlassContainer_lgSurfaceStyle, LiquidGlassSurface.STYLE_CARD);
            if (a.hasValue(R.styleable.LiquidGlassContainer_lgCornerRadius)) {
                parsedRadius = a.getDimension(R.styleable.LiquidGlassContainer_lgCornerRadius, defaultRadius);
            }
            tintColor = a.getColor(R.styleable.LiquidGlassContainer_lgTintColor, 0);
            accentOverride = a.getColor(R.styleable.LiquidGlassContainer_lgAccentColor, 0);
            liveBlur = a.getBoolean(R.styleable.LiquidGlassContainer_lgLiveBlur, false);
            glassEnabled = a.getBoolean(R.styleable.LiquidGlassContainer_lgGlassEnabled, true);
            elevationEnabled = a.getBoolean(R.styleable.LiquidGlassContainer_lgElevationEnabled, true);
            if (a.hasValue(R.styleable.LiquidGlassContainer_lgInteractive)) {
                interactiveExplicit = true;
                interactiveValue = a.getBoolean(R.styleable.LiquidGlassContainer_lgInteractive, false);
            }
            a.recycle();
        }
        surfaceStyle = parsedStyle;

        glassSurface.setStyle(surfaceStyle);
        if (tintColor != 0) {
            glassSurface.setTintColor(tintColor);
        }
        if (accentOverride != 0) {
            glassSurface.setAccentColor(accentOverride);
        }

        if (parsedRadius >= 0f) {
            cornerRadiusPx = parsedRadius;
        } else if (surfaceStyle == LiquidGlassSurface.STYLE_CHIP || surfaceStyle == LiquidGlassSurface.STYLE_FROSTED) {
            cornerRadiusPx = getResources().getDimension(R.dimen.lg_radius_pill);
        } else {
            cornerRadiusPx = defaultRadius;
        }

        interactive = interactiveExplicit ? interactiveValue : isClickable();
        if (surfaceStyle == LiquidGlassSurface.STYLE_PANEL) {
            restingElevationPx = getResources().getDimension(R.dimen.lg_elevation_rest);
            pressedElevationPx = getResources().getDimension(R.dimen.lg_elevation_pressed);
        } else if (surfaceStyle == LiquidGlassSurface.STYLE_CHIP
                || surfaceStyle == LiquidGlassSurface.STYLE_TRACK
                || surfaceStyle == LiquidGlassSurface.STYLE_INPUT
                || surfaceStyle == LiquidGlassSurface.STYLE_OUTLINED) {
            restingElevationPx = 0f;
            pressedElevationPx = 0f;
        } else {
            restingElevationPx = getResources().getDimension(R.dimen.lg_elevation_card);
            pressedElevationPx = getResources().getDimension(R.dimen.lg_elevation_card_pressed);
        }

        if (glassEnabled) {
            // 移除原有 XML 实心背景，避免遮盖液态玻璃通透与实时模糊层
            setBackgroundColor(Color.TRANSPARENT);
            if (elevationEnabled) {
                LiquidGlassSurface.configureRoundedOutlineAndShadow(this, cornerRadiusPx, restingElevationPx);
            } else {
                LiquidGlassSurface.configureRoundedOutlineAndShadow(this, cornerRadiusPx, 0f);
            }
            setClipToOutline(true);
        }

        if (liveBlur) {
            ensureBackdropHelper().setEnabled(true);
        }
    }

    @NonNull
    private LiquidBackdropHelper ensureBackdropHelper() {
        if (backdropHelper == null) {
            backdropHelper = new LiquidBackdropHelper(this);
            if (isAttachedToWindow()) {
                backdropHelper.onAttachedToWindow();
            }
        }
        return backdropHelper;
    }

    @NonNull
    private LiquidPressHelper ensurePressHelper() {
        if (pressHelper == null) {
            pressHelper = new LiquidPressHelper(this);
            pressHelper.setOnVisualStateChangedListener(this::invalidate);
            pressHelper.setPressedScale(surfaceStyle == LiquidGlassSurface.STYLE_CARD ? 0.97f : LiquidMotion.PRESS_SCALE);
            pressHelper.setDriveElevation(elevationEnabled && interactive);
            pressHelper.setElevationRange(restingElevationPx, pressedElevationPx);
        }
        return pressHelper;
    }

    public void setSurfaceStyle(int style) {
        this.surfaceStyle = style;
        glassSurface.setStyle(style);
        invalidate();
    }

    public void setGlassTintColor(@ColorInt int tintColor) {
        glassSurface.setTintColor(tintColor);
        invalidate();
    }

    public void setLiveBlurEnabled(boolean enabled) {
        if (enabled || backdropHelper != null) {
            ensureBackdropHelper().setEnabled(enabled);
        }
        invalidate();
    }

    public void setInteractive(boolean interactive) {
        this.interactive = interactive;
        if (pressHelper != null) {
            pressHelper.setDriveElevation(elevationEnabled && interactive);
        }
    }

    @Override
    public void setClickable(boolean clickable) {
        super.setClickable(clickable);
        if (clickable && !interactive) {
            interactive = true;
            if (pressHelper != null) {
                pressHelper.setDriveElevation(elevationEnabled);
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (backdropHelper != null) {
            backdropHelper.onAttachedToWindow();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (backdropHelper != null) {
            backdropHelper.onDetachedFromWindow();
        }
        if (pressHelper != null) {
            pressHelper.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (glassEnabled) {
            invalidateOutline();
        }
        if (backdropHelper != null) {
            backdropHelper.markDirty();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (interactive && glassEnabled) {
            ensurePressHelper().onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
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
                float motion = (interactive && pressHelper != null)
                        ? LiquidMotion.computeMotionIntensity(1f, pressHelper.getPressProgress())
                        : 0f;
                boolean hasLiveBackdrop = backdropHelper != null
                        && backdropHelper.drawBackdrop(canvas, drawBounds, r, motion);
                glassSurface.setBackdropActive(hasLiveBackdrop);
                glassSurface.draw(canvas, drawBounds, r, motion);
            }
        }
        super.onDraw(canvas);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (glassEnabled && interactive && pressHelper != null) {
            int w = getWidth();
            int h = getHeight();
            if (w > 0 && h > 0) {
                drawBounds.set(0f, 0f, w, h);
                float r = Math.min(cornerRadiusPx, Math.min(w, h) * 0.5f);
                pressHelper.drawTouchSheen(canvas, drawBounds, r);
            }
        }
    }
}
