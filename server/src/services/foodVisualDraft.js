"use strict";

const crypto = require("crypto");
const path = require("path");
const { segmentImage } = require("./foodVisualSegmentation");

function fallbackVisual(item, status, reason) {
  return {
    version: 1,
    status,
    reason,
    box: item.box || null
  };
}

/** Optional visual enrichment: recognition drafts survive every worker failure. */
async function applyFoodVisual({
  draft,
  imageUrl,
  uploadsDir,
  segment = segmentImage,
  totalTimeoutMs,
  deadlineAt
}) {
  if (!draft || !Array.isArray(draft.items)) return null;
  if (!imageUrl) {
    for (const item of draft.items) {
      item.visual = fallbackVisual(item, "unavailable", "IMAGE_NOT_PERSISTED");
      delete item.box;
    }
    return { status: "unavailable", reason: "IMAGE_NOT_PERSISTED", elapsedMs: 0 };
  }
  let summary = { status: "unavailable", reason: "VISUAL_BAD_OUTPUT", elapsedMs: 0 };
  let results = [];
  try {
    const remainingMs = Number.isFinite(deadlineAt)
      ? deadlineAt - Date.now()
      : Number.isFinite(totalTimeoutMs) ? totalTimeoutMs : null;
    if (remainingMs != null && remainingMs <= 0) {
      summary = { status: "unavailable", reason: "VISUAL_DEADLINE_EXCEEDED", elapsedMs: 0 };
    } else {
      const options = {
        imagePath: path.join(uploadsDir, path.basename(imageUrl)),
        outputDir: uploadsDir,
        items: draft.items.map((item) => ({
          itemId: item.itemId,
          name: item.name,
          kcal: item.kcal,
          box: item.box
        })),
        batchId: crypto.randomBytes(8).toString("hex")
      };
      if (remainingMs != null) {
        options.timeoutMs = Math.max(1, Math.ceil(remainingMs));
        options.totalTimeoutMs = Math.max(1, Math.ceil(remainingMs));
      }
      const payload = await segment(options);
      if (payload && typeof payload === "object" && !Array.isArray(payload)) {
        if (payload.visual && typeof payload.visual === "object" && !Array.isArray(payload.visual)) {
          summary = { ...payload.visual };
        }
        if (Array.isArray(payload.items)) {
          results = payload.items.filter((item) => item && typeof item === "object" && !Array.isArray(item));
        }
      }
    }
  } catch (error) {
    summary = {
      status: "unavailable",
      reason: error.code || "VISUAL_WORKER_FAILED",
      elapsedMs: 0
    };
  }
  const byId = new Map(results.map((item) => [item.itemId, item]));
  for (const item of draft.items) {
    const result = byId.get(item.itemId);
    if (result && result.visual && result.visual.status === "ready") {
      item.visual = result.visual;
      delete item.visual.cutoutPath;
    } else {
      item.visual = fallbackVisual(
        item,
        result && result.status === "rejected" ? "rejected" : "unavailable",
        result && result.reason ? result.reason : summary.reason || "VISUAL_WORKER_FAILED"
      );
    }
    delete item.box;
  }
  const located = draft.items.filter((item) => item.visual &&
    (item.visual.status === "ready" || item.visual.status === "manual")).length;
  summary.status = located === draft.items.length && draft.items.length
    ? "ready" : located ? "partial" : "unavailable";
  if (!located && !summary.reason) summary.reason = "NO_USABLE_LOCATION";
  return summary;
}

module.exports = { applyFoodVisual, fallbackVisual };
