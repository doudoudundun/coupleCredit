"use strict";
const record = v => v && typeof v === "object" && !Array.isArray(v);
const number = (v, min = 0, max = 5000) => typeof v === "number" && Number.isFinite(v) && v >= min && v <= max;
const text = (v, max = 240) => typeof v === "string" && v.length <= max && !/[\x00-\x1f\x7f]/.test(v);
function validateRecognitionExtensions(item, fail) {
  const keys = (v, allowed) => { if (!record(v) || Object.keys(v).some(key => !allowed.includes(key))) fail(); };
  if (item.components != null) {
    if (!Array.isArray(item.components) || item.components.length > 16) fail();
    const names = new Set();
    for (const part of item.components) {
      keys(part, ["name", "grams", "confidence", "basis", "kcalPer100g", "protein", "fat", "carb"]);
      if (!text(part.name, 50) || !part.name.trim() || names.has(part.name) || (part.grams != null && (!number(part.grams) || part.grams === 0)) || !number(part.confidence, 0, 1) || !["visible", "inferred"].includes(part.basis)) fail();
      names.add(part.name);
      for (const key of ["kcalPer100g", "protein", "fat", "carb"]) if (part[key] != null && !number(part[key], 0, key === "kcalPer100g" ? 1000 : 100)) fail();
    }
  }
  if (item.componentCoverage != null && !["partial", "complete"].includes(item.componentCoverage)) fail();
  if (item.componentCoverage === "complete") {
    if (!item.components?.length || item.components.some(part => !part.grams || part.basis !== "visible")) fail();
    const mass = item.components.reduce((sum, part) => sum + part.grams, 0);
    if (mass < item.grams - Math.min(1, item.grams * 0.01) || mass > item.grams * 1.2) fail();
  }
  if (item.portion != null) {
    const p = item.portion;
    keys(p, ["basis", "confidence", "rangeGrams", "source", "notes"]);
    if (p.basis !== "cooked_edible_weight" || !number(p.confidence, 0, 1) || !["visual_estimate", "text_description", "default_estimate"].includes(p.source) || (p.notes != null && !text(p.notes))) fail();
    if (p.rangeGrams != null && (!Array.isArray(p.rangeGrams) || p.rangeGrams.length !== 2 || !p.rangeGrams.every(v => number(v) && v > 0) || p.rangeGrams[0] > item.grams || p.rangeGrams[1] < item.grams)) fail();
  }
}
function validateRecognitionMeta(value, fail) {
  const keys = (v, allowed) => { if (!record(v) || Object.keys(v).some(key => !allowed.includes(key))) fail(); };
  const code = v => typeof v === "string" && /^[A-Z][A-Z0-9_]{0,47}$/.test(v);
  const crop = v => { keys(v, ["left", "top", "width", "height"]); if (![v.left, v.top, v.width, v.height].every(x => Number.isInteger(x) && number(x, 0, 20000)) || v.width < 1 || v.height < 1) fail(); };
  keys(value, ["version", "mode", "preprocessing", "passes", "detail", "normalization", "fallback", "correction"]);
  if (value.version !== 1 || !["legacy", "prompt", "crop", "detail", "compact", "correct", "balanced"].includes(value.mode) || !Array.isArray(value.passes) || value.passes.length > 2) fail();
  if (value.normalization != null) {
    keys(value.normalization, ["duplicateItemsRemoved", "ambiguousOverlaps"]);
    if (!Object.values(value.normalization).every(v => Number.isInteger(v) && number(v, 0, 66))) fail();
  }
  if (value.fallback != null) {
    keys(value.fallback, ["attempted", "used", "triggerCode", "detailsUnavailable", "reason"]);
    const f = value.fallback;
    if (typeof f.attempted !== "boolean" || typeof f.used !== "boolean" || f.detailsUnavailable !== true || !["VISION_TIMEOUT", "VISION_BAD_OUTPUT"].includes(f.triggerCode) || !code(f.reason) || (f.used && !f.attempted)) fail();
  }
  keys(value.preprocessing, ["applied", "reason", "originalWidth", "originalHeight", "crop", "inputPreserved", "transcoded", "orientationNormalized"]);
  const p = value.preprocessing;
  if (typeof p.applied !== "boolean" || (p.reason != null && !code(p.reason))) fail();
  for (const key of ["inputPreserved", "transcoded", "orientationNormalized"]) if (p[key] != null && typeof p[key] !== "boolean") fail();
  for (const key of ["originalWidth", "originalHeight"]) if (p[key] != null && (!Number.isInteger(p[key]) || !number(p[key], 1, 20000))) fail();
  if (p.crop != null) crop(p.crop);
  for (const pass of value.passes) {
    keys(pass, ["pass", "model", "timeoutMs", "maxTokens", "usage", "finishReason", "elapsedMs", "errorCode"]);
    if (!["recognize", "detail", "locate", "coarse", "correct"].includes(pass.pass) || !number(pass.elapsedMs, 0, 3600000)) fail();
    if (pass.pass === "correct" && !["correct", "balanced"].includes(value.mode)) fail();
    if (pass.model != null && !text(pass.model, 200)) fail();
    for (const key of ["timeoutMs", "maxTokens"]) if (pass[key] != null && !number(pass[key], 1, 100000)) fail();
    if (pass.finishReason != null && !text(pass.finishReason, 50)) fail();
    if (pass.errorCode != null && !code(pass.errorCode)) fail();
    if (pass.usage != null) { keys(pass.usage, ["prompt_tokens", "completion_tokens", "total_tokens"]); if (Object.values(pass.usage).some(v => !Number.isSafeInteger(v) || !number(v, 0, 1e8))) fail(); }
  }
  keys(value.detail, ["attempted", "accepted", "reason", "itemId", "crop"]);
  const d = value.detail;
  if (typeof d.attempted !== "boolean" || typeof d.accepted !== "boolean" || !code(d.reason) || (d.itemId != null && !/^[a-f0-9]{16}$/.test(d.itemId))) fail();
  if (d.crop != null) crop(d.crop);
  if (value.correction != null) {
    const c = value.correction;
    keys(c, ["attempted", "accepted", "reason", "action", "itemId", "crop", "before", "after", "candidate", "elapsedMs"]);
    if (!["correct", "balanced"].includes(value.mode) || typeof c.attempted !== "boolean" || typeof c.accepted !== "boolean" || !code(c.reason) ||
      !["NONE", "GENERALIZED", "VISUAL_REVISION", "USER_CONFIRMED"].includes(c.action)) fail();
    // Applied predictions and abstentions are different outcomes; neither is a
    // ground-truth accuracy label. Reject contradictory transport metadata.
    if ((!c.attempted && (c.accepted || c.action !== "NONE")) ||
      (c.accepted !== ["VISUAL_REVISION", "USER_CONFIRMED"].includes(c.action))) fail();
    if (c.itemId != null && (typeof c.itemId !== "string" || !/^[a-f0-9]{16}$/.test(c.itemId))) fail();
    for (const key of ["before", "after", "candidate"]) {
      if (c[key] != null && (!text(c[key], 50) || !c[key].trim())) fail();
    }
    if (c.elapsedMs != null && !number(c.elapsedMs, 0, 3600000)) fail();
    if (c.crop != null) crop(c.crop);
  }
}
module.exports = { validateRecognitionExtensions, validateRecognitionMeta };
