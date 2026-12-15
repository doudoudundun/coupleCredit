package com.example.couplecredit.widget;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class MealPhotoAnnotationLayoutTest {
    private MealPhotoAnnotationLayout.Spec spec(String id, float x, float y, boolean selected) {
        return new MealPhotoAnnotationLayout.Spec(id, x, y, 94, 60,
                new float[]{Math.max(0, x - 0.09f), Math.max(0, y - 0.09f),
                        Math.min(1, x + 0.09f), Math.min(1, y + 0.09f)}, selected);
    }

    @Test public void cropFillsViewportAndMapsEveryCoordinateWithoutClamping() {
        List<MealPhotoAnnotationLayout.Spec> specs = Arrays.asList(
                spec("a", 0.4f, 0.45f, false), spec("b", 0.65f, 0.7f, false));
        for (float[] image : new float[][]{{1600, 900}, {800, 1600}, {1000, 1000}}) {
            MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                    image[0], image[1], 360, 360, 64, 1, specs);
            MealPhotoAnnotationLayout.Rect crop = result.crop.source;
            assertEquals(1f, crop.width() * image[0] / (crop.height() * image[1]), 0.0001f);
            assertTrue(crop.left >= 0 && crop.top >= 0 && crop.right <= 1 && crop.bottom <= 1);
            for (MealPhotoAnnotationLayout.Spec spec : specs) {
                MealPhotoAnnotationLayout.Point mapped = result.crop.map(spec.x, spec.y);
                MealPhotoAnnotationLayout.Point inverse = result.crop.unmap(mapped.x, mapped.y);
                assertEquals(spec.x, inverse.x, 0.00001f);
                assertEquals(spec.y, inverse.y, 0.00001f);
            }
            if (crop.left > 0) assertTrue(result.crop.map(0, 0.5f).x < 0);
            if (crop.top > 0) assertTrue(result.crop.map(0.5f, 0).y < 0);
        }
    }

    @Test public void savedBoxesProduceARealZoomAndKeepNearbyAnchorsVisible() {
        MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                1000, 1000, 360, 360, 64, 1,
                Arrays.asList(spec("a", 0.4f, 0.45f, false), spec("b", 0.6f, 0.6f, false)));
        assertTrue(result.crop.source.width() < 1);
        assertTrue(result.crop.source.contains(0.4f, 0.45f));
        assertTrue(result.crop.source.contains(0.6f, 0.6f));
        for (MealPhotoAnnotationLayout.Label label : result.labels) {
            float x = label.id.equals("a") ? 0.4f : 0.6f;
            float y = label.id.equals("a") ? 0.45f : 0.6f;
            MealPhotoAnnotationLayout.Point exact = result.crop.map(x, y);
            assertEquals(exact.x, label.anchor.x, 0.00001f);
            assertEquals(exact.y, label.anchor.y, 0.00001f);
        }
    }

    @Test public void cardsAndLinesStayInsideAvoidCentersAndNeverCross() {
        List<MealPhotoAnnotationLayout.Spec> specs = Arrays.asList(
                spec("orange", 0.73f, 0.4f, false),
                spec("cyan", 0.5f, 0.7f, false),
                spec("green", 0.23f, 0.47f, false));
        for (float[] card : new float[][]{{94, 60}, {150, 102}}) {
            List<MealPhotoAnnotationLayout.Spec> sized = Arrays.asList(
                    new MealPhotoAnnotationLayout.Spec("orange", .73f, .4f, card[0], card[1], specs.get(0).box, false),
                    new MealPhotoAnnotationLayout.Spec("cyan", .5f, .7f, card[0], card[1], specs.get(1).box, false),
                    new MealPhotoAnnotationLayout.Spec("green", .23f, .47f, card[0], card[1], specs.get(2).box, false));
            MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                    1000, 1000, 360, 360, 64, 1, sized);
            assertTrue(result.labels.size() >= 1);
            if (card[0] == 94) assertEquals(3, result.labels.size());
            for (int i = 0; i < result.labels.size(); i++) {
                MealPhotoAnnotationLayout.Label a = result.labels.get(i);
                assertTrue(a.bounds.left >= 0 && a.bounds.right <= 360);
                assertTrue(a.bounds.top >= 64 && a.bounds.bottom <= 360);
                assertTrue(a.anchor.x >= 0 && a.anchor.x <= 360 && a.anchor.y >= 64 && a.anchor.y <= 360);
                for (MealPhotoAnnotationLayout.Spec food : sized) {
                    MealPhotoAnnotationLayout.Point center = result.crop.map(food.x, food.y);
                    assertFalse(a.bounds.contains(center.x, center.y));
                    if (!food.id.equals(a.id)) assertTrue(distanceToSegment(center, a.lineStart, a.anchor) >= 7.99f);
                }
                for (int j = i + 1; j < result.labels.size(); j++) {
                    MealPhotoAnnotationLayout.Label b = result.labels.get(j);
                    assertFalse(a.bounds.overlaps(b.bounds));
                    assertFalse(MealPhotoAnnotationLayout.intersect(a.lineStart, a.anchor, b.lineStart, b.anchor));
                }
            }
        }
    }

    @Test public void selectionKeepsItsOwnIdAndColorsStayStableAcrossReordering() {
        MealPhotoAnnotationLayout.ColorRegistry colors = new MealPhotoAnnotationLayout.ColorRegistry();
        int a = colors.colorFor("a"), b = colors.colorFor("b"), c = colors.colorFor("c");
        assertNotEquals(a, b); assertNotEquals(a, c); assertNotEquals(b, c);
        assertEquals(c, colors.colorFor("c"));
        assertEquals(a, colors.colorFor("a"));
        assertEquals(b, colors.colorFor("b"));
        List<MealPhotoAnnotationLayout.Spec> many = Arrays.asList(
                spec("a", .2f, .4f, false), spec("b", .4f, .55f, false),
                spec("c", .6f, .7f, false), spec("d", .78f, .5f, false),
                spec("selected", .5f, .85f, true));
        MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                1000, 1000, 360, 360, 64, 1, many);
        assertTrue(result.labels.size() <= 4);
        boolean found = false;
        for (MealPhotoAnnotationLayout.Label label : result.labels) if (label.id.equals("selected")) {
            found = true;
            MealPhotoAnnotationLayout.Point point = result.crop.map(.5f, .85f);
            assertEquals(point.x, label.anchor.x, .0001f);
            assertEquals(point.y, label.anchor.y, .0001f);
        }
        assertTrue(found);
    }

    @Test public void hiddenHeaderAnchorIsNotRelocatedIntoThePicture() {
        MealPhotoAnnotationLayout.Spec top = spec("top", 0.5f, 0, true);
        MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                1000, 1000, 360, 360, 64, 1, Arrays.asList(top));
        assertEquals(0, result.labels.size());
        assertEquals(0, result.crop.map(.5f, 0).y, .001f);
    }

    @Test public void selectionIsBroughtIntoCropWhenAllAnchorsCannotFit() {
        MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                2000, 1000, 360, 360, 64, 1, Arrays.asList(
                        spec("left", .15f, .55f, false), spec("selected", .85f, .55f, true)));
        MealPhotoAnnotationLayout.Point point = result.crop.map(.85f, .55f);
        assertTrue(point.x >= 7 && point.x <= 353 && point.y >= 71 && point.y <= 353);
        assertTrue(result.labels.stream().anyMatch(label -> label.id.equals("selected")));
        assertTrue(result.crop.map(.15f, .55f).x < 0); // no fabricated edge coordinate
    }

    @Test public void togglingLabelEligibilityDoesNotChangeTheImageCrop() {
        MealPhotoAnnotationLayout.Spec enabled = spec("a", .45f, .6f, true);
        MealPhotoAnnotationLayout.Spec disabled = new MealPhotoAnnotationLayout.Spec(
                "a", .45f, .6f, enabled.width, enabled.height, enabled.box, true, false);
        MealPhotoAnnotationLayout.Result photo = MealPhotoAnnotationLayout.layout(
                1000, 800, 360, 400, 150, 1, Arrays.asList(enabled));
        MealPhotoAnnotationLayout.Result noMask = MealPhotoAnnotationLayout.layout(
                1000, 800, 360, 400, 150, 1, Arrays.asList(disabled));
        assertEquals(photo.crop.source.left, noMask.crop.source.left, .00001f);
        assertEquals(photo.crop.source.top, noMask.crop.source.top, .00001f);
        assertEquals(photo.crop.source.right, noMask.crop.source.right, .00001f);
        assertEquals(photo.crop.source.bottom, noMask.crop.source.bottom, .00001f);
        assertTrue(noMask.labels.isEmpty());
        for (MealPhotoAnnotationLayout.Label label : photo.labels) assertTrue(label.bounds.top >= 150);
    }

    @Test public void realThreeFoodFontTwoMetricsFitBelowTheHeaderAtTheScaledHeroHeight() {
        // Native font-2 evidence: 1080px wide at density 3, 302.8125px-high cards and a 450px
        // measured header exclusion. The hero must actually measure 520dp (1560px), not 400dp.
        String[] ids = {"c5325f13c46862d9", "21e7d94af1e54e15", "c5b03b0f2c6733b7"};
        for (String selected : new String[]{null, ids[0], ids[1], ids[2]}) {
            List<MealPhotoAnnotationLayout.Spec> foods = Arrays.asList(
                    new MealPhotoAnnotationLayout.Spec(ids[0], .61975f, .31983f, 379, 302.8125f,
                            new float[]{.528f, .185f, .767f, .632f}, ids[0].equals(selected)),
                    new MealPhotoAnnotationLayout.Spec(ids[1], .48387f, .63531f, 379, 302.8125f,
                            new float[]{.305f, .457f, .658f, .82f}, ids[1].equals(selected)),
                    new MealPhotoAnnotationLayout.Spec(ids[2], .33138f, .3835f, 342, 302.8125f,
                            new float[]{.252f, .143f, .545f, .595f}, ids[2].equals(selected)));
            MealPhotoAnnotationLayout.Result result = MealPhotoAnnotationLayout.layout(
                    1515, 1024, 1080, 1560, 450, 3, foods);
            assertEquals("All three real foods need complete labels at font 2", 3, result.labels.size());
            for (MealPhotoAnnotationLayout.Label label : result.labels) {
                MealPhotoAnnotationLayout.Spec food = foods.stream().filter(value -> value.id.equals(label.id))
                        .findFirst().get();
                MealPhotoAnnotationLayout.Point mapped = result.crop.map(food.x, food.y);
                assertEquals(mapped.x, label.anchor.x, .0001f);
                assertEquals(mapped.y, label.anchor.y, .0001f);
                assertTrue(label.bounds.left >= 0 && label.bounds.right <= 1080);
                assertTrue("Complete cards avoid the real header", label.bounds.top >= 450);
                assertTrue("Cards stop before the summary begins", label.bounds.bottom <= 1560);
            }
        }
    }

    private float distanceToSegment(MealPhotoAnnotationLayout.Point p,
                                    MealPhotoAnnotationLayout.Point a, MealPhotoAnnotationLayout.Point b) {
        float dx = b.x - a.x, dy = b.y - a.y;
        float t = ((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy);
        t = Math.max(0, Math.min(1, t));
        return (float) Math.hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy));
    }
}
