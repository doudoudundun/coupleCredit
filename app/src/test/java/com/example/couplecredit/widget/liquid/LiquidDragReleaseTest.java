package com.example.couplecredit.widget.liquid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LiquidDragReleaseTest {
    private static final float EPS = 0.0001f;

    @Test
    public void releaseStartsAtTheExactHeldPoseEvenDuringPickup() {
        LiquidDragRelease pose = new LiquidDragRelease();
        pose.begin(123f, 22f, 0.37f, 1.021f, false);
        pose.update(0f, 240f, 30f, 0.86f);

        assertTrue(pose.isActive());
        assertEquals(123f, pose.getX(), EPS);
        assertEquals(22f, pose.getY(), EPS);
        assertEquals(0.37f, pose.getLift(), EPS);
        assertEquals(1.021f, pose.getScale(), EPS);
        assertEquals(1f, pose.getAlpha(), EPS);
    }

    @Test
    public void contentAndShadowConvergeOnTheSameRestPoseWithoutOvershoot() {
        LiquidDragRelease pose = new LiquidDragRelease();
        pose.begin(260f, 20f, 1f, 1.16f, false);
        float lastX = pose.getX();
        float lastLift = pose.getLift();
        for (int frame = 0; frame <= 100; frame++) {
            pose.update(frame / 100f, 50f, 30f, 0.86f);
            assertTrue(pose.getX() <= lastX + EPS);
            assertTrue(pose.getX() >= 50f);
            assertTrue(pose.getY() >= 20f && pose.getY() <= 30f);
            assertTrue(pose.getLift() <= lastLift + EPS);
            assertTrue(pose.getLift() >= 0f);
            assertEquals(1f, pose.getAlpha(), EPS);
            lastX = pose.getX();
            lastLift = pose.getLift();
        }
        assertEquals(50f, pose.getX(), EPS);
        assertEquals(30f, pose.getY(), EPS);
        assertEquals(0.86f, pose.getScale(), EPS);
        assertEquals(0f, pose.getLift(), EPS);
    }

    @Test
    public void releaseCanFinishAtTheCurrentPoseWhileEditingIsClosing() {
        LiquidDragRelease pose = new LiquidDragRelease();
        pose.begin(170f, 20f, 0.8f, 1.1f, false);
        pose.update(0.5f, 100f, 31f, 0.91f);
        pose.update(1f, 100f, 30f, 1f);

        assertEquals(100f, pose.getX(), EPS);
        assertEquals(30f, pose.getY(), EPS);
        assertEquals(1f, pose.getScale(), EPS);
        assertEquals(0f, pose.getLift(), EPS);
    }

    @Test
    public void removalFadesAtTheHeldLocationAndLeavesNoShadow() {
        LiquidDragRelease pose = new LiquidDragRelease();
        pose.begin(140f, 20f, 0.6f, 1.1f, true);
        pose.update(0.5f, 10f, 30f, 0.86f);
        assertEquals(140f, pose.getX(), EPS);
        assertEquals(20f, pose.getY(), EPS);
        assertEquals(0.5f, pose.getAlpha(), EPS);
        assertEquals(0.3f, pose.getLift(), EPS);

        pose.update(1f, 10f, 30f, 0.86f);
        assertEquals(0f, pose.getAlpha(), EPS);
        assertEquals(0f, pose.getLift(), EPS);
    }

    @Test
    public void aNewReleaseReplacesAllOldRemovalState() {
        LiquidDragRelease pose = new LiquidDragRelease();
        pose.begin(140f, 20f, 1f, 1.16f, true);
        pose.update(0.8f, 0f, 0f, 0.86f);
        pose.begin(240f, 28f, 0f, 0.86f, false);
        pose.update(0f, 300f, 30f, 0.86f);

        assertEquals(240f, pose.getX(), EPS);
        assertEquals(28f, pose.getY(), EPS);
        assertEquals(0f, pose.getLift(), EPS);
        assertEquals(1f, pose.getAlpha(), EPS);
        pose.update(1f, 300f, 30f, 0.86f);
        assertEquals(300f, pose.getX(), EPS);
        assertEquals(1f, pose.getAlpha(), EPS);
    }

    @Test
    public void progressIsBoundedAndClearDiscardsThePose() {
        LiquidDragRelease pose = new LiquidDragRelease();
        pose.begin(40f, 20f, 1.1f, 1.16f, true);
        pose.update(-1f, 80f, 30f, 0.86f);
        assertEquals(1f, pose.getLift(), EPS);
        assertEquals(1f, pose.getAlpha(), EPS);
        pose.update(2f, 80f, 30f, 0.86f);
        assertEquals(0f, pose.getLift(), EPS);
        assertEquals(0f, pose.getAlpha(), EPS);

        pose.clear();
        pose.update(0.5f, 80f, 30f, 0.86f);
        assertFalse(pose.isActive());
        assertEquals(0f, pose.getX(), EPS);
        assertEquals(0f, pose.getY(), EPS);
        assertEquals(0f, pose.getScale(), EPS);
        assertEquals(0f, pose.getAlpha(), EPS);
    }
}
