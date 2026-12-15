// 能力声明契约测试（/api/capabilities，契约版本 v2）
//
// 背景：小程序与 App 共用同一份服务端，但两端对「金额单位」「重绑后旧数据是否回流」
// 这两件事的口径不一致时，只能靠人读文档发现——文档会过期，`capabilities` 不会。
// 这份测试锁住三件事：
//   1) 声明本身就完整（单位四键、归属两列表、已知缺口标记）；
//   2) 声明与实际实现同源（月度聚合响应真的带 unit: "fen"）；
//   3) 声明的空间绑定能力真的被路由用上（不然 App 照着声明传参，服务端却忽略）。
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { CAPABILITIES, CONTRACT_VERSION } = require("../src/capabilities");

const ROOT = path.resolve(__dirname, "..");
const read = (rel) => fs.readFileSync(path.join(ROOT, rel), "utf8");

test("capabilities：契约版本 >= 2，且为纯新增（v1 字段仍在）", () => {
  assert.ok(CONTRACT_VERSION >= 2, "声明金额单位/归属体系后应升到 v2");
  assert.equal(CAPABILITIES.contractVersion, CONTRACT_VERSION);
  // v1 的字段一个都不能少：老客户端可能按 features.*.spaceBinding 判断是否传原空间绑定
  assert.equal(CAPABILITIES.features.goals.spaceBinding.expectedSpaceId, true);
  assert.equal(CAPABILITIES.features.goals.spaceBinding.expectedCycleId, true);
  assert.equal(CAPABILITIES.features.goals.spaceBinding.mismatchErrorCode, "RELATIONSHIP_CHANGED");
  assert.equal(CAPABILITIES.features.habits.spaceBinding.expectedSpaceId, true);
  assert.equal(CAPABILITIES.features.budgets.transactionalRelationshipRecheck, true);
  assert.equal(CAPABILITIES.features.recurringBills.transactionalRelationshipRecheck, true);
});

test("capabilities.moneyUnits：四个口径写死，不许留空或改口径", () => {
  const units = CAPABILITIES.moneyUnits;
  assert.ok(units, "必须声明 moneyUnits");
  assert.equal(units.bills, "yuan", "单条账单是元（DECIMAL(10,2)）");
  assert.equal(units.billsMonthlyStats, "fen", "月度聚合是分（整数）");
  assert.equal(units.goals, "fen", "目标金额是分");
  assert.equal(units.budgets, "yuan", "预算是元");
  // 冻结：运行时不许被路由代码改写
  assert.ok(Object.isFrozen(units));
});

test("capabilities.ownership：两套归属体系都列全，且如实标注重绑复用关系行", () => {
  const own = CAPABILITIES.ownership;
  assert.ok(own, "必须声明 ownership");
  assert.deepEqual([...own.spaceScoped].sort(), ["diary", "goals", "habits", "housework"],
    "space 体系 = 家务/小记/目标/习惯");
  assert.deepEqual(
    [...own.relationshipScoped].sort(),
    ["bills", "budgets", "inventory", "recipes", "recurringBills", "sharedPlans", "todos"],
    "relationship 体系 = 账单/周期账单/物资/食谱/待办/共同计划/预算"
  );
  assert.equal(own.rebindReusesRelationshipId, true,
    "重绑复用同一 relationship_id 是已知缺口，必须如实声明，不能瞒着客户端");
  const notes = CAPABILITIES.notes.join("\n");
  assert.ok(/relationshipScoped/.test(notes), "notes 里要点明该缺口与验收的关系");
});

test("声明与实现同源：月度聚合响应真的带 unit，且与 moneyUnits 一致", () => {
  const billsSrc = read(path.join("src", "routes", "bills.js"));
  const m = /data: \{ scope: reportScope, unit: "([a-z]+)", months: monthsOut \}/.exec(billsSrc);
  assert.ok(m, "monthly-stats 响应必须显式声明单位");
  assert.equal(m[1], CAPABILITIES.moneyUnits.billsMonthlyStats,
    "响应里的单位与 capabilities 声明必须同源，改一处要改两处");
});

test("声明与实现同源：goals / habits 创建确实读取原空间绑定", () => {
  ["goals", "habits"].forEach((mod) => {
    const src = read(path.join("src", "routes", mod + ".js"));
    assert.ok(/parseExpectedSpaceBinding\(body\)/.test(src),
      `${mod} 必须解析 expectedSpaceId/expectedCycleId，否则声明的 spaceBinding 是假的`);
    assert.ok(/assertExpectedSpaceBinding\(expectedSpaceBinding, ctx\)/.test(src),
      `${mod} 必须在事务内比较原空间绑定（失配 409 RELATIONSHIP_CHANGED）`);
  });
});
