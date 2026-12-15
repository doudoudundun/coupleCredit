const assert = require("node:assert/strict");
const test = require("node:test");
const { cache, Keys } = require("../src/cache");
const { createAssetsRouter } = require("../src/routes/assets");
const { createMeRouter } = require("../src/routes/me");

async function get(router, path, userId) {
  const { route } = router.stack.find((layer) => layer.route?.path === path);
  let body;
  await route.stack[0].handle({ userId, query: {} }, { json(value) { body = value; } }, (error) => { throw error; });
  return body.data;
}

test("overview leaves the full asset cache to the stats route", async () => {
  const userId = 4931728;
  const now = new Date();
  const today = [now.getFullYear(), String(now.getMonth() + 1).padStart(2, "0"), String(now.getDate()).padStart(2, "0")].join("-");
  const pool = {
    async execute(sql) {
      if (/FROM couple_relationships/.test(sql)) return [[]];
      if (/FROM assets/.test(sql)) {
        if (/GROUP BY category/.test(sql)) return [[{ category: "家居", count: 3, totalValue: "1130" }]];
        if (/GROUP BY status/.test(sql)) return [[{ status: "active", count: 2 }, { status: "disposed", count: 1 }]];
        if (/LIMIT 1/.test(sql)) return [[{ assetId: 32 }]];
        if (/purchase_price as purchasePrice/.test(sql)) {
          assert.match(sql, /AND status IN \('active', 'idle'\)/);
          return [[{ purchaseDate: null, purchasePrice: "100" }, { purchaseDate: today, purchasePrice: "30" }]];
        }
        return [[{ totalCount: 3, totalValue: "130" }]];
      }
      return [[]];
    },
  };
  const overview = await get(createMeRouter({ pool }), "/overview", userId);
  assert.equal(overview.assetStats.data.totalValue, 130);
  assert.equal(cache.get(Keys.assetStats(userId)), null);

  const stats = await get(createAssetsRouter({ pool }), "/stats", userId);
  assert.equal(stats.dailyAvgCost, 30);
  assert.deepEqual(stats.categoryBreakdown, [{ category: "家居", count: 3, totalValue: 1130 }]);
  assert.deepEqual(stats.statusBreakdown, { active: 2, idle: 0, disposed: 1 });
  assert.equal(stats.latestItem.assetId, 32);
});
