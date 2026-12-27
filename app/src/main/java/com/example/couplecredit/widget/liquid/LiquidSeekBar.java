package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatSeekBar;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.example.couplecredit.R;

/**
 * Apple Liquid Glass 透镜滑块（规范 6.4 Lens Slider，全局自动接管所有 {@code <SeekBar>}）。
 *
 * <p>核心动词：<b>放大成透镜 (Magnify)</b>：
 * <ul>
 *   <li>静态态：通透液态玻璃轨道 + 品牌绿 {@code #07C160} 着色玻璃进度条 + 细腻刻度点 + 晶莹玻璃胶囊滑块；</li>
 *   <li>拖动按压态：滑块通过二阶弹簧瞬间膨胀 {@code 1.25x} 成为透明液态玻璃放大镜，
 *       内部清晰折射放大下方轨道与刻度线，边缘泛起极克制 RGB 微色散（R 1.12 / B 0.88）；</li>
 *   <li>松手态：弹性收缩回正圆并触发轻微双轴水滴回弹。</li>
 * </ul>
 */
public class LiquidSeekBar extends AppCompatSeekBar {

    private final LiquidGlassSurface trackSurface;
    private final LiquidGlassSurface fillSurface;
    private final LiquidGlassSurface lensSurface;

    private final SpringValue magnifySpring = new SpringValue(0f);
    private final SpringValue stretchSpring = new SpringValue(0f);

    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();
    private final RectF thumbRect = new RectF();
    private final Path lensClipPath = new Path();
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float density;
    private final int accentColor;
    private float lastTouchX;

    public LiquidSeekBar(@NonNull Context context) {
        this(context, null);
    }

    public LiquidSeekBar(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, androidx.appcompat.R.attr.seekBarStyle);
    }

    public LiquidSeekBar(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.density = getResources().getDisplayMetrics().density;
        this.accentColor = ContextCompat.getColor(context, R.color.lg_accent);

        trackSurface = new LiquidGlassSurface(context);
        trackSurface.setStyle(LiquidGlassSurface.STYLE_TRACK);

        fillSurface = new LiquidGlassSurface(context);
        fillSurface.setStyle(LiquidGlassSurface.STYLE_ACCENT);
        fillSurface.setAccentColor(accentColor);

        lensSurface = new LiquidGlassSurface(context);
        lensSurface.setStyle(LiquidGlassSurface.STYLE_INDICATOR);
        lensSurface.setAccentColor(accentColor);

        tickPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);

        // 隐藏原生 SeekBar 绘制，完全交由本类绘制液态玻璃透镜滑块
        setThumb(null);
        setProgressDrawable(null);
        setBackgroundColor(Color.TRANSPARENT);
        setSplitTrack(false);
        setMinimumHeight(Math.round(44f * density));

        magnifySpring.setListener(v -> invalidate());
        stretchSpring.setListener(v -> invalidate());
    }

    @Override
    protected synchronized void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredH = Math.round(44f * density) + getPaddingTop() + getPaddingBottom();
        int desiredW = Math.round(200f * density) + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(
                resolveSizeAndState(desiredW, widthMeasureSpec, 0),
                resolveSizeAndState(desiredH, heightMeasureSpec, 0)
        );
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastTouchX = event.getX();
                magnifySpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
                break;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getX() - lastTouchX;
                lastTouchX = event.getX();
                float targetStretch = LiquidMotion.clamp(dx / (14f * density), -1f, 1f);
                stretchSpring.animateTo(targetStretch, LiquidMotion.SLIDE_STIFFNESS, LiquidMotion.SLIDE_DAMPING);
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                magnifySpring.animateTo(0f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
                stretchSpring.animateTo(0f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
                break;
            default:
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

        float mag = LiquidMotion.clamp(magnifySpring.get(), 0f, 1.15f);
        float stretch = LiquidMotion.clamp(Math.abs(stretchSpring.get()), 0f, 1f);

        float baseThumbW = 28f * density;
        float baseThumbH = 22f * density;
        float lensScale = 1f + 0.25f * mag;
        float thumbW = baseThumbW * lensScale * (1f + 0.08f * stretch);
        float thumbH = baseThumbH * lensScale * (1f - 0.04f * stretch);

        float sidePad = Math.max(Math.max(getPaddingLeft(), getPaddingRight()), 20f * density);
        float trackLeft = sidePad;
        float trackRight = Math.max(trackLeft + 16f, w - sidePad);
        float cy = h * 0.5f;
        float trackH = (7.5f + 1.5f * mag) * density;
        float trackR = trackH * 0.5f;

        trackRect.set(trackLeft, cy - trackH * 0.5f, trackRight, cy + trackH * 0.5f);
        trackSurface.draw(canvas, trackRect, trackR, 0f);

        int minVal = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O ? getMin() : 0;
        int span = Math.max(1, getMax() - minVal);
        float ratio = LiquidMotion.clamp((float) (getProgress() - minVal) / span, 0f, 1f);
        float thumbCx = trackLeft + (trackRight - trackLeft) * ratio;

        if (thumbCx > trackLeft + trackR) {
            fillRect.set(trackLeft, trackRect.top, Math.min(trackRight, thumbCx + trackR * 0.4f), trackRect.bottom);
            fillSurface.draw(canvas, fillRect, trackR, mag * 0.4f);
        }

        // 绘制轨道刻度点
        drawTrackTicks(canvas, trackLeft, trackRight, cy, thumbCx, 1f, night);

        // 透镜滑块阴影
        thumbRect.set(thumbCx - thumbW * 0.5f, cy - thumbH * 0.5f,
                thumbCx + thumbW * 0.5f, cy + thumbH * 0.5f);
        float thumbR = thumbH * 0.5f;
        shadowPaint.setColor(Color.argb(night ? 64 : 26, 0, 0, 0));
        canvas.drawRoundRect(
                thumbRect.left, thumbRect.top + (2f + mag * 1.5f) * density,
                thumbRect.right, thumbRect.bottom + (2f + mag * 1.5f) * density,
                thumbR, thumbR, shadowPaint);

        // 放大态：在透明透镜内部清晰折射放大下方轨道与刻度线（1.25x 光学放大效果）
        if (mag > 0.05f) {
            lensClipPath.reset();
            lensClipPath.addRoundRect(thumbRect, thumbR, thumbR, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(lensClipPath);
            float zoom = 1f + 0.28f * mag;
            canvas.scale(zoom, zoom, thumbCx, cy);
            trackSurface.draw(canvas, trackRect, trackR, 0f);
            if (thumbCx > trackLeft + trackR) {
                fillSurface.draw(canvas, fillRect, trackR, 0.3f);
            }
            drawTrackTicks(canvas, trackLeft, trackRight, cy, thumbCx, 1.15f, night);
            canvas.restoreToCount(save);
        }

        // 绘制液态玻璃滑块本体（放大时更加清澈通透，展现光学透镜质感）
        if (mag > 0.08f) {
            lensSurface.setStyle(LiquidGlassSurface.STYLE_CLEAR);
            int clearAlpha = Math.round(235 - mag * 135f);
            lensSurface.setCustomBaseColor(night
                    ? Color.argb(Math.max(72, clearAlpha - 40), 56, 58, 66)
                    : Color.argb(Math.max(88, clearAlpha), 255, 255, 255));
        } else {
            lensSurface.setStyle(LiquidGlassSurface.STYLE_INDICATOR);
            lensSurface.setCustomBaseColor(0);
        }
        lensSurface.draw(canvas, thumbRect, thumbR, LiquidMotion.clamp(mag * 0.85f + stretch * 0.3f, 0f, 1f));
    }

    private void drawTrackTicks(@NonNull Canvas canvas, float left, float right, float cy,
                                float thumbCx, float scale, boolean night) {
        int tickCount = 9;
        float span = right - left;
        if (span <= 24f * density) {
            return;
        }
        float dotR = 1.4f * density * scale;
        for (int i = 1; i < tickCount; i++) {
            float tx = left + span * (i / (float) tickCount);
            boolean active = tx <= thumbCx;
            if (active) {
                tickPaint.setColor(Color.argb(175, 255, 255, 255));
            } else {
                tickPaint.setColor(ColorUtils.setAlphaComponent(
                        night ? Color.WHITE : Color.parseColor("#86868B"), night ? 70 : 95));
            }
            canvas.drawCircle(tx, cy, dotR, tickPaint);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        magnifySpring.stop();
        stretchSpring.stop();
        super.onDetachedFromWindow();
    }
}
