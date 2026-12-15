"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const engine = require("../src/services/foodRecognitionEngine");
const correction = require("../src/services/foodRecognitionCorrection");
const config = () => ({ baseUrl: "http://127.0.0.1:12345/v1", apiKey: "fixture", model: "fixture" });
const prepared = { imageBase64: "ZnVsbA==", imageMime: "image/jpeg",
  transform: { left: 0, top: 0, width: 300, height: 300, originalWidth: 300, originalHeight: 300 }, metadata: { applied: false } };
const crop = { imageBase64: "Y3JvcA==", imageMime: "image/jpeg", crop: { left: 10, top: 10, width: 200, height: 200 } };
const recognizer = (extra = {}) => engine.createRecognizer({ getVisionConfig: config, preprocessImage: async () => prepared, cropDetail: async () => crop, ...extra });
const component = (name, grams, extra = {}) => ({ name, grams, basis: "visible", kcalPer100g: 120, protein: 3, fat: 1, carb: 24, ...extra });
const fixture = (extra = {}) => engine.normalizeItems([{ name: "鸡排饭", grams: 300, count: 1, unit: "份", box: [100, 100, 900, 900],
  kcalPer100g: 180, protein: 12, fat: 8, carb: 20, components: [component("鸡排", 100), component("米饭", 180), component("西兰花", 20)],
  portion: { confidence: 0.7, rangeGrams: [250, 350] }, ...extra }], { withBoxes: true, source: "image" });
const observation = (extra = {}) => [{ staple: "rice", staple_shape: "distinct_grains", meat: "chicken", meat_evidence: "surface_only", broth: "not_visible", ...extra }];

test("balanced uses a compact evidence prompt and preserves known partial nutrients in one ordinary staple pass", async () => {
  const initial = fixture({ name: "番茄炒饭", components: [component("米饭", 220), component("番茄", 50)] });
  let calls = 0;
  const result = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", callModel: async options => {
    calls++; assert.equal(options.systemPrompt, engine.COMPACT_IMAGE_SYSTEM_PROMPT);
    assert.equal(engine.BALANCED_IMAGE_SYSTEM_PROMPT, engine.COMPACT_IMAGE_SYSTEM_PROMPT);
    return initial;
  } });
  assert.equal(calls, 1); assert.equal(result.recognitionMeta.mode, "balanced");
  assert.equal(result.recognitionMeta.correction.attempted, false);
  assert.equal(result.items[0].componentCoverage, "partial");
  assert.equal(result.items[0].components[0].kcalPer100g, 120);
  assert.equal(result.items[0].kcalPer100g, 180);
});

test("balanced targets the largest mixed bowl, unsupported compound staple names and surface meat before plain staples", () => {
  for (const [name, components] of [["米饭", [component("米饭", 300)]], ["面条", []],
    ["鸡蛋面包", [component("鸡蛋", 20), component("面包", 100)]]]) {
    assert.equal(correction.selectBalancedTarget(fixture({ name, components })), null, name);
  }
  const cutlet = fixture()[0], conflict = fixture({ name: "牛肉面", components: [component("牛肉", 100), component("米饭", 200)] })[0];
  assert.equal(correction.selectBalancedTarget([cutlet, conflict]), conflict);
  const smaller = fixture({ name: "鸡肉饭", grams: 200, components: [component("鸡肉", 100), component("米饭", 100)] })[0];
  const larger = fixture({ name: "牛肉面", grams: 400, components: [component("牛肉", 100), component("面条", 300)] })[0];
  assert.equal(correction.selectBalancedTarget([smaller, larger]), larger);
  assert.ok(correction.selectBalancedTarget(fixture({ name: "盖浇饭", components: [component("青菜", 300)] })));
  for (const name of ["烤鸭饭", "照烧鸭肉盖饭"]) {
    assert.ok(correction.selectBalancedTarget(fixture({ name, components: [component("鸭肉", 100), component("米饭", 200)] })), name);
  }
});

test("same-model agreement cannot establish a meat species from a browned cutlet surface", async () => {
  const initial = fixture({ name: "鸭排饭", components: [component("鸭排", 100), component("米饭", 180), component("西兰花", 20)] });
  const oldId = initial[0].itemId, rice = initial[0].components[1], vegetables = initial[0].components[2];
  let calls = 0, checkpoint;
  const result = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", onRecognized: value => { checkpoint = value; }, callModel: async options => {
    calls++;
    if (options.pass === "recognize") return initial;
    assert.equal(options.pass, "correct"); assert.equal(options.contextImageBase64, prepared.imageBase64);
    assert.equal(options.systemPrompt, correction.BALANCED_CORRECTION_SYSTEM_PROMPT);
    assert.doesNotMatch(options.systemPrompt, /鸭排饭/);
    return observation({ meat: "duck" });
  } });
  assert.equal(calls, 2); assert.equal(result.items[0].itemId, oldId);
  assert.equal(result.items[0].name, "肉排和米饭");
  assert.deepEqual(result.items[0].components.map(part => part.name), ["肉排", "米饭", "西兰花"]);
  assert.equal(result.items[0].components[0].kcalPer100g, null);
  assert.equal(result.items[0].components[1], rice); assert.equal(result.items[0].components[2], vegetables);
  assert.equal(result.items[0].components[1].kcalPer100g, 120); assert.equal(result.items[0].components[2].protein, 3);
  assert.equal(result.items[0].kcalPer100g, null); assert.equal(result.items[0].componentCoverage, "partial");
  assert.equal(result.items[0].grams, 300); assert.deepEqual(result.items[0].portion.rangeGrams, [250, 350]);
  assert.equal(result.recognitionMeta.correction.accepted, false); assert.equal(result.recognitionMeta.correction.action, "GENERALIZED");
  assert.equal(result.recognitionMeta.correction.reason, "UNSUPPORTED_SPECIES_GENERALIZED");
  assert.equal(checkpoint.items[0].name, "肉排和米饭");
});

test("a conflicting species remains a natural meat category even when the reviewer claims distinctive anatomy", () => {
  const [item] = fixture();
  const outcome = correction.applyBalancedObservation(item, observation({ meat: "pork", meat_evidence: "distinctive_anatomy" }));
  assert.equal(item.name, "肉排和米饭"); assert.equal(outcome.action, "GENERALIZED"); assert.equal(outcome.accepted, false);
  assert.ok(!item.name.includes("猪"));
});

test("occlusion or uncertainty in the second view never erases an initially visible staple", () => {
  for (const staple of ["none_visible", "unclear"]) {
    const [item] = fixture();
    correction.applyBalancedObservation(item, observation({ staple, staple_shape: staple, meat: "unclear", meat_evidence: "unclear" }));
    assert.equal(item.name, "肉排和米饭");
    assert.equal(item.components.find(part => part.name === "米饭").kcalPer100g, 120);
    assert.ok(!JSON.stringify(item).includes("主食待确认"));
  }
});

test("visible broth with no visible staple generalizes a bowl without inventing noodles or losing the other ingredients", () => {
  const [item] = fixture({ name: "鸡肉盖饭", components: [component("鸡胸肉", 200), component("米饭", 80), component("青葱", 20)] });
  const meat = item.components[0], garnish = item.components[2];
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "none_visible", staple_shape: "none_visible", meat_evidence: "exposed_flesh", broth: "visible" }));
  assert.equal(item.name, "鸡肉配菜汤"); assert.equal(outcome.action, "GENERALIZED"); assert.equal(outcome.accepted, false);
  assert.equal(outcome.reason, "VISIBLE_BROTH_STAPLE_UNCONFIRMED");
  assert.deepEqual(item.components.map(part => part.name), ["鸡胸肉", "主食", "青葱"]);
  assert.equal(item.components[1].basis, "inferred"); assert.equal(item.components[1].kcalPer100g, null);
  assert.equal(item.components[0], meat); assert.equal(item.components[2], garnish);
  assert.equal(item.componentCoverage, "partial"); assert.ok(!JSON.stringify(item).includes("面条"));
});

test("broth uncertainty and explicitly liquid-compatible rice dishes do not refute the initial staple", () => {
  for (const [name, broth] of [["鸡肉饭", "unclear"], ["鸡肉泡饭", "visible"], ["鸡肉汤饭", "visible"]]) {
    const [item] = fixture({ name, components: [component("鸡肉", 200), component("米饭", 100)] }), before = JSON.stringify(item);
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "none_visible", staple_shape: "none_visible", meat_evidence: "exposed_flesh", broth }));
    assert.equal(outcome.action, "NONE"); assert.equal(JSON.stringify(item), before);
  }
});

test("explicit distinguishing meat anatomy and a matching staple retain the initial identity and estimates", () => {
  const [item] = fixture(), before = JSON.stringify(item);
  const outcome = correction.applyBalancedObservation(item, observation({ meat_evidence: "distinctive_anatomy" }));
  assert.equal(outcome.action, "NONE"); assert.equal(JSON.stringify(item), before);
});

test("an existing fish generalization keeps the agreed broad fish category instead of land meat", () => {
  const [item] = fixture({ name: "烤鱼配炒面", components: [component("鱼排", 100), component("炒面", 180), component("青菜", 20)] });
  const noodle = item.components[1], vegetables = item.components[2];
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "fish", meat_evidence: "exposed_flesh" }));
  assert.equal(outcome.action, "GENERALIZED"); assert.equal(outcome.reason, "FISH_CATEGORY_GENERALIZED");
  assert.equal(item.name, "鱼肉和面条"); assert.equal(item.components[0].name, "鱼肉");
  assert.equal(item.components[1], noodle); assert.equal(item.components[2], vegetables);
  assert.deepEqual(correction.itemMeats(item), ["fish"]);
});

test("agreement on fish does not prove a particular fish species or downgrade it to land meat", () => {
  for (const species of ["鳕鱼", "三文鱼", "鲈鱼"]) {
    const [item] = fixture({ name: `香煎${species}排配炒面`, components: [component(`${species}排`, 100), component("炒面", 180), component("青菜", 20)] });
    const noodle = item.components[1], vegetables = item.components[2];
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "fish", meat_evidence: "exposed_flesh" }));
    assert.equal(item.name, "鱼肉和面条"); assert.equal(outcome.action, "GENERALIZED"); assert.equal(outcome.accepted, false);
    assert.equal(outcome.reason, "FISH_CATEGORY_GENERALIZED"); assert.equal(item.components[0].name, "鱼肉");
    assert.equal(item.components[0].kcalPer100g, null); assert.equal(item.kcalPer100g, null);
    assert.equal(item.components[1], noodle); assert.equal(item.components[2], vegetables);
    assert.deepEqual(correction.itemMeats(item), ["fish"]);
  }
});

test("ordinary fish categories and fish species do not gain a new generalization or lose known nutrition", () => {
  for (const fish of ["鱼肉", "三文鱼", "金枪鱼"]) {
    const [item] = fixture({ name: `${fish}饭`, components: [component(fish, 100), component("米饭", 200)] }), before = JSON.stringify(item);
    const outcome = correction.applyBalancedObservation(item, observation({ meat: "fish", meat_evidence: "exposed_flesh" }));
    assert.equal(outcome.action, "NONE", fish); assert.equal(JSON.stringify(item), before, fish);
  }
});

test("exposed flesh still cannot establish chicken pork beef or duck cutlet species", () => {
  for (const [meat, observed] of [["鸡排", "chicken"], ["猪排", "pork"], ["牛排", "beef"], ["鸭排", "duck"]]) {
    const [item] = fixture({ name: `${meat}饭`, components: [component(meat, 100), component("米饭", 200)] });
    const outcome = correction.applyBalancedObservation(item, observation({ meat: observed, meat_evidence: "exposed_flesh" }));
    assert.equal(outcome.action, "GENERALIZED"); assert.equal(item.name, "肉排和米饭"); assert.deepEqual(correction.itemMeats(item), []);
  }
});

test("a conflicting or unclear reviewer cannot establish fish, and a vegetarian dish never gains fish", () => {
  for (const meat of ["chicken", "unclear", "none_visible"]) {
    const [item] = fixture({ name: "鱼排饭", components: [component("鱼排", 100), component("米饭", 200)] });
    const outcome = correction.applyBalancedObservation(item, observation({ meat, meat_evidence: "exposed_flesh" }));
    assert.equal(outcome.action, "GENERALIZED"); assert.deepEqual(correction.itemMeats(item), []);
  }
  const [item] = fixture({ name: "蔬菜炒面", components: [component("炒面", 250), component("青菜", 50)] }), before = JSON.stringify(item);
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "fish", meat_evidence: "exposed_flesh" }));
  assert.equal(outcome.action, "NONE"); assert.equal(JSON.stringify(item), before);
});

test("positive noodle shape can resolve a sole title-component conflict without discarding unrelated ingredient nutrition", () => {
  const [item] = fixture({ name: "牛肉饭", components: [component("牛肉", 100), component("面条", 180), component("青菜", 20)] });
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "beef", meat_evidence: "distinctive_anatomy" }));
  assert.equal(item.name, "牛肉和面条"); assert.equal(outcome.action, "VISUAL_REVISION"); assert.equal(outcome.accepted, true);
  assert.equal(item.components[1].name, "面条"); assert.equal(item.components[1].kcalPer100g, 120);
  assert.equal(item.components[2].kcalPer100g, 120); assert.equal(item.kcalPer100g, null);
});

test("a positive staple revision drops unverified preparation while preserving ordinary meat without a species conflict", () => {
  const [item] = fixture({ name: "鸡肉盖浇饭", components: [component("鸡胸肉", 200), component("米饭", 80), component("青葱", 20)] });
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat_evidence: "exposed_flesh" }));
  assert.equal(item.name, "鸡肉和面条"); assert.equal(outcome.action, "VISUAL_REVISION"); assert.equal(outcome.accepted, true);
  assert.deepEqual(item.components.map(part => part.name), ["鸡胸肉", "面条", "青葱"]);
  assert.equal(item.components[0].kcalPer100g, 120); assert.equal(item.components[1].kcalPer100g, null);
  assert.equal(item.components[2].kcalPer100g, 120);
});

test("a modified meat-cut rice name and its rice component revise together on positive noodle evidence", () => {
  const [item] = fixture({ name: "照烧鸡排饭" }), id = item.itemId, vegetables = item.components[2];
  item.foodId = 42; item.components[0].foodId = 43; item.components[1].foodId = 44;
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "beef", meat_evidence: "exposed_flesh" }));
  assert.equal(item.name, "肉排和面条");
  assert.equal(outcome.action, "VISUAL_REVISION"); assert.equal(outcome.reason, "VISUAL_REVISION_WITH_ABSTENTION"); assert.equal(outcome.accepted, true);
  assert.deepEqual(item.components.map(part => part.name), ["肉排", "面条", "西兰花"]);
  assert.equal(item.itemId, id); assert.equal(item.grams, 300); assert.deepEqual(item.box, [0.1, 0.1, 0.9, 0.9]);
  assert.equal(item.components[2], vegetables); assert.equal(vegetables.kcalPer100g, 120);
  for (const changed of [item, item.components[0], item.components[1]]) {
    assert.deepEqual([changed.kcalPer100g, changed.protein, changed.fat, changed.carb], [null, null, null, null]);
    assert.equal(changed.foodId, undefined);
  }
});

test("bounded meat-cut rice grammar handles cooking modifiers without generalizing every rice suffix", () => {
  for (const [name, meat] of [["黑椒牛扒饭", "牛扒"], ["香煎鸡胸饭", "鸡胸"], ["蜜汁鸭腿饭", "鸭腿"], ["酱烤猪肉排米饭", "猪肉排"]]) {
    const [item] = fixture({ name, components: [component(meat, 100), component("米饭", 180), component("青菜", 20)] });
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "unclear", meat_evidence: "surface_only" }));
    assert.equal(outcome.action, "VISUAL_REVISION", name); assert.ok(item.name.endsWith("和面条"), name);
    assert.deepEqual(item.components.map(part => part.name).slice(1), ["面条", "青菜"], name);
  }
});

test("a sole parent staple can be corrected while opposite mixed components remain separate uncertain candidates", () => {
  const [item] = fixture({ name: "照烧牛肉饭", components: [component("牛肉", 100), component("米饭", 80), component("面条", 100), component("青菜", 20)] });
  const noodle = item.components[2], vegetables = item.components[3], id = item.itemId;
  item.components[1].foodId = 44; item.components[1].confidence = 0.95;
  const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "beef", meat_evidence: "exposed_flesh" }));
  assert.equal(item.name, "面条配菜"); assert.equal(outcome.action, "VISUAL_REVISION"); assert.equal(outcome.accepted, true);
  assert.equal(item.itemId, id); assert.equal(item.grams, 300); assert.equal(item.componentCoverage, "partial");
  assert.deepEqual(item.components.map(part => part.name), ["肉类", "米饭", "面条", "青菜"]);
  assert.deepEqual(item.components.map(part => part.grams), [100, 80, 100, 20]);
  assert.equal(item.components[1].basis, "inferred"); assert.ok(item.components[1].confidence <= 0.3);
  assert.deepEqual([item.components[1].kcalPer100g, item.components[1].protein, item.components[1].fat, item.components[1].carb], [null, null, null, null]);
  assert.equal(item.components[1].foodId, undefined);
  assert.equal(item.components[2], noodle); assert.equal(item.components[3], vegetables);
  assert.equal(noodle.kcalPer100g, 120); assert.equal(vegetables.kcalPer100g, 120); assert.equal(item.kcalPer100g, null);
});

test("an unsupported single-staple compound parent safely falls back to the observed category", () => {
  for (const name of ["照烧牛肉饭", "香煎鸡肉饭"]) {
    const meat = name.includes("牛") ? "牛肉" : "鸡肉";
    const [item] = fixture({ name, components: [component(meat, 100), component("米饭", 180), component("青菜", 20)] });
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: name.includes("牛") ? "beef" : "chicken", meat_evidence: "exposed_flesh" }));
    assert.equal(item.name, "面条配菜", name); assert.equal(outcome.action, "VISUAL_REVISION");
    assert.deepEqual(item.components.map(part => part.name).slice(1), ["面条", "青菜"]);
    assert.equal(item.components[1].grams, 180); assert.equal(item.components[1].kcalPer100g, null);
  }
});

test("a generic parent can legitimately contain rice and noodles without one view deleting either", () => {
  for (const name of ["双主食配菜", "米饭和面条"]) {
    const [item] = fixture({ name, components: [component("米饭", 150), component("面条", 150)] }), before = JSON.stringify(item);
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "none_visible", meat_evidence: "unclear" }));
    assert.equal(outcome.action, "NONE"); assert.equal(JSON.stringify(item), before);
  }
});

test("shaped or filled food conflicts are explicit and do not blindly rename their staple or preserve high confidence", () => {
  for (const name of ["饭团", "糯米饭", "寿司", "蛋包饭", "面包", "包子"]) {
    const [item] = fixture({ name, confidence: 0.95, components: [component("米饭", 300)] });
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "none_visible", meat_evidence: "unclear" }));
    assert.equal(outcome.reason, "SHAPED_STAPLE_CONFLICT", name); assert.equal(outcome.action, "NONE"); assert.equal(outcome.accepted, false);
    assert.equal(item.name, name); assert.ok(item.confidence <= 0.5); assert.equal(item.components[0].name, "米饭");
  }
});

test("a real mixed staple dish and an unmappable dish name are preserved without expanding uncertainty", () => {
  for (const extra of [{ name: "米饭和面条", components: [component("米饭", 150), component("面条", 150)] },
    { name: "饭团", components: [component("米饭", 300)] }, { name: "糯米饭", components: [component("米饭", 300)] },
    { name: "蛋包饭", components: [component("米饭", 300)] }]) {
    const [item] = fixture(extra), before = JSON.stringify(item);
    const outcome = correction.applyBalancedObservation(item, observation({ staple: "noodles", staple_shape: "long_strands", meat: "none_visible", meat_evidence: "unclear" }));
    assert.equal(outcome.action, "NONE"); assert.equal(JSON.stringify(item), before);
  }
});

test("malformed, contradictory shape and unsupported evidence observations do not mutate the first pass", () => {
  for (const observed of [[], observation({ staple_shape: "long_strands" }), observation({ meat_evidence: "guessed" }),
    observation({ meat: "unclear", meat_evidence: "distinctive_anatomy" }), observation({ broth: "sauce" }), observation({ extra: "injected" })]) {
    const [item] = fixture(), before = JSON.stringify(item);
    assert.equal(correction.applyBalancedObservation(item, observed).reason, "INVALID_OBSERVATION");
    assert.equal(JSON.stringify(item), before);
  }
});

test("natural meat names preserve the visible cut shape and staple while changed identities lose stale bindings", () => {
  for (const [name, meat, expected] of [["猪肉片面", "猪肉片", "肉片和面条"], ["鸡丁饭", "鸡丁", "肉丁和米饭"], ["牛肉丝饭", "牛肉丝", "肉丝和米饭"]]) {
    const [item] = fixture({ name, components: [component(meat, 100), component("米饭", 200)] });
    item.foodId = 42; item.nutritionSource = "verified_database"; item.components[0].foodId = 43;
    correction.applyBalancedObservation(item, observation({ staple: "none_visible", staple_shape: "none_visible", meat: meat.includes("猪") ? "chicken" : "pork", meat_evidence: "exposed_flesh" }));
    assert.equal(item.name, expected); assert.equal(item.foodId, undefined); assert.equal(item.nutritionSource, undefined);
    assert.equal(item.components[0].foodId, undefined); assert.equal(item.components[1].kcalPer100g, 120);
  }
});

test("balanced gives missing or duplicate locations the sole extra call and never starts correction", async () => {
  for (const initial of [fixture({ box: null }), [...fixture(), ...fixture({ name: "蔬菜", components: [] })]]) {
    let calls = 0;
    const result = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", callModel: async options => {
      calls++; if (calls === 1) return initial; assert.equal(options.pass, "locate"); return [];
    } });
    assert.equal(calls, 2); assert.equal(result.recognitionMeta.passes.length, 2);
    assert.equal(result.recognitionMeta.correction.reason, "LOCATION_PRIORITY");
  }
});

test("balanced fallback owns the second call and a correction failure keeps usable first-pass nutrients", async () => {
  let calls = 0;
  const fallback = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", callModel: async options => {
    calls++; if (calls === 1) throw new engine.VisionError("VISION_BAD_OUTPUT", "fixture");
    assert.equal(options.pass, "coarse"); return fixture();
  } });
  assert.equal(calls, 2); assert.equal(fallback.recognitionMeta.correction.reason, "COARSE_FALLBACK");
  calls = 0;
  const initial = fixture(), before = JSON.stringify(initial);
  const failure = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", callModel: async options => {
    calls++; if (calls === 1) return initial;
    throw new engine.VisionError("VISION_TIMEOUT", "fixture");
  } });
  assert.equal(calls, 2); assert.equal(JSON.stringify(failure.items), before);
  assert.equal(failure.recognitionMeta.correction.reason, "VISION_TIMEOUT");
});

test("balanced caps total deadline at 105 seconds and preserves the segmentation reserve", async t => {
  const originalNow = Date.now; let now = 100000, calls = 0;
  Date.now = () => now; t.after(() => { Date.now = originalNow; });
  const result = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", deadlineAt: now + 999999, callModel: async options => {
    calls++; if (calls === 1) { assert.equal(options.timeoutMs, 60000); now += 60000; return fixture(); }
    assert.equal(options.timeoutMs, 25000); return observation();
  } });
  assert.equal(calls, 2); assert.equal(result.recognitionMeta.passes.length, 2);
  calls = 0;
  const limited = await recognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "balanced", deadlineAt: now + 11000, callModel: async () => { calls++; return fixture(); } });
  assert.equal(calls, 1); assert.equal(limited.recognitionMeta.correction.reason, "VISUAL_DEADLINE_EXCEEDED");
});

test("balanced model transport sends its strict evidence schema with one full and one crop image", async () => {
  let request;
  const client = recognizer({ fetchImpl: async (_url, init) => {
    request = JSON.parse(init.body);
    return new Response(JSON.stringify({ choices: [{ message: { content: JSON.stringify({ items: observation() }) }, finish_reason: "stop" }] }));
  } });
  const observed = await client.callVisionModel({ imageBase64: crop.imageBase64, contextImageBase64: prepared.imageBase64,
    systemPrompt: correction.BALANCED_CORRECTION_SYSTEM_PROMPT, rawItems: true, pass: "correct" });
  assert.equal(observed[0].meat_evidence, "surface_only"); assert.equal(request.max_tokens, 700);
  assert.deepEqual(request.response_format.json_schema.schema.properties.items.items.required, ["staple", "staple_shape", "meat", "meat_evidence", "broth"]);
  assert.equal(request.messages[1].content.filter(part => part.type === "image_url").length, 2);
  assert.deepEqual(correction.CORRECTION_RESPONSE_FORMAT.json_schema.schema.properties.items.items.required, ["staple", "staple_shape", "meat"]);
});

test("legacy remains default and correct retains its existing abstention behavior", async t => {
  const previous = process.env.FOOD_RECOGNITION_MODE;
  delete process.env.FOOD_RECOGNITION_MODE;
  t.after(() => { if (previous === undefined) delete process.env.FOOD_RECOGNITION_MODE; else process.env.FOOD_RECOGNITION_MODE = previous; });
  let calls = 0;
  const result = await recognizer({ preprocessImage: () => assert.fail("legacy must preserve input") }).analyzeMealImage({ imageBase64: "source", callModel: async options => {
    calls++; assert.equal(options.systemPrompt, engine.LEGACY_IMAGE_SYSTEM_PROMPT); return fixture();
  } });
  assert.equal(calls, 1); assert.equal(result.recognitionMeta.mode, "legacy");
  const [item] = fixture();
  correction.applyObservation(item, [{ staple: "none_visible", staple_shape: "none_visible", meat: "unclear" }]);
  assert.equal(item.name, "肉类待确认和主食待确认");
});
