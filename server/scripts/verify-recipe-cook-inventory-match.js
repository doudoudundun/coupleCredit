// 烹饪扣库存「物资定位」行为验证（SELF_AUDIT_20261025 P1-12）
//
// 守的是「按名字猜 + 不看单位」扣错库存：
//   老实现 SELECT 出全部库存后 `inventory.find(inv => inv.name === 食材名)` 取**第一条**，
//   既不看 recipe_ingredients.inventory_id，也不比对单位 ——
//   · 同名物资有两条时扣到另一条；
//   · 食谱写「牛奶 200 毫升」、库存按「盒」记，就直接扣 200 盒。
//
// 现在定位顺序：app 传的 choices > 食谱绑定的 inventory_id > 名称唯一命中；
// 名称多条时新客户端 409 INGREDIENT_AMBIGUOUS（一个字节都不写）让用户选，
// 老客户端（不带幂等键）跳过扣减 + 提示；单位不可换算一律不扣。
//
// 做法同 verify-recipe-cook-idempotency.js：真实 express 路由 + 真实 MySQL，
// 只把鉴权中间件换成固定 userId，绕开微信 code 与登录限流。
const path = require('path');
const fs = require('fs');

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
const USER_A = 910000 + Number(TAG.slice(-4));
const USER_B = USER_A + 1;
const PASS = [];
const FAIL = [];

function ok(label, extra) { PASS.push(label); console.log(`  ✅ ${label}${extra ? ' → ' + extra : ''}`); }
function bad(label, extra) { FAIL.push(label); console.log(`  ❌ ${label}${extra ? ' → ' + extra : ''}`); }
function check(label, cond, extra) { cond ? ok(label, extra) : bad(label, extra); }

const config = readConfig();
const pool = createPool(config);

async function main() {
  // ===== 夹具 =====
  async function makeUser(id, name) {
    await pool.execute(
      `INSERT INTO users (id, username, email, password, avatar_status, status, auth_token_version, couple_status)
       VALUES (?, ?, ?, 'x', 'approved', 'active', 1, 'single')`,
      [id, `${name}_${TAG}`, `${name}_${TAG}@example.test`]
    );
  }
  await makeUser(USER_A, 'p112_a');
  await makeUser(USER_B, 'p112_b');

  async function addItem(userId, name, quantity, unit, relationshipId = null) {
    const [r] = await pool.execute(
      `INSERT INTO inventory (user_id, relationship_id, name, category, quantity, unit, threshold, created_at, updated_at)
       VALUES (?, ?, ?, '食材', ?, ?, 1, NOW(), NOW())`,
      [userId, relationshipId, name, quantity, unit]
    );
    return r.insertId;
  }

  // 同名两条：番茄 10 个 / 番茄 5 盒（两条都在 USER_A 私有范围内 → 名称命中多条）
  const tomatoPcs = await addItem(USER_A, '番茄', 10, '个');
  const tomatoBox = await addItem(USER_A, '番茄', 5, '盒');
  const milkBox = await addItem(USER_A, '牛奶', 1, '盒');   // 单位不可换算的受害者
  const riceJin = await addItem(USER_A, '大米', 1, '斤');   // 500 克 ↔ 1 斤 可换算
  const eggPcs = await addItem(USER_A, '鸡蛋', 10, '个');   // 同一物资在食谱里出现两次
  // 绑定到「另一用户名下」的物资 → 按范围不可见，验证失效绑定的提示
  const ghostItem = await addItem(USER_B, '香菜', 2, '把');

  async function makeRecipe(title, ingredients) {
    const [r] = await pool.execute(
      `INSERT INTO recipes (user_id, title, total_calories, calorie_source) VALUES (?, ?, 120, 'manual')`,
      [USER_A, title]
    );
    const ids = [];
    for (const ing of ingredients) {
      const [i] = await pool.execute(
        `INSERT INTO recipe_ingredients (recipe_id, inventory_id, ingredient_name, quantity, unit)
         VALUES (?, ?, ?, ?, ?)`,
        [r.insertId, ing.inventoryId || null, ing.name, ing.quantity, ing.unit]
      );
      ids.push(i.insertId);
    }
    return { recipeId: r.insertId, ingredientIds: ids };
  }

  const rBind = await makeRecipe(`P112绑定_${TAG}`, [
    { inventoryId: tomatoBox, name: '番茄', quantity: 1, unit: '盒' }
  ]);
  const rAmb = await makeRecipe(`P112同名_${TAG}`, [
    { name: '番茄', quantity: 3, unit: '个' }
  ]);
  const rUnit = await makeRecipe(`P112单位_${TAG}`, [
    { name: '牛奶', quantity: 200, unit: '毫升' }
  ]);
  const rConv = await makeRecipe(`P112换算_${TAG}`, [
    { name: '大米', quantity: 250, unit: '克' }
  ]);
  const rDup = await makeRecipe(`P112重复_${TAG}`, [
    { name: '鸡蛋', quantity: 2, unit: '个' },
    { name: '鸡蛋', quantity: 3, unit: '个' }
  ]);
  const rGhost = await makeRecipe(`P112失效_${TAG}`, [
    { inventoryId: ghostItem, name: '香菜', quantity: 1, unit: '把' }
  ]);

  // ===== 只挂 recipes 路由，鉴权换成固定 userId =====
  const app = express();
  app.use(express.json());
  app.use((req, _res, next) => { req.userId = USER_A; next(); });
  app.use('/api/recipes', createRecipeRouter({ pool }));
  app.use((err, _req, res, _next) => sendError(res, err));
  const server = await new Promise((resolve) => {
    const s = app.listen(0, '127.0.0.1', () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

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
  async function qty(inventoryId) {
    const [rows] = await pool.execute('SELECT quantity FROM inventory WHERE inventory_id = ?', [inventoryId]);
    return rows.length ? Number(rows[0].quantity) : null;
  }
  async function mealCount(recipeId) {
    const [rows] = await pool.execute(
      'SELECT COUNT(*) AS n FROM meal_records WHERE user_id = ? AND recipe_id = ?', [USER_A, recipeId]);
    return Number(rows[0].n);
  }

  // ===== 1. 绑定优先：同名两条时只扣食谱绑定的那条 =====
  const bindRes = await cook(rBind.recipeId, { idempotencyKey: `p112_${TAG}_bind001` });
  check('同菜谱多条同名时返回 200', bindRes.status === 200, `status=${bindRes.status}`);
  check('扣的是食谱绑定的那条（1 盒 → 4 盒）', (await qty(tomatoBox)) === 4, `当前 ${await qty(tomatoBox)}`);
  check('另一条同名物资（番茄 10 个）分文未动', (await qty(tomatoPcs)) === 10, `当前 ${await qty(tomatoPcs)}`);
  const bindResults = (bindRes.body && bindRes.body.data && bindRes.body.data.results) || [];
  check('扣减明细回传 inventoryId（客户端可对账）',
    bindResults[0] && bindResults[0].inventoryId === tomatoBox, JSON.stringify(bindResults[0] || null));
  check('扣减单位以库存为准（盒）',
    bindResults[0] && bindResults[0].unit === '盒', String(bindResults[0] && bindResults[0].unit));

  // ===== 2. 同名多条 + 名称定位 → 409 让用户选，且什么都不写 =====
  const pcsBefore = await qty(tomatoPcs);
  const boxBefore = await qty(tomatoBox);
  const amb = await cook(rAmb.recipeId, { idempotencyKey: `p112_${TAG}_amb0001` });
  check('同名多条时返回 409 INGREDIENT_AMBIGUOUS',
    amb.status === 409 && amb.body && amb.body.error && amb.body.error.code === 'INGREDIENT_AMBIGUOUS',
    `status=${amb.status} code=${amb.body && amb.body.error && amb.body.error.code}`);
  const ambCandidates = (amb.body && amb.body.error && amb.body.error.ambiguous
    && amb.body.error.ambiguous[0] && amb.body.error.ambiguous[0].candidates) || [];
  check('409 带回全部候选（两条同名物资）', ambCandidates.length === 2, `candidates=${ambCandidates.length}`);
  check('409 时两条同名库存都没变',
    (await qty(tomatoPcs)) === pcsBefore && (await qty(tomatoBox)) === boxBefore);
  check('409 时不写用餐记录', (await mealCount(rAmb.recipeId)) === 0);
  const [lingering] = await pool.execute(
    `SELECT COUNT(*) AS n FROM idempotency_records WHERE user_id = ? AND scope = 'recipe.cook' AND status <> 'completed'`,
    [USER_A]);
  check('409 时幂等占位随事务回滚（没有 processing 残留）', Number(lingering[0].n) === 0,
    `residue=${lingering[0].n}`);

  // ===== 3. 带上用户的选择重发 → 只扣选中的那条，并把绑定固化进食谱 =====
  const picked = await cook(rAmb.recipeId, {
    idempotencyKey: `p112_${TAG}_amb0002`,
    inventoryChoices: { [rAmb.ingredientIds[0]]: tomatoPcs }
  });
  check('带 choices 重发返回 200', picked.status === 200, `status=${picked.status}`);
  check('只扣用户选中的那条（10 个 → 7 个）', (await qty(tomatoPcs)) === 7, `当前 ${await qty(tomatoPcs)}`);
  check('未被选中的同名物资不受影响', (await qty(tomatoBox)) === boxBefore, `当前 ${await qty(tomatoBox)}`);
  const [boundRow] = await pool.execute(
    'SELECT inventory_id FROM recipe_ingredients WHERE id = ?', [rAmb.ingredientIds[0]]);
  check('选择结果固化成食谱绑定（下次不再反问）',
    Number(boundRow[0].inventory_id) === tomatoPcs, `inventory_id=${boundRow[0].inventory_id}`);

  // ===== 4. 老客户端（不带幂等键）同名多条 → 跳过扣减但仍能做完 =====
  const rAmbOld = await makeRecipe(`P112同名老端_${TAG}`, [
    { name: '番茄', quantity: 3, unit: '个' }
  ]);
  const oldClient = await cook(rAmbOld.recipeId, {});
  check('老客户端遇到同名多条仍返回 200（不把安卓端烹饪打挂）',
    oldClient.status === 200, `status=${oldClient.status}`);
  const oldWarnings = (oldClient.body && oldClient.body.data && oldClient.body.data.warnings) || [];
  check('老客户端只跳过扣减并给出同名提示',
    oldWarnings.some((w) => String(w).includes('同名')) && (await qty(tomatoPcs)) === 7,
    JSON.stringify(oldWarnings));
  check('老客户端照样记一条用餐记录', (await mealCount(rAmbOld.recipeId)) === 1);

  // ===== 5. 单位不可换算 → 不扣（老实现会扣 200 盒）=====
  const milkBefore = await qty(milkBox);
  const unitRes = await cook(rUnit.recipeId, { idempotencyKey: `p112_${TAG}_unit001` });
  check('单位不可换算时烹饪本身不报错', unitRes.status === 200, `status=${unitRes.status}`);
  check('不可换算的食材不扣库存（牛奶 1 盒 不变）', (await qty(milkBox)) === milkBefore, `当前 ${await qty(milkBox)}`);
  const unitResults = (unitRes.body && unitRes.body.data && unitRes.body.data.results) || [];
  check('结果里标明 skipped=unit_mismatch',
    unitResults[0] && unitResults[0].skipped === 'unit_mismatch', JSON.stringify(unitResults[0] || null));
  const unitWarnings = (unitRes.body && unitRes.body.data && unitRes.body.data.warnings) || [];
  check('给出可执行的单位提示', unitWarnings.some((w) => String(w).includes('无法换算')), JSON.stringify(unitWarnings));

  // ===== 6. 单位可换算 → 按库存单位扣（500 克 = 0.5 斤）=====
  const convRes = await cook(rConv.recipeId, { idempotencyKey: `p112_${TAG}_conv001` });
  check('可换算单位的烹饪返回 200', convRes.status === 200, `status=${convRes.status}`);
  check('250 克按 0.5 斤扣减（1 斤 → 0.5 斤）', (await qty(riceJin)) === 0.5, `当前 ${await qty(riceJin)}`);
  const convResults = (convRes.body && convRes.body.data && convRes.body.data.results) || [];
  check('换算后的明细以库存单位报账',
    convResults[0] && convResults[0].consumed === 0.5 && convResults[0].unit === '斤' && convResults[0].converted === true,
    JSON.stringify(convResults[0] || null));

  // ===== 7. 同一物资在食谱里出现两次 → 合并扣减（老实现只扣第一条 WHEN）=====
  const dupRes = await cook(rDup.recipeId, { idempotencyKey: `p112_${TAG}_dupl001` });
  check('重复食材的烹饪返回 200', dupRes.status === 200, `status=${dupRes.status}`);
  check('两行各扣一次、合计 5 个（10 个 → 5 个）', (await qty(eggPcs)) === 5, `当前 ${await qty(eggPcs)}`);

  // ===== 8. 绑定失效（物资已删/不在共享范围）→ 明确提示，不误扣同名 =====
  const ghostRes = await cook(rGhost.recipeId, { idempotencyKey: `p112_${TAG}_ghost01` });
  check('绑定失效时烹饪仍可完成', ghostRes.status === 200, `status=${ghostRes.status}`);
  const ghostWarnings = (ghostRes.body && ghostRes.body.data && ghostRes.body.data.warnings) || [];
  check('提示关联物资已不存在', ghostWarnings.some((w) => String(w).includes('已不存在')), JSON.stringify(ghostWarnings));
  check('另一用户的同名物资没有被扣（2 把 不变）', (await qty(ghostItem)) === 2, `当前 ${await qty(ghostItem)}`);

  server.close();

  // ===== 清理 =====
  const recipeIds = [rBind, rAmb, rUnit, rConv, rDup, rGhost, rAmbOld].map((r) => r.recipeId);
  const ph = recipeIds.map(() => '?').join(',');
  await pool.execute(`DELETE FROM recipe_ingredients WHERE recipe_id IN (${ph})`, recipeIds);
  await pool.execute(`DELETE FROM recipes WHERE recipe_id IN (${ph})`, recipeIds);
  await pool.execute('DELETE FROM meal_records WHERE user_id = ?', [USER_A]);
  await pool.execute('DELETE FROM idempotency_records WHERE user_id = ?', [USER_A]);
  await pool.execute('DELETE FROM inventory WHERE user_id IN (?, ?)', [USER_A, USER_B]);
  await pool.execute('DELETE FROM users WHERE id IN (?, ?)', [USER_A, USER_B]);
  await pool.end();

  console.log(`\n通过 ${PASS.length} 失败 ${FAIL.length}`);
  if (FAIL.length) {
    FAIL.forEach((f) => console.log(`  失败项：${f}`));
    process.exit(1);
  }
}

main().catch(async (error) => {
  console.error('验证脚本异常：', error && error.stack);
  try { await pool.end(); } catch (_e) { /* ignore */ }
  process.exit(1);
});
