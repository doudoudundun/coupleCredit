const assert = require("node:assert/strict");
const test = require("node:test");
const { cache } = require("../src/cache");
const { createBillsRouter } = require("../src/routes/bills");

const USER_ID = 810321;
const BILL_ID = 77219;
const CATEGORY_ID = "2c957976-c86b-44a7-81d3-d211f09225b2";

function putHandler(pool) {
  const route = createBillsRouter({ pool }).stack.find(layer =>
    layer.route && layer.route.path === "/:id" && layer.route.methods.put);
  assert.ok(route, "PUT /:id route exists");
  return route.route.stack[0].handle;
}

async function invoke(handler, body = {}) {
  let payload;
  let status = 200;
  let error;
  await handler({ userId: USER_ID, params: { id: String(BILL_ID) }, body }, {
    status(code) { status = code; return this; },
    json(value) { payload = value; return this; }
  }, value => { error = value; });
  return { status, payload, error };
}

function makePool({ category = {}, relationship = null, sharedPlanId = 902 } = {}) {
  const calls = [];
  const update = { sql: null, params: null };
  const bill = {
    bill_id: BILL_ID, relationship_id: null, shared_plan_id: sharedPlanId,
    owner: 1, user_id: USER_ID, income_type: 0, amount: 18
  };
  const conn = {
    async beginTransaction() {}, async commit() {}, async rollback() {}, release() {},
    async execute(sql, params) {
      calls.push({ sql, params });
      if (sql.includes("FROM couple_relationships")) return [relationship ? [relationship] : []];
      if (sql.includes("FROM bills WHERE bill_id")) return [[bill]];
      if (sql.includes("FROM item_categories ic")) return [[{
        id: CATEGORY_ID, name: "午餐", icon_type: "emoji", icon_value: "🍜", color: null,
        status: category.status || "active", domain: "bills", direction: "expense",
        scope: category.scope || "personal", owner_user_id: category.ownerUserId || USER_ID,
        collection_relationship_id: null, collection_status: "active", relationship_status: null
      }]];
      if (sql.startsWith("UPDATE bills")) {
        update.sql = sql;
        update.params = params;
        return [{ affectedRows: 1 }];
      }
      throw new Error(`Unexpected transaction SQL: ${sql}`);
    }
  };
  return {
    calls, update,
    async getConnection() { return conn; }
  };
}

test("category-only PUT uses the normal ownership transaction and leaves unrelated bill fields untouched", async () => {
  cache.store.clear();
  const pool = makePool();
  const result = await invoke(putHandler(pool), { categoryId: CATEGORY_ID });

  assert.equal(result.error, undefined);
  assert.equal(result.status, 200);
  assert.equal(result.payload.data.updated, true);
  assert.match(pool.update.sql, /^UPDATE bills SET category_id = \?, category_name_snapshot = \?, category_icon_snapshot = \?, type = \?/);
  assert.doesNotMatch(pool.update.sql, /(?:amount|date|time|owner|is_help|photos|receipts|shared_plan_id)\s*=/i);
  assert.deepEqual(pool.update.params, [CATEGORY_ID, "午餐", "🍜", "午餐", BILL_ID, USER_ID]);
  assert.equal(pool.calls.some(call => call.sql.includes("FROM bills WHERE bill_id")), true,
    "mutation must still load and authorize the bill under lock");
});

test("category-only clear removes the stable reference while preserving the legacy display type", async () => {
  cache.store.clear();
  const pool = makePool();
  const result = await invoke(putHandler(pool), { categoryId: null });

  assert.equal(result.error, undefined);
  assert.match(pool.update.sql, /^UPDATE bills SET category_id = \?, category_name_snapshot = \?, category_icon_snapshot = \?/);
  assert.doesNotMatch(pool.update.sql, /(?:amount|date|time|owner|is_help|photos|receipts|shared_plan_id)\s*=/i);
  assert.deepEqual(pool.update.params, [null, null, null, BILL_ID, USER_ID]);
});

test("category assignment remains inside scope and rejects an archived category", async t => {
  await t.test("other owner's personal category", async () => {
    cache.store.clear();
    const pool = makePool({ category: { ownerUserId: USER_ID + 1 } });
    const result = await invoke(putHandler(pool), { categoryId: CATEGORY_ID });
    assert.equal(result.error.status, 400);
    assert.equal(pool.update.sql, null);
  });

  await t.test("archived category", async () => {
    cache.store.clear();
    const pool = makePool({ category: { status: "archived" } });
    const result = await invoke(putHandler(pool), { categoryId: CATEGORY_ID });
    assert.equal(result.error.status, 409);
    assert.equal(result.error.code, "CATEGORY_ARCHIVED");
    assert.equal(pool.update.sql, null);
  });
});

test("empty body is rejected; supplied date and time retain legacy full-edit semantics", async () => {
  cache.store.clear();
  const untouched = makePool();
  const empty = await invoke(putHandler(untouched), {});
  assert.equal(empty.error.status, 400);
  assert.equal(untouched.calls.length, 0);

  cache.store.clear();
  const pool = makePool({ sharedPlanId: null });
  const full = await invoke(putHandler(pool), {
    amount: 24, date: "2026-10-26", time: "13:30:00", title: "午餐备注"
  });
  assert.equal(full.error, undefined);
  assert.match(pool.update.sql, /amount = \?/);
  assert.match(pool.update.sql, /date = \?/);
  assert.match(pool.update.sql, /time = \?/);
  assert.match(pool.update.sql, /title = \?/);
});
