package com.example.couplecredit.api;

import org.junit.Test;
import com.google.gson.Gson;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotSame;

/**
 * 确认页编辑的数值口径：
 * 改份量必须以「识别原始克数」为基准做等比换算，反复修改不能累积误差；
 * kcal 缺省不能被当成 0 参与汇总。
 */
public class FoodVisionModelsTest {

    private static FoodVisionModels.AnalysisItem item(double grams, Double kcal, Double protein) {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        item.name = "鸡蛋";
        item.grams = grams;
        item.kcal = kcal;
        item.protein = protein;
        item.rebase();
        return item;
    }

    @Test
    public void rescaleAlwaysUsesOriginalGramsAsBase() {
        FoodVisionModels.AnalysisItem egg = item(100, 144.0, 13.3);

        assertTrue(egg.rescale(200));
        assertEquals(288.0, egg.kcal, 0.001);
        assertEquals(26.6, egg.protein, 0.001);

        // 从 200g 改到 150g：相对原始 100g 是 1.5 倍，而不是 200g 的 0.75 倍
        assertTrue(egg.rescale(150));
        assertEquals(216.0, egg.kcal, 0.001);
        assertEquals(150.0, egg.grams, 0.001);

        // 再来一轮，仍以 100g 为基准
        assertTrue(egg.rescale(50));
        assertEquals(72.0, egg.kcal, 0.001);
    }

    @Test
    public void rescaleWithoutBaseGramsFailsSoCallerFallsBackToSearch() {
        FoodVisionModels.AnalysisItem manual = new FoodVisionModels.AnalysisItem();
        manual.name = "自定义";
        manual.grams = 0;
        assertFalse(manual.rescale(120));
    }

    @Test
    public void rescaleRejectsNonFiniteAndOutOfRangeGrams() {
        FoodVisionModels.AnalysisItem egg = item(100, 144.0, 13.3);
        assertFalse(egg.rescale(Double.NaN));
        assertFalse(egg.rescale(Double.POSITIVE_INFINITY));
        assertFalse(egg.rescale(5000.1));
        assertEquals(100.0, egg.grams, 0.001);
        assertEquals(144.0, egg.kcal, 0.001);
    }

    @Test
    public void changingGramsDropsStaleUnitCountAndConfidenceLabel() {
        FoodVisionModels.AnalysisItem egg = item(100, 144.0, 13.3);
        egg.count = 2.0;
        egg.unit = "个";
        egg.unitBased = true;

        assertTrue(egg.rescale(150));

        assertEquals(null, egg.count);
        assertEquals(null, egg.unit);
        assertFalse(egg.unitBased);
        assertTrue(egg.gramsAdjusted);
        assertTrue(egg.copy().gramsAdjusted);
    }

    @Test
    public void nullKcalIsTreatedAsUnknownNotZero() {
        FoodVisionModels.AnalysisItem unknown = item(100, null, null);
        assertFalse(unknown.hasKcal());
        assertEquals("未识别热量不能显示为 0 kcal", "—", unknown.hasKcal() ? "x" : "—");
        assertNull(FoodVisionModels.AnalysisItem.sum(single(unknown)).calories);
    }

    @Test
    public void replaceWithRecalculatesFromPer100g() {
        FoodVisionModels.NutritionOption rice = new FoodVisionModels.NutritionOption();
        rice.id = 7;
        rice.name = "米饭";
        rice.caloriesPer100g = 116.0;
        rice.proteinPer100g = 2.6;
        rice.verified = true;

        FoodVisionModels.AnalysisItem item = item(100, 144.0, 13.3);
        item.replaceWith(rice, 200);

        assertEquals("米饭", item.label());
        assertEquals(232.0, item.kcal, 0.001);
        assertEquals(5.2, item.protein, 0.001);
        assertEquals(7, item.foodId.intValue());
        assertTrue(item.matched);
        assertFalse(item.estimated);
    }

    @Test
    public void replacementKeepsKnownMacrosWhenLibraryCaloriesAreUnknown() {
        FoodVisionModels.NutritionOption option = new FoodVisionModels.NutritionOption();
        option.name = "未知热量食材";
        option.proteinPer100g = 4.0;
        FoodVisionModels.AnalysisItem item = item(100, 100.0, null);
        item.replaceWith(option, 150);
        assertNull(item.kcal);
        assertEquals(6.0, item.protein, 0.001);
        assertEquals("unknown", item.nutritionCoverage.calories);
        assertEquals("complete", item.nutritionCoverage.protein);
    }

    @Test
    public void missingUnitAndPer100CaloriesStayUnknownAfterReplacement() {
        FoodVisionModels.NutritionOption option = new FoodVisionModels.NutritionOption();
        option.name = "单位热量未知";
        option.caloriesPerUnit = null;
        option.caloriesPer100g = null;
        option.gramsPerUnit = 100.0;

        assertNull(option.nutritionFor(150).kcal);
        FoodVisionModels.AnalysisItem food = item(100, 120.0, null);
        food.replaceWith(option, 150);

        assertNull(food.kcal);
        assertEquals("unknown", food.nutritionCoverage.calories);
        // FoodAiActivity.save requires hasKcal before accepting the item.
        assertFalse(food.hasKcal());
    }

    @Test
    public void renameKeepsNutritionButDropsStaleLibraryReference() {
        FoodVisionModels.AnalysisItem egg = item(100, 144.0, 13.3);
        egg.foodId = 1;
        egg.matched = true;

        egg.rename("鸭蛋");

        assertEquals("鸭蛋", egg.label());
        // 数值仍按原食物算：改名只是纠正叫法，不是换食物
        assertEquals(144.0, egg.kcal, 0.001);
        assertEquals(100.0, egg.grams, 0.001);
        // 原匹配关系不成立，不能再对外声称命中库内某条
        assertEquals(null, egg.foodId);
        assertFalse(egg.matched);
    }

    @Test
    public void renameIgnoresBlankInput() {
        FoodVisionModels.AnalysisItem egg = item(100, 144.0, 13.3);
        egg.rename("   ");
        assertEquals("鸡蛋", egg.label());
    }

    @Test
    public void manualKcalAnchorsSoLaterGramsStillScale() {
        FoodVisionModels.AnalysisItem unknown = item(100, null, null);
        assertFalse(unknown.hasKcal());

        unknown.applyManualKcal(320, 100);
        assertTrue(unknown.hasKcal());
        assertEquals(320.0, unknown.kcal, 0.001);

        // 手填之后改克数，仍以「320kcal / 100g」为锚点等比换算
        assertTrue(unknown.rescale(150));
        assertEquals(480.0, unknown.kcal, 0.001);
    }

    @Test
    public void manuallyEnteredKcalCanBeCorrectedAndReanchored() {
        FoodVisionModels.AnalysisItem item = item(100, null, null);
        assertTrue(item.applyManualKcal(320, 100));
        assertTrue(item.userEnteredKcal);

        // Merely reopening the dialog and accepting its prefilled value does not reanchor.
        assertEquals(320, Math.round(item.kcal));
        assertTrue(item.rescale(150));
        assertEquals(480.0, item.kcal, 0.001);

        // An explicit correction at the current portion establishes a new basis.
        assertTrue(item.applyManualKcal(500, 150));
        assertEquals(500.0, item.kcal, 0.001);
        assertTrue(item.rescale(300));
        assertEquals(1000.0, item.kcal, 0.001);
    }

    @Test
    public void snapshotRestorePreservesManualAndOriginalScaleAnchors() {
        FoodVisionModels.AnalysisItem item = item(100, null, null);
        item.foodId = null;
        item.count = 2.0;
        item.unit = "个";
        item.unitBased = true;
        assertTrue(item.applyManualKcal(320, 100));
        assertTrue(item.rescale(150));

        FoodVisionModels.AnalysisItem restored = FoodVisionModels.AnalysisItem.restore(item.snapshotForRestore());

        assertTrue(restored.userEnteredKcal);
        assertEquals(150.0, restored.grams, 0.001);
        assertEquals(320.0, restored.baseKcal, 0.001);
        assertEquals(100.0, restored.baseGrams, 0.001);
        assertEquals(480.0, restored.kcal, 0.001);
        assertTrue(restored.gramsAdjusted);
        assertTrue(restored.rescale(200));
        assertEquals(640.0, restored.kcal, 0.001);
    }

    @Test
    public void manualKcalDoesNotInventMacros() {
        FoodVisionModels.AnalysisItem unknown = item(100, null, 5.0);
        assertTrue(unknown.applyManualKcal(200, 100));
        assertEquals(null, unknown.protein);
        assertEquals(null, unknown.fat);
        assertEquals(null, unknown.carb);
    }

    @Test
    public void manualKcalWithChangedGramsDropsStaleUnitCount() {
        FoodVisionModels.AnalysisItem unknown = item(100, null, null);
        unknown.count = 2.0;
        unknown.unit = "个";
        unknown.unitBased = true;

        assertTrue(unknown.applyManualKcal(320, 150));

        assertEquals(150.0, unknown.grams, 0.001);
        assertEquals(null, unknown.count);
        assertEquals(null, unknown.unit);
        assertFalse(unknown.unitBased);
        assertTrue(unknown.gramsAdjusted);
        assertTrue(unknown.rescale(75));
        assertEquals(160.0, unknown.kcal, 0.001);
    }

    @Test
    public void manualKcalAllowsZeroAndRejectsInvalidValuesWithoutChangingItem() {
        FoodVisionModels.AnalysisItem unknown = item(100, null, null);

        assertFalse(unknown.applyManualKcal(Double.NaN, 100));
        assertFalse(unknown.applyManualKcal(Double.POSITIVE_INFINITY, 100));
        assertFalse(unknown.applyManualKcal(-1, 100));
        assertFalse(unknown.applyManualKcal(FoodVisionModels.MAX_RECORD_KCAL + 1, 100));
        assertFalse(unknown.applyManualKcal(200, 0));
        assertFalse(unknown.hasKcal());

        assertTrue(unknown.applyManualKcal(0, 100));
        assertTrue(unknown.hasKcal());
        assertEquals(0.0, unknown.kcal, 0.001);
        assertTrue(unknown.rescale(150));
        assertEquals(0.0, unknown.kcal, 0.001);
    }

    @Test
    public void sumSkipsUnknownItemsAndRoundsToOneDecimal() {
        List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();
        items.add(item(100, 144.0, 13.3));
        items.add(item(50, 55.55, 1.24));
        items.add(item(10, null, null));

        FoodVisionModels.Totals totals = FoodVisionModels.AnalysisItem.sum(items);
        assertEquals(199.55, totals.calories, 0.001);
        assertEquals(14.5, totals.protein, 0.001);
        assertEquals("partial", totals.nutritionCoverage.calories);
        assertEquals("partial", totals.nutritionCoverage.protein);
    }

    @Test
    public void componentAndRangeScalingSurvivesJsonDraftRestoreWithoutDrift() {
        FoodVisionModels.AnalysisItem meal = item(100, 80.0, 2.0);
        FoodVisionModels.Component ingredient = new FoodVisionModels.Component();
        ingredient.name = "米饭";
        ingredient.grams = 33.3;
        ingredient.kcal = 27.0;
        ingredient.protein = 0.9;
        ingredient.fat = null;
        ingredient.basis = "visible";
        ingredient.nutritionSource = "verified_database";
        ingredient.nutritionWarnings = new ArrayList<>();
        ingredient.nutritionWarnings.add("energy_macro_mismatch");
        meal.components = new ArrayList<>();
        meal.components.add(ingredient);
        meal.componentCoverage = "partial";
        meal.portion = new FoodVisionModels.Portion();
        meal.portion.basis = "cooked_edible_weight";
        meal.portion.source = "visual_estimate";
        meal.portion.confidence = 0.6;
        meal.portion.rangeGrams = new Double[]{90.0, 120.0};
        meal.nutritionSource = "components";
        meal.nutritionCoverage = FoodVisionModels.coverageForValues(meal.kcal, meal.protein, null, null);
        meal.nutritionCoverage.protein = "partial";
        meal.rebase();
        assertTrue(meal.rescale(200));
        assertEquals(66.6, meal.components.get(0).grams, 0.001);
        assertEquals(54.0, meal.components.get(0).kcal, 0.001);
        assertEquals(180.0, meal.portion.rangeGrams[0], 0.001);

        Gson gson = new Gson();
        String json = gson.toJson(meal.snapshotForRestore());
        FoodVisionModels.AnalysisItem restored = FoodVisionModels.AnalysisItem.restore(
                gson.fromJson(json, FoodVisionModels.SavedDraftItem.class));
        assertEquals("partial", restored.nutritionCoverage.protein);
        assertEquals("visual_estimate", restored.portion.source);
        assertEquals("energy_macro_mismatch", restored.components.get(0).nutritionWarnings.get(0));
        assertNotSame(meal.components.get(0), restored.components.get(0));
        assertTrue(restored.rescale(150));
        assertEquals(49.95, restored.components.get(0).grams, 0.001);
        assertEquals(41.0, restored.components.get(0).kcal, 0.001);
        assertEquals(135.0, restored.portion.rangeGrams[0], 0.001);
        assertTrue(restored.rescale(100));
        assertEquals(33.3, restored.components.get(0).grams, 0.001);
        assertEquals(27.0, restored.components.get(0).kcal, 0.001);
        assertEquals(90.0, restored.portion.rangeGrams[0], 0.001);
        assertNull(restored.components.get(0).fat);
    }

    @Test
    public void extremeScalingKeepsTinyComponentsAndDropsUnsendableRange() {
        FoodVisionModels.AnalysisItem item = item(100, 80.0, 2.0);
        FoodVisionModels.Component tiny = new FoodVisionModels.Component();
        tiny.name = "香料";
        tiny.grams = 0.01;
        item.components = new ArrayList<>();
        item.components.add(tiny);
        item.portion = new FoodVisionModels.Portion();
        item.portion.rangeGrams = new Double[]{50.0, 3000.0};
        item.rebase();
        assertTrue(item.rescale(1));
        assertEquals(0.0001, item.components.get(0).grams, 0.0000001);
        assertTrue(item.rescale(5000));
        assertNull(item.portion.rangeGrams);
        assertTrue(item.portion.notes.contains("估计范围不可用"));
        assertTrue(item.rescale(100));
        assertEquals(3000.0, item.portion.rangeGrams[1], 0.001);
    }

    @Test
    public void manualAndReplacementDiscardOldRecognitionDetails() {
        FoodVisionModels.AnalysisItem meal = item(100, 80.0, 2.0);
        meal.components = new ArrayList<>();
        meal.components.add(new FoodVisionModels.Component());
        meal.componentCoverage = "partial";
        meal.portion = new FoodVisionModels.Portion();
        meal.nutritionSource = "components";
        meal.foodId = 42;
        meal.matched = true;
        meal.rebase();
        assertTrue(meal.applyManualKcal(0, 100));
        assertNull(meal.components);
        assertNull(meal.portion);
        assertNull(meal.foodId);
        assertEquals("manual", meal.nutritionSource);
        assertEquals("complete", meal.nutritionCoverage.calories);
        assertEquals("unknown", meal.nutritionCoverage.protein);
        assertTrue(meal.rescale(200));
        assertEquals(0.0, meal.kcal, 0.001);

        meal.components = new ArrayList<>();
        meal.components.add(new FoodVisionModels.Component());
        meal.portion = new FoodVisionModels.Portion();
        FoodVisionModels.NutritionOption replacement = new FoodVisionModels.NutritionOption();
        replacement.name = "豆腐";
        replacement.id = 9;
        replacement.verified = true;
        replacement.caloriesPer100g = 100.0;
        meal.replaceWith(replacement, 100);
        assertNull(meal.components);
        assertNull(meal.portion);
        assertEquals("verified_database", meal.nutritionSource);
        assertEquals("complete", meal.nutritionCoverage.calories);
        assertEquals("unknown", meal.nutritionCoverage.fat);
    }

    @Test
    public void sumCountsDishOnlyAndDistinguishesUnknownPartialAndTrueZero() {
        FoodVisionModels.AnalysisItem meal = item(100, 0.0, 2.0);
        meal.nutritionCoverage = FoodVisionModels.coverageForValues(meal.kcal, meal.protein, null, null);
        meal.nutritionCoverage.protein = "partial";
        meal.components = new ArrayList<>();
        FoodVisionModels.Component component = new FoodVisionModels.Component();
        component.kcal = 80.0;
        component.protein = 2.0;
        meal.components.add(component);
        FoodVisionModels.Totals result = FoodVisionModels.AnalysisItem.sum(single(meal));
        assertEquals(0.0, result.calories, 0.001);
        assertEquals("complete", result.nutritionCoverage.calories);
        assertEquals(2.0, result.protein, 0.001);
        assertEquals("partial", result.nutritionCoverage.protein);
        assertNull(result.fat);
        assertEquals("unknown", result.nutritionCoverage.fat);
        assertEquals("0 kcal", FoodVisionModels.nutrientText(result.calories, result.nutritionCoverage.calories, " kcal"));
        assertEquals("2 g（部分）", FoodVisionModels.nutrientText(result.protein, result.nutritionCoverage.protein, " g"));
        assertEquals("待补", FoodVisionModels.nutrientText(result.fat, result.nutritionCoverage.fat, " g"));
    }

    @Test
    public void componentDerivedTotalsMatchServerAfterIndependentRounding() {
        FoodVisionModels.AnalysisItem meal = item(100, 2.0, null);
        meal.components = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            FoodVisionModels.Component component = new FoodVisionModels.Component();
            component.name = "食材" + i;
            component.grams = 50.0;
            component.basis = "visible";
            component.kcal = 1.0;
            meal.components.add(component);
        }
        meal.componentCoverage = "complete";
        meal.nutritionSource = "components";
        meal.rebase();
        assertTrue(meal.rescale(150));
        assertEquals(2.0, meal.components.get(0).kcal, 0.001);
        assertEquals(2.0, meal.components.get(1).kcal, 0.001);
        assertEquals(4.0, meal.kcal, 0.001);
        assertEquals("complete", meal.nutritionCoverage.calories);
        assertEquals(4.0, FoodVisionModels.AnalysisItem.sum(single(meal)).calories, 0.001);
        assertTrue(meal.rescale(100));
        assertEquals(2.0, meal.kcal, 0.001);
    }

    @Test
    public void completeIngredientsKeepWholeDishNutrientWhenItsSourceIsNotComponents() {
        FoodVisionModels.AnalysisItem meal = item(100, 2.0, 10.0);
        meal.components = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            FoodVisionModels.Component component = new FoodVisionModels.Component();
            component.name = "食材" + i;
            component.grams = 50.0;
            component.basis = "visible";
            component.kcal = 1.0;
            component.protein = null;
            meal.components.add(component);
        }
        meal.componentCoverage = "complete";
        meal.nutritionSource = "mixed";
        meal.nutritionSources = new FoodVisionModels.NutritionSources();
        meal.nutritionSources.calories = "components";
        meal.nutritionSources.protein = "model_estimate";
        meal.nutritionCoverage = FoodVisionModels.coverageForValues(meal.kcal, meal.protein, null, null);
        meal.rebase();

        assertTrue(meal.rescale(150));
        assertEquals(4.0, meal.kcal, 0.001);
        assertEquals(15.0, meal.protein, 0.001);
        assertEquals("model_estimate", meal.nutritionSources.protein);
        assertEquals("complete", meal.nutritionCoverage.protein);
        assertNull(meal.fat);

        FoodVisionModels.AnalysisItem restored = FoodVisionModels.AnalysisItem.restore(
                new Gson().fromJson(new Gson().toJson(meal.snapshotForRestore()), FoodVisionModels.SavedDraftItem.class));
        assertTrue(restored.rescale(200));
        assertEquals(4.0, restored.kcal, 0.001);
        assertEquals(20.0, restored.protein, 0.001);
        assertEquals("model_estimate", restored.nutritionSources.protein);
        assertTrue(restored.rescale(100));
        assertEquals(2.0, restored.kcal, 0.001);
        assertEquals(10.0, restored.protein, 0.001);
    }

    @Test
    public void invalidComponentWeightsRemainVisibleButNeverBecomeTotals() {
        FoodVisionModels.AnalysisItem meal = item(100, 80.0, null);
        meal.components = new ArrayList<>();
        FoodVisionModels.Component ingredient = new FoodVisionModels.Component();
        ingredient.name = "米饭";
        ingredient.grams = 200.0;
        ingredient.kcal = 300.0;
        meal.components.add(ingredient);
        meal.componentCoverage = "partial";
        meal.componentWarning = "invalid_weight";
        meal.nutritionSource = "model_estimate";
        meal.nutritionWarnings = new ArrayList<>();
        meal.nutritionWarnings.add("component_weight_exceeds_parent");
        meal.rebase();
        assertTrue(meal.rescale(150));
        assertEquals(120.0, meal.kcal, 0.001);
        assertEquals(450.0, meal.components.get(0).kcal, 0.001);
        assertTrue(FoodVisionModels.detailText(meal).contains("克重与整菜不符"));
        FoodVisionModels.AnalysisItem restored = FoodVisionModels.AnalysisItem.restore(
                new Gson().fromJson(new Gson().toJson(meal.snapshotForRestore()), FoodVisionModels.SavedDraftItem.class));
        assertEquals("invalid_weight", restored.componentWarning);
        FoodVisionModels.RecordDraft draft = new FoodVisionModels.RecordDraft();
        draft.items.add(restored);
        assertEquals("invalid_weight", FoodVisionApiClient.buildRecordBody(draft)
                .getAsJsonArray("items").get(0).getAsJsonObject().get("componentWarning").getAsString());
    }

    @Test
    public void componentDetailShowsPortionNutrientsWithUnknownPartialAndTrueZero() {
        FoodVisionModels.AnalysisItem meal = item(100, 100.0, null);
        meal.components = new ArrayList<>();
        FoodVisionModels.Component rice = new FoodVisionModels.Component();
        rice.name = "米饭";
        rice.grams = 75.0;
        rice.basis = "visible";
        rice.kcal = 100.0;
        rice.protein = 3.0;
        rice.fat = 0.0;
        rice.carb = null;
        rice.nutritionSource = "verified_database";
        rice.nutritionCoverage = new FoodVisionModels.NutritionCoverage();
        rice.nutritionCoverage.calories = "partial";
        rice.nutritionCoverage.protein = "partial";
        rice.nutritionCoverage.fat = "complete";
        rice.nutritionCoverage.carb = "unknown";
        meal.components.add(rice);
        FoodVisionModels.Component unknown = new FoodVisionModels.Component();
        unknown.name = "配菜";
        unknown.grams = 25.0;
        unknown.basis = "inferred";
        meal.components.add(unknown);

        String details = FoodVisionModels.detailText(meal);
        assertTrue(details.contains("米饭 · 约 75 g · 可见 · 热量 100 kcal（部分）"));
        assertTrue(details.contains("蛋白 3 g（部分） · 脂肪 0 g · 碳水 待补"));
        assertTrue(details.contains("配菜 · 约 25 g · 推测 · 热量 待补"));
        assertTrue(details.contains("营养来源：已校验营养库"));
    }

    @Test
    public void defaultTitleUsesFirstThreeItems() {
        FoodVisionModels.RecordDraft draft = new FoodVisionModels.RecordDraft();
        draft.items.add(named("鸡蛋"));
        draft.items.add(named("米饭"));
        draft.items.add(named("西兰花"));
        draft.items.add(named("牛奶"));
        assertEquals("鸡蛋、米饭、西兰花", draft.resolveTitle());
    }

    private static FoodVisionModels.AnalysisItem named(String name) {
        FoodVisionModels.AnalysisItem item = new FoodVisionModels.AnalysisItem();
        item.name = name;
        return item;
    }

    private static List<FoodVisionModels.AnalysisItem> single(FoodVisionModels.AnalysisItem item) {
        List<FoodVisionModels.AnalysisItem> list = new ArrayList<>();
        list.add(item);
        return list;
    }
}
