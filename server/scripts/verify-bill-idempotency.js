#!/usr/bin/env node
/**
 * 账单创建幂等 —— 行为级验证（POST /api/bills 的 idempotencyKey）
 *
 * 为什么需要它：请求已写入但响应丢失（超时 / 切网 / 杀进程）时用户点「重试」，
 * 没有幂等键就会**同一笔账记两次**，带共同计划时还会重复扣余额。
 * 前端 `_submitting` 锁只能挡双击，挡不住「失败后重试」。
 * 这类问题读代码看不出来，只能实测。
 *
 * 做法：起真实 HTTP、挂真实路由、连真实数据库；造两个真实账号 + 关系 + 共同计划，
 *       全部断言都落到「DB 里到底有几行账单 / 余额变了多少」。
 *
 * 用法：node scripts/verify-bill-idempotency.js
 * 退出码 0 = 全部通过。测试数据在结束时删除。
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

const crypto = require("crypto");
const express = require("express");
const bcrypt = require("bcrypt");
const { createPool } = require("../src/db");
const { readConfig } = require("../src/config");
const { sendError } = require("../src/errors");
const { createAuthRouter } = require("../src/routes/auth");
const { createBillsRouter } = require("../src/routes/bills");
const { createRequireAuth } = require("../src/middleware/auth");

const config = readConfig();
const pool = createPool(config);

const STAMP = Date.now().toString(36);
const USER_A = `verify_idem_a_${STAMP}`;
const USER_B = `verify_idem_b_${STAMP}`;
const PASSWORD = "VerifyIdem!2026";

const now = new Date();
const DATE = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(
  now.getDate()
).padStart(2, "0")}`;

const key = (name) => `verify-${name}-${STAMP}`.slice(0, 80);

let passed = 0;
let failed = 0;
const lines = [];
function ok(label, cond, detail) {
  cond ? (passed += 1) : (failed += 1);
  lines.push(`${cond ? "✅" : "❌"} ${label}${detail ? `  → ${detail}` : ""}`);
}

const passthrough = (_req, _res, next) => next();

async function createUser(username) {
  const hash = await bcrypt.hash(PASSWORD, config.bcryptRounds);
  const [r] = await pool.execute(
    "INSERT INTO users (username, email, password, status, invite_code) VALUES (?, ?, ?, 'active', NULL)",
    [username, `${username}@verify.invalid`, hash]
  );
  return r.insertId;
}

async function login(base, username) {
  const r = await fetch(`${base}/api/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username, password: PASSWORD })
  });
  const json = await r.json().catch(() => null);
  return json && json.data && json.data.accessToken;
}

async function postBill(base, token, body) {
  const r = await fetch(`${base}/api/bills`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
    body: JSON.stringify(body)
  });
  const json = await r.json().catch(() => null);
  return { status: r.status, data: json && json.data, error: json && json.error };
}

async function countBills(userId, title) {
  const [rows] = await pool.execute("SELECT COUNT(*) AS n FROM bills WHERE user_id = ? AND title = ?", [userId, title]);
  return rows[0].n;
}

async function planBalance(planId) {
  const [rows] = await pool.execute("SELECT current_balance FROM shared_plans WHERE plan_id = ?", [planId]);
  return rows.length ? Number(rows[0].current_balance) : null;
}

function billBody(title, amount, extra) {
  return { title, type: "餐饮", amount, date: DATE, time: "12:30", incomeType: 0, billOwner: "共同", ...extra };
}

async function main() {
  const idA = await createUser(USER_A);
  const idB = await createUser(USER_B);

  const [[maxRel]] = await pool.execute("SELECT COALESCE(MAX(relationship_id), 0) AS m FROM couple_relationships");
  const relationshipId = Number(maxRel.m) + 1;
  await pool.execute(
    "INSERT INTO couple_relationships (relationship_id, user_id_1, user_id_2, status) VALUES (?, ?, ?, 'active')",
    [relationshipId, idA, idB]
  );
  await pool.execute("UPDATE users SET couple_status = 'coupled', relationship_id = ? WHERE id IN (?, ?)", [
    relationshipId, idA, idB
  ]);

  // 共同计划：初始余额 100，用来验证「重复请求不会重复扣钱」
  const [planResult] = await pool.execute(
    "INSERT INTO shared_plans (relationship_id, created_by, name, initial_amount, current_balance, visibility) VALUES (?, ?, ?, 100.00, 100.00, 'both')",
    [relationshipId, idA, `verify-plan-${STAMP}`]
  );
  const planId = planResult.insertId;

  const app = express();
  app.use(express.json());
  app.use("/api/auth", createAuthRouter({
    pool, config, authLimiter: passthrough, strictLimiter: passthrough, contentSecurity: null
  }));
  app.use("/api/bills", createRequireAuth(pool), createBillsRouter({ pool }));
  app.use((err, _req, res, _next) => sendError(res, err));

  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

  try {
    const token = await login(base, USER_A);
    ok("测试账号可登录", Boolean(token));

    // 1) ⭐ 同键同载荷重复提交 → 只产生一条账单、一次余额变化
    {
      const title = `idem-same-${STAMP}`;
      const k = key("same");
      const body = billBody(title, 30, { sharedPlanId: planId });
      const first = await postBill(base, token, { ...body, idempotencyKey: k });
      const second = await postBill(base, token, { ...body, idempotencyKey: k });
      const count = await countBills(idA, title);
      const balance = await planBalance(planId);
      ok(
        "同键同载荷 → 两次都成功、只落一条账单、billId 相同",
        first.status === 201 && second.status === 201 &&
          first.data && second.data && first.data.billId === second.data.billId &&
          count === 1,
        `status=${first.status}/${second.status} 账单行数=${count} billId=${first.data && first.data.billId}/${second.data && second.data.billId}`
      );
      ok("重复请求只扣一次余额（100 - 30 = 70）", balance === 70, `余额=${balance}`);
    }

    // 2) 同键不同载荷 → 409 IDEMPOTENCY_CONFLICT，且不新增账单
    {
      const title = `idem-conflict-${STAMP}`;
      const k = key("conflict");
      const first = await postBill(base, token, { ...billBody(title, 11), idempotencyKey: k });
      const second = await postBill(base, token, { ...billBody(title, 12), idempotencyKey: k });
      const count = await countBills(idA, title);
      ok(
        "同键不同内容 → 409 IDEMPOTENCY_CONFLICT 且只落一条",
        first.status === 201 && second.status === 409 &&
          second.error && second.error.code === "IDEMPOTENCY_CONFLICT" && count === 1,
        `status=${first.status}/${second.status} code=${second.error && second.error.code} 账单行数=${count}`
      );
    }

    // 3) 不带键的老路径仍然可用：两次就是两笔（安卓/老客户端不能因此 422）
    {
      const title = `idem-legacy-${STAMP}`;
      const first = await postBill(base, token, billBody(title, 5));
      const second = await postBill(base, token, billBody(title, 5));
      const count = await countBills(idA, title);
      ok(
        "不带 idempotencyKey → 仍可创建（两次两笔，行为与旧版一致）",
        first.status === 201 && second.status === 201 && count === 2,
        `status=${first.status}/${second.status} 账单行数=${count}`
      );
    }

    // 4) 首次执行失败（余额不足）→ 占位随事务回滚，同键可安全重试
    {
      const title = `idem-retry-${STAMP}`;
      const k = key("retry");
      // 一次性把余额花到只剩 10，再记 500
      await pool.execute("UPDATE shared_plans SET current_balance = 10.00 WHERE plan_id = ?", [planId]);
      const fail = await postBill(base, token, { ...billBody(title, 500, { sharedPlanId: planId }), idempotencyKey: k });
      const beforeRetry = await countBills(idA, title);
      // 补足余额后同键重试：若占位没回滚，这里会 409 IDEMPOTENCY_IN_PROGRESS
      await pool.execute("UPDATE shared_plans SET current_balance = 1000.00 WHERE plan_id = ?", [planId]);
      const retry = await postBill(base, token, { ...billBody(title, 500, { sharedPlanId: planId }), idempotencyKey: k });
      const afterRetry = await countBills(idA, title);
      const balance = await planBalance(planId);
      ok(
        "首次余额不足 → 400 且未落账单；补足后同键重试成功（占位已回滚，不是 IN_PROGRESS）",
        fail.status === 400 && beforeRetry === 0 && retry.status === 201 && afterRetry === 1 && balance === 500,
        `首次=${fail.status} 重试=${retry.status} 账单行数=${afterRetry} 余额=${balance}`
      );
    }

    // 5) 真并发同键（同时发两个）→ 仍然只落一条
    {
      const title = `idem-concurrent-${STAMP}`;
      const k = key("concurrent");
      const body = { ...billBody(title, 7), idempotencyKey: k };
      const [r1, r2] = await Promise.all([postBill(base, token, body), postBill(base, token, body)]);
      const count = await countBills(idA, title);
      const sameId = r1.data && r2.data && r1.data.billId === r2.data.billId;
      ok(
        "并发同键 → 只落一条且返回同一 billId",
        count === 1 && (r1.status === 201 || r2.status === 201) && sameId,
        `status=${r1.status}/${r2.status} 账单行数=${count} sameId=${sameId}`
      );
    }

    // 6) 非法幂等键 → 422（字段级报错），不能静默忽略去重
    {
      const r = await postBill(base, token, { ...billBody(`idem-badkey-${STAMP}`, 3), idempotencyKey: "x" });
      ok("非法幂等键 → 422 VALIDATION_FAILED（不静默降级）",
        r.status === 422 && r.error && r.error.code === "VALIDATION_FAILED",
        `status=${r.status} code=${r.error && r.error.code}`);
    }
  } finally {
    try {
      await pool.execute("DELETE FROM idempotency_records WHERE user_id IN (?, ?)", [idA, idB]);
      await pool.execute("DELETE FROM bills WHERE user_id IN (?, ?)", [idA, idB]);
      await pool.execute("DELETE FROM shared_plans WHERE relationship_id = ?", [relationshipId]);
      await pool.execute("UPDATE users SET relationship_id = NULL, couple_status = 'single' WHERE id IN (?, ?)", [idA, idB]);
      await pool.execute("DELETE FROM couple_relationships WHERE relationship_id = ?", [relationshipId]);
      await pool.execute("DELETE FROM users WHERE id IN (?, ?)", [idA, idB]);
      const [[left]] = await pool.execute("SELECT COUNT(*) AS n FROM users WHERE id IN (?, ?)", [idA, idB]);
      lines.push(`${Number(left.n) === 0 ? "🧹" : "⚠️ "} 测试数据清理：剩余 ${left.n} 行`);
    } catch (e) {
      lines.push(`⚠️  测试数据清理失败：${e.message}`);
    }
    server.close();
    await pool.end().catch(() => {});
  }

  console.log("账单创建幂等 —— 行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e.message);
  for (const line of lines) console.log("  " + line);
  process.exit(1);
});
