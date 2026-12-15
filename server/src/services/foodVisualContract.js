"use strict";

const ITEM_ID_PATTERN = /^[a-f0-9]{16}$/;
const DERIVED_URL_PATTERN = /^\/uploads\/mealv_([a-f0-9]{16})_([a-f0-9]{16})\.png$/;
const REASON_PATTERN = /^[A-Z][A-Z0-9_]{0,47}$/;

function normalizeItemId(value) {
  const id = typeof value === "string" ? value : "";
  return ITEM_ID_PATTERN.test(id) ? id : null;
}

function finite01(value) {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 && value <= 1
    ? value
    : null;
}

function normalizeBox(value) {
  if (!Array.isArray(value) || value.length !== 4) return null;
  const box = value.map(finite01);
  if (box.some((entry) => entry == null)) return null;
  const [x0, y0, x1, y1] = box;
  if (x1 - x0 < 0.008 || y1 - y0 < 0.008 || (x1 - x0) * (y1 - y0) < 0.00015) return null;
  return box.map((entry) => Number(entry.toFixed(5)));
}

function normalizePoint(value) {
  if (!value || typeof value !== "object") return null;
  const x = finite01(value.x);
  const y = finite01(value.y);
  if (x == null || y == null) return null;
  return { x: Number(x.toFixed(5)), y: Number(y.toFixed(5)) };
}

function normalizeContours(value) {
  if (!Array.isArray(value)) return [];
  const contours = [];
  for (const polygon of value.slice(0, 6)) {
    if (!Array.isArray(polygon) || polygon.length < 3) continue;
    const points = [];
    for (const raw of polygon.slice(0, 80)) {
      const point = normalizePoint(raw);
      if (!point) {
        points.length = 0;
        break;
      }
      points.push(point);
    }
    if (points.length >= 3) contours.push(points);
  }
  return contours;
}

function normalizeDerivedUrl(value, itemId) {
  if (typeof value !== "string" || value.length > 100) return null;
  const match = DERIVED_URL_PATTERN.exec(value);
  if (!match || match[2] !== itemId) return null;
  return value;
}

/** Persist only controlled geometry and the cutout belonging to this exact itemId. */
function normalizeVisual(itemId, value) {
  if (!value || typeof value !== "object") return null;
  const validId = normalizeItemId(itemId);
  if (!validId) return null;
  const status = typeof value.status === "string" ? value.status : "unavailable";
  const box = normalizeBox(value.box);
  const base = { version: 1, status: "unavailable", reason: "INVALID_VISUAL", box };
  if (status === "manual") {
    const anchor = normalizePoint(value.anchor);
    if (!anchor) return null;
    return { version: 1, status: "manual", source: "manual", anchor, box };
  }
  if (status !== "ready") {
    base.status = status === "rejected" ? "rejected" : "unavailable";
    base.reason = REASON_PATTERN.test(String(value.reason || "")) ? value.reason : base.reason;
    return base;
  }
  const anchor = normalizePoint(value.anchor);
  const contours = normalizeContours(value.contours);
  const cutoutUrl = normalizeDerivedUrl(value.cutoutUrl, validId);
  const width = value.imageWidth;
  const height = value.imageHeight;
  if (!box || !anchor || !contours.length || !cutoutUrl ||
      !Number.isInteger(width) || !Number.isInteger(height) || width < 16 || height < 16 || width > 1024 || height > 1024) {
    return base;
  }
  const visual = {
    version: 1,
    status: "ready",
    source: "efficientsam_ti",
    box,
    anchor,
    contours,
    cutoutUrl,
    imageWidth: width,
    imageHeight: height
  };
  const area = value.maskAreaRatio;
  if (typeof area === "number" && Number.isFinite(area) && area >= 0 && area <= 1) {
    visual.maskAreaRatio = Number(area.toFixed(6));
  }
  return visual;
}

function collectDerivedNames(value, names = new Set()) {
  const visit = (entry) => {
    if (Array.isArray(entry)) return entry.forEach(visit);
    if (!entry || typeof entry !== "object") return;
    for (const [key, child] of Object.entries(entry)) {
      if (key === "cutoutUrl" && typeof child === "string") {
        const match = DERIVED_URL_PATTERN.exec(child);
        if (match) names.add(`mealv_${match[1]}_${match[2]}.png`);
      } else {
        visit(child);
      }
    }
  };
  visit(value);
  return names;
}

module.exports = {
  ITEM_ID_PATTERN,
  DERIVED_URL_PATTERN,
  normalizeItemId,
  normalizeBox,
  normalizePoint,
  normalizeContours,
  normalizeDerivedUrl,
  normalizeVisual,
  collectDerivedNames
};
