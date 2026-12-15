"use strict";

const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const sharp = require("sharp");
const { ApiError } = require("../errors");

const MAX_SOURCE_BYTES = 5 * 1024 * 1024;
const MAX_OUTPUT_BYTES = 24 * 1024 * 1024;
const TOTAL_TIMEOUT_MS = 105000;
const ID = /^[a-f0-9]{16}$/;

const unavailable = () => new ApiError(503, "ASSET_VISUAL_UNAVAILABLE", "抠图暂不可用，请保留原图或稍后重试");
const timeout = () => new ApiError(504, "ASSET_VISUAL_TIMEOUT", "抠图超时，请保留原图或稍后重试");

async function readSource(imagePath, signal) {
  let handle;
  try {
    handle = await fs.promises.open(imagePath, fs.constants.O_RDONLY | (fs.constants.O_NOFOLLOW || 0));
    const stat = await handle.stat();
    if (!stat.isFile() || !stat.size || stat.size > MAX_SOURCE_BYTES) {
      throw new ApiError(400, "INVALID_IMAGE", "原图无效或超过 5 MB");
    }
    return await handle.readFile({ signal });
  } catch (error) {
    if (error instanceof ApiError || signal.aborted) throw error;
    if (error.code === "ENOENT") throw new ApiError(404, "NOT_FOUND", "原始图片不存在");
    throw new ApiError(400, "INVALID_IMAGE", "无法读取原始图片");
  } finally { await handle?.close(); }
}

async function normalizeSource(bytes) {
  try {
    const options = { failOn: "error", limitInputPixels: 32 * 1024 * 1024 };
    const metadata = await sharp(bytes, options).metadata();
    if (!["jpeg", "png", "webp", "gif"].includes(metadata.format) || !metadata.width || !metadata.height) throw new Error();
    const image = sharp(bytes, options).rotate().resize(2048, 2048, { fit: "inside", withoutEnlargement: true });
    // Keep source alpha losslessly. The worker multiplies it into the SAM mask.
    const mime = metadata.hasAlpha ? "image/png" : "image/jpeg";
    const output = await (metadata.hasAlpha ? image.png() : image.jpeg({ quality: 90 })).toBuffer();
    if (!output.length || output.length > MAX_SOURCE_BYTES) {
      throw new ApiError(413, "IMAGE_TOO_LARGE", "处理后的图片超过 5 MB，请选择较小的图片");
    }
    return { imageBuffer: output, imageMime: mime };
  } catch (error) {
    if (error instanceof ApiError) throw error;
    throw new ApiError(400, "INVALID_IMAGE", "无法处理原始图片");
  }
}

async function validAsset(result, batchId, itemId) {
  const segmentation = result && result.segmentation;
  if (result?.version !== 2 || result.batchId !== batchId || segmentation?.status !== "ready"
      || !Array.isArray(segmentation.items) || segmentation.items.length !== 1
      || segmentation.items[0].itemId !== itemId || segmentation.items[0].status !== "ready"
      || !Array.isArray(segmentation.assets) || segmentation.assets.length !== 1) throw unavailable();
  const asset = segmentation.assets[0];
  if (asset.itemId !== itemId || !Buffer.isBuffer(asset.bytes) || !asset.bytes.length
      || asset.bytes.length > MAX_OUTPUT_BYTES || !/^[a-f0-9]{64}$/.test(asset.sha256 || "")
      || crypto.createHash("sha256").update(asset.bytes).digest("hex") !== asset.sha256) throw unavailable();
  try {
    const output = sharp(asset.bytes, { failOn: "error", limitInputPixels: 2048 * 2048 });
    const metadata = await output.metadata();
    if (metadata.format !== "png" || !metadata.hasAlpha || metadata.channels !== 4
        || metadata.width < 16 || metadata.height < 16 || metadata.width > 2048 || metadata.height > 2048) throw new Error();
    const stats = await output.stats();
    if (stats.channels[3].min !== 0 || stats.channels[3].max <= 127) throw new Error();
  } catch { throw unavailable(); }
  return asset.bytes;
}

function createAssetVisualSegmenter({
  runPipeline = options => require("./localVisionPipelineClient").runLocalVisionPipeline(options),
  randomBytes = crypto.randomBytes
} = {}) {
  return async function segmentAssetImage({ imagePath, outputDir, signal }) {
    const controller = new AbortController();
    let expired = false;
    const timer = setTimeout(() => { expired = true; controller.abort(); }, TOTAL_TIMEOUT_MS);
    const abort = () => controller.abort();
    if (signal?.aborted) controller.abort();
    else signal?.addEventListener("abort", abort, { once: true });
    const deadline = Date.now() + TOTAL_TIMEOUT_MS;
    let tempPath;
    let destination;
    let installed = false;
    const check = () => {
      if (expired || Date.now() >= deadline) throw timeout();
      if (controller.signal.aborted) throw unavailable();
    };
    try {
      check();
      const source = await readSource(imagePath, controller.signal);
      check();
      const input = await normalizeSource(source);
      check();
      const batchId = randomBytes(8).toString("hex");
      const itemId = randomBytes(8).toString("hex");
      if (!ID.test(batchId) || !ID.test(itemId)) throw unavailable();
      const result = await runPipeline({ profile: "asset", operation: "analyze-segment", ...input,
        batchId, targets: [{ itemId, label: "物品" }], totalTimeoutMs: Math.max(1, deadline - Date.now()),
        signal: controller.signal });
      check();
      const bytes = await validAsset(result, batchId, itemId);
      check();
      const name = `assetv_${batchId}_${itemId}.png`;
      destination = path.join(outputDir, name);
      tempPath = path.join(outputDir, `.${name}.${randomBytes(12).toString("hex")}.part`);
      await fs.promises.writeFile(tempPath, bytes, { flag: "wx", mode: 0o600, signal: controller.signal });
      await fs.promises.chmod(tempPath, 0o644);
      check();
      // A link makes installation exclusive and never replaces a source or old cutout.
      await fs.promises.link(tempPath, destination);
      installed = true;
      check();
      return { imageUrl: `/uploads/${name}` };
    } catch (error) {
      if (installed) await fs.promises.unlink(destination).catch(() => {});
      if (expired || Date.now() >= deadline) throw timeout();
      if (error instanceof ApiError) throw error;
      throw unavailable();
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener("abort", abort);
      if (tempPath) await fs.promises.unlink(tempPath).catch(() => {});
    }
  };
}

module.exports = { createAssetVisualSegmenter, segmentAssetImage: createAssetVisualSegmenter(), normalizeSource };
