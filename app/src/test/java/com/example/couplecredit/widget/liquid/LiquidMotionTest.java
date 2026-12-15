package com.example.couplecredit.widget.liquid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiquidMotionTest {

    @Test
    public void specConstantsMatchAppleLiquidGlassParameters() {
        assertEquals(16f, LiquidMotion.PRESS_OMEGA, 0.0001f);
        assertEquals(256f, LiquidMotion.PRESS_STIFFNESS, 0.0001f);
        assertEquals(0.60f, LiquidMotion.PRESS_DAMPING, 0.0001f);
        assertEquals(0.95f, LiquidMotion.PRESS_SCALE, 0.0001f);

        assertEquals(17f, LiquidMotion.WOBBLE_X_OMEGA, 0.0001f);
        assertEquals(0.42f, LiquidMotion.WOBBLE_X_DAMPING, 0.0001f);
        assertEquals(12f, LiquidMotion.WOBBLE_Y_OMEGA, 0.0001f);
        assertEquals(0.34f, LiquidMotion.WOBBLE_Y_DAMPING, 0.0001f);

        assertEquals(14f, LiquidMotion.SLIDE_OMEGA, 0.0001f);
        assertEquals(0.72f, LiquidMotion.SLIDE_DAMPING, 0.0001f);
        assertEquals(1.12f, LiquidMotion.SLIDE_MAX_STRETCH, 0.0001f);

        assertEquals(1.12f, LiquidMotion.IOR_RED, 0.0001f);
        assertEquals(1.00f, LiquidMotion.IOR_GREEN, 0.0001f);
        assertEquals(0.88f, LiquidMotion.IOR_BLUE, 0.0001f);
        assertEquals(135f, LiquidMotion.LIGHT_ANGLE_DEG, 0.0001f);
        assertEquals(0.25f, LiquidMotion.ENV_REFLECTION_STRENGTH, 0.0001f);
    }

    @Test
    public void pressAndReleaseSpringProducesGentleOvershootAndSettles() {
        LiquidMotion.SpringState state = new LiquidMotion.SpringState(1f, 0f);
        for (int i = 0; i < 60; i++) {
            LiquidMotion.step(state, LiquidMotion.PRESS_SCALE,
                    LiquidMotion.PRESS_OMEGA, LiquidMotion.PRESS_DAMPING, 1f / 60f);
        }
        assertEquals(LiquidMotion.PRESS_SCALE, state.value, 0.002f);

        state.velocity += LiquidMotion.RELEASE_IMPULSE_X;
        float peak = state.value;
        for (int i = 0; i < 120; i++) {
            LiquidMotion.step(state, 1f,
                    LiquidMotion.WOBBLE_X_OMEGA, LiquidMotion.WOBBLE_X_DAMPING, 1f / 60f);
            peak = Math.max(peak, state.value);
        }
        assertTrue("Expected subtle liquid overshoot around 1.02, got " + peak,
                peak > 1.008f && peak < 1.045f);
        assertEquals(1f, state.value, 0.002f);
    }

    @Test
    public void asymmetricDualAxisWobbleCreatesOutOfPhaseMotionThenSettles() {
        LiquidMotion.SpringState x = new LiquidMotion.SpringState(LiquidMotion.PRESS_SCALE,
                LiquidMotion.RELEASE_IMPULSE_X);
        LiquidMotion.SpringState y = new LiquidMotion.SpringState(LiquidMotion.PRESS_SCALE,
                LiquidMotion.RELEASE_IMPULSE_Y);

        float maxPhaseDiff = 0f;
        for (int i = 0; i < 180; i++) {
            LiquidMotion.step(x, 1f, LiquidMotion.WOBBLE_X_OMEGA, LiquidMotion.WOBBLE_X_DAMPING, 1f / 60f);
            LiquidMotion.step(y, 1f, LiquidMotion.WOBBLE_Y_OMEGA, LiquidMotion.WOBBLE_Y_DAMPING, 1f / 60f);
            maxPhaseDiff = Math.max(maxPhaseDiff, Math.abs(x.value - y.value));
        }

        assertTrue("X and Y axes must oscillate out of phase for liquid wobble, diff=" + maxPhaseDiff,
                maxPhaseDiff > 0.008f);
        assertEquals(1f, x.value, 0.002f);
        assertEquals(1f, y.value, 0.002f);
    }

    @Test
    public void slideStretchStrictlyRespectsMaxCapAndAreaPreservation() {
        assertEquals(1f, LiquidMotion.computeSlideStretch(0f, 0.018f), 0.0001f);
        float mid = LiquidMotion.computeSlideStretch(3f, 0.018f);
        assertTrue("Mid-flight stretch should expand slightly above 1.0, got " + mid,
                mid > 1.02f && mid < LiquidMotion.SLIDE_MAX_STRETCH);

        float extreme = LiquidMotion.computeSlideStretch(999f, 0.05f);
        assertEquals(LiquidMotion.SLIDE_MAX_STRETCH, extreme, 0.0001f);

        float squashY = LiquidMotion.computeAreaPreservingScaleY(extreme);
        assertTrue("Area-preserving Y scale should compress gently below 1.0",
                squashY < 1f && squashY > 0.90f);

        assertEquals(0f, LiquidMotion.computeMotionIntensity(1f, 0f), 0.0001f);
        assertEquals(1f, LiquidMotion.computeMotionIntensity(LiquidMotion.SLIDE_MAX_STRETCH, 1f), 0.0001f);
    }
}
