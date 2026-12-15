"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const { buildAnalyzeDraft } = require("../src/routes/calorie");
const { normalizeItems } = require("../src/services/foodRecognitionContract");
const { applyObservation } = require("../src/services/foodRecognitionCorrection");

function pool(rows) {
  return { calls: [], async execute(sql, params) {
    this.calls.push({ sql, params });
    return [rows[params[0]] || [], []];
  } };
}
function row(name, verified = 1) {
  return { id: 42, name, verified, grams_per_unit: 900, calories_per_100g: 200,
    protein_per_100g: 20, fat_per_100g: 8, carb_per_100g: 12 };
}
function changed(observation, raw = {}) {
  const item = normalizeItems([{ name: "鸡肉饭", grams: 300, count: 1, unit: "份", kcalPer100g: 260,
    protein: 20, fat: 10, carb: 20, components: [], ...raw }], { source: "image" })[0];
  const correction = { itemId: item.itemId, attempted: true, ...applyObservation(item, [observation]) };
  return { items: [item], recognitionMeta: { mode: "correct", correction } };
}
const noodle = { staple: "noodles", staple_shape: "long_strands", meat: "chicken" };
test("a generalized identity cannot be made specific again by a nutrition lookup", async () => {
  const result = changed({ staple: "rice", staple_shape: "distinct_grains", meat: "unclear" });
  const db = pool({ [result.items[0].name]: [row("猪肉排饭")] });
  const draft = await buildAnalyzeDraft(db, result);
  assert.equal(result.recognitionMeta.correction.action, "GENERALIZED");
  assert.equal(db.calls.length, 0);
  assert.equal(draft.items[0].displayName, result.items[0].name);
  assert.equal(draft.items[0].matched, false);
  assert.equal(draft.items[0].foodId, null);
  assert.equal(draft.totals.calories, null);
  assert.equal(draft.totals.protein, null);
});
test("a visual revision refuses alias matches and unverified historical estimates", async () => {
  for (const rows of [[row("猪肉面条")], [row("面条", 0)]]) {
    const db = pool({ 面条: rows });
    const draft = await buildAnalyzeDraft(db, changed(noodle, { name: "米饭" }));
    assert.equal(draft.items[0].displayName, "面条");
    assert.equal(draft.items[0].foodId, null);
    assert.equal(draft.totals.calories, null);
    assert.ok(db.calls.every(call => !/FIND_IN_SET|LIKE/.test(call.sql)));
  }
});
test("a canonical verified match can supply revised nutrients without reusing a different unit portion", async () => {
  const db = pool({ 面条: [row("面条")] });
  const draft = await buildAnalyzeDraft(db, changed(noodle, { name: "米饭" }));
  assert.equal(draft.items[0].grams, 300);
  assert.equal(draft.items[0].unitBased, false);
  assert.equal(draft.items[0].kcal, 600);
  assert.equal(draft.items[0].nutritionSource, "verified_database");
  assert.ok(draft.items[0].portion.confidence <= 0.25);
});
test("known rice remains a partial subtotal while a generalized meat component cannot alias to pork", async () => {
  const result = changed({ staple: "rice", staple_shape: "distinct_grains", meat: "unclear" }, {
    components: [{ name: "鸡肉", grams: 100, basis: "visible" }, { name: "米饭", grams: 200, basis: "visible" }]
  });
  const meat = result.items[0].components.find(part => part.name !== "米饭");
  const db = pool({ 米饭: [row("米饭")], [meat.name]: [row("熟猪肉")] });
  const draft = await buildAnalyzeDraft(db, result);
  assert.equal(draft.items[0].components.find(part => part.name === meat.name).foodId, null);
  assert.equal(draft.items[0].components.find(part => part.name === meat.name).kcal, null);
  assert.equal(draft.totals.calories, 400);
  assert.equal(draft.totals.nutritionCoverage.calories, "partial");
  assert.ok(db.calls.every(call => !/FIND_IN_SET|LIKE/.test(call.sql)));
});
test("first-pass generic meat shapes stay generic when the database aliases them to pork", async () => {
  const db = pool({ 肉排饭: [row("猪排饭")], 肉排: [row("熟猪排")], 米饭: [row("米饭")] });
  const items = normalizeItems([{ name: "肉排饭", grams: 300, kcalPer100g: 200,
    components: [{ name: "肉排", grams: 100, basis: "visible" }, { name: "米饭", grams: 200, basis: "visible" }] }], { source: "image" });
  const draft = await buildAnalyzeDraft(db, { items });
  assert.equal(draft.items[0].displayName, "肉排饭");
  assert.equal(draft.items[0].components[0].displayName, "肉排");
  assert.equal(draft.items[0].components[0].kcal, null);
  assert.equal(draft.items[0].kcal, 600);
  assert.ok(db.calls.every(call => call.params[0] === "米饭"));
});
test("an unspecified meat component cannot be identified as pork through an exact alias", async () => {
  const db = pool({ 肉: [row("熟猪肉")] });
  const items = normalizeItems([{ name: "配菜碗", grams: 150,
    components: [{ name: "肉", grams: 100, basis: "visible" }] }], { source: "image" });
  const draft = await buildAnalyzeDraft(db, { items });
  assert.equal(draft.items[0].components[0].displayName, "肉");
  assert.equal(draft.items[0].components[0].foodId, null);
  assert.ok(db.calls.every(call => call.params[0] !== "肉"));
});
test("a visual flag cannot invent salt or sugar and removal retains a whole-dish estimate", async () => {
  const items = normalizeItems([{ name: "炒饭", grams: 100, kcalPer100g: 200, protein: 6, fat: 8, carb: 26,
    componentCoverage: "complete", components: [{ name: "米饭", grams: 90, basis: "visible" },
      { name: "糖", grams: 5, basis: "visible" }, { name: "盐", grams: 5, basis: "visible" }] }], { source: "image" });
  const db = pool({ 米饭: [row("米饭")] });
  const draft = await buildAnalyzeDraft(db, { source: "image", items });
  assert.deepEqual(draft.items[0].components.map(part => part.name), ["米饭"]);
  assert.equal(draft.items[0].componentCoverage, "partial");
  assert.equal(draft.items[0].kcal, 200);
  assert.equal(draft.items[0].protein, 6);
  assert.ok(db.calls.every(call => !["盐", "糖"].includes(call.params[0])));
});
test("explicit ingredient notes survive photo filtering but questions and allergy notes do not confirm them", async () => {
  const items = normalizeItems([{ name: "炒饭", grams: 100,
    components: [{ name: "酱油", grams: 5, basis: "visible" }] }], { source: "image" });
  for (const [note, expected] of [["我加了5g酱油", true], ["酱油5克", true], ["是不是有酱油？", false], ["酱油过敏", false]]) {
    const draft = await buildAnalyzeDraft(pool({}), { source: "image", items }, { note });
    assert.equal(Boolean(draft.items[0].components?.some(part => part.name === "酱油")), expected, note);
  }
  const textDraft = await buildAnalyzeDraft(pool({}), { source: "text", items });
  assert.equal(textDraft.items[0].components[0].name, "酱油");
});
