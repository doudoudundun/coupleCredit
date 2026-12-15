"use strict";

/**
 * /uploads 图片动态缩放中间件。
 *
 * 用法：app.use("/uploads", imageResizeMiddleware(uploadsDir))
 *
 * 行为：
 *  - 不带 ?w= 参数，或 w 不在白名单内：直接返回原图（走 express.static），绝不创建任意缓存目录。
 *  - 带白名单 ?w=400/800/1600 等：用 sharp 实时缩放到指定宽度（保持比例），转 webp，
 *    通过临时文件 + 原子 rename 写入 <uploadsDir>/cache/w<N>/<filename>.webp，
 *    并对相同 key 做 in-flight 合并与并发上限控制，防止未登录请求刷爆磁盘/CPU。
 */

const path = require("path");
const fs = require("fs");
const fsPromises = fs.promises;
const crypto = require("crypto");
const sharp = require("sharp");
const express = require("express");

const ALLOWED_WIDTHS = new Set([200, 300, 400, 800, 1200, 1600]);
const DEFAULT_MAX_CONCURRENT = 4;
const DEFAULT_MAX_PENDING = 32;
const DEFAULT_LIMIT_INPUT_PIXELS = 40_000_000;

function createConcurrencyGate(maxConcurrent, maxPending) {
  let active = 0;
  const queue = [];

  function release() {
    active = Math.max(0, active - 1);
    const next = queue.shift();
    if (next) {
      active += 1;
      next.resolve();
    }
  }

  async function run(task) {
    if (active >= maxConcurrent) {
      if (queue.length >= maxPending) {
        const err = new Error("Resize concurrency queue full");
        err.code = "RESIZE_BUSY";
        throw err;
      }
      await new Promise((resolve) => queue.push({ resolve }));
    } else {
      active += 1;
    }

    try {
      return await task();
    } finally {
      release();
    }
  }

  return { run };
}

function sendCachedWebp(req, res, cachedPath, fallback) {
  res.setHeader("Content-Type", "image/webp");
  res.setHeader("Cache-Control", "public, max-age=604800"); // 7 天
  res.setHeader("X-Content-Type-Options", "nosniff");
  if (req.method === "HEAD") {
    return res.end();
  }
  const stream = fs.createReadStream(cachedPath);
  stream.on("error", (err) => {
    if (!res.headersSent) {
      fallback(err);
    } else if (!res.writableEnded) {
      res.destroy(err);
    }
  });
  stream.pipe(res);
}

function parseAllowedWidth(rawWidth, allowedWidths) {
  if (typeof rawWidth !== "string" || !/^\d{2,4}$/.test(rawWidth)) {
    return null;
  }
  const width = Number.parseInt(rawWidth, 10);
  return allowedWidths.has(width) ? width : null;
}

function safeUploadFilename(reqPath) {
  let decoded;
  try {
    decoded = decodeURIComponent(reqPath || "");
  } catch (_err) {
    return null;
  }
  const trimmed = decoded.replace(/^\/+/, "");
  if (!trimmed || trimmed.includes("/") || trimmed.includes("\\") || trimmed.includes("\0")) {
    return null;
  }
  if (trimmed === "." || trimmed === "..") {
    return null;
  }
  return trimmed;
}

function imageResizeMiddleware(uploadsDir, options = {}) {
  const resolvedUploadsDir = path.resolve(uploadsDir);
  const cacheDir = path.resolve(resolvedUploadsDir, "cache");
  const allowedWidths = options.allowedWidths instanceof Set ? options.allowedWidths : ALLOWED_WIDTHS;
  const maxConcurrent = Number.isInteger(options.maxConcurrent) && options.maxConcurrent > 0
    ? options.maxConcurrent
    : DEFAULT_MAX_CONCURRENT;
  const maxPending = Number.isInteger(options.maxPending) && options.maxPending >= 0
    ? options.maxPending
    : DEFAULT_MAX_PENDING;
  const limitInputPixels = Number.isInteger(options.limitInputPixels) && options.limitInputPixels > 0
    ? options.limitInputPixels
    : DEFAULT_LIMIT_INPUT_PIXELS;

  const gate = createConcurrencyGate(maxConcurrent, maxPending);
  const inFlight = new Map();

  const staticMiddleware = express.static(resolvedUploadsDir, {
    setHeaders: (res) => {
      res.setHeader("X-Content-Type-Options", "nosniff");
      res.setHeader("Cache-Control", "public, max-age=86400");
    }
  });

  async function ensureResized(sourcePath, widthCacheDir, cachedPath, width, cacheKey) {
    let task = inFlight.get(cacheKey);
    if (!task) {
      task = gate.run(async () => {
        // 拿到执行槽后再检查一次，避免排队期间已有同 key 写好缓存
        try {
          const existing = await fsPromises.stat(cachedPath);
          if (existing.isFile()) return cachedPath;
        } catch (_miss) {
          // 缓存尚未生成
        }

        await fsPromises.mkdir(widthCacheDir, { recursive: true });
        const tmpPath = `${cachedPath}.${process.pid}.${crypto.randomBytes(6).toString("hex")}.tmp`;
        try {
          await sharp(sourcePath, { limitInputPixels, sequentialRead: true })
            .resize({ width, withoutEnlargement: true })
            .webp({ quality: 80 })
            .toFile(tmpPath);
          await fsPromises.rename(tmpPath, cachedPath);
          return cachedPath;
        } catch (err) {
          await fsPromises.unlink(tmpPath).catch(() => {});
          throw err;
        }
      });
      inFlight.set(cacheKey, task);
      task.finally(() => {
        if (inFlight.get(cacheKey) === task) {
          inFlight.delete(cacheKey);
        }
      });
    }
    return task;
  }

  return (req, res, next) => {
    if (req.method !== "GET" && req.method !== "HEAD") {
      return staticMiddleware(req, res, next);
    }

    const width = parseAllowedWidth(req.query && req.query.w, allowedWidths);
    if (width === null) {
      return staticMiddleware(req, res, next);
    }

    const filename = safeUploadFilename(req.path);
    if (!filename) {
      return staticMiddleware(req, res, next);
    }

    const sourcePath = path.resolve(resolvedUploadsDir, filename);
    if (path.dirname(sourcePath) !== resolvedUploadsDir) {
      return staticMiddleware(req, res, next);
    }

    const widthKey = `w${width}`;
    const widthCacheDir = path.resolve(cacheDir, widthKey);
    const cachedPath = path.resolve(widthCacheDir, `${filename}.webp`);
    const cacheKey = `${widthKey}/${filename}`;

    (async () => {
      let sourceStat;
      try {
        sourceStat = await fsPromises.stat(sourcePath);
      } catch (_err) {
        return staticMiddleware(req, res, next);
      }
      if (!sourceStat.isFile()) {
        return staticMiddleware(req, res, next);
      }

      // 命中缓存：直接异步流式返回
      try {
        const cachedStat = await fsPromises.stat(cachedPath);
        if (cachedStat.isFile()) {
          return sendCachedWebp(req, res, cachedPath, () => staticMiddleware(req, res, next));
        }
      } catch (_miss) {
        // 缓存未命中，进入生成流程
      }

      try {
        await ensureResized(sourcePath, widthCacheDir, cachedPath, width, cacheKey);
        if (res.writableEnded || req.destroyed) return;
        return sendCachedWebp(req, res, cachedPath, () => staticMiddleware(req, res, next));
      } catch (err) {
        if (err && err.code !== "RESIZE_BUSY") {
          console.error("image resize failed:", filename, err.message);
        }
        if (!res.headersSent && !res.writableEnded) {
          return staticMiddleware(req, res, next);
        }
      }
    })();
  };
}

module.exports = { imageResizeMiddleware, ALLOWED_WIDTHS };
