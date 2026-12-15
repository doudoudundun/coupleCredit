#!/usr/bin/env node
/**
 * 清理孤儿 meal 图片（用户放弃草稿留下的 analyze 落盘图）。
 *
 * 用法：
 *   node scripts/cleanup-orphan-meal-images.js              # 预演：只统计，不删
 *   node scripts/cleanup-orphan-meal-images.js --apply      # 真删
 *   node scripts/cleanup-orphan-meal-images.js --hours=48 --limit=500
 *   node scripts/cleanup-orphan-meal-images.js --uploads=/data/uploads
 *
 * 建议的 cron（每天 4:30，日志追加）：
 *   30 4 * * * cd /opt/couplecredit && /usr/bin/node scripts/cleanup-orphan-meal-images.js --apply >> /var/log/couplecredit-cleanup.log 2>&1
 *
 * 三条安全线（改脚本时别拆）：
 *   1. 默认预演，必须显式 --apply 才删除；
 *   2. 只删 meal_*.jpg 与 mealv_<batch>_<item>.png，其他用户图片不归本任务；
 *   3. 引用表或 items JSON 读不到就整体中止 —— 查不到≠没有引用，此时删就是真删。
 */
const fs = require("fs");
const path = require("path");
const { selectOrphans, DEFAULT_TTL_MS, DEFAULT_LIMIT } = require("../src/services/mealImageCleanup");
const { collectDerivedNames } = require("../src/services/foodVisualContract");

const ROOT = path.resolve(__dirname, "..");
const HOUR_MS = 60 * 60 * 1000;

function parseArgs(argv) {
  const args = { apply: false, ttlHours: DEFAULT_TTL_MS / HOUR_MS, limit: DEFAULT_LIMIT, uploads: null };
  for (const raw of argv) {
    if (raw === "--apply") args.apply = true;
    else if (raw === "--help" || raw === "-h") args.help = true;
    else if (raw.startsWith("--hours=")) args.ttlHours = Number(raw.slice("--hours=".length));
    else if (raw.startsWith("--limit=")) args.limit = Number(raw.slice("--limit=".length));
    else if (raw.startsWith("--uploads=")) args.uploads = raw.slice("--uploads=".length);
    else {
      console.error(`无法识别的参数：${raw}（用 --help 查看用法）`);
      process.exit(2);
    }
  }
  if (!Number.isFinite(args.ttlHours) || args.ttlHours < 0) {
    console.error("--hours 需为非负数");
    process.exit(2);
  }
  if (!Number.isFinite(args.limit) || args.limit < 0) {
    console.error("--limit 需为非负数");
    process.exit(2);
  }
  return args;
}

/** cron 不继承 pm2 的环境变量：DB_PASSWORD 缺失时退回读 server/.env（存在才读，不覆盖已有变量） */
function loadEnvFile() {
  if (process.env.DB_PASSWORD) return null;
  const file = path.resolve(ROOT, ".env");
  if (!fs.existsSync(file)) return null;
  for (const line of fs.readFileSync(file, "utf8").split("\n")) {
    const matched = line.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*?)\s*$/);
    if (!matched || process.env[matched[1]] !== undefined) continue;
    process.env[matched[1]] = matched[2].replace(/^["']|["']$/g, "");
  }
  return file;
}

async function listFiles(dir) {
  const names = await fs.promises.readdir(dir);
  const entries = [];
  for (const name of names) {
    const stat = await fs.promises.stat(path.join(dir, name)).catch(() => null);
    if (!stat || !stat.isFile()) continue;
    entries.push({ name, mtimeMs: stat.mtimeMs, size: stat.size });
  }
  return entries;
}

async function loadReferencedNames() {
  const mysql = require("mysql2/promise");
  const pool = mysql.createPool({
    host: process.env.DB_HOST || "127.0.0.1",
    port: Number(process.env.DB_PORT || 3306),
    database: process.env.DB_NAME || "couple_credit_private",
    user: process.env.DB_USER || "couple_app",
    password: process.env.DB_PASSWORD,
    connectionLimit: 2
  });
  try {
    const [rows] = await pool.query(
      "SELECT image_url, items FROM meal_records WHERE image_url LIKE '/uploads/meal_%' OR items LIKE '%mealv_%'"
    );
    const names = new Set();
    for (const row of rows) {
      const imageUrl = String(row.image_url || "");
      if (imageUrl.startsWith("/uploads/")) names.add(imageUrl.slice("/uploads/".length));
      if (row.items && String(row.items).includes("mealv_")) {
        let items;
        try {
          items = typeof row.items === "string" ? JSON.parse(row.items) : row.items;
        } catch (error) {
          throw new Error(`记录中的 items 无法解析，已中止派生图清理: ${error.message}`);
        }
        collectDerivedNames(items, names);
      }
    }
    return names;
  } finally {
    await pool.end().catch(() => {});
  }
}

function formatBytes(bytes) {
  if (bytes < 1024) return `${bytes}B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)}KB`;
  return `${(bytes / 1024 / 1024).toFixed(2)}MB`;
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help) {
    console.log("用法: node scripts/cleanup-orphan-meal-images.js [--apply] [--hours=24] [--limit=200] [--uploads=PATH]");
    return 0;
  }

  const uploadsDir = args.uploads ? path.resolve(args.uploads) : path.resolve(ROOT, "uploads");
  if (!fs.existsSync(uploadsDir)) {
    console.log(`uploads 目录不存在，跳过：${uploadsDir}`);
    return 0;
  }

  const envFile = loadEnvFile();
  if (!process.env.DB_PASSWORD) {
    console.error("缺少 DB_PASSWORD：请设置环境变量，或在 server/.env 里配置");
    return 1;
  }

  const entries = await listFiles(uploadsDir);
  let referenced;
  try {
    referenced = await loadReferencedNames();
  } catch (error) {
    // 查不到引用就绝不能删：此时「未引用」可能只是查询失败
    console.error(`读取 meal_records 失败，已中止（未删除任何文件）：${error.message}`);
    return 1;
  }

  const plan = selectOrphans(entries, referenced, {
    ttlMs: args.ttlHours * HOUR_MS,
    limit: args.limit
  });

  console.log(
    [
      `目录：${uploadsDir}${envFile ? `（环境取自 ${envFile}）` : ""}`,
      `共 ${entries.length} 个文件 · 被引用 ${plan.keptReferenced} · ${args.ttlHours}h 内 ${plan.keptFresh}` +
        ` · 非 meal 图 ${plan.skippedNotMeal} · 超上限延后 ${plan.deferred}`,
      `${args.apply ? "删除" : "可删除"} ${plan.deletable.length} 个（${formatBytes(plan.bytes)}）`
    ].join("\n")
  );

  if (!plan.deletable.length) return 0;
  if (!args.apply) {
    for (const name of plan.deletable) console.log(`  (预演) ${name}`);
    console.log("加 --apply 才会真正删除。");
    return 0;
  }

  let removed = 0;
  let failed = 0;
  for (const name of plan.deletable) {
    try {
      await fs.promises.unlink(path.join(uploadsDir, name));
      removed += 1;
      console.log(`  removed ${name}`);
    } catch (error) {
      if (error.code === "ENOENT") {
        // 上一轮已经删掉（或用户手动清了），不算失败
        continue;
      }
      failed += 1;
      console.error(`  FAILED ${name}: ${error.message}`);
    }
  }
  console.log(`完成：删除 ${removed} 个${failed ? `，失败 ${failed} 个` : ""}`);
  return failed ? 1 : 0;
}

main()
  .then((code) => process.exit(code))
  .catch((error) => {
    console.error(`清理失败：${error && error.stack ? error.stack : error}`);
    process.exit(1);
  });
