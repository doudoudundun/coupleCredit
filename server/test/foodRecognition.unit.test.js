"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const sharp = require("sharp");
const engine = require("../src/services/foodRecognitionEngine");
const images = require("../src/services/foodImagePreprocessing");
const protocol = require("../src/services/localVisionPipelineProtocol");
const { normalizeItems, createRecognizer } = engine;
const config = () => ({ baseUrl: "http://127.0.0.1:12345/v1", apiKey: "fixture", model: "fixture" });
const normalize = raw => normalizeItems(raw, { withBoxes: true });
const fixture = (extra = {}) => normalize([{ name: "番茄炒蛋", grams: 200, confidence: 0.8, box: [100, 100, 900, 900], ...extra }]);
const part = (name, grams, extra = {}) => ({ name, grams, confidence: 0.8, basis: "visible", ...extra });
async function image(black = false) {
  const content = await sharp({ create: { width: 200, height: 120, channels: 3, background: black ? "black" : "#ec9544" } }).png().toBuffer();
  return (await sharp(content).extend({ top: 40, bottom: 40, left: 0, right: 0, background: "black" }).png().toBuffer()).toString("base64");
}
function checkpoint(items, recognitionMeta) {
  const request = { profile: "food", batchId: "0123456789abcdef", imageSha256: "a".repeat(64) };
  const frame = { version: 2, type: "recognized", batchId: request.batchId, imageSha256: request.imageSha256,
    recognized: { source: "image", items, ...(recognitionMeta ? { recognitionMeta } : {}) } };
  return protocol.checkpoint(frame, request);
}

test("nutrition unknown is null while explicit numeric zero survives at parent and component levels", () => {
  const [item] = fixture({ confidence: 0, kcalPer100g: null, protein: "", fat: false, carb: 0,
    components: [part("鸡蛋", 80, { kcalPer100g: null, protein: "", fat: false, carb: "0", confidence: 0 })] });
  assert.equal(item.confidence, 0);
  assert.deepEqual([item.kcalPer100g, item.protein, item.fat, item.carb], [null, null, null, 0]);
  assert.deepEqual([item.components[0].kcalPer100g, item.components[0].protein, item.components[0].fat, item.components[0].carb], [null, null, null, 0]);
  assert.equal(item.components[0].confidence, 0);
});
test("implausible nutrient values and coercible non-numbers are rejected", () => {
  const [item] = fixture({ kcalPer100g: 1001, protein: 101, fat: -1, carb: [], components: [part("鸡蛋", 30, { protein: true, fat: 200 })] });
  assert.deepEqual([item.kcalPer100g, item.protein, item.fat, item.carb], [null, null, null, null]);
  assert.equal(item.components[0].protein, null); assert.equal(item.components[0].fat, null);
});
test("unobserved seasoning is suppressed and unknown component mass is never replaced with 100g", () => {
  const [item] = fixture({ components: [part("鸡蛋", 80), part("蒜", 3, { basis: "inferred" }), part("糖", 4, { basis: "inferred" }), part("酱汁", null), part("鸡蛋", 80)] });
  assert.deepEqual(item.components.map(p => p.name), ["鸡蛋", "酱汁"]);
  assert.equal(item.components[1].grams, null);
  assert.equal(item.componentCoverage, "partial");
});
test("a negative user note does not count as confirming a hidden ingredient", () => {
  const raw = [{ name: "炒蛋", grams: 100, components: [part("糖", 3, { basis: "inferred" }), part("花生油", 5, { basis: "inferred" })] }];
  assert.equal(normalizeItems(raw, { text: "没有放糖，不加花生油" })[0].components.length, 0);
  assert.equal(normalizeItems(raw, { text: "放了糖和花生油" })[0].components.length, 2);
});
test("an opaque wrapper does not prove its inferred filling, while visible cut fillings and explicit descriptions remain usable", () => {
  const raw = [{ name: "小笼包", grams: 100, componentCoverage: "complete", components: [part("面皮", 50), part("肉馅", 50, { basis: "inferred" })] }];
  const closed = normalize(raw)[0];
  assert.deepEqual(closed.components.map(p => p.name), ["面皮"]); assert.equal(closed.componentCoverage, "partial");
  assert.equal(normalizeItems(raw, { text: "肉馅50克", withBoxes: true })[0].components.length, 2);
  assert.equal(normalize([{ ...raw[0], components: [part("面皮", 50), part("肉馅", 50)] }])[0].components.length, 2);
  assert.equal(normalize([{ name: "包菜炒肉", grams: 100, components: [part("蔬菜", 20, { basis: "inferred" })] }])[0].components.length, 1);
});
test("complete coverage requires known visible masses close to the parent mass", () => {
  assert.equal(fixture({ componentCoverage: "complete", components: [part("蛋", 100), part("番茄", 100)] })[0].componentCoverage, "complete");
  for (const components of [[part("蛋", 20)], [part("蛋", 190)], [part("蛋", 300)], [part("蛋", 200, { basis: "inferred" })], [part("蛋", null)]]) {
    assert.equal(fixture({ componentCoverage: "complete", components })[0].componentCoverage, "partial");
  }
  assert.equal(fixture({ componentCoverage: "complete", components: [part("蛋", 190), part("油", 10, { basis: "inferred" })] })[0].componentCoverage, "partial");
});
test("portion explicitly distinguishes cooked weight, uncertainty and a compatibility fallback", () => {
  const [unknown] = fixture({ grams: null, portion: { confidence: 0 } });
  assert.equal(unknown.grams, 100); assert.equal(unknown.portion.source, "default_estimate");
  assert.equal(unknown.portion.basis, "cooked_edible_weight"); assert.equal(unknown.portion.confidence, 0);
  assert.match(unknown.portion.notes, /需用户确认/);
  assert.deepEqual(fixture({ portion: { rangeGrams: [150, 250] } })[0].portion.rangeGrams, [150, 250]);
  assert.equal(fixture({ portion: { rangeGrams: [250, 300] } })[0].portion.rangeGrams, null);
  assert.equal(normalizeItems([{ name: "蛋", grams: 50 }], { source: "text" })[0].portion.source, "text_description");
});
test("bounded normalization keeps old item IDs, dish boxes and 12 top-level entries", () => {
  const items = normalize(Array.from({ length: 20 }, (_, i) => ({ name: `菜${i}`, grams: 100, box: [0, 0, 500, 500], components: Array.from({ length: 20 }, (_, j) => part(`食材${j}`, 1)) })));
  assert.equal(items.length, 12); assert.equal(items[0].components.length, 16);
  assert.match(items[0].itemId, /^[a-f0-9]{16}$/); assert.deepEqual(items[0].box, [0, 0, 0.5, 0.5]);
});
test("same-name identical regions and compatible portions are kept once without summing duplicate grams", () => {
  const raw = { name: "味噌汤", grams: 120, count: 1, box: [100, 100, 500, 500], kcalPer100g: 30 };
  const items = normalize([raw, { ...raw, box: [101, 101, 501, 501] }]);
  assert.equal(items.length, 1); assert.equal(items[0].grams, 120); assert.equal(items[0].kcalPer100g, 30);
  assert.deepEqual(items.normalizationMeta, { duplicateItemsRemoved: 1, ambiguousOverlaps: 0 });
});
test("same food in distinct dishes and missing locations is preserved; conflicting portions only flag ambiguity", () => {
  const raw = { name: "味噌汤", grams: 120, count: 1, box: [100, 100, 500, 500] };
  assert.equal(normalize([raw, { ...raw, box: [550, 100, 950, 500] }]).length, 2);
  assert.equal(normalize([{ ...raw, box: null }, { ...raw, box: null }]).length, 2);
  const conflict = normalize([raw, { ...raw, grams: 250 }]);
  assert.equal(conflict.length, 2); assert.equal(conflict.normalizationMeta.ambiguousOverlaps, 1);
  assert.equal(normalize([raw, { ...raw, count: 2 }]).length, 2);
});
test("crop transforms reject boxes that become too small on the actual original image", () => {
  assert.equal(images.mapBoxToOriginal([0, 0, 0.02, 0.02], { left: 20, top: 20, width: 100, height: 100, originalWidth: 500, originalHeight: 500 }), null);
});
test("black screenshot borders are cropped conservatively and boxes map to the oriented original", async () => {
  const prepared = await images.prepareFoodImage({ imageBase64: await image(), imageMime: "image/png", cropBlackBorders: true });
  assert.equal(prepared.metadata.applied, true); assert.equal(prepared.transform.originalHeight, 200);
  assert.ok(prepared.transform.top >= 30 && prepared.transform.top <= 40);
  const mapped = images.mapBoxToOriginal([0, 0, 1, 1], prepared.transform);
  assert.equal(mapped[1], Number((prepared.transform.top / 200).toFixed(5)));
  assert.equal(mapped[3], Number(((prepared.transform.top + prepared.transform.height) / 200).toFixed(5)));
  const crop = await images.cropFoodDetail(prepared, mapped);
  assert.ok(crop?.imageBase64); assert.ok(crop.crop.height >= prepared.transform.height);
});
test("dark photos and normal photos are not mistaken for removable black screenshot bands", async () => {
  const dark = await images.prepareFoodImage({ imageBase64: await image(true), cropBlackBorders: true });
  assert.equal(dark.metadata.applied, false);
  const white = await sharp({ create: { width: 120, height: 160, channels: 3, background: "white" } }).png().toBuffer();
  const normal = await images.prepareFoodImage({ imageBase64: white.toString("base64"), cropBlackBorders: true });
  assert.equal(normal.metadata.applied, false);
  assert.equal(normal.metadata.inputPreserved, false); assert.equal(normal.metadata.transcoded, true);
});
test("uncropped upright JPEG keeps the exact incoming bytes and MIME without another lossy encoding", async () => {
  const width = 120, height = 160, raw = Buffer.alloc(width * height * 3);
  for (let y = 0; y < height; y++) for (let x = 0; x < width; x++) {
    const i = (y * width + x) * 3;
    raw[i] = 64 + x % 180; raw[i + 1] = 64 + y % 180; raw[i + 2] = 64 + (x + y) % 180;
  }
  const jpeg = await sharp(raw, { raw: { width, height, channels: 3 } }).withMetadata({ orientation: 1 }).jpeg({ quality: 67 }).toBuffer();
  const prepared = await images.prepareFoodImage({ imageBase64: jpeg.toString("base64"), imageMime: "image/jpeg", cropBlackBorders: true });
  assert.equal(prepared.metadata.applied, false); assert.equal(prepared.metadata.inputPreserved, true);
  assert.equal(prepared.metadata.transcoded, false); assert.equal(prepared.metadata.orientationNormalized, false);
  assert.equal(prepared.imageMime, "image/jpeg"); assert.equal(prepared.imageBase64, jpeg.toString("base64"));
  assert.deepEqual(prepared.oriented, jpeg);
});
test("sparse phone status text, a page counter and a white navigation strip do not block screenshot cropping", async () => {
  const rectangle = (width, height, background) => sharp({ create: { width, height, channels: 3, background } }).png().toBuffer();
  const screen = await sharp({ create: { width: 200, height: 400, channels: 3, background: "#101010" } }).composite([
    { input: await rectangle(200, 200, "#ec9544"), left: 0, top: 100 },
    { input: await rectangle(40, 5, "white"), left: 10, top: 12 },
    { input: await rectangle(10, 8, "white"), left: 95, top: 40 },
    { input: await rectangle(200, 4, "white"), left: 0, top: 396 }
  ]).png().toBuffer();
  const prepared = await images.prepareFoodImage({ imageBase64: screen.toString("base64"), cropBlackBorders: true });
  assert.equal(prepared.metadata.applied, true);
  assert.ok(prepared.transform.top >= 90 && prepared.transform.top <= 100);
  assert.ok(prepared.transform.top + prepared.transform.height >= 300 && prepared.transform.top + prepared.transform.height <= 310);
});
test("prompt ablation preserves original pixels and records one primary pass", async () => {
  const recognizer = createRecognizer({ getVisionConfig: config, preprocessImage: () => assert.fail("prompt must not preprocess") });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt", callModel: async options => {
    assert.equal(options.imageBase64, "fixture"); return fixture();
  } });
  assert.equal(result.recognitionMeta.mode, "prompt"); assert.equal(result.recognitionMeta.passes.length, 1);
});
test("optional detail adds visible components without changing parent identity, grams, box or calories", async () => {
  const original = fixture({ kcalPer100g: 150, components: [part("鸡蛋", 100)] });
  const before = { ...original[0], box: [...original[0].box] }; let calls = 0, observed;
  const recognizer = createRecognizer({ getVisionConfig: config });
  const result = await recognizer.analyzeMealImage({ imageBase64: await image(), recognitionMode: "detail", onRecognized: value => { observed = value; }, callModel: async options => {
    calls++; if (options.pass === "recognize") return original;
    assert.equal(options.pass, "detail"); assert.ok(options.timeoutMs <= engine.DETAIL_TIMEOUT_MS);
    return fixture({ components: [part("鸡蛋", 100), part("番茄", 100)], componentCoverage: "complete" });
  } });
  assert.equal(calls, 2); assert.equal(result.recognitionMeta.detail.accepted, true);
  assert.equal(result.items[0].itemId, before.itemId); assert.equal(result.items[0].grams, before.grams); assert.equal(result.items[0].kcalPer100g, before.kcalPer100g);
  assert.equal(result.items[0].components.length, 2); assert.equal(observed.items[0].components.length, 2);
  assert.deepEqual(result.items[0].box, images.mapBoxToOriginal(before.box, { ...result.recognitionMeta.preprocessing.crop, originalWidth: 200, originalHeight: 200 }));
});
test("detail timeout safely keeps the successful first dish and components", async () => {
  const original = fixture({ components: [part("鸡蛋", 100)] }); const component = original[0].components;
  const result = await createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: await image(), recognitionMode: "detail", callModel: async options => {
    if (options.pass === "recognize") return original;
    throw new engine.VisionError("VISION_TIMEOUT", "fixture");
  } });
  assert.equal(result.items, original); assert.equal(result.items[0].components, component);
  assert.equal(result.recognitionMeta.detail.accepted, false); assert.equal(result.recognitionMeta.detail.reason, "VISION_TIMEOUT");
});
test("detail rejects an implausible mass and a speculative replacement", async () => {
  for (const components of [[part("蛋", 200), part("番茄", 200)], [part("蛋", 50, { basis: "inferred" }), part("番茄", 100, { basis: "inferred" })]]) {
    const original = fixture({ components: [part("蛋", 100)] });
    const result = await createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: await image(), recognitionMode: "detail", callModel: async options => options.pass === "recognize" ? original : fixture({ components }) });
    assert.equal(result.recognitionMeta.detail.accepted, false); assert.equal(result.items[0].components.length, 1);
  }
});
test("detail quality never rewards dropping a known main ingredient, adding low-confidence food or garnish names alone", () => {
  const [target] = fixture({ components: [part("鸡蛋", 100)] });
  for (const components of [[part("番茄", 100), part("土豆", 100)],
    [part("鸡蛋", 100), part("番茄", 100, { confidence: 0.5 })],
    [part("鸡蛋", 100), part("葱花", 3), part("香菜", 3)],
    [part("鸡蛋", 100), part("蒜", 20)], [part("鸡蛋", 10), part("番茄", 100)]]) {
    assert.equal(engine.detailImproves(target, fixture({ components })[0]), false);
  }
  assert.equal(engine.detailImproves(target, fixture({ components: [part("炒蛋", 100), part("番茄", 100)] })[0]), true);
});
test("missing locations take second-pass priority over detail, preserve components, and reject duplicate retry boxes", async () => {
  const original = fixture({ box: null, components: [part("蛋", 100)] }); let calls = 0;
  const result = await createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: await image(), recognitionMode: "detail", callModel: async options => {
    calls++; if (options.pass === "recognize") return original;
    assert.equal(options.pass, "locate"); return normalize([{ name: "番茄炒蛋", box: [0, 0, 900, 900] }, { name: "饭", box: [0, 0, 900, 900] }]);
  } });
  assert.equal(calls, 2); assert.equal(result.recognitionMeta.detail.reason, "LOCATION_PRIORITY");
  assert.equal(result.items[0].box, null); assert.equal(result.items[0].components.length, 1);
});
test("optional passes preserve the segmentation reserve and expired deadlines never start a model", async () => {
  let calls = 0;
  const recognizer = createRecognizer({ getVisionConfig: config });
  const result = await recognizer.analyzeMealImage({ imageBase64: await image(), recognitionMode: "detail", deadlineAt: Date.now() + 5000,
    callModel: async () => { calls++; return fixture({ components: [part("蛋", 100)] }); } });
  assert.equal(calls, 1); assert.equal(result.recognitionMeta.detail.reason, "VISUAL_DEADLINE_EXCEEDED");
  await assert.rejects(recognizer.analyzeMealImage({ imageBase64: "fixture", deadlineAt: Date.now() - 1, callModel: () => assert.fail() }), error => error.code === "VISION_TIMEOUT");
});
test("failed preprocessing falls back to the unchanged image and the main recognition", async () => {
  const recognizer = createRecognizer({ getVisionConfig: config, preprocessImage: async () => { throw new Error("bad image"); } });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "crop", callModel: async options => { assert.equal(options.imageBase64, "fixture"); return fixture(); } });
  assert.equal(result.items.length, 1); assert.equal(result.recognitionMeta.preprocessing.reason, "IMAGE_PREPROCESS_FAILED");
});
test("model request includes detailed cooked-weight/evidence instructions and exposes bounded actual usage", async () => {
  let payload, diagnostic;
  const recognizer = createRecognizer({ getVisionConfig: config, fetchImpl: async (_url, options) => {
    payload = JSON.parse(options.body);
    return new Response(JSON.stringify({ choices: [{ finish_reason: "stop", message: { content: JSON.stringify({ items: [{ name: "炒蛋", grams: 100, protein: null }] }) } }], usage: { prompt_tokens: 42, completion_tokens: 60, total_tokens: 102, ignored: "unused" } }));
  } });
  const result = await recognizer.callVisionModel({ imageBase64: "fixture", onModelCall: value => { diagnostic = value; } });
  assert.equal(payload.max_tokens, 3600); assert.match(payload.messages[0].content, /熟食可食/); assert.match(payload.messages[0].content, /隐形配料/);
  assert.ok(payload.messages[0].content.indexOf('"box"') < payload.messages[0].content.indexOf('"grams"'));
  assert.equal(result[0].protein, null); assert.deepEqual(result.modelMeta.usage, { prompt_tokens: 42, completion_tokens: 60, total_tokens: 102 });
  assert.equal(diagnostic.finishReason, "stop"); assert.equal(JSON.stringify(result).includes("modelMeta"), false);
});
test("location-only responses retain requested duplicate names and order for identity-safe matching", async () => {
  const content = JSON.stringify({ items: [{ name: "汤", box: [100, 100, 500, 500] }, { name: "汤", box: [100, 100, 500, 500] }] });
  const recognizer = createRecognizer({ getVisionConfig: config, fetchImpl: async () => new Response(JSON.stringify({ choices: [{ message: { content } }] })) });
  const items = await recognizer.callVisionModel({ imageBase64: "fixture", locationForNames: ["汤", "汤"] });
  assert.equal(items.length, 2); assert.equal(items.normalizationMeta.duplicateItemsRemoved, 0);
});
test("malformed or truncated model JSON fails clearly without fabricated foods", async () => {
  const recognizer = createRecognizer({ getVisionConfig: config, fetchImpl: async () => new Response(JSON.stringify({ choices: [{ finish_reason: "length", message: { content: '{"items":[{"name":"蛋"' } }] })) });
  await assert.rejects(recognizer.callVisionModel({ text: "fixture" }), error => error.code === "VISION_BAD_OUTPUT");
});
test("asset rawItems mode remains compatible and does not add food fields", async () => {
  const recognizer = createRecognizer({ getVisionConfig: config, fetchImpl: async () => new Response(JSON.stringify({ choices: [{ message: { content: '{"items":[{"box":[0,0,900,900]}]}' } }] })) });
  const items = await recognizer.callVisionModel({ imageBase64: "fixture", systemPrompt: "asset fixture", rawItems: true });
  assert.deepEqual(items, [{ box: [0, 0, 900, 900] }]);
});
test("pipeline preserves and deeply freezes nested components, uncertainty and recognition metadata", async () => {
  const result = await createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt", callModel: async () => fixture({ components: [part("鸡蛋", 100)] }) });
  const recognized = checkpoint(result.items, result.recognitionMeta);
  assert.equal(recognized.items[0].components[0].name, "鸡蛋"); assert.equal(recognized.recognitionMeta.mode, "prompt");
  assert.deepEqual(recognized.recognitionMeta.normalization, { duplicateItemsRemoved: 0, ambiguousOverlaps: 0 });
  assert.ok(Object.isFrozen(recognized.items[0].components[0])); assert.ok(Object.isFrozen(recognized.items[0].portion));
  assert.throws(() => { recognized.items[0].components[0].grams = 0; });
});
test("pipeline rejects malformed nested evidence, nutrition, coverage and unexpected fields", () => {
  for (const mutate of [item => { item.components[0].basis = "recipe"; }, item => { item.components[0].protein = 101; },
    item => { item.components[0].url = "file:///private"; }, item => { item.componentCoverage = "complete"; }, item => { item.portion.rangeGrams = [400, 500]; }]) {
    const items = fixture({ components: [part("鸡蛋", 20)] }); mutate(items[0]); assert.throws(() => checkpoint(items), error => error.code === "VISUAL_BAD_OUTPUT");
  }
});
test("pipeline still accepts the old dish-only contract", () => {
  const old = [{ itemId: "0123456789abcdef", name: "蛋", grams: 50, count: 1, unit: "个", confidence: 0.8, kcalPer100g: null, protein: null, fat: null, carb: null, box: [0, 0, 0.5, 0.5] }];
  assert.deepEqual(checkpoint(old).items, old);
});

test("a timed-out detailed pass gets one budgeted shallow fallback, clears unearned detail and never makes a third call", async t => {
  const originalNow = Date.now; let now = 100000;
  Date.now = () => now; t.after(() => { Date.now = originalNow; });
  let calls = 0, observed;
  const recognizer = createRecognizer({ getVisionConfig: config });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt", deadlineAt: now + 105000,
    onRecognized: value => { observed = value; }, callModel: async options => {
      calls++;
      if (options.pass === "recognize") { now += 60000; throw new engine.VisionError("VISION_TIMEOUT", "fixture"); }
      assert.equal(options.pass, "coarse"); assert.ok(options.timeoutMs <= 35000 && options.timeoutMs <= engine.COARSE_TIMEOUT_MS);
      now += 10000;
      return fixture({ box: null, kcalPer100g: null, protein: 20, fat: 10, carb: 50, componentCoverage: "complete", components: [part("蛋", 200)] });
    } });
  assert.equal(calls, 2); assert.equal(result.locationRetried, false); assert.equal(result.recognitionMeta.passes.length, 2);
  assert.equal(result.recognitionMeta.fallback.used, true); assert.equal(result.recognitionMeta.fallback.detailsUnavailable, true);
  assert.equal(result.recognitionMeta.fallback.triggerCode, "VISION_TIMEOUT"); assert.equal(result.recognitionMeta.detail.reason, "COARSE_FALLBACK");
  assert.deepEqual(result.items[0].components, []); assert.equal(result.items[0].componentCoverage, "partial");
  assert.deepEqual([result.items[0].kcalPer100g, result.items[0].protein, result.items[0].fat, result.items[0].carb], [null, null, null, null]);
  assert.match(result.items[0].portion.notes, /精细识别未完成，请核对/);
  assert.equal(observed.recognitionMeta.fallback.used, true); assert.ok(checkpoint(result.items, result.recognitionMeta));
});
test("a truncated response uses a short-schema request even when its current JSON happens to parse", async () => {
  let calls = 0, coarseRequest;
  const recognizer = createRecognizer({ getVisionConfig: config, fetchImpl: async (_url, options) => {
    calls++; const request = JSON.parse(options.body); if (calls === 2) coarseRequest = request;
    const content = JSON.stringify({ items: [{ name: "配菜碗", box: [100, 100, 900, 900], grams: 200, kcalPer100g: null }] });
    return new Response(JSON.stringify({ choices: [{ finish_reason: calls === 1 ? "length" : "stop", message: { content } }], usage: { completion_tokens: calls === 1 ? 3600 : 100 } }));
  } });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt" });
  assert.equal(calls, 2); assert.equal(coarseRequest.max_tokens, 800);
  assert.match(coarseRequest.messages[0].content, /只做一次简短/);
  assert.equal(result.recognitionMeta.passes[0].finishReason, "length"); assert.equal(result.recognitionMeta.passes[0].errorCode, "VISION_BAD_OUTPUT");
  assert.equal(result.recognitionMeta.passes[1].pass, "coarse"); assert.equal(result.items[0].kcalPer100g, null);
});
test("coarse fallback preserves crop coordinate transforms and skips detail mode's optional pass", async () => {
  let calls = 0;
  const recognizer = createRecognizer({ getVisionConfig: config, preprocessImage: async () => ({ imageBase64: "cropped", imageMime: "image/jpeg",
    transform: { left: 0, top: 100, width: 200, height: 200, originalWidth: 200, originalHeight: 400 },
    metadata: { applied: true, originalWidth: 200, originalHeight: 400, crop: { left: 0, top: 100, width: 200, height: 200 } } }) });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "detail", callModel: async options => {
    calls++; assert.equal(options.imageBase64, "cropped");
    if (options.pass === "recognize") throw new engine.VisionError("VISION_BAD_OUTPUT", "fixture");
    assert.equal(options.pass, "coarse"); return fixture();
  } });
  assert.equal(calls, 2); assert.deepEqual(result.items[0].box, [0.1, 0.3, 0.9, 0.7]);
  assert.equal(result.recognitionMeta.detail.attempted, false); assert.ok(checkpoint(result.items, result.recognitionMeta));
});
test("insufficient shared budget does not start fallback or consume the segmentation reserve", async t => {
  const originalNow = Date.now; let now = 100000;
  Date.now = () => now; t.after(() => { Date.now = originalNow; });
  const primary = new engine.VisionError("VISION_TIMEOUT", "original"); let calls = 0;
  await assert.rejects(createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt", deadlineAt: now + 105000,
    callModel: async () => { calls++; now += 96000; throw primary; } }), error => error === primary && error.recognitionMeta.fallback.attempted === false);
  assert.equal(calls, 1);
});
test("failed shallow fallback returns the original failure with both diagnostic passes and stops", async () => {
  const primary = new engine.VisionError("VISION_BAD_OUTPUT", "original"); let calls = 0;
  await assert.rejects(createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt", callModel: async () => {
    calls++; if (calls === 1) throw primary; throw new engine.VisionError("VISION_TIMEOUT", "fallback");
  } }), error => error === primary && error.recognitionMeta.passes.length === 2 && error.recognitionMeta.fallback.used === false);
  assert.equal(calls, 2);
});
test("configuration/network failures and explicit cancellation do not trigger a new recognition request", async () => {
  for (const code of ["VISION_CALL_FAILED", "VISION_NOT_CONFIGURED"]) {
    let calls = 0;
    await assert.rejects(createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: "fixture", callModel: async () => { calls++; throw new engine.VisionError(code, "fixture"); } }), error => error.code === code);
    assert.equal(calls, 1);
  }
  const controller = new AbortController(); let calls = 0;
  await assert.rejects(createRecognizer({ getVisionConfig: config }).analyzeMealImage({ imageBase64: "fixture", signal: controller.signal, callModel: async () => {
    calls++; controller.abort(); throw new engine.VisionError("VISION_TIMEOUT", "cancelled");
  } }), error => error.code === "VISION_TIMEOUT");
  assert.equal(calls, 1);
});

test("compact mode selects the short ingredient schema, retains coverage and unknown component nutrition, and uses crop preprocessing", async () => {
  let preprocessed = 0, request;
  const recognizer = createRecognizer({ getVisionConfig: config, preprocessImage: async options => {
    preprocessed++; assert.equal(options.cropBlackBorders, true);
    return { imageBase64: "prepared", imageMime: "image/jpeg", transform: { left: 0, top: 0, width: 200, height: 200, originalWidth: 200, originalHeight: 200 }, metadata: { applied: false, inputPreserved: true, transcoded: false, orientationNormalized: false } };
  }, fetchImpl: async (_url, options) => {
    request = JSON.parse(options.body);
    return new Response(JSON.stringify({ choices: [{ finish_reason: "stop", message: { content: JSON.stringify({ items: [{ name: "蛋菜碗", box: [100, 100, 900, 900], grams: 200,
      kcalPer100g: 180, protein: null, fat: null, carb: null, componentCoverage: "complete", components: [{ name: "鸡蛋", grams: 100, basis: "visible" }, { name: "蔬菜", grams: 100, basis: "visible" }] }] }) } }] }));
  } });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "compact" });
  assert.equal(preprocessed, 1); assert.equal(request.messages[0].content, engine.COMPACT_IMAGE_SYSTEM_PROMPT);
  assert.equal(result.recognitionMeta.mode, "compact"); assert.equal(result.recognitionMeta.passes.length, 1);
  assert.equal(result.items[0].componentCoverage, "complete");
  assert.deepEqual(result.items[0].components.map(p => [p.kcalPer100g, p.protein, p.fat, p.carb]), [[null, null, null, null], [null, null, null, null]]);
  assert.equal(result.items[0].portion.basis, "cooked_edible_weight"); assert.ok(checkpoint(result.items, result.recognitionMeta));
});
test("images default to legacy for absent or invalid settings, with explicit experiments still selectable", async t => {
  const previous = process.env.FOOD_RECOGNITION_MODE;
  t.after(() => { if (previous === undefined) delete process.env.FOOD_RECOGNITION_MODE; else process.env.FOOD_RECOGNITION_MODE = previous; });
  process.env.FOOD_RECOGNITION_MODE = "compact";
  const recognizer = createRecognizer({ getVisionConfig: config, preprocessImage: async () => { throw new Error("fixture fallback"); } });
  const result = await recognizer.analyzeMealImage({ imageBase64: "fixture", callModel: async options => {
    assert.equal(options.systemPrompt, engine.COMPACT_IMAGE_SYSTEM_PROMPT); return fixture();
  } });
  assert.equal(result.recognitionMeta.mode, "compact");
  delete process.env.FOOD_RECOGNITION_MODE;
  const defaultResult = await recognizer.analyzeMealImage({ imageBase64: "fixture", callModel: async options => {
    assert.equal(options.systemPrompt, engine.LEGACY_IMAGE_SYSTEM_PROMPT); return fixture();
  } });
  assert.equal(defaultResult.recognitionMeta.mode, "legacy");
  process.env.FOOD_RECOGNITION_MODE = "unsupported";
  const invalidResult = await recognizer.analyzeMealImage({ imageBase64: "fixture", callModel: async options => {
    assert.equal(options.systemPrompt, engine.LEGACY_IMAGE_SYSTEM_PROMPT); return fixture();
  } });
  assert.equal(invalidResult.recognitionMeta.mode, "legacy");
  const explicit = await recognizer.analyzeMealImage({ imageBase64: "fixture", recognitionMode: "prompt", callModel: async options => {
    assert.equal(options.systemPrompt, undefined); return fixture();
  } });
  assert.equal(explicit.recognitionMeta.mode, "prompt");
});
test("legacy image mode sends the exact baseline prompts and original bytes, preserving nulls and RPC metadata", async t => {
  const previous = process.env.FOOD_RECOGNITION_MODE;
  t.after(() => { if (previous === undefined) delete process.env.FOOD_RECOGNITION_MODE; else process.env.FOOD_RECOGNITION_MODE = previous; });
  delete process.env.FOOD_RECOGNITION_MODE;
  const expectedSystem = [
    "识别餐食照片或文字描述里的每种食物，只输出JSON：",
    '{"items":[{"name":"中文名","count":数量,"unit":"个/碗/份","grams":估计总克数,"confidence":0-1,"kcalPer100g":每100克热量}]}',
    "规则：kcalPer100g 必填（每样食物都给）；protein/fat/carb(每100克克数)仅加工菜/混合菜等难以估算的食物才加，天然食材不用。",
    "可数食物给count+unit；混合菜给count=1,unit=\"份\"；合并同类；无食物输出{\"items\":[]}"
  ].join("\n");
  const expectedImage = expectedSystem + "\n" + [
    "图片中的每一项还必须给 box:[x0,y0,x1,y1]，框住该项全部可见食物；同类合并时给一个总框。",
    "box 是已转正图片的归一化整数坐标，左上角为[0,0]，右下角为[1000,1000]，不是像素值。",
    "框应尽量紧贴食物本身，不要框整张照片；无法可靠定位时 box 填 null，不要猜。"
  ].join("\n");
  assert.equal(engine.LEGACY_SYSTEM_PROMPT, expectedSystem);
  assert.equal(engine.LEGACY_IMAGE_SYSTEM_PROMPT, expectedImage);
  const original = await image();
  const requests = [];
  const recognizer = createRecognizer({ getVisionConfig: config,
    preprocessImage: () => assert.fail("legacy must not crop or transcode"),
    fetchImpl: async (_url, options) => {
      requests.push(JSON.parse(options.body));
      return new Response(JSON.stringify({ choices: [{ finish_reason: "stop", message: { content: JSON.stringify({ items: [
        { name: "米饭", grams: 100, box: [100, 100, 900, 900], kcalPer100g: null, protein: null, fat: null, carb: 0 }
      ] }) } }] }));
    } });
  const result = await recognizer.analyzeMealImage({ imageBase64: original, imageMime: "image/png", note: "无辣" });
  assert.equal(result.recognitionMeta.mode, "legacy");
  assert.deepEqual(result.recognitionMeta.preprocessing, { applied: false, inputPreserved: true, transcoded: false, orientationNormalized: false });
  assert.equal(requests.length, 1);
  assert.equal(requests[0].messages[0].content, expectedImage);
  assert.equal(requests[0].messages[1].content[0].text, "识别这顿饭的食物。用户补充说明：无辣");
  assert.equal(requests[0].messages[1].content[1].image_url.url, `data:image/png;base64,${original}`);
  assert.deepEqual([result.items[0].kcalPer100g, result.items[0].protein, result.items[0].fat, result.items[0].carb], [null, null, null, 0]);
  assert.deepEqual(result.items[0].components, []);
  assert.equal(result.items[0].componentCoverage, "partial");
  assert.equal(checkpoint(result.items, result.recognitionMeta).recognitionMeta.mode, "legacy");

  await recognizer.analyzeMealImage({ imageBase64: original, imageMime: "image/png", recognitionMode: "legacy" });
  assert.equal(requests[1].messages[1].content[0].text, "识别这顿饭的所有食物，按系统要求的 JSON 格式输出。");
  assert.equal(requests[1].messages[1].content[1].image_url.url, `data:image/png;base64,${original}`);
});
test("legacy still uses the bounded safe coarse fallback after a bad primary response", async () => {
  let calls = 0;
  const recognizer = createRecognizer({ getVisionConfig: config, preprocessImage: () => assert.fail("legacy must not preprocess") });
  const result = await recognizer.analyzeMealImage({ imageBase64: "original", recognitionMode: "legacy", callModel: async options => {
    calls++;
    assert.equal(options.imageBase64, "original");
    if (options.pass === "recognize") {
      assert.equal(options.systemPrompt, engine.LEGACY_IMAGE_SYSTEM_PROMPT);
      throw new engine.VisionError("VISION_BAD_OUTPUT", "fixture");
    }
    assert.equal(options.pass, "coarse");
    assert.equal(options.systemPrompt, engine.COARSE_SYSTEM_PROMPT);
    return fixture({ protein: 4, fat: 2, carb: 10, components: [part("鸡蛋", 100)] });
  } });
  assert.equal(calls, 2);
  assert.equal(result.recognitionMeta.mode, "legacy");
  assert.equal(result.recognitionMeta.fallback.used, true);
  assert.equal(result.recognitionMeta.fallback.detailsUnavailable, true);
  assert.deepEqual(result.items[0].components, []);
  assert.deepEqual([result.items[0].protein, result.items[0].fat, result.items[0].carb], [null, null, null]);
  assert.ok(checkpoint(result.items, result.recognitionMeta));
});
test("text recognition retains its original prompt and mode when the image default is legacy", async () => {
  let system;
  const recognizer = createRecognizer({ getVisionConfig: config, fetchImpl: async (_url, options) => {
    system = JSON.parse(options.body).messages[0].content;
    return new Response(JSON.stringify({ choices: [{ finish_reason: "stop", message: { content: '{"items":[{"name":"米饭","grams":100}]}' } }] }));
  } });
  const result = await recognizer.analyzeMealText("米饭100克");
  assert.equal(system, engine.SYSTEM_PROMPT); assert.equal(result.source, "text"); assert.equal(result.recognitionMeta.mode, "prompt");
});
