// Static migration regression: no database is contacted or modified.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const migrations = require('../src/schema-migrations');

const FILE = path.join(__dirname, '../migrations/044_food_ai_nutrition.sql');
const FILE_SHA256 = '725e4a5e53e22268f089d287d00c7f674a0cbbfda8bda1ea859fa0d75bd4f31a';
const CANONICAL_CHECKSUM = '7524c906ddce7a8cb0a3d200d007aa24e32d0594c28b4f042f90255045a2cbe6';
const OLD_ID_CHECKSUM = '9273a8dd2f7acde53adf2146bf4ffc7550f069410d02adb79d558a86f2348ad5';
const OLD_DDL_SHA256 = 'd384021b00de67987b18b443b090957948346817f9c0d2e07fa8f5062ac7c058';
const OLD_ASSIGNMENTS_SHA256 = 'a548b816ba80df14a80a93ededee9e8c507ac03c881cd4034c48aa9d924fe214';
const sha = (value) => crypto.createHash('sha256').update(value).digest('hex');

function parse() {
  const statements = migrations.splitStatements(fs.readFileSync(FILE, 'utf8'));
  assert.equal(statements.length, 85);
  assert.match(statements[0], /^ALTER\s+TABLE\s+ingredient_nutrition\b/i);
  assert.match(statements[1], /^ALTER\s+TABLE\s+meal_records\b/i);
  assert.equal(sha(statements.slice(0, 2).join(';\n')), OLD_DDL_SHA256, '表结构语句不得变化');
  const updates = statements.slice(2).map((statement) => {
    // Only exact name predicates are accepted; no numeric ID, OR, or wider WHERE.
    const match = /^UPDATE\s+ingredient_nutrition\s+SET\s+([\s\S]+?)\s+WHERE\s+name\s*=\s*'([^']+)'\s*$/i.exec(statement);
    assert.ok(match, `回填必须按单个名称匹配: ${statement}`);
    const values = {};
    // Commas within quoted aliases are part of one SQL value.
    const assignments = match[1].split(/,(?=(?:[^']*'[^']*')*[^']*$)/);
    for (const assignment of assignments) {
      const part = /^\s*([a-z][a-z0-9_]*)\s*=\s*(?:'([^']*)'|(-?\d+(?:\.\d+)?))\s*$/i.exec(assignment);
      assert.ok(part, `无法核验赋值: ${assignment}`);
      assert.equal(Object.hasOwn(values, part[1]), false, `重复赋值: ${part[1]}`);
      values[part[1]] = part[2] === undefined ? Number(part[3]) : part[2];
    }
    return { name: match[2], assignments: match[1], values };
  });
  assert.equal(updates.length, 83);
  assert.equal(new Set(updates.map((row) => row.name)).size, 83, '名称不能重复覆盖');
  assert.equal(sha(updates.map((row) => row.assignments).join('\n')), OLD_ASSIGNMENTS_SHA256,
    '原营养列赋值和顺序不得变化');
  return updates;
}

test('044 原始文件与已验证生产规范完全一致；迁移工具识别旧指纹漂移', () => {
  const bytes = fs.readFileSync(FILE);
  assert.equal(sha(bytes), FILE_SHA256, '保留生产规范的原始字节与注释');
  const checksum = migrations.checksum(bytes.toString('utf8'));
  assert.equal(checksum, CANONICAL_CHECKSUM, '运行器使用拆分后 SQL 的指纹，不是文件字节哈希');
  const file = [{ version: '044', name: 'food_ai_nutrition', file: path.basename(FILE), checksum }];
  assert.deepEqual(migrations.computePlan(file, [{ version: '044', checksum: CANONICAL_CHECKSUM }]).drift, []);
  assert.deepEqual(migrations.computePlan(file, [{ version: '044', checksum: OLD_ID_CHECKSUM }]).drift.map((d) => d.version), ['044']);
});

test('044 全部回填只按准确名称定位，原 DDL 和营养赋值不变', () => {
  const byName = new Map(parse().map((item) => [item.name, item.values]));
  assert.deepEqual(byName.get('鸡蛋'), { calories_per_100g: 144, protein_per_100g: 13.3,
    fat_per_100g: 8.8, carb_per_100g: 2.8, sodium_mg_per_100g: 131,
    grams_per_unit: 50, aliases: '鸡蛋,土鸡蛋,egg' });
  assert.deepEqual(byName.get('盐'), { calories_per_100g: 0, protein_per_100g: 0,
    fat_per_100g: 0, carb_per_100g: 0, sodium_mg_per_100g: 38758, aliases: '食盐,精盐' });
  assert.deepEqual(byName.get('西红柿'), { calories_per_100g: 19, protein_per_100g: 0.9,
    fat_per_100g: 0.2, carb_per_100g: 4, fiber_per_100g: 0.5 });
  assert.deepEqual(byName.get('番茄'), { calories_per_100g: 19, protein_per_100g: 0.9,
    fat_per_100g: 0.2, carb_per_100g: 4, grams_per_unit: 150, aliases: '西红柿,tomato' });
});

test('内存模拟重排 ID：盐不再误拿番茄营养，未命中名称保持原样', () => {
  const rows = [
    { id: 58, name: '鸡蛋', calories_per_100g: null },
    { id: 59, name: '盐', calories_per_100g: null },
    { id: 1, name: '西红柿', calories_per_100g: null },
    { id: 38, name: '其他食物', calories_per_100g: null }
  ];
  for (const update of parse()) {
    for (const row of rows) if (row.name === update.name) Object.assign(row, update.values);
  }
  assert.equal(rows[0].calories_per_100g, 144);
  assert.equal(rows[1].calories_per_100g, 0);
  assert.equal(rows[1].sodium_mg_per_100g, 38758);
  assert.equal(rows[2].calories_per_100g, 19);
  assert.equal(rows[3].calories_per_100g, null);
});
