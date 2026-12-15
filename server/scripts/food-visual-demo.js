#!/usr/bin/env node
"use strict";

/** Real local image -> VLM or explicitly cached boxes -> EfficientSAM alpha/contours. */
const crypto = require("crypto");
const fs = require("fs");
const path = require("path");
const sharp = require("sharp");
const {
  analyzeMealImage,
  IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS
} = require("../src/services/foodVisionService");
const { segmentImage } = require("../src/services/foodVisualSegmentation");

function arg(name) {
  const prefix = `--${name}=`;
  const found = process.argv.slice(2).find((value) => value.startsWith(prefix));
  return found ? found.slice(prefix.length) : null;
}

async function main() {
  const input = arg("image");
  const output = arg("output");
  const cachedResult = arg("cached-result");
  if (!input || !output) {
    console.error("用法: node scripts/food-visual-demo.js --image=INPUT --output=EMPTY_OUTPUT_DIR [--cached-result=PRIOR_RESULT.json]");
    return 2;
  }
  const imagePath = path.resolve(input);
  const cachedResultPath = cachedResult ? path.resolve(cachedResult) : null;
  const outputDir = path.resolve(output);
  await fs.promises.mkdir(outputDir, { recursive: true });
  const originalPath = path.join(outputDir, "original.jpg");
  const jpeg = await sharp(imagePath)
    .rotate()
    .resize(1024, 1024, { fit: "inside", withoutEnlargement: true })
    .jpeg({ quality: 82 })
    .toBuffer();
  await fs.promises.writeFile(originalPath, jpeg);

  process.env.AI_VISION_BASE_URL = process.env.AI_VISION_BASE_URL || "http://127.0.0.1:11434/v1";
  process.env.AI_VISION_API_KEY = process.env.AI_VISION_API_KEY || "ollama";
  process.env.AI_VISION_MODEL = process.env.AI_VISION_MODEL || "qwen3-vl-food:8b";
  const visionStarted = Date.now();
  const deadlineAt = visionStarted + (cachedResultPath ? 20000 : IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS);
  let vision;
  let items;
  if (cachedResultPath) {
    const cached = JSON.parse(await fs.promises.readFile(cachedResultPath, "utf8"));
    const cachedData = cached.data || cached;
    if (!Array.isArray(cachedData.items) || !cachedData.items.length) throw new Error("缓存结果没有食物项");
    items = cachedData.items.map((item) => ({
      itemId: item.itemId,
      name: item.name,
      grams: item.grams,
      count: item.count,
      unit: item.unit,
      kcal: item.kcal,
      box: item.box || (item.visual && item.visual.box) || null
    }));
    vision = { locationRetried: false, locationRetryFailed: false, locationRetryReason: null };
  } else {
    vision = await analyzeMealImage({
      imageBase64: jpeg.toString("base64"),
      imageMime: "image/jpeg",
      deadlineAt
    });
    items = vision.items.map((item) => ({
      ...item,
      kcal: item.kcalPer100g == null ? null : Math.round(item.kcalPer100g * item.grams / 100)
    }));
  }
  const visionMs = cachedResultPath ? 0 : Date.now() - visionStarted;
  const batchId = crypto.randomBytes(8).toString("hex");
  let visual;
  let segmented = [];
  let visualError = null;
  try {
    const remainingMs = deadlineAt - Date.now();
    if (remainingMs <= 0) {
      const error = new Error("视觉处理超过总期限");
      error.code = "VISUAL_DEADLINE_EXCEEDED";
      throw error;
    }
    const result = await segmentImage({
      imagePath: originalPath,
      outputDir,
      items,
      batchId,
      annotatedPath: path.join(outputDir, "annotated.png"),
      keepLocalPaths: true,
      timeoutMs: remainingMs,
      totalTimeoutMs: remainingMs
    });
    visual = result.visual;
    segmented = result.items;
  } catch (error) {
    visualError = { code: error.code || "VISUAL_WORKER_FAILED", message: error.message };
    visual = { status: "unavailable", reason: visualError.code, elapsedMs: 0 };
  }
  const byId = new Map(segmented.map((item) => [item.itemId, item]));
  const merged = items.map((item) => {
    const result = byId.get(item.itemId);
    return {
      ...item,
      visual: result && result.visual ? result.visual : {
        status: result ? result.status : "unavailable",
        reason: result ? result.reason : visual.reason,
        box: item.box
      }
    };
  });
  const payload = {
    evidenceKind: cachedResultPath ? "cached-vlm-boxes-real-photo-real-onnx-replay" : "real-local-vlm-and-onnx",
    vlmInvoked: !cachedResultPath,
    cachedResult: cachedResultPath ? {
      path: cachedResultPath,
      sha256: crypto.createHash("sha256").update(await fs.promises.readFile(cachedResultPath)).digest("hex"),
      limitation: "Only prior item IDs, nutrition and VLM boxes are reused; no new VLM claim. ONNX and post-processing are new."
    } : null,
    sourceImage: imagePath,
    ollamaModel: cachedResultPath ? null : process.env.AI_VISION_MODEL,
    segmentationModel: "efficientsam_ti",
    visionMs,
    locationRetried: vision.locationRetried,
    locationRetryFailed: vision.locationRetryFailed,
    locationRetryReason: vision.locationRetryReason,
    visual,
    visualError,
    items: merged
  };
  await fs.promises.writeFile(path.join(outputDir, "result.json"), JSON.stringify(payload, null, 2));
  const ready = merged.filter((item) => item.visual && item.visual.status === "ready").length;
  console.log(JSON.stringify({
    outputDir,
    evidenceKind: payload.evidenceKind,
    visionMs,
    visual,
    itemCount: merged.length,
    ready,
    names: merged.map((item) => ({ name: item.name, box: item.box, status: item.visual.status, reason: item.visual.reason || null }))
  }, null, 2));
  return 0;
}

main().then((code) => { process.exitCode = code; }).catch((error) => {
  console.error(error && error.stack ? error.stack : error);
  process.exitCode = 1;
});
