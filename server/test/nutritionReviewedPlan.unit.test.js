"use strict";

const assert = require("node:assert/strict");
const { spawnSync } = require("node:child_process");
const path = require("node:path");
const test = require("node:test");
const {
  validatePlan, buildUpdateSql, buildInsertSql, compareSnapshots, unitConsistency,
  runReviewedPlan, parseArgs
} = require("../scripts/apply-nutrition-reviewed-plan.cjs");

const TYPES = { id: 3, name: 253, calories_per_unit: 246, unit: 253, category: 253,
  calories_per_100g: 246, protein_per_100g: 246, fat_per_100g: 246, carb_per_100g: 246,
  grams_per_unit: 246, aliases: 253, source: 253, verified: 1, metadata_json: 245,
  created_at: 12, updated_at: 12, record_id: 3, calories: 246, items: 245 };
const fieldsFor = (row) => Object.keys(row).map((name) => ({ name, columnType: TYPES[name] ?? 253 }));
const clone = (value) => structuredClone(value);

function nutritionRow(overrides = {}) {
  return { id: 1, name: "鸡蛋", calories_per_unit: "144.00", unit: "个", category: "蛋类",
    calories_per_100g: "144.00", protein_per_100g: "13.30", fat_per_100g: "8.80",
    carb_per_100g: "2.80", grams_per_unit: "50.00", aliases: "蛋,鸡蛋", source: "seed", verified: 1,
    metadata_json: '{"source":{"a":1,"b":2}}', created_at: "2026-01-02 03:04:05",
    updated_at: "2026-01-02 03:04:05", ...overrides };
}

function mealRow(overrides = {}) {
  return { record_id: 1, calories: "120.00", items: '[{"name":"鸡蛋","grams":50}]', ...overrides };
}

function updateFor(row, changes = { calories_per_unit: 72 }) {
  return { id: row.id, expectedBefore: clone(row), changes, reason: "Reviewed serving weight" };
}

function insertFor(name = "新食材") {
  return { name, calories_per_unit: 100, unit: "100g", calories_per_100g: 100,
    grams_per_unit: 100, source: "manual", verified: 1,
    provenance: { url: "https://example.org/food", basis: "per 100 g" } };
}

class FakeConnection {
  constructor(rows = [nutritionRow()], meals = [mealRow()], options = {}) {
    this.rows = clone(rows);
    this.meals = clone(meals);
    this.options = options;
    this.calls = [];
    this.backup = null;
  }
  async query(sql) {
    this.calls.push({ type: "query", sql });
    if (sql.startsWith("SHOW TRIGGERS")) return [this.options.triggers || []];
    return [[]];
  }
  async beginTransaction() {
    this.calls.push({ type: "begin" });
    this.backup = { rows: clone(this.rows), meals: clone(this.meals) };
  }
  async commit() {
    this.calls.push({ type: "commit" });
    if (this.options.commitFails) throw new Error("connection lost");
    this.backup = null;
  }
  async rollback() {
    this.calls.push({ type: "rollback" });
    if (this.options.rollbackFails) throw new Error("connection lost");
    if (this.backup) {
      this.rows = this.backup.rows;
      this.meals = this.backup.meals;
      this.backup = null;
    }
  }
  async execute(sql, params) {
    this.calls.push({ type: "execute", sql, params: clone(params) });
    if (sql.includes("FROM information_schema.TABLES")) {
      return [[{ name: "ingredient_nutrition", engine: this.options.nonTransactional ? "MyISAM" : "InnoDB" },
        { name: "meal_records", engine: "InnoDB" }]];
    }
    if (sql.startsWith("SELECT * FROM ingredient_nutrition WHERE id")) {
      const found = this.rows.filter((row) => row.id === params[0]).map(clone);
      return [found, fieldsFor(found[0] || this.rows[0] || nutritionRow())];
    }
    if (sql.startsWith("SELECT * FROM ingredient_nutrition WHERE name")) {
      const found = this.rows.filter((row) => row.name.toLowerCase() === params[0].toLowerCase()).map(clone);
      return [found, fieldsFor(found[0] || this.rows[0] || nutritionRow())];
    }
    if (sql.startsWith("SELECT * FROM meal_records")) {
      const found = this.meals.filter((row) => row.record_id > params[0])
        .sort((a, b) => a.record_id - b.record_id).slice(0, 500).map(clone);
      return [found, fieldsFor(found[0] || mealRow())];
    }
    if (sql.startsWith("UPDATE ingredient_nutrition")) {
      const row = this.rows.find((candidate) => candidate.id === params[params.length - 1]);
      const names = [...sql.matchAll(/`([^`]+)` = \?/gu)].map((match) => match[1]);
      names.forEach((name, index) => {
        row[name] = TYPES[name] === 246 && params[index] !== null ? Number(params[index]).toFixed(2) : params[index];
      });
      row.updated_at = "2026-10-31 12:00:00";
      if (this.options.mutateMeal) this.meals[0].calories = "999.00";
      if (this.options.mutateLastMeal) this.meals[this.meals.length - 1].calories = "999.00";
      if (this.options.mutateOtherColumn) row.category = "unexpected";
      return [{ affectedRows: this.options.badAffectedRows ? 0 : 1 }];
    }
    if (sql.startsWith("INSERT INTO ingredient_nutrition")) {
      const names = [...sql.matchAll(/`([^`]+)`/gu)].map((match) => match[1]);
      const id = Math.max(0, ...this.rows.map((row) => row.id)) + 1;
      const row = nutritionRow({ id, name: "", calories_per_unit: "0.00", unit: "", category: null,
        calories_per_100g: null, protein_per_100g: null, fat_per_100g: null, carb_per_100g: null,
        grams_per_unit: null, aliases: null, source: "seed", verified: 1, metadata_json: null });
      names.forEach((name, index) => {
        row[name] = TYPES[name] === 246 && params[index] !== null ? Number(params[index]).toFixed(2) : params[index];
      });
      this.rows.push(row);
      return [{ affectedRows: 1, insertId: id }];
    }
    throw new Error("Unexpected SQL in fake connection");
  }
}

test("plan validation accepts only precise reviewed fields and bounded values", () => {
  const row = nutritionRow();
  const plan = { updates: [updateFor(row)], inserts: [insertFor()] };
  assert.equal(validatePlan(plan), plan);
  for (const changes of [
    { name: "renamed" }, { sodium_mg_per_100g: 3 }, { "unit` = 'x' --": "a" },
    { protein_per_100g: 100.01 }, { calories_per_unit: -1 }, { calories_per_unit: null },
    { grams_per_unit: 0.001 }, { source: "external" }, { verified: true }, { unit: "x".repeat(21) }
  ]) {
    assert.throws(() => validatePlan({ updates: [updateFor(row, changes)], inserts: [] }), { code: "INVALID_PLAN" });
  }
  assert.throws(() => validatePlan({ updates: [updateFor(row), updateFor(row)], inserts: [] }), { code: "INVALID_PLAN" });
  assert.throws(() => validatePlan({ updates: [], inserts: [insertFor("Milk"), insertFor("milk")] }), { code: "INVALID_PLAN" });
  assert.throws(() => validatePlan({ updates: [], inserts: [{ ...insertFor(), provenance: { url: "file:///tmp/a", basis: "x" } }] }), { code: "INVALID_PLAN" });
  const unspecifiedSource = insertFor(); delete unspecifiedSource.source;
  assert.throws(() => validatePlan({ updates: [], inserts: [unspecifiedSource] }), { code: "INVALID_PLAN" });
  assert.throws(() => validatePlan({ updates: [], inserts: [], extra: true }), { code: "INVALID_PLAN" });
});

test("SQL builders whitelist identifiers and parameterize all plan values", () => {
  const attackText = "x'); DROP TABLE meal_records; --";
  const update = buildUpdateSql(1, { aliases: attackText, calories_per_unit: 72 });
  assert.equal(update.sql, "UPDATE ingredient_nutrition SET `calories_per_unit` = ?, `aliases` = ? WHERE id = ?");
  assert.deepEqual(update.params, [72, attackText, 1]);
  const insert = buildInsertSql({ ...insertFor(attackText), provenance: { url: "https://example.org", basis: "x" } });
  assert.equal(insert.params[0], attackText);
  assert.ok(!insert.sql.includes(attackText));
  assert.throws(() => buildUpdateSql(1, { "unit` = 1 --": "x" }), { code: "INVALID_PLAN" });
});

test("snapshot comparison requires every field, handles decimals, dates and JSON without conflating SQL null", () => {
  const actual = nutritionRow();
  const fields = fieldsFor(actual);
  const expected = { ...actual, calories_per_unit: 144, protein_per_100g: 13.3,
    metadata_json: { source: { b: 2, a: 1 } }, created_at: "2026-01-02T03:04:05.000Z" };
  assert.equal(compareSnapshots(expected, actual, fields), true);
  const missing = { ...expected }; delete missing.created_at;
  assert.equal(compareSnapshots(missing, actual, fields), false);
  assert.equal(compareSnapshots({ ...expected, extra: "x" }, actual, fields), false);
  assert.equal(compareSnapshots({ ...expected, protein_per_100g: 13.31 }, actual, fields), false);
  assert.equal(compareSnapshots({ ...expected, metadata_json: null }, { ...actual, metadata_json: "null" }, fields), false);
  assert.equal(compareSnapshots({ ...expected, metadata_json: "null" }, { ...actual, metadata_json: null }, fields), false);
});

test("unit check only calculates when serving mass is known and never silently changes input", () => {
  assert.equal(unitConsistency(nutritionRow()).status, "mismatch");
  assert.equal(unitConsistency(nutritionRow({ calories_per_unit: "72.00" })).status, "within_tolerance");
  assert.equal(unitConsistency(nutritionRow({ grams_per_unit: null })).status, "not_comparable");
  assert.equal(unitConsistency(nutritionRow({ grams_per_unit: "0.00" })).status, "not_comparable");
});

test("dry run locks and validates every target but performs no writes and rolls back", async () => {
  const original = nutritionRow();
  const conn = new FakeConnection([original]);
  const result = await runReviewedPlan(conn, { updates: [updateFor(original)], inserts: [insertFor()] });
  assert.equal(result.mode, "dry_run");
  assert.equal(result.afterIsProjected, true);
  assert.equal(result.updates[0].before.calories_per_unit, "144.00");
  assert.equal(result.updates[0].after.calories_per_unit, 72);
  assert.equal(result.updates[0].consistencyBefore.status, "mismatch");
  assert.equal(result.updates[0].consistencyAfter.status, "within_tolerance");
  assert.deepEqual(conn.rows, [original]);
  assert.deepEqual(result.mealsBefore, result.mealsAfter);
  assert.equal(conn.calls.filter((call) => call.type === "rollback").length, 1);
  assert.equal(conn.calls.filter((call) => call.sql && /^(UPDATE|INSERT|DELETE) /u.test(call.sql)).length, 0);
  assert.equal(conn.calls.filter((call) => call.sql && call.sql.includes("FOR UPDATE")).length, 2);
});

test("apply commits only nutrition updates and inserts after fresh snapshots and equal meal digests", async () => {
  const original = nutritionRow();
  const conn = new FakeConnection([original]);
  const result = await runReviewedPlan(conn, { updates: [updateFor(original)], inserts: [insertFor()] }, { apply: true });
  assert.equal(result.status, "committed");
  assert.equal(result.afterIsProjected, false);
  assert.equal(result.updates[0].after.calories_per_unit, "72.00");
  assert.equal(result.inserts[0].after.name, "新食材");
  assert.equal(result.inserts[0].after.calories_per_unit, "100.00");
  assert.deepEqual(result.mealsBefore, result.mealsAfter);
  const mutations = conn.calls.filter((call) => call.sql && /^(UPDATE|INSERT|DELETE) /u.test(call.sql));
  assert.equal(mutations.length, 2);
  assert.ok(mutations.every((call) => /^(UPDATE|INSERT INTO) ingredient_nutrition\b/u.test(call.sql)));
  assert.equal(conn.calls.filter((call) => call.type === "commit").length, 1);
});

test("one stale or missing target cancels the entire plan before any mutation", async () => {
  const first = nutritionRow();
  const second = nutritionRow({ id: 2, name: "米饭" });
  for (const secondUpdate of [updateFor({ ...second, updated_at: "2020-01-01 00:00:00" }),
    updateFor({ ...second, id: 3 })]) {
    const conn = new FakeConnection([first, second]);
    await assert.rejects(runReviewedPlan(conn, { updates: [updateFor(first), secondUpdate], inserts: [] }, { apply: true }));
    assert.deepEqual(conn.rows, [first, second]);
    assert.equal(conn.calls.filter((call) => call.type === "rollback").length, 1);
    assert.equal(conn.calls.filter((call) => call.sql && /^(UPDATE|INSERT) /u.test(call.sql)).length, 0);
  }
});

test("an existing insert name causes rollback before any updates", async () => {
  const original = nutritionRow();
  const conn = new FakeConnection([original]);
  await assert.rejects(runReviewedPlan(conn, { updates: [updateFor(original)], inserts: [insertFor("鸡蛋")] }, { apply: true }),
    { code: "INSERT_NAME_EXISTS" });
  assert.deepEqual(conn.rows, [original]);
  assert.equal(conn.calls.filter((call) => call.sql && /^(UPDATE|INSERT) /u.test(call.sql)).length, 0);
});

test("visible triggers or nontransactional tables prevent all writes", async () => {
  const original = nutritionRow();
  for (const [options, code] of [
    [{ triggers: [{ Trigger: "changes_another_table" }] }, "TRIGGER_PRESENT"],
    [{ nonTransactional: true }, "NON_TRANSACTIONAL_TABLE"]
  ]) {
    const conn = new FakeConnection([original], [mealRow()], options);
    await assert.rejects(runReviewedPlan(conn, { updates: [updateFor(original)], inserts: [] }, { apply: true }), { code });
    assert.deepEqual(conn.rows, [original]);
    assert.equal(conn.calls.filter((call) => call.sql && /^(UPDATE|INSERT|DELETE) /u.test(call.sql)).length, 0);
    assert.equal(conn.calls.filter((call) => call.type === "rollback").length, 1);
  }
});

test("meal mutation, unexpected nutrition mutation and wrong affected count roll back", async () => {
  const original = nutritionRow();
  for (const [options, code] of [
    [{ mutateMeal: true }, "MEAL_DIGEST_CHANGED"],
    [{ mutateOtherColumn: true }, "POSTWRITE_MISMATCH"],
    [{ badAffectedRows: true }, "WRITE_COUNT_MISMATCH"]
  ]) {
    const conn = new FakeConnection([original], [mealRow()], options);
    await assert.rejects(runReviewedPlan(conn, { updates: [updateFor(original)], inserts: [] }, { apply: true }), { code });
    assert.deepEqual(conn.rows, [original]);
    assert.deepEqual(conn.meals, [mealRow()]);
    assert.equal(conn.calls.filter((call) => call.type === "commit").length, 0);
    assert.equal(conn.calls.filter((call) => call.type === "rollback").length, 1);
  }
});

test("meal digest includes records beyond the first two batches", async () => {
  const original = nutritionRow();
  const meals = Array.from({ length: 1001 }, (_, index) => mealRow({ record_id: index + 1 }));
  const conn = new FakeConnection([original], meals, { mutateLastMeal: true });
  await assert.rejects(runReviewedPlan(conn, { updates: [updateFor(original)], inserts: [] }, { apply: true }),
    { code: "MEAL_DIGEST_CHANGED" });
  assert.deepEqual(conn.rows, [original]);
  assert.deepEqual(conn.meals, meals);
  assert.equal(conn.calls.filter((call) => call.sql && call.sql.startsWith("SELECT * FROM meal_records")).length, 6);
});

test("lost commit and rollback connections report an unknown outcome", async () => {
  const original = nutritionRow();
  const commitConn = new FakeConnection([original], [mealRow()], { commitFails: true });
  await assert.rejects(runReviewedPlan(commitConn, { updates: [updateFor(original)], inserts: [] }, { apply: true }),
    { code: "COMMIT_OUTCOME_UNKNOWN" });
  const rollbackConn = new FakeConnection([original], [mealRow()], { mutateMeal: true, rollbackFails: true });
  await assert.rejects(runReviewedPlan(rollbackConn, { updates: [updateFor(original)], inserts: [] }, { apply: true }),
    { code: "ROLLBACK_OUTCOME_UNKNOWN" });
});

test("CLI defaults to dry run and refuses malformed or duplicate options without connecting", () => {
  assert.deepEqual(parseArgs(["--plan", "/tmp/review.json"]), { planPath: "/tmp/review.json", apply: false });
  assert.deepEqual(parseArgs(["--apply", "--plan", "/tmp/review.json"]), { planPath: "/tmp/review.json", apply: true });
  assert.throws(() => parseArgs(["--plan", "x", "--apply", "--apply"]), { code: "INVALID_ARGUMENTS" });
  assert.throws(() => parseArgs(["--plan", "x", "--unknown"]), { code: "INVALID_ARGUMENTS" });
  const program = path.join(__dirname, "../scripts/apply-nutrition-reviewed-plan.cjs");
  const result = spawnSync(process.execPath, [program, "--plan", "/definitely/missing/plan.json"],
    { encoding: "utf8", env: { PATH: process.env.PATH || "", DB_PASSWORD: "secret-must-not-print" } });
  assert.equal(result.status, 1);
  assert.equal(result.stdout, "");
  assert.equal(JSON.parse(result.stderr).code, "PLAN_READ_FAILED");
  assert.ok(!result.stderr.includes("secret-must-not-print"));
});
