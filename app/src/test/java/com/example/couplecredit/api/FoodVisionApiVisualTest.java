package com.example.couplecredit.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class FoodVisionApiVisualTest {
    @Test public void analysisParsesVisualSummaryStableIdAndMask() {
        String json = "{\"ok\":true,\"data\":{\"source\":\"image\",\"degraded\":false,"
                + "\"visual\":{\"status\":\"ready\",\"elapsedMs\":12.5},"
                + "\"items\":[{\"itemId\":\"0123456789abcdef\",\"name\":\"米饭\",\"grams\":200,\"kcal\":232,"
                + "\"visual\":{\"status\":\"ready\",\"anchor\":{\"x\":0.3,\"y\":0.4},"
                + "\"contours\":[[{\"x\":0.1,\"y\":0.1},{\"x\":0.6,\"y\":0.1},{\"x\":0.3,\"y\":0.7}]],"
                + "\"cutoutUrl\":\"/uploads/mealv_0011223344556677_0123456789abcdef.png\",\"imageWidth\":1024,\"imageHeight\":768}}]}}";
        AtomicReference<FoodVisionModels.AnalysisResult> result = new AtomicReference<>();
        AtomicReference<ApiError> error = new AtomicReference<>();
        FoodVisionModels.AnalysisResult parsed = FoodVisionApiClient.parseAnalysis(json,
                new FoodVisionApiClient.AnalyzeCallback() {
                    @Override public void onSuccess(FoodVisionModels.AnalysisResult value) { result.set(value); }
                    @Override public void onError(ApiError value) { error.set(value); }
                });
        assertNotNull(parsed);
        assertNull(error.get());
        assertEquals("ready", parsed.visual.status);
        assertEquals(12.5, parsed.visual.elapsedMs, 0.001);
        assertEquals("0123456789abcdef", parsed.items.get(0).itemId);
        assertEquals(0.3f, parsed.items.get(0).visual.anchor.x, 0.001);
        assertEquals(232, parsed.items.get(0).baseKcal.intValue());
    }

    @Test public void malformedOptionalVisualDoesNotDiscardOrdinaryFood() {
        JsonObject node = JsonParser.parseString("{\"itemId\":\"0123456789abcdef\",\"name\":\"米饭\","
                + "\"grams\":200,\"kcal\":232,\"visual\":{\"status\":\"ready\",\"contours\":\"bad\"}}")
                .getAsJsonObject();
        FoodVisionModels.AnalysisItem item = FoodVisionApiClient.readItem(node);
        assertEquals("米饭", item.label());
        assertEquals(232, item.kcal.intValue());
        assertEquals("0123456789abcdef", item.itemId);
        assertNull(item.visual);
    }

    @Test public void missingIdIsGeneratedOnceForLegacyDrafts() {
        JsonObject node = JsonParser.parseString("{\"name\":\"米饭\",\"grams\":200,\"kcal\":232}").getAsJsonObject();
        FoodVisionModels.AnalysisItem item = FoodVisionApiClient.readItem(node);
        assertTrue(item.itemId.matches("[a-f0-9]{16}"));
        assertEquals(item.itemId, item.ensureItemId());
    }

    @Test public void analysisRecordAndHistoryKeepComponentPortionCoverageAndSources() {
        String json = "{\"ok\":true,\"data\":{\"source\":\"image\","
                + "\"totals\":{\"calories\":120,\"protein\":null,\"fat\":0,\"carb\":5,"
                + "\"nutritionCoverage\":{\"calories\":\"partial\",\"protein\":\"unknown\",\"fat\":\"complete\",\"carb\":\"partial\"}},"
                + "\"items\":[{\"name\":\"捞饭\",\"grams\":100,\"kcal\":120,\"protein\":null,\"fat\":0,\"carb\":5,"
                + "\"componentCoverage\":\"partial\",\"nutritionSource\":\"components\","
                + "\"nutritionSources\":{\"calories\":\"components\",\"protein\":null,\"fat\":\"components\",\"carb\":\"components\"},"
                + "\"nutritionCoverage\":{\"calories\":\"partial\",\"protein\":\"unknown\",\"fat\":\"complete\",\"carb\":\"partial\"},"
                + "\"nutritionWarnings\":[\"energy_macro_mismatch\"],"
                + "\"portion\":{\"basis\":\"cooked_edible_weight\",\"confidence\":0.6,\"rangeGrams\":[80,120],\"source\":\"visual_estimate\",\"notes\":\"估计\"},"
                + "\"components\":[{\"name\":\"米饭\",\"grams\":75,\"basis\":\"visible\",\"confidence\":0.9,"
                + "\"foodId\":7,\"kcal\":100,\"protein\":null,\"fat\":0,\"carb\":5,\"nutritionSource\":\"verified_database\","
                + "\"nutritionSources\":{\"calories\":\"verified_database\"},"
                + "\"nutritionCoverage\":{\"calories\":\"complete\",\"protein\":\"unknown\",\"fat\":\"complete\",\"carb\":\"complete\"},"
                + "\"nutritionWarnings\":[\"energy_macro_mismatch\"]},"
                + "{\"name\":\"海肠\",\"grams\":25,\"basis\":\"inferred\",\"kcal\":null}]}]}}";
        FoodVisionModels.AnalysisResult result = FoodVisionApiClient.parseAnalysis(json,
                new FoodVisionApiClient.AnalyzeCallback() {
                    @Override public void onSuccess(FoodVisionModels.AnalysisResult value) { }
                    @Override public void onError(ApiError value) { fail("unexpected parse error"); }
                });
        assertNotNull(result);
        assertNull(result.totals.protein);
        assertEquals("partial", result.totals.nutritionCoverage.calories);
        FoodVisionModels.AnalysisItem item = result.items.get(0);
        assertEquals("partial", item.componentCoverage);
        assertEquals("inferred", item.components.get(1).basis);
        assertEquals("unknown", item.components.get(0).nutritionCoverage.protein);
        assertTrue(FoodVisionModels.detailText(item).contains("估计食材（部分）"));
        assertTrue(FoodVisionModels.detailText(item).contains("可见"));
        assertTrue(FoodVisionModels.detailText(item).contains("推测"));
        assertTrue(FoodVisionModels.detailText(item).contains("已校验营养库"));
        FoodVisionModels.RecordDraft draft = new FoodVisionModels.RecordDraft();
        draft.items.add(item);
        JsonObject serialized = FoodVisionApiClient.buildRecordBody(draft)
                .getAsJsonArray("items").get(0).getAsJsonObject();
        assertTrue(serialized.get("protein").isJsonNull());
        assertEquals(0, serialized.get("fat").getAsInt());
        assertTrue(serialized.getAsJsonArray("components").get(1).getAsJsonObject().get("kcal").isJsonNull());
        AuthApiModels.MealRecordItem history = new Gson().fromJson(serialized, AuthApiModels.MealRecordItem.class);
        assertEquals("partial", history.nutritionCoverage.calories);
        assertNull(history.protein);
        assertEquals(Double.valueOf(0), history.fat);
        assertEquals("cooked_edible_weight", history.portion.basis);
        assertEquals(120.0, history.portion.rangeGrams[1], 0.001);
        assertEquals("verified_database", history.components.get(0).nutritionSources.calories);
        assertEquals("energy_macro_mismatch", history.components.get(0).nutritionWarnings.get(0));
        assertEquals("energy_macro_mismatch", history.nutritionWarnings.get(0));
        assertEquals("inferred", history.components.get(1).basis);
    }

    @Test public void nullCaloriePayloadAndLegacyHistoryDoNotInventValues() {
        FoodVisionModels.AnalysisItem item = FoodVisionApiClient.readItem(
                JsonParser.parseString("{\"name\":\"未知\",\"grams\":100,\"kcal\":null}").getAsJsonObject());
        FoodVisionModels.RecordDraft draft = new FoodVisionModels.RecordDraft();
        draft.items.add(item);
        JsonObject saved = FoodVisionApiClient.buildRecordBody(draft).getAsJsonArray("items").get(0).getAsJsonObject();
        assertTrue(saved.get("kcal").isJsonNull());
        AuthApiModels.MealRecord legacy = new Gson().fromJson(
                "{\"title\":\"旧餐\",\"calories\":0,\"proteinG\":null,\"fatG\":0,\"carbG\":null,"
                        + "\"items\":[{\"name\":\"旧食物\",\"grams\":100,\"kcal\":0}]}",
                AuthApiModels.MealRecord.class);
        assertNull(legacy.proteinG);
        assertEquals(Double.valueOf(0), legacy.fatG);
        assertEquals(0, legacy.calories, 0);
        assertNull(legacy.nutritionCoverage);
        assertNull(legacy.items.get(0).components);
        assertEquals(Double.valueOf(0), legacy.items.get(0).kcal);
    }
}
