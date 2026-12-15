"use strict";
const crypto = require("node:crypto");
const engine = require("./foodRecognitionEngine");
const recognizer = engine.createRecognizer({ getVisionConfig: () => ({
  baseUrl: process.env.AI_VISION_BASE_URL || process.env.AI_BASE_URL,
  apiKey: process.env.AI_VISION_API_KEY || process.env.AI_API_KEY,
  model: process.env.AI_VISION_MODEL || process.env.AI_MODEL
}) });
async function analyzeMealImage(options) {
  if (!process.env.LOCAL_VISION_PIPELINE_URL) return recognizer.analyzeMealImage(options);
  const deadlineAt = Math.min(Number.isFinite(options.deadlineAt) ? options.deadlineAt : Infinity, Date.now() + engine.IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS);
  try {
    const { runLocalVisionPipeline } = require("./localVisionPipelineClient");
    const pipeline = await runLocalVisionPipeline({ profile: "food", operation: "analyze-segment",
      imageBuffer: Buffer.from(options.imageBase64, "base64"), imageMime: options.imageMime || "image/jpeg", note: options.note,
      batchId: crypto.randomBytes(8).toString("hex"), totalTimeoutMs: deadlineAt - Date.now() - 5000,
      signal: options.signal, onRecognized: options.onRecognized });
    return { source: "image", items: pipeline.recognized.items, recognitionMeta: pipeline.recognized.recognitionMeta || null, pipeline };
  } catch (error) {
    const code = ["VISION_TIMEOUT", "VISION_NOT_CONFIGURED", "VISION_BAD_OUTPUT", "VISION_CALL_FAILED"].includes(error.code)
      ? error.code : error.code === "VISUAL_REMOTE_CONFIG" ? "VISION_NOT_CONFIGURED" : error.code === "VISUAL_DEADLINE_EXCEEDED" ? "VISION_TIMEOUT" : "VISION_CALL_FAILED";
    throw new engine.VisionError(code, "本地识别处理未完成");
  }
}
module.exports = { ...engine, ...recognizer, analyzeMealImage };
