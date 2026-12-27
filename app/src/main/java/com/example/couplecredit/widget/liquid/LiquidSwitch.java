package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 液态翻滚开关（继承 {@link SwitchCompat}，零改代码全局自动接管所有 {@code SwitchCompat}）。
 *
 * <p>遵循规范 6.3（翻过去 Flip）：
 * <ul>
 *   <li>保留 {@link SwitchCompat} 左侧标签文本（如有）及全部 {@code setChecked / setOnCheckedChangeListener} 契约；</li>
 *   <li>右侧以物理弹簧（ω=14, ζ=0.72）驱动圆形玻璃滑块翻滚，运动中向移动方向拉长成水滴椭圆（≤ 1.12x），
 *       轨道底色丝滑过渡至品牌绿 {@code #07C160}，落位瞬间恢复正圆并触发水滴微晃。</li>
 * </ul>
 */
public class LiquidSwitch extends SwitchCompat {

    private final LiquidGlassSurface trackSurface;
    private final LiquidGlassSurface thumbSurface;
    private final SpringValue progressSpring = new SpringValue(0f);
    private final SpringValue pressSpring = new SpringValue(0f);
    private final SpringValue wobbleSpring = new SpringValue(0f);

    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();
    private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float switchWidthPx;
    private final float switchHeightPx;
    private final float thumbInsetPx;
    private final float density;
    private final int accentColor;
    private boolean initialized;

    public LiquidSwitch(@NonNull Context context) {
        this(context, null);
    }

    public LiquidSwitch(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, androidx.appcompat.R.attr.switchStyle);
    }

    public LiquidSwitch(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.density = getResources().getDisplayMetrics().density;
        this.switchWidthPx = 56f * density;
        this.switchHeightPx = 32f * density;
        this.thumbInsetPx = 3f * density;
        this.accentColor = ContextCompat.getColor(context, R.color.lg_accent);

        trackSurface = new LiquidGlassSurface(context);
        trackSurface.setStyle(LiquidGlassSurface.STYLE_TRACK);
        trackSurface.setAccentColor(accentColor);

        thumbSurface = new LiquidGlassSurface(context);
        thumbSurface.setStyle(LiquidGlassSurface.STYLE_INDICATOR);
        thumbSurface.setAccentColor(accentColor);

        thumbShadowPaint.setStyle(Paint.Style.FILL);
        thumbShadowPaint.setColor(Color.argb(26, 0, 0, 0));

        // 隐藏原生 SwitchCompat 的默认轨道/拇指，由本类绘制液态玻璃版本，同时保留文字布局与点击逻辑
        setThumbDrawable(null);
        setTrackDrawable(null);
        setShowText(false);
        setBackgroundColor(Color.TRANSPARENT);
        setMinHeight(Math.max(getMinHeight(), Math.round(switchHeightPx + 4f * density)));
        setSwitchMinWidth(Math.round(switchWidthPx));

        progressSpring.snapTo(isChecked() ? 1f : 0f);
        progressSpring.setListener(v -> invalidate());
        pressSpring.setListener(v -> invalidate());
        wobbleSpring.setListener(v -> invalidate());
        initialized = true;
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = (isChecked() != checked);
        super.setChecked(checked);
        if (!initialized) {
            return;
        }
        if (isLaidOut() && changed) {
            progressSpring.animateTo(checked ? 1f : 0f, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
            wobbleSpring.setVelocity(checked ? 1.8f : -1.8f);
            wobbleSpring.animateTo(0f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
        } else {
            progressSpring.snapTo(checked ? 1f : 0f);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                pressSpring.animateTo(0f, LiquidMotion.PRESS_STIFFNESS, 0.72f);
                break;
            default:
                break;
        }
        return super.onTouchEvent(ev);
    }

    @Override
    public void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int minW = Math.round(switchWidthPx) + getPaddingLeft() + getPaddingRight();
        int minH = Math.round(switchHeightPx + 4f * density) + getPaddingTop() + getPaddingBottom();
        CharSequence text = getText();
        if (text != null && text.length() > 0) {
            minW += Math.round(getPaint().measureText(text, 0, text.length()) + 12f * density);
        }
        int resolvedW = Math.max(getMeasuredWidth(), minW);
        int resolvedH = Math.max(getMeasuredHeight(), minH);
        setMeasuredDimension(
                resolveSize(resolvedW, widthMeasureSpec),
                resolveSize(resolvedH, heightMeasureSpec)
        );
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // 先让父级绘制标签文字（如果 SwitchCompat 带有 android:text）
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        float right = w - getPaddingRight();
        float left = Math.max(getPaddingLeft(), right - switchWidthPx);
        float cy = h * 0.5f;
        float top = cy - switchHeightPx * 0.5f;
        float bottom = cy + switchHeightPx * 0.5f;
        trackRect.set(left, top, right, bottom);
        float trackRadius = switchHeightPx * 0.5f;

        float p = LiquidMotion.clamp(progressSpring.get(), 0f, 1f);
        int offColor = ContextCompat.getColor(getContext(),
                night ? R.color.lg_track_fill_night : R.color.lg_track_fill_light);
        int blendedTrack = ColorUtils.blendARGB(offColor, accentColor, p);
        trackSurface.setStyle(p > 0.55f ? LiquidGlassSurface.STYLE_ACCENT : LiquidGlassSurface.STYLE_TRACK);
        trackSurface.setCustomBaseColor(blendedTrack);

        float stretch = LiquidMotion.computeSlideStretch(progressSpring.getVelocity(), 0.026f);
        float press = pressSpring.get();
        float motion = LiquidMotion.computeMotionIntensity(stretch, press);
        trackSurface.draw(canvas, trackRect, trackRadius, motion * 0.6f);

        // 计算滑块水滴形变（滑动中横向拉长至多 1.12x + 按压微扁）
        float baseDiameter = switchHeightPx - thumbInsetPx * 2f;
        float wobble = wobbleSpring.get();
        float widthScale = LiquidMotion.clamp(stretch + press * 0.14f + Math.abs(wobble) * 0.04f, 0.92f, 1.20f);
        float heightScale = LiquidMotion.clamp(LiquidMotion.computeAreaPreservingScaleY(stretch) - press * 0.05f, 0.88f, 1.06f);
        float thumbW = baseDiameter * widthScale;
        float thumbH = baseDiameter * heightScale;

        float travelStart = trackRect.left + thumbInsetPx + thumbW * 0.5f;
        float travelEnd = trackRect.right - thumbInsetPx - thumbW * 0.5f;
        float thumbCx = travelStart + (travelEnd - travelStart) * p;

        thumbRect.set(thumbCx - thumbW * 0.5f, cy - thumbH * 0.5f,
                thumbCx + thumbW * 0.5f, cy + thumbH * 0.5f);

        // 滑块底部接触微影
        thumbShadowPaint.setColor(Color.argb(night ? 56 : 26, 0, 0, 0));
        canvas.drawRoundRect(
                thumbRect.left, thumbRect.top + 1.5f * density,
                thumbRect.right, thumbRect.bottom + 1.5f * density,
                thumbH * 0.5f, thumbH * 0.5f, thumbShadowPaint);

        thumbSurface.draw(canvas, thumbRect, thumbH * 0.5f, motion);
    }

    @Override
    protected void onDetachedFromWindow() {
        progressSpring.stop();
        pressSpring.stop();
        wobbleSpring.stop();
        super.onDetachedFromWindow();
    }
}
