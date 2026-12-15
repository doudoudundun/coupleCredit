"use strict";

const crypto = require("node:crypto");
const fs = require("node:fs");
const zlib = require("node:zlib");
const { normalizeBox, normalizeVisual } = require("./foodVisualContract");

const VERSION = 1;
const MAX_IMAGE_BYTES = 5 * 1024 * 1024;
const MAX_REQUEST_BYTES = Math.ceil(MAX_IMAGE_BYTES / 3) * 4 + 128 * 1024;
const MAX_RESPONSE_BYTES = 24 * 1024 * 1024;
const MAX_TIMEOUT_MS = 10000;
const ID = /^[a-f0-9]{16}$/;
const SHA = /^[a-f0-9]{64}$/;
const REASON = /^[A-Z][A-Z0-9_]{0,47}$/;
const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);

class ProtocolError extends Error {
  constructor(code, message = "食物视觉协议验证失败") { super(message); this.code = code; }
}
const fail = (code = "VISUAL_BAD_OUTPUT") => { throw new ProtocolError(code); };
const hash = bytes => crypto.createHash("sha256").update(bytes).digest("hex");
const record = value => value && typeof value === "object" && !Array.isArray(value);
function keys(value, allowed, code = "VISUAL_BAD_OUTPUT") {
  if (!record(value) || Object.keys(value).some(key => !allowed.includes(key))) fail(code);
}
function number(value, max = Number.MAX_SAFE_INTEGER) {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 && value <= max;
}
function sameJson(left, right) {
  if (left === right) return true;
  if (Array.isArray(left) || Array.isArray(right)) return Array.isArray(left) && Array.isArray(right)
    && left.length === right.length && left.every((value, index) => sameJson(value, right[index]));
  if (!record(left) || !record(right)) return false;
  const a = Object.keys(left).sort(), b = Object.keys(right).sort();
  return a.length === b.length && a.every((key, index) => key === b[index] && sameJson(left[key], right[key]));
}
function base64(value, max, code) {
  if (typeof value !== "string" || !value.length || value.length > Math.ceil(max / 3) * 4
      || value.length % 4) fail(code);
  const bytes = Buffer.from(value, "base64");
  if (!bytes.length || bytes.length > max || bytes.toString("base64") !== value) fail(code);
  return bytes;
}

function validateItems(value) {
  if (!Array.isArray(value) || value.length > 12) fail("VISUAL_BAD_REQUEST");
  const ids = new Set();
  return value.map(item => {
    keys(item, ["itemId", "name", "kcal", "box"], "VISUAL_BAD_REQUEST");
    if (typeof item.itemId !== "string" || !ID.test(item.itemId) || ids.has(item.itemId)) fail("VISUAL_BAD_REQUEST");
    ids.add(item.itemId);
    if (typeof item.name !== "string" || !item.name.trim() || item.name.length > 120 || /[\x00-\x1f\x7f]/.test(item.name)) fail("VISUAL_BAD_REQUEST");
    if (item.kcal != null && !number(item.kcal, 20000)) fail("VISUAL_BAD_REQUEST");
    const box = item.box == null ? null : normalizeBox(item.box);
    if (item.box != null && !box) fail("VISUAL_BAD_REQUEST");
    return { itemId: item.itemId, name: item.name, kcal: item.kcal == null ? null : item.kcal, box };
  });
}

function validateRequest(value) {
  keys(value, ["version", "batchId", "imageBase64", "imageSha256", "items", "timeoutMs"], "VISUAL_BAD_REQUEST");
  if (value.version !== VERSION || typeof value.batchId !== "string" || !ID.test(value.batchId)
      || typeof value.imageSha256 !== "string" || !SHA.test(value.imageSha256)
      || !Number.isInteger(value.timeoutMs) || value.timeoutMs < 1 || value.timeoutMs > MAX_TIMEOUT_MS) fail("VISUAL_BAD_REQUEST");
  const image = base64(value.imageBase64, MAX_IMAGE_BYTES, "VISUAL_BAD_REQUEST");
  if (hash(image) !== value.imageSha256) fail("VISUAL_BAD_REQUEST");
  return { version: VERSION, batchId: value.batchId, imageSha256: value.imageSha256,
    imageBase64: value.imageBase64, image, items: validateItems(value.items), timeoutMs: value.timeoutMs };
}

function remoteUrl(value) {
  // IP literals only: no DNS, URL credentials, alternate paths, query strings or redirect targets.
  const match = typeof value === "string" && /^http:\/\/(?:127\.0\.0\.1|\[::1\]):([0-9]{1,5})(?:\/segment|\/)?$/.exec(value);
  if (!match || Number(match[1]) < 1 || Number(match[1]) > 65535) fail("VISUAL_REMOTE_CONFIG");
  const url = new URL(value);
  url.pathname = "/segment";
  return url;
}

function validateToken(value) {
  if (typeof value !== "string" || !/^[A-Za-z0-9_-]{32,512}$/.test(value)) fail("VISUAL_REMOTE_CONFIG");
  return value;
}
function readTokenFile(filename) {
  let descriptor;
  try {
    descriptor = fs.openSync(filename, fs.constants.O_RDONLY | (fs.constants.O_NOFOLLOW || 0));
    const stat = fs.fstatSync(descriptor);
    if (!stat.isFile() || (stat.mode & 0o777) !== 0o600
        || (typeof process.getuid === "function" && stat.uid !== process.getuid()) || stat.size > 1024) fail("VISUAL_REMOTE_CONFIG");
    return validateToken(fs.readFileSync(descriptor, "utf8").trim());
  } catch { fail("VISUAL_REMOTE_CONFIG"); }
  finally { if (descriptor != null) fs.closeSync(descriptor); }
}
function authorized(header, token) {
  return typeof header === "string" && header.length <= 1024
    && crypto.timingSafeEqual(crypto.createHash("sha256").update(header).digest(),
      crypto.createHash("sha256").update("Bearer " + token).digest());
}

const CRC_TABLE = Array.from({ length: 256 }, (_, index) => {
  let crc = index;
  for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
  return crc >>> 0;
});
function crc32(bytes) {
  let crc = 0xffffffff;
  for (const byte of bytes) crc = (crc >>> 8) ^ CRC_TABLE[(crc ^ byte) & 255];
  return (crc ^ 0xffffffff) >>> 0;
}
function paeth(a, b, c) {
  const p = a + b - c, da = Math.abs(p - a), db = Math.abs(p - b), dc = Math.abs(p - c);
  return da <= db && da <= dc ? a : db <= dc ? b : c;
}

/** Validate complete, non-interlaced RGBA PNGs, including CRC, bounded inflate and real alpha. */
function pngInfo(bytes, check = () => {}, maxDimension = 1024) {
  if (!Buffer.isBuffer(bytes) || bytes.length < 57 || bytes.length > MAX_RESPONSE_BYTES
      || !bytes.subarray(0, 8).equals(PNG_SIGNATURE)) fail();
  let position = 8, width, height, ended = false;
  const compressed = [];
  while (position < bytes.length) {
    check();
    if (position + 12 > bytes.length) fail();
    const length = bytes.readUInt32BE(position), end = position + 12 + length;
    if (end > bytes.length) fail();
    const type = bytes.toString("ascii", position + 4, position + 8);
    if (crc32(bytes.subarray(position + 4, end - 4)) !== bytes.readUInt32BE(end - 4)) fail();
    if (type === "IHDR") {
      if (position !== 8 || length !== 13 || width != null) fail();
      width = bytes.readUInt32BE(position + 8); height = bytes.readUInt32BE(position + 12);
      if (![1024, 2048].includes(maxDimension) || width < 16 || width > maxDimension || height < 16 || height > maxDimension
          || !bytes.subarray(position + 16, position + 21).equals(Buffer.from([8, 6, 0, 0, 0]))) fail();
    } else if (type === "IDAT") {
      if (!width || ended) fail();
      compressed.push(bytes.subarray(position + 8, end - 4));
    } else if (type === "IEND") {
      if (length || !compressed.length || end !== bytes.length) fail();
      ended = true;
    } else fail(); // The actual worker emits no ancillary metadata or hidden file paths.
    position = end;
  }
  if (!ended) fail();
  const stride = width * 4, expected = (stride + 1) * height;
  let raw;
  try { raw = zlib.inflateSync(Buffer.concat(compressed), { maxOutputLength: expected }); } catch { fail(); }
  if (raw.length !== expected) fail();
  const pixels = Buffer.alloc(stride * height);
  let foreground = 0, transparent = 0;
  for (let y = 0; y < height; y++) {
    if (y % 32 === 0) check();
    const filter = raw[y * (stride + 1)];
    if (filter > 4) fail();
    for (let x = 0; x < stride; x++) {
      const target = y * stride + x;
      const left = x >= 4 ? pixels[target - 4] : 0;
      const above = y ? pixels[target - stride] : 0;
      const corner = y && x >= 4 ? pixels[target - stride - 4] : 0;
      const predictor = filter === 1 ? left : filter === 2 ? above : filter === 3 ? Math.floor((left + above) / 2)
        : filter === 4 ? paeth(left, above, corner) : 0;
      pixels[target] = (raw[y * (stride + 1) + x + 1] + predictor) & 255;
      if (x % 4 === 3) {
        if (pixels[target] === 0) {
          transparent++;
          if (pixels[target - 1] || pixels[target - 2] || pixels[target - 3]) fail();
        } else if (pixels[target] > 127) foreground++;
      }
    }
  }
  if (!foreground || !transparent) fail();
  return { width, height, foreground, alphaAt(x, y) {
    const ix = Math.min(width - 1, Math.max(0, Math.round(x * width)));
    const iy = Math.min(height - 1, Math.max(0, Math.round(y * height)));
    return pixels[(iy * width + ix) * 4 + 3];
  } };
}

function canonicalPayload(raw, request, fromWorker = false) {
  keys(raw, ["ok", "visual", "items", "imageWidth", "imageHeight"]);
  if (raw.ok !== true || !Number.isInteger(raw.imageWidth) || !Number.isInteger(raw.imageHeight)
      || raw.imageWidth < 16 || raw.imageWidth > 1024 || raw.imageHeight < 16 || raw.imageHeight > 1024
      || !Array.isArray(raw.items) || raw.items.length !== request.items.length) fail();
  keys(raw.visual, ["status", "reason", "model", "encodeMs", "elapsedMs"]);
  if (!["ready", "partial", "unavailable"].includes(raw.visual.status) || (raw.visual.reason != null && !REASON.test(raw.visual.reason))
      || (raw.visual.model != null && raw.visual.model !== "efficientsam_ti")
      || !number(raw.visual.encodeMs, 3600000) || !number(raw.visual.elapsedMs, 3600000)) fail();
  const expected = new Map(request.items.map(item => [item.itemId, item]));
  const found = new Map();
  for (const item of raw.items) {
    keys(item, fromWorker ? ["itemId", "name", "kcal", "status", "reason", "visual", "decodeMs", "detail"]
      : ["itemId", "name", "kcal", "status", "reason", "visual", "decodeMs"]);
    const source = expected.get(item.itemId);
    if (!source || found.has(item.itemId) || item.name !== source.name || item.kcal !== source.kcal
        || !["ready", "rejected", "unavailable"].includes(item.status)) fail();
    const clean = { itemId: item.itemId, name: source.name, kcal: source.kcal, status: item.status };
    if (item.reason != null) { if (!REASON.test(item.reason)) fail(); clean.reason = item.reason; }
    if (item.decodeMs != null) { if (!number(item.decodeMs, 3600000)) fail(); clean.decodeMs = item.decodeMs; }
    if (item.status === "ready") {
      keys(item.visual, ["version", "status", "source", "box", "anchor", "contours", "cutoutUrl", "imageWidth", "imageHeight", "maskAreaRatio"]);
      const visual = normalizeVisual(item.itemId, item.visual);
      const url = `/uploads/mealv_${request.batchId}_${item.itemId}.png`;
      if (!visual || visual.status !== "ready" || visual.cutoutUrl !== url
          || JSON.stringify(visual.box) !== JSON.stringify(source.box)
          || visual.imageWidth !== raw.imageWidth || visual.imageHeight !== raw.imageHeight) fail();
      // normalizeVisual is a clamp/filter contract; RPC additionally rejects silently filtered input.
      if (!sameJson(visual, item.visual)) fail();
      clean.visual = visual;
    } else if (item.visual != null) fail();
    found.set(item.itemId, clean);
  }
  const items = request.items.map(item => found.get(item.itemId));
  const ready = items.filter(item => item.status === "ready").length;
  const expectedStatus = ready === items.length && ready ? "ready" : ready ? "partial" : "unavailable";
  if (raw.visual.status !== expectedStatus) fail();
  return { ok: true, visual: { ...raw.visual }, items, imageWidth: raw.imageWidth, imageHeight: raw.imageHeight };
}

function validateReply(value, request, check = () => {}) {
  keys(value, ["version", "imageSha256", "payload", "assets"]);
  if (value.version !== VERSION || value.imageSha256 !== request.imageSha256 || !Array.isArray(value.assets) || value.assets.length > 12) fail();
  const payload = canonicalPayload(value.payload, request);
  const ready = new Map(payload.items.filter(item => item.status === "ready").map(item => [item.itemId, item]));
  if (value.assets.length !== ready.size) fail();
  const seen = new Set(), hashes = new Set(), assets = [];
  let total = 0;
  for (const asset of value.assets) {
    check();
    keys(asset, ["itemId", "pngBase64", "sha256"]);
    const item = ready.get(asset.itemId);
    if (!item || seen.has(asset.itemId) || typeof asset.sha256 !== "string" || !SHA.test(asset.sha256) || hashes.has(asset.sha256)) fail();
    const bytes = base64(asset.pngBase64, MAX_RESPONSE_BYTES, "VISUAL_BAD_OUTPUT");
    total += bytes.length;
    if (total > MAX_RESPONSE_BYTES || hash(bytes) !== asset.sha256) fail();
    const png = pngInfo(bytes, check);
    if (png.width !== item.visual.imageWidth || png.height !== item.visual.imageHeight
        || png.alphaAt(item.visual.anchor.x, item.visual.anchor.y) <= 127) fail();
    seen.add(asset.itemId); hashes.add(asset.sha256);
    assets.push({ itemId: asset.itemId, bytes, sha256: asset.sha256 });
  }
  return { payload, assets };
}

module.exports = { VERSION, MAX_IMAGE_BYTES, MAX_REQUEST_BYTES, MAX_RESPONSE_BYTES, MAX_TIMEOUT_MS, ProtocolError,
  hash, validateItems, validateRequest, remoteUrl, validateToken, readTokenFile, authorized, pngInfo,
  canonicalPayload, validateReply, crc32 };
