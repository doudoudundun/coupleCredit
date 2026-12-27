package com.example.couplecredit.widget.liquid;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;

import com.example.couplecredit.R;

/**
 * 液态玻璃通用物理按压与非对称双轴液体晃动控制器。
 *
 * <p>严格遵循 Apple Liquid Glass 动效规范：
 * <ul>
 *   <li>按下：{@code ω=16, ζ=0.60} 快速下沉至 {@code scale(0.95)}，投影由悬浮态贴近地面；</li>
 *   <li>触点高光：以触点为中心渲染极柔和的径向高光（零 {@code onDraw} 对象分配）；</li>
 *   <li>松手：以非对称双轴弹簧（X: {@code ω=17, ζ=0.42}；Y: {@code ω=12, ζ=0.34}）回弹并产生错拍液体微晃。</li>
 * </ul>
 */
public final class LiquidPressHelper {

    public interface OnVisualStateChangedListener {
        void onVisualStateChanged();
    }

    private final View target;
    private final SpringValue scaleXSpring = new SpringValue(1f);
    private final SpringValue scaleYSpring = new SpringValue(1f);
    private final SpringValue elevationSpring;
    private final SpringValue sheenAlphaSpring = new SpringValue(0f);

    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rippleRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rippleSpecPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RadialGradient unitSheenShader;
    private Matrix sheenMatrix;
    private Path sheenClipPath;

    private final float density;
    private float pressedScale = LiquidMotion.PRESS_SCALE;
    private float restingElevationPx;
    private float pressedElevationPx;
    private boolean driveElevation = true;
    private boolean wobbleEnabled = true;
    private boolean waterRippleEnabled = true;
    @ColorInt
    private int rippleTintColor = 0xFF07C160;

    private boolean pressed;
    private float touchX;
    private float touchY;
    private float rippleOriginX;
    private float rippleOriginY;
    private long rippleStartMs = -1L;
    private boolean rippleActive = false;
    private boolean rippleTickPending = false;
    private final Runnable rippleTickRunnable = () -> {
        rippleTickPending = false;
        notifyVisualChanged();
    };
    private OnVisualStateChangedListener visualListener;

    public LiquidPressHelper(@NonNull View target) {
        this.target = target;
        this.density = target.getResources().getDisplayMetrics().density;
        this.restingElevationPx = target.getResources().getDimension(R.dimen.lg_elevation_rest);
        this.pressedElevationPx = target.getResources().getDimension(R.dimen.lg_elevation_pressed);
        this.elevationSpring = new SpringValue(restingElevationPx);
        this.sheenPaint.setStyle(Paint.Style.FILL);
        this.rippleRingPaint.setStyle(Paint.Style.STROKE);
        this.rippleSpecPaint.setStyle(Paint.Style.STROKE);

        scaleXSpring.setListener(target::setScaleX);
        scaleYSpring.setListener(target::setScaleY);
        elevationSpring.setListener(value -> {
            if (driveElevation) {
                target.setElevation(Math.max(0f, value));
            }
        });
        sheenAlphaSpring.setListener(value -> notifyVisualChanged());
    }

    /**
     * 为任意现有悬浮控件快速挂接液态弹簧按压与非对称微晃动效（不拦截点击事件）。
     */
    @NonNull
    public static LiquidPressHelper attach(@NonNull View view) {
        return attach(view, false);
    }

    /**
     * 为任意现有控件挂接液态弹簧按压；可选择是否同时驱动悬浮投影高度。
     */
    @NonNull
    public static LiquidPressHelper attach(@NonNull View view, boolean driveElevation) {
        LiquidPressHelper helper = new LiquidPressHelper(view);
        helper.setDriveElevation(driveElevation);
        if (driveElevation) {
            LiquidGlassSurface.applySoftShadowColors(view);
        }
        view.setOnTouchListener((v, event) -> {
            helper.onTouchEvent(event);
            return false;
        });
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                helper.cancel();
            }
        });
        return helper;
    }

    public void setPressedScale(float scale) {
        this.pressedScale = scale;
    }

    public void setDriveElevation(boolean driveElevation) {
        this.driveElevation = driveElevation;
    }

    public void setElevationRange(float restingPx, float pressedPx) {
        this.restingElevationPx = Math.max(0f, restingPx);
        this.pressedElevationPx = Math.max(0f, pressedPx);
        if (!pressed && elevationSpring.isIdle()) {
            elevationSpring.snapTo(this.restingElevationPx);
        }
    }

    public void setWobbleEnabled(boolean enabled) {
        this.wobbleEnabled = enabled;
    }

    public void setWaterRippleEnabled(boolean enabled) {
        this.waterRippleEnabled = enabled;
        if (!enabled) {
            rippleActive = false;
        }
    }

    public void setRippleTintColor(@ColorInt int tintColor) {
        this.rippleTintColor = tintColor;
    }

    /** 在指定坐标处触发一圈双环液态水波纹。 */
    public void triggerWaterRipple(float x, float y) {
        if (!waterRippleEnabled) {
            return;
        }
        rippleOriginX = x;
        rippleOriginY = y;
        rippleStartMs = SystemClock.uptimeMillis();
        rippleActive = true;
        scheduleRippleFrame();
    }

    private void scheduleRippleFrame() {
        if (!rippleTickPending) {
            rippleTickPending = true;
            target.postOnAnimation(rippleTickRunnable);
        }
    }

    public void setOnVisualStateChangedListener(OnVisualStateChangedListener listener) {
        this.visualListener = listener;
    }

    public float getPressProgress() {
        float denom = 1f - pressedScale;
        if (denom <= 0.001f) {
            return 0f;
        }
        float avgScale = (scaleXSpring.get() + scaleYSpring.get()) * 0.5f;
        return LiquidMotion.clamp((1f - avgScale) / denom, 0f, 1f);
    }

    public boolean isPressed() {
        return pressed;
    }

    /** 在宿主 {@link View#onTouchEvent(MotionEvent)} 中调用（不吞掉事件）。 */
    public void onTouchEvent(@NonNull MotionEvent event) {
        if (!target.isEnabled()) {
            if (pressed) {
                release(false);
            }
            return;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchX = event.getX();
                touchY = event.getY();
                pressDown();
                triggerWaterRipple(touchX, touchY);
                break;
            case MotionEvent.ACTION_MOVE:
                if (pressed) {
                    touchX = event.getX();
                    touchY = event.getY();
                    float slop = Math.max(24f, Math.min(target.getWidth(), target.getHeight()) * 0.35f);
                    boolean inside = touchX >= -slop && touchX <= target.getWidth() + slop
                            && touchY >= -slop && touchY <= target.getHeight() + slop;
                    if (!inside) {
                        release(false);
                    } else {
                        notifyVisualChanged();
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                if (pressed) {
                    touchX = event.getX();
                    touchY = event.getY();
                    release(true);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (pressed) {
                    release(false);
                }
                break;
            default:
                break;
        }
    }

    public void pressDown() {
        pressed = true;
        scaleXSpring.animateTo(pressedScale, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
        scaleYSpring.animateTo(pressedScale, LiquidMotion.PRESS_STIFFNESS, LiquidMotion.PRESS_DAMPING);
        if (driveElevation) {
            elevationSpring.animateTo(pressedElevationPx, LiquidMotion.PRESS_STIFFNESS, 0.85f);
        }
        sheenAlphaSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, 0.85f);
    }

    public void release(boolean withWobble) {
        pressed = false;
        if (withWobble && wobbleEnabled) {
            // 非对称双轴液体晃动：X 轴 (ω=17, ζ=0.42) 与 Y 轴 (ω=12, ζ=0.34) 产生错拍水滴张力回弹
            scaleXSpring.setVelocity(scaleXSpring.getVelocity() + LiquidMotion.RELEASE_IMPULSE_X);
            scaleYSpring.setVelocity(scaleYSpring.getVelocity() + LiquidMotion.RELEASE_IMPULSE_Y);
            scaleXSpring.animateTo(1f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
            scaleYSpring.animateTo(1f, LiquidMotion.WOBBLE_Y_STIFFNESS, LiquidMotion.WOBBLE_Y_DAMPING);
        } else {
            scaleXSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, 0.78f);
            scaleYSpring.animateTo(1f, LiquidMotion.PRESS_STIFFNESS, 0.78f);
        }
        if (driveElevation) {
            elevationSpring.animateTo(restingElevationPx, LiquidMotion.PRESS_STIFFNESS, 0.72f);
        }
        sheenAlphaSpring.animateTo(0f, LiquidMotion.PRESS_STIFFNESS, 0.85f);
    }

    /** 触发一次独立的非对称液体微晃（如开关落位或选项卡到位）。 */
    public void triggerWobble(float vx, float vy) {
        if (!wobbleEnabled) {
            return;
        }
        scaleXSpring.setVelocity(scaleXSpring.getVelocity() + vx);
        scaleYSpring.setVelocity(scaleYSpring.getVelocity() + vy);
        scaleXSpring.animateTo(1f, LiquidMotion.WOBBLE_X_STIFFNESS, LiquidMotion.WOBBLE_X_DAMPING);
        scaleYSpring.animateTo(1f, LiquidMotion.WOBBLE_Y_STIFFNESS, LiquidMotion.WOBBLE_Y_DAMPING);
    }

    /** 绘制触点辐射高光与双环液态水波纹，裁剪到控件圆角轮廓内（零每帧分配）。 */
    public void drawTouchSheen(@NonNull Canvas canvas, @NonNull RectF bounds, float cornerRadius) {
        float alpha = sheenAlphaSpring.get();
        boolean drawSheen = alpha > 0.01f;
        boolean drawRipple = waterRippleEnabled && rippleActive && rippleStartMs >= 0L;
        if ((!drawSheen && !drawRipple) || bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        float radius = Math.max(bounds.width(), bounds.height()) * 0.65f;
        if (radius <= 1f) {
            return;
        }
        if (unitSheenShader == null) {
            unitSheenShader = new RadialGradient(0f, 0f, 1f,
                    new int[]{Color.argb(72, 255, 255, 255),
                            Color.argb(24, 255, 255, 255),
                            Color.TRANSPARENT},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            sheenPaint.setShader(unitSheenShader);
            sheenMatrix = new Matrix();
            sheenClipPath = new Path();
        }
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        sheenClipPath.reset();
        sheenClipPath.addRoundRect(bounds, r, r, Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(sheenClipPath);
        if (drawSheen) {
            sheenMatrix.reset();
            sheenMatrix.setScale(radius, radius);
            sheenMatrix.postTranslate(touchX, touchY);
            unitSheenShader.setLocalMatrix(sheenMatrix);
            sheenPaint.setAlpha(Math.round(LiquidMotion.clamp(alpha, 0f, 1f) * 255f));
            canvas.drawCircle(touchX, touchY, radius, sheenPaint);
        }
        if (drawRipple) {
            float t = (SystemClock.uptimeMillis() - rippleStartMs) / 440f;
            if (t >= 1f) {
                rippleActive = false;
            } else if (t >= 0f) {
                float inv = 1f - t;
                float eased = 1f - inv * inv * inv;
                float fade = inv * inv;
                float maxR = Math.max(32f * density, (float) Math.hypot(bounds.width(), bounds.height()) * 0.72f);
                float r1 = Math.max(4f * density, maxR * (0.10f + 0.90f * eased));

                int tr = Color.red(rippleTintColor);
                int tg = Color.green(rippleTintColor);
                int tb = Color.blue(rippleTintColor);
                float strokeW = Math.max(0.75f * density, (2.0f - 1.2f * eased) * density);

                // 外圈淡彩水波环 + 内圈晶钻高光环，深浅底色均清晰通透
                rippleRingPaint.setStrokeWidth(strokeW * 1.4f);
                rippleRingPaint.setColor(Color.argb(Math.round(fade * 88f), tr, tg, tb));
                canvas.drawCircle(rippleOriginX, rippleOriginY, r1, rippleRingPaint);

                rippleSpecPaint.setStrokeWidth(Math.max(0.65f * density, strokeW * 0.6f));
                rippleSpecPaint.setColor(Color.argb(Math.round(fade * 165f), 255, 255, 255));
                canvas.drawCircle(rippleOriginX, rippleOriginY, Math.max(1f, r1 - strokeW * 0.35f), rippleSpecPaint);

                if (t > 0.16f) {
                    float t2 = (t - 0.16f) / 0.84f;
                    float inv2 = 1f - t2;
                    float eased2 = 1f - inv2 * inv2 * inv2;
                    float r2 = Math.max(3f * density, maxR * (0.06f + 0.78f * eased2));
                    rippleSpecPaint.setStrokeWidth(Math.max(0.6f * density, (1.3f - 0.7f * eased2) * density));
                    rippleSpecPaint.setColor(Color.argb(Math.round(inv2 * inv2 * 105f), 255, 255, 255));
                    canvas.drawCircle(rippleOriginX, rippleOriginY, r2, rippleSpecPaint);
                }
                scheduleRippleFrame();
            }
        }
        canvas.restoreToCount(save);
    }

    /** 视图脱离窗口时停止全部弹簧，防止 Choreographer 回调泄漏。 */
    public void cancel() {
        pressed = false;
        rippleActive = false;
        if (rippleTickPending) {
            target.removeCallbacks(rippleTickRunnable);
            rippleTickPending = false;
        }
        scaleXSpring.stop();
        scaleYSpring.stop();
        elevationSpring.stop();
        sheenAlphaSpring.stop();
        target.setScaleX(1f);
        target.setScaleY(1f);
        if (driveElevation) {
            target.setElevation(restingElevationPx);
        }
    }

    private void notifyVisualChanged() {
        if (visualListener != null) {
            visualListener.onVisualStateChanged();
        } else {
            target.invalidate();
        }
    }
}
