package com.example.couplecredit.widget.liquid;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

/**
 * 轻量级双环液态水波纹覆层（零 {@code draw} 内存分配，挂载于 {@link View#getOverlay()}）。
 *
 * <p>适用于弹窗入场涟漪、弹窗内触点水波纹、日历单元格、筛选胶囊与交互卡片，
 * 不改变宿主布局层级、不拦截触摸或滚动事件，静止时自动停帧（零后台开销）。
 */
public final class LiquidWaterRippleDrawable extends Drawable {

    private static final int MAX_WAVES = 3;
    private static final long TAP_DURATION_MS = 460L;
    private static final long ENTRANCE_DURATION_MS = 540L;

    private static final class Wave {
        boolean active;
        float originX;
        float originY;
        float maxRadius;
        long startUptimeMs;
        long durationMs;
        float intensity;
        @ColorInt
        int tintColor;
    }

    private final WeakReference<View> hostRef;
    private final float density;
    private float cornerRadiusPx;
    @ColorInt
    private int defaultTintColor;

    private final Wave[] waves = new Wave[MAX_WAVES];
    private int nextWaveSlot = 0;

    private final RectF boundsF = new RectF();
    private final Path clipPath = new Path();
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specularPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint washPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix washMatrix = new Matrix();
    @Nullable
    private RadialGradient washShader;
    @ColorInt
    private int washShaderTint = 0;

    private boolean tickScheduled = false;
    private final Runnable tickRunnable;

    public LiquidWaterRippleDrawable(@NonNull View host, float cornerRadiusDp, @ColorInt int tintColor) {
        this.hostRef = new WeakReference<>(host);
        this.density = host.getResources().getDisplayMetrics().density;
        this.cornerRadiusPx = Math.max(0f, cornerRadiusDp * density);
        this.defaultTintColor = tintColor;
        this.tickRunnable = () -> {
            tickScheduled = false;
            invalidateSelf();
            View h = hostRef.get();
            if (h != null) {
                h.invalidate();
            }
        };

        for (int i = 0; i < MAX_WAVES; i++) {
            waves[i] = new Wave();
        }

        ringPaint.setStyle(Paint.Style.STROKE);
        specularPaint.setStyle(Paint.Style.STROKE);
        washPaint.setStyle(Paint.Style.FILL);
    }

    /** 将水波纹覆层挂载到任意 View 的 ViewOverlay 上，并自动同步尺寸。 */
    @NonNull
    public static LiquidWaterRippleDrawable attachToView(@NonNull View host,
                                                         float cornerRadiusDp,
                                                         @ColorInt int tintColor) {
        LiquidWaterRippleDrawable drawable = new LiquidWaterRippleDrawable(host, cornerRadiusDp, tintColor);
        drawable.syncBoundsWithHost(host);
        host.getOverlay().add(drawable);
        host.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> drawable.syncBoundsWithHost(v));
        host.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View v) {
                drawable.syncBoundsWithHost(v);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View v) {
                drawable.stopAll();
            }
        });
        return drawable;
    }

    /** 为普通 View 挂接不拦截事件的轻触水波纹（仅在短按松手时漾开，绝不干扰滚动或点击）。 */
    @NonNull
    public static LiquidWaterRippleDrawable attachTapRipple(@NonNull View host,
                                                            float cornerRadiusDp,
                                                            @ColorInt int tintColor) {
        LiquidWaterRippleDrawable drawable = attachToView(host, cornerRadiusDp, tintColor);
        final float slop = ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
        final float[] down = new float[2];
        host.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = ev.getX();
                    down[1] = ev.getY();
                    drawable.triggerAt(down[0], down[1], 0.85f);
                    break;
                case MotionEvent.ACTION_UP: {
                    float dx = ev.getX() - down[0];
                    float dy = ev.getY() - down[1];
                    if (dx * dx + dy * dy <= slop * slop * 2.25f) {
                        drawable.triggerAt(ev.getX(), ev.getY(), 1.0f);
                    }
                    break;
                }
                default:
                    break;
            }
            return false;
        });
        return drawable;
    }

    public void setCornerRadiusDp(float cornerRadiusDp) {
        this.cornerRadiusPx = Math.max(0f, cornerRadiusDp * density);
        updateClipPath();
    }

    public void setTintColor(@ColorInt int tintColor) {
        this.defaultTintColor = tintColor;
    }

    public void syncBoundsWithHost(@NonNull View host) {
        int w = host.getWidth();
        int h = host.getHeight();
        if (w > 0 && h > 0) {
            setBounds(0, 0, w, h);
        }
    }

    /** 在局部坐标 {@code (x, y)} 处触发一次双环液态水波纹。 */
    public void triggerAt(float x, float y) {
        triggerAt(x, y, 1.0f, defaultTintColor, TAP_DURATION_MS);
    }

    public void triggerAt(float x, float y, float intensity) {
        triggerAt(x, y, intensity, defaultTintColor, TAP_DURATION_MS);
    }

    public void triggerAt(float x, float y, float intensity, @ColorInt int tintColor, long durationMs) {
        View host = hostRef.get();
        if (host != null) {
            syncBoundsWithHost(host);
        }
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) {
            return;
        }
        float dx = Math.max(x, b.width() - x);
        float dy = Math.max(y, b.height() - y);
        float farCorner = (float) Math.hypot(dx, dy);
        float maxR = Math.min(farCorner * 0.92f, Math.max(88f * density, Math.min(b.width(), b.height()) * 1.15f));

        Wave w = waves[nextWaveSlot];
        nextWaveSlot = (nextWaveSlot + 1) % MAX_WAVES;
        w.active = true;
        w.originX = x;
        w.originY = y;
        w.maxRadius = Math.max(24f * density, maxR);
        w.startUptimeMs = SystemClock.uptimeMillis();
        w.durationMs = durationMs;
        w.intensity = LiquidMotion.clamp(intensity, 0.25f, 1.25f);
        w.tintColor = tintColor;
        scheduleNextFrame();
    }

    /** 弹窗或浮层打开时的入场轻柔水波光环（从上方中心扩散）。 */
    public void triggerEntrance() {
        View host = hostRef.get();
        if (host == null) return;
        syncBoundsWithHost(host);
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) {
            host.post(this::triggerEntrance);
            return;
        }
        float cx = b.width() * 0.5f;
        float cy = Math.min(b.height() * 0.26f, 96f * density);
        float maxR = Math.max(b.width(), b.height()) * 0.85f;
        Wave w = waves[nextWaveSlot];
        nextWaveSlot = (nextWaveSlot + 1) % MAX_WAVES;
        w.active = true;
        w.originX = cx;
        w.originY = cy;
        w.maxRadius = maxR;
        w.startUptimeMs = SystemClock.uptimeMillis();
        w.durationMs = ENTRANCE_DURATION_MS;
        w.intensity = 0.88f;
        w.tintColor = defaultTintColor;
        scheduleNextFrame();
    }

    public void stopAll() {
        for (Wave w : waves) {
            w.active = false;
        }
        View host = hostRef.get();
        if (host != null && tickScheduled) {
            host.removeCallbacks(tickRunnable);
        }
        tickScheduled = false;
    }

    private void scheduleNextFrame() {
        View host = hostRef.get();
        if (host != null && !tickScheduled) {
            tickScheduled = true;
            host.postOnAnimation(tickRunnable);
        }
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        boundsF.set(bounds);
        updateClipPath();
    }

    private void updateClipPath() {
        clipPath.reset();
        if (boundsF.width() > 0f && boundsF.height() > 0f) {
            float r = Math.min(cornerRadiusPx, Math.min(boundsF.width(), boundsF.height()) * 0.5f);
            clipPath.addRoundRect(boundsF, r, r, Path.Direction.CW);
        }
    }

    private void ensureWashShader(@ColorInt int tint) {
        if (washShader != null && washShaderTint == tint) {
            return;
        }
        washShaderTint = tint;
        int r = Color.red(tint);
        int g = Color.green(tint);
        int b = Color.blue(tint);
        washShader = new RadialGradient(
                0f, 0f, 1f,
                new int[]{
                        Color.argb(46, r, g, b),
                        Color.argb(18, r, g, b),
                        Color.TRANSPARENT
                },
                new float[]{0f, 0.58f, 1f},
                Shader.TileMode.CLAMP);
        washPaint.setShader(washShader);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (boundsF.width() <= 0f || boundsF.height() <= 0f) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        boolean anyActive = false;
        int save = -1;

        for (Wave w : waves) {
            if (!w.active) continue;
            float t = (now - w.startUptimeMs) / (float) w.durationMs;
            if (t >= 1f) {
                w.active = false;
                continue;
            }
            if (t < 0f) {
                anyActive = true;
                continue;
            }
            anyActive = true;
            if (save < 0) {
                save = canvas.save();
                canvas.clipPath(clipPath);
            }

            float inv = 1f - t;
            float eased = 1f - inv * inv * inv; // easeOutCubic
            float fade = inv * inv * w.intensity;
            float r1 = Math.max(4f * density, w.maxRadius * (0.10f + 0.90f * eased));

            int tr = Color.red(w.tintColor);
            int tg = Color.green(w.tintColor);
            int tb = Color.blue(w.tintColor);

            // 1. 柔和水膜漫反射光晕
            float washAlpha = (float) Math.sin(Math.min(1f, t) * Math.PI) * 0.55f * w.intensity;
            if (washAlpha > 0.01f) {
                ensureWashShader(w.tintColor);
                washMatrix.reset();
                float wr = r1 * 0.92f;
                washMatrix.setScale(wr, wr);
                washMatrix.postTranslate(w.originX, w.originY);
                if (washShader != null) {
                    washShader.setLocalMatrix(washMatrix);
                }
                washPaint.setAlpha(Math.round(LiquidMotion.clamp(washAlpha, 0f, 1f) * 255f));
                canvas.drawCircle(w.originX, w.originY, wr, washPaint);
            }

            // 2. 主波峰折射环（彩色柔光外圈 + 晶白内高光细边）
            float strokeW1 = Math.max(0.8f * density, (2.4f - 1.5f * eased) * density);
            int ringAlpha1 = Math.round(LiquidMotion.clamp(fade * 125f, 0f, 140f));
            if (ringAlpha1 > 2) {
                ringPaint.setStrokeWidth(strokeW1 * 1.45f);
                ringPaint.setColor(Color.argb(ringAlpha1, tr, tg, tb));
                canvas.drawCircle(w.originX, w.originY, r1, ringPaint);

                int specAlpha1 = Math.round(LiquidMotion.clamp(fade * 165f, 0f, 185f));
                specularPaint.setStrokeWidth(Math.max(0.7f * density, strokeW1 * 0.58f));
                specularPaint.setColor(Color.argb(specAlpha1, 255, 255, 255));
                canvas.drawCircle(w.originX, w.originY, Math.max(1f, r1 - strokeW1 * 0.35f), specularPaint);
            }

            // 3. 尾随二次余波环（滞后 0.16 相位，强化水滴入水扩散感）
            if (t > 0.16f) {
                float t2 = (t - 0.16f) / 0.84f;
                float inv2 = 1f - t2;
                float eased2 = 1f - inv2 * inv2 * inv2;
                float r2 = Math.max(3f * density, w.maxRadius * (0.06f + 0.78f * eased2));
                int ringAlpha2 = Math.round(LiquidMotion.clamp(inv2 * inv2 * w.intensity * 78f, 0f, 90f));
                if (ringAlpha2 > 2) {
                    ringPaint.setStrokeWidth(Math.max(0.75f * density, (1.6f - 0.85f * eased2) * density));
                    ringPaint.setColor(Color.argb(ringAlpha2, tr, tg, tb));
                    canvas.drawCircle(w.originX, w.originY, r2, ringPaint);
                }
            }
        }

        if (save >= 0) {
            canvas.restoreToCount(save);
        }
        if (anyActive) {
            scheduleNextFrame();
        }
    }

    @Override
    public void setAlpha(int alpha) {
        // Controlled per wave
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        ringPaint.setColorFilter(colorFilter);
        specularPaint.setColorFilter(colorFilter);
        washPaint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
