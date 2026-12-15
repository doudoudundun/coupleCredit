#!/usr/bin/env node
/**
 * 金额边界 —— 行为级验证（自检 P2-3 / AUD-110）
 *
 * 为什么需要它：
 *  - bills.amount / budgets.amount 都是 DECIMAL(10,2)，但入参只校验了「> 0」。
 *    前端 `parseFloat("1.005")` 直接得到 1.005 并提交，MySQL 再静默四舍五入成 1.00/1.01
 *    —— 用户按 1.005 记账，账单显示 1.00，怎么对都对不上。
 *  - 预算同理：超上限的金额在写入时才炸（或被截断），前端连提示都没有。
 *
 * 结论口径：金额必须在入参处挡住 —— 最多两位小数、上限 99,999,999.99，
 * 落库值与提交值完全一致（不许被 DB 隐式改写）。
 *
 * 用法：node scripts/verify-amount-bounds.js
 */

const fs = require("fs");
const path = require("path");

process.env.WECHAT_APPID = "wx_verify_placeholder";
process.env.WECHAT_SECRET = "verify_placeholder_secret";

(function loadDotEnv() {
  const file = path.resolve(__dirname, "..", ".env");
  if (!fs.existsSync(file)) return;
  for (const line of fs.readFileSync(file, "utf8").split("\n")) {
    const m = /^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/.exec(line);
    if (!m || process.env[m[1]] !== undefined) continue;
    let value = m[2];
    if (
      (value.startsWith('"') && value.endsWith('"')) ||
      (value.startsWith("'") && value.endsWith("'"))
    ) {
      value = value.slice(1, -1);
    }
    process.env[m[1]] = value;
  }
})();

const express = require("express");
const bcrypt = require("bcrypt");
const { createPool } = require("../src/db");
const { readConfig } = require("../src/config");
const { sendError } = require("../src/errors");
const { createAuthRouter } = require("../src/routes/auth");
const { createBillsRouter } = require("../src/routes/bills");
const { createBudgetsRouter } = require("../src/routes/budgets");
const { createRequireAuth } = require("../src/middleware/auth");

const config = readConfig();
const pool = createPool(config);
const STAMP = Date.now().toString(36);
const USER = `verify_amt_${STAMP}`;
const PASSWORD = "VerifyAmount!2026";

const now = new Date();
const DATE = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
const YEAR = now.getFullYear();
const MONTH = now.getMonth() + 1;

let passed = 0;
let failed = 0;
const lines = [];
function ok(label, cond, detail) {
  cond ? (passed += 1) : (failed += 1);
  lines.push(`${cond ? "✅" : "❌"} ${label}${detail ? `  → ${detail}` : ""}`);
}
const passthrough = (_req, _res, next) => next();

async function main() {
  const hash = await bcrypt.hash(PASSWORD, config.bcryptRounds);
  const [u] = await pool.execute(
    "INSERT INTO users (username, email, password, status, invite_code) VALUES (?, ?, ?, 'active', NULL)",
    [USER, `${USER}@verify.invalid`, hash]
  );
  const userId = u.insertId;

  const app = express();
  app.use(express.json());
  app.use("/api/auth", createAuthRouter({
    pool, config, authLimiter: passthrough, strictLimiter: passthrough, contentSecurity: null
  }));
  app.use("/api/bills", createRequireAuth(pool), createBillsRouter({ pool }));
  app.use("/api/budgets", createRequireAuth(pool), createBudgetsRouter({ pool }));
  app.use((err, _req, res, _next) => sendError(res, err));
  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

  const call = async (method, p, body, token) => {
    const headers = {};
    if (token) headers.Authorization = `Bearer ${token}`;
    if (body !== undefined) headers["Content-Type"] = "application/json";
    const r = await fetch(base + p, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    const json = await r.json().catch(() => null);
    return { status: r.status, data: json && json.data, error: json && json.error };
  };
  const billBody = (amount) => ({ type: "餐饮", amount, date: DATE, time: "12:30", incomeType: 0, billOwner: "自己" });

  try {
    const login = await fetch(`${base}/api/auth/login`, {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username: USER, password: PASSWORD })
    }).then((r) => r.json());
    const token = login && login.data && login.data.accessToken;
    ok("测试账号可登录", Boolean(token));

    // ===== 记账：小数位 =====
    const threeDecimals = await call("POST", "/api/bills", billBody(1.005), token);
    ok("三位小数 1.005 → 400「金额最多两位小数」",
      threeDecimals.status === 400 && /两位小数/.test((threeDecimals.error && threeDecimals.error.message) || ""),
      `HTTP ${threeDecimals.status} msg=${threeDecimals.error && threeDecimals.error.message}`);

    const oneDecimal = await call("POST", "/api/bills", billBody(12.5), token);
    ok("一位小数 12.5 → 201", oneDecimal.status === 201, `HTTP ${oneDecimal.status}`);

    const twoDecimals = await call("POST", "/api/bills", billBody(12.34), token);
    ok("两位小数 12.34 → 201", twoDecimals.status === 201, `HTTP ${twoDecimals.status}`);

    // ===== 记账：上限 =====
    const tooLarge = await call("POST", "/api/bills", billBody(100000000), token);
    ok("1 亿 → 400「金额不能超过 99,999,999.99 元」",
      tooLarge.status === 400 && /不能超过/.test((tooLarge.error && tooLarge.error.message) || ""),
      `HTTP ${tooLarge.status} msg=${tooLarge.error && tooLarge.error.message}`);

    const atLimit = await call("POST", "/api/bills", billBody(99999999.99), token);
    ok("正好 99,999,999.99 → 201（边界值不能被误杀）", atLimit.status === 201, `HTTP ${atLimit.status}`);

    const min = await call("POST", "/api/bills", billBody(0.01), token);
    ok("最小 0.01 → 201", min.status === 201, `HTTP ${min.status}`);

    const zero = await call("POST", "/api/bills", billBody(0), token);
    ok("0 → 仍 400", zero.status === 400, `HTTP ${zero.status}`);

    // ===== 落库值必须与提交值一致（不许被 DECIMAL 隐式改写）=====
    const list = await call("GET", `/api/bills?year=${YEAR}&month=${MONTH}`, undefined, token);
    const bills = (list.data && list.data.bills) || [];
    const big = bills.find((b) => Number(b.amount) > 9999999) || {};
    ok("99,999,999.99 原样落库（未被截断/四舍五入）",
      String(big.amount) === "99999999.99", `落库值=${big.amount}`);
    const decimals = bills.find((b) => Number(b.amount) === 12.34) || {};
    ok("12.34 原样落库", String(decimals.amount) === "12.34", `落库值=${decimals.amount}`);

    // ===== 预算：同一口径 =====
    const budgetTooLarge = await call("PUT", "/api/budgets", { total: 100000000 }, token);
    ok("预算 1 亿 → 400（不再等 DB 抛写入异常）",
      budgetTooLarge.status === 400 && /不能超过/.test((budgetTooLarge.error && budgetTooLarge.error.message) || ""),
      `HTTP ${budgetTooLarge.status} msg=${budgetTooLarge.error && budgetTooLarge.error.message}`);

    const budgetOk = await call("PUT", "/api/budgets", { total: 99999999.99 }, token);
    ok("预算 99,999,999.99 → 200", budgetOk.status === 200, `HTTP ${budgetOk.status}`);

    const budgetBad = await call("PUT", "/api/budgets", { total: 1.005 }, token);
    ok("预算三位小数 → 400", budgetBad.status === 400, `HTTP ${budgetBad.status}`);
  } finally {
    try {
      await pool.execute("DELETE FROM idempotency_records WHERE user_id = ?", [userId]);
      await pool.execute("DELETE FROM bills WHERE user_id = ?", [userId]);
      await pool.execute("DELETE FROM budgets WHERE user_id = ?", [userId]);
      await pool.execute("DELETE FROM users WHERE id = ?", [userId]);
      const [[left]] = await pool.execute("SELECT COUNT(*) AS n FROM users WHERE id = ?", [userId]);
      lines.push(`${Number(left.n) === 0 ? "🧹" : "⚠️ "} 测试数据清理：剩余 ${left.n} 行`);
    } catch (e) {
      lines.push(`⚠️  测试数据清理失败：${e.message}`);
    }
    server.close();
    await pool.end().catch(() => {});
  }

  console.log("金额边界（两位小数 + 上限）—— 行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e.message);
  for (const line of lines) console.log("  " + line);
  process.exit(1);
});
