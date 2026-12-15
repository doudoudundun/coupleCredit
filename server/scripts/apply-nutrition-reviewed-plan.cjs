"use strict";

// Executes only an externally reviewed plan. Importing this module does not load
// mysql2, read environment variables, or open a connection.
const crypto = require("node:crypto");
const fs = require("node:fs");
const { isDeepStrictEqual } = require("node:util");

const EDITABLE_COLUMNS = Object.freeze([
  "calories_per_unit", "unit", "calories_per_100g", "protein_per_100g",
  "fat_per_100g", "carb_per_100g", "grams_per_unit", "aliases", "source",
  "verified", "category"
]);
const INSERT_COLUMNS = Object.freeze(["name", ...EDITABLE_COLUMNS]);
const NUMERIC_LIMITS = Object.freeze({
  calories_per_unit: 20000,
  calories_per_100g: 20000,
  protein_per_100g: 100,
  fat_per_100g: 100,
  carb_per_100g: 100,
  grams_per_unit: 20000
});
const MYSQL_NUMERIC_TYPES = new Set([0, 1, 2, 3, 4, 5, 8, 9, 13, 246]);
const MYSQL_DATE_TYPES = new Set([7, 10, 11, 12]);
const MYSQL_JSON_TYPE = 245;
const MEAL_BATCH_SIZE = 500;

class ReviewedPlanError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code;
  }
}

function fail(code, message) {
  throw new ReviewedPlanError(code, message);
}

function plainObject(value) {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    && Object.getPrototypeOf(value) === Object.prototype;
}

function exactKeys(value, allowed, required, context) {
  if (!plainObject(value)) fail("INVALID_PLAN", `${context} must be an object`);
  const keys = Object.keys(value);
  if (keys.some((key) => !allowed.includes(key)) || required.some((key) => !Object.hasOwn(value, key))) {
    fail("INVALID_PLAN", `${context} has missing or unsupported fields`);
  }
}

function boundedString(value, max, nullable, context) {
  if (nullable && value === null) return;
  if (typeof value !== "string" || value.trim().length === 0 || Array.from(value).length > max) {
    fail("INVALID_PLAN", `${context} must be a nonempty bounded string${nullable ? " or null" : ""}`);
  }
  if (value !== value.trim() || /[\u0000-\u001f\u007f]/u.test(value)) {
    fail("INVALID_PLAN", `${context} contains whitespace at an edge or control characters`);
  }
}

function validateField(key, value) {
  if (Object.hasOwn(NUMERIC_LIMITS, key)) {
    if (value === null && key !== "calories_per_unit") return;
    if (typeof value !== "number" || !Number.isFinite(value) || value < 0 || value > NUMERIC_LIMITS[key]
      || Number(value.toFixed(2)) !== value) {
      fail("INVALID_PLAN", `invalid numeric value for ${key}`);
    }
    return;
  }
  if (key === "name") return boundedString(value, 100, false, key);
  if (key === "unit") return boundedString(value, 20, false, key);
  if (key === "category") return boundedString(value, 50, true, key);
  if (key === "aliases") return boundedString(value, 500, true, key);
  if (key === "source") {
    if (!["seed", "ai", "manual"].includes(value)) fail("INVALID_PLAN", "invalid source");
    return;
  }
  if (key === "verified") {
    if (value !== 0 && value !== 1) fail("INVALID_PLAN", "verified must be 0 or 1");
    return;
  }
  fail("INVALID_PLAN", "unsupported field");
}

function validateProvenance(value) {
  exactKeys(value, ["url", "basis"], ["url", "basis"], "provenance");
  boundedString(value.url, 2048, false, "provenance URL");
  boundedString(value.basis, 2000, false, "provenance basis");
  let url;
  try { url = new URL(value.url); } catch { fail("INVALID_PLAN", "provenance URL is invalid"); }
  if (!["https:", "http:"].includes(url.protocol) || !url.hostname || url.username || url.password) {
    fail("INVALID_PLAN", "provenance URL must be an HTTP(S) URL without credentials");
  }
}

function validatePlan(plan) {
  exactKeys(plan, ["updates", "inserts"], ["updates", "inserts"], "plan");
  if (!Array.isArray(plan.updates) || !Array.isArray(plan.inserts)
    || plan.updates.length + plan.inserts.length === 0) {
    fail("INVALID_PLAN", "plan must contain update or insert arrays with at least one operation");
  }
  const ids = new Set();
  for (const update of plan.updates) {
    exactKeys(update, ["id", "expectedBefore", "changes", "reason"],
      ["id", "expectedBefore", "changes", "reason"], "update");
    if (!Number.isSafeInteger(update.id) || update.id <= 0 || update.id > 4294967295 || ids.has(update.id)) {
      fail("INVALID_PLAN", "update IDs must be distinct positive unsigned integers");
    }
    ids.add(update.id);
    if (!plainObject(update.expectedBefore) || !Object.hasOwn(update.expectedBefore, "id")
      || !Object.hasOwn(update.expectedBefore, "name")) {
      fail("INVALID_PLAN", "update expectedBefore must contain a full row snapshot");
    }
    if (!plainObject(update.changes) || Object.keys(update.changes).length === 0) {
      fail("INVALID_PLAN", "update changes must be a nonempty object");
    }
    for (const [key, value] of Object.entries(update.changes)) {
      if (!EDITABLE_COLUMNS.includes(key)) fail("INVALID_PLAN", "update contains an unsupported field");
      validateField(key, value);
    }
    boundedString(update.reason, 2000, false, "reason");
  }
  const names = new Set();
  for (const insert of plan.inserts) {
    exactKeys(insert, [...INSERT_COLUMNS, "provenance"],
      ["name", "calories_per_unit", "unit", "source", "verified", "provenance"], "insert");
    for (const [key, value] of Object.entries(insert)) {
      if (key !== "provenance") validateField(key, value);
    }
    validateProvenance(insert.provenance);
    const nameKey = insert.name.toLocaleLowerCase("en-US");
    if (names.has(nameKey)) fail("INVALID_PLAN", "insert names must be distinct");
    names.add(nameKey);
  }
  return plan;
}

function buildUpdateSql(id, changes) {
  if (!Number.isSafeInteger(id) || id <= 0 || id > 4294967295 || !plainObject(changes)) {
    fail("INVALID_PLAN", "invalid update");
  }
  const fields = EDITABLE_COLUMNS.filter((key) => Object.hasOwn(changes, key));
  if (fields.length === 0 || fields.length !== Object.keys(changes).length) {
    fail("INVALID_PLAN", "update contains unsupported fields or no changes");
  }
  for (const field of fields) validateField(field, changes[field]);
  return {
    sql: `UPDATE ingredient_nutrition SET ${fields.map((key) => `\`${key}\` = ?`).join(", ")} WHERE id = ?`,
    params: [...fields.map((key) => changes[key]), id]
  };
}

function buildInsertSql(insert) {
  exactKeys(insert, [...INSERT_COLUMNS, "provenance"],
    ["name", "calories_per_unit", "unit", "source", "verified", "provenance"], "insert");
  const fields = INSERT_COLUMNS.filter((key) => Object.hasOwn(insert, key));
  for (const field of fields) validateField(field, insert[field]);
  validateProvenance(insert.provenance);
  return {
    sql: `INSERT INTO ingredient_nutrition (${fields.map((key) => `\`${key}\``).join(", ")}) VALUES (${fields.map(() => "?").join(", ")})`,
    params: fields.map((key) => insert[key])
  };
}

function canonicalDecimal(value) {
  if ((typeof value !== "string" && typeof value !== "number") || value === "" || !Number.isFinite(Number(value))) {
    fail("SNAPSHOT_INVALID", "numeric snapshot value is invalid");
  }
  const str = String(value);
  if (!/^-?\d+(?:\.\d+)?$/u.test(str)) fail("SNAPSHOT_INVALID", "numeric snapshot value is invalid");
  const negative = str.startsWith("-");
  const [integer, fraction = ""] = (negative ? str.slice(1) : str).split(".");
  const normalizedInteger = integer.replace(/^0+(?=\d)/u, "");
  const normalizedFraction = fraction.replace(/0+$/u, "");
  const normalized = normalizedInteger + (normalizedFraction ? `.${normalizedFraction}` : "");
  return negative && normalized !== "0" ? `-${normalized}` : normalized;
}

function canonicalValue(value) {
  if (value === null || typeof value === "string" || typeof value === "boolean") return value;
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (value instanceof Date && !Number.isNaN(value.valueOf())) return value.toISOString();
  if (Buffer.isBuffer(value)) return { type: "Buffer", data: Array.from(value) };
  if (Array.isArray(value)) return value.map(canonicalValue);
  if (plainObject(value)) {
    return Object.fromEntries(Object.keys(value).sort().map((key) => [key, canonicalValue(value[key])]));
  }
  fail("SNAPSHOT_INVALID", "unsupported snapshot value");
}

function normalizeColumn(value, field) {
  if (value === null) return null;
  const type = field && (field.columnType ?? field.type);
  if (MYSQL_NUMERIC_TYPES.has(type)) return canonicalDecimal(value);
  if (type === MYSQL_JSON_TYPE) {
    if (typeof value === "string") {
      try { value = JSON.parse(value); } catch { fail("SNAPSHOT_INVALID", "invalid JSON snapshot value"); }
    }
    // Distinguish SQL NULL from a JSON document whose value is null.
    return { json: canonicalValue(value) };
  }
  if (MYSQL_DATE_TYPES.has(type)) {
    const str = value instanceof Date ? value.toISOString() : value;
    if (typeof str !== "string") fail("SNAPSHOT_INVALID", "invalid date snapshot value");
    return str.replace("T", " ").replace(/(?:\.0+)?Z$/u, "").replace(/\.0+$/u, "");
  }
  return canonicalValue(value);
}

function fieldMap(row, fields) {
  if (!plainObject(row) || !Array.isArray(fields)) fail("SNAPSHOT_INVALID", "row metadata is unavailable");
  const byName = new Map(fields.map((field) => [field.name, field]));
  if (fields.length !== byName.size || Object.keys(row).length !== byName.size
    || Object.keys(row).some((key) => !byName.has(key))) {
    fail("SNAPSHOT_INVALID", "row fields do not match metadata");
  }
  return byName;
}

function compareSnapshots(expected, actual, fields) {
  const byName = fieldMap(actual, fields);
  if (!plainObject(expected)) return false;
  const keys = Object.keys(actual);
  if (Object.keys(expected).length !== keys.length || keys.some((key) => !Object.hasOwn(expected, key))) return false;
  return keys.every((key) => isDeepStrictEqual(normalizeColumn(expected[key], byName.get(key)),
    normalizeColumn(actual[key], byName.get(key))));
}

function unitConsistency(row) {
  if (!row) return null;
  const toNumber = (value) => value === null || value === undefined || value === "" ? null : Number(value);
  const actual = toNumber(row.calories_per_unit);
  const per100g = toNumber(row.calories_per_100g);
  const grams = toNumber(row.grams_per_unit);
  if (![actual, per100g, grams].every((n) => n !== null && Number.isFinite(n) && n >= 0) || grams === 0) {
    return { status: "not_comparable", basis: "calories_per_100g * grams_per_unit / 100" };
  }
  const derived = per100g * grams / 100;
  const difference = actual - derived;
  const tolerance = Math.max(1, Math.abs(derived) * 0.03);
  const round = (n) => Number(n.toFixed(4));
  return {
    status: Math.abs(difference) <= tolerance ? "within_tolerance" : "mismatch",
    basis: "calories_per_100g * grams_per_unit / 100",
    tolerance: "greater of 1 kcal or 3% of calculated calories",
    actual: round(actual), calculated: round(derived), difference: round(difference),
    toleranceKcal: round(tolerance)
  };
}

function normalizedRow(row, fields) {
  const byName = fieldMap(row, fields);
  return Object.fromEntries(Object.keys(row).sort().map((key) => [key, normalizeColumn(row[key], byName.get(key))]));
}

async function digestMeals(connection) {
  const hash = crypto.createHash("sha256");
  let lastId = 0;
  let count = 0;
  while (true) {
    const [rows, fields] = await connection.execute(
      `SELECT * FROM meal_records WHERE record_id > ? ORDER BY record_id LIMIT ${MEAL_BATCH_SIZE}`, [lastId]
    );
    if (!Array.isArray(rows)) fail("MEAL_DIGEST_FAILED", "meal records query returned invalid rows");
    for (const row of rows) {
      const id = Number(row.record_id);
      if (!Number.isSafeInteger(id) || id <= lastId) fail("MEAL_DIGEST_FAILED", "meal record ordering is invalid");
      lastId = id;
      const serialized = JSON.stringify(normalizedRow(row, fields));
      hash.update(`${Buffer.byteLength(serialized)}:`).update(serialized).update("\n");
      count++;
    }
    if (rows.length < MEAL_BATCH_SIZE) break;
  }
  return { count, sha256: hash.digest("hex") };
}

function projectRow(before, changes) {
  return { ...before, ...changes };
}

function assertAfterUpdate(before, after, fields, changes) {
  const byName = fieldMap(after, fields);
  if (Object.keys(before).length !== Object.keys(after).length
    || Object.keys(after).some((key) => !Object.hasOwn(before, key))) {
    fail("POSTWRITE_MISMATCH", "updated row schema changed");
  }
  for (const key of Object.keys(after)) {
    if (key === "updated_at" && !Object.hasOwn(changes, key)) continue;
    const expected = Object.hasOwn(changes, key) ? changes[key] : before[key];
    if (!isDeepStrictEqual(normalizeColumn(expected, byName.get(key)), normalizeColumn(after[key], byName.get(key)))) {
      fail("POSTWRITE_MISMATCH", "updated row differs from the reviewed changes");
    }
  }
}

function assertAfterInsert(insert, after, fields) {
  const byName = fieldMap(after, fields);
  for (const key of INSERT_COLUMNS.filter((name) => Object.hasOwn(insert, name))) {
    if (!byName.has(key) || !isDeepStrictEqual(normalizeColumn(insert[key], byName.get(key)),
      normalizeColumn(after[key], byName.get(key)))) {
      fail("POSTWRITE_MISMATCH", "inserted row differs from the reviewed values");
    }
  }
}

function outputRow(row) {
  if (!row) return null;
  return Object.fromEntries(Object.entries(row).map(([key, value]) =>
    [key, /password|secret|token|environment/i.test(key) ? "[redacted]" : value]));
}

async function runReviewedPlan(connection, plan, { apply = false } = {}) {
  validatePlan(plan);
  if (typeof apply !== "boolean") fail("INVALID_PLAN", "apply must be a boolean");
  let began = false;
  let commitAttempted = false;
  try {
    await connection.query("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ");
    await connection.beginTransaction();
    began = true;
    const updates = [];
    for (const update of [...plan.updates].sort((a, b) => a.id - b.id)) {
      const [rows, fields] = await connection.execute("SELECT * FROM ingredient_nutrition WHERE id = ? FOR UPDATE", [update.id]);
      if (!Array.isArray(rows) || rows.length !== 1) fail("UPDATE_ROW_MISSING", "an update target was not found uniquely");
      if (!compareSnapshots(update.expectedBefore, rows[0], fields)) {
        fail("SNAPSHOT_CONFLICT", "a complete expected snapshot differs from its current row");
      }
      for (const key of Object.keys(update.changes)) {
        if (!Object.hasOwn(rows[0], key)) fail("SNAPSHOT_CONFLICT", "an update field is missing from the target row");
      }
      updates.push({ plan: update, before: rows[0] });
    }
    for (const insert of [...plan.inserts].sort((a, b) => a.name.localeCompare(b.name))) {
      const [rows] = await connection.execute("SELECT * FROM ingredient_nutrition WHERE name = ? FOR UPDATE", [insert.name]);
      if (!Array.isArray(rows) || rows.length !== 0) fail("INSERT_NAME_EXISTS", "an insert name already exists or is ambiguous");
    }
    // A transactional engine is necessary for rollback to protect both tables.
    // Target-row reads above acquire a metadata lock before this inspection.
    const [engines] = await connection.execute(
      "SELECT TABLE_NAME AS name, ENGINE AS engine FROM information_schema.TABLES " +
      "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('ingredient_nutrition', 'meal_records')", []
    );
    if (!Array.isArray(engines) || engines.length !== 2 ||
      !["ingredient_nutrition", "meal_records"].every((name) => engines.some((entry) =>
        entry.name === name && typeof entry.engine === "string" && entry.engine.toLowerCase() === "innodb"))) {
      fail("NON_TRANSACTIONAL_TABLE", "both target and meal tables must be visible and use InnoDB");
    }
    // Trigger visibility depends on the connection's database privileges;
    // operators must also independently confirm that this account can see them.
    const [triggers] = await connection.query("SHOW TRIGGERS WHERE `Table` = 'ingredient_nutrition'");
    if (!Array.isArray(triggers) || triggers.length !== 0) {
      fail("TRIGGER_PRESENT", "ingredient_nutrition must not have any visible triggers");
    }
    const mealsBefore = await digestMeals(connection);
    const outputUpdates = [];
    for (const item of updates) {
      let after = projectRow(item.before, item.plan.changes);
      if (apply) {
        const { sql, params } = buildUpdateSql(item.plan.id, item.plan.changes);
        const [result] = await connection.execute(sql, params);
        if (result.affectedRows !== 1) fail("WRITE_COUNT_MISMATCH", "an update did not affect exactly one row");
        const [rows, fields] = await connection.execute("SELECT * FROM ingredient_nutrition WHERE id = ? FOR UPDATE", [item.plan.id]);
        if (!Array.isArray(rows) || rows.length !== 1) fail("POSTWRITE_MISMATCH", "an updated row was not found uniquely");
        assertAfterUpdate(item.before, rows[0], fields, item.plan.changes);
        after = rows[0];
      }
      outputUpdates.push({ id: item.plan.id, before: outputRow(item.before), after: outputRow(after),
        consistencyBefore: unitConsistency(item.before), consistencyAfter: unitConsistency(after) });
    }
    const outputInserts = [];
    for (const insert of plan.inserts) {
      let after = Object.fromEntries(INSERT_COLUMNS.filter((key) => Object.hasOwn(insert, key)).map((key) => [key, insert[key]]));
      if (apply) {
        const { sql, params } = buildInsertSql(insert);
        const [result] = await connection.execute(sql, params);
        if (result.affectedRows !== 1 || !Number.isSafeInteger(result.insertId) || result.insertId <= 0) {
          fail("WRITE_COUNT_MISMATCH", "an insert did not produce exactly one identified row");
        }
        const [rows, fields] = await connection.execute("SELECT * FROM ingredient_nutrition WHERE id = ? FOR UPDATE", [result.insertId]);
        if (!Array.isArray(rows) || rows.length !== 1) fail("POSTWRITE_MISMATCH", "an inserted row was not found uniquely");
        assertAfterInsert(insert, rows[0], fields);
        after = rows[0];
      }
      outputInserts.push({ before: null, after: outputRow(after),
        consistencyBefore: null, consistencyAfter: unitConsistency(after) });
    }
    const mealsAfter = await digestMeals(connection);
    if (!isDeepStrictEqual(mealsBefore, mealsAfter)) fail("MEAL_DIGEST_CHANGED", "meal records changed within the transaction");
    if (apply) {
      commitAttempted = true;
      await connection.commit();
    } else await connection.rollback();
    began = false;
    return { mode: apply ? "apply" : "dry_run", status: apply ? "committed" : "rolled_back",
      afterIsProjected: !apply, mealsBefore, mealsAfter, updates: outputUpdates, inserts: outputInserts };
  } catch (error) {
    let rollbackFailed = false;
    if (began) {
      try { await connection.rollback(); } catch { rollbackFailed = true; }
    }
    if (commitAttempted) fail("COMMIT_OUTCOME_UNKNOWN", "commit outcome is unknown; inspect the database before retrying");
    if (rollbackFailed) fail("ROLLBACK_OUTCOME_UNKNOWN", "rollback could not be confirmed; inspect the database before retrying");
    throw error;
  }
}

function parseArgs(args) {
  let planPath;
  let apply = false;
  for (let i = 0; i < args.length; i++) {
    if (args[i] === "--plan" && !planPath && i + 1 < args.length && !args[i + 1].startsWith("--")) {
      planPath = args[++i];
    } else if (args[i] === "--apply" && !apply) apply = true;
    else fail("INVALID_ARGUMENTS", "usage: node scripts/apply-nutrition-reviewed-plan.cjs --plan <path> [--apply]");
  }
  if (!planPath) fail("INVALID_ARGUMENTS", "usage: node scripts/apply-nutrition-reviewed-plan.cjs --plan <path> [--apply]");
  return { planPath, apply };
}

async function main() {
  const { planPath, apply } = parseArgs(process.argv.slice(2));
  let plan;
  try { plan = JSON.parse(fs.readFileSync(planPath, "utf8")); }
  catch { fail("PLAN_READ_FAILED", "could not read the plan as JSON"); }
  validatePlan(plan);
  if (!process.env.DB_PASSWORD) fail("DB_CONFIG_MISSING", "DB_PASSWORD is required");
  const mysql = require("mysql2/promise");
  const connection = await mysql.createConnection({
    host: process.env.DB_HOST || "127.0.0.1",
    port: Number(process.env.DB_PORT || 3306),
    database: process.env.DB_NAME || "couple_credit_private",
    user: process.env.DB_USER || "couple_app",
    password: process.env.DB_PASSWORD,
    connectTimeout: 10000, multipleStatements: false,
    dateStrings: true, decimalNumbers: false, jsonStrings: true,
    supportBigNumbers: true, bigNumberStrings: true, timezone: "+08:00"
  });
  let result;
  try { result = await runReviewedPlan(connection, plan, { apply }); }
  finally { try { await connection.end(); } catch { /* transaction outcome was already determined */ } }
  process.stdout.write(`${JSON.stringify(result, null, 2)}\n`);
}

if (require.main === module) {
  main().catch((error) => {
    const known = error instanceof ReviewedPlanError;
    process.stderr.write(`${JSON.stringify({ status: "error", code: known ? error.code : "EXECUTION_FAILED",
      message: known ? error.message : "operation failed; inspect the database outcome before retrying" })}\n`);
    process.exitCode = 1;
  });
}

module.exports = { EDITABLE_COLUMNS, ReviewedPlanError, validatePlan, buildUpdateSql, buildInsertSql,
  compareSnapshots, unitConsistency, digestMeals, runReviewedPlan, parseArgs };
