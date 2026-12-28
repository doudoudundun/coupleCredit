package com.example.couplecredit.widget.liquid;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 柔瓷暖白骨架屏（Silk & Ceramic Skeleton Shimmer）。
 *
 * <p>绘制 3 张带 0.85dp 暖瓷细边线的圆角白卡与轻盈暖米色流光条；
 * 仅在可见且挂载到窗口时运行动画，隐藏或销毁后自动释放动画零后台开销。
 */
public class CeramicSkeletonView extends View {

    private static final int CARD_COUNT = 3;

    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF barRect = new RectF();

    private final float density;
    private float shimmerPhase = 0f;
    @Nullable
    private ValueAnimator animator;

    public CeramicSkeletonView(Context context) {
        this(context, null);
    }

    public CeramicSkeletonView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CeramicSkeletonView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.density = context.getResources().getDisplayMetrics().density;

        cardPaint.setStyle(Paint.Style.FILL);
        cardPaint.setColor(0xFFFFFFFF);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, 0.85f * density));
        borderPaint.setColor(0xFFDDDAD1);

        barPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncAnimationState();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopShimmer();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncAnimationState();
    }

    private void syncAnimationState() {
        if (isAttachedToWindow() && getVisibility() == VISIBLE) {
            startShimmer();
        } else {
            stopShimmer();
        }
    }

    private void startShimmer() {
        if (animator != null && animator.isRunning()) {
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1350L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            shimmerPhase = (float) a.getAnimatedValue();
            postInvalidateOnAnimation();
        });
        animator.start();
    }

    private void stopShimmer() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredHeight = Math.round((CARD_COUNT * 102f + 16f) * density);
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = resolveSize(desiredHeight, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        if (w <= 0) return;

        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        cardPaint.setColor(night ? 0xFF171B19 : 0xFFFFFFFF);
        borderPaint.setColor(night ? 0xFF2A322E : 0xFFDDDAD1);

        float padH = 16f * density;
        float top = 8f * density;
        float cardH = 88f * density;
        float gap = 12f * density;
        float radius = 18f * density;
        float barRadius = 7f * density;

        float sweepX = -w * 0.5f + shimmerPhase * (w * 2.0f);
        int[] shimmerColors = night
                ? new int[]{0xFF202623, 0xFF2E3632, 0xFF202623}
                : new int[]{0xFFEDEAE2, 0xFFF9F8F4, 0xFFEDEAE2};
        Shader shimmer = new LinearGradient(
                sweepX, 0f, sweepX + w * 0.65f, 0f,
                shimmerColors,
                new float[]{0f, 0.5f, 1f},
                Shader.TileMode.CLAMP);
        barPaint.setShader(shimmer);

        for (int i = 0; i < CARD_COUNT; i++) {
            float cardTop = top + i * (cardH + gap);
            cardRect.set(padH, cardTop, w - padH, cardTop + cardH);
            canvas.drawRoundRect(cardRect, radius, radius, cardPaint);
            canvas.drawRoundRect(cardRect, radius, radius, borderPaint);

            float innerLeft = cardRect.left + 16f * density;
            float innerWidth = cardRect.width() - 32f * density;
            // Icon placeholder
            float iconSize = 42f * density;
            float iconTop = cardTop + (cardH - iconSize) * 0.5f;
            barRect.set(innerLeft, iconTop, innerLeft + iconSize, iconTop + iconSize);
            canvas.drawRoundRect(barRect, 12f * density, 12f * density, barPaint);

            float textLeft = innerLeft + iconSize + 14f * density;
            float textAvail = Math.max(40f * density, innerWidth - iconSize - 14f * density);
            // Title bar
            barRect.set(textLeft, cardTop + 22f * density, textLeft + textAvail * (i == 1 ? 0.58f : 0.72f), cardTop + 36f * density);
            canvas.drawRoundRect(barRect, barRadius, barRadius, barPaint);
            // Subtitle bar
            barRect.set(textLeft, cardTop + 48f * density, textLeft + textAvail * (i == 2 ? 0.36f : 0.48f), cardTop + 60f * density);
            canvas.drawRoundRect(barRect, barRadius, barRadius, barPaint);
        }
    }
}
