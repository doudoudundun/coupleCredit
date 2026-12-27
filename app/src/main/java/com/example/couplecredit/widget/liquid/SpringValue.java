package com.example.couplecredit.widget.liquid;

import android.view.Choreographer;

/**
 * 极简弹簧求解器（对标 androidx.dynamicanimation 的 SpringAnimation）。
 *
 * <p>用固定步长积分 {@code a = -k(x - target) - c·v}，阻尼比 zeta 由调用方给出：
 * zeta ≈ 1 为临界阻尼（不超调），zeta &lt; 1 为欠阻尼（会回弹）。
 * 液态底部栏的所有"晃一下"都来自这里。
 *
 * <p><b>为什么不用 {@code ValueAnimator} 驱动</b>：系统动画时长缩放被关成 0
 * （开发者选项、无障碍、部分省电模式）时，{@code ValueAnimator} 会立即结束、只回调一次，
 * 弹簧只会推进一两毫秒就停住，界面上就会卡在某个中间态。这里直接挂
 * {@link Choreographer} 的帧回调逐帧积分，不受该开关影响。
 */
public final class SpringValue implements Choreographer.FrameCallback {

    public interface Listener {
        void onUpdate(float value);
    }

    /** 单帧最大步长，防止卡顿后一次跳过头。 */
    private static final float MAX_FRAME = 0.032f;
    /** 固定积分步长，保证不同帧率下手感一致。 */
    private static final float FIXED_STEP = 0.004f;

    private float value;
    private float velocity;
    private float target;

    private float stiffness = 250f;
    private float damping = 0.5f;

    private boolean running;
    private long lastFrameNanos = -1;

    private Listener listener;

    public SpringValue(float initial) {
        this.value = initial;
        this.target = initial;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public float get() {
        return value;
    }

    public float getVelocity() {
        return velocity;
    }

    public boolean isIdle() {
        return !running;
    }

    /** 立即落到某值，不产生动画。 */
    public void snapTo(float newValue) {
        stop();
        value = newValue;
        target = newValue;
        velocity = 0f;
        notifyUpdate();
    }

    public void stop() {
        boolean wasRunning = running;
        running = false;
        if (wasRunning || lastFrameNanos >= 0) {
            Choreographer.getInstance().removeFrameCallback(this);
            lastFrameNanos = -1;
        }
    }

    /**
     * 弹到新目标。若弹簧已在运行中，则原位平滑改标而不重置帧时间戳，
     * 避免高频触摸事件（ACTION_MOVE）反复取消 Choreographer 回调导致滑块冻住。
     *
     * @param stiffness 刚度，越大越快，原厂用 250
     * @param damping   阻尼比，1 = 临界阻尼，原厂按下 0.99 / 松开 0.4
     */
    public void animateTo(float newTarget, float stiffness, float damping) {
        this.target = newTarget;
        this.stiffness = Math.max(1f, stiffness);
        this.damping = Math.max(0.02f, damping);
        if (!running) {
            running = true;
            lastFrameNanos = System.nanoTime();
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    /** 把当前速度带入下一段动画（用于拖拽甩出后的落位）。 */
    public void setVelocity(float v) {
        velocity = v;
    }

    /** 以固定子步长推进指定秒数（供 doFrame 与离线单元测试共用）。 */
    void stepSeconds(float dtSeconds) {
        if (dtSeconds <= 0f) return;
        float dt = Math.min(dtSeconds, MAX_FRAME);
        final float k = stiffness;
        final float c = (float) (2 * damping * Math.sqrt(k));
        int steps = Math.max(1, (int) (dt / FIXED_STEP));
        float h = dt / steps;

        float x = value;
        float v = velocity;
        for (int i = 0; i < steps; i++) {
            float accel = -k * (x - target) - c * v;
            v += accel * h;
            x += v * h;
        }

        value = x;
        velocity = v;
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        if (lastFrameNanos < 0) lastFrameNanos = frameTimeNanos;

        float dt = Math.min((frameTimeNanos - lastFrameNanos) / 1_000_000_000f, MAX_FRAME);
        lastFrameNanos = frameTimeNanos;

        if (dt <= 0f) {
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }

        stepSeconds(dt);
        notifyUpdate();

        boolean settled = Math.abs(value - target) < 0.0005f && Math.abs(velocity) < 0.005f;
        if (settled) {
            value = target;
            velocity = 0f;
            running = false;
            lastFrameNanos = -1;
            notifyUpdate();
        } else {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    private void notifyUpdate() {
        if (listener != null) listener.onUpdate(value);
    }
}
