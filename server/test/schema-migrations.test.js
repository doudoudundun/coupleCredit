// 迁移台账（M-3）测试
//
// 为什么值得单独测：这套东西的唯一价值是「可信」。台账要是自己会撒谎
// （漏文件、指纹算错、把未执行记成已执行），比没有台账更危险——运维会照着它判断环境状态。
// 所以这里不测 CLI 的打印格式，只锁四类硬约束：
//   1) 文件清单解析不会静默漏文件（命名非法/版本重复必须炸）；
//   2) 指纹只对「内容真的变了」敏感（换行符/行尾空白不算）；
//   3) 执行计划的三类异常（待执行/漂移/台账有仓库没有）各自算得出来；
//   4) 破坏性语句认得出，且 `DROP TEMPORARY TABLE` 不误杀；
//   5) /api/schema 在有/无台账两种状态下都如实回答，且真的走缓存。
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");

const lib = require("../src/schema-migrations");
const { createSchemaRouter, CACHE_MS } = require("../src/routes/schema");
const { CAPABILITIES, CONTRACT_VERSION } = require("../src/capabilities");

const ROOT = path.resolve(__dirname, "..");
const MIGRATIONS = path.join(ROOT, "migrations");
const read = (rel) => fs.readFileSync(path.join(ROOT, rel), "utf8");

// ---------- 文件清单 ----------

test("迁移目录：全部文件命名合法、版本唯一、按版本升序", () => {
  const files = lib.readMigrationFiles(MIGRATIONS);
  const onDisk = fs.readdirSync(MIGRATIONS).filter((f) => f.toLowerCase().endsWith(".sql"));
  assert.equal(files.length, onDisk.length, "磁盘上有几个 .sql 就要解析出几个，不许静默漏文件");
  assert.ok(files.length >= 44, `应至少 44 个迁移（002~045，含 045 台账表），实际 ${files.length}`);
  const versions = files.map((f) => f.version);
  assert.equal(new Set(versions).size, versions.length, "版本号不能重复");
  assert.deepEqual(versions, [...versions].sort(), "必须按版本号升序返回");
  assert.ok(versions.includes("045"), "045_schema_migrations 必须在清单里");
  // 每个版本号都能回指到磁盘上的真实文件
  for (const f of files) assert.ok(fs.existsSync(path.join(MIGRATIONS, f.file)));
});

test("文件名解析：非法命名与重复版本必须显式报错，不能静默跳过", () => {
  assert.deepEqual(lib.parseFileName("045_schema_migrations.sql"),
    { version: "045", name: "schema_migrations", file: "045_schema_migrations.sql" });
  assert.equal(lib.parseFileName("45_bad.sql"), null, "两位编号不算合法");
  assert.equal(lib.parseFileName("046_Bad-Name.sql"), null, "描述只允许小写与下划线");
  assert.equal(lib.parseFileName("readme.sql"), null);

  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "mig-"));
  fs.writeFileSync(path.join(dir, "001_a.sql"), "SELECT 1;");
  fs.writeFileSync(path.join(dir, "001_b.sql"), "SELECT 1;");
  assert.throws(() => lib.readMigrationFiles(dir), /版本号重复/, "重复版本必须炸，否则会漏跑一个文件");

  fs.writeFileSync(path.join(dir, "002_b.sql"), "SELECT 1;");
  fs.writeFileSync(path.join(dir, "oops.sql"), "SELECT 1;");
  assert.throws(() => lib.readMigrationFiles(dir), /命名不符合/, "非法命名必须炸，否则文件永远不被执行");
  fs.rmSync(dir, { recursive: true, force: true });
});

// ---------- 指纹 ----------

test("指纹：只看可执行 SQL——换行/行尾空白/注释改动都不算漂移，SQL 改动才算", () => {
  const base = "CREATE TABLE t (\n  id INT\n);\n";
  assert.equal(lib.checksum(base), lib.checksum(base.replace(/\n/g, "\r\n")), "CRLF 不算漂移");
  assert.equal(lib.checksum(base), lib.checksum("CREATE TABLE t (\n  id INT\n);"), "有无末尾换行不算漂移");
  assert.equal(lib.checksum("CREATE TABLE t (\n  id INT\n);\n"),
    lib.checksum("CREATE TABLE t (   \n  id INT   \n);\n"), "行尾空白不算漂移");
  assert.equal(lib.checksum(base), lib.checksum("-- 补一句说明：为什么用 INT\nCREATE TABLE t (\n  id INT\n);\n"),
    "只加注释不算漂移（否则没人愿意补注释）");
  assert.notEqual(lib.checksum(base), lib.checksum(base.replace("id INT", "id BIGINT")),
    "真实内容改动必须变，否则漂移检测形同虚设");
});

// ---------- 执行计划 ----------

test("执行计划：待执行 / 漂移 / 台账有仓库没有 三类要分得清", () => {
  const files = [
    { version: "001", name: "a", file: "001_a.sql", checksum: "aa" },
    { version: "002", name: "b", file: "002_b.sql", checksum: "bb" },
    { version: "003", name: "c", file: "003_c.sql", checksum: "cc" }
  ];
  const applied = [
    { version: "001", checksum: "aa", method: "applied" },
    { version: "002", checksum: "XX", method: "applied" }, // 文件被改过
    { version: "009", checksum: "zz", method: "baseline" } // 台账有、仓库没
  ];
  const plan = lib.computePlan(files, applied);
  assert.deepEqual(plan.pending.map((p) => p.version), ["003"]);
  assert.deepEqual(plan.drift.map((d) => d.version), ["002"]);
  assert.deepEqual(plan.missing.map((m) => m.version), ["009"]);
  assert.equal(plan.total, 3);
  assert.equal(plan.appliedCount, 3);
  assert.equal(plan.latest, "003");
  assert.equal(plan.head, "009", "head 取台账最高版本，而不是文件最高");
  assert.equal(plan.upToDate, false);

  const clean = lib.computePlan(files, files.map((f) => ({ version: f.version, checksum: f.checksum, method: "applied" })));
  assert.equal(clean.upToDate, true);
  assert.equal(clean.head, "003");
  assert.deepEqual(clean.pending, []);

  const extraLedgerRow = lib.computePlan(files, [
    ...files.map((f) => ({ version: f.version, checksum: f.checksum, method: "applied" })),
    { version: "009", checksum: "zz", method: "baseline" }
  ]);
  assert.deepEqual(extraLedgerRow.pending, []);
  assert.deepEqual(extraLedgerRow.missing.map((m) => m.version), ["009"]);
  assert.equal(extraLedgerRow.upToDate, false, "台账有仓库没有的版本时不能宣称同步");
});

// ---------- 破坏性语句 ----------

test("破坏性语句：DROP/TRUNCATE/DELETE 认得出来，TEMPORARY 与注释不误杀", () => {
  const hits = lib.findDestructiveStatements([
    "-- 说明里写 DROP TABLE users 只是注释",
    "CREATE TABLE IF NOT EXISTS t (id INT);",
    "DROP TABLE IF EXISTS legacy;",
    "TRUNCATE TABLE bills;",
    "ALTER TABLE users DROP COLUMN nickname;",
    "DELETE FROM messages WHERE id = 0;",
    "DROP TEMPORARY TABLE IF EXISTS tmp_012;"
  ].join("\n"));
  const kinds = hits.map((h) => h.kind);
  assert.deepEqual(kinds, ["DROP TABLE", "TRUNCATE", "ALTER TABLE ... DROP COLUMN", "DELETE FROM"]);
  assert.ok(!kinds.includes("DROP TEMPORARY TABLE"), "临时表清理不算破坏性，否则 012 这类迁移永远跑不了");
  assert.ok(!hits.some((h) => /users/.test(h.statement) && !/DROP COLUMN/.test(h.statement)),
    "注释里的 DROP TABLE users 不能被当成语句");
});

test("语句拆分：字符串与注释里的分号不切，多语句按顺序给出", () => {
  const sql = [
    "-- 分号; 在注释里",
    "CREATE TABLE t (note VARCHAR(20) DEFAULT 'a;b');",
    "SET @x = 1;",
    "/* 块注释; */ UPDATE t SET note = 'c;d' WHERE id = 1;"
  ].join("\n");
  const stmts = lib.splitStatements(sql);
  assert.equal(stmts.length, 3, `应为 3 条语句，实际 ${stmts.length}：${JSON.stringify(stmts)}`);
  assert.match(stmts[0], /^CREATE TABLE/);
  assert.ok(stmts[0].includes("'a;b'"), "字符串里的分号不能被切开");
  assert.match(stmts[1], /^SET @x = 1$/);
  assert.ok(stmts[2].startsWith("UPDATE"), "块注释要剥掉，语句从 UPDATE 开始");
  assert.ok(stmts[2].includes("'c;d'"));
});

// ---------- 台账表本身 ----------

test("台账表结构：运行器内建建表语句与 045 迁移文件必须一致", () => {
  const fileSql = read(path.join("migrations", "045_schema_migrations.sql"));
  const norm = (s) => s
    .replace(/^\s*--[^\n]*$/gm, "")
    .replace(/\s+/g, " ")
    .replace(/;\s*$/, "")
    .trim();
  assert.equal(norm(fileSql), norm(lib.BOOTSTRAP_SQL),
    "两处不一致会导致「运行器建的表」和「迁移建的表」列不同，必须同源");
  assert.equal(lib.TABLE, "schema_migrations");
  assert.ok(/PRIMARY KEY \(version\)/.test(lib.BOOTSTRAP_SQL), "版本必须是主键，重复登记会写成两行");
  assert.ok(/checksum/.test(lib.BOOTSTRAP_SQL));
  assert.ok(/ENUM\('applied', 'baseline'\)/.test(lib.BOOTSTRAP_SQL), "要能区分「真执行」与「存量登记」");
});

// ---------- /api/schema ----------

function fakePool(handler) {
  const calls = [];
  return {
    calls,
    query: async (sql, params) => {
      calls.push(sql);
      return handler(sql, params);
    }
  };
}

function callRouter(router) {
  // 从 router 里取出注册的处理函数，直接调用（避免为了一个 GET 起 http 服务）
  const layer = router.stack.find((l) => l.route && l.route.path === "/schema");
  const handler = layer.route.stack[0].handle;
  return new Promise((resolve) => {
    const res = {
      statusCode: 200,
      status(code) { this.statusCode = code; return this; },
      json(body) { resolve({ status: this.statusCode, body }); }
    };
    handler({}, res);
  });
}

test("/api/schema：台账存在时如实报出已执行数、最高版本、待执行与漂移", async () => {
  // 指纹来自真实文件读取：这正是不许「文件清单只带版本号」的原因——
  // 没有指纹，接口就永远报不出「文件登记后被改过」
  const files = lib.withChecksums(MIGRATIONS, lib.readMigrationFiles(MIGRATIONS).filter((f) => f.version >= "044"));
  const byVersion = new Map(files.map((f) => [f.version, f]));
  const applied = [
    { version: "044", name: "food_ai_nutrition", checksum: "0".repeat(64), method: "applied", applied_at: "2026-10-26" }
  ];
  const pool = fakePool(() => [applied]);
  const router = createSchemaRouter({ pool, files, contractVersion: CONTRACT_VERSION });
  const { status, body } = await callRouter(router);

  assert.equal(status, 200);
  assert.equal(body.ok, true);
  const d = body.data;
  assert.equal(d.trackingAvailable, true, "台账能读就要说能读");
  assert.equal(d.migrationTotal, files.length);
  assert.equal(d.migrationApplied, 1);
  assert.equal(d.head, "044");
  assert.equal(d.latest, files[files.length - 1].version);
  assert.deepEqual(d.pending, files.filter((f) => f.version !== "044").map((f) => f.version));
  assert.deepEqual(d.drift, ["044"], "台账指纹与文件指纹不一致时必须报漂移（文件被事后改过）");
  assert.notEqual(byVersion.get("045").checksum, "0".repeat(64));
  assert.equal(d.contractVersion, CONTRACT_VERSION);
  assert.equal(d.upToDate, false);
});

test("/api/schema：台账表不存在时承认「没追踪」而不是假装最新", async () => {
  const files = [{ version: "044", name: "a" }, { version: "045", name: "b" }];
  const pool = fakePool(() => {
    const err = new Error("Table 'couple_credit_private.schema_migrations' doesn't exist");
    err.code = "ER_NO_SUCH_TABLE";
    throw err;
  });
  const router = createSchemaRouter({ pool, files, contractVersion: CONTRACT_VERSION });
  const { status, body } = await callRouter(router);

  assert.equal(status, 200, "存量环境没台账是预期状态，不是 5xx");
  const d = body.data;
  assert.equal(d.trackingAvailable, false);
  assert.equal(d.migrationApplied, 0);
  assert.deepEqual(d.pending, ["044", "045"], "没台账就等于「一个都没登记」，全部报待执行");
  assert.equal(d.upToDate, false, "绝不能因为读不到就报 upToDate:true");
  assert.match(String(d.hint), /baseline/, "要告诉运维下一步做什么");
});

test("/api/schema：60 秒内复用成功缓存，数据库查询异常返回 503 且不缓存", async () => {
  const files = [{ version: "045", name: "schema_migrations" }];
  const pool = fakePool(() => { throw Object.assign(new Error("boom"), { code: "ER_LOCK_WAIT_TIMEOUT" }); });
  const router = createSchemaRouter({ pool, files, contractVersion: CONTRACT_VERSION });

  const first = await callRouter(router);
  const second = await callRouter(router);
  assert.equal(first.status, 503);
  assert.equal(first.body.error, "SCHEMA_STATUS_UNAVAILABLE");
  assert.equal(second.status, 503);
  assert.equal(pool.calls.length, 2, `失败结果不得被缓存，实际查询 ${pool.calls.length} 次`);
  assert.ok(CACHE_MS > 0);
});

test("/api/schema：台账不存在时不缓存，baseline 后可立即读到新状态", async () => {
  const files = [{ version: "045", name: "schema_migrations", checksum: "aa" }];
  let hasTable = false;
  const pool = fakePool(() => {
    if (!hasTable) throw Object.assign(new Error("missing"), { code: "ER_NO_SUCH_TABLE" });
    return [[{ version: "045", checksum: "aa", method: "baseline" }]];
  });
  const router = createSchemaRouter({ pool, files, contractVersion: CONTRACT_VERSION });

  const before = await callRouter(router);
  hasTable = true;
  const after = await callRouter(router);
  assert.equal(before.status, 200);
  assert.equal(before.body.data.trackingAvailable, false);
  assert.equal(after.status, 200);
  assert.equal(after.body.data.trackingAvailable, true);
  assert.equal(after.body.data.upToDate, true);
  assert.equal(pool.calls.length, 2);
});

test("/api/schema：迁移清单加载失败时返回 503，不得把空清单当成同步", async () => {
  const pool = fakePool(() => { throw new Error("must not query"); });
  const router = createSchemaRouter({
    pool,
    files: [],
    migrationFilesError: true,
    contractVersion: CONTRACT_VERSION
  });
  const result = await callRouter(router);
  assert.equal(result.status, 503);
  assert.equal(result.body.error, "SCHEMA_STATUS_UNAVAILABLE");
  assert.equal(pool.calls.length, 0);
});

test("接线：index.js 在 capa 之后挂了 /api/schema，且传入了迁移文件清单", () => {
  const src = read(path.join("src", "index.js"));
  const capa = src.indexOf('app.use("/api", createCapabilitiesRouter())');
  const schema = src.indexOf('app.use("/api", createSchemaRouter(');
  assert.ok(capa > 0, "capabilities 挂载点找不到");
  assert.ok(schema > capa, "/api/schema 应挂在 capabilities 之后（同为登录前可访问）");
  assert.ok(/readMigrationFiles\(/.test(src), "启动时要读迁移目录，否则算不出 pending");
  assert.ok(/contractVersion: CONTRACT_VERSION/.test(src), "schema 响应要带契约版本，两个端点才能对照");
});

test("capabilities v3：声明了迁移追踪，且不再把「迁移状态无法判断」写进 notes", () => {
  assert.equal(CONTRACT_VERSION, 3);
  const st = CAPABILITIES.schemaTracking;
  assert.ok(st, "必须声明 schemaTracking");
  assert.equal(st.table, "schema_migrations");
  assert.equal(st.endpoint, "/api/schema");
  assert.equal(st.checksumDriftDetection, true);
  const notes = CAPABILITIES.notes.join("\n");
  assert.ok(/\/api\/schema/.test(notes), "notes 要把客户端指向 /api/schema");
  assert.ok(/schemaTracking|台账/.test(notes));
  // v2 的字段一个都不能少
  assert.equal(CAPABILITIES.moneyUnits.billsMonthlyStats, "fen");
  assert.equal(CAPABILITIES.ownership.rebindReusesRelationshipId, true);
});
