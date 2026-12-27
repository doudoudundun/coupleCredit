package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Apple Liquid Glass 分段选项卡控件（Segmented Control）。
 *
 * <p>严格遵循规范 §3 / §4 / §5 / §6.2：
 * <ul>
 *   <li>标准高度 {@code 40dp}，完全胶囊圆角（9999dp），支持点击切换与手指拖拽滑块；</li>
 *   <li>位移由二阶滑块弹簧（{@code ω=14, ζ=0.72}）驱动，运动中按速度自动产生横向拉伸
 *       （上限严格 {@code <= 1.12}）并伴随面积守恒的纵向微压缩与微弱边缘折射/色散；</li>
 *   <li>抵达目标段时触发非对称双轴液体微晃（X: {@code ω=17, ζ=0.42}；Y: {@code ω=12, ζ=0.34}）后干净稳定；</li>
 *   <li>支持两种指示胶囊模式：{@link #INDICATOR_GLASS}（通透白色玻璃胶囊 + 品牌绿激活文字）与
 *       {@link #INDICATOR_ACCENT}（品牌绿着色玻璃胶囊 + 白色激活文字）。</li>
 * </ul>
 */
public class LiquidSegmentedControl extends View {

    public static final int INDICATOR_GLASS = 0;
    public static final int INDICATOR_ACCENT = 1;

    public interface OnSegmentSelectedListener {
        void onSegmentSelected(int index, @NonNull String title);
    }

    private final LiquidGlassSurface trackSurface;
    private final LiquidGlassSurface indicatorSurface;
    private final LiquidBackdropHelper backdropHelper;

    private final SpringValue slideSpring = new SpringValue(0f);
    private final SpringValue pressScaleSpring = new SpringValue(1f);
    private final SpringValue wobbleXSpring = new SpringValue(1f);
    private final SpringValue wobbleYSpring = new SpringValue(1f);

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface normalTypeface = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface boldTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD);

    private final RectF trackRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF shadowRect = new RectF();

    private final List<String> segments = new ArrayList<>();
    private int selectedIndex = 0;
    private OnSegmentSelectedListener listener;

    private final float density;
    private final int defaultHeightPx;
    private final float insetPx;
    private final int touchSlop;

    private int indicatorMode = INDICATOR_GLASS;
    @ColorInt
    private int accentColor;
    @ColorInt
    private int selectedTextColor;
    @ColorInt
    private int unselectedTextColor;
    private boolean customSelectedTextColor;
    private boolean customUnselectedTextColor;

    // 交互状态
    private boolean dragging;
    private boolean trackingTouch;
    private float downX;
    private float downY;
    private float dragStartIndex;
    private float dragVelocitySegmentsPerSec;
    private VelocityTracker velocityTracker;
    private boolean settleWobblePending;
    private boolean lastSlideMoving;

    public LiquidSegmentedControl(@NonNull Context context) {
        this(context, null);
    }

    public LiquidSegmentedControl(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidSegmentedControl(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        defaultHeightPx = context.getResources().getDimensionPixelSize(R.dimen.lg_height_regular);
        insetPx = context.getResources().getDimension(R.dimen.lg_segmented_inset);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        trackSurface = new LiquidGlassSurface(context);
        trackSurface.setStyle(LiquidGlassSurface.STYLE_TRACK);

        indicatorSurface = new LiquidGlassSurface(context);
        backdropHelper = new LiquidBackdropHelper(this);
        accentColor = ContextCompat.getColor(context, R.color.lg_accent);

        float textSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 14f, context.getResources().getDisplayMetrics());
        int trackColorOverride = 0;
        boolean liveBlur = false;

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.LiquidSegmentedControl, defStyleAttr, 0);
            accentColor = a.getColor(R.styleable.LiquidSegmentedControl_lgAccentColor, accentColor);
            indicatorMode = a.getInt(R.styleable.LiquidSegmentedControl_lgIndicatorMode, INDICATOR_GLASS);
            trackColorOverride = a.getColor(R.styleable.LiquidSegmentedControl_lgTrackColor, 0);
            if (a.hasValue(R.styleable.LiquidSegmentedControl_lgSelectedTextColor)) {
                selectedTextColor = a.getColor(R.styleable.LiquidSegmentedControl_lgSelectedTextColor, accentColor);
                customSelectedTextColor = true;
            }
            if (a.hasValue(R.styleable.LiquidSegmentedControl_lgUnselectedTextColor)) {
                unselectedTextColor = a.getColor(R.styleable.LiquidSegmentedControl_lgUnselectedTextColor,
                        ContextCompat.getColor(context, R.color.lg_text_secondary));
                customUnselectedTextColor = true;
            }
            textSizePx = a.getDimension(R.styleable.LiquidSegmentedControl_lgSegmentTextSize, textSizePx);
            liveBlur = a.getBoolean(R.styleable.LiquidSegmentedControl_lgLiveBlur, false);
            a.recycle();
        }
        backdropHelper.setEnabled(liveBlur);

        if (trackColorOverride != 0) {
            trackSurface.setCustomBaseColor(trackColorOverride);
        }
        applyIndicatorModeColors();

        textPaint.setTextSize(textSizePx);
        textPaint.setTextAlign(Paint.Align.CENTER);
        indicatorShadowPaint.setStyle(Paint.Style.FILL);

        setClickable(true);
        setFocusable(true);
        LiquidGlassSurface.configurePillOutlineAndShadow(this, 0f);

        slideSpring.setListener(value -> {
            float speed = Math.abs(slideSpring.getVelocity());
            if (speed > 0.35f) {
                lastSlideMoving = true;
            }
            if (settleWobblePending && lastSlideMoving && Math.abs(value - selectedIndex) < 0.045f && speed < 1.2f) {
                settleWobblePending = false;
                lastSlideMoving = false;
                triggerSettleWobble();
            }
            invalidate();
        });
        pressScaleSpring.setListener(v -> invalidate());
        wobbleXSpring.setListener(v -> invalidate());
        wobbleYSpring.setListener(v -> invalidate());
    }

    private void applyIndicatorModeColors() {
        indicatorSurface.setAccentColor(accentColor);
        indicatorSurface.setStyle(indicatorMode == INDICATOR_ACCENT
                ? LiquidGlassSurface.STYLE_ACCENT
                : LiquidGlassSurface.STYLE_INDICATOR);

        boolean night = isNightMode();
        if (!customSelectedTextColor) {
            selectedTextColor = (indicatorMode == INDICATOR_ACCENT)
                    ? Color.WHITE
                    : ContextCompat.getColor(getContext(),
                            night ? R.color.lg_text_primary_night : R.color.lg_text_primary);
        }
        if (!customUnselectedTextColor) {
            unselectedTextColor = ContextCompat.getColor(getContext(),
                    night ? R.color.lg_text_secondary_night : R.color.lg_text_secondary);
        }
    }

    private boolean isNightMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    public void setSegments(@NonNull String... titles) {
        setSegments(Arrays.asList(titles));
    }

    public void setSegments(@NonNull List<String> titles) {
        segments.clear();
        segments.addAll(titles);
        if (segments.isEmpty()) {
            selectedIndex = 0;
            slideSpring.snapTo(0f);
        } else {
            selectedIndex = Math.max(0, Math.min(selectedIndex, segments.size() - 1));
            slideSpring.snapTo(selectedIndex);
        }
        updateAccessibilitySummary();
        requestLayout();
        invalidate();
    }

    @NonNull
    public List<String> getSegments() {
        return Collections.unmodifiableList(segments);
    }

    public int getSegmentCount() {
        return segments.size();
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setSelectedIndex(int index) {
        setSelectedIndex(index, true);
    }

    public void setSelectedIndex(int index, boolean animate) {
        setSelectedIndexInternal(index, animate, false);
    }

    private void setSelectedIndexInternal(int index, boolean animate, boolean notifyListener) {
        if (segments.isEmpty()) {
            return;
        }
        int clamped = Math.max(0, Math.min(index, segments.size() - 1));
        boolean changed = (clamped != selectedIndex);
        selectedIndex = clamped;
        updateAccessibilitySummary();

        if (animate && getWidth() > 0) {
            settleWobblePending = true;
            lastSlideMoving = changed || Math.abs(slideSpring.get() - clamped) > 0.02f;
            slideSpring.animateTo(clamped, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
        } else {
            settleWobblePending = false;
            lastSlideMoving = false;
            slideSpring.snapTo(clamped);
            wobbleXSpring.snapTo(1f);
            wobbleYSpring.snapTo(1f);
            invalidate();
        }

        if (notifyListener && changed && listener != null) {
            listener.onSegmentSelected(clamped, segments.get(clamped));
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
        }
    }

    public void setOnSegmentSelectedListener(@Nullable OnSegmentSelectedListener listener) {
        this.listener = listener;
    }

    public void setIndicatorMode(int mode) {
        if (this.indicatorMode != mode) {
            this.indicatorMode = mode;
            applyIndicatorModeColors();
            invalidate();
        }
    }

    public void setAccentColor(@ColorInt int color) {
        this.accentColor = color;
        applyIndicatorModeColors();
        invalidate();
    }

    public void setSelectedTextColor(@ColorInt int color) {
        this.selectedTextColor = color;
        this.customSelectedTextColor = true;
        invalidate();
    }

    public void setUnselectedTextColor(@ColorInt int color) {
        this.unselectedTextColor = color;
        this.customUnselectedTextColor = true;
        invalidate();
    }

    public void setSegmentTextSizeSp(float sp) {
        textPaint.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics()));
        invalidate();
    }

    private void triggerSettleWobble() {
        wobbleXSpring.setVelocity(LiquidMotion.SETTLE_WOBBLE_VX);
        wobbleYSpring.setVelocity(LiquidMotion.SETTLE_WOBBLE_VY);
        wobbleXSpring.animateTo(1f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
        wobbleYSpring.animateTo(1f, LiquidMotion.WOBBLE_Y_STIFFNESS, LiquidMotion.WOBBLE_Y_DAMPING);
    }

    private void updateAccessibilitySummary() {
        if (!segments.isEmpty() && selectedIndex >= 0 && selectedIndex < segments.size()) {
            setContentDescription(segments.get(selectedIndex));
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int count = Math.max(1, segments.size());
        float maxLabel = 0f;
        textPaint.setTypeface(boldTypeface);
        for (String label : segments) {
            maxLabel = Math.max(maxLabel, textPaint.measureText(label));
        }
        float minSegW = Math.max(64f * density, maxLabel + 24f * density);
        int desiredW = Math.round(minSegW * count + insetPx * 2f) + getPaddingLeft() + getPaddingRight();
        int desiredH = defaultHeightPx + getPaddingTop() + getPaddingBottom();

        int w = resolveSize(desiredW, widthMeasureSpec);
        int h = resolveSize(desiredH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        invalidateOutline();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || segments.isEmpty()) {
            return false;
        }
        int count = segments.size();
        float innerLeft = getPaddingLeft() + insetPx;
        float innerWidth = Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight() - insetPx * 2f);
        float segWidth = innerWidth / count;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                trackingTouch = true;
                dragging = false;
                dragVelocitySegmentsPerSec = 0f;
                dragStartIndex = slideSpring.get();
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
                float dy = event.getY() - downY;
                if (!dragging && Math.abs(dx) > touchSlop * 0.7f && Math.abs(dx) >= Math.abs(dy) * 0.65f) {
                    dragging = true;
                    slideSpring.stop();
                }
                if (dragging) {
                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000);
                        dragVelocitySegmentsPerSec = velocityTracker.getXVelocity() / Math.max(1f, segWidth);
                    }
                    float rawIndex = dragStartIndex + dx / Math.max(1f, segWidth);
                    // 边界处施加轻微阻尼橡皮筋感（不超过 ±0.12 段）
                    float clamped = clampWithEdgeResistance(rawIndex, 0f, count - 1f, 0.12f);
                    slideSpring.snapTo(clamped);
                    int hoverIndex = Math.max(0, Math.min(count - 1, Math.round(clamped)));
                    if (hoverIndex != selectedIndex) {
                        selectedIndex = hoverIndex;
                        updateAccessibilitySummary();
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        if (listener != null) {
                            listener.onSegmentSelected(hoverIndex, segments.get(hoverIndex));
                            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
                        }
                    }
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
                if (!trackingTouch) {
                    return false;
                }
                trackingTouch = false;
                pressScaleSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
                int targetIndex;
                if (dragging) {
                    float vxSeg = 0f;
                    if (velocityTracker != null) {
                        velocityTracker.addMovement(event);
                        velocityTracker.computeCurrentVelocity(1000);
                        vxSeg = velocityTracker.getXVelocity() / Math.max(1f, segWidth);
                    }
                    float projected = slideSpring.get() + vxSeg * 0.06f;
                    targetIndex = Math.max(0, Math.min(count - 1, Math.round(projected)));
                    slideSpring.setVelocity(LiquidMotion.clamp(vxSeg, -18f, 18f));
                } else {
                    float relX = event.getX() - innerLeft;
                    targetIndex = Math.max(0, Math.min(count - 1, (int) (relX / segWidth)));
                    performClick();
                }
                dragging = false;
                dragVelocitySegmentsPerSec = 0f;
                recycleVelocityTracker();
                setSelectedIndexInternal(targetIndex, true, true);
                return true;

            case MotionEvent.ACTION_CANCEL:
                trackingTouch = false;
                dragging = false;
                dragVelocitySegmentsPerSec = 0f;
                recycleVelocityTracker();
                pressScaleSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, 0.78f);
                slideSpring.animateTo(selectedIndex, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private static float clampWithEdgeResistance(float value, float min, float max, float maxOvershoot) {
        if (value < min) {
            float over = min - value;
            return min - maxOvershoot * (1f - (float) Math.exp(-over * 3f));
        }
        if (value > max) {
            float over = value - max;
            return max + maxOvershoot * (1f - (float) Math.exp(-over * 3f));
        }
        return value;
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
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        // 1. 磨砂玻璃底层轨道（支持实时高斯模糊透出）
        trackRect.set(getPaddingLeft(), getPaddingTop(), w - getPaddingRight(), h - getPaddingBottom());
        float trackRadius = Math.min(trackRect.width(), trackRect.height()) * 0.5f;
        boolean hasLiveBackdrop = backdropHelper.drawBackdrop(canvas, trackRect, trackRadius, 0f);
        trackSurface.setBackdropActive(hasLiveBackdrop);
        trackSurface.draw(canvas, trackRect, trackRadius, 0f);

        int count = segments.size();
        if (count == 0) {
            return;
        }

        float innerLeft = trackRect.left + insetPx;
        float innerTop = trackRect.top + insetPx;
        float innerWidth = Math.max(1f, trackRect.width() - insetPx * 2f);
        float innerHeight = Math.max(1f, trackRect.height() - insetPx * 2f);
        float segWidth = innerWidth / count;

        // 2. 液态滑动指示胶囊（叠加按压缩放、速度拉伸 ≤ 1.12、非对称双轴微晃）
        float pos = slideSpring.get();
        float velocity = dragging ? dragVelocitySegmentsPerSec : slideSpring.getVelocity();
        float stretchX = LiquidMotion.computeSlideStretch(velocity, 0.018f);
        float squashY = LiquidMotion.computeAreaPreservingScaleY(stretchX);
        float pressScale = pressScaleSpring.get();
        float scaleX = pressScale * stretchX * wobbleXSpring.get();
        float scaleY = pressScale * squashY * wobbleYSpring.get();

        float pillCx = innerLeft + (pos + 0.5f) * segWidth;
        float pillCy = innerTop + innerHeight * 0.5f;
        float pillW = segWidth * scaleX;
        float pillH = innerHeight * scaleY;

        pillRect.set(pillCx - pillW * 0.5f, pillCy - pillH * 0.5f,
                pillCx + pillW * 0.5f, pillCy + pillH * 0.5f);
        // 避免超调时越出轨道太远
        float minL = trackRect.left + insetPx * 0.4f;
        float maxR = trackRect.right - insetPx * 0.4f;
        if (pillRect.left < minL) {
            pillRect.offset(minL - pillRect.left, 0f);
        } else if (pillRect.right > maxR) {
            pillRect.offset(maxR - pillRect.right, 0f);
        }
        float pillRadius = Math.min(pillRect.width(), pillRect.height()) * 0.5f;

        // 指示胶囊柔和接触阴影（两层半透明叠画，硬件加速友好）
        boolean night = isNightMode();
        float shadowAlphaFactor = 1f - 0.35f * LiquidMotion.clamp((1f - pressScale) / 0.05f, 0f, 1f);
        drawSoftPillShadow(canvas, pillRect, pillRadius, night, shadowAlphaFactor);

        float motionIntensity = LiquidMotion.computeMotionIntensity(stretchX,
                LiquidMotion.clamp((1f - pressScale) / 0.05f, 0f, 1f));
        indicatorSurface.draw(canvas, pillRect, pillRadius, motionIntensity);

        // 3. 分段文字（随指示胶囊位置连续混色）
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textBaseline = pillCy - (fm.ascent + fm.descent) * 0.5f;
        for (int i = 0; i < count; i++) {
            float segCx = innerLeft + (i + 0.5f) * segWidth;
            float proximity = LiquidMotion.clamp(1f - Math.abs(pos - i), 0f, 1f);
            textPaint.setTypeface(proximity > 0.5f ? boldTypeface : normalTypeface);
            textPaint.setColor(ColorUtils.blendARGB(unselectedTextColor, selectedTextColor, proximity));
            canvas.drawText(segments.get(i), segCx, textBaseline, textPaint);
        }
    }

    private void drawSoftPillShadow(@NonNull Canvas canvas, @NonNull RectF rect,
                                    float radius, boolean night, float alphaFactor) {
        int outerAlpha = Math.round((night ? 32f : 10f) * alphaFactor);
        int innerAlpha = Math.round((night ? 46f : 14f) * alphaFactor);

        shadowRect.set(rect.left - 0.5f * density, rect.top + 1.0f * density,
                rect.right + 0.5f * density, rect.bottom + 2.5f * density);
        indicatorShadowPaint.setColor(Color.argb(outerAlpha, 20, 24, 21));
        canvas.drawRoundRect(shadowRect, radius, radius, indicatorShadowPaint);

        shadowRect.set(rect.left, rect.top + 0.5f * density,
                rect.right, rect.bottom + 1.2f * density);
        indicatorShadowPaint.setColor(Color.argb(innerAlpha, 20, 24, 21));
        canvas.drawRoundRect(shadowRect, radius, radius, indicatorShadowPaint);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.TabWidget");
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        backdropHelper.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        backdropHelper.onDetachedFromWindow();
        super.onDetachedFromWindow();
        slideSpring.stop();
        pressScaleSpring.stop();
        wobbleXSpring.stop();
        wobbleYSpring.stop();
        recycleVelocityTracker();
    }
}
