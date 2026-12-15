"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const engine = require("../src/services/foodRecognitionEngine");
const correction = require("../src/services/foodRecognitionCorrection");
const config = () => ({ baseUrl: "http://127.0.0.1:12345/v1", apiKey: "fixture", model: "fixture" });
const crop = { imageBase64: "Y3JvcA==", imageMime: "image/jpeg", crop: { left: 10, top: 10, width: 200, height: 200 } };
const makeRecognizer = () => engine.createRecognizer({ getVisionConfig: config,
  preprocessImage: async () => ({ imageBase64: "ZnVsbA==", imageMime: "image/jpeg", transform: { left: 0, top: 0, width: 300, height: 300, originalWidth: 300, originalHeight: 300 }, metadata: { applied: false } }),
  cropDetail: async () => crop });
const fixture = (name = "鸡肉饭", components = ["米饭", "鸡肉"], box = [100, 100, 900, 900]) => engine.normalizeItems([{
  name, grams: 250, box, count: 1, unit: "份", kcalPer100g: 160, protein: 11, fat: 8, carb: 20,
  components: components.map((name, i) => ({ name, grams: i ? 100 : 150, basis: "visible", protein: 5 })),
  portion: { confidence: 0.7, rangeGrams: [200, 300] }
}], { withBoxes: true });
const observation = (staple, shape, meat) => [{ staple, staple_shape: shape, meat }];

test("independent crop may revise a rice/noodle label with matching visual shape, preserving ID and clearing old nutrition", async () => {
  const initial = fixture(), oldId = initial[0].itemId; let calls = 0, seen;
  initial[0].foodId = 27; initial[0].nutritionSource = "verified_database"; initial[0].confidence = 0.95; initial[0].components[0].confidence = 0.9;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", onRecognized: value => { seen = value; }, callModel: async options => {
    calls++;
    if (options.pass === "recognize") return initial;
    assert.equal(options.pass, "correct"); assert.equal(options.contextImageBase64, "ZnVsbA=="); assert.equal(options.imageBase64, crop.imageBase64);
    assert.doesNotMatch(options.systemPrompt, /鸡肉饭/); assert.ok(options.timeoutMs <= engine.DETAIL_TIMEOUT_MS);
    return observation("noodles", "long_strands", "chicken");
  } });
  assert.equal(calls, 2); assert.equal(result.items[0].name, "鸡肉和面条"); assert.equal(result.items[0].itemId, oldId);
  assert.deepEqual(result.items[0].box, [0.1, 0.1, 0.9, 0.9]); assert.equal(result.items[0].grams, 250);
  assert.deepEqual(result.items[0].components.map(p => p.name), ["面条", "鸡肉"]);
  assert.deepEqual([result.items[0].kcalPer100g, result.items[0].protein, result.items[0].fat, result.items[0].carb], [null, null, null, null]);
  assert.equal(result.items[0].foodId, undefined); assert.equal(result.items[0].nutritionSource, undefined);
  assert.equal(result.items[0].components[0].protein, null); assert.equal(result.items[0].portion.confidence, 0.25);
  assert.equal(result.items[0].confidence, 0.5); assert.equal(result.items[0].components[0].confidence, 0.5);
  assert.equal(result.items[0].portion.rangeGrams, null); assert.equal(result.items[0].componentCoverage, "partial");
  assert.equal(result.recognitionMeta.correction.action, "VISUAL_REVISION"); assert.equal(result.recognitionMeta.correction.accepted, true);
  assert.equal(result.recognitionMeta.correction.before, "鸡肉饭"); assert.equal(result.recognitionMeta.correction.after, "鸡肉和面条");
  assert.equal(seen.items[0].name, "鸡肉和面条");
});

test("contradictory meat guesses produce a generic label, not a claimed correction", async () => {
  const initial = fixture("鸡排饭", ["米饭", "鸡排"]), id = initial[0].itemId;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
    options.pass === "recognize" ? initial : observation("rice", "distinct_grains", "pork") });
  assert.equal(result.items[0].itemId, id); assert.equal(result.items[0].name, "肉类待确认和米饭");
  assert.deepEqual(result.items[0].components.map(p => p.name), ["米饭", "肉类待确认"]);
  assert.equal(result.items[0].kcalPer100g, null);
  assert.equal(result.recognitionMeta.correction.action, "GENERALIZED"); assert.equal(result.recognitionMeta.correction.accepted, false);
  assert.equal(result.recognitionMeta.correction.reason, "CONFLICT_ABSTAINED");
});

test("free-text notes never resolve a meat conflict without item-specific confirmation", async () => {
  for (const note of ["这是猪肉", "猪排饭", "不是猪肉", "可能是猪肉", "猪肉吗？", "猪肉不要",
    "猪肉过敏", "猪肉是给别人吃的", "我吃的是鸡排，猪排是她的"]) {
    const initial = fixture();
    const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", note, callModel: async options =>
      options.pass === "recognize" ? initial : observation("rice", "distinct_grains", "pork") });
    assert.equal(result.items[0].name, "肉类待确认和米饭"); assert.equal(result.recognitionMeta.correction.action, "GENERALIZED");
    assert.equal(result.recognitionMeta.correction.accepted, false); assert.equal(result.items[0].protein, null);
  }
});

test("malformed or shape-inconsistent candidates never modify first-pass results", async () => {
  for (const observed of [[], [{ staple: "noodles", staple_shape: "distinct_grains", meat: "pork" }], [{ staple: "noodles", staple_shape: "long_strands", meat: "lamb" }], [{ staple: "noodles", staple_shape: "long_strands", meat: "chicken", name: "乱加的字段" }]]) {
    const initial = fixture(), before = JSON.stringify(initial);
    const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options => options.pass === "recognize" ? initial : observed });
    assert.equal(JSON.stringify(result.items), before); assert.equal(result.recognitionMeta.correction.reason, "INVALID_OBSERVATION");
    assert.equal(result.recognitionMeta.correction.accepted, false);
  }
});

test("unclear or absent observation generalizes the old claims without being counted as a correct prediction", async () => {
  for (const [category, shape] of [["unclear", "unclear"], ["none_visible", "none_visible"]]) {
    const initial = fixture(); initial[0].confidence = 0.3; initial[0].components[0].confidence = 0.2;
    const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
      options.pass === "recognize" ? initial : observation(category, shape, category) });
    assert.equal(result.items[0].name, "肉类待确认和主食待确认");
    assert.deepEqual(result.items[0].components.map(part => part.name), ["主食待确认", "肉类待确认"]);
    assert.equal(result.items[0].confidence, 0.3); assert.equal(result.items[0].components[0].confidence, 0.2);
    assert.equal(result.recognitionMeta.correction.reason, "UNCERTAIN_ABSTAINED");
    assert.equal(result.recognitionMeta.correction.action, "GENERALIZED"); assert.equal(result.recognitionMeta.correction.accepted, false);
  }
});

test("a composite dish that cannot safely be changed to a new staple is generalized instead", async () => {
  const initial = fixture("饭团", ["米饭"]);
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
    options.pass === "recognize" ? initial : observation("noodles", "long_strands", "unclear") });
  assert.equal(result.items[0].name, "主食待确认"); assert.equal(result.recognitionMeta.correction.accepted, false);
  assert.equal(result.recognitionMeta.correction.action, "GENERALIZED"); assert.equal(result.recognitionMeta.correction.reason, "UNSAFE_VISUAL_ABSTAINED");
});

test("multiple initial meat or staple categories are flagged for review without silently changing a possible mixed dish", async () => {
  for (const [initial, observed] of [
    [fixture("鸡肉饭", ["猪肉", "米饭"]), observation("rice", "distinct_grains", "pork")],
    [fixture("牛肉面", ["牛肉", "米饭"]), observation("noodles", "long_strands", "beef")]
  ]) {
    const before = JSON.stringify(initial);
    const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options => options.pass === "recognize" ? initial : observed });
    assert.equal(JSON.stringify(result.items), before); assert.equal(result.recognitionMeta.correction.reason, "AMBIGUOUS_PRIOR");
    assert.equal(result.recognitionMeta.correction.action, "NONE"); assert.equal(result.recognitionMeta.correction.accepted, false);
  }
});

test("closed visual mappings fall back to generic staples without inventing a name or leaving a contradictory component", async () => {
  for (const [initial, name, components] of [
    [fixture("糯米饭", ["糯米饭"]), "主食待确认", ["主食待确认"]],
    [fixture("鸡肉饭", ["鸡肉", "饭团"]), "鸡肉和主食待确认", ["鸡肉", "主食待确认"]]
  ]) {
    const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
      options.pass === "recognize" ? initial : observation("noodles", "long_strands", "chicken") });
    assert.equal(result.items[0].name, name); assert.deepEqual(result.items[0].components.map(part => part.name), components);
    assert.equal(result.recognitionMeta.correction.reason, "UNSAFE_VISUAL_ABSTAINED");
    assert.equal(result.recognitionMeta.correction.action, "GENERALIZED");
    assert.equal(result.recognitionMeta.correction.accepted, false);
  }
});

test("uncertain meat generalizes a complex dish name while preserving observed non-meat ingredients", async () => {
  const initial = fixture("照烧鸡排饭", ["鸡排", "米饭", "鸡腿菇", "西兰花"]); const id = initial[0].itemId;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
    options.pass === "recognize" ? initial : observation("rice", "distinct_grains", "unclear") });
  assert.equal(result.items[0].itemId, id); assert.equal(result.items[0].name, "肉类待确认和米饭");
  assert.deepEqual(result.items[0].components.map(part => part.name), ["肉类待确认", "米饭", "鸡腿菇", "西兰花"]);
  assert.equal(result.recognitionMeta.correction.action, "GENERALIZED"); assert.equal(result.recognitionMeta.correction.accepted, false);
});

test("uncertain staple generalizes a complex name without inventing meat or another staple", async () => {
  const initial = fixture("糯米饭", ["糯米饭", "西兰花"]);
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
    options.pass === "recognize" ? initial : observation("unclear", "unclear", "none_visible") });
  assert.equal(result.items[0].name, "主食待确认");
  assert.deepEqual(result.items[0].components.map(part => part.name), ["主食待确认", "西兰花"]);
  assert.equal(result.recognitionMeta.correction.reason, "UNCERTAIN_ABSTAINED"); assert.equal(result.recognitionMeta.correction.accepted, false);
});

test("a staple revision combined with meat uncertainty records both outcomes", async () => {
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options =>
    options.pass === "recognize" ? fixture() : observation("noodles", "long_strands", "unclear") });
  assert.equal(result.items[0].name, "肉类待确认和面条");
  assert.deepEqual(result.items[0].components.map(part => part.name), ["面条", "肉类待确认"]);
  assert.equal(result.recognitionMeta.correction.action, "VISUAL_REVISION"); assert.equal(result.recognitionMeta.correction.accepted, true);
  assert.equal(result.recognitionMeta.correction.reason, "VISUAL_REVISION_WITH_ABSTENTION");
});

test("missing locations take the second call and skip correction", async () => {
  const initial = fixture("鸡肉饭", ["米饭", "鸡肉"], null); let calls = 0;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options => {
    calls++; if (options.pass === "recognize") return initial;
    assert.equal(options.pass, "locate"); return fixture();
  } });
  assert.equal(calls, 2); assert.equal(result.locationRetried, true);
  assert.equal(result.recognitionMeta.correction.reason, "LOCATION_PRIORITY"); assert.equal(result.recognitionMeta.correction.attempted, false);
});

test("identical dish boxes prioritize location and do not run a third pass", async () => {
  const initial = engine.normalizeItems([{ name: "鸡肉饭", grams: 150, box: [100, 100, 900, 900] },
    { name: "蔬菜面", grams: 200, box: [100, 100, 900, 900] }], { withBoxes: true });
  let calls = 0;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options => {
    calls++; if (options.pass === "recognize") return initial;
    assert.equal(options.pass, "locate"); return [];
  } });
  assert.equal(calls, 2); assert.equal(result.recognitionMeta.correction.reason, "LOCATION_PRIORITY");
  assert.equal(result.recognitionMeta.correction.attempted, false);
});

test("correction timeout and insufficient deadline keep the first result", async () => {
  const initial = fixture(), before = JSON.stringify(initial); let calls = 0;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options => {
    calls++; if (options.pass === "recognize") return initial;
    throw new engine.VisionError("VISION_TIMEOUT", "fixture");
  } });
  assert.equal(calls, 2); assert.equal(JSON.stringify(result.items), before); assert.equal(result.recognitionMeta.correction.reason, "VISION_TIMEOUT");
  calls = 0;
  const limited = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", deadlineAt: Date.now() + 11000, callModel: async () => { calls++; return fixture(); } });
  assert.equal(calls, 1); assert.equal(limited.recognitionMeta.correction.reason, "VISUAL_DEADLINE_EXCEEDED");
});

test("coarse fallback consumes the one extra call and skips correction", async () => {
  let calls = 0;
  const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: "correct", callModel: async options => {
    calls++; if (options.pass === "recognize") throw new engine.VisionError("VISION_BAD_OUTPUT", "fixture");
    assert.equal(options.pass, "coarse"); return fixture();
  } });
  assert.equal(calls, 2); assert.equal(result.recognitionMeta.correction.reason, "COARSE_FALLBACK");
  assert.equal(result.recognitionMeta.correction.attempted, false); assert.equal(result.items[0].protein, null);
});

test("the existing compact and legacy modes do not initiate correction", async () => {
  for (const mode of ["compact", "legacy"]) {
    let calls = 0;
    const result = await makeRecognizer().analyzeMealImage({ imageBase64: "source", recognitionMode: mode, callModel: async () => { calls++; return fixture(); } });
    assert.equal(calls, 1); assert.equal(result.recognitionMeta.mode, mode); assert.equal(result.recognitionMeta.correction, undefined);
  }
});

test("correction request sends full and crop views with a bounded response budget", async () => {
  let request;
  const recognizer = engine.createRecognizer({ getVisionConfig: config, fetchImpl: async (url, init) => {
    request = JSON.parse(init.body);
    return { ok: true, text: async () => JSON.stringify({ choices: [{ message: { content: JSON.stringify({ items: observation("rice", "distinct_grains", "unclear") }) }, finish_reason: "stop" }] }) };
  } });
  const items = await recognizer.callVisionModel({ imageBase64: crop.imageBase64, imageMime: crop.imageMime,
    contextImageBase64: "ZnVsbA==", contextImageMime: "image/jpeg", systemPrompt: correction.CORRECTION_SYSTEM_PROMPT, rawItems: true, pass: "correct" });
  assert.equal(request.max_tokens, 700); assert.equal(items[0].staple, "rice");
  assert.equal(request.response_format.type, "json_schema");
  assert.deepEqual(request.response_format.json_schema.schema.required, ["items"]);
  assert.deepEqual(request.response_format.json_schema.schema.properties.items.items.required, ["staple", "staple_shape", "meat"]);
  const user = request.messages[1].content;
  assert.equal(user.filter(part => part.type === "image_url").length, 2);
  assert.equal(user[1].image_url.url, "data:image/jpeg;base64,ZnVsbA=="); assert.equal(user[2].image_url.url, `data:image/jpeg;base64,${crop.imageBase64}`);
});

test("bread, egg and surface descriptions do not falsely trigger species or noodle changes", () => {
  const [bread] = fixture("鸡蛋面包", ["鸡蛋", "面包"]);
  assert.deepEqual(correction.itemMeats(bread), []); assert.deepEqual(correction.itemStaples(bread), []);
  assert.equal(correction.selectTarget([bread]), null);
});

test("mushroom names do not masquerade as meat, while real meat in a mixed name remains detectable", () => {
  for (const mushroom of ["鸡腿菇", "鸡腿菌", "鸡枞菌", "鸡纵菌", "鸡油菌", "牛肝菌", "牛肝菇", "牛肚菌"]) {
    const [item] = fixture(mushroom, [mushroom]);
    assert.deepEqual(correction.itemMeats(item), [], mushroom);
    assert.equal(correction.selectTarget([item]), null, mushroom);
  }
  const [mixed] = fixture("鸡腿菇炒鸡肉", ["鸡腿菇", "牛肝菌", "鸡肉"]);
  assert.deepEqual(correction.itemMeats(mixed), ["chicken"]);
});
