// 烹饪幂等行为验证（SELF_AUDIT_20261025 P1-13）
//
// 守的是「响应丢了就多扣一次库存」：
//   老实现每次 POST /api/recipes/:id/cook 都无条件扣库存 + 写用餐记录，且两步不在同一事务。
// 现在一次烹饪意图一个幂等键，同键重试回放首次结果，扣库存与用餐记录同事务。
//
// 做法：真实 express 路由 + 真实 MySQL，只把鉴权中间件换成「固定 userId」，
// 这样不依赖微信 code 换取与登录限流，跑起来最省时间。
//
// 断言（通过/失败计数会被 verify-launch-ready.js 的 runServerBehaviorGate 读取）：
//   1. 首次烹饪扣库存、记一条用餐记录
//   2. 同键重放：响应与首次完全一致，库存不再变，用餐记录仍只有一条
//   3. 同键换菜谱：409 IDEMPOTENCY_CONFLICT
//   4. 缺键/非法键：422 VALIDATION_FAILED，且不产生任何写入
//   5. 并发同键：只扣一次（另一请求被占位挡住或重放）
const path = require('path');
const fs = require('fs');

// 与 src/index.js 相同的 .env 读取（require 复用时不自动读）
(function loadDotEnv() {
  const envPath = path.resolve(__dirname, '../.env');
  if (!fs.existsSync(envPath)) return;
  for (const line of fs.readFileSync(envPath, 'utf8').split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const index = trimmed.indexOf('=');
    if (index <= 0) continue;
    const key = trimmed.slice(0, index).trim();
    const raw = trimmed.slice(index + 1).trim();
    if (process.env[key] === undefined) process.env[key] = raw.replace(/^"(.*)"$/, '$1');
  }
})();

const express = require('express');
const { createPool } = require('../src/db');
const { readConfig } = require('../src/config');
const { createRecipeRouter } = require('../src/routes/recipes');
const { sendError } = require('../src/errors');

const TAG = Date.now().toString().slice(-6);
const USER_A = 900000 + Number(TAG);        // 落在真实自增之外的高位，避免撞车
const PASS = [];
const FAIL = [];

function ok(label, extra) { PASS.push(label); console.log(`  ✅ ${label}${extra ? ' → ' + extra : ''}`); }
function bad(label, extra) { FAIL.push(label); console.log(`  ❌ ${label}${extra ? ' → ' + extra : ''}`); }
function check(label, cond, extra) { cond ? ok(label, extra) : bad(label, extra); }

/** 键序无关的 JSON 规范化：MySQL JSON 列会重排对象键，字符串直比会误报 */
function canonical(value) {
  if (Array.isArray(value)) return '[' + value.map(canonical).join(',') + ']';
  if (value && typeof value === 'object') {
    return '{' + Object.keys(value).sort().map((k) => JSON.stringify(k) + ':' + canonical(value[k])).join(',') + '}';
  }
  return JSON.stringify(value === undefined ? null : value);
}

const config = readConfig();
const pool = createPool(config);

async function main() {
  // ===== 夹具：一个用户、一条库存、两个菜谱（各含一个同名食材）=====
  await pool.execute(
    `INSERT INTO users (id, username, email, password, avatar_status, status, auth_token_version, couple_status)
     VALUES (?, ?, ?, 'x', 'approved', 'active', 1, 'single')`,
    [USER_A, `cook_verify_${TAG}`, `cook_verify_${TAG}@example.test`]
  );
  const [inv] = await pool.execute(
    `INSERT INTO inventory (user_id, name, category, quantity, unit, threshold, created_at, updated_at)
     VALUES (?, '番茄', '食材', 10, '个', 1, NOW(), NOW())`,
    [USER_A]
  );
  const invId = inv.insertId;

  async function makeRecipe(title) {
    const [r] = await pool.execute(
      `INSERT INTO recipes (user_id, title, total_calories, calorie_source)
       VALUES (?, ?, 120, 'manual')`,
      [USER_A, title]
    );
    await pool.execute(
      `INSERT INTO recipe_ingredients (recipe_id, ingredient_name, quantity, unit) VALUES (?, '番茄', 3, '个')`,
      [r.insertId]
    );
    return r.insertId;
  }
  const recipe1 = await makeRecipe(`验证菜谱A_${TAG}`);
  const recipe2 = await makeRecipe(`验证菜谱B_${TAG}`);

  // ===== 只挂 recipes 路由，鉴权换成固定 userId =====
  const app = express();
  app.use(express.json());
  app.use((req, _res, next) => { req.userId = USER_A; next(); });
  app.use('/api/recipes', createRecipeRouter({ pool }));
  app.use((err, _req, res, _next) => sendError(res, err));
  const server = await new Promise((resolve) => {
    const s = app.listen(0, '127.0.0.1', () => resolve(s));
  });
  const port = server.address().port;
  const base = `http://127.0.0.1:${port}`;

  async function cook(recipeId, body) {
    const res = await fetch(`${base}/api/recipes/${recipeId}/cook`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    });
    let json = null;
    try { json = await res.json(); } catch (_e) { json = null; }
    return { status: res.status, body: json };
  }

  async function stock() {
    const [rows] = await pool.execute('SELECT quantity FROM inventory WHERE inventory_id = ?', [invId]);
    return Number(rows[0].quantity);
  }
  async function mealCount(recipeId) {
    const [rows] = await pool.execute(
      'SELECT COUNT(*) AS n FROM meal_records WHERE user_id = ? AND recipe_id = ?',
      [USER_A, recipeId]
    );
    return Number(rows[0].n);
  }

  // ===== 1. 首次烹饪 =====
  const key = `cook_${TAG}_first01`;
  const first = await cook(recipe1, { idempotencyKey: key });
  check('首次烹饪返回 200', first.status === 200, `status=${first.status}`);
  const afterFirst = await stock();
  check('首次烹饪扣掉 3 个库存', afterFirst === 7, `10 → ${afterFirst}`);
  check('首次烹饪记一条用餐记录', (await mealCount(recipe1)) === 1);

  // ===== 2. 同键重放 =====
  const replay = await cook(recipe1, { idempotencyKey: key });
  check('同键重放同样返回 200', replay.status === 200, `status=${replay.status}`);
  // 🔴 不能直接比 JSON.stringify：MySQL 的 JSON 列会重排对象键序（按长度+字典序），
  // 回执读回来键序必然与首次响应不同，字符串比对会稳定误报。比语义。
  check('重放响应与首次语义一致（说明是回执不是重新执行）',
    canonical(replay.body) === canonical(first.body),
    canonical(replay.body) === canonical(first.body) ? '' : '两次响应结构/值不同');
  check('重放不再扣库存', (await stock()) === afterFirst, `仍为 ${await stock()}`);
  check('重放不再新增用餐记录', (await mealCount(recipe1)) === 1);

  // ===== 3. 同键换菜谱 = 载荷冲突 =====
  const conflict = await cook(recipe2, { idempotencyKey: key });
  check('同键不同菜谱返回 409 IDEMPOTENCY_CONFLICT',
    conflict.status === 409 && conflict.body && conflict.body.error
      && conflict.body.error.code === 'IDEMPOTENCY_CONFLICT',
    `status=${conflict.status} code=${conflict.body && conflict.body.error && conflict.body.error.code}`);
  check('载荷冲突不产生任何写入',
    (await stock()) === afterFirst && (await mealCount(recipe2)) === 0);

  // ===== 4. 缺键（老客户端兼容）/ 非法键 =====
  const stockBeforeBad = await stock();
  // 安卓端仍在不带键调用：必须继续能用（否则一上线就把安卓烹饪打挂），只是不享受去重
  const noKey = await cook(recipe1, {});
  check('不带幂等键仍可烹饪（兼容老客户端）', noKey.status === 200, `status=${noKey.status}`);
  check('不带键的烹饪照样扣库存', (await stock()) === stockBeforeBad - 3, `期望 ${stockBeforeBad - 3}`);
  const shortKey = await cook(recipe1, { idempotencyKey: 'abc' });
  check('幂等键格式不合法返回 422', shortKey.status === 422, `status=${shortKey.status}`);
  check('非法键不扣库存', (await stock()) === stockBeforeBad - 3, `仍为 ${await stock()}`);

  // ===== 5. 并发同键：只扣一次 =====
  const concurrencyKey = `cook_${TAG}_same001`;
  const results = await Promise.all([
    cook(recipe2, { idempotencyKey: concurrencyKey }),
    cook(recipe2, { idempotencyKey: concurrencyKey })
  ]);
  const statuses = results.map((r) => r.status).sort();
  check('并发同键只有一次真正执行（另一个重放或明确 409 在途）',
    statuses[0] === 200 && (statuses[1] === 200 || statuses[1] === 409), `statuses=${statuses.join(',')}`);
  check('并发同键只扣一次库存（基准 4 → 期望 1）',
    (await stock()) === 1, `当前 ${await stock()}，期望 1`);
  check('并发同键只记一条用餐记录', (await mealCount(recipe2)) === 1);

  server.close();

  // ===== 清理 =====
  await pool.execute('DELETE FROM recipe_ingredients WHERE recipe_id IN (?, ?)', [recipe1, recipe2]);
  await pool.execute('DELETE FROM recipes WHERE recipe_id IN (?, ?)', [recipe1, recipe2]);
  await pool.execute('DELETE FROM meal_records WHERE user_id = ?', [USER_A]);
  await pool.execute('DELETE FROM inventory WHERE inventory_id = ?', [invId]);
  await pool.execute('DELETE FROM users WHERE id = ?', [USER_A]);
  await pool.end();

  console.log(`\n通过 ${PASS.length} 失败 ${FAIL.length}`);
  if (FAIL.length) {
    FAIL.forEach((f) => console.log(`  失败项：${f}`));
    process.exit(1);
  }
}

main().catch(async (error) => {
  console.error('验证脚本异常：', error && error.message);
  try { await pool.end(); } catch (_e) { /* ignore */ }
  process.exit(1);
});
