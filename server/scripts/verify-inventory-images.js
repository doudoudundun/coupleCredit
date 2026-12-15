#!/usr/bin/env node
/**
 * 物资照片 / 小票凭证持久化 —— 行为级验证
 *
 * 为什么需要它：前端 inventory-edit 一直在传 photos / receipts，展示页也按数组渲染，
 * 但后端 inventory 路由**全文没有这两个字段**（表里只有单列 image_url）。
 * 结果是「选多张图 → 上传成功 → 点保存 → 提示已添加 → 重进只剩一张甚至没有」——
 * 功能看起来存在却完全不可用，比缺功能更伤信任（自检 P0-4）。
 *
 * 做法：起真实 HTTP、挂真实路由、连真实数据库，断言全部落在「读回来的到底是不是数组」。
 *
 * 用法：node scripts/verify-inventory-images.js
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

const express = require("express");
const bcrypt = require("bcrypt");
const { createPool } = require("../src/db");
const { readConfig } = require("../src/config");
const { sendError } = require("../src/errors");
const { createAuthRouter } = require("../src/routes/auth");
const { createInventoryRouter } = require("../src/routes/inventory");
const { createRequireAuth } = require("../src/middleware/auth");
const { cache, Keys } = require("../src/cache");

const config = readConfig();
const pool = createPool(config);

const STAMP = Date.now().toString(36);
const USER = `verify_inv_${STAMP}`;
const PASSWORD = "VerifyInv!2026";
const ITEM = `验证物资${STAMP}`;
const U1 = `/uploads/verify-${STAMP}-a.png`;
const U2 = `/uploads/verify-${STAMP}-b.png`;

let passed = 0;
let failed = 0;
const lines = [];
function ok(label, cond, detail) {
  cond ? (passed += 1) : (failed += 1);
  lines.push(`${cond ? "✅" : "❌"} ${label}${detail ? `  → ${detail}` : ""}`);
}
const passthrough = (_req, _res, next) => next();
const tick = (ms = 60) => new Promise((r) => setTimeout(r, ms));

async function call(base, method, p, { token, body } = {}) {
  const headers = {};
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const res = await fetch(base + p, {
    method, headers, body: body !== undefined ? JSON.stringify(body) : undefined
  });
  const json = await res.json().catch(() => null);
  return { status: res.status, json, data: json && json.data, error: json && json.error };
}

function findItem(listRes, name) {
  const items = (listRes.data && (listRes.data.items || listRes.data.inventory)) || [];
  return items.find((i) => i.name === name);
}

async function main() {
  const hash = await bcrypt.hash(PASSWORD, config.bcryptRounds);
  const [created] = await pool.execute(
    "INSERT INTO users (username, email, password, status, invite_code) VALUES (?, ?, ?, 'active', NULL)",
    [USER, `${USER}@verify.invalid`, hash]
  );
  const userId = created.insertId;

  const app = express();
  app.use(express.json());
  app.use("/api/auth", createAuthRouter({
    pool, config, authLimiter: passthrough, strictLimiter: passthrough, contentSecurity: null
  }));
  app.use("/api/inventory", createRequireAuth(pool), createInventoryRouter({ pool }));
  app.use((err, _req, res, _next) => sendError(res, err));

  const server = await new Promise((resolve) => {
    const s = app.listen(0, "127.0.0.1", () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

  try {
    const login = await call(base, "POST", "/api/auth/login", {
      body: { username: USER, password: PASSWORD }
    });
    const token = login.data && login.data.accessToken;
    ok("测试账号可登录", Boolean(token), `HTTP ${login.status}`);
    if (!token) throw new Error("登录失败");

    // 1) 创建带多图物资
    const create = await call(base, "POST", "/api/inventory", {
      token,
      body: { name: ITEM, category: "食品", unit: "盒", quantity: 2, photos: [U1, U2], receipts: [U1] }
    });
    ok("创建带图物资 → 201", create.status === 201, `HTTP ${create.status} ${JSON.stringify(create.error || {})}`);
    const itemId = create.data && create.data.inventoryId;
    ok("创建响应回显 photos 数组(2)", Array.isArray(create.data && create.data.photos) &&
      create.data.photos.length === 2, JSON.stringify(create.data && create.data.photos));
    ok("创建响应回显 receipts 数组(1)", Array.isArray(create.data && create.data.receipts) &&
      create.data.receipts.length === 1, JSON.stringify(create.data && create.data.receipts));

    // 2) 列表读取：必须是数组，不能是 JSON 字符串
    const list1 = await call(base, "GET", "/api/inventory", { token });
    const found = findItem(list1, ITEM);
    ok("列表能查到刚建的物资", Boolean(found), `共 ${((list1.data && list1.data.items) || []).length} 条`);
    ok("列表 photos 是数组且与上传一致", Array.isArray(found && found.photos) &&
      JSON.stringify(found.photos) === JSON.stringify([U1, U2]),
      `实际=${typeof (found && found.photos)} ${JSON.stringify(found && found.photos)}`);
    ok("列表 receipts 是数组且与上传一致", Array.isArray(found && found.receipts) &&
      JSON.stringify(found.receipts) === JSON.stringify([U1]),
      `实际=${typeof (found && found.receipts)} ${JSON.stringify(found && found.receipts)}`);

    // 3) 更新：替换照片 + 清空小票
    const upd = await call(base, "PUT", `/api/inventory/${itemId}`, {
      token, body: { name: ITEM, photos: [U2], receipts: [] }
    });
    ok("更新物资 → 200", upd.status === 200, `HTTP ${upd.status} ${JSON.stringify(upd.error || {})}`);
    const list2 = await call(base, "GET", "/api/inventory", { token });
    const found2 = findItem(list2, ITEM);
    ok("更新后 photos 替换为 1 张", JSON.stringify(found2 && found2.photos) === JSON.stringify([U2]),
      JSON.stringify(found2 && found2.photos));
    ok("更新后 receipts 清空为 []", Array.isArray(found2 && found2.receipts) && found2.receipts.length === 0,
      JSON.stringify(found2 && found2.receipts));

    // 4) 不带图片字段更新 → 保持原值（不能顺手清空）
    const upd2 = await call(base, "PUT", `/api/inventory/${itemId}`, {
      token, body: { name: ITEM, quantity: 5 }
    });
    ok("更新(不带图片字段) → 200", upd2.status === 200, `HTTP ${upd2.status}`);
    const list3 = await call(base, "GET", "/api/inventory", { token });
    const found3 = findItem(list3, ITEM);
    ok("不带图片字段更新后 photos 保持不变", JSON.stringify(found3 && found3.photos) === JSON.stringify([U2]),
      JSON.stringify(found3 && found3.photos));

    // 5) 缓存预热路径：清缓存 → 重新登录（服务端会预热 inventory 缓存）→ 读列表
    //    预热若不解析图片列，命中缓存时 photos 会退化成 JSON 字符串。
    cache.del(Keys.inventory(userId));
    await call(base, "POST", "/api/auth/login", { body: { username: USER, password: PASSWORD } });
    await tick(120);
    const list4 = await call(base, "GET", "/api/inventory", { token });
    const found4 = findItem(list4, ITEM);
    ok("缓存预热后读到的 photos 仍是数组（形状与直查一致）",
      Array.isArray(found4 && found4.photos) && found4.photos.length === 1,
      `实际=${typeof (found4 && found4.photos)} ${JSON.stringify(found4 && found4.photos)}`);
    // 更强的不变量：命中缓存拿到的条目必须与直查**逐字段完全一致**。
    // 预热曾只查 INVENTORY_SELECT_FIELDS（不 JOIN 分类表、不解析图片列），
    // 一旦命中缓存，categoryId/categoryInfo 整片缺失、photos 退化成字符串。
    ok("缓存预热后条目与直查逐字段一致（预热形状 == 列表形状）",
      Boolean(found3 && found4) && JSON.stringify(found3) === JSON.stringify(found4),
      `直查=${JSON.stringify(found3 && Object.keys(found3).sort())} 缓存=${JSON.stringify(found4 && Object.keys(found4).sort())}`);

    // 6) 无图物资 → 读回来必须是 [] 而不是 null（历史 NULL 行同理）
    const plainName = `无图物资${STAMP}`;
    const plain = await call(base, "POST", "/api/inventory", {
      token, body: { name: plainName, category: "日用", unit: "个", quantity: 1 }
    });
    ok("不带图片创建 → 201", plain.status === 201, `HTTP ${plain.status}`);
    const list5 = await call(base, "GET", "/api/inventory", { token });
    const plainItem = findItem(list5, plainName);
    ok("无图物资 photos 为 [] 而非 null", Array.isArray(plainItem && plainItem.photos) && plainItem.photos.length === 0,
      `实际=${typeof (plainItem && plainItem.photos)} ${JSON.stringify(plainItem && plainItem.photos)}`);

    // 7) 同名合并路径也要带上图片
    const merge = await call(base, "POST", "/api/inventory", {
      token, body: { name: ITEM, category: "食品", unit: "盒", quantity: 1, photos: [U1] }
    });
    ok("同名合并 → 200", merge.status === 200, `HTTP ${merge.status}`);
    ok("合并响应 photos 为本次提交的值", JSON.stringify(merge.data && merge.data.photos) === JSON.stringify([U1]),
      JSON.stringify(merge.data && merge.data.photos));
    const list6 = await call(base, "GET", "/api/inventory", { token });
    const merged = findItem(list6, ITEM);
    ok("合并后列表 photos 已更新", JSON.stringify(merged && merged.photos) === JSON.stringify([U1]),
      JSON.stringify(merged && merged.photos));

    // 8) 反例：非法入参必须 400（与账单同一套校验）
    const baseBody = { name: `校验物资${STAMP}`, category: "日用", unit: "个", quantity: 1 };
    const bad1 = await call(base, "POST", "/api/inventory", { token, body: { ...baseBody, photos: ["javascript:alert(1)"] } });
    ok("非法图片地址(javascript:) → 400", bad1.status === 400, `HTTP ${bad1.status}`);
    const bad2 = await call(base, "POST", "/api/inventory", { token, body: { ...baseBody, photos: ["http://evil.example.com/a.png"] } });
    ok("非 https 外链(http) → 400", bad2.status === 400, `HTTP ${bad2.status}`);
    const bad3 = await call(base, "POST", "/api/inventory", {
      token, body: { ...baseBody, photos: [U1, U1, U1, U1, U1] }
    });
    ok("超过 4 张 → 400", bad3.status === 400, `HTTP ${bad3.status}`);
    const bad4 = await call(base, "POST", "/api/inventory", { token, body: { ...baseBody, photos: "not-an-array" } });
    ok("photos 非数组 → 400", bad4.status === 400, `HTTP ${bad4.status}`);
    const bad5 = await call(base, "PUT", `/api/inventory/${itemId}`, { token, body: { receipts: ["javascript:alert(1)"] } });
    ok("PUT 非法小票地址 → 400", bad5.status === 400, `HTTP ${bad5.status}`);
  } finally {
    try {
      await pool.execute("DELETE FROM inventory WHERE user_id = ?", [userId]);
      await pool.execute("DELETE FROM users WHERE id = ?", [userId]);
      const [[left]] = await pool.execute("SELECT COUNT(*) AS n FROM users WHERE id = ?", [userId]);
      lines.push(`${Number(left.n) === 0 ? "🧹" : "⚠️ "} 测试数据清理：剩余 ${left.n} 行`);
    } catch (e) {
      lines.push(`⚠️  测试数据清理失败：${e.message}`);
    }
    server.close();
    await pool.end().catch(() => {});
  }

  console.log("物资照片 / 小票持久化 —— 行为级验证\n");
  for (const line of lines) console.log("  " + line);
  console.log(`\n通过 ${passed}   失败 ${failed}`);
  process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
  console.error("验证脚本自身异常:", e.message);
  for (const line of lines) console.log("  " + line);
  process.exit(1);
});
