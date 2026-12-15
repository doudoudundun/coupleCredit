// 账单 / 物资图片的受限读取端点（M-4）：GET /api/media/:module/:id/:kind/:index?st=...
//
// 存在的理由：这几张图一直挂在 `/uploads` 下公开可访问（文件名随机，属「不可猜」而非
// 「有鉴权」）。本端点把「谁能看」变成每次读都查库判断：
//   * 私人行（relationship_id IS NULL）：只有本人；
//   * 关系行：查看者当前必须属于同一段关系（解绑后自然失效，不需要额外清理）。
//
// 鉴权方式：
//   A. `?st=` 短时效签名（`<image src>` 带不了请求头，这是唯一可行的方式）；
//   B. `Authorization: Bearer` 会话（给能给图片加头的客户端，如 App 端 Glide）。
// 只校验签名不够——签名只说明「服务端曾把这一行授权给这个查看者」，
// 用户解绑/换号后再用旧链接，仍要靠 A/B 之后的 ACL 复查挡住。
//
// 响应用 Cache-Control: private 且短缓存：图片不可被 CDN/中间层公共缓存。
"use strict";

const express = require("express");
const fs = require("fs");
const path = require("path");

const { ApiError } = require("../errors");
const { parseImageList } = require("../utils/imageList");
const { MODULES, verifyMediaRef, uploadedAbsolutePath } = require("../utils/mediaRef");

const CONTENT_TYPES = {
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".png": "image/png",
  ".webp": "image/webp",
  ".gif": "image/gif",
  ".heic": "image/heic"
};

function notFound() {
  // 统一 404：不区分「没这张图 / 没权限 / 参数非法」，避免被用来探测 id 是否存在
  return new ApiError(404, "MEDIA_NOT_FOUND", "图片不存在");
}

/**
 * @param {object} deps
 * @param {{execute: Function}} deps.pool
 * @param {object} deps.config 需要 jwtSecret / publicBaseUrl
 * @param {string} deps.uploadsRoot 上传目录绝对路径
 * @param {(req: object) => Promise<number|null>} [deps.resolveViewer] 可选：从 Bearer 解析查看者
 */
function createMediaRouter({ pool, config, uploadsRoot, resolveViewer }) {
  const router = express.Router();
  const root = path.resolve(uploadsRoot);

  router.get("/:module/:id/:kind/:index", async (req, res, next) => {
    try {
      const module = String(req.params.module || "");
      const meta = MODULES[module];
      if (!meta) throw notFound();
      const kind = String(req.params.kind || "");
      if (meta.kinds.indexOf(kind) < 0) throw notFound();

      const id = Number(req.params.id);
      const index = Number(req.params.index);
      if (!Number.isSafeInteger(id) || id < 1) throw notFound();
      if (!Number.isSafeInteger(index) || index < 0) throw notFound();

      // 1) 先认签名；签名无效再尝试会话，两者都没有就是 401
      const signed = verifyMediaRef({ secret: config.jwtSecret, module, id, token: req.query.st });
      let viewerId = signed ? signed.viewerId : null;
      if (!viewerId && typeof resolveViewer === "function") {
        try {
          viewerId = await resolveViewer(req);
        } catch (_err) {
          viewerId = null;
        }
      }
      if (!viewerId) throw new ApiError(401, "UNAUTHORIZED", "图片读取需要有效签名或登录会话");

      // 2) 每次读都复核归属（签名不代替授权）。绑定以 couple_relationships 为准，
      // users.relationship_id 并不随正常绑定更新；不用缓存，解绑后下一次读取即拒绝。
      const [rows] = await pool.execute(
        `SELECT t.${meta.idColumn} AS id, t.user_id AS userId, t.relationship_id AS relationshipId,
                t.${kind} AS images, r.relationship_id AS viewerRelationshipId
           FROM ${meta.table} t
           LEFT JOIN couple_relationships r
             ON r.relationship_id = t.relationship_id AND r.status = 'active'
            AND (r.user_id_1 = ? OR r.user_id_2 = ?)
          WHERE t.${meta.idColumn} = ?
          LIMIT 1`,
        [viewerId, viewerId, id]
      );
      const row = rows[0];
      if (!row) throw notFound();

      const ownerOk = row.relationshipId === null || row.relationshipId === undefined
        ? Number(row.userId) === Number(viewerId)
        : row.viewerRelationshipId != null && Number(row.viewerRelationshipId) === Number(row.relationshipId);
      if (!ownerOk) throw notFound();

      // 3) 下标必须落在库里真实的数组范围内（签名按行签，不按张签）
      const list = parseImageList(row.images);
      if (index >= list.length) throw notFound();
      const absolutePath = uploadedAbsolutePath(root, list[index]);
      if (!absolutePath) throw notFound();
      try {
        await fs.promises.access(absolutePath, fs.constants.F_OK);
      } catch (_err) {
        throw notFound();
      }

      res.set("Cache-Control", "private, max-age=300");
      res.type(CONTENT_TYPES[path.extname(absolutePath).toLowerCase()] || "application/octet-stream");
      res.sendFile(absolutePath, (err) => {
        if (err && !res.headersSent) next(err);
      });
    } catch (error) {
      next(error);
    }
  });

  return router;
}

module.exports = { createMediaRouter, CONTENT_TYPES };
