/**
 * 孤儿 meal 图片清理的判定逻辑单测（不碰 fs / db）。
 *
 * 这里守的是三条容易被「顺手简化」掉的规则：
 *  - 只认 meal_*.jpg：uploads 里混着头像/账单/库存图，删错就是用户数据丢失；
 *  - 被 meal_records 引用的不删；
 *  - TTL 内的不删（recognize 落盘与 record 落库之间，文件必然是未引用状态）。
 */
const assert = require("node:assert/strict");
const test = require("node:test");

const { selectOrphans, MEAL_IMAGE_NAME } = require("../src/services/mealImageCleanup");

const HOUR = 60 * 60 * 1000;
const NOW = Date.UTC(2026, 9, 26, 0, 0, 0);

function file(name, ageHours, size = 1024) {
  return { name, mtimeMs: NOW - ageHours * HOUR, size };
}

test("未被引用且超过 TTL 的 meal 图可删除", () => {
  const plan = selectOrphans([file("meal_m1abc123def456.jpg", 30)], new Set(), { now: NOW });
  assert.deepEqual(plan.deletable, ["meal_m1abc123def456.jpg"]);
  assert.equal(plan.bytes, 1024);
});

test("被记录引用的图永不删除，哪怕已经很久", () => {
  const name = "meal_m1abc123def456.jpg";
  const plan = selectOrphans([file(name, 24 * 365)], new Set([name]), { now: NOW });
  assert.deepEqual(plan.deletable, []);
  assert.equal(plan.keptReferenced, 1);
});

test("TTL 内的未引用图保留：record 可能还没写入", () => {
  const plan = selectOrphans([file("meal_m1abc123def456.jpg", 1)], new Set(), { now: NOW, ttlMs: 24 * HOUR });
  assert.deepEqual(plan.deletable, []);
  assert.equal(plan.keptFresh, 1);
});

test("非 meal 命名一律不归这里管（头像/账单/库存图）", () => {
  const plan = selectOrphans(
    [file("avatar_abc.jpg", 1000), file("bill_1.png", 1000), file("meal_x.png", 1000), file("meal_.jpg", 1000)],
    new Set(),
    { now: NOW }
  );
  assert.deepEqual(plan.deletable, []);
  assert.equal(plan.skippedNotMeal, 4);
});

test("超过 limit 的部分留到下次，deferred 记账", () => {
  const entries = [
    file("meal_a.jpg", 30),
    file("meal_b.jpg", 30),
    file("meal_c.jpg", 30)
  ];
  const plan = selectOrphans(entries, new Set(), { now: NOW, limit: 2 });
  assert.equal(plan.deletable.length, 2);
  assert.equal(plan.deferred, 1);
});

test("空目录与非法条目不应抛错", () => {
  assert.deepEqual(selectOrphans([], new Set(), { now: NOW }).deletable, []);
  assert.deepEqual(selectOrphans(null, null, { now: NOW }).deletable, []);
  assert.deepEqual(selectOrphans([null, { mtimeMs: 0 }], new Set(), { now: NOW }).deletable, []);
});

test("文件名正则只放行 analyze 落盘的形状", () => {
  assert.ok(MEAL_IMAGE_NAME.test("meal_m1abc123" + "a".repeat(24) + ".jpg"));
  assert.ok(!MEAL_IMAGE_NAME.test("../meal_a.jpg"));
  assert.ok(!MEAL_IMAGE_NAME.test("meal_a.jpg.bak"));
  assert.ok(!MEAL_IMAGE_NAME.test("meal_a.jpeg"));
});
