package com.example.couplecredit.api;

import com.google.gson.Gson;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class FoodVisualModelsTest {
    @Test public void renameAndRescaleKeepVisualAssociation() {
        FoodVisionModels.AnalysisItem item = readyItem("0123456789abcdef", "米饭");
        String id = item.ensureItemId();
        item.rename("糙米饭");
        assertTrue(item.rescale(400));
        assertEquals(id, item.itemId);
        assertEquals("ready", item.visual.status);
        assertEquals(0.3f, item.visual.anchor.x, 0.001);
        assertEquals(464, Math.round(item.kcal));
    }

    @Test public void replacingFoodClearsOldMaskButKeepsSlotId() {
        FoodVisionModels.AnalysisItem item = readyItem("0123456789abcdef", "米饭");
        String id = item.ensureItemId();
        FoodVisionModels.NutritionOption egg = new FoodVisionModels.NutritionOption();
        egg.name = "鸡蛋";
        egg.caloriesPer100g = 144.0;
        egg.verified = true;
        item.replaceWith(egg, 100);
        assertEquals(id, item.itemId);
        assertNull(item.visual);
    }

    @Test public void snapshotAndCopyDeeplyRestoreVisualWithoutBitmapBytes() {
        FoodVisionModels.AnalysisItem item = readyItem("0123456789abcdef", "米饭");
        item.ensureItemId();
        FoodVisionModels.AnalysisItem restored = FoodVisionModels.AnalysisItem.restore(item.snapshotForRestore());
        assertEquals(item.itemId, restored.itemId);
        assertEquals(item.visual.cutoutUrl, restored.visual.cutoutUrl);
        assertEquals(item.visual.anchor.x, restored.visual.anchor.x, 0.001);
        assertNotSame(item.visual.contours.get(0), restored.visual.contours.get(0));
        restored.visual.anchor.x = 0.9f;
        restored.visual.contours.get(0).get(0).x = 0.9f;
        assertEquals(0.3f, item.visual.anchor.x, 0.001);
        assertEquals(0.1f, item.visual.contours.get(0).get(0).x, 0.001);
        FoodVisionModels.AnalysisItem copy = item.copy();
        assertNotSame(item.visual, copy.visual);
        assertEquals(item.itemId, copy.itemId);
    }

    @Test public void reorderDoesNotReassignVisualsByPosition() {
        FoodVisionModels.AnalysisItem rice = readyItem("0123456789abcdef", "米饭");
        FoodVisionModels.AnalysisItem chicken = readyItem("fedcba9876543210", "鸡翅");
        rice.ensureItemId();
        chicken.ensureItemId();
        chicken.visual.anchor = new FoodVisionModels.VisualPoint(0.8f, 0.2f);
        List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
        items.add(rice);
        items.add(chicken);
        Collections.swap(items, 0, 1);
        assertEquals("0123456789abcdef", items.get(1).itemId);
        assertEquals(0.3f, items.get(1).visual.anchor.x, 0.001);
        assertEquals("fedcba9876543210", items.get(0).itemId);
        assertEquals(0.8f, items.get(0).visual.anchor.x, 0.001);
    }

    @Test public void generatedIdsAreValidAndStable() {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        String id = item.ensureItemId();
        assertTrue(id.matches("[a-f0-9]{16}"));
        assertEquals(id, item.ensureItemId());
        item.itemId = "invalid";
        String replacement = item.ensureItemId();
        assertTrue(replacement.matches("[a-f0-9]{16}"));
        assertNotEquals(id, replacement);
    }

    @Test public void mealRecordGsonKeepsStableVisualAndLegacyItemsStayNullable() {
        String id = "0123456789abcdef";
        String json = "{\"itemId\":\"" + id + "\",\"name\":\"米饭\",\"grams\":200,\"kcal\":0,"
                + "\"visual\":{\"status\":\"ready\",\"anchor\":{\"x\":0.3,\"y\":0.4},"
                + "\"cutoutUrl\":\"/uploads/mealv_0011223344556677_" + id + ".png\","
                + "\"contours\":[[{\"x\":0.1,\"y\":0.1},{\"x\":0.6,\"y\":0.1},{\"x\":0.3,\"y\":0.7}]]}}";
        AuthApiModels.MealRecordItem item = new Gson().fromJson(json, AuthApiModels.MealRecordItem.class);
        assertEquals(id, item.itemId);
        assertEquals(Double.valueOf(0), item.kcal);
        assertEquals("ready", item.visual.status);
        assertEquals(0.3f, item.visual.anchor.x, 0.001);
        assertEquals(1, item.visual.contours.size());

        AuthApiModels.MealRecordItem legacy = new Gson().fromJson(
                "{\"name\":\"旧记录\",\"grams\":100}", AuthApiModels.MealRecordItem.class);
        assertNull(legacy.itemId);
        assertNull(legacy.visual);
        assertEquals("旧记录", legacy.name);
    }

    private static FoodVisionModels.AnalysisItem readyItem(String id, String name) {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        item.itemId = id;
        item.name = name;
        item.grams = 200;
        item.kcal = 232.0;
        item.rebase();
        FoodVisionModels.VisualInfo visual = new FoodVisionModels.VisualInfo();
        visual.status = "ready";
        visual.source = "efficientsam_ti";
        visual.anchor = new FoodVisionModels.VisualPoint(0.3f, 0.4f);
        visual.cutoutUrl = "/uploads/mealv_0011223344556677_" + id + ".png";
        List<FoodVisionModels.VisualPoint> polygon = new ArrayList<>();
        polygon.add(new FoodVisionModels.VisualPoint(0.1f, 0.1f));
        polygon.add(new FoodVisionModels.VisualPoint(0.6f, 0.1f));
        polygon.add(new FoodVisionModels.VisualPoint(0.3f, 0.7f));
        visual.contours.add(polygon);
        visual.imageWidth = 1024;
        visual.imageHeight = 768;
        item.visual = visual;
        return item;
    }
}
