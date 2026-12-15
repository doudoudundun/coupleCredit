"use strict";

const assert = require("node:assert/strict");
const test = require("node:test");
const {
  analyzeMealImage,
  normalizeBox,
  normalizeItems,
  unreliableLocationIndexes,
  IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS,
  SEGMENTATION_RESERVE_MS
} = require("../src/services/foodVisionService");
const {
  normalizeVisual,
  normalizeDerivedUrl,
  collectDerivedNames,
  DERIVED_URL_PATTERN
} = require("../src/services/foodVisualContract");
const { applyFoodVisual } = require("../src/services/foodVisualDraft");
const { segmentImage } = require("../src/services/foodVisualSegmentation");
const { createCalorieRouter } = require("../src/routes/calorie");
const { selectOrphans, MEAL_DERIVED_NAME } = require("../src/services/mealImageCleanup");

const ID = "0123456789abcdef";
const OTHER_ID = "fedcba9876543210";
const BATCH = "0011223344556677";
const URL = `/uploads/mealv_${BATCH}_${ID}.png`;

function readyVisual(id = ID) {
  return {
    version: 1,
    status: "ready",
    source: "efficientsam_ti",
    box: [0.1, 0.1, 0.6, 0.7],
    anchor: { x: 0.3, y: 0.4 },
    contours: [[{ x: 0.1, y: 0.1 }, { x: 0.6, y: 0.1 }, { x: 0.4, y: 0.7 }]],
    cutoutUrl: `/uploads/mealv_${BATCH}_${id}.png`,
    imageWidth: 1024,
    imageHeight: 768,
    maskAreaRatio: 0.2
  };
}

function getRouteHandler(router, routePath, method) {
  const layer = router.stack.find((entry) => entry.route && entry.route.path === routePath && entry.route.methods[method]);
  const stack = layer?.route?.stack || [];
  return stack[stack.length - 1]?.handle;
}

function createMockPool() {
  return {
    calls: [],
    async execute(sql, params) {
      this.calls.push({ sql, params });
      return [[], []];
    }
  };
}

async function invokeRoute(handler, body) {
  let statusCode = 200;
  let jsonPayload;
  let nextError;
  const res = {
    status(code) { statusCode = code; return this; },
    json(payload) { jsonPayload = payload; return this; }
  };
  await handler({ userId: 1, body, query: {}, params: {} }, res, (error) => { nextError = error; });
  return { statusCode, jsonPayload, nextError };
}

test("VLM 0-1000 box 转为 0-1，拒绝反向/越界/过小位置", () => {
  assert.deepEqual(normalizeBox([0, 100, 500, 1000]), [0, 0.1, 0.5, 1]);
  assert.equal(normalizeBox([500, 100, 0, 1000]), null);
  assert.equal(normalizeBox([0, 0, 1001, 1000]), null);
  assert.equal(normalizeBox([0, 0, 2, 2]), null);
  assert.equal(normalizeBox(null), null);
});

test("稳定 itemId 在定位补试前生成，文字项目不伪造 box", () => {
  const items = normalizeItems([
    { name: "鸡蛋", grams: 100, box: [0, 0, 500, 500] },
    { name: "米饭", grams: 200, box: [0, 0, 500, 500] },
    { name: "水", grams: 100 }
  ], { withBoxes: true });
  assert.equal(items.length, 3);
  assert.equal(new Set(items.map((item) => item.itemId)).size, 3);
  for (const item of items) assert.match(item.itemId, /^[a-f0-9]{16}$/);
  assert.deepEqual(unreliableLocationIndexes(items), [0, 1, 2]);
  const textItems = normalizeItems([{ name: "鸡蛋", box: [0, 0, 500, 500] }]);
  assert.equal(textItems[0].box, null);
});

test("ready visual 只接受与 itemId 匹配的受控 PNG 和有效归一化几何", () => {
  const normalized = normalizeVisual(ID, readyVisual());
  assert.equal(normalized.status, "ready");
  assert.equal(normalized.cutoutUrl, URL);
  assert.equal(normalized.anchor.x, 0.3);
  assert.equal(normalizeDerivedUrl(URL, ID), URL);
  assert.equal(normalizeDerivedUrl(`/uploads/mealv_${BATCH}_${OTHER_ID}.png`, ID), null);
  for (const bad of [
    "https://evil.example/a.png",
    "/uploads/../secret.png",
    "/uploads/mealv_x.png",
    "data:image/png;base64,AAAA",
    `${URL}?x=1`
  ]) {
    const visual = readyVisual();
    visual.cutoutUrl = bad;
    const rejected = normalizeVisual(ID, visual);
    assert.equal(rejected.status, "unavailable", bad);
    assert.equal(rejected.cutoutUrl, undefined);
  }
  const badPoints = readyVisual();
  badPoints.anchor = { x: 2, y: 0.2 };
  assert.equal(normalizeVisual(ID, badPoints).status, "unavailable");
});

test("manual visual 保留人工锚点但不接受伪装 cutout", () => {
  const visual = normalizeVisual(ID, {
    status: "manual",
    anchor: { x: 0.4, y: 0.5 },
    cutoutUrl: "https://evil.example/a.png"
  });
  assert.deepEqual(visual, {
    version: 1,
    status: "manual",
    source: "manual",
    anchor: { x: 0.4, y: 0.5 },
    box: null
  });
});

test("applyFoodVisual 按 itemId 合并结果并移除内部 box/本地路径", async () => {
  const draft = { items: [{ itemId: ID, name: "米饭", kcal: 232, box: [0.1, 0.1, 0.6, 0.7] }] };
  const summary = await applyFoodVisual({
    draft,
    imageUrl: "/uploads/meal_test.jpg",
    uploadsDir: "/tmp/not-used",
    segment: async () => ({
      visual: { status: "ready", elapsedMs: 12 },
      items: [{ itemId: ID, status: "ready", visual: { ...readyVisual(), cutoutPath: "/private/local.png" } }]
    })
  });
  assert.equal(summary.status, "ready");
  assert.equal(draft.items[0].kcal, 232);
  assert.equal(draft.items[0].box, undefined);
  assert.equal(draft.items[0].visual.cutoutPath, undefined);
  assert.equal(draft.items[0].visual.cutoutUrl, URL);
});

test("视觉 worker 超时只降级视觉，普通食物和营养仍返回", async () => {
  const draft = { items: [{ itemId: ID, name: "米饭", kcal: 232, box: [0.1, 0.1, 0.6, 0.7] }] };
  const summary = await applyFoodVisual({
    draft,
    imageUrl: "/uploads/meal_test.jpg",
    uploadsDir: "/tmp/not-used",
    segment: async () => {
      const error = new Error("timeout");
      error.code = "VISUAL_TIMEOUT";
      throw error;
    }
  });
  assert.equal(summary.status, "unavailable");
  assert.equal(summary.reason, "VISUAL_TIMEOUT");
  assert.equal(draft.items[0].kcal, 232);
  assert.equal(draft.items[0].visual.status, "unavailable");
  assert.equal(draft.items[0].visual.reason, "VISUAL_TIMEOUT");
});

test("原图落盘失败时不会启动视觉 worker", async () => {
  const draft = { items: [{ itemId: ID, name: "米饭", box: [0.1, 0.1, 0.6, 0.7] }] };
  let called = false;
  const summary = await applyFoodVisual({
    draft,
    imageUrl: null,
    uploadsDir: "/tmp/not-used",
    segment: async () => { called = true; }
  });
  assert.equal(called, false);
  assert.equal(summary.reason, "IMAGE_NOT_PERSISTED");
  assert.equal(draft.items[0].visual.reason, "IMAGE_NOT_PERSISTED");
});

test("record 把 itemId/visual 存入现有 items JSON 并可读取", async () => {
  const pool = createMockPool();
  const router = createCalorieRouter({ pool });
  const result = await invokeRoute(getRouteHandler(router, "/record", "post"), {
    mealType: "eat_out",
    imageUrl: "/uploads/meal_abc.jpg",
    items: [{ itemId: ID, name: "米饭", grams: 200, kcal: 232, visual: readyVisual() }]
  });
  assert.equal(result.statusCode, 201);
  const insert = pool.calls.find((call) => /INSERT INTO meal_records/.test(call.sql));
  const stored = JSON.parse(insert.params[12]);
  assert.equal(stored[0].itemId, ID);
  assert.equal(stored[0].visual.cutoutUrl, URL);
  assert.equal(stored[0].visual.anchor.x, 0.3);
});

test("record 不串用其他 item 的 cutout，也不继承无稳定 ID 的视觉", async () => {
  const pool = createMockPool();
  const router = createCalorieRouter({ pool });
  await invokeRoute(getRouteHandler(router, "/record", "post"), {
    mealType: "eat_out",
    items: [
      { itemId: ID, name: "米饭", grams: 200, kcal: 232, visual: { ...readyVisual(), cutoutUrl: `/uploads/mealv_${BATCH}_${OTHER_ID}.png` } },
      { itemId: "not-valid", name: "鸡蛋", grams: 100, kcal: 144, visual: readyVisual() }
    ]
  });
  const insert = pool.calls.find((call) => /INSERT INTO meal_records/.test(call.sql));
  const stored = JSON.parse(insert.params[12]);
  assert.equal(stored[0].visual.status, "unavailable");
  assert.equal(stored[0].visual.cutoutUrl, undefined);
  assert.match(stored[1].itemId, /^[a-f0-9]{16}$/);
  assert.equal(stored[1].visual, null);
});

test("清理识别派生图并保护 items 内引用", () => {
  const name = `mealv_${BATCH}_${ID}.png`;
  const now = Date.UTC(2026, 9, 26);
  const entry = { name, mtimeMs: now - 48 * 3600 * 1000, size: 100 };
  assert.equal(selectOrphans([entry], new Set([name]), { now }).keptReferenced, 1);
  assert.deepEqual(selectOrphans([entry], new Set(), { now }).deletable, [name]);
  assert.ok(MEAL_DERIVED_NAME.test(name));
  assert.ok(!MEAL_DERIVED_NAME.test(`mealv_x_${ID}.png`));
  const names = collectDerivedNames([{ visual: { cutoutUrl: `/uploads/${name}` } }]);
  assert.ok(names.has(name));
  assert.ok(DERIVED_URL_PATTERN.test(`/uploads/${name}`));
});

test("分割运行文件缺失时快速返回 VISUAL_NOT_CONFIGURED", async () => {
  await assert.rejects(
    segmentImage({ pythonPath: "/definitely/missing/python", imagePath: "/definitely/missing.jpg" }),
    (error) => error.code === "VISUAL_NOT_CONFIGURED"
  );
});

test("VLM 与 normalized visual 几何不接受 null/boolean/字符串数字", () => {
  for (const bad of [null, false, "", "100"]) {
    assert.equal(normalizeBox([0, bad, 500, 700]), null);
    const visual = readyVisual();
    visual.box = [0.1, bad, 0.6, 0.7];
    visual.anchor = { x: 0.3, y: 0.4 };
    assert.equal(normalizeVisual(ID, visual).status, "unavailable");
  }
});

test("畸形视觉 payload 不抛错且保留普通识别草稿", async () => {
  for (const payload of [{ items: [] }, { visual: null, items: [] }, { visual: { status: "unavailable" }, items: [null] }]) {
    const draft = { items: [{ itemId: ID, name: "米饭", grams: 200, kcal: 232, box: [0.1, 0.1, 0.6, 0.7] }] };
    const summary = await applyFoodVisual({
      draft,
      imageUrl: "/uploads/meal_test.jpg",
      uploadsDir: "/tmp/not-used",
      segment: async () => payload
    });
    assert.equal(summary.status, "unavailable");
    assert.equal(draft.items[0].name, "米饭");
    assert.equal(draft.items[0].grams, 200);
    assert.equal(draft.items[0].kcal, 232);
    assert.equal(draft.items[0].visual.status, "unavailable");
    assert.equal(draft.items[0].visual.cutoutUrl, undefined);
  }
});

test("定位补试预留分割预算，补试超时不丢首次识别", async () => {
  const recognized = [{ itemId: ID, name: "煎蛋", grams: 100, box: null }];
  let calls = 0;
  let retryBudget = null;
  const result = await analyzeMealImage({
    imageBase64: "local-test-only",
    deadlineAt: Date.now() + IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS,
    callModel: async (options) => {
      calls += 1;
      if (!options.locationForNames) return recognized;
      retryBudget = options.timeoutMs;
      const error = new Error("timeout");
      error.code = "VISION_TIMEOUT";
      throw error;
    }
  });
  assert.equal(calls, 2);
  assert.ok(retryBudget > 0 && retryBudget <= IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS - SEGMENTATION_RESERVE_MS);
  assert.equal(result.items, recognized);
  assert.equal(result.items[0].name, "煎蛋");
  assert.equal(result.locationRetryFailed, true);
  assert.equal(result.locationRetryReason, "VISION_TIMEOUT");
});

test("分割预留耗尽时跳过低优先级补试并直接保留识别", async () => {
  const recognized = [{ itemId: ID, name: "煎蛋", grams: 100, box: null }];
  let calls = 0;
  const result = await analyzeMealImage({
    imageBase64: "local-test-only",
    deadlineAt: Date.now() + SEGMENTATION_RESERVE_MS - 1,
    callModel: async () => {
      calls += 1;
      return recognized;
    }
  });
  assert.equal(calls, 1);
  assert.equal(result.items, recognized);
  assert.equal(result.locationRetried, false);
  assert.equal(result.locationRetryFailed, true);
  assert.equal(result.locationRetryReason, "VISUAL_DEADLINE_EXCEEDED");
});

test("视觉总期限已过时不启动分割且普通草稿仍可用", async () => {
  const draft = { items: [{ itemId: ID, name: "米饭", grams: 200, kcal: 232, box: [0.1, 0.1, 0.6, 0.7] }] };
  let called = false;
  const summary = await applyFoodVisual({
    draft,
    imageUrl: "/uploads/meal_test.jpg",
    uploadsDir: "/tmp/not-used",
    deadlineAt: Date.now() - 1,
    segment: async () => { called = true; }
  });
  assert.equal(called, false);
  assert.equal(summary.reason, "VISUAL_DEADLINE_EXCEEDED");
  assert.equal(draft.items[0].kcal, 232);
  assert.equal(draft.items[0].visual.status, "unavailable");
});
