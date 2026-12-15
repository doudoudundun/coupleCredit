package com.example.couplecredit.view;

/**
 * Pure geometry and visual rules for the inventory deck.
 *
 * <p>The layout manager keeps a continuous row offset while a gesture or a
 * fling is in progress. This class deliberately has no Android dependency so
 * the interpolation rules can be checked with ordinary JVM tests.</p>
 */
public final class InventoryDeckGeometry {

    /** The default distance between the centers of the three readable rows, in dp. */
    public static final float DEFAULT_ROW_PITCH_DP = 120f;

    /** The physical scroll distance for one row phase, in dp. */
    public static final float DEFAULT_SCROLL_STEP_DP = 131f;

    /** Thirteen attached rows leave visibility to the actual viewport edges. */
    public static final int DEFAULT_MAX_ATTACHED_ROWS = 13;

    /** The ordinary card root height before it becomes a compact strip. */
    public static final float FULL_ROOT_HEIGHT_DP = 112f;

    /** The fixed bottom name/quantity summary that the compact layer aligns with. */
    public static final float FULL_SUMMARY_HEIGHT_DP = 28f;

    /** The compact card exposes a readable 40dp summary without squashing its text. */
    public static final float COMPACT_ROOT_HEIGHT_DP = 40f;

    /** The expanded outer height includes the 4dp top and bottom item margins. */
    public static final float EXPANDED_OUTER_HEIGHT_DP = 120f;

    /** The compact outer height includes the same 4dp item margins. */
    public static final float COMPACT_OUTER_HEIGHT_DP = 48f;

    /** Deep rows recede gently; viewport edge fades still own recycling. */
    public static final float MIN_DEPTH_ALPHA = 0.76f;

    /** A restrained arc supplies depth without a pronounced convex bulge. */
    public static final float MAX_ROTATION_X_DEGREES = 6f;
    private static final float DEEP_ROTATION_X_DEGREES = 3f;

    /** Detail/compact layers crossfade before the root starts changing height. */
    public static final float CONTENT_FADE_START_DISTANCE = 1f;
    public static final float CONTENT_FADE_END_DISTANCE = 1.2f;

    /** Physical root height changes only after content has become compact. */
    public static final float SHRINK_START_DISTANCE = 1.2f;
    public static final float SHRINK_END_DISTANCE = 2f;

    /** Near cards settle into the shallow angle retained by the deep rows. */
    public static final float ROTATION_END_DISTANCE = 2f;

    /** Spacing starts closing before the root shrinks, then settles after it. */
    public static final float PITCH_TRANSITION_START_DISTANCE = 1.1f;
    public static final float PITCH_TRANSITION_END_DISTANCE = 2.3f;

    // The changing root needs a small extra center clearance at the tail of the
    // fold. Keep the 1->2 join and the deep 48dp pitch unchanged.
    private static final float COMPACT_CLEARANCE_START_DISTANCE = SHRINK_END_DISTANCE;
    private static final float COMPACT_CLEARANCE_END_DISTANCE = 2.5f;
    private static final float COMPACT_CLEARANCE_DP = 4f;

    private static final float DEPTH_TRANSITION_DISTANCE = 3f;
    private static final float SCALE_TRANSITION_DISTANCE = 2f;
    private static final float FOCAL_SCALE = 1f;
    private static final float DEEP_SCALE = 0.94f;
    private static final float FOCAL_Z_DP = 2f;
    private static final float Z_STEP = 1.5f;
    private static final float TOP_EDGE_FADE_START_DISTANCE = 0f;
    private static final float EDGE_FADE_ROWS = 1f;

    private InventoryDeckGeometry() {
        // Utility class.
    }

    /** Grows vertical content with system text size while preserving the default design. */
    public static float layoutScaleForFont(float fontScale) {
        return isPositiveFinite(fontScale) ? Math.max(1f, fontScale) : 1f;
    }

    /** Returns a finite non-negative row offset clamped to the available rows. */
    public static float clampRowOffset(float rowOffset, int rowCount) {
        if (rowCount <= 1 || Float.isNaN(rowOffset) || Float.isInfinite(rowOffset)) {
            return 0f;
        }
        float max = rowCount - 1f;
        return clamp(rowOffset, 0f, max);
    }

    /** 顶行阈值：低于它时「回到第一行」不会产生任何可见位移。 */
    private static final float FIRST_ROW_EPSILON = 0.001f;

    /**
     * 清单内容变化后是否需要再发一次「回到第一行」。
     *
     * <p>已经在整个 roller 的第一行时归位位移为 0，但 scrollToPosition 依然会请求一次
     * 布局，而这一层布局要重建 13 行卡片，属于纯浪费。NaN 视为需要归位，宁可多布局一次
     * 也不能让清单停在不可控的位置。</p>
     */
    public static boolean needsScrollReset(float rowOffset) {
        return !(rowOffset <= FIRST_ROW_EPSILON);
    }

    /** Converts a pixel scroll offset to a row offset, guarding bad metrics. */
    public static float rowOffsetFromPixels(float scrollOffsetPx, float rowPitchPx,
                                             int rowCount) {
        if (rowPitchPx <= 0f || Float.isNaN(rowPitchPx)
                || Float.isInfinite(rowPitchPx) || Float.isNaN(scrollOffsetPx)
                || Float.isInfinite(scrollOffsetPx)) {
            return 0f;
        }
        return clampRowOffset(scrollOffsetPx / rowPitchPx, rowCount);
    }

    /** Chooses the nearest row to focus when the deck becomes idle. */
    public static int focusedRow(float rowOffset, int rowCount) {
        if (rowCount <= 0) {
            return RecyclerRow.NONE;
        }
        float clamped = clampRowOffset(rowOffset, rowCount);
        return clamp(Math.round(clamped), 0, rowCount - 1);
    }

    /** Returns the signed distance, in rows, from the focused position. */
    public static float signedDistance(int row, float rowOffset) {
        return row - rowOffset;
    }

    /** Computes the top of a row from an expanded outer anchor. */
    public static float rowTop(float anchorTop, int row, float rowOffset,
                               float rowPitchPx) {
        return rowTop(anchorTop, row, rowOffset, rowPitchPx, rowPitchPx);
    }

    /**
     * Computes a row top from its projected center and its current outer height.
     *
     * <p>The final argument is the constant expanded outer height, rather than
     * a per-frame maximum. This keeps the focal anchor stable while rows below
     * it transition to compact strips.</p>
     */
    public static float rowTop(float anchorTop, int row, float rowOffset,
                               float rowPitchPx, float expandedOuterHeightPx) {
        float distance = safeDistance(row, rowOffset);
        float actualOuterHeight = actualOuterHeight(distance, expandedOuterHeightPx);
        return rowTop(anchorTop, row, rowOffset, rowPitchPx,
                expandedOuterHeightPx, actualOuterHeight);
    }

    /** Same as the five-argument overload with an explicit current outer height. */
    public static float rowTop(float anchorTop, int row, float rowOffset,
                               float rowPitchPx, float expandedOuterHeightPx,
                               float actualOuterHeightPx) {
        float safeExpanded = positiveOrZero(expandedOuterHeightPx);
        float center = projectedCenter(anchorTop, row, rowOffset,
                rowPitchPx, safeExpanded);
        float actual = isPositiveFinite(actualOuterHeightPx)
                ? actualOuterHeightPx
                : actualOuterHeight(signedDistance(row, rowOffset), safeExpanded);
        return center - actual * 0.5f;
    }

    /** Returns the projected center for a row relative to the focal anchor. */
    public static float projectedCenter(float anchorTop, int row, float rowOffset,
                                        float rowPitchPx, float expandedOuterHeightPx) {
        float safeAnchor = finiteOrZero(anchorTop);
        float safeExpanded = positiveOrZero(expandedOuterHeightPx);
        float distance = safeDistance(row, rowOffset);
        float nearPitch = nearbyPitch(rowPitchPx, safeExpanded);
        return safeAnchor + safeExpanded * 0.5f
                + projectDistance(distance, nearPitch, safeExpanded);
    }

    /** Returns the integrated center distance for a signed row distance. */
    public static float projectedDistance(float signedDistance, float rowPitchPx,
                                          float expandedOuterHeightPx) {
        float distance = finiteOrZero(signedDistance);
        float nearPitch = nearbyPitch(rowPitchPx, positiveOrZero(expandedOuterHeightPx));
        return projectDistance(distance, nearPitch, positiveOrZero(expandedOuterHeightPx));
    }

    /** Returns the local center pitch at a signed distance. */
    public static float localPitch(float signedDistance, float rowPitchPx,
                                   float expandedOuterHeightPx) {
        float distance = finiteOrZero(signedDistance);
        float nearPitch = nearbyPitch(rowPitchPx, positiveOrZero(expandedOuterHeightPx));
        // The upper exit retains full row spacing so its edge fade is predictable.
        if (distance < 0f) {
            return nearPitch;
        }
        float compactPitch = compactOuterPitch(positiveOrZero(expandedOuterHeightPx));
        float clearanceSlope = compactClearanceSlope(distance,
                positiveOrZero(expandedOuterHeightPx));
        if (distance <= PITCH_TRANSITION_START_DISTANCE) {
            return nearPitch;
        }
        if (distance >= PITCH_TRANSITION_END_DISTANCE) {
            return compactPitch + clearanceSlope;
        }
        float t = smoothStep((distance - PITCH_TRANSITION_START_DISTANCE)
                / (PITCH_TRANSITION_END_DISTANCE - PITCH_TRANSITION_START_DISTANCE));
        return lerp(nearPitch, compactPitch, t) + clearanceSlope;
    }

    /** Keeps every settled row at the viewport top, regardless of viewport height. */
    public static float focalAnchorTop(float viewportTop, float viewportHeight,
                                       float expandedOuterHeightPx) {
        // A tall viewport must not add blank space between the section heading
        // and the first card. An undersized viewport overflows only downwards.
        return finiteOrZero(viewportTop);
    }

    /**
     * Returns a 0..1 geometry expansion: one while the full card is readable,
     * zero once the compact 40dp summary has settled.
     */
    public static float expansion(float signedDistance) {
        float distance = finiteOrZero(signedDistance);
        // Only lower rows become compact. Upper rows leave through the whole
        // card edge fade so their actions never turn into a second summary.
        if (distance <= SHRINK_START_DISTANCE) {
            return 1f;
        }
        if (distance >= SHRINK_END_DISTANCE) {
            return 0f;
        }
        float t = (distance - SHRINK_START_DISTANCE)
                / (SHRINK_END_DISTANCE - SHRINK_START_DISTANCE);
        // The shorter full card needs to shed a little more height early in the
        // fold, before the center pitch closes. This small bias keeps both
        // edges moving down without changing either join.
        float oneMinusT = 1f - t;
        float collapse = smoothStep(t) + 0.5f * t * t * oneMinusT * oneMinusT;
        return 1f - collapse;
    }

    /** Alias that makes call sites describing geometry transitions explicit. */
    public static float geometryExpansion(float signedDistance) {
        return expansion(signedDistance);
    }

    /** Returns the current root height from an expanded root height in pixels. */
    public static float actualRootHeight(float signedDistance, float expandedRootHeightPx) {
        float expanded = positiveOrZero(expandedRootHeightPx);
        float compact = expanded * COMPACT_ROOT_HEIGHT_DP / FULL_ROOT_HEIGHT_DP;
        return lerp(compact, expanded, expansion(signedDistance));
    }

    /** Returns the current outer height, including the stable item margins. */
    public static float actualOuterHeight(float signedDistance, float expandedOuterHeightPx) {
        float expanded = positiveOrZero(expandedOuterHeightPx);
        float compact = expanded * COMPACT_OUTER_HEIGHT_DP / EXPANDED_OUTER_HEIGHT_DP;
        return lerp(compact, expanded, expansion(signedDistance));
    }

    /** Full details layer alpha. It reaches zero before root height changes. */
    public static float fullContentAlpha(float signedDistance) {
        float distance = finiteOrZero(signedDistance);
        if (distance <= CONTENT_FADE_START_DISTANCE) {
            return 1f;
        }
        if (distance >= CONTENT_FADE_END_DISTANCE) {
            return 0f;
        }
        return 1f - smoothStep((distance - CONTENT_FADE_START_DISTANCE)
                / (CONTENT_FADE_END_DISTANCE - CONTENT_FADE_START_DISTANCE));
    }

    /** Compact category/quantity layer alpha complementary to full content. */
    public static float compactContentAlpha(float signedDistance) {
        return 1f - fullContentAlpha(signedDistance);
    }

    /** Aligns compact text with the full summary, then eases it to the strip center. */
    public static float compactContentTranslationY(float signedDistance,
                                                    float expandedRootHeightPx) {
        float expanded = positiveOrZero(expandedRootHeightPx);
        float fullSummaryOffset = expanded
                * (FULL_ROOT_HEIGHT_DP - FULL_SUMMARY_HEIGHT_DP) / (2f * FULL_ROOT_HEIGHT_DP);
        return fullSummaryOffset * expansion(signedDistance);
    }

    /** Base card alpha; viewport edge methods own whole-card fading. */
    public static float baseAlpha(float signedDistance) {
        float distance = Math.abs(finiteOrZero(signedDistance));
        float depth = smoothStep(distance / DEPTH_TRANSITION_DISTANCE);
        return lerp(1f, MIN_DEPTH_ALPHA, depth);
    }

    /** Fade outgoing rows completely before the next row settles onto the anchor. */
    public static float topEdgeAlpha(float cardTop, float viewportTop, float cardHeight,
                                     float signedDistance) {
        float distance = finiteOrZero(signedDistance);
        if (!(distance < -TOP_EDGE_FADE_START_DISTANCE)) {
            return 1f;
        }

        float edgeBlend = smoothStep(((-distance) - TOP_EDGE_FADE_START_DISTANCE)
                / EDGE_FADE_ROWS);
        float distanceFade = 1f - edgeBlend;
        if (!isPositiveFinite(cardHeight) || !isFinite(cardTop)
                || !isFinite(viewportTop)) {
            return clamp(distanceFade, 0f, 1f);
        }

        // The position band makes the fade follow the actual viewport edge;
        // the distance band keeps the handoff smooth when card sizes differ.
        float fadeStart = viewportTop - cardHeight * 0.08f;
        float fadeEnd = viewportTop - cardHeight;
        float positionFade = smoothStep((cardTop - fadeEnd) / (fadeStart - fadeEnd));
        float blendedPositionFade = 1f - edgeBlend * (1f - positionFade);
        return clamp(distanceFade * blendedPositionFade, 0f, 1f);
    }

    /** Fade a whole lower card only while its actual outer bounds leave the viewport. */
    public static float bottomEdgeAlpha(float cardTop, float viewportBottom,
                                        float cardHeight) {
        return bottomEdgeAlpha(cardTop, viewportBottom, cardHeight, 1f);
    }

    /**
     * Lower edge fade that starts before a card is cut by the viewport. The
     * focused and upper cards never use this fade, which avoids a short
     * viewport dimming the focused card at its own anchor.
     */
    public static float bottomEdgeAlpha(float cardTop, float viewportBottom,
                                        float cardHeight, float signedDistance) {
        if (!(signedDistance > 0f)) {
            return 1f;
        }
        if (!isPositiveFinite(cardHeight) || !isFinite(cardTop)
                || !isFinite(viewportBottom)) {
            return 1f;
        }
        float cardBottom = cardTop + cardHeight;
        float fadeLength = Math.max(16f, cardHeight * 0.5f);
        float fadeStart = viewportBottom - fadeLength;
        if (cardBottom <= fadeStart) {
            return 1f;
        }
        float progress = smoothStep((cardBottom - fadeStart) / fadeLength);
        return clamp(1f - progress, 0f, 1f);
    }

    /**
     * Computes the visual state for one row. The result is a value object so
     * tests can inspect all rules without depending on Android View classes.
     */
    public static VisualState visualState(float signedDistance, int maxDepth) {
        signedDistance = finiteOrZero(signedDistance);
        float distance = Math.abs(signedDistance);
        float rotationMagnitude;
        if (distance <= CONTENT_FADE_START_DISTANCE) {
            rotationMagnitude = MAX_ROTATION_X_DEGREES * smoothStep(distance);
        } else {
            float settle = smoothStep((distance - CONTENT_FADE_START_DISTANCE)
                    / (ROTATION_END_DISTANCE - CONTENT_FADE_START_DISTANCE));
            rotationMagnitude = lerp(MAX_ROTATION_X_DEGREES,
                    DEEP_ROTATION_X_DEGREES, settle);
        }

        // Upper and lower rows share one convex arc. Deep rows retain its direction
        // instead of crossing zero and folding into a second, concave wheel.
        float rotation = distance == 0f ? 0f
                : -Math.copySign(rotationMagnitude, signedDistance);

        // The flat focus is the largest layer. Neighbors recede with uniform
        // scaling so perspective cannot make their near edges dominate it.
        float scaleDepth = smoothStep(distance / SCALE_TRANSITION_DISTANCE);
        float scale = lerp(FOCAL_SCALE, DEEP_SCALE, scaleDepth);
        return new VisualState(
                scale,
                scale,
                baseAlpha(signedDistance),
                rotation,
                zForDistance(signedDistance, maxDepth),
                false,
                rootHeightFraction(signedDistance),
                outerHeightFraction(signedDistance),
                fullContentAlpha(signedDistance),
                compactContentAlpha(signedDistance));
    }

    /** Returns a symmetric z ordering with the focused row highest. */
    public static float zForDistance(float signedDistance, int maxDepth) {
        float distance = Math.abs(finiteOrZero(signedDistance));
        return FOCAL_Z_DP - Math.min(distance, Math.max(1, maxDepth)) * Z_STEP;
    }

    /** Returns the root height as a fraction of its expanded height. */
    public static float rootHeightFraction(float signedDistance) {
        return actualRootHeight(signedDistance, FULL_ROOT_HEIGHT_DP) / FULL_ROOT_HEIGHT_DP;
    }

    /** Returns the outer height as a fraction of its expanded height. */
    public static float outerHeightFraction(float signedDistance) {
        return actualOuterHeight(signedDistance, EXPANDED_OUTER_HEIGHT_DP)
                / EXPANDED_OUTER_HEIGHT_DP;
    }

    /** Returns the first and last row that should be attached. */
    public static RowRange attachedRowRange(float rowOffset, int rowCount,
                                             int maxAttachedRows) {
        if (rowCount <= 0 || maxAttachedRows <= 0) {
            return RowRange.EMPTY;
        }
        int count = Math.min(rowCount, maxAttachedRows);
        float clampedOffset = clampRowOffset(rowOffset, rowCount);
        int focus = clamp(Math.round(clampedOffset), 0, rowCount - 1);
        int before = (count - 1) / 2;
        int first = focus - before;
        int last = first + count - 1;

        if (first < 0) {
            last += -first;
            first = 0;
        }
        if (last >= rowCount) {
            int shift = last - rowCount + 1;
            first -= shift;
            last -= shift;
        }

        first = Math.max(0, first);
        last = Math.min(rowCount - 1, last);
        if (last < first) {
            return RowRange.EMPTY;
        }
        return new RowRange(first, last);
    }

    private static float projectDistance(float distance, float nearPitch,
                                         float expandedOuterHeight) {
        float safeDistance = finiteOrZero(distance);
        if (safeDistance < 0f) {
            // Keep upper rows at the established full pitch so their exit edge
            // remains stable while the lower stack folds into compact strips.
            return safeDistance * nearPitch;
        }
        float near = isPositiveFinite(nearPitch) ? nearPitch : positiveOrZero(expandedOuterHeight);
        float compact = compactOuterPitch(positiveOrZero(expandedOuterHeight));
        if (!(near > 0f)) {
            return 0f;
        }
        float transitionLength = PITCH_TRANSITION_END_DISTANCE
                - PITCH_TRANSITION_START_DISTANCE;
        float beyond = safeDistance - PITCH_TRANSITION_START_DISTANCE;
        if (safeDistance <= PITCH_TRANSITION_START_DISTANCE) {
            return safeDistance * near;
        }
        float transitionDistance = Math.min(beyond, transitionLength);
        float t = transitionDistance / transitionLength;

        // Integral of smoothStep(t)=3t^2-2t^3 is t^3 - 0.5t^4.
        float smoothIntegral = t * t * t - 0.5f * t * t * t * t;
        float projected = near * PITCH_TRANSITION_START_DISTANCE
                + near * transitionDistance
                + (compact - near) * transitionLength * smoothIntegral;
        if (beyond > transitionLength) {
            projected += compact * (beyond - transitionLength);
        }
        return projected + compactClearanceOffset(safeDistance, expandedOuterHeight);
    }

    private static float compactClearanceOffset(float distance, float expandedOuterHeight) {
        float length = COMPACT_CLEARANCE_END_DISTANCE - COMPACT_CLEARANCE_START_DISTANCE;
        float t = clamp((distance - COMPACT_CLEARANCE_START_DISTANCE) / length, 0f, 1f);
        // Quintic smootherstep keeps position, pitch and pitch velocity continuous.
        float blend = t * t * t * (10f + t * (-15f + 6f * t));
        return clearanceAmplitude(expandedOuterHeight) * blend;
    }

    private static float compactClearanceSlope(float distance, float expandedOuterHeight) {
        float length = COMPACT_CLEARANCE_END_DISTANCE - COMPACT_CLEARANCE_START_DISTANCE;
        float t = clamp((distance - COMPACT_CLEARANCE_START_DISTANCE) / length, 0f, 1f);
        float oneMinusT = 1f - t;
        return clearanceAmplitude(expandedOuterHeight)
                * 30f * t * t * oneMinusT * oneMinusT / length;
    }

    private static float clearanceAmplitude(float expandedOuterHeight) {
        return expandedOuterHeight * COMPACT_CLEARANCE_DP / EXPANDED_OUTER_HEIGHT_DP;
    }

    private static float nearbyPitch(float requestedPitch, float expandedOuterHeight) {
        float requested = isPositiveFinite(requestedPitch)
                ? requestedPitch : expandedOuterHeight;
        float safeExpanded = positiveOrZero(expandedOuterHeight);
        if (!(safeExpanded > 0f)) {
            return Math.max(0f, requested);
        }
        // Center rows have at least their expanded outer height between centers;
        // default margins therefore meet without wiping across one another.
        return Math.max(safeExpanded, requested);
    }

    private static float compactOuterPitch(float expandedOuterHeight) {
        if (!isPositiveFinite(expandedOuterHeight)) {
            return 0f;
        }
        return expandedOuterHeight * COMPACT_OUTER_HEIGHT_DP / EXPANDED_OUTER_HEIGHT_DP;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float smoothStep(float value) {
        float t = clamp(value, 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    private static float lerp(float start, float end, float amount) {
        return start + (end - start) * clamp(amount, 0f, 1f);
    }

    private static float safeDistance(int row, float rowOffset) {
        return finiteOrZero(row - finiteOrZero(rowOffset));
    }

    private static float positiveOrZero(float value) {
        return isPositiveFinite(value) ? value : 0f;
    }

    private static float finiteOrZero(float value) {
        return isFinite(value) ? value : 0f;
    }

    private static boolean isPositiveFinite(float value) {
        return value > 0f && isFinite(value);
    }

    private static boolean isFinite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    /** Small sentinel holder to avoid coupling the geometry to a manager. */
    private static final class RecyclerRow {
        private static final int NONE = -1;

        private RecyclerRow() {
        }
    }

    /** Immutable row range used by the layout manager and JVM tests. */
    public static final class RowRange {
        public static final RowRange EMPTY = new RowRange(-1, -1);

        public final int first;
        public final int last;

        public RowRange(int first, int last) {
            this.first = first;
            this.last = last;
        }

        public int size() {
            return first < 0 || last < first ? 0 : last - first + 1;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof RowRange)) {
                return false;
            }
            RowRange that = (RowRange) other;
            return first == that.first && last == that.last;
        }

        @Override
        public int hashCode() {
            return 31 * first + last;
        }

        @Override
        public String toString() {
            return "RowRange{" + first + ".." + last + "}";
        }
    }

    /** Immutable visual values applied to one row of cards. */
    public static final class VisualState {
        public final float scale;
        public final float scaleY;
        public final float alpha;
        public final float rotationX;
        public final float translationZ;
        public final boolean shouldBlur;
        public final float rootHeightFraction;
        public final float outerHeightFraction;
        public final float fullContentAlpha;
        public final float compactContentAlpha;

        public VisualState(float scale, float alpha, float rotationX,
                           float translationZ, boolean shouldBlur) {
            this(scale, scale, alpha, rotationX, translationZ, shouldBlur,
                    1f, 1f, 1f, 0f);
        }

        public VisualState(float scale, float scaleY, float alpha, float rotationX,
                           float translationZ, boolean shouldBlur) {
            this(scale, scaleY, alpha, rotationX, translationZ, shouldBlur,
                    1f, 1f, 1f, 0f);
        }

        public VisualState(float scale, float scaleY, float alpha, float rotationX,
                           float translationZ, boolean shouldBlur,
                           float rootHeightFraction, float outerHeightFraction,
                           float fullContentAlpha, float compactContentAlpha) {
            this.scale = scale;
            this.scaleY = scaleY;
            this.alpha = alpha;
            this.rotationX = rotationX;
            this.translationZ = translationZ;
            this.shouldBlur = shouldBlur;
            this.rootHeightFraction = rootHeightFraction;
            this.outerHeightFraction = outerHeightFraction;
            this.fullContentAlpha = fullContentAlpha;
            this.compactContentAlpha = compactContentAlpha;
        }
    }
}
