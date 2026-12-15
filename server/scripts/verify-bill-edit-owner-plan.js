#!/usr/bin/env node
/**
 * 账单编辑「改归属 / 换计划 / 解除计划」—— 行为级验证（自检 P1-2）
 *
 * 为什么需要它：编辑页一直在提交 billOwner 与 sharedPlanId，但 PUT /api/bills/:id 的
 * sets 白名单里**既没有 owner 也没有 shared_plan_id**（创建接口支持）—— 用户改完点保存、
 * 提示「已更新」，重进还是原样；计划关联更糟：换个计划，旧计划余额没退、新计划没扣。
 *
 * 做法：起真实 HTTP + 真实库，两个账号 + 两个小钱包，逐条核对「读回来的值」与「计划余额」。
 *
 * 用法：node scripts/verify-bill-edit-owner-plan.js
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
const { createRequireAuth } = require("../src/middleware/auth");

const config = readConfig();
const pool = createPool(config);

const STAMP = Date.now().toString(36);
const USER_A = `verify_edit_a_${STAMP}`;
const USER_B = `verify_edit_b_${STAMP}`;
const USER_C = `verify_edit_c_${STAMP}`; // 局外人，用来验证「别人的计划不能挂」
const PASSWORD = "VerifyEdit!2026";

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

async function createUser(username) {
  const hash = await bcrypt.hash(PASSWORD, config.bcryptRounds);
  const [r] = await pool.execute(
    "INSERT INTO users (username, email, password, status, invite_code) VALUES (?, ?, ?, 'active', NULL)",
    [username, `${username}@verify.invalid`, hash]
  );
  return r.insertId;
}

async function main() {
  const idA = await createUser(USER_A);
  const idB = await createUser(USER_B);
  const idC = await createUser(USER_C);

  const [[maxRel]] = await pool.execute("SELECT COALESCE(MAX(relationship_id), 0) AS m FROM couple_relationships");
  const relationshipId = Number(maxRel.m) + 1;
  await pool.execute(
    "INSERT INTO couple_relationships (relationship_id, user_id_1, user_id_2, status) VALUES (?, ?, ?, 'active')",
    [relationshipId, idA, idB]
  );
  await pool.execute("UPDATE users SET couple_status = 'coupled', relationship_id = ? WHERE id IN (?, ?)", [
    relationshipId, idA, idB
  ]);

  const mkPlan = async (createdBy, relId, name, balance) => {
    const [r] = await pool.execute(
      "INSERT INTO shared_plans (relationship_id, created_by, name, initial_amount, current_balance, visibility) VALUES (?, ?, ?, ?, ?, 'both')",
      [relId, createdBy, name, balance, balance]
    );
    return r.insertId;
  };
  const p1 = await mkPlan(idA, relationshipId, `计划1-${STAMP}`, 100);
  const p2 = await mkPlan(idA, relationshipId, `计划2-${STAMP}`, 100);
  const foreignPlan = await mkPlan(idC, null, `他人计划-${STAMP}`, 100);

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

  const login = async (username) => {
    const r = await fetch(`${base}/api/auth/login`, {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username, password: PASSWORD })
    });
    const j = await r.json().catch(() => null);
    return j && j.data && j.data.accessToken;
  };
  const call = async (method, p, body, token) => {
    const headers = {};
    if (token) headers.Authorization = `Bearer ${token}`;
    if (body !== undefined) headers["Content-Type"] = "application/json";
    const r = await fetch(base + p, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
    const json = await r.json().catch(() => null);
    return { status: r.status, data: json && json.data, error: json && json.error };
  };
  const balance = async (planId) => {
    const [rows] = await pool.execute("SELECT current_balance FROM shared_plans WHERE plan_id = ?", [planId]);
    return rows.length ? Number(rows[0].current_balance) : null;
  };
  const listBill = async (token, billId) => {
    const r = await call("GET", `/api/bills?year=${YEAR}&month=${MONTH}`, undefined, token);
    return ((r.data && r.data.bills) || []).find((b) => b.billId === billId) || {};
  };

  try {
    const tokenA = await login(USER_A);
    const tokenB = await login(USER_B);
    ok("两个账号可登录", Boolean(tokenA && tokenB));

    // 建账：A 记自己 30 元，挂计划 1 → 计划 1 余额 70
    const created = await call("POST", "/api/bills", {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 30, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "自己", sharedPlanId: p1
    }, tokenA);
    const billId = created.data && created.data.billId;
    ok("建账 30 元挂计划1 → 201 且计划1 余额 70",
      created.status === 201 && (await balance(p1)) === 70,
      `HTTP ${created.status} 余额=${await balance(p1)}`);

    // 1) 只改归属：'自己' → '共同'
    const upOwner = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 30, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "共同"
    }, tokenA);
    const afterOwner = await listBill(tokenA, billId);
    ok("改归属（自己→共同）真实保存",
      upOwner.status === 200 && Number(afterOwner.owner) === 3 && afterOwner.viewerOwner === "common",
      `HTTP ${upOwner.status} owner=${afterOwner.owner} viewerOwner=${afterOwner.viewerOwner}`);
    ok("只改归属不影响计划余额", (await balance(p1)) === 70, `余额=${await balance(p1)}`);

    // 2) 换计划：计划1 → 计划2（旧计划退额度，新计划扣额度）
    const upPlan = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 30, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "共同", sharedPlanId: p2
    }, tokenA);
    ok("换计划：计划1 退回 100、计划2 扣到 70",
      upPlan.status === 200 && (await balance(p1)) === 100 && (await balance(p2)) === 70,
      `HTTP ${upPlan.status} P1=${await balance(p1)} P2=${await balance(p2)}`);
    ok("账单上的 sharedPlanId 已切换", Number((await listBill(tokenA, billId)).sharedPlanId) === p2,
      String((await listBill(tokenA, billId)).sharedPlanId));

    // 3) 解除计划：sharedPlanId: null
    const upDetach = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 30, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "共同", sharedPlanId: null
    }, tokenA);
    ok("解除计划：计划2 退回 100，账单 sharedPlanId 为空",
      upDetach.status === 200 && (await balance(p2)) === 100 &&
      (await listBill(tokenA, billId)).sharedPlanId == null,
      `HTTP ${upDetach.status} P2=${await balance(p2)} sharedPlanId=${(await listBill(tokenA, billId)).sharedPlanId}`);

    // 4) 重新挂计划 + 改金额：只按最终值扣一次
    const upBoth = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 50, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "共同", sharedPlanId: p1
    }, tokenA);
    ok("重新挂计划1 + 金额 30→50：计划1 余额 50（只扣一次）",
      upBoth.status === 200 && (await balance(p1)) === 50,
      `HTTP ${upBoth.status} P1=${await balance(p1)}`);

    // 5) 关系另一端改归属：B 把「共同」改成「对方」= A 付的
    const byPartner = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 50, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "对方", sharedPlanId: p1
    }, tokenB);
    const asA = await listBill(tokenA, billId);
    const asB = await listBill(tokenB, billId);
    ok("B 改归属为「对方」后：A 看到自己、B 看到对方（视角正确）",
      byPartner.status === 200 && asA.viewerOwner === "self" && asB.viewerOwner === "partner",
      `HTTP ${byPartner.status} A=${asA.viewerOwner} B=${asB.viewerOwner}`);

    // 6) 非法归属 → 400
    const badOwner = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 50, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "别人"
    }, tokenA);
    ok("非法归属值 → 400", badOwner.status === 400, `HTTP ${badOwner.status}`);

    // 7) 挂别人的计划 → 拒（不能越权用他人小钱包）
    const foreign = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 50, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "共同", sharedPlanId: foreignPlan
    }, tokenA);
    ok("挂不属于自己的计划 → 404 且余额没被改",
      foreign.status === 404 && (await balance(foreignPlan)) === 100,
      `HTTP ${foreign.status} 他人计划余额=${await balance(foreignPlan)}`);

    // 8) 计划余额不足时换计划失败 → 账单原有关联不被破坏（事务回滚）
    await pool.execute("UPDATE shared_plans SET current_balance = 10.00 WHERE plan_id = ?", [p2]);
    const insufficient = await call("PUT", `/api/bills/${billId}`, {
      title: `编辑验证${STAMP}`, type: "餐饮", amount: 500, date: DATE, time: "12:00",
      incomeType: 0, billOwner: "共同", sharedPlanId: p2
    }, tokenA);
    const afterFail = await listBill(tokenA, billId);
    ok("换到余额不足的计划 → 400 且账单仍挂原计划1（整体回滚）",
      insufficient.status === 400 && Number(afterFail.sharedPlanId) === p1 && (await balance(p1)) === 50,
      `HTTP ${insufficient.status} sharedPlanId=${afterFail.sharedPlanId} P1=${await balance(p1)}`);
  } finally {
    try {
      await pool.execute("DELETE FROM bills WHERE user_id IN (?, ?)", [idA, idB]);
      await pool.execute("DELETE FROM shared_plans WHERE plan_id IN (?, ?, ?)", [p1, p2, foreignPlan]);
      await pool.execute("UPDATE users SET relationship_id = NULL, couple_status = 'single' WHERE id IN (?, ?)", [idA, idB]);
      await pool.execute("DELETE FROM couple_relationships WHERE relationship_id = ?", [relationshipId]);
      await pool.execute("DELETE FROM users WHERE id IN (?, ?, ?)", [idA, idB, idC]);
      const [[left]] = await pool.execute("SELECT COUNT(*) AS n FROM users WHERE id IN (?, ?, ?)", [idA, idB, idC]);
      lines.push(`${Number(left.n) === 0 ? "🧹" : "⚠️ "} 测试数据清理：剩余 ${left.n} 行`);
    } catch (e) {
      lines.push(`⚠️  测试数据清理失败：${e.message}`);
    }
    server.close();
    await pool.end().catch(() => {});
  }

  console.log("账单编辑（归属 / 计划）—— 行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e.message);
  for (const line of lines) console.log("  " + line);
  process.exit(1);
});
