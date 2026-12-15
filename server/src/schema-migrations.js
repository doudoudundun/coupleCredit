// 迁移台账的纯逻辑（M-3）：文件解析、指纹、执行计划、破坏性语句识别。
//
// 这一层刻意不碰数据库：所有判断都能用纯函数单测覆盖，CLI（scripts/db/migrate.js）
// 与服务端只读端点（GET /api/schema）共用同一套规则，避免「脚本算的和接口报的不一致」。
"use strict";

const crypto = require("crypto");
const fs = require("fs");
const path = require("path");

/** 台账表名。改名等于迁移全丢，所以写死并被测试锁住。 */
const TABLE = "schema_migrations";

/** 迁移文件命名：NNN_描述.sql（当前仓库 001~045 都是 3 位）。 */
const FILE_PATTERN = /^(\d{3})_([a-z0-9][a-z0-9_]*)\.sql$/;

/**
 * 台账表建表语句。与 migrations/045_schema_migrations.sql 必须一致（测试会比对），
 * 因为存量环境第一次跑运行器时 045 本身还没被执行，得先有表才能登记。
 */
const BOOTSTRAP_SQL = `CREATE TABLE IF NOT EXISTS schema_migrations (
    version      VARCHAR(16)  NOT NULL COMMENT '迁移文件编号（当前为 3 位数字，如 045）',
    name         VARCHAR(120) NOT NULL COMMENT '编号后的描述，取自文件名',
    checksum     CHAR(64)     NOT NULL COMMENT '文件内容 sha256（换行归一化后），用于漂移检测',
    method       ENUM('applied', 'baseline') NOT NULL DEFAULT 'applied'
                 COMMENT 'applied=运行器执行；baseline=存量环境登记为已执行',
    execution_ms INT UNSIGNED NULL DEFAULT NULL COMMENT '执行耗时（baseline 为 NULL）',
    applied_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    applied_by   VARCHAR(96)  NULL DEFAULT NULL COMMENT '执行者摘要 host/user',
    PRIMARY KEY (version),
    KEY idx_schema_migrations_applied_at (applied_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT = '数据库迁移执行记录：服务端只读，写入只走 scripts/db/migrate.js'`;

/**
 * 单语句拆分。MySQL DDL 在隐式提交，必须逐条执行才能定位「第几条挂」。
 * 处理：单/双/反引号字符串（含反斜杠与双写转义）、-- / # 行注释、块注释。
 */
function splitStatements(sql) {
  const out = [];
  let buf = "";
  let quote = null;
  let i = 0;
  const n = sql.length;

  const flush = () => {
    const stmt = buf.trim();
    if (stmt) out.push(stmt);
    buf = "";
  };

  while (i < n) {
    const ch = sql[i];
    const next = sql[i + 1];

    if (quote) {
      buf += ch;
      if (ch === "\\" && quote !== "`") {
        if (next !== undefined) buf += next;
        i += 2;
        continue;
      }
      if (ch === quote) {
        if (next === quote) {
          buf += next;
          i += 2;
          continue;
        }
        quote = null;
      }
      i += 1;
      continue;
    }

    if (ch === "'" || ch === '"' || ch === "`") {
      quote = ch;
      buf += ch;
      i += 1;
      continue;
    }
    // -- 行注释（MySQL 要求 -- 后跟空白，这里宽松处理，迁移文件里不会出现 -- 开头的表达式）
    if (ch === "-" && next === "-") {
      while (i < n && sql[i] !== "\n") i += 1;
      buf += "\n";
      i += 1;
      continue;
    }
    if (ch === "#") {
      while (i < n && sql[i] !== "\n") i += 1;
      buf += "\n";
      i += 1;
      continue;
    }
    if (ch === "/" && next === "*") {
      i += 2;
      while (i < n && !(sql[i] === "*" && sql[i + 1] === "/")) i += 1;
      i += 2;
      buf += " ";
      continue;
    }
    if (ch === ";") {
      flush();
      i += 1;
      continue;
    }
    buf += ch;
    i += 1;
  }
  flush();
  return out;
}

/**
 * 文件指纹：**只看可执行 SQL**。先按语句拆开（顺带剥掉注释、去首尾空白），
 * 再统一换行、去行尾空白后算 sha256。
 *
 * 为什么把注释排除在外：注释改动（补一句「为什么这么改」）不影响目标库结构，
 * 如果算漂移，等于鼓励大家不去补注释——漂移应该只在「真正执行的 SQL 变了」时报警。
 */
function checksum(raw) {
  const normalized = splitStatements(String(raw))
    .join(";\n")
    .replace(/\r\n?/g, "\n")
    .replace(/[ \t]+$/gm, "")
    .trim();
  return crypto.createHash("sha256").update(normalized + "\n", "utf8").digest("hex");
}

/** 解析单个文件名，非法返回 null。 */
function parseFileName(fileName) {
  const m = FILE_PATTERN.exec(fileName);
  if (!m) return null;
  return { version: m[1], name: m[2], file: fileName };
}

/** 读取目录下全部迁移文件，按版本号升序返回；命名非法或版本重复直接抛错。 */
function readMigrationFiles(dir) {
  const names = fs.readdirSync(dir).filter((f) => f.toLowerCase().endsWith(".sql"));
  const bad = names.filter((f) => !parseFileName(f));
  if (bad.length) {
    throw new Error(`迁移文件命名不符合 NNN_描述.sql：${bad.join(", ")}`);
  }
  const files = names.map(parseFileName).sort((a, b) => a.version.localeCompare(b.version));
  const seen = new Map();
  for (const f of files) {
    if (seen.has(f.version)) {
      throw new Error(`迁移版本号重复：${seen.get(f.version)} 与 ${f.file}`);
    }
    seen.set(f.version, f.file);
  }
  return files;
}

/**
 * 破坏性语句识别（默认拒绝执行，需 --allow-destructive 显式放行）。
 * `DROP TEMPORARY TABLE` 不算——它只清理本会话临时表（012 就用了），不影响数据。
 */
function findDestructiveStatements(sql) {
  const hits = [];
  for (const stmt of splitStatements(sql)) {
    const head = stmt.replace(/\s+/g, " ").toUpperCase();
    if (/^DROP\s+TEMPORARY\s+TABLE/.test(head)) continue;
    let kind = null;
    const direct = /^(DROP\s+TABLE|TRUNCATE)(\s+TABLE)?\b/.exec(head);
    if (direct) {
      kind = direct[1].replace(/\s+/g, " ");
    } else if (/^DELETE\s+FROM\b/.test(head)) {
      kind = "DELETE FROM";
    } else if (/^(DROP\s+DATABASE|DROP\s+SCHEMA)\b/.test(head)) {
      kind = "DROP DATABASE";
    } else if (/^ALTER\s+TABLE\b/.test(head) && /\bDROP\s+COLUMN\b/.test(head)) {
      kind = "ALTER TABLE ... DROP COLUMN";
    }
    if (kind) {
      hits.push({ kind, statement: stmt.replace(/\s+/g, " ").slice(0, 160) });
    }
  }
  return hits;
}

/**
 * 对比文件清单与台账行，给出执行计划。
 * @param {Array<{version,name,file}>} files
 * @param {Array<{version,checksum,method}>} applied
 */
function computePlan(files, applied) {
  const byVersion = new Map((applied || []).map((row) => [String(row.version), row]));
  const fileVersions = new Set(files.map((f) => f.version));
  const pending = [];
  const drift = [];
  for (const f of files) {
    const row = byVersion.get(f.version);
    if (!row) {
      pending.push({ version: f.version, name: f.name, file: f.file });
      continue;
    }
    const actual = f.checksum;
    if (row.checksum && actual && String(row.checksum) !== actual) {
      drift.push({ version: f.version, name: f.name, file: f.file, recorded: String(row.checksum), actual });
    }
  }
  const missing = (applied || [])
    .filter((row) => !fileVersions.has(String(row.version)))
    .map((row) => ({ version: String(row.version), method: row.method || null }));

  const appliedVersions = (applied || []).map((r) => String(r.version)).sort();
  return {
    total: files.length,
    latest: files.length ? files[files.length - 1].version : null,
    appliedCount: (applied || []).length,
    head: appliedVersions.length ? appliedVersions[appliedVersions.length - 1] : null,
    pending,
    drift,
    missing,
    // 台账中出现仓库没有的版本通常表示当前检出的迁移历史不完整。
    // 即使所有现存文件都已登记，也不能把这种状态报告为完全同步。
    upToDate: pending.length === 0 && drift.length === 0 && missing.length === 0
  };
}

/** 给文件清单补上指纹，供 computePlan 与 baseline 共用。 */
function withChecksums(dir, files) {
  return files.map((f) => ({ ...f, checksum: checksum(fs.readFileSync(path.join(dir, f.file), "utf8")) }));
}

module.exports = {
  TABLE,
  FILE_PATTERN,
  BOOTSTRAP_SQL,
  splitStatements,
  checksum,
  parseFileName,
  readMigrationFiles,
  findDestructiveStatements,
  computePlan,
  withChecksums
};
