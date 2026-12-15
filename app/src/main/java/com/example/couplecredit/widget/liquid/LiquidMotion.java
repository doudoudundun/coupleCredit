package com.example.couplecredit.widget.liquid;

/**
 * Apple Liquid Glass 物理弹簧与光学运动常量及纯数学求解器。
 *
 * <p>严格遵循二阶阻尼谐振子方程：
 * {@code a = -ω² · (x - target) - 2 · ζ · ω · v}，
 * 对应 {@link SpringValue} 中 {@code stiffness = ω²}、{@code damping = ζ}。
 * 本类不依赖任何 Android API，便于在 JVM 单元测试中直接验证超调、收口、错拍晃动与拉伸上限。
 */
public final class LiquidMotion {

    private LiquidMotion() {
    }

    // ---- 1. 按压反馈弹簧 (Press / Tap Spring): ω = 16, ζ = 0.60 ----
    public static final float PRESS_OMEGA = 16f;
    public static final float PRESS_STIFFNESS = PRESS_OMEGA * PRESS_OMEGA; // 256
    public static final float PRESS_DAMPING = 0.60f;
    public static final float PRESS_SCALE = 0.95f;
    public static final float PRESS_BORDERLESS_SCALE = 0.96f;

    // ---- 2. 非对称双轴液体晃动 (Asymmetric Hover / Touch Wobble) ----
    // X 轴: ωx = 17, ζx = 0.42
    public static final float WOBBLE_X_OMEGA = 17f;
    public static final float WOBBLE_X_STIFFNESS = WOBBLE_X_OMEGA * WOBBLE_X_OMEGA; // 289
    public static final float WOBBLE_X_DAMPING = 0.42f;
    // Y 轴: ωy = 12, ζy = 0.34
    public static final float WOBBLE_Y_OMEGA = 12f;
    public static final float WOBBLE_Y_STIFFNESS = WOBBLE_Y_OMEGA * WOBBLE_Y_OMEGA; // 144
    public static final float WOBBLE_Y_DAMPING = 0.34f;

    /** 松手瞬间施加的轻微分相表面张力初速度（单位：scale/s），使回弹峰值温和落在 ~1.02 附近。 */
    public static final float RELEASE_IMPULSE_X = 0.42f;
    public static final float RELEASE_IMPULSE_Y = 0.22f;

    /** 滑块/开关落位时的微弱表面张力晃动初速度。 */
    public static final float SETTLE_WOBBLE_VX = 0.32f;
    public static final float SETTLE_WOBBLE_VY = -0.24f;

    // ---- 3. 滑块/选项卡位移弹簧 (Slide & Morph Spring): ω = 14, ζ = 0.72 ----
    public static final float SLIDE_OMEGA = 14f;
    public static final float SLIDE_STIFFNESS = SLIDE_OMEGA * SLIDE_OMEGA; // 196
    public static final float SLIDE_DAMPING = 0.72f;
    /** 滑动中最大横向拉伸比例，严格不超过 1.12。 */
    public static final float SLIDE_MAX_STRETCH = 1.12f;

    // ---- 4. 光学常量 ----
    public static final float LIGHT_ANGLE_DEG = 135f;
    public static final float ENV_REFLECTION_STRENGTH = 0.25f;
    public static final float IOR_RED = 1.12f;
    public static final float IOR_GREEN = 1.00f;
    public static final float IOR_BLUE = 0.88f;

    /** 与 {@link SpringValue} 一致的固定子步长（秒）。 */
    public static final float FIXED_STEP = 0.004f;

    /** 将角频率 ω 换算为 {@link SpringValue} 所需的刚度 k = ω²。 */
    public static float stiffnessForOmega(float omega) {
        return omega * omega;
    }

    /** 计算阻尼系数 c = 2 · ζ · ω。 */
    public static float dampingCoefficient(float omega, float zeta) {
        return 2f * zeta * omega;
    }

    /**
     * 按滑动速度计算分段指示胶囊的横向拉伸比例，严格限制在 {@code [1.0, 1.12]}。
     *
     * @param velocityInUnitsPerSec 当前速度（单位：segment/s 或 progress/s）
     * @param sensitivity           速度敏感系数（例如分段选项卡 0.018f，开关 0.024f）
     */
    public static float computeSlideStretch(float velocityInUnitsPerSec, float sensitivity) {
        float speed = Math.abs(velocityInUnitsPerSec);
        if (speed <= 0.01f || sensitivity <= 0f) {
            return 1f;
        }
        float raw = 1f + speed * sensitivity;
        return clamp(raw, 1f, SLIDE_MAX_STRETCH);
    }

    /**
     * 按像素速度与参考跨度计算横向拉伸比例，严格限制在 {@code [1.0, 1.12]}。
     */
    public static float computePixelSlideStretch(float velocityPxPerSec, float referenceSpanPx) {
        if (referenceSpanPx <= 1f) {
            return 1f;
        }
        float normalizedVelocity = Math.abs(velocityPxPerSec) / referenceSpanPx;
        return computeSlideStretch(normalizedVelocity, 0.018f);
    }

    /** 面积近似守恒的纵向压缩比，使液滴拉伸时保持体积感。 */
    public static float computeAreaPreservingScaleY(float stretchX) {
        if (stretchX <= 1f) {
            return 1f;
        }
        return (float) (1.0 / Math.sqrt(stretchX));
    }

    /** 将形变/速度归一化为 {@code [0, 1]} 的光学折射与微色散增强权重。 */
    public static float computeMotionIntensity(float stretchX, float pressProgress) {
        float stretchNorm = (stretchX - 1f) / (SLIDE_MAX_STRETCH - 1f);
        float combined = Math.max(stretchNorm, pressProgress * 0.45f);
        return clamp(combined, 0f, 1f);
    }

    public static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    /** 纯数值弹簧状态，供物理仿真与单元测试使用。 */
    public static final class SpringState {
        public float value;
        public float velocity;

        public SpringState(float initialValue, float initialVelocity) {
            this.value = initialValue;
            this.velocity = initialVelocity;
        }

        public boolean isSettled(float target) {
            return Math.abs(value - target) < 0.0005f && Math.abs(velocity) < 0.005f;
        }
    }

    /** 以固定子步长积分二阶弹簧方程，算法与 {@link SpringValue#doFrame(long)} 完全一致。 */
    public static void step(SpringState state, float target, float omega, float zeta, float dtSeconds) {
        if (dtSeconds <= 0f) {
            return;
        }
        float k = stiffnessForOmega(omega);
        float c = dampingCoefficient(omega, zeta);
        int steps = Math.max(1, (int) Math.ceil(dtSeconds / FIXED_STEP));
        float h = dtSeconds / steps;

        float x = state.value;
        float v = state.velocity;
        for (int i = 0; i < steps; i++) {
            float accel = -k * (x - target) - c * v;
            v += accel * h;
            x += v * h;
        }
        state.value = x;
        state.velocity = v;
    }
}
