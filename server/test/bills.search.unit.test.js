const test = require("node:test");
const assert = require("node:assert/strict");
const { createBillsRouter } = require("../src/routes/bills");

function findRouteHandler(router, method, routePath) {
  const layer = router.stack.find(
    (entry) =>
      entry.route &&
      entry.route.path === routePath &&
      entry.route.methods[method]
  );
  assert.ok(layer, `route ${method.toUpperCase()} ${routePath} should exist`);
  return layer.route.stack[layer.route.stack.length - 1].handle;
}

async function invokeHandler(handler, req) {
  let payload;
  let capturedError;
  const res = {
    json(body) {
      payload = body;
      return res;
    }
  };
  await handler(req, res, (err) => {
    capturedError = err;
  });
  return { payload, capturedError };
}

test("GET /search rejects empty or overly long queries", async () => {
  const pool = { execute: async () => [[]] };
  const router = createBillsRouter({ pool });
  const handler = findRouteHandler(router, "get", "/search");

  const emptyRes = await invokeHandler(handler, { userId: 7, query: { q: "   " } });
  assert.equal(emptyRes.capturedError?.status, 400);
  assert.equal(emptyRes.capturedError?.code, "INVALID_REQUEST");

  const longRes = await invokeHandler(handler, { userId: 7, query: { q: "a".repeat(65) } });
  assert.equal(longRes.capturedError?.status, 400);
  assert.equal(longRes.capturedError?.code, "INVALID_REQUEST");
});

test("GET /search escapes LIKE wildcards, clamps limit, and scopes by active couple relationship", async () => {
  const executed = [];
  const pool = {
    execute: async (sql, params) => {
      executed.push({ sql, params });
      if (sql.includes("FROM couple_relationships")) {
        return [[{ relationship_id: 99, user_id_1: 10, user_id_2: 20 }]];
      }
      return [[
        {
          billId: 42,
          userId: 20,
          sharedPlanId: null,
          sharedPlanName: null,
          title: "50% 折扣咖啡_拿铁!",
          type: "餐饮",
          amount: "28.50",
          date: "2026-11-18",
          time: "09:30:00",
          incomeType: 0,
          owner: 2,
          isHelp: 0,
          relationshipId: 99,
          photos: null,
          receipts: null,
          categoryId: null,
          categoryNameSnapshot: "餐饮",
          categoryName: "餐饮"
        }
      ]];
    }
  };

  const router = createBillsRouter({ pool });
  const handler = findRouteHandler(router, "get", "/search");
  const { payload, capturedError } = await invokeHandler(handler, {
    userId: 10,
    query: { q: "50%_!", limit: "999" }
  });

  assert.equal(capturedError, undefined);
  assert.equal(payload.ok, true);
  assert.equal(payload.data.query, "50%_!");
  assert.equal(payload.data.total, 1);
  assert.equal(payload.data.bills[0].billId, 42);
  assert.equal(payload.data.bills[0].viewerOwner, "partner");

  const searchCall = executed.find((c) => c.sql.includes("FROM bills b"));
  assert.ok(searchCall, "bills search SQL should run");
  assert.match(searchCall.sql, /LIMIT 100/);
  assert.match(searchCall.sql, /ESCAPE '!'/);
  assert.equal(searchCall.params[0], 99);
  assert.equal(searchCall.params[1], 10);
  assert.equal(searchCall.params[2], "%50!%!_!!%");
});
