"use strict";
const contract = require("./foodRecognitionContract");
const images = require("./foodImagePreprocessing");
const correction = require("./foodRecognitionCorrection");
const VISION_TIMEOUT_MS = 60000, IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS = 105000, SEGMENTATION_RESERVE_MS = 10000, DETAIL_TIMEOUT_MS = 25000;
const COARSE_TIMEOUT_MS = 30000;
class VisionError extends Error { constructor(code, message) { super(message); this.code = code; } }
function resolveApiUrl(baseUrl) {
  const base = String(baseUrl || "").replace(/\/$/, "");
  return base.endsWith("/chat/completions") ? base : `${base}${base.endsWith("/v1") ? "" : "/v1"}/chat/completions`;
}
function extractJson(text) {
  if (typeof text !== "string") return null;
  const fenced = text.match(/```(?:json)?\s*([\s\S]*?)```/);
  const match = (fenced ? fenced[1] : text).match(/\{[\s\S]*\}/);
  if (!match) return null;
  try { return JSON.parse(match[0]); } catch { return null; }
}
function unreliableLocationIndexes(items) {
  const indexes = new Set(), groups = new Map();
  (items || []).forEach((item, index) => {
    if (!item.box) { indexes.add(index); return; }
    const key = JSON.stringify(item.box);
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(index);
  });
  for (const group of groups.values()) if (group.length > 1) for (const i of group) indexes.add(i);
  return [...indexes].sort((a, b) => a - b);
}
function locationPrompt(names) {
  return ["你只负责定位已知食物，不识别新食物、不估计营养。严格只输出JSON。", `按原顺序原名返回：${JSON.stringify(names)}`,
    '格式 {"items":[{"name":"与输入完全相同的中文名","box":[x0,y0,x1,y1]}]}。',
    "box以当前输入图片为准，是0到1000归一化整数，紧贴该菜全部可见食物。不同食物不能复用同一个框；无法区分则box=null。"].join("\n");
}
function resolveItemGrams(item, gramsPerUnit) {
  if (item.count && gramsPerUnit && Number(gramsPerUnit) > 0) return { grams: Math.round(item.count * Number(gramsPerUnit)), unitBased: true };
  return { grams: item.grams, unitBased: false };
}
function componentKey(name) {
  return name.replace(/西红柿/g, "番茄").replace(/(?:炒|煎|蒸|熟|生|碎|块|丁|丝|末)/g, "").replace(/^蛋$/, "鸡蛋");
}
function detailImproves(target, candidate) {
  if (!candidate || !Array.isArray(candidate.components)) return false;
  const previous = target.components || [], next = candidate.components;
  const existingKeys = new Set(previous.map(p => componentKey(p.name)));
  // Refinement cannot discard already observed main ingredients or introduce newly guessed ingredients.
  for (const old of previous.filter(p => p.basis === "visible")) {
    const replacement = next.find(p => componentKey(p.name) === componentKey(old.name));
    if (!replacement || replacement.basis !== "visible" || replacement.confidence < 0.55 || (old.grams > 0 && replacement.grams > 0 && (replacement.grams < old.grams * 0.5 || replacement.grams > old.grams * 2))) return false;
  }
  const additions = next.filter(p => !existingKeys.has(componentKey(p.name)));
  if (!additions.length || additions.some(p => p.basis !== "visible" || p.confidence < 0.7 || !(p.grams > 0) || /油|糖|盐|酱油|生抽|老抽|料酒|味精|鸡精|淀粉|蒜|调料|配料|其他/.test(p.name))) return false;
  const mass = next.reduce((sum, p) => sum + (p.grams || 0), 0);
  const addedMass = additions.reduce((sum, p) => sum + p.grams, 0);
  // A few extra garnish names are not a meaningful improvement; require a substantial, bounded mass gap.
  return mass >= target.grams * 0.5 && mass <= target.grams * 1.2 && addedMass >= target.grams * 0.1;
}
function createRecognizer({ getVisionConfig, fetchImpl, preprocessImage = images.prepareFoodImage, cropDetail = images.cropFoodDetail } = {}) {
  async function callVisionModel({ imageBase64, imageMime, contextImageBase64, contextImageMime, text, locationForNames = null, timeoutMs = VISION_TIMEOUT_MS,
    signal, systemPrompt, rawItems = false, pass = "recognize", onModelCall }) {
    const { baseUrl, apiKey, model } = getVisionConfig();
    if (!baseUrl || !apiKey || !model) throw new VisionError("VISION_NOT_CONFIGURED", "视觉模型未配置");
    const locating = Array.isArray(locationForNames);
    const prompt = systemPrompt || (locating ? locationPrompt(locationForNames) : imageBase64 ? contract.IMAGE_SYSTEM_PROMPT : contract.SYSTEM_PROMPT);
    const instruction = systemPrompt === contract.LEGACY_IMAGE_SYSTEM_PROMPT
      ? (text ? `识别这顿饭的食物。用户补充说明：${text}` : "识别这顿饭的所有食物，按系统要求的 JSON 格式输出。")
      : systemPrompt ? (text || "请按系统要求只返回JSON。") : locating ? "按系统要求定位已知食物。" : text ? `识别这顿饭。用户补充说明：${text}` : "仔细观察菜品及内部可见食材，按系统要求只返回JSON。";
    const user = imageBase64 ? [{ type: "text", text: instruction },
      ...(contextImageBase64 ? [{ type: "image_url", image_url: { url: `data:${contextImageMime || "image/jpeg"};base64,${contextImageBase64}` } }] : []),
      { type: "image_url", image_url: { url: `data:${imageMime || "image/jpeg"};base64,${imageBase64}` } }] : `根据描述识别食物：${text}`;
    const controller = new AbortController();
    const effectiveTimeoutMs = Math.max(1, Math.min(VISION_TIMEOUT_MS, timeoutMs));
    const timer = setTimeout(() => controller.abort(), effectiveTimeoutMs), abort = () => controller.abort();
    if (signal?.aborted) controller.abort();
    signal?.addEventListener("abort", abort, { once: true });
    const started = Date.now();
    const metadata = { pass, model, timeoutMs: effectiveTimeoutMs, maxTokens: pass === "correct" ? 700 : locating || pass === "coarse" ? 800 : rawItems ? 1200 : pass === "detail" ? 2200 : imageBase64 ? 3600 : 2400 };
    try {
      const response = await (fetchImpl || global.fetch)(resolveApiUrl(baseUrl), { method: "POST", headers: { "Content-Type": "application/json", Authorization: `Bearer ${apiKey}` },
        body: JSON.stringify({ model, messages: [{ role: "system", content: prompt }, { role: "user", content: user }], temperature: 0.1,
          max_tokens: metadata.maxTokens, ...(pass === "correct" ? { response_format: systemPrompt === correction.BALANCED_CORRECTION_SYSTEM_PROMPT
            ? correction.BALANCED_CORRECTION_RESPONSE_FORMAT : correction.CORRECTION_RESPONSE_FORMAT } : {}) }), signal: controller.signal });
      let raw = "", size = 0;
      const decoder = new TextDecoder();
      if (response.body) {
        for await (const chunk of response.body) {
          size += chunk.length;
          if (size > 2 * 1024 * 1024) { controller.abort(); throw new VisionError("VISION_BAD_OUTPUT", "模型输出超过上限"); }
          raw += decoder.decode(chunk, { stream: true });
        }
        raw += decoder.decode();
      } else raw = await response.text();
      if (!response.ok) throw new VisionError("VISION_CALL_FAILED", `AI API ${response.status}`);
      const parsed = JSON.parse(raw), message = parsed.choices?.[0];
      metadata.usage = parsed.usage ? Object.fromEntries(["prompt_tokens", "completion_tokens", "total_tokens"].filter(key => Number.isSafeInteger(parsed.usage[key]) && parsed.usage[key] >= 0).map(key => [key, parsed.usage[key]])) : null;
      metadata.finishReason = typeof message?.finish_reason === "string" ? message.finish_reason.slice(0, 50) : null;
      if (["length", "max_tokens"].includes(metadata.finishReason)) throw new VisionError("VISION_BAD_OUTPUT", "模型输出被截断");
      const json = extractJson(message?.message?.content);
      if (!json || !Array.isArray(json.items)) throw new VisionError("VISION_BAD_OUTPUT", "模型输出无法解析为食物列表");
      const items = rawItems ? json.items : contract.normalizeItems(json.items, { withBoxes: Boolean(imageBase64), source: imageBase64 ? "image" : "text", text, deduplicate: !locating });
      if (!rawItems && json.items.length > 0 && !items.length) throw new VisionError("VISION_BAD_OUTPUT", "模型输出缺少有效食物名称");
      metadata.elapsedMs = Date.now() - started;
      Object.defineProperty(items, "modelMeta", { value: metadata, enumerable: false });
      return items;
    } catch (error) {
      metadata.errorCode = error instanceof VisionError ? error.code : error.name === "AbortError" ? "VISION_TIMEOUT" : "VISION_CALL_FAILED";
      const failure = error instanceof VisionError ? error : new VisionError(metadata.errorCode, error.name === "AbortError" ? "识别超时" : "模型调用未完成");
      failure.modelMeta = metadata;
      throw failure;
    } finally {
      metadata.elapsedMs = Date.now() - started; clearTimeout(timer); signal?.removeEventListener("abort", abort);
      if (onModelCall) { try { onModelCall({ ...metadata }); } catch {} }
    }
  }
  async function analyzeMealImage({ imageBase64, imageMime, note, deadlineAt = Date.now() + IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS,
    callModel = callVisionModel, signal, onRecognized, recognitionMode, onModelCall } = {}) {
    const totalDeadlineAt = Math.min(Number.isFinite(deadlineAt) ? deadlineAt : Infinity, Date.now() + IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS);
    if (totalDeadlineAt <= Date.now()) throw new VisionError("VISION_TIMEOUT", "识别超时");
    const requested = recognitionMode || process.env.FOOD_RECOGNITION_MODE;
    const selectedMode = ["legacy", "prompt", "crop", "detail", "compact", "correct", "balanced"].includes(requested) ? requested : "legacy";
    const recognitionMeta = { version: 1, mode: selectedMode,
      preprocessing: selectedMode === "legacy" ? { applied: false, inputPreserved: true, transcoded: false, orientationNormalized: false } : { applied: false },
      passes: [], detail: { attempted: false, accepted: false, reason: selectedMode === "detail" ? "NOT_NEEDED" : "DISABLED" } };
    if (["correct", "balanced"].includes(selectedMode)) recognitionMeta.correction = { attempted: false, accepted: false, action: "NONE", reason: "NOT_NEEDED" };
    let prepared = null;
    // Legacy and prompt modes both leave the incoming image unchanged.
    if (selectedMode !== "legacy" && selectedMode !== "prompt") {
      try { prepared = await preprocessImage({ imageBase64, imageMime, cropBlackBorders: true }); recognitionMeta.preprocessing = prepared.metadata; }
      catch { recognitionMeta.preprocessing = { applied: false, reason: "IMAGE_PREPROCESS_FAILED" }; }
    }
    const input = prepared || { imageBase64, imageMime };
    if (totalDeadlineAt <= Date.now() || signal?.aborted) throw new VisionError("VISION_TIMEOUT", "识别超时");
    async function invoke(options) {
      const started = Date.now();
      try { const result = await callModel({ ...options, signal, onModelCall }); recognitionMeta.passes.push(result.modelMeta || { pass: options.pass || "recognize", elapsedMs: Date.now() - started }); return result; }
      catch (error) { recognitionMeta.passes.push(error.modelMeta || { pass: options.pass || "recognize", elapsedMs: Date.now() - started, errorCode: error.code || "VISION_CALL_FAILED" }); throw error; }
    }
    let items, coarseFallback = false;
    try {
      items = await invoke({ imageBase64: input.imageBase64, imageMime: input.imageMime, text: note || null,
        timeoutMs: Math.max(1, Math.min(VISION_TIMEOUT_MS, totalDeadlineAt - Date.now())), pass: "recognize",
        ...(selectedMode === "legacy" ? { systemPrompt: contract.LEGACY_IMAGE_SYSTEM_PROMPT }
          : ["compact", "correct", "balanced"].includes(selectedMode) ? { systemPrompt: contract.COMPACT_IMAGE_SYSTEM_PROMPT } : {}) });
    } catch (primaryError) {
      if (signal?.aborted || !["VISION_TIMEOUT", "VISION_BAD_OUTPUT"].includes(primaryError.code)) throw primaryError;
      const timeoutMs = Math.min(COARSE_TIMEOUT_MS, totalDeadlineAt - Date.now() - SEGMENTATION_RESERVE_MS);
      recognitionMeta.fallback = { attempted: false, used: false, triggerCode: primaryError.code, detailsUnavailable: true, reason: "VISUAL_DEADLINE_EXCEEDED" };
      if (timeoutMs < 3000) { primaryError.recognitionMeta = recognitionMeta; throw primaryError; }
      recognitionMeta.fallback.attempted = true;
      try {
        items = await invoke({ imageBase64: input.imageBase64, imageMime: input.imageMime, text: note || null,
          systemPrompt: contract.COARSE_SYSTEM_PROMPT, timeoutMs, pass: "coarse" });
      } catch (fallbackError) {
        recognitionMeta.fallback.reason = fallbackError.code || "VISION_CALL_FAILED";
        primaryError.recognitionMeta = recognitionMeta;
        throw primaryError;
      }
      coarseFallback = true;
      recognitionMeta.fallback.used = true;
      recognitionMeta.fallback.reason = "COARSE_RECOGNITION";
      recognitionMeta.detail.reason = "COARSE_FALLBACK";
      for (const item of items) {
        item.components = []; item.componentCoverage = "partial";
        item.protein = null; item.fat = null; item.carb = null;
        item.portion = { ...(item.portion || {}), basis: "cooked_edible_weight", confidence: 0.25, rangeGrams: null,
          source: item.portion?.source || "visual_estimate", notes: "精细识别未完成，请核对菜品和份量；配料及宏量营养待补充" };
      }
    }
    if (items.normalizationMeta) recognitionMeta.normalization = items.normalizationMeta;
    if (prepared) for (const item of items) item.box = images.mapBoxToOriginal(item.box, prepared.transform);
    const retryIndexes = unreliableLocationIndexes(items);
    let locationRetried = false, locationRetryFailed = false, locationRetryReason = null;
    if (["correct", "balanced"].includes(selectedMode)) {
      if (coarseFallback) recognitionMeta.correction.reason = "COARSE_FALLBACK";
      else if (retryIndexes.length) recognitionMeta.correction.reason = "LOCATION_PRIORITY";
      else if (!prepared) recognitionMeta.correction.reason = "IMAGE_PREPROCESS_FAILED";
      else {
        const target = selectedMode === "balanced" ? correction.selectBalancedTarget(items) : correction.selectTarget(items);
        if (target) {
          let timeoutMs = Math.min(DETAIL_TIMEOUT_MS, totalDeadlineAt - Date.now() - SEGMENTATION_RESERVE_MS);
          if (timeoutMs < 3000) recognitionMeta.correction.reason = "VISUAL_DEADLINE_EXCEEDED";
          else try {
            const crop = await cropDetail(prepared, target.box);
            if (!crop) recognitionMeta.correction.reason = "CROP_TOO_SMALL";
            else if ((timeoutMs = Math.min(timeoutMs, totalDeadlineAt - Date.now() - SEGMENTATION_RESERVE_MS)) < 3000) recognitionMeta.correction.reason = "VISUAL_DEADLINE_EXCEEDED";
            else {
              const started = Date.now();
              recognitionMeta.correction = { attempted: true, accepted: false, action: "NONE", reason: "NOT_COMPLETED", itemId: target.itemId, crop: crop.crop, before: target.name };
              try {
                const observed = await invoke({ ...crop, contextImageBase64: input.imageBase64, contextImageMime: input.imageMime,
                  text: "两张图是同一餐食：先给整图、再给一个菜的局部。只输出局部观察结果。",
                  systemPrompt: selectedMode === "balanced" ? correction.BALANCED_CORRECTION_SYSTEM_PROMPT : correction.CORRECTION_SYSTEM_PROMPT,
                  rawItems: true, timeoutMs, pass: "correct" });
                Object.assign(recognitionMeta.correction, selectedMode === "balanced" ? correction.applyBalancedObservation(target, observed) : correction.applyObservation(target, observed));
              } catch (error) { recognitionMeta.correction.reason = error.code || "VISION_CALL_FAILED"; }
              finally { recognitionMeta.correction.elapsedMs = Date.now() - started; }
            }
          } catch (error) { recognitionMeta.correction.reason = error.code || "VISION_CALL_FAILED"; }
        }
      }
    }
    if (!coarseFallback && selectedMode === "detail" && !retryIndexes.length && prepared) {
      // At most one dish and one extra model call; missing locations take priority over detail.
      const target = items.filter(item => item.componentCoverage !== "complete" && item.box && ((item.components || []).length > 0 || /炒|拌|炖|烧|煲|盖饭|套餐|沙拉|焗|烩/.test(item.name))).sort((a, b) => b.grams - a.grams)[0];
      if (target) {
        let timeoutMs = Math.min(DETAIL_TIMEOUT_MS, totalDeadlineAt - Date.now() - SEGMENTATION_RESERVE_MS);
        if (timeoutMs < 3000) recognitionMeta.detail.reason = "VISUAL_DEADLINE_EXCEEDED";
        else try {
          const crop = await cropDetail(prepared, target.box);
          if (!crop) recognitionMeta.detail.reason = "CROP_TOO_SMALL";
          else if ((timeoutMs = Math.min(timeoutMs, totalDeadlineAt - Date.now() - SEGMENTATION_RESERVE_MS)) < 3000) recognitionMeta.detail.reason = "VISUAL_DEADLINE_EXCEEDED";
          else {
            recognitionMeta.detail = { attempted: true, accepted: false, reason: "NO_IMPROVEMENT", itemId: target.itemId, crop: crop.crop };
            const refined = await invoke({ ...crop, text: note || null, systemPrompt: contract.detailPrompt(target), timeoutMs, pass: "detail" });
            const candidates = refined.filter(item => item.name === target.name), candidate = candidates.length === 1 ? candidates[0] : null;
            const mass = candidate?.components?.reduce((sum, part) => sum + (part.grams || 0), 0) || 0;
            if (detailImproves(target, candidate)) {
              target.components = candidate.components;
              target.componentCoverage = candidate.componentCoverage === "complete" && mass >= target.grams - Math.min(1, target.grams * 0.01) ? "complete" : "partial";
              recognitionMeta.detail.accepted = true; recognitionMeta.detail.reason = "VISIBLE_MASS_GAP_RESOLVED";
            }
          }
        } catch (error) { recognitionMeta.detail.reason = error.code || "VISION_CALL_FAILED"; }
      }
    } else if (!coarseFallback && selectedMode === "detail" && retryIndexes.length) recognitionMeta.detail.reason = "LOCATION_PRIORITY";
    if (signal?.aborted) throw new VisionError("VISION_TIMEOUT", "识别已取消");
    if (onRecognized) await onRecognized({ source: "image", items: JSON.parse(JSON.stringify(items)), recognitionMeta: JSON.parse(JSON.stringify(recognitionMeta)) });
    if (retryIndexes.length && !coarseFallback) {
      const timeoutMs = Math.min(VISION_TIMEOUT_MS, totalDeadlineAt - Date.now() - SEGMENTATION_RESERVE_MS);
      if (timeoutMs <= 0) { locationRetryFailed = true; locationRetryReason = "VISUAL_DEADLINE_EXCEEDED"; }
      else {
        locationRetried = true;
        try {
          const locations = await invoke({ imageBase64: input.imageBase64, imageMime: input.imageMime, text: note || null, locationForNames: items.map(item => item.name), timeoutMs, pass: "locate" });
          const unreliable = new Set(unreliableLocationIndexes(locations));
          for (const index of retryIndexes) {
            const expected = items[index]; let candidate = locations[index];
            if (!candidate || candidate.name !== expected.name || !candidate.box || unreliable.has(index)) {
              const matches = locations.filter((entry, i) => entry.name === expected.name && entry.box && !unreliable.has(i)); candidate = matches.length === 1 ? matches[0] : null;
            }
            if (candidate?.box) expected.box = prepared ? images.mapBoxToOriginal(candidate.box, prepared.transform) : candidate.box;
          }
        } catch (error) { locationRetryFailed = true; locationRetryReason = error.code || "VISION_CALL_FAILED"; }
      }
    }
    return { source: "image", items, locationRetried, locationRetryFailed, locationRetryReason, recognitionMeta };
  }
  async function analyzeMealText(text, options = {}) {
    const items = await callVisionModel({ text, ...options });
    return { source: "text", items, recognitionMeta: { version: 1, mode: "prompt", passes: items.modelMeta ? [items.modelMeta] : [] } };
  }
  return { analyzeMealImage, analyzeMealText, callVisionModel };
}
module.exports = { createRecognizer, VisionError, resolveApiUrl, extractJson, unreliableLocationIndexes, resolveItemGrams, detailImproves, ...contract,
  VISION_TIMEOUT_MS, IMAGE_ANALYSIS_TOTAL_TIMEOUT_MS, SEGMENTATION_RESERVE_MS, DETAIL_TIMEOUT_MS, COARSE_TIMEOUT_MS };
