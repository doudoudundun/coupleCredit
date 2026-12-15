// 迁移状态只读端点（M-3）：GET /api/schema
//
// 为什么需要它：capabilities 是静态声明，自己都写了「不作为迁移已部署的证据」。
// 于是「目标环境到底执行到第几个迁移」只能人肉连库比对列。本端点把台账读出来，
// 让小程序 / App / 运维在登录前就能判断，不用给客户端发数据库账号。
//
// 边界：
//   * 只读，永不写台账（写入只走 scripts/db/migrate.js）；
//   * 只暴露版本号、数量、是否有漂移，不暴露 SQL 内容与业务数据；
//   * 台账表不存在（存量环境还没 baseline）时如实返回 trackingAvailable:false，
//     而不是假装「已是最新」——这正是要消除的盲区。
"use strict";

const express = require("express");
const lib = require("../schema-migrations");

const CACHE_MS = 60 * 1000;

/**
 * @param {object} deps
 * @param {{query: Function}} deps.pool mysql2 连接池
 * @param {Array<{version:string,name:string}>} deps.files 仓库内的迁移文件清单（启动时读一次）
 * @param {number} deps.contractVersion 当前契约版本
 */
function createSchemaRouter({ pool, files, contractVersion, migrationFilesError = false }) {
  let cache = null;
  let cachedAt = 0;
  let inflight = null;

  async function readState() {
    if (migrationFilesError) {
      const error = new Error("迁移文件清单不可用");
      error.code = "MIGRATION_FILES_UNAVAILABLE";
      throw error;
    }
    const now = Date.now();
    if (cache && now - cachedAt < CACHE_MS) return cache;
    if (inflight) return inflight;

    inflight = (async () => {
      let applied = [];
      let trackingAvailable = false;
      try {
        const [rows] = await pool.query(
          `SELECT version, name, checksum, method, applied_at FROM ${lib.TABLE} ORDER BY version`
        );
        trackingAvailable = true;
        applied = rows.map((r) => ({ ...r, version: String(r.version) }));
      } catch (err) {
        // ER_NO_SUCH_TABLE：存量环境还没跑过 baseline，属可预期状态，不是服务故障
        if (err && err.code !== "ER_NO_SUCH_TABLE") throw err;
      }
      const plan = lib.computePlan(files, applied);
      const data = {
        contractVersion,
        trackingAvailable,
        migrationTable: lib.TABLE,
        migrationTotal: plan.total,
        migrationApplied: plan.appliedCount,
        head: plan.head,
        latest: plan.latest,
        pending: plan.pending.map((p) => p.version),
        drift: plan.drift.map((d) => d.version),
        missing: plan.missing.map((m) => m.version),
        upToDate: trackingAvailable && plan.upToDate,
        checkedAt: new Date().toISOString(),
        ...(trackingAvailable
          ? {}
          : { hint: "目标库还没有 schema_migrations 表：存量环境用 node scripts/db/migrate.js baseline --yes 登记，空库用 apply --yes 执行全部迁移。" })
      };
      // 缺表是存量环境可恢复状态，不缓存它：baseline/apply 后应立即反映新台账。
      if (trackingAvailable) {
        cache = data;
        cachedAt = Date.now();
      }
      return data;
    })();

    try {
      return await inflight;
    } finally {
      inflight = null;
    }
  }

  const router = express.Router();
  router.get("/schema", async (_req, res) => {
    try {
      res.json({ ok: true, data: await readState() });
    } catch (err) {
      // 无法核对数据库或迁移清单时必须显式失败，避免调用方误认已同步。
      res.status(503).json({
        ok: false,
        error: "SCHEMA_STATUS_UNAVAILABLE",
        message: "迁移台账暂时读不到，请稍后重试或直接连库核对。"
      });
    }
  });
  return router;
}

module.exports = { createSchemaRouter, CACHE_MS };
