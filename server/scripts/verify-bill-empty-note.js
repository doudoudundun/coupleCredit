#!/usr/bin/env node
/**
 * 记账「备注可选」—— 行为级验证（自检 P1-3）
 *
 * 为什么需要它：前端备注框 placeholder 写的是「点击输入备注，如：午餐」（暗示选填），
 * 提交时 `title: note || null`，而后端当初把 title 列为必填 → 400。
 * 于是**最常见的一步操作「只填金额 + 选分类」直接失败**，用户只看到「请求参数不完整」。
 *
 * 结论口径：备注存空串（title 列 NOT NULL，不能存 NULL），列表用分类名兜底展示。
 *
 * 用法：node scripts/verify-bill-empty-note.js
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
const USER = `verify_note_${STAMP}`;
const PASSWORD = "VerifyNote!2026";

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

  try {
    const login = await fetch(`${base}/api/auth/login`, {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ username: USER, password: PASSWORD })
    }).then((r) => r.json());
    const token = login && login.data && login.data.accessToken;
    ok("测试账号可登录", Boolean(token));

    const baseBody = { type: "餐饮", amount: 12.5, date: DATE, time: "12:30", incomeType: 0, billOwner: "自己" };

    // 1) ⭐ 主流程：不传 title（最常见的「只填金额+选分类」）
    const noTitle = await call("POST", "/api/bills", baseBody, token);
    ok("不带备注创建 → 201（主流程不再被 400 打回）", noTitle.status === 201,
      `HTTP ${noTitle.status} code=${noTitle.error && noTitle.error.code}`);

    // 2) title 显式 null（前端 `note || null` 的真实形态）
    const nullTitle = await call("POST", "/api/bills", { ...baseBody, title: null }, token);
    ok("title=null 创建 → 201", nullTitle.status === 201, `HTTP ${nullTitle.status}`);

    // 3) 纯空白备注
    const blankTitle = await call("POST", "/api/bills", { ...baseBody, title: "   " }, token);
    ok("纯空白备注创建 → 201", blankTitle.status === 201, `HTTP ${blankTitle.status}`);

    // 4) 正常备注仍可保存
    const withTitle = await call("POST", "/api/bills", { ...baseBody, title: "午餐" }, token);
    ok("带备注创建 → 201", withTitle.status === 201, `HTTP ${withTitle.status}`);

    // 5) 读回来：空备注必须是空串（不是 null、不是 500）
    const list = await call("GET", `/api/bills?year=${YEAR}&month=${MONTH}`, undefined, token);
    const bills = (list.data && list.data.bills) || [];
    const byId = (id) => bills.find((b) => b.billId === id) || {};
    ok("列表可读且条数为 4", bills.length === 4, `实际 ${bills.length} 条`);
    ok("空备注读回为空串（列表用分类名兜底展示）",
      byId(noTitle.data && noTitle.data.billId).title === "" &&
      byId(nullTitle.data && nullTitle.data.billId).title === "" &&
      byId(blankTitle.data && blankTitle.data.billId).title === "",
      JSON.stringify([
        byId(noTitle.data && noTitle.data.billId).title,
        byId(nullTitle.data && nullTitle.data.billId).title,
        byId(blankTitle.data && blankTitle.data.billId).title
      ]));
    ok("正常备注原样读回", byId(withTitle.data && withTitle.data.billId).title === "午餐",
      JSON.stringify(byId(withTitle.data && withTitle.data.billId).title));
    ok("空备注账单仍带分类信息（展示靠它）",
      Boolean(byId(noTitle.data && noTitle.data.billId).categoryName ||
        byId(noTitle.data && noTitle.data.billId).type),
      `categoryName=${byId(noTitle.data && noTitle.data.billId).categoryName} type=${byId(noTitle.data && noTitle.data.billId).type}`);

    // 6) 编辑：把备注清空
    const billId = withTitle.data && withTitle.data.billId;
    const clear = await call("PUT", `/api/bills/${billId}`, { ...baseBody, title: "", billOwner: "自己" }, token);
    ok("PUT 清空备注 → 200", clear.status === 200, `HTTP ${clear.status}`);
    const list2 = await call("GET", `/api/bills?year=${YEAR}&month=${MONTH}`, undefined, token);
    const after = ((list2.data && list2.data.bills) || []).find((b) => b.billId === billId) || {};
    ok("清空后备注为空串", after.title === "", JSON.stringify(after.title));

    // 7) 兜底：分类仍然必填（不能因为放宽备注就把校验全放了）
    const noType = await call("POST", "/api/bills", {
      amount: 1, date: DATE, time: "12:30", incomeType: 0, billOwner: "自己"
    }, token);
    ok("不带分类 → 仍 400（放宽的只是备注）", noType.status === 400, `HTTP ${noType.status}`);

    // 8) 空备注 + 幂等键：去重仍然生效
    const k = `verify-note-idem-${STAMP}`;
    const a = await call("POST", "/api/bills", { ...baseBody, title: null, idempotencyKey: k }, token);
    const b = await call("POST", "/api/bills", { ...baseBody, title: null, idempotencyKey: k }, token);
    const [[cnt]] = await pool.execute(
      "SELECT COUNT(*) AS n FROM bills WHERE user_id = ? AND amount = 12.5 AND (title = '' OR title IS NULL)",
      [userId]
    );
    ok("空备注 + 同幂等键 → 只落一条，billId 相同",
      a.status === 201 && b.status === 201 && a.data.billId === b.data.billId,
      `status=${a.status}/${b.status} billId=${a.data && a.data.billId}/${b.data && b.data.billId} 空备注行数=${cnt.n}`);
  } finally {
    try {
      await pool.execute("DELETE FROM idempotency_records WHERE user_id = ?", [userId]);
      await pool.execute("DELETE FROM bills WHERE user_id = ?", [userId]);
      await pool.execute("DELETE FROM users WHERE id = ?", [userId]);
      const [[left]] = await pool.execute("SELECT COUNT(*) AS n FROM users WHERE id = ?", [userId]);
      lines.push(`${Number(left.n) === 0 ? "🧹" : "⚠️ "} 测试数据清理：剩余 ${left.n} 行`);
    } catch (e) {
      lines.push(`⚠️  测试数据清理失败：${e.message}`);
    }
    server.close();
    await pool.end().catch(() => {});
  }

  console.log("记账「备注可选」—— 行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e.message);
  for (const line of lines) console.log("  " + line);
  process.exit(1);
});
