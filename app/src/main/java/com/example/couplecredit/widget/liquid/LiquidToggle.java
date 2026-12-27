package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 液态开关（Liquid Toggle）。
 *
 * <p>严格遵循规范 §3 / §4 / §5 / §6.3（保留品牌绿 {@code #07C160}）：
 * <ul>
 *   <li>标准尺寸 {@code 64dp × 38dp}，胶囊轨道在开启时平滑过渡至品牌绿 {@code #07C160}；</li>
 *   <li>圆形玻璃滑块由滑块弹簧（{@code ω=14, ζ=0.72}）驱动，运动中沿移动方向拉长为水滴椭圆
 *       （拉伸上限 {@code <= 1.12}）并产生微弱边缘高光与色散；</li>
 *   <li>落地瞬间恢复正圆并触发非对称双轴液体微晃（X: {@code ω=17, ζ=0.42}；Y: {@code ω=12, ζ=0.34}）；</li>
 *   <li>继承 {@link CompoundButton}，直接兼容 {@code isChecked()} / {@code setChecked()} /
 *       {@code setOnCheckedChangeListener()} 与无障碍开关语义。</li>
 * </ul>
 */
public class LiquidToggle extends CompoundButton {

    private final LiquidGlassSurface trackSurface;
    private final LiquidGlassSurface thumbSurface;

    private final SpringValue progressSpring = new SpringValue(0f);
    private final SpringValue pressScaleSpring = new SpringValue(1f);
    private final SpringValue wobbleXSpring = new SpringValue(1f);
    private final SpringValue wobbleYSpring = new SpringValue(1f);

    private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();
    private final RectF shadowRect = new RectF();

    private final float density;
    private final int defaultWidthPx;
    private final int defaultHeightPx;
    private final int touchSlop;

    @ColorInt
    private int accentColor;
    @ColorInt
    private int trackOffColor;
    private boolean customTrackOffColor;

    private boolean trackingTouch;
    private boolean dragging;
    private float downX;
    private float dragStartProgress;
    private float dragVelocityPerSec;
    private VelocityTracker velocityTracker;
    private boolean settleWobblePending;
    private boolean hasLaidOut;

    public LiquidToggle(@NonNull Context context) {
        this(context, null);
    }

    public LiquidToggle(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidToggle(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        defaultWidthPx = context.getResources().getDimensionPixelSize(R.dimen.lg_toggle_width);
        defaultHeightPx = context.getResources().getDimensionPixelSize(R.dimen.lg_toggle_height);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        trackSurface = new LiquidGlassSurface(context);
        trackSurface.setStyle(LiquidGlassSurface.STYLE_TRACK);

        thumbSurface = new LiquidGlassSurface(context);
        thumbSurface.setStyle(LiquidGlassSurface.STYLE_INDICATOR);

        accentColor = ContextCompat.getColor(context, R.color.lg_accent);
        trackOffColor = resolveDefaultTrackOffColor();

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidToggle, defStyleAttr, 0);
            accentColor = a.getColor(R.styleable.LiquidToggle_lgAccentColor, accentColor);
            if (a.hasValue(R.styleable.LiquidToggle_lgTrackOffColor)) {
                trackOffColor = a.getColor(R.styleable.LiquidToggle_lgTrackOffColor, trackOffColor);
                customTrackOffColor = true;
            }
            a.recycle();
        }

        // 隐藏 CompoundButton 默认的 checkbox/radio button drawable
        setButtonDrawable(null);
        setBackground(null);
        setClickable(true);
        setFocusable(true);

        thumbShadowPaint.setStyle(Paint.Style.FILL);

        progressSpring.snapTo(isChecked() ? 1f : 0f);
        progressSpring.setListener(value -> {
            float target = isChecked() ? 1f : 0f;
            float speed = Math.abs(progressSpring.getVelocity());
            if (settleWobblePending && Math.abs(value - target) < 0.05f && speed < 1.5f) {
                settleWobblePending = false;
                triggerThumbWobble();
            }
            invalidate();
        });
        pressScaleSpring.setListener(v -> invalidate());
        wobbleXSpring.setListener(v -> invalidate());
        wobbleYSpring.setListener(v -> invalidate());
    }

    @ColorInt
    private int resolveDefaultTrackOffColor() {
        boolean night = isNightMode();
        return night ? Color.argb(220, 52, 54, 60) : Color.argb(255, 217, 214, 206);
    }

    private boolean isNightMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    public void setAccentColor(@ColorInt int color) {
        this.accentColor = color;
        invalidate();
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = isChecked() != checked;
        super.setChecked(checked);
        if (progressSpring == null) {
            return;
        }
        float target = checked ? 1f : 0f;
        if (hasLaidOut && isAttachedToWindow() && changed) {
            settleWobblePending = true;
            progressSpring.animateTo(target, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
        } else {
            settleWobblePending = false;
            progressSpring.snapTo(target);
            wobbleXSpring.snapTo(1f);
            wobbleYSpring.snapTo(1f);
            invalidate();
        }
    }

    public void setChecked(boolean checked, boolean animate) {
        if (!animate) {
            boolean wasLaidOut = hasLaidOut;
            hasLaidOut = false;
            setChecked(checked);
            hasLaidOut = wasLaidOut;
        } else {
            boolean wasLaidOut = hasLaidOut;
            hasLaidOut = true;
            setChecked(checked);
            hasLaidOut = wasLaidOut;
        }
    }

    private void triggerThumbWobble() {
        wobbleXSpring.setVelocity(LiquidMotion.SETTLE_WOBBLE_VX);
        wobbleYSpring.setVelocity(LiquidMotion.SETTLE_WOBBLE_VY);
        wobbleXSpring.animateTo(1f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
        wobbleYSpring.animateTo(1f, LiquidMotion.WOBBLE_Y_STIFFNESS, LiquidMotion.WOBBLE_Y_DAMPING);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = defaultWidthPx + getPaddingLeft() + getPaddingRight();
        int desiredH = defaultHeightPx + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(
                resolveSize(desiredW, widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        hasLaidOut = true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        float travelSpan = Math.max(1f, getThumbTravelSpan());
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                trackingTouch = true;
                dragging = false;
                downX = event.getX();
                dragStartProgress = progressSpring.get();
                dragVelocityPerSec = 0f;
                if (velocityTracker != null) {
                    velocityTracker.recycle();
                }
                velocityTracker = VelocityTracker.obtain();
                velocityTracker.addMovement(event);
                pressScaleSpring.animateTo(LiquidMotion.PRESS_SCALE,
                        LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!trackingTouch) {
                    return false;
                }
                if (velocityTracker != null) {
                    velocityTracker.addMovement(event);
                }
                float dx = event.getX() - downX;
                if (!dragging && Math.abs(dx) > touchSlop * 0.6f) {
                    dragging = true;
                    progressSpring.stop();
                }
                if (dragging) {
                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        dragVelocityPerSec = velocityTracker.getXVelocity() / travelSpan;
                    }
                    float nextProgress = LiquidMotion.clamp(dragStartProgress + dx / travelSpan, 0f, 1f);
                    progressSpring.snapTo(nextProgress);
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (!trackingTouch) {
                    return false;
                }
                trackingTouch = false;
                pressScaleSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
                if (dragging) {
                    float vxProgress = 0f;
                    if (velocityTracker != null) {
                        velocityTracker.addMovement(event);
                        velocityTracker.computeCurrentVelocity(1000);
                        vxProgress = velocityTracker.getXVelocity() / travelSpan;
                    }
                    boolean targetChecked = (progressSpring.get() + vxProgress * 0.05f) >= 0.5f;
                    dragging = false;
                    dragVelocityPerSec = 0f;
                    recycleVelocityTracker();
                    progressSpring.setVelocity(LiquidMotion.clamp(vxProgress, -14f, 14f));
                    if (targetChecked != isChecked()) {
                        setChecked(targetChecked);
                    } else {
                        settleWobblePending = true;
                        progressSpring.animateTo(targetChecked ? 1f : 0f,
                                LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
                    }
                } else {
                    dragging = false;
                    dragVelocityPerSec = 0f;
                    recycleVelocityTracker();
                    performClick();
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                trackingTouch = false;
                dragging = false;
                dragVelocityPerSec = 0f;
                recycleVelocityTracker();
                pressScaleSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, 0.78f);
                progressSpring.animateTo(isChecked() ? 1f : 0f,
                        LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private float getThumbTravelSpan() {
        float w = getWidth() - getPaddingLeft() - getPaddingRight();
        float h = getHeight() - getPaddingTop() - getPaddingBottom();
        float inset = Math.max(2f * density, h * 0.085f);
        float thumbDia = Math.max(1f, h - inset * 2f);
        return Math.max(1f, w - inset * 2f - thumbDia);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float availW = w - getPaddingLeft() - getPaddingRight();
        float availH = h - getPaddingTop() - getPaddingBottom();
        // 保持优雅的胶囊比例，即使父容器给了更大高度也垂直居中绘制
        float trackH = Math.min(availH, defaultHeightPx * 1.15f);
        float trackW = Math.min(availW, Math.max(trackH * 1.68f, defaultWidthPx));
        float left = getPaddingLeft() + (availW - trackW) * 0.5f;
        float top = getPaddingTop() + (availH - trackH) * 0.5f;
        trackRect.set(left, top, left + trackW, top + trackH);
        float trackRadius = trackH * 0.5f;

        float progress = LiquidMotion.clamp(progressSpring.get(), 0f, 1f);
        int offColor = customTrackOffColor ? trackOffColor : resolveDefaultTrackOffColor();
        int blendedTrackColor = ColorUtils.blendARGB(offColor, accentColor, progress);
        trackSurface.setStyle(progress > 0.5f ? LiquidGlassSurface.STYLE_ACCENT : LiquidGlassSurface.STYLE_TRACK);
        trackSurface.setAccentColor(accentColor);
        trackSurface.setCustomBaseColor(blendedTrackColor);

        float velocity = dragging ? dragVelocityPerSec : progressSpring.getVelocity();
        float stretchX = LiquidMotion.computeSlideStretch(velocity, 0.024f);
        float pressProgress = LiquidMotion.clamp((1f - pressScaleSpring.get()) / 0.05f, 0f, 1f);
        // 按住滑块时也给予极轻的横向水滴压扁感（总拉伸严格 <= 1.12）
        float effectiveStretchX = LiquidMotion.clamp(
                Math.max(stretchX, 1f + pressProgress * 0.08f), 1f, LiquidMotion.SLIDE_MAX_STRETCH);
        float squashY = LiquidMotion.computeAreaPreservingScaleY(effectiveStretchX);
        float motionIntensity = LiquidMotion.computeMotionIntensity(effectiveStretchX, pressProgress);

        // 1. 胶囊轨道
        if (!isEnabled()) {
            canvas.saveLayerAlpha(trackRect, 128);
        }
        trackSurface.draw(canvas, trackRect, trackRadius, motionIntensity * 0.35f);

        // 2. 液态玻璃水滴滑块
        float inset = Math.max(2.5f * density, trackH * 0.085f);
        float baseDia = Math.max(1f, trackH - inset * 2f);
        float thumbW = baseDia * effectiveStretchX * wobbleXSpring.get();
        float thumbH = baseDia * squashY * wobbleYSpring.get();

        // 滑块在轨道内滚动，边缘随宽度自动对齐不越界
        float minCx = trackRect.left + inset + thumbW * 0.5f;
        float maxCx = trackRect.right - inset - thumbW * 0.5f;
        float cx = minCx + (maxCx - minCx) * progress;
        float cy = trackRect.centerY();

        thumbRect.set(cx - thumbW * 0.5f, cy - thumbH * 0.5f,
                cx + thumbW * 0.5f, cy + thumbH * 0.5f);
        float thumbRadius = Math.min(thumbRect.width(), thumbRect.height()) * 0.5f;

        drawThumbShadow(canvas, thumbRect, thumbRadius, 1f - 0.3f * pressProgress);
        thumbSurface.draw(canvas, thumbRect, thumbRadius, motionIntensity);

        if (!isEnabled()) {
            canvas.restore();
        }
    }

    private void drawThumbShadow(@NonNull Canvas canvas, @NonNull RectF rect,
                                 float radius, float alphaFactor) {
        boolean night = isNightMode();
        int outerAlpha = Math.round((night ? 44f : 22f) * alphaFactor);
        int innerAlpha = Math.round((night ? 64f : 28f) * alphaFactor);

        shadowRect.set(rect.left - 0.5f * density, rect.top + 1.5f * density,
                rect.right + 0.5f * density, rect.bottom + 3.2f * density);
        thumbShadowPaint.setColor(Color.argb(outerAlpha, 0, 0, 0));
        canvas.drawRoundRect(shadowRect, radius, radius, thumbShadowPaint);

        shadowRect.set(rect.left, rect.top + 0.5f * density,
                rect.right, rect.bottom + 1.5f * density);
        thumbShadowPaint.setColor(Color.argb(innerAlpha, 0, 0, 0));
        canvas.drawRoundRect(shadowRect, radius, radius, thumbShadowPaint);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        progressSpring.stop();
        pressScaleSpring.stop();
        wobbleXSpring.stop();
        wobbleYSpring.stop();
        recycleVelocityTracker();
    }
}
