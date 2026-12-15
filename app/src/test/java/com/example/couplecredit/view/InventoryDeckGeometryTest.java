package com.example.couplecredit.view;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class InventoryDeckGeometryTest {

    private static final float EPSILON = 0.001f;
    private static final float OUTER_HEIGHT = 120f;
    private static final float VISUAL_PITCH = 120f;
    private static final float VIEWPORT_HEIGHT = 400f;

    @Test
    public void fontScaleOnlyEnlargesVerticalContentAndRejectsInvalidValues() {
        assertEquals(1f, InventoryDeckGeometry.layoutScaleForFont(1f), 0f);
        assertEquals(1.3f, InventoryDeckGeometry.layoutScaleForFont(1.3f), 0f);
        assertEquals(2f, InventoryDeckGeometry.layoutScaleForFont(2f), 0f);
        for (float scale : new float[]{-2f, 0f, 0.75f, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertEquals(1f, InventoryDeckGeometry.layoutScaleForFont(scale), 0f);
        }
    }

    @Test
    public void defaultsKeepFullCardsAndCompactRowsWithinTheIntendedScale() {
        assertEquals(120f, InventoryDeckGeometry.DEFAULT_ROW_PITCH_DP, EPSILON);
        assertEquals(131f, InventoryDeckGeometry.DEFAULT_SCROLL_STEP_DP, EPSILON);
        assertEquals("one row keeps the established extra finger travel",
                11f, InventoryDeckGeometry.DEFAULT_SCROLL_STEP_DP
                        - InventoryDeckGeometry.DEFAULT_ROW_PITCH_DP, EPSILON);
        assertEquals(13, InventoryDeckGeometry.DEFAULT_MAX_ATTACHED_ROWS);
        assertEquals(112f, InventoryDeckGeometry.FULL_ROOT_HEIGHT_DP, EPSILON);
        assertEquals(28f, InventoryDeckGeometry.FULL_SUMMARY_HEIGHT_DP, EPSILON);
        assertEquals(40f, InventoryDeckGeometry.COMPACT_ROOT_HEIGHT_DP, EPSILON);
        assertEquals(120f, InventoryDeckGeometry.EXPANDED_OUTER_HEIGHT_DP, EPSILON);
        assertEquals(48f, InventoryDeckGeometry.COMPACT_OUTER_HEIGHT_DP, EPSILON);
    }

    @Test
    public void rowOffsetClampsAtBothEndsAndHandlesDegenerateCounts() {
        assertEquals(0f, InventoryDeckGeometry.clampRowOffset(-2f, 5), 0f);
        assertEquals(4f, InventoryDeckGeometry.clampRowOffset(20f, 5), 0f);
        assertEquals(0f, InventoryDeckGeometry.clampRowOffset(Float.NaN, 5), 0f);
        assertEquals(0f, InventoryDeckGeometry.clampRowOffset(0.5f, 0), 0f);
        assertEquals(0f, InventoryDeckGeometry.clampRowOffset(0.5f, 1), 0f);
        assertEquals(0f, InventoryDeckGeometry.rowOffsetFromPixels(52f, 104f, 1), 0f);
        assertEquals(-1, InventoryDeckGeometry.focusedRow(0f, 0));
        assertEquals(0, InventoryDeckGeometry.focusedRow(0.49f, 3));
        assertEquals(1, InventoryDeckGeometry.focusedRow(0.5f, 3));
        assertEquals(2, InventoryDeckGeometry.focusedRow(10f, 3));
        assertEquals(0, InventoryDeckGeometry.focusedRow(0.5f, 1));
    }

    @Test
    public void focalAnchorStaysAtTheViewportTopForEveryCardHeight() {
        for (float top : new float[]{0f, 17f, 50f}) {
            for (float height : new float[]{24f, 112f, 120f, 180f}) {
                assertEquals("card measurements never add whitespace above the focus",
                        top, InventoryDeckGeometry.focalAnchorTop(top, VIEWPORT_HEIGHT, height),
                        EPSILON);
            }
        }
    }

    @Test
    public void everyViewportKeepsTheFocusedRootAtTheTopAtEveryDensity() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            int root = Math.round(112f * density);
            int margin = Math.round(4f * density);
            int outer = root + 2 * margin;
            float viewportTop = 17f * density;
            for (float viewportDp : new float[]{120f, 240f, 280f, 305f, 353f, 400f, 900f}) {
                int viewportHeight = Math.round(viewportDp * density);
                float anchor = InventoryDeckGeometry.focalAnchorTop(viewportTop, viewportHeight, outer);
                assertEquals("viewport height never pushes the first card down",
                        viewportTop, anchor, EPSILON);
                for (int row = 0; row <= 5; row++) {
                    float settledTop = InventoryDeckGeometry.rowTop(anchor, row, row,
                            120f * density, outer, outer);
                    assertEquals("settled rows share one unchanged focal anchor", anchor, settledTop,
                            EPSILON);
                    float rootTop = settledTop + margin;
                    assertTrue("the focus metadata stays below the viewport top",
                            rootTop >= viewportTop);
                    assertTrue("the entire focused root stays above the viewport bottom",
                            rootTop + root <= viewportTop + viewportHeight);
                }
            }
        }
    }

    @Test
    public void clampedAnchorStaysFixedWhileOtherRowsShrinkAcrossEveryPhase() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            int fullRoot = Math.round(112f * density);
            int margins = 2 * Math.round(4f * density);
            int outer = fullRoot + margins;
            for (float viewportDp : new float[]{240f, 280f, 305f, 353f, 400f}) {
                float anchor = InventoryDeckGeometry.focalAnchorTop(0f, viewportDp * density, outer);
                for (int step = 0; step <= 300; step++) {
                    float phase = step / 100f;
                    float distance = 3f - phase;
                    int currentOuter = Math.round(InventoryDeckGeometry.actualRootHeight(
                            distance, fullRoot)) + margins;
                    float top = InventoryDeckGeometry.rowTop(anchor, 3, phase,
                            120f * density, outer, currentOuter);
                    float recoveredAnchor = top + currentOuter / 2f - outer / 2f
                            - InventoryDeckGeometry.projectedDistance(distance, 120f * density, outer);
                    assertEquals("shrinking rows do not move the focal anchor",
                            anchor, recoveredAnchor, EPSILON);
                }
            }
        }
    }

    @Test
    public void undersizedOrInvalidViewportsKeepATopAlignedFiniteFallback() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            float viewportTop = 13f * density;
            float outer = 120f * density;
            for (float viewportDp : new float[]{-20f, 0f, 60f, 100f}) {
                float height = viewportDp * density;
                float anchor = InventoryDeckGeometry.focalAnchorTop(viewportTop, height, outer);
                assertEquals(viewportTop, anchor, EPSILON);
                assertFalse(Float.isNaN(anchor) || Float.isInfinite(anchor));
                assertTrue("an undersized viewport cannot claim to display the complete root",
                        anchor + 116f * density > viewportTop + Math.max(0f, height));
            }
        }
        assertEquals(10f, InventoryDeckGeometry.focalAnchorTop(10f, Float.NaN, 120f), EPSILON);
        assertEquals(10f, InventoryDeckGeometry.focalAnchorTop(10f, Float.POSITIVE_INFINITY, 120f),
                EPSILON);
        assertEquals(0f, InventoryDeckGeometry.focalAnchorTop(Float.NaN, 100f, 120f), EPSILON);
    }

    @Test
    public void onlyLowerRowsCrossfadeAndShrinkAfterTheFullCardBand() {
        InventoryDeckGeometry.VisualState upper = InventoryDeckGeometry.visualState(-3f, 4);
        assertEquals(1f, upper.rootHeightFraction, EPSILON);
        assertEquals(1f, upper.fullContentAlpha, EPSILON);
        assertEquals(0f, upper.compactContentAlpha, EPSILON);

        InventoryDeckGeometry.VisualState near = InventoryDeckGeometry.visualState(1f, 4);
        assertEquals(1f, near.rootHeightFraction, EPSILON);
        assertEquals(1f, near.fullContentAlpha, EPSILON);
        assertEquals(0f, near.compactContentAlpha, EPSILON);

        InventoryDeckGeometry.VisualState crossfade = InventoryDeckGeometry.visualState(1.1f, 4);
        assertTrue(crossfade.fullContentAlpha > 0f && crossfade.fullContentAlpha < 1f);
        assertEquals(1f, crossfade.fullContentAlpha + crossfade.compactContentAlpha, EPSILON);
        assertEquals(1f, crossfade.rootHeightFraction, EPSILON);
        assertEquals(42f, InventoryDeckGeometry.compactContentTranslationY(1.1f, 112f),
                EPSILON);

        InventoryDeckGeometry.VisualState compactStart = InventoryDeckGeometry.visualState(1.2f, 4);
        assertEquals(0f, compactStart.fullContentAlpha, EPSILON);
        assertEquals(1f, compactStart.compactContentAlpha, EPSILON);
        assertEquals(1f, compactStart.rootHeightFraction, EPSILON);
        assertEquals(42f, InventoryDeckGeometry.compactContentTranslationY(1.2f, 112f),
                EPSILON);

        InventoryDeckGeometry.VisualState far = InventoryDeckGeometry.visualState(2f, 4);
        assertEquals(0f, far.fullContentAlpha, EPSILON);
        assertEquals(1f, far.compactContentAlpha, EPSILON);
        assertEquals(40f / 112f, far.rootHeightFraction, EPSILON);
        assertEquals(48f / 120f, far.outerHeightFraction, EPSILON);
        assertEquals(0f, InventoryDeckGeometry.compactContentTranslationY(2f, 112f),
                EPSILON);
    }

    @Test
    public void summaryAndCompactCentersStayAlignedThroughCollapseAtEveryDensity() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            float rootPx = 112f * density;
            float outerPx = 120f * density;
            assertEquals(42f * density,
                    InventoryDeckGeometry.compactContentTranslationY(1.2f, rootPx), EPSILON);
            assertEquals(40f * density,
                    InventoryDeckGeometry.actualRootHeight(2f, rootPx), EPSILON);
            assertEquals(48f * density,
                    InventoryDeckGeometry.actualOuterHeight(2f, outerPx), EPSILON);
            for (int step = 0; step <= 300; step++) {
                float distance = step / 100f;
                float height = InventoryDeckGeometry.actualRootHeight(distance, rootPx);
                float compactCenter = height / 2f
                        + InventoryDeckGeometry.compactContentTranslationY(distance, rootPx);
                float expansion = InventoryDeckGeometry.expansion(distance);
                float expectedCenter = (20f + 78f * expansion) * density;
                assertEquals("compact text moves from the 28dp summary center into its 40dp root at "
                                + distance,
                        expectedCenter, compactCenter, EPSILON);
                assertTrue("the shared 28dp text row stays inside the changing root",
                        compactCenter - 14f * density >= -EPSILON
                                && compactCenter + 14f * density <= height + EPSILON);
                assertEquals("4dp item margins stay fixed while the root collapses",
                        8f * density,
                        InventoryDeckGeometry.actualOuterHeight(distance, outerPx) - height,
                        EPSILON);
            }
        }
    }

    @Test
    public void visibleContentFitsBeforeAndDuringCollapseAtEveryDensityAndFontScale() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            for (float fontScale : new float[]{1f, 1.3f, 2f}) {
                int expandedRoot = Math.round(112f * density
                        * InventoryDeckGeometry.layoutScaleForFont(fontScale));
                // Both presentations use a single text row that already fits
                // the 28dp expanded summary. The compact root adds breathing room.
                float compactContentHalfHeight = expandedRoot * 28f / 112f / 2f;
                for (int step = -1000; step <= 3000; step++) {
                    float distance = step / 1000f;
                    float root = InventoryDeckGeometry.actualRootHeight(distance, expandedRoot);
                    if (InventoryDeckGeometry.fullContentAlpha(distance) > 0f) {
                        assertEquals("full metadata disappears before its root starts shrinking",
                                expandedRoot, root, EPSILON);
                    }
                    if (InventoryDeckGeometry.compactContentAlpha(distance) > 0f) {
                        float center = root / 2f
                                + InventoryDeckGeometry.compactContentTranslationY(distance,
                                expandedRoot);
                        assertTrue("visible compact text never crosses the upper root edge",
                                center - compactContentHalfHeight >= -EPSILON);
                        assertTrue("visible compact text never crosses the lower root edge",
                                center + compactContentHalfHeight <= root + EPSILON);
                    }
                }
            }
        }
    }

    @Test
    public void spacingAndFingerTravelScaleTogetherWithoutChangingCompactPitch() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            float outerPx = 120f * density;
            float pitchPx = InventoryDeckGeometry.DEFAULT_ROW_PITCH_DP * density;
            float stepPx = InventoryDeckGeometry.DEFAULT_SCROLL_STEP_DP * density;
            assertEquals(120f * density,
                    InventoryDeckGeometry.projectedDistance(1f, pitchPx, outerPx), EPSILON);
            assertEquals("requested near pitch can never overlap the full card",
                    outerPx, InventoryDeckGeometry.localPitch(0f, 104f * density, outerPx),
                    EPSILON);
            assertEquals(48f * density,
                    InventoryDeckGeometry.localPitch(3f, pitchPx, outerPx), EPSILON);
            assertEquals(7.35f,
                    InventoryDeckGeometry.rowOffsetFromPixels(7.35f * stepPx, stepPx, 20),
                    EPSILON);
        }
    }

    @Test
    public void compactClearanceTailPreservesStaticJoinAndMatchesThePitchDerivative() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            float outerPx = 120f * density;
            float pitchPx = 120f * density;
            assertEquals("the 1->2 static join receives no tail correction",
                    217.21875f * density,
                    InventoryDeckGeometry.projectedDistance(2f, pitchPx, outerPx), EPSILON);
            assertEquals("the tail adds only 4dp of accumulated spacing",
                    270.4f * density,
                    InventoryDeckGeometry.projectedDistance(3f, pitchPx, outerPx), EPSILON);
            assertEquals("deep compact center pitch remains 48dp",
                    48f * density,
                    InventoryDeckGeometry.projectedDistance(4f, pitchPx, outerPx)
                            - InventoryDeckGeometry.projectedDistance(3f, pitchPx, outerPx),
                    EPSILON);
            float h = 0.001f;
            for (int step = 1900; step <= 2700; step++) {
                float distance = step / 1000f;
                float derivative = (InventoryDeckGeometry.projectedDistance(
                        distance + h, pitchPx, outerPx)
                        - InventoryDeckGeometry.projectedDistance(distance - h, pitchPx, outerPx))
                        / (2f * h * density);
                assertEquals("local pitch is the position derivative at " + distance,
                        InventoryDeckGeometry.localPitch(distance, pitchPx, outerPx) / density,
                        derivative, 0.1f);
            }
            for (float join : new float[]{2f, 2.3f, 2.5f}) {
                assertEquals("no pitch jump at the clearance joins",
                        InventoryDeckGeometry.localPitch(join - 0.0001f, pitchPx, outerPx) / density,
                        InventoryDeckGeometry.localPitch(join + 0.0001f, pitchPx, outerPx) / density,
                        0.03f);
            }
        }
    }

    @Test
    public void shallowWheelKeepsOneCurvatureWithoutLowerFoldback() {
        InventoryDeckGeometry.VisualState focus = InventoryDeckGeometry.visualState(0f, 4);
        InventoryDeckGeometry.VisualState upper = InventoryDeckGeometry.visualState(-1f, 4);
        InventoryDeckGeometry.VisualState lower = InventoryDeckGeometry.visualState(1f, 4);
        assertEquals(0f, focus.rotationX, EPSILON);
        assertEquals(1f, focus.scale, EPSILON);
        assertEquals(1f, focus.scaleY, EPSILON);
        assertEquals(0.97f, lower.scale, EPSILON);
        assertEquals(0.97f, lower.scaleY, EPSILON);
        assertTrue("the flat focus must dominate its rotated neighbors",
                focus.scale > upper.scale && focus.scale > lower.scale);
        assertTrue("the focus must also cast the nearest shadow",
                focus.translationZ > upper.translationZ
                        && focus.translationZ > lower.translationZ);
        assertEquals(6f, upper.rotationX, EPSILON);
        assertEquals(-6f, lower.rotationX, EPSILON);
        assertTrue("upper and lower rows share one outward arc",
                upper.rotationX > 0f && lower.rotationX < 0f);

        assertEquals(-3f, InventoryDeckGeometry.visualState(2f, 4).rotationX, EPSILON);
        assertEquals(-3f, InventoryDeckGeometry.visualState(3f, 4).rotationX, EPSILON);
        assertTrue("deep lower rows never fold through the flat position",
                InventoryDeckGeometry.visualState(2.2f, 4).rotationX < 0f);
        assertFalse(lower.shouldBlur);
    }

    @Test
    public void farRowsRecedeWithReadableCompactContent() {
        InventoryDeckGeometry.VisualState far = InventoryDeckGeometry.visualState(3f, 4);
        assertEquals(40f / 112f, far.rootHeightFraction, EPSILON);
        assertEquals(48f / 120f, far.outerHeightFraction, EPSILON);
        assertEquals(0.94f, far.scale, EPSILON);
        assertEquals(0.94f, far.scaleY, EPSILON);
        assertEquals(-3f, far.rotationX, EPSILON);
        assertFalse(far.shouldBlur);
        assertEquals("far rows have a clear but readable depth fade",
                0.76f, InventoryDeckGeometry.baseAlpha(3f), EPSILON);
        assertEquals("viewport edges, not a fixed depth cap, own visibility",
                0.76f, InventoryDeckGeometry.visualState(4f, 4).alpha, EPSILON);
        assertEquals(0.76f, InventoryDeckGeometry.visualState(5f, 4).alpha, EPSILON);
    }

    @Test
    public void depthCuesAreContinuousAndNeverReverseWidthOrCurvature() {
        float h = 0.001f;
        for (float join : new float[]{-2f, -1f, 0f, 1f, 2f, 3f}) {
            InventoryDeckGeometry.VisualState left = InventoryDeckGeometry.visualState(join - h, 4);
            InventoryDeckGeometry.VisualState at = InventoryDeckGeometry.visualState(join, 4);
            InventoryDeckGeometry.VisualState right = InventoryDeckGeometry.visualState(join + h, 4);
            assertEquals("rotation velocity at " + join,
                    (at.rotationX - left.rotationX) / h,
                    (right.rotationX - at.rotationX) / h, 0.09f);
            assertEquals("width velocity at " + join,
                    (at.scale - left.scale) / h,
                    (right.scale - at.scale) / h, 0.002f);
        }
        float previousRotation = -6f;
        float previousScale = InventoryDeckGeometry.visualState(1f, 4).scale;
        float previousAlpha = InventoryDeckGeometry.visualState(1f, 4).alpha;
        for (int step = 1001; step <= 4000; step++) {
            InventoryDeckGeometry.VisualState state = InventoryDeckGeometry.visualState(step / 1000f, 4);
            assertTrue("lower tangent must not reverse", state.rotationX >= previousRotation);
            assertTrue("lower rows never flip curvature", state.rotationX <= 0f);
            assertTrue("no angle jump between adjacent drag samples",
                    state.rotationX - previousRotation < 0.016f);
            assertTrue("depth width must not expand again", state.scale <= previousScale);
            assertTrue("depth alpha must not brighten again", state.alpha <= previousAlpha);
            assertEquals("cards scale uniformly without distorting their content",
                    state.scale, state.scaleY, 0f);
            previousRotation = state.rotationX;
            previousScale = state.scale;
            previousAlpha = state.alpha;
        }
    }

    @Test
    public void lowerProjectedCentersAndBothVisualEdgesRemainMonotonic() {
        float previousCenter = Float.NEGATIVE_INFINITY;
        float previousTop = Float.NEGATIVE_INFINITY;
        float previousBottom = Float.NEGATIVE_INFINITY;
        for (int step = 0; step <= 4000; step++) {
            float distance = step / 1000f;
            float center = InventoryDeckGeometry.projectedCenter(100f, 0, -distance,
                    VISUAL_PITCH, OUTER_HEIGHT);
            float top = InventoryDeckGeometry.rowTop(100f, 0, -distance,
                    VISUAL_PITCH, OUTER_HEIGHT);
            float bottom = top + InventoryDeckGeometry.actualRootHeight(distance, 112f);
            assertTrue("projected center must move down monotonically", center >= previousCenter);
            assertTrue("top edge must not reverse during collapse", top >= previousTop - EPSILON);
            assertTrue("bottom edge must not reverse during collapse",
                    bottom >= previousBottom - EPSILON);
            previousCenter = center;
            previousTop = top;
            previousBottom = bottom;
        }
    }

    @Test
    public void foldedRowsNeverOverlapAtFractionalScrollPhases() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            for (int step = 0; step <= 3000; step++) {
                float offset = step / 1000f;
                float previousTop = InventoryDeckGeometry.rowTop(100f * density, 0, offset,
                        VISUAL_PITCH * density, OUTER_HEIGHT * density);
                float previousHeight = InventoryDeckGeometry.actualRootHeight(-offset, 112f * density);
                float previousBottom = previousTop + previousHeight;
                for (int row = 1; row <= 8; row++) {
                    float distance = row - offset;
                    float currentTop = InventoryDeckGeometry.rowTop(100f * density, row, offset,
                            VISUAL_PITCH * density, OUTER_HEIGHT * density);
                    float currentHeight = InventoryDeckGeometry.actualRootHeight(distance, 112f * density);
                    assertTrue("adjacent cards keep at least 1dp clearance at phase " + offset,
                            currentTop - previousBottom >= density);
                    previousTop = currentTop;
                    previousBottom = currentTop + currentHeight;
                }
            }
        }
    }

    @Test
    public void roundedMeasuredRootsStayDisjointAtFractionalDensities() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            for (float fontScale : new float[]{1f, 1.3f, 2f}) {
                float layoutDensity = density * InventoryDeckGeometry.layoutScaleForFont(fontScale);
                int expandedRoot = Math.round(112f * layoutDensity);
                int margins = 2 * Math.round(4f * density);
                int expandedOuter = expandedRoot + margins;
                float pitch = 120f * layoutDensity;
                for (int step = 0; step <= 3000; step++) {
                    float offset = step / 1000f;
                    int root = Math.round(InventoryDeckGeometry.actualRootHeight(-offset, expandedRoot));
                    float previousBottom = InventoryDeckGeometry.rowTop(100f * density, 0, offset,
                            pitch, expandedOuter, root + margins) + root;
                    for (int row = 1; row <= 8; row++) {
                        root = Math.round(InventoryDeckGeometry.actualRootHeight(row - offset, expandedRoot));
                        float top = InventoryDeckGeometry.rowTop(100f * density, row, offset,
                                pitch, expandedOuter, root + margins);
                        assertTrue("pixel-rounded roots retain a physical pixel of clearance at density "
                                        + density + ", fontScale " + fontScale + ", phase " + offset,
                                top - previousBottom >= 1f);
                        previousBottom = top + root;
                    }
                }
            }
        }
    }

    @Test
    public void firstAndLastItemsUseTheSameTopAnchorAtEveryDensityAndFontScale() {
        for (float density : new float[]{0.75f, 1f, 1.25f, 2f, 2.625f, 4f}) {
            for (float fontScale : new float[]{1f, 1.3f, 2f}) {
                float layoutDensity = density * InventoryDeckGeometry.layoutScaleForFont(fontScale);
                int root = Math.round(112f * layoutDensity);
                int outer = root + 2 * Math.round(4f * density);
                float viewportTop = 17f * density;
                float anchor = InventoryDeckGeometry.focalAnchorTop(viewportTop,
                        400f * density, outer);
                for (int count : new int[]{1, 2, 7, 60}) {
                    for (float requestedOffset : new float[]{-100f, count + 100f}) {
                        float offset = InventoryDeckGeometry.clampRowOffset(requestedOffset, count);
                        int focus = InventoryDeckGeometry.focusedRow(offset, count);
                        assertTrue(focus == 0 || focus == count - 1);
                        assertEquals("end items settle without leaving a viewport-size gap",
                                viewportTop, InventoryDeckGeometry.rowTop(anchor, focus, offset,
                                        120f * layoutDensity, outer, outer), EPSILON);
                    }
                }
            }
        }
    }

    @Test
    public void fullToCompactJoinHasNoOversizedStaticGap() {
        float fullBottom = topAtDistance(100f, 1f) + 112f;
        float compactTop = topAtDistance(100f, 2f);
        // The earlier 124dp card had a 24.89dp join. Reducing the card and pitch
        // together must not enlarge that absolute band of empty space.
        assertTrue("S join stays within the established 25dp gap",
                compactTop - fullBottom <= 25f);
        assertTrue("whole cards retain breathing room", compactTop - fullBottom >= 8f);
    }

    @Test
    public void projectionAndHeightTransitionsHaveContinuousDerivatives() {
        // At 120px coordinates, a smaller step approaches float rounding noise.
        float h = 0.001f;
        float pitchLeft = InventoryDeckGeometry.projectedDistance(
                InventoryDeckGeometry.PITCH_TRANSITION_START_DISTANCE - h,
                VISUAL_PITCH, OUTER_HEIGHT);
        float pitchAt = InventoryDeckGeometry.projectedDistance(
                InventoryDeckGeometry.PITCH_TRANSITION_START_DISTANCE,
                VISUAL_PITCH, OUTER_HEIGHT);
        float pitchRight = InventoryDeckGeometry.projectedDistance(
                InventoryDeckGeometry.PITCH_TRANSITION_START_DISTANCE + h,
                VISUAL_PITCH, OUTER_HEIGHT);
        assertEquals((pitchAt - pitchLeft) / h, (pitchRight - pitchAt) / h, 0.1f);

        // Heights are near 40px here and support a smaller difference step.
        float heightStep = 0.0001f;
        float endLeft = InventoryDeckGeometry.actualRootHeight(
                InventoryDeckGeometry.SHRINK_END_DISTANCE - heightStep, 112f);
        float endAt = InventoryDeckGeometry.actualRootHeight(
                InventoryDeckGeometry.SHRINK_END_DISTANCE, 112f);
        float endRight = InventoryDeckGeometry.actualRootHeight(
                InventoryDeckGeometry.SHRINK_END_DISTANCE + heightStep, 112f);
        assertEquals((endAt - endLeft) / heightStep, (endRight - endAt) / heightStep, 0.1f);
        assertEquals(112f, InventoryDeckGeometry.actualRootHeight(-5f, 112f), EPSILON);
    }

    @Test
    public void edgeFadesHaveNoNearCenterNotchAndFadeBeforeLowerCut() {
        float anchor = InventoryDeckGeometry.focalAnchorTop(0f, VIEWPORT_HEIGHT, OUTER_HEIGHT);
        assertEquals(1f, InventoryDeckGeometry.topEdgeAlpha(
                topAtDistance(anchor, 0f), 0f, OUTER_HEIGHT, 0f), EPSILON);
        assertTrue(InventoryDeckGeometry.topEdgeAlpha(
                topAtDistance(anchor, -0.001f), 0f, OUTER_HEIGHT, -0.001f) > 0.99f);
        assertEquals("the previous row is gone when the next row settles",
                0f, InventoryDeckGeometry.topEdgeAlpha(
                        topAtDistance(anchor, -1f), 0f, OUTER_HEIGHT, -1f), EPSILON);
        assertEquals(0f, InventoryDeckGeometry.topEdgeAlpha(
                topAtDistance(anchor, -2f), 0f, OUTER_HEIGHT, -2f), EPSILON);

        assertEquals(1f, InventoryDeckGeometry.bottomEdgeAlpha(120f, 150f, 40f, 0f), EPSILON);
        assertTrue("lower fade starts before its edge",
                InventoryDeckGeometry.bottomEdgeAlpha(95f, 150f, 40f, 1f) < 1f);
        assertEquals(0f, InventoryDeckGeometry.bottomEdgeAlpha(110f, 150f, 40f, 1f), EPSILON);
    }

    @Test
    public void shortViewportKeepsUpperHandoffContinuousAndFocusedCardOpaque() {
        float shortViewport = 150f;
        float anchor = InventoryDeckGeometry.focalAnchorTop(0f, shortViewport, OUTER_HEIGHT);
        float atBoundary = InventoryDeckGeometry.topEdgeAlpha(
                topAtDistance(anchor, 0f), 0f, OUTER_HEIGHT, 0f);
        float justBeyond = InventoryDeckGeometry.topEdgeAlpha(
                topAtDistance(anchor, -0.001f), 0f, OUTER_HEIGHT, -0.001f);
        assertEquals(1f, atBoundary, EPSILON);
        assertTrue("short viewport must not create an alpha notch near the anchor",
                justBeyond > 0.99f);
        assertEquals(1f, InventoryDeckGeometry.bottomEdgeAlpha(
                anchor, shortViewport, OUTER_HEIGHT, 0f), EPSILON);
    }

    @Test
    public void attachedRangeIsCenteredAndClampsFirstLastAndEmptyCounts() {
        InventoryDeckGeometry.RowRange start =
                InventoryDeckGeometry.attachedRowRange(0f, 10, 9);
        assertEquals(new InventoryDeckGeometry.RowRange(0, 8), start);

        InventoryDeckGeometry.RowRange middle =
                InventoryDeckGeometry.attachedRowRange(4.2f, 20, 9);
        assertEquals(new InventoryDeckGeometry.RowRange(0, 8), middle);
        InventoryDeckGeometry.RowRange handoff =
                InventoryDeckGeometry.attachedRowRange(4.5f, 20, 9);
        assertEquals(new InventoryDeckGeometry.RowRange(1, 9), handoff);

        InventoryDeckGeometry.RowRange tail =
                InventoryDeckGeometry.attachedRowRange(4f, 5, 9);
        assertEquals(new InventoryDeckGeometry.RowRange(0, 4), tail);
        InventoryDeckGeometry.RowRange oddTail =
                InventoryDeckGeometry.attachedRowRange(3f, 7, 9);
        assertEquals(new InventoryDeckGeometry.RowRange(0, 6), oddTail);

        InventoryDeckGeometry.RowRange end =
                InventoryDeckGeometry.attachedRowRange(9f, 10, 9);
        assertEquals(new InventoryDeckGeometry.RowRange(1, 9), end);
        assertEquals(new InventoryDeckGeometry.RowRange(0, 0),
                InventoryDeckGeometry.attachedRowRange(0f, 1, 9));
        assertEquals(0, InventoryDeckGeometry.attachedRowRange(0f, 0, 9).size());
    }

    @Test
    public void defaultThirteenRowWindowAlwaysContainsFocusAndValidBounds() {
        for (int step = 0; step <= 590; step++) {
            float offset = step / 10f;
            InventoryDeckGeometry.RowRange range = InventoryDeckGeometry.attachedRowRange(
                    offset, 60, InventoryDeckGeometry.DEFAULT_MAX_ATTACHED_ROWS);
            int focus = InventoryDeckGeometry.focusedRow(offset, 60);
            assertEquals(13, range.size());
            assertTrue(range.first >= 0 && range.last < 60);
            assertTrue(range.first <= focus && focus <= range.last);
        }
    }

    @Test
    public void scrollResetIsOnlyNeededWhenTheDeckIsNotAlreadyAtTheFirstRow() {
        // 已经在第一行：归位位移为 0，跳过能省掉一整屏 13 行的重新布局。
        assertFalse(InventoryDeckGeometry.needsScrollReset(0f));
        assertFalse(InventoryDeckGeometry.needsScrollReset(0.001f));
        // 停在第二行及以后：必须归位。
        assertTrue(InventoryDeckGeometry.needsScrollReset(0.5f));
        assertTrue(InventoryDeckGeometry.needsScrollReset(1f));
        assertTrue(InventoryDeckGeometry.needsScrollReset(9f));
        // 负偏移在真实路径里已被 clampRowOffset 归零，这里只保证不会误判成需要归位。
        assertFalse(InventoryDeckGeometry.needsScrollReset(-0.5f));
        // NaN 无法判断位置，保守地请求归位。
        assertTrue(InventoryDeckGeometry.needsScrollReset(Float.NaN));
    }

    private static float topAtDistance(float anchor, float distance) {
        return InventoryDeckGeometry.rowTop(anchor, 0, -distance,
                VISUAL_PITCH, OUTER_HEIGHT);
    }
}
