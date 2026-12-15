package com.example.couplecredit.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

import androidx.annotation.Nullable;

/** Decorative three-step indicator; its labels are supplied separately by the host. */
public class FoodScanProgressView extends View {
    private static final int GREEN = Color.rgb(8, 188, 129);
    private static final int PENDING = Color.rgb(146, 155, 160);
    private static final long PULSE_DURATION_MS = 1500L;

    private final float density;
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    @Nullable private ValueAnimator animator;
    private boolean prepared;
    private boolean activeRequested;
    private boolean aggregatedVisible = true;
    private float pulseFraction = 0.5f;

    public FoodScanProgressView(Context context) {
        this(context, null);
    }

    public FoodScanProgressView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FoodScanProgressView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        linePaint.setStrokeWidth(dp(1.2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setStrokeWidth(dp(1.6f));
        outlinePaint.setColor(PENDING);
        checkPaint.setColor(Color.WHITE);
        checkPaint.setStrokeWidth(dp(2));
        checkPaint.setStrokeCap(Paint.Cap.ROUND);
        checkPaint.setStrokeJoin(Paint.Join.ROUND);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** False: photo preparation is active. True: preparation is done and analysis is active. */
    public void setPrepared(boolean prepared) {
        if (this.prepared == prepared) return;
        this.prepared = prepared;
        invalidate();
    }

    /** Requests a breathing halo, subject to visibility and system animation settings. */
    public void setActive(boolean active) {
        activeRequested = active;
        updateAnimationState();
        invalidate();
    }

    public boolean isAnimating() {
        return animator != null && animator.isStarted() && ValueAnimator.areAnimatorsEnabled();
    }

    public float getPulseFraction() {
        return pulseFraction;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.round(dp(300)), widthMeasureSpec);
        int height = resolveSize(Math.round(dp(28)), heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float y = getHeight() / 2f;
        float first = width / 6f;
        float second = width / 2f;
        float third = width * 5f / 6f;
        float lineGap = dp(13);

        if (second - first > lineGap * 2) {
            linePaint.setColor(prepared ? GREEN : Color.rgb(218, 225, 226));
            canvas.drawLine(first + lineGap, y, second - lineGap, y, linePaint);
            linePaint.setColor(Color.rgb(218, 225, 226));
            canvas.drawLine(second + lineGap, y, third - lineGap, y, linePaint);
        }

        if (prepared) {
            drawDone(canvas, first, y);
            drawActive(canvas, second, y);
        } else {
            drawActive(canvas, first, y);
            drawPending(canvas, second, y);
        }
        drawPending(canvas, third, y);
    }

    private void drawDone(Canvas canvas, float x, float y) {
        fillPaint.setColor(GREEN);
        canvas.drawCircle(x, y, dp(9.5f), fillPaint);
        canvas.drawLine(x - dp(4), y, x - dp(1.2f), y + dp(2.7f), checkPaint);
        canvas.drawLine(x - dp(1.2f), y + dp(2.7f), x + dp(4), y - dp(3.1f), checkPaint);
    }

    private void drawActive(Canvas canvas, float x, float y) {
        haloPaint.setColor(Color.rgb(80, 231, 178));
        haloPaint.setAlpha(Math.round(26 + pulseFraction * 27));
        canvas.drawCircle(x, y, dp(11.5f + pulseFraction * 1.5f), haloPaint);
        haloPaint.setAlpha(Math.round(45 + pulseFraction * 22));
        canvas.drawCircle(x, y, dp(9.5f), haloPaint);
        fillPaint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, dp(8), fillPaint);
        fillPaint.setColor(GREEN);
        canvas.drawCircle(x, y, dp(6), fillPaint);
    }

    private void drawPending(Canvas canvas, float x, float y) {
        canvas.drawCircle(x, y, dp(8.5f), outlinePaint);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimationState();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateAnimationState();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateAnimationState();
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        aggregatedVisible = isVisible;
        updateAnimationState();
    }

    private void updateAnimationState() {
        boolean shouldAnimate = activeRequested && isAttachedToWindow() && aggregatedVisible
                && getWindowVisibility() == VISIBLE && isShown()
                && ValueAnimator.areAnimatorsEnabled();
        if (!shouldAnimate) {
            stopAnimator();
            return;
        }
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(PULSE_DURATION_MS);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.setInterpolator(new AccelerateDecelerateInterpolator());
            animator.addUpdateListener(valueAnimator -> {
                if (!ValueAnimator.areAnimatorsEnabled()) {
                    stopAnimator();
                    return;
                }
                pulseFraction = (Float) valueAnimator.getAnimatedValue();
                invalidate();
            });
        }
        if (!animator.isStarted()) animator.start();
    }

    private void stopAnimator() {
        if (animator != null && animator.isStarted()) animator.cancel();
    }

    private float dp(float value) {
        return value * density;
    }
}
