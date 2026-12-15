"use strict";

const assert = require("node:assert/strict");
const test = require("node:test");
const { sumNutrition } = require("../src/services/foodNutrition");
const { buildAnalyzeDraft, buildCaloriePayload, createCalorieRouter, mapMealRecord, sumMacros } = require("../src/routes/calorie");
const { cache } = require("../src/cache");
const { normalizeItems } = require("../src/services/foodRecognitionContract");

function nutritionPool(rows = {}) {
  return {
    calls: [],
    async execute(sql, params) {
      this.calls.push({ sql, params });
      if (/FROM ingredient_nutrition/.test(sql)) {
        const row = rows[params[0]];
        return [row ? (Array.isArray(row) ? row : [row]) : [], []];
      }
      if (/INSERT INTO meal_records/.test(sql)) return [{ insertId: 7 }, []];
      return [[], []];
    }
  };
}

function row(id, name, kcal, protein, fat, carb, verified = 1) {
  return { id, name, calories_per_100g: kcal, protein_per_100g: protein, fat_per_100g: fat,
    carb_per_100g: carb, verified, source: verified ? "seed" : "ai" };
}

async function save(pool, body) {
  const router = createCalorieRouter({ pool });
  const layer = router.stack.find((entry) => entry.route?.path === "/record" && entry.route.methods.post);
  let status = 200;
  let payload;
  let error;
  await layer.route.stack.at(-1).handle({ userId: 1, body }, {
    status(value) { status = value; return this; }, json(value) { payload = value; return this; }
  }, (err) => { error = err; });
  return { status, payload, error, insert: pool.calls.find((call) => /INSERT INTO meal_records/.test(call.sql)) };
}

test("营养汇总区分未知、部分覆盖和真实零", () => {
  const result = sumNutrition([
    { kcal: 100, protein: null, fat: 0, carb: 8 },
    { kcal: null, protein: null, fat: null, carb: 2 }
  ]);
  assert.deepEqual(result, { calories: 100, protein: null, fat: 0, carb: 10,
    nutritionCoverage: { calories: "partial", protein: "unknown", fat: "partial", carb: "complete" } });
  assert.deepEqual(sumNutrition([{ kcal: 0, protein: 0, fat: 0, carb: 0 }]),
    { calories: 0, protein: 0, fat: 0, carb: 0,
      nutritionCoverage: { calories: "complete", protein: "complete", fat: "complete", carb: "complete" } });
  assert.equal(sumNutrition([{ kcal: "", protein: false }]).calories, null);
});

test("完整配料按熟重逐项查库，只汇总子项，不叠加父菜", async () => {
  const pool = nutritionPool({
    米饭: row(1, "米饭", 116, 2.6, 0.3, 25.9),
    海肠: row(2, "熟海肠", 100, 20, 2, 1),
    海肠捞饭: row(3, "海肠捞饭", 250, null, null, null, 0)
  });
  const draft = await buildAnalyzeDraft(pool, { items: [{ itemId: "abcdef0123456789", name: "海肠捞饭",
    grams: 300, kcalPer100g: 250, protein: 8, fat: 10, carb: 24, componentCoverage: "complete",
    portion: { basis: "cooked_edible_weight", confidence: 0.6, rangeGrams: [250, 350], source: "visual_estimate", notes: null },
    components: [{ name: "米饭", grams: 200, confidence: 0.9, basis: "visible" },
      { name: "海肠", grams: 100, confidence: 0.5, basis: "visible" }] }] });
  assert.equal(draft.items.length, 1);
  assert.equal(draft.items[0].componentCoverage, "complete");
  assert.equal(draft.items[0].kcal, 332);
  assert.equal(draft.items[0].protein, 25.2);
  assert.equal(draft.items[0].fat, 2.6);
  assert.equal(draft.items[0].carb, 52.8);
  assert.equal(draft.items[0].nutritionSource, "components");
  assert.equal(draft.items[0].components[1].basis, "visible");
  assert.equal(draft.items[0].portion.source, "visual_estimate");
  assert.equal(draft.totals.calories, 332);
  assert.ok(pool.calls.every((call) => /^\s*SELECT/.test(call.sql)), "模型估计不写共享营养库");
  assert.match(pool.calls[0].sql, /ORDER BY verified DESC/);
});

test("配料重量不足时用整菜估计，缺失营养只标部分配料小计", async () => {
  const pool = nutritionPool({ 米饭: row(1, "米饭", 116, 2.6, 0.3, 25.9) });
  const draft = await buildAnalyzeDraft(pool, { items: [{ name: "配菜饭", grams: 300, kcalPer100g: 200,
    protein: null, fat: null, carb: null, componentCoverage: "complete",
    components: [{ name: "米饭", grams: 180, basis: "visible" },
      { name: "未估克重的配料", grams: null, basis: "inferred" }] }] });
  assert.equal(draft.items[0].componentCoverage, "partial");
  assert.equal(draft.items[0].kcal, 600);
  assert.equal(draft.items[0].protein, 4.7);
  assert.equal(draft.items[0].nutritionCoverage.calories, "complete");
  assert.equal(draft.items[0].nutritionCoverage.protein, "partial");
  assert.equal(draft.items[0].components[1].grams, null);
});

test("推测出的配料不能由客户端声称整菜覆盖", async () => {
  const pool = nutritionPool({ 米饭: row(1, "米饭", 116, 2.6, 0.3, 25.9) });
  const draft = await buildAnalyzeDraft(pool, { items: [{ name: "配菜饭", grams: 100, kcalPer100g: 200,
    componentCoverage: "complete", components: [{ name: "米饭", grams: 100, basis: "inferred" }] }] });
  assert.equal(draft.items[0].componentCoverage, "partial");
  assert.equal(draft.items[0].kcal, 200);
  assert.equal(draft.items[0].nutritionCoverage.protein, "partial");
});

test("识别、营养草稿、保存之间保留组件、来源和份量不确定性", async () => {
  const notes = "估".repeat(220);
  const recognized = normalizeItems([{ name: "盖饭", grams: 200, kcalPer100g: 200, protein: null, fat: null, carb: null,
    componentCoverage: "partial", portion: { confidence: 0.4, rangeGrams: [150, 250], notes },
    components: [{ name: "米饭", grams: 100, confidence: 0.8, basis: "visible" },
      { name: "配菜", grams: 60, confidence: 0.4, basis: "inferred", kcalPer100g: 80, protein: 5, fat: 3, carb: 8 }] }
  ], { source: "image" });
  const pool = nutritionPool({ 米饭: row(1, "米饭", 116, 2.6, 0.3, 25.9) });
  const draft = await buildAnalyzeDraft(pool, { source: "image", items: recognized });
  assert.equal(draft.items[0].componentCoverage, "partial");
  assert.equal(draft.items[0].portion.notes, notes);
  assert.equal(draft.items[0].components[1].nutritionSource, "model_estimate");
  const saved = await save(pool, { mealType: "eat_out", calorieSource: "auto", items: draft.items });
  assert.equal(saved.status, 201);
  assert.equal(saved.error, undefined);
  const item = JSON.parse(saved.insert.params[12])[0];
  assert.equal(item.components[1].basis, "inferred");
  assert.equal(item.components[1].nutritionSource, "model_estimate");
  assert.equal(item.portion.notes, notes);
  assert.equal(item.nutritionCoverage.protein, "partial");
});

test("采用单位克重时不把原目测区间误认为当前份量区间", async () => {
  const egg = { ...row(1, "鸡蛋", 144, 13.3, 8.8, 2.8), grams_per_unit: 50 };
  const draft = await buildAnalyzeDraft(nutritionPool({ 鸡蛋: egg }), { items: [{ name: "鸡蛋", grams: 100,
    count: 1, portion: { basis: "cooked_edible_weight", confidence: 0.4, rangeGrams: [80, 120],
      source: "visual_estimate", notes: "体积估计" } }] });
  assert.equal(draft.items[0].grams, 50);
  assert.equal(draft.items[0].portion.source, "unit_reference");
  assert.equal(draft.items[0].portion.rangeGrams, null);
  assert.match(draft.items[0].portion.notes, /单位克重/);
  const saved = await save(nutritionPool(), { mealType: "manual", calorieSource: "auto", items: draft.items });
  assert.equal(saved.status, 201);
  assert.equal(JSON.parse(saved.insert.params[12])[0].portion.source, "unit_reference");
});

test("份量不确定区间可因缩放超过食物克重的可提交上限", async () => {
  const result = await save(nutritionPool(), { mealType: "manual", items: [{ name: "饭", grams: 5000,
    kcal: 5000, portion: { basis: "cooked_edible_weight", source: "visual_estimate", rangeGrams: [4500, 6000] } }] });
  assert.equal(result.error, undefined);
  assert.deepEqual(JSON.parse(result.insert.params[12])[0].portion.rangeGrams, [4500, 6000]);
});

test("未审核同名空值不遮挡本次更丰富估算，可信值优先且不合成缺失宏量", async () => {
  const old = nutritionPool({ 捞饭: row(1, "捞饭", 250, null, null, null, 0) });
  const draft = await buildAnalyzeDraft(old, { items: [{ name: "捞饭", grams: 300,
    kcalPer100g: 200, protein: 7, fat: 5, carb: 30 }] });
  assert.equal(draft.items[0].kcal, 600);
  assert.equal(draft.items[0].protein, 21);
  assert.equal(draft.items[0].nutritionSource, "model_estimate");
  assert.equal(draft.items[0].foodId, null);

  const trusted = nutritionPool({ 捞饭: row(2, "捞饭", 150, null, 0, null, 1) });
  const verified = await buildAnalyzeDraft(trusted, { items: [{ name: "捞饭", grams: 100,
    kcalPer100g: 200, protein: 7, fat: 5, carb: null }] });
  assert.equal(verified.items[0].kcal, 150);
  assert.equal(verified.items[0].protein, 7);
  assert.equal(verified.items[0].fat, 0);
  assert.equal(verified.items[0].carb, null);
  assert.equal(verified.items[0].nutritionSources.protein, "model_estimate");
  assert.equal(verified.items[0].nutritionSources.fat, "verified_database");
});

test("熟重配料不直接使用生熟状态不明的已审核肉类或干粮库值", async () => {
  const rawBeef = { ...row(80, "牛里脊", 106, 20.2, 2.3, 1.2), category: "肉类" };
  const dryRice = { ...row(85, "大米", 346, 7.4, 0.8, 77.9), category: "主食" };
  const pool = nutritionPool({ 牛肉: rawBeef, 大米: dryRice });
  const draft = await buildAnalyzeDraft(pool, { items: [
    { name: "牛肉饭", grams: 100, componentCoverage: "complete", components: [
      { name: "牛肉", grams: 100, basis: "visible", kcalPer100g: 250, protein: 26, fat: 16, carb: 0 }
    ] },
    { name: "熟米", grams: 100, componentCoverage: "complete", components: [
      { name: "大米", grams: 100, basis: "visible", kcalPer100g: 130, protein: 2, fat: 0, carb: 28 }
    ] }
  ] });
  const beef = draft.items[0].components[0];
  assert.equal(beef.kcal, 250);
  assert.equal(beef.protein, 26);
  assert.equal(beef.fat, 16);
  assert.equal(beef.carb, 0);
  assert.equal(beef.nutritionSource, "model_estimate");
  assert.equal(beef.foodId, null);
  assert.equal(beef.displayName, "牛肉");
  assert.ok(beef.nutritionWarnings.includes("cooked_state_unverified"));
  assert.equal(draft.items[0].kcal, 250);
  assert.equal(draft.items[1].kcal, 130);
  assert.ok(draft.items[1].nutritionWarnings.includes("cooked_state_unverified"));

  const noModel = await buildAnalyzeDraft(pool, { items: [{ name: "牛肉饭", grams: 100,
    componentCoverage: "complete", components: [{ name: "牛肉", grams: 100, basis: "visible" }] }] });
  assert.equal(noModel.items[0].kcal, null);
  assert.equal(noModel.items[0].protein, null);
  assert.ok(noModel.items[0].nutritionWarnings.includes("cooked_state_unverified"));

  const cooked = { ...row(90, "煮牛肉", 170, 25, 7, 0), category: "肉类" };
  const alternatives = nutritionPool({ 牛肉: [rawBeef, cooked] });
  const compatible = await buildAnalyzeDraft(alternatives, { items: [{ name: "牛肉饭", grams: 100,
    componentCoverage: "complete", components: [{ name: "牛肉", grams: 100, basis: "visible", kcalPer100g: 250 }] }] });
  assert.equal(compatible.items[0].components[0].kcal, 170);
  assert.equal(compatible.items[0].components[0].nutritionSource, "verified_database");
  assert.equal(compatible.items[0].components[0].foodId, 90);
});

test("配料营养不全时逐字段回退整菜估计，其他字段仍只计算配料", async () => {
  const rawBeef = { ...row(80, "牛里脊", 106, 20.2, 2.3, 1.2), category: "肉类" };
  const pool = nutritionPool({ 牛肉: rawBeef, 米饭: row(1, "米饭", 116, 2.6, 0.3, 25.9) });
  const draft = await buildAnalyzeDraft(pool, { items: [{ name: "牛肉饭", grams: 200, kcalPer100g: 200,
    protein: 10, fat: 5, carb: 25, componentCoverage: "complete", components: [
      { name: "米饭", grams: 100, basis: "visible" },
      { name: "牛肉", grams: 100, basis: "visible", protein: 26, fat: null, carb: 0, kcalPer100g: null }
    ] }] });
  const item = draft.items[0];
  assert.equal(item.componentCoverage, "complete");
  assert.equal(item.kcal, 400);
  assert.equal(item.protein, 28.6);
  assert.equal(item.fat, 10);
  assert.equal(item.carb, 25.9);
  assert.deepEqual(item.nutritionSources, { calories: "model_estimate", protein: "components",
    fat: "model_estimate", carb: "components" });
  const result = await save(nutritionPool(), { mealType: "eat_out", calorieSource: "auto", items: [item] });
  assert.equal(result.status, 201);
  const saved = JSON.parse(result.insert.params[12])[0];
  assert.equal(saved.kcal, 400);
  assert.equal(saved.protein, 28.6);
  assert.equal(saved.nutritionSources.calories, "model_estimate");
  assert.equal(saved.nutritionSources.protein, "components");
});

test("未审核旧满字段估计不能覆盖当前部分估计或填入旧零值", async () => {
  const pool = nutritionPool({ 捞饭: row(1, "捞饭", 450, 0, 0, 0, 0) });
  const current = await buildAnalyzeDraft(pool, { items: [{ name: "捞饭", grams: 100,
    kcalPer100g: 200, protein: 8, fat: 5, carb: null }] });
  assert.equal(current.items[0].kcal, 200);
  assert.equal(current.items[0].protein, 8);
  assert.equal(current.items[0].fat, 5);
  assert.equal(current.items[0].carb, null);
  assert.equal(current.items[0].nutritionSource, "model_estimate");
  assert.equal(current.items[0].nutritionCoverage.carb, "unknown");
  const fallback = await buildAnalyzeDraft(pool, { items: [{ name: "捞饭", grams: 100 }] });
  assert.equal(fallback.items[0].kcal, 450);
  assert.equal(fallback.items[0].nutritionSource, "unverified_database");
  assert.equal(fallback.items[0].estimated, true);
});

test("超重配料保留明细与警示，只用整菜估计，不用不合理的子项小计", async () => {
  const pool = nutritionPool({ 米饭: row(1, "米饭", 116, 2.6, 0.3, 25.9), 鸡蛋: row(2, "煮鸡蛋", 144, 13.3, 8.8, 2.8) });
  const draft = await buildAnalyzeDraft(pool, { items: [{ name: "米饭鸡蛋", grams: 200, kcalPer100g: 200,
    protein: null, fat: null, carb: null, componentCoverage: "complete", components: [
      { name: "米饭", grams: 200, basis: "visible" }, { name: "鸡蛋", grams: 100, basis: "visible" }
    ] }] });
  const item = draft.items[0];
  assert.equal(item.components.length, 2);
  assert.equal(item.componentCoverage, "partial");
  assert.equal(item.componentWarning, "invalid_weight");
  assert.ok(item.nutritionWarnings.includes("component_weight_exceeds_parent"));
  assert.equal(item.kcal, 400);
  assert.equal(item.protein, null);
  assert.equal(item.nutritionCoverage.protein, "unknown");
  assert.ok(Object.values(item.nutritionSources).every((value) => value !== "components"));
  const result = await save(nutritionPool(), { mealType: "eat_out", calorieSource: "auto", items: [item] });
  assert.equal(result.status, 201);
  const saved = JSON.parse(result.insert.params[12])[0];
  assert.equal(saved.components.length, 2);
  assert.equal(saved.componentWarning, "invalid_weight");
  assert.equal(saved.kcal, 400);
  assert.equal(saved.protein, null);

  const corrected = { ...item, components: item.components.map((part) => ({ ...part })) };
  corrected.components[0].grams = 100;
  corrected.components[0].kcal = 116;
  corrected.components[0].protein = 2.6;
  corrected.components[0].fat = 0.3;
  corrected.components[0].carb = 25.9;
  const resaved = await save(nutritionPool(), { mealType: "eat_out", calorieSource: "auto", items: [corrected] });
  assert.equal(resaved.status, 201);
  const correctedItem = JSON.parse(resaved.insert.params[12])[0];
  assert.equal(correctedItem.componentWarning, undefined);
  assert.ok(!correctedItem.nutritionWarnings.includes("component_weight_exceeds_parent"));

  const withoutWhole = await buildAnalyzeDraft(pool, { items: [{ name: "米饭鸡蛋", grams: 200,
    componentCoverage: "partial", components: [{ name: "米饭", grams: 200, basis: "visible" },
      { name: "鸡蛋", grams: 100, basis: "visible" }] }] });
  assert.equal(withoutWhole.items[0].kcal, null);
  assert.equal(withoutWhole.items[0].components.length, 2);
  const incomplete = await save(nutritionPool(), { mealType: "eat_out", items: withoutWhole.items });
  assert.equal(incomplete.error?.status, 400);
  assert.equal(incomplete.insert, undefined);
});

test("模型宏量超过100g时丢弃宏量，热量与宏量差异只产生提示", async () => {
  const draft = await buildAnalyzeDraft(nutritionPool(), { items: [
    { name: "异常模型估计", grams: 100, kcalPer100g: 250, protein: 70, fat: 50, carb: 1 },
    { name: "能量差异", grams: 100, kcalPer100g: 200, protein: 3, fat: 3, carb: 3 }
  ] });
  assert.equal(draft.items[0].kcal, 250);
  assert.equal(draft.items[0].protein, null);
  assert.equal(draft.items[0].fat, null);
  assert.equal(draft.items[0].carb, null);
  assert.ok(draft.items[0].nutritionWarnings.includes("model_macro_mass_exceeds_100g"));
  assert.equal(draft.items[1].kcal, 200);
  assert.equal(draft.items[1].protein, 3);
  assert.ok(draft.items[1].nutritionWarnings.includes("energy_macro_mismatch"));
  const mixed = await buildAnalyzeDraft(nutritionPool({ 熟菜: row(3, "熟菜", 200, 70, null, null) }),
    { items: [{ name: "熟菜", grams: 100, kcalPer100g: 200, protein: 20, fat: 50, carb: 10 }] });
  assert.equal(mixed.items[0].protein, 70);
  assert.equal(mixed.items[0].fat, null);
  assert.equal(mixed.items[0].carb, null);
  assert.ok(mixed.items[0].nutritionWarnings.includes("model_macro_mass_exceeds_100g"));
});

test("record 存配料和来源，完整配料重新求和，未知宏量和真实零分别保存", async () => {
  const pool = nutritionPool();
  const result = await save(pool, { mealType: "eat_out", calorieSource: "auto", items: [{
    itemId: "abcdef0123456789", name: "配菜饭", grams: 300, kcal: 999, protein: 99,
    nutritionSource: "components", componentCoverage: "complete",
    portion: { basis: "cooked_edible_weight", confidence: 0.5, rangeGrams: [250, 350], source: "visual_estimate", notes: "估计" },
    components: [
      { name: "米饭", grams: 200, kcal: 232, protein: null, fat: 0, carb: 51.8, basis: "visible", confidence: 0.8,
        nutritionSource: "verified_database", nutritionSources: { calories: "verified_database" } },
      { name: "配菜", grams: 100, kcal: 100, protein: null, fat: 0, carb: 1, basis: "visible", confidence: 0.4 }
    ]
  }] });
  assert.equal(result.error, undefined);
  assert.equal(result.status, 201);
  assert.equal(result.insert.params[6], 332);
  assert.equal(result.insert.params[8], null);
  assert.equal(result.insert.params[9], 0);
  assert.equal(result.insert.params[10], 52.8);
  const saved = JSON.parse(result.insert.params[12])[0];
  assert.equal(saved.kcal, 332);
  assert.equal(saved.components[0].basis, "visible");
  assert.equal(saved.components[1].basis, "visible");
  assert.equal(saved.portion.notes, "估计");
  assert.equal(saved.nutritionCoverage.protein, "unknown");
  assert.equal(saved.nutritionCoverage.fat, "complete");
});

test("配料从完整降为部分时不能把旧配料小计当作完整整菜", async () => {
  const result = await save(nutritionPool(), { mealType: "manual", calorieSource: "auto", items: [{
    name: "配菜饭", grams: 300, kcal: 500, protein: 20, nutritionSource: "components",
    nutritionSources: { calories: "components", protein: "components" },
    nutritionCoverage: { calories: "complete", protein: "complete" }, componentCoverage: "complete",
    components: [{ name: "米饭", grams: 200, kcal: 232, protein: 5.2, basis: "visible" },
      { name: "配菜", grams: 100, kcal: 100, protein: 10, basis: "inferred" }]
  }] });
  assert.equal(result.status, 201);
  const item = JSON.parse(result.insert.params[12])[0];
  assert.equal(item.componentCoverage, "partial");
  assert.equal(item.kcal, 332);
  assert.equal(item.protein, 15.2);
  assert.equal(item.nutritionCoverage.calories, "partial");
  assert.equal(result.payload.data.nutritionCoverage.calories, "partial");
});

test("record 保留部分覆盖，全部热量未知时拒绝假零", async () => {
  const result = await save(nutritionPool(), { mealType: "manual", calorieSource: "auto", items: [
    { name: "A", grams: 100, kcal: 100, protein: null, fat: 0, carb: 2 },
    { name: "B", grams: 100, kcal: null, protein: null, fat: null, carb: 3 }
  ] });
  assert.equal(result.status, 201);
  assert.equal(result.insert.params[8], null);
  assert.equal(result.insert.params[9], 0);
  assert.equal(result.payload.data.nutritionCoverage.calories, "partial");
  assert.equal(result.payload.data.nutritionCoverage.fat, "partial");
  const missing = await save(nutritionPool(), { mealType: "manual", items: [{ name: "A", grams: 100, kcal: "" }] });
  assert.equal(missing.error?.status, 400);
  assert.equal(missing.insert, undefined);
});

test("带覆盖元数据的手动记录在历史中仍标记部分，但不修改旧手动总量", () => {
  const record = { record_id: 1, user_id: 1, calorie_source: "manual", calories: 100, protein_g: 10,
    fat_g: 0, carb_g: null, items: [
      { kcal: 100, protein: 10, fat: 0, carb: null,
        nutritionCoverage: { calories: "partial", protein: "partial", fat: "complete", carb: "unknown" } }
    ] };
  const mapped = mapMealRecord(record, {});
  assert.equal(mapped.proteinG, 10);
  assert.equal(mapped.nutritionCoverage.calories, "partial");
  assert.equal(mapped.nutritionCoverage.protein, "partial");
  assert.equal(mapped.nutritionCoverage.fat, "complete");
  assert.equal(sumMacros([record]).nutritionCoverage.protein, "partial");
});

test("record 拒绝非法组件、越界数值、超量配料和畸形份量", async () => {
  const base = { name: "配菜饭", grams: 100, kcal: 100, componentCoverage: "complete" };
  const invalid = [
    { ...base, components: Array(17).fill({ name: "米饭", grams: 1 }) },
    { ...base, components: [{ name: "米饭", grams: -1 }] },
    { ...base, components: [{ name: "米饭", grams: 10, confidence: 2 }] },
    { ...base, components: [{ name: "米饭", grams: 10, protein: -1 }] },
    { ...base, components: [{ name: "米饭", grams: 100, protein: 40, fat: 40, carb: 40 }] },
    { ...base, grams: 5000, components: [{ name: "A", grams: 2500, kcal: 15000, basis: "visible" },
      { name: "B", grams: 2500, kcal: 15000, basis: "visible" }] },
    { ...base, portion: { source: "visual_estimate", rangeGrams: [300, 200] } },
    { ...base, portion: { source: "visual_estimate", rangeGrams: [1, 10] } }
  ];
  for (const item of invalid) {
    const result = await save(nutritionPool(), { mealType: "manual", items: [item] });
    assert.equal(result.error?.status, 400, JSON.stringify(item));
    assert.equal(result.insert, undefined);
  }
});

test("历史仅修复自动记录中所有明细明确为 null 的假零，手动和真实零不动", () => {
  const base = { record_id: 1, user_id: 1, calories: 750, protein_g: 0, fat_g: 0, carb_g: 0 };
  const items = [{ protein: null, fat: null, carb: null }];
  const auto = { ...base, calorie_source: "auto", items: JSON.stringify(items) };
  const mapped = mapMealRecord(auto, {});
  assert.equal(mapped.proteinG, null);
  assert.equal(mapped.fatG, null);
  assert.equal(mapped.carbG, null);
  assert.equal(sumMacros([auto]), null);
  const manual = mapMealRecord({ ...auto, calorie_source: "manual" }, {});
  assert.equal(manual.proteinG, 0);
  const realZero = mapMealRecord({ ...auto, items: [{ protein: 0, fat: null, carb: null }] }, {});
  assert.equal(realZero.proteinG, 0);
  const oldMissingField = mapMealRecord({ ...auto, items: [{}] }, {});
  assert.equal(oldMissingField.proteinG, 0);
  assert.equal(mapMealRecord({ ...auto, calories: 0, items: [{ kcal: 0, protein: null, fat: null, carb: null }] }, {}).calories, 0);
});

test("历史日报保留数值契约并标记部分热量", async () => {
  cache.store.clear();
  const unknown = { record_id: 1, user_id: 99001, meal_type: "eat_out", calories: 0, calorie_source: "auto",
    protein_g: 0, fat_g: 0, carb_g: 0, items: [{ kcal: 0, protein: null, fat: null, carb: null },
      { kcal: null, protein: null, fat: null, carb: null }] };
  const known = { record_id: 2, user_id: 99001, meal_type: "manual", calories: 100, calorie_source: "manual",
    protein_g: null, fat_g: null, carb_g: null, items: [] };
  const pool = {
    rows: [unknown],
    async execute(sql) {
      if (/couple_relationships/.test(sql)) return [[], []];
      if (/FROM meal_records/.test(sql)) return [this.rows, []];
      if (/user_calorie_goals/.test(sql)) return [[], []];
      if (/FROM users/.test(sql)) return [[{ id: 99001, username: "self" }], []];
      throw new Error(`unexpected query: ${sql}`);
    }
  };
  const unknownDay = (await buildCaloriePayload(pool, 99001, "2026-01-01")).data;
  assert.equal(unknownDay.records[0].calories, 0);
  assert.equal(unknownDay.totalCalories, 0);
  assert.equal(unknownDay.progress, 0);
  assert.equal(unknownDay.sourceTotals.eatOut, 0);
  assert.equal(unknownDay.sourceCalorieCoverage.eatOut, "partial");
  assert.equal(unknownDay.nutritionCoverage.calories, "partial");
  pool.rows = [unknown, known];
  const partialDay = (await buildCaloriePayload(pool, 99001, "2026-01-02")).data;
  assert.equal(partialDay.totalCalories, 100);
  assert.equal(partialDay.progress, 5);
  assert.equal(partialDay.nutritionCoverage.calories, "partial");
  assert.equal(partialDay.userSummaries[0].progress, 5);
  assert.equal(partialDay.sourceTotals.manual, 100);
  assert.equal(partialDay.sourceCalorieCoverage.manual, "complete");
});
