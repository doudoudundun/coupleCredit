"use strict";

const assert = require("node:assert/strict");
const test = require("node:test");

const {
  todayDateString,
  materializeRecurringTemplates,
  invalidateRecurringMaterialization,
  resetMaterializationCache
} = require("../src/utils/recurringBills");

test("lazy materialization probes read-only when no template is due and throttles same-day repeats", async () => {
  resetMaterializationCache();
  let probeCalls = 0;
  let txCalls = 0;

  const mockPool = {
    async execute(sql) {
      if (sql.includes("SELECT 1 AS has_due")) {
        probeCalls += 1;
        return [[]];
      }
      throw new Error(`Unexpected pool.execute: ${sql}`);
    },
    async getConnection() {
      txCalls += 1;
      throw new Error("Write transaction should not open when no templates are due");
    }
  };

  const first = await materializeRecurringTemplates(mockPool, 101, { relationship: null, lazy: true });
  const second = await materializeRecurringTemplates(mockPool, 101, { relationship: null, lazy: true });

  assert.equal(first, 0);
  assert.equal(second, 0);
  assert.equal(probeCalls, 1, "second same-day call must hit in-memory throttle");
  assert.equal(txCalls, 0, "no write transaction should be opened");

  invalidateRecurringMaterialization(101, null);
  await materializeRecurringTemplates(mockPool, 101, { relationship: null, lazy: true });
  assert.equal(probeCalls, 2, "invalidating cache must re-probe on next lazy call");
});

test("lazy materialization opens write transaction when due template exists and caches afterwards", async () => {
  resetMaterializationCache();
  let probeCalls = 0;
  let txCalls = 0;

  const mockPool = {
    async execute(sql) {
      if (sql.includes("SELECT 1 AS has_due")) {
        probeCalls += 1;
        return [[{ has_due: 1 }]];
      }
      throw new Error(`Unexpected pool.execute: ${sql}`);
    },
    async getConnection() {
      txCalls += 1;
      return {
        async beginTransaction() {},
        async commit() {},
        async rollback() {},
        release() {},
        async execute(sql) {
          if (sql.includes("FOR UPDATE")) {
            const today = todayDateString();
            return [[{
              id: 7,
              frequency: "monthly",
              day_of_month: Number(today.slice(8, 10)),
              day_of_week: null,
              next_due_on: today
            }]];
          }
          if (sql.includes("INSERT INTO recurring_bill_instances")) {
            return [{ affectedRows: 1 }];
          }
          if (sql.includes("UPDATE recurring_bill_templates")) {
            return [{ affectedRows: 1 }];
          }
          throw new Error(`Unexpected tx sql: ${sql}`);
        }
      };
    }
  };

  const created1 = await materializeRecurringTemplates(mockPool, 202, { relationship: null, lazy: true });
  const created2 = await materializeRecurringTemplates(mockPool, 202, { relationship: null, lazy: true });

  assert.equal(created1, 1);
  assert.equal(created2, 0);
  assert.equal(probeCalls, 1);
  assert.equal(txCalls, 1);
});
