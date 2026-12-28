const assert = require("node:assert/strict");
const test = require("node:test");
const { createAiChatRouter } = require("../src/routes/aiChat");
const { createPeriodRouter } = require("../src/routes/period");
const { createSharedPlansRouter } = require("../src/routes/sharedPlans");

const relationship = { relationship_id: 91, user_id_1: 41, user_id_2: 42 };

async function invoke(router, method, path, body) {
  const handler = router.stack.find(({ route }) => route?.path === path && route.methods[method])
    .route.stack[0].handle;
  let response;
  await handler(
    { userId: 41, params: { id: "7" }, body },
    { json(value) { response = value; } },
    (error) => { throw error; }
  );
  return response;
}

function transactionPool(execute, connectionExecute) {
  return {
    execute,
    async getConnection() {
      return { execute: connectionExecute, beginTransaction() {}, commit() {}, rollback() {}, release() {} };
    }
  };
}

function inventoryRouter(data, items, writes) {
  const pool = transactionPool(
    async (sql) => {
      assert.match(sql, /FROM couple_relationships/);
      return [[relationship]];
    },
    async (sql, params) => {
      if (sql.includes("FROM ai_extraction_results")) {
        return [[{ status: "pending", result_type: "inventory", raw_data: data }]];
      }
      if (sql.includes("FROM inventory")) {
        assert.match(sql, /WHERE relationship_id = \? AND name = \? LIMIT 1 FOR UPDATE$/);
        assert.deepEqual(params, [91, "米"]);
        return [items.filter((item) => item.relationship_id === params[0] && item.name === params[1])];
      }
      if (sql.startsWith("UPDATE ai_extraction_results")) return [{ affectedRows: 1 }];
      assert.match(sql, /^(UPDATE inventory SET quantity = quantity \+ \?|INSERT INTO inventory)/);
      writes.push(params);
      return [{ insertId: 100 }];
    }
  );
  return createAiChatRouter({ pool });
}

const otherInventory = [
  { inventory_id: 1, relationship_id: 90, user_id: 41, name: "米" },
  { inventory_id: 2, relationship_id: null, user_id: 41, name: "米" },
  { inventory_id: 3, relationship_id: null, user_id: 43, name: "米" }
];

test("AI inventory merges a trimmed name under the active relationship, including a partner's row", async () => {
  const writes = [];
  const items = [...otherInventory, { inventory_id: 4, relationship_id: 91, user_id: 42, name: "米" }];
  const router = inventoryRouter({ name: " 米 ", quantity: 2.5 }, items, writes);
  const result = await invoke(router, "post", "/extractions/:id/confirm", {});
  assert.equal(result.data.targetId, 4);
  assert.deepEqual(writes, [[2.5, 4]]);
});

test("AI inventory ignores historical and private rows and inserts with the active relationship", async () => {
  const writes = [];
  const router = inventoryRouter(JSON.stringify({ name: " 米 " }), otherInventory, writes);
  const result = await invoke(router, "post", "/extractions/:id/confirm", {});
  assert.equal(result.data.targetId, 100);
  assert.deepEqual(writes, [[41, 91, "米", "其他", 1, "个"]]);
});

test("AI inventory rejects invalid names and explicitly invalid quantities", async () => {
  for (const data of [
    { name: " " }, { name: 12 }, {},
    ...[0, -1, null, "", "2", true, NaN, Infinity].map((quantity) => ({ name: "米", quantity }))
  ]) {
    const writes = [];
    await assert.rejects(
      invoke(inventoryRouter(data, [], writes), "post", "/extractions/:id/confirm", {}),
      { status: 400, code: "INVALID_REQUEST" }
    );
    assert.deepEqual(writes, []);
  }
});

function periodRouter(writes) {
  return createPeriodRouter({ pool: {
    async execute(sql, params) {
      if (sql.includes("FROM period_records")) return [[{ id: 7, user_id: 41 }]];
      if (sql.includes("FROM couple_relationships")) return [[relationship]];
      assert.match(sql, /^UPDATE period_records SET /);
      writes.push([sql, params]);
      return [{ affectedRows: 1 }];
    }
  } });
}

for (const [label, body, column, value] of [
  ["clears null note", { note: null }, "note", null],
  ["clears empty note", { note: "" }, "note", null],
  ["updates note and omits dates", { note: " 新备注 " }, "note", "新备注"],
  ["clears null endDate and omits note", { endDate: null }, "end_date", null],
  ["clears empty endDate", { endDate: "" }, "end_date", null],
  ["updates endDate", { endDate: "2026-11-25" }, "end_date", "2026-11-25"],
  ["updates startDate", { startDate: "2026-11-20" }, "start_date", "2026-11-20"]
]) {
  test(`period PUT ${label}`, async () => {
    const writes = [];
    const result = await invoke(periodRouter(writes), "put", "/:id", body);
    assert.equal(result.ok, true);
    assert.deepEqual(writes, [
      [`UPDATE period_records SET ${column} = ?, updated_at = NOW() WHERE id = ?`, [value, 7]]
    ]);
  });
}

test("period PUT leaves an empty patch untouched and rejects invalid dates", async () => {
  const writes = [];
  const router = periodRouter(writes);
  assert.equal((await invoke(router, "put", "/:id", {})).ok, true);
  for (const body of [
    { startDate: null }, { startDate: "" }, { startDate: "invalid" },
    { startDate: "2026-02-29" }, { endDate: "2026-02-30" }, { endDate: 123 }
  ]) {
    await assert.rejects(invoke(router, "put", "/:id", body), { status: 400, code: "INVALID_REQUEST" });
  }
  assert.deepEqual(writes, []);
});

test("period POST supports optional endDate, rejects endDate earlier than startDate, and only auto-closes earlier open records", async () => {
  const inserts = [];
  const updates = [];
  const router = createPeriodRouter({
    pool: {
      async execute(sql, params) {
        if (sql.includes("FROM couple_relationships")) return [[relationship]];
        if (sql.startsWith("UPDATE period_records SET end_date")) {
          updates.push([sql, params]);
          return [{ affectedRows: 0 }];
        }
        if (sql.startsWith("INSERT INTO period_records")) {
          inserts.push(params);
          return [{ insertId: 19 }];
        }
        return [[]];
      },
    },
  });
  const res = {
    statusCode: 200,
    status(code) { this.statusCode = code; return this; },
    json(payload) { this.payload = payload; },
  };
  const postHandler = router.stack.find(({ route }) => route?.path === "/" && route.methods.post)
    .route.stack[0].handle;

  await postHandler({ userId: 41, params: {}, body: { startDate: "2026-12-10", endDate: "2026-12-14", note: "默认5天" } }, res, (err) => { throw err; });
  assert.equal(res.statusCode, 201);
  assert.equal(res.payload.data.id, 19);
  assert.deepEqual(inserts[0], [41, 91, "2026-12-10", "2026-12-14", "默认5天"]);
  assert.equal(updates.length, 1);
  assert.match(updates[0][0], /AND start_date <= \?/);
  assert.deepEqual(updates[0][1], ["2026-12-10", 41, "2026-12-10"]);

  await assert.rejects(
    postHandler({ userId: 41, params: {}, body: { startDate: "2026-12-10", endDate: "2026-12-08" } }, res, (err) => { throw err; }),
    { status: 400, code: "INVALID_REQUEST" }
  );
});

test("plan.entry writes positive cents for deposits and negative cents for withdrawals", async () => {
  const events = [];
  const pool = transactionPool(
    async (sql) => {
      if (sql.includes("FROM couple_relationships")) return [[relationship]];
      if (sql.includes("FROM shared_plans")) return [[{ relationship_id: 91, name: "旅行基金" }]];
      assert.match(sql, /^UPDATE shared_plans SET current_balance/);
      return [{ affectedRows: 1 }];
    },
    async (sql, params) => {
      if (sql.includes("FROM couple_relationships")) return [[relationship]];
      assert.match(sql, /^INSERT INTO activity_events/);
      events.push(params.slice(1));
      return [{ affectedRows: 1 }];
    }
  );
  const router = createSharedPlansRouter({ pool });
  for (const direction of ["in", "out"]) {
    const result = await invoke(router, "post", "/:id/adjust", { amount: 5.25, direction });
    assert.equal(result.ok, true);
  }
  assert.deepEqual(events, [
    [91, 42, 41, "plan.entry", "7", 525, "旅行基金"],
    [91, 42, 41, "plan.entry", "7", -525, "旅行基金"]
  ]);
});
