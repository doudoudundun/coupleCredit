/**
 * 热量 / 食物识别模块单元测试 —— 纯函数 + 单路由，不依赖真实数据库。
 *
 * 覆盖：
 *  - 营养换算口径：per-100g 优先、老数据（unit=100g）回退、单位克重优先、全缺时返回 null；
 *  - analyze 入参防线：超长文字 400、非法图片 415、过大像素图片 422。
 */
const assert = require("node:assert/strict");
const test = require("node:test");

const {
  createCalorieRouter,
  createNutritionRouter,
  scaleNutrition,
  isPer100Unit,
  clampMacroGrams,
  normalizeImageUrl,
  prepareImageForVision,
  sumMacros,
  persistMealImage
} = require("../src/routes/calorie");

const fs = require("node:fs");
const path = require("node:path");
const zlib = require("node:zlib");
const sharp = require("sharp");

function pngChunk(type, data) {
  const typeBytes = Buffer.from(type);
  const bytes = Buffer.concat([typeBytes, data]);
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte;
    for (let i = 0; i < 8; i++) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
  }
  const size = Buffer.alloc(4), checksum = Buffer.alloc(4);
  size.writeUInt32BE(data.length);
  checksum.writeUInt32BE((crc ^ 0xffffffff) >>> 0);
  return Buffer.concat([size, bytes, checksum]);
}

function solidGrayPng(width, height) {
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0); header.writeUInt32BE(height, 4); header[8] = 8;
  // PNG filter byte 0 followed by grayscale zeroes for each row.
  const compressed = zlib.deflateSync(Buffer.alloc((width + 1) * height));
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    pngChunk("IHDR", header), pngChunk("IDAT", compressed), pngChunk("IEND", Buffer.alloc(0))]);
}

/* ------------------------------------------------------------------ *
 * mock 池 / 路由调用（风格同 test/housework.unit.test.js）
 * ------------------------------------------------------------------ */

function createMockPool() {
  return {
    calls: [],
    async execute(sql, params) {
      this.calls.push({ sql, params });
      return [[], []];
    }
  };
}

// /analyze 的 stack 是 [上传中间件, 业务处理]，取最后一个才是真正逻辑
function getRouteHandler(router, routePath, method) {
  const layer = router.stack.find(
    (entry) => entry.route && entry.route.path === routePath && entry.route.methods[method]
  );
  const stack = layer?.route?.stack || [];
  return stack[stack.length - 1]?.handle;
}

async function invokeRoute(handler, { userId = 1, body = {}, query = {}, params = {} } = {}) {
  let statusCode = 200;
  let jsonPayload;
  let nextError;
  const res = {
    status(code) {
      statusCode = code;
      return this;
    },
    json(payload) {
      jsonPayload = payload;
      return this;
    }
  };
  await handler({ userId, body, query, params }, res, (error) => {
    nextError = error;
  });
  return { statusCode, jsonPayload, nextError };
}

/* ------------------------------------------------------------------ *
 * 营养换算
 * ------------------------------------------------------------------ */

test("scaleNutrition 优先使用 per-100g 数据并按克数线性换算", () => {
  const egg = {
    calories_per_100g: 144,
    protein_per_100g: 13.3,
    fat_per_100g: 8.8,
    carb_per_100g: 2.8,
    calories_per_unit: 72,
    unit: "个",
    grams_per_unit: 50
  };
  assert.deepEqual(scaleNutrition(egg, 100), { kcal: 144, protein: 13.3, fat: 8.8, carb: 2.8 });
  assert.deepEqual(scaleNutrition(egg, 50), { kcal: 72, protein: 6.7, fat: 4.4, carb: 1.4 });
});

test("scaleNutrition 对老数据（只有 calories_per_unit + unit=100g）按每 100 克处理", () => {
  const legacy = { calories_per_unit: 116, unit: "100g" };
  assert.equal(scaleNutrition(legacy, 100).kcal, 116);
  assert.equal(scaleNutrition(legacy, 200).kcal, 232);
  assert.equal(scaleNutrition(legacy, 100).protein, null);
});

test("scaleNutrition 对可数食物按单位克重折算", () => {
  const countable = { calories_per_unit: 72, unit: "个", grams_per_unit: 50 };
  assert.equal(scaleNutrition(countable, 100).kcal, 144);
  assert.equal(scaleNutrition(countable, 25).kcal, 36);
});

test("scaleNutrition 在完全缺数据时返回 null 而不是 0", () => {
  assert.deepEqual(scaleNutrition({}, 100), { kcal: null, protein: null, fat: null, carb: null });
  // 有单位热量但没有单位克重，无法把「份」换算成克，也只能给 null
  assert.equal(scaleNutrition({ calories_per_unit: 300, unit: "份" }, 100).kcal, null);
});

test("isPer100Unit 只认 100g / 100ml 这类明确单位", () => {
  for (const unit of ["100g", "100 g", "100ml", "100克", "100毫升", "100ML"]) {
    assert.equal(isPer100Unit(unit), true, unit);
  }
  for (const unit of ["g", "克", "个", "份", "", null, undefined]) {
    assert.equal(isPer100Unit(unit), false, String(unit));
  }
});

test("clampMacroGrams 钳制越界与非法值", () => {
  assert.equal(clampMacroGrams(13.34), 13.3);
  assert.equal(clampMacroGrams(-5), 0);
  assert.equal(clampMacroGrams(1e9), 1000);
  assert.equal(clampMacroGrams(null), null);
  assert.equal(clampMacroGrams("abc"), null);
});

test("营养库搜索及详情保留未知单位热量，真实零仍为零", async () => {
  const rows = [
    { id: 1, name: "未知单位热量", calories_per_unit: null, calories_per_100g: null,
      protein_per_100g: 10, grams_per_unit: 100, unit: "份", verified: 1 },
    { id: 2, name: "真实零热量", calories_per_unit: "0", calories_per_100g: null,
      grams_per_unit: 100, unit: "100g", verified: 1 },
    { id: 3, name: "旧百克热量", calories_per_unit: "72.5", calories_per_100g: null,
      grams_per_unit: 100, unit: "100g", verified: 1 }
  ];
  const pool = { async execute(sql, params) {
    return [sql.includes("WHERE name = ?") ? rows.filter((row) => row.name === params[0]) : rows, []];
  } };
  const router = createNutritionRouter({ pool });
  const search = await invokeRoute(getRouteHandler(router, "/search", "get"),
    { query: { q: "__unit_energy_null_regression__" } });
  assert.equal(search.nextError, undefined);
  const items = search.jsonPayload.data.items;
  assert.equal(items[0].caloriesPerUnit, null);
  assert.equal(items[0].caloriesPer100g, null);
  assert.equal(items[0].gramsPerUnit, 100);
  assert.equal(items[0].proteinPer100g, 10);
  assert.equal(items[1].caloriesPerUnit, 0);
  assert.equal(items[1].caloriesPer100g, 0);
  assert.equal(items[2].caloriesPerUnit, 72.5);
  assert.equal(items[2].caloriesPer100g, 72.5);
  for (const [name, expected] of [["未知单位热量", null], ["真实零热量", 0], ["旧百克热量", 72.5]]) {
    const detail = await invokeRoute(getRouteHandler(router, "/", "get"), { query: { name } });
    assert.equal(detail.nextError, undefined);
    assert.equal(detail.jsonPayload.data.item.caloriesPerUnit, expected);
  }
});

test("营养库新增拒绝未知单位热量并接受真实零", async () => {
  const pool = createMockPool();
  const handler = getRouteHandler(createNutritionRouter({ pool }), "/", "post");
  for (const value of [null, "", "   ", false]) {
    const response = await invokeRoute(handler, { body: { name: "食物", unit: "份", caloriesPerUnit: value } });
    assert.equal(response.nextError?.status, 400);
  }
  assert.equal(pool.calls.length, 0);
  const zero = await invokeRoute(handler, { body: { name: "食物", unit: "份", caloriesPerUnit: 0 } });
  assert.equal(zero.nextError, undefined);
  assert.equal(zero.jsonPayload.ok, true);
  assert.equal(pool.calls[0].params[1], 0);
  assert.match(pool.calls[0].sql, /'manual', 0/);
  assert.doesNotMatch(pool.calls[0].sql, /ON DUPLICATE KEY UPDATE/);
});

test("普通新增遇到同名食材返回冲突，不覆盖公共数据", async () => {
  let attempts = 0;
  const pool = { async execute(sql) {
    attempts += 1;
    assert.match(sql, /^INSERT INTO ingredient_nutrition/);
    const error = new Error("duplicate");
    error.code = "ER_DUP_ENTRY";
    throw error;
  } };
  const handler = getRouteHandler(createNutritionRouter({ pool }), "/", "post");
  const result = await invokeRoute(handler, { body: { name: "鸡蛋", unit: "个", caloriesPerUnit: 1 } });
  assert.equal(result.nextError?.status, 409);
  assert.equal(result.nextError?.code, "NUTRITION_ALREADY_EXISTS");
  assert.equal(attempts, 1);
});

test("审核每百克热量按已知单位换算，并保护并发单位变更", async () => {
  const cases = [
    { unit: "g", grams: null, per100: 143, perUnit: 1.43 },
    { unit: "克", grams: null, per100: 143, perUnit: 1.43 },
    { unit: "ml", grams: null, per100: 813.28, perUnit: 8.13 },
    { unit: "100g", grams: null, per100: 130, perUnit: 130 },
    { unit: "个", grams: "50.00", per100: 143, perUnit: 71.5 },
    { unit: "个", grams: "50.00", per100: 0, perUnit: 0 }
  ];
  for (const example of cases) {
    const calls = [];
    const pool = { async execute(sql, params) {
      calls.push({ sql, params });
      return calls.length === 1
        ? [[{ unit: example.unit, grams_per_unit: example.grams }]]
        : [{ affectedRows: 1 }];
    } };
    const handler = getRouteHandler(createNutritionRouter({ pool }), "/verify/:id", "put");
    const result = await invokeRoute(handler, { params: { id: "1" }, body: { caloriesPer100g: example.per100 } });
    assert.equal(result.nextError, undefined, example.unit);
    assert.equal(calls[1].params[1], example.per100);
    assert.equal(calls[1].params[2], example.perUnit, example.unit);
    assert.match(calls[1].sql, /unit = \? AND grams_per_unit <=> \?/);
    assert.deepEqual(calls[1].params.slice(-2), [example.unit, example.grams]);
  }
});

test("审核缺少每份重量时拒绝更新热量，并拒绝过期单位快照", async () => {
  for (const [unit, grams, affected, expectedStatus] of [
    ["份", null, 1, 422], ["个", "50.00", 0, 409]
  ]) {
    const calls = [];
    const pool = { async execute(sql, params) {
      calls.push({ sql, params });
      return calls.length === 1 ? [[{ unit, grams_per_unit: grams }]] : [{ affectedRows: affected }];
    } };
    const handler = getRouteHandler(createNutritionRouter({ pool }), "/verify/:id", "put");
    const result = await invokeRoute(handler, { params: { id: "1" }, body: { caloriesPer100g: 200 } });
    assert.equal(result.nextError?.status, expectedStatus);
    assert.equal(calls.length, expectedStatus === 422 ? 1 : 2);
  }
});

/* ------------------------------------------------------------------ *
 * analyze 入参防线
 * ------------------------------------------------------------------ */

test("analyze 对超长文字直接 400，不进入模型调用", async () => {
  const pool = createMockPool();
  const router = createCalorieRouter({ pool });
  const handler = getRouteHandler(router, "/analyze", "post");
  const result = await invokeRoute(handler, { body: { text: "米".repeat(201) } });
  assert.equal(result.nextError?.status, 400);
  assert.equal(result.nextError?.code, "INVALID_REQUEST");
  assert.equal(pool.calls.length, 0);
});

test("analyze 对非法图片返回 415 INVALID_IMAGE 而不是 500", async () => {
  const pool = createMockPool();
  const router = createCalorieRouter({ pool });
  const handler = getRouteHandler(router, "/analyze", "post");
  // 非图片字节：sharp 会抛原生 Error（无 status），不能泄露到底层响应。
  const result = await invokeRoute(handler, {
    body: { imageBase64: Buffer.from("definitely-not-an-image").toString("base64") }
  });
  assert.equal(result.nextError?.status, 415);
  assert.equal(result.nextError?.code, "INVALID_IMAGE");
});

test("analyze 拒绝压缩后很小但超过 32MP 的图片，普通图片仍可处理", async () => {
  const small = solidGrayPng(64, 64);
  const normalized = await prepareImageForVision(small);
  assert.equal((await sharp(normalized).metadata()).format, "jpeg");

  const image = solidGrayPng(5793, 5793); // 33,558,849 pixels, just above 32 Mi pixels.
  assert.ok(image.length < 50 * 1024);
  const meta = await sharp(image, { limitInputPixels: false }).metadata();
  assert.equal(meta.width * meta.height, 33558849);
  const pool = createMockPool();
  const handler = getRouteHandler(createCalorieRouter({ pool }), "/analyze", "post");
  const result = await invokeRoute(handler, { body: { imageBase64: image.toString("base64") } });
  assert.equal(result.nextError?.status, 422);
  assert.equal(result.nextError?.code, "IMAGE_PIXEL_LIMIT");
  assert.equal(pool.calls.length, 0);
});

test("analyze 三种入参都缺时返回 400 INVALID_REQUEST", async () => {
  const pool = createMockPool();
  const router = createCalorieRouter({ pool });
  const handler = getRouteHandler(router, "/analyze", "post");
  const result = await invokeRoute(handler, { body: {} });
  assert.equal(result.nextError?.status, 400);
  assert.equal(result.nextError?.code, "INVALID_REQUEST");
});

test("analyze 原样返回可选识别诊断元数据，兼容旧版无该字段", async () => {
  const meta = { version: 1, mode: "prompt", preprocessing: { applied: false },
    passes: [{ pass: "recognize", errorCode: "VISION_BAD_OUTPUT" }, { pass: "coarse" }],
    fallback: { attempted: true, used: true, detailsUnavailable: true, reason: "COARSE_RECOGNITION" } };
  for (const supplied of [meta, undefined]) {
    const pool = createMockPool();
    const router = createCalorieRouter({ pool, analyzeText: async () => ({ source: "text", items: [],
      ...(supplied ? { recognitionMeta: supplied } : {}) }) });
    const result = await invokeRoute(getRouteHandler(router, "/analyze", "post"), { body: { text: "米饭" } });
    assert.equal(result.nextError, undefined);
    assert.equal(result.jsonPayload.data.degraded, false);
    assert.equal(result.jsonPayload.data.source, "text");
    assert.equal(Object.hasOwn(result.jsonPayload.data, "recognitionMeta"), Boolean(supplied));
    if (supplied) assert.deepEqual(result.jsonPayload.data.recognitionMeta, meta);
    assert.equal(pool.calls.length, 0);
  }
});

/* ------------------------------------------------------------------ *
 * 照片与宏量汇总
 * ------------------------------------------------------------------ */

test("normalizeImageUrl 只接受本站 /uploads 下的图片", () => {
  assert.equal(normalizeImageUrl("/uploads/meal_abc123.jpg"), "/uploads/meal_abc123.jpg");
  assert.equal(normalizeImageUrl("  /uploads/a1B2.png  "), "/uploads/a1B2.png");
  for (const bad of [
    "https://evil.example/a.jpg",
    "//evil.example/a.jpg",
    "/uploads/../etc/passwd",
    "/uploads/a.svg",
    "/uploads/a.jpg?x=1",
    "data:image/png;base64,AAAA",
    "",
    null,
    undefined
  ]) {
    assert.equal(normalizeImageUrl(bad), null, String(bad));
  }
});

test("record 丢弃非 /uploads 的 imageUrl，只把合法路径写进记录", async () => {
  const pool = createMockPool();
  const router = createCalorieRouter({ pool });

  const bad = await invokeRoute(getRouteHandler(router, "/record", "post"), {
    body: { mealType: "manual", calories: 300, imageUrl: "https://evil.example/a.jpg" }
  });
  assert.equal(bad.statusCode, 201);
  const badInsert = pool.calls.find((call) => /INSERT INTO meal_records/.test(call.sql));
  // 参数位：… proteinG, fatG, carbG, imageUrl …
  assert.equal(badInsert.params[11], null);

  pool.calls.length = 0;
  const good = await invokeRoute(getRouteHandler(router, "/record", "post"), {
    body: { mealType: "manual", calories: 300, imageUrl: "/uploads/meal_abc123.jpg" }
  });
  assert.equal(good.statusCode, 201);
  const goodInsert = pool.calls.find((call) => /INSERT INTO meal_records/.test(call.sql));
  assert.equal(goodInsert.params[11], "/uploads/meal_abc123.jpg");
});

test("sumMacros 在没有宏量数据时返回 null，而不是 0", () => {
  assert.equal(sumMacros([]), null);
  assert.equal(sumMacros([{ calories: 300, protein_g: null, fat_g: null, carb_g: null }]), null);
  assert.deepEqual(
    sumMacros([
      { protein_g: "10.5", fat_g: 5, carb_g: 20 },
      { protein_g: 3, fat_g: null, carb_g: 7 }
    ]),
    { protein: 13.5, fat: 5, carb: 27, recordCount: 2,
      nutritionCoverage: { calories: "unknown", protein: "complete", fat: "partial", carb: "complete" } }
  );
});

test("persistMealImage 落到 server/uploads 且返回的 URL 能被 record 接受", async () => {
  const jpeg = Buffer.from([0xff, 0xd8, 0xff, 0xd9]); // 最小 JPEG 头尾，内容不重要
  const url = await persistMealImage(jpeg);
  try {
    assert.ok(url, "落盘应返回 URL");
    // 与服务端静态目录一致：routes/../../uploads
    const expected = path.resolve(__dirname, "../uploads", path.basename(url));
    assert.equal(path.dirname(expected), path.resolve(__dirname, "../uploads"));
    assert.ok(fs.existsSync(expected), "文件应真的写进 server/uploads");
    assert.equal(fs.statSync(expected).size, jpeg.length);
    // 回传的路径必须能通过 record 的校验，否则图存下来了却记不进历史
    assert.equal(normalizeImageUrl(url), url);
  } finally {
    if (url) fs.rmSync(path.resolve(__dirname, "../uploads", path.basename(url)), { force: true });
  }
});
