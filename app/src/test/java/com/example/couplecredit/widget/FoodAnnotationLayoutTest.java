package com.example.couplecredit.widget;

import com.example.couplecredit.api.FoodVisionModels;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class FoodAnnotationLayoutTest {
    @Test public void labelsStayInsideAndNeverOverlapAcrossAspectRatiosAndCrowding() {
        for (float width : new float[]{280, 360, 720}) {
            for (float[] image : new float[][]{{1024, 692}, {768, 1365}, {1024, 200}}) {
                for (int count = 0; count <= 8; count++) {
                    List<String> ids = new ArrayList<>();
                    for (int index = 0; index < count; index++) ids.add("item" + index);
                    FoodAnnotationLayout.Result result = FoodAnnotationLayout.layout(
                            width, image[0], image[1], ids, 1);
                    assertTrue(result.labels.size() <= FoodAnnotationLayout.MAX_LABELS);
                    assertInside(result.photo, width, result.height);
                    for (int index = 0; index < result.labels.size(); index++) {
                        FoodAnnotationLayout.Rect a = result.labels.get(index).bounds;
                        assertInside(a, width, result.height);
                        for (int other = index + 1; other < result.labels.size(); other++) {
                            assertFalse(a.overlaps(result.labels.get(other).bounds));
                        }
                    }
                }
            }
        }
    }

    @Test public void normalizedAnchorsMapToTheActualFittedPhotoNotTheViewBounds() {
        FoodAnnotationLayout.Result result = FoodAnnotationLayout.layout(
                360, 768, 1365, Arrays.asList("egg"), 1);
        FoodAnnotationLayout.Point topLeft = FoodAnnotationLayout.toPhotoPoint(result.photo, 0, 0);
        FoodAnnotationLayout.Point bottomRight = FoodAnnotationLayout.toPhotoPoint(result.photo, 1, 1);
        assertEquals(result.photo.left, topLeft.x, 0.001);
        assertEquals(result.photo.top, topLeft.y, 0.001);
        assertEquals(result.photo.right, bottomRight.x, 0.001);
        assertEquals(result.photo.bottom, bottomRight.y, 0.001);
        assertTrue(result.photo.left > 0); // portrait letterboxing must not distort the anchor
    }

    @Test public void contourHitTestingDoesNotFallBackToPromptRectangle() {
        List<FoodVisionModels.VisualPoint> triangle = Arrays.asList(
                new FoodVisionModels.VisualPoint(0.1f, 0.1f),
                new FoodVisionModels.VisualPoint(0.8f, 0.1f),
                new FoodVisionModels.VisualPoint(0.1f, 0.8f));
        assertTrue(FoodAnnotationLayout.pointInPolygon(0.2f, 0.2f, triangle));
        assertFalse(FoodAnnotationLayout.pointInPolygon(0.7f, 0.7f, triangle));
        assertFalse(FoodAnnotationLayout.pointInPolygon(0.2f, 0.2f, new ArrayList<>()));
    }

    @Test public void anchoredLabelsFloatInsideTheStageWithoutOverlapsAcrossPhotoShapes() {
        for (float width : new float[]{280, 360, 720}) {
            for (float[] image : new float[][]{{1024, 692}, {768, 1365}, {1024, 200}}) {
                List<FoodAnnotationLayout.LabelSpec> specs = Arrays.asList(
                        spec("a", 0.12f, 0.22f), spec("b", 0.85f, 0.28f),
                        spec("c", 0.18f, 0.78f), spec("d", 0.82f, 0.72f));
                FoodAnnotationLayout.Result result = FoodAnnotationLayout.layoutAnchored(
                        width, image[0], image[1], specs, new ArrayList<>(), 1, 56);
                assertEquals(4, result.labels.size());
                for (int index = 0; index < result.labels.size(); index++) {
                    FoodAnnotationLayout.Label label = result.labels.get(index);
                    assertEquals(specs.get(index).itemId, label.itemId);
                    assertInside(label.bounds, width, result.height);
                    FoodAnnotationLayout.Point expected = FoodAnnotationLayout.toPhotoPoint(
                            result.photo, specs.get(index).anchorX, specs.get(index).anchorY);
                    assertEquals(expected.x, label.anchor.x, 0.001);
                    assertEquals(expected.y, label.anchor.y, 0.001);
                    for (int other = index + 1; other < result.labels.size(); other++) {
                        assertFalse(label.bounds.overlaps(result.labels.get(other).bounds));
                    }
                }
            }
        }
    }

    @Test public void floatingLabelPrefersNotToCoverTheFoodItDescribes() {
        FoodAnnotationLayout.LabelSpec spec = spec("rice", 0.55f, 0.5f);
        FoodAnnotationLayout.Rect obstacle = new FoodAnnotationLayout.Rect(0.5f, 0.35f, 0.6f, 0.65f);
        FoodAnnotationLayout.Result result = FoodAnnotationLayout.layoutAnchored(
                360, 1024, 692, Arrays.asList(spec), Arrays.asList(obstacle), 1, 56);
        assertEquals(1, result.labels.size());
        assertTrue(result.labels.get(0).floating);
        FoodAnnotationLayout.Point topLeft = FoodAnnotationLayout.toPhotoPoint(result.photo, 0.5f, 0.35f);
        FoodAnnotationLayout.Point bottomRight = FoodAnnotationLayout.toPhotoPoint(result.photo, 0.6f, 0.65f);
        FoodAnnotationLayout.Rect photoObstacle = new FoodAnnotationLayout.Rect(
                topLeft.x, topLeft.y, bottomRight.x, bottomRight.y);
        assertFalse(result.labels.get(0).bounds.overlaps(photoObstacle));
    }

    @Test public void breakfastRevision2ProtectsHiddenAnchorsAndEveryFoodBox() {
        float density = 2.625f;
        String[] ids = {"egg", "salad", "cheese", "bread", "juice"};
        float[][] anchorValues = {{0.4498f, 0.81916f}, {0.75228f, 0.51808f},
                {0.23859f, 0.54741f}, {0.01695f, 0.20821f}, {0.7236f, 0.0958f}};
        List<FoodAnnotationLayout.Point> anchors = new ArrayList<>();
        for (float[] anchor : anchorValues) {
            anchors.add(new FoodAnnotationLayout.Point(anchor[0], anchor[1]));
        }
        List<FoodAnnotationLayout.Rect> boxes = Arrays.asList(
                new FoodAnnotationLayout.Rect(0.148f, 0.576f, 0.738f, 0.998f),
                new FoodAnnotationLayout.Rect(0.417f, 0.31f, 0.998f, 0.822f),
                new FoodAnnotationLayout.Rect(0.143f, 0.445f, 0.317f, 0.607f),
                new FoodAnnotationLayout.Rect(0, 0, 0.427f, 0.336f),
                new FoodAnnotationLayout.Rect(0.51f, 0, 0.972f, 0.268f));
        int[][] visibleFoods = {{0, 1, 2, 3}, {4, 0, 1, 2}, {0, 1, 2, 3}};
        for (int scenario = 0; scenario < visibleFoods.length; scenario++) {
            boolean largeFont = scenario == 2;
            List<FoodAnnotationLayout.LabelSpec> specs = new ArrayList<>();
            for (int food : visibleFoods[scenario]) {
                specs.add(new FoodAnnotationLayout.LabelSpec(ids[food], anchorValues[food][0],
                        anchorValues[food][1], (largeFont ? 132 : 78) * density,
                        scenario == 1 && food == 4));
            }
            FoodAnnotationLayout.Result result = FoodAnnotationLayout.layoutAnchored(
                    largeFont ? 360 * density : 1016, 768, 1024, specs, boxes, anchors,
                    density, (largeFont ? 98.3016f : 59.1516f) * density);
            assertEquals(4, result.labels.size());
            assertEveryAnchorUncovered(result, anchors);
            assertEachFoodBoxWithinBudget(result, boxes);
            if (largeFont) assertRailRoutesSafe(result, specs, 360 * density);
            for (int index = 0; index < result.labels.size(); index++) {
                if (largeFont) assertFalse(result.labels.get(index).floating);
                assertInside(result.labels.get(index).bounds, result.stage.right + 8 * density,
                        result.height);
                for (int other = index + 1; other < result.labels.size(); other++) {
                    assertFalse(result.labels.get(index).bounds.overlaps(
                            result.labels.get(other).bounds));
                }
            }
        }
    }

    @Test public void largeFontRailPreservesItemAssociationsAcrossEverySourceOrder() {
        float density = 2.625f;
        List<FoodAnnotationLayout.LabelSpec> source = Arrays.asList(
                new FoodAnnotationLayout.LabelSpec("egg", 0.4498f, 0.81916f, 132 * density),
                new FoodAnnotationLayout.LabelSpec("salad", 0.75228f, 0.51808f, 132 * density),
                new FoodAnnotationLayout.LabelSpec("cheese", 0.23859f, 0.54741f, 132 * density),
                new FoodAnnotationLayout.LabelSpec("bread", 0.01695f, 0.20821f, 132 * density));
        for (int a = 0; a < 4; a++) for (int b = 0; b < 4; b++) {
            if (a == b) continue;
            for (int c = 0; c < 4; c++) {
                if (c == a || c == b) continue;
                int remaining = 6 - a - b - c;
                List<FoodAnnotationLayout.LabelSpec> specs = Arrays.asList(
                        source.get(a), source.get(b), source.get(c), source.get(remaining));
                FoodAnnotationLayout.Result result = FoodAnnotationLayout.layoutAnchored(
                        360 * density, 768, 1024, specs,
                        Arrays.asList(new FoodAnnotationLayout.Rect(0, 0, 1, 1)),
                        density, 98.3016f * density);
                assertRailRoutesSafe(result, specs, 360 * density);
            }
        }
    }

    @Test public void impossibleSafeFloatingUsesPhotoExternalRail() {
        List<FoodAnnotationLayout.LabelSpec> specs = Arrays.asList(spec("rice", 0.5f, 0.5f));
        List<FoodAnnotationLayout.Point> anchors = Arrays.asList(
                new FoodAnnotationLayout.Point(0.5f, 0.5f),
                new FoodAnnotationLayout.Point(0.08f, 0.2f));
        List<FoodAnnotationLayout.Rect> boxes = Arrays.asList(
                new FoodAnnotationLayout.Rect(0, 0, 1, 1));
        FoodAnnotationLayout.Result result = FoodAnnotationLayout.layoutAnchored(
                280, 1024, 200, specs, boxes, anchors, 1, 160);
        assertEquals(1, result.labels.size());
        assertFalse(result.labels.get(0).floating);
        assertTrue(result.labels.get(0).bounds.top >= result.stage.bottom);
        assertEveryAnchorUncovered(result, anchors);
        assertEachFoodBoxWithinBudget(result, boxes);
    }

    @Test public void largeCalorieTypographyFallsBackToReadableSingleColumnCards() {
        List<FoodAnnotationLayout.LabelSpec> specs = Arrays.asList(
                wideSpec("a", 0.1f, 0.2f), wideSpec("b", 0.8f, 0.3f),
                wideSpec("c", 0.2f, 0.7f), wideSpec("d", 0.9f, 0.8f));
        FoodAnnotationLayout.Result result = FoodAnnotationLayout.layoutAnchored(
                360, 1024, 692, specs, new ArrayList<>(), 1, 108);
        assertEquals(4, result.labels.size());
        for (int index = 0; index < result.labels.size(); index++) {
            FoodAnnotationLayout.Label label = result.labels.get(index);
            assertEquals(specs.get(index).itemId, label.itemId);
            assertFalse(label.floating);
            assertTrue(label.bounds.right - label.bounds.left >= 260);
            assertInside(label.bounds, 360, result.height);
            for (int other = 0; other < index; other++) {
                assertFalse(label.bounds.overlaps(result.labels.get(other).bounds));
            }
        }
    }

    private static void assertRailRoutesSafe(FoodAnnotationLayout.Result result,
                                             List<FoodAnnotationLayout.LabelSpec> specs,
                                             float width) {
        assertEquals(specs.size(), result.labels.size());
        for (int index = 0; index < result.labels.size(); index++) {
            FoodAnnotationLayout.Label label = result.labels.get(index);
            FoodAnnotationLayout.LabelSpec spec = specs.get(index);
            assertEquals(spec.itemId, label.itemId);
            assertFalse(label.floating);
            assertTrue(label.leader != null);
            FoodAnnotationLayout.Cubic leader = label.leader;
            FoodAnnotationLayout.Point anchor = FoodAnnotationLayout.toPhotoPoint(
                    result.photo, spec.anchorX, spec.anchorY);
            assertEquals(anchor.x, leader.end.x, 0.001);
            assertEquals(anchor.y, leader.end.y, 0.001);
            // A cubic lies in the convex hull of these four points, so this also bounds its curve.
            for (FoodAnnotationLayout.Point point : Arrays.asList(leader.start, leader.control1,
                    leader.control2, leader.end)) {
                assertTrue(point.x >= 0 && point.x <= width);
                assertTrue(point.y >= 0 && point.y <= result.height);
            }
            assertTrue(label.bounds.contains(leader.start.x, leader.start.y));
            for (int other = 0; other < result.labels.size(); other++) {
                if (other == index) continue;
                assertFalse(FoodAnnotationLayout.leaderEntersRect(leader,
                        result.labels.get(other).bounds));
                FoodAnnotationLayout.Rect bounds = result.labels.get(other).bounds;
                // R3's true curve missed a card corner by only 0.057px, while Canvas's
                // approximating chord clipped it. Require a margin instead of a near tangent.
                assertFalse(FoodAnnotationLayout.leaderEntersRect(leader,
                        new FoodAnnotationLayout.Rect(bounds.left - 1, bounds.top - 1,
                                bounds.right + 1, bounds.bottom + 1)));
                if (other < index) assertFalse(FoodAnnotationLayout.leadersCross(leader,
                        result.labels.get(other).leader));
            }
        }
    }

    private static FoodAnnotationLayout.LabelSpec spec(String id, float x, float y) {
        return new FoodAnnotationLayout.LabelSpec(id, x, y, 92);
    }

    private static FoodAnnotationLayout.LabelSpec wideSpec(String id, float x, float y) {
        return new FoodAnnotationLayout.LabelSpec(id, x, y, 260);
    }

    private static void assertEveryAnchorUncovered(FoodAnnotationLayout.Result result,
                                                   List<FoodAnnotationLayout.Point> anchors) {
        for (FoodAnnotationLayout.Point normalized : anchors) {
            FoodAnnotationLayout.Point anchor = FoodAnnotationLayout.toPhotoPoint(
                    result.photo, normalized.x, normalized.y);
            for (FoodAnnotationLayout.Label label : result.labels) {
                assertFalse(label.bounds.contains(anchor.x, anchor.y));
            }
        }
    }

    private static void assertEachFoodBoxWithinBudget(FoodAnnotationLayout.Result result,
                                                      List<FoodAnnotationLayout.Rect> boxes) {
        for (FoodAnnotationLayout.Rect normalized : boxes) {
            FoodAnnotationLayout.Point topLeft = FoodAnnotationLayout.toPhotoPoint(
                    result.photo, normalized.left, normalized.top);
            FoodAnnotationLayout.Point bottomRight = FoodAnnotationLayout.toPhotoPoint(
                    result.photo, normalized.right, normalized.bottom);
            FoodAnnotationLayout.Rect box = new FoodAnnotationLayout.Rect(
                    topLeft.x, topLeft.y, bottomRight.x, bottomRight.y);
            float covered = 0;
            for (FoodAnnotationLayout.Label label : result.labels) {
                covered += intersectionArea(label.bounds, box);
            }
            float boxArea = (box.right - box.left) * (box.bottom - box.top);
            assertTrue(covered / Math.max(1, boxArea) <= 0.0801f);
        }
    }

    private static float intersectionArea(FoodAnnotationLayout.Rect a,
                                          FoodAnnotationLayout.Rect b) {
        float width = Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left));
        float height = Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
        return width * height;
    }

    private static void assertInside(FoodAnnotationLayout.Rect rect, float width, float height) {
        assertTrue(rect.left >= 0);
        assertTrue(rect.top >= 0);
        assertTrue(rect.right <= width + 0.001);
        assertTrue(rect.bottom <= height + 0.001);
        assertTrue(rect.right > rect.left);
        assertTrue(rect.bottom > rect.top);
    }
}
