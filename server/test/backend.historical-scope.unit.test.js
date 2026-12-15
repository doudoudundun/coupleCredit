// Execute the real routers and transaction/idempotency helpers against isolated SQL
// fixtures. No application server, credentials or business database is used.
const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const { cache } = require("../src/cache");
const { createBillsRouter } = require("../src/routes/bills");
const { createBudgetsRouter } = require("../src/routes/budgets");
const { createInventoryRouter } = require("../src/routes/inventory");
const { createGoalsRouter } = require("../src/routes/goals");
const { createRelationshipsRouter } = require("../src/routes/relationships");

function handler(router, method, path) {
  const layer = router.stack.find(row => row.route?.path === path && row.route.methods[method]);
  assert.ok(layer, `${method} ${path} exists`);
  return layer.route.stack[0].handle;
}
async function invoke(fn, body = {}, userId = 2, params = { id: "1" }, query = {}) {
  let status = 200, data, error;
  await fn({ userId, body, params, query }, {
    status(code) { status = code; return this; },
    json(value) { data = value; return this; }
  }, value => { error = value; });
  return { status: error ? error.status || 500 : status, data, error };
}
const clone = value => JSON.parse(JSON.stringify(value));
function transactionalFixture(initial, execute) {
  let state = clone(initial), queue = Promise.resolve();
  const calls = [];
  const run = (db, sql, args = []) => {
    calls.push({ sql, args });
    return execute(db, sql, args);
  };
  const pool = {
    execute: async (sql, args) => run(state, sql, args),
    async getConnection() {
      let local, unlock, active = false;
      return {
        async beginTransaction() {
          const previous = queue;
          queue = new Promise(resolve => { unlock = resolve; });
          await previous; local = clone(state); active = true;
        },
        execute: async (sql, args) => run(local, sql, args),
        async commit() { state = local; active = false; unlock(); },
        async rollback() { if (active) { active = false; unlock(); } },
        release() {}
      };
    }
  };
  return { pool, calls, state: () => state };
}
function receiptSql(db, sql, args) {
  if (sql.startsWith("INSERT INTO idempotency_records")) {
    const key = args.slice(0, 3).join("|");
    if (db.receipts[key]) throw Object.assign(new Error("duplicate"), { code: "ER_DUP_ENTRY" });
    db.receipts[key] = { request_hash: args[3], status: "processing" };
    return [{ affectedRows: 1 }];
  }
  if (sql.startsWith("UPDATE idempotency_records")) {
    Object.assign(db.receipts[args.slice(1).join("|")], { status: "completed", response_json: args[0] });
    return [{ affectedRows: 1 }];
  }
  if (sql.includes("FROM idempotency_records")) return [[db.receipts[args.join("|")]].filter(Boolean)];
  return null;
}
const rel = { relationship_id: 9, user_id_1: 1, user_id_2: 2 };
function billFixture({ billRelationshipId = null, plan = null, owner = 1 } = {}) {
  const context = { relationship: rel, categoryStatus: "active", categoryName: "餐饮" };
  const h = transactionalFixture({
    bills: [{ bill_id: 1, user_id: 2, relationship_id: billRelationshipId,
      shared_plan_id: plan?.plan_id || null, owner, amount: 10, income_type: 0 }],
    plans: plan ? [plan] : [], receipts: {}, mutations: 0
  }, (db, sql, args) => {
    const receipt = receiptSql(db, sql, args); if (receipt) return receipt;
    if (sql.includes("FROM couple_relationships")) return [[context.relationship].filter(Boolean)];
    if (sql.includes("FROM bills WHERE bill_id")) return [[db.bills.find(row => row.bill_id === args[0])].filter(Boolean)];
    if (sql.includes("FROM item_categories ic")) return [[{
      id: "0b4f8e73-5272-4982-b425-69ca2d844a1a", name: context.categoryName, status: context.categoryStatus, icon_value: null,
      scope: "couple", collection_relationship_id: 9, relationship_status: "active",
      collection_status: "active", domain: "bills", direction: "expense"
    }]];
    if (sql.includes("FROM shared_plans")) {
      const p = db.plans.find(row => row.plan_id === args[0]);
      const activeScope = sql.includes("visibility = 'both'");
      const userId = args[activeScope ? 2 : 1];
      const permitted = p && (p.created_by === userId && (p.visibility === "self" || p.relationship_id == null)
        || activeScope && p.relationship_id === args[1] && p.visibility === "both");
      return [[permitted ? p : null].filter(Boolean)];
    }
    if (sql.startsWith("UPDATE shared_plans")) {
      const p = db.plans.find(row => row.plan_id === args[1]);
      const delta = sql.includes("current_balance -") ? -args[0] : args[0];
      if (!p || p.current_balance + delta < 0) return [{ affectedRows: 0 }];
      p.current_balance += delta; return [{ affectedRows: 1 }];
    }
    if (sql.startsWith("INSERT INTO bills")) {
      const id = db.bills.length + 1;
      db.bills.push({ bill_id: id, relationship_id: args[0], shared_plan_id: args[1],
        owner: args[2], user_id: args[3], amount: args[6], income_type: args[9] });
      db.mutations++; return [{ insertId: id }];
    }
    if (sql.startsWith("UPDATE bills")) {
      const fields = sql.slice("UPDATE bills SET ".length).split(" WHERE ")[0].split(", ");
      const bill = db.bills.find(row => row.bill_id === args[fields.length]);
      fields.forEach((field, index) => { bill[field.split(" = ")[0]] = args[index]; });
      db.mutations++; return [{ affectedRows: 1 }];
    }
    if (sql.startsWith("DELETE FROM bills")) {
      db.bills = db.bills.filter(row => row.bill_id !== args[0]); db.mutations++;
      return [{ affectedRows: 1 }];
    }
    if (sql.includes("INTO activity_events")) return [{ affectedRows: 1 }];
    throw new Error(`Unexpected SQL: ${sql}`);
  });
  const router = createBillsRouter({ pool: h.pool });
  return { ...h, context, post: handler(router, "post", "/"),
    put: handler(router, "put", "/:id"), del: handler(router, "delete", "/:id") };
}
const billBody = { billOwner: "自己", title: " 午餐 ", type: "餐饮", amount: 10,
  date: "2026-11-28", time: "12:00:00", incomeType: 0, idempotencyKey: "bill-intent-1" };

test("editing historical personal bills uses personal owner positions after binding as member 2", async () => {
  for (const [billOwner, expected] of [["自己", 1], ["对方", 2], ["共同", 3]]) {
    const h = billFixture();
    const result = await invoke(h.put, { billOwner });
    assert.equal(result.error, undefined);
    assert.equal(h.state().bills[0].owner, expected);
    assert.equal(h.state().bills[0].relationship_id, null);
  }
  const shared = billFixture({ billRelationshipId: 9 });
  assert.equal((await invoke(shared.put, { billOwner: "自己" })).error, undefined);
  assert.equal(shared.state().bills[0].owner, 2);
  const denied = billFixture();
  assert.equal((await invoke(denied.put, { billOwner: "自己" }, 1)).status, 404);
  assert.equal(denied.state().mutations, 0);
});

test("historical self wallets remain usable for bill create, edit and delete while private access stays scoped", async () => {
  const selfPlan = { plan_id: 7, relationship_id: 4, created_by: 2, visibility: "self", current_balance: 90 };
  const h = billFixture({ plan: selfPlan });
  assert.equal((await invoke(h.put, { amount: 15 })).error, undefined);
  assert.equal(h.state().plans[0].current_balance, 85);
  assert.equal((await invoke(h.del)).error, undefined);
  assert.equal(h.state().plans[0].current_balance, 100);
  assert.equal((await invoke(h.post, { ...billBody, sharedPlanId: 7 })).status, 201);
  assert.equal(h.state().plans[0].current_balance, 90);
  for (const plan of [
    { ...selfPlan, created_by: 1 },
    { ...selfPlan, relationship_id: 9, visibility: "both" },
    { ...selfPlan, relationship_id: 4, visibility: "both" }
  ]) {
    const denied = billFixture({ plan });
    assert.equal((await invoke(denied.put, { amount: 15 })).status, 404);
    assert.equal(denied.state().plans[0].current_balance, 90);
  }
});

test("new bill keys replay the same client intent after unbind/rebind and category changes", async () => {
  const h = billFixture();
  const original = await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a", type: "ignored input" });
  assert.equal(original.status, 201);
  const reads = h.calls.filter(call => call.sql.includes("FROM item_categories")).length;
  h.context.relationship = null; h.context.categoryStatus = "archived"; h.context.categoryName = "已改名";
  assert.deepEqual(await invoke(h.post, { ...billBody, categoryId: "0B4F8E73-5272-4982-B425-69CA2D844A1A" }), original);
  const replay = await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a", type: "another ignored input" });
  assert.deepEqual(replay, original);
  h.context.relationship = { relationship_id: 12, user_id_1: 2, user_id_2: 3 };
  assert.deepEqual(await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a" }), original);
  assert.equal(h.state().mutations, 1);
  assert.equal(h.calls.filter(call => call.sql.includes("FROM item_categories")).length, reads);
  for (const changed of [{ amount: 11 }, { billOwner: "对方" }, { categoryId: "1b4f8e73-5272-4982-b425-69ca2d844a1a" }, { photos: ["https://example.com/a.jpg"] }]) {
    const conflict = await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a", ...changed });
    assert.equal(conflict.error.code, "IDEMPOTENCY_CONFLICT");
  }
});

function oldHash(payload) {
  const sorted = value => Array.isArray(value) ? value.map(sorted) : value && typeof value === "object"
    ? Object.fromEntries(Object.keys(value).sort().map(key => [key, sorted(value[key])])) : value;
  return crypto.createHash("sha256").update(JSON.stringify(sorted(payload))).digest("hex");
}
test("completed old bill keys replay exact legacy intent; changed payload and unknown work remain blocked", async () => {
  const h = billFixture();
  h.context.relationship = null;
  const oldPayload = { title: "午餐", type: "原分类名", amount: 10, date: billBody.date, time: billBody.time,
    incomeType: 0, sharedPlanId: null, photos: [], receipts: [], categoryId: "0B4F8E73-5272-4982-B425-69CA2D844A1A",
    billOwner: "自己", owner: 2, isHelp: 0 };
  const original = { billId: 51, relationshipId: 9, owner: 2, isHelp: 0, type: "原分类名", categoryId: oldPayload.categoryId };
  h.state().receipts["2|bill.create|bill-intent-1"] = {
    request_hash: oldHash(oldPayload), status: "completed", response_json: JSON.stringify(original)
  };
  const replay = await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a" });
  assert.equal(replay.status, 201); assert.deepEqual(replay.data.data, original);
  for (const changed of [{ title: "新备注" }, { billOwner: "对方" }, { amount: 11 }, { sharedPlanId: 7 }]) {
    assert.equal((await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a", ...changed })).error.code, "IDEMPOTENCY_CONFLICT");
  }
  h.state().receipts["2|bill.create|bill-intent-1"].status = "processing";
  assert.equal((await invoke(h.post, { ...billBody, categoryId: "0b4f8e73-5272-4982-b425-69ca2d844a1a" })).status, 409);
  assert.equal(h.state().mutations, 0);
});
test("numeric owner clients keep strict numeric intent with both new and old bill keys", async () => {
  const body = { ...billBody, billOwner: undefined, owner: 2, isHelp: 1 };
  const h = billFixture();
  const first = await invoke(h.post, body);
  assert.equal(first.status, 201);
  h.context.relationship = null;
  assert.deepEqual(await invoke(h.post, body), first);
  assert.equal((await invoke(h.post, { ...body, owner: 1 })).error.code, "IDEMPOTENCY_CONFLICT");
  assert.equal((await invoke(h.post, { ...body, isHelp: 0 })).error.code, "IDEMPOTENCY_CONFLICT");
  const receipt = h.state().receipts["2|bill.create|bill-intent-1"];
  receipt.status = "processing";
  assert.equal((await invoke(h.post, body)).error.code, "IDEMPOTENCY_IN_PROGRESS");
  receipt.status = "completed";
  receipt.request_hash = oldHash({ title: "午餐", type: "餐饮", amount: 10,
    date: body.date, time: body.time, incomeType: 0, sharedPlanId: null,
    photos: [], receipts: [], categoryId: null, billOwner: "", owner: 2, isHelp: 1 });
  assert.deepEqual(await invoke(h.post, body), first);
  assert.equal((await invoke(h.post, { ...body, owner: 1 })).error.code, "IDEMPOTENCY_CONFLICT");
  assert.equal(h.state().mutations, 1);
});

function budgetFixture() {
  const context = { relationship: rel, changeOnLock: false, failInsert: false };
  const h = transactionalFixture({ budgets: [
    { id: 1, user_id: 1, relationship_id: null, category_id: null, amount: 100 },
    { id: 2, user_id: 2, relationship_id: null, category_id: null, amount: 200 },
    { id: 3, user_id: 1, relationship_id: 9, category_id: null, amount: 300 },
    { id: 4, user_id: 2, relationship_id: 9, category_id: null, amount: 400 }
  ], nextId: 5 }, (db, sql, args) => {
    if (sql.startsWith("SELECT id FROM users")) {
      if (context.changeOnLock) context.relationship = null;
      return [[{ id: args[0] }]];
    }
    if (sql.includes("FROM couple_relationships")) return [[context.relationship].filter(Boolean)];
    if (sql.includes("FROM item_categories ic")) return [[{
      id: args[0], name: "餐饮", status: "active", scope: "couple", collection_relationship_id: 9,
      relationship_status: "active", collection_status: "active", domain: "bills", direction: "expense"
    }]];
    if (sql.startsWith("SELECT") && sql.includes("FROM budgets")) return [db.budgets.filter(row => row.relationship_id === args[1]
      && args[1] != null || row.user_id === args[0] && row.relationship_id == null)];
    if (sql.startsWith("DELETE FROM budgets")) {
      const personal = sql.includes("user_id = ?");
      db.budgets = db.budgets.filter(row => !(row.category_id === args[1]
        && (personal ? row.user_id === args[0] && row.relationship_id == null : row.relationship_id === args[0])));
      return [{ affectedRows: 1 }];
    }
    if (sql.startsWith("INSERT INTO budgets")) {
      if (context.failInsert) throw new Error("simulated insert failure");
      db.budgets.push({ id: db.nextId++, relationship_id: args[0], user_id: args[1], category_id: args[2], amount: args[3] });
      return [{ affectedRows: 1 }];
    }
    if (sql.includes("SUM(b.amount)")) return [[{ used: "0.00" }]];
    throw new Error(`Unexpected SQL: ${sql}`);
  });
  const router = createBudgetsRouter({ pool: h.pool });
  return { ...h, context, put: handler(router, "put", "/"), get: handler(router, "get", "/") };
}
const budgetGet = (h, userId) => invoke(h.get, {}, userId, {}, { year: "2026", month: "11" });
test("either partner can clear every shared budget version without resurrecting or deleting personal state", async () => {
  cache.store.clear();
  const h = budgetFixture();
  assert.equal((await budgetGet(h, 1)).data.data.total.amount, 400);
  assert.equal((await invoke(h.put, { total: null }, 2)).error, undefined);
  for (const userId of [1, 2]) assert.equal((await budgetGet(h, userId)).data.data.total, null);
  assert.deepEqual(h.state().budgets.filter(row => row.relationship_id == null).map(row => row.amount), [100, 200]);
  assert.deepEqual(h.state().budgets.filter(row => row.relationship_id === 9).map(row => row.amount), [0]);
  const userLock = h.calls.findIndex(call => call.sql.startsWith("SELECT id FROM users"));
  assert.match(h.calls[userLock].sql, /FOR UPDATE/);
  assert.match(h.calls[userLock + 1].sql, /couple_relationships.*FOR UPDATE/);
  h.context.relationship = null; cache.store.clear();
  assert.equal((await budgetGet(h, 1)).data.data.total.amount, 100);
  assert.equal((await budgetGet(h, 2)).data.data.total.amount, 200);
});
test("shared and solo writes replace duplicate versions atomically, and changed scope or failures preserve old data", async () => {
  cache.store.clear();
  const h = budgetFixture();
  const results = await Promise.all([invoke(h.put, { total: 501 }, 1), invoke(h.put, { total: 502 }, 2)]);
  results.forEach(result => assert.equal(result.error, undefined));
  assert.deepEqual(h.state().budgets.filter(row => row.relationship_id === 9).map(row => row.amount), [502]);
  const before = clone(h.state().budgets);
  h.context.failInsert = true;
  assert.equal((await invoke(h.put, { total: 600 }, 1)).status, 500);
  assert.deepEqual(h.state().budgets, before, "delete and insert must roll back together");
  h.context.failInsert = false; h.context.changeOnLock = true;
  const stale = await invoke(h.put, { total: 600 }, 1);
  assert.equal(stale.error.code, "RELATIONSHIP_CHANGED");
  assert.deepEqual(h.state().budgets, before);
  cache.store.clear();
  h.context.changeOnLock = false;
  h.state().budgets.push({ id: 80, user_id: 2, relationship_id: null, category_id: null, amount: 80 });
  assert.equal((await invoke(h.put, { total: 900 }, 2)).error, undefined);
  assert.deepEqual(h.state().budgets.filter(row => row.relationship_id == null && row.user_id === 2).map(row => row.amount), [900]);
  assert.equal((await invoke(h.put, { total: 0 }, 2)).error, undefined);
  assert.equal(h.state().budgets.some(row => row.relationship_id == null && row.user_id === 2), false);
});
test("clearing a shared category removes both members' versions and hides the clear marker", async () => {
  cache.store.clear();
  const h = budgetFixture();
  const categoryId = "0b4f8e73-5272-4982-b425-69ca2d844a1a";
  h.state().budgets.push(
    { id: 8, user_id: 1, relationship_id: 9, category_id: categoryId, amount: 10 },
    { id: 9, user_id: 2, relationship_id: 9, category_id: categoryId, amount: 20 }
  );
  assert.equal((await invoke(h.put, { categories: [{ categoryId, amount: 0 }] }, 1)).error, undefined);
  const versions = h.state().budgets.filter(row => row.category_id === categoryId);
  assert.equal(versions.length, 1); assert.equal(versions[0].amount, 0);
  for (const userId of [1, 2]) assert.deepEqual((await budgetGet(h, userId)).data.data.categories, []);
});

test("same-name inventory merge deterministically prefers current shared rows and returns persisted ownership", async () => {
  for (const sharedPresent of [true, false]) {
    cache.store.clear();
    const h = transactionalFixture({ items: [
      { inventory_id: 1, user_id: 2, relationship_id: null, category: "食品", quantity: 2, unit: "盒", threshold: 1 },
      ...(sharedPresent ? [
        { inventory_id: 8, user_id: 1, relationship_id: 9, category: "食品", quantity: 4, unit: "盒", threshold: 1 },
        { inventory_id: 9, user_id: 2, relationship_id: 9, category: "食品", quantity: 9, unit: "盒", threshold: 1 }
      ] : [])
    ] }, (db, sql, args) => {
      if (sql.includes("FROM couple_relationships")) return [[rel]];
      if (sql.includes("FROM inventory WHERE name")) {
        const rows = db.items.slice();
        if (sql.includes("ORDER BY (relationship_id IS NOT NULL) DESC, inventory_id ASC")) {
          rows.sort((a, b) => Number(b.relationship_id != null) - Number(a.relationship_id != null) || a.inventory_id - b.inventory_id);
        }
        return [[rows[0]]];
      }
      if (sql.startsWith("UPDATE inventory")) {
        db.items.find(row => row.inventory_id === args.at(-1)).quantity = args[0];
        return [{ affectedRows: 1 }];
      }
      throw new Error(`Unexpected SQL: ${sql}`);
    });
    const post = handler(createInventoryRouter({ pool: h.pool }), "post", "/");
    const result = await invoke(post, { name: "牛奶", category: "食品", quantity: 3, unit: "盒" });
    assert.equal(result.error, undefined);
    assert.equal(result.data.data.inventoryId, sharedPresent ? 8 : 1);
    assert.equal(result.data.data.relationshipId, sharedPresent ? 9 : null);
    assert.equal(result.data.data.userId, sharedPresent ? 1 : 2);
    assert.equal(result.data.data.quantity, sharedPresent ? 7 : 5);
    if (sharedPresent) assert.equal(h.state().items[2].quantity, 9, "other same-name row stays unchanged");
  }
});

test("shared goal decrease activity carries the signed balance delta", async () => {
  for (const type of ["increase", "decrease"]) {
    const h = transactionalFixture({ receipts: {}, activity: [], entries: [], balance: 500 }, (db, sql, args) => {
      const receipt = receiptSql(db, sql, args); if (receipt) return receipt;
      if (sql.includes("FROM couple_goals")) return [[{ goal_id: "goal-1", space_id: "space-1", relationship_id: 9,
        current_amount_fen: db.balance, status: "active", title: "旅行", version: 1 }]];
      if (sql.includes("FROM housework_space_members")) return [[{ user_id: 2 }]];
      if (sql.includes("FROM couple_relationships")) return [[rel]];
      if (sql.includes("INSERT INTO couple_goal_entries")) {
        db.entries.push({ entry_id: args[0], goal_id: args[1], actor_id: args[2], type: args[3], amount_fen: args[4] });
        return [{ affectedRows: 1 }];
      }
      if (sql.includes("UPDATE couple_goals")) { db.balance += args[0]; return [{ affectedRows: 1 }]; }
      if (sql.includes("INSERT INTO couple_goal_events")) return [{ affectedRows: 1 }];
      if (sql.includes("INSERT INTO activity_events")) { db.activity.push(args); return [{ affectedRows: 1 }]; }
      if (sql.includes("FROM couple_goal_entries")) return [[db.entries.find(row => row.entry_id === args[0])]];
      throw new Error(`Unexpected SQL: ${sql}`);
    });
    const post = handler(createGoalsRouter({ pool: h.pool }), "post", "/goals/:id/entries");
    const result = await invoke(post, { type, amountFen: 100, expectedVersion: 1, idempotencyKey: "goal-sign-key" }, 2, { id: "goal-1" });
    assert.equal(result.error, undefined);
    assert.equal(h.state().activity[0][6], type === "increase" ? 100 : -100);
    assert.equal(h.state().balance, type === "increase" ? 600 : 400);
  }
});

test("new unbind revokes relationship activity atomically and preserves unrelated activity", async () => {
  for (const failAfterRevoke of [false, true]) {
    const h = transactionalFixture({ receipts: {}, events: [
      { relationshipId: 9, state: "unread" }, { relationshipId: 9, state: "seen" }, { relationshipId: 10, state: "unread" }
    ] }, (db, sql, args) => {
      const receipt = receiptSql(db, sql, args); if (receipt) return receipt;
      if (sql.includes("FROM couple_relationships")) return [[rel]];
      if (sql.startsWith("SELECT id FROM users")) return [[{ id: args[0] }]];
      if (sql.includes("JOIN housework_spaces")) return [[{ space_id: "space-1", cycle_id: "cycle-1" }]];
      if (sql.includes("SELECT * FROM housework_relationship_cycles")) return [[{
        cycle_id: "cycle-1", member_user_id_1: 1, member_user_id_2: 2
      }]];
      if (sql.includes("SELECT space_id, status FROM housework_spaces")) return [[{ space_id: "space-1", status: "active" }]];
      if (sql.includes("FROM housework_space_members")) return [[{ user_id: 1 }, { user_id: 2 }]];
      if (sql.includes("SELECT goal_id FROM couple_goals")) return [[]];
      if (sql.startsWith("UPDATE activity_events")) {
        db.events.forEach(event => { if (event.relationshipId === args[0]) event.state = "revoked"; });
        return [{ affectedRows: 2 }];
      }
      if (sql.startsWith("UPDATE users") && failAfterRevoke) throw new Error("simulated late transaction failure");
      if (sql.startsWith("UPDATE ")) return [{ affectedRows: 1 }];
      throw new Error(`Unexpected SQL: ${sql}`);
    });
    const post = handler(createRelationshipsRouter({ pool: h.pool }), "post", "/relationships/:id/unbind");
    const result = await invoke(post, { expectedVersion: "cycle-1", idempotencyKey: "unbind-key-1" }, 2, { id: "9" });
    if (failAfterRevoke) {
      assert.ok(result.error);
      assert.deepEqual(h.state().events.map(event => event.state), ["unread", "seen", "unread"]);
      assert.equal(Object.keys(h.state().receipts).length, 0);
    } else {
      assert.equal(result.error, undefined);
      assert.deepEqual(h.state().events.map(event => event.state), ["revoked", "revoked", "unread"]);
    }
  }
});
