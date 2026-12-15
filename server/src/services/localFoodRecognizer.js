"use strict";
const engine = require("./foodRecognitionEngine");
function getVisionConfig() {
  const baseUrl = process.env.LOCAL_VISION_MODEL_BASE_URL || "http://127.0.0.1:11434/v1";
  const apiKey = process.env.LOCAL_VISION_MODEL_API_KEY || "local";
  const model = process.env.LOCAL_VISION_MODEL || "qwen3-vl-food:8b";
  if (!/^http:\/\/127\.0\.0\.1:[0-9]{1,5}(?:\/v1)?$/.test(baseUrl)) throw new engine.VisionError("VISION_NOT_CONFIGURED", "本地模型地址必须是显式回环地址");
  return { baseUrl, apiKey, model };
}
module.exports = { ...engine, ...engine.createRecognizer({ getVisionConfig }) };
