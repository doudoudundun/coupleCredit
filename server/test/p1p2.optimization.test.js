const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const bcrypt = require("bcrypt");

const { cache, Keys } = require("../src/cache");
const { createAuthRouter } = require("../src/routes/auth");
const {
  chunkTokens,
} = require("../src/services/fcmService");
const {
  buildBillsSummary,
  buildTodosSummary,
  buildInventorySummary,
} = require("../src/routes/me");

test("chunkTokens splits push tokens into batches of at most 500", () => {
  const tokens = Array.from({ length: 1001 }, (_, index) => `token-${index}`);

  const batches = chunkTokens(tokens, 500);

  assert.deepEqual(batches.map(batch => batch.length), [500, 500, 1]);
  assert.equal(batches.flat().length, tokens.length);
  assert.deepEqual(batches.flat(), tokens);
});

test("password login returns profile fields and leaves inventory and bead caches to their own routes", async () => {
  const userId = 497821;
  const password = "fixture-password";
  const row = { id: userId, username: "fixture", status: "active", auth_token_version: 0,
    nickname: "测试昵称", avatar: "/uploads/fixture.jpg", password: await bcrypt.hash(password, 4) };
  const queries = [];
  const pool = { async execute(sql) { queries.push(sql); return [[row]]; } };
  const passThrough = (_request, _response, next) => next();
  const router = createAuthRouter({ pool, config: {}, authLimiter: passThrough, strictLimiter: passThrough });
  const { route } = router.stack.find((layer) => layer.route?.path === "/login");
  let response;
  await route.stack.at(-1).handle(
    { body: { username: row.username, password } },
    { json(value) { response = value; } },
    (error) => { throw error; }
  );
  await new Promise(setImmediate);
  assert.equal(response.data.nickname, row.nickname);
  assert.equal(response.data.avatarUrl, row.avatar);
  assert.equal(queries.length, 1);
  assert.match(queries[0], /nickname, avatar/);
  assert.equal(cache.get(Keys.inventory(userId)), null);
  assert.equal(cache.get(Keys.beads(userId)), null);
});

test("buildBillsSummary aggregates income, expense and count without returning bill rows", () => {
  assert.deepEqual(buildBillsSummary([
    { incomeType: 0, amount: "12.50" },
    { incomeType: 1, amount: "100" },
    { incomeType: 0, amount: 7 },
  ]), {
    billCount: 3,
    income: 100,
    expense: 19.5,
  });
});

test("buildTodosSummary counts open, done and missed statuses", () => {
  assert.deepEqual(buildTodosSummary([
    { status: "open" },
    { status: "done" },
    { status: "missed" },
    { status: "open" },
  ]), {
    openCount: 2,
    doneCount: 1,
    missedCount: 1,
  });
});

test("buildInventorySummary counts low stock and expiration flags", () => {
  assert.deepEqual(buildInventorySummary([
    { quantity: 1, threshold: 2, isExpired: false, isExpiring: true },
    { quantity: 5, threshold: 2, isExpired: true, isExpiring: false },
    { quantity: 8, threshold: 2, isExpired: false, isExpiring: false },
  ]), {
    itemCount: 3,
    lowStockCount: 1,
    expiringCount: 2,
  });
});

test("Android API fallback and settings use the current remote domain", () => {
  const apiConfigSource = fs.readFileSync(
    path.join(__dirname, "../../app/src/main/java/com/example/couplecredit/config/ApiConfigManager.java"),
    "utf8",
  );
  const settingsSource = fs.readFileSync(
    path.join(__dirname, "../../app/src/main/java/com/example/couplecredit/activity/UserSettingsActivity.java"),
    "utf8",
  );

  assert.match(apiConfigSource, /STABLE_BASE_URL = "https:\/\/api\.couplecredit\.top"/);
  assert.doesNotMatch(apiConfigSource, /api\.datafun\.online/);
  assert.doesNotMatch(settingsSource, /api\.datafun\.online/);
});
