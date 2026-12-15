package com.example.couplecredit.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

/** Decorative scanning treatment for a photo or an abstract waiting panel. */
public class FoodScanView extends View {
    private static final int MAX_PREVIEW_SIDE = 1024;
    private static final int SAMPLE_SIDE = 80;
    private static final int GRID_SIDE = 9;
    private static final int MAX_PARTICLES = 60;
    private static final int MIN_GRADIENT_SQUARED = 52 * 52;
    private static final long SCAN_DURATION_MS = 2900L;
    private static final float TWO_PI = (float) (Math.PI * 2.0);

    private final float density;
    private final Paint backgroundPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint beamPaint = new Paint();
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint particlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panelRect = new RectF();
    private final RectF photoRect = new RectF();
    private final Path panelPath = new Path();
    private final Matrix beamMatrix = new Matrix();
    private final float[] particleX = new float[MAX_PARTICLES];
    private final float[] particleY = new float[MAX_PARTICLES];
    private final float[] particlePhase = new float[MAX_PARTICLES];
    private final float[] particleStrength = new float[MAX_PARTICLES];

    @Nullable private Bitmap previewBitmap;
    @Nullable private LinearGradient beamGradient;
    @Nullable private ValueAnimator animator;
    private int particleCount;
    private float cornerRadius;
    private float beamHalfHeight;
    private float scanFraction = 0.42f;
    private boolean scanningRequested;
    private boolean aggregatedVisible = true;

    public FoodScanView(Context context) {
        this(context, null);
    }

    public FoodScanView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FoodScanView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        gridPaint.setColor(Color.argb(54, 99, 183, 154));
        gridPaint.setStrokeWidth(dp(1));
        bracketPaint.setColor(Color.argb(120, 40, 170, 128));
        bracketPaint.setStrokeWidth(dp(1.1f));
        bracketPaint.setStrokeCap(Paint.Cap.ROUND);
        cornerGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        cornerGlowPaint.setStrokeWidth(dp(4));
        cornerPaint.setStrokeCap(Paint.Cap.ROUND);
        cornerPaint.setStrokeWidth(dp(2.4f));
        linePaint.setColor(Color.argb(235, 235, 255, 245));
        linePaint.setStrokeWidth(dp(2.2f));
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * Uses a bounded preview and samples its visual edges. The supplied bitmap is never recycled;
     * callers should keep it valid until another preview is supplied or {@link #clearPreview()}.
     */
    public void setPreviewBitmap(@Nullable Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            clearPreview();
            return;
        }

        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int longestSide = Math.max(width, height);
        if (longestSide > MAX_PREVIEW_SIDE) {
            float scale = (float) MAX_PREVIEW_SIDE / longestSide;
            previewBitmap = Bitmap.createScaledBitmap(bitmap,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
        } else {
            previewBitmap = bitmap;
        }
        sampleEdges(previewBitmap);
        updatePhotoRect();
        invalidate();
    }

    public void clearPreview() {
        previewBitmap = null;
        particleCount = 0;
        photoRect.setEmpty();
        invalidate();
    }

    /** Requests scanning; actual animation also depends on visibility and system settings. */
    public void setScanning(boolean scanning) {
        scanningRequested = scanning;
        updateAnimationState();
        invalidate();
    }

    /** Returns whether the scan animator is actually running. */
    public boolean isAnimating() {
        return animator != null && animator.isStarted() && ValueAnimator.areAnimatorsEnabled();
    }

    /** Current top-to-bottom scan position, in the range 0 to 1. */
    public float getScanFraction() {
        return scanFraction;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.round(dp(300)), widthMeasureSpec);
        int desiredHeight = Math.round(width * 1073f / 792f);
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        float inset = dp(0.5f);
        panelRect.set(inset, inset, Math.max(inset, width - inset),
                Math.max(inset, height - inset));
        cornerRadius = Math.min(dp(18), Math.min(panelRect.width(), panelRect.height()) / 2f);
        panelPath.reset();
        panelPath.addRoundRect(panelRect, cornerRadius, cornerRadius, Path.Direction.CW);

        float shaderWidth = Math.max(1f, panelRect.width());
        float shaderHeight = Math.max(1f, panelRect.height());
        backgroundPaint.setShader(new LinearGradient(0, 0, shaderWidth, shaderHeight,
                Color.rgb(240, 252, 247), Color.rgb(217, 246, 235), Shader.TileMode.CLAMP));
        beamHalfHeight = Math.max(dp(22), Math.min(dp(42), shaderHeight * 0.14f));
        beamGradient = new LinearGradient(0, -beamHalfHeight, 0, beamHalfHeight,
                new int[] {Color.TRANSPARENT, Color.argb(24, 73, 241, 176),
                        Color.argb(115, 115, 255, 195), Color.argb(36, 75, 239, 177),
                        Color.TRANSPARENT},
                new float[] {0f, 0.31f, 0.5f, 0.69f, 1f}, Shader.TileMode.CLAMP);
        beamPaint.setShader(beamGradient);
        updatePhotoRect();
    }

    private void updatePhotoRect() {
        Bitmap bitmap = previewBitmap;
        if (bitmap == null || bitmap.isRecycled() || panelRect.isEmpty()) {
            photoRect.setEmpty();
            return;
        }
        float scale = Math.max(panelRect.width() / bitmap.getWidth(),
                panelRect.height() / bitmap.getHeight());
        float width = bitmap.getWidth() * scale;
        float height = bitmap.getHeight() * scale;
        float left = panelRect.centerX() - width / 2f;
        float top = panelRect.centerY() - height / 2f;
        photoRect.set(left, top, left + width, top + height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (panelRect.isEmpty()) return;

        int saveCount = canvas.save();
        canvas.clipPath(panelPath);
        canvas.drawRect(panelRect, backgroundPaint);
        Bitmap bitmap = previewBitmap;
        boolean hasPhoto = bitmap != null && !bitmap.isRecycled() && !photoRect.isEmpty();
        if (hasPhoto) {
            canvas.drawBitmap(bitmap, null, photoRect, photoPaint);
            drawParticles(canvas);
        } else {
            drawAbstractPanel(canvas);
        }

        float scanY = panelRect.top + panelRect.height() * scanFraction;
        if (beamGradient != null) {
            beamMatrix.setTranslate(0, scanY);
            beamGradient.setLocalMatrix(beamMatrix);
            canvas.drawRect(panelRect.left, scanY - beamHalfHeight,
                    panelRect.right, scanY + beamHalfHeight, beamPaint);
        }
        canvas.drawLine(panelRect.left, scanY, panelRect.right, scanY, linePaint);
        drawCornerMarkers(canvas, hasPhoto);
        canvas.restoreToCount(saveCount);
    }

    private void drawCornerMarkers(Canvas canvas, boolean hasPhoto) {
        // The labels start farther inside the panel; keep both strokes close to its edges.
        float inset = dp(10);
        float arm = Math.min(dp(17), Math.min(panelRect.width(), panelRect.height()) * 0.12f);
        float left = panelRect.left + inset;
        float right = panelRect.right - inset;
        float top = panelRect.top + inset;
        float bottom = panelRect.bottom - inset;
        if (right <= left || bottom <= top) return;
        cornerGlowPaint.setColor(hasPhoto ? Color.argb(65, 106, 255, 195)
                : Color.argb(48, 82, 194, 152));
        cornerPaint.setColor(hasPhoto ? Color.argb(245, 237, 255, 248)
                : Color.argb(205, 77, 185, 146));
        drawCornerLines(canvas, left, top, right, bottom, arm, cornerGlowPaint);
        drawCornerLines(canvas, left, top, right, bottom, arm, cornerPaint);
    }

    private void drawCornerLines(Canvas canvas, float left, float top, float right, float bottom,
                                 float arm, Paint paint) {
        canvas.drawLine(left, top, left + arm, top, paint);
        canvas.drawLine(left, top, left, top + arm, paint);
        canvas.drawLine(right, top, right - arm, top, paint);
        canvas.drawLine(right, top, right, top + arm, paint);
        canvas.drawLine(left, bottom, left + arm, bottom, paint);
        canvas.drawLine(left, bottom, left, bottom - arm, paint);
        canvas.drawLine(right, bottom, right - arm, bottom, paint);
        canvas.drawLine(right, bottom, right, bottom - arm, paint);
    }

    private void drawAbstractPanel(Canvas canvas) {
        for (int i = 1; i < 5; i++) {
            float x = panelRect.left + panelRect.width() * i / 5f;
            float y = panelRect.top + panelRect.height() * i / 5f;
            canvas.drawLine(x, panelRect.top, x, panelRect.bottom, gridPaint);
            canvas.drawLine(panelRect.left, y, panelRect.right, y, gridPaint);
        }

        float halfWidth = panelRect.width() * 0.23f;
        float halfHeight = panelRect.height() * 0.22f;
        float left = panelRect.centerX() - halfWidth;
        float right = panelRect.centerX() + halfWidth;
        float top = panelRect.centerY() - halfHeight;
        float bottom = panelRect.centerY() + halfHeight;
        float arm = Math.min(dp(22), Math.min(halfWidth, halfHeight) * 0.42f);
        canvas.drawLine(left, top, left + arm, top, bracketPaint);
        canvas.drawLine(left, top, left, top + arm, bracketPaint);
        canvas.drawLine(right, top, right - arm, top, bracketPaint);
        canvas.drawLine(right, top, right, top + arm, bracketPaint);
        canvas.drawLine(left, bottom, left + arm, bottom, bracketPaint);
        canvas.drawLine(left, bottom, left, bottom - arm, bracketPaint);
        canvas.drawLine(right, bottom, right - arm, bottom, bracketPaint);
        canvas.drawLine(right, bottom, right, bottom - arm, bracketPaint);
    }

    private void drawParticles(Canvas canvas) {
        float scanY = panelRect.top + panelRect.height() * scanFraction;
        for (int i = 0; i < particleCount; i++) {
            float x = photoRect.left + particleX[i] * photoRect.width();
            float y = photoRect.top + particleY[i] * photoRect.height();
            if (x < panelRect.left || x > panelRect.right
                    || y < panelRect.top || y > panelRect.bottom) continue;
            float proximity = Math.max(0f, 1f - Math.abs(y - scanY) / (beamHalfHeight * 1.8f));
            float flicker = 0.5f + 0.5f * (float) Math.sin(
                    TWO_PI * (scanFraction * 2f + particlePhase[i]));
            float intensity = (0.42f + 0.58f * proximity) * (0.35f + 0.65f * flicker)
                    * particleStrength[i];
            int color = (i % 3 == 0) ? Color.rgb(127, 238, 223) : Color.rgb(141, 249, 185);
            particlePaint.setColor(color);
            particlePaint.setAlpha(Math.round(40 * intensity));
            canvas.drawCircle(x, y, dp(4), particlePaint);
            particlePaint.setAlpha(Math.round(85 * intensity));
            canvas.drawCircle(x, y, dp(2), particlePaint);
            particlePaint.setColor(Color.rgb(226, 255, 238));
            particlePaint.setAlpha(Math.round(245 * intensity));
            canvas.drawCircle(x, y, dp(1.1f), particlePaint);
        }
    }

    /** Samples contrast only; these points are not object boundaries or segmentation results. */
    private void sampleEdges(Bitmap bitmap) {
        particleCount = 0;
        int longestSide = Math.max(bitmap.getWidth(), bitmap.getHeight());
        float scale = (float) SAMPLE_SIDE / longestSide;
        int width = Math.max(3, Math.round(bitmap.getWidth() * scale));
        int height = Math.max(3, Math.round(bitmap.getHeight() * scale));
        Bitmap sample = null;
        Bitmap readable = null;
        try {
            sample = Bitmap.createScaledBitmap(bitmap, width, height, true);
            readable = sample;
            if (sample.getConfig() == Bitmap.Config.HARDWARE) {
                readable = sample.copy(Bitmap.Config.ARGB_8888, false);
            }
            if (readable == null) return;

            int[] pixels = new int[width * height];
            int[] luminance = new int[pixels.length];
            readable.getPixels(pixels, 0, width, 0, 0, width, height);
            for (int i = 0; i < pixels.length; i++) {
                int color = pixels[i];
                luminance[i] = (77 * Color.red(color) + 150 * Color.green(color)
                        + 29 * Color.blue(color)) >> 8;
            }

            int cells = GRID_SIDE * GRID_SIDE;
            int[] bestGradient = new int[cells];
            int[] bestX = new int[cells];
            int[] bestY = new int[cells];
            for (int y = 1; y < height - 1; y++) {
                for (int x = 1; x < width - 1; x++) {
                    int index = y * width + x;
                    if (Color.alpha(pixels[index]) < 200 || Color.alpha(pixels[index - 1]) < 200
                            || Color.alpha(pixels[index + 1]) < 200
                            || Color.alpha(pixels[index - width]) < 200
                            || Color.alpha(pixels[index + width]) < 200) continue;
                    int dx = luminance[index + 1] - luminance[index - 1];
                    int dy = luminance[index + width] - luminance[index - width];
                    int gradient = dx * dx + dy * dy;
                    int cell = (y * GRID_SIDE / height) * GRID_SIDE + x * GRID_SIDE / width;
                    if (gradient >= MIN_GRADIENT_SQUARED && gradient > bestGradient[cell]) {
                        bestGradient[cell] = gradient;
                        bestX[cell] = x;
                        bestY[cell] = y;
                    }
                }
            }

            // One strongest point per cell keeps the effect sparse and anchored to real contrast.
            for (int i = 0; i < MAX_PARTICLES; i++) {
                int bestCell = -1;
                for (int cell = 0; cell < cells; cell++) {
                    if (bestGradient[cell] > 0
                            && (bestCell < 0 || bestGradient[cell] > bestGradient[bestCell])) {
                        bestCell = cell;
                    }
                }
                if (bestCell < 0) break;
                particleX[i] = (bestX[bestCell] + 0.5f) / width;
                particleY[i] = (bestY[bestCell] + 0.5f) / height;
                particlePhase[i] = ((bestCell * 37 + 17) % 101) / 101f;
                particleStrength[i] = Math.min(1f, 0.55f + bestGradient[bestCell] / 65025f);
                particleCount++;
                bestGradient[bestCell] = 0;
            }
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // A preview that cannot be read still displays, without invented edge particles.
            particleCount = 0;
        } finally {
            if (readable != null && readable != sample && readable != bitmap) readable.recycle();
            if (sample != null && sample != bitmap) sample.recycle();
        }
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
        boolean shouldAnimate = scanningRequested && isAttachedToWindow() && aggregatedVisible
                && getWindowVisibility() == VISIBLE && isShown()
                && ValueAnimator.areAnimatorsEnabled();
        if (!shouldAnimate) {
            stopAnimator();
            return;
        }
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(SCAN_DURATION_MS);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.RESTART);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(valueAnimator -> {
                if (!ValueAnimator.areAnimatorsEnabled()) {
                    stopAnimator();
                    return;
                }
                scanFraction = (Float) valueAnimator.getAnimatedValue();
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
