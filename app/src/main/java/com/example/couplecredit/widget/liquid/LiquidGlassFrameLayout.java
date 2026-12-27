package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.couplecredit.R;

/**
 * 通用 Apple Liquid Glass 帧容器（100% 兼容 {@link FrameLayout} 类型引用）。
 *
 * <p>适用于功能空间弹出层、悬浮卡片、圆形玻璃图标容器、弹窗浮层容器等场景。
 */
public class LiquidGlassFrameLayout extends FrameLayout {

    private final LiquidGlassSurface glassSurface;
    @Nullable
    private LiquidBackdropHelper backdropHelper;
    @Nullable
    private LiquidPressHelper pressHelper;
    private final RectF drawBounds = new RectF();

    private boolean glassEnabled = true;
    private boolean interactive = false;
    private boolean horizontalDragWobbleEnabled = false;
    private boolean tapWaterRippleEnabled = false;
    private boolean elevationEnabled = true;
    private int surfaceStyle = LiquidGlassSurface.STYLE_PANEL;
    private float cornerRadiusPx;
    private float restingElevationPx;
    private float pressedElevationPx;

    @Nullable
    private LiquidWaterRippleDrawable tapWaterRipple;
    private float tapRippleDownX;
    private float tapRippleDownY;

    private static final int H_DRAG_IDLE = 0;
    private static final int H_DRAG_PENDING = 1;
    private static final int H_DRAG_ACTIVE = 2;
    private static final int H_DRAG_VERTICAL_LOCKED = 3;

    private final float touchSlopPx;
    private final float density;
    private int hDragState = H_DRAG_IDLE;
    private float hDownX;
    private float hDownY;
    private float hDragStartX;
    @Nullable
    private View hTouchScrollChild;
    @Nullable
    private SpringValue hSwayX;
    @Nullable
    private SpringValue hScaleX;
    @Nullable
    private SpringValue hScaleY;

    public LiquidGlassFrameLayout(@NonNull Context context) {
        this(context, null);
    }

    public LiquidGlassFrameLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidGlassFrameLayout(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setWillNotDraw(false);
        touchSlopPx = ViewConfiguration.get(context).getScaledTouchSlop();
        density = getResources().getDisplayMetrics().density;

        glassSurface = new LiquidGlassSurface(context);

        int parsedStyle = LiquidGlassSurface.STYLE_PANEL;
        float defaultRadius = getResources().getDimension(R.dimen.lg_radius_card);
        float parsedRadius = -1f;
        int tintColor = 0;
        int accentOverride = 0;
        boolean liveBlur = false;
        boolean interactiveExplicit = false;
        boolean interactiveValue = false;

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidGlassContainer, defStyleAttr, 0);
            parsedStyle = a.getInt(R.styleable.LiquidGlassContainer_lgSurfaceStyle, LiquidGlassSurface.STYLE_PANEL);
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
            setBackgroundColor(Color.TRANSPARENT);
            LiquidGlassSurface.configureRoundedOutlineAndShadow(
                    this, cornerRadiusPx, elevationEnabled ? restingElevationPx : 0f);
            if (surfaceStyle == LiquidGlassSurface.STYLE_PANEL
                    && elevationEnabled
                    && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                setOutlineAmbientShadowColor(Color.argb(145, 12, 18, 16));
                setOutlineSpotShadowColor(Color.argb(195, 12, 18, 16));
            }
            setClipToOutline(true);
        }

        if (interactive) {
            ensurePressHelper();
        }
        if (liveBlur) {
            ensureBackdropHelper().setEnabled(true);
        }
    }

    @NonNull
    private LiquidBackdropHelper ensureBackdropHelper() {
        if (backdropHelper == null) {
            backdropHelper = new LiquidBackdropHelper(this);
            if (surfaceStyle == LiquidGlassSurface.STYLE_PANEL) {
                backdropHelper.setBlurRadiusDp(34f);
                backdropHelper.setDownsample(7.5f, 10);
                backdropHelper.setMinCaptureIntervalMs(48L);
                // 浮窗面板内部常含可滚动列表，关闭全局滚动与布局重捕；滑入/滑出期间忽略位移，仅按静止终态捕获一次并复用缓存位图
                backdropHelper.setCaptureOnScroll(false);
                backdropHelper.setCaptureOnLayout(false);
                backdropHelper.setIgnoreTranslation(true);
            }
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

    public void setBackdropSourceView(@Nullable android.view.View sourceView) {
        if (backdropHelper != null) {
            backdropHelper.setBackdropSourceView(sourceView);
        }
    }

    public void refreshBackdrop() {
        if (backdropHelper != null) {
            backdropHelper.markDirty();
        }
        invalidate();
    }

    /**
     * 仅开启横向拖拽时的轻柔液态弹性波动（上下滚动绝对静止、零按压缩放与纵向晃动）。
     * 适用于「所有功能」等含纵向列表的玻璃浮窗面板。
     */
    public void setHorizontalDragWobbleEnabled(boolean enabled) {
        if (this.horizontalDragWobbleEnabled == enabled) {
            return;
        }
        this.horizontalDragWobbleEnabled = enabled;
        if (!enabled) {
            resetHorizontalWobble();
        }
    }

    /**
     * 开启不缩放容器的纯光学轻触水波纹（仅短按松手触发，纵向滚动完全静止）。
     */
    public void setTapWaterRippleEnabled(boolean enabled, @ColorInt int tintColor) {
        this.tapWaterRippleEnabled = enabled;
        if (enabled) {
            if (tapWaterRipple == null) {
                tapWaterRipple = LiquidWaterRippleDrawable.attachToView(
                        this, cornerRadiusPx / Math.max(0.5f, density), tintColor);
            } else {
                tapWaterRipple.setTintColor(tintColor);
            }
        } else if (tapWaterRipple != null) {
            tapWaterRipple.stopAll();
        }
    }

    /** 触发浮窗打开瞬间的柔和入场水波纹。 */
    public void triggerEntranceWaterRipple() {
        if (tapWaterRipple != null) {
            tapWaterRipple.triggerEntrance();
        }
    }

    private void ensureHorizontalWobbleSprings() {
        if (hSwayX == null) {
            hSwayX = new SpringValue(0f);
            hSwayX.setListener(this::setTranslationX);
            hScaleX = new SpringValue(1f);
            hScaleX.setListener(this::setScaleX);
            hScaleY = new SpringValue(1f);
            hScaleY.setListener(this::setScaleY);
        }
    }

    private void resetHorizontalWobble() {
        hDragState = H_DRAG_IDLE;
        hTouchScrollChild = null;
        if (hSwayX != null) {
            hSwayX.stop();
            hSwayX.snapTo(0f);
        }
        if (hScaleX != null) {
            hScaleX.stop();
            hScaleX.snapTo(1f);
        }
        if (hScaleY != null) {
            hScaleY.stop();
            hScaleY.snapTo(1f);
        }
        setTranslationX(0f);
        setScaleX(1f);
        setScaleY(1f);
    }

    private void handleHorizontalWobbleTouch(@NonNull MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                hDownX = ev.getX();
                hDownY = ev.getY();
                hDragStartX = hDownX;
                hDragState = H_DRAG_PENDING;
                hTouchScrollChild = findHorizontalScrollChildAt(this, hDownX, hDownY);
                break;

            case MotionEvent.ACTION_MOVE: {
                if (hDragState == H_DRAG_IDLE || hDragState == H_DRAG_VERTICAL_LOCKED) {
                    return;
                }
                float dx = ev.getX() - hDownX;
                float dy = ev.getY() - hDownY;
                if (hDragState == H_DRAG_PENDING) {
                    if (Math.abs(dy) > touchSlopPx && Math.abs(dy) >= Math.abs(dx) * 0.85f) {
                        // 纵向滑动立即锁定忽略：绝不在上下滑动时产生任何缩放或波动
                        hDragState = H_DRAG_VERTICAL_LOCKED;
                        return;
                    }
                    if (Math.abs(dx) > touchSlopPx && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                        int scrollDir = dx > 0f ? -1 : 1;
                        if (hTouchScrollChild != null && hTouchScrollChild.canScrollHorizontally(scrollDir)) {
                            // 命中可横向滚动子条（如分组筛选条）且未抵边时，优先让子条自然滚动
                            return;
                        }
                        ensureHorizontalWobbleSprings();
                        hDragState = H_DRAG_ACTIVE;
                        hDragStartX = ev.getX();
                    } else {
                        return;
                    }
                }
                if (hDragState == H_DRAG_ACTIVE && hSwayX != null && hScaleX != null && hScaleY != null) {
                    float pull = ev.getX() - hDragStartX;
                    float maxTx = 8.5f * density;
                    float absPull = Math.abs(pull);
                    float rubber = maxTx * (1f - (float) Math.exp(-absPull / Math.max(1f, maxTx * 4.2f)));
                    float tx = pull >= 0f ? rubber : -rubber;
                    float ratio = rubber / Math.max(1f, maxTx);
                    hSwayX.snapTo(tx);
                    hScaleX.snapTo(1f + 0.018f * ratio);
                    hScaleY.snapTo(1f - 0.008f * ratio);
                }
                break;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (hDragState == H_DRAG_ACTIVE && hSwayX != null && hScaleX != null && hScaleY != null) {
                    hSwayX.animateTo(0f, 360f, 0.48f);
                    hScaleX.animateTo(1f, 380f, 0.44f);
                    hScaleY.animateTo(1f, 310f, 0.42f);
                }
                hDragState = H_DRAG_IDLE;
                hTouchScrollChild = null;
                break;

            default:
                break;
        }
    }

    @Nullable
    private static View findHorizontalScrollChildAt(@NonNull ViewGroup parent, float x, float y) {
        for (int i = parent.getChildCount() - 1; i >= 0; i--) {
            View child = parent.getChildAt(i);
            if (child.getVisibility() != VISIBLE) continue;
            float cx = x - child.getLeft() + parent.getScrollX();
            float cy = y - child.getTop() + parent.getScrollY();
            if (cx < 0f || cx > child.getWidth() || cy < 0f || cy > child.getHeight()) {
                continue;
            }
            if (child instanceof HorizontalScrollView) {
                return child;
            }
            if (child instanceof ViewGroup) {
                View nested = findHorizontalScrollChildAt((ViewGroup) child, cx, cy);
                if (nested != null) return nested;
            }
        }
        return null;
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
        resetHorizontalWobble();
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
        } else if (horizontalDragWobbleEnabled && glassEnabled) {
            handleHorizontalWobbleTouch(ev);
        }
        if (tapWaterRippleEnabled && tapWaterRipple != null && glassEnabled) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                tapRippleDownX = ev.getX();
                tapRippleDownY = ev.getY();
            } else if (action == MotionEvent.ACTION_UP) {
                float dx = ev.getX() - tapRippleDownX;
                float dy = ev.getY() - tapRippleDownY;
                if (dx * dx + dy * dy <= touchSlopPx * touchSlopPx * 2.25f) {
                    tapWaterRipple.triggerAt(ev.getX(), ev.getY(), 0.85f);
                }
            }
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
