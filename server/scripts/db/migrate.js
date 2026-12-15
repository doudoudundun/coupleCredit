#!/usr/bin/env node
// 迁移台账运行器（M-3）
//
// 用法（在 server/ 目录、带目标库环境变量）：
//   node scripts/db/migrate.js status                      # 只读，看执行到第几个、有没有漂移
//   node scripts/db/migrate.js baseline --yes              # 存量环境：把现有迁移登记为已执行（不执行 SQL）
//   node scripts/db/migrate.js apply --yes                 # 执行未登记的迁移
//   node scripts/db/migrate.js apply --dry-run             # 只打印将要执行什么
//
// 为什么要有 baseline：生产环境 001~044 早就手工执行过，但台账是空的。
// 直接 apply 会把建表语句再跑一遍（CREATE TABLE IF NOT EXISTS 没事，ALTER 直接报错），
// 所以存量环境的正确姿势是 baseline 一次，之后新增迁移才走 apply。
//
// 安全性：
//   * 写操作（baseline/apply）必须带 --yes，否则只打印计划；
//   * apply 前若台账为空而库里已有业务表 → 拒绝执行并提示先 baseline；
//   * 语句里出现 DROP TABLE / DROP COLUMN / DELETE FROM 等 → 拒绝，除非 --allow-destructive；
//   * 已登记文件的指纹变了（drift）→ 拒绝 apply，先人工确认。
"use strict";

const os = require("os");
const path = require("path");
const mysql = require("mysql2/promise");

const MIGRATIONS_DIR = path.resolve(__dirname, "../../migrations");
const lib = require("../../src/schema-migrations");

function parseArgs(argv) {
  const opts = { command: "status", yes: false, dryRun: false, json: false, allowDestructive: false, dir: null };
  const argvList = argv.slice();
  for (let i = 0; i < argvList.length; i += 1) {
    if (argvList[i] === "--dir") {
      opts.dir = argvList[i + 1];
      if (!opts.dir) throw new Error("--dir 需要一个目录参数");
      argvList.splice(i, 2);
      i -= 1;
    }
  }
  argv = argvList;
  for (const arg of argv) {
    if (arg === "status" || arg === "apply" || arg === "baseline") opts.command = arg;
    else if (arg === "--yes" || arg === "-y") opts.yes = true;
    else if (arg === "--dry-run") opts.dryRun = true;
    else if (arg === "--json") opts.json = true;
    else if (arg === "--allow-destructive") opts.allowDestructive = true;
    else if (arg === "--help" || arg === "-h") opts.help = true;
    else throw new Error(`未知参数：${arg}`);
  }
  return opts;
}

function connectionConfig() {
  if (!process.env.DB_PASSWORD) {
    throw new Error("缺少 DB_PASSWORD。请先导出目标库环境变量（DB_HOST/DB_PORT/DB_USER/DB_PASSWORD/DB_NAME）。");
  }
  return {
    host: process.env.DB_HOST || "127.0.0.1",
    port: Number(process.env.DB_PORT || 3306),
    user: process.env.DB_USER || "couple_app",
    password: process.env.DB_PASSWORD,
    database: process.env.DB_NAME || "couple_credit_private",
    charset: "utf8mb4",
    timezone: "+08:00",
    // 单语句执行：逐条定位失败点，也不允许文件里偷偷拼多条
    multipleStatements: false
  };
}

function targetLabel() {
  return `${process.env.DB_USER || "couple_app"}@${process.env.DB_HOST || "127.0.0.1"}:${process.env.DB_PORT || 3306}/${process.env.DB_NAME || "couple_credit_private"}`;
}

async function tableExists(conn) {
  const [rows] = await conn.query(
    "SELECT 1 AS ok FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ? LIMIT 1",
    [lib.TABLE]
  );
  return rows.length > 0;
}

async function countBusinessTables(conn) {
  const [rows] = await conn.query(
    "SELECT COUNT(*) AS n FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name <> ?",
    [lib.TABLE]
  );
  return Number(rows[0].n);
}

async function readApplied(conn) {
  const [rows] = await conn.query(
    `SELECT version, name, checksum, method, applied_at FROM ${lib.TABLE} ORDER BY version`
  );
  return rows.map((r) => ({ ...r, version: String(r.version) }));
}

let migrationDir = MIGRATIONS_DIR;

function loadFiles() {
  return lib.withChecksums(migrationDir, lib.readMigrationFiles(migrationDir));
}

function printPlan(plan, files, applied) {
  const methodOf = new Map((applied || []).map((r) => [String(r.version), r.method]));
  console.log(`目标库：${targetLabel()}`);
  console.log(`迁移文件：${plan.total} 个，最新 ${plan.latest || "（无）"}`);
  console.log(`台账记录：${plan.appliedCount} 条，最高 ${plan.head || "（空）"}`);
  if (plan.pending.length) {
    console.log(`\n待执行 ${plan.pending.length} 个：`);
    for (const p of plan.pending) console.log(`  + ${p.version}_${p.name}`);
  }
  if (plan.drift.length) {
    console.log(`\n⚠ 漂移 ${plan.drift.length} 个（文件在登记后被改过）：`);
    for (const d of plan.drift) console.log(`  ~ ${d.version}_${d.name}  记录 ${d.recorded.slice(0, 8)}… 实际 ${d.actual.slice(0, 8)}…`);
  }
  if (plan.missing.length) {
    console.log(`\n⚠ 台账有、仓库没有 ${plan.missing.length} 个：`);
    for (const m of plan.missing) console.log(`  ? ${m.version}（method=${m.method || "?"}）`);
  }
  if (plan.upToDate) console.log("\n✅ 台账与文件一致，无需执行。");
  if (methodOf.size && plan.pending.length === 0 && plan.drift.length === 0) {
    const baselined = [...methodOf.values()].filter((m) => m === "baseline").length;
    if (baselined) console.log(`   （其中 ${baselined} 条是 baseline 登记，不是运行器执行的）`);
  }
}

async function cmdStatus(conn) {
  const files = loadFiles();
  const exists = await tableExists(conn);
  const applied = exists ? await readApplied(conn) : [];
  const plan = lib.computePlan(files, applied);
  // 台账缺失或为空时，「空库」和「存量环境」的下一步完全不同，要分开提示。
  const businessTables = await countBusinessTables(conn);
  return { files, applied, plan, trackingAvailable: exists, businessTables };
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  if (opts.help) {
    console.log(require("fs").readFileSync(__filename, "utf8").split("\n").slice(2, 24).join("\n"));
    return 0;
  }

  if (opts.dir) migrationDir = path.resolve(opts.dir);
  const conn = await mysql.createConnection(connectionConfig());
  try {
    if (opts.command === "status") {
      const state = await cmdStatus(conn);
      if (opts.json) {
        console.log(JSON.stringify({
          target: targetLabel(),
          trackingAvailable: state.trackingAvailable,
          ...state.plan,
          drift: state.plan.drift.map((d) => ({ version: d.version, name: d.name })),
          missing: state.plan.missing
        }, null, 2));
      } else {
        if (!state.trackingAvailable) {
          if (state.businessTables > 0) {
            console.log(`⚠ 目标库还没有 ${lib.TABLE} 表，但已有 ${state.businessTables} 张业务表：`);
            console.log("  这是存量环境，先跑 baseline 把现有迁移登记为已执行（不执行 SQL）。\n");
          } else {
            console.log(`⚠ 空库（无 ${lib.TABLE} 表，也没有业务表）：直接跑 apply --yes 会按顺序执行全部迁移。\n`);
          }
        }
        printPlan(state.plan, state.files, state.applied);
      }
      return state.plan.upToDate && state.trackingAvailable ? 0 : 1;
    }

    if (opts.command === "baseline") {
      const state = await cmdStatus(conn);
      if (state.applied.length === 0 && state.businessTables === 0) {
        console.log("✗ 目标库没有业务表，不能 baseline 空库；请用 apply --yes 执行迁移。");
        return 2;
      }
      if (state.plan.drift.length || state.plan.missing.length) {
        console.log("✗ 存在漂移或仓库缺失的已登记版本，拒绝 baseline，以免覆盖台账事实：");
        for (const d of state.plan.drift) console.log(`  漂移 ${d.version}_${d.name}`);
        for (const m of state.plan.missing) console.log(`  仓库缺失 ${m.version}（method=${m.method || "?"}）`);
        return 2;
      }
      if (!state.plan.pending.length) {
        if (state.plan.upToDate) {
          console.log("台账已覆盖全部迁移文件，无需 baseline。");
          return 0;
        }
        console.log("✗ 当前迁移状态不完整，拒绝 baseline。");
        return 2;
      }
      printPlan(state.plan, state.files, state.applied);
      console.log(`\nbaseline 会把上面 ${state.plan.pending.length} 个文件登记为「已执行」，但**不执行任何 SQL**。`);
      console.log("仅当确认目标库的 schema 与这些文件一致时才可以用；登记错了会造成「以为执行过、其实没有」。");
      if (!opts.yes || opts.dryRun) {
        console.log("\n（未写入。确认无误后加 --yes 重跑。）");
        return 1;
      }
      await conn.query(lib.BOOTSTRAP_SQL);
      const actor = `${os.hostname()}/${safeUser()}`;
      let inserted = 0;
      for (const p of state.plan.pending) {
        const file = state.files.find((f) => f.version === p.version);
        await conn.execute(
          `INSERT INTO ${lib.TABLE} (version, name, checksum, method, execution_ms, applied_by)
           VALUES (?, ?, ?, 'baseline', NULL, ?)
           ON DUPLICATE KEY UPDATE checksum = VALUES(checksum), name = VALUES(name)`,
          [p.version, p.name, file.checksum, actor]
        );
        inserted += 1;
      }
      console.log(`\n✅ baseline 完成：登记 ${inserted} 条（method=baseline）。后续新迁移用 apply。`);
      return 0;
    }

    // apply
    const state = await cmdStatus(conn);
    if (state.plan.drift.length) {
      console.log("✗ 存在漂移（文件在登记后被改过），拒绝执行：");
      for (const d of state.plan.drift) console.log(`  ~ ${d.version}_${d.name}`);
      console.log("  请先确认目标库到底执行的是哪一版，再决定补一个修正迁移（推荐）或更新台账。");
      return 2;
    }
    if (state.plan.missing.length) {
      console.log("✗ 台账包含仓库没有的迁移版本，拒绝执行：");
      for (const m of state.plan.missing) console.log(`  ? ${m.version}（method=${m.method || "?"}）`);
      console.log("  请先恢复完整迁移历史，再判断目标库状态。");
      return 2;
    }
    if (!state.trackingAvailable || state.applied.length === 0) {
      if (state.businessTables > 0) {
        console.log(`✗ 目标库已有 ${state.businessTables} 张业务表但没有迁移记录。`);
        console.log("  这看起来是存量环境：先跑 `node scripts/db/migrate.js baseline --yes` 登记现有迁移，");
        console.log("  再跑 apply 执行后续新增的迁移。直接 apply 会把已执行过的 DDL 重放一遍。");
        return 2;
      }
      console.log("空库：将先建台账表，再按顺序执行全部迁移。");
    }
    if (!state.plan.pending.length) {
      printPlan(state.plan, state.files, state.applied);
      return 0;
    }

    // 破坏性语句预检
    const risky = [];
    for (const p of state.plan.pending) {
      const file = state.files.find((f) => f.version === p.version);
      const sql = require("fs").readFileSync(path.join(migrationDir, file.file), "utf8");
      const hits = lib.findDestructiveStatements(sql);
      if (hits.length) risky.push({ version: p.version, hits });
    }
    if (risky.length && !opts.allowDestructive) {
      console.log("✗ 以下迁移含破坏性语句（DROP/TRUNCATE/DELETE），默认拒绝：");
      for (const r of risky) {
        for (const h of r.hits) console.log(`  ${r.version} [${h.kind}] ${h.statement}`);
      }
      console.log("\n确认要执行请加 --allow-destructive（并在执行前做好备份）。");
      return 2;
    }

    printPlan(state.plan, state.files, state.applied);
    if (!opts.yes || opts.dryRun) {
      console.log(`\n（dry-run，未执行。确认后加 --yes 重跑；共 ${state.plan.pending.length} 个迁移。）`);
      return 1;
    }

    await conn.query(lib.BOOTSTRAP_SQL);
    const actor = `${os.hostname()}/${safeUser()}`;
    for (const p of state.plan.pending) {
      const file = state.files.find((f) => f.version === p.version);
      const sql = require("fs").readFileSync(path.join(migrationDir, file.file), "utf8");
      const statements = lib.splitStatements(sql);
      const startedAt = Date.now();
      console.log(`\n→ ${p.version}_${p.name}（${statements.length} 条语句）`);
      let index = 0;
      for (const stmt of statements) {
        index += 1;
        try {
          await conn.query(stmt);
        } catch (err) {
          console.error(`✗ 失败于第 ${index}/${statements.length} 条：${err.code || ""} ${err.message}`);
          console.error(`  语句：${stmt.replace(/\s+/g, " ").slice(0, 200)}`);
          console.error(`  台账未登记 ${p.version}，修好后重跑 apply 会从这条迁移的开头再来一次（SQL 需可重入）。`);
          return 3;
        }
      }
      const executionMs = Date.now() - startedAt;
      await conn.execute(
        `INSERT INTO ${lib.TABLE} (version, name, checksum, method, execution_ms, applied_by)
         VALUES (?, ?, ?, 'applied', ?, ?)
         ON DUPLICATE KEY UPDATE checksum = VALUES(checksum), execution_ms = VALUES(execution_ms)`,
        [p.version, p.name, file.checksum, executionMs, actor]
      );
      console.log(`  ✓ 完成（${executionMs}ms）`);
    }
    console.log(`\n✅ apply 完成：执行 ${state.plan.pending.length} 个迁移。`);
    return 0;
  } finally {
    await conn.end().catch(() => {});
  }
}

function safeUser() {
  try {
    return os.userInfo().username;
  } catch (_err) {
    return "unknown";
  }
}

if (require.main === module) {
  main()
    .then((code) => process.exit(code))
    .catch((err) => {
      console.error("✗", err.message);
      process.exit(1);
    });
}

module.exports = { parseArgs, connectionConfig, cmdStatus, printPlan };
