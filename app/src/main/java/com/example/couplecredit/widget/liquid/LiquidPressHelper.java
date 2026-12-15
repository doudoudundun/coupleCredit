package com.example.couplecredit.widget.liquid;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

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
    private final RadialGradient unitSheenShader;
    private final Matrix sheenMatrix = new Matrix();
    private final Path sheenClipPath = new Path();

    private float pressedScale = LiquidMotion.PRESS_SCALE;
    private float restingElevationPx;
    private float pressedElevationPx;
    private boolean driveElevation = true;
    private boolean wobbleEnabled = true;

    private boolean pressed;
    private float touchX;
    private float touchY;
    private OnVisualStateChangedListener visualListener;

    public LiquidPressHelper(@NonNull View target) {
        this.target = target;
        this.restingElevationPx = target.getResources().getDimension(R.dimen.lg_elevation_rest);
        this.pressedElevationPx = target.getResources().getDimension(R.dimen.lg_elevation_pressed);
        this.elevationSpring = new SpringValue(restingElevationPx);

        this.unitSheenShader = new RadialGradient(0f, 0f, 1f,
                new int[]{Color.argb(72, 255, 255, 255),
                        Color.argb(24, 255, 255, 255),
                        Color.TRANSPARENT},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        this.sheenPaint.setStyle(Paint.Style.FILL);
        this.sheenPaint.setShader(unitSheenShader);

        scaleXSpring.setListener(value -> {
            target.setScaleX(value);
            notifyVisualChanged();
        });
        scaleYSpring.setListener(value -> {
            target.setScaleY(value);
            notifyVisualChanged();
        });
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

    /** 绘制触点辐射高光，裁剪到控件圆角轮廓内。 */
    public void drawTouchSheen(@NonNull Canvas canvas, @NonNull RectF bounds, float cornerRadius) {
        float alpha = sheenAlphaSpring.get();
        if (alpha <= 0.01f || bounds.width() <= 0f || bounds.height() <= 0f) {
            return;
        }
        float radius = Math.max(bounds.width(), bounds.height()) * 0.65f;
        if (radius <= 1f) {
            return;
        }
        float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
        sheenClipPath.reset();
        sheenClipPath.addRoundRect(bounds, r, r, Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(sheenClipPath);
        sheenMatrix.reset();
        sheenMatrix.setScale(radius, radius);
        sheenMatrix.postTranslate(touchX, touchY);
        unitSheenShader.setLocalMatrix(sheenMatrix);
        sheenPaint.setAlpha(Math.round(LiquidMotion.clamp(alpha, 0f, 1f) * 255f));
        canvas.drawCircle(touchX, touchY, radius, sheenPaint);
        canvas.restoreToCount(save);
    }

    /** 视图脱离窗口时停止全部弹簧，防止 Choreographer 回调泄漏。 */
    public void cancel() {
        pressed = false;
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
