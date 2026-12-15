#!/usr/bin/env node
/**
 * 账单归属「登录者视角」—— 双账号行为级验证（GET /api/bills 的 viewerOwner）
 *
 * 为什么需要它：owner 1/2 是**关系位**（1=user_id_1 记的，2=user_id_2 记的），
 * 不是「登录者视角」。以前出参原样给 owner、前端又固定 1→自己/2→对方，
 * 于是**关系里的第二个人看到的归属全部颠倒**：自己记的账显示「对方」。
 * 这类错误单账号自测永远发现不了，必须两个账号分别看同一组账单。
 *
 * 做法：起真实 HTTP、挂真实路由、连真实数据库；造两个真实账号 + 真实关系，
 *       A 记三笔（自己/对方/共同），然后 A、B 各查一次列表比对。
 *
 * 用法：node scripts/verify-bill-owner-view.js
 * 退出码 0 = 全部通过。测试数据在结束时删除（bills → users.relationship_id → 关系 → users）。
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
const USER_A = `verify_own_a_${STAMP}`; // user_id_1
const USER_B = `verify_own_b_${STAMP}`; // user_id_2
const PASSWORD = "VerifyOwner!2026";

const now = new Date();
const DATE = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(
  now.getDate()
).padStart(2, "0")}`;
const YEAR = now.getFullYear();
const MONTH = now.getMonth() + 1;

// 标题 → 记账时选的归属，便于按标题核对（列表按时间/ID 排序，别依赖下标）
const T_SELF = `verify-self-${STAMP}`;
const T_PARTNER = `verify-partner-${STAMP}`;
const T_COMMON = `verify-common-${STAMP}`;
const EXPECTED_FOR_A = { [T_SELF]: "self", [T_PARTNER]: "partner", [T_COMMON]: "common" };
// 同一条记录，换到关系另一端的 B 看：自己↔对方，共同不变
const EXPECTED_FOR_B = { [T_SELF]: "partner", [T_PARTNER]: "self", [T_COMMON]: "common" };

const passthrough = (_req, _res, next) => next();

let passed = 0;
let failed = 0;
const lines = [];
function ok(label, cond, detail) {
  cond ? (passed += 1) : (failed += 1);
  lines.push(`${cond ? "✅" : "❌"} ${label}${detail ? `  → ${detail}` : ""}`);
}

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
  return { status: r.status, token: json && json.data && json.data.accessToken, userId: json && json.data && json.data.userId };
}

async function list(base, token) {
  const r = await fetch(`${base}/api/bills?year=${YEAR}&month=${MONTH}`, {
    headers: { Authorization: `Bearer ${token}` }
  });
  const json = await r.json().catch(() => null);
  return { status: r.status, bills: (json && json.data && json.data.bills) || [] };
}

async function createBill(base, token, title, billOwner) {
  const r = await fetch(`${base}/api/bills`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
    body: JSON.stringify({ title, type: "餐饮", amount: 12.34, date: DATE, time: "12:30", incomeType: 0, billOwner })
  });
  const json = await r.json().catch(() => null);
  return { status: r.status, data: json && json.data };
}

function ownerMap(bills, titles) {
  const map = {};
  for (const b of bills) {
    if (titles.includes(b.title)) map[b.title] = b.viewerOwner;
  }
  return map;
}

async function main() {
  const idA = await createUser(USER_A);
  const idB = await createUser(USER_B);

  // 真实关系行：relationship_id 无自增，必须显式给值
  const [[maxRow]] = await pool.execute("SELECT COALESCE(MAX(relationship_id), 0) AS m FROM couple_relationships");
  const relationshipId = Number(maxRow.m) + 1;
  await pool.execute(
    "INSERT INTO couple_relationships (relationship_id, user_id_1, user_id_2, status) VALUES (?, ?, ?, 'active')",
    [relationshipId, idA, idB]
  );
  await pool.execute("UPDATE users SET couple_status = 'coupled', relationship_id = ? WHERE id IN (?, ?)", [
    relationshipId,
    idA,
    idB
  ]);

  const app = express();
  app.use(express.json());
  app.use(
    "/api/auth",
    createAuthRouter({
      pool,
      config,
      authLimiter: passthrough,
      strictLimiter: passthrough,
      contentSecurity: null
    })
  );
  app.use("/api/bills", createRequireAuth(pool), createBillsRouter({ pool }));
  app.use((err, _req, res, _next) => sendError(res, err));

  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

  try {
    const a = await login(base, USER_A);
    const b = await login(base, USER_B);
    ok("两个账号都能登录（关系位分别为 user_id_1 / user_id_2）",
      a.status === 200 && b.status === 200 && a.userId === idA && b.userId === idB,
      `A=${a.status} B=${b.status}`);

    // A 记三笔：自己 / 对方 / 共同
    const created = [];
    for (const [title, billOwner] of [[T_SELF, "自己"], [T_PARTNER, "对方"], [T_COMMON, "共同"]]) {
      const r = await createBill(base, a.token, title, billOwner);
      created.push(r);
    }
    const createdOk = created.every((r) => r.status === 201);
    const createdOwner = created.map((r) => (r.data ? r.data.owner : `HTTP${r.status}`));
    ok("A 记三笔（自己/对方/共同）全部创建成功",
      createdOk,
      created.map((r) => `${r.status}:${(r.data && r.data.billId) || ""}`).join(","));
    if (!createdOk) throw new Error("创建账单失败，跳过后续断言");

    ok("创建响应同时给出关系位 owner(1,2,3) 与登录者视角 viewerOwner",
      created[0].data.viewerOwner === "self" &&
        created[1].data.viewerOwner === "partner" &&
        created[2].data.viewerOwner === "common" &&
        createdOwner.join(",") === "1,2,3",
      `owner=${createdOwner.join(",")} viewerOwner=${created.map((r) => r.data.viewerOwner).join(",")}`);

    const titles = [T_SELF, T_PARTNER, T_COMMON];

    // A（user_id_1）看到的归属
    const listA = await list(base, a.token);
    const mapA = ownerMap(listA.bills, titles);
    ok(`A 视角：自己/对方/共同 === ${EXPECTED_FOR_A[T_SELF]}/${EXPECTED_FOR_A[T_PARTNER]}/${EXPECTED_FOR_A[T_COMMON]}`,
      mapA[T_SELF] === EXPECTED_FOR_A[T_SELF] &&
        mapA[T_PARTNER] === EXPECTED_FOR_A[T_PARTNER] &&
        mapA[T_COMMON] === EXPECTED_FOR_A[T_COMMON],
      `实际 ${JSON.stringify(mapA)}`);

    // B（user_id_2）看到的归属 —— 修复前这里会整体颠倒
    const listB = await list(base, b.token);
    const mapB = ownerMap(listB.bills, titles);
    ok(`B 视角：同三笔 === ${EXPECTED_FOR_B[T_SELF]}/${EXPECTED_FOR_B[T_PARTNER]}/${EXPECTED_FOR_B[T_COMMON]}（自己↔对方翻转）`,
      mapB[T_SELF] === EXPECTED_FOR_B[T_SELF] &&
        mapB[T_PARTNER] === EXPECTED_FOR_B[T_PARTNER] &&
        mapB[T_COMMON] === EXPECTED_FOR_B[T_COMMON],
      `实际 ${JSON.stringify(mapB)}`);

    // 原始 owner 仍是关系位（老客户端/报表工具兼容），不能被"顺手改掉"
    const rawOwners = listB.bills.filter((x) => titles.includes(x.title)).map((x) => Number(x.owner)).sort();
    ok("原始 owner 字段仍按关系位返回（1,2,3 未被改成视角值）",
      rawOwners.join(",") === "1,2,3", `实际 ${rawOwners.join(",")}`);

    // /export 的「归属」列必须与列表口径一致（这条老代码本来就是对的，防止被改坏）
    {
      const r = await fetch(`${base}/api/bills/export?year=${YEAR}&month=${MONTH}`, {
        headers: { Authorization: `Bearer ${b.token}` }
      });
      const csv = await r.text();
      const lineOf = (t) => csv.split(/\r?\n/).find((l) => l.includes(t)) || "";
      const labelOf = (t) => (lineOf(t).split(",")[5] || "").replace(/"/g, "");
      ok("导出 CSV 的归属列与列表一致（A 记的「自己」在 B 的导出里是「对方」）",
        r.status === 200 && labelOf(T_SELF) === "对方" && labelOf(T_PARTNER) === "自己" && labelOf(T_COMMON) === "共同",
        `status=${r.status} 自己=${labelOf(T_SELF)} 对方=${labelOf(T_PARTNER)} 共同=${labelOf(T_COMMON)}`);
    }

    // 月报 scope=self（服务端本来就换算过，回归保护）
    {
      const r = await fetch(`${base}/api/bills/monthly-stats?months=1&scope=self`, {
        headers: { Authorization: `Bearer ${b.token}` }
      });
      const json = await r.json().catch(() => null);
      const row = json && json.data && json.data.months && json.data.months[json.data.months.length - 1];
      const count = row && row.byOwner && row.byOwner.self && row.byOwner.self.count;
      // B 视角下「自己的」= A 记的那笔"对方"（1 笔），「对方的」= A 记的"自己"（1 笔）
      ok("月报 scope=self 与列表视角同源（B 的「自己的」= A 代记的那笔）",
        r.status === 200 && Number(count) === 1, `self.count=${count}`);
    }
  } finally {
    try {
      await pool.execute("DELETE FROM bills WHERE user_id IN (?, ?)", [idA, idB]);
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

  console.log("账单归属登录者视角 —— 双账号行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e.message);
  for (const line of lines) console.log("  " + line);
  process.exit(1);
});
