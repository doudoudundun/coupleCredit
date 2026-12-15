"use strict";
const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs/promises");
const os = require("node:os");
const path = require("node:path");
const crypto = require("node:crypto");
const http = require("node:http");
const sharp = require("sharp");
const express = require("express");
const { createAssetVisualSegmenter, normalizeSource } = require("../src/services/assetVisualSegmentation");
const { runLocalVisionPipeline } = require("../src/services/localVisionPipelineClient");
const { sendError } = require("../src/errors");

async function pngFixture() {
  const width = 64, height = 64;
  const pixels = Buffer.alloc(width * height * 4);
  for (let y = 10; y < 54; y++) for (let x = 10; x < 54; x++) {
    if (x >= 25 && x < 39 && y >= 25 && y < 39) continue;
    const i = (y * width + x) * 4;
    pixels[i] = 70; pixels[i + 1] = 120; pixels[i + 2] = 200; pixels[i + 3] = 255;
  }
  const encoded = await sharp(pixels, { raw: { width, height, channels: 4 } }).png().toBuffer();
  // The worker emits only IHDR/IDAT/IEND; strip libvips ancillary chunks.
  const chunks = [encoded.subarray(0, 8)];
  for (let offset = 8; offset < encoded.length;) {
    const end = offset + 12 + encoded.readUInt32BE(offset);
    if (["IHDR", "IDAT", "IEND"].includes(encoded.toString("ascii", offset + 4, offset + 8))) chunks.push(encoded.subarray(offset, end));
    offset = end;
  }
  return Buffer.concat(chunks);
}

function readyResult(options, bytes) {
  const itemId = options.targets[0].itemId;
  return { version: 2, batchId: options.batchId, segmentation: { status: "ready",
    items: [{ itemId, status: "ready" }], assets: [{ itemId, bytes, sha256: crypto.createHash("sha256").update(bytes).digest("hex") }] } };
}

test("asset segmentation sends an EXIF-corrected alpha PNG and installs a separate exclusive cutout", async () => {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), "asset-segmentation-"));
  try {
    const source = await pngFixture();
    const input = path.join(directory, "original.png");
    await fs.writeFile(input, source);
    let invocation;
    const segment = createAssetVisualSegmenter({ runPipeline: async options => { invocation = options; return readyResult(options, source); } });
    const result = await segment({ imagePath: input, outputDir: directory });
    assert.match(result.imageUrl, /^\/uploads\/assetv_[a-f0-9]{16}_[a-f0-9]{16}\.png$/);
    assert.equal(invocation.profile, "asset");
    assert.equal(invocation.operation, "analyze-segment");
    assert.equal(invocation.imageMime, "image/png");
    assert.equal((await sharp(invocation.imageBuffer).metadata()).hasAlpha, true);
    const pixels = await sharp(invocation.imageBuffer).raw().toBuffer();
    assert.equal(pixels[3], 0);
    assert.deepEqual(await fs.readFile(input), source);
    assert.deepEqual(await fs.readFile(path.join(directory, path.basename(result.imageUrl))), source);
    assert.deepEqual((await fs.readdir(directory)).sort(), ["original.png", path.basename(result.imageUrl)].sort());
  } finally { await fs.rm(directory, { recursive: true, force: true }); }
});

test("JPEG EXIF is applied before the model sees the image", async () => {
  const jpeg = await sharp({ create: { width: 120, height: 80, channels: 3, background: "red" } })
    .jpeg().withMetadata({ orientation: 6 }).toBuffer();
  const normalized = await normalizeSource(jpeg);
  const metadata = await sharp(normalized.imageBuffer).metadata();
  assert.equal(normalized.imageMime, "image/jpeg");
  assert.equal(metadata.width, 80);
  assert.equal(metadata.height, 120);
  assert.equal(metadata.orientation, undefined);
});

test("failure or invalid cutout never returns success or changes the source", async () => {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), "asset-failure-"));
  try {
    const source = await pngFixture(), input = path.join(directory, "original.png");
    await fs.writeFile(input, source);
    for (const runPipeline of [
      async () => { throw new Error("model unavailable"); },
      async options => ({ version: 2, batchId: options.batchId, segmentation: { status: "unavailable", items: [], assets: [] } }),
      async options => { const reply = readyResult(options, source); reply.segmentation.assets[0].sha256 = "0".repeat(64); return reply; },
      async options => readyResult(options, await sharp({ create: { width: 64, height: 64, channels: 4, background: "red" } }).png().toBuffer())
    ]) {
      const segment = createAssetVisualSegmenter({ runPipeline });
      await assert.rejects(segment({ imagePath: input, outputDir: directory }), error => error.code === "ASSET_VISUAL_UNAVAILABLE");
      assert.deepEqual(await fs.readdir(directory), ["original.png"]);
      assert.deepEqual(await fs.readFile(input), source);
    }
  } finally { await fs.rm(directory, { recursive: true, force: true }); }
});

test("a pre-existing cutout filename is never overwritten", async () => {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), "asset-collision-"));
  try {
    const source = await pngFixture(), input = path.join(directory, "original.png");
    await fs.writeFile(input, source);
    const existing = path.join(directory, `assetv_${"11".repeat(8)}_${"11".repeat(8)}.png`);
    await fs.writeFile(existing, "keep");
    const segment = createAssetVisualSegmenter({ randomBytes: size => Buffer.alloc(size, 0x11), runPipeline: async options => readyResult(options, source) });
    await assert.rejects(segment({ imagePath: input, outputDir: directory }), error => error.code === "ASSET_VISUAL_UNAVAILABLE");
    assert.equal(await fs.readFile(existing, "utf8"), "keep");
    assert.deepEqual((await fs.readdir(directory)).sort(), ["original.png", path.basename(existing)].sort());
  } finally { await fs.rm(directory, { recursive: true, force: true }); }
});

test("asset adapter and shared NDJSON client validate one checkpoint and cutout end to end", async () => {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), "asset-ndjson-"));
  const source = await pngFixture();
  const input = path.join(directory, "original.png"), tokenFile = path.join(directory, "token");
  await fs.writeFile(input, source);
  await fs.writeFile(tokenFile, "x".repeat(40), { mode: 0o600 });
  let truncate = false, calls = 0;
  const server = http.createServer((request, response) => {
    const chunks = [];
    request.on("data", chunk => chunks.push(chunk));
    request.on("end", () => {
      calls++;
      const body = JSON.parse(Buffer.concat(chunks).toString("utf8"));
      const itemId = body.targets[0].itemId, box = [0.1, 0.1, 0.9, 0.9];
      assert.equal(body.profile, "asset"); assert.equal(body.operation, "analyze-segment");
      const header = { version: 2, batchId: body.batchId, imageSha256: body.imageSha256 };
      const recognized = { ...header, type: "recognized", recognized: { source: "asset", items: [{ itemId, name: "物品", confidence: 0.9, box }] } };
      const visual = { version: 1, status: "ready", source: "efficientsam_ti", box,
        anchor: { x: 0.25, y: 0.25 }, contours: [[{ x: 0.15, y: 0.15 }, { x: 0.85, y: 0.15 }, { x: 0.85, y: 0.85 }, { x: 0.15, y: 0.85 }]],
        imageWidth: 64, imageHeight: 64, maskAreaRatio: 0.4 };
      const complete = { ...header, type: "complete", segmentation: { status: "ready", reason: null,
        model: "efficientsam_ti", encodeMs: 1, elapsedMs: 1, items: [{ itemId, status: "ready", visual }] },
        assets: [{ itemId, pngBase64: source.toString("base64"), sha256: crypto.createHash("sha256").update(source).digest("hex") }] };
      response.writeHead(200, { "content-type": "application/x-ndjson" });
      response.end(JSON.stringify(recognized) + "\n" + (truncate ? "" : JSON.stringify(complete) + "\n"));
    });
  });
  await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
  try {
    const segment = createAssetVisualSegmenter({ runPipeline: options => runLocalVisionPipeline({ ...options,
      remoteUrl: `http://127.0.0.1:${server.address().port}/pipeline`, remoteTokenFile: tokenFile }) });
    const result = await segment({ imagePath: input, outputDir: directory });
    assert.deepEqual(await fs.readFile(path.join(directory, path.basename(result.imageUrl))), source);
    await fs.unlink(path.join(directory, path.basename(result.imageUrl)));
    truncate = true;
    await assert.rejects(segment({ imagePath: input, outputDir: directory }), error => error.code === "ASSET_VISUAL_UNAVAILABLE");
    assert.equal(calls, 2);
    assert.deepEqual((await fs.readdir(directory)).sort(), ["original.png", "token"]);
  } finally {
    await new Promise(resolve => server.close(resolve));
    await fs.rm(directory, { recursive: true, force: true });
  }
});

test("remove-bg keeps the existing response shape and rejects nonlocal paths", async () => {
  let request;
  const service = require("../src/services/assetVisualSegmentation");
  const original = service.segmentAssetImage;
  service.segmentAssetImage = async value => {
    request = value; return { imageUrl: "/uploads/assetv_1234567890abcdef_abcdef1234567890.png" };
  };
  const routePath = require.resolve("../src/routes/assets");
  delete require.cache[routePath];
  const { createAssetsRouter } = require(routePath);
  service.segmentAssetImage = original;
  const app = express(); app.use(express.json());
  app.use("/api/assets", createAssetsRouter({ pool: {} }));
  app.use((error, _req, res, _next) => sendError(res, error));
  const server = await new Promise(resolve => { const value = app.listen(0, "127.0.0.1", () => resolve(value)); });
  try {
    const url = `http://127.0.0.1:${server.address().port}/api/assets/remove-bg`;
    const post = imageUrl => fetch(url, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ imageUrl }) });
    const response = await post("/uploads/original.jpg");
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), { ok: true, message: "抠图成功", data: { imageUrl: "/uploads/assetv_1234567890abcdef_abcdef1234567890.png" } });
    assert.equal(request.imagePath, path.resolve(__dirname, "../uploads/original.jpg"));
    const invalid = await post("/uploads/../original.jpg");
    assert.equal(invalid.status, 400);
    assert.equal((await invalid.json()).error.code, "INVALID_REQUEST");
  } finally { await new Promise(resolve => server.close(resolve)); }
});

test("remove-bg fails closed before invoking segmentation in private upload mode", async () => {
  let calls = 0;
  const service = require("../src/services/assetVisualSegmentation");
  const original = service.segmentAssetImage;
  service.segmentAssetImage = async () => { calls++; return { imageUrl: "/uploads/secret.png" }; };
  const routePath = require.resolve("../src/routes/assets");
  delete require.cache[routePath];
  const { createAssetsRouter } = require(routePath);
  service.segmentAssetImage = original;
  const app = express(); app.use(express.json());
  app.use("/api/assets", createAssetsRouter({ pool: {}, config: { publicUploads: false } }));
  app.use((error, _req, res, _next) => sendError(res, error));
  const server = await new Promise(resolve => { const value = app.listen(0, "127.0.0.1", () => resolve(value)); });
  try {
    const response = await fetch(`http://127.0.0.1:${server.address().port}/api/assets/remove-bg`, {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ imageUrl: "/uploads/known-original.jpg" })
    });
    const result = await response.json();
    assert.equal(response.status, 503);
    assert.equal(result.error.code, "ASSET_VISUAL_PRIVATE_MODE_UNAVAILABLE");
    assert.equal(result.data, undefined);
    assert.equal(calls, 0);
  } finally { await new Promise(resolve => server.close(resolve)); }
});
